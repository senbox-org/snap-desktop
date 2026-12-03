package org.esa.snap.worldwind.model;

import com.bc.ceres.annotation.STTM;
import com.bc.ceres.core.ProgressMonitor;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RGBChannelDef;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.image.ColoredBandImageMultiLevelSource;
import org.junit.Test;

import java.awt.Color;
import java.awt.Rectangle;
import java.awt.image.Raster;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The GPU colouring, computed on the CPU, against the colours of SNAP's image views.
 */
public class ShaderColouringTest {

    /**
     * A 1 x 1 float band holding one value.
     */
    static Band pixelBand(final Product product, final String name, final float value) {
        final Band band = new Band(name, ProductData.TYPE_FLOAT32, 1, 1);
        band.setRasterData(ProductData.createInstance(new float[]{value}));
        product.addBand(band);
        return band;
    }

    /**
     * The colour SNAP's image views give the pixel of the rasters.
     */
    static int snapColour(final RasterDataNode[] rasters, final ImageInfo imageInfo) {
        final ColoredBandImageMultiLevelSource source = ColoredBandImageMultiLevelSource.create(rasters, ProgressMonitor.NULL);
        source.setImageInfo(imageInfo);
        final Raster data = source.getImage(0).getData(new Rectangle(0, 0, 1, 1));
        final int[] sample = new int[data.getNumBands()];
        data.getPixel(0, 0, sample);
        return ProductTileRenderer.toArgb(sample, sample.length);
    }

    static void assertSameColour(final String message, final int expected, final int actual) {
        for (int shift = 0; shift <= 24; shift += 8) {
            assertEquals(message + String.format(": expected %08x, got %08x", expected, actual),
                         (expected >>> shift) & 0xFF, (actual >>> shift) & 0xFF, 2);
        }
    }

