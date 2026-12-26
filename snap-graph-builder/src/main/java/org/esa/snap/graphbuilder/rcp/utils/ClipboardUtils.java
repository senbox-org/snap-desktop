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
package org.esa.snap.graphbuilder.rcp.utils;

import org.esa.snap.core.util.SystemUtils;

import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * Utils for using the clipboard
 */
public class ClipboardUtils {

    /**
     * Copies the given text to the system clipboard.
     *
     * @param text the text to copy
     */
    public static void copyToClipboard(final String text) {
        final StringSelection selection = new StringSelection(text == null ? "" : text);
        final Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        if (clipboard != null) {
            clipboard.setContents(selection, selection);
        } else {
            SystemUtils.LOG.severe("failed to obtain clipboard instance");
        }
    }

    /**
     * Retrieves text from the system clipboard.
     *
     * @return string
     */
    public static String getClipboardString() throws IOException, UnsupportedFlavorException {
        final Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        if (clipboard != null) {
            return (String) clipboard.getData(DataFlavor.stringFlavor);
        }
        return null;
    }

    /**
     * Copies the given file list to the system clipboard.
     *
     * @param fileList the list to copy
     */
    public static void copyToClipboard(final File[] fileList) {
        final FileListSelection selection = new FileListSelection(fileList);
        final Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        if (clipboard != null) {
            clipboard.setContents(selection, selection);
        } else {
            SystemUtils.LOG.severe("failed to obtain clipboard instance");
        }
    }

    /**
     * Retrieves a list of files from the system clipboard.
     *
     * @return file[] list
     */
    public static File[] getClipboardFileList() throws IOException, UnsupportedFlavorException {
        final Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        if (clipboard != null) {
            if (clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) {
                final Object data = clipboard.getData(DataFlavor.javaFileListFlavor);
                final List<File> files = new ArrayList<>();
                if (data instanceof List) {
                    for (Object o : (List<?>) data) {
                        if (o instanceof File) {
                            files.add((File) o);
                        }
                    }
                }
                return files.toArray(new File[0]);
            }
            if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                final String text = (String) clipboard.getData(DataFlavor.stringFlavor);
                return parseFileList(text).toArray(new File[0]);
            }
        }
        return new File[0];
    }

    /**
     * Parses a list of files from text: one path or file: URI per line (as produced by file managers and by
     * {@link FileListSelection}). Lines are trimmed; empty lines and lines starting with '#' are ignored.
     */
    public static List<File> parseFileList(final String text) {
        final List<File> files = new ArrayList<>();
        if (text == null) {
            return files;
        }
        for (String line : text.split("\\r?\\n|\\r")) {
            final String value = line.trim();
            if (value.isEmpty() || value.startsWith("#")) {
                continue;
            }
            if (value.regionMatches(true, 0, "file:", 0, 5)) {
                try {
                    files.add(new File(new URI(value)));
                    continue;
                } catch (Exception e) {
                    // not a valid URI: use as path below
                }
            }
            files.add(new File(value));
        }
        return files;
    }
}
