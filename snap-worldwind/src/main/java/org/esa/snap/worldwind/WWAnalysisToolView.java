/*
 * Copyright (C) 2015 by Array Systems Computing Inc. http://www.array.ca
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
package org.esa.snap.worldwind;

import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import gov.nasa.worldwind.event.SelectEvent;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.layers.LayerList;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Placemark;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.util.GeoUtils;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.ui.product.ProductSceneView;
import org.esa.snap.worldwind.layers.DefaultProductLayer;
import org.esa.snap.worldwind.layers.ImageViewSyncLayer;
import org.esa.snap.worldwind.layers.ProductImageLayer;
import org.esa.snap.worldwind.layers.ViewExtentLayer;
import org.esa.snap.worldwind.layers.WWLayer;
import org.esa.snap.worldwind.layers.WWLayerDescriptor;
import org.esa.snap.worldwind.layers.WWLayerRegistry;
import org.esa.snap.worldwind.model.GeoBounds;
import org.esa.snap.worldwind.model.ImageViewGeoUtils;
import org.esa.snap.worldwind.model.TerrainGeometry;
import org.openide.awt.ActionID;
import org.openide.explorer.ExplorerManager;
import org.openide.nodes.Node;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionReferences;
import org.openide.util.HelpCtx;
import org.openide.util.NbBundle;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.beans.PropertyVetoException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

@TopComponent.Description(
        preferredID = WWAnalysisToolView.PREFERRED_ID,
        iconBase = "org/esa/snap/worldwind/icons/worldwind.png",
        persistenceType = TopComponent.PERSISTENCE_NEVER
)
@TopComponent.Registration(
        mode = "editor",
        openAtStartup = false,
        position = 60
)
@ActionID(category = "Window", id = WWAnalysisToolView.OPEN_ACTION_ID)
@ActionReferences({
        @ActionReference(path = "Menu/View/Tool Windows", position = 70),
        @ActionReference(path = "Toolbars/Tool Windows")
})
@TopComponent.OpenActionRegistration(
        displayName = "#CTL_WorldWindAnalysisTopComponentName",
        preferredID = WWAnalysisToolView.PREFERRED_ID
)
@NbBundle.Messages({
        "CTL_WorldWindAnalysisTopComponentName=WorldWind Analysis View",
        "CTL_WorldWindAnalysisTopComponentDescription=WorldWind Analysis World Map",
})

/**
 * The window displaying the full WorldWind 3D for analysis.
 *
 */
public class WWAnalysisToolView extends WWBaseToolView implements WWView {

    // the window system's id of the view and the id of its open action, as registered; ShowInWorldWindAction
    // finds the view by them (pinned by a test against the generated layer)
    static final String PREFERRED_ID = "WWAnalysisToolView";
    static final String OPEN_ACTION_ID = "org.esa.snap.worldwind.WWAnalysisToolView";
    // the WorldWind help page (docs/map.jhm), as the WorldWind options page uses
    static final String HELP_ID = "WorldWind";

    private final GlobeCursorSync globeCursorSync = new GlobeCursorSync();
    private DefaultProductLayer productLayer;
    private ProductImageLayer imageLayer;
    private BiConsumer<Product, Boolean> visibilityListener;
    private AnalysisToolBar toolBar;
    // under the toolbar: products shown in radar geometry
    private TerrainNotice terrainNotice;
    private PixelValueStatus pixelValueStatus;
    // the image view selected in SNAP, for "Fly to selection"
    private ProductSceneView selectedView;

    private static final boolean includeStatusBar = true;

    public WWAnalysisToolView() {
        setDisplayName("WorldWind Analysis");
        setLayout(new BorderLayout(4, 4));
        setBorder(new EmptyBorder(4, 4, 4, 4));
        add(createControl(), BorderLayout.CENTER);
    }

