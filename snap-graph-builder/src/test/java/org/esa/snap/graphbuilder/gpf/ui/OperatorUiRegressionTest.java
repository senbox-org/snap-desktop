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

import com.bc.ceres.binding.dom.DomElement;
import com.bc.ceres.binding.dom.XppDomElement;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.gpf.common.BandMathsOp;
import org.esa.snap.graphbuilder.gpf.ui.worldmap.NestWorldMapPaneDataModel;
import org.junit.Test;

import javax.swing.DefaultListModel;
import javax.swing.JList;
import java.awt.Rectangle;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Regression tests for the operator UI fixes of the Graph Builder review (docs/GraphBuilder-Review.md).
 */
public class OperatorUiRegressionTest {

    // SU-5: pixel region clamped to the product
    @Test
    public void testSourceUiClampRegion() {
        assertEquals(new Rectangle(500, 0, 500, 100), SourceUI.clampRegion(500, 0, 600, 100, 1000, 100));
        assertEquals(new Rectangle(999, 0, 1, 10), SourceUI.clampRegion(1200, 0, 50, 10, 1000, 100));
        assertEquals(new Rectangle(0, 0, 1, 1), SourceUI.clampRegion(-5, -5, 0, 0, 1, 1));
        assertEquals(new Rectangle(0, 0, 1000, 100), SourceUI.clampRegion(0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE, 1000, 100));
    }

    // SS-2: subset interval clamping compares with the raster size, never negative
    @Test
    public void testSubsetClampInterval() {
        assertArrayEquals(new int[]{500, 100}, SubsetUI.clampInterval(500, 100, 1000));
        assertArrayEquals(new int[]{500, 500}, SubsetUI.clampInterval(500, 700, 1000));
        assertArrayEquals(new int[]{0, 1}, SubsetUI.clampInterval(0, 5, 1));
        assertArrayEquals(new int[]{0, 1}, SubsetUI.clampInterval(-3, 0, 10));
    }

    // TU-1: only the extension of the format is removed from the target name
    @Test
    public void testTargetProductName() {
        assertEquals("subset_1.5km", TargetUI.getProductName("subset_1.5km.dim", "BEAM-DIMAP"));
        assertEquals("subset_1.5km", TargetUI.getProductName("subset_1.5km", "BEAM-DIMAP"));
        assertEquals("S1A_IW_GRDH_1SDV_20200101T000000", TargetUI.getProductName("S1A_IW_GRDH_1SDV_20200101T000000.tif", "GeoTIFF"));
        assertEquals("name.v2", TargetUI.getProductName("name.v2.dim", null));
        // round 2: only the extension of the output format is removed
        assertEquals("x.nc", TargetUI.getProductName("x.nc", "BEAM-DIMAP"));
    }

    @Test
    public void testValidFileName() {
        assertEquals("a_b_c_d e.f", OperatorUIUtils.toValidFileName("a:b*c?d e.f"));
        assertEquals("x_y", OperatorUIUtils.toValidFileName("x/y"));
        assertNull(OperatorUIUtils.toValidFileName(null));
    }

    // BM-1, BM-2: missing/empty no-data is null (not "null" text, not 0); decimal comma accepted
    @Test
    public void testBandMathsNoData() {
        assertNull(BandMathsOpUI.parseNoDataValue(""));
        assertNull(BandMathsOpUI.parseNoDataValue("null"));
        assertNull(BandMathsOpUI.parseNoDataValue("abc"));
        assertEquals(1.5, BandMathsOpUI.parseNoDataValue("1,5"), 0.0);
        assertEquals(-9999.0, BandMathsOpUI.parseNoDataValue(" -9999 "), 0.0);
    }

    // RP-3, RP-1
    @Test
    public void testReprojectionParsing() {
        assertNull(ReprojectionUI.parseNoData(""));
        assertEquals(0.5, ReprojectionUI.parseNoData("0,5"), 0.0);
        assertFalse(ReprojectionUI.isWkt("EPSG:32633"));
        assertFalse(ReprojectionUI.isWkt("AUTO:42001"));
        assertTrue(ReprojectionUI.isWkt("GEOGCS[\"WGS84\", DATUM[\"WGS_1984\"]]"));
    }

