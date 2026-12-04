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

import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where the pixels of a geographic tile fall in a raster: the colour-independent half of rendering a tile. Inverting
 * the geo-coding is the expensive part of a tile and the same for every colouring of a product, so it is kept apart
 * from the colours and cached (see {@link TileGeometryCache}).
 * <p>
 * The geo-coding is inverted on a grid of nodes {@link #GRID_STEP} tile pixels apart and interpolated in between.
 * Only grid cells with a node outside the geo-coding (swath edges) keep a position per pixel, so a tile inside the
 * raster costs a few kilobytes instead of two doubles per pixel. Immutable and thread-safe.
 */
public final class TileGeometry {

    static final int GRID_STEP = 16;

    private static final byte INTERPOLATED = 0;
    private static final byte EXACT = 1;
    // a cell with nodes outside the geo-coding that cannot touch the raster: no positions
    private static final byte OUTSIDE = 2;

    /**
     * Stands for "no pixel of the tile falls on the raster" in a cache, which holds no nulls; never returned by
     * {@link #compute}.
     */
    static final TileGeometry NONE = new TileGeometry(0, 0, 0, 0, new int[1], new int[1], new double[1][1],
                                                      new double[1][1], new byte[1], new float[1][], new float[1][]);

    private final int width;
    private final int height;
    private final int rasterWidth;
    private final int rasterHeight;
    private final int[] nodeX;
    private final int[] nodeY;
    private final double[][] nodePx;
    private final double[][] nodePy;
    private final int cellsX;
    private final int cellsY;
    private final byte[] cellKind;
    // per-pixel positions of the EXACT cells, row by row within the cell; null for the other cells
    private final float[][] cellPx;
    private final float[][] cellPy;
    private final double sourcePixelsPerTilePixel;
    private final long sizeInBytes;

    private TileGeometry(final int width, final int height, final int rasterWidth, final int rasterHeight,
                         final int[] nodeX, final int[] nodeY, final double[][] nodePx, final double[][] nodePy,
                         final byte[] cellKind, final float[][] cellPx, final float[][] cellPy) {
        this.width = width;
        this.height = height;
        this.rasterWidth = rasterWidth;
        this.rasterHeight = rasterHeight;
        this.nodeX = nodeX;
        this.nodeY = nodeY;
        this.nodePx = nodePx;
        this.nodePy = nodePy;
        this.cellsX = cellCount(nodeX);
        this.cellsY = cellCount(nodeY);
        this.cellKind = cellKind;
        this.cellPx = cellPx;
        this.cellPy = cellPy;
        final double nodeSpacing = meanNodeSpacing(nodePx, nodePy, nodeX, nodeY);
        this.sourcePixelsPerTilePixel = Double.isNaN(nodeSpacing) ? exactPixelSpacing() : nodeSpacing;
        this.sizeInBytes = computeSize();
    }

    /**
     * Inverts the geo-coding for the pixel centres of a tile; tile pixel (0, 0) is the north-west corner.
     *
     * @param footprint to skip areas that cannot touch the raster; may be null
     * @return the geometry, or null if the tile cannot touch the raster
     */
    public static TileGeometry compute(final GeoCoding geoCoding, final int rasterWidth, final int rasterHeight,
                                       final Footprint footprint,
                                       final double minLat, final double maxLat, final double minLon, final double maxLon,
                                       final int width, final int height) {
        if (footprint != null && !footprint.mayIntersect(minLat, maxLat, minLon, maxLon)) {
            return null;
        }
        final double dLat = (maxLat - minLat) / height;
        final double dLon = (maxLon - minLon) / width;

        final int[] nodeX = nodePositions(width);
        final int[] nodeY = nodePositions(height);
        final double[][] nodePx = new double[nodeY.length][nodeX.length];
        final double[][] nodePy = new double[nodeY.length][nodeX.length];
        final GeoPos geoPos = new GeoPos();
        final PixelPos pixelPos = new PixelPos();
        final boolean wrap = hasLongitudesBeyond180(geoCoding, rasterWidth, rasterHeight);
        boolean anyInside = false;
        for (int r = 0; r < nodeY.length; r++) {
            for (int c = 0; c < nodeX.length; c++) {
                geoPos.setLocation(maxLat - (nodeY[r] + 0.5) * dLat, minLon + (nodeX[c] + 0.5) * dLon);
                final PixelPos pp = toPixel(geoCoding, geoPos, pixelPos, rasterWidth, rasterHeight, wrap);
                nodePx[r][c] = pp != null ? pp.x : Double.NaN;
                nodePy[r][c] = pp != null ? pp.y : Double.NaN;
                anyInside |= pp != null && isInside(pp.x, pp.y, rasterWidth, rasterHeight);
            }
        }

        final int cellsX = cellCount(nodeX);
        final int cellsY = cellCount(nodeY);
        final byte[] cellKind = new byte[cellsX * cellsY];
        final float[][] cellPx = new float[cellKind.length][];
        final float[][] cellPy = new float[cellKind.length][];
        for (int r = 0; r < cellsY; r++) {
            final int r1 = Math.min(r + 1, nodeY.length - 1);
            final int y0 = nodeY[r];
            final int yEnd = cellEnd(nodeY, r);
            for (int c = 0; c < cellsX; c++) {
                final int c1 = Math.min(c + 1, nodeX.length - 1);
                final boolean exact = Double.isNaN(nodePx[r][c]) || Double.isNaN(nodePx[r][c1]) ||
                        Double.isNaN(nodePx[r1][c]) || Double.isNaN(nodePx[r1][c1]);
                if (!exact) {
                    continue;
                }
                final int cell = r * cellsX + c;
                final int x0 = nodeX[c];
                final int xEnd = cellEnd(nodeX, c);
                if (footprint != null && !footprint.mayIntersect(maxLat - (yEnd + 1) * dLat, maxLat - y0 * dLat,
                                                                 minLon + x0 * dLon, minLon + (xEnd + 1) * dLon)) {
                    cellKind[cell] = OUTSIDE;
                    continue;
                }
                // a node outside the geo-coding (swath edge): every pixel of the cell is inverted
                cellKind[cell] = EXACT;
                final int cellWidth = xEnd - x0 + 1;
                final float[] px = new float[cellWidth * (yEnd - y0 + 1)];
                final float[] py = new float[px.length];
                for (int y = y0; y <= yEnd; y++) {
                    for (int x = x0; x <= xEnd; x++) {
                        final int i = (y - y0) * cellWidth + (x - x0);
                        geoPos.setLocation(maxLat - (y + 0.5) * dLat, minLon + (x + 0.5) * dLon);
                        final PixelPos pp = toPixel(geoCoding, geoPos, pixelPos, rasterWidth, rasterHeight, wrap);
                        px[i] = pp != null ? (float) pp.x : Float.NaN;
                        py[i] = pp != null ? (float) pp.y : Float.NaN;
                        anyInside |= pp != null && isInside(pp.x, pp.y, rasterWidth, rasterHeight);
                    }
                }
                cellPx[cell] = px;
                cellPy[cell] = py;
            }
        }
        final TileGeometry geometry = new TileGeometry(width, height, rasterWidth, rasterHeight, nodeX, nodeY,
                                                       nodePx, nodePy, cellKind, cellPx, cellPy);
        if (!anyInside && !geometry.anyPixelInside()) {
            return null;
        }
        return geometry;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    /**
     * @return the raster x of the centre of tile pixel (x, y), NaN where the geo-coding gives none
     */
    public double pixelX(final int x, final int y) {
        return position(x, y, true);
    }

    /**
     * @return the raster y of the centre of tile pixel (x, y), NaN where the geo-coding gives none
     */
    public double pixelY(final int x, final int y) {
        return position(x, y, false);
    }

    /**
     * Source pixels per tile pixel at pyramid level 0, averaged over the spacings of neighbouring grid nodes in both
     * directions. Where no two neighbouring nodes have positions (a product a few tile pixels wide in a coarse tile,
     * with a geo-coding that has no positions around it) it comes from the per-pixel positions of the exact cells
     * instead, so a coarse tile is never sampled from level 0; NaN only if no tile pixel has a position.
     */
    public double sourcePixelsPerTilePixel() {
        return sourcePixelsPerTilePixel;
    }

    /**
     * The memory held, approximately; what {@link TileGeometryCache} counts against its budget.
     */
    public long sizeInBytes() {
        return sizeInBytes;
    }

    /**
     * The raster positions of all tile pixels, row by row; NaN where there is none. Walks the grid cells once, which
     * is much faster than asking pixel by pixel.
     */
    void positions(final double[] px, final double[] py) {
        for (int r = 0; r < cellsY; r++) {
            final int r1 = Math.min(r + 1, nodeY.length - 1);
            final int y0 = nodeY[r];
            final int y1 = r1 > r ? nodeY[r1] : y0;
            final int yEnd = cellEnd(nodeY, r);
            for (int c = 0; c < cellsX; c++) {
                final int c1 = Math.min(c + 1, nodeX.length - 1);
                final int x0 = nodeX[c];
                final int x1 = c1 > c ? nodeX[c1] : x0;
                final int xEnd = cellEnd(nodeX, c);
                final int cell = r * cellsX + c;
                final byte kind = cellKind[cell];
                final int cellWidth = xEnd - x0 + 1;
                for (int y = y0; y <= yEnd; y++) {
                    final double fy = y1 > y0 ? (y - y0) / (double) (y1 - y0) : 0;
                    for (int x = x0; x <= xEnd; x++) {
                        final int i = y * width + x;
                        if (kind == OUTSIDE) {
                            px[i] = Double.NaN;
                            py[i] = Double.NaN;
                        } else if (kind == EXACT) {
                            final int j = (y - y0) * cellWidth + (x - x0);
                            px[i] = cellPx[cell][j];
                            py[i] = cellPy[cell][j];
                        } else {
                            final double fx = x1 > x0 ? (x - x0) / (double) (x1 - x0) : 0;
                            px[i] = bilinear(nodePx[r][c], nodePx[r][c1], nodePx[r1][c], nodePx[r1][c1], fx, fy);
                            py[i] = bilinear(nodePy[r][c], nodePy[r][c1], nodePy[r1][c], nodePy[r1][c1], fx, fy);
                        }
                    }
                }
            }
        }
    }

    private double position(final int x, final int y, final boolean wantX) {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            return Double.NaN;
        }
        final int c = Math.min(x / GRID_STEP, cellsX - 1);
        final int r = Math.min(y / GRID_STEP, cellsY - 1);
        final int cell = r * cellsX + c;
        final byte kind = cellKind[cell];
        if (kind == OUTSIDE) {
            return Double.NaN;
        }
        final int x0 = nodeX[c];
        final int y0 = nodeY[r];
        if (kind == EXACT) {
            final int j = (y - y0) * (cellEnd(nodeX, c) - x0 + 1) + (x - x0);
            return wantX ? cellPx[cell][j] : cellPy[cell][j];
        }
        final int c1 = Math.min(c + 1, nodeX.length - 1);
        final int r1 = Math.min(r + 1, nodeY.length - 1);
        final int x1 = c1 > c ? nodeX[c1] : x0;
        final int y1 = r1 > r ? nodeY[r1] : y0;
        final double fx = x1 > x0 ? (x - x0) / (double) (x1 - x0) : 0;
        final double fy = y1 > y0 ? (y - y0) / (double) (y1 - y0) : 0;
        final double[][] v = wantX ? nodePx : nodePy;
        return bilinear(v[r][c], v[r][c1], v[r1][c], v[r1][c1], fx, fy);
    }

    private boolean anyPixelInside() {
        final double[] px = new double[width * height];
        final double[] py = new double[width * height];
        positions(px, py);
        for (int i = 0; i < px.length; i++) {
            if (isInside(px[i], py[i], rasterWidth, rasterHeight)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The raster position of a geo-position. With {@code wrap}, a position that the geo-coding does not put on the
     * raster is tried 360 degrees east and west too, and the one nearest the raster is taken: a geo-coding whose
     * longitudes run beyond 180 (a geographic CRS from 179 to 181 degrees, say) does not wrap them itself, so the part
     * of the raster across the antimeridian would otherwise be lost. Nearest rather than first, so that positions
     * just off the raster stay next to it and the interpolation between grid nodes stays continuous. Also used for
     * the globe's pixel readout and cursor ({@code ImageViewGeoUtils.toPixel}).
     */
    static PixelPos toPixel(final GeoCoding geoCoding, final GeoPos geoPos, final PixelPos pixelPos,
                            final int rasterWidth, final int rasterHeight, final boolean wrap) {
        final PixelPos pp = invert(geoCoding, geoPos, pixelPos);
        if (!wrap || pp != null && isInside(pp.x, pp.y, rasterWidth, rasterHeight)) {
            return pp;
        }
        final double lat = geoPos.lat;
        final double lon = geoPos.lon;
        double bestX = pp != null ? pp.x : Double.NaN;
        double bestY = pp != null ? pp.y : Double.NaN;
        double bestDistance = pp != null ? distanceOutside(pp.x, pp.y, rasterWidth, rasterHeight) :
                Double.POSITIVE_INFINITY;
        for (double shift = 360; shift >= -360 && bestDistance > 0; shift -= 720) {
            geoPos.setLocation(lat, lon + shift);
            final PixelPos shifted = invert(geoCoding, geoPos, pixelPos);
            if (shifted != null) {
                final double distance = distanceOutside(shifted.x, shifted.y, rasterWidth, rasterHeight);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestX = shifted.x;
                    bestY = shifted.y;
                }
            }
        }
        geoPos.setLocation(lat, lon);
        if (Double.isNaN(bestX)) {
            return null;
        }
        pixelPos.setLocation(bestX, bestY);
        return pixelPos;
    }

    private static PixelPos invert(final GeoCoding geoCoding, final GeoPos geoPos, final PixelPos pixelPos) {
        final PixelPos pp = geoCoding.getPixelPos(geoPos, pixelPos);
        if (pp == null || !pp.isValid() || Double.isNaN(pp.x) || Double.isNaN(pp.y)) {
            return null;
        }
        return pp;
    }

    private static double distanceOutside(final double x, final double y, final int rasterWidth,
                                          final int rasterHeight) {
        final double dx = Math.max(0, Math.max(-x, x - rasterWidth));
        final double dy = Math.max(0, Math.max(-y, y - rasterHeight));
        return Math.hypot(dx, dy);
    }

    // whether each geo-coding gives longitudes beyond +-180 on rasters of a size: probed once, not on every tile
    // whose geometry is not cached. Weak, so that a closed product's geo-coding is not kept
    private static final Map<GeoCoding, Map<Long, Boolean>> BEYOND_180 =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * True if the geo-coding gives longitudes beyond +-180 on the raster (its corners, edge midpoints or centre): only
     * then are positions tried 360 degrees either side, which costs two more inversions per position off the raster.
     * Probed once per geo-coding and raster size. The globe's tiles, pixel readout and cursor all use this predicate.
     */
    static boolean hasLongitudesBeyond180(final GeoCoding geoCoding, final int rasterWidth, final int rasterHeight) {
        final long size = (long) rasterWidth << 32 | (rasterHeight & 0xffffffffL);
        final Map<Long, Boolean> sizes;
        synchronized (BEYOND_180) {
            sizes = BEYOND_180.computeIfAbsent(geoCoding, g -> new ConcurrentHashMap<>());
        }
        final Boolean known = sizes.get(size);
        if (known != null) {
            return known;
        }
        final boolean beyond = probeLongitudesBeyond180(geoCoding, rasterWidth, rasterHeight);
        sizes.put(size, beyond);
        return beyond;
    }

    private static boolean probeLongitudesBeyond180(final GeoCoding geoCoding, final int rasterWidth,
                                                    final int rasterHeight) {
        final double[] xs = {0.5, rasterWidth / 2.0, rasterWidth - 0.5};
        final double[] ys = {0.5, rasterHeight / 2.0, rasterHeight - 0.5};
        final GeoPos geoPos = new GeoPos();
        final PixelPos pixelPos = new PixelPos();
        for (double y : ys) {
            for (double x : xs) {
                pixelPos.setLocation(x, y);
                final GeoPos pos = geoCoding.getGeoPos(pixelPos, geoPos);
                if (pos != null && pos.isValid() && Math.abs(pos.lon) > 180) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean isInside(final double x, final double y, final int rasterWidth, final int rasterHeight) {
        return x >= 0 && y >= 0 && x < rasterWidth && y < rasterHeight;
    }

    /**
     * Tile pixel positions of the grid nodes: every GRID_STEP pixels and the last pixel.
     */
    static int[] nodePositions(final int size) {
        final int n = (size - 1 + GRID_STEP - 1) / GRID_STEP + 1;
        final int[] positions = new int[Math.max(1, n)];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = Math.min(i * GRID_STEP, size - 1);
        }
        return positions;
    }

    private static int cellCount(final int[] nodes) {
        return Math.max(1, nodes.length - 1);
    }

    /**
     * The last tile pixel of a cell: the last row and column of cells include their far edge.
     */
    private static int cellEnd(final int[] nodes, final int cell) {
        final int next = Math.min(cell + 1, nodes.length - 1);
        final int far = next > cell ? nodes[next] : nodes[cell];
        return next == nodes.length - 1 ? far : far - 1;
    }

    private static double bilinear(final double v00, final double v10, final double v01, final double v11,
                                   final double fx, final double fy) {
        final double top = v00 + (v10 - v00) * fx;
        final double bottom = v01 + (v11 - v01) * fx;
        return top + (bottom - top) * fy;
    }

    private static double meanNodeSpacing(final double[][] nodePx, final double[][] nodePy,
                                          final int[] nodeX, final int[] nodeY) {
        double sum = 0;
        int count = 0;
        for (int r = 0; r < nodeY.length; r++) {
            for (int c = 0; c < nodeX.length; c++) {
                if (Double.isNaN(nodePx[r][c])) {
                    continue;
                }
                if (c + 1 < nodeX.length && !Double.isNaN(nodePx[r][c + 1]) && nodeX[c + 1] > nodeX[c]) {
                    sum += Math.hypot(nodePx[r][c + 1] - nodePx[r][c], nodePy[r][c + 1] - nodePy[r][c]) /
                            (nodeX[c + 1] - nodeX[c]);
                    count++;
                }
                if (r + 1 < nodeY.length && !Double.isNaN(nodePx[r + 1][c]) && nodeY[r + 1] > nodeY[r]) {
                    sum += Math.hypot(nodePx[r + 1][c] - nodePx[r][c], nodePy[r + 1][c] - nodePy[r][c]) /
                            (nodeY[r + 1] - nodeY[r]);
                    count++;
                }
            }
        }
        return count == 0 ? Double.NaN : sum / count;
    }

    /**
     * The ratio from the exact cells: the mean spacing of horizontally and vertically neighbouring pixels with
     * positions or, if no two neighbours have one, the extent of the positions over their extent in tile pixels.
     */
    private double exactPixelSpacing() {
        double sum = 0;
        int count = 0;
        double minPx = Double.POSITIVE_INFINITY, maxPx = Double.NEGATIVE_INFINITY;
        double minPy = Double.POSITIVE_INFINITY, maxPy = Double.NEGATIVE_INFINITY;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int r = 0; r < cellsY; r++) {
            final int y0 = nodeY[r];
            final int yEnd = cellEnd(nodeY, r);
            for (int c = 0; c < cellsX; c++) {
                final int cell = r * cellsX + c;
                if (cellKind[cell] != EXACT) {
                    continue;
                }
                final int x0 = nodeX[c];
                final int cellWidth = cellEnd(nodeX, c) - x0 + 1;
                final float[] px = cellPx[cell];
                final float[] py = cellPy[cell];
                final int cellHeight = yEnd - y0 + 1;
                for (int j = 0; j < cellHeight; j++) {
                    for (int i = 0; i < cellWidth; i++) {
                        final int k = j * cellWidth + i;
                        if (Float.isNaN(px[k])) {
                            continue;
                        }
                        minPx = Math.min(minPx, px[k]);
                        maxPx = Math.max(maxPx, px[k]);
                        minPy = Math.min(minPy, py[k]);
                        maxPy = Math.max(maxPy, py[k]);
                        minX = Math.min(minX, x0 + i);
                        maxX = Math.max(maxX, x0 + i);
                        minY = Math.min(minY, y0 + j);
                        maxY = Math.max(maxY, y0 + j);
                        if (i + 1 < cellWidth && !Float.isNaN(px[k + 1])) {
                            sum += Math.hypot(px[k + 1] - px[k], py[k + 1] - py[k]);
                            count++;
                        }
                        if (j + 1 < cellHeight && !Float.isNaN(px[k + cellWidth])) {
                            sum += Math.hypot(px[k + cellWidth] - px[k], py[k + cellWidth] - py[k]);
                            count++;
                        }
                    }
                }
            }
        }
        if (count > 0) {
            return sum / count;
        }
        if (minX > maxX) {
            return Double.NaN;
        }
        return Math.hypot(maxPx - minPx, maxPy - minPy) / Math.max(1, Math.hypot(maxX - minX, maxY - minY));
    }

    private long computeSize() {
        // array and object headers counted at 16 bytes each
        long bytes = 16L * (8 + 2 * nodeY.length);
        bytes += 4L * (nodeX.length + nodeY.length);
        bytes += 2L * 8 * nodeX.length * nodeY.length;
        bytes += cellKind.length + 2L * 4 * cellKind.length;
        for (float[] px : cellPx) {
            if (px != null) {
                bytes += 2 * (16 + 4L * px.length);
            }
        }
        return bytes;
    }
}
