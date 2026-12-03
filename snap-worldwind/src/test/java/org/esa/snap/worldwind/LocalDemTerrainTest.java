package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.geom.Angle;
import gov.nasa.worldwind.geom.LatLon;
import gov.nasa.worldwind.geom.Sector;
import gov.nasa.worldwind.globes.Earth;
import gov.nasa.worldwind.terrain.CompoundElevationModel;
import gov.nasa.worldwind.terrain.LocalElevationModel;
import gov.nasa.worldwind.terrain.ZeroElevationModel;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.VirtualBand;
import org.esa.snap.worldwind.model.DemGrid;
import org.esa.snap.worldwind.model.DemGridTestAccess;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class LocalDemTerrainTest {

    private static double elevation(final LocalElevationModel model, final double lat, final double lon) {
        return model.getUnmappedElevation(Angle.fromDegrees(lat), Angle.fromDegrees(lon));
    }

    @Test
    public void testHeightsReachTheElevationModel() {
        // 3 x 2 grid over lon 10..12, lat 45..46: north row 100 200 300, south row 400 500 600
        final DemGrid grid = DemGridTestAccess.create(45, 46, 10, 12, 3, 2,
                                                      new float[]{100, 200, 300, 400, 500, 600});
        final LocalElevationModel model = new LocalElevationModel();
        LocalDemTerrain.addGrid(model, grid);

        // the first row is the north, the first column the west
        assertEquals(100, elevation(model, 46, 10), 1e-3);
        assertEquals(300, elevation(model, 46, 12), 1e-3);
        assertEquals(400, elevation(model, 45, 10), 1e-3);
        assertEquals(600, elevation(model, 45, 12), 1e-3);
        // bilinear between the samples
        assertEquals(300, elevation(model, 45.5, 10.5), 1e-3);
        assertTrue(model.contains(Angle.fromDegrees(45.5), Angle.fromDegrees(11)));
        assertFalse(model.contains(Angle.fromDegrees(47), Angle.fromDegrees(11)));
    }

    @Test
    @STTM("SNAP-4380")
    public void testHeightsAreHandedOverWithoutACopy() {
        final DemGrid grid = DemGridTestAccess.create(45, 46, 10, 12, 3, 2,
                                                      new float[]{100, 200, 300, 400, 500, 600});
        final LocalElevationModel model = new LocalElevationModel();
        LocalDemTerrain.addGrid(model, grid);

        // the model reads the grid's own storage: a second copy would double the memory of each file while loading.
        // Within the heights' range, which WorldWind computed when the grid was added
        grid.elevations().putFloat(0, 250f);
        assertEquals(250, elevation(model, 46, 10), 1e-3);
    }

    @Test
    public void testNoDataIsMissing() {
        final DemGrid grid = DemGridTestAccess.create(45, 46, 10, 12, 3, 2,
                                                      new float[]{100, 200, 300, 400, Float.NaN, 600});
        final LocalElevationModel model = new LocalElevationModel();
        LocalDemTerrain.addGrid(model, grid);

        // WorldWind treats a lookup touching a missing sample as missing, so the globe's own elevations show there
        assertEquals(model.getMissingDataSignal(), elevation(model, 45.2, 10.8), 0);
    }

    /**
     * A 1 degree tile of 100 x 50 pixels that are areas (as Copernicus DEM 3600-pixel tiles), from lon {@code west},
     * lat 46 southwards; height {@code base} + column.
     */
    private static Product areaTile(final double west, final int base) throws Exception {
        final Product product = new Product("dem", "TEST", 100, 50);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, west, 46.0, 0.01, 0.01,
                                                   0.0, 0.0));
        product.addBand(new VirtualBand("height", ProductData.TYPE_FLOAT32, 100, 50, base + " + floor(X)"));
        return product;
    }

    @Test
    @STTM("SNAP-4380")
    public void testNoGapBetweenAdjacentTiles() throws Exception {
        // native resolution (detail) and subsampled (coarse model)
        for (int maxSize : new int[]{1000, 10}) {
            final LocalElevationModel model = new LocalElevationModel();
            LocalDemTerrain.addGrid(model, DemGrid.fromProduct(areaTile(10.0, 0), maxSize));
            LocalDemTerrain.addGrid(model, DemGrid.fromProduct(areaTile(11.0, 500), maxSize));
            // the last pixel centre of the west tile is at 10.995, the first of the east tile at 11.005: between
            // them, and on the shared 1 degree line, the local heights must be found, not WorldWind's own
            for (double lon : new double[]{10.996, 10.9999, 11.0, 11.0001, 11.004}) {
                assertTrue(maxSize + " samples, lon " + lon,
                           model.contains(Angle.fromDegrees(45.755), Angle.fromDegrees(lon)));
                // the local heights (0..599), interpolated between the samples on either side
                final double height = elevation(model, 45.755, lon);
                assertTrue(maxSize + " samples, lon " + lon + ": " + height, height >= 0 && height <= 599);
            }
            // and the tiles' own edges
            assertTrue(model.contains(Angle.fromDegrees(45.501), Angle.fromDegrees(10.0001)));
            assertTrue(model.contains(Angle.fromDegrees(45.9999), Angle.fromDegrees(11.9999)));
        }

        // at native resolution the samples stay where their pixels are: the height of a pixel at its centre
        final LocalElevationModel model = new LocalElevationModel();
        LocalDemTerrain.addGrid(model, DemGrid.fromProduct(areaTile(10.0, 0), 1000));
        for (int column : new int[]{0, 1, 50, 98, 99}) {
            assertEquals("column " + column, column, elevation(model, 45.755, 10.005 + column * 0.01), 1e-3);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testPaddedEdgeHeightsComeFromTheTileOfThePixel() throws Exception {
        // native resolution: each tile reaches half a pixel into the other, with its own outer column repeated
        for (boolean westFirst : new boolean[]{true, false}) {
            final LocalElevationModel model = new LocalDemTerrain.DemElevationModel();
            final DemGrid west = DemGrid.fromProduct(areaTile(10.0, 0), 1000);
            final DemGrid east = DemGrid.fromProduct(areaTile(11.0, 500), 1000);
            LocalDemTerrain.addGrid(model, westFirst ? west : east);
            LocalDemTerrain.addGrid(model, westFirst ? east : west);
            final String order = westFirst ? "west added first" : "east added first";
            // in the last pixel of the west tile (10.99..11.0): its height 99, not the east tile's padding (500)
            assertEquals(order, 99, elevation(model, 45.755, 10.998), 1e-3);
            // in the first pixel of the east tile (11.0..11.01): 500, not the west tile's padding (99)
            assertEquals(order, 500, elevation(model, 45.755, 11.002), 1e-3);
            // the padding still serves where no other tile is: the outer half pixel of the west tile
            assertEquals(order, 0, elevation(model, 45.755, 10.0002), 1e-3);
        }
    }

    private static LocalElevationModel constant(final double minLat, final double maxLat, final double minLon,
                                                final double maxLon, final int size, final float height) {
        final float[] heights = new float[size * size];
        java.util.Arrays.fill(heights, height);
        final LocalElevationModel model = new LocalElevationModel();
        LocalDemTerrain.addGrid(model, DemGridTestAccess.create(minLat, maxLat, minLon, maxLon, size, size, heights));
        return model;
    }

    @Test
    public void testLocalDemTakesPrecedence() {
        // the globe's own elevations: finer than the local DEM, as WorldWind's 30 m elevations are
        final CompoundElevationModel own = new CompoundElevationModel();
        own.addElevationModel(constant(40, 50, 0, 20, 2001, 100));
        final Earth globe = new Earth();
        globe.setElevationModel(own);
        final LocalElevationModel local = constant(45, 46, 10, 11, 11, 700);

        LocalDemTerrain.addTo(globe, local);
        assertEquals("inside the local DEM", 700, globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)), 1e-3);
        assertEquals("elsewhere the globe's own", 100, globe.getElevation(Angle.fromDegrees(48), Angle.fromDegrees(5)), 1e-3);

        LocalDemTerrain.addTo(globe, local);
        assertEquals("added once", 2, ((CompoundElevationModel) globe.getElevationModel()).getElevationModels().size());

        LocalDemTerrain.removeFrom(globe, local);
        assertSame("the original elevation model is restored", own, globe.getElevationModel());
        assertEquals(100, globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)), 1e-3);
    }

    /**
     * Counts the changes made to the list of models: each one is a state the rendering thread may see.
     */
    private static final class CountingList extends java.util.concurrent.CopyOnWriteArrayList<gov.nasa.worldwind.globes.ElevationModel> {
        int changes;

        @Override
        public boolean removeAll(final java.util.Collection<?> c) {
            changes++;
            return super.removeAll(c);
        }

        @Override
        public boolean addAll(final java.util.Collection<? extends gov.nasa.worldwind.globes.ElevationModel> c) {
            changes++;
            return super.addAll(c);
        }

        @Override
        public void sort(final java.util.Comparator<? super gov.nasa.worldwind.globes.ElevationModel> c) {
            changes++;
            super.sort(c);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testModelsAreReorderedInOneStep() {
        final LocalDemTerrain.LocalFirstElevationModel compound = new LocalDemTerrain.LocalFirstElevationModel(null);
        final LocalElevationModel detail = new LocalDemTerrain.DetailElevationModel();
        LocalDemTerrain.addGrid(detail, DemGridTestAccess.create(45.2, 45.4, 10.2, 10.4, 21, 21, filled(21 * 21, 900)));
        final LocalElevationModel coarse = constant(45, 46, 10, 11, 11, 700);
        // finer than the local DEM, as WorldWind's own elevations are
        final CompoundElevationModel own = new CompoundElevationModel();
        own.addElevationModel(constant(40, 50, 0, 20, 2001, 100));
        final CompoundElevationModel ownCoarse = new CompoundElevationModel();
        ownCoarse.addElevationModel(constant(40, 50, 0, 20, 11, 100));
        final CountingList list = new CountingList();
        list.addAll(Arrays.asList(detail, own, coarse, ownCoarse));
        list.changes = 0;
        compound.useModelList(list);

        compound.sortElevationModels();

        assertEquals("one atomic change, never a list without some models", 1, list.changes);
        // looked up from last to first: the globe's own, coarse before fine, then the local DEM, the detail last
        assertEquals(Arrays.asList(ownCoarse, own, coarse, detail), new java.util.ArrayList<>(list));
    }

    @Test
    public void testAddToGlobeWithoutCompoundModel() {
        final Earth globe = new Earth();
        final ZeroElevationModel zero = new ZeroElevationModel();
        globe.setElevationModel(zero);
        final LocalElevationModel local = constant(45, 46, 10, 11, 11, 700);

        LocalDemTerrain.addTo(globe, local);
        assertTrue(globe.getElevationModel() instanceof CompoundElevationModel);
        assertEquals(700, globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)), 1e-3);

        LocalDemTerrain.removeFrom(globe, local);
        assertSame(zero, globe.getElevationModel());
        assertFalse(globe.getElevationModel() instanceof CompoundElevationModel);
    }

    @Test
    public void testTessellationUsesTheLocalDem() {
        // the globe's surface is built from getElevations, not from point lookups
        final CompoundElevationModel own = new CompoundElevationModel();
        own.addElevationModel(constant(40, 50, 0, 20, 2001, 100));
        final Earth globe = new Earth();
        globe.setElevationModel(own);
        LocalDemTerrain.addTo(globe, constant(45, 46, 10, 11, 11, 700));

        final Sector sector = Sector.fromDegrees(45.2, 45.8, 9.0, 10.8);
        final List<LatLon> locations = Arrays.asList(LatLon.fromDegrees(45.5, 10.5), LatLon.fromDegrees(45.5, 9.5));
        final double[] heights = new double[2];
        globe.getElevationModel().getElevations(sector, locations, 1.0e-6, heights);
        assertEquals("inside the local DEM", 700, heights[0], 1e-3);
        assertEquals("outside it", 100, heights[1], 1e-3);
    }

    @Test
    public void testInterruptedLoadGivesNothing() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        try {
            assertTrue(new java.io.File(folder, "a.tif").createNewFile());
            Thread.currentThread().interrupt();
            assertNull(LocalDemTerrain.load(folder));
        } finally {
            Thread.interrupted();
            new java.io.File(folder, "a.tif").delete();
            folder.delete();
        }
    }

    @Test
    public void testUnusableFilesGiveNoTerrain() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final java.io.File notATiff = new java.io.File(folder, "readme.tif");
        try {
            java.nio.file.Files.write(notATiff.toPath(), "not a GeoTIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            assertNull(LocalDemTerrain.load(folder));
            assertTrue("no reader keeps the file open", notATiff.delete());
        } finally {
            notATiff.delete();
            folder.delete();
        }
    }

    /**
     * Writes a 20 x 20 GeoTIFF DEM of 0.05 degree pixels from the given north-west corner, of constant height.
     */
    private static java.io.File writeDem(final java.io.File folder, final String name, final double west,
                                         final double north, final float height) throws Exception {
        final org.esa.snap.core.datamodel.Product product = new org.esa.snap.core.datamodel.Product(name, "DEM", 20, 20);
        product.setSceneGeoCoding(new org.esa.snap.core.datamodel.CrsGeoCoding(
                org.geotools.referencing.crs.DefaultGeographicCRS.WGS84, 20, 20, west, north, 0.05, 0.05, 0.0, 0.0));
        final org.esa.snap.core.datamodel.Band band =
                product.addBand("height", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32);
        final float[] heights = new float[400];
        Arrays.fill(heights, height);
        band.setRasterData(org.esa.snap.core.datamodel.ProductData.createInstance(heights));
        final java.io.File file = new java.io.File(folder, name + ".tif");
        org.esa.snap.core.dataio.ProductIO.writeProduct(product, file, "GeoTIFF", false);
        product.dispose();
        return file;
    }

    private static void deleteAll(final java.io.File folder) {
        final java.io.File[] files = folder.listFiles();
        if (files != null) {
            for (java.io.File file : files) {
                file.delete();
            }
        }
        folder.delete();
    }

    @Test
    public void testGeoTiffsBecomeTerrainAndAreClosed() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        try {
            final java.io.File a = writeDem(folder, "a", 10.0, 46.0, 500f);
            final java.io.File b = writeDem(folder, "b", 20.0, 46.0, 900f);

            final LocalElevationModel model = LocalDemTerrain.load(folder);

            assertEquals(500, elevation(model, 45.5, 10.5), 1e-3);
            assertEquals(900, elevation(model, 45.5, 20.5), 1e-3);
            // both reads of each file closed it (Windows keeps open files locked)
            assertTrue(a.delete());
            assertTrue(b.delete());
        } finally {
            deleteAll(folder);
        }
    }

    @Test
    public void testFilesNearestTheViewAreUsed() {
        final List<java.io.File> files = Arrays.asList(new java.io.File("far"), new java.io.File("near"),
                                                       new java.io.File("across"));
        final List<double[]> bounds = Arrays.asList(new double[]{0, 1, 0, 1}, new double[]{45, 46, 10, 11},
                                                    new double[]{45, 46, -180, -179});
        final List<java.io.File> nearest = LocalDemTerrain.nearest(files, bounds, LatLon.fromDegrees(45.5, 12), 1);
        assertEquals(Arrays.asList(new java.io.File("near")), nearest);
        // across the antimeridian: -179.5 is 1 degree from 179.5
        assertEquals(Arrays.asList(new java.io.File("across")),
                     LocalDemTerrain.nearest(files, bounds, LatLon.fromDegrees(45.5, 179.5), 1));
        // few enough files: all of them
        assertEquals(files, LocalDemTerrain.nearest(files, bounds, null, 3));
    }

    @Test
    public void testSamplesPerFileWithinTheMemoryBudget() {
        final java.util.function.LongSupplier original = LocalDemTerrain.maxHeap;
        LocalDemTerrain.maxHeap = () -> 8L << 30;
        try {
            assertEquals(LocalDemTerrain.MAX_SAMPLES, LocalDemTerrain.samplesPerFile(1));
            assertEquals(LocalDemTerrain.MAX_SAMPLES, LocalDemTerrain.samplesPerFile(32));
            assertEquals(LocalDemTerrain.MIN_SAMPLES, LocalDemTerrain.samplesPerFile(LocalDemTerrain.maxFiles()));
            for (int files : new int[]{1, 33, 100, LocalDemTerrain.maxFiles()}) {
                final long samples = LocalDemTerrain.samplesPerFile(files);
                assertTrue(files + " files", files * samples * samples * Float.BYTES <= LocalDemTerrain.MAX_BYTES);
            }
        } finally {
            LocalDemTerrain.maxHeap = original;
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testCoarseBudgetFollowsTheHeap() {
        final java.util.function.LongSupplier original = LocalDemTerrain.maxHeap;
        try {
            // a large heap: the fixed maximum, 512 files of 256 x 256 samples
            LocalDemTerrain.maxHeap = () -> 8L << 30;
            assertEquals(LocalDemTerrain.MAX_BYTES, LocalDemTerrain.coarseBudget());
            assertEquals(512, LocalDemTerrain.maxFiles());

            // a 1 GB heap: a thirty-second of it, and fewer files at the smallest sampling
            LocalDemTerrain.maxHeap = () -> 1L << 30;
            assertEquals(32L << 20, LocalDemTerrain.coarseBudget());
            assertEquals(128, LocalDemTerrain.maxFiles());
            for (int files : new int[]{1, 10, 64, LocalDemTerrain.maxFiles()}) {
                final long samples = LocalDemTerrain.samplesPerFile(files);
                assertTrue(files + " files", files * samples * samples * Float.BYTES <= LocalDemTerrain.coarseBudget());
            }
            assertEquals(LocalDemTerrain.MIN_SAMPLES, LocalDemTerrain.samplesPerFile(LocalDemTerrain.maxFiles()));

            // a tiny heap still takes one file
            LocalDemTerrain.maxHeap = () -> 4L << 20;
            assertEquals(1, LocalDemTerrain.maxFiles());
        } finally {
            LocalDemTerrain.maxHeap = original;
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testTheSameTileAtTwoResolutionsIsUsedOnceAtTheFinest() throws Exception {
        // SNAP's DEM folder holds a 30 m and a 90 m folder: the same tile may be in both. Here the 90 m folder sorts
        // first, so that the path order does not pick the finest by chance.
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final java.io.File coarse = new java.io.File(folder, "a 90m");
        final java.io.File fine = new java.io.File(folder, "b 30m");
        final java.io.File srtm = new java.io.File(folder, "c srtm");
        assertTrue(coarse.mkdir() && fine.mkdir() && srtm.mkdir());
        try {
            final java.io.File n45Coarse = new java.io.File(coarse, "Copernicus_DSM_COG_30_N45_00_E006_00_DEM.tif");
            final java.io.File n45Fine = new java.io.File(fine, "Copernicus_DSM_COG_10_N45_00_E006_00_DEM.tif");
            final java.io.File n46Coarse = new java.io.File(coarse, "Copernicus_DSM_COG_30_N46_00_E006_00_DEM.tif");
            // the DGED name of a 30 m tile beside its COG name: the same tile and resolution, the first by path kept
            final java.io.File n47Dged = new java.io.File(fine, "Copernicus_DSM_10_N47_00_E006_00_DEM.tif");
            final java.io.File n47Cog = new java.io.File(fine, "Copernicus_DSM_COG_10_N47_00_E006_00_DEM.tif");
            // SRTM named as its HGT file: 3 arc-seconds lose to 1
            final java.io.File n48Gl3 = new java.io.File(srtm, "N48E006.SRTMGL3.tif");
            final java.io.File n48Gl1 = new java.io.File(srtm, "N48E006.SRTMGL1.tif");
            for (java.io.File file : new java.io.File[]{n45Coarse, n45Fine, n46Coarse, n47Dged, n47Cog, n48Gl3, n48Gl1}) {
                assertTrue(file.createNewFile());
            }

            final LocalDemTerrain.Index index = LocalDemTerrain.scan(folder);

            assertEquals(new java.util.HashSet<>(Arrays.asList(n45Fine, n46Coarse, n47Dged, n48Gl1)),
                         new java.util.HashSet<>(index.files));
            assertEquals("duplicates take no file slot", 4, index.files.size());
            assertEquals(index.files.size(), index.bounds.size());
            assertArrayEquals(new double[]{45, 46, 6, 7}, index.bounds.get(index.files.indexOf(n45Fine)), 0);
            assertEquals("all GeoTIFFs found are counted", 7, index.found);
            // a view over the duplicated tile reads one file, so it gets the whole detail budget
            assertEquals(List.of(n45Fine), LocalDemTerrain.filesFor(Sector.fromDegrees(45.2, 45.8, 6.2, 6.8),
                                                                    index.files, index.bounds));
        } finally {
            for (java.io.File sub : new java.io.File[]{coarse, fine, srtm}) {
                deleteAll(sub);
            }
            folder.delete();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testResolutionFromTileNames() {
        assertEquals(1.0, LocalDemTerrain.resolutionFromName("Copernicus_DSM_COG_10_N45_00_E006_00_DEM.tif"), 0);
        assertEquals(3.0, LocalDemTerrain.resolutionFromName("Copernicus_DSM_COG_30_N45_00_E006_00_DEM.tif"), 0);
        assertEquals(1.0, LocalDemTerrain.resolutionFromName("Copernicus_DSM_10_N45_00_E006_00_DEM.tif"), 0);
        assertEquals(1.0, LocalDemTerrain.resolutionFromName("N45E006.SRTMGL1.tif"), 0);
        assertEquals(3.0, LocalDemTerrain.resolutionFromName("N45E006.SRTMGL3.tif"), 0);
        assertEquals(3.0, LocalDemTerrain.resolutionFromName("srtm_38_03.tif"), 0);
        // a plain HGT name does not say
        assertEquals(Double.POSITIVE_INFINITY, LocalDemTerrain.resolutionFromName("N45E006.tif"), 0);
        assertEquals(Double.POSITIVE_INFINITY, LocalDemTerrain.resolutionFromName("dem.tif"), 0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testReaderThatGivesNoProductIsClosed() throws Exception {
        final org.esa.snap.core.dataio.ProductReaderPlugIn plugIn =
                org.mockito.Mockito.mock(org.esa.snap.core.dataio.ProductReaderPlugIn.class);
        final org.esa.snap.core.dataio.ProductReader reader =
                org.mockito.Mockito.mock(org.esa.snap.core.dataio.ProductReader.class);
        org.mockito.Mockito.when(plugIn.createReaderInstance()).thenReturn(reader);
        final java.io.File file = new java.io.File("dem.tif");
        final Product fallback = new Product("fallback", "T", 1, 1);
        final List<java.io.File> handedOn = new java.util.ArrayList<>();

        // the GeoTIFF reader gives no product: closed, and the file goes to auto-detection
        org.mockito.Mockito.when(reader.readProductNodes(file, null)).thenReturn(null);
        assertSame(fallback, LocalDemTerrain.readDemFile(file, List.of(plugIn).iterator(), f -> {
            handedOn.add(f);
            return fallback;
        }));
        org.mockito.Mockito.verify(reader).close();
        assertEquals(List.of(file), handedOn);

        // it fails: closed as well
        org.mockito.Mockito.reset(reader);
        org.mockito.Mockito.when(reader.readProductNodes(file, null)).thenThrow(new java.io.IOException("broken"));
        assertSame(fallback, LocalDemTerrain.readDemFile(file, List.of(plugIn).iterator(), f -> fallback));
        org.mockito.Mockito.verify(reader).close();

        // it reads the file: kept open for the product
        org.mockito.Mockito.reset(reader);
        final Product read = new Product("read", "T", 1, 1);
        org.mockito.Mockito.when(reader.readProductNodes(file, null)).thenReturn(read);
        assertSame(read, LocalDemTerrain.readDemFile(file, List.of(plugIn).iterator(), f -> fallback));
        org.mockito.Mockito.verify(reader, org.mockito.Mockito.never()).close();
    }

    @Test
    @STTM("SNAP-4380")
    public void testCancelledLoadStopsAlthoughTheReaderSwallowsTheInterrupt() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final LocalDemTerrain.DemReader original = LocalDemTerrain.demReader;
        try {
            writeDem(folder, "a", 10.0, 46.0, 500f);
            writeDem(folder, "b", 20.0, 46.0, 900f);
            writeDem(folder, "c", 11.0, 46.0, 600f);
            final LocalDemTerrain.Index index = LocalDemTerrain.scan(folder);
            final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
            final List<String> reads = new java.util.ArrayList<>();
            LocalDemTerrain.demReader = file -> {
                reads.add(file.getName());
                // cancelled while this file is read
                cancelled.set(true);
                return original.read(file);
            };
            final int used = LocalDemTerrain.load(index, folder, null, 1, model -> { }, cancelled::get);
            assertEquals("stops before the next file", 1, reads.size());
            assertTrue(used <= 1);
        } finally {
            LocalDemTerrain.demReader = original;
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testReloadStopsTheRunningLoadAlthoughTheReaderSwallowsTheInterrupt() throws Exception {
        withDemFolder(folder -> {
            final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
            final LocalDemTerrain.DemReader original = LocalDemTerrain.demReader;
            // the three headers are read for the index, then the coarse read of the first file waits and, when
            // interrupted, goes on waiting, as a reader that swallows the interrupt does
            LocalDemTerrain.demReader = file -> {
                if (reads.incrementAndGet() == 4) {
                    held.countDown();
                    while (true) {
                        try {
                            release.await();
                            break;
                        } catch (InterruptedException e) {
                            // swallowed
                        }
                    }
                }
                return original.read(file);
            };
            LocalDemTerrain.coarseBatch = 1;
            final Earth globe = new Earth();
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.attach(globe,
                    org.mockito.Mockito.mock(gov.nasa.worldwind.WorldWindow.class)));
            try {
                assertTrue("the coarse read started", held.await(10, java.util.concurrent.TimeUnit.SECONDS));
                // local terrain switched off: the running load is superseded
                org.esa.snap.runtime.Config.instance().preferences().putBoolean(
                        org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, false);
                javax.swing.SwingUtilities.invokeAndWait(LocalDemTerrain::reload);
            } finally {
                release.countDown();
            }
            LocalDemTerrain.drainLoader();
            assertEquals("no file read after the one in progress", 4, reads.get());
        });
    }

    @Test
    public void testFolderWithoutDemsIsReported() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final java.util.prefs.Preferences preferences = org.esa.snap.runtime.Config.instance().preferences();
        final String enabled = preferences.get(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, null);
        final String dir = preferences.get(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, null);
        final java.util.function.Consumer<String> original = LocalDemTerrain.noTerrainMessage;
        final java.util.concurrent.BlockingQueue<String> messages = new java.util.concurrent.LinkedBlockingQueue<>();
        LocalDemTerrain.noTerrainMessage = messages::add;
        try {
            preferences.putBoolean(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, true);
            preferences.put(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, folder.getPath());
            final Earth globe = new Earth();
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.attach(globe,
                    org.mockito.Mockito.mock(gov.nasa.worldwind.WorldWindow.class)));

            final String message = messages.poll(30, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(message, message != null && message.contains(folder.getPath()));
            // the globe keeps its own elevations
            assertFalse(globe.getElevationModel() instanceof LocalDemTerrain.LocalFirstElevationModel);
        } finally {
            LocalDemTerrain.noTerrainMessage = original;
            restore(preferences, org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, enabled);
            restore(preferences, org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, dir);
            javax.swing.SwingUtilities.invokeAndWait(LocalDemTerrain::reload);
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFilesForSector() {
        final List<java.io.File> files = Arrays.asList(new java.io.File("a"), new java.io.File("b"),
                                                       new java.io.File("c"), new java.io.File("d"));
        final List<double[]> bounds = Arrays.asList(new double[]{45, 46, 10, 11}, new double[]{45, 46, 11, 12},
                                                    new double[]{46, 47, 10, 11}, new double[]{0, 1, 0, 1});
        // inside one file
        assertEquals(Arrays.asList(new java.io.File("a")),
                     LocalDemTerrain.filesFor(Sector.fromDegrees(45.2, 45.8, 10.2, 10.8), files, bounds));
        // across the border of two
        assertEquals(Arrays.asList(new java.io.File("a"), new java.io.File("b")),
                     LocalDemTerrain.filesFor(Sector.fromDegrees(45.2, 45.8, 10.5, 11.5), files, bounds));
        // three, not the far one
        assertEquals(Arrays.asList(new java.io.File("a"), new java.io.File("b"), new java.io.File("c")),
                     LocalDemTerrain.filesFor(Sector.fromDegrees(45.5, 46.5, 10.5, 11.5), files, bounds));
        // none
        assertEquals(List.of(), LocalDemTerrain.filesFor(Sector.fromDegrees(-10, -9, 50, 51), files, bounds));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDetailSamplesWithinBudget() {
        // a heap large enough for the full budget, whatever the -Xmx of the test JVM
        final java.util.function.LongSupplier original = LocalDemTerrain.maxHeap;
        LocalDemTerrain.maxHeap = () -> 8L << 30;
        try {
            // 4 x 3601^2 x 4 B = 207 MB fits in 256 MB: native resolution
            assertEquals(3601, LocalDemTerrain.detailSamples(3601, 4));
            assertEquals(3601, LocalDemTerrain.detailSamples(3601, 1));
            // 9 files do not: evenly downsampled, within the budget
            final long nine = LocalDemTerrain.detailSamples(3601, 9);
            assertTrue(nine < 3601);
            assertTrue(9 * nine * nine * Float.BYTES <= LocalDemTerrain.DETAIL_MAX_BYTES);
            assertTrue("not needlessly coarse", 9 * (nine + 1) * (nine + 1) * Float.BYTES > LocalDemTerrain.DETAIL_MAX_BYTES);
            for (int count : new int[]{1, 2, 5, 16, 100, 10000}) {
                final long samples = LocalDemTerrain.detailSamples(3601, count);
                assertTrue(count + " files", samples >= 2);
                assertTrue(count + " files", samples <= 3601);
                if (samples > 2) {
                    assertTrue(count + " files", count * samples * samples * Float.BYTES <= LocalDemTerrain.DETAIL_MAX_BYTES);
                }
            }
        } finally {
            LocalDemTerrain.maxHeap = original;
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDetailModelTakesPrecedence() {
        final CompoundElevationModel own = new CompoundElevationModel();
        own.addElevationModel(constant(40, 50, 0, 20, 2001, 100));
        final Earth globe = new Earth();
        globe.setElevationModel(own);
        final LocalElevationModel detail = new LocalDemTerrain.DetailElevationModel();
        LocalDemTerrain.addGrid(detail, DemGridTestAccess.create(45.2, 45.4, 10.2, 10.4, 21, 21, filled(21 * 21, 900)));
        final LocalElevationModel coarse = constant(45, 46, 10, 11, 11, 700);

        // the detail model first: the order of addition does not matter
        LocalDemTerrain.addTo(globe, detail);
        LocalDemTerrain.addTo(globe, coarse);

        assertEquals("inside the detail DEM", 900, globe.getElevation(Angle.fromDegrees(45.3), Angle.fromDegrees(10.3)), 1e-3);
        assertEquals("inside the coarse DEM only", 700, globe.getElevation(Angle.fromDegrees(45.8), Angle.fromDegrees(10.8)), 1e-3);
        assertEquals("elsewhere the globe's own", 100, globe.getElevation(Angle.fromDegrees(48), Angle.fromDegrees(5)), 1e-3);

        // the tessellated surface too
        final List<LatLon> locations = Arrays.asList(LatLon.fromDegrees(45.3, 10.3), LatLon.fromDegrees(45.8, 10.8),
                                                     LatLon.fromDegrees(45.5, 9.5));
        final double[] heights = new double[3];
        globe.getElevationModel().getElevations(Sector.fromDegrees(45.2, 45.9, 9.0, 10.9), locations, 1.0e-6, heights);
        assertEquals(900, heights[0], 1e-3);
        assertEquals(700, heights[1], 1e-3);
        assertEquals(100, heights[2], 1e-3);

        // a replaced detail model: the coarse one shows again
        LocalDemTerrain.removeFrom(globe, detail);
        assertEquals(700, globe.getElevation(Angle.fromDegrees(45.3), Angle.fromDegrees(10.3)), 1e-3);
    }

    private static float[] filled(final int count, final float height) {
        final float[] heights = new float[count];
        Arrays.fill(heights, height);
        return heights;
    }

    @Test
    @STTM("SNAP-4380")
    public void testDetailBudgetFollowsTheHeap() {
        final java.util.function.LongSupplier original = LocalDemTerrain.maxHeap;
        try {
            // a large heap: the full budget, four Copernicus tiles at native resolution
            LocalDemTerrain.maxHeap = () -> 8L << 30;
            assertEquals(LocalDemTerrain.DETAIL_MAX_BYTES, LocalDemTerrain.detailBudget());
            assertEquals(3601, LocalDemTerrain.detailSamples(3601, 4));

            // a 1 GiB heap: a sixteenth, 64 MiB
            LocalDemTerrain.maxHeap = () -> 1L << 30;
            assertEquals(64L << 20, LocalDemTerrain.detailBudget());
            final long samples = LocalDemTerrain.detailSamples(3601, 4);
            assertTrue(samples < 3601);
            assertTrue(4 * samples * samples * Float.BYTES <= 64L << 20);
            assertTrue("not needlessly coarse", 4 * (samples + 1) * (samples + 1) * Float.BYTES > 64L << 20);
            // a small file still at native resolution
            assertEquals(1201, LocalDemTerrain.detailSamples(1201, 4));
        } finally {
            LocalDemTerrain.maxHeap = original;
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDetailSectorAroundTheViewCentre() {
        final Sector small = Sector.fromDegrees(45.2, 45.8, 10.2, 10.8);
        // a nadir view close in: what it shows
        assertEquals(small, LocalDemTerrain.detailSector(LatLon.fromDegrees(45.5, 10.5), small, 50_000));
        assertEquals(small, LocalDemTerrain.detailSector(null, small, Double.NaN));

        // a tilted view sees up to the horizon: 2 degrees around its centre, clipped to what is visible
        final Sector horizon = Sector.fromDegrees(45.0, 60.0, 0.0, 30.0);
        assertEquals(Sector.fromDegrees(45.0, 46.5, 9.5, 11.5),
                     LocalDemTerrain.detailSector(LatLon.fromDegrees(45.5, 10.5), horizon, 50_000));
        assertEquals(Sector.fromDegrees(44.5, 46.5, 9.5, 11.5),
                     LocalDemTerrain.detailSector(LatLon.fromDegrees(45.5, 10.5), null, 50_000));
        // at the edge of the world
        assertEquals(Sector.fromDegrees(89.0, 90.0, 179.0, 180.0),
                     LocalDemTerrain.detailSector(LatLon.fromDegrees(90, 180), null, 50_000));

        // a distant view, or one whose centre is unknown: none
        assertNull(LocalDemTerrain.detailSector(LatLon.fromDegrees(45.5, 10.5), horizon, 2_000_000));
        assertNull(LocalDemTerrain.detailSector(null, horizon, 50_000));
        assertNull(LocalDemTerrain.detailSector(LatLon.fromDegrees(45.5, 10.5), horizon, Double.NaN));
    }

    @Test
    @STTM("SNAP-4380")
    public void testRequestDetailGateDedupeAndStaleResults() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final java.util.prefs.Preferences preferences = org.esa.snap.runtime.Config.instance().preferences();
        final String enabled = preferences.get(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, null);
        final String dir = preferences.get(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, null);
        try {
            // a and c side by side, b far away
            writeDem(folder, "a", 10.0, 46.0, 500f);
            writeDem(folder, "b", 20.0, 46.0, 900f);
            writeDem(folder, "c", 11.0, 46.0, 600f);
            preferences.putBoolean(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, true);
            preferences.put(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, folder.getPath());
            final Earth globe = new Earth();
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.attach(globe,
                    org.mockito.Mockito.mock(gov.nasa.worldwind.WorldWindow.class)));
            // the coarse terrain and the index of the files
            LocalDemTerrain.drainLoader();
            assertEquals(500, globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)), 1e-3);
            final int requests = LocalDemTerrain.getDetailRequests();
            final int installs = LocalDemTerrain.getDetailInstalls();

            final Sector overA = Sector.fromDegrees(45.2, 45.8, 10.2, 10.8);
            final Sector overB = Sector.fromDegrees(45.2, 45.8, 20.2, 20.8);

            // too large a sector: nothing read
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.requestDetail(
                    Sector.fromDegrees(44.0, 47.0, 9.0, 12.0)));
            LocalDemTerrain.drainLoader();
            assertEquals(requests, LocalDemTerrain.getDetailRequests());
            assertNull(LocalDemTerrain.getDetail());

            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.requestDetail(overA));
            LocalDemTerrain.drainLoader();
            assertEquals(requests + 1, LocalDemTerrain.getDetailRequests());
            assertEquals(installs + 1, LocalDemTerrain.getDetailInstalls());
            assertTrue(LocalDemTerrain.getDetail().contains(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)));
            assertEquals(500, globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)), 1e-3);

            // the view moved within the same file: not read again
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.requestDetail(
                    Sector.fromDegrees(45.3, 45.7, 10.3, 10.7)));
            LocalDemTerrain.drainLoader();
            assertEquals(requests + 1, LocalDemTerrain.getDetailRequests());
            assertEquals(installs + 1, LocalDemTerrain.getDetailInstalls());

            // over a and c: the shown model shares a file and stays while the new one is read
            final LocalElevationModel[] during = new LocalElevationModel[1];
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                LocalDemTerrain.requestDetail(Sector.fromDegrees(45.2, 45.8, 10.5, 11.5));
                during[0] = LocalDemTerrain.getDetail();
            });
            assertNotNull("kept while the overlapping model is read", during[0]);
            LocalDemTerrain.drainLoader();
            assertEquals(installs + 2, LocalDemTerrain.getDetailInstalls());
            assertTrue(LocalDemTerrain.getDetail().contains(Angle.fromDegrees(45.5), Angle.fromDegrees(11.5)));

            // B is read to the end, but A is requested before its result reaches the EDT: B's result is stale
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                LocalDemTerrain.requestDetail(overB);
                // no shared file: the shown model goes before the read, so that the two are never held together
                during[0] = LocalDemTerrain.getDetail();
                try {
                    LocalDemTerrain.awaitLoader();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                LocalDemTerrain.requestDetail(overA);
            });
            assertNull("removed before a disjoint read", during[0]);
            LocalDemTerrain.drainLoader();
            assertEquals(requests + 4, LocalDemTerrain.getDetailRequests());
            assertEquals("only A installed", installs + 3, LocalDemTerrain.getDetailInstalls());
            assertTrue(LocalDemTerrain.getDetail().contains(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)));
            assertFalse(LocalDemTerrain.getDetail().contains(Angle.fromDegrees(45.5), Angle.fromDegrees(20.5)));
        } finally {
            restore(preferences, org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, enabled);
            restore(preferences, org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, dir);
            javax.swing.SwingUtilities.invokeAndWait(LocalDemTerrain::reload);
            LocalDemTerrain.drainLoader();
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDetailNoDataFallsThroughToTheCoarseModel() {
        final CompoundElevationModel own = new CompoundElevationModel();
        own.addElevationModel(constant(40, 50, 0, 20, 2001, 100));
        final Earth globe = new Earth();
        globe.setElevationModel(own);
        // a detail DEM with a hole in the middle (e.g. a no-data void)
        final int size = 21;
        final float[] heights = filled(size * size, 900);
        for (int row = 7; row <= 13; row++) {
            for (int col = 7; col <= 13; col++) {
                heights[row * size + col] = Float.NaN;
            }
        }
        final LocalElevationModel detail = new LocalDemTerrain.DetailElevationModel();
        LocalDemTerrain.addGrid(detail, DemGridTestAccess.create(45.2, 45.4, 10.2, 10.4, size, size, heights));
        LocalDemTerrain.addTo(globe, constant(45, 46, 10, 11, 11, 700));
        LocalDemTerrain.addTo(globe, detail);

        // the hole shows the coarse local DEM: not 0 m, not WorldWind's own elevations
        assertEquals(700, globe.getElevation(Angle.fromDegrees(45.3), Angle.fromDegrees(10.3)), 1e-3);
        assertEquals(900, globe.getElevation(Angle.fromDegrees(45.21), Angle.fromDegrees(10.21)), 1e-3);

        final List<LatLon> locations = Arrays.asList(LatLon.fromDegrees(45.3, 10.3), LatLon.fromDegrees(45.21, 10.21));
        final double[] elevations = new double[2];
        globe.getElevationModel().getElevations(Sector.fromDegrees(45.2, 45.4, 10.2, 10.4), locations, 1.0e-6,
                                                elevations);
        assertEquals(700, elevations[0], 1e-3);
        assertEquals(900, elevations[1], 1e-3);
    }

    /**
     * Reads DEM files as SNAP does, but holds the reads of the files named in {@code held} (by file name) until
     * {@code release} is counted down; an interrupted wait fails the read, as an interrupted file read does.
     */
    private static LocalDemTerrain.DemReader holding(final java.util.Set<String> held,
                                                     final java.util.concurrent.CountDownLatch release,
                                                     final java.util.concurrent.atomic.AtomicInteger heldReads) {
        final LocalDemTerrain.DemReader original = LocalDemTerrain.demReader;
        return file -> {
            if (held.contains(file.getName())) {
                heldReads.incrementAndGet();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new java.io.InterruptedIOException("held read interrupted");
                }
            }
            return original.read(file);
        };
    }

    private static boolean await(final java.util.function.BooleanSupplier condition) throws Exception {
        final long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            final boolean[] met = new boolean[1];
            javax.swing.SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            if (met[0]) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    private interface ThrowingConsumer<T> {
        void accept(T value) throws Exception;
    }

    /**
     * Runs {@code body} with the local DEM folder set to a new folder holding DEMs a (10..11E), b (20..21E) and
     * c (11..12E), restoring the preferences, the reader and the loader afterwards.
     */
    private static void withDemFolder(final ThrowingConsumer<java.io.File> body) throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final java.util.prefs.Preferences preferences = org.esa.snap.runtime.Config.instance().preferences();
        final String enabled = preferences.get(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, null);
        final String dir = preferences.get(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, null);
        final LocalDemTerrain.DemReader reader = LocalDemTerrain.demReader;
        final int batch = LocalDemTerrain.coarseBatch;
        try {
            writeDem(folder, "a", 10.0, 46.0, 500f);
            writeDem(folder, "b", 20.0, 46.0, 900f);
            writeDem(folder, "c", 11.0, 46.0, 600f);
            preferences.putBoolean(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, true);
            preferences.put(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, folder.getPath());
            body.accept(folder);
        } finally {
            LocalDemTerrain.demReader = reader;
            LocalDemTerrain.coarseBatch = batch;
            restore(preferences, org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, enabled);
            restore(preferences, org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, dir);
            javax.swing.SwingUtilities.invokeAndWait(LocalDemTerrain::reload);
            LocalDemTerrain.drainLoader();
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testIndexAndFirstFilesArePublishedBeforeTheCoarseLoadEnds() throws Exception {
        withDemFolder(folder -> {
            final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicInteger heldReads = new java.util.concurrent.atomic.AtomicInteger();
            // the coarse read of b takes long (a slow disk, or one of hundreds of files); its header read passes
            final java.util.concurrent.atomic.AtomicInteger readsOfB = new java.util.concurrent.atomic.AtomicInteger();
            final LocalDemTerrain.DemReader original = LocalDemTerrain.demReader;
            final LocalDemTerrain.DemReader holdB = holding(java.util.Set.of("b.tif"), release, heldReads);
            LocalDemTerrain.demReader = file -> {
                if (file.getName().equals("b.tif") && readsOfB.incrementAndGet() == 1) {
                    return original.read(file);
                }
                return holdB.read(file);
            };
            LocalDemTerrain.coarseBatch = 1;
            final Earth globe = new Earth();
            try {
                javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.attach(globe,
                        org.mockito.Mockito.mock(gov.nasa.worldwind.WorldWindow.class)));
                assertTrue("the index arrives while the coarse load runs",
                           await(() -> LocalDemTerrain.getIndexFiles().size() == 3));
                assertTrue("files read so far are shown", await(() -> Math.abs(
                        globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)) - 500) < 1e-3));
                // a is published before b's read starts: wait for it rather than assume it
                assertTrue("b is being read", await(() -> heldReads.get() == 1));

                // detail terrain does not wait for the coarse load
                javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.requestDetail(
                        Sector.fromDegrees(45.2, 45.8, 10.2, 10.8)));
                assertTrue("detail read beside the coarse load", await(() -> LocalDemTerrain.getDetail() != null));
            } finally {
                release.countDown();
            }
            LocalDemTerrain.drainLoader();
            assertEquals(900, globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(20.5)), 1e-3);
            assertEquals(600, globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(11.5)), 1e-3);
        });
    }

    @Test
    @STTM("SNAP-4380")
    public void testRequestForTheShownFilesIsNotReadAgain() throws Exception {
        withDemFolder(folder -> {
            final Earth globe = new Earth();
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.attach(globe,
                    org.mockito.Mockito.mock(gov.nasa.worldwind.WorldWindow.class)));
            LocalDemTerrain.drainLoader();
            final Sector overA = Sector.fromDegrees(45.2, 45.8, 10.2, 10.8);
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.requestDetail(overA));
            LocalDemTerrain.drainLoader();
            final LocalElevationModel shown = LocalDemTerrain.getDetail();
            assertNotNull(shown);
            final int requests = LocalDemTerrain.getDetailRequests();
            final int installs = LocalDemTerrain.getDetailInstalls();

            // the view moves over a and c, and back over a before c has been read
            final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicInteger heldReads = new java.util.concurrent.atomic.AtomicInteger();
            LocalDemTerrain.demReader = holding(java.util.Set.of("c.tif"), release, heldReads);
            try {
                javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.requestDetail(
                        Sector.fromDegrees(45.2, 45.8, 10.5, 11.5)));
                assertTrue(await(() -> heldReads.get() == 1));
                javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.requestDetail(overA));
            } finally {
                release.countDown();
            }
            LocalDemTerrain.drainLoader();
            assertEquals("a is shown already: not read again", requests + 1, LocalDemTerrain.getDetailRequests());
            assertEquals("the read of a and c is dropped", installs, LocalDemTerrain.getDetailInstalls());
            assertSame(shown, LocalDemTerrain.getDetail());
        });
    }

    @Test
    @STTM("SNAP-4380")
    public void testDetailIsReleasedWhenTheWatchedViewCloses() throws Exception {
        withDemFolder(folder -> {
            final Earth globe = new Earth();
            final gov.nasa.worldwind.WorldWindow wwd = org.mockito.Mockito.mock(gov.nasa.worldwind.WorldWindow.class);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                LocalDemTerrain.attach(globe, wwd);
                LocalDemTerrain.watchForDetail(wwd);
            });
            LocalDemTerrain.drainLoader();
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.requestDetail(
                    Sector.fromDegrees(45.2, 45.8, 10.2, 10.8)));
            LocalDemTerrain.drainLoader();
            assertNotNull(LocalDemTerrain.getDetail());

            // the Analysis View closes: its native-resolution heights (up to 256 MiB) go with it
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.unwatch(wwd));
            assertNull(LocalDemTerrain.getDetail());
            org.mockito.Mockito.verify(wwd).removeRenderingListener(org.mockito.ArgumentMatchers.any());
            // the coarse terrain stays for the World View
            assertEquals(500, globe.getElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(10.5)), 1e-3);
        });
    }

    @Test
    @STTM("SNAP-4380")
    public void testFilesThatFailAreReportedAsFailed() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final java.util.prefs.Preferences preferences = org.esa.snap.runtime.Config.instance().preferences();
        final String enabled = preferences.get(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, null);
        final String dir = preferences.get(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, null);
        final java.util.function.Consumer<String> original = LocalDemTerrain.noTerrainMessage;
        final java.util.concurrent.BlockingQueue<String> messages = new java.util.concurrent.LinkedBlockingQueue<>();
        LocalDemTerrain.noTerrainMessage = messages::add;
        try {
            java.nio.file.Files.write(new java.io.File(folder, "readme.tif").toPath(),
                                      "not a GeoTIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            preferences.putBoolean(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, true);
            preferences.put(org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, folder.getPath());
            javax.swing.SwingUtilities.invokeAndWait(() -> LocalDemTerrain.attach(new Earth(),
                    org.mockito.Mockito.mock(gov.nasa.worldwind.WorldWindow.class)));

            final String message = messages.poll(30, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(message);
            // found, but not usable: not "no DEM GeoTIFFs were found"
            assertTrue(message, message.contains("1 GeoTIFF") && message.contains("could not be used"));
        } finally {
            LocalDemTerrain.noTerrainMessage = original;
            restore(preferences, org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM, enabled);
            restore(preferences, org.esa.snap.worldwind.preferences.WorldWindPreferences.LOCAL_DEM_DIR, dir);
            javax.swing.SwingUtilities.invokeAndWait(LocalDemTerrain::reload);
            LocalDemTerrain.drainLoader();
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testBoundsFromTileNames() {
        // Copernicus 30 m and 90 m: 1 x 1 degree from the south-west corner in the name
        assertArrayEquals(new double[]{45, 46, 6, 7},
                          LocalDemTerrain.boundsFromName("Copernicus_DSM_COG_10_N45_00_E006_00_DEM.tif"), 0);
        assertArrayEquals(new double[]{-10, -9, -71, -70},
                          LocalDemTerrain.boundsFromName("Copernicus_DSM_COG_30_S10_00_W071_00_DEM.tif"), 0);
        // SRTM 1 arc-second tiles named as their HGT files
        assertArrayEquals(new double[]{45, 46, 6, 7}, LocalDemTerrain.boundsFromName("N45E006.tif"), 0);
        assertArrayEquals(new double[]{-1, 0, -180, -179}, LocalDemTerrain.boundsFromName("s01w180.tif"), 0);
        // CGIAR SRTM 3 arc-second: 5 x 5 degrees, column 1 from 180 W, row 1 from 60 N
        assertArrayEquals(new double[]{45, 50, 5, 10}, LocalDemTerrain.boundsFromName("srtm_38_03.tif"), 0);
        // names that encode no bounds, or impossible ones
        assertNull(LocalDemTerrain.boundsFromName("dem.tif"));
        assertNull(LocalDemTerrain.boundsFromName("N95E006.tif"));
        assertNull(LocalDemTerrain.boundsFromName("Copernicus_DSM_COG_10_N45_00_E186_00_DEM.tif"));
        assertNull(LocalDemTerrain.boundsFromName("srtm_73_03.tif"));
        assertNull(LocalDemTerrain.boundsFromName("N45E006_clipped.tif"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testNamedTilesAreIndexedWithoutBeingOpened() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final LocalDemTerrain.DemReader original = LocalDemTerrain.demReader;
        final List<String> opened = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        final List<Integer> publishedSizes = new java.util.ArrayList<>();
        final List<Integer> openedAtPublish = new java.util.ArrayList<>();
        try {
            // many Copernicus tiles (empty: opening one would fail) and two DEMs whose names say nothing
            for (int lat = 40; lat < 50; lat++) {
                for (int lon = 0; lon < 5; lon++) {
                    assertTrue(new java.io.File(folder, String.format(java.util.Locale.ENGLISH,
                            "Copernicus_DSM_COG_10_N%02d_00_E%03d_00_DEM.tif", lat, lon)).createNewFile());
                }
            }
            writeDem(folder, "unnamed_a", 10.0, 46.0, 500f);
            writeDem(folder, "unnamed_b", 20.0, 46.0, 900f);
            LocalDemTerrain.demReader = file -> {
                opened.add(file.getName());
                return original.read(file);
            };

            final LocalDemTerrain.Index index = LocalDemTerrain.scan(folder, partial -> {
                publishedSizes.add(partial.files.size());
                openedAtPublish.add(opened.size());
            });

            assertEquals("only the files whose names give no bounds are opened",
                         Arrays.asList("unnamed_a.tif", "unnamed_b.tif"), opened);
            assertEquals(52, index.found);
            assertEquals(52, index.files.size());
            assertFalse("published as it is built", publishedSizes.isEmpty());
            assertEquals("the named tiles are published before any header is read", 50, (int) publishedSizes.get(0));
            assertEquals(0, (int) openedAtPublish.get(0));
            final int n45e003 = index.files.indexOf(new java.io.File(folder, "Copernicus_DSM_COG_10_N45_00_E003_00_DEM.tif"));
            assertArrayEquals(new double[]{45, 46, 3, 4}, index.bounds.get(n45e003), 0);
            final int a = index.files.indexOf(new java.io.File(folder, "unnamed_a.tif"));
            assertArrayEquals(new double[]{45, 46, 10, 11}, index.bounds.get(a), 1e-9);
        } finally {
            LocalDemTerrain.demReader = original;
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testHeadersArePublishedInBatches() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final List<Integer> publishedSizes = new java.util.ArrayList<>();
        try {
            final int count = LocalDemTerrain.INDEX_PUBLISH_EVERY + 2;
            for (int i = 0; i < count; i++) {
                writeDem(folder, "dem" + (100 + i), -170.0 + 2 * i, 46.0, 500f);
            }
            final LocalDemTerrain.Index index = LocalDemTerrain.scan(folder, partial -> publishedSizes.add(partial.files.size()));
            assertEquals(count, index.files.size());
            assertTrue(publishedSizes.toString(), publishedSizes.contains(LocalDemTerrain.INDEX_PUBLISH_EVERY));
        } finally {
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDetailLoadStopsWhenSupersededAlthoughTheReaderSwallowsTheInterrupt() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final LocalDemTerrain.DemReader original = LocalDemTerrain.demReader;
        try {
            final List<java.io.File> files = List.of(writeDem(folder, "a", 10.0, 46.0, 500f),
                                                     writeDem(folder, "b", 11.0, 46.0, 600f),
                                                     writeDem(folder, "c", 12.0, 46.0, 700f));
            final java.util.concurrent.atomic.AtomicBoolean superseded = new java.util.concurrent.atomic.AtomicBoolean();
            final List<String> reads = new java.util.ArrayList<>();
            // a newer request comes in while the first file is read; the reader swallows the interrupt
            LocalDemTerrain.demReader = file -> {
                reads.add(file.getName());
                superseded.set(true);
                return original.read(file);
            };
            assertNull(LocalDemTerrain.loadDetail(files, LocalDemTerrain.detailBudget(), java.util.Collections.emptyMap(),
                                                  superseded::get));
            assertEquals("stops before the next file", 1, reads.size());
        } finally {
            LocalDemTerrain.demReader = original;
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testReaderWhoseCloseFailsStillHandsTheFileOn() throws Exception {
        final org.esa.snap.core.dataio.ProductReaderPlugIn plugIn =
                org.mockito.Mockito.mock(org.esa.snap.core.dataio.ProductReaderPlugIn.class);
        final org.esa.snap.core.dataio.ProductReader reader =
                org.mockito.Mockito.mock(org.esa.snap.core.dataio.ProductReader.class);
        org.mockito.Mockito.when(plugIn.createReaderInstance()).thenReturn(reader);
        final java.io.File file = new java.io.File("dem.tif");
        final Product fallback = new Product("fallback", "T", 1, 1);
        org.mockito.Mockito.when(reader.readProductNodes(file, null)).thenThrow(new java.io.IOException("broken"));
        org.mockito.Mockito.doThrow(new java.io.IOException("close failed")).when(reader).close();

        assertSame(fallback, LocalDemTerrain.readDemFile(file, List.of(plugIn).iterator(), f -> fallback));

        org.mockito.Mockito.reset(reader);
        org.mockito.Mockito.when(reader.readProductNodes(file, null)).thenReturn(null);
        org.mockito.Mockito.doThrow(new IllegalStateException("close failed")).when(reader).close();
        assertSame(fallback, LocalDemTerrain.readDemFile(file, List.of(plugIn).iterator(), f -> fallback));
    }

    @Test
    @STTM("SNAP-4380")
    public void testUnreadableFinerDuplicateFallsBackToTheCoarser() throws Exception {
        // a 30 m tile whose download broke off beside the complete 90 m tile
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final java.io.File coarseFolder = new java.io.File(folder, "90m");
        final java.io.File fineFolder = new java.io.File(folder, "30m");
        assertTrue(coarseFolder.mkdir() && fineFolder.mkdir());
        try {
            final java.io.File coarse = writeDem(coarseFolder, "Copernicus_DSM_COG_30_N45_00_E006_00_DEM", 6.0, 46.0, 700f);
            final java.io.File fine = new java.io.File(fineFolder, "Copernicus_DSM_COG_10_N45_00_E006_00_DEM.tif");
            java.nio.file.Files.write(fine.toPath(), "II*\0 partial download".getBytes(java.nio.charset.StandardCharsets.US_ASCII));

            final LocalDemTerrain.Index index = LocalDemTerrain.scan(folder);
            assertEquals("the finest is indexed", List.of(fine), index.files);
            assertEquals(List.of(coarse), index.fallbacks.get(fine));

            final LocalElevationModel model = LocalDemTerrain.load(index, folder, null);
            assertNotNull("the coarse tile is read instead", model);
            assertEquals(700, model.getUnmappedElevation(Angle.fromDegrees(45.5), Angle.fromDegrees(6.5)), 1e-3);

            final LocalDemTerrain.DetailElevationModel detail = LocalDemTerrain.loadDetail(
                    index.files, LocalDemTerrain.detailBudget(), index.fallbacks, () -> false);
            assertNotNull("detail terrain too", detail);
        } finally {
            deleteAll(fineFolder);
            deleteAll(coarseFolder);
            folder.delete();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testHeaderScanStopsWhenCancelled() throws Exception {
        final java.io.File folder = java.nio.file.Files.createTempDirectory("dem").toFile();
        final LocalDemTerrain.DemReader original = LocalDemTerrain.demReader;
        try {
            for (int i = 0; i < 4; i++) {
                writeDem(folder, "dem" + i, 10.0 + i, 46.0, 500f);
            }
            final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
            final List<String> reads = new java.util.ArrayList<>();
            LocalDemTerrain.demReader = file -> {
                reads.add(file.getName());
                cancelled.set(true);
                return original.read(file);
            };
            assertNull("superseded", LocalDemTerrain.scan(folder, index -> { }, cancelled::get));
            assertEquals("stops before the next header", 1, reads.size());
        } finally {
            LocalDemTerrain.demReader = original;
            deleteAll(folder);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFallbacksAreNotTriedOnceCancelled() throws Exception {
        final LocalDemTerrain.DemReader original = LocalDemTerrain.demReader;
        try {
            final java.io.File fine = new java.io.File("fine_DEM.tif");
            final java.io.File coarse = new java.io.File("coarse_DEM.tif");
            final java.io.File coarser = new java.io.File("coarser_DEM.tif");
            final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
            final List<String> reads = new java.util.ArrayList<>();
            // a reader that swallows the interrupt of a reload: only the cancelled supplier tells
            LocalDemTerrain.demReader = file -> {
                reads.add(file.getName());
                cancelled.set(true);
                throw new java.io.IOException("unreadable");
            };
            assertNull(LocalDemTerrain.readGrid(fine, java.util.Map.of(fine, List.of(coarse, coarser)),
                                                product -> null, "terrain", cancelled::get));
            assertEquals("no fallback once superseded", List.of("fine_DEM.tif"), reads);

            reads.clear();
            assertNull(LocalDemTerrain.readGrid(fine, java.util.Map.of(fine, List.of(coarse, coarser)),
                                                product -> null, "terrain", () -> false));
            assertEquals("all tried otherwise", 3, reads.size());
        } finally {
            LocalDemTerrain.demReader = original;
        }
    }

    private static void restore(final java.util.prefs.Preferences preferences, final String key, final String value) {
        if (value == null) {
            preferences.remove(key);
        } else {
            preferences.put(key, value);
        }
    }
}
