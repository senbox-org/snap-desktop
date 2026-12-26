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
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.metadata.MetadataInspector;
import org.esa.snap.ui.product.ProductSubsetByPolygonUiComponents;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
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
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.logging.Level;

/**
 * User interface for Subset
 */
public class SubsetUI extends BaseOperatorUI {

    private static final String POLYGON_REGION_PARAMETER = "polygonRegion";
    private static final String VECTOR_FILE_PARAMETER = "vectorFile";
    private static final String REFERENCE_BAND_PARAMETER = "referenceBand";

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
    // a loaded or typed geographic region; written unchanged
    // as long as the selection still is its bounding box
    private Geometry customGeoRegion = null;
    private String lastGeoText = "";
    private boolean rebuildingReferenceCombo = false;
    // size of the reference raster the pixel region refers to; a new reference band rescales the region
    private int lastReferenceWidth = 0;
    private int lastReferenceHeight = 0;
    // typed WKT that could not be parsed: kept in the field and reported, never replaced by the map selection
    private boolean invalidWkt = false;
    // the requested polygon: from the graph or imported by the user
    private Polygon polygonRegion = null;
    private File vectorFile = null;
    // the polygon loaded for display; another one was imported by the user
    private Object shownPolygon = null;
    private boolean polygonShown = false;
    private MetadataInspector.Metadata polygonProductMetadata = null;
    private static final int MIN_SUBSET_SIZE = 1;

    private final RequestedSelection bandSelection = new RequestedSelection(bandList, "bandNames", "sourceBands");
    // the pixel region given by the graph or the user; null for the whole product, whatever its size
    private Rectangle requestedRegion = null;
    private boolean showingRegion = false;
    private boolean regionEdited = false;
    // the reference band given by the graph or the user, also if the current product does not have it
    private String requestedReferenceBand = null;
    // the band preselected here while none is requested
    private String automaticReferenceBand = null;
    // the one that was written although it was not requested: not to be taken for a requested one later
    private Object writtenAutomaticReferenceBand = null;
    // without a requested reference band, the requested region refers to the scene (given so by the graph or entered for a
    // product of a single size) and not to the automatic reference band; until the user selects a band
    private boolean regionOfScene = false;
    // the region last written here; another one comes from a graph
    private Rectangle writtenRegion = null;
    // the user chose the type of region or edited it
    private boolean regionChosen = false;

    @Override
    public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {

        initializeOperatorUI(operatorName, parameterMap);

        final JComponent panel = createPanel();

        final DocumentListener regionListener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                regionEdited |= !showingRegion;
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                regionEdited |= !showingRegion;
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        };
        for (JTextField field : new JTextField[]{regionX, regionY, width, height}) {
            field.getDocument().addDocumentListener(regionListener);
        }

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

    /**
     * Shows the parameters for the current source products. The requested bands, reference band and region are not
     * changed by a product that does not have them: the same UI is used for all products of a batch.
     */
    @Override
    public void initParameters() {
        bandSelection.show(paramMap, hasUsableSourceProducts() ? getBandNames() : new String[0]);

        if(paramMap.get("copyMetadata") != null){
            copyMetadata.setSelected((Boolean)paramMap.get("copyMetadata"));
        }

        initReferenceBand();
        final int[] refSize = currentReferenceSize();
        if (refSize != null) {
            lastReferenceWidth = refSize[0];
            lastReferenceHeight = refSize[1];
        }

        final Object subSamplingXVal = paramMap.get("subSamplingX");
        final Object subSamplingYVal = paramMap.get("subSamplingY");
        updateSubSamplingLimits(subSamplingXVal instanceof Integer ? (Integer) subSamplingXVal : null,
                                subSamplingYVal instanceof Integer ? (Integer) subSamplingYVal : null);

        if (paramMap.get("region") instanceof Rectangle && !regionEdited) {
            requestedRegion = requestedRegion(paramMap);
        }
        if (!regionEdited) {
            showRegion();
        }
        showProductOnWorldMap();

        geoRegion = (Geometry) paramMap.get("geoRegion");
        if (geoRegion != null) {

            setSelectionFromGeometry(geoRegion);

            getGeoRegion();

            geoCoordRadio.setSelected(true);
            showRegionPanel();
        }

        final Object polygon = paramMap.get(POLYGON_REGION_PARAMETER);
        final Object file = paramMap.get(VECTOR_FILE_PARAMETER);
        if (polygon != null || file != null) {
            polygonRegion = (Polygon) polygon;
            vectorFile = (File) file;
            vectorFileRadio.setSelected(true);
            showRegionPanel();
        }
        showPolygon();

        //enable or disable referenceCombo depending on sourceProduct
        referenceCombo.setEnabled(isMultiSize());
    }

