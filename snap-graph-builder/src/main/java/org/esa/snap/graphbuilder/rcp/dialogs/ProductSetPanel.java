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
package org.esa.snap.graphbuilder.rcp.dialogs;

import com.bc.ceres.swing.selection.SelectionChangeEvent;
import com.bc.ceres.swing.selection.SelectionChangeListener;
import com.bc.ceres.swing.selection.support.DefaultSelection;
import com.bc.ceres.swing.selection.support.DefaultSelectionContext;
import com.bc.ceres.swing.selection.support.SelectionChangeSupport;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.gpf.ui.TargetProductSelectorModel;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.engine_utilities.util.ProductFunctions;
import org.esa.snap.graphbuilder.rcp.dialogs.support.FileTable;
import org.esa.snap.graphbuilder.rcp.dialogs.support.FileTableModel;
import org.esa.snap.graphbuilder.rcp.dialogs.support.TargetFolderSelector;
import org.esa.snap.graphbuilder.rcp.utils.DialogUtils;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.rcp.actions.file.OpenProductAction;
import org.esa.snap.rcp.actions.file.SaveProductAsAction;
import org.esa.snap.rcp.util.Dialogs;
import org.esa.snap.rcp.util.ProgressHandleMonitor;
import org.esa.snap.tango.TangoIcons;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.FileChooserFactory;
import org.esa.snap.ui.GridLayout2;
import org.netbeans.api.progress.ProgressUtils;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.event.TableModelEvent;
import javax.swing.event.TableModelListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * ProductSet Panel to handle source and target selection
 * User: lveci
 * Date: Feb 5, 2009
 */
public class ProductSetPanel extends JPanel implements TableModelListener {

    private final FileTable productSetTable;
    private final TargetFolderSelector targetProductSelector;
    private final SelectionChangeSupport selectionChangeSupport;
    private String targetProductNameSuffix = "";
    private JPanel buttonPanel = null;

    private AbstractButton addButton = null, addAllOpenButton = null, removeButton = null;
    private AbstractButton moveTopButton = null, moveUpButton = null, moveDownButton = null, moveBottomButton = null;
    private AbstractButton refreshButton = null, clearButton = null;

    private final JLabel countLabel = new JLabel();

    private static final ImageIcon addIcon = TangoIcons.actions_list_add(TangoIcons.Res.R22);
    private static final ImageIcon addOpenedIcon = new ImageIcon(ProductSetPanel.class.getClassLoader().
            getResource("org/esa/snap/graphbuilder/icons/add-opened22.png"));
    private static final ImageIcon removeIcon = TangoIcons.actions_list_remove(TangoIcons.Res.R22);
    private static final ImageIcon searchIcon = TangoIcons.actions_system_search(TangoIcons.Res.R22);
    private static final ImageIcon moveTopIcon = TangoIcons.actions_go_top(TangoIcons.Res.R22);
    private static final ImageIcon moveUpIcon = TangoIcons.actions_go_up(TangoIcons.Res.R22);
    private static final ImageIcon moveDownIcon = TangoIcons.actions_go_down(TangoIcons.Res.R22);
    private static final ImageIcon moveBottomIcon = TangoIcons.actions_go_bottom(TangoIcons.Res.R22);
    private static final ImageIcon refreshIcon = TangoIcons.actions_view_refresh(TangoIcons.Res.R22);
    private static final ImageIcon clearIcon = TangoIcons.actions_edit_clear(TangoIcons.Res.R22);

    // Number of products to populate the table details with. More than this may slow down the user's experience
    private static final int AUTO_POPULATE_DETAILS_LIMIT = FileTable.AUTO_POPULATE_DETAILS_LIMIT;

    public ProductSetPanel(final AppContext theAppContext, final String title) {
        this(theAppContext, title, new FileTable(), false, false);
    }

    public ProductSetPanel(final AppContext theAppContext, final String title, final FileTableModel fileModel) {
        this(theAppContext, title, new FileTable(fileModel), false, false);
    }

