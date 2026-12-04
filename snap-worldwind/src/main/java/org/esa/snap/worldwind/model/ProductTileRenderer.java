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

import com.bc.ceres.core.ProgressMonitor;
import com.bc.ceres.multilevel.MultiLevelSource;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.image.ColoredBandImageMultiLevelSource;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.util.Optional;

/**
 * Renders geographic tiles of a product image: the tile's lat/lon grid is mapped to raster pixels through the
 * raster's geo-coding, and the pixels are taken from the coloured image pyramid that SNAP's image views use.
 * <p>
 * Independent of WorldWind and thread-safe; tiles may be rendered concurrently.
 */
public class ProductTileRenderer {

    private final GeoCoding geoCoding;
    private final int rasterWidth;
    private final int rasterHeight;
    private final MultiLevelSource imageSource;
    // to skip areas that cannot touch the raster before inverting the geo-coding pixel by pixel; may be null
    private final Footprint footprint;
    // shared by the images of a product with the same geo-coding and raster size; may be null
    private final TileGeometryCache geometryCache;
    private volatile TileStats stats = TileStats.GLOBAL;
    // the rendered tiles of this image on disk; null to keep none
    private volatile TileDiskCache.Binding diskCache;

    /**
     * @param rasters   the rasters of an image view: one, or three for RGB
     * @param imageInfo the colour settings of the view; a copy is used
     */
    public ProductTileRenderer(final RasterDataNode[] rasters, final ImageInfo imageInfo) {
        this(rasters, imageInfo, null);
    }

    /**
     * @param rasters       the rasters of an image view: one, or three for RGB
     * @param imageInfo     the colour settings of the view; a copy is used
     * @param geometryCache tile geometries of the first raster's geo-coding and size; null to cache none
     */
    public ProductTileRenderer(final RasterDataNode[] rasters, final ImageInfo imageInfo,
                               final TileGeometryCache geometryCache) {
        this(rasters[0].getGeoCoding(), rasters[0].getRasterWidth(), rasters[0].getRasterHeight(),
             createImageSource(rasters, imageInfo), geometryCache);
    }

    ProductTileRenderer(final GeoCoding geoCoding, final int rasterWidth, final int rasterHeight,
                        final MultiLevelSource imageSource) {
        this(geoCoding, rasterWidth, rasterHeight, imageSource, null);
    }

    ProductTileRenderer(final GeoCoding geoCoding, final int rasterWidth, final int rasterHeight,
                        final MultiLevelSource imageSource, final TileGeometryCache geometryCache) {
        if (geoCoding == null || !geoCoding.canGetPixelPos()) {
            throw new IllegalArgumentException("The raster has no geo-coding that can compute pixel positions");
        }
        this.geoCoding = geoCoding;
        this.rasterWidth = rasterWidth;
        this.rasterHeight = rasterHeight;
        this.imageSource = imageSource;
        this.footprint = Footprint.of(geoCoding, rasterWidth, rasterHeight);
        this.geometryCache = geometryCache;
    }

    private static MultiLevelSource createImageSource(final RasterDataNode[] rasters, final ImageInfo imageInfo) {
        final ColoredBandImageMultiLevelSource source = ColoredBandImageMultiLevelSource.create(rasters, ProgressMonitor.NULL);
        if (imageInfo != null) {
            source.setImageInfo(imageInfo.clone());
        }
        return source;
    }

    /**
     * Where the stage timings go; the global statistics by default.
     */
    public void setStats(final TileStats stats) {
        this.stats = stats;
    }

    /**
     * Where tiles of a tiling are looked up before rendering and stored after; null to keep none.
     */
    public void setDiskCache(final TileDiskCache.Binding diskCache) {
        this.diskCache = diskCache;
    }

    public TileDiskCache.Binding getDiskCache() {
        return diskCache;
    }

    public GeoCoding getGeoCoding() {
        return geoCoding;
    }

    public int getRasterWidth() {
        return rasterWidth;
    }

    public int getRasterHeight() {
        return rasterHeight;
    }

    public int getLevelCount() {
        return imageSource.getModel().getLevelCount();
    }

    public TileGeometryCache getGeometryCache() {
        return geometryCache;
    }

    /**
     * Renders a tile without caching its geometry. Tile pixel (0, 0) is the north-west corner; pixel centres are
     * sampled.
     *
     * @return the tile, transparent where the product has no data, or null if the tile does not touch the product
     */
    public BufferedImage render(final double minLat, final double maxLat, final double minLon, final double maxLon,
                                final int width, final int height) {
        final TileStats stats = this.stats;
        return render(computeGeometry(minLat, maxLat, minLon, maxLon, width, height, stats), stats);
    }

