package org.esa.snap.graphbuilder.gpf.ui;

import org.esa.snap.core.util.SystemUtils;
import com.bc.ceres.binding.PropertyContainer;
import com.bc.ceres.binding.PropertySet;
import com.bc.ceres.swing.TableLayout;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.ImageGeometry;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.util.ProductUtils;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.ui.AbstractDialog;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.DemSelector;
import org.esa.snap.ui.ModalDialog;
import org.esa.snap.ui.crs.*;
import org.geotools.referencing.CRS;
import org.opengis.parameter.ParameterValueGroup;
import org.opengis.referencing.FactoryException;
import org.opengis.referencing.crs.CoordinateReferenceSystem;
import org.opengis.referencing.crs.ProjectedCRS;
import org.opengis.referencing.datum.GeodeticDatum;
import org.opengis.referencing.operation.OperationMethod;
import org.opengis.referencing.operation.Projection;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * User interface for Reprojection
 */
public class ReprojectionUI extends BaseOperatorUI {

    private static final String[] RESAMPLING_IDENTIFIER = {"Nearest", "Bilinear", "Bicubic"};

    private JScrollPane scrollPane;

    private boolean orthoMode = false;
    private AppContext appContext = null;
    // CRS of the graph (WKT, EPSG or AUTO code) or its wktFile: written back unchanged until the user selects another
    // CRS. The form only shows it as far as it can. If both are null, the form defines the CRS.
    private String preservedCrs = null;
    private Object preservedWktFile = null;
    // components are being filled: their events are not user input
    private boolean initializing = false;

    private static final String[] GEOMETRY_PARAMETERS = {"referencePixelX", "referencePixelY", "easting", "northing",
            "orientation", "pixelSizeX", "pixelSizeY", "width", "height"};
    private static final String[] MANAGED_PARAMETERS = {"resamplingName", "resampling", "includeTiePointGrids",
            "addDeltaBands", "noDataValue", "crs", "wktFile"};
    // managed parameters as last read or written by this UI: other values in the map are new input to be shown
    private Map<String, Object> knownParameters = null;

    // output geometry requested by the graph or the user, possibly partial: the operator derives the missing values
    // from each source product. The values are in units of geometryCrs.
    private final Map<String, Object> geometry = new HashMap<>();
    private CoordinateReferenceSystem geometryCrs = null;
    private boolean crsChangedByUser = false;
    private boolean crsSelected = false;
    // a source is connected as the product that defines the output
    private boolean collocationSource = false;

    // positions in different zones and hemispheres, to find out whether a CRS depends on the source product
    private static final GeoPos POSITION_1 = new GeoPos(10, 10);
    private static final GeoPos POSITION_2 = new GeoPos(-50, 100);
    private static final String[] AUTO_CODES = {"AUTO:42001", "AUTO:42002", "AUTO:42003", "AUTO:42004", "AUTO:97001", "AUTO:97002", "AUTO:97003"};

    private DemSelector demSelector;
    private CrsSelectionPanel crsSelectionPanel;

    private JButton outputParamButton;
    private ReprojectionUI.InfoForm infoForm;
    private CoordinateReferenceSystem crs;

    //TODO add collocationCRSForm
    //private CollocationCrsForm collocationCrsUI;

    private CustomCrsForm customCrsUI;

    private PredefinedCrsForm predefinedCrsUI;

    //Components of output setting panel
    final JCheckBox preserveResolutionCheckBox = new JCheckBox("Preserve resolution",true);
    JCheckBox includeTPcheck = new JCheckBox("Reproject tie-point grids", true);
    // empty: the no-data value of each source band is used
    final JTextField noDataField = new JTextField("");
    JCheckBox addDeltaBandsChecker = new JCheckBox("Add delta lat/lon bands");
    JComboBox<String> resampleComboBox = new JComboBox<>(RESAMPLING_IDENTIFIER);


    //Create panel
    @Override
    public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {


        this.appContext = appContext != null ? appContext : SnapApp.getDefault().getAppContext();
        initializeOperatorUI(operatorName, parameterMap);
        knownParameters = null;
        final JComponent panel;
        initializing = true;
        try {
            panel = createPanel();
        } finally {
            initializing = false;
        }

        initParameters();

        scrollPane = new JScrollPane(panel);
        return scrollPane;
    }

