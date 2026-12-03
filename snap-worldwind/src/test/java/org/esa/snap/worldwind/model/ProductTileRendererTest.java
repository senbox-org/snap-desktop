package org.esa.snap.worldwind.model;

import com.bc.ceres.annotation.STTM;
import com.bc.ceres.multilevel.MultiLevelModel;
import com.bc.ceres.multilevel.MultiLevelSource;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.datamodel.TiePointGeoCoding;
import org.esa.snap.core.datamodel.TiePointGrid;
import org.esa.snap.core.datamodel.VirtualBand;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.spy;

public class ProductTileRendererTest {

    /**
     * A 200 x 100 map-projected product from lon 10..12, lat 51..50, whose band holds the given expression.
     */
    private static Band createMapProduct(final String expression, final double max) throws Exception {
        final Product product = new Product("map", "TEST", 200, 100);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 10.0, 51.0,
                                                   0.01, 0.01, 0.0, 0.0));
        return addBand(product, expression, max);
    }

    private static Band addBand(final Product product, final String expression, final double max) {
        final VirtualBand band = new VirtualBand("v", ProductData.TYPE_FLOAT32, product.getSceneRasterWidth(),
                                                 product.getSceneRasterHeight(), expression);
        product.addBand(band);
        band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, max)));
        return band;
    }

    private static final double ANGLE = Math.toRadians(30);

    /**
     * Pixel to geo-position of a rotated swath: 0.01 degrees per pixel, rotated by 30 degrees.
     */
    private static GeoPos swathGeoPos(final double x, final double y) {
        final double lon = 20 + 0.01 * (x * Math.cos(ANGLE) + y * Math.sin(ANGLE));
        final double lat = 50 - 0.01 * (-x * Math.sin(ANGLE) + y * Math.cos(ANGLE));
        return new GeoPos(lat, lon);
    }

    private static Band createSwathProduct(final String expression, final double max) {
        final int w = 200, h = 100, step = 20;
        final Product product = new Product("swath", "TEST", w, h);
        final int gw = w / step + 1, gh = h / step + 1;
        final float[] lats = new float[gw * gh];
        final float[] lons = new float[gw * gh];
        for (int j = 0; j < gh; j++) {
            for (int i = 0; i < gw; i++) {
                final GeoPos pos = swathGeoPos(i * step, j * step);
                lats[j * gw + i] = (float) pos.lat;
                lons[j * gw + i] = (float) pos.lon;
            }
        }
        final TiePointGrid latGrid = new TiePointGrid("lat", gw, gh, 0, 0, step, step, lats);
        final TiePointGrid lonGrid = new TiePointGrid("lon", gw, gh, 0, 0, step, step, lons);
        product.addTiePointGrid(latGrid);
        product.addTiePointGrid(lonGrid);
        product.setSceneGeoCoding(new TiePointGeoCoding(latGrid, lonGrid));
        return addBand(product, expression, max);
    }

    private static ProductTileRenderer renderer(final Band band) {
        return new ProductTileRenderer(new RasterDataNode[]{band}, band.getImageInfo());
    }

    /**
     * The tile pixel that contains a geo-position.
     */
    private static Color colourAt(final BufferedImage tile, final GeoBounds bounds, final double lat, final double lon) {
        final int x = (int) ((lon - bounds.minLon) / (bounds.maxLon - bounds.minLon) * tile.getWidth());
        final int y = (int) ((bounds.maxLat - lat) / (bounds.maxLat - bounds.minLat) * tile.getHeight());
        return new Color(tile.getRGB(x, y), true);
    }

    private static BufferedImage render(final ProductTileRenderer renderer, final GeoBounds b, final int size) {
        return renderer.render(b.minLat, b.maxLat, b.minLon, b.maxLon, size, size);
    }

    @Test
    public void testMapProductColoursFollowTheColumns() throws Exception {
        final Band band = createMapProduct("X", 200);
        final GeoBounds bounds = new GeoBounds(50, 51, 10, 12);

        final BufferedImage tile = render(renderer(band), bounds, 256);

        assertNotNull(tile);
        // lon 10.5 is column 50, lon 11.5 column 150
        final Color west = colourAt(tile, bounds, 50.5, 10.505);
        final Color east = colourAt(tile, bounds, 50.5, 11.505);
        assertEquals(255, west.getAlpha());
        assertEquals(50.5 / 200 * 255, west.getRed(), 4);
        assertEquals(150.5 / 200 * 255, east.getRed(), 4);
    }

    @Test
    public void testNorthIsUp() throws Exception {
        // raster line 0 is the northern edge of the product
        final Band band = createMapProduct("Y", 100);
        final GeoBounds bounds = new GeoBounds(50, 51, 10, 12);

        final BufferedImage tile = render(renderer(band), bounds, 256);

        assertTrue(colourAt(tile, bounds, 50.95, 11).getRed() < 30);
        assertTrue(colourAt(tile, bounds, 50.05, 11).getRed() > 225);
    }

    @Test
    public void testRotatedSwathIsPlacedThroughItsGeoCoding() {
        final Band band = createSwathProduct("X", 200);
        final ProductTileRenderer renderer = renderer(band);
        final GeoBounds bounds = GeoBounds.of(band);
        assertNotNull(bounds);

        final BufferedImage tile = render(renderer, bounds, 512);
        assertNotNull(tile);

        for (double[] pixel : new double[][]{{150.5, 30.5}, {20.5, 80.5}, {100.5, 50.5}}) {
            final GeoPos pos = swathGeoPos(pixel[0], pixel[1]);
            final Color colour = colourAt(tile, bounds, pos.lat, pos.lon);
            assertEquals("pixel " + pixel[0], 255, colour.getAlpha());
            assertEquals("pixel " + pixel[0], pixel[0] / 200 * 255, colour.getRed(), 8);
        }
        // the bounding box corners are outside the rotated swath
        assertEquals(0, colourAt(tile, bounds, bounds.maxLat - 0.001, bounds.minLon + 0.001).getAlpha());
    }

    @Test
    public void testTileOutsideTheProduct() throws Exception {
        final ProductTileRenderer renderer = renderer(createMapProduct("X", 200));

        assertNull(renderer.render(0, 1, 0, 1, 64, 64));
    }

    @Test
    public void testTileOverlappingTheProductEdgeIsTransparentOutside() throws Exception {
        final ProductTileRenderer renderer = renderer(createMapProduct("X", 200));
        final GeoBounds bounds = new GeoBounds(50, 51, 11, 13);

        final BufferedImage tile = render(renderer, bounds, 128);

        assertNotNull(tile);
        assertEquals(255, colourAt(tile, bounds, 50.5, 11.9).getAlpha());
        assertEquals(0, colourAt(tile, bounds, 50.5, 12.1).getAlpha());
    }

    @Test
    public void testSwathEdgeCellsAreComputedExactly() {
        // a tile mostly outside a swath: grid cells with a node outside the geo-coding are inverted per pixel,
        // so the swath is not cut back to whole grid cells
        final Band band = createSwathProduct("X", 200);
        final ProductTileRenderer renderer = renderer(band);
        final GeoPos inside = swathGeoPos(1.5, 50.5);
        final GeoBounds bounds = new GeoBounds(inside.lat - 0.2, inside.lat + 0.2, inside.lon - 0.2, inside.lon + 0.2);

        final BufferedImage tile = render(renderer, bounds, 256);

        assertNotNull(tile);
        assertEquals(255, colourAt(tile, bounds, inside.lat, inside.lon).getAlpha());
    }

    @Test
    public void testNoDataIsTransparent() throws Exception {
        final Band band = createMapProduct("X < 100 ? NaN : X", 200);
        band.setNoDataValueUsed(true);
        band.setNoDataValue(Double.NaN);
        final GeoBounds bounds = new GeoBounds(50, 51, 10, 12);

        final BufferedImage tile = render(renderer(band), bounds, 128);

        assertEquals(0, colourAt(tile, bounds, 50.5, 10.5).getAlpha());
        assertEquals(255, colourAt(tile, bounds, 50.5, 11.5).getAlpha());
    }

    @Test
    public void testCoarseTilesUseCoarserPyramidLevels() {
        assertEquals(0, ProductTileRenderer.levelForRatio(0.5, 5));
        assertEquals(0, ProductTileRenderer.levelForRatio(1.9, 5));
        assertEquals(1, ProductTileRenderer.levelForRatio(2, 5));
        assertEquals(3, ProductTileRenderer.levelForRatio(9, 5));
        assertEquals(4, ProductTileRenderer.levelForRatio(1000, 5));
        // no ratio means no pixel of the tile has a position: the coarsest level reads the least
        assertEquals(4, ProductTileRenderer.levelForRatio(Double.NaN, 5));
    }

    @Test
    @STTM("SNAP-4380")
    public void testCoarseTileOfASmallProductWithInvalidNodesUsesACoarseLevel() {
        // the product spans 8 x 8 tile pixels and the geo-coding has no positions around it, so no two
        // neighbouring grid nodes are valid; level 0 would read the whole 25000 x 16000 raster
        final MultiLevelSource source = mock(MultiLevelSource.class);
        final MultiLevelModel model = mock(MultiLevelModel.class);
        when(source.getModel()).thenReturn(model);
        when(model.getLevelCount()).thenReturn(12);
        final ProductTileRenderer renderer = spy(new ProductTileRenderer(TileGeometryTest.smallProductGeoCoding(),
                                                                         25000, 16000, source));
        final BufferedImage empty = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
        doReturn(empty).when(renderer).sample(any(), anyInt(), any());

        assertNotNull(renderer.render(47.52, 50.08, 10, 12.56, 256, 256));

        // about 2500 source pixels per tile pixel: level 11
        verify(renderer).sample(any(), eq(11), any());
    }

    @Test
    public void testLargeProductRendersFromACoarseLevel() throws Exception {
        final Product product = new Product("big", "TEST", 8000, 8000);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 8000, 8000, 10.0, 51.0,
                                                   0.0001, 0.0001, 0.0, 0.0));
        final Band band = addBand(product, "X", 8000);
        final ProductTileRenderer renderer = renderer(band);
        assertTrue(renderer.getLevelCount() > 3);

        final GeoBounds bounds = new GeoBounds(50.2, 51, 10, 10.8);
        final BufferedImage tile = render(renderer, bounds, 256);

        assertNotNull(tile);
        assertEquals(4000.0 / 8000 * 255, colourAt(tile, bounds, 50.6, 10.4).getRed(), 4);
    }

    @Test
    public void testNodePositions() {
        assertEquals(1, ProductTileRenderer.nodePositions(1).length);
        final int[] nodes = ProductTileRenderer.nodePositions(512);
        assertEquals(0, nodes[0]);
        assertEquals(16, nodes[1]);
        assertEquals(511, nodes[nodes.length - 1]);
        assertEquals(nodes[nodes.length - 2] + 15, nodes[nodes.length - 1]);
    }

    @Test(expected = IllegalArgumentException.class)
    public void testRasterWithoutGeoCodingIsRejected() {
        final Product product = new Product("p", "TEST", 10, 10);
        final Band band = addBand(product, "X", 10);
        renderer(band);
    }

    @Test
    public void testGeoBounds() throws Exception {
        final Band band = createMapProduct("X", 200);
        final GeoBounds bounds = GeoBounds.of(band);
        assertEquals(50.0, bounds.minLat, 0.011);
        assertEquals(51.0, bounds.maxLat, 0.011);
        assertEquals(10.0, bounds.minLon, 0.011);
        assertEquals(12.0, bounds.maxLon, 0.011);
        // as an arc: 0.01 degrees of longitude at latitude 50.5
        assertEquals(0.01 * Math.cos(Math.toRadians(50.5)), GeoBounds.resolutionDeg(band.getGeoCoding(), 200, 100), 1e-4);

        final GeoBounds crossing = GeoBounds.of(new GeoPos[]{new GeoPos(10, 179), new GeoPos(10, -179),
                new GeoPos(11, -179), new GeoPos(11, 179)});
        assertTrue(crossing.crossesAntimeridian());
    }

    @Test
    @STTM("SNAP-4380")
    public void testBoundsOfARingAroundAPoleIncludeThePole() {
        final GeoPos[] north = new GeoPos[36];
        final GeoPos[] south = new GeoPos[36];
        for (int i = 0; i < 36; i++) {
            north[i] = new GeoPos(80 + (i % 2), -180 + 10 * i);
            south[i] = new GeoPos(-75, 170 - 10 * i);
        }
        final GeoBounds n = GeoBounds.of(north);
        assertEquals(80, n.minLat, 1e-9);
        assertEquals(90, n.maxLat, 1e-9);
        assertEquals(-180, n.minLon, 1e-9);
        assertEquals(180, n.maxLon, 1e-9);
        final GeoBounds s = GeoBounds.of(south);
        assertEquals(-90, s.minLat, 1e-9);
        assertEquals(-75, s.maxLat, 1e-9);

        // crossing the antimeridian without going around the pole keeps the latitudes
        final GeoBounds crossing = GeoBounds.of(new GeoPos[]{new GeoPos(80, 179), new GeoPos(80, -179),
                new GeoPos(81, -179), new GeoPos(81, 179)});
        assertEquals(80, crossing.minLat, 1e-9);
        assertEquals(81, crossing.maxLat, 1e-9);
    }

    @Test
    public void testPyramidLevels() {
        // level 0: 36 degrees over 512 pixels = 0.0703 deg/pixel; 0.01 deg/pixel needs 3 more levels, plus one
        assertEquals(5, GeoBounds.numLevels(0.01, 36, 512, 22));
        assertEquals(22, GeoBounds.numLevels(1e-9, 36, 512, 22));
        assertEquals(1, GeoBounds.numLevels(10, 36, 512, 22));
        assertEquals(10, GeoBounds.numLevels(Double.NaN, 36, 512, 22));
    }

    @Test
    public void testArgbConversion() {
        assertEquals(0xFF102030, ProductTileRenderer.toArgb(new int[]{0x10, 0x20, 0x30}, 3));
        assertEquals(0x80102030, ProductTileRenderer.toArgb(new int[]{0x10, 0x20, 0x30, 0x80}, 4));
        assertEquals(0xFF404040, ProductTileRenderer.toArgb(new int[]{0x40}, 1));
    }

    @Test
    @STTM("SNAP-4380")
    public void testRenderRecordsStages() throws Exception {
        final ProductTileRenderer renderer = renderer(createMapProduct("X", 200));
        final TileStats stats = new TileStats();
        renderer.setStats(stats);

        assertNotNull(render(renderer, new GeoBounds(50, 51, 10, 12), 256));

        assertTrue(stats.getMeanMillis(TileStats.Stage.GEOCODE) > 0);
        assertTrue(stats.getMeanMillis(TileStats.Stage.READ) > 0);
        assertTrue(stats.getMeanMillis(TileStats.Stage.COLOUR) > 0);
        assertEquals(0, stats.getCount("rendered"));
    }

    private static int[] argb(final BufferedImage tile) {
        return tile.getRGB(0, 0, tile.getWidth(), tile.getHeight(), null, 0, tile.getWidth());
    }

    private static long pixelPosCalls(final GeoCoding geoCoding) {
        return mockingDetails(geoCoding).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("getPixelPos")).count();
    }

    @Test
    @STTM("SNAP-4380")
    public void testCachedGeometryGivesIdenticalTile() {
        final Band band = createSwathProduct("X", 200);
        final GeoBounds b = GeoBounds.of(band);
        assertNotNull(b);
        final ProductTileRenderer renderer = new ProductTileRenderer(new RasterDataNode[]{band}, band.getImageInfo(),
                                                                     new TileGeometryCache(1L << 20));
        final TileStats stats = new TileStats();
        renderer.setStats(stats);
        final TileId id = new TileId(5, 7, 9, 256, 256);

        final BufferedImage first = renderer.render(id, b.minLat, b.maxLat, b.minLon, b.maxLon, 256, 256);
        assertEquals(1, stats.getCount("geometryMiss"));
        assertEquals(0, stats.getCount("geometryHit"));
        final BufferedImage second = renderer.render(id, b.minLat, b.maxLat, b.minLon, b.maxLon, 256, 256);

        assertEquals(1, stats.getCount("geometryHit"));
        assertEquals(1, stats.getCount("geometryMiss"));
        assertArrayEquals(argb(first), argb(second));
        // and the same as the uncached rendering
        assertArrayEquals(argb(render(renderer(band), b, 256)), argb(first));
    }

    @Test
    @STTM("SNAP-4380")
    public void testGeocodingCalledOnceForTwoColourings() throws Exception {
        final Product product = new Product("map", "TEST", 200, 100);
        final GeoCoding geoCoding = spy(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 10.0, 51.0,
                                                         0.01, 0.01, 0.0, 0.0));
        product.setSceneGeoCoding(geoCoding);
        final Band band = addBand(product, "X", 200);
        final TileGeometryCache cache = new TileGeometryCache(1L << 20);
        final TileId id = new TileId(4, 2, 3, 128, 128);
        final GeoBounds b = new GeoBounds(50, 51, 10, 12);

        final ProductTileRenderer grey = new ProductTileRenderer(new RasterDataNode[]{band},
                new ImageInfo(new ColorPaletteDef(0, 200)), cache);
        final BufferedImage first = grey.render(id, b.minLat, b.maxLat, b.minLon, b.maxLon, 128, 128);
        final long calls = pixelPosCalls(geoCoding);
        assertTrue(calls > 0);

        final ProductTileRenderer recoloured = new ProductTileRenderer(new RasterDataNode[]{band},
                new ImageInfo(new ColorPaletteDef(0, 50)), cache);
        final BufferedImage second = recoloured.render(id, b.minLat, b.maxLat, b.minLon, b.maxLon, 128, 128);

        assertEquals("no geo-coding for a new colouring", calls, pixelPosCalls(geoCoding));
        assertNotNull(first);
        assertNotNull(second);
        // the same pixels, coloured differently: column 150 is bright in the second, mid-grey in the first
        final Color a = colourAt(first, b, 50.5, 11.505);
        final Color c = colourAt(second, b, 50.5, 11.505);
        assertTrue(a.getRed() + " vs " + c.getRed(), c.getRed() > a.getRed());
    }

    @Test
    @STTM("SNAP-4380")
    public void testTileWithoutDataIsCachedToo() throws Exception {
        final ProductTileRenderer renderer = new ProductTileRenderer(
                new RasterDataNode[]{createMapProduct("X", 200)}, null, new TileGeometryCache(1L << 20));
        final TileStats stats = new TileStats();
        renderer.setStats(stats);
        final TileId id = new TileId(4, 0, 0, 64, 64);

        assertNull(renderer.render(id, 0, 1, 0, 1, 64, 64));
        assertNull(renderer.render(id, 0, 1, 0, 1, 64, 64));
        assertNull(renderer.geometry(id, 0, 1, 0, 1, 64, 64));
        assertEquals(1, stats.getCount("geometryMiss"));
        assertEquals(2, stats.getCount("geometryHit"));
    }

    private static int overviewTiles(final GeoBounds b, final int level) {
        final int[] range = GeoBounds.tileRange(b, 36.0 / (1 << level));
        return (range[1] - range[0] + 1) * (range[3] - range[2] + 1);
    }

    @Test
    @STTM("SNAP-4380")
    public void testOverviewAndEmptyLevelsForTinyAndAntimeridianProducts() {
        final double delta0 = 36.0;
        final int tileSize = 512;

        // 100 km at 45 N, 10 m pixels
        final GeoBounds km100 = new GeoBounds(44.55, 45.45, 10.0, 10.0 + 0.9 / Math.cos(Math.toRadians(45)));
        final int levels100 = GeoBounds.numLevels(1e-4, delta0, tileSize, 22);
        final int overview100 = GeoBounds.overviewLevel(km100, delta0, levels100);
        assertTrue(overview100 >= 0 && overview100 < levels100);
        assertTrue(overviewTiles(km100, overview100) <= 16);
        assertTrue(overviewTiles(km100, overview100) >= 1);
        // the largest such level: one finer has too many tiles
        assertTrue(overview100 == levels100 - 1 || overviewTiles(km100, overview100 + 1) > 16);
        final int empty100 = GeoBounds.emptyLevels(km100, delta0, tileSize);
        assertTrue(empty100 >= 0 && empty100 <= overview100);

        // 10 m x 10 m: a single pixel of a 10 m product
        final GeoBounds m10 = new GeoBounds(45.0, 45.0001, 10.0, 10.00014);
        final int levels10 = GeoBounds.numLevels(1e-4, delta0, tileSize, 22);
        final int overview10 = GeoBounds.overviewLevel(m10, delta0, levels10);
        assertTrue(overview10 >= 0 && overview10 <= levels10 - 1);
        assertEquals("one tile at every level", levels10 - 1, overview10);
        final int empty10 = GeoBounds.emptyLevels(m10, delta0, tileSize);
        assertTrue(empty10 > 0);
        assertTrue(empty10 <= levels10 - 1);
        // WorldWind draws nothing from an empty level, so the first drawn level shows the product at most 4 pixels
        final double spanPixels = 0.00014 * tileSize * (1 << empty10) / delta0;
        assertTrue("spans " + spanPixels, spanPixels >= 4 && spanPixels < 8);

        // crosses the antimeridian: the full longitude range
        final GeoBounds antimeridian = new GeoBounds(60, 70, -180, 180);
        final int overviewAm = GeoBounds.overviewLevel(antimeridian, delta0, 10);
        assertTrue(overviewAm >= 0);
        assertTrue(overviewTiles(antimeridian, overviewAm) <= 16);
        assertEquals(0, GeoBounds.emptyLevels(antimeridian, delta0, tileSize));

        // a point: no span, every level empty but the overview
        final GeoBounds point = new GeoBounds(45, 45, 10, 10);
        assertEquals(9, GeoBounds.overviewLevel(point, delta0, 10));
        assertTrue(GeoBounds.emptyLevels(point, delta0, tileSize) <= 30);
    }

    @Test
    @STTM("SNAP-4380")
    public void testReadBoxIsCappedByTakingACoarserLevel() {
        // the tile asks for level 0, but its pixels spread over the whole 4000 x 4000 raster
        final int size = 4000;
        final GeoCoding geoCoding = new CrsGeoCodingFactory().create(size);
        final MultiLevelSource source = mock(MultiLevelSource.class);
        final MultiLevelModel model = mock(MultiLevelModel.class);
        when(source.getModel()).thenReturn(model);
        when(model.getLevelCount()).thenReturn(8);
        when(model.getScale(anyInt())).thenAnswer(i -> (double) (1 << i.<Integer>getArgument(0)));
        final java.util.List<java.awt.Rectangle> reads = new java.util.ArrayList<>();
        when(source.getImage(anyInt())).thenAnswer(i -> {
            final int levelSize = (int) Math.ceil(size / (double) (1 << i.<Integer>getArgument(0)));
            return new BufferedImage(levelSize, levelSize, BufferedImage.TYPE_BYTE_GRAY) {
                @Override
                public java.awt.image.Raster getData(final java.awt.Rectangle rect) {
                    reads.add(rect);
                    return super.getData(rect);
                }
            };
        });
        final ProductTileRenderer renderer = new ProductTileRenderer(geoCoding, size, size, source);
        final int tileSize = 32;
        final TileGeometry geometry = TileGeometry.compute(geoCoding, size, size, null, 50.6, 51, 10, 10.4,
                                                           tileSize, tileSize);
        assertNotNull(geometry);

        final BufferedImage tile = renderer.sample(geometry, 0, new TileStats());

        assertEquals(1, reads.size());
        final java.awt.Rectangle read = reads.get(0);
        assertTrue("read " + read, (long) read.width * read.height <=
                (long) ProductTileRenderer.MAX_READ_PIXELS_PER_TILE_PIXEL * tileSize * tileSize);
        assertEquals("the tile is still filled", 255, new Color(tile.getRGB(16, 16), true).getAlpha());
    }

    /**
     * A geographic grid of 0.0001 degrees per pixel from 10 E, 51 N.
     */
    private static final class CrsGeoCodingFactory {
        GeoCoding create(final int size) {
            try {
                return new CrsGeoCoding(DefaultGeographicCRS.WGS84, size, size, 10.0, 51.0, 0.0001, 0.0001, 0.0, 0.0);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * A geographic grid of 0.0001 degrees per pixel, rotated by 45 degrees (a swath crossing the meridians at an
     * angle), whose centre pixel is at 51 N, 10.1414 E.
     */
    static GeoCoding rotatedGeoCoding(final int size) {
        final java.awt.geom.AffineTransform imageToMap = new java.awt.geom.AffineTransform();
        imageToMap.translate(10.0, 51.0);
        imageToMap.rotate(Math.toRadians(45));
        imageToMap.scale(0.0001, -0.0001);
        try {
            return new CrsGeoCoding(DefaultGeographicCRS.WGS84, new java.awt.Rectangle(size, size), imageToMap);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Level images of a size x size raster (scale 2^level) that record the level of each read.
     */
    static MultiLevelSource recordingSource(final int size, final java.util.List<Integer> readLevels) {
        final MultiLevelModel model = new com.bc.ceres.multilevel.support.DefaultMultiLevelModel(
                8, new java.awt.geom.AffineTransform(), size, size);
        return new com.bc.ceres.multilevel.support.AbstractMultiLevelSource(model) {
            @Override
            protected java.awt.image.RenderedImage createImage(final int level) {
                final int levelSize = (int) Math.ceil(size / (double) (1 << level));
                return new BufferedImage(levelSize, levelSize, BufferedImage.TYPE_BYTE_GRAY) {
                    @Override
                    public java.awt.image.Raster getData(final java.awt.Rectangle rect) {
                        readLevels.add(level);
                        return super.getData(rect);
                    }
                };
            }
        };
    }

    @Test
    @STTM("SNAP-4380")
    public void testRotatedSwathTileKeepsItsLevel() {
        // 1.9 source pixels per tile pixel: level 0. Rotated by 45 degrees, the box of the read is twice the area the
        // tile covers, which must not push it to a coarser level
        final int size = 2000;
        final GeoCoding geoCoding = rotatedGeoCoding(size);
        final java.util.List<Integer> readLevels = new java.util.ArrayList<>();
        final ProductTileRenderer renderer = new ProductTileRenderer(geoCoding, size, size,
                                                                     recordingSource(size, readLevels));
        final int tileSize = 32;
        final double span = tileSize * 1.9e-4;
        final TileGeometry geometry = TileGeometry.compute(geoCoding, size, size, null, 51 - span / 2, 51 + span / 2,
                                                           10.1414 - span / 2, 10.1414 + span / 2, tileSize, tileSize);
        assertNotNull(geometry);
        assertEquals(0, ProductTileRenderer.levelForRatio(geometry.sourcePixelsPerTilePixel(), 8));

        renderer.sample(geometry, 0, new TileStats());

        assertEquals(java.util.List.of(0), readLevels);
    }

    @Test
    @STTM("SNAP-4380")
    public void testTileWithoutAReadableRegionIsAbsent() {
        // the geometry of a 4000 x 4000 raster, sampled from a raster of 1000 x 1000: no tile pixel falls on it
        final GeoCoding geoCoding = new CrsGeoCodingFactory().create(4000);
        final java.util.List<Integer> readLevels = new java.util.ArrayList<>();
        final ProductTileRenderer renderer = new ProductTileRenderer(geoCoding, 1000, 1000,
                                                                     recordingSource(1000, readLevels));
        final TileGeometry geometry = TileGeometry.compute(geoCoding, 4000, 4000, null, 50.7, 50.75, 10.25, 10.3,
                                                           32, 32);
        assertNotNull(geometry);
        assertNull("absent, not a transparent tile", renderer.sample(geometry, 0, new TileStats()));
        assertTrue(readLevels.isEmpty());
    }

    @Test
    @STTM("SNAP-4380")
    public void testTileWhoseReadFailsIsNotKeptOnDisk() throws Exception {
        final int size = 1000;
        final GeoCoding geoCoding = new CrsGeoCodingFactory().create(size);
        final MultiLevelSource source = mock(MultiLevelSource.class);
        final MultiLevelModel model = mock(MultiLevelModel.class);
        when(source.getModel()).thenReturn(model);
        when(model.getLevelCount()).thenReturn(1);
        when(model.getScale(anyInt())).thenReturn(1.0);
        when(source.getImage(anyInt())).thenReturn(new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY) {
            @Override
            public java.awt.image.Raster getData(final java.awt.Rectangle rect) {
                throw new IllegalStateException("the reader failed");
            }
        });
        final ProductTileRenderer renderer = new ProductTileRenderer(geoCoding, size, size, source);
        final java.nio.file.Path root = java.nio.file.Files.createTempDirectory("failed-read");
        try {
            final TileDiskCache cache = new TileDiskCache(root, 1L << 30, Runnable::run);
            renderer.setDiskCache(cache.bind("p", "i"));
            try {
                renderer.render(new TileId(14, 0, 0, 32, 32), 50.99, 51, 10, 10.01, 32, 32);
                org.junit.Assert.fail("the failure reaches the tiled layer, which retries the tile later");
            } catch (IllegalStateException expected) {
                // the tile is failed, not empty
            }
            assertEquals("nothing kept on disk", 0, cache.size());
        } finally {
            TileDiskCache.clear(root);
            java.nio.file.Files.deleteIfExists(root);
        }
    }
}
