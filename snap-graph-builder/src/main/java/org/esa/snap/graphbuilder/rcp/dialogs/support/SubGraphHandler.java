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
import org.esa.snap.core.gpf.graph.Graph;
import org.esa.snap.core.gpf.graph.GraphException;
import org.esa.snap.core.gpf.graph.GraphIO;
import org.esa.snap.core.gpf.graph.Node;
import org.esa.snap.core.gpf.graph.NodeSource;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Replaces SubGraphOp with operators from the sub-graph.
 * {@link GraphExecuter} does this in the copy of the graph that is processed.
 */
class SubGraphHandler {

    private static final int MAX_DEPTH = 10;

    private final Graph graph;
    private final GraphNodeList graphNodeList;

    SubGraphHandler(final Graph graph, final GraphNodeList graphNodeList) throws GraphException {
        this.graph = graph;
        this.graphNodeList = graphNodeList;

        replaceAllSubGraphs();
    }

    private void replaceAllSubGraphs() throws GraphException {
        // a sub-graph may contain further ones
        for (int depth = 0; replaceSubGraphs(); depth++) {
            if (depth == MAX_DEPTH) {
                throw new GraphException("The sub-graphs are nested too deeply; does one contain itself?");
            }
        }
    }

    private boolean replaceSubGraphs() throws GraphException {
        boolean replaced = false;
        final SubGraphData[] dataList = findSubGraphs("SubGraph");

        for (SubGraphData data : dataList) {
            final GraphNode sourceNode = graphNodeList.findGraphNode(data.nodeID);
            if (sourceNode != null && data.subGraph != null) {
                replaceSubGraph(sourceNode, data.subGraph);
                removeNode(sourceNode);
                replaced = true;
            }
        }
        return replaced;
    }

    private SubGraphData[] findSubGraphs(final String opName) throws GraphException {
        final List<SubGraphData> dataList = new ArrayList<>();
        for (Node n : graph.getNodes()) {
            if (n.getOperatorName().equalsIgnoreCase(opName)) {
                final SubGraphData data = new SubGraphData();
                data.nodeID = n.getId();

                final DomElement config = n.getConfiguration();
                final DomElement[] params = config != null ? config.getChildren() : new DomElement[0];
                for (DomElement p : params) {
                    if ("graphFile".equals(p.getName()) && p.getValue() != null) {
                        try (Reader reader = new InputStreamReader(Files.newInputStream(Paths.get(p.getValue().trim())),
                                StandardCharsets.UTF_8)) {
                            data.subGraph = GraphIO.read(reader);
                        } catch (Exception e) {
                            throw new GraphException("Unable to read sub-graph " + p.getValue() + " of node " +
                                    n.getId() + ": " + e.getMessage(), e);
                        }
                        if (data.subGraph.getNodeCount() == 0) {
                            throw new GraphException("Sub-graph " + p.getValue() + " of node " + n.getId() + " is empty");
                        }
                        break;
                    }
                }
                dataList.add(data);
            }
        }
        return dataList.toArray(new SubGraphData[0]);
    }

    private void replaceSubGraph(final GraphNode subGraphOpNode, final Graph subGraph) throws GraphException {

        final Node[] nodes = subGraph.getNodes();
        final Node entryNode = findEntryNode(nodes);
        final Node exitNode = findExitNode(nodes);
        final GraphNode[] connectedNodes = graphNodeList.findConnectedNodes(subGraphOpNode);

        final NodeSource[] sources = subGraphOpNode.getNode().getSources();
        // a sub-graph without external sources (e.g. it contains its own reader) is inlined once
        final NodeSource[] chains = sources.length > 0 ? sources : new NodeSource[]{null};
        final List<String> exitIds = new ArrayList<>();
        for (NodeSource source : chains) {
            // ids are unique per SubGraph node and source, also when several SubGraph nodes share a source
            final String prefix = subGraphOpNode.getID() + "--" + (source != null ? source.getSourceNodeId() + "--" : "");

            // node ids are case-insensitive, as in Graph
            final Map<String, Node> subGraphNodeMap = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Node subNode : nodes) {
                final Node newNode = new Node(uniqueId(prefix + subNode.getId()), subNode.getOperatorName());
                subGraphNodeMap.put(subNode.getId(), newNode);
            }
            for (Node subNode : nodes) {
                final Node newNode = subGraphNodeMap.get(subNode.getId());
                if (subNode.getConfiguration() != null) {
                    newNode.setConfiguration(GraphNode.copyOf(subNode.getConfiguration()));
                }
                graph.addNode(newNode);
                final GraphNode newGraphNode = new GraphNode(newNode);
                graphNodeList.add(newGraphNode);

                for (NodeSource ns : subNode.getSources()) {
                    final Node src = subGraphNodeMap.get(ns.getSourceNodeId());
                    if (src != null) {
                        newNode.addSource(new NodeSource(ns.getName(), src.getId()));
                    }
                }

                if (subNode == entryNode && source != null) {
                    newNode.addSource(new NodeSource(source.getName(), source.getSourceNodeId()));
                }
                if (subNode == exitNode) {
                    exitIds.add(newNode.getId());
                }
            }
        }
        // the exits take the place (and source name) of the SubGraph node in each consumer
        for (GraphNode node : connectedNodes) {
            node.substituteOperatorSource(subGraphOpNode.getID(), exitIds);
        }
    }

    private String uniqueId(final String id) {
        String unique = id;
        int cnt = 2;
        while (graph.getNode(unique) != null) {
            unique = id + "(" + cnt++ + ")";
        }
        return unique;
    }

    /**
     * The entry is the first node with no source inside the sub-graph.
     */
    private static Node findEntryNode(final Node[] nodes) throws GraphException {
        for (Node n : nodes) {
            if (countInternalSources(n, nodes) == 0) {
                return n;
            }
        }
        throw new GraphException("Sub-graph has no entry node (cycle?)");
    }

    /**
     * The exit is the last node that no other node of the sub-graph uses as source.
     */
    private static Node findExitNode(final Node[] nodes) throws GraphException {
        for (int i = nodes.length - 1; i >= 0; i--) {
            final Node n = nodes[i];
            boolean used = false;
            for (Node other : nodes) {
                for (NodeSource ns : other.getSources()) {
                    if (ns.getSourceNodeId().equalsIgnoreCase(n.getId())) {
                        used = true;
                    }
                }
            }
            if (!used) {
                return n;
            }
        }
        throw new GraphException("Sub-graph has no exit node (cycle?)");
    }

    private static int countInternalSources(final Node n, final Node[] nodes) {
        int cnt = 0;
        for (NodeSource ns : n.getSources()) {
            for (Node other : nodes) {
                if (other.getId().equalsIgnoreCase(ns.getSourceNodeId())) {
                    ++cnt;
                }
            }
        }
        return cnt;
    }

    private void removeNode(final GraphNode node) {
        graphNodeList.remove(node);
        graph.removeNode(node.getID());
    }

    private static class SubGraphData {
        String nodeID = null;
        Graph subGraph = null;
    }
}
