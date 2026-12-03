/*
 * Copyright (C) 2026 by SkyWatch Space Applications Inc. http://www.skywatch.com
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation; either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program; if not, see http://www.gnu.org/licenses/
 */
package org.esa.snap.worldwind;

import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import gov.nasa.worldwind.cache.GpuResourceCache;
import gov.nasa.worldwind.layers.TextureTile;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.worldwind.preferences.WorldWindPreferences;

import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * Sizes WorldWind's texture caches. The defaults are too small to hold the tiles of a full-resolution image on a big
 * screen, which makes tiles evict each other every frame; they are scaled to the screen instead, unless the user
 * chose a size in the options.
 */
public final class TextureBudget {

    static final long MB = 1L << 20;
    static final long MIN_BYTES = 128 * MB;
    static final long MAX_BYTES = 1024 * MB;
    /** A 512 px tile with mipmaps and a margin. */
    private static final double TILE_BYTES = 1.4 * MB;
    private static final int TILE_SIZE = 512;
    /** Screens' worth of tiles kept: the current view, the one before, and the parent levels. */
    private static final int SCREENS = 4;
    private static final double LOW_WATER = 0.8;
    private static final int FALLBACK_WIDTH = 1920;
    private static final int FALLBACK_HEIGHT = 1080;
    /** The budget is at most this fraction of the maximum heap (one quarter). */
    private static final int HEAP_SHARE = 4;
    // the maximum heap the budget is capped by (replaced in tests)
    static volatile LongSupplier maxHeap = () -> Runtime.getRuntime().maxMemory();
    // the texture cache option in MB, 0 for automatic (replaced in tests, which must not write the user's preference)
    static volatile IntSupplier textureCacheMB = WorldWindPreferences::getTextureCacheMB;
    // the heap limit of the budget last logged
    private static final java.util.concurrent.atomic.AtomicLong loggedLimit = new java.util.concurrent.atomic.AtomicLong(-1);

    private static final List<WeakReference<WorldWindowGLCanvas>> canvases = new ArrayList<>();
    // the capacity each GPU cache had before it was first applied: WorldWind's own size, never gone below
    private static final Map<GpuResourceCache, Long> gpuFloors = new WeakHashMap<>();

    private TextureBudget() {
    }

    /**
     * Forgets the limit last logged, so that it is logged again (for tests: it is the class's, shared by all tests of
     * a JVM).
     */
    static void resetLoggedLimit() {
        loggedLimit.set(-1);
    }

    /**
     * The cache size that holds a few screens of tiles: (tiles across + 1) x (tiles down + 1) at 1.4 MB, times four,
     * between 128 MB and 1 GB.
     */
    public static long autoBytes(final int screenWidth, final int screenHeight) {
        final long tiles = (long) (tilesAcross(screenWidth) + 1) * (tilesAcross(screenHeight) + 1);
        final double bytes = tiles * TILE_BYTES * SCREENS;
        return (long) Math.max(MIN_BYTES, Math.min(MAX_BYTES, bytes));
    }

    private static int tilesAcross(final int pixels) {
        return (Math.max(pixels, 0) + TILE_SIZE - 1) / TILE_SIZE;
    }

    /**
     * The budget for a screen of the given size: the preference in MB if positive, else automatic.
     */
    static long bytes(final int preferenceMB, final int screenWidth, final int screenHeight) {
        return preferenceMB > 0 ? preferenceMB * MB : autoBytes(screenWidth, screenHeight);
    }

    /**
     * The budget, at most a quarter of the heap: the tiles in WorldWind's memory cache hold their texture data on the
     * heap until it is uploaded, so a budget larger than the heap allows would run out of memory instead of evicting.
     */
    static long bytes(final int preferenceMB, final int screenWidth, final int screenHeight, final long maxHeap) {
        return Math.min(bytes(preferenceMB, screenWidth, screenHeight), heapCap(maxHeap));
    }

    private static long heapCap(final long maxHeap) {
        return maxHeap > 0 && maxHeap != Long.MAX_VALUE ? maxHeap / HEAP_SHARE : Long.MAX_VALUE;
    }

