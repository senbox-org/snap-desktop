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

import gov.nasa.worldwind.SceneController;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import java.awt.BorderLayout;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The vertical exaggeration of a globe's terrain, 0 to 10 times. At 0 the terrain is flat, which puts products
 * geo-coded on the ellipsoid (SAR products in radar geometry) where they belong. Used on the EDT.
 */
final class ExaggerationControl {

    /**
     * WorldWind 2.2.1 accepts 0: {@code AbstractSceneController.setVerticalExaggeration} stores any value, the
     * tessellator only multiplies elevations by it, and {@code Sector.computeBoundingBox} pads the zero-height box
     * of flat terrain by 10 m (see WorldWind-Review.md 7e, Task 9).
     */
    static final double MIN = 0.0;
    static final double MAX = 10.0;
    /**
     * The exaggeration a new globe starts with. WorldWind's own default is 1, which leaves most terrain hard to see
     * at the scales products are viewed at.
     */
    static final double DEFAULT = 3.0;
    // slider steps per unit of exaggeration: 0..100 is 0..10 in steps of 0.1
    private static final int STEPS = 10;

    private final SceneController sceneController;
    private final Runnable redraw;
    private double value;
    private JSlider slider;
    private JLabel label;
    // set while the slider is moved by set(), so that its change is not applied again
    private boolean updating;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    /**
     * @param sceneController the scene controller to apply the exaggeration to; may be null in tests
     * @param redraw          redraws the globe after a change
     */
    ExaggerationControl(final SceneController sceneController, final Runnable redraw) {
        this.sceneController = sceneController;
        this.redraw = redraw;
        this.value = DEFAULT;
        if (sceneController != null) {
            sceneController.setVerticalExaggeration(value);
        }
    }

    static double clamp(final double v) {
        if (Double.isNaN(v)) {
            return DEFAULT;
        }
        return Math.max(MIN, Math.min(MAX, v));
    }

    void set(final double v) {
        value = clamp(v);
        if (sceneController != null) {
            sceneController.setVerticalExaggeration(value);
        }
        updateComponents();
        for (Runnable listener : listeners) {
            listener.run();
        }
        if (redraw != null) {
            redraw.run();
        }
    }

    /**
     * Called on the EDT after each change of the exaggeration.
     */
    void addChangeListener(final Runnable listener) {
        listeners.add(listener);
    }

    void removeChangeListener(final Runnable listener) {
        listeners.remove(listener);
    }

    double get() {
        return value;
    }

    /**
     * The slider and its label; created once, the toolbar keeps the popup holding it.
     */
    JPanel createPanel() {
        slider = new JSlider(0, (int) Math.round(MAX * STEPS), toSlider(value));
        slider.setName("verticalExaggeration");
        slider.setMajorTickSpacing(STEPS);
        slider.setPaintTicks(true);
        slider.addChangeListener(e -> {
            if (!updating) {
                set(slider.getValue() / (double) STEPS);
            }
        });
        label = new JLabel(text(value));
        final JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        panel.add(label, BorderLayout.NORTH);
        panel.add(slider, BorderLayout.CENTER);
        return panel;
    }

    private void updateComponents() {
        if (label != null) {
            label.setText(text(value));
        }
        if (slider != null && slider.getValue() != toSlider(value)) {
            updating = true;
            try {
                slider.setValue(toSlider(value));
            } finally {
                updating = false;
            }
        }
    }

    private static int toSlider(final double v) {
        return (int) Math.round(v * STEPS);
    }

    /**
     * The label; one decimal, so that the smallest exaggeration reads 0.0x even if it were not exactly 0.
     */
    static String text(final double v) {
        return String.format(Locale.ENGLISH, "Vertical exaggeration %.1f×", v);
    }
}
