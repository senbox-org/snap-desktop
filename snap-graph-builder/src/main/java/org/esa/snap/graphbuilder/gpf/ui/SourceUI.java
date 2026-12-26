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
import org.esa.snap.core.dataio.ProductIO;
import org.esa.snap.core.dataio.ProductIOPlugInManager;
import org.esa.snap.core.dataio.ProductReaderPlugIn;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.core.gpf.ui.SourceProductSelector;
import org.esa.snap.core.metadata.MetadataInspector;
import org.esa.snap.core.util.GeoUtils;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.core.util.math.MathUtils;
import org.esa.snap.engine_utilities.gpf.CommonReaders;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.loading.SwingUtils;
import org.esa.snap.ui.product.ProductSubsetByPolygonUiComponents;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;

import javax.swing.*;
import javax.swing.event.ChangeEvent;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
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
    private static final String VECTOR_FILE_PARAMETER = "vectorFile";
    private static final String COPY_METADATA_PARAMETER = "copyMetadata";
    private static final String ANY_FORMAT = "Any Format";
    private boolean isInitialized = false;
    private boolean initializing = false;
    // input file of the graph that does not exist (moved/deleted); kept until the user selects another product
    private File missingFile = null;
    private static final File NO_INPUT = new File("");
    private ProductManager productManager = null;
    private final ProductManager.Listener closedProductListener = new ProductManager.Listener() {
        @Override
        public void productAdded(ProductManager.Event event) {
        }

        @Override
        public void productRemoved(ProductManager.Event event) {
            if (missingFile == null && isInitialized && event.getProduct() == getSelectedProduct()) {
                // the next product opened in SNAP must not become the input: the options are kept until the user selects one
                updateParameters();
                final Object file = paramMap.get(FILE_PARAMETER);
                setMissingFile(file != null ? new File(file.toString()) : NO_INPUT);
            }
        }
    };
    // the user chose the type of region or edited it
    private boolean regionChosen = false;
    // polygon region loaded from the graph, kept while the user does not load another vector file
    private Object loadedPolygonRegion = null;
    private File loadedVectorFile = null;
    // regions requested by the graph or the user. Without one the whole product is read, whatever its size
    private Geometry loadedGeometryRegion = null;
    private Rectangle requestedPixelRegion = null;
    // the geographic bounds were edited last: they define the region, else the pixel fields do
    private boolean geoBoundsEdited = false;
    // shows the polygon of the graph while no other one is loaded
    private final JLabel graphPolygonLabel = new JLabel();
    private static final String BAND_LIST_ALIAS = "sourceBands";
    private static final String MASK_LIST_ALIAS = "sourceMasks";
    private final JList bandList = new JList();
    private final JList maskList = new JList();
    private final RequestedSelection bandSelection = new RequestedSelection(bandList, BAND_LIST_PARAMETER, BAND_LIST_ALIAS);
    private final RequestedSelection maskSelection = new RequestedSelection(maskList, MASK_LIST_PARAMETER, MASK_LIST_ALIAS);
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
        productManager = appContext.getProductManager();
        // before the selector adds its listener: afterwards the closed product is no longer selected
        productManager.addListener(closedProductListener);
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
                    setMissingFile(file);
                }
                if (missingFile != null && sourceProductSelector != null) {
                    // show no product, so that choosing any product (also the one shown before) is a selection
                    sourceProductSelector.setSelectedProduct(null);
                }
            } else if (hasProductOptions()) {
                // the graph has options but no input (or a gpt variable): they are kept until the user selects it
                setMissingFile(NO_INPUT);
                if (sourceProductSelector != null) {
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

    private boolean hasProductOptions() {
        for (String name : new String[]{BAND_LIST_PARAMETER, BAND_LIST_ALIAS, MASK_LIST_PARAMETER, MASK_LIST_ALIAS,
                PIXEL_REGION_PARAMETER, GEOMETRY_REGION_PARAMETER, POLYGON_REGION_PARAMETER, VECTOR_FILE_PARAMETER}) {
            final Object value = paramMap.get(name);
            if (value != null && !(value instanceof Object[] && ((Object[]) value).length == 0)) {
                return true;
            }
        }
        return false;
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
        final Product prod = getSelectedProduct();
        if (prod != null) {
            showProductNodes(prod);
        }

        final Object pixelRegion = paramMap.get(PIXEL_REGION_PARAMETER);
        final Object geometryRegion = paramMap.get(GEOMETRY_REGION_PARAMETER);
        loadedPolygonRegion = paramMap.get(POLYGON_REGION_PARAMETER);
        final Object vectorFile = paramMap.get(VECTOR_FILE_PARAMETER);
        loadedVectorFile = vectorFile == null || vectorFile instanceof File ? (File) vectorFile : new File(vectorFile.toString());
        loadedGeometryRegion = geometryRegion instanceof Geometry ? (Geometry) geometryRegion : null;
        requestedPixelRegion = pixelRegion instanceof Rectangle ? new Rectangle((Rectangle) pixelRegion) : null;
        geoBoundsEdited = false;

        // the fields only show the region: it is not converted between pixel and geographic coordinates
        updatingUI.set(true);
        try {
            if (loadedGeometryRegion != null) {
                showGeoBounds(loadedGeometryRegion.getEnvelopeInternal());
                showPixelRegion(getPixelRegion(loadedGeometryRegion));
            } else {
                Rectangle r = requestedPixelRegion;
                if (r == null && prod != null) {
                    r = new Rectangle(0, 0, prod.getSceneRasterWidth(), prod.getSceneRasterHeight());
                }
                showPixelRegion(r);
                syncLatLonWithXYParams();
            }
        } finally {
            updatingUI.set(false);
        }

        // the precedence of ReadOp
        if (loadedPolygonRegion != null || loadedVectorFile != null) {
            selectRegionType(vectorFileRadio);
        } else if (loadedGeometryRegion != null) {
            selectRegionType(geoCoordRadio);
        } else {
            selectRegionType(pixelCoordRadio);
        }
    }

    /**
     * Fills the band and mask lists; both keep what the graph or the user requests.
     */
    private void showProductNodes(final Product product) {
        // sourceProducts from BaseOperatorUI should be populated in order to be able to obtain getBandNames(), getGeometries()
        setSourceProducts(new Product[]{product});
        bandSelection.show(paramMap, getBandNames());
        maskSelection.show(paramMap, getGeometries());
    }

    private void selectRegionType(final JRadioButton radio) {
        radio.setSelected(true);
        pixelPanel.setVisible(radio == pixelCoordRadio);
        geoPanel.setVisible(radio == geoCoordRadio);
        vectorFilePanel.setVisible(radio == vectorFileRadio);
        updateGraphPolygonLabel();
    }

    private void updateGraphPolygonLabel() {
        final Object polygon = loadedPolygonRegion != null ? loadedPolygonRegion : loadedVectorFile;
        final boolean visible = vectorFileRadio.isSelected() && polygon != null && !isPolygonImported();
        graphPolygonLabel.setText(visible ? "Polygon of the graph: " + abbreviate(polygon.toString()) : "");
        graphPolygonLabel.setToolTipText(visible ? polygon.toString() : null);
        graphPolygonLabel.setVisible(visible);
    }

    private static String abbreviate(final String text) {
        return text.length() > 80 ? text.substring(0, 77) + "..." : text;
    }

    private boolean isPolygonImported() {
        return productSubsetByPolygonUiComponents.getProductSubsetByPolygon().isLoaded();
    }

    @Override
    public void dispose() {
        if (productManager != null) {
            productManager.removeListener(closedProductListener);
        }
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
                srcProduct = readProduct(file);
                if (srcProduct == null) {
                    setMissingFile(file);     // no reader: reported by validateParameters
                    return;
                }
                SnapApp.getDefault().getProductManager().addProduct(srcProduct);
            }
            if (sourceProductSelector.getSelectedProduct() == null ||
                    !file.equals(sourceProductSelector.getSelectedProduct().getFileLocation())) {
                sourceProductSelector.setSelectedProduct(srcProduct);
            }
        } catch (IOException | RuntimeException e) {
            SystemUtils.LOG.log(Level.WARNING, "Unable to read " + file, e);
            setMissingFile(file);
        }
    }

    /**
     * While the input is missing, the list of products has an empty entry. Otherwise, a product opened in SNAP would be
     * selected if it is the first one of the list, and would silently become the input of the graph.
     */
    private void setMissingFile(final File file) {
        final boolean wasMissing = missingFile != null;
        missingFile = file;
        if (sourceProductSelector != null && wasMissing != (file != null)) {
            final DefaultComboBoxModel<Object> products =
                    (DefaultComboBoxModel<Object>) sourceProductSelector.getProductNameComboBox().getModel();
            if (file != null) {
                products.insertElementAt(null, 0);
            } else if (products.getIndexOf(null) >= 0) {        // the list is empty once the UI was disposed
                products.removeElementAt(products.getIndexOf(null));
            }
        }
    }

    private Product readProduct(final File file) throws IOException {
        final Object format = paramMap.get(FORMAT_PARAMETER);
        if (format != null && !format.toString().trim().isEmpty()) {
            // like ReadOp
            final Product product = ProductIO.readProduct(file, format.toString());
            if (product != null) {
                return product;
            }
        }
        return CommonReaders.readProduct(file);
    }

    @Override
    public UIValidation validateParameters() {
        if (missingFile == NO_INPUT) {
            return new UIValidation(UIValidation.State.ERROR, "Source product not selected");
        }
        if (missingFile != null && missingFile.exists()) {
            return new UIValidation(UIValidation.State.ERROR, "Source product " + missingFile.getPath() +
                    " was closed or cannot be read. Please select the source product.");
        }
        if (missingFile != null) {
            return new UIValidation(UIValidation.State.ERROR, "Source product " + missingFile.getPath() +
                    " does not exist or cannot be read. Please select the source product.");
        }
        if (sourceProductSelector != null && sourceProductSelector.getSelectedProduct() == null) {
            return new UIValidation(UIValidation.State.ERROR, "Source product not selected");
        }
        final Product product = getSelectedProduct();
        if (product != null && product.getFileLocation() == null) {
            return new UIValidation(UIValidation.State.ERROR, "Source product " + product.getName() +
                    " is not saved to a file. Please save it first.");
        }
        if (product != null && advancedOptionsPanel.isVisible()) {
            return validateAdvancedOptions(product);
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    /**
     * Reports what ReadOp refuses, and regions for which it would silently read the whole product.
     */
    private UIValidation validateAdvancedOptions(final Product product) {
        final List<String> missing = bandSelection.getMissing(paramMap);
        missing.addAll(maskSelection.getMissing(paramMap));
        if (!missing.isEmpty()) {
            return new UIValidation(UIValidation.State.ERROR, "Source product " + product.getName() +
                    " has no band or mask " + String.join(", ", missing));
        }
        if (vectorFileRadio.isSelected() && !isPolygonImported() && loadedPolygonRegion == null && loadedVectorFile == null) {
            return new UIValidation(UIValidation.State.ERROR, "Read: import a polygon or select another type of region");
        }
        if (geoCoordRadio.isSelected()) {
            if (product.getSceneGeoCoding() == null) {
                return new UIValidation(UIValidation.State.ERROR, "Source product " + product.getName() +
                        " has no geocoding: a geographic region cannot be used");
            }
            final Geometry geometry = getGeometry();
            if (geometry == null || getPixelRegion(geometry) == null) {
                return new UIValidation(UIValidation.State.ERROR, "The geographic region does not intersect the source product " +
                        product.getName());
            }
        }
        if (pixelCoordRadio.isSelected() && requestedPixelRegion != null) {
            final Rectangle scene = new Rectangle(product.getSceneRasterWidth(), product.getSceneRasterHeight());
            if (!requestedPixelRegion.intersects(scene)) {
                return new UIValidation(UIValidation.State.ERROR, "The pixel region is outside the source product " + product.getName());
            }
            if (!scene.contains(requestedPixelRegion)) {
                return new UIValidation(UIValidation.State.WARNING, "Read: the pixel region is larger than the product (" +
                        scene.width + " x " + scene.height + ") and will be clipped");
            }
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
        final Product prod = getSelectedProduct();
        if (prod != null) {
            if (prod.getFileLocation() != null) {
                paramMap.put(FILE_PARAMETER, prod.getFileLocation());
            } else {
                paramMap.remove(FILE_PARAMETER);    // not the file of the product selected before
            }
            if (sourceProducts == null || sourceProducts.length != 1 || sourceProducts[0] != prod) {
                showProductNodes(prod);
            }
        }
        String selectedFormat = (String) formatNameComboBox.getSelectedItem();
        if (selectedFormat != null && selectedFormat.equals(ANY_FORMAT)) {
            selectedFormat = null;
        }
        paramMap.put(FORMAT_PARAMETER, selectedFormat);
        paramMap.put(USE_ADVANCED_OPTIONS_PARAMETER, advancedOptionsPanel.isVisible());
        paramMap.put(COPY_METADATA_PARAMETER, copyMetadata.isSelected());
        bandSelection.update(paramMap);
        maskSelection.update(paramMap);
        if (prod != null) {
            updateRegionParameters();
        }
    }

    /**
     * The graph keeps the region as requested, because it is also used for other products.
     */
    @Override
    public void updateParametersForProcessing() {
        updateParameters();
        if (paramMap != null && paramMap.get(PIXEL_REGION_PARAMETER) instanceof Rectangle region) {
            paramMap.put(PIXEL_REGION_PARAMETER, clipToProduct(region));
        }
    }

    /**
     * Writes the selected type of region only: ReadOp refuses a pixel and a geographic region together, and gives a
     * polygon precedence over both.
     */
    private void updateRegionParameters() {
        paramMap.remove(PIXEL_REGION_PARAMETER);
        paramMap.remove(GEOMETRY_REGION_PARAMETER);
        paramMap.remove(POLYGON_REGION_PARAMETER);
        paramMap.remove(VECTOR_FILE_PARAMETER);
        if (pixelCoordRadio.isSelected()) {
            if (requestedPixelRegion != null) {
                paramMap.put(PIXEL_REGION_PARAMETER, new Rectangle(requestedPixelRegion));
            }
        } else if (geoCoordRadio.isSelected()) {
            final Geometry geometry = getGeometry();
            final boolean wholeProduct = loadedGeometryRegion == null && !geoBoundsEdited && getShownRequest() == null;
            if (geometry != null && !wholeProduct) {
                paramMap.put(GEOMETRY_REGION_PARAMETER, geometry);
            }
        } else if (isPolygonImported()) {
            paramMap.put(POLYGON_REGION_PARAMETER, getPolygon());
        } else {
            if (loadedPolygonRegion != null) {
                paramMap.put(POLYGON_REGION_PARAMETER, loadedPolygonRegion);
            }
            if (loadedVectorFile != null) {
                paramMap.put(VECTOR_FILE_PARAMETER, loadedVectorFile);
            }
        }
        updateGraphPolygonLabel();
    }

    /**
     * ReadOp fails while reading pixels if the region exceeds the product. A region outside of it is kept and reported.
     */
    private Rectangle clipToProduct(final Rectangle region) {
        final Product product = getSelectedProduct();
        if (product != null) {
            // not Rectangle.intersection with the original: regions "up to the maximum" would overflow
            final long maxX = Math.min((long) region.x + region.width, product.getSceneRasterWidth());
            final long maxY = Math.min((long) region.y + region.height, product.getSceneRasterHeight());
            final int x = Math.max(0, region.x);
            final int y = Math.max(0, region.y);
            if (maxX > x && maxY > y) {
                return new Rectangle(x, y, (int) (maxX - x), (int) (maxY - y));
            }
        }
        return new Rectangle(region);
    }

    @Override
    public Set<String> getAlternativeParameters() {
        return Set.of(PIXEL_REGION_PARAMETER, GEOMETRY_REGION_PARAMETER, POLYGON_REGION_PARAMETER, VECTOR_FILE_PARAMETER);
    }

    @Override
    public boolean isAlternativeChosen() {
        return regionChosen;
    }

    private void chooseRegionType(final JRadioButton radio) {
        regionChosen = true;
        if (radio == pixelCoordRadio && requestedPixelRegion == null) {
            requestedPixelRegion = getShownRequest();       // e.g. of the geographic bounds
        }
        selectRegionType(radio);
    }

    public void updateAdvancedOptionsUIAtProductChange() {
        if (sourceProductSelector != null) {
            advancedOptionsBtn.setEnabled(sourceProductSelector.getSelectedProduct() != null);

            final Product prod = sourceProductSelector.getSelectedProduct();
            if (prod != null) {
                final Object current = paramMap.get(FILE_PARAMETER);
                if (prod.getFileLocation() == null || !prod.getFileLocation().equals(current)) {
                    // the options belong to the previous product: another product starts with the defaults
                    bandSelection.clear(paramMap);
                    maskSelection.clear(paramMap);
                    loadedPolygonRegion = null;
                    loadedVectorFile = null;
                    loadedGeometryRegion = null;
                    requestedPixelRegion = null;
                    geoBoundsEdited = false;
                    resetProductSubsetByPolygon(prod);

                    updatingUI.set(true);
                    try {
                        showPixelRegion(new Rectangle(0, 0, prod.getSceneRasterWidth(), prod.getSceneRasterHeight()));
                        syncLatLonWithXYParams();
                    } finally {
                        updatingUI.set(false);
                    }
                    selectRegionType(pixelCoordRadio);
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
        pixelCoordRadio.addActionListener(e -> chooseRegionType(pixelCoordRadio));
        geoCoordRadio.addActionListener(e -> chooseRegionType(geoCoordRadio));
        vectorFileRadio.addActionListener(e -> chooseRegionType(vectorFileRadio));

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

        gbc = SwingUtils.buildConstraints(0, 7, GridBagConstraints.HORIZONTAL, GridBagConstraints.CENTER, 2, 1, gapBetweenRows, 0);
        advancedOptionsPanel.add(graphPolygonLabel, gbc);
        graphPolygonLabel.setVisible(false);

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
                // the user edits the region
                loadedGeometryRegion = null;
                regionChosen = true;
                geoBoundsEdited = false;
                pixelPanelChanged();
                requestedPixelRegion = getShownRequest();
                syncLatLonWithXYParams();
            } finally {
                updatingUI.set(false);
            }
        }
    }

    private void updateUIStateGeoCoordsChanged(ChangeEvent event) {
        if (updatingUI.compareAndSet(false, true)) {
            try {
                // the user edits the region
                loadedGeometryRegion = null;
                requestedPixelRegion = null;
                regionChosen = true;
                geoBoundsEdited = true;
                showPixelRegion(getPixelRegion(getGeoBox()));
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

    private Rectangle getShownPixelRegion() {
        return new Rectangle(((Number) pixelCoordXSpinner.getValue()).intValue(), ((Number) pixelCoordYSpinner.getValue()).intValue(),
                             ((Number) pixelCoordWidthSpinner.getValue()).intValue(), ((Number) pixelCoordHeightSpinner.getValue()).intValue());
    }

    /**
     * @return the pixel region that is shown, null if it is the whole product
     */
    private Rectangle getShownRequest() {
        final Product product = getSelectedProduct();
        final Rectangle shown = getShownPixelRegion();
        return product == null || shown.equals(new Rectangle(product.getSceneRasterWidth(), product.getSceneRasterHeight())) ? null : shown;
    }

    private void showPixelRegion(final Rectangle r) {
        if (r != null) {
            pixelCoordXSpinner.setValue(Math.max(0, r.x));
            pixelCoordYSpinner.setValue(Math.max(0, r.y));
            pixelCoordWidthSpinner.setValue(Math.max(0, r.width));
            pixelCoordHeightSpinner.setValue(Math.max(0, r.height));
        }
    }

    private void showGeoBounds(final Envelope env) {
        if (!env.isNull()) {
            geoCoordNorthLatSpinner.setValue(MathUtils.crop(env.getMaxY(), -90.0, 90.0));
            geoCoordSouthLatSpinner.setValue(MathUtils.crop(env.getMinY(), -90.0, 90.0));
            geoCoordWestLongSpinner.setValue(MathUtils.crop(env.getMinX(), -180.0, 180.0));
            geoCoordEastLongSpinner.setValue(MathUtils.crop(env.getMaxX(), -180.0, 180.0));
        }
    }

    /**
     * Shows the geographic bounds of the pixel region. They contain the whole region, also in products that are not
     * oriented to the north.
     */
    private void syncLatLonWithXYParams() {
        final Geometry footprint = getFootprint(getShownPixelRegion());
        if (footprint != null) {
            showGeoBounds(footprint.getEnvelopeInternal());
        }
    }

    /**
     * @return the outline of a pixel region, null without a geocoding or valid positions
     */
    private Geometry getFootprint(final Rectangle region) {
        final Product prod = getSelectedProduct();
        if (prod == null || prod.getSceneGeoCoding() == null) {
            return null;
        }
        final Rectangle r = region.intersection(new Rectangle(prod.getSceneRasterWidth(), prod.getSceneRasterHeight()));
        if (r.isEmpty()) {
            return null;
        }
        try {
            final Geometry footprint = GeoUtils.computeGeometryUsingPixelRegion(prod.getSceneGeoCoding(), r);
            final Envelope env = footprint.getEnvelopeInternal();
            return footprint.isEmpty() || Double.isNaN(env.getArea()) ? null : footprint;
        } catch (RuntimeException e) {
            SystemUtils.LOG.log(Level.FINE, "No geographic outline of region " + r + " of " + prod.getName(), e);
            return null;
        }
    }

    /**
     * @return the pixel region of a geometry as the reader uses it, null if it does not intersect the product or the
     * product has no geocoding
     */
    private Rectangle getPixelRegion(final Geometry geometry) {
        final Product prod = getSelectedProduct();
        if (geometry == null || prod == null || prod.getSceneGeoCoding() == null) {
            return null;
        }
        try {
            final Rectangle r = GeoUtils.computePixelRegionUsingGeometry(prod.getSceneGeoCoding(), prod.getSceneRasterWidth(),
                                                                         prod.getSceneRasterHeight(), geometry, 0, true, false);
            return r.isEmpty() ? null : r;
        } catch (RuntimeException e) {
            SystemUtils.LOG.log(Level.FINE, "No pixel region of " + geometry + " in " + prod.getName(), e);
            return null;
        }
    }

    /**
     * @return the box of the geographic bounds, null if it is empty
     */
    private Geometry getGeoBox() {
        final double north = (Double) geoCoordNorthLatSpinner.getValue();
        final double south = (Double) geoCoordSouthLatSpinner.getValue();
        final double west = (Double) geoCoordWestLongSpinner.getValue();
        final double east = (Double) geoCoordEastLongSpinner.getValue();
        return south < north && west < east ? new GeometryFactory().toGeometry(new Envelope(west, east, south, north)) : null;
    }

    private Geometry getGeometry() {
        if (loadedGeometryRegion != null) {
            return loadedGeometryRegion;
        }
        return geoBoundsEdited ? getGeoBox() : getFootprint(getShownPixelRegion());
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
                setMissingFile(null);
                final Product product = (Product) selected;
                if (product.getFileLocation() != null) {
                    updateFormatNamesCombo(product.getFileLocation());
                }
                initializing = true;
                try {
                    resetProductSubsetByPolygon(product);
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
            if (!initializing && missingFile == null) {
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
