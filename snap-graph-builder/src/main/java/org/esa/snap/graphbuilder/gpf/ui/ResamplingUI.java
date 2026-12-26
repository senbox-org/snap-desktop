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

import com.bc.ceres.binding.PropertyDescriptor;
import com.bc.ceres.binding.PropertySet;
import com.bc.ceres.swing.TableLayout;
import com.bc.ceres.swing.binding.BindingContext;
import com.bc.ceres.swing.binding.ComponentAdapter;
import com.bc.ceres.swing.binding.internal.ComboBoxAdapter;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.gpf.GPF;
import org.esa.snap.core.gpf.OperatorSpi;
import org.esa.snap.core.gpf.common.resample.BandResamplingPreset;
import org.esa.snap.core.gpf.common.resample.ResamplingPreset;
import org.esa.snap.core.gpf.descriptor.OperatorDescriptor;
import org.esa.snap.core.gpf.ui.OperatorParameterSupport;

import org.esa.snap.core.gpf.ui.resample.BandsTreeModel;
import org.esa.snap.core.gpf.ui.resample.ResamplingRowModel;
import org.esa.snap.core.gpf.ui.resample.ResamplingUtils;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.core.util.io.SnapFileFilter;
import org.esa.snap.tango.TangoIcons;
import org.esa.snap.ui.AbstractDialog;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.SnapFileChooser;
import org.netbeans.swing.outline.DefaultOutlineModel;
import org.netbeans.swing.outline.Outline;
import org.netbeans.swing.outline.OutlineModel;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.geom.AffineTransform;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * User interface for Resampling
 */
public class ResamplingUI extends BaseOperatorUI {

    private final String REFERENCE_BAND_TOOLTIP_TEXT = "<html>Set the reference band.<br/>" +
            "All other bands will be resampled to match its size and resolution.</html>";
    private final String TARGET_WIDTH_AND_HEIGHT_TOOLTIP_TEXT =
            "<html>Set explicitly the width and height of the resampled product.<br/>" +
                    "This option is only available when all bands have the same offset.</html>";
    private final String TARGET_RESOLUTION_TOOLTIP_TEXT = "<html>Define the target resolution of the resampled product.<br/>" +
            "This option is only available for products with a geocoding based on a cartographic map CRS.</html>";

    private final String UPSAMPLING_METHOD_PARAMETER_NAME = "upsamplingMethod";
    private final String DOWNSAMPLING_METHOD_PARAMETER_NAME = "downsamplingMethod";
    private final String FLAGDOWNSAMPLING_METHOD_PARAMETER_NAME = "flagDownsamplingMethod";
    private final String PYRAMID_LEVELS_PARAMETER_NAME = "resampleOnPyramidLevels";
    private final String BAND_RESAMPLINGS_PARAMETER_NAME = "bandResamplings";

    private JRadioButton referenceBandButton;
    private JRadioButton widthAndHeightButton;
    private JRadioButton resolutionButton;
    private ButtonGroup targetSizeButtonGroup;
    private ReferenceBandNameBoxPanel referenceBandNameBoxPanel;
    private TargetWidthAndHeightPanel targetWidthAndHeightPanel;
    private TargetResolutionPanel targetResolutionPanel;
    private JComboBox upsamplingCombo = new JComboBox();
    private JComboBox downsamplingCombo = new JComboBox();
    private JComboBox flagDownsamplingCombo = new JComboBox();
    private JCheckBox pyramidLevelCheckBox = new JCheckBox("Resample on pyramid levels (for faster imaging)");
    private BindingContext bindingContext;
    private OperatorDescriptor operatorDescriptor;
    private OperatorParameterSupport parameterSupport;

    // How the target size is defined. This is what the graph or the user asked for: a product that does not support
    // it is reported by validateParameters, it never changes the request (the UI is shared by all products of a batch)
    enum SizeMode {UNDEFINED, REFERENCE_BAND, WIDTH_AND_HEIGHT, RESOLUTION}

    private SizeMode sizeMode = SizeMode.UNDEFINED;
    // new node: the size follows the source product until the user defines it
    private boolean automaticSize = false;
    private boolean sizeModeChosen = false;
    private String requestedReferenceBand = null;
    // components are being filled: their events are not user input
    private boolean updating = false;

    // methods per band (name -> {downsampling, upsampling}) requested by the graph or the user
    private final Map<String, String[]> bandMethods = new LinkedHashMap<>();
    // text of the graph, written back unchanged until the user changes a method
    private String loadedBandResamplings = null;
    // rows of the table for the bands of the current product, and their values when the table was filled
    private BandResamplingPreset[] bandResamplingPresets;
    private List<String> tableBands = new ArrayList<>();
    private String tableGrouping = null;
    private Map<String, String> shownBandMethods = new LinkedHashMap<>();

    // managed parameters as last read or written by this UI: other values in the map are new input to be shown
    private Map<String, Object> knownParameters = null;

    private static final String[] MANAGED_PARAMETERS = {"referenceBand", "referenceBandName", "targetWidth",
            "targetHeight", "targetResolution", "upsampling", "downsampling", "flagDownsampling",
            "upsamplingMethod", "downsamplingMethod", "flagDownsamplingMethod", "resampleOnPyramidLevels",
            "bandResamplings"};
    private JCheckBox advancedMethodCheckBox;
    private JPanel advancedMethodDefinitionPanel;
    private JPanel loadPresetPanel;
    private ResamplingRowModel resamplingRowModel = null;

