package org.esa.snap.worldwind.model;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class RawTileRendererTest {

    private static final int W = 20;
    private static final int H = 10;

    /**
     * A 20 x 10 product from lon 10..10.2, lat 51..50.9, 0.01 degrees per pixel.
     */
    private static Product createProduct() throws Exception {
        final Product product = new Product("p", "TEST", W, H);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, W, H, 10.0, 51.0,
                                                   0.01, 0.01, 0.0, 0.0));
        return product;
    }

    private static Band addInt16Band(final Product product, final String name, final short[] raw) {
        final Band band = new Band(name, ProductData.TYPE_INT16, W, H);
        band.setRasterData(ProductData.createInstance(raw));
        product.addBand(band);
        return band;
    }

    private static short[] filled(final int value) {
        final short[] raw = new short[W * H];
        java.util.Arrays.fill(raw, (short) value);
        return raw;
    }

    /**
     * The tile index of the pixel at a geo-position, for a tile over lon 10..10.2, lat 50.9..51.
     */
    private static int index(final RawTile tile, final double lat, final double lon) {
        final int x = (int) ((lon - 10.0) / 0.2 * tile.width());
        final int y = (int) ((51.0 - lat) / 0.1 * tile.height());
        return y * tile.width() + x;
    }

    private static RawTile renderProductArea(final RawTileRenderer renderer) {
        return renderer.render(new TileId(9, 1, 2, 40, 20), 50.9, 51.0, 10.0, 10.2, 40, 20);
    }

    @Test
    @STTM("SNAP-4380")
    public void testValuesAreGeophysical() throws Exception {
        final Product product = createProduct();
        final Band band = addInt16Band(product, "scaled", filled(100));
        band.setScalingFactor(0.5);

        final RawTile tile = renderProductArea(new RawTileRenderer(new RasterDataNode[]{band}, null));

        assertNotNull(tile);
        assertEquals(1, tile.bands());
        assertEquals(40, tile.width());
        assertEquals(20, tile.height());
        final int i = index(tile, 50.95, 10.1);
        assertEquals(1f, tile.valid()[i], 0f);
        assertEquals("raw 100 at factor 0.5", 50f, tile.values()[i], 1e-6f);
    }

    @Test
    @STTM("SNAP-4380")
    public void testNoDataGivesZeroValidity() throws Exception {
        final Product product = createProduct();
        // the western half of the raster has no data
        final short[] raw = filled(7);
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W / 2; x++) {
                raw[y * W + x] = -1;
            }
        }
        final Band band = addInt16Band(product, "v", raw);
        band.setNoDataValue(-1);
        band.setNoDataValueUsed(true);

        final RawTile tile = renderProductArea(new RawTileRenderer(new RasterDataNode[]{band}, null));

        final int west = index(tile, 50.95, 10.04);
        final int east = index(tile, 50.95, 10.16);
        assertEquals(0f, tile.valid()[west], 0f);
        assertEquals("values are pre-multiplied by validity", 0f, tile.values()[west], 0f);
        assertEquals(1f, tile.valid()[east], 0f);
        assertEquals(7f, tile.values()[east], 0f);
    }

    @Test
    @STTM("SNAP-4380")
    public void testRgbPixelIsValidOnlyIfAllBandsAre() throws Exception {
        final Product product = createProduct();
        final Band r = addInt16Band(product, "r", filled(1));
        final Band g = addInt16Band(product, "g", filled(2));
        final short[] blue = filled(3);
        blue[5 * W + 15] = -1;
        final Band b = addInt16Band(product, "b", blue);
        b.setNoDataValue(-1);
        b.setNoDataValueUsed(true);

        final RawTile tile = renderProductArea(new RawTileRenderer(new RasterDataNode[]{r, g, b}, null));

        assertEquals(3, tile.bands());
        final int valid = index(tile, 50.925, 10.05);
        assertEquals(1f, tile.valid()[valid], 0f);
        assertEquals(1f, tile.values()[3 * valid], 0f);
        assertEquals(2f, tile.values()[3 * valid + 1], 0f);
        assertEquals(3f, tile.values()[3 * valid + 2], 0f);
        // raster pixel (15, 5): lon 10.15..10.16, lat 50.95..50.94
        final int noBlue = index(tile, 50.945, 10.155);
        assertEquals(0f, tile.valid()[noBlue], 0f);
        assertEquals(0f, tile.values()[3 * noBlue], 0f);
    }

    @Test
    @STTM("SNAP-4380")
    public void testTileOffTheProductIsNull() throws Exception {
        final Product product = createProduct();
        final Band band = addInt16Band(product, "v", filled(1));

        assertNull(new RawTileRenderer(new RasterDataNode[]{band}, null)
                           .render(new TileId(9, 0, 0, 16, 16), -10, -9, 100, 101, 16, 16));
    }

    @Test
    @STTM("SNAP-4380")
    public void testGeometryIsSharedThroughTheCache() throws Exception {
        final Product product = createProduct();
        final Band band = addInt16Band(product, "v", filled(1));
        final TileGeometryCache cache = new TileGeometryCache(1 << 20);
        final TileId id = new TileId(9, 1, 2, 40, 20);

        renderProductArea(new RawTileRenderer(new RasterDataNode[]{band}, cache));
        final TileGeometry cached = cache.get(id);
        assertNotNull(cached);
        renderProductArea(new RawTileRenderer(new RasterDataNode[]{band}, cache));

        assertSame("not computed again", cached, cache.get(id));
    }

    @Test
    @STTM("SNAP-4380")
    public void testReadBoxIsCappedForRawTilesToo() throws Exception {
        // the pixels of a coarse tile spread over the whole raster: read from a coarser level, not the whole area
        final int size = 4000;
        final java.util.List<Integer> readLevels = new java.util.ArrayList<>();
        final Band band = recordingBand(size, new CrsGeoCoding(DefaultGeographicCRS.WGS84, size, size, 10.0, 51.0,
                                                               0.0001, 0.0001, 0.0, 0.0), readLevels);
        final RawTileRenderer renderer = new RawTileRenderer(new RasterDataNode[]{band}, null);
        final TileGeometry geometry = TileGeometry.compute(band.getGeoCoding(), size, size, null, 50.6, 51, 10, 10.4,
                                                           32, 32);
        assertNotNull(geometry);

        // asked for level 0, as for a tile whose level was chosen from too few valid nodes
        final RawTile tile = renderer.sample(geometry, 0);

        assertNotNull(tile);
        assertEquals(1, readLevels.size());
        final int levelSize = (int) Math.ceil(size / (double) (1 << readLevels.get(0)));
        assertTrue("read level " + readLevels.get(0), (long) levelSize * levelSize <= 8L * 32 * 32);
        assertEquals("the tile is still filled", 1f, tile.valid()[16 * 32 + 16], 0f);
    }

    @Test
    @STTM("SNAP-4380")
    public void testRotatedSwathRawTileKeepsItsLevel() throws Exception {
        final int size = 2000;
        final java.util.List<Integer> readLevels = new java.util.ArrayList<>();
        final Band band = recordingBand(size, ProductTileRendererTest.rotatedGeoCoding(size), readLevels);
        final RawTileRenderer renderer = new RawTileRenderer(new RasterDataNode[]{band}, null);
        final double span = 32 * 1.9e-4;

        final RawTile tile = renderer.render(new TileId(14, 0, 0, 32, 32), 51 - span / 2, 51 + span / 2,
                                             10.1414 - span / 2, 10.1414 + span / 2, 32, 32);

        assertNotNull(tile);
        assertEquals(java.util.List.of(0), readLevels);
    }

    /**
     * A band whose level images record the level of each read.
     */
    private static Band recordingBand(final int size, final org.esa.snap.core.datamodel.GeoCoding geoCoding,
                                      final java.util.List<Integer> readLevels) {
        final Product product = new Product("big", "TEST", size, size);
        product.setSceneGeoCoding(geoCoding);
        final Band band = new Band("b", ProductData.TYPE_UINT8, size, size);
        product.addBand(band);
        band.setSourceImage(new com.bc.ceres.multilevel.support.DefaultMultiLevelImage(
                ProductTileRendererTest.recordingSource(size, readLevels)));
        return band;
    }

    @Test
    @STTM("SNAP-4380")
    public void testRawTileWithoutAReadableRegionIsAbsent() throws Exception {
        final org.esa.snap.core.datamodel.GeoCoding big = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 4000, 4000, 10.0, 51.0, 0.0001, 0.0001,
                                               0.0, 0.0);
        final java.util.List<Integer> readLevels = new java.util.ArrayList<>();
        final Band band = recordingBand(1000, big, readLevels);
        final TileGeometry geometry = TileGeometry.compute(big, 4000, 4000, null, 50.7, 50.75, 10.25, 10.3, 32, 32);
        assertNotNull(geometry);
        assertNull("absent, not an empty tile", new RawTileRenderer(new RasterDataNode[]{band}, null).sample(geometry, 0));
        assertTrue(readLevels.isEmpty());
    }
}