    /**
     * Renders a tile of a tiling, taking its geometry from the cache when an image of the same tiling (e.g. with
     * other colours) has rendered it before.
     *
     * @return the tile, transparent where the product has no data, or null if the tile does not touch the product
     */
    public BufferedImage render(final TileId id, final double minLat, final double maxLat, final double minLon,
                                final double maxLon, final int width, final int height) {
        final TileStats stats = this.stats;
        final TileDiskCache.Binding diskCache = this.diskCache;
        if (diskCache == null) {
            return render(geometry(id, minLat, maxLat, minLon, maxLon, width, height, stats), stats);
        }
        final long readStart = System.nanoTime();
        final Optional<BufferedImage> cached = diskCache.read(id);
        stats.time(TileStats.Stage.DISK_READ, System.nanoTime() - readStart);
        if (cached.isPresent()) {
            stats.count("diskHit");
            return cached.get() == TileDiskCache.EMPTY ? null : cached.get();
        }
        stats.count("diskMiss");
        final BufferedImage tile = render(geometry(id, minLat, maxLat, minLon, maxLon, width, height, stats), stats);
        // in the background; the tile is not changed after it is returned
        diskCache.write(id, tile, stats);
        return tile;
    }

    /**
     * The geometry of a tile of a tiling, from the cache if there; computed and cached otherwise.
     *
     * @return the geometry, or null if the tile does not touch the product
     */
    public TileGeometry geometry(final TileId id, final double minLat, final double maxLat, final double minLon,
                                 final double maxLon, final int width, final int height) {
        return geometry(id, minLat, maxLat, minLon, maxLon, width, height, stats);
    }

    private TileGeometry geometry(final TileId id, final double minLat, final double maxLat, final double minLon,
                                  final double maxLon, final int width, final int height, final TileStats stats) {
        if (geometryCache == null) {
            return computeGeometry(minLat, maxLat, minLon, maxLon, width, height, stats);
        }
        final TileGeometry cached = geometryCache.get(id);
        if (cached != null) {
            stats.count("geometryHit");
            return cached == TileGeometry.NONE ? null : cached;
        }
        stats.count("geometryMiss");
        // a clear (the product hidden or removed) while the geometry is computed drops it
        final long generation = geometryCache.generation();
        final TileGeometry geometry = computeGeometry(minLat, maxLat, minLon, maxLon, width, height, stats);
        geometryCache.put(id, geometry != null ? geometry : TileGeometry.NONE, generation);
        return geometry;
    }

    private TileGeometry computeGeometry(final double minLat, final double maxLat, final double minLon,
                                         final double maxLon, final int width, final int height, final TileStats stats) {
        final long geocodeStart = System.nanoTime();
        final TileGeometry geometry = TileGeometry.compute(geoCoding, rasterWidth, rasterHeight, footprint,
                                                           minLat, maxLat, minLon, maxLon, width, height);
        if (geometry != null) {
            stats.time(TileStats.Stage.GEOCODE, System.nanoTime() - geocodeStart);
        }
        return geometry;
    }

    private BufferedImage render(final TileGeometry geometry, final TileStats stats) {
        if (geometry == null) {
            return null;
        }
        return sample(geometry, levelForRatio(geometry.sourcePixelsPerTilePixel(), getLevelCount()), stats);
    }

    /**
     * Tile pixel positions of the grid nodes: every {@link TileGeometry#GRID_STEP} pixels and the last pixel.
     */
    static int[] nodePositions(final int size) {
        return TileGeometry.nodePositions(size);
    }

    /**
     * @param ratio source pixels per tile pixel at level 0; NaN when no tile pixel has a position, for which the
     *              coarsest level is taken so that a tile never reads a large area at full resolution
     */
    static int levelForRatio(final double ratio, final int levelCount) {
        if (Double.isNaN(ratio)) {
            return Math.max(0, levelCount - 1);
        }
        if (!(ratio > 1)) {
            return 0;
        }
        final int level = (int) Math.floor(Math.log(ratio) / Math.log(2));
        return Math.max(0, Math.min(levelCount - 1, level));
    }

    /**
     * A tile reads at most this many level pixels per tile pixel: a tile whose pixels spread over a large raster area
     * (a coarse tile of a swath whose geo-coding stretches, or a level chosen from too few valid nodes) is read from a
     * coarser level instead of reading the whole area. A tile at its own level reads up to 4 (just under 2 level
     * pixels per tile pixel each way), twice that when the raster is rotated by 45 degrees to the tile (the box of a
     * diamond), so 8 keeps such tiles at their level.
     */
    static final int MAX_READ_PIXELS_PER_TILE_PIXEL = 8;