    @Override
    public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {

        OperatorSpi operatorSpi = GPF.getDefaultInstance().getOperatorSpiRegistry().getOperatorSpi(operatorName);
        if (operatorSpi == null) {
            throw new IllegalArgumentException("No SPI found for operator name '" + operatorName + "'");
        }

        operatorDescriptor = operatorSpi.getOperatorDescriptor();

        parameterSupport = new OperatorParameterSupport(operatorDescriptor);
        final PropertySet propertySet = parameterSupport.getPropertySet();
        bindingContext = new BindingContext(propertySet);

        // a graph without a size is not completed with a default: it may define the size with $variables
        automaticSize = parameterMap.isEmpty();
        knownParameters = null;

        initializeOperatorUI(operatorName, parameterMap);
        final JComponent panel = createPanel();

        initParameters();

        return new JScrollPane(panel);
    }

    @Override
    public void initParameters() {
        updating = true;
        try {
            if (!managedParameters().equals(knownParameters)) {
                loadParameters();
                knownParameters = managedParameters();
            }
            if (hasUsableSourceProducts()) {
                showSourceProduct(sourceProducts[0]);
            }
            showSizeMode();
        } finally {
            updating = false;
        }
    }

    private Map<String, Object> managedParameters() {
        final Map<String, Object> values = new HashMap<>();
        for (String key : MANAGED_PARAMETERS) {
            if (paramMap.get(key) != null) {
                values.put(key, paramMap.get(key));
            }
        }
        return values;
    }

    private Object getParameter(final String name, final String alias) {
        return paramMap.get(name) != null ? paramMap.get(name) : paramMap.get(alias);
    }

    private void loadParameters() {
        final Integer targetWidth = (Integer) paramMap.get("targetWidth");
        final Integer targetHeight = (Integer) paramMap.get("targetHeight");
        final Integer targetResolution = (Integer) paramMap.get("targetResolution");
        requestedReferenceBand = (String) getParameter("referenceBand", "referenceBandName");

        sizeMode = SizeMode.UNDEFINED;
        if (targetWidth != null && targetHeight != null) {
            sizeMode = SizeMode.WIDTH_AND_HEIGHT;
            targetWidthAndHeightPanel.setTargetSize(targetWidth, targetHeight);
        } else if (targetResolution != null) {
            sizeMode = SizeMode.RESOLUTION;
            targetResolutionPanel.resolutionSpinner.setValue(targetResolution);
        } else if (requestedReferenceBand != null) {
            sizeMode = SizeMode.REFERENCE_BAND;
            referenceBandNameBoxPanel.showRequestedBand();
        }
        if (sizeMode != SizeMode.UNDEFINED) {
            automaticSize = false;
        }

        // parameters missing in the graph keep the defaults of the UI (= operator defaults)
        final Object upsampling = getParameter("upsampling", UPSAMPLING_METHOD_PARAMETER_NAME);
        if (upsampling != null) upsamplingCombo.setSelectedItem(upsampling);
        final Object downsampling = getParameter("downsampling", DOWNSAMPLING_METHOD_PARAMETER_NAME);
        if (downsampling != null) downsamplingCombo.setSelectedItem(downsampling);
        final Object flagDownsampling = getParameter("flagDownsampling", FLAGDOWNSAMPLING_METHOD_PARAMETER_NAME);
        if (flagDownsampling != null) flagDownsamplingCombo.setSelectedItem(flagDownsampling);
        final Boolean pyramidLevels = (Boolean) paramMap.get(PYRAMID_LEVELS_PARAMETER_NAME);
        pyramidLevelCheckBox.setSelected(pyramidLevels == null || pyramidLevels);

        final String bandResamplings = (String) paramMap.get(BAND_RESAMPLINGS_PARAMETER_NAME);
        loadedBandResamplings = bandResamplings == null || bandResamplings.trim().isEmpty() ? null : bandResamplings;
        bandMethods.clear();
        if (loadedBandResamplings != null) {
            for (BandResamplingPreset preset : ResamplingPreset.loadResamplingPreset(loadedBandResamplings, "graph").getBandResamplingPresets()) {
                bandMethods.put(preset.getBandName(), new String[]{preset.getDownsamplingAlias(), preset.getUpsamplingAlias()});
            }
        }
        advancedMethodCheckBox.setSelected(loadedBandResamplings != null);
        fillBandMethodTable();
        showAdvancedState();
    }

    @Override
    public Set<String> getAlternativeParameters() {
        return Set.of("referenceBand", "targetWidth", "targetHeight", "targetResolution");
    }

    @Override
    public boolean isAlternativeChosen() {
        return sizeModeChosen;
    }