    public ProductSetPanel(final AppContext theAppContext, final String title, final FileTable fileTable,
                           final boolean incTrgProduct, final boolean incButtonPanel) {
        super(new BorderLayout());
        this.productSetTable = fileTable;
        setBorderTitle(title);

        final JPanel productSetContent = createComponent(productSetTable);
        if (incButtonPanel) {
            buttonPanel = createButtonPanel(productSetTable);
            productSetContent.add(buttonPanel, BorderLayout.EAST);
        }
        this.add(productSetContent, BorderLayout.CENTER);

        if (incTrgProduct) {
            targetProductSelector = new TargetFolderSelector();
            final String homeDirPath = SystemUtils.getUserHomeDir().getPath();
            final String saveDir = SnapApp.getDefault().getPreferences().get(SaveProductAsAction.PREFERENCES_KEY_LAST_PRODUCT_DIR, homeDirPath);
            targetProductSelector.getModel().setProductDir(new File(saveDir));
            targetProductSelector.getOpenInAppCheckBox().setText("Open in " + theAppContext.getApplicationName());
            targetProductSelector.getOpenInAppCheckBox().setVisible(false);

            this.add(targetProductSelector.createPanel(), BorderLayout.SOUTH);
        } else {
            targetProductSelector = null;
        }
        fileTable.getModel().addTableModelListener(this);
        // files dropped or pasted on the table are announced like files added with the buttons
        fileTable.addFilesAddedListener(files -> fireSelectionChanged(fileTable.getModel(), files[0]));

        selectionChangeSupport = new SelectionChangeSupport();

        updateComponents();
    }

    public void addSelectionChangeListener(SelectionChangeListener listener) {
        selectionChangeSupport.addSelectionChangeListener(listener);
    }

    protected void setBorderTitle(final String title) {
        if (title != null)
            setBorder(BorderFactory.createTitledBorder(title));
    }

    protected JPanel getButtonPanel() {
        return buttonPanel;
    }

    private static JPanel createComponent(final FileTable table) {

        final JPanel fileListPanel = new JPanel(new BorderLayout(4, 4));

        final JScrollPane scrollPane = new JScrollPane(table);
        fileListPanel.add(scrollPane, BorderLayout.CENTER);

        return fileListPanel;
    }

    private boolean editable = true;

    protected void updateComponents() {

        final int rowCount = getFileCount();
        if (!editable) {
            // locked (e.g. while processing): table events must not re-enable the buttons
            if (buttonPanel != null) {
                for (Component c : buttonPanel.getComponents()) {
                    if (c != countLabel) {
                        c.setEnabled(false);
                    }
                }
            }
            countLabel.setText(rowCount == 1 ? rowCount + " Product" : rowCount + " Products");
            return;
        }

        final boolean enableButtons = (rowCount > 0);
        if (removeButton != null)
            removeButton.setEnabled(enableButtons);
        if (moveTopButton != null)
            moveTopButton.setEnabled(rowCount > 1);
        if (moveUpButton != null)
            moveUpButton.setEnabled(rowCount > 1);
        if (moveDownButton != null)
            moveDownButton.setEnabled(rowCount > 1);
        if (moveBottomButton != null)
            moveBottomButton.setEnabled(rowCount > 1);
        if (refreshButton != null)
            refreshButton.setEnabled(rowCount > 0);
        if (clearButton != null)
            clearButton.setEnabled(enableButtons);

        if (addAllOpenButton != null) {
            addAllOpenButton.setEnabled(SnapApp.getDefault().getProductManager().getProducts().length > 0);
        }

        String cntMsg;
        if (rowCount == 1) {
            cntMsg = rowCount + " Product";
        } else {
            cntMsg = rowCount + " Products";
        }
        countLabel.setText(cntMsg);
    }

