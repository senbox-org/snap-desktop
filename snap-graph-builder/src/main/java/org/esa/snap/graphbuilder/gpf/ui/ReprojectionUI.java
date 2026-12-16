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
import java.util.Map;

/**
 * User interface for Reprojection
 */
public class ReprojectionUI extends BaseOperatorUI {

    private static final String[] RESAMPLING_IDENTIFIER = {"Nearest", "Bilinear", "Bicubic"};

    private JScrollPane scrollPane;

    private boolean orthoMode = false;
    private AppContext appContext = null;
    // CRS of the graph the UI cannot represent exactly (EPSG/AUTO codes, unparsable WKT) or a wktFile: written back
    // unchanged until the user selects another CRS
    private String preservedCrs = null;
    private Object preservedWktFile = null;
    private boolean initializing = false;

    private static final String[] MANAGED_PARAMETERS = {"resamplingName", "resampling", "includeTiePointGrids",
            "addDeltaBands", "noDataValue", "crs", "wktFile", "referencePixelX", "referencePixelY", "easting",
            "northing", "orientation", "pixelSizeX", "pixelSizeY", "width", "height"};

    private DemSelector demSelector;
    private CrsSelectionPanel crsSelectionPanel;

    private OutputGeometryFormModel outputGeometryModel;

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
        initializing = true;
        final JComponent panel;
        try {
            panel = createPanel();
            final Object crsValue = paramMap.get("crs");
            if (crsValue != null) {
                preservedCrs = crsValue.toString();     // until the UI shows an equivalent CRS or the user changes it
            } else if (paramMap.get("wktFile") != null) {
                preservedWktFile = paramMap.get("wktFile");
            }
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
        if(hasSourceProducts() && sourceProducts[0] != null) {
            crsSelectionPanel.setReferenceProduct(sourceProducts[0]);
            if ((sourceProducts[0].getBand("longitude") != null && sourceProducts[0].getBand("latitude") != null) || (sourceProducts[0].getTiePointGrid("longitude") != null && sourceProducts[0].getTiePointGrid("latitude") != null)) {
                addDeltaBandsChecker.setEnabled(true);
            } else {
                addDeltaBandsChecker.setEnabled(false);
            }

            Object crsAsWKT = preservedCrs != null ? preservedCrs : paramMap.get("crs");
            if (crsAsWKT instanceof String && isWkt((String) crsAsWKT)) {
                initializing = true;
                try {
                    CoordinateReferenceSystem crs;
                    crs = CRS.parseWKT((String) crsAsWKT);
                    String crsCode = crs.getName().getCode();

                    if (crsCode != null && predefinedCrsUI.selectCrsInfoByCrsName(crsCode.toString())) {
                        predefinedCrsUI.getRadioButton().setSelected(true);
                        crsSelectionPanel.prepareShow();
                        releasePreservedIfShown(crs);
                    }else{
                        if (crs instanceof ProjectedCRS projectedCRS) {
                            final Projection conversionFromBase = projectedCRS.getConversionFromBase();
                            final OperationMethod operationMethod = conversionFromBase.getMethod();
                            final ParameterValueGroup parameterValues = conversionFromBase.getParameterValues();
                            final GeodeticDatum geodeticDatum = projectedCRS.getDatum();

                            customCrsUI.setCustom(geodeticDatum, operationMethod, parameterValues);
                            customCrsUI.getRadioButton().setSelected(true);
                            crsSelectionPanel.prepareShow();
                            releasePreservedIfShown(crs);
                        }
                    }
                } catch (FactoryException e) {
                    SystemUtils.LOG.warning("ReprojectionUI: CRS of the graph cannot be shown, it is kept unchanged: " + e.getMessage());
                } finally {
                    initializing = false;
                }
            }
            // EPSG/AUTO codes and CRS the form cannot show stay in preservedCrs and are written back unchanged
        }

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

        if (paramMap.get("referencePixelX") != null ){
            preserveResolutionCheckBox.setSelected(false);
        }

        updateCRS();
        updateParameters();

    }

