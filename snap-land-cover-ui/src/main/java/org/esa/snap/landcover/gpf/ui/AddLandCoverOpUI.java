/*
 * Copyright (C) 2015 by Array Systems Computing Inc. http://www.array.ca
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
package org.esa.snap.landcover.gpf.ui;

import org.esa.snap.core.dataio.ProductIOPlugInManager;
import org.esa.snap.core.dataio.ProductReaderPlugIn;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.dataop.resamp.ResamplingFactory;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.core.util.io.SnapFileFilter;
import org.esa.snap.graphbuilder.gpf.ui.BaseOperatorUI;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;
import org.esa.snap.graphbuilder.rcp.utils.DialogUtils;
import org.esa.snap.landcover.dataio.LandCoverFactory;
import org.esa.snap.landcover.dataio.LandCoverModelDescriptor;
import org.esa.snap.landcover.dataio.LandCoverModelRegistry;
import org.esa.snap.landcover.gpf.AddLandCoverOp;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.SnapFileChooser;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * User interface for AddLandCoverOp
 */
public class AddLandCoverOpUI extends BaseOperatorUI {

    private final DefaultMutableTreeNode landCoverNamesRoot = new DefaultMutableTreeNode("Land Cover Models");
    private final Map<String, DefaultMutableTreeNode> folderMap = new HashMap<>();
    /** the node of each land cover, by name; the root and the folders are not land covers */
    private final Map<String, DefaultMutableTreeNode> landCoverNodes = new HashMap<>();
    final JTree landCoverNamesTree = new JTree(landCoverNamesRoot);

    final JList<File> externalFileList = new JList<>();
    private final JButton externalFileBrowseButton = new JButton("...");

    final JComboBox<String> resamplingMethodCombo = new JComboBox<>(ResamplingFactory.resamplingNames);

    /**
     * the default land cover is shown because none is given, and the user has not changed the selection: it is then not
     * written either. The graph may set the external files with a gpt variable, which is not among the parameters here
     */
    private boolean showsDefault = false;

    private static final String lastLandcoverPathKey = "snap.external.landcoverDir";

    @Override
    public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {

        initializeOperatorUI(operatorName, parameterMap);
        final JComponent panel = createPanel();

        populateNamesTree();

        landCoverNamesTree.addTreeSelectionListener(e -> showsDefault = false);
        initParameters();

        externalFileBrowseButton.addActionListener(e -> {

            final File[] files = getSelectedFiles();
            if(files != null) {
                externalFileList.removeAll();
                externalFileList.setListData(files);
                externalFileList.setSelectionInterval(0, externalFileList.getModel().getSize()-1);
                landCoverNamesTree.clearSelection();
            }
        });
        return new JScrollPane(panel);
    }

    void populateNamesTree() {
        landCoverNamesTree.removeAll();

        String[] names = LandCoverFactory.getNameList();
        // sort the list
        final java.util.List<String> sortedNames = Arrays.asList(names);
        java.util.Collections.sort(sortedNames);
        names = sortedNames.toArray(new String[0]);

        final LandCoverModelRegistry registry = LandCoverModelRegistry.getInstance();
        for(String name : names) {
            DefaultMutableTreeNode node = new DefaultMutableTreeNode(name);
            landCoverNodes.put(name, node);
            final LandCoverModelDescriptor descriptor = registry.getDescriptor(name);
            String grouping = descriptor.getGrouping();
            if(grouping != null) {
                DefaultMutableTreeNode folderNode = folderMap.get(grouping);
                if(folderNode == null) {
                    folderNode = new DefaultMutableTreeNode(grouping);
                    landCoverNamesRoot.add(folderNode);
                    folderMap.put(grouping, folderNode);
                }
                folderNode.add(node);
            } else {
                landCoverNamesRoot.add(node);
            }
        }
        ((DefaultTreeModel) landCoverNamesTree.getModel()).reload();
        landCoverNamesTree.setRootVisible(true);
        landCoverNamesTree.expandRow(0);
    }

    private static File[] getSelectedFiles() {
        final JFileChooser fileChooser = createFileChooserDialog(lastLandcoverPathKey);
        int result = fileChooser.showOpenDialog(SnapApp.getDefault().getMainFrame());
        if (fileChooser.getCurrentDirectory() != null) {
            SnapApp.getDefault().getPreferences().put(lastLandcoverPathKey, fileChooser.getCurrentDirectory().getPath());
        }
        if (result == JFileChooser.APPROVE_OPTION) {
            return fileChooser.getSelectedFiles();
        }
        return null;
    }

    private static JFileChooser createFileChooserDialog(final String preferencesKey) {
        final JFileChooser chooser = new SnapFileChooser();
        chooser.setAcceptAllFileFilterUsed(true);
        chooser.setMultiSelectionEnabled(true);

        final String lastDir = SnapApp.getDefault().getPreferences().get(preferencesKey, SystemUtils.getUserHomeDir().getPath());
        chooser.setCurrentDirectory(new File(lastDir));

        final Iterator<ProductReaderPlugIn> iterator = ProductIOPlugInManager.getInstance().getAllReaderPlugIns();
        java.util.List<SnapFileFilter> sortedFileFilters = SnapFileFilter.getSortedFileFilters(iterator);
        sortedFileFilters.forEach(chooser::addChoosableFileFilter);
        chooser.setFileFilter(chooser.getAcceptAllFileFilter());

        return chooser;
    }

    /** keeps what the user has chosen: the base class shows the parameters again when the source products change */
    @Override
    public void setSourceProducts(final Product[] products) {
        if (paramMap != null) {
            updateParameters();
        }
        super.setSourceProducts(products);
    }

