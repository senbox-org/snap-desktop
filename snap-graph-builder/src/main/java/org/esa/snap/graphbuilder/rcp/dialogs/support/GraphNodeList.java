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

import com.thoughtworks.xstream.io.xml.xppdom.XppDom;
import org.esa.snap.core.gpf.graph.GraphContext;
import org.esa.snap.core.gpf.graph.GraphException;
import org.esa.snap.core.gpf.graph.GraphNodeUpdater;
import org.esa.snap.core.gpf.graph.NodeContext;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps track of GraphNodes
 */
public class GraphNodeList {

    private final List<GraphNode> nodeList = new ArrayList<>(10);

    GraphNode[] getGraphNodes() {
        return nodeList.toArray(new GraphNode[nodeList.size()]);
    }

    void clear() {
        nodeList.clear();
    }

    public void add(final GraphNode newGraphNode) {
        nodeList.add(newGraphNode);
    }

    public void remove(final GraphNode node) {
        // remove as a source from all nodes
        for (GraphNode n : nodeList) {
            n.disconnectOperatorSources(node.getID());
        }

        nodeList.remove(node);
    }

    /**
     * Moves the node to the end of the list without touching any connection.
     */
    void moveToEnd(final GraphNode node) {
        if (nodeList.remove(node)) {
            nodeList.add(node);
        }
    }

    /**
     * Finds a node by id. Ids are compared case-insensitively, as in {@link org.esa.snap.core.gpf.graph.Graph}.
     */
    public GraphNode findGraphNode(String id) {
        for (GraphNode n : nodeList) {
            if (n.getID().equalsIgnoreCase(id)) {
                return n;
            }
        }
        return null;
    }

    public GraphNode findGraphNodeByOperator(String operatorName) {
        for (GraphNode n : nodeList) {
            if (n.getOperatorName().equals(operatorName)) {
                return n;
            }
        }
        return null;
    }

    public GraphNode[] findAllGraphNodeByOperator(String operatorName) {
        final List<GraphNode> resultList = new ArrayList<>();
        for (GraphNode n : nodeList) {
            if (n.getOperatorName().equals(operatorName)) {
                resultList.add(n);
            }
        }
        return resultList.toArray(new GraphNode[0]);
    }

    boolean isGraphComplete() {
        int nodesWithoutSources = 0;
        for (GraphNode n : nodeList) {
            if (!n.hasSources()) {
                ++nodesWithoutSources;
                if (!IsNodeASource(n))
                    return false;
            }
        }
        return nodesWithoutSources != nodeList.size() && findCycle() == null;
    }

    /**
     * Returns the ids of a cycle in the source graph (first id repeated at the end), or null if the graph is acyclic.
     * Sources referring to nodes that are not in the list are ignored.
     */
    List<String> findCycle() {
        final Map<GraphNode, Integer> state = new HashMap<>();   // 1 = on stack, 2 = done
        for (GraphNode n : nodeList) {
            final Deque<GraphNode> path = new ArrayDeque<>();
            final List<String> cycle = findCycle(n, state, path);
            if (cycle != null) {
                return cycle;
            }
        }
        return null;
    }

    private List<String> findCycle(final GraphNode n, final Map<GraphNode, Integer> state, final Deque<GraphNode> path) {
        final Integer s = state.get(n);
        if (s != null && s == 2) {
            return null;
        }
        if (s != null && s == 1) {
            final List<String> cycle = new ArrayList<>();
            boolean inCycle = false;
            for (Iterator<GraphNode> it = path.descendingIterator(); it.hasNext(); ) {
                final GraphNode p = it.next();
                if (p == n) {
                    inCycle = true;
                }
                if (inCycle) {
                    cycle.add(p.getID());
                }
            }
            cycle.add(n.getID());
            return cycle;
        }
        state.put(n, 1);
        path.push(n);
        for (String srcId : n.getSources()) {
            final GraphNode src = findGraphNode(srcId);
            if (src != null) {
                final List<String> cycle = findCycle(src, state, path);
                if (cycle != null) {
                    return cycle;
                }
            }
        }
        path.pop();
        state.put(n, 2);
        return null;
    }

    /**
     * True if connecting source as a source of target would create a cycle (or a self loop).
     */
    boolean wouldCreateCycle(final GraphNode target, final GraphNode source) {
        if (target == source) {
            return true;
        }
        // a cycle appears if target is already (transitively) a source of source
        final Set<GraphNode> visited = new HashSet<>();
        final Deque<GraphNode> stack = new ArrayDeque<>();
        stack.push(source);
        while (!stack.isEmpty()) {
            final GraphNode n = stack.pop();
            if (n == target) {
                return true;
            }
            if (visited.add(n)) {
                for (String srcId : n.getSources()) {
                    final GraphNode src = findGraphNode(srcId);
                    if (src != null) {
                        stack.push(src);
                    }
                }
            }
        }
        return false;
    }

    void assignParameters(final XppDom presentationXML) throws GraphException {
        for (GraphNode n : nodeList) {
            // nodes without a UI keep their parameters but still need their display position saved
            n.assignParameters(presentationXML);
        }
    }

    /**
     * Called by the graph context before a node's operator is initialised (possibly on a worker thread): the
     * operator UI gets the node's source products and writes its parameters. The UI is a Swing component, so this
     * runs on the EDT; opening products and initialising operators stay on the calling thread.
     */
    void updateGraphNode(GraphNode graphNode, NodeContext context) throws GraphException {
        UiThread.run(() -> {
            if (context.getOperator() != null) {
                graphNode.setSourceProducts(context.getSourceProducts());
            }
            graphNode.updateParameters();
        });
    }

    void registerGraphNodeUpdaters(final GraphContext graphContext) {
        if (graphContext != null) {
            for (GraphNode n : nodeList) {
                n.getNode().attachGraphNodeUpdater(new GraphNodeUpdater() {
                    @Override
                    public void doUpdate(NodeContext nodeContext) throws GraphException {
                        updateGraphNode(n, nodeContext);
                    }
                });
            }
        }
    }

    private boolean IsNodeASource(final GraphNode sourceNode) {
        for (GraphNode n : nodeList) {
            if (n.isNodeSource(sourceNode))
                return true;
        }
        return false;
    }

    GraphNode[] findConnectedNodes(final GraphNode sourceNode) {
        final List<GraphNode> connectedNodes = new ArrayList<>();
        for (GraphNode n : nodeList) {
            if (n.isNodeSource(sourceNode))
                connectedNodes.add(n);
        }
        return connectedNodes.toArray(new GraphNode[connectedNodes.size()]);
    }

    /**
     * Makes every node that uses oldNode as a source use newNodeID instead, at the same source position.
     */
    void switchConnections(final GraphNode oldNode, final String newNodeID) {
        final GraphNode[] connectedNodes = findConnectedNodes(oldNode);
        for (GraphNode node : connectedNodes) {
            node.replaceOperatorSource(oldNode.getID(), newNodeID);
        }
    }
}
