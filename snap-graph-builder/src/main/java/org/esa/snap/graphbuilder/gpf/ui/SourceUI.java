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

import com.bc.ceres.swing.selection.SelectionChangeEvent;
import com.bc.ceres.swing.selection.SelectionChangeListener;
import org.esa.snap.core.dataio.DecodeQualification;
import org.esa.snap.core.dataio.ProductIOPlugInManager;
import org.esa.snap.core.dataio.ProductReaderPlugIn;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.gpf.ui.SourceProductSelector;
import org.esa.snap.core.metadata.MetadataInspector;
import org.esa.snap.core.util.GeoUtils;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.core.util.io.FileUtils;
import org.esa.snap.core.util.math.MathUtils;
import org.esa.snap.engine_utilities.gpf.CommonReaders;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.loading.SwingUtils;
import org.esa.snap.ui.product.ProductSubsetByPolygonUiComponents;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;

import javax.swing.*;
import javax.swing.event.ChangeEvent;
import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;


/**
 * Reader OperatorUI
 */
public class SourceUI extends BaseOperatorUI {


    private static final int MIN_SCENE_VALUE = 0;
    private static final String FILE_PARAMETER = "file";
    private static final String FORMAT_PARAMETER = "formatName";
    private static final String USE_ADVANCED_OPTIONS_PARAMETER = "useAdvancedOptions";
    private static final String BAND_LIST_PARAMETER = "bandNames";
    private static final String MASK_LIST_PARAMETER = "maskNames";
    private static final String PIXEL_REGION_PARAMETER = "pixelRegion";
    private static final String GEOMETRY_REGION_PARAMETER = "geometryRegion";
    private static final String POLYGON_REGION_PARAMETER = "polygonRegion";
    private static final String COPY_METADATA_PARAMETER = "copyMetadata";
    private static final String ANY_FORMAT = "Any Format";
    private boolean isInitialized = false;
    private boolean initializing = false;
    // input file of the graph that does not exist (moved/deleted); kept until the user selects another product
    private File missingFile = null;
    // polygon region loaded from the graph, kept while the user does not load another vector file
    private Object loadedPolygonRegion = null;
    // geometry region loaded from the graph, written unchanged until the user edits the region
    private Geometry loadedGeometryRegion = null;
    private static final String BAND_LIST_ALIAS = "sourceBands";
    private static final String MASK_LIST_ALIAS = "sourceMasks";
    private final JList bandList = new JList();
    private final JList maskList = new JList();
    SourceProductSelector sourceProductSelector = null;
    private JComboBox<String> formatNameComboBox = new JComboBox<>();
    private JButton advancedOptionsBtn = new JButton("Advanced options");
    private JPanel advancedOptionsPanel = new JPanel(new GridBagLayout());
    private AtomicBoolean updatingUI = new AtomicBoolean(false);
    private JCheckBox copyMetadata = new JCheckBox("Copy Metadata", true);
    private JRadioButton pixelCoordRadio = new JRadioButton("Pixel Coordinates");
    private JRadioButton geoCoordRadio = new JRadioButton("Geographic Coordinates");
    private final JRadioButton vectorFileRadio = new JRadioButton("Polygon");
    private JPanel pixelPanel = new JPanel(new GridBagLayout());
    private JPanel geoPanel = new JPanel(new GridBagLayout());
    private final ProductSubsetByPolygonUiComponents productSubsetByPolygonUiComponents = new ProductSubsetByPolygonUiComponents(this.geoPanel);
    private final JPanel vectorFilePanel = productSubsetByPolygonUiComponents.getImportVectorFilePanel();
    private JSpinner pixelCoordXSpinner;
    private JSpinner pixelCoordYSpinner;
    private JSpinner pixelCoordWidthSpinner;
    private JSpinner pixelCoordHeightSpinner;
    private JSpinner geoCoordWestLongSpinner;
    private JSpinner geoCoordEastLongSpinner;
    private JSpinner geoCoordNorthLatSpinner;
    private JSpinner geoCoordSouthLatSpinner;

    private static List<String> getFormatsForFile(final File file) {
        final Iterator<ProductReaderPlugIn> allReaderPlugIns = ProductIOPlugInManager.getInstance().getAllReaderPlugIns();
        final List<String> formatNameList = new ArrayList<>();

        while (allReaderPlugIns.hasNext()) {
            ProductReaderPlugIn reader = allReaderPlugIns.next();
            String[] formatNames = reader.getFormatNames();
            for (String formatName : formatNames) {
                if ((file == null || reader.getDecodeQualification(file) != DecodeQualification.UNABLE) &&
                        !formatNameList.contains(formatName)) {
                    formatNameList.add(formatName);
                }
            }
        }
        formatNameList.sort(String::compareTo);
        formatNameList.add(0, ANY_FORMAT);

        return formatNameList;
    }

