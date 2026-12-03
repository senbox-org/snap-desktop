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
import com.bc.ceres.core.ProgressMonitor;
import com.bc.ceres.test.LongTestRunner;
import org.esa.snap.core.dataio.ProductIO;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.TiePointGeoCoding;
import org.esa.snap.core.datamodel.TiePointGrid;
import org.esa.snap.core.datamodel.VirtualBand;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Benchmark of the tile renderer, printing where the time of the tile pipeline goes. Two large synthetic products
 * (a map-projected scene and a rotated swath, with cheaply computed pixels) always run; real reference products under
 * the test data folder (system property tests.data.dir) are added when present and readable.
 */
@RunWith(LongTestRunner.class)
public class ProductTileRendererBenchmarkTest {

    private static final int OVERVIEW_GRID = 4;
    private static final int OVERVIEW_PIXELS = 512;
    private static final int NATIVE_GRID = 4;
    private static final int TILE_SIZE = 512;

    // about 10 m per pixel
    private static final double PIXEL_DEG = 0.0001;

    @Test(timeout = 600_000)
    @STTM("SNAP-4380")
    public void testReferenceProducts() throws Exception {
        int rendered = 0;
        benchmark("synthetic map 10980x10980", createMapBand());
        rendered++;
        benchmark("synthetic swath 25000x16000", createSwathBand());
        rendered++;

        final String dataDir = System.getProperty("tests.data.dir");
        if (dataDir != null) {
            final Path root = new File(dataDir).toPath();
            final List<Path> files = new ArrayList<>();
            files.addAll(glob(root.resolve("s1tbx/SAR/S1/opera_rtc"), "*_VV.tif"));
            files.addAll(glob(root.resolve("s1tbx/SAR/S1/AWS"), "S1A_IW_GRDH_1SDV_20180719T002854_*"));
            files.addAll(glob(root.resolve("s2tbx/S2/L1C"), "S2A_MSIL1C_20161206T080312_*.SAFE"));
            for (Path path : files) {
                final Product product = open(path);
                if (product == null) {
                    continue;
                }
                try {
                    benchmark(path.getFileName().toString(),
                              product.containsBand("B4") ? product.getBand("B4") : product.getBandAt(0));
                    rendered++;
                } finally {
                    product.dispose();
                }
            }
        }
        Assume.assumeTrue("no product was rendered", rendered > 0);
    }

    /**
     * Opens a real product, or returns null (with a note) if it cannot be read on this classpath, which lacks the
     * Sentinel readers. Only opening is forgiving; errors while rendering are not hidden.
     */
    private static Product open(final Path path) {
        try {
            final Path file = Files.isDirectory(path) && path.getFileName().toString().startsWith("S1")
                    ? path.resolve("manifest.safe") : path;
            final Product product = ProductIO.readProduct(file.toFile());
            if (product == null) {
                System.out.println("BENCHMARK " + path.getFileName() + ": skipped, no reader on the test classpath");
            }
            return product;
        } catch (IOException | RuntimeException e) {
            System.out.println("BENCHMARK " + path.getFileName() + ": skipped, cannot be read: " + e);
            return null;
        }
    }

