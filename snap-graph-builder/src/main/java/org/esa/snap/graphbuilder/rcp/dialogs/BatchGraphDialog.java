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
package org.esa.snap.graphbuilder.rcp.dialogs;
import com.bc.ceres.core.ProgressMonitor;
import com.bc.ceres.core.SubProgressMonitor;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.gpf.GPF;
import org.esa.snap.core.gpf.OperatorException;
import org.esa.snap.core.gpf.graph.GraphException;
import org.esa.snap.core.gpf.internal.ProductSetHandler;
import org.esa.snap.core.util.StringUtils;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.core.util.io.FileUtils;
import org.esa.snap.engine_utilities.gpf.CommonReaders;
import org.esa.snap.engine_utilities.gpf.ProcessTimeMonitor;
import org.esa.snap.engine_utilities.util.ResourceUtils;
import org.esa.snap.graphbuilder.gpf.ui.TargetUI;
import org.esa.snap.graphbuilder.rcp.dialogs.support.*;
import org.esa.snap.graphbuilder.rcp.progress.LabelBarProgressMonitor;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.rcp.util.Dialogs;
import org.esa.snap.remote.execution.operator.RemoteExecutionDialog;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.FileChooserFactory;
import org.esa.snap.ui.ModelessDialog;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;

/**
 * Provides the dialog for executing a graph on a list of products
 */
public class BatchGraphDialog extends ModelessDialog implements GraphDialog, LabelBarProgressMonitor.ProgressBarListener {

    protected final static Path defaultGraphPath = ResourceUtils.getGraphFolder("");
    protected final List<GraphExecuter> graphExecutorList = new ArrayList<>(10);
    private final AppContext appContext;
    private final String baseTitle;
    private final List<BatchProcessListener> listenerList = new ArrayList<>(1);
    private final boolean closeOnDone;
    protected ProductSetPanel productSetPanel;
    protected File graphFile;
    protected boolean openProcessedProducts;
    private JTabbedPane tabbedPane;
    private JLabel statusLabel, bottomStatusLabel;
    private JPanel progressPanel;
    private JProgressBar progressBar;
    private LabelBarProgressMonitor progBarMonitor;
    private Map<File, File[]> slaveFileMap;
    private boolean skipExistingTargetFiles;
    private boolean replaceWritersWithUniqueTargetProduct;
    private volatile boolean isProcessing;
    private JCheckBox skipExistingCheckBox;
    // target folder set by code (wizards); the batch I/O panel has no target folder selector
    private File explicitTargetFolder = null;
    // outputs of the last run (processed or skipped because they exist), reported to listeners
    private File[] lastRunTargets = new File[0];
    // the file list the current clones were made for; cloning is skipped while it does not change
    private List<File> clonedFileList = null;

    public BatchGraphDialog(final AppContext theAppContext, final String title, final String helpID,
                            final boolean closeOnDone) {
        super(theAppContext.getApplicationWindow(), title, ID_YES | ID_APPLY_CLOSE_HELP, getRunRemoteIfWindows(), helpID);
        this.appContext = theAppContext;
        this.baseTitle = title;
        this.closeOnDone = closeOnDone;
        openProcessedProducts = true;

        setContent(createUI());

        if (getJDialog().getJMenuBar() == null) {
            final GraphsMenu operatorMenu = new GraphsMenu(getJDialog(), this);
            getJDialog().setJMenuBar(operatorMenu.createDefaultMenu());
        }

        super.getJDialog().setMinimumSize(new Dimension(600, 400));
    }

    private static String[] getRunRemoteIfWindows() {
        if (org.apache.commons.lang3.SystemUtils.IS_OS_WINDOWS || org.apache.commons.lang3.SystemUtils.IS_OS_LINUX) {
            return new String[]{"Run remote"};
        }
        return null;
    }

    private static File getFilePath(Component component, String title) {

        final File graphPath = new File(SnapApp.getDefault().getPreferences().get("batch.last_graph_path", defaultGraphPath.toFile().getAbsolutePath()));
        final JFileChooser chooser = FileChooserFactory.getInstance().createFileChooser(graphPath);
        chooser.setMultiSelectionEnabled(false);
        chooser.setDialogTitle(title);
        if (chooser.showDialog(component, "OK") == JFileChooser.APPROVE_OPTION) {
            final File file = chooser.getSelectedFile();
            SnapApp.getDefault().getPreferences().put("batch.last_graph_path", file.getAbsolutePath());
            return file;
        }
        return null;
    }

