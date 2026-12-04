package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.WorldWindow;
import gov.nasa.worldwind.geom.Angle;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.view.orbit.BasicOrbitView;
import org.esa.snap.core.datamodel.GeoPos;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ProductTourTest {

    private static final GeoPos[] AREA = {
            new GeoPos(10, 20), new GeoPos(10, 21), new GeoPos(11, 21), new GeoPos(11, 20)
    };

    private BasicOrbitView view;
    private WorldWindow wwd;
    private final AtomicLong now = new AtomicLong(1000);
    private ProductTour tour;
    private Angle heading = Angle.fromDegrees(15);

    @Before
    public void setUp() {
        view = mock(BasicOrbitView.class);
        when(view.getCenterPosition()).thenReturn(Position.fromDegrees(45, -70, 0));
        when(view.getHeading()).thenAnswer(i -> heading);
        when(view.getPitch()).thenReturn(Angle.ZERO);
        when(view.getZoom()).thenReturn(1.0e7);
        when(view.getFieldOfView()).thenReturn(Angle.fromDegrees(45));
        wwd = mock(WorldWindow.class);
        when(wwd.getView()).thenReturn(view);
        tour = new ProductTour(wwd, now::get, false);
    }

    private double targetZoom() {
        final double[] target = FlyTo.target(AREA);
        return FlyTo.fitElevation(view, target[3], target[4]) * ProductTour.TILTED_DISTANCE_FACTOR;
    }

    @Test
    @STTM("SNAP-4380")
    public void testStartFliesToProductTilted() {
        final AtomicInteger changes = new AtomicInteger();
        tour.addChangeListener(changes::incrementAndGet);

        assertTrue(tour.start(AREA));

        final ArgumentCaptor<Position> centre = ArgumentCaptor.forClass(Position.class);
        final ArgumentCaptor<Double> zoom = ArgumentCaptor.forClass(Double.class);
        verify(view).addPanToAnimator(any(Position.class), centre.capture(), eq(heading), eq(heading),
                                      eq(Angle.ZERO), eq(Angle.fromDegrees(ProductTour.TILT_DEG)),
                                      eq(1.0e7), zoom.capture(), eq(tour.getFlightMs()), eq(true));
        assertEquals(10.5, centre.getValue().getLatitude().degrees, 1e-9);
        assertEquals(20.5, centre.getValue().getLongitude().degrees, 1e-9);
        // closer than a straight-down view of the area
        assertEquals(targetZoom(), zoom.getValue(), 1e-6);
        // WorldWind's own duration for the distance
        assertTrue(tour.getFlightMs() >= ProductTour.MIN_FLIGHT_MS);
        assertTrue(tour.getFlightMs() <= ProductTour.MAX_FLIGHT_MS);
        assertTrue(tour.isActive());
        assertEquals(ProductTour.Phase.FLYING, tour.getPhase());
        assertEquals(1, changes.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testTurnStartsWhenCentreArrivesNotWhenAnimatorEnds() {
        tour.start(AREA);
        final long flight = tour.getFlightMs();
        final long arrival = (long) Math.ceil(ProductTour.CENTRE_ARRIVAL * flight);
        // WorldWind's animator runs on: it would settle tilt and zoom after the centre has arrived
        when(view.isAnimating()).thenReturn(true);

        now.addAndGet(arrival - 1);
        tour.tick();
        assertEquals("centre not there yet", ProductTour.Phase.FLYING, tour.getPhase());

        // part-way through the tilt and zoom when the centre arrives
        when(view.getPitch()).thenReturn(Angle.fromDegrees(ProductTour.TILT_DEG - 10));
        when(view.getZoom()).thenReturn(60_000.0);
        now.addAndGet(1);
        tour.tick();
        assertEquals(ProductTour.Phase.TURNING, tour.getPhase());
        // the tour takes the camera from WorldWind's animator: once before the flight, once now
        verify(view, atLeast(2)).stopAnimations();

        // the tilt and zoom settle in the time the flight had left, while the turn has begun
        now.addAndGet(Math.max(ProductTour.MIN_SETTLE_MS, flight - arrival));
        tour.tick();
        verify(view).setPitch(Angle.fromDegrees(ProductTour.TILT_DEG));
        final ArgumentCaptor<Double> zoom = ArgumentCaptor.forClass(Double.class);
        verify(view, atLeastOnce()).setZoom(zoom.capture());
        assertEquals(targetZoom(), zoom.getValue(), 1e-6);

        now.addAndGet(ProductTour.TURN_MS);
        tour.tick();
        verify(view).setHeading(Angle.fromDegrees(15 + ProductTour.TURN_DEG));
        assertEquals(ProductTour.Phase.ARRIVED, tour.getPhase());
        // the tour stays on until the user flies back
        assertTrue(tour.isActive());
    }

    @Test
    @STTM("SNAP-4380")
    public void testTurnEasesHalfwayAtHalfTime() {
        tour.start(AREA);
        now.addAndGet(tour.getFlightMs());
        tour.tick();
        assertEquals(ProductTour.Phase.TURNING, tour.getPhase());
        now.addAndGet(ProductTour.TURN_MS / 2);
        tour.tick();
        verify(view).setHeading(Angle.fromDegrees(15 + ProductTour.TURN_DEG / 2));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlightThatEndsEarlyStartsTurn() {
        tour.start(AREA);
        // the animator has ended before the centre-arrival time (WorldWind stopped it)
        when(view.isAnimating()).thenReturn(false);
        now.addAndGet(10);
        tour.tick();
        assertEquals("not before the animator's first frames", ProductTour.Phase.FLYING, tour.getPhase());
        now.addAndGet(200);
        tour.tick();
        assertEquals(ProductTour.Phase.TURNING, tour.getPhase());
    }

    @Test
    @STTM("SNAP-4380")
    public void testReturnHomeFliesBackStraightDown() {
        final Position home = view.getCenterPosition();
        tour.start(AREA);
        when(view.getCenterPosition()).thenReturn(Position.fromDegrees(10.5, 20.5, 0));
        when(view.getPitch()).thenReturn(Angle.fromDegrees(ProductTour.TILT_DEG));
        when(view.getZoom()).thenReturn(50_000.0);
        final Angle homeHeading = heading;
        heading = Angle.fromDegrees(45);
        final AtomicInteger changes = new AtomicInteger();
        tour.addChangeListener(changes::incrementAndGet);

        tour.returnHome();

        verify(view).addPanToAnimator(Position.fromDegrees(10.5, 20.5, 0), home, heading, homeHeading,
                                      Angle.fromDegrees(ProductTour.TILT_DEG), Angle.ZERO, 50_000.0, 1.0e7, true);
        assertFalse(tour.isActive());
        assertEquals(1, changes.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testUserInputStopsTurnButKeepsTour() {
        tour.start(AREA);
        now.addAndGet(tour.getFlightMs());
        tour.tick();
        assertEquals(ProductTour.Phase.TURNING, tour.getPhase());

        tour.stopMoving();
        assertEquals(ProductTour.Phase.ARRIVED, tour.getPhase());
        assertTrue(tour.isActive());
        clearInvocations(view);
        now.addAndGet(1000);
        tour.tick();
        verify(view, never()).setHeading(any());
    }

    @Test
    @STTM("SNAP-4380")
    public void testCancelEndsWithoutMoving() {
        tour.start(AREA);
        tour.cancel();
        assertFalse(tour.isActive());
        // only the flight there
        verify(view).addPanToAnimator(any(Position.class), any(Position.class), any(Angle.class), any(Angle.class),
                                      any(Angle.class), any(Angle.class), anyDouble(), anyDouble(), anyLong(),
                                      anyBoolean());
    }

    @Test
    @STTM("SNAP-4380")
    public void testNothingToTour() {
        assertFalse(tour.start(null));
        assertFalse(tour.start(new GeoPos[]{null, new GeoPos(Double.NaN, Double.NaN)}));
        assertFalse(new ProductTour(null, now::get, false).start(AREA));
        assertFalse(tour.isActive());
        tour.returnHome();
        verify(view, never()).stopAnimations();
    }

    @Test
    @STTM("SNAP-4380")
    public void testEase() {
        assertEquals(0.0, ProductTour.ease(0), 0);
        assertEquals(0.5, ProductTour.ease(0.5), 1e-12);
        assertEquals(1.0, ProductTour.ease(1), 0);
        assertEquals(1.0, ProductTour.ease(2), 0);
        // at rest at both ends
        assertTrue(ProductTour.ease(0.01) < 0.001);
        assertTrue(ProductTour.ease(0.99) > 0.999);
        // ease-out starts at speed and ends at rest
        assertEquals(0.0, ProductTour.easeOut(0), 0);
        assertEquals(1.0, ProductTour.easeOut(1), 0);
        assertTrue(ProductTour.easeOut(0.1) > 0.15);
        assertTrue(ProductTour.easeOut(0.99) > 0.999);
    }
}
