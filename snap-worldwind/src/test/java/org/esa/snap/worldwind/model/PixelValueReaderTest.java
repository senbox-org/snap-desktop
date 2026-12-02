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

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PixelValueReaderTest {

    /**
     * A band whose value is its pixel position, and which records the pixels read and the reading threads.
     */
    private static class RecordingBand extends Band {
        final List<String> reads = Collections.synchronizedList(new ArrayList<>());
        final List<Boolean> onEdt = Collections.synchronizedList(new ArrayList<>());

        RecordingBand(final String name) {
            super(name, ProductData.TYPE_FLOAT32, 100, 50);
        }

        @Override
        public String getPixelString(final int x, final int y) {
            reads.add(x + "," + y);
            onEdt.add(SwingUtilities.isEventDispatchThread());
            return x + "." + y;
        }
    }

    /**
     * Runs its tasks when asked, so that requests can pile up.
     */
    private static class ManualExecutor implements Executor {
        final Queue<Runnable> tasks = new ArrayDeque<>();

        @Override
        public synchronized void execute(final Runnable task) {
            tasks.add(task);
        }

        void runAll() {
            Runnable task;
            while ((task = poll()) != null) {
                task.run();
            }
        }

        private synchronized Runnable poll() {
            return tasks.poll();
        }

        synchronized int size() {
            return tasks.size();
        }
    }

    /**
     * 100 x 50 pixels of 0.01 degrees from lon 10, lat 50 (upper-left corner).
     */
    private static Product createProduct() throws Exception {
        final Product product = new Product("p", "TEST", 100, 50);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 10.0, 50.0,
                                                   0.01, 0.01, 0.0, 0.0));
        return product;
    }

    // the centre of pixel (x, y)
    private static GeoPos pixel(final int x, final int y) {
        return new GeoPos(50.0 - (y + 0.5) * 0.01, 10.0 + (x + 0.5) * 0.01);
    }

    private static List<String> await(final List<List<String>> results) throws Exception {
        // results are delivered with invokeLater
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals(1, results.size());
        return results.get(0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFormatsValueWithUnit() throws Exception {
        final Product product = createProduct();
        final RecordingBand withUnit = new RecordingBand("sigma0");
        withUnit.setUnit("dB");
        final RecordingBand noUnit = new RecordingBand("mask");
        final RecordingBand emptyUnit = new RecordingBand("count");
        emptyUnit.setUnit("");
        product.addBand(withUnit);
        product.addBand(noUnit);
        product.addBand(emptyUnit);
        final ManualExecutor executor = new ManualExecutor();
        final PixelValueReader reader = new PixelValueReader(executor);
        final List<List<String>> results = new ArrayList<>();
        final List<Boolean> deliveredOnEdt = new ArrayList<>();

        reader.request(pixel(12, 7), new RasterDataNode[]{withUnit, noUnit, emptyUnit}, values -> {
            deliveredOnEdt.add(SwingUtilities.isEventDispatchThread());
            results.add(values);
        });
        executor.runAll();

        assertEquals(List.of("sigma0: 12.7 dB", "mask: 12.7", "count: 12.7"), await(results));
        assertEquals(List.of(true), deliveredOnEdt);
        assertEquals("read off the EDT", List.of(false), withUnit.onEdt);
    }

    @Test
    @STTM("SNAP-4380")
    public void testLatestRequestWins() throws Exception {
        final Product product = createProduct();
        final RecordingBand band = new RecordingBand("b");
        product.addBand(band);
        final ManualExecutor executor = new ManualExecutor();
        final PixelValueReader reader = new PixelValueReader(executor);
        final List<List<String>> results = new ArrayList<>();

        // mouse moves faster than the values are read
        for (int x = 0; x < 50; x++) {
            reader.request(pixel(x, 3), new RasterDataNode[]{band}, results::add);
        }
        assertTrue("one task queued, not one per move", executor.size() <= 1);
        executor.runAll();

        assertEquals("only the latest position is read", List.of("49,3"), band.reads);
        assertEquals(List.of("b: 49.3"), await(results));
    }

    @Test
    @STTM("SNAP-4380")
    public void testOutsideRasterGivesEmpty() throws Exception {
        final Product product = createProduct();
        final RecordingBand band = new RecordingBand("b");
        product.addBand(band);
        final ManualExecutor executor = new ManualExecutor();
        final PixelValueReader reader = new PixelValueReader(executor);
        final List<List<String>> results = new ArrayList<>();

        reader.request(new GeoPos(20.0, 10.5), new RasterDataNode[]{band}, results::add);
        executor.runAll();

        assertTrue(await(results).isEmpty());
        assertTrue(band.reads.isEmpty());
    }

    @Test
    @STTM("SNAP-4380")
    public void testDisposedProductSkipped() throws Exception {
        // a band of a closed product: no product any more, while its geo-coding still finds the pixel, so only the
        // guard keeps it from being read
        final GeoCoding geoCoding = createProduct().getSceneGeoCoding();
        final RecordingBand closedBand = new RecordingBand("closed") {
            @Override
            public Product getProduct() {
                return null;
            }

            @Override
            public GeoCoding getGeoCoding() {
                return geoCoding;
            }
        };
        assertEquals(1, ImageViewGeoUtils.toRasterPixel(closedBand, pixel(1, 2)).x, 1);
        final Product open = createProduct();
        final RecordingBand openBand = new RecordingBand("open");
        open.addBand(openBand);
        final ManualExecutor executor = new ManualExecutor();
        final PixelValueReader reader = new PixelValueReader(executor);
        final List<List<String>> results = new ArrayList<>();

        reader.request(pixel(1, 2), new RasterDataNode[]{closedBand, openBand}, results::add);
        executor.runAll();

        assertEquals(List.of("open: 1.2"), await(results));
        assertFalse(closedBand.reads.contains("1,2"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFirstCandidateContainingThePositionIsRead() throws Exception {
        final Product product = createProduct();
        final RecordingBand inside = new RecordingBand("inside");
        product.addBand(inside);
        final Product elsewhere = new Product("q", "TEST", 100, 50);
        elsewhere.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, -60.0, 0.0,
                                                     0.01, 0.01, 0.0, 0.0));
        final RecordingBand outside = new RecordingBand("outside");
        elsewhere.addBand(outside);
        final ManualExecutor executor = new ManualExecutor();
        final PixelValueReader reader = new PixelValueReader(executor);
        final List<List<String>> results = new ArrayList<>();

        reader.request(pixel(5, 6), List.of(new RasterDataNode[]{outside}, new RasterDataNode[]{inside}),
                       results::add);
        executor.runAll();

        assertEquals(List.of("inside: 5.6"), await(results));
        assertTrue(outside.reads.isEmpty());
    }

    @Test
    @STTM("SNAP-4380")
    public void testErrorWhileReadingDoesNotStopLaterReads() throws Exception {
        final Product product = createProduct();
        final RecordingBand failing = new RecordingBand("failing") {
            @Override
            public String getPixelString(final int x, final int y) {
                throw new OutOfMemoryError("test");
            }
        };
        product.addBand(failing);
        final RecordingBand band = new RecordingBand("b");
        product.addBand(band);
        final ManualExecutor executor = new ManualExecutor();
        final PixelValueReader reader = new PixelValueReader(executor);
        final List<List<String>> results = new ArrayList<>();

        reader.request(pixel(1, 1), new RasterDataNode[]{failing}, results::add);
        try {
            executor.runAll();
        } catch (OutOfMemoryError expected) {
            // thrown on the executor's thread
        }

        // the status bar keeps working
        reader.request(pixel(2, 3), new RasterDataNode[]{band}, results::add);
        assertEquals("a new read is queued", 1, executor.size());
        executor.runAll();
        assertEquals(List.of("b: 2.3"), await(results));
    }

    @Test
    @STTM("SNAP-4380")
    public void testReadsAreAtLeastTheMinimumIntervalApart() throws Exception {
        final Product product = createProduct();
        final RecordingBand band = new RecordingBand("b");
        product.addBand(band);
        final ManualExecutor executor = new ManualExecutor();
        final long[] now = {1_000};
        final List<Long> sleeps = new ArrayList<>();
        final List<List<String>> results = new ArrayList<>();
        final PixelValueReader[] reader = new PixelValueReader[1];
        reader[0] = new PixelValueReader(executor, () -> now[0], millis -> {
            sleeps.add(millis);
            // the mouse moves on while the reader waits: only the latest position is read after the wait
            reader[0].request(pixel(7, 3), new RasterDataNode[]{band}, results::add);
            now[0] += millis;
        });

        // the first move after a rest is read at once
        reader[0].request(pixel(1, 3), new RasterDataNode[]{band}, results::add);
        executor.runAll();
        assertEquals(List.of("1,3"), band.reads);
        assertTrue(sleeps.isEmpty());

        // 10 ms later the next moves wait for the rest of the interval, and only the latest of them is read
        now[0] += 10;
        reader[0].request(pixel(2, 3), new RasterDataNode[]{band}, results::add);
        reader[0].request(pixel(3, 3), new RasterDataNode[]{band}, results::add);
        executor.runAll();
        assertEquals(List.of(PixelValueReader.MIN_INTERVAL_MS - 10), sleeps);
        assertEquals("one read per interval", List.of("1,3", "7,3"), band.reads);

        // after a rest longer than the interval: at once again
        now[0] += PixelValueReader.MIN_INTERVAL_MS;
        reader[0].request(pixel(4, 3), new RasterDataNode[]{band}, results::add);
        executor.runAll();
        assertEquals(1, sleeps.size());
        assertEquals(List.of("1,3", "7,3", "4,3"), band.reads);
        assertEquals(50, PixelValueReader.MIN_INTERVAL_MS);
    }
}