    /**
     * For coregistration
     *
     * @param graphEx      the graph executer
     * @param productSetID the product set reader
     * @param masterFile   master file
     * @param slaveFiles   slave file list
     */
    protected static void setSlaveIO(final GraphExecuter graphEx, final String productSetID,
                                     final File masterFile, final File[] slaveFiles) {
        final GraphNode productSetNode = graphEx.getGraphNodeList().findGraphNodeByOperator(productSetID);
        if (productSetNode != null) {
            final StringBuilder str = new StringBuilder(escapeFileListEntry(masterFile));
            for (File slaveFile : slaveFiles) {
                str.append(ProductSetHandler.SEPARATOR);
                str.append(escapeFileListEntry(slaveFile));
            }
            graphEx.setOperatorParam(productSetNode.getID(), "fileList", str.toString());
        }
    }

    private static String escapeFileListEntry(final File file) {
        return file.getAbsolutePath().replace(ProductSetHandler.SEPARATOR, ProductSetHandler.SEPARATOR_ESC);
    }

    @Override
    protected void onOther() {
        final List<File> sourceProductFiles = getSourceProductFiles();
        if (sourceProductFiles.isEmpty()) {
            showErrorDialog("Please add at least one source product.");
        } else if (this.graphFile == null) {
            showErrorDialog("Please add the graph file.");
        } else {
            final Window parentWindow = getJDialog().getOwner();
            close();
            final RemoteExecutionDialog dialog = new RemoteExecutionDialog(appContext, parentWindow) {
                @Override
                protected void onAboutToShow() {
                    super.onAboutToShow();

                    setData(sourceProductFiles, graphFile, productSetPanel.getTargetFormat());
                }
            };
            dialog.show();
        }
    }

    private JPanel createUI() {
        final JPanel mainPanel = new JPanel(new BorderLayout(4, 4));

        tabbedPane = new JTabbedPane();
        tabbedPane.addChangeListener(e -> validateAllNodes());
        mainPanel.add(tabbedPane, BorderLayout.CENTER);

        // status
        statusLabel = new JLabel("");
        statusLabel.setForeground(new Color(255, 0, 0));
        mainPanel.add(statusLabel, BorderLayout.NORTH);

        bottomStatusLabel = new JLabel("");
        getButtonPanel().add(bottomStatusLabel, 0);

        // progress Bar
        progressBar = new JProgressBar();
        progressBar.setName(getClass().getName() + "progressBar");
        progressBar.setStringPainted(true);
        progressPanel = new JPanel();
        progressPanel.setLayout(new BorderLayout(2, 2));
        progressPanel.add(progressBar, BorderLayout.CENTER);
        final JLabel progressMsgLabel = new JLabel();
        progressPanel.add(progressMsgLabel, BorderLayout.NORTH);

        progBarMonitor = new LabelBarProgressMonitor(progressBar, progressMsgLabel);
        progBarMonitor.addListener(this);

        final JButton progressCancelBtn = new JButton("Cancel");
        progressCancelBtn.addActionListener(e -> cancelProcessing());
        progressPanel.add(progressCancelBtn, BorderLayout.EAST);
        progressPanel.setVisible(false);
        mainPanel.add(progressPanel, BorderLayout.SOUTH);

        productSetPanel = new ProductSetPanel(appContext, null, new FileTable(), false, true);
        final JPanel ioPanel = new JPanel(new BorderLayout());
        ioPanel.add(productSetPanel, BorderLayout.CENTER);
        skipExistingCheckBox = new JCheckBox("Skip products whose target files already exist");
        ioPanel.add(skipExistingCheckBox, BorderLayout.SOUTH);
        tabbedPane.add("I/O Parameters", ioPanel);

        getButton(ID_APPLY).setText("Run");
        getButton(ID_YES).setText("Load Graph");

        return mainPanel;
    }

    @Override
    public int show() {
        return super.show();
    }

