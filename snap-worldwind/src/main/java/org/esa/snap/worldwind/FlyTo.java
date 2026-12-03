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
package org.esa.snap.worldwind;

import gov.nasa.worldwind.View;
import gov.nasa.worldwind.WorldWindow;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.geom.Angle;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.view.orbit.BasicOrbitView;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.worldwind.model.GeoBounds;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Moves the globe's camera over an area, looking straight down from high enough to see all of it.
 */
public class FlyTo {

    // WGS84 equatorial radius; the span only sets the camera height, so the ellipsoid's flattening does not matter
    static final double EARTH_RADIUS_M = 6378137.0;

    // margin around the area, so that its edges are not at the border of the view
    private static final double MARGIN = 1.2;

    // the camera's distance from the centre at least, which lies on the terrain surface (see goTo): the view of a
    // very small area stays wide enough to see where it is
    static final double MIN_ELEVATION_M = 2000.0;

    /**
     * The span flown to, at least, when only one or two boundary positions are valid (e.g. a view extent with a
     * corner or two on the Earth): they tell where the area is, not how large it is.
     */
    static final double DEFAULT_SPAN_M = 100_000.0;

    /**
     * Valid boundary positions further apart than this east-west, with invalid ones between them, are not joined the
     * short way round: the boundary may have gone either way through the positions it lacks. Measured in degrees of
     * the equator (see {@link #isLongGap}), so that a few missing points of a ring round a pole, many degrees of
     * longitude but a short way on the ground, still close the ring.
     */
    static final double MAX_GAP_DEG = 30.0;

    /**
     * True if a gap of invalid positions between valid neighbours at two latitudes, {@code stepLon} degrees of
     * longitude apart (the short way), is long: longer than {@link #MAX_GAP_DEG} on the parallel of the neighbour
     * nearer the equator, where a degree of longitude is longest, or on the equator when the neighbours lie on either
     * side of it (or one on it): the gap crosses it.
     */
    static boolean isLongGap(final double stepLon, final double lat1, final double lat2) {
        final double nearestEquator = lat1 * lat2 <= 0 ? 0 : Math.min(Math.abs(lat1), Math.abs(lat2));
        return Math.abs(stepLon) * Math.cos(Math.toRadians(nearestEquator)) > MAX_GAP_DEG;
    }

    private FlyTo() {
    }

    /**
     * Flies to a position looking straight down: from a tilted camera at the fitted distance the far edge of the area
     * would lie farther off and the near edge would be cut off. Other views than WorldWind's orbit view keep their
     * pitch.
     */
    private static void goTo(final View view, final Position centre, final double distance) {
        if (view instanceof BasicOrbitView) {
            final BasicOrbitView orbitView = (BasicOrbitView) view;
            final Angle heading = orbitView.getHeading() != null ? orbitView.getHeading() : Angle.ZERO;
            // as View.goTo does, but towards a nadir view; true ends the centre on the terrain surface, as goTo does,
            // so over high ground the camera is not left at the fitted distance above sea level, inside the relief
            orbitView.stopAnimations();
            orbitView.addPanToAnimator(centre, heading, Angle.ZERO, distance, true);
            orbitView.firePropertyChange(AVKey.VIEW, null, orbitView);
            return;
        }
        view.goTo(centre, distance);
    }