    @Override
    public UIValidation validateParameters() {
        final Product product = hasUsableSourceProducts() ? sourceProducts[0] : null;
        switch (sizeMode) {
            case REFERENCE_BAND:
                final String referenceBand = getReferenceBand();
                if (product != null && referenceBand == null)
                    return new UIValidation(UIValidation.State.ERROR, "Select a reference band");
                if (product != null && product.getBand(referenceBand) == null)
                    return new UIValidation(UIValidation.State.ERROR, "Reference band " + referenceBand +
                            " does not exist in the source product " + product.getName() + ". Select a reference band.");
                break;
            case WIDTH_AND_HEIGHT:
                if (((Number) targetWidthAndHeightPanel.widthSpinner.getValue()).intValue() < 1 ||
                        ((Number) targetWidthAndHeightPanel.heightSpinner.getValue()).intValue() < 1)
                    return new UIValidation(UIValidation.State.ERROR, "Target width and height must be at least 1");
                break;
            case RESOLUTION:
                if (((Number) targetResolutionPanel.resolutionSpinner.getValue()).intValue() < 1)
                    return new UIValidation(UIValidation.State.ERROR, "Target resolution must be at least 1");
                if (product != null && !isMapProjected(product))
                    return new UIValidation(UIValidation.State.ERROR, "The target resolution cannot be used: " +
                            product.getName() + " is not map projected. Select a reference band or width and height.");
                break;
            default:
                if (!automaticSize) {
                    // refused by the operator
                    return new UIValidation(product != null ? UIValidation.State.ERROR : UIValidation.State.WARNING,
                            "Resample: no target size is defined. Select a reference band, width and height or a resolution.");
                }
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    @Override
    public void updateParameters() {
        if (paramMap == null || advancedMethodCheckBox == null) {
            return;
        }
        // only the parameters of this UI are rewritten; others (e.g. resamplingPreset) are kept
        for (String key : MANAGED_PARAMETERS) {
            paramMap.remove(key);
        }
        // the operator accepts only one definition of the size
        if (sizeMode == SizeMode.REFERENCE_BAND) {
            final String referenceBand = getReferenceBand();
            if (referenceBand != null) {
                paramMap.put("referenceBandName", referenceBand);
            }
            if (!automaticSize) {
                requestedReferenceBand = referenceBand;
            }
        } else if (sizeMode == SizeMode.WIDTH_AND_HEIGHT) {
            paramMap.put("targetWidth", targetWidthAndHeightPanel.widthSpinner.getValue());
            paramMap.put("targetHeight", targetWidthAndHeightPanel.heightSpinner.getValue());
        } else if (sizeMode == SizeMode.RESOLUTION) {
            paramMap.put("targetResolution", targetResolutionPanel.resolutionSpinner.getValue());
        }

        if (advancedMethodCheckBox.isSelected()) {
            collectBandMethods();
            final String bandResamplings = loadedBandResamplings != null ? loadedBandResamplings : formatBandMethods();
            if (!bandResamplings.isEmpty()) {
                paramMap.put(BAND_RESAMPLINGS_PARAMETER_NAME, bandResamplings);
            }
        }
        paramMap.put(UPSAMPLING_METHOD_PARAMETER_NAME, upsamplingCombo.getSelectedItem());
        paramMap.put(DOWNSAMPLING_METHOD_PARAMETER_NAME, downsamplingCombo.getSelectedItem());
        paramMap.put(FLAGDOWNSAMPLING_METHOD_PARAMETER_NAME, flagDownsamplingCombo.getSelectedItem());
        paramMap.put(PYRAMID_LEVELS_PARAMETER_NAME, pyramidLevelCheckBox.isSelected());
        knownParameters = managedParameters();
    }

    /**
     * The requested band, or the band shown if none was requested.
     */
    private String getReferenceBand() {
        return requestedReferenceBand != null ? requestedReferenceBand :
                (String) referenceBandNameBoxPanel.referenceBandNameBox.getSelectedItem();
    }

    private String formatBandMethods() {
        final StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String[]> method : bandMethods.entrySet()) {
            if (text.length() > 0) {
                text.append(ResamplingPreset.STRING_SEPARATOR);
            }
            text.append(new BandResamplingPreset(method.getKey(), method.getValue()[0], method.getValue()[1]));
        }
        return text.toString();
    }

    /**
     * Takes over the methods of the table if the user changed any, or if no band has a method yet. The methods of
     * bands that the current product does not have are kept for the next product.
     */
    private void collectBandMethods() {
        if (bandResamplingPresets == null) {
            return;
        }
        final Map<String, String> current = getTableMethods();
        final boolean undefined = bandMethods.isEmpty() && loadedBandResamplings == null;
        if (undefined || !current.equals(shownBandMethods)) {
            for (BandResamplingPreset preset : bandResamplingPresets) {
                if (tableBands.contains(preset.getBandName())) {
                    bandMethods.put(preset.getBandName(), new String[]{preset.getDownsamplingAlias(), preset.getUpsamplingAlias()});
                }
            }
            loadedBandResamplings = null;
            shownBandMethods = current;
        }
    }

    private Map<String, String> getTableMethods() {
        final Map<String, String> methods = new LinkedHashMap<>();
        for (BandResamplingPreset preset : bandResamplingPresets) {
            if (tableBands.contains(preset.getBandName())) {     // the other rows are groups
                methods.put(preset.getBandName(), preset.toString());
            }
        }
        return methods;
    }

    private void fillBandMethodTable() {
        if (bandResamplingPresets == null) {
            return;
        }
        final String downsampling = String.valueOf(downsamplingCombo.getSelectedItem());
        final String upsampling = String.valueOf(upsamplingCombo.getSelectedItem());
        for (BandResamplingPreset preset : bandResamplingPresets) {
            final String[] method = bandMethods.get(preset.getBandName());
            preset.setDownsamplingAlias(method != null ? method[0] : downsampling);
            preset.setUpsamplingAlias(method != null ? method[1] : upsampling);
        }
        shownBandMethods = getTableMethods();
        advancedMethodDefinitionPanel.repaint();
    }

    private JComponent createPanel() {
        final PropertySet propertySet = bindingContext.getPropertySet();

        final TableLayout tableLayout = new TableLayout(1);
        tableLayout.setTableAnchor(TableLayout.Anchor.NORTHWEST);
        tableLayout.setTableFill(TableLayout.Fill.HORIZONTAL);
        tableLayout.setTableWeightX(1.0);
        tableLayout.setTablePadding(4, 4);

        final GridLayout defineTargetResolutionPanelLayout = new GridLayout(3, 2);
        defineTargetResolutionPanelLayout.setVgap(4);
        final JPanel defineTargetSizePanel = new JPanel(defineTargetResolutionPanelLayout);
        defineTargetSizePanel.setBorder(BorderFactory.createTitledBorder("Define size of resampled product"));
        targetSizeButtonGroup = new ButtonGroup();
        referenceBandButton = new JRadioButton("By reference band from source product:");
        referenceBandButton.setToolTipText(REFERENCE_BAND_TOOLTIP_TEXT);
        widthAndHeightButton = new JRadioButton("By target width and height:");
        widthAndHeightButton.setToolTipText(TARGET_WIDTH_AND_HEIGHT_TOOLTIP_TEXT);
        resolutionButton = new JRadioButton("By pixel resolution (in m):");
        resolutionButton.setToolTipText(TARGET_RESOLUTION_TOOLTIP_TEXT);
        targetSizeButtonGroup.add(referenceBandButton);
        targetSizeButtonGroup.add(widthAndHeightButton);
        targetSizeButtonGroup.add(resolutionButton);

        defineTargetSizePanel.add(referenceBandButton);
        referenceBandNameBoxPanel = new ReferenceBandNameBoxPanel();
        defineTargetSizePanel.add(referenceBandNameBoxPanel);

        defineTargetSizePanel.add(widthAndHeightButton);
        targetWidthAndHeightPanel = new TargetWidthAndHeightPanel();
        defineTargetSizePanel.add(targetWidthAndHeightPanel);

        defineTargetSizePanel.add(resolutionButton);
        targetResolutionPanel = new TargetResolutionPanel();
        defineTargetSizePanel.add(targetResolutionPanel);

        referenceBandButton.addActionListener(e -> selectSizeMode(SizeMode.REFERENCE_BAND));
        widthAndHeightButton.addActionListener(e -> selectSizeMode(SizeMode.WIDTH_AND_HEIGHT));
        resolutionButton.addActionListener(e -> selectSizeMode(SizeMode.RESOLUTION));

        final TableLayout tableLayoutMethodDefinition = new TableLayout(1);
        tableLayoutMethodDefinition.setTableAnchor(TableLayout.Anchor.NORTHWEST);
        tableLayoutMethodDefinition.setTableFill(TableLayout.Fill.HORIZONTAL);
        tableLayoutMethodDefinition.setTableWeightX(1.0);
        tableLayoutMethodDefinition.setTablePadding(4, 4);
        JPanel methodDefinitionPanel = new JPanel(tableLayoutMethodDefinition);
        methodDefinitionPanel.setBorder(BorderFactory.createTitledBorder("Define resampling algorithm"));

        JPanel upsamplingMethodPanel = new JPanel(new GridLayout(1, 2));
        PropertyDescriptor descriptorUp = propertySet.getProperty(UPSAMPLING_METHOD_PARAMETER_NAME).getDescriptor();
        JLabel upsamplingMethodLabel = new JLabel(descriptorUp.getAttribute("displayName").toString());
        upsamplingMethodLabel.setToolTipText(descriptorUp.getAttribute("description").toString());
        upsamplingMethodPanel.add(upsamplingMethodLabel);
        ComponentAdapter adapterUp = new ComboBoxAdapter(upsamplingCombo);
        bindingContext.bind(descriptorUp.getName(), adapterUp);
        upsamplingMethodPanel.add(upsamplingCombo);

        JPanel downsamplingMethodPanel = new JPanel(new GridLayout(1, 2));
        PropertyDescriptor descriptorDown = propertySet.getProperty(DOWNSAMPLING_METHOD_PARAMETER_NAME).getDescriptor();
        JLabel downsamplingMethodLabel = new JLabel(descriptorDown.getAttribute("displayName").toString());
        downsamplingMethodPanel.setToolTipText(descriptorDown.getAttribute("description").toString());
        downsamplingMethodPanel.add(downsamplingMethodLabel);
        ComponentAdapter adapterDown = new ComboBoxAdapter(downsamplingCombo);
        bindingContext.bind(descriptorDown.getName(), adapterDown);
        downsamplingMethodPanel.add(downsamplingCombo);

        JPanel flagDownsamplingMethodPanel = new JPanel(new GridLayout(1, 2));
        PropertyDescriptor descriptorFlag = propertySet.getProperty(FLAGDOWNSAMPLING_METHOD_PARAMETER_NAME).getDescriptor();
        JLabel flagDownsamplingMethodLabel = new JLabel(descriptorFlag.getAttribute("displayName").toString());
        flagDownsamplingMethodPanel.setToolTipText(descriptorFlag.getAttribute("description").toString());
        flagDownsamplingMethodPanel.add(flagDownsamplingMethodLabel);
        ComponentAdapter adapterFlag = new ComboBoxAdapter(flagDownsamplingCombo);
        bindingContext.bind(descriptorFlag.getName(), adapterFlag);
        flagDownsamplingMethodPanel.add(flagDownsamplingCombo);

        advancedMethodDefinitionPanel = new JPanel(tableLayoutMethodDefinition);
        advancedMethodDefinitionPanel.setVisible(false);

        //panel load and save button
        loadPresetPanel = createLoadSavePresetPanel();

        methodDefinitionPanel.add(upsamplingMethodPanel);
        methodDefinitionPanel.add(tableLayout.createVerticalSpacer());
        methodDefinitionPanel.add(downsamplingMethodPanel);
        methodDefinitionPanel.add(tableLayout.createVerticalSpacer());
        methodDefinitionPanel.add(flagDownsamplingMethodPanel);
        methodDefinitionPanel.add(tableLayout.createVerticalSpacer());
        methodDefinitionPanel.add(createAdvancedCheckBoxPanel());
        methodDefinitionPanel.add(advancedMethodDefinitionPanel);
        methodDefinitionPanel.add(loadPresetPanel);


        JPanel resampleOnPyramidLevelsPanel = new JPanel(new GridLayout(1, 2));
        PropertyDescriptor descriptorResampleOnPyramidLevels = propertySet.getProperty(PYRAMID_LEVELS_PARAMETER_NAME).getDescriptor();
        pyramidLevelCheckBox.setSelected((boolean) descriptorResampleOnPyramidLevels.getAttribute("defaultValue"));
        pyramidLevelCheckBox.setText(descriptorResampleOnPyramidLevels.getAttribute("displayName").toString());
        pyramidLevelCheckBox.setToolTipText(descriptorResampleOnPyramidLevels.getAttribute("description").toString());
        resampleOnPyramidLevelsPanel.add(pyramidLevelCheckBox);

        final JPanel parametersPanel = new JPanel(tableLayout);
        parametersPanel.setBorder(new EmptyBorder(4, 4, 4, 4));
        parametersPanel.add(defineTargetSizePanel);
        //parametersPanel.add(upsamplingMethodPanel);
        //parametersPanel.add(downsamplingMethodPanel);
        //parametersPanel.add(flagDownsamplingMethodPanel);
        parametersPanel.add(methodDefinitionPanel);
        parametersPanel.add(resampleOnPyramidLevelsPanel);
        parametersPanel.add(tableLayout.createVerticalSpacer());
        return parametersPanel;
    }

    /**
     * The user defines the size.
     */
    private void selectSizeMode(final SizeMode mode) {
        automaticSize = false;
        sizeModeChosen = true;
        sizeMode = mode;
        showSizeMode();
    }

    private void showSizeMode() {
        if (sizeMode == SizeMode.UNDEFINED) {
            targetSizeButtonGroup.clearSelection();
        } else {
            referenceBandButton.setSelected(sizeMode == SizeMode.REFERENCE_BAND);
            widthAndHeightButton.setSelected(sizeMode == SizeMode.WIDTH_AND_HEIGHT);
            resolutionButton.setSelected(sizeMode == SizeMode.RESOLUTION);
        }
        referenceBandNameBoxPanel.setEnabled(sizeMode == SizeMode.REFERENCE_BAND);
        targetWidthAndHeightPanel.setEnabled(sizeMode == SizeMode.WIDTH_AND_HEIGHT);
        targetResolutionPanel.setEnabled(sizeMode == SizeMode.RESOLUTION);
    }

    /**
     * Shows what depends on the product. The requested parameters are not changed.
     */
    private void showSourceProduct(final Product product) {
        referenceBandButton.setEnabled(product.getNumBands() > 0);
        widthAndHeightButton.setEnabled(allOffsetsAreEqual(product));
        resolutionButton.setEnabled(isMapProjected(product));

        if (automaticSize) {
            // the resolution is an integer: another one (e.g. 1.5 m or degrees) would change the size
            final double resolution = isMapProjected(product) ? getFinestResolution(product) : 0;
            sizeMode = resolution >= 1 && Math.abs(resolution - Math.rint(resolution)) < 1e-6 ? SizeMode.RESOLUTION :
                    allOffsetsAreEqual(product) ? SizeMode.WIDTH_AND_HEIGHT : SizeMode.REFERENCE_BAND;
        }
        referenceBandNameBoxPanel.showProduct(product);
        targetWidthAndHeightPanel.showProduct(product);
        targetResolutionPanel.showProduct(product);
        showBandMethods(product);
    }

    private void showBandMethods(final Product product) {
        final List<String> bands = Arrays.asList(product.getBandNames());
        final String grouping = product.getAutoGrouping() != null ? product.getAutoGrouping().toString() : null;
        if (bandResamplingPresets != null && bands.equals(tableBands) && Objects.equals(grouping, tableGrouping)) {
            return;
        }
        if (advancedMethodCheckBox.isSelected()) {
            collectBandMethods();
        }
        tableBands = bands;
        tableGrouping = grouping;

        final BandsTreeModel treeModel = new BandsTreeModel(product);
        final String[] rows = treeModel.getRows();
        bandResamplingPresets = new BandResamplingPreset[rows.length];
        for (int i = 0; i < rows.length; i++) {
            bandResamplingPresets[i] = new BandResamplingPreset(rows[i], null, null);
        }
        fillBandMethodTable();

        resamplingRowModel = new ResamplingRowModel(bandResamplingPresets, treeModel);
        final OutlineModel outlineModel = DefaultOutlineModel.createOutlineModel(treeModel, resamplingRowModel, true, "Bands");
        final Outline outline = new Outline();
        outline.setRootVisible(false);
        outline.setModel(outlineModel);
        ResamplingUtils.setUpUpsamplingColumn(outline, outline.getColumnModel().getColumn(1), null);
        ResamplingUtils.setUpDownsamplingColumn(outline, outline.getColumnModel().getColumn(2), null);

        advancedMethodDefinitionPanel.removeAll();
        advancedMethodDefinitionPanel.add(new JScrollPane(outline));
        advancedMethodDefinitionPanel.revalidate();
    }

    private static boolean isMapProjected(final Product product) {
        return product.getSceneGeoCoding() instanceof CrsGeoCoding;     // condition of the operator
    }

    private static double getFinestResolution(final Product product) {
        double resolution = Double.MAX_VALUE;
        for (Band band : product.getBands()) {
            resolution = Math.min(resolution, Math.abs(band.getImageToModelTransform().getScaleX()));
        }
        return resolution == Double.MAX_VALUE ? 1 : resolution;
    }

    private static boolean allOffsetsAreEqual(final Product product) {
        final List<RasterDataNode> nodes = new ArrayList<>(Arrays.asList(product.getBands()));
        nodes.addAll(Arrays.asList(product.getTiePointGrids()));
        for (RasterDataNode node : nodes) {
            final AffineTransform first = nodes.get(0).getImageToModelTransform();
            final AffineTransform transform = node.getImageToModelTransform();
            if (Math.abs(transform.getTranslateX() - first.getTranslateX()) > 1e-8 ||
                    Math.abs(transform.getTranslateY() - first.getTranslateY()) > 1e-8) {
                return false;
            }
        }
        return true;
    }

    private class TargetResolutionPanel extends JPanel {

        private JSpinner resolutionSpinner;
        private JLabel targetResolutionTargetWidthLabel;
        private JLabel targetResolutionTargetHeightLabel;
        private final JLabel targetResolutionTargetWidthNameLabel;
        private final JLabel targetResolutionNameTargetHeightLabel;

        TargetResolutionPanel() {
            setToolTipText(TARGET_RESOLUTION_TOOLTIP_TEXT);
            resolutionSpinner = new JSpinner(new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 1));
            resolutionSpinner.setEnabled(false);
            resolutionSpinner.addChangeListener(e -> {
                if (!updating) {
                    automaticSize = false;
                }
                updateTargetResolutionTargetWidthAndHeight();
            });
            final GridLayout layout = new GridLayout(3, 1);
            layout.setVgap(2);
            setLayout(layout);
            JPanel targetResolutionTargetWidthPanel = new JPanel(new GridLayout(1, 2));
            targetResolutionTargetWidthNameLabel = new JLabel("Resulting target width: ");
            targetResolutionTargetWidthNameLabel.setEnabled(false);
            targetResolutionTargetWidthPanel.add(targetResolutionTargetWidthNameLabel);
            targetResolutionTargetWidthLabel = new JLabel();
            targetResolutionTargetWidthLabel.setEnabled(false);
            targetResolutionTargetWidthPanel.add(targetResolutionTargetWidthLabel);
            JPanel targetResolutionTargetHeightPanel = new JPanel(new GridLayout(1, 2));
            targetResolutionNameTargetHeightLabel = new JLabel("Resulting target height: ");
            targetResolutionNameTargetHeightLabel.setEnabled(false);
            targetResolutionTargetHeightPanel.add(targetResolutionNameTargetHeightLabel);
            targetResolutionTargetHeightLabel = new JLabel();
            targetResolutionTargetHeightLabel.setEnabled(false);
            targetResolutionTargetHeightPanel.add(targetResolutionTargetHeightLabel);
            add(resolutionSpinner);
            add(targetResolutionTargetWidthPanel);
            add(targetResolutionTargetHeightPanel);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            resolutionSpinner.setEnabled(enabled);
            targetResolutionTargetWidthLabel.setEnabled(enabled);
            targetResolutionTargetHeightLabel.setEnabled(enabled);
            targetResolutionTargetWidthNameLabel.setEnabled(enabled);
            targetResolutionNameTargetHeightLabel.setEnabled(enabled);
            if (enabled) {
                updateTargetResolutionTargetWidthAndHeight();
            }
        }

        private void updateTargetResolutionTargetWidthAndHeight() {
            String width = "";
            String height = "";
            final int resolution = ((Number) resolutionSpinner.getValue()).intValue();
            if (resolution > 0 && hasUsableSourceProducts() && isMapProjected(sourceProducts[0])) {
                // computed like the operator does
                final Product product = sourceProducts[0];
                final AffineTransform transform = Product.findImageToModelTransform(product.getSceneGeoCoding());
                width = String.valueOf((int) Math.ceil(product.getSceneRasterWidth() * Math.abs(transform.getScaleX()) / resolution));
                height = String.valueOf((int) Math.ceil(product.getSceneRasterHeight() * Math.abs(transform.getScaleY()) / resolution));
            }
            targetResolutionTargetWidthLabel.setText(width);
            targetResolutionTargetHeightLabel.setText(height);
        }

        private void showProduct(final Product product) {
            if (sizeMode != SizeMode.RESOLUTION || automaticSize) {
                resolutionSpinner.setValue(Math.max(1, (int) Math.round(getFinestResolution(product))));
            }
            updateTargetResolutionTargetWidthAndHeight();
        }
    }