    /**
     * @return null if there is no region or an empty one, for which SubsetOp uses the whole product
     */
    private static Rectangle requestedRegion(final Map<String, Object> parameters) {
        final Object region = parameters.get("region");
        return region instanceof Rectangle && !((Rectangle) region).isEmpty() ? new Rectangle((Rectangle) region) : null;
    }

    @Override
    public Set<String> getAlternativeParameters() {
        return Set.of("region", "geoRegion", POLYGON_REGION_PARAMETER, VECTOR_FILE_PARAMETER);
    }

    @Override
    public boolean isAlternativeChosen() {
        return regionChosen;
    }

    private boolean isMultiSize() {
        return hasUsableSourceProducts() && sourceProducts[0].isMultiSize();
    }

    private void initReferenceBand() {
        final Object value = paramMap.get(REFERENCE_BAND_PARAMETER);
        if (value != null && !value.toString().isEmpty() && !value.equals(automaticReferenceBand) &&
                !value.equals(writtenAutomaticReferenceBand)) {
            requestedReferenceBand = value.toString();
        }
        final Rectangle givenRegion = requestedRegion(paramMap);
        if (requestedReferenceBand != null || (givenRegion == null && requestedRegion == null)) {
            regionOfScene = false;
        } else if (givenRegion != null && !givenRegion.equals(writtenRegion)) {
            regionOfScene = value == null || value.toString().isEmpty();
        }
        // otherwise the region still refers to the same raster, also if it is not used at the moment
        final boolean noReference = isMultiSize() && regionOfScene;
        final String selected = requestedReferenceBand != null ? requestedReferenceBand : automaticReferenceBand;
        rebuildingReferenceCombo = true;
        try {
            referenceCombo.removeAllItems();
            boolean found = false;
            for (int i = 0 ; i < bandList.getModel().getSize() ; i++) {
                final String name = (String) bandList.getModel().getElementAt(i);
                referenceCombo.addItem(name);
                found |= name.equals(selected);
            }
            if (found && !noReference) {
                referenceCombo.setSelectedItem(selected);
            } else if (requestedReferenceBand != null) {
                referenceCombo.setSelectedItem(null);       // reported by validateParameters
            } else if (noReference) {
                referenceCombo.setSelectedItem(null);
            } else if (referenceCombo.getItemCount() > 0) {
                referenceCombo.setSelectedIndex(0);
                for (String name : bandSelection.getRequestedNames(paramMap)) {
                    if (sourceProducts[0].getBand(name) != null) {
                        referenceCombo.setSelectedItem(name);
                        break;
                    }
                }
                if (isMultiSize()) {
                    automaticReferenceBand = (String) referenceCombo.getSelectedItem();
                }
            }
        } finally {
            rebuildingReferenceCombo = false;
        }
    }

    private void updateSubSamplingLimits(final Integer x, final Integer y) {
        final int[] refSize = currentReferenceSize();
        // unknown size: any value can be entered
        final int maxX = refSize != null ? refSize[0] / MIN_SUBSET_SIZE + 1 : Integer.MAX_VALUE;
        final int maxY = refSize != null ? refSize[1] / MIN_SUBSET_SIZE + 1 : Integer.MAX_VALUE;
        final int valueX = Math.max(1, x != null ? x : 1);
        final int valueY = Math.max(1, y != null ? y : 1);
        subSamplingX.setModel(new SpinnerNumberModel(valueX, 1, Math.max(valueX, maxX), 1));
        subSamplingY.setModel(new SpinnerNumberModel(valueY, 1, Math.max(valueY, maxY), 1));
    }

