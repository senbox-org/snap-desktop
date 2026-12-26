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

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.geotools.referencing.CRS;
import org.junit.Test;

import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JSpinner;
import java.awt.Component;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.esa.snap.graphbuilder.gpf.ui.UiTestSupport.*;
import static org.junit.Assert.*;

/**
 * The parameters of a graph must survive the order of calls of a real run: before a product is connected, with fresh
 * product instances per initialisation, with disposed products after a run, and with the other products of a batch.
 */
public class ResamplingReprojectionLifecycleTest {

    private static Map<String, Object> resampleParameters() {
        final Map<String, Object> params = new HashMap<>();
        params.put("upsamplingMethod", "Bilinear");
        params.put("downsamplingMethod", "Mean");
        params.put("flagDownsamplingMethod", "FlagOr");
        params.put("resampleOnPyramidLevels", Boolean.FALSE);
        return params;
    }

    private static Map<String, Object> reprojectParameters(String crs) {
        final Map<String, Object> params = new HashMap<>();
        params.put("crs", crs);
        params.put("resamplingName", "Bilinear");
        params.put("includeTiePointGrids", Boolean.FALSE);
        params.put("addDeltaBands", Boolean.FALSE);
        params.put("noDataValue", 0.5);
        return params;
    }

    private static Map<String, Object> nonNull(Map<String, Object> params) {
        final Map<String, Object> copy = new HashMap<>(params);
        copy.values().removeIf(java.util.Objects::isNull);
        return copy;
    }

    private static Product a() {
        return utmProduct("a", 80, 40, 500000, 10, "b1", "b2");
    }

    private static Product b() {
        return utmProduct("b", 30, 90, 300000, 20, "c1", "c2", "c3");
    }

    private static void step(OperatorUI ui, Map<String, Object> params, Map<String, Object> expected, String state, Product... products) {
        ui.setSourceProducts(products);
        ui.updateParameters();
        assertEquals(state, expected, nonNull(params));
    }

    private static JComponent assertParametersSurvive(OperatorUI ui, String operator, Map<String, Object> params) throws Exception {
        final Map<String, Object> expected = nonNull(params);
        final JComponent[] tab = new JComponent[1];
        onEdt(() -> {
            tab[0] = operator.equals("Reproject") ? createReprojectionTab(ui, params) : ui.CreateOpTab(operator, params, null);
            ui.updateParameters();
            assertEquals("not connected", expected, nonNull(params));
            step(ui, params, expected, "product a", a());
            final Product a = a();
            step(ui, params, expected, "fresh a", a);
            dispose(a);
            ui.updateParameters();
            assertEquals("disposed a", expected, nonNull(params));
            step(ui, params, expected, "product b", b());
            step(ui, params, expected, "failed initialisation", (Product[]) null);
            step(ui, params, expected, "a again", a());
        });
        return tab[0];
    }

    private static UIValidation.State state(OperatorUI ui) {
        return ui.validateParameters().getState();
    }

    // ---- Resampling