    @Override
    public void hide() {
        if (progBarMonitor != null) {
            progBarMonitor.setCanceled(true);
        }
        notifyMSG(BatchProcessListener.BatchMSG.CLOSE);
        super.hide();
    }

    @Override
    public void onApply() {
        if (isProcessing) {
            return;
        }

        productSetPanel.onApply();

        skipExistingTargetFiles = skipExistingCheckBox.isSelected();
        // writers are only redirected when the panel defines a target folder; otherwise the Write tab names the
        // target of each product from its source product
        replaceWritersWithUniqueTargetProduct = getTargetFolder() != null;

        try {
            doProcessing();
        } catch (Exception e) {
            statusLabel.setText(e.getMessage());
            bottomStatusLabel.setText("");
        }
    }

    public boolean isProcessing() {
        return isProcessing;
    }

    public void addListener(final BatchProcessListener listener) {
        if (!listenerList.contains(listener)) {
            listenerList.add(listener);
        }
    }

    public void removeListener(final BatchProcessListener listener) {
        listenerList.remove(listener);
    }

    private void notifyMSG(final BatchProcessListener.BatchMSG msg, final String text) {
        for (final BatchProcessListener listener : listenerList) {
            listener.notifyMSG(msg, text);
        }
    }

    private void notifyMSG(final BatchProcessListener.BatchMSG msg) {
        for (final BatchProcessListener listener : listenerList) {
            listener.notifyMSG(msg, productSetPanel.getFileList(),
                               msg == BatchProcessListener.BatchMSG.DONE ? lastRunTargets : getAllBatchProcessedTargetProducts());
        }
    }

    /**
     * OnLoad
     */
    @Override
    protected void onYes() {
        loadGraph();
    }

    public void setInputFiles(final File[] productFileList) {
        productSetPanel.setProductFileList(productFileList);
    }

    /**
     * Sets the directory the products are written to. The Write tab still names each target (from its source
     * product), so names and format stay as the graph defines them.
     */
    public void setTargetFolder(final File path) {
        explicitTargetFolder = path;
        productSetPanel.setTargetFolder(path);
        applyExplicitTargetFolder();
    }

    private void applyExplicitTargetFolder() {
        if (explicitTargetFolder == null || graphExecutorList.isEmpty()) {
            return;
        }
        for (GraphNode n : graphExecutorList.get(0).getGraphNodes()) {
            if (n.getOperatorUI() instanceof TargetUI) {
                ((TargetUI) n.getOperatorUI()).setTargetDirectory(explicitTargetFolder);
            }
        }
    }

    /**
     * @return the target folder chosen in the I/O panel, or null (the batch I/O panel has none: the Write tab
     * defines the targets)
     */
    protected File getTargetFolder() {
        return productSetPanel.getTargetFolder();
    }

    public void loadGraph() {
        if (isProcessing) return;

        final File file = getFilePath(this.getContent(), "Graph File");
        if (file != null) {
            loadGraph(file);
        }
    }

    public void loadGraph(final File file) {
        if (isProcessing) {
            showErrorDialog("A graph cannot be loaded while processing");
            return;
        }
        try {
            graphFile = file;

            initGraphs();
            addGraphTabs("", true);
            applyExplicitTargetFolder();

            setTitle(file.getName());
        } catch (Exception e) {
            SnapApp.getDefault().handleError("Unable to load graph " + file.toString(), e);
        }
    }

    @Override
    public void setTitle(final String title) {
        super.setTitle(baseTitle + " : " + title);
    }

    public boolean canSaveGraphs() {
        return false;
    }

    public void saveGraph() {
    }

    public String getGraphAsString() throws GraphException {
        if (!graphExecutorList.isEmpty()) {
            return graphExecutorList.get(0).getGraphAsString();
        }
        return "";
    }

    @Override
    protected void onClose() {
        cancelProcessing();
        if (!isProcessing) {
            disposeGraphContexts();
        }
        productSetPanel.releaseResources();

        super.onClose();
    }

    /**
     * Cancels a running batch and releases the graph contexts without asking (used by wizards being closed).
     */
    public void cancelAndRelease() {
        cancelProcessing();
        if (!isProcessing) {
            disposeGraphContexts();
        }
        productSetPanel.releaseResources();
    }