    /**
     * Shows the requested region, or the size of the product if none is requested.
     */
    private void showRegion() {
        final int[] refSize = currentReferenceSize();
        final Rectangle region = requestedRegion != null ? requestedRegion :
                refSize != null ? new Rectangle(0, 0, refSize[0], refSize[1]) : null;
        showingRegion = true;
        try {
            regionX.setText(region != null ? String.valueOf(region.x) : "");
            regionY.setText(region != null ? String.valueOf(region.y) : "");
            width.setText(region != null ? String.valueOf(region.width) : "");
            height.setText(region != null ? String.valueOf(region.height) : "");
        } finally {
            showingRegion = false;
        }
        regionEdited = false;
    }

    private void showProductOnWorldMap() {
        if (!hasUsableSourceProducts()) {
            return;
        }
        try {
            worldMapUI.getModel().setAutoZoomEnabled(true);
            worldMapUI.getModel().setProducts(sourceProducts);
            worldMapUI.getModel().setSelectedProduct(sourceProducts[0]);
            worldMapUI.getWorlMapPane().zoomToProduct(sourceProducts[0]);
        } catch (RuntimeException e) {
            // display only (e.g. the world map image is not installed): the parameters do not depend on it
            SystemUtils.LOG.log(Level.WARNING, "Unable to show the product on the world map", e);
        }
    }

