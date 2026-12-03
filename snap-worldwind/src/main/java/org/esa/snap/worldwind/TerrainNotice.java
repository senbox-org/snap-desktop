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

import org.esa.snap.core.datamodel.Product;
import org.esa.snap.worldwind.model.TerrainGeometry;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;

/**
 * A notice under the toolbar for each shown product still in radar geometry: its pixels are geo-coded on the
 * ellipsoid, so on WorldWind's terrain they are displaced wherever there is relief. It offers to flatten the terrain
 * (vertical exaggeration 0) and can be dismissed per product while it is open. More than
 * {@link #MAX_ROWS} products share one row, with one button to dismiss them all. Hidden while there is nothing to
 * say, and while the terrain is flat (the products then lie right). Used on the EDT.
 */
class TerrainNotice extends JPanel {

    private static final String SHARED_MESSAGE =
            "positions are off in relief. Run Terrain Correction, or flatten the terrain.";
    static final String MESSAGE = "Not terrain corrected: " + SHARED_MESSAGE;
    static final String FLATTEN = "flattenTerrain";
    static final String DISMISS = "dismiss";
    static final int MAX_ROWS = 3;

    // dismissed products, shared by all views while the product is open; weakly held, so closed products are not
    // kept (a product opened again is a new instance and gets the notice again)
    private static final Set<Product> DISMISSED = Collections.newSetFromMap(new WeakHashMap<>());

    private final ProductVisibility visibility;
    private final ExaggerationControl exaggeration;
    // the products of the view, in the order added; only those in radar geometry are kept
    private final Set<Product> products = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Product> order = new ArrayList<>();
    private final Map<Product, JComponent> rows = new LinkedHashMap<>();
    private BiConsumer<Product, Boolean> visibilityListener;
    private Runnable exaggerationListener;

    TerrainNotice(final ProductVisibility visibility, final ExaggerationControl exaggeration) {
        this.visibility = visibility;
        this.exaggeration = exaggeration;
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setVisible(false);
    }

    /**
     * Follows the visibility of the products; called when the view starts following SNAP.
     */
    void connect() {
        if (visibilityListener == null) {
            visibilityListener = (product, visible) -> {
                if (products.contains(product)) {
                    update();
                }
            };
            visibility.addListener(visibilityListener);
        }
        if (exaggerationListener == null) {
            exaggerationListener = this::update;
            exaggeration.addChangeListener(exaggerationListener);
        }
        update();
    }

    /**
     * Stops following the visibility and the exaggeration, so that the shared {@link ProductVisibility} does not
     * keep a closed view.
     */
    void disconnect() {
        if (visibilityListener != null) {
            visibility.removeListener(visibilityListener);
            visibilityListener = null;
        }
        if (exaggerationListener != null) {
            exaggeration.removeChangeListener(exaggerationListener);
            exaggerationListener = null;
        }
    }

    void addProduct(final Product product) {
        // a product without geo-coding is not on the globe
        if (product == null || TerrainGeometry.geoCoding(product) == null || !TerrainGeometry.isRadarGeometry(product) ||
                !products.add(product)) {
            return;
        }
        order.add(product);
        update();
    }

    void removeProduct(final Product product) {
        if (products.remove(product)) {
            order.remove(product);
            update();
        }
    }

    /**
     * @return the notice row of a product, or null if it shows none
     */
    JComponent getRow(final Product product) {
        return rows.get(product);
    }

    private void update() {
        rows.clear();
        removeAll();
        final List<Product> shown = new ArrayList<>();
        for (Product product : order) {
            if (visibility.isVisible(product) && !DISMISSED.contains(product)) {
                shown.add(product);
            }
        }
        if (shown.size() > MAX_ROWS) {
            final JComponent row = createRow(shown, combinedMessage(shown));
            for (Product product : shown) {
                rows.put(product, row);
            }
            add(row);
        } else {
            for (Product product : shown) {
                final JComponent row = createRow(List.of(product), product.getName() + ": " + MESSAGE);
                rows.put(product, row);
                add(row);
            }
        }
        setVisible(!rows.isEmpty() && exaggeration.get() != 0.0);
        revalidate();
        repaint();
    }

    private static String combinedMessage(final List<Product> products) {
        final StringBuilder names = new StringBuilder();
        for (int i = 0; i < MAX_ROWS; i++) {
            names.append(products.get(i).getName()).append(", ");
        }
        names.append('…');
        return products.size() + " products are not terrain corrected (" + names + "): " + SHARED_MESSAGE;
    }

    private JComponent createRow(final List<Product> products, final String message) {
        final JPanel row = new JPanel(new BorderLayout(8, 0));
        final Color background = UIManager.getColor("info");
        final Color foreground = UIManager.getColor("infoText");
        if (background != null) {
            row.setBackground(background);
        }
        row.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Separator.foreground") != null ?
                        UIManager.getColor("Separator.foreground") : Color.GRAY),
                BorderFactory.createEmptyBorder(2, 6, 2, 2)));
        final JLabel label = new JLabel(message);
        if (foreground != null) {
            label.setForeground(foreground);
        }
        row.add(label, BorderLayout.CENTER);

        final JButton flatten = new JButton("Flatten terrain");
        flatten.setName(FLATTEN);
        flatten.setToolTipText("Set the vertical exaggeration to 0, where products in radar geometry lie right");
        flatten.addActionListener(e -> exaggeration.set(0.0));
        final JButton dismiss = new JButton("×");
        dismiss.setName(DISMISS);
        dismiss.setToolTipText(products.size() == 1
                               ? "Hide this notice for " + products.get(0).getName() + " while it is open"
                               : "Hide this notice for these " + products.size() + " products while they are open");
        dismiss.addActionListener(e -> {
            DISMISSED.addAll(products);
            update();
        });
        final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        buttons.setOpaque(false);
        buttons.add(flatten);
        buttons.add(dismiss);
        row.add(buttons, BorderLayout.EAST);
        return row;
    }
}