    /**
     * Applies the budget to the tile and GPU caches and remembers the canvas, so that a change of the option reaches
     * it through {@link #applyToAll()}. Makes no GL calls, so it may be used before the canvas is displayed.
     * <p>
     * The GPU cache is shared with every other layer (imagery, elevation, shapes) and WorldWind sizes it from
     * worldwind.xml (TextureCacheSize, 500 MB by default), usually above the tile budget; the budget only raises it,
     * never lowers it below the size it had when first applied.
     */
    public static void apply(final WorldWindowGLCanvas wwd) {
        if (wwd == null) {
            return;
        }
        register(wwd);
        final long budget = applyToTileCache();
        final GpuResourceCache gpuCache = wwd.getGpuResourceCache();
        if (gpuCache != null) {
            final long floor;
            synchronized (gpuFloors) {
                floor = gpuFloors.computeIfAbsent(gpuCache, GpuResourceCache::getCapacity);
            }
            final long capacity = Math.max(budget, floor);
            gpuCache.setCapacity(capacity);
            gpuCache.setLowWater(lowWater(capacity));
        }
    }

    /**
     * Re-applies the budget to every canvas applied before and still alive; for when the option changes. The global
     * tile cache is set even if no canvas was applied yet.
     */
    public static void applyToAll() {
        final List<WorldWindowGLCanvas> alive = new ArrayList<>();
        synchronized (canvases) {
            canvases.removeIf(reference -> reference.get() == null);
            for (WeakReference<WorldWindowGLCanvas> reference : canvases) {
                final WorldWindowGLCanvas canvas = reference.get();
                if (canvas != null) {
                    alive.add(canvas);
                }
            }
        }
        applyToTileCache();
        alive.forEach(TextureBudget::apply);
    }

    /**
     * The tile cache is shared by all canvases, so its size must not depend on which canvas applied last: the auto
     * size is based on the largest screen.
     */
    private static long applyToTileCache() {
        final Rectangle screen = largestScreen();
        final int preferenceMB = textureCacheMB.getAsInt();
        final long maxHeap = TextureBudget.maxHeap.getAsLong();
        final long wanted = bytes(preferenceMB, screen.width, screen.height);
        final long budget = bytes(preferenceMB, screen.width, screen.height, maxHeap);
        // logged once per limit, not each time a globe applies the budget
        if (budget < wanted && loggedLimit.getAndSet(budget) != budget) {
            SystemUtils.LOG.info("WorldWind: texture cache limited to " + budget / MB + " MB (a quarter of the " +
                                 maxHeap / MB + " MB heap) instead of " + wanted / MB + " MB");
        }
        TextureTile.getMemoryCache().setCapacity(budget);
        TextureTile.getMemoryCache().setLowWater(lowWater(budget));
        return budget;
    }

    /**
     * The texture budget in use, in MB: the preference or the automatic size, at most a quarter of the heap. The
     * options show it beside the preference.
     */
    public static long effectiveMB() {
        final Rectangle screen = largestScreen();
        return bytes(textureCacheMB.getAsInt(), screen.width, screen.height,
                     maxHeap.getAsLong()) / MB;
    }

    private static long lowWater(final long budget) {
        return (long) (budget * LOW_WATER);
    }

    private static void register(final WorldWindowGLCanvas wwd) {
        synchronized (canvases) {
            for (WeakReference<WorldWindowGLCanvas> reference : canvases) {
                if (reference.get() == wwd) {
                    return;
                }
            }
            canvases.add(new WeakReference<>(wwd));
        }
    }

    /**
     * The bigger of the given screens by pixel count, or a full HD fallback if there are none.
     */
    static Rectangle largest(final Rectangle... screens) {
        Rectangle largest = new Rectangle(FALLBACK_WIDTH, FALLBACK_HEIGHT);
        long largestPixels = -1;
        for (Rectangle screen : screens) {
            final long pixels = (long) screen.width * screen.height;
            if (pixels > largestPixels) {
                largest = screen;
                largestPixels = pixels;
            }
        }
        return largest;
    }

    /**
     * Bounds of the largest screen, or full HD when headless or unknown.
     */
    private static Rectangle largestScreen() {
        try {
            if (!GraphicsEnvironment.isHeadless()) {
                final List<Rectangle> screens = new ArrayList<>();
                for (GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
                    screens.add(device.getDefaultConfiguration().getBounds());
                }
                return largest(screens.toArray(new Rectangle[0]));
            }
        } catch (RuntimeException e) {
            // use the fallback
        }
        return largest();
    }
}
