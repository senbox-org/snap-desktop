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

import java.util.Arrays;
import org.esa.snap.core.util.SystemUtils;
import org.locationtech.jts.geom.Envelope;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.metadata.MetadataInspector;
import org.esa.snap.ui.product.ProductSubsetByPolygonUiComponents;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.io.WKTReader;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.graphbuilder.gpf.ui.worldmap.NestWorldMapPane;
import org.esa.snap.graphbuilder.gpf.ui.worldmap.WorldMapUI;
import org.esa.snap.graphbuilder.rcp.utils.DialogUtils;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.ui.AppContext;

import javax.swing.*;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import java.util.Map;

/**
 * User interface for Subset
 */
public class SubsetUI extends BaseOperatorUI {

    private static final String POLYGON_REGION_PARAMETER = "polygonRegion";
    private static final String VECTOR_FILE_PARAMETER = "vectorFile";

    private final JList bandList = new JList();

    private final JComboBox referenceCombo = new JComboBox();
    private final JTextField regionX = new JTextField("");
    private final JTextField regionY = new JTextField("");
    private final JTextField width = new JTextField("");
    private final JTextField height = new JTextField("");
    private final JSpinner subSamplingX = new JSpinner();
    private final JSpinner subSamplingY = new JSpinner();
    private final JCheckBox copyMetadata = new JCheckBox("Copy Metadata", true);

    private final JRadioButton pixelCoordRadio = new JRadioButton("Pixel Coordinates");
    private final JRadioButton geoCoordRadio = new JRadioButton("Geographic Coordinates");
    private final JRadioButton vectorFileRadio = new JRadioButton("Polygon");
    private final JPanel pixelPanel = new JPanel(new GridBagLayout());
    private final JPanel geoPanel = new JPanel(new BorderLayout());
    private final ProductSubsetByPolygonUiComponents productSubsetByPolygonUiComponents = new ProductSubsetByPolygonUiComponents(this.geoPanel);
    private final JPanel vectorFilePanel = productSubsetByPolygonUiComponents.getImportVectorFilePanel();

    private final WorldMapUI worldMapUI = new WorldMapUI();
    private final JTextField geoText = new JTextField("");
    private final JButton geoUpdateButton = new JButton("Update");
    private Geometry geoRegion = null;
    // a loaded or typed geographic region that is not the rectangle of the world map selection; written unchanged
    // as long as the selection still is its bounding box
    private Geometry customGeoRegion = null;
    private String lastGeoText = "";
    private boolean invalidNumber = false;
    private boolean rebuildingReferenceCombo = false;
    // size of the reference raster the pixel region refers to; a new reference band rescales the region
    private int lastReferenceWidth = 0;
    private int lastReferenceHeight = 0;
    // typed WKT that could not be parsed: kept in the field and reported, never replaced by the map selection
    private boolean invalidWkt = false;
    private Polygon polygonRegion = null;
    private File vectorFile = null;
    private static final int MIN_SUBSET_SIZE = 1;
    private Dimension currentProductSize = new Dimension(0, 0);

    private int getRasterReferenceWidth()
    {
        int w=1;
        if(sourceProducts!=null && referenceCombo.getSelectedItem()!=null) {
            if(sourceProducts[0].isMultiSize()) {
                w = sourceProducts[0].getBand((String) referenceCombo.getSelectedItem()).getRasterWidth();
            } else {
                w = sourceProducts[0].getSceneRasterWidth();
            }
        }
        return w;
    }
    private int getRasterReferenceHeight()
    {
        int h = 1;
        if(sourceProducts!=null && referenceCombo.getSelectedItem()!=null) {
            if(sourceProducts[0].isMultiSize()) {
                h = sourceProducts[0].getBand((String) referenceCombo.getSelectedItem()).getRasterHeight();
            } else {
                h = sourceProducts[0].getSceneRasterHeight();
            }
        }
        return h;
    }

