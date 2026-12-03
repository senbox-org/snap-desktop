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
package org.esa.snap.worldwind.model;

import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.util.SystemUtils;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * Reads the values of rasters at the globe position under the mouse, for the status bar.
 * <p>
 * Reading a pixel may compute or load a tile, so it is done on the executor, never on the EDT. The mouse moves
 * faster than tiles load: only the latest request is read, the ones it replaced are dropped before reading, and at
 * most one task is queued on the executor at a time. Reads start at least {@link #MIN_INTERVAL_MS} apart: each reads
 * every raster's pixel uncached ({@code getPixelString}), and a mouse sweeping over the globe would otherwise keep
 * the executor reading all the time. The executor's thread waits out the rest of the interval, and the latest
 * request made meanwhile is read after it.
 */
public class PixelValueReader {

    private record Request(GeoPos pos, List<RasterDataNode[]> candidates, Consumer<List<String>> onResult) {
    }

    /**
     * The shortest time between the starts of two reads.
     */
    static final long MIN_INTERVAL_MS = 50;

    /**
     * Waits a number of milliseconds; replaced in tests.
     */
    interface Sleeper {
        void sleep(long millis);
    }

    private final Executor executor;
    private final LongSupplier clock;
    private final Sleeper sleeper;
    // when the last read started, by the clock; only touched by the draining task
    private long lastRead = Long.MIN_VALUE / 2;
    private final AtomicReference<Request> latest = new AtomicReference<>();
    // a drain task is queued or running
    private final AtomicBoolean draining = new AtomicBoolean();

    public PixelValueReader(final Executor executor) {
        this(executor, () -> System.nanoTime() / 1_000_000L, PixelValueReader::sleep);
    }

    PixelValueReader(final Executor executor, final LongSupplier clock, final Sleeper sleeper) {
        this.executor = executor;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    private static void sleep(final long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Reads the rasters at a position.
     *
     * @param onResult called on the EDT with one {@code "<band name>: <value> <unit>"} per raster; empty if the
     *                 position is outside the rasters
     */
    public void request(final GeoPos pos, final RasterDataNode[] rasters, final Consumer<List<String>> onResult) {
        request(pos, Collections.singletonList(rasters), onResult);
    }

    /**
     * Reads the first of several sets of rasters (the images of several products, the top one first) that contains
     * the position; finding it needs the geo-codings, so it is done off the EDT as well.
     */
    public void request(final GeoPos pos, final List<RasterDataNode[]> candidates,
                        final Consumer<List<String>> onResult) {
        latest.set(new Request(pos, new ArrayList<>(candidates), onResult));
        if (draining.compareAndSet(false, true)) {
            executor.execute(this::drain);
        }
    }

    private void drain() {
        try {
            drainRequests();
        } catch (Throwable e) {
            // an Error (out of memory) must not leave the flag set: no read would ever be queued again
            draining.set(false);
            throw e;
        }
    }

    private void drainRequests() {
        while (true) {
            final long wait = lastRead + MIN_INTERVAL_MS - clock.getAsLong();
            if (wait > 0 && latest.get() != null) {
                // requests made meanwhile replace the one waiting
                sleeper.sleep(wait);
            }
            final Request request = latest.getAndSet(null);
            if (request == null) {
                draining.set(false);
                // a request may have come in after the last read and before the flag was cleared
                if (latest.get() == null || !draining.compareAndSet(false, true)) {
                    return;
                }
                continue;
            }
            lastRead = clock.getAsLong();
            List<String> values;
            try {
                values = read(request.pos(), request.candidates());
            } catch (RuntimeException e) {
                SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to read pixel values", e);
                values = Collections.emptyList();
            }
            final List<String> result = values;
            SwingUtilities.invokeLater(() -> request.onResult().accept(result));
        }
    }

    static List<String> read(final GeoPos pos, final List<RasterDataNode[]> candidates) {
        for (RasterDataNode[] rasters : candidates) {
            final List<String> values = read(pos, rasters);
            if (!values.isEmpty()) {
                return values;
            }
        }
        return Collections.emptyList();
    }

    private static List<String> read(final GeoPos pos, final RasterDataNode[] rasters) {
        final List<String> values = new ArrayList<>();
        for (RasterDataNode raster : rasters) {
            // a closed product's rasters have no product and no data
            if (raster == null || raster.getProduct() == null) {
                continue;
            }
            try {
                final PixelPos pixel = ImageViewGeoUtils.toRasterPixel(raster, pos);
                if (pixel == null) {
                    continue;
                }
                final String value = raster.getPixelString((int) Math.floor(pixel.x), (int) Math.floor(pixel.y));
                values.add(format(raster.getName(), value, raster.getUnit()));
            } catch (RuntimeException e) {
                // disposed while being read
                SystemUtils.LOG.log(Level.FINE, "WorldWind: no pixel value of " + raster.getName(), e);
            }
        }
        return values;
    }

    static String format(final String name, final String value, final String unit) {
        return unit == null || unit.isEmpty() ? name + ": " + value : name + ": " + value + " " + unit;
    }
}
