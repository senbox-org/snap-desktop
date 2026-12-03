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
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RGBChannelDef;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.junit.Test;

import java.awt.Color;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ImageInfoKeyTest {

    private static RasterDataNode[] rasters(final String... names) {
        final Product product = new Product("p", "TEST", 10, 10);
        final RasterDataNode[] rasters = new RasterDataNode[names.length];
        for (int i = 0; i < names.length; i++) {
            final Band band = product.addBand(names[i], ProductData.TYPE_FLOAT32);
            rasters[i] = band;
        }
        return rasters;
    }

    @Test
    @STTM("SNAP-4380")
    public void testKeyChangesWithStretch() {
        final RasterDataNode[] rasters = rasters("b");
        final ImageInfo info = new ImageInfo(new ColorPaletteDef(0, 100));
        final String key = ImageInfoKey.of(rasters, info);
        assertTrue(key, key.matches("[0-9a-f]{40}"));

        assertNotEquals("stretch", key, ImageInfoKey.of(rasters, new ImageInfo(new ColorPaletteDef(0, 50))));

        final ImageInfo log = info.clone();
        log.setLogScaled(true);
        assertNotEquals("log scaling", key, ImageInfoKey.of(rasters, log));

        final ImageInfo noData = info.clone();
        noData.setNoDataColor(Color.RED);
        assertNotEquals("no-data colour", key, ImageInfoKey.of(rasters, noData));

        final ImageInfo matching = info.clone();
        matching.setHistogramMatching(ImageInfo.HistogramMatching.Equalize);
        assertNotEquals("histogram matching", key, ImageInfoKey.of(rasters, matching));

        final ImageInfo recoloured = info.clone();
        recoloured.getColorPaletteDef().getPointAt(1).setColor(Color.GREEN);
        assertNotEquals("palette colour", key, ImageInfoKey.of(rasters, recoloured));

        final ImageInfo discrete = info.clone();
        discrete.getColorPaletteDef().setDiscrete(true);
        assertNotEquals("discrete", key, ImageInfoKey.of(rasters, discrete));

        assertNotEquals("other raster", key, ImageInfoKey.of(rasters("c"), info));

        final RasterDataNode[] rgb = rasters("r", "g", "b");
        final ImageInfo rgbInfo = new ImageInfo(new RGBChannelDef(new String[]{"r", "g", "b"}));
        final String rgbKey = ImageInfoKey.of(rgb, rgbInfo);
        final ImageInfo gamma = rgbInfo.clone();
        gamma.getRgbChannelDef().setGamma(1, 1.7);
        assertNotEquals("gamma", rgbKey, ImageInfoKey.of(rgb, gamma));
        final ImageInfo stretched = rgbInfo.clone();
        stretched.getRgbChannelDef().setMaxDisplaySample(2, 42.0);
        assertNotEquals("channel stretch", rgbKey, ImageInfoKey.of(rgb, stretched));
    }

    @Test
    @STTM("SNAP-4380")
    public void testRgbKeyFollowsEachChannelsOwnLogScaling() {
        final RasterDataNode[] rgb = rasters("r", "g", "b");
        for (RasterDataNode raster : rgb) {
            raster.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 100)));
        }
        final ImageInfo rgbInfo = new ImageInfo(new RGBChannelDef(new String[]{"r", "g", "b"}));
        final String key = ImageInfoKey.of(rgb, rgbInfo);
        // SNAP stretches each channel by its raster's own log setting (ImageManager.createByteIndexedImage)
        rgb[1].getImageInfo().setLogScaled(true);
        assertNotEquals("green channel log-scaled", key, ImageInfoKey.of(rgb, rgbInfo));
        assertNotEquals(ImageInfoKey.forDiskCache(rgb, rgbInfo), key);
    }

    @Test
    @STTM("SNAP-4380")
    public void testKeyFollowsTheSampleCoding() {
        final Product product = new Product("p", "TEST", 10, 10);
        final Band classes = product.addBand("classes", ProductData.TYPE_UINT8);
        final RasterDataNode[] rasters = {classes};
        final ImageInfo info = new ImageInfo(new ColorPaletteDef(0, 100));
        final String key = ImageInfoKey.of(rasters, info);
        final org.esa.snap.core.datamodel.IndexCoding coding = new org.esa.snap.core.datamodel.IndexCoding("classes");
        coding.addIndex("water", 1, "");
        product.getIndexCodingGroup().add(coding);
        classes.setSampleCoding(coding);
        assertNotEquals("an index band is coloured by class", key, ImageInfoKey.of(rasters, info));
    }

    @Test
    @STTM("SNAP-4380")
    public void testNoDiskKeyForStatisticsOrUncertaintyDependentColours() {
        final RasterDataNode[] rasters = rasters("b", "u");
        final RasterDataNode[] value = {rasters[0]};
        final ImageInfo info = new ImageInfo(new ColorPaletteDef(0, 100));
        assertEquals(ImageInfoKey.of(value, info), ImageInfoKey.forDiskCache(value, info));

        // histogram matching stretches by the band's statistics, which are not part of the key
        final ImageInfo matching = info.clone();
        matching.setHistogramMatching(ImageInfo.HistogramMatching.Normalize);
        assertNull(ImageInfoKey.forDiskCache(value, matching));

        // an uncertainty band blends its own pixels and colours in
        rasters[0].addAncillaryVariable(rasters[1], "uncertainty");
        assertNull(ImageInfoKey.forDiskCache(value, info));
    }

    @Test
    @STTM("SNAP-4380")
    public void testKeyStableForClone() {
        final RasterDataNode[] rasters = rasters("b");
        final ImageInfo info = new ImageInfo(new ColorPaletteDef(-3.5, 1234.25));
        info.setNoDataColor(Color.BLUE);

        final String key = ImageInfoKey.of(rasters, info);
        assertEquals(key, ImageInfoKey.of(rasters, info));
        assertEquals(key, ImageInfoKey.of(rasters, info.clone()));
        final ImageInfo equal = new ImageInfo(new ColorPaletteDef(-3.5, 1234.25));
        equal.setNoDataColor(Color.BLUE);
        assertEquals("equal settings", key, ImageInfoKey.of(rasters, equal));
    }

    @Test
    @STTM("SNAP-4380")
    public void testKeyFollowsTheUncertaintyVisualisationMode() {
        // ImageManager.createColorPalette makes another palette for each blending mode, also for a band shown alone
        final RasterDataNode[] rasters = rasters("u");
        final ImageInfo none = new ImageInfo(new ColorPaletteDef(0, 100));
        none.setUncertaintyVisualisationMode(ImageInfo.UncertaintyVisualisationMode.None);
        final ImageInfo blended = none.clone();
        blended.setUncertaintyVisualisationMode(ImageInfo.UncertaintyVisualisationMode.Transparency_Blending);
        assertNotEquals(ImageInfoKey.of(rasters, none), ImageInfoKey.of(rasters, blended));
        assertNotEquals(ImageInfoKey.forDiskCache(rasters, none), ImageInfoKey.forDiskCache(rasters, blended));
        final ImageInfo mono = none.clone();
        mono.setUncertaintyVisualisationMode(ImageInfo.UncertaintyVisualisationMode.Monochromatic_Blending);
        assertNotEquals(ImageInfoKey.of(rasters, blended), ImageInfoKey.of(rasters, mono));
    }

    @Test
    @STTM("SNAP-4380")
    public void testWatchSeesStateTheLevelImagesReadLater() {
        // the lazy level images read each channel's own log scaling and uncertainty band when they are made, after the
        // keys were: a change of either makes the keys stale
        final RasterDataNode[] rgb = rasters("r", "g", "b");
        for (RasterDataNode raster : rgb) {
            raster.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 1)));
        }
        final java.util.function.BooleanSupplier changed = ImageInfoKey.watch(rgb);
        org.junit.Assert.assertFalse(changed.getAsBoolean());
        rgb[1].getImageInfo().setLogScaled(true);
        assertTrue(changed.getAsBoolean());
        rgb[1].getImageInfo().setLogScaled(false);
        assertTrue("stays changed", changed.getAsBoolean());

        final RasterDataNode[] single = rasters("v", "u");
        final java.util.function.BooleanSupplier uncertainty = ImageInfoKey.watch(new RasterDataNode[]{single[0]});
        org.junit.Assert.assertFalse(uncertainty.getAsBoolean());
        single[0].addAncillaryVariable(single[1], "uncertainty");
        assertTrue(uncertainty.getAsBoolean());
    }
}
