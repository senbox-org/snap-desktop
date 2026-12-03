package org.esa.snap.worldwind.model;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.TiePointGeoCoding;
import org.esa.snap.core.datamodel.TiePointGrid;
import org.esa.snap.core.datamodel.VirtualBand;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DemGridTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /**
     * A 100 x 50 DEM of 0.01 degree pixels from lon 10 eastwards, whose height is column + 1000 * row.
     */
    private static Product createDem(final double northing, final double pixelSizeY) throws Exception {
        final Product product = new Product("dem", "TEST", 100, 50);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 10.0, northing,
                                                   0.01, pixelSizeY, 0.0, 0.0));
        final Band band = new VirtualBand("height", ProductData.TYPE_FLOAT32, 100, 50, "floor(X) + 1000 * floor(Y)");
        product.addBand(band);
        return product;
    }

    @Test
    public void testSamples() {
        assertArrayEquals(new int[]{0, 1, 2, 3}, DemGrid.samples(4, 10));
        assertArrayEquals(new int[]{0, 50, 99}, DemGrid.samples(100, 3));
        final int[] samples = DemGrid.samples(3601, 1024);
        assertEquals(1024, samples.length);
        assertEquals(0, samples[0]);
        assertEquals(3600, samples[1023]);
    }

    @Test
    public void testFullResolution() throws Exception {
        final DemGrid grid = DemGrid.fromProduct(createDem(46.0, 0.01), 1000);
        assertNotNull(grid);
        // the outer rows and columns repeated once more outside, so that the grid reaches the pixel edges
        assertEquals(102, grid.width);
        assertEquals(52, grid.height);
        // bounds one pixel outside the outer pixel centres: the samples stay at their pixel centres
        assertEquals(9.995, grid.minLon, 1e-9);
        assertEquals(11.005, grid.maxLon, 1e-9);
        assertEquals(45.495, grid.minLat, 1e-9);
        assertEquals(46.005, grid.maxLat, 1e-9);
        // first row is the north, first column the west
        assertEquals(0, grid.height(0), 0);
        assertEquals(0, grid.height(102 + 1), 0);
        assertEquals(99, grid.height(102 + 100), 0);
        assertEquals(1000, grid.height(2 * 102 + 1), 0);
        assertEquals(49099, grid.height(grid.size() - 1), 0);
    }

    @Test
    public void testSubsampled() throws Exception {
        final DemGrid grid = DemGrid.fromProduct(createDem(46.0, 0.01), 3);
        assertNotNull(grid);
        assertEquals(3, grid.width);
        assertEquals(3, grid.height);
        // the corners are kept and spread to the pixel edges
        assertEquals(10.0, grid.minLon, 1e-9);
        assertEquals(11.0, grid.maxLon, 1e-9);
        assertEquals(45.5, grid.minLat, 1e-9);
        assertEquals(46.0, grid.maxLat, 1e-9);
        assertEquals(0, grid.height(0), 0);
        assertEquals(99, grid.height(2), 0);
        assertEquals(49099, grid.height(8), 0);
    }

    @Test
    public void testSouthUpIsFlipped() throws Exception {
        // row 0 in the south
        final DemGrid grid = DemGrid.fromProduct(createDem(45.5, -0.01), 1000);
        assertNotNull(grid);
        assertEquals(45.495, grid.minLat, 1e-9);
        assertEquals(46.005, grid.maxLat, 1e-9);
        // the northernmost row is the last source row
        assertEquals(49000, grid.height(0), 0);
        assertEquals(0, grid.height((grid.height - 1) * grid.width + 1), 0);
    }

    @Test
    public void testLongitudesBeyond180AreMoved() throws Exception {
        final Product product = new Product("dem", "TEST", 100, 50);
        // a grid in 0..360 longitudes: 190..191 is -170..-169
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 190.0, 46.0,
                                                   0.01, 0.01, 0.0, 0.0));
        product.addBand(new VirtualBand("height", ProductData.TYPE_FLOAT32, 100, 50, "floor(X) + 1000 * floor(Y)"));
        final DemGrid grid = DemGrid.fromProduct(product, 1000);
        assertNotNull(grid);
        assertEquals(-170.005, grid.minLon, 1e-9);
        assertEquals(-168.995, grid.maxLon, 1e-9);
        // north and west first, as in the source
        assertEquals(0, grid.height(0), 0);
        assertEquals(99, grid.height(100), 0);
        // the pixel edges
        assertArrayEquals(new double[]{45.5, 46.0, -170.0, -169.0}, DemGrid.bounds(product), 1e-9);
    }

    @Test
    public void testGridAcrossTheAntimeridianIsNotUsed() throws Exception {
        final Product product = new Product("dem", "TEST", 100, 50);
        // 179.5 .. 180.5
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 179.5, 46.0,
                                                   0.01, 0.01, 0.0, 0.0));
        product.addBand(new VirtualBand("height", ProductData.TYPE_FLOAT32, 100, 50, "1"));
        assertNull(DemGrid.fromProduct(product, 1000));
        assertNull(DemGrid.bounds(product));
    }

    @Test
    public void testManyStripsInBothDirections() throws Exception {
        // more rows than one strip, north up and south up
        for (double pixelSizeY : new double[]{0.001, -0.001}) {
            final Product product = new Product("dem", "TEST", 10, 600);
            product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 600, 10.0,
                                                       pixelSizeY > 0 ? 46.0 : 45.4, 0.01, pixelSizeY, 0.0, 0.0));
            product.addBand(new VirtualBand("height", ProductData.TYPE_FLOAT32, 10, 600, "floor(Y)"));
            final DemGrid grid = DemGrid.fromProduct(product, 1000);
            assertNotNull(grid);
            assertEquals(602, grid.height);
            for (int row = 0; row < 600; row++) {
                // output row 0 is the north, repeated once above
                final float expected = pixelSizeY > 0 ? row : 599 - row;
                assertEquals("row " + row, expected, grid.height((row + 1) * grid.width), 0);
            }
        }
    }

    @Test
    public void testEastToWestIsFlipped() throws Exception {
        final Product product = new Product("dem", "TEST", 100, 50);
        // column 0 in the east
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 11.0, 46.0,
                                                   -0.01, 0.01, 0.0, 0.0));
        product.addBand(new VirtualBand("height", ProductData.TYPE_FLOAT32, 100, 50, "floor(X) + 1000 * floor(Y)"));
        final DemGrid grid = DemGrid.fromProduct(product, 1000);
        assertNotNull(grid);
        assertEquals(9.995, grid.minLon, 1e-9);
        assertEquals(11.005, grid.maxLon, 1e-9);
        // the westernmost column is the last source column
        assertEquals(99, grid.height(0), 0);
        assertEquals(0, grid.height(100), 0);
    }

    @Test
    public void testFloatNoDataValue() throws Exception {
        // 0.1 is not exactly representable as a float
        final Product product = new Product("dem", "TEST", 10, 10);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.01, 0.01, 0.0, 0.0));
        final Band band = new VirtualBand("height", ProductData.TYPE_FLOAT32, 10, 10, "X < 5 ? 0.1 : 7");
        band.setNoDataValue(0.1);
        band.setNoDataValueUsed(true);
        product.addBand(band);
        final DemGrid grid = DemGrid.fromProduct(product, 1000);
        assertNotNull(grid);
        assertTrue(Float.isNaN(grid.height(0)));
        assertEquals(7, grid.height(9), 0);
    }

    @Test
    public void testNoDataOnlyIsNotADem() throws Exception {
        final Product product = new Product("dem", "TEST", 10, 10);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.01, 0.01, 0.0, 0.0));
        final Band band = new VirtualBand("height", ProductData.TYPE_FLOAT32, 10, 10, "-9999");
        band.setNoDataValue(-9999);
        band.setNoDataValueUsed(true);
        product.addBand(band);
        assertNull(DemGrid.fromProduct(product, 1000));
    }

    @Test
    public void testNoData() throws Exception {
        final Product product = createDem(46.0, 0.01);
        product.getBandAt(0).setNoDataValue(5);
        product.getBandAt(0).setNoDataValueUsed(true);
        final DemGrid grid = DemGrid.fromProduct(product, 1000);
        assertNotNull(grid);
        // column 5, after the repeated first column
        assertTrue(Float.isNaN(grid.height(6)));
        assertEquals(6, grid.height(7), 0);
    }

    @Test
    public void testNotALatLonGrid() throws Exception {
        final Product product = new Product("swath", "TEST", 100, 50);
        final TiePointGrid lat = new TiePointGrid("lat", 2, 2, 0.5, 0.5, 99, 49, new float[]{46, 46, 45, 45});
        final TiePointGrid lon = new TiePointGrid("lon", 2, 2, 0.5, 0.5, 99, 49, new float[]{10, 11, 10, 11});
        product.addTiePointGrid(lat);
        product.addTiePointGrid(lon);
        product.setSceneGeoCoding(new TiePointGeoCoding(lat, lon));
        product.addBand(new VirtualBand("height", ProductData.TYPE_FLOAT32, 100, 50, "1"));
        // tie-point geo-codings report a geographic map CRS too, but are not a regular grid
        assertNull(DemGrid.fromProduct(product, 1000));

        final Product noGeoCoding = new Product("plain", "TEST", 10, 10);
        noGeoCoding.addBand(new VirtualBand("height", ProductData.TYPE_FLOAT32, 10, 10, "1"));
        assertNull(DemGrid.fromProduct(noGeoCoding, 1000));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFolderWalkStopsWhenCancelled() throws Exception {
        for (int i = 0; i < 5; i++) {
            final File sub = folder.newFolder("tiles" + i);
            assertTrue(new File(sub, "dem" + i + ".tif").createNewFile());
        }
        assertEquals(5, DemGrid.findDemFiles(folder.getRoot(), 100, () -> false).size());

        // a reload comes in while the first folder is searched: the walk stops, it does not search the rest
        final java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
        final List<File> found = DemGrid.findDemFiles(folder.getRoot(), 100, () -> asked.incrementAndGet() > 2);
        assertTrue(found.toString(), found.size() < 5);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFolderThatCannotBeReadIsLogged() throws Exception {
        final java.util.logging.Logger log = org.esa.snap.core.util.SystemUtils.LOG;
        final List<String> messages = new java.util.ArrayList<>();
        final java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(final java.util.logging.LogRecord record) {
                if (record.getLevel().intValue() >= java.util.logging.Level.INFO.intValue()) {
                    messages.add(record.getLevel() + " " + record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        log.addHandler(handler);
        try {
            assertTrue(DemGrid.findDemFiles(new File(folder.getRoot(), "missing"), 10, () -> false).isEmpty());
        } finally {
            log.removeHandler(handler);
        }
        assertEquals(messages.toString(), 1, messages.size());
        assertTrue(messages.get(0), messages.get(0).startsWith("INFO") && messages.get(0).contains("missing"));
    }

    @Test
    public void testFindDemFiles() throws Exception {
        final File sub = folder.newFolder("Copernicus 30m Global DEM");
        assertTrue(new File(sub, "b.tif").createNewFile());
        assertTrue(new File(sub, "a.TIFF").createNewFile());
        assertTrue(new File(sub, "readme.txt").createNewFile());
        assertTrue(folder.newFile("c.tif").exists());

        final List<File> all = DemGrid.findDemFiles(folder.getRoot(), 10);
        assertEquals(3, all.size());
        assertEquals(2, DemGrid.findDemFiles(folder.getRoot(), 2).size());
        assertTrue(DemGrid.findDemFiles(new File(folder.getRoot(), "missing"), 10).isEmpty());
    }

    /**
     * Gives each pixel its column as raw value and counts the reads.
     */
    private static final class ColumnReader extends org.esa.snap.core.dataio.AbstractProductReader {
        int reads;
        final java.util.Set<ProductData> buffers = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

        ColumnReader() {
            super(null);
        }

        @Override
        protected Product readProductNodesImpl() {
            throw new UnsupportedOperationException();
        }

        @Override
        protected void readBandRasterDataImpl(int sourceOffsetX, int sourceOffsetY, int sourceWidth, int sourceHeight,
                                              int sourceStepX, int sourceStepY, Band destBand, int destOffsetX,
                                              int destOffsetY, int destWidth, int destHeight, ProductData destBuffer,
                                              com.bc.ceres.core.ProgressMonitor pm) {
            reads++;
            buffers.add(destBuffer);
            for (int y = 0; y < destHeight; y++) {
                for (int x = 0; x < destWidth; x++) {
                    destBuffer.setElemIntAt(y * destWidth + x, destOffsetX + x);
                }
            }
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testHeightsAreReadPastTheTileCache() throws Exception {
        final Product product = new Product("dem", "TEST", 100, 50);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 10.0, 46.0, 0.01, 0.01,
                                                   0.0, 0.0));
        final ColumnReader reader = new ColumnReader();
        product.setProductReader(reader);
        final Band band = product.addBand("height", ProductData.TYPE_INT16);
        band.setScalingFactor(2.0);
        band.setScalingOffset(1.0);

        final DemGrid grid = DemGrid.fromProduct(product, 1000);
        assertNotNull(grid);
        assertTrue(reader.reads > 0);
        // scaled as band.readPixels would
        assertEquals(1, grid.height(0), 0);
        assertEquals(2 * 99 + 1, grid.height(100), 0);
        // read through the product reader: no source image, so no tiles of it in JAI's shared tile cache
        assertFalse(band.isSourceImageSet());
    }

    @Test
    @STTM("SNAP-4380")
    public void testOneReadBufferForAllStrips() throws Exception {
        // more rows than three strips
        final int rows = 3 * DemGrid.STRIP_HEIGHT;
        final Product product = new Product("dem", "TEST", 100, rows);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, rows, 10.0, 46.0, 0.01, 0.001,
                                                   0.0, 0.0));
        final ColumnReader reader = new ColumnReader();
        product.setProductReader(reader);
        product.addBand("height", ProductData.TYPE_INT16);

        final DemGrid grid = DemGrid.fromProduct(product, 1000);
        assertNotNull(grid);
        assertEquals(3, reader.reads);
        assertEquals("the raw buffer is reused from strip to strip", 1, reader.buffers.size());
        // the last strip read right
        assertEquals(99, grid.height(grid.size() - 2), 0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFindDemFilesTakesOnlyTheHeightsOfCopernicusTiles() throws Exception {
        // the layout of the official Copernicus DEM download: the heights under DEM, masks and errors under AUXFILES,
        // quicklooks under PREVIEW
        final File tile = folder.newFolder("Copernicus_DSM_10_N45_00_E006_00");
        final File dem = new File(tile, "DEM");
        final File aux = new File(tile, "AUXFILES");
        final File preview = new File(tile, "PREVIEW");
        assertTrue(dem.mkdir() && aux.mkdir() && preview.mkdir());
        final File heights = new File(dem, "Copernicus_DSM_10_N45_00_E006_00_DEM.tif");
        assertTrue(heights.createNewFile());
        for (String kind : new String[]{"EDM", "FLM", "HEM", "WBM"}) {
            assertTrue(new File(aux, "Copernicus_DSM_10_N45_00_E006_00_" + kind + ".tif").createNewFile());
        }
        // quicklooks of the heights and of the masks: not heights either
        assertTrue(new File(preview, "Copernicus_DSM_10_N45_00_E006_00_DEM_QL.tif").createNewFile());
        assertTrue(new File(preview, "Copernicus_DSM_10_N45_00_E006_00_EDM_QL.tif").createNewFile());
        // a Copernicus name without the _DEM suffix: not known to be heights
        assertTrue(new File(folder.getRoot(), "Copernicus_DSM_10_N44_00_E006_00.tif").createNewFile());
        // COG names, .tif and .tiff
        final File cog = new File(folder.getRoot(), "Copernicus_DSM_COG_10_N46_00_E006_00_DEM.tif");
        final File cogTiff = new File(folder.getRoot(), "copernicus_dsm_cog_30_n47_00_e006_00_dem.TIFF");
        assertTrue(cog.createNewFile() && cogTiff.createNewFile());
        // a user's own DEM whose name merely ends like a mask stays, as do other names
        final File own = new File(folder.getRoot(), "valley_hem.tif");
        final File ownQuicklook = new File(folder.getRoot(), "valley_QL.tif");
        assertTrue(own.createNewFile() && ownQuicklook.createNewFile());

        final List<File> found = DemGrid.findDemFiles(folder.getRoot(), 100);
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList(heights, cog, cogTiff, own, ownQuicklook)),
                     new java.util.HashSet<>(found));
        assertEquals(5, found.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testCommonVoidValuesAreMissingWithoutADeclaredNoData() throws Exception {
        // a GeoTIFF that declares no no-data value, with the usual DEM voids
        final Product product = new Product("dem", "TEST", 10, 10);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.01, 0.01, 0.0, 0.0));
        final Band band = new VirtualBand("height", ProductData.TYPE_FLOAT32, 10, 10,
                                          "X < 3 ? -32767 : (X < 6 ? -32768 : (X < 8 ? NaN : 7))");
        product.addBand(band);
        assertFalse(band.isNoDataValueUsed());
        final DemGrid grid = DemGrid.fromProduct(product, 1000);
        assertNotNull(grid);
        // native resolution: column c is at c + 1, after the repeated first column
        assertTrue("-32767 is a void", Float.isNaN(grid.height(1)));
        assertTrue("-32768 is a void", Float.isNaN(grid.height(5)));
        assertTrue("NaN stays missing", Float.isNaN(grid.height(8)));
        assertEquals(7, grid.height(9), 0);
        // given to WorldWind as its missing-data signal
        assertEquals(DemGrid.NO_DATA, grid.elevations().getFloat(Float.BYTES), 0);

        // a declared no-data value is the only void: -32767 is then a height (e.g. a scaled product)
        band.setNoDataValue(7);
        band.setNoDataValueUsed(true);
        final DemGrid declared = DemGrid.fromProduct(product, 1000);
        assertNotNull(declared);
        assertEquals(-32767, declared.height(1), 0);
        assertTrue(Float.isNaN(declared.height(9)));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFolderWalkResolvesOnlyLinks() throws Exception {
        final File sub = folder.newFolder("a", "b", "c");
        assertTrue(new File(sub, "x.tif").createNewFile());
        final java.util.concurrent.atomic.AtomicInteger resolved = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.function.UnaryOperator<java.nio.file.Path> original = DemGrid.realPath;
        DemGrid.realPath = path -> {
            resolved.incrementAndGet();
            return original.apply(path);
        };
        try {
            assertEquals(1, DemGrid.findDemFiles(folder.getRoot(), 10).size());
            assertEquals("plain folders are not resolved", 0, resolved.get());
        } finally {
            DemGrid.realPath = original;
        }
    }

    @Test(timeout = 20_000)
    @STTM("SNAP-4380")
    public void testLinkBackToAnAncestorIsNotFollowedRoundAndRound() throws Exception {
        final File sub = folder.newFolder("a", "b");
        assertTrue(new File(sub, "x.tif").createNewFile());
        final File outside = folder.newFolder("outside");
        assertTrue(new File(outside, "y.tif").createNewFile());
        final File root = new File(folder.getRoot(), "a");
        // a link (or, on Windows without the right to make one, a junction) back to the folder searched
        org.junit.Assume.assumeTrue("links cannot be made here", link(new File(sub, "loop"), root));
        // and one to a folder outside, which is searched once
        org.junit.Assume.assumeTrue(link(new File(sub, "out"), outside));
        assertTrue(link(new File(outside, "back"), root));

        final List<File> found = DemGrid.findDemFiles(root, 100);
        final List<String> names = new java.util.ArrayList<>();
        for (File file : found) {
            names.add(file.getName());
        }
        java.util.Collections.sort(names);
        assertEquals(java.util.Arrays.asList("x.tif", "y.tif"), names);
    }

    private static boolean link(final File link, final File target) {
        try {
            java.nio.file.Files.createSymbolicLink(link.toPath(), target.toPath());
            return true;
        } catch (Exception e) {
            if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ENGLISH).contains("windows")) {
                return false;
            }
        }
        try {
            final Process process = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.getPath(), target.getPath())
                    .redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            return process.waitFor() == 0 && link.isDirectory();
        } catch (Exception e) {
            return false;
        }
    }
}