    private class TargetWidthAndHeightPanel extends JPanel {

        private JSpinner widthSpinner;
        private JSpinner heightSpinner;
        private double targetWidthHeightRatio;
        private final JLabel targetWidthNameLabel;
        private final JLabel targetHeightNameLabel;
        private final JLabel widthHeightRatioNameLabel;
        private JLabel widthHeightRatioLabel;

        TargetWidthAndHeightPanel() {
            setToolTipText(TARGET_WIDTH_AND_HEIGHT_TOOLTIP_TEXT);
            targetWidthHeightRatio = 1.0;
            final GridLayout layout = new GridLayout(3, 2);
            layout.setVgap(2);
            setLayout(layout);
            targetWidthNameLabel = new JLabel("Target width:");
            targetWidthNameLabel.setEnabled(false);
            add(targetWidthNameLabel);
            widthSpinner = new JSpinner(new SpinnerNumberModel(100, 0, 1000000, 1));
            widthSpinner.setEnabled(false);
            add(widthSpinner);
            targetHeightNameLabel = new JLabel("Target height:");
            targetHeightNameLabel.setEnabled(false);
            add(targetHeightNameLabel);
            heightSpinner = new JSpinner(new SpinnerNumberModel(100, 0, 1000000, 1));
            heightSpinner.setEnabled(false);
            add(heightSpinner);
            widthHeightRatioNameLabel = new JLabel("Width / height ratio: ");
            widthHeightRatioNameLabel.setEnabled(false);
            add(widthHeightRatioNameLabel);
            widthHeightRatioLabel = new JLabel();
            widthHeightRatioLabel.setEnabled(false);
            add(widthHeightRatioLabel);
            widthSpinner.addChangeListener(e -> updateTargetWidth());
            heightSpinner.addChangeListener(e -> updateTargetHeight());
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            widthSpinner.setEnabled(enabled);
            heightSpinner.setEnabled(enabled);
            widthHeightRatioLabel.setEnabled(enabled);
            targetWidthNameLabel.setEnabled(enabled);
            targetHeightNameLabel.setEnabled(enabled);
            widthHeightRatioNameLabel.setEnabled(enabled);
        }

