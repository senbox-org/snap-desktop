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
import org.esa.snap.core.datamodel.RGBChannelDef;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.datamodel.SampleCoding;
import org.esa.snap.core.image.ImageManager;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Names the colouring of a product image in the disk tile cache: tiles rendered with equal settings may be reused,
 * and any change of the settings that changes a pixel must give another key, as stale tiles would never be noticed.
 */
public final class ImageInfoKey {

    private ImageInfoKey() {
    }

    /**
     * The key of the colours: the raster names, each raster's own log scaling (SNAP stretches every channel, also a
     * single band, by the log setting of the raster's own colours, see {@code ImageManager.createByteIndexedImage})
     * and sample coding (an index band is coloured by class), and the colour settings, with the uncertainty
     * visualisation mode (it changes the palette, see {@code ImageManager.createColorPalette}). Also tells whether a
     * shown image has a view's current colours.
     *
     * @return the hexadecimal SHA-1 of the raster names and the colour settings
     */
    public static String of(final RasterDataNode[] rasters, final ImageInfo info) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(rasters.length);
            for (RasterDataNode raster : rasters) {
                out.writeUTF(raster.getName());
                final ImageInfo own = raster.getImageInfo();
                out.writeBoolean(own != null && own.isLogScaled());
                final SampleCoding coding = raster instanceof Band ? ((Band) raster).getSampleCoding() : null;
                out.writeUTF(coding == null ? "" : coding.getClass().getName() + ":" + coding.getName());
            }
            if (info == null) {
                out.writeBoolean(false);
            } else {
                out.writeBoolean(true);
                write(out, info);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return sha1(bytes.toByteArray());
    }

    /**
     * The key of the colours for the disk tile cache, or null if the colours depend on more than the key holds and the
     * tiles must not be kept on disk: histogram matching (equalise, normalise) stretches by the rasters' statistics,
     * and a band with an uncertainty band (an ancillary variable, see {@code ImageManager.getUncertaintyBand}) may blend
     * in that band's pixels and colours. Bypassing is simpler and safer than keying the statistics or the other band.
     */
    public static String forDiskCache(final RasterDataNode[] rasters, final ImageInfo info) {
        if (info != null && info.getHistogramMatching() != null &&
                info.getHistogramMatching() != ImageInfo.HistogramMatching.None) {
            return null;
        }
        for (RasterDataNode raster : rasters) {
            if (ImageManager.getUncertaintyBand(raster) != null) {
                return null;
            }
        }
        return of(rasters, info);
    }

    /**
     * Watches what the image levels read from the rasters when they are made, which may be after the keys were made:
     * each raster's own log scaling (an RGB channel's own colours, which another view may change) and whether it has
     * an uncertainty band. True, and from then on, once either differs from when the watch was made: the tiles of the
     * keys are then neither read nor written. Cheap enough to ask for each tile.
     */
    public static BooleanSupplier watch(final RasterDataNode[] rasters) {
        final RasterDataNode[] watched = rasters.clone();
        final String initial = liveState(watched);
        final AtomicBoolean changed = new AtomicBoolean();
        return () -> {
            if (!changed.get() && !initial.equals(liveState(watched))) {
                changed.set(true);
            }
            return changed.get();
        };
    }

    private static String liveState(final RasterDataNode[] rasters) {
        final StringBuilder state = new StringBuilder();
        for (RasterDataNode raster : rasters) {
            final ImageInfo own = raster.getImageInfo();
            state.append(own != null && own.isLogScaled() ? 'L' : '-');
            final RasterDataNode uncertainty = ImageManager.getUncertaintyBand(raster);
            state.append(uncertainty != null ? uncertainty.getName() : "").append('|');
        }
        return state.toString();
    }

    private static void write(final DataOutputStream out, final ImageInfo info) throws IOException {
        out.writeBoolean(info.isLogScaled());
        out.writeInt(info.getNoDataColor() != null ? info.getNoDataColor().getRGB() : 0);
        out.writeUTF(String.valueOf(info.getHistogramMatching()));
        // ImageManager.createColorPalette makes another palette for each uncertainty mode, also for a band shown alone
        out.writeUTF(String.valueOf(info.getUncertaintyVisualisationMode()));
        out.writeUTF(String.valueOf(info.getUncertaintyBandName()));
        final ColorPaletteDef palette = info.getColorPaletteDef();
        out.writeBoolean(palette != null);
        if (palette != null) {
            out.writeBoolean(palette.isDiscrete());
            out.writeInt(palette.getNumColors());
            final ColorPaletteDef.Point[] points = palette.getPoints();
            out.writeInt(points.length);
            for (ColorPaletteDef.Point point : points) {
                out.writeDouble(point.getSample());
                out.writeInt(point.getColor() != null ? point.getColor().getRGB() : 0);
            }
        }
        final RGBChannelDef rgb = info.getRgbChannelDef();
        out.writeBoolean(rgb != null);
        if (rgb != null) {
            out.writeBoolean(rgb.isAlphaUsed());
            // red, green, blue and alpha
            for (int i = 0; i < 4; i++) {
                out.writeUTF(String.valueOf(rgb.getSourceName(i)));
                out.writeDouble(rgb.getMinDisplaySample(i));
                out.writeDouble(rgb.getMaxDisplaySample(i));
                out.writeDouble(rgb.getGamma(i));
            }
        }
    }

    static String sha1(final byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
        } catch (NoSuchAlgorithmException e) {
            // every Java platform has SHA-1
            throw new IllegalStateException(e);
        }
    }
}
