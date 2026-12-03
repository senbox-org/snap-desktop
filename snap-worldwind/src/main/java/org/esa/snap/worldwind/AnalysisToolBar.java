/*
 * Copyright (C) 2026 by SkyWatch Space Applications Inc. http://www.skywatch.com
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

import com.jogamp.opengl.GLAutoDrawable;
import com.jogamp.opengl.util.awt.AWTGLReadBufferUtil;
import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import gov.nasa.worldwind.event.RenderingEvent;
import gov.nasa.worldwind.event.RenderingListener;
import gov.nasa.worldwind.layers.Layer;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.rcp.util.Dialogs;
import org.esa.snap.ui.SnapFileChooser;
import org.esa.snap.ui.UIUtils;
import org.esa.snap.ui.tool.ToolButtonFactory;
import org.esa.snap.worldwind.layers.DefaultProductLayer;
import org.esa.snap.worldwind.layers.ProductImageLayer;
import org.esa.snap.worldwind.layers.TileStatsLayer;
import org.esa.snap.worldwind.layers.WWLayer;
import org.esa.snap.worldwind.preferences.WorldWindPreferences;

import javax.imageio.ImageIO;
import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JToolBar;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Component;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.HierarchyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;

/**
 * The toolbar of the WorldWind Analysis View. It replaces the side panel of earlier versions, so that the globe
 * gets the full width of the view: the layer list, the data import and the layer controls open as popups below their
 * buttons, and the measure tool in a small window that stays open while the globe is clicked.
 * <p>
 * Popups are created on first use, so the canvas may be null in tests that only look at the buttons.
 */
class AnalysisToolBar extends JToolBar {

    static final String LAYERS = "layers";
    static final String SYNC_CURSOR = "syncCursor";
    static final String MEASURE = "measure";
    static final String ADD_DATA = "addData";
    static final String EXAGGERATION = "verticalExaggeration";
    static final String FLY_TO = "flyTo";
    static final String TOUR = "tour";
    static final String SCREENSHOT = "screenshot";
    static final String LAYER_CONTROL_PREFIX = "layerControl:";
    static final String DEBUG_OVERLAY = "debugOverlay";

    /**
     * The measure tool as the toolbar sees it.
     */
    interface Measuring {

        JComponent getComponent();

        /**
         * @return true while the tool takes the globe clicks
         */
        boolean isArmed();

        /**
         * Stops measuring when the window is hidden, keeping what has been measured; the terrain profile goes with
         * the window.
         */
        void disarm();
    }

    /**
     * Notes whether the measure tool takes the click that a mouse press on the globe starts. WorldWind's measure
     * tool disarms itself on the release (or click) that finishes a line or circle, before the click reaches the
     * select listeners: decided at the release, that click would select the pin or product under it. Plain logic,
     * so that it is tested without a window.
     */
    static final class MeasureLatch {
        private final BooleanSupplier armed;
        // whether the measure tool was armed when the mouse was last pressed on the globe
        private boolean armedAtPress;

        MeasureLatch(final BooleanSupplier armed) {
            this.armed = armed;
        }

        void pressed() {
            armedAtPress = armed.getAsBoolean();
        }

        /**
         * @return true if the current click belongs to the measure tool: it was armed when the click was pressed,
         * or is armed now
         */
        boolean isMeasureClick() {
            return armedAtPress || armed.getAsBoolean();
        }
    }

    private final WorldWindowGLCanvas wwd;
    private final ExternalDataPanel externalData;
    private final PopupButton.WindowToggle measureToggle;
    private Measuring measurePanel;
    private TileStatsLayer tileStatsLayer;
    private final AbstractButton flyTo;
    private final ExaggerationControl exaggeration;
    private Runnable flyToAction;
    private final AbstractButton tourButton;
    private final ProductTour tour;
    private final Icon tourIcon = icon("/org/esa/snap/worldwind/icons/MovieCamera24.png");
    private final Icon homeIcon = icon("/org/esa/snap/worldwind/icons/earth24.png");
    // the tool button's highlighted icon under the mouse, swapped with the icon: else the hover shows the other one
    private final Icon tourRolloverIcon = rollover(tourIcon);
    private final Icon homeRolloverIcon = rollover(homeIcon);
    private Supplier<GeoPos[]> tourTarget;
    // whether there is a product with a boundary to tour
    private boolean tourAvailable;
    // waits for the next frame to save it as a screenshot (EDT; WorldWind calls it on the EDT as well)
    private RenderingListener pendingScreenshot;
    private final MeasureLatch measureLatch = new MeasureLatch(this::isMeasuring);