    @Override
    public void initParameters() {

        String[] selectedLandCoverNames = (String[]) paramMap.get("landCoverNames");
        final boolean useDefault = selectedLandCoverNames == null && paramMap.get("externalFiles") == null;
        if (useDefault) {
            // what the operator uses when nothing is set
            selectedLandCoverNames = new String[]{AddLandCoverOp.DEFAULT_LAND_COVER};
        }
        final List<TreePath> paths = new ArrayList<>();
        if (selectedLandCoverNames != null) {
            for (String name : selectedLandCoverNames) {
                if (name != null && !name.trim().isEmpty()) {
                    paths.add(new TreePath(getLandCoverNode(name.trim()).getPath()));
                }
            }
        }
        landCoverNamesTree.setSelectionPaths(paths.toArray(new TreePath[0]));
        showsDefault = useDefault;   // after the selection event
        final Object resamplingMethod = paramMap.get("resamplingMethod");
        // what the operator uses when nothing is set
        resamplingMethodCombo.setSelectedItem(resamplingMethod != null ? resamplingMethod : ResamplingFactory.NEAREST_NEIGHBOUR_NAME);

        File[] files = (File[]) paramMap.get("externalFiles");
        if (files == null) {
            // backward compatibility
            final File file = (File) paramMap.get("externalFile");
            files = file != null ? new File[]{file} : new File[0];
        }
        showExternalFiles(Arrays.asList(files));
    }

    /** selects the files; others already in the list stay there, not selected */
    private void showExternalFiles(final List<File> files) {
        List<File> listed = getListedFiles();
        if (!listed.containsAll(files)) {
            externalFileList.setListData(files.toArray(new File[0]));
            listed = files;
        }
        externalFileList.clearSelection();
        for (int i = 0; i < listed.size(); i++) {
            if (files.contains(listed.get(i))) {
                externalFileList.addSelectionInterval(i, i);
            }
        }
    }

    private List<File> getListedFiles() {
        final List<File> files = new ArrayList<>();
        for (int i = 0; i < externalFileList.getModel().getSize(); i++) {
            files.add(externalFileList.getModel().getElementAt(i));
        }
        return files;
    }

    /**
     * The tree node of a land cover: only the tree's own nodes can be shown as selected. A land cover that is not
     * installed (e.g. from a graph of another version) is added to the tree, so that the user sees it; the operator
     * reports it.
     */
    private DefaultMutableTreeNode getLandCoverNode(final String name) {
        final String properName = LandCoverFactory.getProperName(name);
        final LandCoverModelDescriptor descriptor = LandCoverModelRegistry.getInstance().getDescriptor(properName);
        final String key = descriptor != null ? descriptor.getName() : properName;
        DefaultMutableTreeNode node = landCoverNodes.get(key);
        if (node == null) {
            node = new DefaultMutableTreeNode(key);
            landCoverNodes.put(key, node);
            ((DefaultTreeModel) landCoverNamesTree.getModel()).insertNodeInto(node, landCoverNamesRoot,
                    landCoverNamesRoot.getChildCount());
        }
        return node;
    }

    /** the land covers selected in the tree, without the root and the folders */
    private String[] getSelectedLandCovers() {
        final List<String> names = new ArrayList<>();
        final TreePath[] treePaths = landCoverNamesTree.getSelectionPaths();   // null if nothing is selected
        if (treePaths != null) {
            for (TreePath treePath : treePaths) {
                final String name = treePath.getLastPathComponent().toString();
                if (landCoverNodes.get(name) == treePath.getLastPathComponent()) {
                    names.add(name);
                }
            }
        }
        return names.toArray(new String[0]);
    }

    @Override
    public UIValidation validateParameters() {

        if (getSelectedLandCovers().length == 0 && externalFileList.getSelectedValuesList().isEmpty()) {
            // also because a graph file can't tell "none" from "not set", which means the default land cover
            return new UIValidation(UIValidation.State.ERROR, "Select a land cover model or an external file");
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    @Override
    public void updateParameters() {
        if (showsDefault && externalFileList.getSelectedValuesList().isEmpty()) {
            paramMap.remove("landCoverNames");
        } else {
            paramMap.put("landCoverNames", getSelectedLandCovers());
        }
        paramMap.put("resamplingMethod", resamplingMethodCombo.getSelectedItem());
        if (!externalFileList.getSelectedValuesList().isEmpty()) {
            final File[] files = externalFileList.getSelectedValuesList().toArray(new File[0]);
            paramMap.put("externalFiles", files);
        } else {
            paramMap.remove("externalFiles");
        }
        paramMap.remove("externalFile");   // the old name: now in externalFiles, or deselected
    }

    private JComponent createPanel() {

        final JPanel contentPane = new JPanel(new GridBagLayout());
        final GridBagConstraints gbc = DialogUtils.createGridBagConstraints();

        gbc.gridy++;
        landCoverNamesTree.setVisibleRowCount(10);
        DialogUtils.addComponent(contentPane, gbc, "Land Cover Model:", landCoverNamesTree);
        gbc.gridy++;
        externalFileList.setFixedCellWidth(500);
        DialogUtils.addInnerPanel(contentPane, gbc, new JLabel("External Files"), externalFileList, externalFileBrowseButton);
        gbc.gridy++;
        DialogUtils.addComponent(contentPane, gbc, "Resampling Method:", resamplingMethodCombo);
        gbc.gridy++;
        gbc.gridx = 1;
        contentPane.add(new JLabel("Integer data types will use nearest neighbour"), gbc);

        DialogUtils.fillPanel(contentPane, gbc);

        return contentPane;
    }

}