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

import javax.swing.table.TableColumnModel;
import javax.swing.table.TableModel;
import java.io.File;
import java.util.Collection;

/**
 * Interfrace for FileModel
 */
public interface FileTableModel extends TableModel {

    void addFile(final File file);

    void removeFile(final int index);

    File[] getFileList();

    void refresh();

    void clear();

    void setColumnWidths(final TableColumnModel columnModel);

    File getFileAt(final int index);

    File[] getFilesAt(final int[] indices);

    int getIndexOf(final File file);

    void move(final int oldIndex, final int newIndex);

    /**
     * Adds files; files already in the list are ignored.
     */
    default void addFiles(final Collection<File> files) {
        for (File file : files) {
            addFile(file);
        }
    }

    /**
     * Reads the details of all rows again, also those already read.
     */
    default void refreshAll() {
        refresh();
    }

    /**
     * @return the number of rows whose details would be read by {@link #refresh()}
     */
    default int getUnreadCount() {
        return getRowCount();
    }

    /**
     * Stops reading details (queued reads are skipped); call when the table is no longer shown.
     */
    default void dispose() {
    }
}
