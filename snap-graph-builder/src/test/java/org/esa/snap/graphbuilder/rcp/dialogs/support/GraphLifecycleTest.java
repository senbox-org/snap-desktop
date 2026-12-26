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
package org.esa.snap.graphbuilder.rcp.dialogs.support;

import com.bc.ceres.annotation.STTM;
import com.bc.ceres.binding.dom.DomElement;
import com.bc.ceres.binding.dom.XppDomElement;
import com.bc.ceres.core.ProgressMonitor;
import com.bc.ceres.swing.selection.SelectionChangeListener;
import org.esa.snap.core.dataio.AbstractProductWriter;
import org.esa.snap.core.dataio.EncodeQualification;
import org.esa.snap.core.dataio.ProductIO;
import org.esa.snap.core.dataio.ProductIOPlugInManager;
import org.esa.snap.core.dataio.ProductWriterPlugIn;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.gpf.GPF;
import org.esa.snap.core.gpf.graph.GraphException;
import org.esa.snap.graphbuilder.gpf.ui.OperatorUI;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;
import org.esa.snap.graphbuilder.rcp.progress.LabelBarProgressMonitor;
import org.esa.snap.ui.AppContext;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.JComponent;
import javax.swing.JProgressBar;
import java.awt.Dimension;
import java.awt.Point;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Repeated runs, batches, gpt variables and loading (docs/GraphBuilder-Review.md, section 10).
 */
