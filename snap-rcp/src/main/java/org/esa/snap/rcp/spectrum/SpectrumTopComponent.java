/*
 * Copyright (C) 2014 Brockmann Consult GmbH (info@brockmann-consult.de)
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
package org.esa.snap.rcp.spectrum;

import com.bc.ceres.glayer.support.ImageLayer;
import com.bc.ceres.multilevel.MultiLevelModel;
import eu.esa.snap.core.datamodel.group.BandGroupsManager;
import org.esa.snap.core.datamodel.*;
import org.esa.snap.core.util.FeatureUtils;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.rcp.actions.help.HelpAction;
import org.esa.snap.rcp.placemark.PlacemarkUtils;
import org.esa.snap.rcp.placemark.ProductChooser;
import org.esa.snap.rcp.statistics.XYPlotMarker;
import org.esa.snap.rcp.util.Dialogs;
import org.esa.snap.rcp.windows.ToolTopComponent;
import org.esa.snap.ui.*;
import org.esa.snap.ui.product.ProductSceneView;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.esa.snap.ui.tool.ToolButtonFactory;
import org.jfree.chart.*;
import org.jfree.chart.axis.ValueAxis;
import org.jfree.chart.plot.PlotOrientation;
import org.jfree.data.xy.XYDataset;
import org.locationtech.jts.geom.Geometry;
import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionReferences;
import org.openide.util.HelpCtx;
import org.openide.util.NbBundle;
import org.openide.windows.TopComponent;

import javax.swing.*;
import javax.swing.border.BevelBorder;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.List;
import java.util.*;

@TopComponent.Description(preferredID = "SpectrumTopComponent", iconBase = "org/esa/snap/rcp/icons/Spectrum.gif")
@TopComponent.Registration(mode = "Spectrum", openAtStartup = false, position = 80)
@ActionID(category = "Window", id = "org.esa.snap.rcp.statistics.SpectrumTopComponent")
@ActionReferences({
        @ActionReference(path = "Menu/Optical", position = 0),
        @ActionReference(path = "Menu/View/Tool Windows/Optical"),
        @ActionReference(path = "Toolbars/Tool Windows")
})
@TopComponent.OpenActionRegistration(displayName = "#CTL_SpectrumTopComponent_Name", preferredID = "SpectrumTopComponent")
@NbBundle.Messages({"CTL_SpectrumTopComponent_Name=Spectrum View", "CTL_SpectrumTopComponent_HelpId=showSpectrumWnd"})
/*
 * A window which displays spectra at selected pixel positions.
 */
public class SpectrumTopComponent extends ToolTopComponent {

    public static final String ID = SpectrumTopComponent.class.getName();

    private static final String SUPPRESS_MESSAGE_KEY = "plugin.spectrum.tip";
    private static final float EPSILON_FOR_PRODUCT_COMPATIBILITY_TEST = 1e-8f;

    private boolean wasOpenedBefore = false;

    private final Map<Product, ProductSpectra> productToSpectraMap = new HashMap<>();
    private final List<Product> secondaryProducts = new ArrayList<>();
    private final Map<Product, Geometry> productIntersection = new HashMap<>();

    private final ProductNodeListenerAdapter productNodeHandler;
    private final PinSelectionChangeListener pinSelectionChangeListener;
    private final PixelPositionListener pixelPositionListener;
    private final BandGroupsManager bandGroupsManager;

    private AbstractButton filterButton;
    private AbstractButton showSpectrumForCursorButton;
    private AbstractButton showSpectraForSelectedPinsButton;
    private AbstractButton showSpectraForAllPinsButton;
    private AbstractButton showSecondaryProductSpectrumButton;
    private AbstractButton showGridButton;

    private boolean tipShown;
    private ProductSceneView currentView;
    private Product currentProduct;
    private ChartPanel chartPanel;
    private ChartHandler chartHandler;

    private boolean domainAxisAdjustmentIsFrozen;
    private boolean rangeAxisAdjustmentIsFrozen;
    private boolean isCodeInducedAxisChange;
    private boolean automaticAdjustment;
    private ProductManager productManager;
    private boolean pixelPosNotAvailable;