    AnalysisToolBar(final WorldWindowGLCanvas wwd, final DefaultProductLayer productLayer,
                    final ProductImageLayer imageLayer, final GlobeCursorSync sync, final List<WWLayer> layers) {
        this(wwd, productLayer, imageLayer, sync, layers, WorldWindPreferences.isDebugOverlayEnabled());
    }

    AnalysisToolBar(final WorldWindowGLCanvas wwd, final DefaultProductLayer productLayer,
                    final ProductImageLayer imageLayer, final GlobeCursorSync sync, final List<WWLayer> layers,
                    final boolean debugOverlay) {
        this(wwd, productLayer, imageLayer, sync, layers, debugOverlay, () -> new MeasurePanel(wwd));
    }

    /**
     * @param measureFactory creates the measure tool's panel on first use (replaced in tests: the panel needs a canvas)
     */
    AnalysisToolBar(final WorldWindowGLCanvas wwd, final DefaultProductLayer productLayer,
                    final ProductImageLayer imageLayer, final GlobeCursorSync sync, final List<WWLayer> layers,
                    final boolean debugOverlay, final Supplier<? extends Measuring> measureFactory) {
        this.wwd = wwd;
        this.externalData = new ExternalDataPanel(wwd);
        setFloatable(false);
        setRollover(true);

        add(PopupButton.create(LAYERS, icon("icons/Layers24.png"), "Layers",
                               "Layers: base maps, overlays, products and external data",
                               () -> new LayersPopup(wwd, productLayer, imageLayer, ProductVisibility.getInstance(),
                                                     externalData)));

        final AbstractButton syncCursor = PopupButton.createButton(icon("icons/SyncCursor24.png"), "Sync cursor", true);
        syncCursor.setName(SYNC_CURSOR);
        syncCursor.setToolTipText("Synchronise the cursor with the image views");
        syncCursor.setSelected(sync.isEnabled());
        syncCursor.addActionListener(e -> sync.setEnabled(syncCursor.isSelected()));
        add(syncCursor);

        measureToggle = new PopupButton.WindowToggle(MEASURE, icon("icons/MeasureTool24.gif"), "Measure",
                                                     "Measure distances and areas, and show the terrain profile",
                                                     "Measure", () -> {
            measurePanel = measureFactory.get();
            return measurePanel.getComponent();
        });
        // however the window is hidden, globe clicks select again
        measureToggle.setOnHide(this::disarmMeasure);
        add(measureToggle.getButton());
        // owned windows would stay over other documents when the view is hidden
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) {
                hideMeasure();
                externalData.hideWmsDialog();
            }
        });

        add(PopupButton.create(ADD_DATA, icon("icons/Plus24.gif"), "Add data",
                               "Add KML/KMZ, shapefile or GeoJSON files, or WMS layers", () -> {
                    final JPopupMenu menu = new JPopupMenu();
                    menu.add(new JMenuItem(externalData.getAddFileAction()));
                    menu.add(new JMenuItem(externalData.getAddWmsAction()));
                    return menu;
                }));

        exaggeration = new ExaggerationControl(wwd != null ? wwd.getSceneController() : null,
                                               wwd != null ? wwd::redraw : null);
        add(PopupButton.create(EXAGGERATION, icon("/org/esa/snap/worldwind/icons/TerrainExaggeration24.png"),
                               "Vertical exaggeration",
                               "Vertical exaggeration of the terrain; 0 flattens it", exaggeration::createPanel));

        tour = new ProductTour(wwd);
        flyTo = PopupButton.createButton(icon("icons/ZoomTo24.gif"), "Fly to selection", false);
        flyTo.setName(FLY_TO);
        flyTo.setToolTipText("Fly to selection: the area of the selected image view, or else the selected product");
        // enabled by the view while an image view or a product is selected
        flyTo.setEnabled(false);
        flyTo.addActionListener(e -> {
            // Fly to takes the camera: a tour in progress ends where it is
            tour.cancel();
            if (flyToAction != null) {
                flyToAction.run();
            }
        });
        add(flyTo);

        tourButton = PopupButton.createButton(tourIcon, "Tour", false);
        tourButton.setName(TOUR);
        tourButton.addActionListener(e -> {
            if (tour.isActive()) {
                tour.returnHome();
            } else if (tourTarget != null) {
                tour.start(tourTarget.get());
            }
        });
        tour.addChangeListener(this::updateTourButton);
        updateTourButton();
        add(tourButton);

        final AbstractButton screenshot = PopupButton.createButton(icon("icons/Export24.gif"), "Screenshot", false);
        screenshot.setName(SCREENSHOT);
        screenshot.setToolTipText("Save the globe as a PNG image");
        screenshot.addActionListener(e -> saveScreenshot());
        add(screenshot);

        for (WWLayer layer : layers) {
            if (layer instanceof DefaultProductLayer) {
                // its opacity slider is in the layers popup
                continue;
            }
            final JPanel panel = layer.getControlPanel(wwd);
            if (panel != null) {
                add(createLayerControlButton(layer, panel));
            }
        }

        if (debugOverlay) {
            final AbstractButton debug = PopupButton.createButton(icon("icons/TileCacheDiagnosis24.png"),
                                                                  "Debug overlay", true);
            debug.setName(DEBUG_OVERLAY);
            debug.setToolTipText("Show the tile pipeline statistics on the globe");
            debug.setSelected(true);
            setTileStatsShown(true);
            debug.addActionListener(e -> setTileStatsShown(debug.isSelected()));
            add(debug);
        }
    }

    private static Icon rollover(final Icon icon) {
        return icon instanceof ImageIcon ? ToolButtonFactory.createRolloverIcon((ImageIcon) icon) : icon;
    }

    private static Icon icon(final String path) {
        // an absolute path is this module's own resource; a relative one is in snap-ui's image folder
        return path.startsWith("/") ? UIUtils.loadImageIcon(path, AnalysisToolBar.class) : UIUtils.loadImageIcon(path);
    }

    /**
     * A button for the controls of a layer, shown only while the layer shows them: some layers hide their controls
     * while they have nothing to control (the Sentinel-1 OCN layer until an OCN product is open), and their button
     * must not be on the toolbar then.
     */
    private static AbstractButton createLayerControlButton(final Layer layer, final JPanel panel) {
        final AbstractButton button = PopupButton.create(LAYER_CONTROL_PREFIX + layer.getName(), null,
                                                         layer.getName(), layer.getName() + " settings",
                                                         () -> panel);
        button.setVisible(panel.isVisible());
        panel.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentShown(final ComponentEvent e) {
                button.setVisible(true);
            }

            @Override
            public void componentHidden(final ComponentEvent e) {
                button.setVisible(false);
            }
        });
        return button;
    }

    private void setTileStatsShown(final boolean shown) {
        if (wwd == null) {
            return;
        }
        if (shown) {
            if (tileStatsLayer == null) {
                tileStatsLayer = new TileStatsLayer();
                LayerConfiguration.markOverlay(tileStatsLayer);
            }
            tileStatsLayer.setEnabled(true);
            if (!wwd.getModel().getLayers().contains(tileStatsLayer)) {
                wwd.getModel().getLayers().add(tileStatsLayer);
            }
        } else if (tileStatsLayer != null) {
            wwd.getModel().getLayers().remove(tileStatsLayer);
        }
        wwd.redraw();
    }

    /**
     * Closes the measure window and stops measuring, so that globe clicks select again; called when the view is
     * hidden.
     */
    void hideMeasure() {
        measureToggle.setShown(false);
    }

    private void disarmMeasure() {
        if (measurePanel != null) {
            measurePanel.disarm();
        }
    }

    /**
     * @return true while the measure tool takes the globe clicks
     */
    boolean isMeasuring() {
        return measurePanel != null && measurePanel.isArmed();
    }

    /**
     * A mouse press on the globe: see {@link MeasureLatch}.
     */
    void pressed() {
        measureLatch.pressed();
    }

    /**
     * @return true if the current click belongs to the measure tool (see {@link MeasureLatch#isMeasureClick})
     */
    boolean isMeasureClick() {
        return measureLatch.isMeasureClick();
    }

    ExternalDataPanel getExternalData() {
        return externalData;
    }

    /**
     * Closes the measure and WMS windows and stops measuring; called when the view closes.
     */
    void dispose() {
        tour.dispose();
        measureToggle.dispose();
        externalData.disposeWmsDialog();
        dropPendingScreenshot();
    }

    /**
     * @param action flies to the selected image view's extent, or to the selected product
     */
    void setFlyToAction(final Runnable action) {
        this.flyToAction = action;
    }

    /**
     * @param enabled whether an image view or a product is selected
     */
    void setFlyToEnabled(final boolean enabled) {
        flyTo.setEnabled(enabled);
    }

    /**
     * @param target the boundary toured by the tour button (see {@code WWAnalysisToolView.tourBoundary})
     */
    void setTourTarget(final Supplier<GeoPos[]> target) {
        this.tourTarget = target;
    }

    /**
     * @param available whether there is a product with a boundary to tour
     */
    void setTourAvailable(final boolean available) {
        tourAvailable = available;
        updateTourButton();
    }

    ProductTour getTour() {
        return tour;
    }

    /**
     * The movie camera starts a tour; during one, the globe flies back. A tour can always be ended, also after its
     * product was deselected.
     */
    private void updateTourButton() {
        if (tourButton != null) {
            showTourState(tour.isActive());
        }
    }

    /**
     * @param active whether a tour is on: the button shows the globe, also under the mouse, until pressed
     */
    void showTourState(final boolean active) {
        if (active) {
            tourButton.setIcon(homeIcon);
            tourButton.setRolloverIcon(homeRolloverIcon);
            tourButton.setToolTipText("Back to the overhead view: fly back out to where the camera was, looking straight down");
            tourButton.setEnabled(true);
        } else {
            tourButton.setIcon(tourIcon);
            tourButton.setRolloverIcon(tourRolloverIcon);
            tourButton.setToolTipText("Tour the selected product, or else the first open one: fly to it, tilt to show its terrain and turn around it");
            tourButton.setEnabled(tourAvailable);
        }
    }

    /**
     * The terrain's vertical exaggeration, also set by the terrain notice.
     */
    ExaggerationControl getExaggerationControl() {
        return exaggeration;
    }

    PopupButton.WindowToggle getMeasureToggle() {
        return measureToggle;
    }

    AbstractButton getButton(final String name) {
        for (Component component : getComponents()) {
            if (component instanceof AbstractButton && name.equals(component.getName())) {
                return (AbstractButton) component;
            }
        }
        return null;
    }

    /**
     * Asks for a PNG file, then reads the next frame from the canvas (the frame buffer can only be read while
     * WorldWind renders) and writes it in the background.
     */
    private void saveScreenshot() {
        if (wwd == null) {
            return;
        }
        final SnapFileChooser chooser = new SnapFileChooser();
        chooser.setDialogTitle("Save Screenshot");
        final FileNameExtensionFilter pngFilter = new FileNameExtensionFilter("PNG image", "png");
        chooser.addChoosableFileFilter(pngFilter);
        chooser.setFileFilter(pngFilter);
        chooser.setSelectedFile(new File("worldwind.png"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION || chooser.getSelectedFile() == null) {
            return;
        }
        final File selected = chooser.getSelectedFile();
        final File file = selected.getName().toLowerCase().endsWith(".png") ? selected :
                new File(selected.getPath() + ".png");
        if (!Boolean.TRUE.equals(Dialogs.requestOverwriteDecision("Save Screenshot", file))) {
            return;
        }
        captureNextFrame(file);
    }

    /**
     * Writes the next frame rendered to {@code file}. Only one capture waits at a time: a new one replaces it, and
     * closing the view drops it, so that no listener is left on a canvas that never renders again.
     */
    void captureNextFrame(final File file) {
        dropPendingScreenshot();
        pendingScreenshot = new RenderingListener() {
            @Override
            public void stageChanged(final RenderingEvent event) {
                if (!RenderingEvent.AFTER_BUFFER_SWAP.equals(event.getStage()) ||
                        !(event.getSource() instanceof GLAutoDrawable)) {
                    return;
                }
                wwd.removeRenderingListener(this);
                if (pendingScreenshot == this) {
                    pendingScreenshot = null;
                }
                final GLAutoDrawable drawable = (GLAutoDrawable) event.getSource();
                final BufferedImage image;
                try {
                    image = new AWTGLReadBufferUtil(drawable.getGLProfile(), false)
                            .readPixelsToBufferedImage(drawable.getGL(), true);
                } catch (Exception e) {
                    SystemUtils.LOG.log(Level.WARNING, "WorldWind: unable to read the screenshot", e);
                    return;
                }
                writeScreenshot(image, file);
            }
        };
        wwd.addRenderingListener(pendingScreenshot);
        wwd.redraw();
    }

    private void dropPendingScreenshot() {
        if (pendingScreenshot != null && wwd != null) {
            wwd.removeRenderingListener(pendingScreenshot);
        }
        pendingScreenshot = null;
    }

    private static void writeScreenshot(final BufferedImage image, final File file) {
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws IOException {
                if (!ImageIO.write(image, "png", file)) {
                    throw new IOException("no PNG writer");
                }
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                } catch (ExecutionException e) {
                    final Throwable cause = e.getCause() != null ? e.getCause() : e;
                    Dialogs.showError("Save Screenshot", "Unable to save " + file.getName() + ":\n" +
                            cause.getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }
}