    @Test
    @STTM("SNAP-4409")
    public void testResampleWidthAndHeight() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = resampleParameters();
        params.put("targetWidth", 80);
        params.put("targetHeight", 30);     // not the ratio of the products
        assertParametersSurvive(new ResamplingUI(), "Resample", params);
    }

    @Test
    @STTM("SNAP-4409")
    public void testResampleResolution() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = resampleParameters();
        params.put("targetResolution", 25);
        assertParametersSurvive(new ResamplingUI(), "Resample", params);
    }

    @Test
    @STTM("SNAP-4409")
    public void testResampleReferenceBandMissingInOtherProduct() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = resampleParameters();
        params.put("referenceBandName", "b2");
        final ResamplingUI ui = new ResamplingUI();
        assertParametersSurvive(ui, "Resample", params);
        assertEquals(UIValidation.State.OK, state(ui));
        onEdt(() -> ui.setSourceProducts(new Product[]{b()}));
        assertEquals(UIValidation.State.ERROR, state(ui));
        assertTrue(ui.validateParameters().getMsg().contains("b2"));
    }

    // the resolution parameter is an integer
    @Test
    @STTM("SNAP-4409")
    public void testResampleDefaultKeepsAFractionalResolution() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = new HashMap<>();     // a new node
        final ResamplingUI ui = new ResamplingUI();
        onEdt(() -> {
            ui.CreateOpTab("Resample", params, null);
            ui.setSourceProducts(new Product[]{utmProduct("p", 80, 40, 500000, 1.5, "b1")});
            ui.updateParameters();
            assertNull(params.get("targetResolution"));
            assertNotEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    // refused by the operator, e.g. a graph saved before a product was connected
    @Test
    @STTM("SNAP-4409")
    public void testResampleWithoutSizeIsAnError() throws Exception {
        assumeDisplay();
        final ResamplingUI ui = new ResamplingUI();
        onEdt(() -> {
            ui.CreateOpTab("Resample", resampleParameters(), null);
            assertEquals(UIValidation.State.WARNING, state(ui));
            ui.setSourceProducts(new Product[]{a()});
            assertEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testResampleMethodsPerBand() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = resampleParameters();
        params.put("referenceBandName", "b1");
        params.put("bandResamplings", "b1:Mean:Bicubic,b2:Max:Nearest");
        assertParametersSurvive(new ResamplingUI(), "Resample", params);
    }

    @Test
    @STTM("SNAP-4409")
    public void testResampleMethodsPerBandAreRemovedWhenTurnedOff() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = resampleParameters();
        params.put("referenceBandName", "b1");
        params.put("bandResamplings", "b1:Mean:Bicubic,b2:Max:Nearest");
        final ResamplingUI ui = new ResamplingUI();
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab("Resample", params, null);
            ui.setSourceProducts(new Product[]{a()});
            final AbstractButton advanced = button(tab, "Advanced Method Definition by Band");
            assertTrue(advanced.isSelected());
            advanced.doClick();
            ui.updateParameters();
            assertNull(params.get("bandResamplings"));
            ui.setSourceProducts(new Product[]{a()});
            ui.updateParameters();
            assertNull(params.get("bandResamplings"));
            assertFalse(advanced.isSelected());
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testResampleMethodsPerBandChosenInUiSurviveDisposedProduct() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = resampleParameters();
        params.put("referenceBandName", "b1");
        final ResamplingUI ui = new ResamplingUI();
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab("Resample", params, null);
            final Product a = a();
            ui.setSourceProducts(new Product[]{a});
            button(tab, "Advanced Method Definition by Band").doClick();
            ui.updateParameters();
            final Object methods = params.get("bandResamplings");
            assertEquals("b1:Mean:Bilinear,b2:Mean:Bilinear", methods);
            dispose(a);
            ui.updateParameters();
            assertEquals(methods, params.get("bandResamplings"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testResampleResolutionOfUnprojectedProductIsAnErrorNotAnotherSize() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = resampleParameters();
        params.put("targetResolution", 25);
        final Map<String, Object> expected = new HashMap<>(params);
        final ResamplingUI ui = new ResamplingUI();
        onEdt(() -> {
            ui.CreateOpTab("Resample", params, null);
            step(ui, params, expected, "not projected", product("raw", 70, 50, ProductData.TYPE_INT16, "b1"));
            assertEquals(UIValidation.State.ERROR, state(ui));
            step(ui, params, expected, "projected", a());
            assertEquals(UIValidation.State.OK, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testNewResampleNodeFollowsEachProductUntilTheUserDefinesTheSize() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = new HashMap<>();
        final ResamplingUI ui = new ResamplingUI();
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab("Resample", params, null);
            ui.updateParameters();
            ui.setSourceProducts(new Product[]{a()});
            ui.updateParameters();
            assertEquals(10, params.get("targetResolution"));
            ui.setSourceProducts(new Product[]{b()});
            ui.updateParameters();
            assertEquals(20, params.get("targetResolution"));
            ui.setSourceProducts(new Product[]{product("raw", 70, 50, ProductData.TYPE_INT16, "b1")});
            ui.updateParameters();
            assertNull(params.get("targetResolution"));
            assertEquals(70, params.get("targetWidth"));
            assertEquals(50, params.get("targetHeight"));
            assertEquals(UIValidation.State.OK, state(ui));

            // the user halves the width: the height follows, and other products do not change it any more
            final List<JSpinner> spinners = find(tab, JSpinner.class);
            for (JSpinner spinner : spinners) {
                if (Integer.valueOf(70).equals(spinner.getValue())) {
                    spinner.setValue(35);
                }
            }
            ui.setSourceProducts(new Product[]{a()});
            ui.updateParameters();
            assertEquals(35, params.get("targetWidth"));
            assertEquals(25, params.get("targetHeight"));
        });
    }

    // ---- Reprojection

    @Test
    @STTM("SNAP-4409")
    public void testReprojectCrsKinds() throws Exception {
        assumeDisplay();
        for (String crs : new String[]{"EPSG:32633", "AUTO:42001", CRS.decode("EPSG:32632", true).toWKT(),
                CRS.decode("EPSG:3035", true).toWKT()}) {
            assertParametersSurvive(new ReprojectionUI(), "Reproject", reprojectParameters(crs));
        }
    }

    @Test
    @STTM("SNAP-4409")
    public void testReprojectPartialGeometry() throws Exception {
        assumeDisplay();
        final Map<String, Object> pixelSize = reprojectParameters("EPSG:32633");
        pixelSize.put("pixelSizeX", 25.0);
        pixelSize.put("pixelSizeY", 25.0);
        assertParametersSurvive(new ReprojectionUI(), "Reproject", pixelSize);

        final Map<String, Object> size = reprojectParameters("EPSG:32633");
        size.put("width", 300);
        size.put("height", 200);
        assertParametersSurvive(new ReprojectionUI(), "Reproject", size);

        final Map<String, Object> orientation = reprojectParameters("EPSG:32633");
        orientation.put("orientation", 30.0);
        assertParametersSurvive(new ReprojectionUI(), "Reproject", orientation);
    }

    private static Map<String, Object> fullGeometryParameters() {
        final Map<String, Object> params = reprojectParameters("EPSG:32633");
        params.put("referencePixelX", 0.5);
        params.put("referencePixelY", 0.5);
        params.put("easting", 500100.0);
        params.put("northing", 4999900.0);
        params.put("orientation", 0.0);
        params.put("pixelSizeX", 25.0);
        params.put("pixelSizeY", 25.0);
        params.put("width", 300);
        params.put("height", 200);
        return params;
    }

    @Test
    @STTM("SNAP-4409")
    public void testReprojectFullGeometry() throws Exception {
        assumeDisplay();
        assertParametersSurvive(new ReprojectionUI(), "Reproject", fullGeometryParameters());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void selectProjection(JComponent tab, String name) {
        for (JComboBox box : find(tab, JComboBox.class)) {
            for (int i = 0; i < box.getItemCount(); i++) {
                final Component shown = box.getRenderer()
                        .getListCellRendererComponent(new JList<>(), box.getItemAt(i), i, false, false);
                if (shown instanceof JLabel label && name.equals(label.getText())) {
                    box.setSelectedIndex(i);
                    return;
                }
            }
        }
        throw new AssertionError("no projection " + name);
    }

    @Test
    @STTM("SNAP-4409")
    public void testReprojectCrsChosenWithoutSourceIsWritten() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = reprojectParameters("EPSG:32633");
        final ReprojectionUI ui = new ReprojectionUI();
        onEdt(() -> {
            final JComponent tab = createReprojectionTab(ui, params);
            button(tab, "Custom CRS").doClick();
            selectProjection(tab, "Geographic Lat/Lon (WGS 84)");
            ui.updateParameters();
            final String crs = String.valueOf(params.get("crs"));
            assertTrue(crs, crs.startsWith("GEOGCS"));
            final Product a = a();
            for (Product[] products : new Product[][]{{a}, {b()}, null, {a()}}) {
                ui.setSourceProducts(products);
                ui.updateParameters();
                assertEquals(crs, params.get("crs"));
            }
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testReprojectAutomaticUtmFollowsEachProduct() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = reprojectParameters("EPSG:32633");
        final ReprojectionUI ui = new ReprojectionUI();
        onEdt(() -> {
            final JComponent tab = createReprojectionTab(ui, params);
            button(tab, "Custom CRS").doClick();
            selectProjection(tab, "UTM / WGS 84 (Automatic)");
            ui.updateParameters();
            assertEquals("AUTO:42001", params.get("crs"));
            assertEquals(UIValidation.State.OK, state(ui));
            ui.setSourceProducts(new Product[]{a()});
            ui.updateParameters();
            assertEquals("AUTO:42001", params.get("crs"));
            assertEquals(UIValidation.State.OK, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testReprojectChangedCrsDropsGeometryInOldMapUnits() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = fullGeometryParameters();
        final ReprojectionUI ui = new ReprojectionUI();
        onEdt(() -> {
            final JComponent tab = createReprojectionTab(ui, params);
            ui.setSourceProducts(new Product[]{a()});
            button(tab, "Custom CRS").doClick();
            selectProjection(tab, "Geographic Lat/Lon (WGS 84)");
            ui.updateParameters();
            for (String key : new String[]{"easting", "northing", "pixelSizeX", "pixelSizeY", "referencePixelX", "width"}) {
                assertNull(key, params.get(key));
            }
            assertTrue(find(tab, JLabel.class).stream()
                    .anyMatch(l -> l.getText() != null && l.getText().contains("have been removed")));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testReprojectValidatesCrs() throws Exception {
        assumeDisplay();
        final ReprojectionUI invalid = new ReprojectionUI();
        final ReprojectionUI unselected = new ReprojectionUI();
        final ReprojectionUI auto = new ReprojectionUI();
        final Map<String, Object> invalidParams = reprojectParameters("EPSG:999999");
        onEdt(() -> {
            createReprojectionTab(invalid, invalidParams);
            assertEquals(UIValidation.State.ERROR, state(invalid));
            invalid.updateParameters();
            assertEquals("EPSG:999999", invalidParams.get("crs"));

            final JComponent tab = createReprojectionTab(unselected, new HashMap<>());
            assertEquals(UIValidation.State.OK, state(unselected));
            button(tab, "Predefined CRS").doClick();
            assertEquals(UIValidation.State.ERROR, state(unselected));

            createReprojectionTab(auto, reprojectParameters("AUTO:42001"));
            assertEquals(UIValidation.State.OK, state(auto));
            auto.setSourceProducts(new Product[]{a()});
            assertEquals(UIValidation.State.OK, state(auto));
            auto.setSourceProducts(new Product[]{product("raw", 70, 50, ProductData.TYPE_INT16, "b1")});
            assertEquals(UIValidation.State.ERROR, state(auto));
        });
    }

    // with the real list of CRSs: the CRS of the graph is found by its code, not by creating all CRSs
    @Test(timeout = 60000)
    @STTM("SNAP-4409")
    public void testReprojectShowsAPredefinedCrs() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = reprojectParameters(org.geotools.referencing.CRS.decode("EPSG:32633", true).toWKT());
        final Map<String, Object> expected = nonNull(params);
        final ReprojectionUI ui = new ReprojectionUI();
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab("Reproject", params, new TestAppContext());
            ui.updateParameters();
            assertEquals(expected, nonNull(params));
            assertTrue(find(tab, javax.swing.JTextField.class).stream().anyMatch(f -> f.getText().startsWith("EPSG:32633")));
        });
    }

    @Test(timeout = 60000)
    @STTM("SNAP-4409")
    public void testReprojectShowsCodes() throws Exception {
        assumeDisplay();
        for (String code : new String[]{"EPSG:32633", "32633", "AUTO:42001", "AUTO:97002"}) {
            final Map<String, Object> params = reprojectParameters(code);
            final ReprojectionUI ui = new ReprojectionUI();
            onEdt(() -> {
                final JComponent tab = ui.CreateOpTab("Reproject", params, new TestAppContext());
                ui.updateParameters();
                assertEquals(code, params.get("crs"));
                final String shown = code.contains(":") ? code : "EPSG:" + code;
                assertTrue(code, find(tab, javax.swing.JTextField.class).stream().anyMatch(f -> f.getText().startsWith(shown)));
            });
        }
    }

    // a CRS centred on the product is written as code
    @Test(timeout = 60000)
    @STTM("SNAP-4409")
    public void testReprojectWritesAutoCodes() throws Exception {
        assumeDisplay();
        for (String code : new String[]{"AUTO:42001", "AUTO:42002", "AUTO:42003", "AUTO:42004", "AUTO:97001", "AUTO:97002"}) {
            final Map<String, Object> params = reprojectParameters("EPSG:4326");
            final ReprojectionUI ui = new ReprojectionUI();
            onEdt(() -> {
                ui.CreateOpTab("Reproject", params, new TestAppContext());
                ui.setSourceProducts(new Product[]{a()});
            });
            final java.lang.reflect.Field form = ReprojectionUI.class.getDeclaredField("predefinedCrsUI");
            form.setAccessible(true);
            final org.esa.snap.ui.crs.PredefinedCrsForm predefined = (org.esa.snap.ui.crs.PredefinedCrsForm) form.get(ui);
            onEdt(() -> {
                assertTrue(code, predefined.selectCrsInfoByCode(code));
                ui.updateParameters();
                assertEquals(code, params.get("crs"));
            });
        }
    }

    // the operator refuses a CRS together with collocateWith
    @Test
    @STTM("SNAP-4409")
    public void testReprojectWritesNoCrsForTwoSources() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = reprojectParameters(null);
        final ReprojectionUI ui = new ReprojectionUI();
        onEdt(() -> {
            ui.setSourceNames(java.util.List.of("sourceProduct", "collocateWith"));
            createReprojectionTab(ui, params);
            ui.updateParameters();
            assertNull("before the products are known", params.get("crs"));
            step(ui, params, nonNull(reprojectParameters(null)), "two sources", a(), b());
            assertEquals(UIValidation.State.OK, state(ui));
            step(ui, params, nonNull(reprojectParameters(null)), "failed initialisation", (Product[]) null);
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testReprojectKnowsBothNamesOfTheCollocationProduct() throws Exception {
        assumeDisplay();
        for (String name : new String[]{"collocateWith", "collocationProduct"}) {
            final Map<String, Object> params = reprojectParameters(null);
            final ReprojectionUI ui = new ReprojectionUI();
            onEdt(() -> {
                ui.setSourceNames(java.util.List.of("sourceProduct", name));
                createReprojectionTab(ui, params);
                ui.updateParameters();
                assertNull(name, params.get("crs"));
            });
        }
    }

    // a second connection made in the Graph Builder is no collocation product
    @Test
    @STTM("SNAP-4409")
    public void testReprojectWritesTheCrsForAnUnrelatedSource() throws Exception {
        assumeDisplay();
        final Map<String, Object> params = reprojectParameters(null);
        final ReprojectionUI ui = new ReprojectionUI();
        onEdt(() -> {
            ui.setSourceNames(java.util.List.of("sourceProduct", "sourceProduct.1"));
            createReprojectionTab(ui, params);
            ui.setSourceProducts(new Product[]{a(), b()});
            ui.updateParameters();
            assertNotNull(params.get("crs"));
        });
    }

    // GeoTools cannot format this CRS as WKT
    @Test
    @STTM("SNAP-4409")
    public void testReprojectWritesTheCodeOfAnUnformattableCrs() throws Exception {
        final java.lang.reflect.Method format = ReprojectionUI.class.getDeclaredMethod("formatCrs",
                org.opengis.referencing.crs.CoordinateReferenceSystem.class);
        format.setAccessible(true);
        final Object text = format.invoke(null, org.geotools.referencing.CRS.decode("EPSG:3032", true));
        assertEquals("EPSG:3032", text);
        assertNotNull(ReprojectionUI.decodeCrsCode((String) text, null));
        assertTrue(ReprojectionUI.isWkt((String) format.invoke(null, org.geotools.referencing.CRS.decode("EPSG:32633", true))));
    }
}