    @Override
    public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {

        paramMap = parameterMap;
        sourceProductSelector = new SourceProductSelector(appContext);
        sourceProductSelector.initProducts();
        sourceProductSelector.addSelectionChangeListener(new SourceSelectionChangeListener());

        final JComponent panel = createPanel();
        initParameters();
        final Product selectedProduct = sourceProductSelector.getSelectedProduct();
        if (selectedProduct != null) {
            updateFormatNamesCombo(selectedProduct.getFileLocation());
            resetProductSubsetByPolygon(selectedProduct);
        }
        final Object graphFormat = paramMap.get(FORMAT_PARAMETER);
        if (graphFormat != null) {
            selectFormat(graphFormat.toString());     // the graph's format, also if not offered for this file
        }
        return new JScrollPane(panel);
    }

    /**
     * Refills the format combo with the formats able to read the file, keeping the current selection.
     */
    private void updateFormatNamesCombo(final File file) {
        if (file == null) {
            return;
        }
        final Object selected = formatNameComboBox.getSelectedItem();
        final List<String> formatNameList = getFormatsForFile(file);

        formatNameComboBox.removeAllItems();
        for (String format : formatNameList) {
            formatNameComboBox.addItem(format);
        }
        // keep the format only if it can read the new product; otherwise let SNAP decide
        if (selected != null && formatNameList.contains(selected.toString())) {
            formatNameComboBox.setSelectedItem(selected);
        } else {
            formatNameComboBox.setSelectedItem(ANY_FORMAT);
        }
    }

    private void selectFormat(final String format) {
        boolean found = false;
        for (int i = 0; i < formatNameComboBox.getItemCount(); i++) {
            if (format.equals(formatNameComboBox.getItemAt(i))) {
                found = true;
                break;
            }
        }
        if (!found) {
            // keep a format from the graph even if it is not offered for the current file
            formatNameComboBox.addItem(format);
        }
        formatNameComboBox.setSelectedItem(format);
    }

    /**
     * Restores the UI from the parameters, once: input product, format and all advanced options.
     */
    @Override
    public void initParameters() {
        if (isInitialized) {
            return;
        }
        assert (paramMap != null);
        isInitialized = true;   // set first: setSourceProducts() below calls initParameters() again
        initializing = true;
        try {
            final Object fileValue = paramMap.get(FILE_PARAMETER);
            if (fileValue != null) {
                final File file = fileValue instanceof File ? (File) fileValue : new File(fileValue.toString());
                if (file.exists()) {
                    setSelectedAsInitialProduct(file);
                } else {
                    missingFile = file;
                }
                if (missingFile != null && sourceProductSelector != null) {
                    // show no product, so that choosing any product (also the one shown before) is a selection
                    sourceProductSelector.setSelectedProduct(null);
                }
            }
            final Object formatValue = paramMap.get(FORMAT_PARAMETER);
            if (formatValue != null) {
                selectFormat(formatValue.toString());
            } else {
                formatNameComboBox.setSelectedItem(ANY_FORMAT);
            }
            restoreAdvancedOptions();
        } finally {
            initializing = false;
        }
        advancedOptionsBtn.setEnabled(getSelectedProduct() != null || advancedOptionsPanel.isVisible());
    }

    private void restoreAdvancedOptions() {
        final Object useAdvanced = paramMap.get(USE_ADVANCED_OPTIONS_PARAMETER);
        if (Boolean.TRUE.equals(useAdvanced) || "true".equals(String.valueOf(useAdvanced))) {
            advancedOptionsPanel.setVisible(true);
            advancedOptionsBtn.setText("Without Advanced options");
        }
        final Object copyMeta = paramMap.get(COPY_METADATA_PARAMETER);
        if (copyMeta != null) {
            copyMetadata.setSelected(Boolean.parseBoolean(String.valueOf(copyMeta)));
        }

        if (missingFile != null) {
            // the selector shows some other product: nothing is restored against it, and updateParameters keeps
            // all parameters of the graph until the user selects the input
            return;
        }
        final Product prod = sourceProductSelector != null ? sourceProductSelector.getSelectedProduct() : null;
        if (prod != null) {
            setSourceProducts(new Product[]{prod});
            OperatorUIUtils.initParamList(bandList, getBandNames(), listValue(BAND_LIST_PARAMETER, BAND_LIST_ALIAS));
            OperatorUIUtils.initParamList(maskList, getGeometries(), listValue(MASK_LIST_PARAMETER, MASK_LIST_ALIAS));
        }

        final Object pixelRegion = paramMap.get(PIXEL_REGION_PARAMETER);
        final Object geometryRegion = paramMap.get(GEOMETRY_REGION_PARAMETER);
        final Object polygonRegion = paramMap.get(POLYGON_REGION_PARAMETER);
        if (polygonRegion != null) {
            loadedPolygonRegion = polygonRegion;
            selectRegionType(vectorFileRadio);
        } else if (geometryRegion instanceof Geometry) {
            loadedGeometryRegion = (Geometry) geometryRegion;
            final Envelope env = loadedGeometryRegion.getEnvelopeInternal();
            updatingUI.set(true);
            try {
                geoCoordNorthLatSpinner.setValue(MathUtils.crop(env.getMaxY(), -90.0, 90.0));
                geoCoordSouthLatSpinner.setValue(MathUtils.crop(env.getMinY(), -90.0, 90.0));
                geoCoordWestLongSpinner.setValue(MathUtils.crop(env.getMinX(), -180.0, 180.0));
                geoCoordEastLongSpinner.setValue(MathUtils.crop(env.getMaxX(), -180.0, 180.0));
                if (prod != null) {
                    geoCodingChange();      // pixel fields for display; the loaded geometry is written unchanged
                }
            } finally {
                updatingUI.set(false);
            }
            selectRegionType(geoCoordRadio);
        } else if (pixelRegion instanceof Rectangle) {
            final Rectangle r = (Rectangle) pixelRegion;
            updatingUI.set(true);
            try {
                pixelCoordXSpinner.setValue(Math.max(0, r.x));
                pixelCoordYSpinner.setValue(Math.max(0, r.y));
                pixelCoordWidthSpinner.setValue(Math.max(0, r.width));
                pixelCoordHeightSpinner.setValue(Math.max(0, r.height));
            } finally {
                updatingUI.set(false);
            }
            selectRegionType(pixelCoordRadio);
            if (prod != null) {
                pixelPanelChanged();
                syncLatLonWithXYParams();
            }
        }
    }