        private void updateTargetWidth() {
            if (!updating) {
                final int width = ((Number) widthSpinner.getValue()).intValue();
                setByUser(heightSpinner, width / targetWidthHeightRatio);
            }
        }

        private void updateTargetHeight() {
            if (!updating) {
                final int height = ((Number) heightSpinner.getValue()).intValue();
                setByUser(widthSpinner, height * targetWidthHeightRatio);
            }
        }

        /**
         * The user changed one side: the other one follows.
         */
        private void setByUser(final JSpinner otherSide, final double value) {
            automaticSize = false;
            updating = true;
            try {
                otherSide.setValue(Math.max(1, (int) Math.round(value)));
            } finally {
                updating = false;
            }
        }

        private void setTargetSize(final int width, final int height) {
            widthSpinner.setValue(width);
            heightSpinner.setValue(height);
            if (width > 0 && height > 0) {
                setRatio(width / (double) height);
            }
        }

        private void setRatio(final double ratio) {
            targetWidthHeightRatio = ratio;
            widthHeightRatioLabel.setText(String.format("%.5f", ratio));
        }

        private void showProduct(final Product product) {
            if (sizeMode != SizeMode.WIDTH_AND_HEIGHT || automaticSize) {
                setTargetSize(product.getSceneRasterWidth(), product.getSceneRasterHeight());
            } else {
                setRatio(product.getSceneRasterWidth() / (double) product.getSceneRasterHeight());
            }
        }
    }