    public JComponent createControl() {

        final Window windowPane = SwingUtilities.getWindowAncestor(this);
        if (windowPane != null)
            windowPane.setSize(800, 400);
        final JPanel mainPane = new JPanel(new BorderLayout(4, 4));
        mainPane.setSize(new Dimension(300, 300));

        // world wind canvas, created on the EDT once this component exists
        SwingUtilities.invokeLater(() -> initialize(mainPane));

        return mainPane;
    }

    private void initialize(final JPanel mainPane) {

        try {
            // share resources from existing WorldWind Canvas
            final WorldWindowGLCanvas shareWith = findWorldWindView();

            createWWPanel(shareWith, includeStatusBar, false, false);
            TextureBudget.apply(getWwd());
            // detail terrain follows this view only (the World View must not replace it), and only while it is open:
            // connectToSnap below starts it, not here, as the view may have been closed before this ran

            final LayerList layerList = getWwd().getModel().getLayers();
            AppPanel.enableLayer(layerList, "Bing Imagery");

            DefaultProductLayer productLayer = null;
            ProductImageLayer imageLayer = null;
            final WWLayerDescriptor[] wwLayerDescriptors = WWLayerRegistry.getInstance().getWWLayerDescriptors();
            for (WWLayerDescriptor layerDescriptor : wwLayerDescriptors) {
                if (layerDescriptor.showIn3DToolView()) {
                    final WWLayer wwLayer = layerDescriptor.createWWLayer();
                    LayerConfiguration.insertBelowOverlays(layerList, wwLayer);

                    wwLayer.setOpacity(0.8);
                    // CHANGED: otherwise the objects in the product layer won't react to the select listener
                    // wwLayer.setPickEnabled(false);

                    if (wwLayer instanceof DefaultProductLayer) {
                        productLayer = (DefaultProductLayer) wwLayer;
                        productLayer.setEnableSurfaceImages(true);
                    } else if (wwLayer instanceof ProductImageLayer) {
                        imageLayer = (ProductImageLayer) wwLayer;
                    }
                }
            }

            AppPanel.addReferenceLayers(layerList);

            if (productLayer != null && imageLayer != null) {
                // full-resolution images replace the quicklooks, follow the product list and the opacity slider
                imageLayer.linkTo(productLayer);
            }

            this.productLayer = productLayer;
            this.imageLayer = imageLayer;
            if (productLayer != null) {
                // outlines are installed asynchronously; products hidden before that are hidden once they are
                followHiddenProducts(ProductVisibility.getInstance(), productLayer, imageLayer);
            }

            // Put the pieces together.
            toolBar = new AnalysisToolBar(getWwd(), productLayer, imageLayer, globeCursorSync, getWWLayers());
            toolBar.setFlyToAction(this::flyToSelection);
            toolBar.setTourTarget(() -> tourBoundary(selectedView, getSelectedProduct(), openProducts(null)));
            if (imageLayer != null) {
                pixelValueStatus = new PixelValueStatus(imageLayer::getShownRasters);
                wwjPanel.addStatusComponent(pixelValueStatus);
            }
            terrainNotice = new TerrainNotice(ProductVisibility.getInstance(), toolBar.getExaggerationControl());
            final JPanel north = new JPanel(new BorderLayout());
            north.add(toolBar, BorderLayout.NORTH);
            north.add(terrainNotice, BorderLayout.CENTER);
            mainPane.add(north, BorderLayout.NORTH);
            mainPane.add(wwjPanel, BorderLayout.CENTER);
            mainPane.revalidate();

            wwjPanel.getWwd().addSelectListener(event -> {
                final List<WWLayer> wwLayers = getWWLayers();
                for (WWLayer wwLayer : wwLayers) {
                    wwLayer.updateInfoAnnotation(event);
                }
                if (event.getEventAction().equals(SelectEvent.LEFT_CLICK)) {
                    onLeftClick(event.getTopObject(), toolBar != null && toolBar.isMeasureClick(),
                                this::selectPlacemarkInView, this::selectProduct);
                }
            });
            installImageViewSync(wwjPanel.getWwd());

            // update world map window with the information of the currently activated product scene view.
            connectToSnap();

        } catch (Throwable e) {
            if (terrainNotice != null) {
                terrainNotice.disconnect();
            }
            terrainNotice = null;
            toolBar = null;
            pixelValueStatus = null;
            productLayer = null;
            imageLayer = null;
            showInitError(mainPane, "WorldWind Analysis View", e);
        }
    }

