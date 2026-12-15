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

import org.esa.snap.core.gpf.graph.Graph;
import org.esa.snap.core.gpf.graph.Node;
import org.esa.snap.core.gpf.graph.NodeSource;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Captures the structure of a graph (node order and every node's sources) so that temporary rewrites done for
 * validation (product sets expanded to readers, sub-graphs inlined) can be undone exactly, also on failure.
 */
class GraphSnapshot {

    private final Graph graph;
    private final GraphNodeList graphNodeList;
    private final Node[] nodes;
    private final GraphNode[] graphNodes;
    private final Map<Node, NodeSource[]> sources = new IdentityHashMap<>();

    GraphSnapshot(final Graph graph, final GraphNodeList graphNodeList) {
        this.graph = graph;
        this.graphNodeList = graphNodeList;
        this.nodes = graph.getNodes();
        this.graphNodes = graphNodeList.getGraphNodes();
        for (Node n : nodes) {
            sources.put(n, n.getSources());
        }
    }

    void restore() {
        for (Node n : graph.getNodes()) {
            graph.removeNode(n.getId());
        }
        for (Node n : nodes) {
            for (NodeSource ns : n.getSources()) {
                n.removeSource(ns);
            }
            for (NodeSource ns : sources.get(n)) {
                n.addSource(ns);
            }
            graph.addNode(n);
        }
        graphNodeList.clear();
        for (GraphNode gn : graphNodes) {
            graphNodeList.add(gn);
        }
    }
}