    // RG-3 (round 2): by default an empty selection never wipes a saved value (UIs that do not restore the
    // selection); UIs that restore it opt in to clearing
    @Test
    public void testUpdateParamList() {
        final Map<String, Object> params = new HashMap<>();
        params.put("bands", new String[]{"a"});

        final JList<String> empty = new JList<>(new DefaultListModel<>());
        OperatorUIUtils.updateParamList(empty, params, "bands");
        assertArrayEquals(new String[]{"a"}, (String[]) params.get("bands"));

        final JList<String> populated = new JList<>(new String[]{"a", "b"});
        OperatorUIUtils.updateParamList(populated, params, "bands");
        assertArrayEquals(new String[]{"a"}, (String[]) params.get("bands"));

        OperatorUIUtils.updateParamList(empty, params, "bands", true);
        assertArrayEquals(new String[]{"a"}, (String[]) params.get("bands"));
        OperatorUIUtils.updateParamList(populated, params, "bands", true);
        assertArrayEquals(new String[0], (String[]) params.get("bands"));

        populated.setSelectedIndex(1);
        OperatorUIUtils.updateParamList(populated, params, "bands");
        assertArrayEquals(new String[]{"b"}, (String[]) params.get("bands"));
    }

    // WM-1: the selection box returns copies; normalising them must not change the selection
    @Test
    public void testSelectionBoxCopies() {
        final NestWorldMapPaneDataModel model = new NestWorldMapPaneDataModel();
        model.setSelectionBoxStart(10, 170);
        model.setSelectionBoxEnd(-10, -170);
        final GeoPos[] box = model.getSelectionBox();
        box[0].setLocation(0, 0);
        box[2].setLocation(0, 0);
        new NestWorldMapPaneDataModel.Boundary(model.getSelectionBox());
        final GeoPos[] again = model.getSelectionBox();
        assertEquals(170.0, again[0].getLon(), 1e-9);
        assertEquals(-170.0, again[2].getLon(), 1e-9);
    }

    // BO-2: structure arrays (BandMaths variables) are written field by field
    @Test
    public void testStructureArrayWritten() throws Exception {
        final Map<String, Object> params = new HashMap<>();
        final BandMathsOp.Variable v = new BandMathsOp.Variable();
        v.name = "k";
        v.type = "float32";
        v.value = "2.5";
        params.put("variables", new BandMathsOp.Variable[]{v});
        final BandMathsOp.BandDescriptor bd = new BandMathsOp.BandDescriptor();
        bd.name = "b";
        bd.type = "float32";
        bd.expression = "k";
        params.put("targetBands", new BandMathsOp.BandDescriptor[]{bd});

        final DefaultUI ui = new DefaultUI();
        ui.initializeOperatorUI("BandMaths", params);
        final XppDomElement parent = new XppDomElement("parameters");
        ui.convertToDOM(parent);

        final DomElement variables = parent.getChild("variables");
        assertNotNull(variables);
        final DomElement variable = variables.getChild("variable");
        assertNotNull(variable);
        assertEquals("k", variable.getChild("name").getValue());
        assertEquals("2.5", variable.getChild("value").getValue());
    }

    // BO-1: parameters missing in the map get the operator defaults (generic UI)
    @Test
    public void testDefaultsForMissingParameters() {
        final Map<String, Object> params = new HashMap<>();
        params.put("copyMetadata", Boolean.TRUE);       // non-empty map, other parameters missing
        final DefaultUI ui = new DefaultUI();
        ui.initializeOperatorUI("Subset", params);
        ui.applyDefaultsForMissingParameters();
        assertEquals(Integer.valueOf(1), ui.getPropertySet().getValue("subSamplingX"));
        assertEquals(Boolean.TRUE, ui.getPropertySet().getValue("copyMetadata"));
    }
}