    /**
     * Globe to image view synchronisation: the globe cursor in the image views, and a context menu to place pins
     * and centre the image view.
     */
    private void installImageViewSync(final WorldWindowGLCanvas wwd) {
        wwd.addPositionListener(event -> {
            final Position position = event.getPosition();
            final GeoPos geoPos = position != null ?
                    new GeoPos(position.getLatitude().degrees, position.getLongitude().degrees) : null;
            globeCursorSync.setGlobePosition(geoPos);
            if (pixelValueStatus != null) {
                pixelValueStatus.showValuesAt(geoPos);
            }
        });
        wwd.addMouseListener(new GlobeMouseHandler(() -> toolBar, () -> {
            globeCursorSync.clear();
            if (pixelValueStatus != null) {
                pixelValueStatus.clear();
            }
        }, e -> {
            final Position position = wwd.getCurrentPosition();
            if (e.isPopupTrigger() && position != null) {
                createPopupMenu(new GeoPos(position.getLatitude().degrees, position.getLongitude().degrees))
                        .show(e.getComponent(), e.getX(), e.getY());
            }
        }));
    }

    /**
     * The globe's mouse listener: tells the toolbar of each press, before the measure tool can disarm itself on the
     * release of a finishing click ({@link AnalysisToolBar#pressed}), offers the context menu on press and release
     * (the popup trigger differs between platforms) and clears the cursor and the values when the mouse leaves.
     */
    static final class GlobeMouseHandler extends MouseAdapter {

        private final Supplier<AnalysisToolBar> toolBar;
        private final Runnable onExit;
        private final Consumer<MouseEvent> popup;

        /**
         * @param toolBar the toolbar, null while the view is being built
         * @param popup   shows the context menu if the event is the popup trigger
         */
        GlobeMouseHandler(final Supplier<AnalysisToolBar> toolBar, final Runnable onExit,
                          final Consumer<MouseEvent> popup) {
            this.toolBar = toolBar;
            this.onExit = onExit;
            this.popup = popup;
        }

        @Override
        public void mouseExited(final MouseEvent e) {
            onExit.run();
        }

        @Override
        public void mousePressed(final MouseEvent e) {
            final AnalysisToolBar bar = toolBar.get();
            if (bar != null) {
                bar.pressed();
            }
            popup.accept(e);
        }

        @Override
        public void mouseReleased(final MouseEvent e) {
            popup.accept(e);
        }
    }

    private JPopupMenu createPopupMenu(final GeoPos geoPos) {
        final JPopupMenu menu = new JPopupMenu();
        final Product product = getSelectedProduct();
        final JMenuItem placePin = new JMenuItem("Place Pin Here");
        placePin.setEnabled(ImageViewSyncLayer.canPlacePin(product, geoPos));
        placePin.addActionListener(e -> ImageViewSyncLayer.placePin(product, geoPos));
        menu.add(placePin);

        final ProductSceneView view = SnapApp.getDefault().getSelectedProductSceneView();
        final JMenuItem centreView = new JMenuItem("Centre Image View Here");
        centreView.setEnabled(view != null && view.getRaster() != null &&
                                      ImageViewGeoUtils.toRasterPixel(view.getRaster(), geoPos) != null);
        centreView.addActionListener(e -> ImageViewSyncLayer.centreView(view, geoPos));
        menu.add(centreView);
        return menu;
    }

