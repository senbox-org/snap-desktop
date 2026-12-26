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
package org.esa.snap.graphbuilder.rcp.dialogs.support;

import org.esa.snap.ui.AbstractDialog;
import org.esa.snap.ui.ModalDialog;
import org.esa.snap.ui.UIUtils;
import org.esa.snap.engine_utilities.util.ResourceUtils;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Provides a dynamic graphs menu reflecting the graph file contents of ./snap/graphs
 *
 * @author Luis Veci
 */
public class GraphsMenu {

    private final Component parentComponent;
    private final GraphDialog graphDialog;
    private final Action loadAction;
    private final Action saveAction;
    private final Action viewGraphXMLAction;

    public GraphsMenu(final Component parentComponent, final GraphDialog graphDialog) {
        this.parentComponent = parentComponent;
        this.graphDialog = graphDialog;
        loadAction = new LoadAction();
        saveAction = new SaveAction();
        viewGraphXMLAction = new ViewGraphXMLAction();
    }

    /**
     * Creates the default menu.
     *
     * @return The menu
     */
    public JMenuBar createDefaultMenu() {
        JMenu fileMenu = new JMenu("File");
        fileMenu.add(loadAction);
        fileMenu.add(saveAction);
        fileMenu.addSeparator();
        fileMenu.add(viewGraphXMLAction);

        JMenu graphMenu = new JMenu("Graphs");
        final File graphFolder = ResourceUtils.getGraphFolder("").toFile();
        createGraphMenu(graphMenu, graphFolder);
        // graphs saved in the meantime are listed when the menu is opened
        graphMenu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                graphMenu.removeAll();
                createGraphMenu(graphMenu, graphFolder);
            }

            @Override
            public void menuDeselected(MenuEvent e) {
            }

            @Override
            public void menuCanceled(MenuEvent e) {
            }
        });

        final JMenuBar menuBar = new JMenuBar();
        menuBar.add(fileMenu);
        menuBar.add(graphMenu);

        return menuBar;
    }

    void createGraphMenu(final JMenu menu, final File path) {
        createGraphMenu(menu, path, 0);
    }

    private static final int MAX_MENU_DEPTH = 8;

    private void createGraphMenu(final JMenu menu, final File path, final int depth) {
        if (depth > MAX_MENU_DEPTH) return;     // guards against symbolic link loops
        final File[] filesList = path.listFiles();
        if (filesList == null || filesList.length == 0) return;
        Arrays.sort(filesList, Comparator.comparing((File f) -> !f.isDirectory())
                .thenComparing(f -> f.getName().toLowerCase()));

        for (final File file : filesList) {
            final String name = file.getName();
            if (file.isHidden()) {
                continue;
            }
            if (file.isDirectory()) {
                if (!name.equalsIgnoreCase("internal")) {
                    final JMenu subMenu = new JMenu(name);
                    menu.add(subMenu);
                    createGraphMenu(subMenu, file, depth + 1);
                }
            } else if (name.toLowerCase().endsWith(".xml")) {
                final JMenuItem item = new JMenuItem(getGraphName(name));
                item.addActionListener(new ActionListener() {

                    public void actionPerformed(final ActionEvent e) {
                        graphDialog.loadGraph(file);
                    }
                });
                menu.add(item);
            }
        }
    }

    /**
     * The menu label of a graph file: the name without its (case-insensitive) .xml extension.
     */
    static String getGraphName(final String fileName) {
        if (fileName.toLowerCase().endsWith(".xml")) {
            return fileName.substring(0, fileName.length() - 4);
        }
        return fileName;
    }

    private class LoadAction extends AbstractAction {

        LoadAction() {
            super("Load Graph");
        }

        @Override
        public void actionPerformed(ActionEvent event) {
            graphDialog.loadGraph();
        }

        @Override
        public boolean isEnabled() {
            return super.isEnabled();
        }
    }

    private class SaveAction extends AbstractAction {

        SaveAction() {
            super("Save Graph");
        }

        @Override
        public void actionPerformed(ActionEvent event) {
            graphDialog.saveGraph();
        }

        @Override
        public boolean isEnabled() {
            return super.isEnabled() && graphDialog.canSaveGraphs();
        }
    }

    private class ViewGraphXMLAction extends AbstractAction {

        ViewGraphXMLAction() {
            super("View Graph XML");
        }

        @Override
        public void actionPerformed(ActionEvent event) {
            String xml = "";
            try {
                xml = graphDialog.getGraphAsString();
            } catch (Exception e) {
                xml = "Unable to display graph " + e.getMessage();
            }

            JTextArea textArea = new JTextArea(xml);
            textArea.setEditable(false);
            JScrollPane textAreaScrollPane = new JScrollPane(textArea);
            textAreaScrollPane.setPreferredSize(new Dimension(360, 360));
            showInformationDialog("Graph XML", textAreaScrollPane);
        }

        @Override
        public boolean isEnabled() {
            return super.isEnabled();
        }
    }

    private void showInformationDialog(String title, Component component) {
        final ModalDialog modalDialog = new ModalDialog(UIUtils.getRootWindow(parentComponent),
                                                        title,
                                                        AbstractDialog.ID_OK,
                                                        null); /*I18N*/
        modalDialog.setContent(component);
        modalDialog.show();
    }
}
