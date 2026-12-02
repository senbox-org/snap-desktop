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
import gov.nasa.worldwind.animation.AnimationSupport;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.geom.Angle;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.view.orbit.BasicOrbitView;
import org.esa.snap.core.datamodel.GeoPos;

import javax.swing.Timer;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;

/**
 * A camera tour of a product: the globe flies to the product, tilting on the way so that its terrain shows, then
 * turns slowly around it. {@link #returnHome} flies back to where the camera was before, looking straight down.
 * Used on the EDT.
 */
final class ProductTour {

    /** The camera's tilt from straight down at the product, in degrees. */
    static final double TILT_DEG = 80.0;
    /** How far the camera turns around the product once there, in degrees. */
    static final double TURN_DEG = 30.0;
    /** How long the turn takes. */
    static final long TURN_MS = 12000;
    /**
     * The camera distance at the product, relative to the distance at which the product fills a straight-down view:
     * a tilted camera sees farther, so it comes closer.
     */
    static final double TILTED_DISTANCE_FACTOR = 0.8;
    /**
     * The flight's duration, scaled by its distance between these, as WorldWind scales its own fly-to.
     */
    static final long MIN_FLIGHT_MS = 2000;
    static final long MAX_FLIGHT_MS = 10000;
    /**
     * WorldWind's fly-to moves the centre during 20 % to 80 % of the flight only: from here on the camera is over the
     * product, and the tour takes over the remaining tilt and zoom while it starts turning, instead of standing still
     * until WorldWind's animator ends.
     */
    static final double CENTRE_ARRIVAL = 0.8;
    /** The shortest settling of tilt and zoom after the take-over. */
    static final long MIN_SETTLE_MS = 300;
    private static final int FRAME_MS = 30;

    enum Phase {
        /** No tour: the camera is the user's. */
        IDLE,
        /** Flying to the product and tilting. */
        FLYING,
        /** Turning around the product. */
        TURNING,
        /** At the product, still; the user may have taken over the camera. */
        ARRIVED
    }

    private final WorldWindow wwd;
    private final LongSupplier clock;
    private final Timer timer;
    // false in tests: the frames are ticked by hand
    private final boolean animated;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final MouseAdapter userInput = new MouseAdapter() {
        @Override
        public void mousePressed(final MouseEvent e) {
            stopMoving();
        }

        @Override
        public void mouseWheelMoved(final MouseWheelEvent e) {
            stopMoving();
        }
    };

    private Phase phase = Phase.IDLE;
    private long phaseStart;
    private Angle turnStartHeading;
    private long flightMs;
    // the camera's end state at the product, and where the tour took over from WorldWind's animator
    private double targetZoom;
    private Angle settleStartPitch;
    private double settleStartZoom;
    private long settleMs;
    // the camera before the tour, flown back to
    private Position homeCentre;
    private Angle homeHeading;
    private double homeZoom;

    ProductTour(final WorldWindow wwd) {
        this(wwd, System::currentTimeMillis, true);
    }

    /**
     * @param clock    milliseconds; replaced in tests
     * @param animated false in tests, which call {@link #tick} themselves
     */
    ProductTour(final WorldWindow wwd, final LongSupplier clock, final boolean animated) {
        this.wwd = wwd;
        this.clock = clock;
        this.timer = new Timer(FRAME_MS, e -> tick());
        this.animated = animated;
        if (wwd instanceof Component) {
            // a drag or a zoom by the user ends the camera's own movement: it would fight the user
            ((Component) wwd).addMouseListener(userInput);
            ((Component) wwd).addMouseWheelListener(userInput);
        }
    }

    /**
     * True from the start of a tour until {@link #returnHome} or {@link #cancel}.
     */
    boolean isActive() {
        return phase != Phase.IDLE;
    }

    Phase getPhase() {
        return phase;
    }

    /**
     * The duration of the last flight to a product.
     */
    long getFlightMs() {
        return flightMs;
    }

    /**
     * Called on the EDT whenever the tour starts or ends.
     */
    void addChangeListener(final Runnable listener) {
        listeners.add(listener);
    }

    /**
     * Starts a tour of the area within a boundary (see {@link FlyTo#flyTo} for its form).
     *
     * @return false, doing nothing, without a valid boundary position or an orbit view
     */
    boolean start(final GeoPos[] boundary) {
        final BasicOrbitView view = orbitView();
        final double[] target = boundary != null ? FlyTo.target(boundary) : null;
        if (view == null || target == null) {
            return false;
        }
        if (phase == Phase.IDLE) {
            homeCentre = view.getCenterPosition();
            homeHeading = heading(view);
            homeZoom = view.getZoom();
        }
        targetZoom = FlyTo.fitElevation(view, target[3], target[4]) * TILTED_DISTANCE_FACTOR;
        final Angle heading = heading(view);
        final Position from = view.getCenterPosition();
        final Position to = Position.fromDegrees(target[0], target[1], 0);
        // WorldWind's own duration for the distance, given explicitly so that the tour knows when the centre arrives
        flightMs = from != null ? AnimationSupport.getScaledTimeMillisecs(from, to, MIN_FLIGHT_MS, MAX_FLIGHT_MS)
                                : MIN_FLIGHT_MS;
        view.stopAnimations();
        view.addPanToAnimator(from, to, heading, heading, pitch(view), Angle.fromDegrees(TILT_DEG),
                              view.getZoom(), targetZoom, flightMs, true);
        changed(view);
        setPhase(Phase.FLYING);
        if (animated) {
            timer.start();
        }
        return true;
    }