    public SpectrumTopComponent() {
        productNodeHandler = new ProductNodeHandler(this);
        pinSelectionChangeListener = new PinSelectionChangeListener(this);
        pixelPositionListener = new CursorSpectrumPixelPositionListener(this);
        bandGroupsManager = getBandGroupsManager();

        initUI();
    }

    private BandGroupsManager getBandGroupsManager() {
        final BandGroupsManager bandGroupsManager;
        try {
            bandGroupsManager = BandGroupsManager.getInstance();
        } catch (IOException e) {
            Dialogs.showError(e.getMessage());
            throw new RuntimeException(e);
        }
        return bandGroupsManager;
    }

    @Override
    public HelpCtx getHelpCtx() {
        return new HelpCtx(Bundle.CTL_SpectrumTopComponent_HelpId());
    }

    private void setCurrentView(ProductSceneView view) {
        ProductSceneView oldView = currentView;
        currentView = view;
        if (oldView != currentView) {
            if (oldView != null) {
                // Pins without a geographic position depend on the displayed raster.
                chartHandler.clearPositionCaches();
                oldView.removePropertyChangeListener(ProductSceneView.PROPERTY_NAME_SELECTED_PIN, pinSelectionChangeListener);
            }
            if (currentView != null) {
                currentView.addPropertyChangeListener(ProductSceneView.PROPERTY_NAME_SELECTED_PIN, pinSelectionChangeListener);
                setCurrentProduct(currentView.getProduct());
                setUpSpectra();
                recreateChart();
            }
            updateUIState();
        }
    }

    Product getCurrentProduct() {
        return currentProduct;
    }

    ProductSceneView getCurrentView() {
        return currentView;
    }

    List<Product> getSecondaryProducts() {
        return secondaryProducts;
    }

    ChartUpdater.ChartUpdaterContext createChartUpdaterContext() {
        return new SpectrumChartUpdaterAdapter(this);
    }

    ChartHandler getChartHandler() {
        return chartHandler;
    }

    boolean isAutomaticAdjustment() {
        return automaticAdjustment;
    }

    void setAutomaticAdjustment(boolean automaticAdjustment) {
        this.automaticAdjustment = automaticAdjustment;
    }

    void setCodeInducedAxisChange(boolean codeInducedAxisChange) {
        isCodeInducedAxisChange = codeInducedAxisChange;
    }

    boolean isDomainAxisAdjustmentIsFrozen() {
        return domainAxisAdjustmentIsFrozen;
    }

    void setDomainAxisAdjustmentIsFrozen(boolean domainAxisAdjustmentIsFrozen) {
        this.domainAxisAdjustmentIsFrozen = domainAxisAdjustmentIsFrozen;
    }

    boolean isRangeAxisAdjustmentIsFrozen() {
        return rangeAxisAdjustmentIsFrozen;
    }

    void setRangeAxisAdjustmentIsFrozen(boolean rangeAxisAdjustmentIsFrozen) {
        this.rangeAxisAdjustmentIsFrozen = rangeAxisAdjustmentIsFrozen;
    }

    private void setCurrentProduct(Product product) {
        if (currentProduct != product) {
            Product oldProduct = currentProduct;
            currentProduct = product;
            if (oldProduct != null && !secondaryProducts.contains(oldProduct)) {
                oldProduct.removeProductNodeListener(productNodeHandler);
            }
            if (currentProduct != null && !secondaryProducts.contains(currentProduct)) {
                currentProduct.addProductNodeListener(productNodeHandler);
            }
            if (currentProduct == null) {
                chartHandler.setEmptyPlot();
            }
            updateUIState();
        }
    }

    void updateUIState() {
        boolean hasView = currentView != null;
        boolean hasProduct = currentProduct != null;
        boolean hasSelectedPins = hasView && currentView.getSelectedPins().length > 0;
        boolean hasPins = hasProduct && currentProduct.getPinGroup().getNodeCount() > 0;
        filterButton.setEnabled(hasProduct);
        showSpectrumForCursorButton.setEnabled(hasView);
        showSpectraForSelectedPinsButton.setEnabled(hasSelectedPins);
        showSpectraForAllPinsButton.setEnabled(hasPins);
        showGridButton.setEnabled(hasView);
        chartPanel.setEnabled(hasProduct);    // todo - hasSpectraGraphs
        showGridButton.setSelected(hasView);
        chartHandler.setGridVisible(showGridButton.isSelected());
        updateSecondaryProductButtonState();
    }

