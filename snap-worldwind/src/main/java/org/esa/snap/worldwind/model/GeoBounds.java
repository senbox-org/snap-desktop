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
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.util.GeoUtils;

/**
 * Geographic bounding box and ground resolution of a raster, in degrees. Independent of WorldWind.
 */
public class GeoBounds {

    public final double minLat;
    public final double maxLat;
    public final double minLon;
    public final double maxLon;

    public GeoBounds(final double minLat, final double maxLat, final double minLon, final double maxLon) {
        this.minLat = minLat;
        this.maxLat = maxLat;
        this.minLon = minLon;
        this.maxLon = maxLon;
    }

    /**
     * Bounds of the raster's boundary. A raster crossing the antimeridian gets the full longitude range, as a
     * bounding box cannot cross it.
     *
     * @return the bounds, or null if the raster has no valid geo-positions on its boundary
     */
    public static GeoBounds of(final RasterDataNode raster) {
        final GeoPos[] boundary = boundary(raster);
        return boundary != null ? of(boundary) : null;
    }

    /**
     * The raster's boundary, in order around it, as the bounds are computed from.
     *
     * @return the positions, or null if the raster has no geo-coding
     */
    public static GeoPos[] boundary(final RasterDataNode raster) {
        if (raster.getGeoCoding() == null) {
            return null;
        }
        final int step = Math.max(1, (raster.getRasterWidth() + raster.getRasterHeight()) / 100);
        return GeoUtils.createGeoBoundary(raster, null, step, true);
    }

    /**
     * Bounds of a boundary given in order around it (so that a crossing of the antimeridian is seen). A boundary
     * that goes around a pole encloses it: its bounds reach that pole.
     *
     * @return the bounds, or null if no position is valid
     */
    public static GeoBounds of(final GeoPos[] boundary) {
        double minLat = Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        double minLon = Double.MAX_VALUE, maxLon = -Double.MAX_VALUE;
        boolean crossesAntimeridian = false;
        // the longitude travelled along the boundary: about +-360 once round if it encloses a pole
        double winding = 0;
        GeoPos first = null;
        GeoPos previous = null;
        for (GeoPos pos : boundary) {
            if (pos == null || !pos.isValid()) {
                continue;
            }
            final double lon = normalizeLon(pos.lon);
            minLat = Math.min(minLat, pos.lat);
            maxLat = Math.max(maxLat, pos.lat);
            minLon = Math.min(minLon, lon);
            maxLon = Math.max(maxLon, lon);
            if (previous != null) {
                if (Math.abs(lon - normalizeLon(previous.lon)) > 180) {
                    crossesAntimeridian = true;
                }
                winding += normalizeLon(lon - previous.lon);
            } else {
                first = pos;
            }
            previous = pos;
        }
        if (minLat > maxLat) {
            return null;
        }
        winding += normalizeLon(first.lon - previous.lon);
        if (Math.abs(winding) > 180) {
            crossesAntimeridian = true;
            if (maxLat + minLat > 0) {
                maxLat = 90;
            } else {
                minLat = -90;
            }
        }
        if (crossesAntimeridian) {
            minLon = -180;
            maxLon = 180;
        }
        return new GeoBounds(Math.max(-90, minLat), Math.min(90, maxLat), minLon, maxLon);
    }

    /**
     * The longitude in [-180, 180]: 180 stays 180 and -180 stays -180, a longitude beyond either is wrapped. In one
     * step rather than by adding 360 until in range, which never ends for the huge longitudes a broken geo-coding may
     * give. NaN and infinite longitudes give NaN.
     */
    public static double normalizeLon(final double lon) {
        if (lon >= -180 && lon <= 180) {
            return lon;
        }
        final double wrapped = Math.IEEEremainder(lon, 360);
        // halfway values round to even; as before, a longitude wrapped from above ends at 180, from below at -180
        if (wrapped == -180 && lon > 0) {
            return 180;
        }
        return wrapped == 180 && lon < 0 ? -180 : wrapped;
    }

    public boolean crossesAntimeridian() {
        return minLon == -180 && maxLon == 180;
    }

    /**
     * Ground resolution in degrees of latitude per pixel: the smaller of the distances to the next pixel along and
     * across, as great-circle arcs, at the centre of the raster or, where the geo-coding gives no position there (a gap
     * in a swath, say), at the first of the quarter points that has one.
     *
     * @return the resolution, or NaN if it cannot be computed at any of these pixels
     */
    public static double resolutionDeg(final GeoCoding geoCoding, final int width, final int height) {
        final double[][] samples = {{width / 2.0, height / 2.0},
                {width / 4.0, height / 4.0}, {3 * width / 4.0, height / 4.0},
                {width / 4.0, 3 * height / 4.0}, {3 * width / 4.0, 3 * height / 4.0}};
        for (double[] sample : samples) {
            final double res = resolutionAt(geoCoding, sample[0], sample[1]);
            if (!Double.isNaN(res)) {
                return res;
            }
        }
        return Double.NaN;
    }