    private class ReferenceBandNameBoxPanel extends JPanel {

        private JComboBox<String> referenceBandNameBox;
        private JLabel referenceBandTargetWidthLabel;
        private JLabel referenceBandTargetHeightLabel;
        private final JLabel referenceBandTargetHeightNameLabel;
        private final JLabel referenceBandTargetWidthNameLabel;

        ReferenceBandNameBoxPanel() {
            setToolTipText(REFERENCE_BAND_TOOLTIP_TEXT);
            referenceBandNameBox = new JComboBox<>();
            referenceBandNameBox.addActionListener(e -> {
                if (!updating) {
                    automaticSize = false;
                    requestedReferenceBand = (String) referenceBandNameBox.getSelectedItem();
                    updateReferenceBandTargetWidthAndHeight();
                }
            });
            final GridLayout referenceBandNameBoxPanelLayout = new GridLayout(3, 1);
            referenceBandNameBoxPanelLayout.setVgap(2);
            setLayout(referenceBandNameBoxPanelLayout);
            add(referenceBandNameBox);
            JPanel referenceBandNameTargetWidthPanel = new JPanel(new GridLayout(1, 2));
            referenceBandTargetWidthNameLabel = new JLabel("Resulting target width: ");
            referenceBandNameTargetWidthPanel.add(referenceBandTargetWidthNameLabel);
            referenceBandTargetWidthLabel = new JLabel();
            referenceBandNameTargetWidthPanel.add(referenceBandTargetWidthLabel);
            JPanel referenceBandNameTargetHeightPanel = new JPanel(new GridLayout(1, 2));
            referenceBandTargetHeightNameLabel = new JLabel("Resulting target height: ");
            referenceBandNameTargetHeightPanel.add(referenceBandTargetHeightNameLabel);
            referenceBandTargetHeightLabel = new JLabel();
            referenceBandNameTargetHeightPanel.add(referenceBandTargetHeightLabel);
            add(referenceBandNameTargetWidthPanel);
            add(referenceBandNameTargetHeightPanel);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            referenceBandNameBox.setEnabled(enabled);
            referenceBandTargetWidthLabel.setEnabled(enabled);
            referenceBandTargetHeightLabel.setEnabled(enabled);
            referenceBandTargetWidthNameLabel.setEnabled(enabled);
            referenceBandTargetHeightNameLabel.setEnabled(enabled);
        }