    private JPanel createButtonPanel(final FileTable table) {
        final FileTableModel tableModel = table.getModel();

        final JPanel panel = new JPanel(new GridLayout2(20, 1));

        addButton = DialogUtils.createButton("addButton", "Add", addIcon, panel, DialogUtils.ButtonStyle.Icon);
        addButton.addActionListener(new ActionListener() {

            public void actionPerformed(final ActionEvent e) {
                final File[] files = getFilePath(addButton, "Add Product");
                if (files != null) {
                    addProducts(tableModel, files); // call for validation is covered - refactor? tb 2025-06-20
                }
            }
        });

        addAllOpenButton = DialogUtils.createButton("addAllOpenButton", "Add Opened", addOpenedIcon, panel, DialogUtils.ButtonStyle.Icon);
        addAllOpenButton.addActionListener(new ActionListener() {

            public void actionPerformed(final ActionEvent e) {
                addAllOpenProducts(tableModel);
            }
        });

        removeButton = DialogUtils.createButton("removeButton", "Remove", removeIcon, panel, DialogUtils.ButtonStyle.Icon);
        removeButton.addActionListener(new ActionListener() {

            public void actionPerformed(final ActionEvent e) {
                final File[] filesToRemove = tableModel.getFilesAt(table.getSelectedRows());
                if (filesToRemove.length == 0) {
                    return;
                }
                for (File file : filesToRemove) {
                    final int index = tableModel.getIndexOf(file);
                    if (index >= 0) {
                        tableModel.removeFile(index);
                    }
                }
                fireSelectionChanged(tableModel, null);
            }
        });

        moveTopButton = DialogUtils.createButton("moveTopButton", "Move Top", moveTopIcon, panel, DialogUtils.ButtonStyle.Icon);
        moveTopButton.addActionListener(new MoveButtonActionListener(table, tableModel, MOVE.TOP));

        moveUpButton = DialogUtils.createButton("moveUpButton", "Move Up", moveUpIcon, panel, DialogUtils.ButtonStyle.Icon);
        moveUpButton.addActionListener(new MoveButtonActionListener(table, tableModel, MOVE.UP));

        moveDownButton = DialogUtils.createButton("moveDownButton", "Move Down", moveDownIcon, panel, DialogUtils.ButtonStyle.Icon);
        moveDownButton.addActionListener(new MoveButtonActionListener(table, tableModel, MOVE.DOWN));

        moveBottomButton = DialogUtils.createButton("moveBottomButton", "Move Bottom", moveBottomIcon, panel, DialogUtils.ButtonStyle.Icon);
        moveBottomButton.addActionListener(new MoveButtonActionListener(table, tableModel, MOVE.BOTTOM));

        refreshButton = DialogUtils.createButton("refreshButton", "Refresh", refreshIcon, panel, DialogUtils.ButtonStyle.Icon);
        refreshButton.addActionListener(new ActionListener() {

            public void actionPerformed(final ActionEvent e) {
                tableModel.refreshAll();
            }
        });

        clearButton = DialogUtils.createButton("clearButton", "Clear", clearIcon, panel, DialogUtils.ButtonStyle.Icon);
        clearButton.addActionListener(new ActionListener() {

            public void actionPerformed(final ActionEvent e) {
                tableModel.clear();
                fireSelectionChanged(tableModel, null);
            }
        });

        panel.add(addButton);
        panel.add(addAllOpenButton);
        panel.add(removeButton);
        panel.add(moveTopButton);
        panel.add(moveUpButton);
        panel.add(moveDownButton);
        panel.add(moveBottomButton);
        panel.add(refreshButton);
        panel.add(clearButton);
        panel.add(countLabel);

        return panel;
    }

    /**
     * Checks the files off the EDT (product format detection can be slow), then adds the valid ones on the EDT.
     */
    private void addProducts(final FileTableModel tableModel, final File[] files) {
        final ProgressHandleMonitor pm = ProgressHandleMonitor.create("Populating table");
        final List<File> validFiles = new ArrayList<>();
        final List<File> invalidFiles = new ArrayList<>();
        Runnable operation = () -> {
            pm.beginTask("Checking products...", files.length);
            for (File file : files) {
                if (pm.isCanceled()) {
                    break;
                }
                if (ProductFunctions.isValidProduct(file)) {
                    validFiles.add(file);
                } else {
                    invalidFiles.add(file);
                }
                pm.worked(1);
            }
            pm.done();
        };

        ProgressUtils.runOffEventThreadWithProgressDialog(operation, "Adding Products", pm.getProgressHandle(), true, 50, 1000);
        addFilesToTable(tableModel, validFiles);
        if (!invalidFiles.isEmpty()) {
            final StringBuilder msg = new StringBuilder("The following files are not readable products and were not added:\n");
            for (int i = 0; i < invalidFiles.size() && i < 20; i++) {
                msg.append(invalidFiles.get(i).getName()).append('\n');
            }
            if (invalidFiles.size() > 20) {
                msg.append("... and ").append(invalidFiles.size() - 20).append(" more");
            }
            Dialogs.showWarning(msg.toString());
        }
    }

