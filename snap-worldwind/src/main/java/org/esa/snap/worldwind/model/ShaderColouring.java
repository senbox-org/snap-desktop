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

import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RGBChannelDef;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.image.ImageManager;

import java.awt.Color;
import java.util.Arrays;

/**
 * The colour settings of an image view in the form the GPU colour program takes them, and the same colouring
 * computed on the CPU ({@link #colourOf}), which is the reference for the program.
 * <p>
 * It mirrors SNAP's image views ({@code ImageManager.createColoredBandImage}): a value is stretched between the
 * display minimum and maximum (in log10 space if log-scaled) to a byte index, clamped; one band looks the
 * index up in SNAP's 256-colour palette, an RGB channel passes it through SNAP's gamma curve. Immutable.
 */
public final class ShaderColouring {

    static final int LUT_SIZE = 256;

    private final int bands;
    private final float[] min;
    private final float[] max;
    private final boolean[] logScaled;
    private final float[] gamma;
    // 0.5 where SNAP rounds the stretched value to the byte index (integer rasters), 0 where it truncates (float
    // rasters, and log-scaled display, which SNAP computes in floating point)
    private final float[] rounding;
    // one band: the palette as ARGB, indexed by the byte index; null for RGB
    private final int[] lut;

    private ShaderColouring(final int bands, final float[] min, final float[] max, final boolean[] logScaled,
                            final float[] gamma, final float[] rounding, final int[] lut) {
        this.bands = bands;
        this.min = min;
        this.max = max;
        this.logScaled = logScaled;
        this.gamma = gamma;
        this.rounding = rounding;
        this.lut = lut;
    }

    /**
     * True if the GPU colours the rasters as SNAP does: one band or RGB, without histogram matching, uncertainty
     * visualisation, index coding (class colours by sample, not by stretch) or a visible no-data colour.
     */
    public static boolean isSupported(final RasterDataNode[] rasters, final ImageInfo imageInfo) {
        if (rasters == null || imageInfo == null || (rasters.length != 1 && rasters.length != 3)) {
            return false;
        }
        if (imageInfo.getHistogramMatching() != null &&
                imageInfo.getHistogramMatching() != ImageInfo.HistogramMatching.None) {
            return false;
        }
        if (rasters.length == 3) {
            return imageInfo.getRgbChannelDef() != null;
        }
        final RasterDataNode raster = rasters[0];
        if (raster instanceof Band && ((Band) raster).getIndexCoding() != null) {
            return false;
        }
        final RasterDataNode uncertainty = ImageManager.getUncertaintyBand(raster);
        if (uncertainty != null && uncertainty.getImageInfo() != null &&
                uncertainty.getImageInfo().getUncertaintyVisualisationMode() != ImageInfo.UncertaintyVisualisationMode.None) {
            return false;
        }
        final Color noData = imageInfo.getNoDataColor();
        return imageInfo.getColorPaletteDef() != null && imageInfo.getColorPaletteDef().getNumPoints() >= 2 &&
                (noData == null || noData.getAlpha() == 0);
    }

    /**
     * @param rasters   one raster, or three for RGB
     * @param imageInfo the view's colour settings: a palette for one raster, RGB channels for three
     */
    public static ShaderColouring of(final RasterDataNode[] rasters, final ImageInfo imageInfo) {
        if (rasters.length == 3) {
            final RGBChannelDef channels = imageInfo.getRgbChannelDef();
            final float[] min = new float[3];
            final float[] max = new float[3];
            final boolean[] logScaled = new boolean[3];
            final float[] gamma = new float[3];
            final float[] rounding = new float[3];
            for (int i = 0; i < 3; i++) {
                // as in SNAP, an RGB channel is log-scaled if its raster's own colour settings are
                final ImageInfo own = rasters[i].getImageInfo();
                logScaled[i] = own != null && own.isLogScaled();
                min[i] = stretchBound(channels.getMinDisplaySample(i), logScaled[i]);
                max[i] = stretchBound(channels.getMaxDisplaySample(i), logScaled[i]);
                gamma[i] = (float) channels.getGamma(i);
                rounding[i] = rounding(rasters[i], logScaled[i]);
            }
            return new ShaderColouring(3, min, max, logScaled, gamma, rounding, null);
        }
        final ColorPaletteDef palette = imageInfo.getColorPaletteDef();
        final boolean logScaled = imageInfo.isLogScaled();
        return new ShaderColouring(1,
                                   new float[]{stretchBound(palette.getMinDisplaySample(), logScaled)},
                                   new float[]{stretchBound(palette.getMaxDisplaySample(), logScaled)},
                                   new boolean[]{logScaled}, new float[]{1f},
                                   new float[]{rounding(rasters[0], logScaled)}, lut(imageInfo));
    }