    //called when sourceProduct is set
    @Override
    public void initParameters() {
        if (!managedParameters().equals(knownParameters)) {
            loadParameters();
        }
        if (hasUsableSourceProducts()) {
            final Product product = sourceProducts[0];
            crsSelectionPanel.setReferenceProduct(product);
            addDeltaBandsChecker.setEnabled(
                    (product.getBand("longitude") != null && product.getBand("latitude") != null) ||
                    (product.getTiePointGrid("longitude") != null && product.getTiePointGrid("latitude") != null));
        }

        updateCRS();
        updateParameters();

    }

    private Map<String, Object> managedParameters() {
        final Map<String, Object> values = getGeometryParameters();
        for (String key : MANAGED_PARAMETERS) {
            if (paramMap.get(key) != null) {
                values.put(key, paramMap.get(key));
            }
        }
        return values;
    }

    private Map<String, Object> getGeometryParameters() {
        final Map<String, Object> values = new HashMap<>();
        for (String key : GEOMETRY_PARAMETERS) {
            if (paramMap.get(key) != null) {
                values.put(key, paramMap.get(key));
            }
        }
        return values;
    }

    private void loadParameters() {
        final Object crsValue = paramMap.get("crs");
        preservedCrs = crsValue != null ? crsValue.toString() : null;
        preservedWktFile = crsValue == null ? paramMap.get("wktFile") : null;
        showPreservedCrs();

        final Object addDelta = paramMap.get("addDeltaBands");
        if (addDelta != null) {
            addDeltaBandsChecker.setSelected(Boolean.parseBoolean(String.valueOf(addDelta)));
        }

        final Object noData = paramMap.get("noDataValue");
        if (noData != null) {
            noDataField.setText(String.valueOf(noData));
        }
        if (paramMap.get("resamplingName") != null) {
            resampleComboBox.setSelectedItem((String)paramMap.get("resamplingName"));
        }
        final Boolean includeTPGrid = ((Boolean) paramMap.get("includeTiePointGrids"));
        if (includeTPGrid != null) {
            includeTPcheck.setSelected(includeTPGrid);
        }

        geometry.clear();
        geometry.putAll(getGeometryParameters());
        if (geometry.size() == 1 && Double.valueOf(0).equals(geometry.get("orientation"))) {
            geometry.clear();       // only the default value: no geometry is requested
        }
        geometryCrs = null;
        crsChangedByUser = false;
        infoForm.setNote("");
        preserveResolutionCheckBox.setSelected(geometry.isEmpty());
    }

    /**
     * Selects the CRS of the graph in the form, if the form knows it.
     */
    private void showPreservedCrs() {
        if (preservedCrs == null) {
            return;
        }
        initializing = true;
        try {
            if (!isWkt(preservedCrs)) {
                final String code = preservedCrs.trim();
                if (predefinedCrsUI.selectCrsInfoByCode(code.matches("[0-9]+") ? "EPSG:" + code : code)) {
                    predefinedCrsUI.getRadioButton().setSelected(true);
                    crsSelectionPanel.prepareHide();
                    crsSelectionPanel.prepareShow();
                }
                return;
            }
            final CoordinateReferenceSystem loaded = decodeCrsCode(preservedCrs, null);
            // by code, which WKT written here contains: comparing names would create thousands of CRSs
            if (predefinedCrsUI.selectCrsInfoByCode(getAuthorityCode(loaded))) {
                predefinedCrsUI.getRadioButton().setSelected(true);
            } else if (loaded instanceof ProjectedCRS projectedCRS) {
                final Projection conversionFromBase = projectedCRS.getConversionFromBase();
                final OperationMethod operationMethod = conversionFromBase.getMethod();
                final ParameterValueGroup parameterValues = conversionFromBase.getParameterValues();
                final GeodeticDatum geodeticDatum = projectedCRS.getDatum();

                customCrsUI.setCustom(geodeticDatum, operationMethod, parameterValues);
                customCrsUI.getRadioButton().setSelected(true);
            }
            crsSelectionPanel.prepareHide();
            crsSelectionPanel.prepareShow();
        } catch (Exception e) {
            SystemUtils.LOG.warning("ReprojectionUI: CRS of the graph cannot be shown, it is kept unchanged: " + e.getMessage());
        } finally {
            initializing = false;
        }
    }