    @Override
    public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {

        initializeOperatorUI(operatorName, parameterMap);

        final JComponent panel = createPanel();

        initParameters();

        geoText.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                updateGeoRegion();
            }
        });
        geoUpdateButton.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                updateGeoRegion();
            }
        });
        width.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                updateROIx();
            }
        });
        height.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                updateROIy();
            }
        });
        regionX.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                updateROIx();
            }
        });
        regionY.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                updateROIy();
            }
        });
        //enable or disable referenceCombo depending on sourceProduct
        referenceCombo.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                // not while initParameters refills the combo: only a selection by the user changes the region
                if (referenceCombo.isEnabled() && !rebuildingReferenceCombo) {
                    updateParametersReferenceBand();
                }
            }
        });
        subSamplingX.addChangeListener(new ChangeListener() {
            public void stateChanged(ChangeEvent e) {
                updateParametersSubSamplingX();
            }
        });
        subSamplingY.addChangeListener(new ChangeListener() {
            public void stateChanged(ChangeEvent e) {
                updateParametersSubSamplingY();
            }
        });
        return new JScrollPane(panel);
    }

    @Override
    public void initParameters() {
        // the field name is current (written by updateParameters); the alias may be a stale value from the graph
        Object savedBands = paramMap.get("bandNames");
        if (savedBands == null) {
            savedBands = paramMap.get("sourceBands");
        }
        OperatorUIUtils.initParamList(bandList, getBandNames(), savedBands instanceof Object[] ? (Object[]) savedBands : null);

        if(paramMap.get("copyMetadata") != null){
            copyMetadata.setSelected((Boolean)paramMap.get("copyMetadata"));
        }

        String _oldSelected = (String) referenceCombo.getSelectedItem();
        if (_oldSelected == null && paramMap.get("referenceBand") != null) {
            _oldSelected = paramMap.get("referenceBand").toString();
        }
        rebuildingReferenceCombo = true;
        try {
            referenceCombo.removeAllItems();
            for (int i = 0 ; i < bandList.getModel().getSize() ; i++) {
                String string = (String) bandList.getModel().getElementAt(i);
                referenceCombo.addItem(string);
                if (string.equals(_oldSelected)) {
                    referenceCombo.setSelectedItem(string);
                }
            }
        } finally {
            rebuildingReferenceCombo = false;
        }
        final int[] refSize = currentReferenceSize();
        if (refSize != null) {
            lastReferenceWidth = refSize[0];
            lastReferenceHeight = refSize[1];
        }

        final Rectangle region = (Rectangle)paramMap.get("region");
        if(region != null) {
            regionX.setText(String.valueOf(region.x));
            regionY.setText(String.valueOf(region.y));
            width.setText(String.valueOf(region.width));
            height.setText(String.valueOf(region.height));
        }
        if (sourceProducts != null && sourceProducts.length > 0) {
            final int currentSceneRasterWidth = currentProductSize.width;
            final int currentSceneRasterHeight = currentProductSize.height;
            final int productSceneRasterWidth = sourceProducts[0].getSceneRasterWidth();
            final int productSceneRasterHeight = sourceProducts[0].getSceneRasterHeight();
            if (region == null || region.width == 0 || (currentSceneRasterWidth > 0 && currentSceneRasterWidth != productSceneRasterWidth))
                width.setText(String.valueOf(Math.max(1, productSceneRasterWidth - parseInt(regionX.getText(), 0))));
            if (region == null || region.height == 0 || (currentSceneRasterWidth > 0 && currentSceneRasterHeight != productSceneRasterHeight))
                height.setText(String.valueOf(Math.max(1, productSceneRasterHeight - parseInt(regionY.getText(), 0))));

            currentProductSize = sourceProducts[0].getSceneRasterSize();
            worldMapUI.getModel().setAutoZoomEnabled(true);
            worldMapUI.getModel().setProducts(sourceProducts);
            worldMapUI.getModel().setSelectedProduct(sourceProducts[0]);
            worldMapUI.getWorlMapPane().zoomToProduct(sourceProducts[0]);
        }

        Integer subSamplingXVal = (Integer) paramMap.get("subSamplingX");
        if(subSamplingXVal != null) {
            subSamplingX.setValue(subSamplingXVal);
        }
        Integer subSamplingYVal = (Integer) paramMap.get("subSamplingY");
        if(subSamplingYVal != null) {
            subSamplingY.setValue(subSamplingYVal);
        }
        geoRegion = (Geometry) paramMap.get("geoRegion");
        if (geoRegion != null) {

            setSelectionFromGeometry(geoRegion);

            getGeoRegion();

            geoCoordRadio.setSelected(true);
            pixelPanel.setVisible(false);
            geoPanel.setVisible(true);
            vectorFilePanel.setVisible(false);
        }
        polygonRegion = (Polygon) paramMap.get(POLYGON_REGION_PARAMETER);
        vectorFile = (File) paramMap.get(VECTOR_FILE_PARAMETER);
        if (polygonRegion != null || vectorFile != null) {
            vectorFileRadio.setSelected(true);
            pixelPanel.setVisible(false);
            geoPanel.setVisible(false);
            vectorFilePanel.setVisible(true);
            if (polygonRegion != null){
                productSubsetByPolygonUiComponents.setUsePixelCoordinates(false);
            }
            getPolygonRegion();
        }
        //enable or disable referenceCombo depending on sourceProduct
        if(sourceProducts == null || sourceProducts.length == 0 || !sourceProducts[0].isMultiSize()) {
            referenceCombo.setEnabled(false);
        } else {
            referenceCombo.setEnabled(true);
        }
    }

    @Override
    public UIValidation validateParameters() {
        invalidNumber = false;
        for (JTextField field : new JTextField[]{regionX, regionY, width, height}) {
            parseInt(field.getText(), 0);
        }
        if (invalidNumber) {
            return new UIValidation(UIValidation.State.ERROR, "The pixel region must be given as integer numbers");
        }
        if (pixelCoordRadio.isSelected() && !(sourceProducts == null && regionX.getText().trim().isEmpty() &&
                width.getText().trim().isEmpty())) {
            final int x = parseInt(regionX.getText(), 0);
            final int y = parseInt(regionY.getText(), 0);
            final int w = parseInt(width.getText(), 1);
            final int h = parseInt(height.getText(), 1);
            if (w < 1 || h < 1) {
                // SubsetOp would silently use the full scene for an empty region
                return new UIValidation(UIValidation.State.ERROR, "The width and height of the region must be at least 1");
            }
            if (x < 0 || y < 0) {
                return new UIValidation(UIValidation.State.ERROR, "The region offsets must not be negative");
            }
            if (sourceProducts != null && sourceProducts.length > 0 &&
                    (x >= getRasterReferenceWidth() || y >= getRasterReferenceHeight())) {
                return new UIValidation(UIValidation.State.ERROR, "The region starts outside the product");
            }
        }
        if (geoCoordRadio.isSelected()) {
            getGeoRegion();
            if (invalidWkt) {
                return new UIValidation(UIValidation.State.ERROR, "The geographic region is not valid WKT: " + geoText.getText());
            }
            if (geoRegion == null || geoRegion.isEmpty() || geoRegion.getArea() <= 0) {
                return new UIValidation(UIValidation.State.ERROR, "Select a geographic region on the world map or enter it as WKT");
            }
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    /**
     * Parses an integer text field value; returns the default for an empty text and flags invalid input.
     */
    private int parseInt(final String text, final int defaultValue) {
        if (text == null || text.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            invalidNumber = true;
            return defaultValue;
        }
    }

    /**
     * Clamps an interval [offset, offset + size) to [0, rasterSize): 0 <= offset < rasterSize, 1 <= size.
     *
     * @return {offset, size}
     */
    static int[] clampInterval(int offset, int size, final int rasterSize) {
        offset = Math.max(0, Math.min(offset, rasterSize - 1));
        size = Math.max(1, Math.min(size, rasterSize - offset));
        return new int[]{offset, size};
    }

    @Override
    public void updateParameters() {
        // the selection is restored into the list, so an empty selection clears it
        OperatorUIUtils.updateParamList(bandList, paramMap, "bandNames", true);
        paramMap.remove("sourceBands");
        paramMap.put("copyMetadata", copyMetadata.isSelected());

        paramMap.remove("referenceBand");
        if(sourceProducts != null ) {
            for (Product prod : sourceProducts) {
                if (prod.isMultiSize()) {
                    paramMap.put("referenceBand", (String) referenceCombo.getSelectedItem());
                    break;
                }
            }
        }
        int x=0, y=0, rasterReferenceWidth=1, rasterReferenceHeight=1,w=1,h=1;
        if(sourceProducts!=null && referenceCombo.getSelectedItem()!=null) {
            if(sourceProducts[0].isMultiSize()) {
                rasterReferenceWidth = sourceProducts[0].getBand((String) referenceCombo.getSelectedItem()).getRasterWidth();
                rasterReferenceHeight = sourceProducts[0].getBand((String) referenceCombo.getSelectedItem()).getRasterHeight();
            } else {
                rasterReferenceWidth = sourceProducts[0].getSceneRasterWidth();
                rasterReferenceHeight = sourceProducts[0].getSceneRasterHeight();
            }
        }
        Integer subSamplingXVal = (Integer) paramMap.get("subSamplingX");
        Integer subSamplingYVal = (Integer) paramMap.get("subSamplingY");

        SpinnerModel subSamplingXmodel = new SpinnerNumberModel(1,1, rasterReferenceWidth/MIN_SUBSET_SIZE+1,1);
        subSamplingX.setModel(subSamplingXmodel);
        SpinnerModel subSamplingYmodel = new SpinnerNumberModel(1,1, rasterReferenceHeight/MIN_SUBSET_SIZE+1,1);
        subSamplingY.setModel(subSamplingYmodel);
        if(subSamplingXVal != null) {
            subSamplingX.setValue(subSamplingXVal);
        }
        if(subSamplingYVal != null) {
            subSamplingY.setValue(subSamplingYVal);
        }
        final String subSamplingXStr = subSamplingX.getValue().toString();
        if (subSamplingXStr != null && !subSamplingXStr.isEmpty())
            paramMap.put("subSamplingX", Integer.parseInt(subSamplingXStr));
        final String subSamplingYStr = subSamplingY.getValue().toString();
        if (subSamplingYStr != null && !subSamplingYStr.isEmpty())
            paramMap.put("subSamplingY", Integer.parseInt(subSamplingYStr));

        final boolean pixelFieldsEmpty = regionX.getText().trim().isEmpty() && regionY.getText().trim().isEmpty() &&
                width.getText().trim().isEmpty() && height.getText().trim().isEmpty();
        x = parseInt(regionX.getText(), x);
        y = parseInt(regionY.getText(), y);
        w = parseInt(width.getText(), w);
        h = parseInt(height.getText(), h);

        if (pixelCoordRadio.isSelected() && sourceProducts == null && pixelFieldsEmpty) {
            // no product and nothing entered: keep the region as loaded instead of writing a 1x1 region
            return;
        }
        if (geoCoordRadio.isSelected()) {
            getGeoRegion();
            if (invalidWkt) {
                // keep the region of the graph; validateParameters reports the invalid text
                return;
            }
        }

        paramMap.remove("geoRegion");
        paramMap.remove("region");
        paramMap.remove(POLYGON_REGION_PARAMETER);
        if (!vectorFileRadio.isSelected()) {
            // SubsetOp gives the vector file precedence over any other region
            paramMap.remove(VECTOR_FILE_PARAMETER);
        }
        getGeoRegion();
        getPolygonRegion();
        if (geoCoordRadio.isSelected() && geoRegion != null) {
            paramMap.put("geoRegion", geoRegion);
        } else if (vectorFileRadio.isSelected() && polygonRegion != null) {
            paramMap.put(POLYGON_REGION_PARAMETER, polygonRegion);
        } else if(pixelCoordRadio.isSelected()) {
            paramMap.put("region", new Rectangle(x,y,w,h));
        }
    }

    public void updateROIorGeoRegion(int x, int y, int w, int h)
    {
        paramMap.remove("geoRegion");
        paramMap.remove("region");
        paramMap.remove(POLYGON_REGION_PARAMETER);
        paramMap.remove(VECTOR_FILE_PARAMETER);
        getGeoRegion();
        if (geoCoordRadio.isSelected() && geoRegion != null) {
            paramMap.put("geoRegion", geoRegion);
        } else {
            paramMap.put("region", new Rectangle(x,y,w,h));
        }
    }

    public void updateParametersSubSamplingX() {
        final String subSamplingXStr = subSamplingX.getValue().toString();
        if (subSamplingXStr != null && !subSamplingXStr.isEmpty()){
            paramMap.put("subSamplingX", Integer.parseInt(subSamplingXStr));
        }
    }
    public void updateParametersSubSamplingY() {
        final String subSamplingYStr = subSamplingY.getValue().toString();
        if (subSamplingYStr != null && !subSamplingYStr.isEmpty()){
            paramMap.put("subSamplingY", Integer.parseInt(subSamplingYStr));
        }
    }

    public void updateROIx() {
        invalidNumber = false;
        final int rasterRefWidth = getRasterReferenceWidth();
        final int[] xw = clampInterval(parseInt(regionX.getText(), 0), parseInt(width.getText(), rasterRefWidth), rasterRefWidth);
        width.setText(String.valueOf(xw[1]));
        regionX.setText(String.valueOf(xw[0]));
        final int y = parseInt(regionY.getText(), 0);
        final int h = parseInt(height.getText(), getRasterReferenceHeight());
        updateROIorGeoRegion(xw[0], y, xw[1], h);
    }

    public void updateROIy() {
        invalidNumber = false;
        final int rasterRefHeight = getRasterReferenceHeight();
        final int[] yh = clampInterval(parseInt(regionY.getText(), 0), parseInt(height.getText(), rasterRefHeight), rasterRefHeight);
        height.setText(String.valueOf(yh[1]));
        regionY.setText(String.valueOf(yh[0]));
        final int x = parseInt(regionX.getText(), 0);
        final int w = parseInt(width.getText(), getRasterReferenceWidth());
        updateROIorGeoRegion(x, yh[0], w, yh[1]);
    }


    /**
     * @return {width, height} of the selected reference band (or the scene), null if unknown
     */
    private int[] currentReferenceSize() {
        if (sourceProducts == null || sourceProducts.length == 0) {
            return null;
        }
        final Product product = sourceProducts[0];
        if (!product.isMultiSize()) {
            return new int[]{product.getSceneRasterWidth(), product.getSceneRasterHeight()};
        }
        final Object selected = referenceCombo.getSelectedItem();
        final org.esa.snap.core.datamodel.Band band = selected != null ? product.getBand(selected.toString()) : null;
        return band != null ? new int[]{band.getRasterWidth(), band.getRasterHeight()} : null;
    }

    public void updateParametersReferenceBand() {
        paramMap.remove("referenceBand");
        if(sourceProducts != null ) {
            for (Product prod : sourceProducts) {
                if (prod.isMultiSize()) {
                    paramMap.put("referenceBand", (String) referenceCombo.getSelectedItem());
                    break;
                }
            }
        }

        final int[] refSize = currentReferenceSize();
        if (refSize == null) {
            return;     // no product or the band is not in it: nothing to recompute
        }
        int x=0, y=0, w=refSize[0], h=refSize[1];
        Integer subSamplingXVal = (Integer) paramMap.get("subSamplingX");
        Integer subSamplingYVal = (Integer) paramMap.get("subSamplingY");
        SpinnerModel subSamplingXmodel = new SpinnerNumberModel(1,1, w/MIN_SUBSET_SIZE+1,1);
        subSamplingX.setModel(subSamplingXmodel);
        SpinnerModel subSamplingYmodel = new SpinnerNumberModel(1,1, h/MIN_SUBSET_SIZE+1,1);
        subSamplingY.setModel(subSamplingYmodel);
        if(subSamplingXVal != null) {
            subSamplingX.setValue(subSamplingXVal);
        }
        if(subSamplingYVal != null) {
            subSamplingY.setValue(subSamplingYVal);
        }
        paramMap.remove("geoRegion");
        paramMap.remove("region");
        if (!vectorFileRadio.isSelected()) {
            paramMap.remove(POLYGON_REGION_PARAMETER);
            paramMap.remove(VECTOR_FILE_PARAMETER);
        }
        // the region refers to the reference raster: a reference band of another size rescales it
        final int rasterW = Math.max(1, w);
        final int rasterH = Math.max(1, h);
        double rx = parseInt(regionX.getText(), 0);
        double ry = parseInt(regionY.getText(), 0);
        double rw = parseInt(width.getText(), rasterW);
        double rh = parseInt(height.getText(), rasterH);
        if (lastReferenceWidth > 0 && lastReferenceHeight > 0 &&
                (lastReferenceWidth != rasterW || lastReferenceHeight != rasterH)) {
            final double sx = rasterW / (double) lastReferenceWidth;
            final double sy = rasterH / (double) lastReferenceHeight;
            rx *= sx;
            rw *= sx;
            ry *= sy;
            rh *= sy;
        }
        lastReferenceWidth = rasterW;
        lastReferenceHeight = rasterH;
        final int[] xw = clampInterval((int) Math.floor(rx), (int) Math.max(1, Math.round(rw)), rasterW);
        final int[] yh = clampInterval((int) Math.floor(ry), (int) Math.max(1, Math.round(rh)), rasterH);
        x = xw[0];
        w = xw[1];
        y = yh[0];
        h = yh[1];

        getGeoRegion();
        if (geoCoordRadio.isSelected() && geoRegion != null) {
            paramMap.put("geoRegion", geoRegion);
        } else {
            paramMap.put("region", new Rectangle(x,y,w,h));
        }

        final Rectangle region = (Rectangle)paramMap.get("region");
        if(region != null) {
            regionX.setText(String.valueOf(x));
            regionY.setText(String.valueOf(y));
            width.setText(String.valueOf(w));
            height.setText(String.valueOf(h));
        }
        if (sourceProducts != null && sourceProducts.length > 0) {
            worldMapUI.getModel().setAutoZoomEnabled(true);
            worldMapUI.getModel().setProducts(sourceProducts);
            worldMapUI.getModel().setSelectedProduct(sourceProducts[0]);
            worldMapUI.getWorlMapPane().zoomToProduct(sourceProducts[0]);
        }

        geoRegion = (Geometry) paramMap.get("geoRegion");
        if (geoRegion != null) {

            setSelectionFromGeometry(geoRegion);

            getGeoRegion();

            geoCoordRadio.setSelected(true);
            pixelPanel.setVisible(false);
            geoPanel.setVisible(true);
        }
    }

    private JComponent createPanel() {

        final JPanel contentPane = new JPanel(new GridBagLayout());
        final GridBagConstraints gbc = DialogUtils.createGridBagConstraints();

        contentPane.add(new JLabel("Source Bands:"), gbc);
        gbc.fill = GridBagConstraints.BOTH;
        gbc.gridx = 1;
        contentPane.add(new JScrollPane(bandList), gbc);

        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.gridx = 0;
        gbc.gridy++;
        contentPane.add(copyMetadata, gbc);

        gbc.gridy++;
        gbc.gridwidth = 2;
        final JPanel regionTypePanel = new JPanel(new GridLayout(1, 3));
        regionTypePanel.add(pixelCoordRadio);
        regionTypePanel.add(geoCoordRadio);
        regionTypePanel.add(vectorFileRadio);
        contentPane.add(regionTypePanel, gbc);
        gbc.gridwidth = 1;

        gbc.gridy++;
        gbc.gridx = 0;
        contentPane.add(new JLabel("Reference band:"), gbc);
        gbc.gridx = 1;
        contentPane.add(referenceCombo, gbc);

        pixelCoordRadio.setSelected(true);
        pixelCoordRadio.setActionCommand("pixelCoordRadio");
        geoCoordRadio.setActionCommand("geoCoordRadio");
        vectorFileRadio.setActionCommand("vectorFileRadio");
        ButtonGroup group = new ButtonGroup();
        group.add(pixelCoordRadio);
        group.add(geoCoordRadio);
        group.add(vectorFileRadio);
        RadioListener myListener = new RadioListener();
        pixelCoordRadio.addActionListener(myListener);
        geoCoordRadio.addActionListener(myListener);
        vectorFileRadio.addActionListener(myListener);

        final GridBagConstraints pixgbc = DialogUtils.createGridBagConstraints();
        pixgbc.gridwidth = 1;
        pixgbc.fill = GridBagConstraints.BOTH;
        addComponent(pixelPanel, pixgbc, "X:", regionX, 0);
        addComponent(pixelPanel, pixgbc, "Y:", regionY, 2);
        pixgbc.gridy++;
        addComponent(pixelPanel, pixgbc, "Width:", width, 0);
        addComponent(pixelPanel, pixgbc, "height:", height, 2);
        pixgbc.gridy++;
        SpinnerModel subSamplingXmodel = new SpinnerNumberModel(1,1, 2,1);
        subSamplingX.setModel(subSamplingXmodel);
        SpinnerModel subSamplingYmodel = new SpinnerNumberModel(1,1, 2,1);
        subSamplingY.setModel(subSamplingYmodel);
        addComponent(pixelPanel, pixgbc, "Sub-sampling X:", subSamplingX, 0);
        addComponent(pixelPanel, pixgbc, "Sub-sampling Y:", subSamplingY, 2);
        pixelPanel.add(new JPanel(), pixgbc);

        final NestWorldMapPane worldPane = worldMapUI.getWorlMapPane();
        worldPane.setPreferredSize(new Dimension(500, 130));

        final JPanel geoTextPanel = new JPanel(new BorderLayout());
        geoText.setColumns(45);
        geoTextPanel.add(geoText, BorderLayout.CENTER);
        geoTextPanel.add(geoUpdateButton, BorderLayout.EAST);

        geoPanel.add(worldPane, BorderLayout.CENTER);
        geoPanel.add(geoTextPanel, BorderLayout.SOUTH);

        gbc.gridx = 0;
        gbc.gridwidth = 2;
        gbc.gridy++;
        contentPane.add(pixelPanel, gbc);
        geoPanel.setVisible(false);
        contentPane.add(geoPanel, gbc);
        vectorFilePanel.setVisible(false);
        contentPane.add(vectorFilePanel, gbc);

        DialogUtils.fillPanel(contentPane, gbc);

        return contentPane;
    }

    public static JLabel addComponent(JPanel contentPane, GridBagConstraints gbc, String text, JComponent component, int pos) {
        gbc.gridx = pos;
        gbc.weightx = 0.5;
        final JLabel label = new JLabel(text);
        contentPane.add(label, gbc);
        gbc.gridx = pos+1;
        gbc.weightx = 2.0;
        contentPane.add(component, gbc);
        gbc.gridx = pos;
        gbc.weightx = 1.0;
        return label;
    }

    private class RadioListener implements ActionListener {

        public void actionPerformed(ActionEvent e) {
            if (e.getActionCommand().contains("pixelCoordRadio")) {
                pixelPanel.setVisible(true);
                geoPanel.setVisible(false);
                vectorFilePanel.setVisible(false);

                //reset geoRegion
                geoRegion = null;
                paramMap.put("geoRegion", geoRegion);
            } else if (e.getActionCommand().contains("geoCoordRadio")){
                pixelPanel.setVisible(false);
                geoPanel.setVisible(true);
                vectorFilePanel.setVisible(false);
            } else {
                pixelPanel.setVisible(false);
                geoPanel.setVisible(false);
                vectorFilePanel.setVisible(true);

                //reset geoRegion
                geoRegion = null;
                paramMap.put("geoRegion", geoRegion);
            }
        }
    }

    /**
     * Shows the bounding box of the geometry on the world map. A geometry that is not that box is kept as
     * custom region (written unchanged).
     */
    private void setSelectionFromGeometry(final Geometry geometry) {
        if (geometry == null || geometry.isEmpty()) {
            return;
        }
        final Envelope env = geometry.getEnvelopeInternal();
        worldMapUI.setSelectionStart((float) env.getMaxY(), (float) env.getMinX());
        worldMapUI.setSelectionEnd((float) env.getMinY(), (float) env.getMaxX());
        // any geometry other than an axis-parallel rectangle is kept exactly (isRectangle never throws)
        customGeoRegion = geometry.isRectangle() ? null : geometry;
    }

    private void getGeoRegion() {
        geoRegion = null;
        if (geoCoordRadio.isSelected()) {
            // WKT typed without pressing Update is taken as well
            final String typed = geoText.getText().trim();
            invalidWkt = false;
            if (!typed.isEmpty() && !typed.equals(lastGeoText)) {
                try {
                    setSelectionFromGeometry(new WKTReader().read(typed));
                } catch (Exception e) {
                    SystemUtils.LOG.warning("Invalid geographic region WKT: " + e.getMessage());
                    invalidWkt = true;
                    return;     // keep the user's text; validateParameters reports it
                }
            }
            final GeoPos[] selectionBox = worldMapUI.getSelectionBox();
            if (selectionBox != null && selectionBox.length >= 4) {
                final Coordinate[] coords = new Coordinate[selectionBox.length + 1];
                for (int i = 0; i < selectionBox.length; ++i) {
                    coords[i] = new Coordinate(selectionBox[i].getLon(), selectionBox[i].getLat());
                }
                coords[selectionBox.length] = new Coordinate(selectionBox[0].getLon(), selectionBox[0].getLat());

                final GeometryFactory geometryFactory = new GeometryFactory();
                final Geometry box;
                if (coords[0].equals2D(coords[coords.length - 2])) {
                    // the selection box is already closed
                    box = geometryFactory.createPolygon(Arrays.copyOf(coords, coords.length - 1));
                } else {
                    box = geometryFactory.createPolygon(coords);
                }

                if (customGeoRegion != null && sameEnvelope(customGeoRegion, box)) {
                    geoRegion = customGeoRegion;
                } else {
                    customGeoRegion = null;
                    geoRegion = box;
                }
            }
        }
        lastGeoText = geoRegion != null ? geoRegion.toText() : "";
        geoText.setText(lastGeoText);
    }

    private static boolean sameEnvelope(final Geometry a, final Geometry b) {
        final Envelope ea = a.getEnvelopeInternal();
        final Envelope eb = b.getEnvelopeInternal();
        final double tol = 1e-4;
        return Math.abs(ea.getMinX() - eb.getMinX()) < tol && Math.abs(ea.getMaxX() - eb.getMaxX()) < tol &&
                Math.abs(ea.getMinY() - eb.getMinY()) < tol && Math.abs(ea.getMaxY() - eb.getMaxY()) < tol;
    }

    private void updateGeoRegion() {
        try {
            geoRegion = new WKTReader().read(geoText.getText());
            setSelectionFromGeometry(geoRegion);
            lastGeoText = geoText.getText().trim();
            worldMapUI.getWorlMapPane().revalidate();
            worldMapUI.getWorlMapPane().getLayerCanvas().repaint();
        } catch (Exception e) {
            SnapApp.getDefault().handleError("UpdateGeoRegion error reading wkt", e);
        }
    }

    private void getPolygonRegion() {
        if (productSubsetByPolygonUiComponents.getProductSubsetByPolygon().isLoaded()) {
            this.polygonRegion = productSubsetByPolygonUiComponents.getProductSubsetByPolygon().getSubsetGeoPolygon();
        } else {
            if (sourceProducts != null && sourceProducts.length > 0) {
                final MetadataInspector.Metadata productMetadata = new MetadataInspector.Metadata(sourceProducts[0].getSceneRasterWidth(), sourceProducts[0].getSceneRasterHeight());
                productMetadata.setGeoCoding(sourceProducts[0].getSceneGeoCoding());
                productSubsetByPolygonUiComponents.setTargetProductMetadata(productMetadata);
                if (polygonRegion != null) {
                    productSubsetByPolygonUiComponents.importGeometryFromWKTString(polygonRegion.toText(), productMetadata);
                } else if (vectorFile != null) {
                    productSubsetByPolygonUiComponents.importGeometryFromVectorFile(vectorFile, productMetadata);
                }
            }
        }
    }
}