    private static Band createMapBand() throws Exception {
        final int w = 10980, h = 10980;
        final Product product = new Product("map", "TEST", w, h);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, w, h, 10.0, 51.0,
                                                   PIXEL_DEG, PIXEL_DEG, 0.0, 0.0));
        return addBand(product);
    }

    /**
     * A swath rotated by 25 degrees on a tie-point grid, like a SAR product.
     */
    private static Band createSwathBand() {
        final int w = 25000, h = 16000, step = 100;
        final double angle = Math.toRadians(25);
        final Product product = new Product("swath", "TEST", w, h);
        final int gw = w / step + 1, gh = h / step + 1;
        final float[] lats = new float[gw * gh];
        final float[] lons = new float[gw * gh];
        for (int j = 0; j < gh; j++) {
            for (int i = 0; i < gw; i++) {
                final double x = i * step, y = j * step;
                lons[j * gw + i] = (float) (20 + PIXEL_DEG * (x * Math.cos(angle) + y * Math.sin(angle)));
                lats[j * gw + i] = (float) (50 - PIXEL_DEG * (-x * Math.sin(angle) + y * Math.cos(angle)));
            }
        }
        final TiePointGrid latGrid = new TiePointGrid("lat", gw, gh, 0, 0, step, step, lats);
        final TiePointGrid lonGrid = new TiePointGrid("lon", gw, gh, 0, 0, step, step, lons);
        product.addTiePointGrid(latGrid);
        product.addTiePointGrid(lonGrid);
        product.setSceneGeoCoding(new TiePointGeoCoding(latGrid, lonGrid));
        return addBand(product);
    }

    private static Band addBand(final Product product) {
        // computed per tile: no raster of this size is held in memory
        final VirtualBand band = new VirtualBand("v", ProductData.TYPE_FLOAT32, product.getSceneRasterWidth(),
                                                 product.getSceneRasterHeight(), "X*0.1 + Y*0.05");
        product.addBand(band);
        band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 3000)));
        return band;
    }

    private static void benchmark(final String name, final Band band) {
        final long start = System.nanoTime();
        final ImageInfo imageInfo = band.getImageInfo(ProgressMonitor.NULL);
        final ProductTileRenderer renderer = new ProductTileRenderer(new Band[]{band}, imageInfo);
        final TileStats stats = new TileStats();
        renderer.setStats(stats);
        final GeoBounds bounds = GeoBounds.of(band);
        assertNotNull(name + " has no bounds", bounds);

        final int[] overview = renderGrid(renderer, bounds, OVERVIEW_GRID, OVERVIEW_PIXELS / OVERVIEW_GRID);

        // native resolution: tiles of 512 pixels at the source pixel spacing, around the product centre
        final double resolution = GeoBounds.resolutionDeg(band.getGeoCoding(), band.getRasterWidth(),
                                                          band.getRasterHeight());
        final double extent = NATIVE_GRID * TILE_SIZE * resolution;
        final double centreLat = (bounds.minLat + bounds.maxLat) / 2;
        final double centreLon = (bounds.minLon + bounds.maxLon) / 2;
        final GeoBounds centre = new GeoBounds(centreLat - extent / 2, centreLat + extent / 2,
                                               centreLon - extent / 2, centreLon + extent / 2);
        final int[] nativeTiles = renderGrid(renderer, centre, NATIVE_GRID, TILE_SIZE);

        final double wallMillis = (System.nanoTime() - start) / 1e6;
        System.out.printf("BENCHMARK %s: %dx%d px, overview %d/%d tiles with data, native %d/%d tiles with data, wall %.0f ms%n",
                          name, band.getRasterWidth(), band.getRasterHeight(), overview[0], overview[1],
                          nativeTiles[0], nativeTiles[1], wallMillis);
        System.out.println("BENCHMARK   " + stats.summary());
        // the centre of a product always has data; the overview corners of a rotated swath may not
        assertTrue("no native tile of " + name + " has data", nativeTiles[0] > 0);
        assertTrue("no overview tile of " + name + " has data", overview[0] > 0);
    }

    /**
     * Renders a grid x grid tiling of the bounds; returns {tiles with data, tiles}.
     */
    private static int[] renderGrid(final ProductTileRenderer renderer, final GeoBounds b, final int grid,
                                    final int size) {
        final double dLat = (b.maxLat - b.minLat) / grid;
        final double dLon = (b.maxLon - b.minLon) / grid;
        int withData = 0;
        for (int row = 0; row < grid; row++) {
            for (int col = 0; col < grid; col++) {
                // a tile outside the footprint (corner of a rotated swath) is legitimately null
                if (renderer.render(b.maxLat - (row + 1) * dLat, b.maxLat - row * dLat,
                                    b.minLon + col * dLon, b.minLon + (col + 1) * dLon, size, size) != null) {
                    withData++;
                }
            }
        }
        return new int[]{withData, grid * grid};
    }

    private static List<Path> glob(final Path dir, final String pattern) throws IOException {
        final List<Path> matches = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return matches;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, pattern)) {
            stream.forEach(matches::add);
        }
        return matches;
    }
}
