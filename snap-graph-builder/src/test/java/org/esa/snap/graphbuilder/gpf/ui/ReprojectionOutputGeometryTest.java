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
import org.esa.snap.ui.crs.OutputGeometryFormModel;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.esa.snap.graphbuilder.gpf.ui.UiTestSupport.*;
import static org.junit.Assert.*;

/**
 * Values of the Output Parameters dialog of the Reprojection UI.
 */
public class ReprojectionOutputGeometryTest {

    private final Map<String, Object> params = new HashMap<>();
    private final ReprojectionUI ui = new ReprojectionUI();

    @Before
    public void setUp() {
        assumeDisplay();
    }

    private void open() {
        params.put("crs", "EPSG:32633");
        createReprojectionTab(ui, params);
        ui.setSourceProducts(new Product[]{utmProduct("a", 80, 40, 500000, 10, "b1")});
        ui.preserveResolutionCheckBox.doClick();
    }

    private void edit(java.util.function.Consumer<OutputGeometryFormModel> edit) {
        final OutputGeometryFormModel model = ui.createOutputGeometryModel();
        edit.accept(model);
        ui.applyOutputGeometry(model, ui.createOutputGeometryModel());
        ui.updateParameters();
    }

    private void nextProduct() {
        ui.setSourceProducts(new Product[]{utmProduct("b", 30, 90, 300000, 20, "c1")});
        ui.updateParameters();
    }

    @Test
    @STTM("SNAP-4409")
    public void testCustomSizeIsKeptForOtherProducts() throws Exception {
        onEdt(() -> {
            open();
            edit(m -> {
                m.getPropertySet().setValue("fitProductSize", false);
                m.getPropertySet().setValue("width", 333);
                m.getPropertySet().setValue("height", 222);
            });
            nextProduct();
            assertEquals(333, params.get("width"));
            assertEquals(222, params.get("height"));
            for (String key : new String[]{"easting", "northing", "referencePixelX", "referencePixelY"}) {
                assertNull("position of the first product: " + key, params.get(key));
            }
            assertFalse(ui.createOutputGeometryModel().isFitProductSize());
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testFittedSizeAndPositionAreDerivedFromEachProduct() throws Exception {
        onEdt(() -> {
            open();
            edit(m -> {
                m.getPropertySet().setValue("pixelSizeX", 5.0);
                m.getPropertySet().setValue("pixelSizeY", 5.0);
            });
            assertTrue(ui.createOutputGeometryModel().isFitProductSize());
            nextProduct();
            assertEquals(5.0, params.get("pixelSizeX"));
            for (String key : new String[]{"width", "height", "easting", "northing", "referencePixelX", "referencePixelY"}) {
                assertNull(key, params.get(key));
            }
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testPositionGivenByTheUserIsKept() throws Exception {
        onEdt(() -> {
            open();
            edit(m -> m.getPropertySet().setValue("easting", 500123.0));
            assertEquals(500123.0, params.get("easting"));
            edit(m -> { });     // opened again and confirmed
            assertEquals(500123.0, params.get("easting"));
            nextProduct();
            assertEquals(500123.0, params.get("easting"));
        });
    }
}