    private void disposeGraphContexts() {
        for (GraphExecuter gex : graphExecutorList) {
            try {
                gex.disposeGraphContext();
            } catch (Exception e) {
                SystemUtils.LOG.log(Level.WARNING, "Unable to dispose graph context", e);
            }
        }
    }

    private void initGraphs() {
        try {
            deleteGraphs();
            createGraphs();
        } catch (Exception e) {
            statusLabel.setText(e.getMessage());
            bottomStatusLabel.setText("");
        }
    }

    /**
     * Validates the input and then call the GPF to execute the graph
     */
    private void doProcessing() {
        clonedFileList = null;      // always re-clone for a run
        if (validateAllNodes()) {
            if (!confirmParameterErrors()) {
                return;
            }

            SystemUtils.freeAllMemory();

            progressBar.setValue(0);
            progBarMonitor.reset();

            isProcessing = true;
            setEditingEnabled(false);
            for (final BatchProcessListener listener : listenerList) {
                listener.notifyMSG(BatchProcessListener.BatchMSG.STARTED, "Processing started");
            }
            final SwingWorker<List<File>, String> processThread =
                    new ProcessThread(progBarMonitor, productSetPanel.getFileList());
            processThread.execute();

        } else {
            if (statusLabel.getText() != null && !statusLabel.getText().isEmpty())
                showErrorDialog(statusLabel.getText());
        }
    }

    /**
     * Asks before a run with parameters that an operator UI reports as wrong, e.g. nothing selected where the operator
     * then uses a default. They don't stop the run: the graph is valid for its operators, and some UIs are stricter
     * (e.g. that of BandMaths does not know the variables of a graph).
     */
    private boolean confirmParameterErrors() {
        final String errors = graphExecutorList.get(0).getParameterErrors();
        return errors.isEmpty() || Dialogs.requestDecision(baseTitle, "Please check the parameters:\n\n" + errors +
                "\n\nRun anyway?", false, null) == Dialogs.Answer.YES;
    }

    public void notifyProgressStart() {
        progressPanel.setVisible(true);
    }

    public void notifyProgressDone() {
        progressPanel.setVisible(false);
    }

    private void cancelProcessing() {
        if (progBarMonitor != null)
            progBarMonitor.setCanceled(true);
    }

    private final EditLock operatorTabsLock = new EditLock();

    private void setEditingEnabled(final boolean enabled) {
        productSetPanel.setEditable(enabled);
        skipExistingCheckBox.setEnabled(enabled);
        getButton(ID_APPLY).setEnabled(enabled);
        getButton(ID_YES).setEnabled(enabled);
        if (enabled) {
            operatorTabsLock.unlock();      // restores the UIs' own enabled states
        } else {
            for (int i = 1; i < tabbedPane.getTabCount(); i++) {
                operatorTabsLock.lock(tabbedPane.getComponentAt(i));
            }
        }
        if (getJDialog().getJMenuBar() != null) {
            for (int i = 0; i < getJDialog().getJMenuBar().getMenuCount(); i++) {
                final JMenu menu = getJDialog().getJMenuBar().getMenu(i);
                if (menu != null) {
                    menu.setEnabled(enabled);
                }
            }
        }
    }

    private void deleteGraphs() {
        for (GraphExecuter gex : graphExecutorList) {
            gex.clearGraph();
        }
        graphExecutorList.clear();
    }

    /**
     * Loads a new graph from a file
     *
     * @param executer  the GraphExcecuter
     * @param graphFile the graph file to load
     * @param addUI     add a user interface
     */
    protected void loadGraph(final GraphExecuter executer, final File graphFile, final boolean addUI) {
        try (FileInputStream in = new FileInputStream(graphFile)) {
            executer.loadGraph(in, graphFile, addUI, true);
            ensureWriteNodeTargetReset(executer.getGraphNodes());
        } catch (Exception e) {
            SystemUtils.LOG.log(Level.WARNING, "Unable to load graph " + graphFile, e);
            showErrorDialog(e.getMessage());
        }
    }

    /**
     * The target of every writer is derived per source product, never taken from the graph file.
     */
    static void ensureWriteNodeTargetReset(GraphNode[] graphNodes) {
        for (final GraphNode node : graphNodes) {
            if (node.getOperatorName().equalsIgnoreCase("Write")) {
                Map<String, Object> parameterMap = node.getParameterMap();
                parameterMap.remove("file");
            }
        }
    }