    private Object[] listValue(final String name, final String alias) {
        Object value = paramMap.get(name);
        if (value == null) {
            value = paramMap.get(alias);
        }
        if (value instanceof Object[]) {
            return (Object[]) value;
        }
        return value != null ? value.toString().split(",") : null;
    }

    private void selectRegionType(final JRadioButton radio) {
        radio.setSelected(true);
        pixelPanel.setVisible(radio == pixelCoordRadio);
        geoPanel.setVisible(radio == geoCoordRadio);
        vectorFilePanel.setVisible(radio == vectorFileRadio);
    }

    @Override
    public void dispose() {
        if (sourceProductSelector != null) {
            sourceProductSelector.releaseProducts();
        }
    }

    @Override
    public void addSelectionChangeListener(SelectionChangeListener listener) {
        if (sourceProductSelector != null) {
            sourceProductSelector.addSelectionChangeListener(listener);
        }
    }

    private void setSelectedAsInitialProduct(File file) {
        try {
            Product srcProduct = null;
            // check if product is already opened
            final Product[] openedProducts = SnapApp.getDefault().getProductManager().getProducts();
            for (Product openedProduct : openedProducts) {
                if (file.equals(openedProduct.getFileLocation())) {
                    srcProduct = openedProduct;
                    break;
                }
            }
            if (srcProduct == null) {
                srcProduct = CommonReaders.readProduct(file);
                if (srcProduct == null) {
                    missingFile = file;     // no reader: reported by validateParameters
                    return;
                }
                SnapApp.getDefault().getProductManager().addProduct(srcProduct);
            }
            if (sourceProductSelector.getSelectedProduct() == null ||
                    !file.equals(sourceProductSelector.getSelectedProduct().getFileLocation())) {
                sourceProductSelector.setSelectedProduct(srcProduct);
            }
        } catch (IOException e) {
            SystemUtils.LOG.log(Level.WARNING, "Unable to read " + file, e);
            missingFile = file;
        }
    }