    private void addFilesToTable(final FileTableModel tableModel, final List<File> files) {
        if (files.isEmpty()) {
            return;
        }
        tableModel.addFiles(files);
        if (tableModel.getUnreadCount() <= AUTO_POPULATE_DETAILS_LIMIT) {
            tableModel.refresh();
        }
        fireSelectionChanged(tableModel, files.get(0));
    }

    private void fireSelectionChanged(FileTableModel tableModel, File productFile) {
        DefaultSelection selection;
        if (productFile != null) {
            selection = new DefaultSelection(productFile);
        } else {
            final File[] files = tableModel.getFileList();
            if (files.length > 0) {
                selection = new DefaultSelection(files[0]);
            } else {
                selection = new DefaultSelection();
            }
        }
        selectionChangeSupport.fireSelectionChange(new SelectionChangeEvent(this, new DefaultSelectionContext(), selection));
    }

    private void addAllOpenProducts(final FileTableModel tableModel) {
        final List<File> files = new ArrayList<>();
        for (Product prod : SnapApp.getDefault().getProductManager().getProducts()) {
            final File file = prod.getFileLocation();
            if (file != null && file.exists()) {
                files.add(file);
            }
        }
        if (files.isEmpty()) {
            Dialogs.showWarning("None of the opened products is saved in a file.");
            return;
        }
        addFilesToTable(tableModel, files);
    }

    /**
     * Stops background work of the table (detail reads); call when the panel is closed.
     */
    public void releaseResources() {
        productSetTable.getModel().dispose();
    }

    /**
     * Enables or disables all editing of the list (e.g. while it is being processed).
     */
    public void setEditable(final boolean editable) {
        this.editable = editable;
        productSetTable.setEnabled(editable);
        if (buttonPanel != null) {
            for (Component c : buttonPanel.getComponents()) {
                c.setEnabled(editable);
            }
            if (editable) {
                updateComponents();
            }
        }
    }

    /**
     * This fine grain notification tells listeners the exact range
     * of cells, rows, or columns that changed.
     */
    public void tableChanged(TableModelEvent e) {
        updateComponents();
    }

    private static File[] getFilePath(Component component, String title) {

        File[] files = null;
        final File openDir = new File(SnapApp.getDefault().getPreferences().
                get(OpenProductAction.PREFERENCES_KEY_LAST_PRODUCT_DIR, "."));
        final JFileChooser chooser = FileChooserFactory.getInstance().createFileChooser(openDir);
        chooser.setMultiSelectionEnabled(true);
        chooser.setDialogTitle(title);
        if (chooser.showDialog(component, "OK") == JFileChooser.APPROVE_OPTION) {
            files = chooser.getSelectedFiles();

            SnapApp.getDefault().getPreferences().
                    put(OpenProductAction.PREFERENCES_KEY_LAST_PRODUCT_DIR, chooser.getCurrentDirectory().getAbsolutePath());
        }
        return files;
    }

    public void setTargetProductName(final String name) {
        if (targetProductSelector != null) {
            final TargetProductSelectorModel targetProductSelectorModel = targetProductSelector.getModel();
            targetProductSelectorModel.setProductName(name + getTargetProductNameSuffix());
        }
    }

    public void onApply() {
        if (targetProductSelector != null) {
            final String productDir = targetProductSelector.getModel().getProductDir().getAbsolutePath();
            SnapApp.getDefault().getPreferences().put(SaveProductAsAction.PREFERENCES_KEY_LAST_PRODUCT_DIR, productDir);
        }
    }

    String getTargetProductNameSuffix() {
        return targetProductNameSuffix;
    }

