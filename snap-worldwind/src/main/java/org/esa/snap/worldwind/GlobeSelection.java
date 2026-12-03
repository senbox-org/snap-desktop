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

import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.layers.LayerList;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.ui.product.ProductSceneView;
import org.esa.snap.worldwind.layers.WWLayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * How a WorldWind view follows SNAP's selection: hands the selected product, raster and image view to the
 * product layers of its globe and moves the camera. Kept apart from {@link WWBaseToolView} so that it can be tested
 * without a {@code TopComponent}: constructing one (through {@code ToolTopComponent}) asks {@code SnapApp} for its
 * selection support, which starts NetBeans' window system and module system inside the test JVM. Used on the EDT.
 */
final class GlobeSelection {

    private final Supplier<WorldWindowGLCanvas> wwd;
    private final BooleanSupplier visible;
    private final Consumer<Product> gotoProduct;
    private final Consumer<RasterDataNode> gotoRaster;
    // where the camera was left after the last selection, so that selecting the same product again does not move it
    private Position eyePosition;

    /**
     * @param wwd         the view's canvas, or null while it has none
     * @param visible     whether the view is visible: the camera is moved and the globe redrawn only then
     * @param gotoProduct moves the camera over a product
     * @param gotoRaster  moves the camera over a raster
     */
    GlobeSelection(final Supplier<WorldWindowGLCanvas> wwd, final BooleanSupplier visible,
                   final Consumer<Product> gotoProduct, final Consumer<RasterDataNode> gotoRaster) {
        this.wwd = wwd;
        this.visible = visible;
        this.gotoProduct = gotoProduct;
        this.gotoRaster = gotoRaster;
    }

    List<WWLayer> getWWLayers() {
        final WorldWindowGLCanvas canvas = wwd.get();
        if (canvas == null) {
            return Collections.emptyList();
        }
        final List<WWLayer> wwLayers = new ArrayList<>();
        final LayerList layerList = canvas.getModel().getLayers();
        layerList.stream().filter(layer -> layer instanceof WWLayer).forEach(layer -> wwLayers.add((WWLayer) layer));
        return wwLayers;
    }

    Product getSelectedProduct() {
        for (WWLayer wwLayer : getWWLayers()) {
            return wwLayer.getSelectedProduct();
        }
        return null;
    }

    /**
     * @param centre whether to move the camera over the product: wanted when the product is selected elsewhere in
     *               SNAP, not when it is picked on the globe, where the user has placed the camera already
     */
    void setSelectedProduct(final Product product, final boolean centre) {
        final WorldWindowGLCanvas canvas = wwd.get();
        if (canvas == null) {
            return;
        }
        if (product == getSelectedProduct() && eyePosition != null &&
                eyePosition.equals(canvas.getView().getEyePosition())) {
            return;
        }
        for (WWLayer wwLayer : getWWLayers()) {
            wwLayer.setSelectedProduct(product);
        }
        if (visible.getAsBoolean()) {
            if (centre) {
                gotoProduct.accept(product);
            }
            canvas.redraw();
            eyePosition = canvas.getView().getEyePosition();
        }
    }

    void setSelectedRaster(final RasterDataNode raster) {
        final WorldWindowGLCanvas canvas = wwd.get();
        if (canvas == null) {
            return;
        }
        for (WWLayer wwLayer : getWWLayers()) {
            // a failing layer must not keep the others (and the camera) from following the selection
            try {
                wwLayer.setSelectedRaster(raster);
            } catch (Exception e) {
                SystemUtils.LOG.log(Level.WARNING, "WorldWind unable to follow the selected raster", e);
            }
        }
        if (visible.getAsBoolean()) {
            gotoRaster.accept(raster);
            canvas.redraw();
            eyePosition = canvas.getView().getEyePosition();
        }
    }

    void setSelectedSceneView(final ProductSceneView view) {
        final WorldWindowGLCanvas canvas = wwd.get();
        if (canvas == null) {
            return;
        }
        for (WWLayer wwLayer : getWWLayers()) {
            try {
                wwLayer.setSelectedSceneView(view);
            } catch (Exception e) {
                SystemUtils.LOG.log(Level.WARNING, "WorldWind unable to follow the selected image view", e);
            }
        }
        if (visible.getAsBoolean()) {
            canvas.redraw();
        }
    }
}