        private void updateReferenceBandTargetWidthAndHeight() {
            final Object selected = referenceBandNameBox.getSelectedItem();
            final Band band = selected != null && hasUsableSourceProducts() ? sourceProducts[0].getBand(selected.toString()) : null;
            referenceBandTargetWidthLabel.setText(band != null ? "" + band.getRasterWidth() : "");
            referenceBandTargetHeightLabel.setText(band != null ? "" + band.getRasterHeight() : "");
        }

        /**
         * Shows the band of the graph while no product is known.
         */
        private void showRequestedBand() {
            referenceBandNameBox.setModel(new DefaultComboBoxModel<>(new String[]{requestedReferenceBand}));
        }

        private void showProduct(final Product product) {
            referenceBandNameBox.setModel(new DefaultComboBoxModel<>(product.getBandNames()));
            if (requestedReferenceBand != null) {
                // a missing band leaves the box empty; the request is kept for the next product
                final Band band = product.getBand(requestedReferenceBand);
                referenceBandNameBox.setSelectedItem(band != null ? band.getName() : null);
            }
            updateReferenceBandTargetWidthAndHeight();
        }
    }

    private JPanel createAdvancedCheckBoxPanel() {
        advancedMethodCheckBox = new JCheckBox("Advanced Method Definition by Band", false);

        advancedMethodCheckBox.addActionListener(e -> {
            if (advancedMethodCheckBox.isSelected()) {
                fillBandMethodTable();
            } else {
                // not written any more, but shown again if the user turns it on again
                collectBandMethods();
                loadedBandResamplings = null;
            }
            showAdvancedState();
        });

        final JPanel propertyPanel = new JPanel(new GridLayout(1, 1));
        propertyPanel.add(advancedMethodCheckBox);

        return propertyPanel;
    }