    private void updateSecondaryProductButtonState() {
        if (currentProduct == null) {
            clearSecondaryProducts();
            clearProductIntersections();
            showSecondaryProductSpectrumButton.setEnabled(false);
            return;
        }
        Product[] products = productManager.getProducts();
        Geometry primGeometry = null;
        for (Product product : products) {
            if (currentProduct == product) {
                continue;
            }
            if (currentProduct.isCompatibleProduct(product, EPSILON_FOR_PRODUCT_COMPATIBILITY_TEST)) {
                showSecondaryProductSpectrumButton.setEnabled(true);
                return;
            }

            if (primGeometry == null) {
                primGeometry = FeatureUtils.createGeoBoundaryPolygon(currentProduct);
            }
            final Geometry secGeometry = FeatureUtils.createGeoBoundaryPolygon(product);
            final Geometry intersection = secGeometry.intersection(primGeometry);

            if (intersection != null && intersection.getArea() > 0) {
                showSecondaryProductSpectrumButton.setEnabled(true);
                return;
            }
        }
        showSecondaryProductSpectrumButton.setEnabled(false);
    }

    void setPrepareForUpdateMessage() {
        chartHandler.setCollectingSpectralInformationMessage();
    }

    void clearPrepareForUpdateMessage() {
        chartHandler.setPlotMessage("");
    }

    void updateData(int pixelX, int pixelY, int level, boolean pixelPosInRasterBounds) {
        chartHandler.setPosition(pixelX, pixelY, level, pixelPosInRasterBounds);
        chartHandler.updateData();
    }

    void updateChart(boolean adjustAxes) {
        chartHandler.setAutomaticRangeAdjustments(adjustAxes);
        updateChart();
    }

    void updateChart() {
        maybeShowTip();
        chartHandler.updateChart();
        chartPanel.repaint();
    }

    private void maybeShowTip() {
        if (!tipShown) {
            final String message = "<html>Tip: If you press the SHIFT key while moving the mouse cursor over<br/>" +
                    "an image, " + SnapApp.getDefault().getInstanceName() + " adjusts the diagram axes " +
                    "to the local values at the<br/>" +
                    "current pixel position, if you release the SHIFT key again, then the<br/>" +
                    "min/max are accumulated again.</html>";
            Dialogs.showInformation("Spectrum Tip", message, SUPPRESS_MESSAGE_KEY);
            tipShown = true;
        }
    }

