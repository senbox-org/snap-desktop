/*
 * Copyright (C) 2014 by Array Systems Computing Inc. http://www.array.ca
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
import com.thoughtworks.xstream.io.xml.xppdom.XppDom;
import org.esa.snap.core.dataio.ProductIO;
import org.esa.snap.core.gpf.GPF;
import org.esa.snap.core.gpf.OperatorCancelException;
import org.esa.snap.core.gpf.OperatorSpi;
import org.esa.snap.core.gpf.OperatorSpiRegistry;
import org.esa.snap.core.gpf.annotations.OperatorMetadata;
import org.esa.snap.core.gpf.common.WriteOp;
import org.esa.snap.core.gpf.graph.*;
import org.esa.snap.core.gpf.internal.ProductSetHandler;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.core.util.io.FileUtils;
import org.esa.snap.core.util.io.SnapFileFilter;
import org.esa.snap.engine_utilities.gpf.ReaderUtils;
import org.esa.snap.graphbuilder.gpf.ui.OperatorUI;
import org.esa.snap.graphbuilder.gpf.ui.OperatorUIRegistry;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;
import org.esa.snap.rcp.util.Dialogs;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.logging.Level;

public class GraphExecuter extends Observable {

    private final GPF gpf;
    private Graph graph;
    private GraphContext graphContext = null;
    private GraphProcessor processor;
    private String graphDescription = "";
    private File lastLoadedGraphFile = null;
    private final java.util.concurrent.atomic.AtomicBoolean executing = new java.util.concurrent.atomic.AtomicBoolean(false);
    // set by a dialog from pressing Run until processing has ended (also covers the time before executeGraph)
    private volatile boolean locked = false;
    // false when the last initGraph did not initialise the current graph (incomplete): executeGraph refuses
    private boolean contextValid = false;

    private final GraphNodeList graphNodeList = new GraphNodeList();
    // the operator UIs still refer to products of a disposed context
    private boolean staleSourceProducts = false;
    // Write nodes of the sub-graphs, known once the graph was initialised
    private volatile List<Node> insertedNodes = Collections.emptyList();
    // what processing needs of the header of the graph as XML, created when it is copied for the first time
    private String headerXml = null;
    private final static String LAST_GRAPH_PATH = "graphbuilder.last_graph_path";

    public enum events {ADD_EVENT, REMOVE_EVENT, SELECT_EVENT, CONNECT_EVENT, REFRESH_EVENT}

    public GraphExecuter() {

        gpf = GPF.getDefaultInstance();

        graph = new Graph("Graph");
    }

    public GraphNode[] getGraphNodes() {
        return graphNodeList.getGraphNodes();
    }

    public GraphNodeList getGraphNodeList() {
        return graphNodeList;
    }

    /**
     * Outcome of {@link #executeGraph(ProgressMonitor)}.
     */
    public enum ExecutionStatus {COMPLETED, CANCELLED}

    public void clearGraph() {
        checkNotExecuting();
        disposeGraphContext();
        graph = new Graph("Graph");
        lastLoadedGraphFile = null;
        graphDescription = "";
        graphNodeList.clear();
        staleSourceProducts = false;
        insertedNodes = Collections.emptyList();
        headerXml = null;
    }

    /**
     * @return true while {@link #executeGraph(ProgressMonitor)} runs. The graph must not be modified meanwhile.
     */
    public boolean isExecuting() {
        return executing.get() || locked;
    }

    /**
     * Locks the graph against edits from pressing Run until processing has ended.
     */
    public void setLocked(final boolean locked) {
        this.locked = locked;
    }

    private void checkNotExecuting() {
        if (isExecuting()) {
            throw new IllegalStateException("The graph cannot be modified while it is being processed");
        }
    }

    public void setSelectedNode(GraphNode node) {
        if (node == null) return;

        notifyGraphEvent(new GraphEvent(events.SELECT_EVENT, node));
    }

    /**
     * Gets the list of operators
     *
     * @return set of operator names
     */
    public Set<String> GetOperatorList() {
        return gpf.getOperatorSpiRegistry().getAliases();
    }

    boolean isOperatorInternal(String alias) {
        final OperatorSpiRegistry registry = gpf.getOperatorSpiRegistry();
        final OperatorSpi operatorSpi = registry.getOperatorSpi(alias);
        if (operatorSpi == null) {
            return true;
        }
        final OperatorMetadata operatorMetadata = operatorSpi.getOperatorClass().getAnnotation(OperatorMetadata.class);
        return !(operatorMetadata != null && !operatorMetadata.internal());
    }

    String getOperatorCategory(String alias) {
        final OperatorSpiRegistry registry = gpf.getOperatorSpiRegistry();
        final OperatorSpi operatorSpi = registry.getOperatorSpi(alias);
        if (operatorSpi == null) {
            return "";
        }
        final OperatorMetadata operatorMetadata = operatorSpi.getOperatorClass().getAnnotation(OperatorMetadata.class);
        if (operatorMetadata != null)
            return operatorMetadata.category();
        return "";
    }

    public GraphNode addOperator(final String opName) {
        checkNotExecuting();

        String id = opName;
        int cnt = 1;
        // ids are unique case-insensitively, as required by Graph
        while (graphNodeList.findGraphNode(id) != null || graph.getNode(id) != null) {
            ++cnt;
            id = opName + '(' + cnt + ')';
        }
        final GraphNode newGraphNode = createNewGraphNode(graph, opName, id);

        notifyGraphEvent(new GraphEvent(events.ADD_EVENT, newGraphNode));

        return newGraphNode;
    }

    static GraphNode createNewGraphNode(final Graph graph, final GraphNodeList graphNodeList,
                                        final String opName, final String id) {
        final Node newNode = new Node(id, opName);

        final XppDomElement parameters = new XppDomElement("parameters");
        newNode.setConfiguration(parameters);

        graph.addNode(newNode);

        final GraphNode newGraphNode = new GraphNode(newNode);
        graphNodeList.add(newGraphNode);

        newGraphNode.setOperatorUI(OperatorUIRegistry.CreateOperatorUI(newGraphNode.getOperatorName()));

        return newGraphNode;
    }

    private GraphNode createNewGraphNode(final Graph graph, final String opName, final String id) {
        final Node newNode = new Node(id, opName);

        final XppDomElement parameters = new XppDomElement("parameters");
        newNode.setConfiguration(parameters);

        graph.addNode(newNode);

        final GraphNode newGraphNode = new GraphNode(newNode);
        graphNodeList.add(newGraphNode);

        newGraphNode.setOperatorUI(OperatorUIRegistry.CreateOperatorUI(newGraphNode.getOperatorName()));

        moveWriterToLast(graph);

        return newGraphNode;
    }

    /**
     * Keeps writers at the end of the node list (display/tab order). Connections are not touched.
     */
    private void moveWriterToLast(final Graph graph) {
        final String writeOperatorAlias = OperatorSpi.getOperatorAlias(WriteOp.class);
        for (GraphNode writerNode : graphNodeList.findAllGraphNodeByOperator(writeOperatorAlias)) {
            graphNodeList.moveToEnd(writerNode);
            graph.removeNode(writerNode.getID());
            graph.addNode(writerNode.getNode());
        }
    }

    public void removeOperator(final GraphNode node) {
        checkNotExecuting();
        if (node == null) {
            return;
        }

        notifyGraphEvent(new GraphEvent(events.REMOVE_EVENT, node));

        removeNode(node);
    }

    private void removeNode(final GraphNode node) {
        graphNodeList.remove(node);
        graph.removeNode(node.getID());
    }

    void autoConnectGraph() {
        final List<GraphNode> nodeList = Arrays.asList(getGraphNodes());
        Collections.sort(nodeList, new GraphNodePosComparator());
        final GraphNode[] nodes = nodeList.toArray(new GraphNode[nodeList.size()]);

        for (int i = 0; i < nodes.length - 1; ++i) {
            if (!nodes[i].hasSources() && !graphNodeList.wouldCreateCycle(nodes[i], nodes[i + 1])) {
                nodes[i].connectOperatorSource(nodes[i + 1].getID());
            }
        }
        notifyConnection();
    }

    void notifyConnection() {
        if (graphNodeList.getGraphNodes().length > 0) {
            notifyGraphEvent(new GraphEvent(events.CONNECT_EVENT, graphNodeList.getGraphNodes()[0]));
        }
    }

    private void notifyGraphEvent(final GraphEvent event) {
        setChanged();
        notifyObservers(event);
        clearChanged();
    }

    public void setOperatorParam(final String id, final String paramName, final String value) {
        final Node node = getExistingNode(id);
        DomElement xml = node.getConfiguration().getChild(paramName);
        if (xml == null) {
            xml = new XppDomElement(paramName);
            node.getConfiguration().addChild(xml);
        }
        xml.setValue(value);
    }

    /**
     * Sets a parameter that the node's operator UI must not overwrite (e.g. the target computed for each product of
     * a batch).
     */
    public void setFixedOperatorParam(final String id, final String paramName, final String value) {
        setOperatorParam(id, paramName, value);
        final GraphNode n = graphNodeList.findGraphNode(id);
        if (n != null) {
            n.fixParameter(paramName);
        }
    }

    public String getOperatorParam(final String id, final String paramName) {
        final Node node = getExistingNode(id);
        DomElement xml = node.getConfiguration().getChild(paramName);
        return xml == null ? null : xml.getValue();
    }

    private Node getExistingNode(final String id) {
        final Node node = graph.getNode(id);
        if (node == null) {
            throw new IllegalArgumentException("Graph has no node " + id);
        }
        return node;
    }

    private void assignAllParameters(final boolean forProcessing) throws GraphException {

        final XppDom presentationXML = new XppDom("Presentation");

        // save graph description
        final XppDom descXML = new XppDom("Description");
        descXML.setValue(graphDescription);
        presentationXML.addChild(descXML);

        // the operator UIs (Swing) are read on the EDT, also when the graph is initialised by a worker
        UiThread.run(() -> graphNodeList.assignParameters(presentationXML, forProcessing));
        graph.setAppData("Presentation", presentationXML);
    }

    /**
     * Initialises the graph: the operators are created and the source products opened. The previous context is
     * disposed. Product sets and sub-graphs are expanded in a copy; the graph that is shown and saved keeps them.
     *
     * @return false if the graph is not complete (and nothing was initialised)
     * @throws GraphException if the graph is being processed, contains a cycle or cannot be initialised
     */
    public boolean initGraph() throws GraphException {
        if (executing.get()) {
            throw new GraphException("The graph is being processed");
        }
        contextValid = false;       // until this initialisation has succeeded
        insertedNodes = Collections.emptyList();
        final List<String> cycle = graphNodeList.findCycle();
        if (cycle != null) {
            throw new GraphException("The graph contains a cycle: " + String.join(" -> ", cycle));
        }
        if (graphNodeList.isGraphComplete()) {
            // on a copy: the graph is shown, described and saved by the EDT while this runs in a worker
            final GraphNodeList processedNodes = new GraphNodeList();
            final Graph processedGraph = createProcessedGraph(processedNodes);
            try {
                new ProductSetUIHandler(processedGraph, processedNodes);
                new SubGraphHandler(processedGraph, processedNodes);
                insertedNodes = findInsertedNodes(processedGraph);

                recreateGraphContext(processedGraph);
                graphNodeList.registerGraphNodeUpdaters(processedNodes);
                graphContext.init(null);
            } catch (GraphException e) {
                disposeFailedContext(e);
                throw e;
            } catch (Exception | StackOverflowError | LinkageError e) {
                disposeFailedContext(e);
                SystemUtils.LOG.log(Level.WARNING, "Unable to initialise graph", e);
                throw new GraphException(messageOf(e), e);
            }
            contextValid = true;
            staleSourceProducts = false;
            return true;
        }
        // the context of the previous complete graph is kept (the operator UIs still show its products) but can
        // no longer be executed
        return false;
    }

    /**
     * Copies the graph with the parameters it is processed with.
     */
    private Graph createProcessedGraph(final GraphNodeList processedNodes) throws GraphException {
        final Graph[] processedGraph = new Graph[1];
        // in one step: saving the graph on the EDT temporarily assigns other parameters
        UiThread.run(() -> {
            assignAllParameters(true);
            processedGraph[0] = createGraphWithHeader();
            for (GraphNode n : graphNodeList.getGraphNodes()) {
                final Node node = copyOf(n.getNode());
                processedGraph[0].addNode(node);
                processedNodes.add(new GraphNode(node));
            }
        });
        return processedGraph[0];
    }

    private static Node copyOf(final Node n) {
        final Node node = new Node(n.getId(), n.getOperatorName());
        if (n.getConfiguration() != null) {
            node.setConfiguration(GraphNode.copyOf(n.getConfiguration()));
        }
        for (NodeSource ns : n.getSources()) {
            node.addSource(new NodeSource(ns.getName(), ns.getSourceNodeId()));
        }
        return node;
    }

    /**
     * @return an empty graph with the id of this one and what processing needs of its header: the target and the sources
     */
    private Graph createGraphWithHeader() throws GraphException {
        if (graph.getHeader() == null) {
            return new Graph(graph.getId());
        }
        if (headerXml == null) {
            headerXml = createHeaderXml();
        }
        return parse(headerXml);
    }

    // a header can only be created by the parser. GraphIO is not used to write it: it fails for a parameter or source
    // without optional attributes, e.g. a description
    private String createHeaderXml() {
        final XppDomElement header = new XppDomElement("header");
        final HeaderTarget target = graph.getHeader().getTarget();
        if (target != null && target.getNodeId() != null) {
            header.createChild("target").setAttribute("refid", target.getNodeId());
        }
        for (HeaderSource source : graph.getHeader().getSources()) {
            final DomElement element = header.createChild("source");
            element.setAttribute("name", Objects.toString(source.getName(), ""));
            element.setAttribute("description", Objects.toString(source.getDescription(), ""));
            element.setAttribute("optional", Boolean.toString(source.isOptional()));
            element.setValue(Objects.toString(source.getLocation(), ""));
        }
        final XppDomElement graphElement = new XppDomElement("graph");
        graphElement.setAttribute("id", Objects.toString(graph.getId(), ""));
        graphElement.createChild("version").setValue("1.0");
        graphElement.addChild(header);
        return graphElement.toXml();
    }

    private static Graph parse(final String xml) throws GraphException {
        return GraphIO.read(new StringReader(xml));
    }

    private List<Node> findInsertedNodes(final Graph processedGraph) {
        final List<Node> nodes = new ArrayList<>();
        for (Node n : processedGraph.getNodes()) {
            if (graphNodeList.findGraphNode(n.getId()) == null) {
                nodes.add(n);
            }
        }
        return nodes;
    }

    private static boolean isWriter(final Node n) {
        return n.getOperatorName().equalsIgnoreCase(OperatorSpi.getOperatorAlias(WriteOp.class));
    }

    /**
     * @return a description of the input that could not be converted to parameters, empty if there is none
     */
    public String getInvalidInput() {
        final StringBuilder errors = new StringBuilder();
        for (GraphNode node : getGraphNodes()) {
            if (node.getOperatorUI() != null && node.getOperatorUI().getParameters() != null && node.getOperatorUI().hasInvalidInput()) {
                errors.append(errors.length() > 0 ? "\n" : "").append(node.getID()).append(": ").append(node.validateParameterMap().getMsg());
            }
        }
        return errors.toString();
    }

    /**
     * Lets the operator UIs check their parameters, once the graph is initialised (they then know their source products).
     * The readers and writers are left out: the dialogs that use this set their files.
     *
     * @return the errors, one per line; empty if there are none
     */
    public String getParameterErrors() {
        final StringBuilder errors = new StringBuilder();
        for (GraphNode node : getGraphNodes()) {
            final String operator = node.getOperatorName();
            if (operator.equals("Read") || operator.equals("Write") || operator.equals("ProductSet-Reader")) {
                continue;
            }
            UIValidation validation;
            try {
                validation = node.validateParameterMap();
            } catch (RuntimeException e) {
                SystemUtils.LOG.log(Level.WARNING, "Unable to validate the parameters of " + node.getID(), e);
                validation = new UIValidation(UIValidation.State.ERROR, messageOf(e));
            }
            if (validation.getState() == UIValidation.State.ERROR) {
                errors.append(errors.length() > 0 ? "\n" : "").append(node.getID()).append(": ").append(validation.getMsg());
            }
        }
        return errors.toString();
    }

    /**
     * @return the parameters that are gpt variables ("node: parameter = $variable"). They are processed with the
     * values shown by the operator UIs and saved unchanged.
     */
    public List<String> getUnresolvedVariables() {
        final List<String> variables = new ArrayList<>();
        for (GraphNode node : getGraphNodes()) {
            variables.addAll(node.getUnresolvedVariables());
        }
        return variables;
    }

    /**
     * @return true if the products the operator UIs refer to were disposed (after a run); the graph must then be
     * initialised before the UIs are asked to validate their parameters
     */
    public boolean hasStaleSourceProducts() {
        return staleSourceProducts;
    }

    private static final int MAX_CAUSE_DEPTH = 50;     // cause chains can be cyclic

    public static String messageOf(final Throwable e) {
        Throwable t = e;
        for (int depth = 0; depth < MAX_CAUSE_DEPTH; depth++) {
            final String msg = t.getMessage();
            if (msg != null && !msg.isEmpty()) {
                return msg;
            }
            if (t.getCause() == null) {
                break;
            }
            t = t.getCause();
        }
        return t.toString();
    }

    /**
     * Disposes a partially initialised context; the operator UIs must not keep its (now disposed) products.
     */
    private void disposeFailedContext(final Throwable original) {
        contextValid = false;
        try {
            disposeGraphContext();
        } catch (Throwable t) {
            original.addSuppressed(t);
        }
        try {
            // operator UIs are Swing components: on the EDT
            UiThread.run(() -> {
                for (GraphNode n : graphNodeList.getGraphNodes()) {
                    if (n.getOperatorUI() != null) {
                        try {
                            n.setSourceProducts(null);
                        } catch (Throwable e) {
                            SystemUtils.LOG.log(Level.FINE, "Unable to reset the source products of " + n.getID(), e);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            original.addSuppressed(t);
        }
        staleSourceProducts = false;
    }

    private void recreateGraphContext(final Graph processedGraph) throws GraphException {
        disposeGraphContext();

        processor = new GraphProcessor();
        graphContext = new GraphContext(processedGraph, false);
    }

    /**
     * Disposes the current graph context (operators and the products they opened). Safe to call repeatedly.
     */
    public void disposeGraphContext() {
        if (executing.get()) {
            throw new IllegalStateException("The graph context cannot be disposed while it is being processed");
        }
        if (graphContext != null) {
            try {
                graphContext.dispose();
            } finally {
                graphContext = null;
                processor = null;
                contextValid = false;
                staleSourceProducts = true;
            }
        }
    }

    /**
     * Begins graph processing on the context created by the last successful {@link #initGraph()}.
     *
     * @param pm The ProgressMonitor
     * @return CANCELLED if the progress monitor was cancelled (outputs are then incomplete)
     * @throws GraphException if the graph has not been initialised
     */
    public ExecutionStatus executeGraph(ProgressMonitor pm) throws GraphException {
        if (graphContext == null || processor == null || !contextValid) {
            throw new GraphException("The graph has not been initialised");
        }
        if (!executing.compareAndSet(false, true)) {
            throw new GraphException("The graph is already being processed");
        }
        try {
            processor.executeGraph(graphContext, pm);
        } catch (RuntimeException e) {
            // an operator that notices the cancellation itself throws; another error is a failure also after a cancel
            if (!pm.isCanceled() || !isCancellation(e)) {
                throw e;
            }
        } finally {
            executing.set(false);
        }
        return pm.isCanceled() ? ExecutionStatus.CANCELLED : ExecutionStatus.COMPLETED;
    }

    /**
     * @param status            null if the execution failed
     * @param error             the reason if it failed, also while closing the outputs
     * @param incompleteTargets the outputs that were written if the execution failed or was cancelled
     * @param products          the outputs to open if it was completed
     */
    public record Result(ExecutionStatus status, Throwable error, List<File> incompleteTargets, List<File> products) {
    }

    /**
     * Executes the graph and disposes its context. Only then the outputs are looked for: some writers create or complete
     * their files when they are closed.
     */
    public Result executeAndDispose(final ProgressMonitor pm) {
        final Map<File, Long> targetTimes = getTargetTimes();
        ExecutionStatus status = null;
        Throwable error = null;
        try {
            status = executeGraph(pm);
        } catch (Exception | Error e) {
            error = e;
        }
        try {
            disposeGraphContext();
        } catch (Exception | Error e) {
            SystemUtils.LOG.log(Level.WARNING, "Unable to dispose the graph context", e);
            if (status == ExecutionStatus.COMPLETED) {
                status = null;      // the output is not complete
                error = e;
            } else if (error != null && error != e) {
                error.addSuppressed(e);
            }
        }
        if (status == ExecutionStatus.COMPLETED) {
            return new Result(status, null, Collections.emptyList(), getProductsToOpenInDAT());
        }
        return new Result(status, error, getChangedTargets(targetTimes), Collections.emptyList());
    }

    private static boolean isCancellation(final Throwable error) {
        Throwable e = error;
        for (int depth = 0; e != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (e instanceof OperatorCancelException || e instanceof CancellationException) {
                return true;
            }
            e = e.getCause();
        }
        return false;
    }

    /**
     * What a Write node creates. ENVI, PolSARPro and Snaphu write into a folder named like the target, BEAM-DIMAP and others
     * may have a data folder next to it.
     *
     * @param file   the target as given
     * @param header the file or folder that is written
     * @param folder a folder with files of the product, or null
     */
    private record Target(String nodeId, File file, File header, File folder) {

        private boolean exists() {
            if (header.equals(folder)) {
                final String[] files = folder.list();
                return files != null && files.length > 0;
            }
            return header.exists();
        }

        private boolean contains(final File input) {
            final String key = pathKey(input);
            // also a target that is itself a folder, e.g. ZNAP
            return key.equals(pathKey(header)) || key.startsWith(pathKey(header) + File.separator) ||
                    (folder != null && key.startsWith(pathKey(folder) + File.separator));
        }
    }

    private static final Set<String> FOLDER_FORMATS = Set.of("ENVI", "PolSARPro", "Snaphu");
    // ImageIOWriter adds the name of the format as extension; those of its plug-in are the same for all formats
    private static final Set<String> IMAGE_FORMATS = Set.of("JP2", "JPG", "PNG", "BMP", "GIF");

    private static Target getTarget(final Node n) {
        final DomElement config = n.getConfiguration();
        final DomElement fileParam = isWriter(n) && config != null ? config.getChild("file") : null;
        final String path = fileParam != null ? fileParam.getValue() : null;
        if (path == null || path.trim().isEmpty()) {
            return null;
        }
        final File file = new File(path.trim());
        final DomElement formatParam = config.getChild("formatName");
        final String format = formatParam != null && formatParam.getValue() != null && !formatParam.getValue().trim().isEmpty() ?
                formatParam.getValue().trim() : ProductIO.DEFAULT_FORMAT_NAME;
        if (FOLDER_FORMATS.contains(format)) {
            final File folder = new File(file.getAbsoluteFile().getParentFile(), FileUtils.getFilenameWithoutExtension(file));
            return new Target(n.getId(), file, folder, folder);
        }
        if (IMAGE_FORMATS.contains(format)) {
            final String suffix = format.toLowerCase(Locale.ENGLISH);
            return new Target(n.getId(), file, file.getName().toLowerCase(Locale.ENGLISH).endsWith(suffix) ? file :
                    new File(file.getPath() + '.' + suffix), null);
        }
        String ext = null;
        try {
            ext = ReaderUtils.findExtensionForFormat(format);
        } catch (IllegalArgumentException e) {
            SystemUtils.LOG.log(Level.FINE, "Unknown format " + format, e);     // e.g. a variable: reported when processing
        }
        File header = file;
        if (ext != null && !file.getName().endsWith(ext) && !file.isFile()) {
            header = new File(file.getPath() + ext);
        }
        final File folder = ProductIO.DEFAULT_FORMAT_NAME.equals(format) ? new File(FileUtils.exchangeExtension(header.getPath(), ".data")) : null;
        return new Target(n.getId(), file, header, folder);
    }

    /**
     * The targets of the graph and, once it was initialised, of its sub-graphs.
     */
    private List<Target> getTargets() {
        final List<Target> targets = new ArrayList<>();
        final List<Node> nodes = new ArrayList<>(Arrays.asList(graph.getNodes()));
        nodes.addAll(insertedNodes);
        for (Node n : nodes) {
            final Target target = getTarget(n);
            if (target != null) {
                targets.add(target);
            }
        }
        return targets;
    }

    /**
     * @return the files (or folders) that the graph writes
     */
    public File[] getPotentialOutputFiles() {
        return getTargets().stream().map(Target::header).toArray(File[]::new);
    }

    /**
     * @return the existing targets with the time of their last change, to find out later what a run has written
     */
    public Map<File, Long> getTargetTimes() {
        final Map<File, Long> times = new LinkedHashMap<>();
        for (Target target : getTargets()) {
            if (target.exists()) {
                long time = target.header().lastModified();
                final File[] files = target.header().equals(target.folder()) ? target.folder().listFiles() : null;
                for (File file : files != null ? files : new File[0]) {
                    time = Math.max(time, file.lastModified());
                }
                times.put(target.header(), time);
            }
        }
        return times;
    }

    /**
     * Outputs written by an execution that did not finish are incomplete. Files that were not touched yet are still
     * complete.
     *
     * @param before the result of {@link #getTargetTimes()} before the execution
     */
    public List<File> getChangedTargets(final Map<File, Long> before) {
        final List<File> files = new ArrayList<>();
        getTargetTimes().forEach((file, time) -> {
            if (!time.equals(before.get(file))) {
                files.add(file);
            }
        });
        return files;
    }

    /**
     * @return the files (or folders) that exist already and would be overwritten
     */
    public List<File> getExistingTargets() {
        final List<File> files = new ArrayList<>();
        for (Target target : getTargets()) {
            if (target.exists()) {
                files.add(target.header());
            }
        }
        return files;
    }

    /**
     * @return the products read by the graph and, once it was initialised, by its sub-graphs
     */
    public File[] getInputFiles() {
        final List<File> fileList = new ArrayList<>();
        final List<Node> nodes = new ArrayList<>(Arrays.asList(graph.getNodes()));
        nodes.addAll(insertedNodes);
        for (Node n : nodes) {
            final DomElement config = n.getConfiguration();
            if (config == null) {
                continue;
            }
            if (n.getOperatorName().equalsIgnoreCase("Read") && config.getChild("file") != null) {
                addFile(config.getChild("file").getValue(), fileList);
            } else if (n.getOperatorName().equalsIgnoreCase("ProductSet-Reader") && config.getChild("fileList") != null
                    && config.getChild("fileList").getValue() != null) {
                for (String file : config.getChild("fileList").getValue().split(ProductSetHandler.SEPARATOR)) {
                    addFile(file.replace(ProductSetHandler.SEPARATOR_ESC, ProductSetHandler.SEPARATOR), fileList);
                }
            }
        }
        return fileList.toArray(new File[0]);
    }

    private static void addFile(final String path, final List<File> fileList) {
        if (path != null && !path.trim().isEmpty()) {
            fileList.add(new File(path.trim()));
        }
    }

    /**
     * Checks that every target of the initialised graph is written once and is none of the inputs.
     *
     * @param inputs further products that must not be overwritten
     * @return an error message, or null
     */
    public String findTargetConflict(final File... inputs) {
        final List<File> inputFiles = new ArrayList<>(Arrays.asList(getInputFiles()));
        inputFiles.addAll(Arrays.asList(inputs));
        final Map<String, String> writers = new HashMap<>();
        for (Target target : getTargets()) {
            for (File input : inputFiles) {
                if (target.contains(input)) {
                    return "The target " + target.file().getPath() + " of " + target.nodeId() + " is an input product";
                }
            }
            final String other = writers.put(pathKey(target.header()), target.nodeId());
            if (other != null) {
                return other + " and " + target.nodeId() + " write to the same target " + target.file().getPath();
            }
        }
        return null;
    }

    /**
     * @return a key that is equal for paths of the same file; case is ignored where the file system ignores it
     */
    public static String pathKey(final File file) {
        String path;
        try {
            path = file.toPath().toAbsolutePath().normalize().toString();
        } catch (InvalidPathException e) {
            path = file.getPath();      // e.g. a URL
        }
        return IGNORE_PATH_CASE ? path.toLowerCase(Locale.ENGLISH) : path;
    }

    private static final boolean IGNORE_PATH_CASE = org.apache.commons.lang3.SystemUtils.IS_OS_WINDOWS ||
            org.apache.commons.lang3.SystemUtils.IS_OS_MAC;

    public File saveGraph() throws GraphException {

        String filename = "myGraph";
        if (lastLoadedGraphFile != null)
            filename = lastLoadedGraphFile.getAbsolutePath();
        final SnapFileFilter fileFilter = new SnapFileFilter("XML", "xml", "Graph");
        final File filePath = Dialogs.requestFileForSave("Save Graph", false, fileFilter, ".xml", filename,
                null, LAST_GRAPH_PATH);
        if (filePath != null) {
            writeGraph(filePath.getAbsolutePath());
            lastLoadedGraphFile = filePath;     // proposed by the next save
        }
        return filePath;
    }

    /**
     * Writes the graph in UTF-8. The XML is produced completely before the target is touched, and the target is
     * replaced atomically, so a failure never truncates an existing graph file.
     */
    void writeGraph(final String filePath) throws GraphException {
        final String xml = getGraphAsString();
        Path target = new File(filePath).getAbsoluteFile().toPath();
        try {
            if (Files.isSymbolicLink(target)) {
                // write through the link instead of replacing it by a regular file
                target = target.toRealPath();
            }
        } catch (IOException e) {
            throw new GraphException("Unable to write graph to " + filePath + '\n' + messageOf(e), e);
        }
        Path tmp = null;
        try {
            final Path dir = target.getParent();
            if (dir != null) {
                Files.createDirectories(dir);
            }
            // short prefix: the temp name must not exceed the file name length limit
            tmp = Files.createTempFile(dir, ".graph", ".tmp");
            Files.write(tmp, xml.getBytes(StandardCharsets.UTF_8));
            applyPermissions(tmp, target);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                // only then: after any other error a plain move could delete the target and fail as well
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new GraphException("Unable to write graph to " + filePath + '\n' + messageOf(e), e);
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // best effort
                }
            }
        }
    }

    /**
     * Temp files are created owner-only; the saved graph gets the permissions of the file it replaces, or the usual
     * rw-r--r-- for a new file (POSIX file systems only).
     */
    private static void applyPermissions(final Path tmp, final Path target) {
        try {
            if (Files.getFileStore(tmp).supportsFileAttributeView(java.nio.file.attribute.PosixFileAttributeView.class)) {
                final java.util.Set<java.nio.file.attribute.PosixFilePermission> perms = Files.exists(target) ?
                        Files.getPosixFilePermissions(target) :
                        java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--");
                Files.setPosixFilePermissions(tmp, perms);
            }
        } catch (IOException | UnsupportedOperationException e) {
            SystemUtils.LOG.log(Level.FINE, "Unable to set the permissions of " + target, e);
        }
    }

    public String getGraphAsString() throws GraphException {
        final StringWriter stringWriter = new StringWriter();
        // an initialised graph is configured for processing: it must stay so, e.g. for the check of the targets
        final Map<Node, DomElement> configurations = new HashMap<>();
        for (GraphNode n : graphNodeList.getGraphNodes()) {
            configurations.put(n.getNode(), n.getNode().getConfiguration());
        }
        try {
            assignAllParameters(false);
            GraphIO.write(graph, stringWriter);
        } catch (GraphException e) {
            throw e;
        } catch (Exception e) {
            throw new GraphException("Unable to write graph to string" + '\n' + messageOf(e), e);
        } finally {
            configurations.forEach(Node::setConfiguration);
        }
        return stringWriter.toString();
    }

    // the input or target of a run and what follows from it
    private static final Map<String, List<String>> PRODUCT_PARAMETERS = Map.of(
            "Read", List.of("file", "formatName"), "ProductSet-Reader", List.of("fileList"), "Write", List.of("file"));

    /**
     * Describes what the user edits: nodes, connections and parameters. Inputs, targets and node positions are left
     * out: choosing them to run a graph is no change of the graph.
     */
    public String getSignature() throws GraphException {
        // the nodes are not changed: they may be configured for processing
        final Map<GraphNode, DomElement> configurations = new HashMap<>();
        UiThread.run(() -> {
            for (GraphNode n : graphNodeList.getGraphNodes()) {
                configurations.put(n, n.createConfiguration(false));
            }
        });
        final StringBuilder signature = new StringBuilder(String.valueOf(graphDescription));
        for (GraphNode n : graphNodeList.getGraphNodes()) {
            signature.append('\n').append(n.getID()).append('|').append(n.getOperatorName()).append('|');
            for (NodeSource ns : n.getNode().getSources()) {
                signature.append(ns.getName()).append('=').append(ns.getSourceNodeId()).append(',');
            }
            final DomElement config = configurations.get(n);
            if (config != null) {
                final List<String> ignored = PRODUCT_PARAMETERS.getOrDefault(n.getOperatorName(), Collections.emptyList());
                // without advanced options ReadOp ignores the others, which follow the selected product
                final DomElement advanced = "Read".equals(n.getOperatorName()) ? config.getChild("useAdvancedOptions") : null;
                final boolean optionsUsed = advanced == null || !"false".equals(advanced.getValue());
                for (DomElement p : config.getChildren()) {
                    if (!ignored.contains(p.getName()) && (optionsUsed || p == advanced)) {
                        signature.append(p.toXml());
                    }
                }
            }
        }
        return signature.toString();
    }

    /**
     * Copies the nodes, connections and parameters for another product of a batch. The operator UIs and the
     * parameters kept for them are shared, so all products are processed with what the tabs show.
     */
    public GraphExecuter createBatchCopy() throws GraphException {
        final GraphExecuter copy = new GraphExecuter();
        copy.graph = createGraphWithHeader();
        copy.headerXml = headerXml;
        copy.lastLoadedGraphFile = lastLoadedGraphFile;
        copy.graphDescription = graphDescription;
        for (GraphNode n : graphNodeList.getGraphNodes()) {
            final Node node = copyOf(n.getNode());
            copy.graph.addNode(node);
            final GraphNode graphNode = new GraphNode(node);
            graphNode.setOperatorUI(n.getOperatorUI());
            graphNode.shareKeptParameters(n);
            copy.graphNodeList.add(graphNode);
        }
        return copy;
    }

    /**
     * Loads a graph. The graph is parsed and all nodes (and their UIs) are created before anything is replaced, so
     * a failure leaves the current graph untouched. Observers are notified on the calling thread; call it on the
     * EDT when UIs are created (addUI).
     *
     * @param wait ignored, loading is always synchronous (kept for compatibility)
     */
    public void loadGraph(final InputStream fileStream, final File file, final boolean addUI, final boolean wait) throws GraphException {
        if (fileStream == null) {
            throw new GraphException("Unable to load graph " + (file != null ? file.getPath() : "") + ": no input");
        }
        checkNotExecuting();
        final String name = file != null ? file.getPath() : "";
        final Graph graphFromFile;
        try {
            graphFromFile = GPFProcessor.readGraph(new InputStreamReader(fileStream, StandardCharsets.UTF_8), null);
        } catch (Exception | LinkageError e) {
            throw new GraphException("Unable to load graph " + name + '\n' + messageOf(e), e);
        }
        try {
            setGraph(graphFromFile, file, addUI);
        } catch (GraphException e) {
            throw e;
        } catch (Exception | LinkageError e) {
            throw new GraphException("Unable to load graph " + name + '\n' + messageOf(e), e);
        }
        notifyGraphEvent(new GraphEvent(events.REFRESH_EVENT, null));
    }

    private void setGraph(final Graph graphFromFile, final File file, final boolean addUI) throws GraphException {
        if (graphFromFile == null) {
            throw new GraphException("Graph is empty");
        }

        final XppDom presentationXML = graphFromFile.getApplicationData("Presentation");
        String description = "";
        if (presentationXML != null) {
            final XppDom descXML = presentationXML.getChild("Description");
            if (descXML != null && descXML.getValue() != null) {
                description = descXML.getValue();
            }
        }

        // build everything first, then swap: a failure leaves the current graph unchanged
        final List<GraphNode> newNodes = new ArrayList<>();
        final Set<String> ids = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Node n : graphFromFile.getNodes()) {
            if (n.getId() == null || !ids.add(n.getId())) {
                // not checked by the parser; the nodes could not be told apart
                throw new GraphException("The graph has several nodes with the id '" + n.getId() + "'");
            }
            final GraphNode newGraphNode = new GraphNode(n);
            if (presentationXML != null) {
                newGraphNode.setDisplayParameters(presentationXML);
            }
            if (addUI) {
                newGraphNode.setOperatorUI(OperatorUIRegistry.CreateOperatorUI(newGraphNode.getOperatorName()));
            }
            newNodes.add(newGraphNode);
        }

        disposeGraphContext();
        graph = graphFromFile;
        lastLoadedGraphFile = file;
        graphDescription = description;
        staleSourceProducts = false;
        insertedNodes = Collections.emptyList();
        headerXml = null;
        graphNodeList.clear();
        for (GraphNode newGraphNode : newNodes) {
            graphNodeList.add(newGraphNode);
        }
        graphNodeList.layoutUnpositionedNodes();
        for (GraphNode newGraphNode : newNodes) {
            notifyGraphEvent(new GraphEvent(events.ADD_EVENT, newGraphNode));
            try {
                newGraphNode.initKeptParameters();
            } catch (GraphException | RuntimeException | LinkageError e) {
                // reported when the graph is initialised
                SystemUtils.LOG.log(Level.WARNING, "Unable to read the parameters of " + newGraphNode.getID(), e);
            }
        }
    }

    public String getGraphDescription() {
        return graphDescription;
    }

    public void setGraphDescription(final String text) {
        graphDescription = text;
    }

    public List<File> getProductsToOpenInDAT() {
        final List<File> fileList = new ArrayList<>(2);
        final List<Node> nodes = new ArrayList<>(Arrays.asList(graph.getNodes()));
        nodes.addAll(insertedNodes);
        for (Node n : nodes) {
            if (n.getOperatorName().equalsIgnoreCase(OperatorSpi.getOperatorAlias(WriteOp.class))) {
                final DomElement config = n.getConfiguration();
                final DomElement fileParam = config.getChild("file");
                if (fileParam != null) {
                    final String filePath = fileParam.getValue();
                    if (filePath != null && !filePath.isEmpty()) {
                        final File file = new File(filePath);
                        final Target target = getTarget(n);
                        if (target != null && !target.header().equals(target.folder()) && target.exists()) {
                            fileList.add(target.header());      // not a folder with the name of the target
                        } else if (file.exists()) {
                            fileList.add(file);
                        } else {
                            final DomElement formatParam = config.getChild("formatName");
                            final String format = formatParam != null ? formatParam.getValue() : null;
                            final String ext = format != null ? ReaderUtils.findExtensionForFormat(format) : null;
                            if (ext != null) {
                                File newFile = new File(file.getAbsolutePath() + ext);
                                if (newFile.exists()) {
                                    fileList.add(newFile);
                                } else {
                                    final String name = FileUtils.getFilenameWithoutExtension(file);
                                    newFile = new File(file.getAbsoluteFile().getParentFile(), name + ext);
                                    if (newFile.exists())
                                        fileList.add(newFile);
                                }
                            }
                        }
                    }
                }
            }
        }
        return fileList;
    }

    /**
     * Update the nodes in the graph with the given reader file and writer file
     */
    public static void setGraphIO(final GraphExecuter graphEx,
                                  final String readID, final File readPath,
                                  final String writeID, final File writePath,
                                  final String format) {
        final GraphNode readNode = graphEx.getGraphNodeList().findGraphNode(readID);
        if (readNode != null) {
            graphEx.setOperatorParam(readNode.getID(), "file", readPath.getAbsolutePath());
        }

        if (writeID != null) {
            final GraphNode writeNode = graphEx.getGraphNodeList().findGraphNode(writeID);
            if (writeNode != null) {
                graphEx.setOperatorParam(writeNode.getID(), "formatName", format);
                graphEx.setOperatorParam(writeNode.getID(), "file", writePath.getAbsolutePath());
            }
        }
    }

    public static class GraphEvent {

        private final events eventType;
        private final Object data;

        GraphEvent(events type, Object d) {
            eventType = type;
            data = d;
        }

        public Object getData() {
            return data;
        }

        public events getEventType() {
            return eventType;
        }
    }

    static class GraphNodePosComparator implements Comparator<GraphNode> {

        public int compare(GraphNode o1, GraphNode o2) {
            double x1 = o1.getPos().getX();
            double y1 = o1.getPos().getY();
            double x2 = o2.getPos().getX();
            double y2 = o2.getPos().getY();

            double h1 = Math.hypot(x1, y1);
            double h2 = Math.hypot(x2, y2);

            return Double.compare(h2, h1);
        }
    }
}