    private boolean validateAllNodes() {
        if (isProcessing) {
            return false;
        }
        if (productSetPanel == null) {
            return false;
        }
        if (graphExecutorList.isEmpty()) {
            return false;
        }

        boolean result;
        statusLabel.setText("");
        try {
            final List<File> files = Arrays.asList(productSetPanel.getFileList());
            if (clonedFileList == null || !clonedFileList.equals(files)) {
                cloneGraphs();
                clonedFileList = new ArrayList<>(files);
            }
            assignParameters();
            // first graph must pass
            result = graphExecutorList.get(0).initGraph();
            if (!result) {
                statusLabel.setText("Graph is incomplete");
            }
        } catch (Exception e) {
            SystemUtils.LOG.log(Level.FINE, "Batch validation failed", e);
            statusLabel.setText(GraphExecuter.messageOf(e));
            bottomStatusLabel.setText("");
            result = false;
        }
        return result;
    }

    private List<File> getSourceProductFiles() {
        final File[] sourceFiles = productSetPanel.getFileList();
        final List<File> sourceProductFiles = new ArrayList<>();
        for (final File sourceFile : sourceFiles) {
            if (StringUtils.isNotNullAndNotEmpty(sourceFile.getPath())) {
                sourceProductFiles.add(sourceFile);
            }
        }
        return sourceProductFiles;
    }

    protected ProductSetPanel getProductSetPanel() {
        return productSetPanel;
    }

    public void setTargetProductNameSuffix(final String suffix) {
        productSetPanel.setTargetProductNameSuffix(suffix);
    }

    private void createGraphs() throws GraphException {
        try {
            final GraphExecuter graphEx = new GraphExecuter();
            loadGraph(graphEx, graphFile, true);
            graphExecutorList.add(graphEx);
            clonedFileList = null;
        } catch (Exception e) {
            throw new GraphException(e.getMessage(), e);
        }
    }

    private void addGraphTabs(final String title, final boolean addUI) {

        if (graphExecutorList.isEmpty()) {
            return;
        }

        tabbedPane.setSelectedIndex(0);
        while (tabbedPane.getTabCount() > 1) {
            tabbedPane.remove(tabbedPane.getTabCount() - 1);
        }

        final GraphExecuter graphEx = graphExecutorList.get(0);
        for (GraphNode n : graphEx.getGraphNodes()) {
            if (n.getOperatorUI() == null)
                continue;
            // readers are set per product; writers keep their UI (directory, format, per-product name) unless the
            // panel defines the target folder
            if (n.getNode().getOperatorName().equals("Read")
                    || (getTargetFolder() != null && n.getNode().getOperatorName().equals("Write"))
                    || n.getNode().getOperatorName().equals("ProductSet-Reader")) {
                n.getOperatorUI().dispose();    // e.g. the Read UI's product selector listener
                n.setOperatorUI(null);
                continue;
            }

            if (addUI) {
                String tabTitle = title;
                if (tabTitle.isEmpty())
                    tabTitle = n.getOperatorName();
                tabbedPane.addTab(tabTitle, null,
                        n.getOperatorUI().CreateOpTab(n.getOperatorName(), n.getParameterMap(), appContext),
                        n.getID() + " Operator");
            }
        }
    }

    public void setSlaveFileMap(Map<File, File[]> fileMap) {
        slaveFileMap = fileMap;
    }

    protected void assignParameters() {
        final File targetFolder = getTargetFolder();
        if (targetFolder != null && !targetFolder.exists()) {
            if (!targetFolder.mkdirs()) {
                final String msg = "Unable to create folders in " + targetFolder;
                SystemUtils.LOG.severe(msg);
                throw new OperatorException(msg);
            }
        }

        final File[] fileList = productSetPanel.getFileList();
        int graphIndex = 0;
        for (File file : fileList) {
            final String name = FileUtils.getFilenameWithoutExtension(file);

            final File targetFile = targetFolder == null ? null : new File(targetFolder, name);
            final String targetFormat = productSetPanel.getTargetFormat();

            setIO(graphExecutorList.get(graphIndex), file, targetFile, targetFormat);
            if (slaveFileMap != null) {
                final File[] slaveFiles = slaveFileMap.get(file);
                if (slaveFiles != null) {
                    setSlaveIO(graphExecutorList.get(graphIndex),
                            "ProductSet-Reader", file, slaveFiles);
                }
            }
            ++graphIndex;
        }
    }

