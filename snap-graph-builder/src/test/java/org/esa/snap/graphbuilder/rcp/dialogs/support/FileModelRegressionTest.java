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

import org.esa.snap.graphbuilder.rcp.progress.LabelBarProgressMonitor;
import org.esa.snap.graphbuilder.rcp.utils.ClipboardUtils;
import org.esa.snap.graphbuilder.rcp.utils.FileListSelection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.JMenu;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.event.TableModelEvent;
import java.awt.datatransfer.DataFlavor;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Regression tests for the file table, clipboard, progress and menu fixes of the Graph Builder review.
 */
public class FileModelRegressionTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    // FT-4, FT-5: dedup, blank row restored after removing all, blank never listed
    @Test
    public void testAddRemoveDedup() {
        final FileModel model = new FileModel();
        assertEquals(1, model.getRowCount());            // blank drop-target row
        assertEquals(0, model.getFileList().length);

        model.addFile(new File("a.dim"));
        model.addFile(new File("b.dim"));
        model.addFile(new File("a.dim"));                 // duplicate
        assertEquals(2, model.getRowCount());
        assertEquals(2, model.getFileList().length);

        model.removeFile(0);
        model.removeFile(0);
        assertEquals(1, model.getRowCount());            // blank row back
        assertEquals(0, model.getFileList().length);
        assertNull(model.getFileAt(5));
        assertEquals(0, model.getFilesAt(new int[]{0}).length);

        model.addFile(new File("c.dim"));
        assertEquals(1, model.getRowCount());
        assertEquals(new File("c.dim"), model.getFileAt(0));
    }

    // FT-2, FT-3: row-level events, fired on the EDT
    @Test
    public void testEventsOnEdtAndRowLevel() throws Exception {
        final FileModel model = new FileModel();
        model.addFile(new File("a.dim"));
        final List<TableModelEvent> events = new ArrayList<>();
        final List<Boolean> onEdt = new ArrayList<>();
        model.addTableModelListener(e -> {
            events.add(e);
            onEdt.add(SwingUtilities.isEventDispatchThread());
        });
        model.addFiles(Arrays.asList(new File("b.dim"), new File("c.dim"), new File("a.dim")));
        assertEquals(3, model.getRowCount());
        assertEquals(1, events.size());
        assertEquals(TableModelEvent.INSERT, events.get(0).getType());
        assertEquals(1, events.get(0).getFirstRow());
        assertEquals(2, events.get(0).getLastRow());
        assertTrue(onEdt.get(0));
    }

    // FT-6: move bounds
    @Test
    public void testMoveBounds() {
        final FileModel model = new FileModel();
        model.addFiles(Arrays.asList(new File("a"), new File("b"), new File("c")));
        model.move(-1, 0);
        model.move(3, 0);
        model.move(0, 3);
        assertEquals(Arrays.asList(new File("a"), new File("b"), new File("c")), Arrays.asList(model.getFileList()));
        model.move(2, 0);
        assertEquals(Arrays.asList(new File("c"), new File("a"), new File("b")), Arrays.asList(model.getFileList()));
    }

    // FT-1: reading details of non-products does not fail and marks the row as read
    @Test
    public void testRefreshUnreadable() throws Exception {
        final File f = tmp.newFile("notaproduct.txt");
        final FileModel model = new FileModel();
        model.addFile(f);
        assertEquals(1, model.getUnreadCount());
        model.refresh();
        for (int i = 0; i < 100 && model.getUnreadCount() > 0; i++) {
            Thread.sleep(50);
        }
        assertEquals(0, model.getUnreadCount());
        assertEquals("notaproduct.txt", model.getValueAt(0, 0));
    }

    // FT-8, CL-1, CL-2: text file lists (CRLF, file: URIs, comments) and the string flavor
    @Test
    public void testParseFileList() throws Exception {
        final File withSpace = tmp.newFile("a b.dim");
        final String text = withSpace.toURI() + "\r\n  /data/x.zip  \r\n\r\n# comment\nC:\\data\\y.SAFE\n";
        final List<File> files = ClipboardUtils.parseFileList(text);
        assertEquals(3, files.size());
        assertEquals(withSpace.getAbsoluteFile(), files.get(0).getAbsoluteFile());
        assertEquals(new File("/data/x.zip"), files.get(1));
        assertTrue(ClipboardUtils.parseFileList(null).isEmpty());

        final FileListSelection sel = new FileListSelection(new File[]{withSpace});
        final String s = (String) sel.getTransferData(DataFlavor.stringFlavor);
        assertNotNull(s);
        assertTrue(s.contains(withSpace.getAbsolutePath()));
        assertNull(new FileListSelection(new File[0]).getSelectedValue());
    }

    // PM-1: a cancel request survives the nested beginTask of the graph processor; reset clears it
    @Test
    public void testProgressMonitorCancel() {
        final LabelBarProgressMonitor pm = new LabelBarProgressMonitor(new JProgressBar());
        pm.beginTask("outer", 10);
        pm.setCanceled(true);
        pm.beginTask("inner", 5);
        assertTrue(pm.isCanceled());
        pm.reset();
        assertFalse(pm.isCanceled());
        pm.beginTask("zero", 0);
        pm.worked(1);       // no division by zero
    }

    // GM-1: graph files with an upper case extension
    @Test
    public void testGraphsMenu() throws Exception {
        assertEquals("MyGraph", GraphsMenu.getGraphName("MyGraph.XML"));
        assertEquals("my.xml.graph", GraphsMenu.getGraphName("my.xml.graph.xml"));

        final File dir = tmp.newFolder("graphs");
        assertTrue(new File(dir, "B.XML").createNewFile());
        assertTrue(new File(dir, "a.xml").createNewFile());
        assertTrue(new File(dir, "readme.txt").createNewFile());
        assertTrue(new File(dir, "internal").mkdir());
        assertTrue(new File(dir, "internal/hidden.xml").createNewFile());
        assertTrue(new File(dir, "sub").mkdir());
        assertTrue(new File(dir, "sub/c.xml").createNewFile());

        final GraphsMenu menu = new GraphsMenu(null, null);
        final JMenu root = new JMenu("Graphs");
        menu.createGraphMenu(root, dir);
        assertEquals(3, root.getItemCount());
        assertEquals("sub", root.getItem(0).getText());
        assertEquals("a", root.getItem(1).getText());
        assertEquals("B", root.getItem(2).getText());
        menu.createGraphMenu(new JMenu(), new File(dir, "missing"));
    }
}
