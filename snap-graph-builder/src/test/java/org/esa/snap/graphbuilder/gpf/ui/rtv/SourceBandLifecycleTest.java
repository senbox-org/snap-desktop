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
package org.esa.snap.graphbuilder.gpf.ui.rtv;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.graphbuilder.gpf.ui.OperatorUI;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;
import org.junit.Test;

import javax.media.jai.util.Range;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.JTextField;
import java.util.HashMap;
import java.util.Map;

import static org.esa.snap.graphbuilder.gpf.ui.UiTestSupport.*;
import static org.junit.Assert.*;

public class SourceBandLifecycleTest {

    private static Product a() {
        return product("a", 10, 10, ProductData.TYPE_INT16, "b1", "b2");
    }

    private static Product b() {
        return product("b", 20, 5, ProductData.TYPE_INT16, "c1");
    }

    private static void assertBandSurvives(OperatorUI ui, String operator, Map<String, Object> params) throws Exception {
        final Map<String, Object> expected = new HashMap<>(params);
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab(operator, params, null);
            ui.updateParameters();
            assertEquals("not connected", expected, params);
            for (Product[] products : new Product[][]{{a()}, {b()}, null, {a()}}) {
                ui.setSourceProducts(products);
                ui.updateParameters();
                assertEquals(expected, params);
            }
            assertEquals(UIValidation.State.OK, ui.validateParameters().getState());
            final Product a = a();
            ui.setSourceProducts(new Product[]{a});
            assertEquals("the name of the band is shown", "b2", find(tab, JComboBox.class).get(0).getSelectedItem());
            dispose(a);
            ui.updateParameters();
            assertEquals("disposed", expected, params);

            ui.setSourceProducts(new Product[]{b()});
            assertEquals(UIValidation.State.ERROR, ui.validateParameters().getState());
            find(tab, JComboBox.class).get(0).setSelectedItem("c1");
            ui.updateParameters();
            assertEquals("c1", params.get("bandName"));
            assertEquals(UIValidation.State.OK, ui.validateParameters().getState());
        });
    }

    private static Map<Integer, Range> intervals() {
        final Map<Integer, Range> intervals = new HashMap<>();
        intervals.put(1, new Range(Double.class, 0.0, false, 5.0, true));
        intervals.put(2, new Range(Double.class, 5.0, false, 9.0, true));
        return intervals;
    }

    @Test
    @STTM("SNAP-4409")
    public void testRasterToVectorBand() throws Exception {
        final Map<String, Object> params = new HashMap<>();
        params.put("bandName", "B2");
        assertBandSurvives(new RasterToVectorUI(), "Raster-To-Vector", params);
    }

    @Test
    @STTM("SNAP-4409")
    public void testRasterToVectorNeedsIntegerBand() throws Exception {
        final Map<String, Object> params = new HashMap<>();
        params.put("bandName", "b1");
        final RasterToVectorUI ui = new RasterToVectorUI();
        onEdt(() -> {
            ui.CreateOpTab("Raster-To-Vector", params, null);
            ui.setSourceProducts(new Product[]{product("f", 10, 10, ProductData.TYPE_FLOAT32, "b1")});
        });
        assertEquals(UIValidation.State.ERROR, ui.validateParameters().getState());
    }

    @Test
    @STTM("SNAP-4409")
    public void testQuantizationBandAndIntervals() throws Exception {
        final Map<String, Object> params = new HashMap<>();
        params.put("bandName", "B2");
        params.put("intervalsMap", intervals());
        assertBandSurvives(new QuantizationUI(), "Quantization", params);
    }

    @Test
    @STTM("SNAP-4409")
    public void testIntervalsAreEditedWithoutSource() throws Exception {
        final Map<String, Object> params = new HashMap<>();
        params.put("bandName", "b2");
        params.put("intervalsMap", intervals());
        final QuantizationUI ui = new QuantizationUI();
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab("Quantization", params, null);
            final JTable table = find(tab, JTable.class).get(0);
            assertEquals(2, table.getRowCount());
            table.setValueAt("7", 0, 2);
            ui.updateParameters();
            assertTrue(((Map<?, ?>) params.get("intervalsMap")).containsKey(7));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testDeleteRowBeingEdited() throws Exception {
        final Map<String, Object> params = new HashMap<>();
        params.put("bandName", "b2");
        params.put("intervalsMap", intervals());
        final QuantizationUI ui = new QuantizationUI();
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab("Quantization", params, null);
            ui.setSourceProducts(new Product[]{a()});
            final JTable table = find(tab, JTable.class).get(0);
            table.setRowSelectionInterval(0, 0);
            assertTrue(table.editCellAt(0, 2));
            ((JTextField) table.getEditorComponent()).setText("99");
            button(tab, "Delete").doClick();
            ui.updateParameters();
            final Map<Integer, Range> expected = intervals();
            expected.remove(1);
            assertEquals(expected, params.get("intervalsMap"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testInvalidRowKeepsTheIntervals() throws Exception {
        final Map<String, Object> params = new HashMap<>();
        params.put("bandName", "b2");
        params.put("intervalsMap", intervals());
        final QuantizationUI ui = new QuantizationUI();
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab("Quantization", params, null);
            assertFalse(ui.hasInvalidInput());
            button(tab, "Add").doClick();
            ui.updateParameters();
            assertEquals(intervals(), params.get("intervalsMap"));
            assertTrue("must not be processed", ui.hasInvalidInput());
            assertEquals(UIValidation.State.ERROR, ui.validateParameters().getState());
        });
    }

    // the operator accepts them, and they are processed as shown
    @Test
    @STTM("SNAP-4409")
    public void testUnusualIntervalsOfAGraphCanBeProcessed() throws Exception {
        final Map<Integer, Range> intervals = new HashMap<>();
        intervals.put(1, new Range(Double.class, Double.NEGATIVE_INFINITY, false, 5.0, true));
        intervals.put(2, new Range(Double.class, 4.0, false, Double.POSITIVE_INFINITY, true));
        final Map<String, Object> params = new HashMap<>();
        params.put("bandName", "b2");
        params.put("intervalsMap", new HashMap<>(intervals));
        final QuantizationUI ui = new QuantizationUI();
        onEdt(() -> {
            final JComponent tab = ui.CreateOpTab("Quantization", params, null);
            ui.updateParameters();
            assertEquals(UIValidation.State.ERROR, ui.validateParameters().getState());
            assertFalse(ui.hasInvalidInput());
            assertEquals(intervals, params.get("intervalsMap"));

            find(tab, JTable.class).get(0).setValueAt("6", 0, 1);
            ui.updateParameters();
            assertTrue("not what is processed", ui.hasInvalidInput());
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void testEmptyIntervalsAreNoInvalidInput() throws Exception {
        final QuantizationUI ui = new QuantizationUI();
        onEdt(() -> {
            ui.CreateOpTab("Quantization", new HashMap<>(), null);
            assertFalse(ui.hasInvalidInput());
        });
    }
}
