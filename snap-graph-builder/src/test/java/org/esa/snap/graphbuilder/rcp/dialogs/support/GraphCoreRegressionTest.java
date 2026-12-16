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

import com.bc.ceres.binding.dom.DomElement;
import com.bc.ceres.binding.dom.XppDomElement;
import com.bc.ceres.core.ProgressMonitor;
import com.bc.ceres.swing.selection.SelectionChangeListener;
import com.thoughtworks.xstream.io.xml.xppdom.XppDom;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.gpf.common.BandMathsOp;
import org.esa.snap.core.gpf.graph.Graph;
import org.esa.snap.core.gpf.graph.GraphException;
import org.esa.snap.core.gpf.graph.Node;
import org.esa.snap.core.gpf.graph.NodeSource;
import org.esa.snap.graphbuilder.gpf.ui.OperatorUI;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;
import org.esa.snap.ui.AppContext;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.JComponent;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Regression tests for the Graph Builder review fixes (docs/GraphBuilder-Review.md, section 7).
 */
public class GraphCoreRegressionTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /**
     * Operator UI writing fixed elements; optionally failing.
     */
    private static class StubUI implements OperatorUI {
        private final Map<String, String> values = new HashMap<>();
        private boolean fail = false;
        private Boolean convertedOnEdt = null;
        private Boolean sourceProductsResetOnEdt = null;
        private final Map<String, Object> params = new HashMap<>();

        public String getOperatorName() { return "stub"; }
        public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) { return null; }
        public void initParameters() { }
        public UIValidation validateParameters() { return new UIValidation(UIValidation.State.OK, ""); }
        public void updateParameters() { }
        public void setSourceProducts(Product[] products) {
            if (products == null) {
                sourceProductsResetOnEdt = javax.swing.SwingUtilities.isEventDispatchThread();
            }
        }
        public boolean hasSourceProducts() { return false; }
        public void convertToDOM(XppDomElement parentElement) throws GraphException {
            convertedOnEdt = javax.swing.SwingUtilities.isEventDispatchThread();
            if (fail) {
                throw new GraphException("conversion failed");
            }
            for (Map.Entry<String, String> e : values.entrySet()) {
                parentElement.createChild(e.getKey()).setValue(e.getValue());
            }
        }
        public Map<String, Object> getParameters() { return params; }
        public boolean hasError() { return false; }
        public String getErrorMessage() { return null; }
        public void addSelectionChangeListener(SelectionChangeListener listener) { }
    }

    private static Node node(String id, String op, String... params) {
        final Node n = new Node(id, op);
        final XppDomElement config = new XppDomElement("parameters");
        for (int i = 0; i + 1 < params.length; i += 2) {
            config.createChild(params[i]).setValue(params[i + 1]);
        }
        n.setConfiguration(config);
        return n;
    }

    private static List<String> sourceIds(GraphNode n) {
        return n.getSources();
    }

    // GE-7: a failing save never truncates the existing graph file
    @Test
    public void testWriteGraphFailureKeepsExistingFile() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        final GraphNode n = ex.addOperator("BandMaths");
        final StubUI ui = new StubUI();
        ui.fail = true;
        n.setOperatorUI(ui);

        final File file = tmp.newFile("graph.xml");
        Files.write(file.toPath(), "<graph>old</graph>".getBytes(StandardCharsets.UTF_8));
        try {
            ex.writeGraph(file.getAbsolutePath());
            fail("GraphException expected");
        } catch (GraphException expected) {
            // ok
        }
        assertEquals("<graph>old</graph>", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    // GE-7, GE-11: UTF-8 round trip incl. description, description reset on clear
    @Test
    public void testWriteAndLoadRoundTripUtf8() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        final GraphNode a = ex.addOperator("BandMaths");
        a.setPos(new java.awt.Point(40, 60));
        ex.setGraphDescription("Höhenmodell – Ω");
        final File file = new File(tmp.getRoot(), "sub dir/graph é.xml");
        ex.writeGraph(file.getAbsolutePath());

        final GraphExecuter ex2 = new GraphExecuter();
        ex2.loadGraph(Files.newInputStream(file.toPath()), file, false, true);
        assertEquals("Höhenmodell – Ω", ex2.getGraphDescription());
        assertEquals(1, ex2.getGraphNodes().length);
        assertEquals(40, ex2.getGraphNodes()[0].getPos().x);
        assertEquals(60, ex2.getGraphNodes()[0].getPos().y);

        ex2.clearGraph();
        assertEquals("", ex2.getGraphDescription());
    }

    // GE-6: a failed load leaves the current graph unchanged
    @Test
    public void testFailedLoadKeepsGraph() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        ex.addOperator("BandMaths");
        try {
            ex.loadGraph(new ByteArrayInputStream("<graph><node>".getBytes(StandardCharsets.UTF_8)), null, false, true);
            fail("GraphException expected");
        } catch (GraphException expected) {
            assertNotNull(expected.getCause());
        }
        assertEquals(1, ex.getGraphNodes().length);

        try {
            ex.loadGraph(null, null, false, true);
            fail("GraphException expected for a missing input");
        } catch (GraphException expected) {
            // ok
        }
    }

    // GE-2: dispose is safe without a context; executing an uninitialised graph is an error, not an NPE
    @Test
    public void testLifecycleWithoutContext() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        ex.disposeGraphContext();
        ex.disposeGraphContext();
        ex.clearGraph();
        try {
            ex.executeGraph(ProgressMonitor.NULL);
            fail("GraphException expected");
        } catch (GraphException expected) {
            // ok
        }
        assertFalse(ex.isExecuting());
    }

    // GL-1, PN-3: cycles are detected and rejected
    @Test
    public void testCyclesRejected() {
        final GraphExecuter ex = new GraphExecuter();
        final GraphNode a = ex.addOperator("BandMaths");
        final GraphNode b = ex.addOperator("BandMaths");
        final GraphNodeList list = ex.getGraphNodeList();

        b.connectOperatorSource(a.getID());
        assertNull(list.findCycle());
        assertTrue(list.wouldCreateCycle(a, b));
        assertTrue(list.wouldCreateCycle(a, a));
        assertFalse(list.wouldCreateCycle(b, a));

        a.connectOperatorSource(b.getID());
        assertNotNull(list.findCycle());
        assertFalse(list.isGraphComplete());
        try {
            ex.initGraph();
            fail("GraphException expected");
        } catch (GraphException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("cycle"));
        }
    }

    // GN-3: reconnecting keeps the order; source names stay unique
    @Test
    public void testConnectKeepsOrderAndUniqueNames() {
        final GraphNode t = new GraphNode(node("T", "BandMaths"));
        t.connectOperatorSource("A");
        t.connectOperatorSource("B");
        t.connectOperatorSource("A");      // already a source: no reorder
        assertEquals(Arrays.asList("A", "B"), sourceIds(t));

        t.disconnectOperatorSources("A");
        t.connectOperatorSource("C");
        final List<String> names = new ArrayList<>();
        for (NodeSource ns : t.getNode().getSources()) {
            names.add(ns.getName());
        }
        assertEquals(2, names.size());
        assertNotEquals(names.get(0), names.get(1));

        t.connectOperatorSource("T");      // self loop
        assertEquals(2, t.getNode().getSources().length);
    }

    // GE-8: adding an operator keeps edges that use the writer as source
    @Test
    public void testMoveWriterKeepsEdges() {
        final GraphExecuter ex = new GraphExecuter();
        final GraphNode write = ex.addOperator("Write");
        final GraphNode bm = ex.addOperator("BandMaths");
        bm.connectOperatorSource(write.getID());
        ex.addOperator("BandMaths");
        assertEquals(Arrays.asList(write.getID()), sourceIds(bm));
        final GraphNode[] nodes = ex.getGraphNodes();
        assertEquals("Write", nodes[nodes.length - 1].getOperatorName());
    }

    // GE-11: ids unique case-insensitively, as required by Graph
    @Test
    public void testIdsUniqueIgnoringCase() throws Exception {
        final String xml = "<graph id=\"g\"><version>1.0</version>" +
                "<node id=\"write\"><operator>Write</operator><parameters/></node></graph>";
        final GraphExecuter ex = new GraphExecuter();
        ex.loadGraph(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), null, false, true);
        final GraphNode added = ex.addOperator("Write");
        assertNotEquals("write", added.getID().toLowerCase());
    }

    // GN-1: a node of an operator that is not installed keeps its parameters
    @Test
    public void testUnknownOperatorKeepsParameters() throws Exception {
        final GraphNode n = new GraphNode(node("X", "NoSuchOperator", "alpha", "1", "beta", "two"));
        n.setOperatorUI(new StubUI());
        n.updateParameters();
        final DomElement config = n.getNode().getConfiguration();
        assertEquals("1", config.getChild("alpha").getValue());
        assertEquals("two", config.getChild("beta").getValue());
    }

    // GN-2: $variables, refid and parameters unknown to the operator survive an update
    @Test
    public void testTemplateAndUnknownParametersKept() throws Exception {
        final Node raw = node("S", "Subset", "region", "0,0,10,10", "geoRegion", "$aoi", "notAParam", "keep");
        final XppDomElement ref = new XppDomElement("referenceBand");
        ref.setAttribute("refid", "other");
        raw.getConfiguration().addChild(ref);
        final GraphNode n = new GraphNode(raw);
        final StubUI ui = new StubUI();
        ui.values.put("region", "1,1,5,5");
        ui.values.put("geoRegion", "POLYGON((0 0, 1 0, 1 1, 0 0))");
        n.setOperatorUI(ui);

        n.updateParameters();
        final DomElement config = n.getNode().getConfiguration();
        assertEquals("1,1,5,5", config.getChild("region").getValue());
        assertEquals("$aoi", config.getChild("geoRegion").getValue());
        assertEquals("keep", config.getChild("notAParam").getValue());
        assertEquals("other", config.getChild("referenceBand").getAttribute("refid"));
    }

    // GN-5: array parameters are typed; structure arrays are parsed
    @Test
    public void testTypedArrays() {
        final Node raw = node("B", "BandMaths");
        final DomElement targetBands = raw.getConfiguration().createChild("targetBands");
        final DomElement tb = targetBands.createChild("targetBand");
        tb.createChild("name").setValue("b1");
        tb.createChild("expression").setValue("1");
        tb.createChild("type").setValue("int16");
        final DomElement vars = raw.getConfiguration().createChild("variables");
        final DomElement v = vars.createChild("variable");
        v.createChild("name").setValue("k");
        v.createChild("type").setValue("float32");
        v.createChild("value").setValue("2.5");

        final GraphNode n = new GraphNode(raw);
        final Object bands = n.getParameterMap().get("targetBands");
        assertTrue(String.valueOf(bands), bands instanceof BandMathsOp.BandDescriptor[]);
        assertEquals("int16", ((BandMathsOp.BandDescriptor[]) bands)[0].type);
        final Object variables = n.getParameterMap().get("variables");
        assertTrue(String.valueOf(variables), variables instanceof BandMathsOp.Variable[]);
        assertEquals("k", ((BandMathsOp.Variable[]) variables)[0].name);
    }

    // GN-4: malformed presentation and nodes without parameters do not break loading
    @Test
    public void testRobustNodeLoading() {
        final Node raw = new Node("N", "BandMaths");
        final GraphNode n = new GraphNode(raw);     // no <parameters>
        assertNotNull(raw.getConfiguration());

        final XppDom presentation = new XppDom("Presentation");
        final XppDom nodeElem = new XppDom("node");
        nodeElem.setAttribute("id", "N");
        final XppDom pos = new XppDom("displayPosition");
        pos.setAttribute("x", "abc");
        nodeElem.addChild(pos);
        presentation.addChild(nodeElem);
        n.setDisplayParameters(presentation);
        assertEquals(0, n.getPos().x);
        assertEquals(0, n.getPos().y);
    }

    // PS-1: restoring "ProductSet-Reader" must not take the readers of "ProductSet-Reader(2)"
    @Test
    public void testProductSetRestoreDoesNotMixReaders() {
        final Graph graph = new Graph("g");
        final GraphNodeList list = new GraphNodeList();
        final String[][] defs = {
                {"ProductSet-Reader", "ProductSet-Reader", "fileList", "a.dim,b.dim"},
                {"ProductSet-Reader(2)", "ProductSet-Reader", "fileList", "c.dim, d.dim"},
        };
        for (String[] d : defs) {
            final Node n = node(d[0], d[1], d[2], d[3]);
            graph.addNode(n);
            list.add(new GraphNode(n));
        }
        final Node c1 = node("C1", "BandMaths");
        c1.addSource(new NodeSource("sourceProduct", "ProductSet-Reader"));
        final Node c2 = node("C2", "BandMaths");
        c2.addSource(new NodeSource("sourceProduct", "ProductSet-Reader(2)"));
        for (Node n : new Node[]{c1, c2}) {
            graph.addNode(n);
            list.add(new GraphNode(n));
        }

        // as in GraphExecuter.initGraph: expand, then restore with the snapshot
        final GraphSnapshot snapshot = new GraphSnapshot(graph, list);
        new ProductSetUIHandler(graph, list);
        // expanded: each consumer reads its own two products, trimmed names
        assertEquals(2, list.findGraphNode("C1").getSources().size());
        assertEquals(2, list.findGraphNode("C2").getSources().size());
        assertTrue(list.findGraphNode("C1").getSources().get(0).startsWith("inserted--ProductSet-Reader--"));
        assertTrue(list.findGraphNode("C2").getSources().get(0).startsWith("inserted--ProductSet-Reader(2)--"));
        // the first reader keeps the source name of the product set (single-input operators look it up)
        assertEquals("sourceProduct", graph.getNode("C1").getSource(0).getName());
        for (Node n : graph.getNodes()) {
            if (n.getId().startsWith("inserted--ProductSet-Reader(2)")) {
                final String file = n.getConfiguration().getChild("file").getValue();
                assertFalse(file, file.startsWith(" "));
            }
        }

        snapshot.restore();
        assertEquals(Arrays.asList("ProductSet-Reader"), list.findGraphNode("C1").getSources());
        assertEquals(Arrays.asList("ProductSet-Reader(2)"), list.findGraphNode("C2").getSources());
    }

    // round 2: only real gpt variables are templates; operator placeholders like Collocate's stay editable
    @Test
    public void testTemplateDetection() {
        assertTrue(GraphNode.isTemplateElement(elem("file", "$input")));
        assertTrue(GraphNode.isTemplateElement(elem("file", "${input}")));
        assertTrue(GraphNode.isTemplateElement(elem("file", " $sourceProduct.file ")));
        assertFalse(GraphNode.isTemplateElement(elem("p", "${ORIGINAL_NAME}_M")));
        assertFalse(GraphNode.isTemplateElement(elem("p", "${ORIGINAL_NAME}_S${SLAVE_NUMBER_ID}")));
        assertFalse(GraphNode.isTemplateElement(elem("p", "${ORIGINAL_NAME}")));
        assertFalse(GraphNode.isTemplateElement(elem("p", "costs $5")));
    }

    private static DomElement elem(String name, String value) {
        final XppDomElement e = new XppDomElement(name);
        e.setValue(value);
        return e;
    }

    // round 2: a template stored under the field name is not duplicated when the UI writes the alias
    @Test
    public void testTemplateUnderFieldNameNotDuplicated() throws Exception {
        final GraphNode n = new GraphNode(node("S", "Subset", "bandNames", "$bands"));
        final StubUI ui = new StubUI();
        ui.values.put("sourceBands", "b1");       // alias of bandNames
        n.setOperatorUI(ui);
        n.updateParameters();
        final DomElement config = n.getNode().getConfiguration();
        assertNull(config.getChild("sourceBands"));
        assertEquals("$bands", config.getChild("bandNames").getValue());
    }

    // round 2: a value the DomConverter cannot convert is kept, not dropped on save
    @Test
    public void testUnconvertibleParameterKept() throws Exception {
        final Node raw = node("B", "BandMaths");
        final DomElement tbs = raw.getConfiguration().createChild("targetBands");
        final DomElement tb = tbs.createChild("targetBand");
        tb.createChild("name").setValue("b");
        tb.createChild("noDataValue").setValue("not-a-number");
        final GraphNode n = new GraphNode(raw);
        final StubUI ui = new StubUI();
        ui.values.put("targetBands", "");
        n.setOperatorUI(ui);
        n.updateParameters();
        final DomElement kept = n.getNode().getConfiguration().getChild("targetBands");
        assertNotNull(kept);
        assertEquals("not-a-number", kept.getChild("targetBand").getChild("noDataValue").getValue());

        // round 3: an edit in the UI replaces the kept value
        n.updateParameters();
        assertNotNull(n.getNode().getConfiguration().getChild("targetBands").getChild("targetBand"));
        ui.values.put("targetBands", "edited");
        n.updateParameters();
        assertEquals("edited", n.getNode().getConfiguration().getChild("targetBands").getValue());
    }

    // round 3: a template is kept until the user edits the parameter, then the UI value is used
    @Test
    public void testTemplateReplacedByUserEdit() throws Exception {
        final GraphNode n = new GraphNode(node("S", "Subset", "geoRegion", "$aoi"));
        final StubUI ui = new StubUI();
        ui.values.put("geoRegion", "POLYGON((0 0, 1 0, 1 1, 0 0))");
        n.setOperatorUI(ui);
        n.updateParameters();
        n.updateParameters();
        assertEquals("$aoi", n.getNode().getConfiguration().getChild("geoRegion").getValue());
        ui.values.put("geoRegion", "POLYGON((0 0, 2 0, 2 2, 0 0))");
        n.updateParameters();
        assertEquals("POLYGON((0 0, 2 0, 2 2, 0 0))", n.getNode().getConfiguration().getChild("geoRegion").getValue());
        n.updateParameters();
        assertEquals("POLYGON((0 0, 2 0, 2 2, 0 0))", n.getNode().getConfiguration().getChild("geoRegion").getValue());
    }

    // round 3: a parameter fixed by code (batch target) is not overwritten by the UI
    @Test
    public void testFixedParameterNotOverwrittenByUi() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        final GraphNode w = ex.addOperator("Write");
        final StubUI ui = new StubUI();
        ui.values.put("file", "fromUI.dim");
        w.setOperatorUI(ui);
        ex.setFixedOperatorParam(w.getID(), "file", "computed.dim");
        w.updateParameters();
        assertEquals("computed.dim", w.getNode().getConfiguration().getChild("file").getValue());
    }

    // round 3: after a failed initialisation the operator UIs are reset on the EDT
    @Test
    public void testFailedInitResetsUisOnEdt() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        final GraphNode read = ex.addOperator("Read");
        read.setOperatorUI(null);
        ex.setOperatorParam(read.getID(), "file", new File(tmp.getRoot(), "missing.dim").getAbsolutePath());
        final GraphNode bm = ex.addOperator("BandMaths");
        bm.connectOperatorSource(read.getID());
        final StubUI ui = new StubUI();
        bm.setOperatorUI(ui);
        assertFalse(javax.swing.SwingUtilities.isEventDispatchThread());
        try {
            ex.initGraph();
            fail("GraphException expected");
        } catch (GraphException expected) {
            // ok
        }
        assertEquals(Boolean.TRUE, ui.sourceProductsResetOnEdt);
    }

    // round 3: an empty product set stays connected (its own error is reported)
    @Test
    public void testEmptyProductSetKeepsConsumerSource() {
        final Graph graph = new Graph("g");
        final GraphNodeList list = new GraphNodeList();
        final Node ps = node("ProductSet-Reader", "ProductSet-Reader", "fileList", "");
        final Node c = node("C", "BandMaths");
        c.addSource(new NodeSource("sourceProduct", "ProductSet-Reader"));
        for (Node n : new Node[]{ps, c}) {
            graph.addNode(n);
            list.add(new GraphNode(n));
        }
        new ProductSetUIHandler(graph, list);
        assertEquals(Arrays.asList("ProductSet-Reader"), list.findGraphNode("C").getSources());
    }

    // round 2: substitution keeps position and the name of the replaced source
    @Test
    public void testSubstituteKeepsName() {
        final GraphNode t = new GraphNode(node("T", "Collocate"));
        t.connectOperatorSource("A");
        t.connectOperatorSource("PS");
        t.connectOperatorSource("C");
        final String psName = t.getNode().getSource(1).getName();
        t.substituteOperatorSource("PS", Arrays.asList("R1", "R2"));
        assertEquals(Arrays.asList("A", "R1", "R2", "C"), t.getSources());
        assertEquals(psName, t.getNode().getSource(1).getName());
        final java.util.Set<String> names = new java.util.HashSet<>();
        for (NodeSource ns : t.getNode().getSources()) {
            assertTrue(names.add(ns.getName()));
        }
    }

    // round 2: two SubGraph nodes fed by the same source give unique ids; consumers keep their source name
    @Test
    public void testSubGraphsSharingASource() throws Exception {
        final File sub = tmp.newFile("sub.xml");
        Files.write(sub.toPath(), ("<graph id=\"s\"><version>1.0</version>" +
                "<node id=\"Calib\"><operator>BandMaths</operator><parameters/></node></graph>").getBytes(StandardCharsets.UTF_8));

        final Graph graph = new Graph("g");
        final GraphNodeList list = new GraphNodeList();
        final Node read = node("Read", "Read");
        final Node sg1 = node("SG1", "SubGraph", "graphFile", sub.getAbsolutePath());
        sg1.addSource(new NodeSource("sourceProduct", "Read"));
        final Node sg2 = node("SG2", "SubGraph", "graphFile", sub.getAbsolutePath());
        sg2.addSource(new NodeSource("sourceProduct", "Read"));
        final Node c1 = node("C1", "BandMaths");
        c1.addSource(new NodeSource("sourceProduct", "SG1"));
        final Node c2 = node("C2", "BandMaths");
        c2.addSource(new NodeSource("sourceProduct", "SG2"));
        for (Node n : new Node[]{read, sg1, sg2, c1, c2}) {
            graph.addNode(n);
            list.add(new GraphNode(n));
        }

        final GraphSnapshot snapshot = new GraphSnapshot(graph, list);
        new SubGraphHandler(graph, list);
        final String s1 = graph.getNode("C1").getSource(0).getSourceNodeId();
        final String s2 = graph.getNode("C2").getSource(0).getSourceNodeId();
        assertNotEquals(s1, s2);
        assertEquals("sourceProduct", graph.getNode("C1").getSource(0).getName());
        assertEquals("Read", graph.getNode(s1).getSource(0).getSourceNodeId());

        snapshot.restore();
        assertEquals("SG1", graph.getNode("C1").getSource(0).getSourceNodeId());
        assertEquals(5, graph.getNodeCount());
    }

    // round 2: an incomplete graph cannot be executed with a stale context; the lock blocks edits
    @Test
    public void testIncompleteGraphNotExecutableAndLock() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        ex.addOperator("BandMaths");
        assertFalse(ex.initGraph());
        try {
            ex.executeGraph(ProgressMonitor.NULL);
            fail("GraphException expected");
        } catch (GraphException expected) {
            // ok
        }
        ex.setLocked(true);
        assertTrue(ex.isExecuting());
        try {
            ex.addOperator("BandMaths");
            fail("IllegalStateException expected");
        } catch (IllegalStateException expected) {
            // ok
        }
        ex.setLocked(false);
        ex.addOperator("BandMaths");
    }

    // round 2: saving replaces an existing file, keeps its POSIX permissions, works with long names
    @Test
    public void testSaveReplacesAndKeepsPermissions() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        ex.addOperator("BandMaths");
        final StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 230; i++) {
            longName.append('g');
        }
        final File file = new File(tmp.getRoot(), longName + ".xml");
        Files.write(file.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        final boolean posix = Files.getFileStore(file.toPath()).supportsFileAttributeView(
                java.nio.file.attribute.PosixFileAttributeView.class);
        if (posix) {
            Files.setPosixFilePermissions(file.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-rw-r--"));
        }
        ex.writeGraph(file.getAbsolutePath());
        assertTrue(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).contains("BandMaths"));
        if (posix) {
            assertEquals("rw-rw-r--", java.nio.file.attribute.PosixFilePermissions.toString(
                    Files.getPosixFilePermissions(file.toPath())));
        }
        assertEquals(1, tmp.getRoot().listFiles().length);     // no temp file left
    }

    // operator UIs are only touched on the EDT, also when a worker initialises or writes the graph
    @Test
    public void testUiAccessedOnEdtFromWorker() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        final GraphNode n = ex.addOperator("BandMaths");
        final StubUI ui = new StubUI();
        n.setOperatorUI(ui);
        assertFalse(javax.swing.SwingUtilities.isEventDispatchThread());
        ex.getGraphAsString();
        assertEquals(Boolean.TRUE, ui.convertedOnEdt);

        // errors of the UI reach the worker
        ui.fail = true;
        try {
            ex.getGraphAsString();
            fail("GraphException expected");
        } catch (GraphException expected) {
            assertEquals("conversion failed", expected.getMessage());
        }
    }

    // GE-5: the snapshot restores node order and sources exactly
    @Test
    public void testGraphSnapshotRestore() {
        final Graph graph = new Graph("g");
        final GraphNodeList list = new GraphNodeList();
        for (String id : new String[]{"A", "B", "C"}) {
            final Node n = node(id, "BandMaths");
            graph.addNode(n);
            list.add(new GraphNode(n));
        }
        graph.getNode("C").addSource(new NodeSource("sourceProduct", "A"));
        graph.getNode("C").addSource(new NodeSource("sourceProduct.1", "B"));

        final GraphSnapshot snapshot = new GraphSnapshot(graph, list);
        list.findGraphNode("C").replaceOperatorSource("A", "X");
        final Node x = node("X", "BandMaths");
        graph.addNode(x);
        list.add(new GraphNode(x));
        graph.removeNode("B");

        snapshot.restore();
        assertEquals(3, graph.getNodeCount());
        assertEquals("A", graph.getNode(0).getId());
        assertEquals("B", graph.getNode(1).getId());
        assertEquals("C", graph.getNode(2).getId());
        assertEquals(Arrays.asList("A", "B"), list.findGraphNode("C").getSources());
        assertEquals(3, list.getGraphNodes().length);
    }

    // GE-9: outputs to open: no NPE without formatName, directory kept
    @Test
    public void testProductsToOpen() throws Exception {
        final File dir = tmp.newFolder("out");
        final File written = new File(dir, "target.dim");
        assertTrue(written.createNewFile());

        final String xml = "<graph id=\"g\"><version>1.0</version>" +
                "<node id=\"Write\"><operator>Write</operator><parameters>" +
                "<file>" + new File(dir, "target").getAbsolutePath() + "</file><formatName>BEAM-DIMAP</formatName>" +
                "</parameters></node>" +
                "<node id=\"Write(2)\"><operator>Write</operator><parameters>" +
                "<file>" + new File(dir, "missing").getAbsolutePath() + "</file></parameters></node></graph>";
        final GraphExecuter ex = new GraphExecuter();
        ex.loadGraph(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), null, false, true);
        final List<File> files = ex.getProductsToOpenInDAT();
        assertEquals(1, files.size());
        assertEquals(written.getAbsoluteFile(), files.get(0).getAbsoluteFile());
    }

    // GL-2: nodes without UI keep their display position on save
    @Test
    public void testPositionOfNodeWithoutUiSaved() throws Exception {
        final GraphExecuter ex = new GraphExecuter();
        final GraphNode n = ex.addOperator("BandMaths");
        n.setOperatorUI(null);
        n.setPos(new java.awt.Point(123, 45));
        final String xml = ex.getGraphAsString();
        assertTrue(xml, xml.contains("x=\"123.0\""));
    }
}
