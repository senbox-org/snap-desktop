package org.esa.snap.worldwind.model;

import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ImageViewGeoUtilsTest {

    /**
     * A geo-coding that, like extrapolated tie-points, returns pixel (50, 50) inside the raster for any position, while
     * that pixel lies at lat 10, lon 20.
     */
    private static GeoCoding extrapolatingGeoCoding() {
        final GeoCoding geoCoding = mock(GeoCoding.class);
        when(geoCoding.canGetPixelPos()).thenReturn(true);
        when(geoCoding.canGetGeoPos()).thenReturn(true);
        when(geoCoding.getPixelPos(any(GeoPos.class), any())).thenReturn(new PixelPos(50, 50));
        when(geoCoding.getGeoPos(any(PixelPos.class), any())).thenReturn(new GeoPos(10, 20));
        return geoCoding;
    }

    @Test
    public void testPositionFarOutsideIsRejectedByTheRoundTrip() {
        // the pixel is inside the raster, so only the round trip can reject the position
        assertNull(ImageViewGeoUtils.toPixel(extrapolatingGeoCoding(), 100, 100, new GeoPos(30, 40)));
    }

    @Test
    public void testPositionThatMapsBackIsAccepted() {
        final PixelPos pixel = ImageViewGeoUtils.toPixel(extrapolatingGeoCoding(), 100, 100, new GeoPos(10.2, 20.3));
        assertNotNull(pixel);
        assertEquals(50, pixel.x, 0);
    }

    @Test
    public void testRoundTripAcrossTheAntimeridian() {
        final GeoCoding geoCoding = mock(GeoCoding.class);
        when(geoCoding.canGetPixelPos()).thenReturn(true);
        when(geoCoding.getPixelPos(any(GeoPos.class), any())).thenReturn(new PixelPos(50, 50));
        when(geoCoding.getGeoPos(any(PixelPos.class), any())).thenReturn(new GeoPos(10, 179.9));
        assertNotNull(ImageViewGeoUtils.toPixel(geoCoding, 100, 100, new GeoPos(10, -179.9)));
    }

    @Test
    @com.bc.ceres.annotation.STTM("SNAP-4380")
    public void testGeographicRasterBeyond180IsFoundAtBothSidesOfTheAntimeridian() throws Exception {
        // 200 x 50 pixels of 0.01 degrees from 179 to 181 degrees east, as a WGS84 CrsGeoCoding gives them
        final org.esa.snap.core.datamodel.CrsGeoCoding geoCoding = new org.esa.snap.core.datamodel.CrsGeoCoding(
                org.geotools.referencing.crs.DefaultGeographicCRS.WGS84, 200, 50, 179.0, 10.0, 0.01, 0.01, 0.0, 0.0);
        final PixelPos west = ImageViewGeoUtils.toPixel(geoCoding, 200, 50, new GeoPos(9.8, 179.5));
        assertNotNull(west);
        assertEquals(50, west.x, 1e-6);
        // the globe gives -179.5 for 180.5 east
        final PixelPos east = ImageViewGeoUtils.toPixel(geoCoding, 200, 50, new GeoPos(9.8, -179.5));
        assertNotNull("the part beyond the antimeridian", east);
        assertEquals(150, east.x, 1e-6);
        assertEquals(20, east.y, 1e-6);
        // outside the raster still nothing
        assertNull(ImageViewGeoUtils.toPixel(geoCoding, 200, 50, new GeoPos(9.8, -178.5)));
        assertNull(ImageViewGeoUtils.toPixel(geoCoding, 200, 50, new GeoPos(9.8, 178.5)));

        // the readout reads the pixel there
        final org.esa.snap.core.datamodel.Product product = new org.esa.snap.core.datamodel.Product("p", "T", 200, 50);
        product.setSceneGeoCoding(geoCoding);
        final org.esa.snap.core.datamodel.Band band = new org.esa.snap.core.datamodel.VirtualBand(
                "x", org.esa.snap.core.datamodel.ProductData.TYPE_INT32, 200, 50, "floor(X)");
        product.addBand(band);
        assertEquals(java.util.List.of("x: 150"), PixelValueReader.read(new GeoPos(9.8, -179.5),
                java.util.List.<org.esa.snap.core.datamodel.RasterDataNode[]>of(
                        new org.esa.snap.core.datamodel.RasterDataNode[]{band})));
    }

    @Test
    @com.bc.ceres.annotation.STTM("SNAP-4380")
    public void testPixelGeoCodedGridFrom0To360IsFoundWestOfGreenwich() {
        // a pixel geo-coding (not a map CRS) of a global 1-degree grid with longitudes 0..360, which it does not wrap
        final GeoCoding geoCoding = mock(GeoCoding.class);
        when(geoCoding.canGetPixelPos()).thenReturn(true);
        when(geoCoding.canGetGeoPos()).thenReturn(true);
        when(geoCoding.getGeoPos(any(PixelPos.class), any())).thenAnswer(invocation -> {
            final PixelPos p = invocation.getArgument(0);
            return new GeoPos(90 - p.y, p.x);
        });
        when(geoCoding.getPixelPos(any(GeoPos.class), any())).thenAnswer(invocation -> {
            final GeoPos g = invocation.getArgument(0);
            return new PixelPos(g.lon, 90 - g.lat);
        });
        final PixelPos west = ImageViewGeoUtils.toPixel(geoCoding, 360, 180, new GeoPos(10.5, -89.5));
        assertNotNull("89.5 west is 270.5 east", west);
        assertEquals(270.5, west.x, 1e-9);
        assertEquals(79.5, west.y, 1e-9);
    }
}