    /**
     * The camera distance at which both spans fit: the east-west one into the horizontal field of view, the
     * north-south one into the vertical, which a viewport wider than high makes the smaller. WorldWind's field of
     * view is the horizontal one. While the viewport's size is unknown (not yet drawn), both fit the horizontal one.
     */
    static double fitElevation(final View view, final double latSpanMetres, final double lonSpanMetres) {
        final double hfovDeg = view.getFieldOfView() != null ? view.getFieldOfView().degrees : 45.0;
        final Rectangle viewport = view.getViewport();
        if (viewport == null || viewport.width <= 0 || viewport.height <= 0) {
            return fitElevation(Math.max(latSpanMetres, lonSpanMetres), hfovDeg);
        }
        final double vfovDeg = Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(hfovDeg) / 2) *
                                                            viewport.height / viewport.width));
        return Math.max(fitElevation(lonSpanMetres, hfovDeg), fitElevation(latSpanMetres, vfovDeg));
    }

    /**
     * Flies (animated) over an area given by its boundary, in order around it. Unlike a {@link GeoBounds}, which
     * takes all longitudes for an area crossing the antimeridian, the boundary is unwrapped across it, so the camera
     * goes to the area rather than to longitude 0. A boundary that goes around a pole puts the camera over the pole.
     *
     * @param boundary the boundary positions, in order, with null (or invalid) placeholders where the edge has no
     *                 position: callers must keep them (see {@code ViewExtentLayer.extentOf(view, n, true)} and
     *                 {@code WWAnalysisToolView.boundaryOf}), as a boundary with them left out looks unbroken. Across
     *                 a run of invalid positions whose valid neighbours lie farther apart than {@link #MAX_GAP_DEG}
     *                 east-west (on the parallel nearer the equator, {@link #isLongGap}), it is unknown which way the
     *                 boundary went: the camera then goes to the middle of the shortest longitude range holding all
     *                 valid positions, and never to a pole. A shorter gap is joined the short way, so that a polar
     *                 ring missing a few points still goes over the pole; a ring missing more than half its
     *                 longitudes cannot be told from a band along its parallel, and the camera goes to the middle of
     *                 its valid positions (Known limits). Only one or two valid positions are flown to at their
     *                 centre, showing at least {@link #DEFAULT_SPAN_M}.
     */
    public static void flyTo(final WorldWindow wwd, final GeoPos[] boundary) {
        if (wwd == null || boundary == null) {
            return;
        }
        final View view = wwd.getView();
        final double[] target = target(boundary);
        if (view == null || target == null) {
            return;
        }
        goTo(view, Position.fromDegrees(target[0], target[1], 0), fitElevation(view, target[3], target[4]));
    }

    /**
     * @return the centre latitude and longitude, the larger span, the north-south span and the east-west span in
     * metres, or null without valid positions
     */
    static double[] target(final GeoPos[] boundary) {
        double minLat = Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        double minLon = Double.MAX_VALUE, maxLon = -Double.MAX_VALUE;
        double firstLon = Double.NaN, previousLon = Double.NaN, unwrapped = Double.NaN;
        double firstLat = Double.NaN, previousLat = Double.NaN;
        final List<Double> lons = new ArrayList<>();
        // a gap: invalid positions since the last valid one; broken: a long gap, across which the way is unknown
        boolean gap = false;
        boolean gapBeforeFirst = false;
        boolean broken = false;
        int valid = 0;
        for (GeoPos pos : boundary) {
            if (pos == null || !pos.isValid()) {
                gap = true;
                continue;
            }
            if (Double.isNaN(previousLon)) {
                firstLon = pos.lon;
                firstLat = pos.lat;
                unwrapped = pos.lon;
                gapBeforeFirst = gap;
            } else {
                final double step = normalizeLon(pos.lon - previousLon);
                broken |= gap && isLongGap(step, previousLat, pos.lat);
                unwrapped += step;
            }
            gap = false;
            valid++;
            previousLon = pos.lon;
            previousLat = pos.lat;
            lons.add(pos.lon);
            minLat = Math.min(minLat, pos.lat);
            maxLat = Math.max(maxLat, pos.lat);
            minLon = Math.min(minLon, unwrapped);
            maxLon = Math.max(maxLon, unwrapped);
        }
        if (minLat > maxLat) {
            return null;
        }
        // closing the boundary, from the last position back to the first
        final double closing = normalizeLon(firstLon - previousLon);
        broken |= (gap || gapBeforeFirst) && isLongGap(closing, previousLat, firstLat);
        final double centreLon;
        final double lonRange;
        if (broken) {
            final double[] range = shortestLonRange(lons);
            centreLon = normalizeLon(range[0] + range[1] / 2);
            lonRange = range[1];
        } else {
            // the longitude travelled once round, back to the first position: about +-360 around a pole
            final double winding = unwrapped + closing - firstLon;
            if (Math.abs(winding) > 180) {
                final boolean north = maxLat + minLat > 0;
                // the cap from the pole to the boundary point farthest from it, across
                final double capDeg = 2 * (north ? 90 - minLat : maxLat + 90);
                final double cap = Math.toRadians(capDeg) * EARTH_RADIUS_M;
                return new double[]{north ? 90 : -90, 0, cap, cap, cap};
            }
            centreLon = normalizeLon((minLon + maxLon) / 2);
            lonRange = maxLon - minLon;
        }
        final double centreLat = (minLat + maxLat) / 2;
        double latSpan = Math.toRadians(maxLat - minLat) * EARTH_RADIUS_M;
        double lonSpan = Math.toRadians(lonRange) * EARTH_RADIUS_M * widestParallelScale(minLat, maxLat);
        if (valid < 3) {
            // a point or two: where the area is, not how large
            latSpan = Math.max(latSpan, DEFAULT_SPAN_M);
            lonSpan = Math.max(lonSpan, DEFAULT_SPAN_M);
        }
        return new double[]{centreLat, centreLon, Math.max(latSpan, lonSpan), latSpan, lonSpan};
    }

    /**
     * The shortest range of longitudes holding all the given ones, as {west, width}: all the circle except its
     * largest empty stretch.
     */
    static double[] shortestLonRange(final List<Double> lons) {
        final double[] sorted = new double[lons.size()];
        for (int i = 0; i < sorted.length; i++) {
            sorted[i] = normalizeLon(lons.get(i));
        }
        Arrays.sort(sorted);
        // the empty stretch from the last longitude round to the first
        double largestGap = sorted[0] + 360 - sorted[sorted.length - 1];
        double west = sorted[0];
        for (int i = 1; i < sorted.length; i++) {
            final double empty = sorted[i] - sorted[i - 1];
            if (empty > largestGap) {
                largestGap = empty;
                west = sorted[i];
            }
        }
        return new double[]{west, 360 - largestGap};
    }

    /**
     * The length of a degree of longitude, relative to the equator, on the widest parallel of a latitude range: the
     * one nearest the equator. Measured on the centre parallel, the span of an area far from the equator would be
     * too small, and its wide (equatorward) edge would be cut off.
     */
    static double widestParallelScale(final double minLat, final double maxLat) {
        final double nearestEquator = minLat <= 0 && maxLat >= 0 ? 0 : Math.min(Math.abs(minLat), Math.abs(maxLat));
        return Math.cos(Math.toRadians(nearestEquator));
    }

    private static double normalizeLon(final double lon) {
        return GeoBounds.normalizeLon(lon);
    }

    /**
     * @return the camera elevation at which a span fills the field of view, with a margin; at least 2 km
     */
    public static double fitElevation(final double spanMetres, final double fovDeg) {
        final double elevation = spanMetres / (2 * Math.tan(Math.toRadians(fovDeg) / 2)) * MARGIN;
        return Math.max(MIN_ELEVATION_M, elevation);
    }
}
