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
package org.esa.snap.graphbuilder.gpf.ui;

import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.core.util.DefaultPropertyMap;
import org.esa.snap.core.util.PropertyMap;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.product.ProductSceneView;
import org.geotools.referencing.CRS;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * Products and component access for tests of the operator UIs.
 */
public class UiTestSupport {

    public static Product product(String name, int width, int height, int dataType, String... bands) {
        final Product p = new Product(name, "T", width, height);
        for (String band : bands) {
            p.addBand(band, dataType);
        }
        return p;
    }

    public static Product utmProduct(String name, int width, int height, double easting, double pixelSize, String... bands) {
        return mapProduct(name, width, height, "EPSG:32633", easting, 5000000, pixelSize, bands);
    }

    public static Product mapProduct(String name, int width, int height, String crs, double easting, double northing,
                                     double pixelSize, String... bands) {
        final Product p = product(name, width, height, ProductData.TYPE_FLOAT32, bands);
        try {
            p.setSceneGeoCoding(new CrsGeoCoding(CRS.decode(crs, true), width, height, easting, northing, pixelSize, pixelSize));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return p;
    }

    /** What is left of the products after a run. */
    public static void dispose(Product... products) {
        for (Product p : products) {
            p.dispose();
            assertEquals(0, p.getNumBands());
        }
    }

    /** Skips the test where there is no display, e.g. on the build server: some components cannot be created there. */
    public static void assumeDisplay() {
        org.junit.Assume.assumeFalse("needs a display", java.awt.GraphicsEnvironment.isHeadless());
    }

    public static void onEdt(Runnable r) throws Exception {
        try {
            SwingUtilities.invokeAndWait(r);
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw e;
        }
    }

    public static <T extends Component> List<T> find(Container parent, Class<T> type) {
        final List<T> found = new ArrayList<>();
        for (Component c : parent.getComponents()) {
            if (type.isInstance(c)) {
                found.add(type.cast(c));
            }
            if (c instanceof Container container) {
                found.addAll(find(container, type));
            }
        }
        return found;
    }

    public static AbstractButton button(Container parent, String text) {
        for (AbstractButton b : find(parent, AbstractButton.class)) {
            if (text.equals(b.getText())) {
                return b;
            }
        }
        throw new AssertionError("no button " + text);
    }

    /**
     * Creates the tab of a Reprojection UI. The list of the predefined CRS is left empty: resolving the names of all
     * EPSG codes takes many seconds per UI. To be called on the EDT.
     */
    public static JComponent createReprojectionTab(OperatorUI ui, Map<String, Object> params) {
        final Class<?> crsInfo;
        try {
            crsInfo = Class.forName("org.esa.snap.ui.crs.CrsInfo");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
        try (MockedStatic<?> ignored = Mockito.mockStatic(crsInfo, invocation ->
                invocation.getMethod().getName().equals("generateCRSList") ? new ArrayList<>() : invocation.callRealMethod())) {
            return ui.CreateOpTab("Reproject", params, new TestAppContext());
        }
    }

    public static class TestAppContext implements AppContext {
        private final PropertyMap preferences = new DefaultPropertyMap();
        private final ProductManager productManager = new ProductManager();

        public Window getApplicationWindow() { return null; }
        public String getApplicationName() { return "test"; }
        public Product getSelectedProduct() { return null; }
        public void handleError(Throwable e) { }
        public void handleError(String message, Throwable e) { }
        public PropertyMap getPreferences() { return preferences; }
        public ProductManager getProductManager() { return productManager; }
        public ProductSceneView getSelectedProductSceneView() { return null; }
    }
}