    /**
     * SNAP stretches the raw samples ({@code ImageManager.createByteIndexedImage}): JAI's rescale of an integer image
     * rounds, the byte conversion of a floating point one truncates. Log display of a linear raster, and linear display
     * of a log10-scaled one, reinterpret the samples as floating point first.
     */
    private static float rounding(final RasterDataNode raster, final boolean logDisplay) {
        final boolean reinterpreted = logDisplay != raster.isLog10Scaled();
        return ProductData.isIntType(raster.getDataType()) && !reinterpreted ? 0.5f : 0f;
    }

    private static float stretchBound(final double sample, final boolean logScaled) {
        return (float) (logScaled ? Math.log10(sample) : sample);
    }

    /**
     * SNAP's palette of the colour settings (discrete palettes and log scaling included), resampled to
     * {@link #LUT_SIZE} entries if it has another size.
     */
    private static int[] lut(final ImageInfo imageInfo) {
        final Color[] palette = ImageManager.createColorPalette(imageInfo);
        final int[] lut = new int[LUT_SIZE];
        for (int i = 0; i < LUT_SIZE; i++) {
            final int j = palette.length == LUT_SIZE ? i : (int) Math.round(i * (palette.length - 1) / (LUT_SIZE - 1.0));
            lut[i] = palette[j].getRGB();
        }
        return lut;
    }

    /**
     * 1, or 3 for RGB.
     */
    public int getBands() {
        return bands;
    }

    /**
     * The stretch minimum of one band, in log10 space if log-scaled.
     */
    public float getMin() {
        return min[0];
    }

    /**
     * The stretch maximum of one band, in log10 space if log-scaled.
     */
    public float getMax() {
        return max[0];
    }

    public float getMin(final int channel) {
        return min[channel];
    }

    public float getMax(final int channel) {
        return max[channel];
    }

    public boolean isLogScaled(final int channel) {
        return logScaled[channel];
    }

    public float getGamma(final int channel) {
        return gamma[channel];
    }

    /**
     * Added to the stretched value before truncation to the byte index: 0.5 to round, 0 to truncate.
     */
    public float getRounding(final int channel) {
        return rounding[channel];
    }

    /**
     * The palette of one band as 256 ARGB colours, indexed by the stretched byte index; null for RGB.
     */
    public int[] getLut() {
        return lut != null ? lut.clone() : null;
    }

    /**
     * The colour of valid geophysical values as the colour program computes it, in float arithmetic like the shader.
     *
     * @param values one value, or three for RGB
     * @return the colour as ARGB, not pre-multiplied
     */
    public int colourOf(final float... values) {
        if (values.length != bands) {
            throw new IllegalArgumentException(bands + " values expected, got " + values.length);
        }
        if (bands == 1) {
            return lut[byteIndex(values[0], 0)];
        }
        int argb = 0xFF000000;
        for (int c = 0; c < 3; c++) {
            argb |= gammaCorrected(byteIndex(values[c], c), gamma[c]) << (16 - 8 * c);
        }
        return argb;
    }

    /**
     * The value stretched to 0..255, rounded or truncated and clamped as SNAP's byte conversion does; a value without
     * a logarithm maps to 0.
     */
    private int byteIndex(final float value, final int channel) {
        final float v = logScaled[channel] ? (value > 0 ? (float) Math.log10(value) : Float.NEGATIVE_INFINITY) : value;
        final float range = max[channel] - min[channel];
        float t = range != 0 ? (v - min[channel]) / range : 0f;
        if (Float.isNaN(t)) {
            t = 0f;
        }
        t = Math.max(0f, Math.min(1f, t));
        return Math.min(255, (int) Math.floor(t * 255f + rounding[channel]));
    }

    /**
     * SNAP's gamma curve ({@code MathUtils.createGammaCurve}): the index to the power gamma, times 256, truncated and
     * clamped; the identity for gamma 1.
     */
    private static int gammaCorrected(final int index, final float gamma) {
        final int j = (int) Math.floor(Math.pow(index / 255f, gamma) * 256f);
        return Math.max(0, Math.min(255, j));
    }

    @Override
    public String toString() {
        return "ShaderColouring{bands=" + bands + ", min=" + Arrays.toString(min) + ", max=" + Arrays.toString(max) +
                ", logScaled=" + Arrays.toString(logScaled) + ", gamma=" + Arrays.toString(gamma) +
                ", rounding=" + Arrays.toString(rounding) + '}';
    }
}