    @Override
    public UIValidation validateParameters() {
        final String noData = noDataField.getText();
        if (noData != null && !noData.trim().isEmpty() && parseNoData(noData) == null) {
            return new UIValidation(UIValidation.State.ERROR, "Invalid no-data value '" + noData + "'");
        }
        if (isCollocated()) {
            return new UIValidation(UIValidation.State.OK, "");
        }
        try {
            final String crsParameter = getCrsParameter();
            if (preservedWktFile == null && crsParameter == null) {
                return new UIValidation(UIValidation.State.ERROR, "Select a Coordinate Reference System");
            }
            // AUTO codes can only be decoded for a product
            if (getSourceProduct() != null || preservedWktFile != null || !isAutoCode(crsParameter)) {
                decodeCrs(getSourceProduct());
            }
        } catch (Exception e) {
            return new UIValidation(UIValidation.State.ERROR, "Invalid Coordinate Reference System" +
                    (isCrsPreserved() ? " " + getPreservedCrsText() : "") + ": " + e.getMessage());
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    private static String getAuthorityCode(final CoordinateReferenceSystem crs) {
        return crs.getIdentifiers().isEmpty() ? null : crs.getIdentifiers().iterator().next().toString();
    }

    /**
     * @return the CRS as WKT, or as authority code if GeoTools cannot format it (e.g. EPSG:3032)
     */
    private static String formatCrs(final CoordinateReferenceSystem crs) throws FactoryException {
        try {
            return crs.toWKT();
        } catch (RuntimeException e) {      // UnformattableObjectException
            final String code = getAuthorityCode(crs);
            if (code == null) {
                throw new FactoryException("The CRS " + crs.getName().getCode() + " cannot be saved: " + e.getMessage(), e);
            }
            return code;
        }
    }

    @Override
    public Set<String> getAlternativeParameters() {
        return Set.of("crs", "wktFile");
    }

    @Override
    public boolean isAlternativeChosen() {
        return crsSelected;
    }

    static boolean isWkt(final String crs) {
        return crs.indexOf('[') > 0;
    }

    /**
     * @return the value, null for an empty or invalid text (a decimal comma is accepted)
     */
    static Double parseNoData(final String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(text.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public void updateParameters() {

        if (paramMap == null || resampleComboBox == null) {
            return;
        }
        // only the parameters of this UI are rewritten; others (tile size, ...) are kept
        for (String key : MANAGED_PARAMETERS) {
            paramMap.remove(key);
        }
        for (String key : GEOMETRY_PARAMETERS) {
            paramMap.remove(key);
        }
        paramMap.put("resamplingName", resampleComboBox.getSelectedItem().toString());
        paramMap.put("includeTiePointGrids", includeTPcheck.isSelected());
        paramMap.put("addDeltaBands", addDeltaBandsChecker.isSelected());
        final Double noData = parseNoData(noDataField.getText());
        if (noData != null) {
            paramMap.put("noDataValue", noData);
        }
       // if (!collocationCrsUI.getRadioButton().isSelected()) {
            if (preservedWktFile != null) {
                paramMap.put("wktFile", preservedWktFile);
            } else {
                try {
                    final String crsParameter = isCollocated() ? null : getCrsParameter();
                    if (crsParameter != null) {     // reported by validateParameters
                        paramMap.put("crs", crsParameter);
                    }
                } catch (FactoryException | RuntimeException e) {
                    SystemUtils.LOG.warning("ReprojectionUI: no valid CRS selected: " + e.getMessage());
                }
            }
       //   collocationCrsUI.prepareHide();
       // } else {
       //     //TODO
       //     final Map<String, Product> productMap = new HashMap<>(5);
       //     productMap.put("source", getSourceProduct());
       //     if (collocationCrsUI.getRadioButton().isSelected()) {
       //         collocationCrsUI.prepareShow();
       //         productMap.put("collocateWith", collocationCrsUI.getCollocationProduct());
       //     }
       // }


        if (orthoMode) {
            paramMap.put("orthorectify", orthoMode);
            if (demSelector.isUsingExternalDem()) {
                paramMap.put("elevationModelName", demSelector.getDemName());
            } else {
                paramMap.put("elevationModelName", null);
            }
        }

        if (!preserveResolutionCheckBox.isSelected()) {
            paramMap.putAll(geometry);
        }
        knownParameters = managedParameters();
    }


    private JComponent createPanel() {
        final JPanel parameterPanel = new JPanel();
        final TableLayout layout = new TableLayout(1);
        layout.setTablePadding(4, 4);
        layout.setTableFill(TableLayout.Fill.HORIZONTAL);
        layout.setTableAnchor(TableLayout.Anchor.WEST);
        layout.setTableWeightX(1.0);
        parameterPanel.setLayout(layout);

        //Create panel with CrsForms
        customCrsUI = new CustomCrsForm(appContext);
        predefinedCrsUI = new PredefinedCrsForm(appContext);
        //collocationCrsUI = new CollocationCrsForm(appContext);
        CrsForm[] crsForms = new CrsForm[]{customCrsUI, predefinedCrsUI/*, collocationCrsUI*/};
        crsSelectionPanel = new CrsSelectionPanel(crsForms);
        crsSelectionPanel.prepareShow();

        //add CrsPanel to parameter panel
        parameterPanel.add(crsSelectionPanel);

        //if orthoMode, create and add demSelector
        if (orthoMode) {
            demSelector = new DemSelector();
            parameterPanel.add(demSelector);
        }

        //create and add the output setting panel
        parameterPanel.add(createOuputSettingsPanel());

        //create and add the info panel
        infoForm = new ReprojectionUI.InfoForm();
        parameterPanel.add(infoForm.createUI());

        //add change listener
        crsSelectionPanel.addPropertyChangeListener("crs", evt -> {
            if (!initializing) {
                // the user selected a CRS: it replaces the one of the graph
                preservedCrs = null;
                preservedWktFile = null;
                crsChangedByUser = true;
                crsSelected = true;
            }
            updateCRS();
        });
        updateCRS();
        return parameterPanel;
    }


    Product getSourceProduct() {
        return hasUsableSourceProducts() ? sourceProducts[0] : null;
    }

    /**
     * The name tells whether a source defines the output (collocateWith); the operator ignores other additional sources.
     */
    @Override
    public void setSourceNames(final List<String> names) {
        collocationSource = names.contains("collocateWith") || names.contains("collocationProduct");
    }

    /**
     * The operator refuses a CRS in addition to a collocation product, so that it is only written if it comes from the
     * graph or was selected by the user.
     */
    private boolean isCollocated() {
        return collocationSource && !isCrsPreserved() && !crsSelected;
    }

    private static boolean isAutoCode(final String crsCode) {
        return crsCode != null && crsCode.matches("AUTO:[0-9]*");
    }

    private boolean isCrsPreserved() {
        return preservedCrs != null || preservedWktFile != null;
    }

    private String getPreservedCrsText() {
        return preservedWktFile != null ? String.valueOf(preservedWktFile) : preservedCrs;
    }

    /**
     * The crs parameter to be written: the one of the graph, or the selection in the form. It does not depend on the
     * source product: a CRS centred on the product is written as AUTO code, so that each product of a batch gets its own.
     *
     * @return null if no CRS is selected
     */
    private String getCrsParameter() throws FactoryException {
        if (isCrsPreserved()) {
            return preservedCrs;
        }
        final CoordinateReferenceSystem crs1 = crsSelectionPanel.getCrs(POSITION_1);
        final CoordinateReferenceSystem crs2 = crsSelectionPanel.getCrs(POSITION_2);
        if (crs1 == null || crs2 == null) {
            return null;
        }
        if (CRS.equalsIgnoreMetadata(crs1, crs2)) {
            return formatCrs(crs1);
        }
        for (String code : AUTO_CODES) {
            try {
                if (CRS.equalsIgnoreMetadata(crs1, decodeAutoCode(code, POSITION_1)) &&
                        CRS.equalsIgnoreMetadata(crs2, decodeAutoCode(code, POSITION_2))) {
                    return code;
                }
            } catch (FactoryException e) {
                SystemUtils.LOG.fine("ReprojectionUI: " + code + " is not supported: " + e.getMessage());
            }
        }
        final Product product = getSourceProduct();
        final GeoPos center = product != null ? ProductUtils.getCenterGeoPos(product) : null;
        if (center == null) {
            throw new FactoryException("The selected CRS needs a geocoded source product");
        }
        return formatCrs(crsSelectionPanel.getCrs(center));
    }

    /**
     * The CRS of the output for this product, null if none is selected.
     */
    private CoordinateReferenceSystem decodeCrs(final Product product) throws FactoryException {
        if (isCrsPreserved()) {
            return decodePreservedCrs(product);
        }
        final String crsParameter = getCrsParameter();
        return crsParameter != null ? decodeCrsCode(crsParameter, product) : null;
    }

    /**
     * Decodes the CRS kept from the graph (EPSG/AUTO code or WKT) for the output geometry; AUTO codes are centred
     * on the product. Null if it cannot be decoded.
     */
    private CoordinateReferenceSystem decodePreservedCrs(final Product product) throws FactoryException {
        if (preservedWktFile != null) {
            try {
                final String wkt = new String(java.nio.file.Files.readAllBytes(new java.io.File(preservedWktFile.toString()).toPath()),
                                              java.nio.charset.StandardCharsets.UTF_8);
                return CRS.parseWKT(wkt);
            } catch (java.io.IOException e) {
                throw new FactoryException("Unable to read the WKT file " + preservedWktFile + ": " + e.getMessage(), e);
            }
        }
        if (preservedCrs == null) {
            return null;
        }
        return decodeCrsCode(preservedCrs, product);
    }

    /**
     * Decodes a crs parameter the way ReprojectionOp does: WKT, "AUTO:nnnnn" (centred on the product), an EPSG
     * number, or any other authority code.
     */
    static CoordinateReferenceSystem decodeCrsCode(final String crsCode, final Product product) throws FactoryException {
        if (isWkt(crsCode)) {
            return CRS.parseWKT(crsCode);
        }
        String code = crsCode;
        if (isAutoCode(code)) {
            if (product == null) {
                throw new FactoryException("AUTO codes need a source product");
            }
            final GeoPos center = ProductUtils.getCenterGeoPos(product);
            if (center == null) {
                throw new FactoryException("AUTO codes need a geocoded source product");
            }
            return decodeAutoCode(code, center);
        } else if (code.matches("[0-9]*")) {
            code = "EPSG:" + code;
        }
        return CRS.decode(code, true);
    }

    private static CoordinateReferenceSystem decodeAutoCode(final String code, final GeoPos center) throws FactoryException {
        return CRS.decode(code + "," + center.getLon() + "," + center.getLat(), true);
    }

    private void updateCRS() {
        final Product sourceProduct = getSourceProduct();
        crs = null;
        boolean followsProduct = false;
        try {
            infoForm.setCenterPos(sourceProduct != null ? ProductUtils.getCenterGeoPos(sourceProduct) : null);
            followsProduct = preservedWktFile == null && isAutoCode(getCrsParameter());
            if (followsProduct && sourceProduct == null) {
                infoForm.setCrsInfoText(getCrsParameter() + " (centred on the source product)", null);
            } else {
                // the output geometry is computed in the CRS that is written
                crs = decodeCrs(sourceProduct);
                if (crs != null) {
                    infoForm.setCrsInfoText(crs.getName().getCode(), crs.toString());
                } else {
                    infoForm.setCrsErrorText("No valid 'Coordinate Reference System' selected.");
                }
            }
        } catch (Exception e) {
            infoForm.setCrsErrorText(isCrsPreserved() ? "The CRS of the graph (" + getPreservedCrsText() +
                    ") is kept but cannot be shown: " + e.getMessage() : e.getMessage());
        }
        if (crs != null || followsProduct) {
            if (crsChangedByUser) {
                dropGeometryOfOtherCrs();
            }
            crsChangedByUser = false;
            geometryCrs = crs;
        }
        updateOutputParameterState();
    }

    /**
     * Position and pixel size are given in map units: they are meaningless in another CRS.
     */
    private void dropGeometryOfOtherCrs() {
        if (geometry.isEmpty() || (crs != null && geometryCrs != null && CRS.equalsIgnoreMetadata(crs, geometryCrs))) {
            return;
        }
        geometry.clear();
        infoForm.setNote("The output parameters were given in units of the previous CRS and have been removed.");
    }

    private ImageGeometry createImageGeometry(final Product product, final Map<String, Object> parameters) {
        return ImageGeometry.createTargetGeometry(product, crs,
                                                  (Double) parameters.get("pixelSizeX"),
                                                  (Double) parameters.get("pixelSizeY"),
                                                  (Integer) parameters.get("width"),
                                                  (Integer) parameters.get("height"),
                                                  (Double) parameters.get("orientation"),
                                                  (Double) parameters.get("easting"),
                                                  (Double) parameters.get("northing"),
                                                  (Double) parameters.get("referencePixelX"),
                                                  (Double) parameters.get("referencePixelY"));
    }

    private void updateProductSize() {
        int width = 0;
        int height = 0;
        final Product sourceProduct = getSourceProduct();
        if (sourceProduct != null && crs != null) {
            try {
                final Rectangle imageRect = createImageGeometry(sourceProduct,
                        preserveResolutionCheckBox.isSelected() ? new HashMap<>() : geometry).getImageRect();
                width = imageRect.width;
                height = imageRect.height;
            } catch (RuntimeException e) {
                // e.g. not geocoded, or outside of the area of the CRS: reported by the operator
                SystemUtils.LOG.info("ReprojectionUI: no output size: " + e.getMessage());
            }
        }
        infoForm.setWidth(width);
        infoForm.setHeight(height);
    }

    /**
     * The model for the output parameters dialog.
     */
    OutputGeometryFormModel createOutputGeometryModel() {
        final Product product = getSourceProduct();
        if (geometry.isEmpty()) {
            return new OutputGeometryFormModel(product, crs);
        }
        final OutputGeometryFormModel model =
                new OutputGeometryFormModel(product, crs, PropertyContainer.createMapBacked(new HashMap<>(geometry)));
        // the model compares with the size for the default resolution
        model.setFitProductSize(!geometry.containsKey("width") && !geometry.containsKey("height"));
        return model;
    }

    /**
     * Takes over the values of the output parameters dialog. Values derived from the current product are left out:
     * they would be wrong for the next product of a batch, and the operator derives them in the same way.
     *
     * @param shown the model before it was edited
     */
    void applyOutputGeometry(final OutputGeometryFormModel model, final OutputGeometryFormModel shown) {
        final PropertySet values = model.getPropertySet();
        final boolean fitSize = model.isFitProductSize();
        final boolean derivedPosition =
                model.getReferencePixelLocation() == OutputGeometryFormModel.REFERENCE_PIXEL_SCENE_CENTER &&
                (isSamePosition(values, new OutputGeometryFormModel(getSourceProduct(), crs).getPropertySet()) ||
                        (!geometry.containsKey("easting") && isSamePosition(values, shown.getPropertySet())));
        geometry.clear();
        for (String key : GEOMETRY_PARAMETERS) {
            final boolean size = key.equals("width") || key.equals("height");
            final boolean position = key.startsWith("referencePixel") || key.equals("easting") || key.equals("northing");
            if (!(size && fitSize) && !(position && derivedPosition)) {
                geometry.put(key, values.getValue(key));
            }
        }
        geometryCrs = crs;
        infoForm.setNote(derivedPosition && !fitSize ?
                "An output of a custom size starts at the upper left corner of the source product." : "");
        updateProductSize();
    }

    private static boolean isSamePosition(final PropertySet a, final PropertySet b) {
        return a.getValue("easting").equals(b.getValue("easting")) && a.getValue("northing").equals(b.getValue("northing"));
    }

    private class InfoForm {

        private JLabel widthLabel;
        private JLabel heightLabel;
        private JLabel centerLatLabel;
        private JLabel centerLonLabel;
        private JLabel crsLabel;
        private JLabel noteLabel;
        private String wkt;
        private JButton wktButton;

        void setWidth(int width) {
            widthLabel.setText(Integer.toString(width));
        }

        void setHeight(int height) {
            heightLabel.setText(Integer.toString(height));
        }

        void setCenterPos(GeoPos geoPos) {
            if (geoPos != null) {
                centerLatLabel.setText(geoPos.getLatString());
                centerLonLabel.setText(geoPos.getLonString());
            } else {
                centerLatLabel.setText("");
                centerLonLabel.setText("");
            }
        }

        void setNote(String text) {
            noteLabel.setText(text);
        }

        void setCrsErrorText(String infoText) {
            setCrsInfoText("<html><b>" + infoText + "</b>", null);
        }

        void setCrsInfoText(String infoText, String wkt) {
            this.wkt = wkt;
            crsLabel.setText(infoText);
            boolean hasWKT = (wkt != null);
            wktButton.setEnabled(hasWKT);
        }

        JPanel createUI() {
            widthLabel = new JLabel();
            heightLabel = new JLabel();
            centerLatLabel = new JLabel();
            centerLonLabel = new JLabel();
            crsLabel = new JLabel();
            noteLabel = new JLabel();
            noteLabel.setName("geometryNote");

            final TableLayout tableLayout = new TableLayout(5);
            tableLayout.setTableAnchor(TableLayout.Anchor.WEST);
            tableLayout.setTableFill(TableLayout.Fill.HORIZONTAL);
            tableLayout.setTablePadding(4, 4);
            tableLayout.setColumnWeightX(0, 0.0);
            tableLayout.setColumnWeightX(1, 0.0);
            tableLayout.setColumnWeightX(2, 1.0);
            tableLayout.setColumnWeightX(3, 0.0);
            tableLayout.setColumnWeightX(4, 1.0);
            tableLayout.setCellColspan(2, 1, 3);
            tableLayout.setCellColspan(3, 0, 5);
            tableLayout.setCellPadding(0, 3, new Insets(4, 24, 4, 20));
            tableLayout.setCellPadding(1, 3, new Insets(4, 24, 4, 20));


            final JPanel panel = new JPanel(tableLayout);
            panel.setBorder(BorderFactory.createTitledBorder("Output Information"));
            panel.add(new JLabel("Scene width:"));
            panel.add(widthLabel);
            panel.add(new JLabel("pixel"));
            panel.add(new JLabel("Center longitude:"));
            panel.add(centerLonLabel);

            panel.add(new JLabel("Scene height:"));
            panel.add(heightLabel);
            panel.add(new JLabel("pixel"));
            panel.add(new JLabel("Center latitude:"));
            panel.add(centerLatLabel);

            panel.add(new JLabel("CRS:"));
            panel.add(crsLabel);
            wktButton = new JButton("Show WKT");
            wktButton.addActionListener(e -> {
                JTextArea wktArea = new JTextArea(30, 40);
                wktArea.setEditable(false);
                wktArea.setText(wkt);
                final JScrollPane scrollPane = new JScrollPane(wktArea);
                final ModalDialog dialog = new ModalDialog(appContext.getApplicationWindow(),
                                                           "Coordinate reference system as well known text",
                                                           scrollPane,
                                                           ModalDialog.ID_OK, null);
                dialog.show();
            });
            wktButton.setEnabled(false);
            panel.add(wktButton);
            panel.add(noteLabel);
            return panel;
        }
    }

    private JPanel createOuputSettingsPanel() {
        final TableLayout tableLayout = new TableLayout(3);
        tableLayout.setTableAnchor(TableLayout.Anchor.WEST);
        tableLayout.setTableFill(TableLayout.Fill.HORIZONTAL);
        tableLayout.setColumnFill(0, TableLayout.Fill.NONE);
        tableLayout.setTablePadding(4, 4);
        tableLayout.setColumnPadding(0, new Insets(4, 4, 4, 20));
        tableLayout.setColumnWeightX(0, 0.0);
        tableLayout.setColumnWeightX(1, 0.0);
        tableLayout.setColumnWeightX(2, 1.0);
        tableLayout.setCellColspan(0, 1, 2);
        tableLayout.setCellPadding(1, 0, new Insets(4, 24, 4, 20));

        final JPanel outputSettingsPanel = new JPanel(tableLayout);
        outputSettingsPanel.setBorder(BorderFactory.createTitledBorder("Output Settings"));


        preserveResolutionCheckBox.addActionListener(e -> {
            updateOutputParameterState();
        });
        outputSettingsPanel.add(preserveResolutionCheckBox);

        outputSettingsPanel.add(includeTPcheck);

        outputParamButton = new JButton("Output Parameters...");
        outputParamButton.setEnabled(!preserveResolutionCheckBox.isSelected());
        outputParamButton.addActionListener(new OutputParamActionListener());
        outputSettingsPanel.add(outputParamButton);

        outputSettingsPanel.add(new JLabel("No-data value:"));


        outputSettingsPanel.add(noDataField);

        outputSettingsPanel.add(addDeltaBandsChecker);

        outputSettingsPanel.add(new JLabel("Resampling method:"));
        resampleComboBox.setPrototypeDisplayValue(RESAMPLING_IDENTIFIER[0]);
        outputSettingsPanel.add(resampleComboBox);

        return outputSettingsPanel;
    }

    private void updateOutputParameterState() {
        outputParamButton.setEnabled(!preserveResolutionCheckBox.isSelected() && (crs != null));
        updateProductSize();
    }

    private void showWarningMessage(String message) {
        AbstractDialog.showWarningDialog(scrollPane, message, "Reprojection");
    }

    private class OutputParamActionListener implements ActionListener {

        @Override
        public void actionPerformed(ActionEvent event) {
            try {
                final Product sourceProduct = getSourceProduct();
                if (sourceProduct == null) {
                    showWarningMessage("Please select a product to reproject.\n");
                    return;
                }
                if (crs == null) {
                    showWarningMessage("Please specify a 'Coordinate Reference System' first.\n");
                    return;
                }
                final OutputGeometryFormModel workCopy = createOutputGeometryModel();
                final OutputGeometryForm form = new OutputGeometryForm(workCopy);
                final ModalDialog outputParametersDialog = new OutputParametersDialog(appContext.getApplicationWindow(),
                                                                                      sourceProduct, workCopy);
                outputParametersDialog.setContent(form);
                if (outputParametersDialog.show() == ModalDialog.ID_OK) {
                    applyOutputGeometry(workCopy, createOutputGeometryModel());
                }
            } catch (Exception e) {
                appContext.handleError("Could not create a 'Coordinate Reference System'.\n" +
                                               e.getMessage(), e);
            }
        }

    }


    private class OutputParametersDialog extends ModalDialog {

        private static final String TITLE = "Output Parameters";

        private final Product sourceProduct;
        private final OutputGeometryFormModel outputGeometryFormModel;

        public OutputParametersDialog(Window parent, Product sourceProduct,
                                      OutputGeometryFormModel outputGeometryFormModel) {
            super(parent, TITLE, ModalDialog.ID_OK_CANCEL | ModalDialog.ID_RESET, null);
            this.sourceProduct = sourceProduct;
            this.outputGeometryFormModel = outputGeometryFormModel;
        }

        @Override
        protected void onReset() {
           // final Product collocationProduct = collocationCrsUI.getCollocationProduct();
            ImageGeometry imageGeometry;
            //if (collocationCrsUI.getRadioButton().isSelected() && collocationProduct != null) {
            //    imageGeometry = ImageGeometry.createCollocationTargetGeometry(sourceProduct, collocationProduct);
           // } else {
                imageGeometry = ImageGeometry.createTargetGeometry(sourceProduct, crs,
                                                                   null, null, null, null,
                                                                   null, null, null, null, null);
            //}
            outputGeometryFormModel.resetToDefaults(imageGeometry);
        }
    }
}
