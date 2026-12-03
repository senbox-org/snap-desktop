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

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import gov.nasa.worldwind.cache.GpuResourceCache;
import gov.nasa.worldwind.layers.TextureTile;
import org.esa.snap.worldwind.preferences.WorldWindPreferences;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.longThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TextureBudgetTest {

    private static final long MB = 1L << 20;

    private java.util.function.LongSupplier heap;
    private java.util.function.IntSupplier option;
    // the texture cache option the tests set, in memory: the user's preference is never written
    private volatile int preferenceMB;
    private int userPreferenceMB;

    /**
     * A heap large enough for every budget of these tests, so that they do not depend on the test JVM's -Xmx, and an
     * in-memory texture cache option.
     */
    @Before
    public void setUpHeap() {
        heap = TextureBudget.maxHeap;
        TextureBudget.maxHeap = () -> 64L << 30;
        option = TextureBudget.textureCacheMB;
        TextureBudget.textureCacheMB = () -> preferenceMB;
        userPreferenceMB = WorldWindPreferences.getTextureCacheMB();
        // the limit last logged is the class's: another test may have logged the one a test expects to see logged
        TextureBudget.resetLoggedLimit();
    }

    @After
    public void restoreHeap() {
        TextureBudget.maxHeap = heap;
        TextureBudget.textureCacheMB = option;
        assertEquals("the user's preference is not written", userPreferenceMB, WorldWindPreferences.getTextureCacheMB());
    }

    @Test
    @STTM("SNAP-4380")
    public void testAutoBytes() {
        assertEquals("clamped up", 128 * MB, TextureBudget.autoBytes(1920, 1080));
        assertEquals(302.4 * MB, TextureBudget.autoBytes(3840, 2160), MB);
        assertEquals("clamped down", 1024 * MB, TextureBudget.autoBytes(10000, 10000));
    }

    @Test
    @STTM("SNAP-4380")
    public void testPreferenceOverrides() {
        assertEquals(300 * MB, TextureBudget.bytes(300, 3840, 2160));
        assertEquals(TextureBudget.autoBytes(3840, 2160), TextureBudget.bytes(0, 3840, 2160));
    }

    @Test
    @STTM("SNAP-4380")
    public void testApplySetsCaches() {
        final int before = preferenceMB;
        final long tileCapacity = TextureTile.getMemoryCache().getCapacity();
        final long tileLowWater = TextureTile.getMemoryCache().getLowWater();
        try {
            preferenceMB = 300;
            final GpuResourceCache gpuCache = mock(GpuResourceCache.class);
            final WorldWindowGLCanvas canvas = mock(WorldWindowGLCanvas.class);
            when(canvas.getGpuResourceCache()).thenReturn(gpuCache);

            TextureBudget.apply(canvas);

            assertEquals(300 * MB, TextureTile.getMemoryCache().getCapacity());
            verify(gpuCache).setCapacity(300 * MB);
            verify(gpuCache).setLowWater((long) (300 * MB * 0.8));

            preferenceMB = 200;
            TextureBudget.applyToAll();
            verify(gpuCache).setCapacity(200 * MB);
        } finally {
            preferenceMB = before;
            TextureTile.getMemoryCache().setCapacity(tileCapacity);
            TextureTile.getMemoryCache().setLowWater(tileLowWater);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testGpuCacheIsNeverSetBelowItsOwnSize() {
        final int before = preferenceMB;
        final long tileCapacity = TextureTile.getMemoryCache().getCapacity();
        final long tileLowWater = TextureTile.getMemoryCache().getLowWater();
        try {
            // WorldWind's default GPU cache (worldwind.xml TextureCacheSize) is larger than the tile budget
            final GpuResourceCache gpuCache = mock(GpuResourceCache.class);
            when(gpuCache.getCapacity()).thenReturn(500 * MB);
            final WorldWindowGLCanvas canvas = mock(WorldWindowGLCanvas.class);
            when(canvas.getGpuResourceCache()).thenReturn(gpuCache);

            preferenceMB = 0;
            TextureBudget.apply(canvas);
            verify(gpuCache, never()).setCapacity(longThat(bytes -> bytes < 500 * MB));

            preferenceMB = 800;
            TextureBudget.applyToAll();
            verify(gpuCache).setCapacity(800 * MB);
            assertEquals(800 * MB, TextureTile.getMemoryCache().getCapacity());

            // lowering the option goes back to the cache's own size, not below it
            when(gpuCache.getCapacity()).thenReturn(800 * MB);
            preferenceMB = 200;
            TextureBudget.applyToAll();
            verify(gpuCache, never()).setCapacity(longThat(bytes -> bytes < 500 * MB));
            verify(gpuCache, atLeastOnce()).setCapacity(500 * MB);
            assertEquals(200 * MB, TextureTile.getMemoryCache().getCapacity());
        } finally {
            preferenceMB = before;
            TextureTile.getMemoryCache().setCapacity(tileCapacity);
            TextureTile.getMemoryCache().setLowWater(tileLowWater);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testApplyToAllWithoutCanvasSetsTileCache() {
        final int before = preferenceMB;
        final long tileCapacity = TextureTile.getMemoryCache().getCapacity();
        final long tileLowWater = TextureTile.getMemoryCache().getLowWater();
        try {
            preferenceMB = 257;
            TextureTile.getMemoryCache().setCapacity(1);
            TextureBudget.applyToAll();
            assertEquals(257 * MB, TextureTile.getMemoryCache().getCapacity());
        } finally {
            preferenceMB = before;
            TextureTile.getMemoryCache().setCapacity(tileCapacity);
            TextureTile.getMemoryCache().setLowWater(tileLowWater);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testAutoSizeIndependentOfCanvas() {
        final int before = preferenceMB;
        final long tileCapacity = TextureTile.getMemoryCache().getCapacity();
        final long tileLowWater = TextureTile.getMemoryCache().getLowWater();
        try {
            preferenceMB = 0;
            final WorldWindowGLCanvas first = mock(WorldWindowGLCanvas.class);
            final WorldWindowGLCanvas second = mock(WorldWindowGLCanvas.class);
            TextureBudget.apply(first);
            final long afterFirst = TextureTile.getMemoryCache().getCapacity();
            TextureBudget.apply(second);
            assertEquals(afterFirst, TextureTile.getMemoryCache().getCapacity());
        } finally {
            preferenceMB = before;
            TextureTile.getMemoryCache().setCapacity(tileCapacity);
            TextureTile.getMemoryCache().setLowWater(tileLowWater);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testLargestScreen() {
        final java.awt.Rectangle small = new java.awt.Rectangle(0, 0, 1920, 1080);
        final java.awt.Rectangle big = new java.awt.Rectangle(1920, 0, 3840, 2160);
        assertEquals(big, TextureBudget.largest(small, big));
        assertEquals(big, TextureBudget.largest(big, small));
        assertEquals(new java.awt.Rectangle(1920, 1080), TextureBudget.largest());
    }

    @Test
    @STTM("SNAP-4380")
    public void testBudgetIsCappedByTheHeap() {
        // the textures of the tiles in the memory cache are held on the heap until uploaded
        final long heap = 1024 * MB;
        assertEquals("a quarter of the heap", 256 * MB, TextureBudget.bytes(4096, 1920, 1080, heap));
        assertEquals(256 * MB, TextureBudget.bytes(0, 10000, 10000, heap));
        assertEquals("below the cap: unchanged", 200 * MB, TextureBudget.bytes(200, 1920, 1080, heap));

        // applied to WorldWind's tile cache
        final int before = preferenceMB;
        final long tileCapacity = TextureTile.getMemoryCache().getCapacity();
        final long tileLowWater = TextureTile.getMemoryCache().getLowWater();
        try {
            TextureBudget.maxHeap = () -> heap;
            preferenceMB = 4096;
            TextureBudget.applyToAll();
            assertEquals(256 * MB, TextureTile.getMemoryCache().getCapacity());
        } finally {
            preferenceMB = before;
            TextureTile.getMemoryCache().setCapacity(tileCapacity);
            TextureTile.getMemoryCache().setLowWater(tileLowWater);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testHeapLimitIsLoggedOncePerValue() {
        final java.util.List<String> messages = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        final java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(final java.util.logging.LogRecord record) {
                if (record.getMessage() != null && record.getMessage().contains("texture cache limited")) {
                    messages.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        final long tileCapacity = TextureTile.getMemoryCache().getCapacity();
        final long tileLowWater = TextureTile.getMemoryCache().getLowWater();
        org.esa.snap.core.util.SystemUtils.LOG.addHandler(handler);
        try {
            TextureBudget.maxHeap = () -> 64 * MB;
            for (int i = 0; i < 3; i++) {
                // every globe opened, every option change
                TextureBudget.applyToAll();
            }
            assertEquals(messages.toString(), 1, messages.size());
            assertEquals("the options show the limit in use", 16, TextureBudget.effectiveMB());
            TextureBudget.maxHeap = () -> 128 * MB;
            TextureBudget.applyToAll();
            TextureBudget.applyToAll();
            assertEquals("a new limit is logged once", 2, messages.size());
        } finally {
            org.esa.snap.core.util.SystemUtils.LOG.removeHandler(handler);
            TextureTile.getMemoryCache().setCapacity(tileCapacity);
            TextureTile.getMemoryCache().setLowWater(tileLowWater);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testLoggedLimitIsForgottenOnReset() {
        final java.util.List<String> messages = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        final java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(final java.util.logging.LogRecord record) {
                if (record.getMessage() != null && record.getMessage().contains("texture cache limited")) {
                    messages.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        final long tileCapacity = TextureTile.getMemoryCache().getCapacity();
        final long tileLowWater = TextureTile.getMemoryCache().getLowWater();
        org.esa.snap.core.util.SystemUtils.LOG.addHandler(handler);
        try {
            TextureBudget.maxHeap = () -> 64 * MB;
            TextureBudget.applyToAll();
            TextureBudget.resetLoggedLimit();
            TextureBudget.applyToAll();
            assertEquals("the same limit is logged again after a reset", 2, messages.size());
        } finally {
            org.esa.snap.core.util.SystemUtils.LOG.removeHandler(handler);
            TextureTile.getMemoryCache().setCapacity(tileCapacity);
            TextureTile.getMemoryCache().setLowWater(tileLowWater);
        }
    }
}
