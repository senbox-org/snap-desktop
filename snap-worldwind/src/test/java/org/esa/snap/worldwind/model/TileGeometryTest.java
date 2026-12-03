package org.esa.snap.worldwind.model;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.TiePointGeoCoding;
import org.esa.snap.core.datamodel.TiePointGrid;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TileGeometryTest {

    private static final double ANGLE = Math.toRadians(30);

    private static GeoCoding swathGeoCoding() {
        final int w = 200, h = 100, step = 20;
        final Product product = new Product("swath", "TEST", w, h);
        final int gw = w / step + 1, gh = h / step + 1;
        final float[] lats = new float[gw * gh];
        final float[] lons = new float[gw * gh];
        for (int j = 0; j < gh; j++) {
            for (int i = 0; i < gw; i++) {
                final double x = i * step, y = j * step;
                lons[j * gw + i] = (float) (20 + 0.01 * (x * Math.cos(ANGLE) + y * Math.sin(ANGLE)));
                lats[j * gw + i] = (float) (50 - 0.01 * (-x * Math.sin(ANGLE) + y * Math.cos(ANGLE)));
            }
        }
        final TiePointGrid latGrid = new TiePointGrid("lat", gw, gh, 0, 0, step, step, lats);
        final TiePointGrid lonGrid = new TiePointGrid("lon", gw, gh, 0, 0, step, step, lons);
        product.addTiePointGrid(latGrid);
        product.addTiePointGrid(lonGrid);
        return new TiePointGeoCoding(latGrid, lonGrid);
    }

    private static PixelPos exact(final GeoCoding gc, final GeoBounds b, final int size, final int x, final int y) {
        final double dLat = (b.maxLat - b.minLat) / size;
        final double dLon = (b.maxLon - b.minLon) / size;
        return gc.getPixelPos(new GeoPos(b.maxLat - (y + 0.5) * dLat, b.minLon + (x + 0.5) * dLon), null);
    }

    @Test
    @STTM("SNAP-4380")
    public void testGeographicCrsAcrossTheAntimeridianMapsBothSides() throws Exception {
        // a WGS84 raster from 179 to 181 degrees east: its CRS longitudes beyond 180 are -180..-179 on the globe
        final GeoCoding gc = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 179.0, 1.0, 0.01, 0.01, 0.0, 0.0);
        final Footprint footprint = Footprint.of(gc, 200, 100);
        final int size = 64;

        final TileGeometry west = TileGeometry.compute(gc, 200, 100, footprint, 0.2, 0.8, 179.4, 179.6, size, size);
        assertNotNull("the part east of 179", west);
        assertEquals(50, west.pixelX(size / 2, size / 2), 1.0);

        final TileGeometry east = TileGeometry.compute(gc, 200, 100, footprint, 0.2, 0.8, -179.6, -179.4, size, size);
        assertNotNull("the part beyond the antimeridian", east);
        for (int x = 0; x < size; x += 7) {
            final double px = east.pixelX(x, size / 2);
            assertTrue("pixel " + x + " at " + px, px >= 140 && px <= 160);
        }
        assertEquals(150, east.pixelX(size / 2, size / 2), 1.0);
        assertEquals(50, east.pixelY(size / 2, size / 2), 1.0);

        // a tile straddling the raster's east edge (181 = -179): the pixels west of the edge fall on the raster
        final TileGeometry edge = TileGeometry.compute(gc, 200, 100, footprint, 0.2, 0.8, -179.2, -178.8, size, size);
        assertNotNull(edge);
        assertEquals(180.5, edge.pixelX(1, size / 2), 1.0);
        assertTrue("continuous beyond the edge", edge.pixelX(size - 1, size / 2) > 200);
    }

    /**
     * Counts the forward geo-codings of a real geo-coding.
     */
    private static GeoCoding counting(final GeoCoding real, final java.util.concurrent.atomic.AtomicInteger calls) {
        final GeoCoding gc = mock(GeoCoding.class, org.mockito.AdditionalAnswers.delegatesTo(real));
        when(gc.getGeoPos(any(PixelPos.class), any())).thenAnswer(invocation -> {
            calls.incrementAndGet();
            return real.getGeoPos(invocation.getArgument(0), invocation.getArgument(1));
        });
        return gc;
    }

    @Test
    @STTM("SNAP-4380")
    public void testLongitudeWrapIsProbedOncePerGeoCoding() throws Exception {
        final GeoCoding real = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 179.0, 1.0, 0.01, 0.01, 0.0, 0.0);
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        final GeoCoding gc = counting(real, calls);
        assertNotNull(TileGeometry.compute(gc, 200, 100, null, 0.2, 0.8, 179.4, 179.6, 32, 32));
        final int first = calls.get();
        assertTrue("probed for the first tile: " + first, first > 0);
        for (int i = 0; i < 5; i++) {
            TileGeometry.compute(gc, 200, 100, null, 0.2, 0.8, -179.6 + i * 0.01, -179.4 + i * 0.01, 32, 32);
        }
        assertEquals("not probed again for the next tiles", first, calls.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testRasterWestOfMinus180MapsBothSides() throws Exception {
        // -181 .. -179 degrees: its western part is 179..180 east on the globe
        final GeoCoding gc = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, -181.0, 1.0, 0.01, 0.01, 0.0, 0.0);
        final int size = 32;
        final TileGeometry west = TileGeometry.compute(gc, 200, 100, null, 0.2, 0.8, 179.4, 179.6, size, size);
        assertNotNull("the part west of -180", west);
        assertEquals(50, west.pixelX(size / 2, size / 2), 1.0);
        final TileGeometry east = TileGeometry.compute(gc, 200, 100, null, 0.2, 0.8, -179.6, -179.4, size, size);
        assertNotNull(east);
        assertEquals(150, east.pixelX(size / 2, size / 2), 1.0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testGlobalGridFrom0To360MapsTheWesternHemisphere() throws Exception {
        // a global grid of 1 degree from 0 to 360 east, as many climate products have
        final GeoCoding gc = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 360, 180, 0.0, 90.0, 1.0, 1.0, 0.0, 0.0);
        assertTrue(TileGeometry.hasLongitudesBeyond180(gc, 360, 180));
        final int size = 32;
        final TileGeometry west = TileGeometry.compute(gc, 360, 180, null, 10, 20, -90, -80, size, size);
        assertNotNull("90..80 west is 270..280 east", west);
        assertEquals(275, west.pixelX(size / 2, size / 2), 1.0);
        assertEquals(75, west.pixelY(size / 2, size / 2), 1.0);
        final TileGeometry east = TileGeometry.compute(gc, 360, 180, null, 10, 20, 10, 20, size, size);
        assertNotNull(east);
        assertEquals(15, east.pixelX(size / 2, size / 2), 1.0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testRasterNearButNotAcrossTheAntimeridianIsNotWrapped() throws Exception {
        // 170 .. 179.9 east: no longitude beyond 180, so nothing is tried 360 degrees away
        final GeoCoding gc = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 990, 100, 170.0, 1.0, 0.01, 0.01, 0.0, 0.0);
        assertFalse(TileGeometry.hasLongitudesBeyond180(gc, 990, 100));
        assertNull("nothing east of the antimeridian",
                   TileGeometry.compute(gc, 990, 100, null, 0.2, 0.8, -179.6, -179.4, 32, 32));
        assertNotNull(TileGeometry.compute(gc, 990, 100, null, 0.2, 0.8, 179.4, 179.6, 32, 32));
    }

    @Test
    @STTM("SNAP-4380")
    public void testInterpolatedMatchesExactWithinTolerance() throws Exception {
        // a plate carree geo-coding is linear in lat/lon: the interpolation is exact
        final GeoCoding gc = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 10.0, 51.0, 0.01, 0.01, 0.0, 0.0);
        final GeoBounds b = new GeoBounds(50.2, 50.8, 10.5, 11.5);
        final int size = 256;

        final TileGeometry g = TileGeometry.compute(gc, 200, 100, Footprint.of(gc, 200, 100),
                                                    b.minLat, b.maxLat, b.minLon, b.maxLon, size, size);

        assertNotNull(g);
        assertEquals(size, g.getWidth());
        assertEquals(size, g.getHeight());
        for (int[] p : new int[][]{{0, 0}, {7, 9}, {100, 200}, {255, 255}, {17, 254}, {128, 33}}) {
            final PixelPos pp = exact(gc, b, size, p[0], p[1]);
            assertEquals(pp.x, g.pixelX(p[0], p[1]), 1e-6);
            assertEquals(pp.y, g.pixelY(p[0], p[1]), 1e-6);
        }
        // source pixels per tile pixel: (1 degree / 0.01) / 256 in x, (0.6 / 0.01) / 256 in y
        assertEquals((100.0 / 256 + 60.0 / 256) / 2, g.sourcePixelsPerTilePixel(), 1e-3);
    }

    @Test
    @STTM("SNAP-4380")
    public void testEdgeCellsStoredExactly() {
        final GeoCoding gc = swathGeoCoding();
        // around the western swath corner: most nodes fall outside the geo-coding
        final GeoPos corner = gc.getGeoPos(new PixelPos(1.5, 50.5), null);
        final GeoBounds b = new GeoBounds(corner.lat - 0.2, corner.lat + 0.2, corner.lon - 0.2, corner.lon + 0.2);
        final int size = 256;

        final TileGeometry g = TileGeometry.compute(gc, 200, 100, Footprint.of(gc, 200, 100),
                                                    b.minLat, b.maxLat, b.minLon, b.maxLon, size, size);

        assertNotNull(g);
        final int x = (int) ((corner.lon - b.minLon) / (b.maxLon - b.minLon) * size);
        final int y = (int) ((b.maxLat - corner.lat) / (b.maxLat - b.minLat) * size);
        final PixelPos pp = exact(gc, b, size, x, y);
        assertNotNull(pp);
        assertTrue(pp.isValid());
        assertEquals(pp.x, g.pixelX(x, y), 1e-4);
        assertEquals(pp.y, g.pixelY(x, y), 1e-4);
        // far outside the swath, in the tile's north-west corner: no position, or one off the raster
        final double px = g.pixelX(0, 0), py = g.pixelY(0, 0);
        assertTrue(px + "," + py, Double.isNaN(px) || Double.isNaN(py) || px < 0 || py < 0 || px >= 200 || py >= 100);
    }

    @Test
    @STTM("SNAP-4380")
    public void testSizeSmallForInteriorTile() throws Exception {
        final GeoCoding gc = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 2000, 1000, 10.0, 51.0, 0.001, 0.001, 0.0, 0.0);
        final TileGeometry g = TileGeometry.compute(gc, 2000, 1000, Footprint.of(gc, 2000, 1000),
                                                    50.3, 50.5, 10.5, 10.9, 512, 512);

        assertNotNull(g);
        assertTrue("bytes " + g.sizeInBytes(), g.sizeInBytes() < 40_000);
        assertTrue(g.sizeInBytes() > 0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testTileAwayFromTheRasterHasNoGeometry() throws Exception {
        final GeoCoding gc = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 10.0, 51.0, 0.01, 0.01, 0.0, 0.0);
        assertNull(TileGeometry.compute(gc, 200, 100, Footprint.of(gc, 200, 100), 0, 1, 0, 1, 64, 64));
        // also without a footprint, by inverting the geo-coding
        assertNull(TileGeometry.compute(gc, 200, 100, null, 0, 1, 0, 1, 64, 64));
    }

    @Test
    @STTM("SNAP-4380")
    public void testCacheEvictsLeastRecentlyUsedByBytes() throws Exception {
        final GeoCoding gc = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 10.0, 51.0, 0.01, 0.01, 0.0, 0.0);
        final TileGeometry g = TileGeometry.compute(gc, 200, 100, null, 50.2, 50.8, 10.5, 11.5, 64, 64);
        assertNotNull(g);
        final TileGeometryCache cache = new TileGeometryCache(2 * g.sizeInBytes() + g.sizeInBytes() / 2);
        final TileId a = new TileId(3, 1, 1, 64, 64);
        final TileId b = new TileId(3, 1, 2, 64, 64);
        final TileId c = new TileId(3, 1, 3, 64, 64);
        cache.put(a, g);
        cache.put(b, g);
        assertEquals(g, cache.get(a)); // a is now the most recently used
        cache.put(c, g);

        assertEquals(g, cache.get(a));
        assertNull("least recently used", cache.get(b));
        assertEquals(g, cache.get(c));
        assertEquals(2 * g.sizeInBytes(), cache.getSizeInBytes());

        cache.clear();
        assertNull(cache.get(a));
        assertEquals(0, cache.getSizeInBytes());
    }

    /**
     * A 25000 x 16000 product over lon 10..10.08, lat 50..50.08 whose geo-coding has no pixel positions outside
     * the product, like tie-point and pixel geo-codings.
     */
    static GeoCoding smallProductGeoCoding() {
        final GeoCoding gc = mock(GeoCoding.class);
        when(gc.canGetPixelPos()).thenReturn(true);
        when(gc.canGetGeoPos()).thenReturn(true);
        when(gc.getPixelPos(any(GeoPos.class), any())).thenAnswer(invocation -> {
            final GeoPos g = invocation.getArgument(0);
            final double x = (g.lon - 10) / 0.08 * 25000, y = (50.08 - g.lat) / 0.08 * 16000;
            if (x < 0 || y < 0 || x >= 25000 || y >= 16000) {
                return new PixelPos(Double.NaN, Double.NaN);
            }
            return new PixelPos(x, y);
        });
        when(gc.getGeoPos(any(PixelPos.class), any())).thenAnswer(invocation -> {
            final PixelPos p = invocation.getArgument(0);
            return new GeoPos(50.08 - p.y / 16000 * 0.08, 10 + p.x / 25000 * 0.08);
        });
        return gc;
    }

    @Test
    @STTM("SNAP-4380")
    public void testRatioWithoutNeighbouringNodesComesFromThePixels() {
        // a coarse tile of 0.01 degrees per pixel: the product spans 8 x 8 tile pixels, so at most one grid node
        // falls on it and the node spacing cannot give the ratio
        final GeoCoding gc = smallProductGeoCoding();
        final TileGeometry g = TileGeometry.compute(gc, 25000, 16000, null, 47.52, 50.08, 10, 12.56, 256, 256);

        assertNotNull(g);
        // 3125 source pixels per tile pixel in x, 2000 in y
        assertEquals((3125.0 + 2000.0) / 2, g.sourcePixelsPerTilePixel(), 50);
    }
}