    /**
     * A left click on the globe selects the clicked pin in an image view and the clicked product, unless the
     * measure tool is armed: then the click is a measure point, on a pin or an outline as anywhere else.
     */
    static void onLeftClick(final Object picked, final boolean measuring, final Consumer<Placemark> placemarkSelector,
                            final Consumer<Product> productSelector) {
        if (measuring) {
            return;
        }
        final Placemark placemark = ImageViewSyncLayer.getPlacemark(picked);
        if (placemark != null) {
            placemarkSelector.accept(placemark);
        }
        final Product product = DefaultProductLayer.productOf(picked);
        if (product != null) {
            productSelector.accept(product);
        }
    }

    private void selectPlacemarkInView(final Placemark placemark) {
        if (placemark == null || placemark.getProduct() == null) {
            return;
        }
        final ProductSceneView selected = SnapApp.getDefault().getSelectedProductSceneView();
        if (ImageViewSyncLayer.selectInView(placemark, selected)) {
            return;
        }
        for (ProductSceneView view : GlobeCursorSync.findOpenViews()) {
            if (ImageViewSyncLayer.selectInView(placemark, view)) {
                return;
            }
        }
    }

    @Override
    protected void setSelectedProduct(final Product product, final boolean centre) {
        super.setSelectedProduct(product, centre);
        updateFlyTo();
    }

    @Override
    public void setSelectedSceneView(final ProductSceneView view) {
        super.setSelectedSceneView(view);
        selectedView = view;
        updateFlyTo();
    }

    private void updateFlyTo() {
        if (toolBar != null) {
            toolBar.setFlyToEnabled(canFlyTo(selectedView, getSelectedProduct()));
            updateTour(null);
        }
    }

    /**
     * @param closing a product being closed, no longer toured; may be null
     */
    private void updateTour(final Product closing) {
        if (toolBar != null) {
            toolBar.setTourAvailable(tourBoundary(selectedView, getSelectedProduct(), openProducts(closing)) != null);
        }
    }

    private static Product[] openProducts(final Product closing) {
        final SnapApp app = SnapApp.getDefault();
        if (app == null) {
            return new Product[0];
        }
        final List<Product> products = new ArrayList<>();
        for (Product product : app.getProductManager().getProducts()) {
            if (product != closing) {
                products.add(product);
            }
        }
        return products.toArray(new Product[0]);
    }

    /**
     * The boundary the tour goes to: that of the selected image view's product, or else of the selected product, or
     * else of the first open product that has one. SNAP's selected product is null while this view is the active
     * window (e.g. right after a click on its toolbar), so the tour does not depend on it.
     *
     * @return the boundary (see {@link #boundaryOf}), or null if no product has one
     */
    static GeoPos[] tourBoundary(final ProductSceneView view, final Product selected, final Product[] open) {
        final List<Product> candidates = new ArrayList<>();
        if (view != null && view.getRaster() != null) {
            candidates.add(view.getRaster().getProduct());
        }
        candidates.add(selected);
        if (open != null) {
            candidates.addAll(Arrays.asList(open));
        }
        for (Product product : candidates) {
            if (product == null) {
                continue;
            }
            final GeoPos[] boundary = boundaryOf(product);
            if (boundary != null) {
                return boundary;
            }
        }
        return null;
    }

    /**
     * Flies to the area the selected image view shows, or else to the selected product.
     */
    private void flyToSelection() {
        // the boundary, not its bounds: those span all longitudes for a product across the antimeridian
        FlyTo.flyTo(getWwd(), selectionBoundary(selectedView, getSelectedProduct()));
    }

    /**
     * The boundary Fly to goes to: the extent of the image view, or else (no view, or no position on its edges) the
     * product's {@link #boundaryOf boundary}. Edge points without a position are null placeholders in both, so that
     * Fly to sees the gaps.
     */
    static GeoPos[] selectionBoundary(final ProductSceneView view, final Product product) {
        if (view != null) {
            try {
                final GeoPos[] extent = ViewExtentLayer.extentOf(view, ViewExtentLayer.POINTS_PER_EDGE, true)
                        .toArray(new GeoPos[0]);
                if (hasValid(extent)) {
                    return extent;
                }
            } catch (RuntimeException e) {
                // the view was closed before it was deselected
                SystemUtils.LOG.log(Level.FINE, "WorldWind: no extent of the selected image view", e);
            }
        }
        return boundaryOf(product);
    }

