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
package org.esa.snap.graphbuilder.gpf.ui;

import org.esa.snap.core.util.SystemUtils;
import java.util.logging.Level;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.engine_utilities.gpf.CommonReaders;

import javax.swing.JList;
import java.awt.Dimension;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Helper functions for OperatorUIs
 */
public final class OperatorUIUtils {

    public final static String SOURCE_BAND_NAMES = "sourceBandNames";


    public static void initParamList(final JList paramList, final String[] availNames) {
        initParamList(paramList, availNames, null);
    }

    public static void initParamList(final JList paramList, final String[] availNames, final Object[] defaultSelection) {
        final List selectedValues = paramList.getSelectedValuesList();
        paramList.clearSelection();
        paramList.removeAll();
        paramList.setListData(availNames);
        paramList.setFixedCellWidth(200);
        paramList.setMinimumSize(new Dimension(50, 4));

        final int size = paramList.getModel().getSize();
        final List<Integer> indices = new ArrayList<>(size);

        for (Object selectedValue : selectedValues) {
            final String selValue = (String) selectedValue;

            for (int j = 0; j < size; ++j) {
                final String val = (String) paramList.getModel().getElementAt(j);
                if (val.equals(selValue)) {
                    indices.add(j);
                    break;
                }
            }
        }
        if (selectedValues.isEmpty() && defaultSelection != null) {
            int j = 0;
            for (String name : availNames) {
                for (Object defaultSel : defaultSelection) {
                    if (name.equals(defaultSel.toString())) {
                        indices.add(j);
                    }
                }
                ++j;
            }
        }
        setSelectedListIndices(paramList, indices);
    }

    public static void setSelectedListIndices(final JList list, final List<Integer> indices) {
        final int[] selIndex = new int[indices.size()];
        for (int i = 0; i < indices.size(); ++i) {
            selIndex[i] = indices.get(i);
        }
        list.setSelectedIndices(selIndex);
    }

    /**
     * Writes the selected list items to the parameter. An empty selection never overwrites a value that is already
     * set: most UIs populate the list without restoring the saved selection, so an empty selection does not mean
     * the user cleared it.
     */
    public static void updateParamList(final JList paramList, final Map<String, Object> paramMap, final String paramName) {
        updateParamList(paramList, paramMap, paramName, false);
    }

    /**
     * Writes the selected list items to the parameter.
     *
     * @param emptySelectionClears true for UIs that restore the saved selection into the list: then an empty
     *                             selection (with a populated list) is the user's choice and clears the parameter
     */
    public static void updateParamList(final JList paramList, final Map<String, Object> paramMap, final String paramName,
                                       final boolean emptySelectionClears) {
        final List selectedValues = paramList.getSelectedValuesList();
        final String names[] = new String[selectedValues.size()];
        int i = 0;
        for (Object selectedValue : selectedValues) {
            names[i++] = String.valueOf(selectedValue);
        }
        if (names.length == 0 && paramMap.get(paramName) != null &&
                (!emptySelectionClears || paramList.getModel().getSize() == 0))
            return;

        paramMap.put(paramName, names);
    }

    /**
     * @return the no-data value of the first band of the product file, or 0 if it cannot be read
     */
    public static double getNoDataValue(final File extFile) {
        Product product = null;
        try {
            product = CommonReaders.readProduct(extFile);
            if (product != null && product.getNumBands() > 0)
                return product.getBandAt(0).getNoDataValue();
        } catch (Exception e) {
            SystemUtils.LOG.log(Level.WARNING, "Unable to read the no-data value of " + extFile, e);
        } finally {
            if (product != null) {
                product.dispose();
            }
        }
        return 0;
    }

    private static final String ILLEGAL_FILE_NAME_CHARS = "\\/:*?\"<>|";

    /**
     * Replaces characters that are not allowed in file names on common file systems (\ / : * ? " < > | and control
     * characters) by '_'. Other characters, including spaces and dots, are kept.
     */
    public static String toValidFileName(final String name) {
        if (name == null) {
            return null;
        }
        final StringBuilder sb = new StringBuilder(name.length());
        for (char c : name.toCharArray()) {
            sb.append(c < 32 || ILLEGAL_FILE_NAME_CHARS.indexOf(c) >= 0 ? '_' : c);
        }
        return sb.toString().trim();
    }
}
