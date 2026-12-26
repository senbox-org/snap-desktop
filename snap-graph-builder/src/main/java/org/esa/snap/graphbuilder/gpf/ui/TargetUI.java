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

import org.esa.snap.core.dataio.ProductIOPlugInManager;
import org.esa.snap.core.dataio.ProductWriterPlugIn;
import org.esa.snap.core.gpf.ui.TargetProductSelector;
import org.esa.snap.core.gpf.ui.TargetProductSelectorModel;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.core.util.io.FileUtils;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.rcp.actions.file.SaveProductAsAction;
import org.esa.snap.ui.AppContext;

import javax.swing.JComponent;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Writer OperatorUI
 * <p>
 * The name of the target follows the source product unless it was given: a name typed by the user, or one from the
 * graph. A graph saved by the Graph Builder also carries the automatic name of the product it was made with; it is
 * recognised by being the name of the first source product, and follows the source as well. A batch needs one target
 * per product: {@link #setNamePerProduct}.
 */
public class TargetUI extends BaseOperatorUI {

    TargetProductSelector targetProductSelector = null;
    private static final String FILE_PARAMETER = "file";
    private static final String FORMAT_PARAMETER = "formatName";
    private static final String defaultFileName = "target";
    // typed by the user
    private String typedName = null;
    // from the graph, not known to be an automatic name
    private String graphName = null;
    // name last derived from a source product
    private String automaticName = null;
    // name last shown by this class; another name in the model was typed
    private String shownName = null;
    // value of the file parameter last read or written here; another value comes from a graph
    private Object knownFile = null;
    private boolean namePerProduct = false;
    private AppContext appContext;
    private File initialProductDir;

    @Override
    public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {

        paramMap = parameterMap;
        targetProductSelector = new TargetProductSelector(new TargetProductSelectorModel(), true);
        this.appContext = appContext;

        File saveDir = null;
        final Object value = paramMap.get(FILE_PARAMETER);
        if (value != null) {
            final File file = value instanceof File ? (File) value : new File(value.toString());
            saveDir = file.getAbsoluteFile().getParentFile();
        }

        if (saveDir == null) {
            final String homeDirPath = SystemUtils.getUserHomeDir().getPath();
            final String savePath = SnapApp.getDefault() != null ?
                    SnapApp.getDefault().getPreferences().get(SaveProductAsAction.PREFERENCES_KEY_LAST_PRODUCT_DIR, homeDirPath) :
                    homeDirPath;
            saveDir = new File(savePath);
        }
        targetProductSelector.getModel().setProductDir(saveDir);
        initialProductDir = saveDir;

        initParameters();

        return targetProductSelector.createDefaultPanel();
    }

    @Override
    public void initParameters() {
        assert (paramMap != null);
        String format = "BEAM-DIMAP";

        final Object formatValue = paramMap.get(FORMAT_PARAMETER);
        if (formatValue != null) {
            format = (String) formatValue;
        }
        final String name = getTargetName();
        targetProductSelector.getProductNameTextField().setText(name);
        targetProductSelector.getModel().setProductName(name);
        shownName = targetProductSelector.getModel().getProductName();
        targetProductSelector.getModel().setFormatName(format);
    }

    private void readTypedName() {
        final String name = targetProductSelector.getModel().getProductName();
        if (shownName != null && !shownName.equals(name)) {
            // a cleared field asks for the automatic name again
            typedName = name == null || name.trim().isEmpty() ? null : name;
            graphName = null;
            shownName = name == null ? "" : name;
        }
    }

    private void readGraphName() {
        final Object fileValue = paramMap.get(FILE_PARAMETER);
        if (Objects.equals(fileValue, knownFile)) {
            return;
        }
        knownFile = fileValue;
        graphName = null;
        if (fileValue != null && !fileValue.toString().trim().isEmpty()) {
            final File file = fileValue instanceof File ? (File) fileValue : new File(fileValue.toString());
            final Object format = paramMap.get(FORMAT_PARAMETER);
            final String name = getProductName(file.getName(), format != null ? format.toString() : null);
            if (!name.equals(defaultFileName) && !name.equals(automaticName)) {
                graphName = name;
            }
        }
    }

    private String getTargetName() {
        readTypedName();
        readGraphName();
        if (sourceProducts != null && sourceProducts.length > 0 && sourceProducts[0] != null) {
            automaticName = OperatorUIUtils.toValidFileName(sourceProducts[0].getName());
            if (automaticName.equals(graphName)) {
                graphName = null;
            }
            if (namePerProduct) {
                return automaticName;
            }
        }
        if (typedName != null) {
            return typedName;
        }
        if (graphName != null) {
            return OperatorUIUtils.toValidFileName(graphName);
        }
        return automaticName != null ? automaticName : defaultFileName;
    }

    /**
     * Names each target after its source product, also if a name was typed: a run over several products must not
     * write them all to the same file.
     */
    public void setNamePerProduct(final boolean namePerProduct) {
        this.namePerProduct = namePerProduct;
    }

    /**
     * The product name of a target file: the name without the extension of the output format. Other dots are part
     * of the name ("subset_1.5km.dim" gives "subset_1.5km").
     */
    public static String getProductName(final String fileName, final String formatName) {
        // only the extensions of the output format are removed ("x.nc" written as BEAM-DIMAP keeps its name);
        // without a known format, the usual product extensions
        final List<String> extensions = new ArrayList<>();
        if (formatName == null || !ProductIOPlugInManager.getInstance().getWriterPlugIns(formatName).hasNext()) {
            extensions.addAll(Arrays.asList(".dim", ".tif", ".tiff", ".nc", ".h5", ".hdr", ".img", ".zarr", ".zip"));
        }
        if (formatName != null) {
            final Iterator<ProductWriterPlugIn> it = ProductIOPlugInManager.getInstance().getWriterPlugIns(formatName);
            while (it.hasNext()) {
                for (String ext : it.next().getDefaultFileExtensions()) {
                    extensions.add(0, ext.startsWith(".") ? ext : "." + ext);
                }
            }
        }
        final String lower = fileName.toLowerCase();
        for (String ext : extensions) {
            if (lower.endsWith(ext.toLowerCase()) && lower.length() > ext.length()) {
                return fileName.substring(0, fileName.length() - ext.length());
            }
        }
        return fileName;
    }

    /**
     * Sets the directory of the target (e.g. a folder chosen by a wizard); the name is kept.
     */
    public void setTargetDirectory(final File dir) {
        if (targetProductSelector != null && dir != null) {
            targetProductSelector.getModel().setProductDir(dir);
            initialProductDir = dir;
        }
    }

    @Override
    public UIValidation validateParameters() {
        if (targetProductSelector == null) {
            return new UIValidation(UIValidation.State.OK, "");
        }

        final String productName = targetProductSelector.getModel().getProductName();
        if (productName == null || productName.trim().isEmpty())
            return new UIValidation(UIValidation.State.ERROR, "Target product name not specified");
        if (!productName.trim().equals(OperatorUIUtils.toValidFileName(productName)))
            return new UIValidation(UIValidation.State.ERROR, "Target product name contains characters not allowed in file names: " + productName);
        final File dir = targetProductSelector.getModel().getProductDir();
        if (dir == null)
            return new UIValidation(UIValidation.State.ERROR, "Target directory not specified");
        if (dir.exists() && (!dir.isDirectory() || !dir.canWrite()))
            return new UIValidation(UIValidation.State.ERROR, "Target directory " + dir + " is not writable");
        final String format = targetProductSelector.getModel().getFormatName();
        if (format == null || !ProductIOPlugInManager.getInstance().getWriterPlugIns(format).hasNext())
            return new UIValidation(UIValidation.State.ERROR, "No writer available for format " + format);
        final File file = targetProductSelector.getModel().getProductFile();
        if (file == null)
            return new UIValidation(UIValidation.State.ERROR, "Target file not specified");

        return new UIValidation(UIValidation.State.OK, "");
    }

    @Override
    public void updateParameters() {
        if (targetProductSelector == null) {
            return;     // UI not created yet
        }

        readTypedName();
        if (knownFile != null && paramMap.get(FILE_PARAMETER) == null) {
            initParameters();       // the batch dialog removed the name of the graph
        }
        if (targetProductSelector.getModel().getProductName() != null) {
            knownFile = targetProductSelector.getModel().getProductFile();
            paramMap.put("file", knownFile);
            paramMap.put("formatName", targetProductSelector.getModel().getFormatName());

            final File dir = targetProductSelector.getModel().getProductDir();
            // remember a directory the user chose, not the one of every loaded graph
            if (dir != null && !dir.equals(initialProductDir) && SnapApp.getDefault() != null) {
                SnapApp.getDefault().getPreferences().put(SaveProductAsAction.PREFERENCES_KEY_LAST_PRODUCT_DIR, dir.getAbsolutePath());
            }
        }
    }
}
