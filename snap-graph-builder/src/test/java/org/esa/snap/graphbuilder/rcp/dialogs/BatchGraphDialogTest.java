/*
 * Copyright (C) 2024 by SkyWatch Space Applications Inc. http://www.skywatch.com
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

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.gpf.graph.Node;
import org.esa.snap.graphbuilder.rcp.dialogs.support.GraphNode;
import org.junit.Test;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BatchGraphDialogTest {

    @Test
    @STTM("SNAP-3626")
    public void testEnsureWriteNodeTargetReset() {
        final GraphNode[] graphNodes = new GraphNode[3];

        graphNodes[0] = new GraphNode(new Node("Read", "theReader"));
        graphNodes[1] = new GraphNode(new Node("Process", "the_processor"));

        // matched by operator, not by node id
        final GraphNode node = new GraphNode(new Node("MyWriter", "Write"));
        node.getParameterMap().put("file", new File("whatever"));
        graphNodes[2] = node;

        BatchGraphDialog.ensureWriteNodeTargetReset(graphNodes);

        Map<String, Object> parameterMap = graphNodes[2].getParameterMap();
        assertFalse(parameterMap.containsKey("file"));
    }

    // round 3: locking a tab and unlocking it keeps the UI's own disabled fields disabled
    @Test
    public void testEditLockRestoresOwnStates() {
        final javax.swing.JPanel tab = new javax.swing.JPanel();
        final javax.swing.JTextField enabledField = new javax.swing.JTextField();
        final javax.swing.JTextField disabledField = new javax.swing.JTextField();
        disabledField.setEnabled(false);
        tab.add(enabledField);
        tab.add(disabledField);
        final EditLock lock = new EditLock();
        lock.lock(tab);
        assertFalse(enabledField.isEnabled());
        assertFalse(disabledField.isEnabled());
        lock.unlock();
        assertTrue(enabledField.isEnabled());
        assertFalse("the UI disabled it, it stays disabled", disabledField.isEnabled());
    }

    // round 3: an output must never be one of the inputs
    @Test
    public void testFindInputCollision() {
        final File input = new File("data/in.dim");
        assertNotNull(BatchGraphDialog.findInputCollision(new File[]{new File("DATA/IN.dim")}, new File[]{input}));
        assertNull(BatchGraphDialog.findInputCollision(new File[]{new File("out/in.dim")}, new File[]{input}));
    }

    @Test
    public void testFindCollision() {
        final Map<String, String> used = new HashMap<>();
        assertNull(BatchGraphDialog.findCollision(new File[]{new File("out/a.dim")}, used, "in1"));
        assertNull(BatchGraphDialog.findCollision(new File[]{new File("out/b.dim")}, used, "in2"));
        final String msg = BatchGraphDialog.findCollision(new File[]{new File("OUT/A.dim")}, used, "in3");
        assertNotNull(msg);
        assertTrue(msg, msg.contains("in1"));
    }

    @Test
    @STTM("SNAP-3626")
    public void testEnsureWriteNodeTargetReset_emptyNodeArray() {
        try {
            BatchGraphDialog.ensureWriteNodeTargetReset(new GraphNode[0]);
        } catch (Exception e) {
            fail("no exception expected");
        }
    }

    @Test
    @STTM("SNAP-3626")
    public void testEnsureWriteNodeTargetReset_noWriteNode() {
        final GraphNode[] graphNodes = new GraphNode[2];

        graphNodes[0] = new GraphNode(new Node("Read", "theReader"));
        graphNodes[1] = new GraphNode(new Node("Process", "the_processor"));

        try {
            BatchGraphDialog.ensureWriteNodeTargetReset(graphNodes);
        } catch (Exception e) {
            fail("no exception expected");
        }
    }
}
