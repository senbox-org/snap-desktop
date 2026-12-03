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

import gov.nasa.worldwind.WorldWindow;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.layers.Layer;
import gov.nasa.worldwind.layers.TiledImageLayer;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.ui.UIUtils;
import org.esa.snap.worldwind.layers.DefaultProductLayer;
import org.esa.snap.worldwind.layers.NaturalEarthLayers;
import org.esa.snap.worldwind.layers.ProductImageLayer;
import org.esa.snap.worldwind.layers.WWLayer;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.SwingUtilities;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.beans.PropertyChangeEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The layers of the analysis view, in groups: base maps, overlays, products, external data and reference layers.
 * Replaces the layer list drawn on the globe and the product list beside it.
 * <p>
 * A layer row switches its layer on and off and sets its opacity. The products are listed one by one instead of
 * their layers: a product row shows or hides everything drawn for that product through {@link ProductVisibility},
 * so that the Product Explorer action and this list agree, and one slider sets the opacity of all products.
 * External data rows can be removed. The list is built when shown and, while shown, rebuilt when layers are added,
 * removed or switched on or off elsewhere; it is dropped when the popup closes, so that the rows do not keep the
 * products they list.
 */
class LayersPopup extends JPopupMenu {

    static final String BASE_MAPS = "Base maps";
    static final String OVERLAYS = "Overlays";
    static final String PRODUCTS = "Products";
    static final String EXTERNAL_DATA = "External data";
    static final String REFERENCE = "Reference";
    private static final List<String> GROUPS = List.of(BASE_MAPS, OVERLAYS, PRODUCTS, EXTERNAL_DATA, REFERENCE);

    private static final int MAX_HEIGHT = 500;
    // the property AbstractLayer.setEnabled fires
    static final String ENABLED = "Enabled";

    private static final class Row {
        final String name;
        final JCheckBox checkBox;
        final JButton removeButton;

        Row(final String name, final JCheckBox checkBox, final JButton removeButton) {
            this.name = name;
            this.checkBox = checkBox;
            this.removeButton = removeButton;
        }
    }

    private final WorldWindow wwd;
    private final DefaultProductLayer productLayer;
    private final ProductImageLayer imageLayer;
    private final ProductVisibility visibility;
    private final ExternalDataPanel externalData;

    private final JPanel content = new JPanel(new GridBagLayout());
    private final JScrollPane scrollPane = new JScrollPane(content);
    private final Map<String, List<Row>> groups = new LinkedHashMap<>();
    private JSlider productOpacitySlider;
    private Icon removeIcon;
    private boolean open;
    private boolean changingFromRow;
    private boolean rebuildPending;
    private int rebuildCount;

