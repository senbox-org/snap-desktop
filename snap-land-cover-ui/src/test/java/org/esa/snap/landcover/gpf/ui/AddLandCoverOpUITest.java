package org.esa.snap.landcover.gpf.ui;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.gpf.GPF;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;
import org.esa.snap.graphbuilder.rcp.dialogs.support.GraphExecuter;
import org.esa.snap.graphbuilder.rcp.dialogs.support.GraphNode;
import org.esa.snap.landcover.gpf.AddLandCoverOp;
import org.esa.snap.ui.AppContext;
import org.junit.Before;
import org.junit.Test;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class AddLandCoverOpUITest {

    private AddLandCoverOpUI addLandCoverOpUI;
    private AppContext appContext;

    @Before
    public void setUp() {
        addLandCoverOpUI = new AddLandCoverOpUI();
        appContext = mock(AppContext.class);
    }

    @Test
    public void createOpTab_initializesComponentsCorrectly() {
        Map<String, Object> paramMap = new HashMap<>();
        JComponent panel = addLandCoverOpUI.CreateOpTab("AddLandCover", paramMap, appContext);

        assertNotNull(panel);
        assertEquals(1, ((JScrollPane) panel).getViewport().getComponentCount());
    }

    @Test
    public void populateNamesTree_populatesTreeWithLandCoverModels() {
        addLandCoverOpUI.populateNamesTree();

        JTree landCoverNamesTree = addLandCoverOpUI.landCoverNamesTree;
        assertTrue(landCoverNamesTree.getRowCount() > 0);
        assertEquals("Land Cover Models", landCoverNamesTree.getModel().getRoot().toString());
    }

    @Test
    @STTM("SNAP-3838")
    public void initParameters_initializesParametersCorrectly() {
        Map<String, Object> paramMap = new HashMap<>();
        paramMap.put("landCoverNames", new String[]{"Model1", "Model2"});
        paramMap.put("resamplingMethod", "Nearest");
        paramMap.put("externalFiles", new File[]{new File("file1"), new File("file2")});

        addLandCoverOpUI.CreateOpTab("AddLandCover", paramMap, appContext);
        addLandCoverOpUI.initParameters();

        assertEquals(2, addLandCoverOpUI.landCoverNamesTree.getSelectionCount());
        assertEquals(2, addLandCoverOpUI.externalFileList.getModel().getSize());
    }

    @Test
    public void updateParameters_updatesParameterMapCorrectly() {
        Map<String, Object> paramMap = new HashMap<>();
        paramMap.put("landCoverNames", new String[]{"Model1", "Model2"});
        paramMap.put("resamplingMethod", "Nearest");
        addLandCoverOpUI.CreateOpTab("AddLandCover", paramMap, appContext);

        addLandCoverOpUI.updateParameters();

        Map<String, Object> paramMap2 = addLandCoverOpUI.getParameters();
        assertTrue(paramMap2.containsKey("landCoverNames"));
        assertTrue(paramMap2.containsKey("resamplingMethod"));
    }

    @Test
    public void validateParameters_returnsOkValidation() {
        Map<String, Object> paramMap = new HashMap<>();
        paramMap.put("landCoverNames", new String[]{"Model1", "Model2"});
        paramMap.put("resamplingMethod", "Nearest");
        addLandCoverOpUI.CreateOpTab("AddLandCover", paramMap, appContext);

        UIValidation validation = addLandCoverOpUI.validateParameters();

        assertEquals(UIValidation.State.OK, validation.getState());
    }

    @Test
    @STTM("SNAP-4409")
    public void missingResamplingMethodIsTheOperatorDefault() {
        // not empty: the parameters of a new operator get their default values
        final Map<String, Object> paramMap = new HashMap<>();
        paramMap.put("landCoverNames", new String[]{"GLC2000"});
        addLandCoverOpUI.CreateOpTab("AddLandCover", paramMap, appContext);
        addLandCoverOpUI.updateParameters();

        assertEquals("NEAREST_NEIGHBOUR", paramMap.get("resamplingMethod"));
    }

    private static final String GROUPED = "AAFC Canada 2018 Crop";   // in a folder of the tree

    /** what the user sees as selected: the nodes of the tree itself */
    private List<String> visibleSelection() {
        final JTree tree = addLandCoverOpUI.landCoverNamesTree;
        final List<String> names = new ArrayList<>();
        final Enumeration<?> nodes = ((DefaultMutableTreeNode) tree.getModel().getRoot()).preorderEnumeration();
        while (nodes.hasMoreElements()) {
            final DefaultMutableTreeNode node = (DefaultMutableTreeNode) nodes.nextElement();
            if (tree.isPathSelected(new TreePath(node.getPath()))) {
                names.add(node.toString());
            }
        }
        return names;
    }

    private Map<String, Object> open(final Object... keysAndValues) {
        final Map<String, Object> paramMap = new HashMap<>();
        paramMap.put("resamplingMethod", "NEAREST_NEIGHBOUR");
        for (int i = 0; i < keysAndValues.length; i += 2) {
            paramMap.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        addLandCoverOpUI.CreateOpTab("AddLandCover", paramMap, appContext);
        addLandCoverOpUI.setSourceProducts(new Product[]{new Product("p", "t", 2, 2)});
        return paramMap;
    }

    private String[] namesAfterUpdate(final Map<String, Object> paramMap) {
        addLandCoverOpUI.updateParameters();
        return (String[]) paramMap.get("landCoverNames");
    }

    private void select(final String... names) {
        final List<TreePath> paths = new ArrayList<>();
        final Enumeration<?> nodes = ((DefaultMutableTreeNode) addLandCoverOpUI.landCoverNamesTree.getModel().getRoot()).preorderEnumeration();
        while (nodes.hasMoreElements()) {
            final DefaultMutableTreeNode node = (DefaultMutableTreeNode) nodes.nextElement();
            if (Arrays.asList(names).contains(node.toString())) {
                paths.add(new TreePath(node.getPath()));
            }
        }
        addLandCoverOpUI.landCoverNamesTree.setSelectionPaths(paths.toArray(new TreePath[0]));
    }

    @Test
    public void theDefaultLandCoverIsVisiblySelected() {
        final Map<String, Object> paramMap = open();
        assertEquals(Collections.singletonList(AddLandCoverOp.DEFAULT_LAND_COVER), visibleSelection());
        assertNull("not written: the operator uses it anyway", namesAfterUpdate(paramMap));
        assertEquals(UIValidation.State.OK, addLandCoverOpUI.validateParameters().getState());

        // selecting another one replaces it, without a hidden rest
        select("GLC2000");
        assertArrayEquals(new String[]{"GLC2000"}, namesAfterUpdate(paramMap));
    }

    @Test
    public void theDefaultLandCoverIsWrittenWhenTheUserChoosesIt() {
        final Map<String, Object> paramMap = open();
        addLandCoverOpUI.setSourceProducts(products("other"));
        assertEquals(Collections.singletonList(AddLandCoverOp.DEFAULT_LAND_COVER), visibleSelection());
        select("GLC2000");
        select(AddLandCoverOp.DEFAULT_LAND_COVER);
        assertArrayEquals(new String[]{AddLandCoverOp.DEFAULT_LAND_COVER}, namesAfterUpdate(paramMap));
        addLandCoverOpUI.setSourceProducts(products("third"));
        assertArrayEquals(new String[]{AddLandCoverOp.DEFAULT_LAND_COVER}, namesAfterUpdate(paramMap));
    }

    @Test
    public void theDefaultLandCoverIsWrittenWithAnExternalFile() {
        // without it, the operator would add only the file
        final Map<String, Object> paramMap = open();
        addLandCoverOpUI.externalFileList.setListData(new File[]{new File("a.tif")});
        addLandCoverOpUI.externalFileList.setSelectedIndex(0);
        assertArrayEquals(new String[]{AddLandCoverOp.DEFAULT_LAND_COVER}, namesAfterUpdate(paramMap));
    }

    @Test
    public void aTemplateGraphIsSavedWithoutTheDefaultLandCover() throws Exception {
        GPF.getDefaultInstance().getOperatorSpiRegistry().loadOperatorSpis();
        final String xml = "<graph id=\"g\"><version>1.0</version><node id=\"lc\"><operator>AddLandCover</operator>" +
                "<sources/><parameters><externalFiles>$file</externalFiles></parameters></node></graph>";
        final GraphExecuter graphEx = new GraphExecuter();
        graphEx.loadGraph(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), null, false, true);
        final GraphNode node = graphEx.getGraphNodes()[0];
        node.setOperatorUI(addLandCoverOpUI);
        addLandCoverOpUI.CreateOpTab("AddLandCover", node.getParameterMap(), appContext);
        for (int i = 0; i < 2; i++) {
            final String saved = graphEx.getGraphAsString();
            assertTrue(saved, saved.contains("<externalFiles>$file</externalFiles>"));
            assertFalse(saved, saved.contains(AddLandCoverOp.DEFAULT_LAND_COVER));
        }
    }

    @Test
    public void theLandCoversOfAGraphAreVisiblySelected() {
        final Map<String, Object> paramMap = open("landCoverNames", new String[]{GROUPED, "GLC2000"});
        assertEquals(new HashSet<>(Arrays.asList(GROUPED, "GLC2000")), new HashSet<>(visibleSelection()));
        assertEquals(2, namesAfterUpdate(paramMap).length);
    }

    @Test
    public void anUnknownLandCoverOfAGraphIsShownNotLost() {
        final Map<String, Object> paramMap = open("landCoverNames", new String[]{"Old Model"});
        assertEquals(Collections.singletonList("Old Model"), visibleSelection());
        assertArrayEquals(new String[]{"Old Model"}, namesAfterUpdate(paramMap));
    }

    @Test
    public void onlyExternalFiles() {
        final Map<String, Object> paramMap = open("externalFiles", new File[]{new File("file1")});
        assertTrue("no default land cover", visibleSelection().isEmpty());
        assertEquals(0, namesAfterUpdate(paramMap).length);   // used to throw a NullPointerException
        assertEquals(1, ((File[]) paramMap.get("externalFiles")).length);
        assertEquals(UIValidation.State.OK, addLandCoverOpUI.validateParameters().getState());

        addLandCoverOpUI.externalFileList.clearSelection();
        addLandCoverOpUI.updateParameters();
        assertFalse("deselected files are not used", paramMap.containsKey("externalFiles"));
    }

    private static Product[] products(final String name) {
        return new Product[]{new Product(name, "t", 2, 2)};
    }

    @Test
    public void theSelectionSurvivesAChangeOfTheSourceProduct() {
        final Map<String, Object> paramMap = open();
        select("GLC2000", GROUPED);
        addLandCoverOpUI.resamplingMethodCombo.setSelectedItem("BILINEAR_INTERPOLATION");
        addLandCoverOpUI.setSourceProducts(products("other"));
        assertEquals(new HashSet<>(Arrays.asList(GROUPED, "GLC2000")), new HashSet<>(visibleSelection()));
        assertEquals("BILINEAR_INTERPOLATION", addLandCoverOpUI.resamplingMethodCombo.getSelectedItem());

        // no product for a moment (e.g. the source was closed), then another one
        addLandCoverOpUI.setSourceProducts(null);
        addLandCoverOpUI.setSourceProducts(products("third"));
        assertEquals(2, namesAfterUpdate(paramMap).length);

        // nothing selected stays nothing: the default does not come back
        addLandCoverOpUI.landCoverNamesTree.clearSelection();
        addLandCoverOpUI.setSourceProducts(products("fourth"));
        assertTrue(visibleSelection().isEmpty());
    }

    @Test
    public void aSelectionMadeBeforeThereIsASourceProductIsKept() {
        final Map<String, Object> paramMap = new HashMap<>();
        addLandCoverOpUI.CreateOpTab("AddLandCover", paramMap, appContext);
        select("GLC2000");
        addLandCoverOpUI.setSourceProducts(products("p"));
        assertEquals(Collections.singletonList("GLC2000"), visibleSelection());
        assertArrayEquals(new String[]{"GLC2000"}, namesAfterUpdate(paramMap));
    }

    @Test
    public void deselectedExternalFilesDoNotComeBack() {
        final File a = new File("a.tif"), b = new File("b.tif");
        final Map<String, Object> paramMap = open("externalFiles", new File[]{a, b});
        final JList<File> list = addLandCoverOpUI.externalFileList;
        assertEquals(Arrays.asList(a, b), list.getSelectedValuesList());

        list.setSelectedIndex(1);
        addLandCoverOpUI.setSourceProducts(products("other"));
        assertEquals(Collections.singletonList(b), list.getSelectedValuesList());
        assertEquals("still offered", 2, list.getModel().getSize());

        // a parameter file loaded into the open dialog replaces the selection
        paramMap.put("externalFiles", new File[]{a});
        addLandCoverOpUI.initParameters();
        assertEquals(Collections.singletonList(a), list.getSelectedValuesList());

        list.clearSelection();
        addLandCoverOpUI.setSourceProducts(products("third"));
        assertTrue(list.getSelectedValuesList().isEmpty());
        addLandCoverOpUI.updateParameters();
        assertFalse(paramMap.containsKey("externalFiles"));
    }

    @Test
    public void theExternalFileOfAnOldGraphCanBeDeselected() {
        final File a = new File("a.tif");
        final Map<String, Object> paramMap = open("externalFile", a);
        assertEquals(Collections.singletonList(a), addLandCoverOpUI.externalFileList.getSelectedValuesList());
        addLandCoverOpUI.updateParameters();
        assertArrayEquals(new File[]{a}, (File[]) paramMap.get("externalFiles"));
        addLandCoverOpUI.externalFileList.clearSelection();
        addLandCoverOpUI.setSourceProducts(products("other"));
        assertTrue(addLandCoverOpUI.externalFileList.getSelectedValuesList().isEmpty());
    }

    @Test
    public void nothingSelectedIsAnError() {
        final Map<String, Object> paramMap = open();
        addLandCoverOpUI.landCoverNamesTree.clearSelection();
        assertEquals(UIValidation.State.ERROR, addLandCoverOpUI.validateParameters().getState());
        // the root and the folders are not land covers
        select("Land Cover Models", "AAFC Crop Index");
        assertEquals(2, visibleSelection().size());
        assertEquals(UIValidation.State.ERROR, addLandCoverOpUI.validateParameters().getState());
        assertEquals(0, namesAfterUpdate(paramMap).length);
    }
}
