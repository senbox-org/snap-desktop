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

import org.esa.snap.core.util.PropertyMap;
import org.esa.snap.core.util.DefaultPropertyMap;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.product.ProductSceneView;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.SwingUtilities;
import java.awt.Rectangle;
import java.awt.Window;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Round 3 regression tests of the operator UIs (run on the EDT like in the application).
 */
public class UiRound3RegressionTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static Product multiSizeProduct(String name) {
        final Product p = new Product(name, "T", 100, 100);
        final Band b10 = new Band("b10", ProductData.TYPE_FLOAT32, 100, 100);
        final Band b20 = new Band("b20", ProductData.TYPE_FLOAT32, 50, 50);
        p.addBand(b10);
        p.addBand(b20);
        return p;
    }

    private static void onEdt(Runnable r) throws Exception {
        SwingUtilities.invokeAndWait(r);
    }

    // blocker R3-1: refreshing a multi-size product must not collapse the pixel region
    @Test
    public void testSubsetRegionSurvivesRefreshOfMultiSizeProduct() throws Exception {
        final Map<String, Object> params = new HashMap<>();
        params.put("region", new Rectangle(10, 20, 40, 30));
        params.put("referenceBand", "b10");
        final SubsetUI ui = new SubsetUI();
        onEdt(() -> {
            ui.CreateOpTab("Subset", params, null);
            ui.setSourceProducts(new Product[]{multiSizeProduct("p1")});
            ui.updateParameters();
            // a new graph initialisation gives new product instances
            ui.setSourceProducts(new Product[]{multiSizeProduct("p1")});
            ui.updateParameters();
        });
        assertEquals(new Rectangle(10, 20, 40, 30), params.get("region"));
    }

    private static class TestAppContext implements AppContext {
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

    // R3: a missing Read input keeps all parameters; choosing the product applies the graph's options to it
    @Test
    public void testSourceUiMissingInputThenSelected() throws Exception {
        final TestAppContext ctx = new TestAppContext();
        final File productFile = tmp.newFile("moved.dim");
        final Product other = new Product("other", "T", 10, 10);
        other.setFileLocation(tmp.newFile("other.dim"));
        ctx.getProductManager().addProduct(other);
        final Product moved = new Product("moved", "T", 100, 50);
        moved.addBand("a", ProductData.TYPE_INT8);
        moved.addBand("b", ProductData.TYPE_INT8);
        moved.setFileLocation(productFile);
        ctx.getProductManager().addProduct(moved);

        final Map<String, Object> params = new HashMap<>();
        params.put("file", new File(tmp.getRoot(), "gone/moved.dim"));
        params.put("useAdvancedOptions", Boolean.TRUE);
        params.put("bandNames", new String[]{"b"});
        params.put("pixelRegion", new Rectangle(5, 6, 20, 10));
        params.put("copyMetadata", Boolean.FALSE);

        final SourceUI ui = new SourceUI();
        onEdt(() -> ui.CreateOpTab("Read", params, ctx));
        assertEquals(UIValidation.State.ERROR, ui.validateParameters().getState());
        assertNull("nothing selected, so any choice is a selection", ui.sourceProductSelector.getSelectedProduct());

        onEdt(ui::updateParameters);
        assertEquals(new Rectangle(5, 6, 20, 10), params.get("pixelRegion"));
        assertArrayEquals(new String[]{"b"}, (String[]) params.get("bandNames"));

        onEdt(() -> ui.setSourceProduct(moved));
        onEdt(ui::updateParameters);
        assertEquals(productFile, params.get("file"));
        assertEquals(new Rectangle(5, 6, 20, 10), params.get("pixelRegion"));
        assertArrayEquals(new String[]{"b"}, (String[]) params.get("bandNames"));
        assertEquals(Boolean.FALSE, params.get("copyMetadata"));
        assertEquals(UIValidation.State.OK, ui.validateParameters().getState());
    }

    // R3: crs codes decoded like ReprojectionOp
    @Test
    public void testReprojectionDecodeCrsCode() throws Exception {
        assertNotNull(ReprojectionUI.decodeCrsCode("4326", null));
        assertNotNull(ReprojectionUI.decodeCrsCode("EPSG:32633", null));
        final Product p = new Product("p", "T", 10, 10);
        p.setSceneGeoCoding(new org.esa.snap.core.datamodel.CrsGeoCoding(
                org.geotools.referencing.crs.DefaultGeographicCRS.WGS84, 10, 10, 10.0, 50.0, 0.1, 0.1));
        assertNotNull(ReprojectionUI.decodeCrsCode("AUTO:42001", p));
        try {
            ReprojectionUI.decodeCrsCode("AUTO:42001", null);
            fail("AUTO codes need a product");
        } catch (org.opengis.referencing.FactoryException expected) {
            // ok
        }
    }
}