    @Override
    public UIValidation validateParameters() {
        if (missingFile != null) {
            return new UIValidation(UIValidation.State.ERROR, "Source product " + missingFile.getPath() +
                    " does not exist or cannot be read. Please select the source product.");
        }
        if (sourceProductSelector != null && sourceProductSelector.getSelectedProduct() == null) {
            return new UIValidation(UIValidation.State.ERROR, "Source product not selected");
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    @Override
    public void updateParameters() {
        if (pixelCoordXSpinner == null) {
            return;     // UI not created yet
        }
        if (missingFile != null) {
            return;     // input missing: the parameters of the graph are kept unchanged
        }
        boolean runValidate = false;
        if (sourceProductSelector != null) {
            final Product prod = sourceProductSelector.getSelectedProduct();
            if (prod != null && prod.getFileLocation() != null) {
                final Object current = paramMap.get(FILE_PARAMETER);
                final File currentProductFileLocation = current instanceof File ? (File) current : null;
                paramMap.put(FILE_PARAMETER, prod.getFileLocation());
                if (currentProductFileLocation == null || !currentProductFileLocation.equals(prod.getFileLocation()) ||
                        !hasSourceProducts()) {
                    // sourceProducts from BaseOperatorUI should be populated in order to be able to later obtain getBandNames(), getGeometries(),
                    // therefore calling setSourceProduct(prod); would not be enough, setSourceProducts() is needed
                    setSourceProducts(new Product[]{prod});
                    OperatorUIUtils.initParamList(bandList, getBandNames());
                    OperatorUIUtils.initParamList(maskList, getGeometries());
                    pixelPanelChanged();
                    geoCodingChange();
                    runValidate = true;
                }
            }
        }
        String selectedFormat = (String) formatNameComboBox.getSelectedItem();
        if (selectedFormat != null && selectedFormat.equals(ANY_FORMAT)) {
            selectedFormat = null;
        }
        paramMap.put(FORMAT_PARAMETER, selectedFormat);
        paramMap.put(USE_ADVANCED_OPTIONS_PARAMETER, advancedOptionsPanel.isVisible());
        // the selection is restored into the lists, so an empty selection clears them
        OperatorUIUtils.updateParamList(bandList, paramMap, BAND_LIST_PARAMETER, true);
        OperatorUIUtils.updateParamList(maskList, paramMap, MASK_LIST_PARAMETER, true);
        paramMap.remove(BAND_LIST_ALIAS);
        paramMap.remove(MASK_LIST_ALIAS);
        paramMap.remove(PIXEL_REGION_PARAMETER);
        paramMap.remove(GEOMETRY_REGION_PARAMETER);
        paramMap.remove(POLYGON_REGION_PARAMETER);
        final Rectangle pixelRegion = new Rectangle(((Number) pixelCoordXSpinner.getValue()).intValue(), ((Number) pixelCoordYSpinner.getValue()).intValue(), ((Number) pixelCoordWidthSpinner.getValue()).intValue(), ((Number) pixelCoordHeightSpinner.getValue()).intValue());
        if (pixelCoordRadio.isSelected()) {
            paramMap.put(PIXEL_REGION_PARAMETER, pixelRegion);
        }
        if (geoCoordRadio.isSelected()) {
            final Geometry geometry = loadedGeometryRegion != null ? loadedGeometryRegion : getGeometry();
            if (geometry != null) {
                paramMap.put(GEOMETRY_REGION_PARAMETER, geometry);
            }
        }
        if (vectorFileRadio.isSelected()) {
            final Object polygon = getPolygon();
            paramMap.put(POLYGON_REGION_PARAMETER, polygon != null ? polygon : loadedPolygonRegion);
        }
        paramMap.put(COPY_METADATA_PARAMETER, copyMetadata.isSelected());

        if (runValidate) {
            validateParameters();
        }
    }

    public void updateAdvancedOptionsUIAtProductChange() {
        if (sourceProductSelector != null) {
            advancedOptionsBtn.setEnabled(sourceProductSelector.getSelectedProduct() != null);

            final Product prod = sourceProductSelector.getSelectedProduct();
            if (prod != null && prod.getFileLocation() != null) {
                final Object current = paramMap.get(FILE_PARAMETER);
                final File currentProductFileLocation = current instanceof File ? (File) current : null;
                if (currentProductFileLocation == null || !currentProductFileLocation.equals(prod.getFileLocation())) {
                    // for same types of products (with identical band names) the selected bands/masks are kept, therefore clear the selection when input product changes
                    bandList.clearSelection();
                    maskList.clearSelection();

                    // reset default visible coords panel
                    pixelCoordRadio.setSelected(true);
                    pixelPanel.setVisible(true);
                    geoPanel.setVisible(false);
                    vectorFilePanel.setVisible(false);

                    // also reset pixel coords
                    pixelCoordXSpinner.setValue(0);
                    pixelCoordYSpinner.setValue(0);
                    pixelCoordWidthSpinner.setValue(Integer.MAX_VALUE);
                    pixelCoordHeightSpinner.setValue(Integer.MAX_VALUE);

                    // trigger the calculation of product bounds
                    pixelPanelChanged();
                    // sync geo coords
                    syncLatLonWithXYParams();
                    // reset subset polygon
                    resetProductSubsetByPolygon(prod);
                    loadedPolygonRegion = null;
                }
            }
        }
    }

    public void setSourceProduct(final Product product) {
        if (sourceProductSelector != null) {
            sourceProductSelector.setSelectedProduct(product);
            if (product != null && product.getFileLocation() != null) {
                paramMap.put(FILE_PARAMETER, product.getFileLocation());
            }
        }
    }

    private JComponent createPanel() {
        int gapBetweenRows = 10;
        int gapBetweenColumns = 10;

        initPixelCoordUIComponents();
        initGeoCoordUIComponents();

        createPixelPanel(gapBetweenColumns, gapBetweenRows);
        createGeoCodingPanel(gapBetweenColumns, gapBetweenRows);

        pixelCoordRadio.setSelected(true);
        pixelCoordRadio.setActionCommand("pixelCoordRadio");
        geoCoordRadio.setActionCommand("geoCoordRadio");
        vectorFileRadio.setActionCommand("vectorFileRadio");
        ButtonGroup group = new ButtonGroup();
        group.add(pixelCoordRadio);
        group.add(geoCoordRadio);
        group.add(vectorFileRadio);
        advancedOptionsBtn.addActionListener(e -> {
            advancedOptionsPanel.setVisible(!advancedOptionsPanel.isVisible());
            advancedOptionsBtn.setText(advancedOptionsPanel.isVisible() ? "Without Advanced options" : "Advanced options");
        });
        advancedOptionsBtn.setEnabled(sourceProductSelector.getSelectedProduct() != null);
        pixelCoordRadio.addActionListener(e -> {
            pixelPanel.setVisible(true);
            geoPanel.setVisible(false);
            vectorFilePanel.setVisible(false);
        });
        geoCoordRadio.addActionListener(e -> {
            pixelPanel.setVisible(false);
            geoPanel.setVisible(true);
            vectorFilePanel.setVisible(false);
        });
        vectorFileRadio.addActionListener(e -> {
            pixelPanel.setVisible(false);
            geoPanel.setVisible(false);
            vectorFilePanel.setVisible(true);
        });

        JPanel contentPanel = new JPanel(new GridBagLayout());

        GridBagConstraints gbc = SwingUtils.buildConstraints(0, 0, GridBagConstraints.HORIZONTAL, GridBagConstraints.WEST, 2, 1, 0, 0);
        JPanel productSelectionPanel = sourceProductSelector.createDefaultPanel();
        productSelectionPanel.setMinimumSize(new Dimension(600, 70));
        productSelectionPanel.setPreferredSize(new Dimension(600, 70));
        contentPanel.add(productSelectionPanel, gbc);
        gbc = SwingUtils.buildConstraints(0, 1, GridBagConstraints.NONE, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        contentPanel.add(new JLabel("Data Format:"), gbc);
        gbc = SwingUtils.buildConstraints(1, 1, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        formatNameComboBox.setToolTipText("Select 'Any Format' to let SNAP decide");
        contentPanel.add(formatNameComboBox, gbc);
        gbc = SwingUtils.buildConstraints(0, 2, GridBagConstraints.NONE, GridBagConstraints.WEST, 1, 1, gapBetweenRows, 0);
        contentPanel.add(advancedOptionsBtn, gbc);
        gbc = SwingUtils.buildConstraints(0, 3, GridBagConstraints.BOTH, GridBagConstraints.WEST, 2, 1, 0, 0);
        advancedOptionsPanel.setVisible(false);
        contentPanel.add(advancedOptionsPanel, gbc);
        gbc = SwingUtils.buildConstraints(0, 4, GridBagConstraints.BOTH, GridBagConstraints.WEST, 2, 1, 0, 0);
        contentPanel.add(new JPanel(), gbc);

        gbc = SwingUtils.buildConstraints(0, 0, GridBagConstraints.NONE, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        advancedOptionsPanel.add(new JLabel("Source Bands:"), gbc);
        gbc = SwingUtils.buildConstraints(1, 0, GridBagConstraints.BOTH, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        advancedOptionsPanel.add(new JScrollPane(bandList), gbc);

        gbc = SwingUtils.buildConstraints(0, 1, GridBagConstraints.NONE, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        advancedOptionsPanel.add(copyMetadata, gbc);
        gbc = SwingUtils.buildConstraints(0, 2, GridBagConstraints.NONE, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        advancedOptionsPanel.add(new JLabel("Source Masks:"), gbc);
        gbc = SwingUtils.buildConstraints(1, 2, GridBagConstraints.BOTH, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        advancedOptionsPanel.add(new JScrollPane(maskList), gbc);

        JPanel regionTypePanel = new JPanel(new GridLayout(1, 3));
        regionTypePanel.add(pixelCoordRadio);
        regionTypePanel.add(geoCoordRadio);
        regionTypePanel.add(vectorFileRadio);

        gbc = SwingUtils.buildConstraints(0, 3, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 2, 1, gapBetweenRows, 0);
        advancedOptionsPanel.add(regionTypePanel, gbc);

        gbc = SwingUtils.buildConstraints(0, 4, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 2, 1, gapBetweenRows, 0);
        advancedOptionsPanel.add(pixelPanel, gbc);

        gbc = SwingUtils.buildConstraints(0, 5, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 2, 1, gapBetweenRows, 0);
        advancedOptionsPanel.add(geoPanel, gbc);
        geoPanel.setVisible(false);

        gbc = SwingUtils.buildConstraints(0, 6, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 2, 1, gapBetweenRows, 0);
        advancedOptionsPanel.add(vectorFilePanel, gbc);
        vectorFilePanel.setVisible(false);

        return contentPanel;
    }

    private void initPixelCoordUIComponents() {
        pixelCoordXSpinner = new JSpinner(new SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 25));
        pixelCoordXSpinner.getModel().setValue(MIN_SCENE_VALUE);
        pixelCoordXSpinner.setToolTipText("Start X co-ordinate given in pixels");
        pixelCoordXSpinner.addChangeListener(this::updateUIStatePixelCoordsChanged);

        pixelCoordYSpinner = new JSpinner(new SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 25));
        pixelCoordYSpinner.getModel().setValue(MIN_SCENE_VALUE);
        pixelCoordYSpinner.setToolTipText("Start Y co-ordinate given in pixels");
        pixelCoordYSpinner.addChangeListener(this::updateUIStatePixelCoordsChanged);

        pixelCoordWidthSpinner = new JSpinner(new SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 25));
        pixelCoordWidthSpinner.getModel().setValue(Integer.MAX_VALUE);
        pixelCoordWidthSpinner.setToolTipText("Product width");
        pixelCoordWidthSpinner.addChangeListener(this::updateUIStatePixelCoordsChanged);

        pixelCoordHeightSpinner = new JSpinner(new SpinnerNumberModel(0, 0, Integer.MAX_VALUE, 25));
        pixelCoordHeightSpinner.getModel().setValue(Integer.MAX_VALUE);
        pixelCoordHeightSpinner.setToolTipText("Product height");
        pixelCoordHeightSpinner.addChangeListener(this::updateUIStatePixelCoordsChanged);
    }

    private void initGeoCoordUIComponents() {
        geoCoordNorthLatSpinner = new JSpinner(new SpinnerNumberModel(0.0, -90.0, 90.0, 1.0));
        geoCoordNorthLatSpinner.getModel().setValue(90.0);
        geoCoordNorthLatSpinner.setToolTipText("North bound latitude (°)");
        geoCoordNorthLatSpinner.addChangeListener(this::updateUIStateGeoCoordsChanged);

        geoCoordWestLongSpinner = new JSpinner(new SpinnerNumberModel(0.0, -180.0, 180.0, 1.0));
        geoCoordWestLongSpinner.getModel().setValue(-180.0);
        geoCoordWestLongSpinner.setToolTipText("West bound longitude (°)");
        geoCoordWestLongSpinner.addChangeListener(this::updateUIStateGeoCoordsChanged);

        geoCoordSouthLatSpinner = new JSpinner(new SpinnerNumberModel(0.0, -90.0, 90.0, 1.0));
        geoCoordSouthLatSpinner.getModel().setValue(-90.0);
        geoCoordSouthLatSpinner.setToolTipText("South bound latitude (°)");
        geoCoordSouthLatSpinner.addChangeListener(this::updateUIStateGeoCoordsChanged);

        geoCoordEastLongSpinner = new JSpinner(new SpinnerNumberModel(0.0, -180.0, 180.0, 1.0));
        geoCoordEastLongSpinner.getModel().setValue(180.0);
        geoCoordEastLongSpinner.setToolTipText("East bound longitude (°)");
        geoCoordEastLongSpinner.addChangeListener(this::updateUIStateGeoCoordsChanged);
    }

    private void createPixelPanel(int gapBetweenColumns, int gapBetweenRows) {
        GridBagConstraints pixgbc = SwingUtils.buildConstraints(0, 0, GridBagConstraints.BOTH, GridBagConstraints.CENTER, 1, 1, 0, 0);
        pixelPanel.add(new JLabel("SceneX:"), pixgbc);
        pixgbc = SwingUtils.buildConstraints(1, 0, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, 0, gapBetweenColumns);
        pixelPanel.add(pixelCoordXSpinner, pixgbc);

        pixgbc = SwingUtils.buildConstraints(0, 1, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        pixelPanel.add(new JLabel("SceneY:"), pixgbc);
        pixgbc = SwingUtils.buildConstraints(1, 1, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        pixelPanel.add(pixelCoordYSpinner, pixgbc);

        pixgbc = SwingUtils.buildConstraints(0, 2, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        pixelPanel.add(new JLabel("Scene width:"), pixgbc);
        pixgbc = SwingUtils.buildConstraints(1, 2, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        pixelPanel.add(pixelCoordWidthSpinner, pixgbc);

        pixgbc = SwingUtils.buildConstraints(0, 3, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        pixelPanel.add(new JLabel("Scene height:"), pixgbc);
        pixgbc = SwingUtils.buildConstraints(1, 3, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        pixelPanel.add(pixelCoordHeightSpinner, pixgbc);
    }

    private void createGeoCodingPanel(int gapBetweenColumns, int gapBetweenRows) {
        GridBagConstraints geobc = SwingUtils.buildConstraints(0, 0, GridBagConstraints.BOTH, GridBagConstraints.CENTER, 1, 1, 0, 0);
        geoPanel.add(new JLabel("North latitude bound:"), geobc);
        geobc = SwingUtils.buildConstraints(1, 0, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, 0, gapBetweenColumns);
        geoPanel.add(geoCoordNorthLatSpinner, geobc);

        geobc = SwingUtils.buildConstraints(0, 1, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        geoPanel.add(new JLabel("West longitude bound:"), geobc);
        geobc = SwingUtils.buildConstraints(1, 1, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        geoPanel.add(geoCoordWestLongSpinner, geobc);

        geobc = SwingUtils.buildConstraints(0, 2, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        geoPanel.add(new JLabel("South latitude bound:"), geobc);
        geobc = SwingUtils.buildConstraints(1, 2, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        geoPanel.add(geoCoordSouthLatSpinner, geobc);

        geobc = SwingUtils.buildConstraints(0, 3, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, 0);
        geoPanel.add(new JLabel("East longitude bound:"), geobc);
        geobc = SwingUtils.buildConstraints(1, 3, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 1, 1, gapBetweenRows, gapBetweenColumns);
        geoPanel.add(geoCoordEastLongSpinner, geobc);
    }

    private void updateUIStatePixelCoordsChanged(ChangeEvent event) {
        if (updatingUI.compareAndSet(false, true)) {
            try {
                if (!initializing) {
                    loadedGeometryRegion = null;    // the user edits the region
                }
                if (event != null && pixelCoordRadio.isEnabled()) {
                    pixelPanelChanged();
                    syncLatLonWithXYParams();
                }
            } finally {
                updatingUI.set(false);
            }
        }
    }

    private void updateUIStateGeoCoordsChanged(ChangeEvent event) {
        if (updatingUI.compareAndSet(false, true)) {
            try {
                if (!initializing) {
                    loadedGeometryRegion = null;    // the user edits the region
                }
                if (event != null && geoCoordRadio.isEnabled()) {
                    geoCodingChange();
                }
            } finally {
                updatingUI.set(false);
            }
        }
    }

    private Product getSelectedProduct() {
        return sourceProductSelector != null ? sourceProductSelector.getSelectedProduct() : null;
    }

    /**
     * Clamps the pixel region to the product: 0 <= x < width, 1 <= w <= width - x (same for y/h).
     */
    static Rectangle clampRegion(int x1, int y1, int w, int h, final int productWidth, final int productHeight) {
        x1 = Math.max(0, Math.min(x1, productWidth - 1));
        y1 = Math.max(0, Math.min(y1, productHeight - 1));
        w = Math.max(1, Math.min(w, productWidth - x1));
        h = Math.max(1, Math.min(h, productHeight - y1));
        return new Rectangle(x1, y1, w, h);
    }

    private void pixelPanelChanged() {
        final Product prod = getSelectedProduct();
        if (prod == null) {
            return;
        }
        final Rectangle r = clampRegion(((Number) pixelCoordXSpinner.getValue()).intValue(),
                                        ((Number) pixelCoordYSpinner.getValue()).intValue(),
                                        ((Number) pixelCoordWidthSpinner.getValue()).intValue(),
                                        ((Number) pixelCoordHeightSpinner.getValue()).intValue(),
                                        prod.getSceneRasterWidth(), prod.getSceneRasterHeight());

        pixelCoordXSpinner.setValue(r.x);
        pixelCoordYSpinner.setValue(r.y);
        pixelCoordWidthSpinner.setValue(r.width);
        pixelCoordHeightSpinner.setValue(r.height);
    }

    private void geoCodingChange() {
        final GeoPos geoPos1 = new GeoPos((Double) geoCoordNorthLatSpinner.getValue(),
                (Double) geoCoordWestLongSpinner.getValue());
        final GeoPos geoPos2 = new GeoPos((Double) geoCoordSouthLatSpinner.getValue(),
                (Double) geoCoordEastLongSpinner.getValue());

        updateXYParams(geoPos1, geoPos2);
    }

    private void syncLatLonWithXYParams() {
        final Product selected = getSelectedProduct();
        final GeoCoding geoCoding = selected != null ? selected.getSceneGeoCoding() : null;
        if (geoCoding != null) {
            // centres of the first and last pixel; geoBoxToPixelRegion maps them back to the same region
            final int x = (Integer) pixelCoordXSpinner.getValue();
            final int y = (Integer) pixelCoordYSpinner.getValue();
            final PixelPos pixelPos1 = new PixelPos(x + 0.5, y + 0.5);
            final PixelPos pixelPos2 = new PixelPos(x + (Integer) pixelCoordWidthSpinner.getValue() - 0.5,
                                                    y + (Integer) pixelCoordHeightSpinner.getValue() - 0.5);

            final GeoPos geoPos1 = geoCoding.getGeoPos(pixelPos1, null);
            final GeoPos geoPos2 = geoCoding.getGeoPos(pixelPos2, null);
            if (geoPos1.isValid()) {
                double lat = geoPos1.getLat();
                lat = MathUtils.crop(lat, -90.0, 90.0);
                geoCoordNorthLatSpinner.setValue(lat);
                double lon = geoPos1.getLon();
                lon = MathUtils.crop(lon, -180.0, 180.0);
                geoCoordWestLongSpinner.setValue(lon);
            }
            if (geoPos2.isValid()) {
                double lat = geoPos2.getLat();
                lat = MathUtils.crop(lat, -90.0, 90.0);
                geoCoordSouthLatSpinner.setValue(lat);
                double lon = geoPos2.getLon();
                lon = MathUtils.crop(lon, -180.0, 180.0);
                geoCoordEastLongSpinner.setValue(lon);
            }
        }
    }

    /**
     * Converts a geographic box to the pixel region it covers, clipped to the product; null if it does not
     * intersect the product or the product has no geo-coding.
     */
    private Rectangle geoBoxToPixelRegion(GeoPos geoPos1, GeoPos geoPos2, boolean invalidAsProductCorner) {
        final Product prod = getSelectedProduct();
        if (prod == null || prod.getSceneGeoCoding() == null) {
            return null;
        }
        final GeoCoding geoCoding = prod.getSceneGeoCoding();
        final int productWidth = prod.getSceneRasterWidth();
        final int productHeight = prod.getSceneRasterHeight();
        final PixelPos pixelPos1 = geoCoding.getPixelPos(geoPos1, null);
        final PixelPos pixelPos2 = geoCoding.getPixelPos(geoPos2, null);
        if (!pixelPos1.isValid() || !pixelPos2.isValid()) {
            if (!invalidAsProductCorner) {
                return null;
            }
            if (!pixelPos1.isValid()) {
                pixelPos1.setLocation(0, 0);
            }
            if (!pixelPos2.isValid()) {
                pixelPos2.setLocation(productWidth, productHeight);
            }
        }

        final Rectangle.Float region = new Rectangle.Float();
        region.setFrameFromDiagonal(pixelPos1.x, pixelPos1.y, pixelPos2.x, pixelPos2.y);
        final Rectangle2D finalRegion = new Rectangle.Float(0, 0, productWidth, productHeight).createIntersection(region);
        if (finalRegion.isEmpty()) {
            return null;
        }
        final int x0 = (int) Math.floor(finalRegion.getMinX());
        final int y0 = (int) Math.floor(finalRegion.getMinY());
        // the pixel containing the maximum is included (exclusive end = floor + 1)
        final int x1 = (int) Math.floor(finalRegion.getMaxX()) + 1;
        final int y1 = (int) Math.floor(finalRegion.getMaxY()) + 1;
        return clampRegion(x0, y0, x1 - x0, y1 - y0, productWidth, productHeight);
    }

    private void updateXYParams(GeoPos geoPos1, GeoPos geoPos2) {
        final Rectangle r = geoBoxToPixelRegion(geoPos1, geoPos2, true);
        if (r != null) {
            pixelCoordXSpinner.setValue(r.x);
            pixelCoordYSpinner.setValue(r.y);
            pixelCoordWidthSpinner.setValue(r.width);
            pixelCoordHeightSpinner.setValue(r.height);
        }
    }

    private boolean isValueInNumericSpinnerRange(JSpinner spinner, Integer value) {
        final Integer min = (Integer) ((SpinnerNumberModel) spinner.getModel()).getMinimum();
        final Integer max = (Integer) ((SpinnerNumberModel) spinner.getModel()).getMaximum();
        return value >= min && value <= max;
    }

    private Geometry getGeometry() {
        final Product prod = getSelectedProduct();
        if (prod == null || prod.getSceneGeoCoding() == null) {
            return null;
        }
        final GeoPos geoPos1 = new GeoPos((Double) geoCoordNorthLatSpinner.getValue(), (Double) geoCoordWestLongSpinner.getValue());
        final GeoPos geoPos2 = new GeoPos((Double) geoCoordSouthLatSpinner.getValue(), (Double) geoCoordEastLongSpinner.getValue());
        final Rectangle bounds = geoBoxToPixelRegion(geoPos1, geoPos2, true);
        if (bounds == null) {
            return null;
        }
        return GeoUtils.computeGeometryUsingPixelRegion(prod.getSceneGeoCoding(), bounds);
    }

    private org.locationtech.jts.geom.Polygon getPolygon() {
        if (productSubsetByPolygonUiComponents.getProductSubsetByPolygon().isLoaded()) {
            return productSubsetByPolygonUiComponents.getProductSubsetByPolygon().getSubsetGeoPolygon();
        }
        return null;
    }

    private void resetProductSubsetByPolygon(Product product){
        if (product == null) {
            return;
        }
        final MetadataInspector.Metadata productMetadata = new MetadataInspector.Metadata(product.getSceneRasterWidth(), product.getSceneRasterHeight());
        productMetadata.setGeoCoding(product.getSceneGeoCoding());
        productSubsetByPolygonUiComponents.setTargetProductMetadata(productMetadata);
    }

    private class SourceSelectionChangeListener implements SelectionChangeListener {

        public void selectionChanged(SelectionChangeEvent event) {
            final Object selected = event.getSelection().getSelectedValue();
            if (!initializing && selected instanceof Product && missingFile != null) {
                // the user chose the product for the missing input: the graph's options are applied to it
                missingFile = null;
                final Product product = (Product) selected;
                if (product.getFileLocation() != null) {
                    updateFormatNamesCombo(product.getFileLocation());
                }
                initializing = true;
                try {
                    restoreAdvancedOptions();
                } finally {
                    initializing = false;
                }
                advancedOptionsBtn.setEnabled(true);
                updateParameters();
                return;
            }
            if (selected instanceof Product) {
                Product product = (Product) selected;
                if (product.getFileLocation() != null) {
                    updateFormatNamesCombo(product.getFileLocation());
                }
            }
            if (!initializing) {
                // during initParameters the UI is restored from the parameters, not the other way round
                updateAdvancedOptionsUIAtProductChange();
                updateParameters();
            }
        }

        public void selectionContextChanged(SelectionChangeEvent event) {
            //nothing to do
        }
    }

}