    @Override
    public UIValidation validateParameters() {
        final String noData = noDataField.getText();
        if (noData != null && !noData.trim().isEmpty() && parseNoData(noData) == null) {
            return new UIValidation(UIValidation.State.ERROR, "Invalid no-data value '" + noData + "'");
        }
        return new UIValidation(UIValidation.State.OK, "");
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
        Object oldCrsValue = paramMap.get("crs");
        PropertySet outputGeometryParams = null;
        if (paramMap.containsKey("referencePixelX")) {
            final Map<String, Object> copy = new HashMap<>();
            for (Map.Entry<String, Object> e : paramMap.entrySet()) {
                if (e.getValue() != null) {
                    copy.put(e.getKey(), e.getValue());
                }
            }
            outputGeometryParams = PropertyContainer.createMapBacked(copy);
        }
        // only the parameters of this UI are rewritten; others (tile size, ...) are kept
        for (String key : MANAGED_PARAMETERS) {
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
            CoordinateReferenceSystem selectedCrs = getSelectedCrs();
            if (preservedWktFile != null) {
                paramMap.put("wktFile", preservedWktFile);
            } else if (preservedCrs != null) {
                paramMap.put("crs", preservedCrs);
            } else if (selectedCrs != null) {
                paramMap.put("crs", selectedCrs.toWKT());
            } else if (oldCrsValue != null) {
                paramMap.put("crs", oldCrsValue);
            } else {
                paramMap.put("crs", "EPSG:4326");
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
            PropertySet container =  (outputGeometryModel != null ) ? outputGeometryModel.getPropertySet() : outputGeometryParams;
            if (container != null ) {
                if (container.getValue("referencePixelX") != null)
                    paramMap.put("referencePixelX", container.getValue("referencePixelX"));
                if (container.getValue("referencePixelY") != null)
                    paramMap.put("referencePixelY", container.getValue("referencePixelY"));
                if (container.getValue("easting") != null)
                    paramMap.put("easting", container.getValue("easting"));
                if (container.getValue("northing") != null)
                    paramMap.put("northing", container.getValue("northing"));
                if (container.getValue("orientation") != null)
                    paramMap.put("orientation", container.getValue("orientation"));
                if (container.getValue("pixelSizeX") != null)
                    paramMap.put("pixelSizeX", container.getValue("pixelSizeX"));
                if (container.getValue("pixelSizeY") != null)
                    paramMap.put("pixelSizeY", container.getValue("pixelSizeY"));
                if (container.getValue("width") != null)
                    paramMap.put("width", container.getValue("width"));
                if (container.getValue("height") != null)
                    paramMap.put("height", container.getValue("height"));
            }
        }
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
            }
            updateCRS();
        });
        updateCRS();
        return parameterPanel;
    }


    Product getSourceProduct() {
        if(!hasSourceProducts()) {
            return null;
        }
        return sourceProducts[0];
    }

    CoordinateReferenceSystem getSelectedCrs() {
        return crs;
    }

    /**
     * The CRS of the graph is only replaced by the form when the form really shows the same CRS (a predefined CRS
     * matched by name, or a custom CRS with an unknown datum/method, may differ).
     */
    private void releasePreservedIfShown(final CoordinateReferenceSystem loaded) {
        try {
            final Product product = getSourceProduct();
            final CoordinateReferenceSystem shown = product != null ?
                    crsSelectionPanel.getCrs(ProductUtils.getCenterGeoPos(product)) : null;
            if (shown != null && CRS.equalsIgnoreMetadata(loaded, shown)) {
                preservedCrs = null;
            } else {
                SystemUtils.LOG.info("ReprojectionUI: the CRS of the graph cannot be shown exactly; it is kept unchanged");
            }
        } catch (Exception e) {
            SystemUtils.LOG.info("ReprojectionUI: the CRS of the graph is kept unchanged: " + e.getMessage());
        }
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
        if (code.matches("AUTO:[0-9]*")) {
            if (product == null) {
                throw new FactoryException("AUTO codes need a source product");
            }
            final org.esa.snap.core.datamodel.GeoPos center = ProductUtils.getCenterGeoPos(product);
            code = code + "," + center.getLon() + "," + center.getLat();
        } else if (code.matches("[0-9]*")) {
            code = "EPSG:" + code;
        }
        return CRS.decode(code, true);
    }

    private void updateCRS() {
        final Product sourceProduct = getSourceProduct();
        try {
            if (sourceProduct != null) {
                // the output geometry is computed in the CRS that is written: the one kept from the graph if any
                if (preservedCrs != null || preservedWktFile != null) {
                    crs = decodePreservedCrs(sourceProduct);    // a failure is shown below, no form CRS is used
                } else {
                    crs = crsSelectionPanel.getCrs(ProductUtils.getCenterGeoPos(sourceProduct));
                }
                infoForm.setCenterPos(ProductUtils.getCenterGeoPos(sourceProduct));
                if (outputGeometryModel != null) {
                    outputGeometryModel.setSourceProduct(sourceProduct);
                }
                if (crs != null) {
                    infoForm.setCrsInfoText(crs.getName().getCode(), crs.toString());
                } else {
                    infoForm.setCrsErrorText("No valid 'Coordinate Reference System' selected.");
                }
            } else {
                infoForm.setCrsErrorText("No source product selected.");
                crs = null;
            }
        } catch (FactoryException e) {
            final String kept = preservedWktFile != null ? String.valueOf(preservedWktFile) : preservedCrs;
            infoForm.setCrsErrorText(kept != null ?
                    "The CRS of the graph (" + kept + ") is kept but cannot be shown: " + e.getMessage() : e.getMessage());
            crs = null;
        }
        if (outputGeometryModel != null) {
            outputGeometryModel.setTargetCrs(crs);
        }
        updateOutputParameterState();
    }

    private void updateProductSize() {
        int width = 0;
        int height = 0;
        final Product sourceProduct = getSourceProduct();
        if (sourceProduct != null && crs != null) {
            if (!preserveResolutionCheckBox.isSelected() && outputGeometryModel != null) {
                PropertySet container = outputGeometryModel.getPropertySet();
                width = container.getValue("width");
                height = container.getValue("height");
            } else {
                ImageGeometry iGeometry;
               // final Product collocationProduct = collocationCrsUI.getCollocationProduct();
               // if (collocationCrsUI.getRadioButton().isSelected() && collocationProduct != null) {
               //     iGeometry = ImageGeometry.createCollocationTargetGeometry(sourceProduct, collocationProduct);
               // } else {
                    iGeometry = ImageGeometry.createTargetGeometry(sourceProduct, crs,
                                                                   null, null, null, null,
                                                                   null, null, null, null,
                                                                   null);

               // }
                Rectangle imageRect = iGeometry.getImageRect();
                width = imageRect.width;
                height = imageRect.height;
            }
        }
        infoForm.setWidth(width);
        infoForm.setHeight(height);
    }

    private class InfoForm {

        private JLabel widthLabel;
        private JLabel heightLabel;
        private JLabel centerLatLabel;
        private JLabel centerLonLabel;
        private JLabel crsLabel;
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
            if (preserveResolutionCheckBox.isSelected()) {
                outputParamButton.setEnabled(false);
            } else {
                outputParamButton.setEnabled(true);
            }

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
                OutputGeometryFormModel workCopy;
                if (outputGeometryModel != null) {
                    workCopy = new OutputGeometryFormModel(outputGeometryModel);
                } else {
                   // final Product collocationProduct = collocationCrsUI.getCollocationProduct();
                   // if (collocationCrsUI.getRadioButton().isSelected() && collocationProduct != null) {
                    //    workCopy = new OutputGeometryFormModel(sourceProduct, collocationProduct);
                   // } else {
                        if (paramMap != null && paramMap.containsKey("referencePixelX")) {
                            PropertySet propertyContainer = PropertyContainer.createMapBacked(paramMap);
                            workCopy = new OutputGeometryFormModel(sourceProduct, crs, propertyContainer);
                        }else{
                            workCopy = new OutputGeometryFormModel(sourceProduct, crs);
                        }
                   // }
                }
                final OutputGeometryForm form = new OutputGeometryForm(workCopy);
                final ModalDialog outputParametersDialog = new OutputParametersDialog(appContext.getApplicationWindow(),
                                                                                      sourceProduct, workCopy);
                outputParametersDialog.setContent(form);
                if (outputParametersDialog.show() == ModalDialog.ID_OK) {
                    outputGeometryModel = workCopy;
                    updateProductSize();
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
