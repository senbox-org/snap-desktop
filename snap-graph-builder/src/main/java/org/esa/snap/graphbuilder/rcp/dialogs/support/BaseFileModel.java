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
import org.esa.snap.engine_utilities.gpf.CommonReaders;
import org.esa.snap.rcp.SnapApp;

import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableColumnModel;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Table model of product files.
 * <p>
 * The model is only changed on the event dispatch thread: calls from other threads are executed there.
 * Product details are read in the background by a small shared thread pool; products opened for that are
 * disposed again (products already open in the application are used but not disposed).
 * An empty model shows one blank row, needed as drop target for drag and drop.
 */
public abstract class BaseFileModel extends AbstractTableModel implements FileTableModel {

    protected String titles[] = null;
    protected Class types[] = null;
    protected int widths[] = null;

    protected final List<File> fileList = new ArrayList<>(10);
    private final List<TableData> dataList = new ArrayList<>(10);

    private static final File BLANK_FILE = new File("");

    private static final ExecutorService DETAILS_READER = createReaderPool();

    private static ExecutorService createReaderPool() {
        final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), r -> {
            final Thread t = new Thread(r, "ProductSet details reader");
            t.setDaemon(true);
            return t;
        });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public BaseFileModel() {
        setColumnData();
        addBlankFile();
    }

    protected abstract void setColumnData();

    protected abstract TableData createFileStats(final File file);

    static boolean isBlank(final File file) {
        return file == BLANK_FILE || file.getPath().isEmpty();
    }

    /**
     * @return the files of the model, without the blank drop-target row
     */
    public File[] getFileList() {
        final List<File> files = new ArrayList<>(fileList.size());
        for (File f : fileList) {
            if (!isBlank(f)) {
                files.add(f);
            }
        }
        return files.toArray(new File[0]);
    }

    /**
     * Runs the task on the EDT and waits for it.
     */
    protected static void runOnEDT(final Runnable task) {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
        } else {
            try {
                SwingUtilities.invokeAndWait(task);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (InvocationTargetException e) {
                final Throwable cause = e.getCause();
                if (cause instanceof RuntimeException) {
                    throw (RuntimeException) cause;
                }
                throw new IllegalStateException(cause);
            }
        }
    }

    /**
     * Adds a file. Files already in the list are ignored.
     */
    public void addFile(final File file) {
        runOnEDT(() -> addRow(file, null));
    }

    public void addFile(final File file, final String[] values) {
        runOnEDT(() -> addRow(file, values));
    }

    /**
     * Adds files with a single table event. Files already in the list are ignored.
     */
    @Override
    public void addFiles(final Collection<File> files) {
        runOnEDT(() -> {
            final int first = dataList.size();
            boolean blankRemoved = false;
            for (File file : files) {
                if (file == null || isBlank(file) || contains(file)) {
                    continue;
                }
                if (!blankRemoved && fileList.size() == 1 && isBlank(fileList.get(0))) {
                    fileList.clear();
                    dataList.clear();
                    blankRemoved = true;
                }
                fileList.add(file);
                dataList.add(createFileStats(file));
            }
            if (blankRemoved) {
                fireTableDataChanged();
            } else if (dataList.size() > first) {
                fireTableRowsInserted(first, dataList.size() - 1);
            }
        });
    }

    private void addRow(final File file, final String[] values) {
        if (file == null || isBlank(file)) {
            if (fileList.isEmpty()) {
                fileList.add(BLANK_FILE);
                dataList.add(createFileStats(BLANK_FILE));
                fireTableRowsInserted(0, 0);
            }
            return;
        }
        if (contains(file)) {
            return;
        }
        if (fileList.size() == 1 && isBlank(fileList.get(0))) {
            fileList.clear();
            dataList.clear();
            fireTableRowsDeleted(0, 0);
        }
        fileList.add(file);
        dataList.add(values != null ? new TableData(values) : createFileStats(file));
        final int row = dataList.size() - 1;
        fireTableRowsInserted(row, row);
    }

    private boolean contains(final File file) {
        final File abs = file.getAbsoluteFile();
        for (File f : fileList) {
            if (f.getAbsoluteFile().equals(abs)) {
                return true;
            }
        }
        return false;
    }

    public void removeFile(final int index) {
        runOnEDT(() -> {
            if (index < 0 || index >= fileList.size()) {
                return;
            }
            fileList.remove(index);
            dataList.remove(index).removed = true;
            fireTableRowsDeleted(index, index);
            if (fileList.isEmpty()) {
                addBlankFile();
            }
        });
    }

    public void move(final int oldIndex, final int newIndex) {
        runOnEDT(() -> {
            if (oldIndex < 0 || oldIndex >= fileList.size() || newIndex < 0 || newIndex >= fileList.size() ||
                    oldIndex == newIndex) {
                return;
            }
            final File file = fileList.remove(oldIndex);
            final TableData data = dataList.remove(oldIndex);
            fileList.add(newIndex, file);
            dataList.add(newIndex, data);

            fireTableRowsUpdated(Math.min(oldIndex, newIndex), Math.max(oldIndex, newIndex));
        });
    }

    public int getIndexOf(final File file) {
        return fileList.indexOf(file);
    }

    /**
     * Needed for drag and drop
     */
    private void addBlankFile() {
        addRow(null, null);
    }

    /**
     * Reads the details of the rows not read yet.
     */
    public void refresh() {
        runOnEDT(() -> {
            for (TableData data : dataList) {
                if (!data.isRead()) {
                    data.refresh();
                }
            }
        });
    }

    /**
     * Reads the details of all rows again.
     */
    @Override
    public void refreshAll() {
        runOnEDT(() -> {
            for (TableData data : dataList) {
                data.refresh();
            }
        });
    }

    /**
     * @return the number of rows whose details have not been read yet
     */
    @Override
    public int getUnreadCount() {
        int cnt = 0;
        for (TableData data : new ArrayList<>(dataList)) {
            if (data.file != null && !isBlank(data.file) && !data.isRead()) {
                ++cnt;
            }
        }
        return cnt;
    }

    /**
     * Queued detail reads of all rows are skipped (the table is closed). The rows are kept.
     */
    @Override
    public void dispose() {
        runOnEDT(() -> {
            for (TableData data : dataList) {
                data.removed = true;
            }
        });
    }

    public void clear() {
        runOnEDT(() -> {
            fileList.clear();
            for (TableData data : dataList) {
                data.removed = true;
            }
            dataList.clear();
            fileList.add(BLANK_FILE);
            dataList.add(createFileStats(BLANK_FILE));

            fireTableDataChanged();
        });
    }

    // Implement the methods of the TableModel interface we're interested
    // in.  Only getRowCount(), getColumnCount() and getValueAt() are
    // required.  The other methods tailor the look of the table.
    public int getRowCount() {
        return dataList.size();
    }

    public int getColumnCount() {
        return titles.length;
    }

    @Override
    public String getColumnName(final int c) {
        return titles[c];
    }

    @Override
    public Class getColumnClass(final int c) {
        return types[c];
    }

    public Object getValueAt(final int r, final int c) {
        if (r < 0 || r >= dataList.size()) {
            return null;
        }
        return dataList.get(r).data[c];
    }

    /**
     * @return the file at the index or null if the index is out of range
     */
    public File getFileAt(final int index) {
        if (index < 0 || index >= fileList.size()) {
            return null;
        }
        return fileList.get(index);
    }

    public File[] getFilesAt(final int[] indices) {
        final List<File> files = new ArrayList<>(indices.length);
        for (int i : indices) {
            final File f = getFileAt(i);
            if (f != null && !isBlank(f)) {
                files.add(f);
            }
        }
        return files.toArray(new File[0]);
    }

    public void setColumnWidths(final TableColumnModel columnModel) {
        for (int i = 0; i < widths.length; ++i) {
            columnModel.getColumn(i).setMinWidth(widths[i]);
            columnModel.getColumn(i).setPreferredWidth(widths[i]);
            columnModel.getColumn(i).setWidth(widths[i]);
        }
    }

    private void fireRowUpdated(final TableData data) {
        SwingUtilities.invokeLater(() -> {
            final int row = dataList.indexOf(data);
            if (row >= 0) {
                fireTableRowsUpdated(row, row);
            }
        });
    }

    public class TableData {
        protected final String data[] = new String[titles.length];
        protected final File file;
        private final AtomicBoolean loading = new AtomicBoolean(false);
        private volatile boolean read = false;
        // set when the row is removed: a queued read is skipped
        private volatile boolean removed = false;

        public TableData(final File file) {
            this.file = file;
            updateData();
        }

        TableData(final String[] values) {
            System.arraycopy(values, 0, data, 0, Math.min(values.length, data.length));
            this.file = null;
            this.read = true;
        }

        boolean isRead() {
            return read || file == null || isBlank(file);
        }

        public void refresh() {
            readProduct(file);
        }

        protected void updateData() {
        }

        protected void updateData(final Product product) {
        }

        private void readProduct(final File file) {

            if (file == null || isBlank(file) || !loading.compareAndSet(false, true))
                return;
            removed = false;    // rows are kept by dispose(): a panel shown again reads them

            DETAILS_READER.execute(() -> {
                if (removed) {
                    loading.set(false);
                    return;
                }
                Product product = null;
                boolean opened = false;
                try {
                    product = getProductFromProductManager(file);
                    if (product == null) {
                        product = CommonReaders.readProduct(file);
                        opened = product != null;
                    }
                    if (product != null) {
                        updateData(product);
                    } else {
                        updateData();
                    }
                } catch (Throwable ex) {
                    SystemUtils.LOG.log(Level.FINE, "Unable to read details of " + file, ex);
                    updateData();
                } finally {
                    if (opened) {
                        // only dispose products this model opened, never those open in the application
                        product.dispose();
                    }
                    read = true;
                    loading.set(false);
                    fireRowUpdated(this);
                }
            });
        }

        Product getProductFromProductManager(final File file) {
            final SnapApp app = SnapApp.getDefault();
            if(app != null) {
                final Product[] products = app.getProductManager().getProducts();
                for(Product p : products) {
                    if(file.equals(p.getFileLocation())) {
                        return p;
                    }
                }
            }
            return null;
        }
    }

}