    protected void setIO(final GraphExecuter graphEx,
                         final File readPath, final File writePath, final String format) {
        final GraphNode readNode = graphEx.getGraphNodeList().findGraphNodeByOperator("Read");
        if (readNode != null) {
            graphEx.setOperatorParam(readNode.getID(), "file", readPath.getAbsolutePath());
        }

        // a target computed for this input (target folder, or by a subclass) always replaces the graph's target
        // a target computed for this input (target folder, or by a subclass) replaces the graph's target; it is
        // fixed so that a Write tab (graph 0) does not overwrite it
        if (writePath != null || replaceWritersWithUniqueTargetProduct) {
            final GraphNode[] writeNodes = graphEx.getGraphNodeList().findAllGraphNodeByOperator("Write");
            for (GraphNode writeNode : writeNodes) {
                if (format != null) {
                    graphEx.setFixedOperatorParam(writeNode.getID(), "formatName", format);
                }
                if (writePath != null) {
                    graphEx.setFixedOperatorParam(writeNode.getID(), "file", writePath.getAbsolutePath());
                }
            }
        }
    }


    protected void cloneGraphs() throws Exception {
        final GraphExecuter graphEx = graphExecutorList.get(0);
        for (int graphIndex = 1; graphIndex < graphExecutorList.size(); ++graphIndex) {
            final GraphExecuter cloneGraphEx = graphExecutorList.get(graphIndex);
            cloneGraphEx.clearGraph();
        }
        graphExecutorList.clear();
        graphExecutorList.add(graphEx);

        final File[] fileList = productSetPanel.getFileList();
        for (int graphIndex = 1; graphIndex < fileList.length; ++graphIndex) {

            final GraphExecuter cloneGraphEx = new GraphExecuter();
            loadGraph(cloneGraphEx, graphFile, false);
            graphExecutorList.add(cloneGraphEx);

            // copy UI parameter to clone
            final GraphNode[] cloneGraphNodes = cloneGraphEx.getGraphNodes();
            for (GraphNode cloneNode : cloneGraphNodes) {
                final GraphNode node = graphEx.getGraphNodeList().findGraphNode(cloneNode.getID());
                if (node != null) {
                    cloneNode.setOperatorUI(node.getOperatorUI());
                }
            }
        }
    }

    private File[] getAllBatchProcessedTargetProducts() {
        final List<File> targetFileList = new ArrayList<>();
        for (GraphExecuter graphEx : graphExecutorList) {
            targetFileList.addAll(graphEx.getProductsToOpenInDAT());
        }
        return targetFileList.toArray(new File[0]);
    }

    /////

    public interface BatchProcessListener {

        void notifyMSG(final BatchMSG msg, final File[] inputFileList, final File[] targetFileList);

        void notifyMSG(final BatchMSG msg, final String text);

        enum BatchMSG {DONE, UPDATE, CLOSE, STARTED}
    }

    private class ProcessThread extends SwingWorker<List<File>, String> {

        final List<String> errMsgs = new ArrayList<>();
        private final ProgressMonitor pm;
        private final File[] fileList;
        private final ProcessTimeMonitor timeMonitor = new ProcessTimeMonitor();
        private final List<File> processedTargets = new ArrayList<>();
        private final List<File> availableTargets = new ArrayList<>();
        private final List<File> partialTargets = new ArrayList<>();
        private final List<Product> openedProducts = new ArrayList<>();
        private volatile boolean cancelled = false;
        private volatile long duration = 0;

        ProcessThread(final ProgressMonitor pm, final File[] fileList) {
            this.pm = pm;
            // snapshot taken on the EDT: changes to the table do not affect the run
            this.fileList = fileList;
        }

        private String nameOf(final int graphIndex) {
            return getInputName(graphIndex, fileList);
        }