public class GraphLifecycleTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @BeforeClass
    public static void loadOperators() {
        GPF.getDefaultInstance().getOperatorSpiRegistry().loadOperatorSpis();
    }

    /**
     * Shows a target name derived from the source product, like the Write UI.
     */
    private static class NameUI implements OperatorUI {
        private final String element;
        private String value;
        private final boolean followsProduct;
        private Product product;

        NameUI(String element, String value, boolean followsProduct) {
            this.element = element;
            this.value = value;
            this.followsProduct = followsProduct;
        }

        public String getOperatorName() { return "stub"; }
        public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) { return null; }
        public void initParameters() { }
        public UIValidation validateParameters() { return new UIValidation(UIValidation.State.OK, ""); }
        public void updateParameters() { }
        public void setSourceProducts(Product[] products) {
            product = products != null && products.length > 0 ? products[0] : null;
            if (followsProduct && product != null) {
                value = product.getName();
            }
        }
        public boolean hasSourceProducts() { return product != null; }
        public void convertToDOM(XppDomElement parentElement) {
            parentElement.createChild(element).setValue(value);
        }
        public Map<String, Object> getParameters() { return new HashMap<>(); }
        public boolean hasError() { return false; }
        public String getErrorMessage() { return null; }
        public void addSelectionChangeListener(SelectionChangeListener listener) { }
    }

    private static String param(final GraphExecuter ex, final String node, final String name) {
        final DomElement p = ex.getGraphNodeList().findGraphNode(node).getNode().getConfiguration().getChild(name);
        return p != null ? p.getValue() : null;
    }

    private static GraphExecuter load(final String nodes) throws GraphException {
        final GraphExecuter ex = new GraphExecuter();
        load(ex, nodes, null);
        return ex;
    }

    private static void load(final GraphExecuter ex, final String nodes, final File file) throws GraphException {
        final String xml = "<graph id=\"g\"><version>1.0</version>" + nodes + "</graph>";
        ex.loadGraph(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), file, false, true);
    }

    private static String node(final String id, final String op, final String source, final String params) {
        return "<node id=\"" + id + "\"><operator>" + op + "</operator><sources>" +
                (source != null ? "<sourceProduct refid=\"" + source + "\"/>" : "") + "</sources><parameters>" +
                params + "</parameters></node>";
    }

    private File createInput(final String name) throws Exception {
        final Product p = new Product(name, "t", 8, 6);
        p.addBand("b1", ProductData.TYPE_FLOAT32).setRasterData(ProductData.createInstance(new float[48]));
        final File file = new File(tmp.getRoot(), name + ".dim");
        ProductIO.writeProduct(p, file, "BEAM-DIMAP", false);
        p.dispose();
        return file;
    }

    private static String readWrite(final File in, final String target) {
        return node("Read", "Read", null, "<file>" + in + "</file>") +
                node("Write", "Write", "Read", "<file>" + target + "</file><formatName>BEAM-DIMAP</formatName>");
    }

    // the UI changing its value when it gets the product is no edit: the variable is saved, the value processed
    @Test
    @STTM("SNAP-4409")
    public void testVariableSurvivesProductDrivenUiChange() throws Exception {
        final GraphExecuter ex = load(readWrite(createInput("scene"), "$output"));
        final NameUI ui = new NameUI("file", new File(tmp.getRoot(), "target").getPath(), true);
        ex.getGraphNodeList().findGraphNode("Write").setOperatorUI(ui);
        assertTrue(ex.initGraph());
        assertEquals("scene", param(ex, "Write", "file"));
        assertEquals(1, ex.getUnresolvedVariables().size());
        assertTrue(ex.getUnresolvedVariables().get(0).contains("$output"));
        assertTrue(ex.getGraphAsString().contains("$output"));

        ui.value = "edited";
        assertFalse(ex.getGraphAsString().contains("$output"));
        assertTrue(ex.getUnresolvedVariables().isEmpty());
        ex.disposeGraphContext();
    }

    // the first edit after loading replaces the variable, although nothing was written in between
    @Test
    @STTM("SNAP-4409")
    public void testFirstEditReplacesVariable() throws Exception {
        final GraphExecuter ex = load(node("S", "Subset", null, "<geoRegion>$aoi</geoRegion>"));
        final GraphNode n = ex.getGraphNodeList().findGraphNode("S");
        final NameUI ui = new NameUI("geoRegion", "", false);
        n.setOperatorUI(ui);
        n.initKeptParameters();         // done when the tab is created
        ui.value = "POLYGON((0 0, 1 0, 1 1, 0 0))";
        n.updateParameters();
        assertEquals(ui.value, param(ex, "S", "geoRegion"));
    }

    // an edit in the shared tab applies to all products of a batch
    @Test
    @STTM("SNAP-4409")
    public void testBatchCopiesFollowTheTabs() throws Exception {
        final GraphExecuter ex = load(node("S", "Subset", null, "<geoRegion>$aoi</geoRegion><custom>1</custom><custom>2</custom>"));
        final GraphNode n = ex.getGraphNodeList().findGraphNode("S");
        final NameUI ui = new NameUI("geoRegion", "", false);
        n.setOperatorUI(ui);
        n.initKeptParameters();
        final GraphExecuter copy = ex.createBatchCopy();
        final GraphNode c = copy.getGraphNodeList().findGraphNode("S");
        assertSame(ui, c.getOperatorUI());
        c.updateParameters();
        assertEquals("$aoi", param(copy, "S", "geoRegion"));
        assertEquals("both unknown elements are kept", 3, c.getNode().getConfiguration().getChildCount());

        ui.value = "POLYGON((0 0, 1 0, 1 1, 0 0))";
        n.updateParameters();
        c.updateParameters();
        assertEquals(ui.value, param(copy, "S", "geoRegion"));
    }

    // after a run the products are disposed: known to the executer until the next initialisation
    @Test
    @STTM("SNAP-4409")
    public void testSecondRun() throws Exception {
        final GraphExecuter ex = load(readWrite(createInput("scene"), "replaced by the UI"));
        final NameUI ui = new NameUI("file", new File(tmp.getRoot(), "out.dim").getPath(), false);
        ex.getGraphNodeList().findGraphNode("Write").setOperatorUI(ui);
        for (int run = 0; run < 2; run++) {
            assertTrue(ex.initGraph());
            assertFalse(ex.hasStaleSourceProducts());
            assertNotNull(ui.product.getBand("b1"));
            ex.executeGraph(ProgressMonitor.NULL);
            ex.disposeGraphContext();
            assertTrue(ex.hasStaleSourceProducts());
        }
        assertEquals(1, ex.getProductsToOpenInDAT().size());
    }

    @Test
    @STTM("SNAP-4409")
    public void testTargetConflicts() throws Exception {
        final File in = new File(tmp.getRoot(), "in.dim");
        final String out = new File(tmp.getRoot(), "out").getPath();
        final String second = node("W2", "Write", "Read", "<file>" + out + "%s</file><formatName>%s</formatName>");
        assertNull(load(readWrite(in, out)).findTargetConflict());
        // the extension is appended by the writer
        assertNotNull(load(readWrite(in, new File(tmp.getRoot(), "in").getPath())).findTargetConflict());
        assertNotNull(load(readWrite(in, out)).findTargetConflict(new File(out + ".dim")));
        assertNotNull(load(readWrite(in, out) + String.format(second, ".dim", "BEAM-DIMAP")).findTargetConflict());
        assertNull(load(readWrite(in, out) + String.format(second, "2", "BEAM-DIMAP")).findTargetConflict());
        // data files of an input product
        assertNotNull(load(readWrite(in, out)).findTargetConflict(new File(tmp.getRoot(), "out.data/b1.img")));
        assertNotNull("ENVI writes into a folder", load(readWrite(in, out) + String.format(second, ".hdr", "ENVI"))
                .findTargetConflict(new File(tmp.getRoot(), "out/b1.hdr")));
        assertNotNull(load(node("W1", "Write", null, "<file>" + out + ".hdr</file><formatName>ENVI</formatName>") +
                String.format(second, "", "ENVI")).findTargetConflict());
        assertNotNull("the default format", load(readWrite(in, out) + node("W2", "Write", "Read", "<file>" + out + "</file>"))
                .findTargetConflict());
        assertNull("same name, other format", load(readWrite(in, out) + String.format(second, "", "ENVI")).findTargetConflict());
    }

    @Test
    @STTM("SNAP-4409")
    public void testDuplicateIdsRejected() throws Exception {
        final File file = new File("first.xml");
        final GraphExecuter ex = new GraphExecuter();
        load(ex, node("A", "BandMaths", null, ""), file);
        try {
            load(ex, node("B", "BandMaths", null, "") + node("b", "Subset", null, ""), new File("second.xml"));
            fail("GraphException expected");
        } catch (GraphException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("'b'"));
        }
        assertEquals(1, ex.getGraphNodes().length);
        assertEquals("A", ex.getGraphNodes()[0].getID());
    }

    // an error while the graph file is replaced leaves the old file as it was
    @Test
    @STTM("SNAP-4409")
    public void testSaveToBlockedTargetKeepsIt() throws Exception {
        final GraphExecuter ex = load(node("A", "BandMaths", null, ""));
        final File target = tmp.newFolder("dir.xml");
        final File content = new File(target, "keep.txt");
        Files.write(content.toPath(), new byte[]{1});
        try {
            ex.writeGraph(target.getAbsolutePath());
            fail("GraphException expected");
        } catch (GraphException expected) {
            // ok
        }
        assertTrue(content.exists());
        assertEquals("no temporary file left", 1, tmp.getRoot().listFiles().length);
    }

    @Test
    @STTM("SNAP-4409")
    public void testSignature() throws Exception {
        final GraphExecuter ex = load(readWrite(new File("in.dim"), "out.dim") + node("S", "Subset", "Read", "<region>0,0,1,1</region>"));
        final String signature = ex.getSignature();
        ex.setOperatorParam("Read", "file", "other.dim");
        ex.setOperatorParam("Write", "file", "other_out.dim");
        assertEquals("choosing the products is no change of the graph", signature, ex.getSignature());
        ex.setOperatorParam("S", "region", "0,0,2,2");
        assertNotEquals(signature, ex.getSignature());
    }

    // asking for the signature or the XML of an initialised graph puts no variable back into the node that is processed
    @Test
    @STTM("SNAP-4409")
    public void testDescribingTheGraphKeepsTheTarget() throws Exception {
        final File in = createInput("scene");
        final GraphExecuter ex = load(readWrite(in, "$output"));
        ex.getGraphNodeList().findGraphNode("Write").setOperatorUI(new NameUI("file", in.getPath(), false));
        assertTrue(ex.initGraph());
        assertNotNull(ex.findTargetConflict());
        assertTrue(ex.getSignature().contains("Write"));
        assertEquals(in.getPath(), param(ex, "Write", "file"));
        assertTrue(ex.getGraphAsString().contains("$output"));
        assertEquals(in.getPath(), param(ex, "Write", "file"));
        assertNotNull("the input would be overwritten", ex.findTargetConflict());
        ex.disposeGraphContext();
    }

    @Test
    @STTM("SNAP-4409")
    public void testSignatureOfReadOptions() throws Exception {
        final String options = "<useAdvancedOptions>%s</useAdvancedOptions><pixelRegion>0,0,1,1</pixelRegion>";
        final GraphExecuter used = load(node("Read", "Read", null, String.format(options, "true")));
        String signature = used.getSignature();
        used.setOperatorParam("Read", "pixelRegion", "0,0,2,2");
        assertNotEquals(signature, used.getSignature());
        final GraphExecuter unused = load(node("Read", "Read", null, String.format(options, "false")));
        signature = unused.getSignature();
        unused.setOperatorParam("Read", "pixelRegion", "0,0,2,2");
        assertEquals("follows the product", signature, unused.getSignature());
    }

    /** shows a size only, like the Resample UI if the reference band of the graph is a variable */
    private static class AlternativesUI extends NameUI {
        private boolean chosen = false;

        AlternativesUI() {
            super("targetWidth", "10", false);
        }

        @Override
        public Set<String> getAlternativeParameters() {
            return Set.of("referenceBand", "targetWidth");
        }

        @Override
        public boolean isAlternativeChosen() {
            return chosen;
        }
    }

    // the operator refuses two definitions of the size: only one is saved or processed
    @Test
    @STTM("SNAP-4409")
    public void testOnlyOneAlternativeIsWritten() throws Exception {
        final GraphExecuter ex = load(node("R", "Resample", null, "<referenceBand>$ref</referenceBand>"));
        final GraphNode n = ex.getGraphNodeList().findGraphNode("R");
        final AlternativesUI ui = new AlternativesUI();
        n.setOperatorUI(ui);
        n.initKeptParameters();
        n.updateParameters(false);
        assertEquals("$ref", param(ex, "R", "referenceBand"));
        assertNull(param(ex, "R", "targetWidth"));
        n.updateParameters(true);
        assertNull(param(ex, "R", "referenceBand"));
        assertEquals("10", param(ex, "R", "targetWidth"));

        ui.chosen = true;
        n.updateParameters(false);
        assertNull(param(ex, "R", "referenceBand"));
        assertEquals("10", param(ex, "R", "targetWidth"));
    }

    @Test
    @STTM("SNAP-4409")
    public void testPlainValueNextToAVariableIsKept() throws Exception {
        final GraphExecuter ex = load(node("R", "Resample", null, "<targetWidth>$w</targetWidth><targetHeight>20</targetHeight>"));
        final GraphNode n = ex.getGraphNodes()[0];
        n.setOperatorUI(new org.esa.snap.graphbuilder.gpf.ui.ResamplingUI());
        javax.swing.SwingUtilities.invokeAndWait(() -> n.getOperatorUI().CreateOpTab("Resample", n.getParameterMap(), null));
        n.initKeptParameters();
        assertTrue(ex.getGraphAsString().contains("<targetHeight>20</targetHeight>"));
        assertTrue(ex.getGraphAsString().contains("$w"));
    }

    // the UI must not keep disposed products because its parameters cannot be read
    @Test
    @STTM("SNAP-4409")
    public void testFailingUiGetsTheProducts() throws Exception {
        final GraphExecuter ex = load(node("S", "Subset", null, "<geoRegion>$aoi</geoRegion>"));
        final NameUI ui = new NameUI("geoRegion", "", false) {
            @Override
            public void convertToDOM(XppDomElement parentElement) {
                throw new IllegalStateException("broken UI");
            }
        };
        final GraphNode n = ex.getGraphNodes()[0];
        n.setOperatorUI(ui);
        try {
            n.setSourceProducts(new Product[]{new Product("p", "t", 1, 1)});
            fail("GraphException expected");
        } catch (GraphException expected) {
            assertTrue(expected.getMessage().contains("broken UI"));
        }
        assertTrue(ui.hasSourceProducts());
    }

    @Test
    @STTM("SNAP-4409")
    public void testLayoutKeepsGivenPositions() throws Exception {
        final GraphExecuter ex = load(node("A", "Read", null, "") + node("B", "Subset", "A", "") +
                "<applicationData id=\"Presentation\"><node id=\"A\"><displayPosition x=\"200.0\" y=\"90.0\"/></node></applicationData>");
        assertEquals(new Point(200, 90), ex.getGraphNodeList().findGraphNode("A").getPos());
        assertTrue("below", ex.getGraphNodeList().findGraphNode("B").getPos().y > 90);
    }

    @Test
    @STTM("SNAP-4409")
    public void testUrlAsTarget() throws Exception {
        assertNull(load(readWrite(new File("in.dim"), "https://host/a?b=c")).findTargetConflict());
    }

    @Test(timeout = 10000)
    @STTM("SNAP-4409")
    public void testCyclicCauses() {
        final Exception a = new Exception((String) null);
        final Exception b = new Exception(null, a);
        a.initCause(b);
        assertNotNull(GraphExecuter.messageOf(a));
    }

    // a graph written for gpt has no positions: the nodes are laid out and the canvas reaches all of them
    @Test
    @STTM("SNAP-4409")
    public void testLayoutAndCanvasSize() throws Exception {
        final StringBuilder nodes = new StringBuilder(node("N0", "Read", null, ""));
        for (int i = 1; i < 12; i++) {
            nodes.append(node("N" + i, "Subset", "N" + (i - 1), ""));
        }
        nodes.append(node("Side", "Read", null, ""));
        final GraphExecuter ex = load(nodes.toString());
        final List<Point> positions = new ArrayList<>();
        for (GraphNode n : ex.getGraphNodes()) {
            assertFalse("two nodes at " + n.getPos(), positions.contains(n.getPos()));
            positions.add(n.getPos());
        }
        final GraphNode last = ex.getGraphNodeList().findGraphNode("N11");
        assertTrue(last.getPos().x > ex.getGraphNodeList().findGraphNode("N10").getPos().x);

        final GraphPanel panel = new GraphPanel(ex);
        panel.setPreferredSize(new Dimension(1500, 1000));
        assertTrue(panel.getPreferredSize().width > last.getPos().x + last.getWidth());
        assertEquals(1000, panel.getPreferredSize().height);
    }

    // the progress panel (with Cancel) is shown when the task begins, not after the first percent
    @Test
    @STTM("SNAP-4409")
    public void testProgressStartsWithTask() throws Exception {
        final LabelBarProgressMonitor pm = new LabelBarProgressMonitor(new JProgressBar());
        final int[] started = new int[1];
        pm.addListener(new LabelBarProgressMonitor.ProgressBarListener() {
            public void notifyProgressStart() { started[0]++; }
            public void notifyProgressDone() { }
        });
        javax.swing.SwingUtilities.invokeAndWait(() -> pm.beginTask("t", 100));
        assertEquals(1, started[0]);
    }

    // an operator UI that throws is reported as an error of its node
    @Test
    @STTM("SNAP-4409")
    public void testFailingUiValidationReported() throws Exception {
        final GraphExecuter ex = load(node("A", "BandMaths", null, ""));
        final GraphNode n = ex.getGraphNodes()[0];
        n.setOperatorUI(new NameUI("x", "", false) {
            @Override
            public UIValidation validateParameters() {
                throw new IllegalStateException("broken UI");
            }
        });
        assertTrue(ex.getParameterErrors().contains("broken UI"));
    }

    @Test
    @STTM("SNAP-4409")
    public void testExistingTargets() throws Exception {
        final File in = new File(tmp.getRoot(), "in.dim");
        final File out = tmp.newFolder("out");      // a folder with the name of the target is not the target
        final GraphExecuter dimap = load(readWrite(in, out.getPath()));
        assertTrue(dimap.getExistingTargets().isEmpty());
        assertTrue(dimap.getProductsToOpenInDAT().isEmpty() || !dimap.getProductsToOpenInDAT().get(0).getName().endsWith(".dim"));
        final Map<File, Long> before = dimap.getTargetTimes();
        final File written = tmp.newFile("out.dim");
        assertEquals(List.of(written), dimap.getExistingTargets());
        assertEquals(List.of(written), dimap.getProductsToOpenInDAT());
        assertEquals(List.of(written), dimap.getChangedTargets(before));
        assertTrue(dimap.getChangedTargets(dimap.getTargetTimes()).isEmpty());

        final GraphExecuter envi = load(node("W", "Write", null, "<file>" + out + ".hdr</file><formatName>ENVI</formatName>"));
        assertTrue("empty folder", envi.getExistingTargets().isEmpty());
        assertTrue(new File(out, "b1.hdr").createNewFile());
        assertEquals(List.of(out), envi.getExistingTargets());
    }

    // sub-graphs are expanded in a copy; their targets are checked, too
    @Test
    @STTM("SNAP-4409")
    public void testInitialisationDoesNotChangeTheGraph() throws Exception {
        final File target = new File(tmp.getRoot(), "sub.dim");
        final File inner = tmp.newFile("inner.xml");
        final File outer = tmp.newFile("outer.xml");
        final String start = "<graph id=\"s\"><version>1.0</version>";
        Files.writeString(inner.toPath(), start + node("Part", "Subset", null, "") +
                node("SubWrite", "Write", "Part", "<file>" + target + "</file><formatName>BEAM-DIMAP</formatName>") + "</graph>");
        Files.writeString(outer.toPath(), start + node("Nested", "SubGraph", null, "<graphFile>" + inner + "</graphFile>") + "</graph>");
        final File out = new File(tmp.getRoot(), "main.dim");
        final GraphExecuter ex = load(readWrite(createInput("scene"), out.getPath()) +
                node("SG", "SubGraph", "Read", "<graphFile>" + outer + "</graphFile>"));
        final String xml = ex.getGraphAsString();
        final GraphNode[] nodes = ex.getGraphNodes();
        assertEquals(1, ex.getPotentialOutputFiles().length);
        assertTrue(ex.initGraph());
        assertArrayEquals(nodes, ex.getGraphNodes());
        assertEquals(xml, ex.getGraphAsString());
        assertEquals(List.of(out, target), List.of(ex.getPotentialOutputFiles()));
        assertNotNull(ex.findTargetConflict(target));
        ex.executeGraph(ProgressMonitor.NULL);
        assertEquals(List.of(out, target), ex.getExistingTargets());
        ex.disposeGraphContext();
    }

    @Test
    @STTM("SNAP-4409")
    public void testSubGraphContainingItself() throws Exception {
        final File sub = tmp.newFile("self.xml");
        Files.writeString(sub.toPath(), "<graph id=\"s\"><version>1.0</version>" + node("Part", "Subset", null, "") +
                node("Self", "SubGraph", "Part", "<graphFile>" + sub + "</graphFile>") + "</graph>");
        final GraphExecuter ex = load(node("Read", "Read", null, "<file>" + createInput("scene") + "</file>") +
                node("SG", "SubGraph", "Read", "<graphFile>" + sub + "</graphFile>"));
        try {
            ex.initGraph();
            fail("GraphException expected");
        } catch (GraphException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("contain itself"));
        }
        assertEquals(2, ex.getGraphNodes().length);
    }

    // a batch processes connected copies; a failing product does not affect the others
    @Test
    @STTM("SNAP-4409")
    public void testBatchCopiesAreProcessed() throws Exception {
        final GraphExecuter ex = load("<header><target refid=\"Write\"/></header>" + readWrite(new File("in.dim"), "out.dim"));
        final String xml = ex.getGraphAsString();
        final File[] inputs = {createInput("one"), new File(tmp.getRoot(), "missing.dim"), createInput("two")};
        for (File input : inputs) {
            final GraphExecuter copy = ex.createBatchCopy();
            assertEquals("Read", copy.getGraphNodeList().findGraphNode("Write").getNode().getSource(0).getSourceNodeId());
            assertTrue(copy.getGraphAsString().contains("<target refid=\"Write\"/>"));
            final File out = new File(tmp.getRoot(), "out_" + input.getName());
            copy.setFixedOperatorParam("Read", "file", input.getPath());
            copy.setFixedOperatorParam("Write", "file", out.getPath());
            try {
                assertTrue(copy.initGraph());
                copy.executeGraph(ProgressMonitor.NULL);
                assertTrue(input.exists());
            } catch (GraphException e) {
                assertFalse(input.exists());
            } finally {
                copy.disposeGraphContext();
            }
            assertEquals(input.exists(), out.exists());
        }
        assertEquals(xml, ex.getGraphAsString());
    }

    // the engine cannot write these headers, but such graphs must run, also in a batch
    @Test
    @STTM("SNAP-4409")
    public void testGraphsWithAnyHeaderAreProcessed() throws Exception {
        final File input = createInput("header");
        final String[] headers = {
                "<target refid=\"Write\"/>",
                "<target refid=\"Write\"/><source name=\"a &amp; b\"/>",
                "<source name=\"s\" description=\"d\" optional=\"true\">x</source>",
                "<target refid=\"Write\"/><parameters><parameter name=\"p\" type=\"String\"/></parameters>",
                "<target refid=\"Write\"/><source name=\"s\"/><parameters><parameter name=\"p\" type=\"int\" defaultValue=\"1\"/></parameters>"};
        for (int i = 0; i < headers.length; i++) {
            final File out = new File(tmp.getRoot(), "header_out" + i + ".dim");
            final GraphExecuter ex = load("<header>" + headers[i] + "</header>" + readWrite(input, out.getPath()));
            for (GraphExecuter graph : new GraphExecuter[]{ex, ex.createBatchCopy()}) {
                assertTrue(headers[i], graph.initGraph());
                graph.executeGraph(ProgressMonitor.NULL);
                graph.disposeGraphContext();
                assertTrue(headers[i], out.delete());
            }
        }
        final String copy = load("<header>" + headers[1] + "</header>" + readWrite(input, "out.dim")).createBatchCopy().getGraphAsString();
        assertTrue(copy, copy.contains("<target refid=\"Write\"/>"));
        assertTrue(copy, copy.contains("<source name=\"a &amp; b\""));
        assertTrue(load("<header>" + headers[2] + "</header>" + readWrite(input, "out.dim")).createBatchCopy().getGraphAsString()
                .contains("<source name=\"s\" description=\"d\" optional=\"true\">x</source>"));
    }

    // variables as a part of the value
    @Test
    @STTM("SNAP-4409")
    public void testPartialVariablesAreKept() throws Exception {
        final GraphExecuter ex = load(node("S", "Subset", null, "<region>$x,$y,$w,$h</region><referenceBand>${ref-band}_x</referenceBand>" +
                "<other>${a}</other><other>${b}</other>"));
        final GraphNode n = ex.getGraphNodeList().findGraphNode("S");
        n.setOperatorUI(new NameUI("region", "0,0,5,5", false));
        n.initKeptParameters();
        final String saved = ex.getGraphAsString();
        for (String value : new String[]{"$x,$y,$w,$h", "${ref-band}_x", "${a}", "${b}"}) {
            assertTrue(value + " in " + saved, saved.contains(">" + value + "<"));
        }
        assertTrue(ex.getUnresolvedVariables().toString().contains("$x,$y,$w,$h"));
        n.updateParameters(true);
        assertEquals("processed with the value shown", "0,0,5,5", param(ex, "S", "region"));
    }

    // choosing another format changes the extension, which is no edit of the target
    @Test
    @STTM("SNAP-4409")
    public void testOtherFormatKeepsTheTargetVariable() throws Exception {
        final GraphExecuter ex = load(node("Write", "Write", null, "<file>$output</file><formatName>BEAM-DIMAP</formatName>"));
        final String[] shown = {"dir/target.dim", "BEAM-DIMAP"};
        final GraphNode n = ex.getGraphNodes()[0];
        n.setOperatorUI(new NameUI("file", "", false) {
            @Override
            public void convertToDOM(XppDomElement parentElement) {
                parentElement.createChild("file").setValue(shown[0]);
                parentElement.createChild("formatName").setValue(shown[1]);
            }
        });
        n.initKeptParameters();
        shown[0] = "dir/target.hdr";
        shown[1] = "ENVI";
        n.updateParameters();
        assertEquals("$output", param(ex, "Write", "file"));
        assertEquals("ENVI", param(ex, "Write", "formatName"));
        shown[0] = "dir/edited.hdr";
        n.updateParameters();
        assertEquals("dir/edited.hdr", param(ex, "Write", "file"));
    }

    private String subGraph(final File file) throws Exception {
        return node("In", "Read", null, "<file>" + createInput("outer") + "</file>") +
                node("SG", "SubGraph", "In", "<graphFile>" + file + "</graphFile>");
    }

    @Test
    @STTM("SNAP-4409")
    public void testInputOfASubGraphIsNotOverwritten() throws Exception {
        final File input = createInput("inner");
        final File sub = tmp.newFile("reading.xml");
        Files.writeString(sub.toPath(), "<graph id=\"s\"><version>1.0</version>" + node("Part", "Subset", null, "") +
                node("Read", "Read", null, "<file>" + input + "</file>") +
                node("Write", "Write", "Read", "<file>" + input + "</file><formatName>BEAM-DIMAP</formatName>") + "</graph>");
        final GraphExecuter ex = load(subGraph(sub));
        assertTrue(ex.initGraph());
        assertTrue(List.of(ex.getInputFiles()).contains(input));
        assertNotNull(ex.findTargetConflict());
        ex.disposeGraphContext();
    }

    @Test
    @STTM("SNAP-4409")
    public void testOutputsOfASubGraphAreOpened() throws Exception {
        final File target = new File(tmp.getRoot(), "opened.dim");
        final File sub = tmp.newFile("writing.xml");
        Files.writeString(sub.toPath(), "<graph id=\"s\"><version>1.0</version>" + node("Part", "Subset", null, "") +
                node("Write", "Write", "Part", "<file>" + target + "</file><formatName>BEAM-DIMAP</formatName>") + "</graph>");
        final GraphExecuter ex = load(subGraph(sub));
        assertTrue(ex.initGraph());
        final GraphExecuter.Result result = ex.executeAndDispose(ProgressMonitor.NULL);
        assertNull(result.error());
        assertEquals(List.of(target), result.products());
    }

    @Test
    @STTM("SNAP-4409")
    public void testTargetsOfImageAndSnaphuWriters() throws Exception {
        for (String format : new String[]{"PNG", "JPG", "BMP", "GIF", "JP2"}) {
            final String ext = "." + format.toLowerCase();
            final File existing = tmp.newFile("image" + ext);
            for (String name : new String[]{"image", "image" + ext}) {
                final GraphExecuter ex = load(node("Write", "Write", null, "<file>" + new File(tmp.getRoot(), name) +
                        "</file><formatName>" + format + "</formatName>"));
                assertEquals(List.of(existing), ex.getExistingTargets());
                assertEquals(List.of(existing), ex.getProductsToOpenInDAT());
            }
        }
        final GraphExecuter ex = load(node("Write", "Write", null, "<file>" + new File(tmp.getRoot(), "ifg.hdr") +
                "</file><formatName>Snaphu</formatName>"));
        final File folder = tmp.newFolder("ifg");
        assertTrue(ex.getExistingTargets().isEmpty());
        assertTrue(new File(folder, "snaphu.conf").createNewFile());
        assertEquals(List.of(folder), ex.getExistingTargets());
    }

    // $name without braces in a path
    @Test
    @STTM("SNAP-4409")
    public void testVariablesInPathsAreKept() throws Exception {
        final File folder = tmp.newFolder("$real");
        final Map<String, Boolean> paths = new java.util.HashMap<>(Map.of("$dir/x.dim", true, tmp.getRoot() + "/$name.dim", true,
                folder + "/x.dim", false, folder + "/$name.dim", true, "//server/c$/x.dim", false));
        // names of new files, unless gpt would replace a part of them
        for (String name : new String[]{"/A$result.dim", "/A$result.tif", "/US$5.dim"}) {
            paths.put(new File(tmp.getRoot(), "none") + name, false);
        }
        for (String name : new String[]{"/S1_$date", "/S1_$date-x.dim", "/new$dir/x.dim"}) {
            paths.put(new File(tmp.getRoot(), "none") + name, true);
        }
        for (Map.Entry<String, Boolean> path : paths.entrySet()) {
            final GraphExecuter ex = load(node("Write", "Write", null, "<file>" + path.getKey() + "</file>"));
            final GraphNode n = ex.getGraphNodes()[0];
            n.setOperatorUI(new NameUI("file", "shown.dim", false));
            n.initKeptParameters();
            assertEquals(path.getKey(), path.getValue(), ex.getGraphAsString().contains(">" + path.getKey() + "<"));
            assertEquals(path.getKey(), path.getValue(), !ex.getUnresolvedVariables().isEmpty());
        }
    }

    // gpt replaces $date, but not $date.dim
    @Test
    @STTM("SNAP-4409")
    public void testVariableAtTheEndOfAWriteFileIsKept() throws Exception {
        final String path = new File(tmp.getRoot(), "S1_$date").getPath();
        final GraphExecuter ex = load(node("Write", "Write", null, "<file>" + path + "</file><formatName>BEAM-DIMAP</formatName>"));
        final GraphNode n = ex.getGraphNodes()[0];
        final org.esa.snap.graphbuilder.gpf.ui.TargetUI ui = new org.esa.snap.graphbuilder.gpf.ui.TargetUI();
        n.setOperatorUI(ui);
        ui.CreateOpTab("Write", n.getParameterMap(), null);
        n.initKeptParameters();
        for (int i = 0; i < 2; i++) {
            assertTrue(ex.getGraphAsString(), ex.getGraphAsString().contains("<file>" + path + "</file>"));
        }
        assertEquals(1, ex.getUnresolvedVariables().size());
    }

    // the values shown in the tabs are those that are processed
    @Test
    @STTM("SNAP-4409")
    public void testTabValuesAreProcessed() throws Exception {
        final GraphExecuter ex = load(readWrite(createInput("scene"), "never.dim"));
        final File shown = new File(tmp.getRoot(), "shown.dim");
        ex.getGraphNodeList().findGraphNode("Write").setOperatorUI(new NameUI("file", shown.getPath(), false));
        assertTrue(ex.initGraph());
        assertNull(ex.executeAndDispose(ProgressMonitor.NULL).error());
        assertTrue(shown.exists());
    }

    @Test
    @STTM("SNAP-4409")
    public void testSourceNamesArePassedToTheTab() throws Exception {
        final GraphExecuter ex = load(node("A", "Read", null, "") + node("B", "Read", null, "") +
                "<node id=\"R\"><operator>Reproject</operator><sources><sourceProduct refid=\"A\"/><collocateWith refid=\"B\"/></sources>" +
                "<parameters/></node>" + node("S", "Subset", "A", ""));
        final List<List<String>> names = new ArrayList<>();
        final NameUI ui = new NameUI("x", "", false) {
            @Override
            public void setSourceNames(List<String> sourceNames) {
                names.add(sourceNames);
            }
        };
        ex.getGraphNodeList().findGraphNode("R").setOperatorUI(ui);
        assertEquals(List.of("sourceProduct", "collocateWith"), names.get(0));
        final GraphNode subset = ex.getGraphNodeList().findGraphNode("S");
        subset.connectOperatorSource("B");
        subset.setOperatorUI(ui);
        assertEquals(List.of("sourceProduct", "sourceProduct.1"), names.get(names.size() - 1));
    }

    /** creates its file when it is closed, and may then fail */
    private static ProductWriterPlugIn lateWriter(final RuntimeException[] failure) {
        final ProductWriterPlugIn plugIn = mock(ProductWriterPlugIn.class);
        when(plugIn.getFormatNames()).thenReturn(new String[]{"LATE"});
        when(plugIn.getDefaultFileExtensions()).thenReturn(new String[]{".late"});
        when(plugIn.getOutputTypes()).thenReturn(new Class[]{File.class});
        when(plugIn.getEncodeQualification(any())).thenReturn(new EncodeQualification(EncodeQualification.Preservation.FULL));
        when(plugIn.createWriterInstance()).thenAnswer(invocation -> new AbstractProductWriter(plugIn) {
            @Override
            protected void writeProductNodesImpl() {
            }

            @Override
            public void writeBandRasterData(Band band, int x, int y, int w, int h, ProductData data, ProgressMonitor pm) {
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() throws IOException {
                if (getOutput() != null) {
                    Files.writeString(((File) getOutput()).toPath(), "late");
                }
                if (failure[0] != null) {
                    throw failure[0];
                }
            }

            @Override
            public void deleteOutput() {
            }
        });
        return plugIn;
    }

    @Test
    @STTM("SNAP-4409")
    public void testOutputsThatAreWrittenWhenTheWriterIsClosed() throws Exception {
        final RuntimeException[] failure = new RuntimeException[1];
        final ProductWriterPlugIn plugIn = lateWriter(failure);
        ProductIOPlugInManager.getInstance().addWriterPlugIn(plugIn);
        try {
            final File input = createInput("scene");
            final File target = new File(tmp.getRoot(), "out.late");
            final GraphExecuter ex = load(node("Read", "Read", null, "<file>" + input + "</file>") +
                    node("Write", "Write", "Read", "<file>" + target + "</file><formatName>LATE</formatName>"));
            assertTrue(ex.initGraph());
            GraphExecuter.Result result = ex.executeAndDispose(ProgressMonitor.NULL);
            assertEquals(GraphExecuter.ExecutionStatus.COMPLETED, result.status());
            assertEquals(List.of(target), result.products());
            assertTrue(result.incompleteTargets().isEmpty());

            Files.delete(target.toPath());
            failure[0] = new IllegalStateException("disk full");
            assertTrue(ex.initGraph());
            result = ex.executeAndDispose(ProgressMonitor.NULL);
            assertNull(result.status());
            assertSame(failure[0], result.error());
            assertEquals(List.of(target), result.incompleteTargets());
            assertTrue(result.products().isEmpty());

            Files.delete(target.toPath());
            final boolean[] cancelled = new boolean[1];
            final ProgressMonitor pm = new com.bc.ceres.core.NullProgressMonitor() {
                @Override
                public boolean isCanceled() {
                    return cancelled[0];
                }

                @Override
                public void worked(int work) {
                    cancelled[0] = true;
                }
            };
            assertTrue(ex.initGraph());
            result = ex.executeAndDispose(pm);
            assertEquals(GraphExecuter.ExecutionStatus.CANCELLED, result.status());
            assertNull("a cancelled run is no failure", result.error());
            assertEquals(List.of(target), result.incompleteTargets());
        } finally {
            ProductIOPlugInManager.getInstance().removeWriterPlugIn(plugIn);
        }
    }
}
