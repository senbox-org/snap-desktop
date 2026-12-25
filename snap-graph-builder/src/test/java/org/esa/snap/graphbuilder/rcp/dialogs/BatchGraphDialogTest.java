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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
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

    // round 4: the tabs are blocked without touching the enabled states, which the UIs may change during a run
    @Test
    @STTM("SNAP-4409")
    public void testEditLockKeepsOwnStates() {
        final javax.swing.JTabbedPane pane = new javax.swing.JTabbedPane();
        final javax.swing.JPanel io = new javax.swing.JPanel();
        final javax.swing.JPanel tab = new javax.swing.JPanel();
        final javax.swing.JTextField field = new javax.swing.JTextField();
        tab.add(field);
        pane.addTab("io", io);
        pane.addTab("op", null, tab, "tip");

        final EditLock lock = new EditLock();
        lock.lock(pane, 1);
        lock.lock(pane, 1);     // a second lock does not wrap the tab twice
        assertSame(io, pane.getComponentAt(0));
        assertTrue(pane.getComponentAt(1) instanceof javax.swing.JLayer);
        pane.setSelectedIndex(1);
        assertTrue("readable during the run", tab.isVisible());
        assertSame(pane.getComponentAt(1), tab.getParent());
        field.setEnabled(false);
        lock.unlock();
        assertSame(tab, pane.getComponentAt(1));
        assertEquals("op", pane.getTitleAt(1));
        assertTrue(tab.isVisible());
        assertFalse("disabled by the UI during the run, it stays disabled", field.isEnabled());
        lock.unlock();
    }

    @Test
    public void testFindCollision() {
        final Map<String, String> used = new HashMap<>();
        assertNull(BatchGraphDialog.findCollision(new File[]{new File("out/a.dim")}, used, "in1"));
        assertNull(BatchGraphDialog.findCollision(new File[]{new File("out/b.dim")}, used, "in2"));
        final String msg = BatchGraphDialog.findCollision(new File[]{new File("out/./a.dim")}, used, "in3");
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

    @Test
    @STTM("SNAP-4409")
    public void testProductWithSomeTargetsIsReported() {
        final File a = new File("a.dim"), b = new File("b.dim");
        assertNull(BatchGraphDialog.describeMissingTargets(java.util.List.of(a, b), new File[]{a, b}));
        final String message = BatchGraphDialog.describeMissingTargets(java.util.List.of(a), new File[]{a, b});
        assertTrue(message, message.contains("a.dim exists") && message.contains("Not written: b.dim"));
    }

    @Test
    @STTM("SNAP-4409")
    public void testLongMessagesAreScrolled() {
        final javax.swing.JComponent few = BatchGraphDialog.createMessageArea("one\ntwo");
        final javax.swing.JComponent many = BatchGraphDialog.createMessageArea("error\n".repeat(5000));
        assertTrue(many instanceof javax.swing.JScrollPane);
        assertTrue(many.getPreferredSize().height < 1000);
        assertTrue(few.getPreferredSize().height < many.getPreferredSize().height);
    }

    @Test
    @STTM("SNAP-4409")
    public void testEditLockBlocksEvents() throws Exception {
        org.junit.Assume.assumeFalse("layers get no events", java.awt.GraphicsEnvironment.isHeadless());
        final int[] clicks = new int[1];
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            final javax.swing.JTabbedPane pane = new javax.swing.JTabbedPane();
            final javax.swing.JPanel tab = new javax.swing.JPanel();
            final javax.swing.JButton button = new javax.swing.JButton("b");
            button.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mousePressed(java.awt.event.MouseEvent e) {
                    clicks[0]++;
                }
            });
            tab.add(button);
            pane.addTab("op", tab);
            final javax.swing.JFrame frame = new javax.swing.JFrame();
            try {
                frame.setFocusableWindowState(false);
                frame.setLocation(-5000, -5000);
                frame.add(pane);
                frame.pack();
                frame.setVisible(true);
                final EditLock lock = new EditLock();
                lock.lock(pane, 0);
                press(button);
                assertEquals("locked", 0, clicks[0]);
                lock.unlock();
                press(button);
                assertEquals("unlocked", 1, clicks[0]);
            } finally {
                frame.dispose();
            }
        });
    }

    private static void press(final javax.swing.JButton button) {
        button.dispatchEvent(new java.awt.event.MouseEvent(button, java.awt.event.MouseEvent.MOUSE_PRESSED, 0,
                java.awt.event.InputEvent.BUTTON1_DOWN_MASK, 1, 1, 1, false, java.awt.event.MouseEvent.BUTTON1));
    }
}