        @Override
        protected List<File> doInBackground() {

            pm.beginTask("Processing Graph...", graphExecutorList.size());
            try {
                timeMonitor.start();
                final Map<String, String> usedTargets = new HashMap<>();

                int graphIndex = 0;
                for (GraphExecuter graphEx : graphExecutorList) {
                    if (pm.isCanceled()) {
                        cancelled = true;
                        break;
                    }

                    final String nOfm = (graphIndex + 1) + " of " + graphExecutorList.size() + ' ';
                    final String statusText = nOfm + nameOf(graphIndex);

                    try {
                        // runs in this worker; only the operator UI updates (shared by all graphs) go to the EDT
                        if (!graphEx.initGraph()) {
                            throw new GraphException("Graph is incomplete");
                        }

                        final File[] targets = graphEx.getPotentialOutputFiles();
                        String collision = findInputCollision(targets, fileList);
                        if (collision == null) {
                            collision = findCollision(targets, usedTargets, nameOf(graphIndex));
                        }
                        if (collision != null) {
                            errMsgs.add(nameOf(graphIndex) + " -> " + collision);
                            pm.worked(1);
                        } else if (shouldSkip(graphEx)) {
                            pm.worked(1);
                            availableTargets.addAll(graphEx.getProductsToOpenInDAT());
                            publish("Skipping " + statusText);
                            notifyLater(statusText);
                        } else {
                            publish("Processing " + statusText);
                            notifyLater(statusText);

                            final GraphExecuter.ExecutionStatus status =
                                    graphEx.executeGraph(SubProgressMonitor.create(pm, 1));
                            if (status == GraphExecuter.ExecutionStatus.CANCELLED) {
                                cancelled = true;
                                // the output written so far is incomplete; it is reported, not removed
                                partialTargets.addAll(graphEx.getProductsToOpenInDAT());
                            } else {
                                processedTargets.addAll(graphEx.getProductsToOpenInDAT());
                                availableTargets.addAll(graphEx.getProductsToOpenInDAT());
                            }
                        }
                    } catch (Exception | OutOfMemoryError | StackOverflowError | LinkageError e) {
                        SystemUtils.LOG.log(Level.SEVERE, "Batch processing of " + nameOf(graphIndex) + " failed", e);
                        errMsgs.add(nameOf(graphIndex) + " -> " + GraphExecuter.messageOf(e));
                        pm.worked(1);
                    } finally {
                        try {
                            graphEx.disposeGraphContext();
                        } catch (Exception e) {
                            SystemUtils.LOG.log(Level.WARNING, "Unable to dispose graph context", e);
                        }
                        SystemUtils.freeAllMemory();
                    }
                    if (cancelled) {
                        break;
                    }

                    ++graphIndex;

                    // calculate time remaining
                    final long elapsed = timeMonitor.getCurrentDuration();
                    final double timePerGraph = elapsed / (double) graphIndex;
                    final long timeLeft = (long) (timePerGraph * (graphExecutorList.size() - graphIndex));
                    if (timeLeft > 0) {
                        String remainingStr = "Estimated " + ProcessTimeMonitor.formatDuration(timeLeft) + " remaining";
                        if (!errMsgs.isEmpty())
                            remainingStr += " (Errors occurred)";
                        final String text = remainingStr;
                        SwingUtilities.invokeLater(() -> bottomStatusLabel.setText(text));
                    }
                }

                // open the results off the EDT; they are added to the product manager in done()
                if (openProcessedProducts && !cancelled) {
                    publish("Opening resulting products...");
                    for (File file : processedTargets) {
                        if (pm.isCanceled()) {
                            break;
                        }
                        try {
                            final Product product = CommonReaders.readProduct(file);
                            if (product != null) {
                                openedProducts.add(product);
                            }
                        } catch (Exception e) {
                            errMsgs.add(file.getName() + " -> unable to open: " + GraphExecuter.messageOf(e));
                        }
                    }
                }
            } finally {
                duration = timeMonitor.stop();
                pm.done();
            }
            return processedTargets;
        }

        @Override
        protected void process(final List<String> chunks) {
            if (!chunks.isEmpty()) {
                statusLabel.setText(chunks.get(chunks.size() - 1));
            }
        }

        private void notifyLater(final String text) {
            SwingUtilities.invokeLater(() -> notifyMSG(BatchProcessListener.BatchMSG.UPDATE, text));
        }