    /**
     * Flies back to where the camera was before the tour, looking straight down, and ends the tour.
     */
    void returnHome() {
        if (phase == Phase.IDLE) {
            return;
        }
        timer.stop();
        final BasicOrbitView view = orbitView();
        if (view != null && homeCentre != null) {
            view.stopAnimations();
            view.addPanToAnimator(view.getCenterPosition(), homeCentre, heading(view), homeHeading,
                                  pitch(view), Angle.ZERO, view.getZoom(), homeZoom, true);
            changed(view);
        }
        setPhase(Phase.IDLE);
    }

    /**
     * Ends the tour where the camera is, as another camera move (Fly to) takes over.
     */
    void cancel() {
        timer.stop();
        if (phase != Phase.IDLE) {
            setPhase(Phase.IDLE);
        }
    }

    void dispose() {
        timer.stop();
        if (wwd instanceof Component) {
            ((Component) wwd).removeMouseListener(userInput);
            ((Component) wwd).removeMouseWheelListener(userInput);
        }
    }

    /**
     * The user took the camera: the flight or the turn stops, the tour stays on so that the globe button can still
     * return.
     */
    void stopMoving() {
        if (phase == Phase.FLYING || phase == Phase.TURNING) {
            timer.stop();
            setPhase(Phase.ARRIVED);
        }
    }

    /**
     * One frame: once the centre has arrived, takes over from WorldWind's animator (or once that has ended, if
     * earlier), then turns the camera while the tilt and zoom settle in the time the flight had left.
     */
    void tick() {
        final BasicOrbitView view = orbitView();
        if (view == null) {
            timer.stop();
            return;
        }
        final long now = clock.getAsLong();
        if (phase == Phase.FLYING) {
            final long flown = now - phaseStart;
            final boolean arrived = flown >= CENTRE_ARRIVAL * flightMs;
            // the animator reports itself running from its first frame on only
            final boolean ended = flown >= FRAME_MS * 4L && !view.isAnimating();
            if (!arrived && !ended) {
                return;
            }
            view.stopAnimations();
            turnStartHeading = heading(view);
            settleStartPitch = pitch(view);
            settleStartZoom = view.getZoom();
            settleMs = Math.max(MIN_SETTLE_MS, flightMs - flown);
            setPhase(Phase.TURNING);
            return;
        }
        if (phase == Phase.TURNING) {
            final long elapsed = now - phaseStart;
            final double f = Math.min(1.0, elapsed / (double) TURN_MS);
            // ease-out: the tilt and zoom are moving already when the tour takes over
            final double s = easeOut(elapsed / (double) settleMs);
            view.setPitch(Angle.fromDegrees(settleStartPitch.degrees + (TILT_DEG - settleStartPitch.degrees) * s));
            view.setZoom(settleStartZoom + (targetZoom - settleStartZoom) * s);
            view.setHeading(Angle.fromDegrees(turnStartHeading.degrees + TURN_DEG * ease(f)));
            changed(view);
            if (f >= 1.0) {
                timer.stop();
                setPhase(Phase.ARRIVED);
            }
        }
    }

    /**
     * Ends at rest, starting at speed.
     */
    static double easeOut(final double f) {
        final double t = Math.max(0.0, Math.min(1.0, f));
        return 1 - (1 - t) * (1 - t);
    }

    /**
     * Smoothstep: starts and ends at rest.
     */
    static double ease(final double f) {
        final double t = Math.max(0.0, Math.min(1.0, f));
        return t * t * (3 - 2 * t);
    }

    private void setPhase(final Phase next) {
        final boolean wasActive = isActive();
        phase = next;
        phaseStart = clock.getAsLong();
        if (wasActive != isActive()) {
            for (Runnable listener : listeners) {
                listener.run();
            }
        }
    }

    private BasicOrbitView orbitView() {
        if (wwd == null) {
            return null;
        }
        final View view = wwd.getView();
        return view instanceof BasicOrbitView ? (BasicOrbitView) view : null;
    }

    private void changed(final BasicOrbitView view) {
        view.firePropertyChange(AVKey.VIEW, null, view);
        wwd.redraw();
    }

    private static Angle heading(final BasicOrbitView view) {
        return view.getHeading() != null ? view.getHeading() : Angle.ZERO;
    }

    private static Angle pitch(final BasicOrbitView view) {
        return view.getPitch() != null ? view.getPitch() : Angle.ZERO;
    }
}