    private static double resolutionAt(final GeoCoding geoCoding, final double x, final double y) {
        final GeoPos centre = geoCoding.getGeoPos(new PixelPos(x, y), null);
        if (centre == null || !centre.isValid()) {
            return Double.NaN;
        }
        final GeoPos right = geoCoding.getGeoPos(new PixelPos(x + 1, y), null);
        final GeoPos down = geoCoding.getGeoPos(new PixelPos(x, y + 1), null);
        double res = Double.MAX_VALUE;
        if (right != null && right.isValid()) {
            res = Math.min(res, arcDeg(centre, right));
        }
        if (down != null && down.isValid()) {
            res = Math.min(res, arcDeg(centre, down));
        }
        return res == Double.MAX_VALUE || !(res > 0) ? Double.NaN : res;
    }

    static double arcDeg(final GeoPos a, final GeoPos b) {
        final double lat1 = Math.toRadians(a.lat), lat2 = Math.toRadians(b.lat);
        final double dLat = lat2 - lat1, dLon = Math.toRadians(b.lon - a.lon);
        final double h = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return Math.toDegrees(2 * Math.asin(Math.min(1, Math.sqrt(h))));
    }

    /**
     * Number of levels of a tile pyramid whose level 0 tiles are levelZeroDeltaDeg wide and tileSize pixels, so
     * that the last level resolves the given ground resolution, plus one level of oversampling.
     */
    public static int numLevels(final double resolutionDeg, final double levelZeroDeltaDeg, final int tileSize,
                                final int maxLevels) {
        if (!(resolutionDeg > 0)) {
            return Math.min(maxLevels, 10);
        }
        final double levelZeroRes = levelZeroDeltaDeg / tileSize;
        final int last = (int) Math.ceil(Math.log(levelZeroRes / resolutionDeg) / Math.log(2));
        return Math.max(1, Math.min(maxLevels, last + 2));
    }

    /**
     * Most tiles of a product's overview: few enough to render at once and keep for the life of its image.
     */
    public static final int MAX_OVERVIEW_TILES = 16;

    /**
     * Smallest span, in tile pixels, at which a product is drawn: at coarser levels its levels are empty.
     * <p>
     * WorldWind 2.2.1 draws nothing from an empty level, as it falls back on ancestor tiles only (see
     * docs/WorldWind-Review.md, section 7e). An empty level is therefore only one at which the product would be
     * a speck anyway, not one below 16 pixels as first intended.
     */
    static final double MIN_DRAWN_SPAN_PIXELS = 4;

    // beyond any useful level, for products without extent
    private static final int MAX_LEVEL = 30;

    /**
     * The rows and columns of the tiles of a global tiling from -90, -180 that intersect the bounds; a bound on a
     * tile edge does not add the tile beyond it.
     *
     * @return {first row, last row, first column, last column}
     */
    public static int[] tileRange(final GeoBounds b, final double tileDeltaDeg) {
        return new int[]{
                firstTile(b.minLat + 90, tileDeltaDeg), lastTile(b.minLat + 90, b.maxLat + 90, tileDeltaDeg),
                firstTile(b.minLon + 180, tileDeltaDeg), lastTile(b.minLon + 180, b.maxLon + 180, tileDeltaDeg)
        };
    }

    private static int firstTile(final double offset, final double delta) {
        return (int) Math.floor(offset / delta);
    }

    private static int lastTile(final double minOffset, final double maxOffset, final double delta) {
        return Math.max(firstTile(minOffset, delta), (int) Math.ceil(maxOffset / delta) - 1);
    }

    private static int tileCount(final GeoBounds b, final double tileDeltaDeg) {
        final int[] range = tileRange(b, tileDeltaDeg);
        return (range[1] - range[0] + 1) * (range[3] - range[2] + 1);
    }

    /**
     * The level of a product's overview: the finest level, of a pyramid with level 0 tiles levelZeroDeltaDeg wide,
     * at which the product lies on at most {@link #MAX_OVERVIEW_TILES} tiles. Level 0 if even that has more.
     */
    public static int overviewLevel(final GeoBounds b, final double levelZeroDeltaDeg, final int numLevels) {
        final int last = Math.min(numLevels - 1, MAX_LEVEL);
        int level = 0;
        while (level < last && tileCount(b, levelZeroDeltaDeg / (1L << (level + 1))) <= MAX_OVERVIEW_TILES) {
            level++;
        }
        return level;
    }

    /**
     * Number of leading levels at which the product spans fewer than {@link #MIN_DRAWN_SPAN_PIXELS} tile pixels
     * along its larger side; never more than its overview level, so that the overview is drawn.
     */
    public static int emptyLevels(final GeoBounds b, final double levelZeroDeltaDeg, final int tileSize) {
        final double span = Math.max(b.maxLat - b.minLat, b.maxLon - b.minLon);
        final int overview = overviewLevel(b, levelZeroDeltaDeg, MAX_LEVEL + 1);
        int levels = 0;
        while (levels < overview &&
                span * tileSize * (1L << levels) / levelZeroDeltaDeg < MIN_DRAWN_SPAN_PIXELS) {
            levels++;
        }
        return levels;
    }

    @Override
    public String toString() {
        return "GeoBounds[" + minLat + ".." + maxLat + ", " + minLon + ".." + maxLon + "]";
    }
}