    private static void assertMatchesSnap(final ImageInfo imageInfo, final float... values) {
        for (float value : values) {
            final Product product = new Product("p", "TEST", 1, 1);
            final Band band = pixelBand(product, "v", value);
            band.setImageInfo(imageInfo);
            final RasterDataNode[] rasters = {band};

            final ShaderColouring colouring = ShaderColouring.of(rasters, imageInfo);

            assertSameColour("value " + value, snapColour(rasters, imageInfo), colouring.colourOf(value));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testLinearGreyMatchesSnap() {
        final ImageInfo imageInfo = new ImageInfo(new ColorPaletteDef(new ColorPaletteDef.Point[]{
                new ColorPaletteDef.Point(0, Color.BLACK), new ColorPaletteDef.Point(100, Color.WHITE)}));

        assertMatchesSnap(imageInfo, 3.3f, 10.2f, 37.7f, 50.1f, 81.4f, 99.0f);
    }

    @Test
    @STTM("SNAP-4380")
    public void testLinearRainbowMatchesSnap() {
        final ImageInfo imageInfo = new ImageInfo(new ColorPaletteDef(new ColorPaletteDef.Point[]{
                new ColorPaletteDef.Point(-20, Color.BLUE), new ColorPaletteDef.Point(0, Color.GREEN),
                new ColorPaletteDef.Point(30, Color.YELLOW), new ColorPaletteDef.Point(40, Color.RED)}));

        assertMatchesSnap(imageInfo, -17.3f, -5.1f, 4.4f, 22.2f, 31.7f, 38.8f);
    }

    @Test
    @STTM("SNAP-4380")
    public void testScaledIntegerBandMatchesSnap() {
        // SNAP rounds the stretch of integer rasters but truncates that of float rasters: 10.5 -> 11 here, 10 there
        final ImageInfo imageInfo = new ImageInfo(new ColorPaletteDef(new ColorPaletteDef.Point[]{
                new ColorPaletteDef.Point(0, Color.BLUE), new ColorPaletteDef.Point(25.5, Color.RED)}));
        for (short raw : new short[]{3, 102, 105, 107, 199, 251}) {
            final Product product = new Product("p", "TEST", 1, 1);
            final Band band = new Band("v", ProductData.TYPE_INT16, 1, 1);
            band.setRasterData(ProductData.createInstance(new short[]{raw}));
            band.setScalingFactor(0.1);
            product.addBand(band);
            band.setImageInfo(imageInfo);
            final RasterDataNode[] rasters = {band};

            final int colour = ShaderColouring.of(rasters, imageInfo).colourOf((float) band.scale(raw));

            assertSameColour("raw " + raw, snapColour(rasters, imageInfo), colour);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testLogScaledMatchesSnap() {
        final ImageInfo imageInfo = new ImageInfo(new ColorPaletteDef(new ColorPaletteDef.Point[]{
                new ColorPaletteDef.Point(1, Color.BLACK), new ColorPaletteDef.Point(30, Color.ORANGE),
                new ColorPaletteDef.Point(1000, Color.WHITE)}));
        imageInfo.setLogScaled(true);

        assertMatchesSnap(imageInfo, 1.7f, 4.2f, 42.0f, 120.5f, 777.0f);
    }

    @Test
    @STTM("SNAP-4380")
    public void testDiscretePalette() {
        final ColorPaletteDef palette = new ColorPaletteDef(new ColorPaletteDef.Point[]{
                new ColorPaletteDef.Point(0, Color.RED), new ColorPaletteDef.Point(50, Color.GREEN),
                new ColorPaletteDef.Point(100, Color.BLUE)});
        palette.setDiscrete(true);
        final ImageInfo imageInfo = new ImageInfo(palette);

        assertMatchesSnap(imageInfo, 10.0f, 40.0f, 60.0f, 95.0f);
        // the steps are not blended
        final Product product = new Product("p", "TEST", 1, 1);
        final Band band = pixelBand(product, "v", 30);
        band.setImageInfo(imageInfo);
        assertEquals(Color.RED.getRGB(), ShaderColouring.of(new RasterDataNode[]{band}, imageInfo).colourOf(30));
    }

    @Test
    @STTM("SNAP-4380")
    public void testRgbGammaMatchesSnap() {
        final float[][] pixels = {{12.5f, 140.2f, 0.37f}, {55.0f, 20.1f, 0.81f}, {90.3f, 230.7f, 0.05f}};
        for (float[] pixel : pixels) {
            final Product product = new Product("p", "TEST", 1, 1);
            final RasterDataNode[] rasters = {pixelBand(product, "r", pixel[0]), pixelBand(product, "g", pixel[1]),
                    pixelBand(product, "b", pixel[2])};
            final RGBChannelDef channels = new RGBChannelDef(new String[]{"r", "g", "b"});
            channels.setMinDisplaySample(0, 0);
            channels.setMaxDisplaySample(0, 100);
            channels.setGamma(0, 1.0);
            channels.setMinDisplaySample(1, 10);
            channels.setMaxDisplaySample(1, 250);
            channels.setGamma(1, 0.6);
            channels.setMinDisplaySample(2, 0);
            channels.setMaxDisplaySample(2, 1);
            channels.setGamma(2, 1.8);
            for (RasterDataNode raster : rasters) {
                raster.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 1)));
            }
            final ImageInfo imageInfo = new ImageInfo(channels);

            final ShaderColouring colouring = ShaderColouring.of(rasters, imageInfo);

            assertEquals(3, colouring.getBands());
            assertSameColour("pixel " + pixel[0], snapColour(rasters, imageInfo),
                             colouring.colourOf(pixel[0], pixel[1], pixel[2]));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testHistogramMatchingIsNotSupported() {
        final Product product = new Product("p", "TEST", 1, 1);
        final Band band = pixelBand(product, "v", 1);
        final ImageInfo imageInfo = new ImageInfo(new ColorPaletteDef(0, 100));
        assertTrue(ShaderColouring.isSupported(new RasterDataNode[]{band}, imageInfo));

        imageInfo.setHistogramMatching(ImageInfo.HistogramMatching.Equalize);

        assertFalse(ShaderColouring.isSupported(new RasterDataNode[]{band}, imageInfo));
    }
}