    private void initUI() {
        final JFreeChart chart = ChartFactory.createXYLineChart(Bundle.CTL_SpectrumTopComponent_Name(),
                "Wavelength (nm)", "", null, PlotOrientation.VERTICAL,
                true, true, false);
        chart.getXYPlot().getRangeAxis().addChangeListener(axisChangeEvent -> {
            if (!isCodeInducedAxisChange) {
                setRangeAxisAdjustmentIsFrozen(!((ValueAxis) axisChangeEvent.getAxis()).isAutoRange());
            }
        });
        chart.getXYPlot().getDomainAxis().addChangeListener(axisChangeEvent -> {
            if (!isCodeInducedAxisChange) {
                setDomainAxisAdjustmentIsFrozen(!((ValueAxis) axisChangeEvent.getAxis()).isAutoRange());
            }
        });
        chart.getXYPlot().getRangeAxis().setAutoRange(false);
        setRangeAxisAdjustmentIsFrozen(false);
        chart.getXYPlot().getDomainAxis().setAutoRange(false);
        setDomainAxisAdjustmentIsFrozen(false);
        chartPanel = new ChartPanel(chart);
        chartHandler = new ChartHandler(this, chart);
        final XYPlotMarker plotMarker = new XYPlotMarker(chartPanel, new XYPlotMarker.Listener() {
            @Override
            public void pointSelected(XYDataset xyDataset, int seriesIndex, Point2D dataPoint) {
                //do nothing
            }

            @Override
            public void pointDeselected() {
                //do nothing
            }
        });

        filterButton = ToolButtonFactory.createButton(UIUtils.loadImageIcon("icons/Filter24.gif"), false);
        filterButton.setName("filterButton");
        filterButton.setEnabled(false);
        filterButton.addActionListener(e -> {
            selectSpectralBands();
            recreateChart();
        });

        showSpectrumForCursorButton = ToolButtonFactory.createButton(
                UIUtils.loadImageIcon("icons/CursorSpectrum24.gif"), true);
        showSpectrumForCursorButton.addActionListener(e -> recreateChart());
        showSpectrumForCursorButton.setName("showSpectrumForCursorButton");
        showSpectrumForCursorButton.setSelected(true);
        showSpectrumForCursorButton.setToolTipText("Show spectrum at cursor position.");

        showSpectraForSelectedPinsButton = ToolButtonFactory.createButton(
                UIUtils.loadImageIcon("icons/SelectedPinSpectra24.gif"), true);
        showSpectraForSelectedPinsButton.addActionListener(e -> {
            if (showSpectraForAllPinsButton.isSelected()) {
                showSpectraForAllPinsButton.setSelected(false);
            } else if (!showSpectraForSelectedPinsButton.isSelected()) {
                plotMarker.setInvisible();
            }
            recreateChart();
        });
        showSpectraForSelectedPinsButton.setName("showSpectraForSelectedPinsButton");
        showSpectraForSelectedPinsButton.setToolTipText("Show spectra for selected pins.");

        showSpectraForAllPinsButton = ToolButtonFactory.createButton(UIUtils.loadImageIcon("icons/PinSpectra24.gif"),
                true);
        showSpectraForAllPinsButton.addActionListener(e -> {
            if (showSpectraForSelectedPinsButton.isSelected()) {
                showSpectraForSelectedPinsButton.setSelected(false);
            } else if (!showSpectraForAllPinsButton.isSelected()) {
                plotMarker.setInvisible();
            }
            recreateChart();
        });
        showSpectraForAllPinsButton.setName("showSpectraForAllPinsButton");
        showSpectraForAllPinsButton.setToolTipText("Show spectra for all pins.");

        showGridButton = ToolButtonFactory.createButton(UIUtils.loadImageIcon("icons/SpectrumGrid24.gif"), true);
        showGridButton.addActionListener(e -> chartHandler.setGridVisible(showGridButton.isSelected()));
        showGridButton.setName("showGridButton");
        showGridButton.setToolTipText("Show diagram grid.");

        showSecondaryProductSpectrumButton = ToolButtonFactory.createButton(
                UIUtils.loadImageIcon("icons/SelectSecondaryProductSpectra24.gif"), true);
        showSecondaryProductSpectrumButton.addActionListener(e -> selectSecondaryProduct());
        showSecondaryProductSpectrumButton.setName("showSecondaryProductSpectrumButton");
        showSecondaryProductSpectrumButton.setSelected(false);
        showSecondaryProductSpectrumButton.setEnabled(false);
        showSecondaryProductSpectrumButton.setToolTipText("Show spectrum at cursor position of secondary product.");

        AbstractButton exportSpectraButton = ToolButtonFactory.createButton(UIUtils.loadImageIcon("icons/Export24.gif"),
                false);
        exportSpectraButton.addActionListener(new SpectraExportAction(this));
        exportSpectraButton.setToolTipText("Export spectra to text file.");
        exportSpectraButton.setName("exportSpectraButton");

        AbstractButton helpButton = ToolButtonFactory.createButton(new HelpAction(this), false);
        helpButton.setName("helpButton");
        helpButton.setToolTipText("Help.");


        final JPanel buttonPane = GridBagUtils.createPanel();
        final GridBagConstraints gbc = new GridBagConstraints();
        gbc.anchor = GridBagConstraints.CENTER;
        gbc.fill = GridBagConstraints.NONE;
        gbc.insets.top = 2;
        gbc.gridy = 0;
        buttonPane.add(filterButton, gbc);
        gbc.gridy++;
        buttonPane.add(showSpectrumForCursorButton, gbc);
        gbc.gridy++;
        buttonPane.add(showSpectraForSelectedPinsButton, gbc);
        gbc.gridy++;
        buttonPane.add(showSpectraForAllPinsButton, gbc);
        gbc.gridy++;
        buttonPane.add(showGridButton, gbc);
        gbc.gridy++;
        buttonPane.add(showSecondaryProductSpectrumButton, gbc);
        gbc.gridy++;
        buttonPane.add(exportSpectraButton, gbc);

        gbc.gridy++;
        gbc.insets.bottom = 0;
        gbc.fill = GridBagConstraints.VERTICAL;
        gbc.weighty = 1.0;
        gbc.gridwidth = 2;
        buttonPane.add(new JLabel(" "), gbc); // filler
        gbc.fill = GridBagConstraints.NONE;
        gbc.weighty = 0.0;
        gbc.gridy = 10;
        gbc.anchor = GridBagConstraints.EAST;
        buttonPane.add(helpButton, gbc);

        chartPanel.setPreferredSize(new Dimension(300, 200));
        chartPanel.setBackground(Color.white);
        chartPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createBevelBorder(BevelBorder.LOWERED),
                BorderFactory.createEmptyBorder(2, 2, 2, 2)));
        chartPanel.addChartMouseListener(plotMarker);

        JPanel mainPane = new JPanel(new BorderLayout(4, 4));
        mainPane.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        mainPane.add(BorderLayout.CENTER, chartPanel);
        mainPane.add(BorderLayout.EAST, buttonPane);
        mainPane.setPreferredSize(new Dimension(320, 200));

        productManager = SnapApp.getDefault().getProductManager();
        productManager.addListener(new ProductManager.Listener() {
            @Override
            public void productAdded(ProductManager.Event event) {
                updateUIState();
            }

            @Override
            public void productRemoved(ProductManager.Event event) {
                final Product removedProduct = event.getProduct();
                if (currentProduct == removedProduct) {
                    chartPanel.getChart().getXYPlot().setDataset(null);
                    setCurrentView(null);
                    setCurrentProduct(null);
                }
                productToSpectraMap.remove(removedProduct);
                removedProduct.removeProductNodeListener(productNodeHandler);
                secondaryProducts.remove(removedProduct);
                PlacemarkGroup pinGroup = removedProduct.getPinGroup();
                for (int i = 0; i < pinGroup.getNodeCount(); i++) {
                    chartHandler.removePinInformation(pinGroup.get(i));
                }
                for (Band band : removedProduct.getBands()) {
                    chartHandler.removeBandInformation(band);
                }
                updateUIState();
            }
        });


        final ProductSceneView view = getSelectedProductSceneView();
        if (view != null) {
            productSceneViewSelected(view);
        }
        setDisplayName(Bundle.CTL_SpectrumTopComponent_Name());
        setLayout(new BorderLayout());
        add(mainPane, BorderLayout.CENTER);
        updateUIState();
    }

    Geometry getProductIntersection(Product product) {
        return productIntersection.get(product);
    }

    void clearProductIntersections() {
        productIntersection.clear();
        chartHandler.clearPositionCaches();
    }

    private void clearSecondaryProducts() {
        for (Product secondary : secondaryProducts) {
            if (secondary != currentProduct) {
                secondary.removeProductNodeListener(productNodeHandler);
            }
        }
        secondaryProducts.clear();
    }

    void selectSecondaryProduct() {
        clearProductIntersections();
        if (getCurrentProduct() == null) {
            clearSecondaryProducts();
            return;
        }
        if (!showSecondaryProductSpectra()) {
            recreateChart();
            return;
        }
        final Geometry primGeometry = FeatureUtils.createGeoBoundaryPolygon(currentProduct);
        final ArrayList<Product> compatibleProducts = new ArrayList<>();
        for (Product product : productManager.getProducts()) {
            if (currentProduct == product) {
                continue;
            }
            if (currentProduct.isCompatibleProduct(product, EPSILON_FOR_PRODUCT_COMPATIBILITY_TEST)) {
                compatibleProducts.add(product);
                continue;
            }
            final Geometry secGeometry = FeatureUtils.createGeoBoundaryPolygon(product);
            final Geometry intersection = secGeometry.intersection(primGeometry);

            if (intersection != null && intersection.getArea() > 0) {
                compatibleProducts.add(product);
                productIntersection.put(product, intersection);
            }
        }
        int numCompProducts = compatibleProducts.size();
        Product[] selectedProducts = new Product[0];
        if (numCompProducts == 0) {
            // nothing to do
        } else if (numCompProducts == 1) {
            selectedProducts = compatibleProducts.toArray(new Product[0]);
        } else {
            final ProductChooser chooser = new ProductChooser(SnapApp.getDefault().getMainFrame(),
                    "Choose Secondary Product",
                    this.getHelpCtx().getHelpID(),
                    compatibleProducts.toArray(new Product[0]),
                    secondaryProducts.toArray(new Product[0]));
            int showValue = chooser.show();
            if (ModalDialog.ID_OK == showValue) {
                selectedProducts = chooser.getSelectedProducts();
            }
        }

        showSecondaryProductSpectrumButton.setSelected(selectedProducts.length > 0);
        clearSecondaryProducts();
        secondaryProducts.addAll(Arrays.asList(selectedProducts));
        for (Product selectedProduct : selectedProducts) {
            if (selectedProduct != currentProduct) {
                selectedProduct.addProductNodeListener(productNodeHandler);
            }
        }
        setUpSpectra();
        recreateChart();
    }

    List<Product> getDisplayedProducts() {
        Product primary = getCurrentProduct();
        if (primary == null) {
            return List.of();
        }
        List<Product> displayed = new ArrayList<>();
        displayed.add(primary);
        if (showSecondaryProductSpectra()) {
            for (Product secondary : getSecondaryProducts()) {
                if (secondary != primary) {
                    displayed.add(secondary);
                }
            }
        }
        return displayed;
    }

    private void selectSpectralBands() {
        final List<DisplayableSpectrum> allSpectraList = new ArrayList<>();
        for (Product product : getDisplayedProducts()) {
            ProductSpectra spectra = productToSpectraMap.get(product);
            if (spectra != null) {
                allSpectraList.addAll(spectra.getSpectra());
            }
        }
        final DisplayableSpectrum[] allSpectra = allSpectraList.toArray(new DisplayableSpectrum[0]);
        final ModalSpectrumChooser modalSpectrumChooser = new ModalSpectrumChooser(SwingUtilities.getWindowAncestor(this), allSpectra);
        if (modalSpectrumChooser.show() == AbstractDialog.ID_OK) {
            final DisplayableSpectrum[] spectra = modalSpectrumChooser.getSpectra();
            for (int i = 0; i < spectra.length; i++) {
                ProductSpectra.applySettings(allSpectra[i], spectra[i]);
            }
        }
    }

    boolean isShowingCursorSpectrum() {
        return showSpectrumForCursorButton.isSelected();
    }

    boolean showSecondaryProductSpectra() {
        return showSecondaryProductSpectrumButton.isSelected();
    }

    boolean isShowingPinSpectra() {
        return showSpectraForSelectedPinsButton.isSelected() || showSpectraForAllPinsButton.isSelected();
    }

    void recreateChart() {
        chartHandler.updateData();
        chartHandler.updateChart();
        chartPanel.repaint();
        updateUIState();
    }

    Placemark[] getDisplayedPins() {
        if (showSpectraForSelectedPinsButton.isSelected() && currentView != null) {
            return currentView.getSelectedPins();
        } else if (showSpectraForAllPinsButton.isSelected() && currentProduct != null) {
            ProductNodeGroup<Placemark> pinGroup = currentProduct.getPinGroup();
            return pinGroup.toArray(new Placemark[pinGroup.getNodeCount()]);
        } else {
            return new Placemark[0];
        }
    }

    void setUpSpectra() {
        if (currentView == null) {
            return;
        }

        setUpSpectra(currentProduct);

        for (Product secondaryProduct : secondaryProducts) {
            if (secondaryProduct != currentProduct) {
                setUpSpectra(secondaryProduct);
            }
        }
    }

    void setUpSpectra(Product product) {
        if (product == null || (product != currentProduct && !secondaryProducts.contains(product))) {
            return;
        }
        ProductSpectra spectra = productToSpectraMap.computeIfAbsent(product, ProductSpectra::new);
        String rasterName = currentView == null ? null : currentView.getRaster().getName();
        spectra.update(bandGroupsManager.getGroupsMatchingProduct(product), rasterName, product == currentProduct);
    }

    DisplayableSpectrum[] getAllSpectra() {
        ProductSpectra spectra = productToSpectraMap.get(currentProduct);
        if (currentView == null || spectra == null) {
            return new DisplayableSpectrum[0];
        }
        return spectra.getSpectra().toArray(new DisplayableSpectrum[0]);
    }

    List<DisplayableSpectrum> getSelectedSpectra() {
        List<DisplayableSpectrum> selected = new ArrayList<>();
        if (currentView != null) {
            for (Product product : getDisplayedProducts()) {
                ProductSpectra spectra = productToSpectraMap.get(product);
                if (spectra != null) {
                    selected.addAll(spectra.getSelectedSpectra());
                }
            }
        }
        return selected;
    }

    void removeCursorSpectraFromDataset() {
        chartHandler.removeCursorSpectraFromDataset();
    }

    @Override
    protected void productSceneViewSelected(ProductSceneView view) {
        view.addPixelPositionListener(pixelPositionListener);
        setCurrentView(view);
    }

    @Override
    protected void productSceneViewDeselected(ProductSceneView view) {
        view.removePixelPositionListener(pixelPositionListener);
        setCurrentView(null);
    }

    @Override
    protected void componentOpened() {
        if (this.wasOpenedBefore) {
            setUpSpectra();
        } else {
            this.wasOpenedBefore = true;
        }
        final ProductSceneView selectedProductSceneView = getSelectedProductSceneView();
        if (selectedProductSceneView != null) {
            selectedProductSceneView.addPixelPositionListener(pixelPositionListener);
            setCurrentView(selectedProductSceneView);
        }
    }

    @Override
    protected void componentClosed() {
        if (currentView != null) {
            currentView.removePixelPositionListener(pixelPositionListener);
        }
    }

    boolean showsValidCursorSpectra() {
        return chartHandler.showsValidCursorSpectra();
    }

    Map<Placemark, Map<Band, Double>> getPinToEnergies() {
        return chartHandler.getPinToEnergies();
    }

    public void setPixelPosNotAvailable(boolean pixelPosNotAvailable) {
        this.pixelPosNotAvailable = pixelPosNotAvailable;
    }

    public boolean isPixelPosNotAvailable() {
        return pixelPosNotAvailable;
    }

    static final class SpectrumChartUpdaterAdapter implements ChartUpdater.ChartUpdaterContext {

        private final SpectrumTopComponent component;

        SpectrumChartUpdaterAdapter(SpectrumTopComponent component) {
            this.component = component;
        }

        @Override
        public boolean hasCurrentView() {
            return component.getCurrentView() != null;
        }

        @Override
        public boolean isShowingCursorSpectrum() {
            return component.isShowingCursorSpectrum();
        }

        @Override
        public boolean isDomainAxisAdjustmentIsFrozen() {
            return component.isDomainAxisAdjustmentIsFrozen();
        }

        @Override
        public boolean isRangeAxisAdjustmentIsFrozen() {
            return component.isRangeAxisAdjustmentIsFrozen();
        }

        @Override
        public void setCodeInducedAxisChange(boolean active) {
            component.setCodeInducedAxisChange(active);
        }

        @Override
        public Placemark[] getDisplayedPins() {
            return component.getDisplayedPins();
        }

        @Override
        public Color getPinColor(Placemark pin) {
            return PlacemarkUtils.getPlacemarkColor(pin, component.getCurrentView());
        }

        @Override
        public int getSelectedSpectrumCount() {
            return component.getSelectedSpectra().size();
        }

        @Override
        public Geometry getProductIntersection(Product product) {
            return component.getProductIntersection(product);
        }

        @Override
        public GeoCoding getGeoCoding() {
            return component.getCurrentView().getRaster().getGeoCoding();
        }

        @Override
        public AffineTransform getImageToModelTransform(int level) {
            return component.getCurrentView().getBaseImageLayer().getImageToModelTransform(level);
        }

        @Override
        public AffineTransform getRasterImageToModelTransform() {
            return component.getCurrentView().getRaster().getImageToModelTransform();
        }

        @Override
        public AffineTransform getModelToImageTransform(int level) {
            return component.getCurrentView().getRaster().getMultiLevelModel().getModelToImageTransform(level);
        }

        @Override
        public int getViewportLevel(MultiLevelModel model) {
            return ImageLayer.getLevel(model, component.getCurrentView().getViewport());
        }
    }
}
