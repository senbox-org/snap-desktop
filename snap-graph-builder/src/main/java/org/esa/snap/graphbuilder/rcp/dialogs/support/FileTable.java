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

import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.engine_utilities.util.ProductFunctions;
import org.esa.snap.graphbuilder.rcp.utils.ClipboardUtils;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.rcp.nodes.PNode;
import org.esa.snap.rcp.util.Dialogs;
import org.openide.util.datatransfer.MultiTransferObject;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Table for listing product files
 */
public class FileTable extends JTable {

    private final FileTableModel fileModel;
    // notified with the files added by drop or paste
    private final List<Consumer<File[]>> filesAddedListeners = new CopyOnWriteArrayList<>();

    // Number of products whose details are read automatically. More may slow down the user's experience
    public static final int AUTO_POPULATE_DETAILS_LIMIT = 100;

    public FileTable() {
        this(new FileModel());
    }

    public FileTable(FileTableModel fileModel) {
        this(fileModel, new Dimension(500, 100));
    }

    public FileTable(FileTableModel fileModel, Dimension dim) {
        if (fileModel == null) {
            fileModel = new FileModel();
        }
        this.fileModel = fileModel;
        this.setModel(fileModel);

        setPreferredScrollableViewportSize(dim);
        fileModel.setColumnWidths(getColumnModel());
        setColumnSelectionAllowed(true);
        setDropMode(DropMode.ON);
        setDragEnabled(true);
        setComponentPopupMenu(createTablePopup());
        setTransferHandler(new ProductSetTransferHandler(fileModel, this));

        // Ctrl+V pastes like the popup menu (appending)
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_V,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), "pasteFiles");
        getActionMap().put("pasteFiles", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                paste();
            }
        });
    }

    /**
     * Registers a listener notified (on the EDT) with the files added by drag and drop or paste.
     */
    public void addFilesAddedListener(final Consumer<File[]> listener) {
        filesAddedListeners.add(listener);
    }

    void fireFilesAdded(final File[] files) {
        if (files.length > 0) {
            for (Consumer<File[]> l : filesAddedListeners) {
                l.accept(files);
            }
        }
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        java.awt.Point p = e.getPoint();
        int rowIndex = rowAtPoint(p);
        int colIndex = columnAtPoint(p);
        if (rowIndex < 0 || colIndex < 0) {
            return null;
        }
        final Object value = getValueAt(rowIndex, colIndex);
        return value != null ? value.toString() : null;
    }

    public void setFiles(final File[] fileList) {
        if (fileList != null) {
            fileModel.clear();
            fileModel.addFiles(Arrays.asList(fileList));
        }
    }

    public void setFiles(final String[] fileList) {
        if (fileList != null) {
            final List<File> files = new ArrayList<>(fileList.length);
            for (String str : fileList) {
                files.add(new File(str));
            }
            fileModel.clear();
            fileModel.addFiles(files);
        }
    }

    public int getFileCount() {
        return fileModel.getFileList().length;
    }

    public File[] getFileList() {
        return fileModel.getFileList();
    }

    public FileTableModel getModel() {
        return fileModel;
    }

    private JPopupMenu createTablePopup() {
        final JPopupMenu popup = new JPopupMenu();
        final JMenuItem pastelItem = new JMenuItem("Paste");
        pastelItem.addActionListener(e -> paste());
        popup.add(pastelItem);

        return popup;
    }

    /**
     * Appends the valid product files on the clipboard (file list or text with paths / file: URIs).
     */
    private void paste() {
        if (!isEnabled()) {
            return;
        }
        try {
            final File[] fileList = ClipboardUtils.getClipboardFileList();
            addValidFiles(fileModel, Arrays.asList(fileList), this);
        } catch (Exception e) {
            if (SnapApp.getDefault() != null) {
                Dialogs.showError("Unable to paste from clipboard: " + e.getMessage());
            }
        }
    }

    /**
     * Adds the existing, valid product files, reads their details if the list is small and notifies listeners.
     * Checking the product format can be slow (reader plugins inspect the files), so it runs in the background;
     * the files are added on the EDT when done.
     */
    static void addValidFiles(final FileTableModel model, final List<File> candidates, final FileTable table) {
        final List<File> copy = new ArrayList<>(candidates);
        new SwingWorker<List<File>, Object>() {
            @Override
            protected List<File> doInBackground() {
                return filterValidFiles(copy);
            }

            @Override
            protected void done() {
                try {
                    addFiles(model, get(), table);
                } catch (Exception e) {
                    SystemUtils.LOG.log(Level.WARNING, "Unable to add the dropped files", e);
                }
            }
        }.execute();
    }

    /**
     * @return the existing files that are readable products, without duplicates (may be slow)
     */
    static List<File> filterValidFiles(final List<File> candidates) {
        final List<File> valid = new ArrayList<>();
        final java.util.Set<File> seen = new java.util.HashSet<>();
        for (File file : candidates) {
            if (file != null && seen.add(file.getAbsoluteFile()) && file.exists() && ProductFunctions.isValidProduct(file)) {
                valid.add(file);
            }
        }
        return valid;
    }

    /**
     * Adds files on the EDT and announces those that were new.
     */
    static File[] addFiles(final FileTableModel model, final List<File> files, final FileTable table) {
        final java.util.Set<File> before = new java.util.HashSet<>();
        for (File f : model.getFileList()) {
            before.add(f.getAbsoluteFile());
        }
        final List<File> added = new ArrayList<>();
        for (File f : files) {
            if (!before.contains(f.getAbsoluteFile())) {
                added.add(f);
            }
        }
        model.addFiles(added);
        if (model.getUnreadCount() <= AUTO_POPULATE_DETAILS_LIMIT) {
            model.refresh();
        }
        final File[] result = added.toArray(new File[0]);
        if (table != null) {
            table.fireFilesAdded(result);
        }
        return result;
    }

    public static class ProductSetTransferHandler extends TransferHandler {

        private final FileTableModel fileModel;
        private final FileTable table;

        ProductSetTransferHandler(FileTableModel model) {
            this(model, null);
        }

        ProductSetTransferHandler(FileTableModel model, FileTable table) {
            fileModel = model;
            this.table = table;
        }

        @Override
        public boolean canImport(TransferHandler.TransferSupport info) {
            if (table != null && !table.isEnabled()) {
                return false;
            }
            if (info.isDrop() && info.getComponent() == table && isOwnExport(info)) {
                // dropping rows of this table onto itself would only duplicate them
                return false;
            }
            if (info.isDataFlavorSupported(DataFlavor.javaFileListFlavor) ||
                    info.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                return true;
            }
            try {
                if(info.getDataFlavors().length > 0) {

                    Object transferData = info.getTransferable().getTransferData(info.getDataFlavors()[0]);
                    if (transferData instanceof PNode) {
                        return true;
                    } else if(transferData instanceof MultiTransferObject) {
                        final MultiTransferObject multi = (MultiTransferObject) transferData;
                        if (multi.getCount() == 0) {
                            return false;
                        }
                        DataFlavor dataFlavor = multi.getTransferDataFlavors(0)[0];
                        for(int i=0; i < multi.getCount(); ++i) {
                            Object data = multi.getTransferData(i, dataFlavor);
                            if(!(data instanceof PNode)) {
                                return false;
                            }
                        }
                        return true;
                    }
                }
            } catch (Exception e) {
                return false;
            }
            return false;
        }

        private boolean isOwnExport(TransferHandler.TransferSupport info) {
            try {
                return info.getTransferable() instanceof OwnSelection;
            } catch (Exception e) {
                return false;
            }
        }

        @Override
        public int getSourceActions(JComponent c) {
            return TransferHandler.COPY;
        }

        /**
         * Perform the actual import (drop or paste)
         */
        @Override
        public boolean importData(TransferHandler.TransferSupport info) {
            if (!canImport(info)) {
                return false;
            }

            final Transferable t = info.getTransferable();
            final List<File> candidates = new ArrayList<>();
            try {
                if (info.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    // files dragged from the operating system's file manager
                    final Object data = t.getTransferData(DataFlavor.javaFileListFlavor);
                    if (data instanceof List) {
                        for (Object o : (List<?>) data) {
                            if (o instanceof File) {
                                candidates.add((File) o);
                            }
                        }
                    }
                } else if (info.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                    final String data = (String) t.getTransferData(DataFlavor.stringFlavor);
                    candidates.addAll(ClipboardUtils.parseFileList(data));
                } else {
                    Object transferData = t.getTransferData(info.getDataFlavors()[0]);
                    if (transferData instanceof PNode) {
                        addProductFile(((PNode) transferData).getProduct(), candidates);
                    } else if(transferData instanceof MultiTransferObject) {
                        final MultiTransferObject multi = (MultiTransferObject) transferData;
                        DataFlavor dataFlavor = multi.getTransferDataFlavors(0)[0];
                        for(int i=0; i < multi.getCount(); ++i) {
                            Object data = multi.getTransferData(i, dataFlavor);
                            if(data instanceof PNode) {
                                addProductFile(((PNode) data).getProduct(), candidates);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                SystemUtils.LOG.log(Level.WARNING, "Unable to import the dropped data", e);
                return false;
            }

            if (candidates.isEmpty()) {
                return false;
            }
            addValidFiles(fileModel, candidates, table);     // checked in the background
            return true;
        }

        private static void addProductFile(final Product product, final List<File> candidates) {
            // products that only exist in memory have no file and cannot be listed
            if (product != null && product.getFileLocation() != null) {
                candidates.add(product.getFileLocation());
            }
        }

        // export
        @Override
        protected Transferable createTransferable(JComponent c) {
            final JTable table = (JTable) c;
            final int[] rows = table.getSelectedRows();

            final StringBuilder listStr = new StringBuilder(256);
            for (int row : rows) {
                final File file = fileModel.getFileAt(row);
                if (file != null && !file.getPath().isEmpty()) {
                    listStr.append(file.getAbsolutePath());
                    listStr.append('\n');
                }
            }
            if (listStr.length() > 0) {
                return new OwnSelection(listStr.toString());
            }
            return null;
        }
    }

    /**
     * Rows exported by a file table; recognised so they are not dropped back on the same table.
     */
    private static class OwnSelection extends StringSelection {
        OwnSelection(String data) {
            super(data);
        }
    }
}