    private static boolean hasValid(final GeoPos[] boundary) {
        for (GeoPos pos : boundary) {
            if (pos != null && pos.isValid()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Fly to is offered for a selected image view of a geo-coded raster, or for a selected product that has a
     * {@link #boundaryOf boundary} to fly to: the button is never on without effect. A view without geo-coding has no
     * extent on the globe; a product none of whose edge pixels has a position (a full-disk geostationary scene,
     * whose edges are space) has no boundary.
     */
    static boolean canFlyTo(final ProductSceneView view, final Product product) {
        final boolean viewGeoCoded = view != null && view.getRaster() != null && view.getRaster().getGeoCoding() != null;
        return viewGeoCoded || boundaryOf(product) != null;
    }

    /**
     * The boundary of the band Fly to goes by ({@link TerrainGeometry#positionedBand}: the band the product is placed
     * by, or else one whose geo-coding maps pixels to positions only, which is all a boundary needs), or null; a
     * geo-coding that fails gives none rather than an exception out of the Fly to button. Made from the band's edge pixels
     * (centres, in order round the raster, as {@link GeoBounds#boundary}), with a null where an edge pixel has no
     * position: {@code GeoBounds.boundary} switches to an inset boundary of valid positions only, in which Fly to
     * could not see where the edge has a gap.
     *
     * @return the positions, or null if none is valid
     */
    static GeoPos[] boundaryOf(final Product product) {
        final Band band = TerrainGeometry.positionedBand(product);
        if (band == null) {
            return null;
        }
        try {
            final int step = Math.max(1, (band.getRasterWidth() + band.getRasterHeight()) / 100);
            final PixelPos[] pixels = GeoUtils.createPixelBoundaryFromRect(
                    new Rectangle(0, 0, band.getRasterWidth(), band.getRasterHeight()), step, true);
            final GeoCoding geoCoding = band.getGeoCoding();
            final GeoPos[] boundary = new GeoPos[pixels.length];
            for (int i = 0; i < pixels.length; i++) {
                boundary[i] = ImageViewGeoUtils.toGeoPos(geoCoding, pixels[i]);
            }
            return hasValid(boundary) ? boundary : null;
        } catch (RuntimeException e) {
            SystemUtils.LOG.log(Level.FINE, "WorldWind: no boundary of " + product.getName(), e);
            return null;
        }
    }

    @Override
    protected void componentClosed() {
        globeCursorSync.clear();
        selectedView = null;
        if (toolBar != null) {
            toolBar.dispose();
        }
        super.componentClosed();
    }

    /**
     * Shows or hides a product in the given layers: through the product layer, which also hides its full-resolution
     * image, and in the image layer directly. The image layer is told as well because the product layer can only
     * pass it on once the outline is installed: a hidden product's image would otherwise flash up before its
     * outline arrives. Products only drawn as an image (such as Sentinel-1 OCN products, which have an outline
     * layer of their own) are not in the product layer at all.
     */
    static void applyVisibility(final DefaultProductLayer productLayer, final ProductImageLayer imageLayer,
                                final Product product, final boolean visible) {
        if (productLayer != null && productLayer.hasProduct(product)) {
            productLayer.setVisible(product, visible);
        }
        if (imageLayer != null) {
            imageLayer.setProductVisible(product, visible);
        }
    }

    private void applyHiddenProducts() {
        applyHiddenProducts(ProductVisibility.getInstance(), productLayer, imageLayer);
    }

    /**
     * Outlines are installed asynchronously: a product hidden before its outline arrived is hidden once it has.
     */
    static void followHiddenProducts(final ProductVisibility visibility, final DefaultProductLayer productLayer,
                                     final ProductImageLayer imageLayer) {
        productLayer.setChangeListener(() -> applyHiddenProducts(visibility, productLayer, imageLayer));
    }

    /**
     * Hides the hidden products among those of the layers, e.g. after products were added.
     */
    static void applyHiddenProducts(final ProductVisibility visibility, final DefaultProductLayer productLayer,
                                    final ProductImageLayer imageLayer) {
        final List<Product> products = new ArrayList<>();
        if (productLayer != null) {
            products.addAll(productLayer.getProducts());
        }
        if (imageLayer != null) {
            products.addAll(imageLayer.getProducts());
        }
        for (Product product : products) {
            if (!visibility.isVisible(product)) {
                applyVisibility(productLayer, imageLayer, product, false);
            }
        }
    }

    /**
     * Selects the product of a clicked outline in this view, without moving the camera, and in the Product Explorer.
     * The view is selected directly: after a click on the globe this view is the active window, so the explorer's
     * node selection does not become SNAP's selected product and would not reach the view.
     */
    void selectProduct(final Product product) {
        if (product == null) {
            return;
        }
        // the camera stays where the user put it to click
        setSelectedProduct(product, false);
        selectInProductExplorer(product);
    }

    private static void selectInProductExplorer(final Product product) {
        final TopComponent explorer = WindowManager.getDefault().findTopComponent("ProductExplorerTopComponent");
        if (!(explorer instanceof ExplorerManager.Provider)) {
            return;
        }
        final ExplorerManager manager = ((ExplorerManager.Provider) explorer).getExplorerManager();
        for (Node node : manager.getRootContext().getChildren().getNodes()) {
            if (node.getLookup().lookup(Product.class) == product) {
                try {
                    manager.setSelectedNodes(new Node[]{node});
                } catch (PropertyVetoException e) {
                    SystemUtils.LOG.log(Level.FINE, "WorldWind: product not selected in the Product Explorer", e);
                }
                return;
            }
        }
    }

    @Override
    protected void connectToSnap() {
        super.connectToSnap();
        if (getWwd() != null && isOpened() && visibilityListener == null) {
            visibilityListener = (product, visible) -> {
                applyVisibility(productLayer, imageLayer, product, visible);
                final WorldWindowGLCanvas wwd = getWwd();
                if (wwd != null) {
                    wwd.redraw();
                }
            };
            ProductVisibility.getInstance().addListener(visibilityListener);
            // detail terrain follows this view while it is open, also after it was closed and reopened
            LocalDemTerrain.watchForDetail(getWwd());
            applyHiddenProducts();
            if (terrainNotice != null) {
                terrainNotice.connect();
            }
        }
    }

    @Override
    protected void disconnectFromSnap() {
        if (visibilityListener != null) {
            ProductVisibility.getInstance().removeListener(visibilityListener);
            visibilityListener = null;
        }
        if (terrainNotice != null) {
            terrainNotice.disconnect();
        }
        // a closed view needs no detail terrain: its native-resolution heights are released
        LocalDemTerrain.unwatch(getWwd());
        // removes every product, also from the terrain notice
        super.disconnectFromSnap();
    }

    @Override
    public void setProducts(final Product[] products) {
        super.setProducts(products);
        updateTour(null);
        applyHiddenProducts();
        if (terrainNotice != null && getWwd() != null) {
            for (Product product : products) {
                terrainNotice.addProduct(product);
            }
        }
    }

    @Override
    public void removeProduct(final Product product) {
        super.removeProduct(product);
        updateTour(product);
        if (terrainNotice != null) {
            terrainNotice.removeProduct(product);
        }
    }

    /**
     * F1 in the view opens the WorldWind help page.
     */
    @Override
    public HelpCtx getHelpCtx() {
        return new HelpCtx(HELP_ID);
    }
}