        @Override
        public void done() {
            isProcessing = false;
            setEditingEnabled(true);
            bottomStatusLabel.setText("");

            try {
                get();
            } catch (Exception e) {
                final Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
                SystemUtils.LOG.log(Level.SEVERE, "Batch processing failed", cause);
                statusLabel.setText("Processing failed: " + GraphExecuter.messageOf(cause));
                showErrorDialog("Processing failed:\n" + GraphExecuter.messageOf(cause));
                lastRunTargets = availableTargets.toArray(new File[0]);
                notifyMSG(BatchProcessListener.BatchMSG.DONE);
                return;
            }
            lastRunTargets = availableTargets.toArray(new File[0]);
            if (!partialTargets.isEmpty()) {
                final StringBuilder msg = new StringBuilder("Processing was cancelled. These outputs are incomplete " +
                        "and should be deleted (\"Skip existing\" would treat them as done):\n");
                for (File f : partialTargets) {
                    msg.append(f.getPath()).append('\n');
                }
                Dialogs.showWarning(msg.toString());
            }

            if (cancelled) {
                statusLabel.setText("Processing cancelled after " + ProcessTimeMonitor.formatDuration(duration) +
                        ". " + processedTargets.size() + " product(s) completed.");
            } else if (errMsgs.isEmpty()) {
                statusLabel.setText("Processing completed in " + ProcessTimeMonitor.formatDuration(duration));
            } else {
                statusLabel.setText("Processing completed with errors in " + ProcessTimeMonitor.formatDuration(duration));
            }

            for (Product product : openedProducts) {
                appContext.getProductManager().addProduct(product);
            }
            if (!errMsgs.isEmpty()) {
                final StringBuilder msg = new StringBuilder("The following errors occurred:\n");
                for (String errStr : errMsgs) {
                    msg.append(errStr);
                    msg.append('\n');
                }
                showErrorDialog(msg.toString());
            }

            notifyMSG(BatchProcessListener.BatchMSG.DONE);
            if (closeOnDone && !cancelled) {
                close();
            }

            if (SnapApp.getDefault().getPreferences().getBoolean(GPF.BEEP_AFTER_PROCESSING_PROPERTY, false)) {
                Toolkit.getDefaultToolkit().beep();
            }
        }

        private boolean shouldSkip(final GraphExecuter graphEx) {
            if (skipExistingTargetFiles) {
                final File[] targetFiles = graphEx.getPotentialOutputFiles();
                if (targetFiles.length == 0) {
                    return false;
                }
                return graphEx.getProductsToOpenInDAT().size() >= targetFiles.length;
            }
            return false;
        }
    }

    /**
     * The name of the input of a graph, for messages. Subclasses whose graphs do not map one-to-one to the file
     * list (e.g. a reference plus secondaries) override it.
     */
    protected String getInputName(final int graphIndex, final File[] fileList) {
        return graphIndex < fileList.length ? fileList[graphIndex].getName() : ("graph " + (graphIndex + 1));
    }

    /**
     * A target must never be one of the inputs (e.g. an input stored in the target folder).
     *
     * @return an error message, or null
     */
    static String findInputCollision(final File[] targets, final File[] inputs) {
        final java.util.Set<String> inputPaths = new java.util.HashSet<>();
        for (File input : inputs) {
            inputPaths.add(input.getAbsolutePath().toLowerCase());
        }
        for (File target : targets) {
            if (inputPaths.contains(target.getAbsolutePath().toLowerCase())) {
                return "target " + target.getPath() + " is an input product";
            }
        }
        return null;
    }

    /**
     * Two inputs must never write to the same target: the second one would silently overwrite the first.
     *
     * @return an error message, or null if all targets are new in this run
     */
    static String findCollision(final File[] targets, final Map<String, String> usedTargets, final String inputName) {
        for (File target : targets) {
            final String previous = usedTargets.get(target.getAbsolutePath().toLowerCase());
            if (previous != null) {
                return "target " + target.getPath() + " is already written by " + previous +
                        " (both inputs have the same product name)";
            }
        }
        for (File target : targets) {
            usedTargets.put(target.getAbsolutePath().toLowerCase(), inputName);
        }
        return null;
    }

}
