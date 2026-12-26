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

import com.bc.ceres.swing.selection.SelectionChangeListener;
import org.esa.snap.graphbuilder.rcp.dialogs.ProductSetPanel;
import org.esa.snap.graphbuilder.rcp.dialogs.support.FileTable;
import org.esa.snap.ui.AppContext;

import javax.swing.JComponent;
import java.io.File;
import java.util.Map;

/**
 * Stack Reader Operator User Interface
 * User: lveci
 * Date: Feb 12, 2008
 */
public class ProductSetReaderOpUI extends BaseOperatorUI {

    private final FileTable productSetTable = new FileTable();
    private ProductSetPanel panel;

    @Override
    public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {

        initializeOperatorUI(operatorName, parameterMap);

        panel = new ProductSetPanel(appContext, "", productSetTable, false, true);
        initParameters();
        return panel;
    }

    private boolean tableLoaded = false;

    /**
     * Loads the table from the parameters once; afterwards the table is the authority (initParameters is called
     * again on every graph initialisation).
     */
    @Override
    public void initParameters() {
        if (tableLoaded) {
            return;
        }
        final Object value = paramMap.get("fileList");
        if (value instanceof Object[]) {
            final Object[] items = (Object[]) value;
            final String[] fList = new String[items.length];
            for (int i = 0; i < items.length; i++) {
                fList[i] = String.valueOf(items[i]).trim();
            }
            productSetTable.setFiles(fList);
        }
        tableLoaded = true;
    }

    @Override
    public void addSelectionChangeListener(SelectionChangeListener listener) {
        if (panel != null) {
            panel.addSelectionChangeListener(listener);
        }
    }

    @Override
    public UIValidation validateParameters() {
        if (panel != null && productSetTable.getFileList().length == 0) {
            return new UIValidation(UIValidation.State.ERROR, "No products in the product set");
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    @Override
    public void updateParameters() {
        if (panel == null) {
            return;     // UI not created: keep the parameters as loaded
        }

        // an empty table clears the list
        final File[] fileList = productSetTable.getFileList();
        final String[] fList = new String[fileList.length];
        for (int i = 0; i < fileList.length; ++i) {
            fList[i] = fileList[i].getAbsolutePath();
        }
        paramMap.put("fileList", fList);
    }

    public void setProductFileList(final File[] productFileList) {
        productSetTable.setFiles(productFileList);
        tableLoaded = true;
    }
}