    private void showAdvancedState() {
        final boolean advanced = advancedMethodCheckBox.isSelected();
        advancedMethodDefinitionPanel.setVisible(advanced);
        advancedMethodDefinitionPanel.revalidate();
        loadPresetPanel.setVisible(advanced);
        upsamplingCombo.setEnabled(!advanced);
        downsamplingCombo.setEnabled(!advanced);
        flagDownsamplingCombo.setEnabled(!advanced);
    }

    private JPanel createLoadSavePresetPanel() {
        final TableLayout tableLayoutMethodDefinition = new TableLayout(2);
        tableLayoutMethodDefinition.setTableAnchor(TableLayout.Anchor.NORTHWEST);
        tableLayoutMethodDefinition.setTableFill(TableLayout.Fill.HORIZONTAL);
        tableLayoutMethodDefinition.setTableWeightX(1.0);
        tableLayoutMethodDefinition.setTablePadding(4, 4);
        JPanel panel = new JPanel(tableLayoutMethodDefinition);

        //Add Load preset button
        final ImageIcon loadIcon = TangoIcons.actions_document_open(TangoIcons.Res.R22);
        JButton loadButton = new JButton("Import Preset...", loadIcon);
        loadButton.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!hasUsableSourceProducts() || bandResamplingPresets == null) {
                    AbstractDialog.showWarningDialog(panel, "Connect a source product first.", "Resampling preset");
                    return;
                }

                SnapFileChooser fileChooser = new SnapFileChooser(SystemUtils.getAuxDataPath().resolve(ResamplingUtils.RESAMPLING_PRESET_FOLDER).toFile());
                fileChooser.setAcceptAllFileFilterUsed(true);
                fileChooser.setDialogTitle("Select resampling preset");
                SnapFileFilter fileFilter = new SnapFileFilter("ResPreset", ".res", "Resampling preset files");

                fileChooser.addChoosableFileFilter(fileFilter);

                fileChooser.setFileFilter(fileFilter);

                fileChooser.setDialogType(SnapFileChooser.OPEN_DIALOG);

                File selectedFile;
                while (true) {
                    int i = fileChooser.showDialog(panel, null);
                    if (i == SnapFileChooser.APPROVE_OPTION) {
                        selectedFile = fileChooser.getSelectedFile();
                        try {
                            ResamplingPreset resamplingPreset = ResamplingPreset.loadResamplingPreset(selectedFile);

                            //check that bands corresponds with opened product
                            if(!resamplingPreset.isCompatibleWithProduct(sourceProducts[0])) {
                                AbstractDialog.showWarningDialog(panel,
                                                                 "Resampling preset incompatible with selected input product.",
                                                                 "Resampling preset incompatibility");
                                break;
                            }
                            //todo check upsampling and resampling method exist

                            for(BandResamplingPreset bandResamplingPreset : resamplingPreset.getBandResamplingPresets()) {
                                resamplingRowModel.setValueFor(bandResamplingPreset.getBandName(),0,bandResamplingPreset.getUpsamplingAlias());
                                resamplingRowModel.setValueFor(bandResamplingPreset.getBandName(),1,bandResamplingPreset.getDownsamplingAlias());
                                advancedMethodDefinitionPanel.repaint();
                            }
                        } catch (IOException e1) {
                            AbstractDialog.showWarningDialog(panel,
                                                             "Cannot load resampling preset.",
                                                             "Cannot load resampling preset.");
                        }
                        break;
                    } else {
                        // Canceled
                        selectedFile = null;
                        break;
                    }
                }

            }
        });
        panel.add(loadButton);


        //Add Save preset button
        final ImageIcon saveIcon = TangoIcons.actions_document_save_as(TangoIcons.Res.R22);
        JButton saveButton = new JButton("Save Preset", saveIcon);
        saveButton.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!hasUsableSourceProducts() || bandResamplingPresets == null) {
                    AbstractDialog.showWarningDialog(panel, "Connect a source product first.", "Resampling preset");
                    return;
                }

                SnapFileChooser fileChooser = new SnapFileChooser(SystemUtils.getAuxDataPath().resolve(ResamplingUtils.RESAMPLING_PRESET_FOLDER).toFile());
                fileChooser.setAcceptAllFileFilterUsed(true);
                fileChooser.setDialogTitle("Select resampling preset");
                SnapFileFilter fileFilter = new SnapFileFilter("ResPreset", ".res", "Resampling preset files");

                fileChooser.addChoosableFileFilter(fileFilter);

                fileChooser.setFileFilter(fileFilter);

                fileChooser.setDialogType(SnapFileChooser.SAVE_DIALOG);

                File selectedFile;
                while (true) {
                    int i = fileChooser.showDialog(panel, null);
                    if (i == SnapFileChooser.APPROVE_OPTION) {
                        selectedFile = fileChooser.getSelectedFile();
                        if (!selectedFile.exists()) {
                            break;
                        }
                        i = JOptionPane.showConfirmDialog(panel,
                                                          "The file\n" + selectedFile + "\nalready exists.\nOverwrite?",
                                                          "File exists", JOptionPane.YES_NO_CANCEL_OPTION);
                        if (i == JOptionPane.CANCEL_OPTION) {
                            // Canceled
                            selectedFile = null;
                            break;
                        } else if (i == JOptionPane.YES_OPTION) {
                            // Overwrite existing file
                            break;
                        }
                    } else {
                        // Canceled
                        selectedFile = null;
                        break;
                    }
                }
                if(selectedFile != null) {
                    ResamplingPreset auxPreset = new ResamplingPreset(selectedFile.getName(),bandResamplingPresets);
                    if (!auxPreset.saveToFile(selectedFile, sourceProducts[0])) {
                        AbstractDialog.showWarningDialog(panel, "Cannot write " + selectedFile, "Resampling preset");
                    }
                }
            }
        });
        panel.add(saveButton);

        panel.setVisible(false);
        return panel;
    }
}