    /**
     * Colours a tile: the colour-dependent half of rendering, from the pyramid level that suits the tile, or a coarser
     * one if that would read more than {@link #MAX_READ_PIXELS_PER_TILE_PIXEL} pixels per tile pixel.
     *
     * @return the tile, or null if no tile pixel falls on a readable part of the raster
     */
    BufferedImage sample(final TileGeometry geometry, final int level, final TileStats stats) {
        final int width = geometry.getWidth();
        final int height = geometry.getHeight();
        final double[] px = new double[width * height];
        final double[] py = new double[width * height];
        geometry.positions(px, py);
        final int[] lx = new int[px.length];
        final int[] ly = new int[px.length];
        final BufferedImage tile = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final int lastLevel = Math.max(level, getLevelCount() - 1);
        RenderedImage levelImage;
        Rectangle region;
        for (int l = level; ; l++) {
            levelImage = imageSource.getImage(l);
            region = levelRegion(px, py, rasterWidth, rasterHeight, imageSource.getModel().getScale(l), levelImage,
                                 lx, ly);
            if (region == null || l >= lastLevel || isReadable(region, width, height)) {
                break;
            }
        }
        if (region == null) {
            // no tile pixel falls on a readable part of the raster: absent, as a tile that does not touch it
            return null;
        }
        final long readStart = System.nanoTime();
        // a read that fails throws: the tile is failed (retried later) and never kept on disk. A reader that swallows
        // its errors and gives zeros cannot be told from one that reads zeros
        final Raster data = levelImage.getData(region);
        stats.time(TileStats.Stage.READ, System.nanoTime() - readStart);
        final long colourStart = System.nanoTime();
        final int numBands = data.getNumBands();
        final int[] sample = new int[numBands];
        final int[] argb = new int[width * height];
        for (int i = 0; i < argb.length; i++) {
            if (lx[i] == Integer.MIN_VALUE || !region.contains(lx[i], ly[i])) {
                continue;
            }
            data.getPixel(lx[i], ly[i], sample);
            argb[i] = toArgb(sample, numBands);
        }
        tile.setRGB(0, 0, width, height, argb, 0, width);
        stats.time(TileStats.Stage.COLOUR, System.nanoTime() - colourStart);
        return tile;
    }

    /**
     * The level pixels of the tile pixels that fall on the raster, in lx and ly ({@link Integer#MIN_VALUE} in lx for
     * the others).
     *
     * @return the box of these pixels within the level image, or null if there are none
     */
    static Rectangle levelRegion(final double[] px, final double[] py, final int rasterWidth, final int rasterHeight,
                                 final double scale, final RenderedImage levelImage, final int[] lx, final int[] ly) {
        final Rectangle levelBounds = new Rectangle(levelImage.getMinX(), levelImage.getMinY(),
                                                    levelImage.getWidth(), levelImage.getHeight());
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (int i = 0; i < px.length; i++) {
            if (!TileGeometry.isInside(px[i], py[i], rasterWidth, rasterHeight)) {
                lx[i] = Integer.MIN_VALUE;
                continue;
            }
            lx[i] = Math.min(levelBounds.x + levelBounds.width - 1, (int) Math.floor(px[i] / scale));
            ly[i] = Math.min(levelBounds.y + levelBounds.height - 1, (int) Math.floor(py[i] / scale));
            minX = Math.min(minX, lx[i]);
            minY = Math.min(minY, ly[i]);
            maxX = Math.max(maxX, lx[i]);
            maxY = Math.max(maxY, ly[i]);
        }
        if (minX > maxX) {
            return null;
        }
        final Rectangle region = new Rectangle(minX, minY, maxX - minX + 1, maxY - minY + 1).intersection(levelBounds);
        return region.isEmpty() ? null : region;
    }

    /**
     * True if a region is small enough to read for a tile of this size.
     */
    static boolean isReadable(final Rectangle region, final int width, final int height) {
        return (long) region.width * region.height <= (long) MAX_READ_PIXELS_PER_TILE_PIXEL * width * height;
    }

    static int toArgb(final int[] sample, final int numBands) {
        final int r, g, b, a;
        if (numBands >= 3) {
            r = sample[0];
            g = sample[1];
            b = sample[2];
            a = numBands >= 4 ? sample[3] : 255;
        } else {
            r = g = b = sample[0];
            a = numBands == 2 ? sample[1] : 255;
        }
        return (a & 0xFF) << 24 | (r & 0xFF) << 16 | (g & 0xFF) << 8 | (b & 0xFF);
    }
}
