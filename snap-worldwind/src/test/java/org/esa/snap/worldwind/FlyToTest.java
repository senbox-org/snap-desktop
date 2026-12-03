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

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.View;
import gov.nasa.worldwind.WorldWindow;
import gov.nasa.worldwind.geom.Angle;
import gov.nasa.worldwind.geom.Position;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.worldwind.model.GeoBounds;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import javax.swing.AbstractButton;
import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class FlyToTest {

    @Test
    @STTM("SNAP-4380")
    public void testFitElevation() {
        assertEquals(14485, FlyTo.fitElevation(10000, 45), 1);
        assertEquals(10000 / (2 * Math.tan(Math.toRadians(22.5))) * 1.2, FlyTo.fitElevation(10000, 45), 1e-6);
        // close-ups stop at 2 km
        assertEquals(2000, FlyTo.fitElevation(100, 45), 0.0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToCentresAndFitsTheLargerSpan() {
        final WorldWindow wwd = mock(WorldWindow.class);
        final View view = mock(View.class);
        when(wwd.getView()).thenReturn(view);
        when(view.getFieldOfView()).thenReturn(Angle.fromDegrees(45));

        // 0.1 degrees of latitude (about 11.1 km) by 0.1 degrees of longitude at the equator
        FlyTo.flyTo(wwd, box(-0.05, 0.05, 20.0, 20.1));

        final ArgumentCaptor<Position> centre = ArgumentCaptor.forClass(Position.class);
        final ArgumentCaptor<Double> elevation = ArgumentCaptor.forClass(Double.class);
        verify(view).goTo(centre.capture(), elevation.capture());
        assertEquals(0.0, centre.getValue().getLatitude().degrees, 1e-9);
        assertEquals(20.05, centre.getValue().getLongitude().degrees, 1e-9);
        final double span = Math.toRadians(0.1) * FlyTo.EARTH_RADIUS_M;
        assertEquals(FlyTo.fitElevation(span, 45), elevation.getValue(), 1e-6);

        // the longitude span shrinks towards the poles: the latitude span is the larger one at 60 degrees
        final View view2 = mock(View.class);
        when(wwd.getView()).thenReturn(view2);
        when(view2.getFieldOfView()).thenReturn(Angle.fromDegrees(45));
        FlyTo.flyTo(wwd, box(59.9, 60.1, 10.0, 10.3));
        final ArgumentCaptor<Double> elevation2 = ArgumentCaptor.forClass(Double.class);
        verify(view2).goTo(org.mockito.ArgumentMatchers.any(Position.class), elevation2.capture());
        assertEquals(FlyTo.fitElevation(Math.toRadians(0.2) * FlyTo.EARTH_RADIUS_M, 45), elevation2.getValue(),
                     1e-6);
    }

    @Test
    @STTM("SNAP-4380")
    public void testNorthSouthSpanFitsTheVerticalFieldOfView() {
        // a wide viewport: its vertical field of view is about half the horizontal one
        final WorldWindow wwd = mock(WorldWindow.class);
        final View view = mockView(wwd);
        when(view.getViewport()).thenReturn(new java.awt.Rectangle(0, 0, 800, 400));
        // 250 km north to south, narrow east to west
        final double latDeg = Math.toDegrees(250_000 / FlyTo.EARTH_RADIUS_M);
        FlyTo.flyTo(wwd, box(-latDeg / 2, latDeg / 2, 20.0, 20.1));

        final ArgumentCaptor<Double> elevation = ArgumentCaptor.forClass(Double.class);
        verify(view).goTo(org.mockito.ArgumentMatchers.any(Position.class), elevation.capture());
        final double vfov = 2 * Math.atan(Math.tan(Math.toRadians(22.5)) * 400 / 800);
        final double seenNorthSouth = 2 * elevation.getValue() * Math.tan(vfov / 2);
        assertTrue("the frame fits: " + seenNorthSouth, seenNorthSouth >= 250_000);
        assertEquals(FlyTo.fitElevation(250_000, Math.toDegrees(vfov)), elevation.getValue(), 1e-3);

        // the boundary form too
        final WorldWindow wwd2 = mock(WorldWindow.class);
        final View view2 = mockView(wwd2);
        when(view2.getViewport()).thenReturn(new java.awt.Rectangle(0, 0, 800, 400));
        FlyTo.flyTo(wwd2, new GeoPos[]{new GeoPos(-latDeg / 2, 20.0), new GeoPos(-latDeg / 2, 20.1),
                new GeoPos(latDeg / 2, 20.1), new GeoPos(latDeg / 2, 20.0)});
        final ArgumentCaptor<Double> elevation2 = ArgumentCaptor.forClass(Double.class);
        verify(view2).goTo(org.mockito.ArgumentMatchers.any(Position.class), elevation2.capture());
        assertEquals(elevation.getValue(), elevation2.getValue(), 1e-3);

        // an east-west frame in the same viewport still fits the horizontal field of view
        final WorldWindow wwd3 = mock(WorldWindow.class);
        final View view3 = mockView(wwd3);
        when(view3.getViewport()).thenReturn(new java.awt.Rectangle(0, 0, 800, 400));
        FlyTo.flyTo(wwd3, box(-0.05, 0.05, 20.0, 20.0 + latDeg));
        final ArgumentCaptor<Double> elevation3 = ArgumentCaptor.forClass(Double.class);
        verify(view3).goTo(org.mockito.ArgumentMatchers.any(Position.class), elevation3.capture());
        assertEquals(FlyTo.fitElevation(250_000, 45), elevation3.getValue(), 1e-3);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyingToASelectionLooksStraightDown() {
        final WorldWindow wwd = mock(WorldWindow.class);
        final gov.nasa.worldwind.view.orbit.BasicOrbitView view =
                mock(gov.nasa.worldwind.view.orbit.BasicOrbitView.class);
        when(wwd.getView()).thenReturn(view);
        when(view.getFieldOfView()).thenReturn(Angle.fromDegrees(45));
        when(view.getHeading()).thenReturn(Angle.fromDegrees(30));
        when(view.getPitch()).thenReturn(Angle.fromDegrees(60));

        FlyTo.flyTo(wwd, box(-0.05, 0.05, 20.0, 20.1));

        // a tilted camera at the fitted distance would see the far edge farther off and the near edge cut
        final ArgumentCaptor<Double> distance = ArgumentCaptor.forClass(Double.class);
        verify(view).addPanToAnimator(org.mockito.ArgumentMatchers.any(Position.class),
                                      org.mockito.ArgumentMatchers.eq(Angle.fromDegrees(30)),
                                      org.mockito.ArgumentMatchers.eq(Angle.ZERO), distance.capture(),
                                      org.mockito.ArgumentMatchers.eq(true));
        assertEquals(FlyTo.fitElevation(Math.toRadians(0.1) * FlyTo.EARTH_RADIUS_M, 45), distance.getValue(), 1e-6);
        verify(view, never()).goTo(org.mockito.ArgumentMatchers.any(), anyDouble());
    }

    @Test
    @STTM("SNAP-4380")
    public void testNoBoundsNoFlight() {
        final WorldWindow wwd = mock(WorldWindow.class);
        final View view = mock(View.class);
        when(wwd.getView()).thenReturn(view);
        FlyTo.flyTo(wwd, null);
        FlyTo.flyTo(wwd, new GeoPos[]{null, new GeoPos(Double.NaN, Double.NaN)});
        FlyTo.flyTo(null, box(0, 1, 0, 1));
        verify(view, never()).goTo(org.mockito.ArgumentMatchers.any(), anyDouble());
    }

    @Test
    @STTM("SNAP-4380")
    public void testToolbarFlyToButton() throws Exception {
        final AnalysisToolBar[] toolBar = new AnalysisToolBar[1];
        SwingUtilities.invokeAndWait(() -> toolBar[0] = new AnalysisToolBar(
                null, null, null, new GlobeCursorSync(), new ArrayList<>(), false));
        final AbstractButton button = toolBar[0].getButton(AnalysisToolBar.FLY_TO);
        assertNotNull(button);
        assertTrue(button.getToolTipText().startsWith("Fly to selection"));
        assertFalse("nothing selected", button.isEnabled());

        final List<String> flights = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            toolBar[0].setFlyToAction(() -> flights.add("flown"));
            toolBar[0].setFlyToEnabled(true);
        });
        assertTrue(button.isEnabled());
        SwingUtilities.invokeAndWait(button::doClick);
        assertEquals(List.of("flown"), flights);

        SwingUtilities.invokeAndWait(() -> toolBar[0].setFlyToEnabled(false));
        assertFalse(button.isEnabled());
    }

    /**
     * The boundary of a lat/lon box, in order around it.
     */
    private static GeoPos[] box(final double minLat, final double maxLat, final double minLon, final double maxLon) {
        return new GeoPos[]{new GeoPos(minLat, minLon), new GeoPos(minLat, maxLon), new GeoPos(maxLat, maxLon),
                new GeoPos(maxLat, minLon)};
    }

    private static View mockView(final WorldWindow wwd) {
        final View view = mock(View.class);
        when(wwd.getView()).thenReturn(view);
        when(view.getFieldOfView()).thenReturn(Angle.fromDegrees(45));
        return view;
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToAProductAcrossTheAntimeridian() {
        final WorldWindow wwd = mock(WorldWindow.class);
        final View view = mockView(wwd);
        // lon 179..-179 (2 degrees wide), lat 10..11, in order around the boundary
        final GeoPos[] boundary = {new GeoPos(11, 179), new GeoPos(11, 180), new GeoPos(11, -179),
                new GeoPos(10, -179), new GeoPos(10, 180), new GeoPos(10, 179)};

        FlyTo.flyTo(wwd, boundary);

        final ArgumentCaptor<Position> centre = ArgumentCaptor.forClass(Position.class);
        final ArgumentCaptor<Double> elevation = ArgumentCaptor.forClass(Double.class);
        verify(view).goTo(centre.capture(), elevation.capture());
        assertEquals(10.5, centre.getValue().getLatitude().degrees, 1e-9);
        assertEquals(180, Math.abs(centre.getValue().getLongitude().degrees), 1e-9);
        // measured on the widest parallel, the 10th
        final double lonSpan = Math.toRadians(2) * FlyTo.EARTH_RADIUS_M * Math.cos(Math.toRadians(10));
        assertEquals(FlyTo.fitElevation(lonSpan, 45), elevation.getValue(), 1e-6);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToAProductAroundAPole() {
        final WorldWindow wwd = mock(WorldWindow.class);
        final View view = mockView(wwd);
        final GeoPos[] ring = new GeoPos[36];
        for (int i = 0; i < ring.length; i++) {
            ring[i] = new GeoPos(-80, 175 - 10 * i);
        }

        FlyTo.flyTo(wwd, ring);

        final ArgumentCaptor<Position> centre = ArgumentCaptor.forClass(Position.class);
        final ArgumentCaptor<Double> elevation = ArgumentCaptor.forClass(Double.class);
        verify(view).goTo(centre.capture(), elevation.capture());
        assertEquals("over the pole", -90, centre.getValue().getLatitude().degrees, 1e-9);
        // the cap is 20 degrees across
        assertEquals(FlyTo.fitElevation(Math.toRadians(20) * FlyTo.EARTH_RADIUS_M, 45), elevation.getValue(), 1e-6);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToAnOrdinaryBoundaryMatchesItsBounds() {
        final WorldWindow wwd = mock(WorldWindow.class);
        final View view = mockView(wwd);
        FlyTo.flyTo(wwd, new GeoPos[]{new GeoPos(-0.05, 20.0), new GeoPos(-0.05, 20.1), new GeoPos(0.05, 20.1),
                new GeoPos(0.05, 20.0)});
        final ArgumentCaptor<Position> centre = ArgumentCaptor.forClass(Position.class);
        final ArgumentCaptor<Double> elevation = ArgumentCaptor.forClass(Double.class);
        verify(view).goTo(centre.capture(), elevation.capture());
        assertEquals(0.0, centre.getValue().getLatitude().degrees, 1e-9);
        assertEquals(20.05, centre.getValue().getLongitude().degrees, 1e-9);
        assertEquals(FlyTo.fitElevation(Math.toRadians(0.1) * FlyTo.EARTH_RADIUS_M, 45), elevation.getValue(), 1e-6);
    }

    @Test(timeout = 5000)
    @STTM("SNAP-4380")
    public void testHugeLongitudeDoesNotHang() {
        // a broken geo-coding may give finite but huge longitudes, which subtracting 360 never brings into range
        final double[] target = FlyTo.target(new GeoPos[]{new GeoPos(10, 1e300), new GeoPos(11, -1e300),
                new GeoPos(11, 1e300)});
        assertNotNull(target);
        assertTrue(Double.isNaN(target[1]) || Math.abs(target[1]) <= 180);
    }

    @Test
    @STTM("SNAP-4380")
    public void testLongitudeSpanIsMeasuredOnTheWidestParallel() {
        // 50..70 N by 60 degrees of longitude: widest on the 50th parallel, not on the 60th through the centre
        final double expected = Math.toRadians(60) * FlyTo.EARTH_RADIUS_M * Math.cos(Math.toRadians(50));
        final double[] target = FlyTo.target(new GeoPos[]{new GeoPos(50, 0), new GeoPos(50, 60), new GeoPos(70, 60),
                new GeoPos(70, 0)});
        assertNotNull(target);
        assertEquals(expected, target[2], 1e-6);

        final WorldWindow wwd = mock(WorldWindow.class);
        final View view = mockView(wwd);
        FlyTo.flyTo(wwd, box(50, 70, 0, 60));
        final ArgumentCaptor<Double> elevation = ArgumentCaptor.forClass(Double.class);
        verify(view).goTo(org.mockito.ArgumentMatchers.any(Position.class), elevation.capture());
        assertEquals(FlyTo.fitElevation(expected, 45), elevation.getValue(), 1e-6);

        // across the equator the equator is the widest
        final double[] acrossEquator = FlyTo.target(new GeoPos[]{new GeoPos(-10, 0), new GeoPos(-10, 60),
                new GeoPos(30, 60), new GeoPos(30, 0)});
        assertEquals(Math.toRadians(60) * FlyTo.EARTH_RADIUS_M, acrossEquator[2], 1e-6);
    }

    @Test
    @STTM("SNAP-4380")
    public void testLongInvalidGapIsNotUnwrappedTheShortWay() {
        // a product 200 degrees wide at 60..70 N whose southern edge and western side have no positions (e.g. off the
        // Earth): the last valid position, at 200 E (-160), and the first, at 0, are 160 degrees apart the short way
        // round, which would close the boundary round the pole
        final List<GeoPos> boundary = new ArrayList<>();
        for (int lon = 0; lon <= 200; lon += 10) {
            boundary.add(new GeoPos(70, GeoBounds.normalizeLon(lon)));
        }
        boundary.add(new GeoPos(65, -160));
        boundary.add(new GeoPos(60, -160));
        for (int i = 0; i < 20; i++) {
            boundary.add(i % 2 == 0 ? null : new GeoPos(Double.NaN, Double.NaN));
        }
        final double[] target = FlyTo.target(boundary.toArray(new GeoPos[0]));
        assertNotNull(target);
        assertEquals("not over the pole", 65, target[0], 1e-9);
        assertEquals("the middle of the valid positions", 100, target[1], 1e-9);
        assertEquals(Math.toRadians(200) * FlyTo.EARTH_RADIUS_M * Math.cos(Math.toRadians(60)), target[4], 1e-6);

        // a short gap across the antimeridian is still unwrapped: the area, not longitude 0
        final double[] shortGap = FlyTo.target(new GeoPos[]{new GeoPos(11, 179), null, new GeoPos(11, -179),
                new GeoPos(10, -179), null, new GeoPos(10, 179)});
        assertNotNull(shortGap);
        assertEquals(180, Math.abs(shortGap[1]), 1e-9);

        // a ring round the pole with a short gap is still a ring round the pole
        final GeoPos[] ring = new GeoPos[36];
        for (int i = 0; i < ring.length; i++) {
            ring[i] = i == 7 ? null : new GeoPos(-80, 175 - 10 * i);
        }
        assertEquals(-90, FlyTo.target(ring)[0], 1e-9);
    }

    @Test
    @STTM("SNAP-4380")
    public void testGapAcrossTheEquatorIsMeasuredOnTheEquator() {
        // neighbours at 50 N and 50 S: the boundary crosses the equator between them, where 40 degrees are longest
        assertTrue(FlyTo.isLongGap(40, 50, -50));
        assertTrue(FlyTo.isLongGap(40, -50, 50));
        assertTrue(FlyTo.isLongGap(40, 0, 50));
        // on one side of the equator, the parallel nearer to it
        assertFalse(FlyTo.isLongGap(40, 50, 45));
        assertFalse(FlyTo.isLongGap(40, -50, -45));
    }

    @Test
    @STTM("SNAP-4380")
    public void testOneOrTwoValidPositionsAreFlownToAtADefaultSpan() {
        // e.g. a view extent of which only a corner or two have a position
        final double[] one = FlyTo.target(new GeoPos[]{null, new GeoPos(10, 20), null, null});
        assertNotNull(one);
        assertEquals(10, one[0], 1e-9);
        assertEquals(20, one[1], 1e-9);
        assertEquals(FlyTo.DEFAULT_SPAN_M, one[2], 1e-6);
        assertTrue("well above the 2 km minimum",
                   FlyTo.fitElevation(one[2], 45) > 10 * FlyTo.MIN_ELEVATION_M);

        final double[] two = FlyTo.target(new GeoPos[]{new GeoPos(10, 20), null, new GeoPos(10.001, 20.001)});
        assertNotNull(two);
        assertEquals(10.0005, two[0], 1e-9);
        assertEquals(20.0005, two[1], 1e-9);
        assertEquals(FlyTo.DEFAULT_SPAN_M, two[3], 1e-6);
        assertEquals(FlyTo.DEFAULT_SPAN_M, two[4], 1e-6);

        // two positions farther apart than the default keep their span
        final double[] apart = FlyTo.target(new GeoPos[]{new GeoPos(0, 0), null, new GeoPos(0, 10)});
        assertEquals(Math.toRadians(10) * FlyTo.EARTH_RADIUS_M, apart[4], 1e-6);

        // three valid positions are an area: its own span, however small
        final double[] small = FlyTo.target(new GeoPos[]{new GeoPos(10, 20), new GeoPos(10.001, 20),
                new GeoPos(10.001, 20.001)});
        assertTrue(small[2] < 1000);
    }

    @Test
    @STTM("SNAP-4380")
    public void testPolarRingMissingMoreThanHalfItsLongitudesIsTakenForABand() {
        // a ring round the south pole at 80 S of which only 150 degrees of longitude have positions (Known limits):
        // the way back across the missing 210 degrees is shorter the other way, so the ring cannot be told from a
        // band along the parallel. The camera goes to the middle of the valid positions, not over the pole.
        final GeoPos[] ring = new GeoPos[36];
        for (int i = 0; i < ring.length; i++) {
            final double lon = 175 - 10 * i;
            ring[i] = lon >= 25 ? new GeoPos(-80, lon) : null;
        }
        final double[] target = FlyTo.target(ring);
        assertNotNull(target);
        assertEquals(-80, target[0], 1e-9);
        assertEquals(100, target[1], 1e-9);
    }
}