    public void setTargetProductNameSuffix(final String suffix) {
        targetProductNameSuffix = suffix;
    }

    public File getTargetFolder() {
        if (targetProductSelector != null) {
            final TargetProductSelectorModel targetProductSelectorModel = targetProductSelector.getModel();
            return targetProductSelectorModel.getProductDir();
        }
        return null;
    }

    public String getTargetFormat() {
        if (targetProductSelector != null) {
            final TargetProductSelectorModel targetProductSelectorModel = targetProductSelector.getModel();
            return targetProductSelectorModel.getFormatName();
        }
        return null;
    }

    public void setTargetFolder(final File path) {
        if (targetProductSelector != null) {
            final TargetProductSelectorModel targetProductSelectorModel = targetProductSelector.getModel();
            targetProductSelectorModel.setProductDir(path);
        }
    }

    public int getFileCount() {
        return productSetTable.getFileCount();
    }

    public File[] getFileList() {
        return productSetTable.getFileList();
    }

    public File[] getSelectedFiles() {
        return productSetTable.getModel().getFilesAt(productSetTable.getSelectedRows());
    }

    public Object getValueAt(final int r, final int c) {
        return productSetTable.getModel().getValueAt(r, c);
    }

    public void setProductFileList(final File[] productFileList) {
        if (productFileList == null) {
            return;
        }
        productSetTable.setFiles(productFileList);

        if (productSetTable.getModel().getUnreadCount() <= AUTO_POPULATE_DETAILS_LIMIT) {
            productSetTable.getModel().refresh();
        }
    }

    enum MOVE { UP, DOWN, TOP, BOTTOM }

    private static class MoveButtonActionListener implements ActionListener {

        private final FileTable table;
        private final FileTableModel tableModel;
        private final MOVE movement;

        MoveButtonActionListener(FileTable table, FileTableModel tableModel, MOVE movement) {
            this.table = table;
            this.tableModel = tableModel;
            this.movement = movement;
        }

        public void actionPerformed(final ActionEvent e) {
            final int[] selRows = table.getSelectedRows();
            final int rowCount = tableModel.getRowCount();
            final int[] newRows = computeMove(selRows, rowCount, movement);
            if (newRows == null) {
                return;
            }
            final File[] files = tableModel.getFilesAt(selRows);
            // apply: moving top-down for UP/TOP and bottom-up for DOWN/BOTTOM keeps the relative order
            final boolean downwards = movement == MOVE.DOWN || movement == MOVE.BOTTOM;
            for (int k = 0; k < files.length; k++) {
                final int i = downwards ? files.length - 1 - k : k;
                final int from = tableModel.getIndexOf(files[i]);
                tableModel.move(from, newRows[i]);
            }
            table.clearSelection();
            for (int row : newRows) {
                table.addRowSelectionInterval(row, row);
            }
        }
    }

    /**
     * Computes the new positions of the selected rows (sorted ascending) for a move; the relative order of the
     * selected rows is kept.
     *
     * @return the new row of each selected row, or null if nothing moves
     */
    static int[] computeMove(final int[] selRows, final int rowCount, final MOVE movement) {
        if (selRows == null || selRows.length == 0) {
            return null;
        }
        final int[] rows = selRows.clone();
        java.util.Arrays.sort(rows);
        final int n = rows.length;
        final int[] result = new int[n];
        switch (movement) {
            case TOP:
                for (int i = 0; i < n; i++) result[i] = i;
                break;
            case BOTTOM:
                for (int i = 0; i < n; i++) result[i] = rowCount - n + i;
                break;
            case UP:
                for (int i = 0; i < n; i++) {
                    final int limit = i == 0 ? 0 : result[i - 1] + 1;
                    result[i] = Math.max(limit, rows[i] - 1);
                }
                break;
            case DOWN:
                for (int i = n - 1; i >= 0; i--) {
                    final int limit = i == n - 1 ? rowCount - 1 : result[i + 1] - 1;
                    result[i] = Math.min(limit, rows[i] + 1);
                }
                break;
        }
        return java.util.Arrays.equals(rows, result) ? null : result;
    }
}