    LayersPopup(final WorldWindow wwd, final DefaultProductLayer productLayer, final ProductImageLayer imageLayer,
                final ProductVisibility visibility, final ExternalDataPanel externalData) {
        this.wwd = wwd;
        this.productLayer = productLayer;
        this.imageLayer = imageLayer;
        this.visibility = visibility;
        this.externalData = externalData;

        setLayout(new BorderLayout());
        content.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        add(scrollPane, BorderLayout.CENTER);

        addPopupMenuListener(new PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(final PopupMenuEvent e) {
                opened();
            }

            @Override
            public void popupMenuWillBecomeInvisible(final PopupMenuEvent e) {
                closed();
            }

            @Override
            public void popupMenuCanceled(final PopupMenuEvent e) {
            }
        });
        // products, data files and WMS layers are added and removed while the popup may be open
        wwd.getModel().getLayers().addPropertyChangeListener(this::layersChanged);
        // built when shown (opened), not before
    }

    void opened() {
        open = true;
        rebuild();
    }

    /**
     * Drops the rows: their listeners hold the products and layers listed, which a closed popup must not keep after
     * they are closed or removed. The rows are built again when the popup is shown.
     */
    void closed() {
        open = false;
        groups.clear();
        content.removeAll();
        productOpacitySlider = null;
    }

    /**
     * The layer list also forwards every event of its layers, tiled layers firing one per loaded tile. Only a
     * changed list or a layer switched on or off by code changes the rows; a burst of those makes one rebuild. A
     * closed popup is rebuilt when it opens, and a change made by a row of this popup is already shown by that row.
     */
    private void layersChanged(final PropertyChangeEvent event) {
        if (!AVKey.LAYERS.equals(event.getPropertyName()) && !ENABLED.equals(event.getPropertyName())) {
            return;
        }
        if (SwingUtilities.isEventDispatchThread()) {
            scheduleRebuild();
        } else {
            SwingUtilities.invokeLater(this::scheduleRebuild);
        }
    }

    private void scheduleRebuild() {
        if (!open || changingFromRow || rebuildPending) {
            return;
        }
        rebuildPending = true;
        SwingUtilities.invokeLater(() -> {
            rebuildPending = false;
            if (open) {
                rebuild();
            }
        });
    }

    // a row changes its layer or product without the popup rebuilding itself under the mouse
    private void changeFromRow(final Runnable change) {
        changingFromRow = true;
        try {
            change.run();
        } finally {
            changingFromRow = false;
        }
        wwd.redraw();
    }

    int getRebuildCount() {
        return rebuildCount;
    }

    /**
     * Fills the list from the current layers and product states.
     */
    void rebuild() {
        rebuildCount++;
        groups.clear();
        for (String group : GROUPS) {
            groups.put(group, new ArrayList<>());
        }
        content.removeAll();
        productOpacitySlider = null;

        final List<Layer> productGroupLayers = new ArrayList<>();
        final Map<String, List<Layer>> layersByGroup = new LinkedHashMap<>();
        for (String group : GROUPS) {
            layersByGroup.put(group, new ArrayList<>());
        }
        for (Layer layer : wwd.getModel().getLayers()) {
            if (LayerPanelLayer.isHidden(layer)) {
                continue;
            }
            final String group = groupOf(layer);
            if (PRODUCTS.equals(group)) {
                if (layer != productLayer && layer != imageLayer) {
                    productGroupLayers.add(layer);
                }
            } else {
                layersByGroup.get(group).add(layer);
            }
        }

        final GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridy = 0;
        gbc.anchor = GridBagConstraints.WEST;
        for (String group : GROUPS) {
            if (PRODUCTS.equals(group)) {
                final List<Product> products = listedProducts();
                if (products.isEmpty() && productGroupLayers.isEmpty()) {
                    continue;
                }
                addHeader(group, gbc);
                for (Product product : products) {
                    addProductRow(product, gbc);
                }
                for (Layer layer : productGroupLayers) {
                    addLayerRow(group, layer, false, gbc);
                }
                if (productLayer != null && !products.isEmpty()) {
                    addProductOpacityRow(gbc);
                }
            } else {
                final List<Layer> layers = layersByGroup.get(group);
                if (layers.isEmpty()) {
                    continue;
                }
                addHeader(group, gbc);
                for (Layer layer : layers) {
                    addLayerRow(group, layer, EXTERNAL_DATA.equals(group), gbc);
                }
            }
        }
        groups.values().removeIf(List::isEmpty);

        final Dimension preferred = content.getPreferredSize();
        final int scrollBar = preferred.height > MAX_HEIGHT ?
                scrollPane.getVerticalScrollBar().getPreferredSize().width : 0;
        scrollPane.setPreferredSize(new Dimension(preferred.width + scrollBar, Math.min(preferred.height, MAX_HEIGHT)));
        content.revalidate();
        content.repaint();
        if (isVisible()) {
            pack();
        }
    }

    private String groupOf(final Layer layer) {
        if (externalData != null && externalData.isExternal(layer)) {
            return EXTERNAL_DATA;
        }
        if (layer instanceof WWLayer) {
            return PRODUCTS;
        }
        final String name = layer.getName();
        if (NaturalEarthLayers.BORDERS_NAME.equals(name) || NaturalEarthLayers.PLACE_NAMES_NAME.equals(name)) {
            return REFERENCE;
        }
        if (layer instanceof TiledImageLayer && !LayerConfiguration.isOverlay(layer)) {
            return BASE_MAPS;
        }
        return OVERLAYS;
    }

    /**
     * The products with an outline, then those only drawn as an image (such as Sentinel-1 OCN products, whose
     * outline layer is their own), as the product list of earlier versions listed them.
     */
    private List<Product> listedProducts() {
        final List<Product> products = new ArrayList<>();
        if (productLayer != null) {
            products.addAll(productLayer.getProducts());
        }
        if (imageLayer != null) {
            final List<Product> imageOnly = new ArrayList<>();
            for (Product product : imageLayer.getProducts()) {
                if (productLayer == null || !productLayer.hasProduct(product)) {
                    imageOnly.add(product);
                }
            }
            imageOnly.sort(Comparator.comparing(LayersPopup::displayName));
            products.addAll(imageOnly);
        }
        return products;
    }

    private String productName(final Product product) {
        return productLayer != null && productLayer.hasProduct(product) ?
                productLayer.getProductName(product) : displayName(product);
    }

    // as the product layer names its products
    private static String displayName(final Product product) {
        return product.getProductRefString() + product.getName();
    }

    private void addHeader(final String group, final GridBagConstraints gbc) {
        final JLabel label = new JLabel(group);
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        gbc.gridx = 0;
        gbc.gridwidth = 3;
        gbc.insets = new Insets(gbc.gridy == 0 ? 0 : 8, 0, 2, 0);
        content.add(label, gbc);
        gbc.gridwidth = 1;
        gbc.gridy++;
    }

    private void addProductRow(final Product product, final GridBagConstraints gbc) {
        final String name = productName(product);
        final JCheckBox checkBox = new JCheckBox(name, visibility.isVisible(product));
        checkBox.setToolTipText("Show or hide everything drawn for this product");
        checkBox.addActionListener(e -> changeFromRow(
                () -> visibility.setVisible(Collections.singletonList(product), checkBox.isSelected())));
        addRow(PRODUCTS, new Row(name, checkBox, null), null, gbc);
    }

    private void addProductOpacityRow(final GridBagConstraints gbc) {
        productOpacitySlider = createSlider(productLayer.getOpacity());
        productOpacitySlider.setToolTipText("Opacity of the product images");
        // the slider that moved: the field is replaced when the list is rebuilt
        productOpacitySlider.addChangeListener(e -> {
            productLayer.setOpacity(((JSlider) e.getSource()).getValue() / 100.0);
            wwd.redraw();
        });
        gbc.gridx = 0;
        gbc.insets = new Insets(0, 4, 0, 4);
        content.add(new JLabel("Product opacity"), gbc);
        gbc.gridx = 1;
        content.add(productOpacitySlider, gbc);
        gbc.gridy++;
    }

    private void addLayerRow(final String group, final Layer layer, final boolean removable,
                             final GridBagConstraints gbc) {
        final String name = layer.getName();
        final JCheckBox checkBox = new JCheckBox(name, layer.isEnabled());
        checkBox.addActionListener(e -> changeFromRow(() -> layer.setEnabled(checkBox.isSelected())));
        final JSlider slider = createSlider(layer.getOpacity());
        slider.setToolTipText("Opacity");
        slider.addChangeListener(e -> {
            layer.setOpacity(((JSlider) e.getSource()).getValue() / 100.0);
            wwd.redraw();
        });
        JButton removeButton = null;
        if (removable) {
            removeButton = new JButton(getRemoveIcon());
            if (removeButton.getIcon() == null) {
                removeButton.setText("Remove");
            }
            removeButton.setToolTipText("Remove this layer from the globe");
            removeButton.setFocusable(false);
            removeButton.addActionListener(e -> externalData.removeLayer(layer));
        }
        addRow(group, new Row(name, checkBox, removeButton), slider, gbc);
    }

    private Icon getRemoveIcon() {
        if (removeIcon == null) {
            removeIcon = UIUtils.loadImageIcon("icons/Remove16.gif");
        }
        return removeIcon;
    }

    private static JSlider createSlider(final double opacity) {
        final JSlider slider = new JSlider(0, 100, (int) Math.round(opacity * 100));
        slider.setPreferredSize(new Dimension(100, slider.getPreferredSize().height));
        return slider;
    }

    private void addRow(final String group, final Row row, final JSlider slider, final GridBagConstraints gbc) {
        groups.get(group).add(row);
        gbc.gridx = 0;
        gbc.insets = new Insets(0, 4, 0, 4);
        content.add(row.checkBox, gbc);
        if (slider != null) {
            gbc.gridx = 1;
            content.add(slider, gbc);
        }
        if (row.removeButton != null) {
            gbc.gridx = 2;
            content.add(row.removeButton, gbc);
        }
        gbc.gridy++;
    }

    // for tests

    List<String> getGroupNames() {
        return new ArrayList<>(groups.keySet());
    }

    List<String> getRowNames(final String group) {
        final List<String> names = new ArrayList<>();
        for (Row row : groups.getOrDefault(group, Collections.emptyList())) {
            names.add(row.name);
        }
        return names;
    }

    JCheckBox getCheckBox(final String group, final String rowName) {
        for (Row row : groups.getOrDefault(group, Collections.emptyList())) {
            if (row.name.equals(rowName)) {
                return row.checkBox;
            }
        }
        return null;
    }

    JButton getRemoveButton(final String rowName) {
        for (Row row : groups.getOrDefault(EXTERNAL_DATA, Collections.emptyList())) {
            if (row.name.equals(rowName)) {
                return row.removeButton;
            }
        }
        return null;
    }

    int getContentComponentCount() {
        return content.getComponentCount();
    }

    JSlider getProductOpacitySlider() {
        return productOpacitySlider;
    }
}
