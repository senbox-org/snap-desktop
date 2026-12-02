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

import com.bc.ceres.multilevel.MultiLevelModel;
import org.esa.snap.core.datamodel.RasterDataNode;

import java.awt.Rectangle;
import java.awt.image.RenderedImage;

/**
 * Renders geographic tiles of a product's geophysical values, uncoloured, for colouring on the GPU (see
 * {@link ShaderColouring}). Placement is as in {@link ProductTileRenderer}, whose tile geometries it shares through
 * the product's {@link TileGeometryCache}; pixels are taken nearest-neighbour from the pyramid level that suits the
 * tile.
 * <p>
 * Independent of WorldWind and thread-safe; tiles may be rendered concurrently.
 */
public class RawTileRenderer {

    private final RasterDataNode[] rasters;
    private final MultiLevelModel model;
    // places tiles only: its coloured image source is never used
    private final ProductTileRenderer placement;
    private volatile TileStats stats = TileStats.GLOBAL;

    /**
     * @param rasters       the rasters of an image view: one, or three for RGB, all of the first raster's size
     * @param geometryCache tile geometries of the first raster's geo-coding and size; null to cache none
     */
    public RawTileRenderer(final RasterDataNode[] rasters, final TileGeometryCache geometryCache) {
        if (rasters.length != 1 && rasters.length != 3) {
            throw new IllegalArgumentException("1 or 3 rasters expected, got " + rasters.length);
        }
        this.rasters = rasters.clone();
        final RasterDataNode first = rasters[0];
        this.model = first.getMultiLevelModel();
        this.placement = new ProductTileRenderer(first.getGeoCoding(), first.getRasterWidth(), first.getRasterHeight(),
                                                 null, geometryCache);
    }

    /**
     * Where the stage timings go; the global statistics by default.
     */
    public void setStats(final TileStats stats) {
        this.stats = stats;
        placement.setStats(stats);
    }

    /**
     * 1, or 3 for RGB.
     */
    public int getBands() {
        return rasters.length;
    }

    /**
     * Renders a tile of a tiling, taking its geometry from the cache when an image of the same tiling has placed it
     * before. Tile pixel (0, 0) is the north-west corner; pixel centres are sampled.
     *
     * @return the tile, or null if the tile does not touch the product
     */
    public RawTile render(final TileId id, final double minLat, final double maxLat, final double minLon,
                          final double maxLon, final int width, final int height) {
        final TileGeometry geometry = placement.geometry(id, minLat, maxLat, minLon, maxLon, width, height);
        if (geometry == null) {
            return null;
        }
        final int level = ProductTileRenderer.levelForRatio(geometry.sourcePixelsPerTilePixel(), model.getLevelCount());
        return sample(geometry, level);
    }

    RawTile sample(final TileGeometry geometry, final int level) {
        final TileStats stats = this.stats;
        final int width = geometry.getWidth();
        final int height = geometry.getHeight();
        final int bands = rasters.length;
        final float[] values = new float[bands * width * height];
        final float[] valid = new float[width * height];
        final RawTile tile = new RawTile(bands, width, height, values, valid);

        final double[] px = new double[width * height];
        final double[] py = new double[width * height];
        geometry.positions(px, py);
        final int[] lx = new int[px.length];
        final int[] ly = new int[px.length];
        // the level that suits the tile, or a coarser one if that would read too large an area (see
        // ProductTileRenderer#MAX_READ_PIXELS_PER_TILE_PIXEL)
        final int lastLevel = Math.max(level, model.getLevelCount() - 1);
        int readLevel = level;
        Rectangle region;
        for (; ; readLevel++) {
            region = ProductTileRenderer.levelRegion(px, py, placement.getRasterWidth(), placement.getRasterHeight(),
                                                     model.getScale(readLevel),
                                                     rasters[0].getGeophysicalImage().getImage(readLevel), lx, ly);
            if (region == null || readLevel >= lastLevel || ProductTileRenderer.isReadable(region, width, height)) {
                break;
            }
        }
        if (region == null) {
            // no tile pixel falls on a readable part of the raster: absent, as a tile that does not touch it
            return null;
        }
        final RenderedImage[] images = new RenderedImage[bands];
        final RenderedImage[] masks = new RenderedImage[bands];
        for (int b = 0; b < bands; b++) {
            images[b] = rasters[b].getGeophysicalImage().getImage(readLevel);
            masks[b] = rasters[b].isValidMaskUsed() && rasters[b].getValidMaskImage() != null ?
                    rasters[b].getValidMaskImage().getImage(readLevel) : null;
        }

        final long readStart = System.nanoTime();
        final float[][] data = new float[bands][];
        final int[][] maskData = new int[bands][];
        for (int b = 0; b < bands; b++) {
            data[b] = images[b].getData(region).getSamples(region.x, region.y, region.width, region.height, 0,
                                                           (float[]) null);
            if (masks[b] != null) {
                maskData[b] = masks[b].getData(region).getSamples(region.x, region.y, region.width, region.height, 0,
                                                                  (int[]) null);
            }
        }
        stats.time(TileStats.Stage.READ, System.nanoTime() - readStart);

        for (int i = 0; i < valid.length; i++) {
            if (lx[i] == Integer.MIN_VALUE || !region.contains(lx[i], ly[i])) {
                continue;
            }
            final int j = (ly[i] - region.y) * region.width + (lx[i] - region.x);
            boolean pixelValid = true;
            for (int b = 0; b < bands && pixelValid; b++) {
                pixelValid = (maskData[b] == null || maskData[b][j] != 0) && Float.isFinite(data[b][j]);
            }
            if (!pixelValid) {
                continue;
            }
            valid[i] = 1f;
            for (int b = 0; b < bands; b++) {
                values[i * bands + b] = data[b][j];
            }
        }
        return tile;
    }
}