    @Override
    public UIValidation validateParameters() {
        final boolean usable = hasUsableSourceProducts();
        final List<String> missingBands = usable ? bandSelection.getMissing(paramMap) : Collections.emptyList();
        if (!missingBands.isEmpty()) {
            return new UIValidation(UIValidation.State.ERROR, "Subset: the source product has no band " +
                    String.join(", ", missingBands));
        }
        if (isMultiSize() && requestedReferenceBand != null &&
                sourceProducts[0].getBand(requestedReferenceBand) == null) {
            return new UIValidation(UIValidation.State.ERROR, "Subset: the source product has no reference band " +
                    requestedReferenceBand);
        }
        if (pixelCoordRadio.isSelected()) {
            return validatePixelRegion();
        }
        if (geoCoordRadio.isSelected()) {
            getGeoRegion();
            if (invalidWkt) {
                return new UIValidation(UIValidation.State.ERROR, "The geographic region is not valid WKT: " + geoText.getText());
            }
            // SubsetOp accepts points and lines, too
            if (geoRegion == null || geoRegion.isEmpty() || (geoRegion.getDimension() == 2 && geoRegion.getArea() <= 0)) {
                return new UIValidation(UIValidation.State.ERROR, "Select a geographic region on the world map or enter it as WKT");
            }
        }
        if (vectorFileRadio.isSelected()) {
            readImportedPolygon();
            if (polygonRegion == null && vectorFile == null) {
                // SubsetOp would silently use the whole product
                return new UIValidation(UIValidation.State.ERROR, "Subset: import a polygon or select another type of region");
            }
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    private UIValidation validatePixelRegion() {
        final Rectangle region;
        try {
            region = regionEdited ? parseRegion() : requestedRegion;
        } catch (NumberFormatException e) {
            return new UIValidation(UIValidation.State.ERROR, "The pixel region must be given as integer numbers");
        }
        if (region == null) {
            return new UIValidation(UIValidation.State.OK, "");
        }
        if (region.width < 1 || region.height < 1) {
            // SubsetOp would silently use the full scene for an empty region
            return new UIValidation(UIValidation.State.ERROR, "The width and height of the region must be at least 1");
        }
        if (region.x < 0 || region.y < 0) {
            return new UIValidation(UIValidation.State.ERROR, "The region offsets must not be negative");
        }
        final int[] refSize = currentReferenceSize();
        if (refSize != null) {
            if (region.x >= refSize[0] || region.y >= refSize[1]) {
                return new UIValidation(UIValidation.State.ERROR, "The region starts outside the product");
            }
            if (region.width > refSize[0] - region.x || region.height > refSize[1] - region.y) {
                return new UIValidation(UIValidation.State.WARNING, "Subset: the region is larger than the product (" +
                        refSize[0] + " x " + refSize[1] + ") and will be clipped");
            }
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    /**
     * @return the region in the text fields, null if they are all empty (the whole product)
     */
    private Rectangle parseRegion() {
        final String x = regionX.getText().trim();
        final String y = regionY.getText().trim();
        final String w = width.getText().trim();
        final String h = height.getText().trim();
        if (x.isEmpty() && y.isEmpty() && w.isEmpty() && h.isEmpty()) {
            return null;
        }
        return new Rectangle(x.isEmpty() ? 0 : Integer.parseInt(x), y.isEmpty() ? 0 : Integer.parseInt(y),
                             Integer.parseInt(w), Integer.parseInt(h));
    }

    /**
     * Takes a region typed by the user.
     *
     * @return false if it is not valid: the text stays for the user to correct, the last valid region is kept
     */
    private boolean readTypedRegion() {
        if (regionEdited) {
            try {
                final Rectangle region = parseRegion();
                if (region != null && region.isEmpty()) {
                    return false;
                }
                requestedRegion = region;
                if (requestedReferenceBand == null && hasUsableSourceProducts() && !isMultiSize()) {
                    regionOfScene = true;
                }
                regionEdited = false;
                regionChosen = true;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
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
        bandSelection.update(paramMap);
        paramMap.put("copyMetadata", copyMetadata.isSelected());
        updateParametersSubSamplingX();
        updateParametersSubSamplingY();

        readTypedRegion();
        if (isMultiSize()) {
            writtenAutomaticReferenceBand = requestedReferenceBand != null ? null : getAutomaticReferenceBand();
            final Object selected = requestedReferenceBand != null ? requestedReferenceBand : writtenAutomaticReferenceBand;
            if (selected != null) {
                paramMap.put(REFERENCE_BAND_PARAMETER, selected);
            } else {
                paramMap.remove(REFERENCE_BAND_PARAMETER);
            }
        } else if (requestedReferenceBand != null) {
            paramMap.put(REFERENCE_BAND_PARAMETER, requestedReferenceBand);
        } else if (hasUsableSourceProducts()) {
            // the next product may need the band that the region refers to
            if (pixelCoordRadio.isSelected() && requestedRegion != null && !regionOfScene && automaticReferenceBand != null) {
                if (writtenAutomaticReferenceBand == null) {
                    writtenAutomaticReferenceBand = automaticReferenceBand;
                }
                paramMap.put(REFERENCE_BAND_PARAMETER, writtenAutomaticReferenceBand);
            } else {
                paramMap.remove(REFERENCE_BAND_PARAMETER);
            }
        }

        if (geoCoordRadio.isSelected()) {
            getGeoRegion();
            if (invalidWkt) {
                // keep the region of the graph; validateParameters reports the invalid text
                return;
            }
        }
        readImportedPolygon();

        // SubsetOp gives a polygon precedence over a geographic region and that over a pixel region: only one is written
        paramMap.remove("geoRegion");
        paramMap.remove("region");
        paramMap.remove(POLYGON_REGION_PARAMETER);
        paramMap.remove(VECTOR_FILE_PARAMETER);
        writtenRegion = null;
        if (geoCoordRadio.isSelected()) {
            if (geoRegion != null) {
                paramMap.put("geoRegion", geoRegion);
            }
        } else if (vectorFileRadio.isSelected()) {
            if (polygonRegion != null) {
                paramMap.put(POLYGON_REGION_PARAMETER, polygonRegion);
            }
            if (vectorFile != null) {
                paramMap.put(VECTOR_FILE_PARAMETER, vectorFile);
            }
        } else if (requestedRegion != null) {
            writtenRegion = new Rectangle(requestedRegion);
            paramMap.put("region", new Rectangle(requestedRegion));
        }
    }

    /**
     * The graph keeps the reference band, because it is also used for other products.
     */
    @Override
    public void updateParametersForProcessing() {
        updateParameters();
        if (hasUsableSourceProducts() && !isMultiSize()) {
            // meaningless for a product of a single size; SubsetOp would add the band to the output
            paramMap.remove(REFERENCE_BAND_PARAMETER);
        }
    }

    /**
     * SubsetOp adds the reference band to the output, so one that was not requested is only given together with a region
     * that refers to it, and preferably is one of the requested bands.
     */
    private Object getAutomaticReferenceBand() {
        final Object selected = referenceCombo.getSelectedItem();
        if (selected == null || !(vectorFileRadio.isSelected() || (pixelCoordRadio.isSelected() && requestedRegion != null))) {
            return null;
        }
        final List<String> requestedBands = bandSelection.getRequestedNames(paramMap);
        final Band reference = sourceProducts[0].getBand(selected.toString());
        if (reference != null && !requestedBands.isEmpty() && !requestedBands.contains(reference.getName())) {
            for (String name : requestedBands) {
                final Band band = sourceProducts[0].getBand(name);
                if (band != null && band.getRasterSize().equals(reference.getRasterSize())) {
                    return name;
                }
            }
        }
        return selected;
    }

    @Override
    public boolean hasInvalidInput() {
        if (geoCoordRadio.isSelected()) {
            getGeoRegion();
            return invalidWkt;
        }
        return pixelCoordRadio.isSelected() && !readTypedRegion();
    }

    public void updateParametersSubSamplingX() {
        paramMap.put("subSamplingX", ((Number) subSamplingX.getValue()).intValue());
    }
    public void updateParametersSubSamplingY() {
        paramMap.put("subSamplingY", ((Number) subSamplingY.getValue()).intValue());
    }

    public void updateROIx() {
        clampTypedRegion();
    }

    public void updateROIy() {
        clampTypedRegion();
    }

    private void clampTypedRegion() {
        if (!readTypedRegion()) {
            return;     // reported by validateParameters
        }
        final int[] refSize = currentReferenceSize();
        if (requestedRegion != null && refSize != null) {
            final int[] xw = clampInterval(requestedRegion.x, requestedRegion.width, refSize[0]);
            final int[] yh = clampInterval(requestedRegion.y, requestedRegion.height, refSize[1]);
            requestedRegion = new Rectangle(xw[0], yh[0], xw[1], yh[1]);
        }
        showRegion();
        updateParameters();
    }

    /**
     * @return {width, height} of the selected reference band (or the scene), null if unknown
     */
    private int[] currentReferenceSize() {
        if (!hasUsableSourceProducts()) {
            return null;
        }
        final Product product = sourceProducts[0];
        if (!product.isMultiSize() || regionOfScene) {
            return new int[]{product.getSceneRasterWidth(), product.getSceneRasterHeight()};
        }
        final Object selected = referenceCombo.getSelectedItem();
        final org.esa.snap.core.datamodel.Band band = selected != null ? product.getBand(selected.toString()) : null;
        return band != null ? new int[]{band.getRasterWidth(), band.getRasterHeight()} : null;
    }

    /**
     * The user selected another reference band: the region refers to its raster, so it is rescaled.
     */
    public void updateParametersReferenceBand() {
        if (referenceCombo.getSelectedItem() != null) {
            regionOfScene = false;
        }
        final int[] refSize = currentReferenceSize();
        if (refSize == null) {
            return;     // no product or the band is not in it: nothing to recompute
        }
        requestedReferenceBand = (String) referenceCombo.getSelectedItem();
        final boolean valid = readTypedRegion();
        final int rasterW = Math.max(1, refSize[0]);
        final int rasterH = Math.max(1, refSize[1]);
        if (requestedRegion != null && lastReferenceWidth > 0 && lastReferenceHeight > 0 &&
                (lastReferenceWidth != rasterW || lastReferenceHeight != rasterH)) {
            final double sx = rasterW / (double) lastReferenceWidth;
            final double sy = rasterH / (double) lastReferenceHeight;
            final int[] xw = clampInterval((int) Math.floor(requestedRegion.x * sx),
                                           (int) Math.max(1, Math.round(requestedRegion.width * sx)), rasterW);
            final int[] yh = clampInterval((int) Math.floor(requestedRegion.y * sy),
                                           (int) Math.max(1, Math.round(requestedRegion.height * sy)), rasterH);
            requestedRegion = new Rectangle(xw[0], yh[0], xw[1], yh[1]);
        }
        lastReferenceWidth = rasterW;
        lastReferenceHeight = rasterH;
        if (valid) {
            showRegion();
        }
        updateSubSamplingLimits((Integer) subSamplingX.getValue(), (Integer) subSamplingY.getValue());
        updateParameters();
    }

    private void showRegionPanel() {
        pixelPanel.setVisible(pixelCoordRadio.isSelected());
        geoPanel.setVisible(geoCoordRadio.isSelected());
        vectorFilePanel.setVisible(vectorFileRadio.isSelected());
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
        SpinnerModel subSamplingXmodel = new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 1);
        subSamplingX.setModel(subSamplingXmodel);
        SpinnerModel subSamplingYmodel = new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 1);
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
            regionChosen = true;
            showRegionPanel();
            // only the selected type of region is written; the others stay in the UI
            updateParameters();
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
        worldMapUI.setSelectionStart(env.getMaxY(), env.getMinX());
        worldMapUI.setSelectionEnd(env.getMinY(), env.getMaxX());
        customGeoRegion = geometry;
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

    /**
     * Loads the requested polygon for display, once: loading may open a progress or an error dialog, which must not
     * happen for every product of a batch.
     */
    private void showPolygon() {
        if (!hasUsableSourceProducts()) {
            return;
        }
        final Product product = sourceProducts[0];
        if (polygonProductMetadata == null) {
            polygonProductMetadata = new MetadataInspector.Metadata(product.getSceneRasterWidth(), product.getSceneRasterHeight());
            productSubsetByPolygonUiComponents.setTargetProductMetadata(polygonProductMetadata);
        }
        // the import buttons use this object, so a polygon imported later refers to the current product
        polygonProductMetadata.setProductWidth(product.getSceneRasterWidth());
        polygonProductMetadata.setProductHeight(product.getSceneRasterHeight());
        polygonProductMetadata.setGeoCoding(product.getSceneGeoCoding());

        if (polygonShown || (polygonRegion == null && vectorFile == null)) {
            return;
        }
        polygonShown = true;
        try {
            if (polygonRegion != null) {
                productSubsetByPolygonUiComponents.setUsePixelCoordinates(false);
                productSubsetByPolygonUiComponents.importGeometryFromWKTString(polygonRegion.toText(), polygonProductMetadata);
            } else {
                productSubsetByPolygonUiComponents.importGeometryFromVectorFile(vectorFile, polygonProductMetadata);
            }
        } catch (RuntimeException e) {
            // the request is kept; SubsetOp reports what is wrong with it for each product
            SystemUtils.LOG.log(Level.WARNING, "Unable to show the polygon of the subset", e);
        }
        shownPolygon = productSubsetByPolygonUiComponents.getProductSubsetByPolygon().getSubsetPolygon();
    }

    /**
     * Takes a polygon the user has imported. Otherwise the request stays as given, not as projected to a product.
     */
    private void readImportedPolygon() {
        final Object current = productSubsetByPolygonUiComponents.getProductSubsetByPolygon().getSubsetPolygon();
        if (current == shownPolygon) {
            return;
        }
        // null: the user started an import, which clears the polygon, and cancelled it
        polygonRegion = current != null ?
                productSubsetByPolygonUiComponents.getProductSubsetByPolygon().getSubsetGeoPolygon() : null;
        vectorFile = null;
        shownPolygon = current;
        polygonShown = true;
    }
}
