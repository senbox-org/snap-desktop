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

import gov.nasa.worldwind.WorldWindow;
import gov.nasa.worldwind.layers.Layer;
import org.esa.snap.rcp.util.Dialogs;
import org.esa.snap.runtime.Config;
import org.esa.snap.ui.SnapFileChooser;
import org.esa.snap.worldwind.layers.DataFileLayers;
import org.esa.snap.worldwind.preferences.WorldWindPreferences;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Component;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;

/**
 * Adds external data to a globe: KML/KMZ, shapefile and GeoJSON files, and layers of WMS servers. Keeps the list of
 * the added layers, which the Layers popup shows with a button to remove each again. Its "Add File…" and
 * "Add WMS…" actions are offered by the view's toolbar. A controller, not a component: the panel of buttons it once
 * was is no longer shown anywhere (the name is kept).
 */
class ExternalDataPanel {

    private final WorldWindow wwd;
    private final List<Layer> layers = new ArrayList<>();
    // layers of the WMS dialog: owned by its check boxes, which add the same layer again when checked again
    private final Set<Layer> wmsLayers = new HashSet<>();
    private final Action addFileAction;
    private final Action addWmsAction;
    private WmsBrowserDialog wmsDialog;

    ExternalDataPanel(final WorldWindow wwd) {
        this.wwd = wwd;

        addFileAction = new AbstractAction("Add File…") {
            @Override
            public void actionPerformed(final ActionEvent e) {
                chooseFiles();
            }
        };
        addFileAction.putValue(Action.SHORT_DESCRIPTION, "Show KML/KMZ, shapefile or GeoJSON files on the globe");
        addWmsAction = new AbstractAction("Add WMS…") {
            @Override
            public void actionPerformed(final ActionEvent e) {
                showWmsDialog();
            }
        };
        addWmsAction.putValue(Action.SHORT_DESCRIPTION, "Show layers of a WMS server on the globe");
    }

    // dialogs open over the globe's window, resolved each time: the view may have been floated or docked again
    private Component dialogParent() {
        return wwd instanceof Component ? (Component) wwd : null;
    }

    Action getAddFileAction() {
        return addFileAction;
    }

    Action getAddWmsAction() {
        return addWmsAction;
    }

    /**
     * @return the layers added as external data, in the order they were added
     */
    List<Layer> getLayers() {
        return new ArrayList<>(layers);
    }

    boolean isExternal(final Layer layer) {
        return layers.contains(layer);
    }

    private void chooseFiles() {
        final String lastDir = Config.instance().preferences().get(WorldWindPreferences.LAST_DATA_DIR, null);
        final SnapFileChooser chooser = new SnapFileChooser(lastDir != null ? new File(lastDir) : null);
        chooser.setDialogTitle("Add Data File");
        chooser.setMultiSelectionEnabled(true);
        final List<String> allExtensions = new ArrayList<>();
        for (DataFileLayers.Type type : DataFileLayers.Type.values()) {
            allExtensions.addAll(List.of(type.extensions));
        }
        final FileNameExtensionFilter allFilter =
                new FileNameExtensionFilter("KML/KMZ, shapefile, GeoJSON", allExtensions.toArray(new String[0]));
        chooser.addChoosableFileFilter(allFilter);
        for (DataFileLayers.Type type : DataFileLayers.Type.values()) {
            chooser.addChoosableFileFilter(new FileNameExtensionFilter(type.description, type.extensions));
        }
        chooser.setFileFilter(allFilter);
        if (chooser.showOpenDialog(dialogParent()) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        final File[] files = chooser.getSelectedFiles();
        if (files.length > 0 && files[0].getParentFile() != null) {
            Config.instance().preferences().put(WorldWindPreferences.LAST_DATA_DIR, files[0].getParent());
        }
        for (File file : files) {
            load(file);
        }
    }

    private void load(final File file) {
        new SwingWorker<Layer, Void>() {
            @Override
            protected Layer doInBackground() throws Exception {
                return DataFileLayers.load(file);
            }

            @Override
            protected void done() {
                try {
                    addLayer(get());
                } catch (ExecutionException e) {
                    final Throwable cause = e.getCause() != null ? e.getCause() : e;
                    Dialogs.showError("Add Data File", "Unable to show " + file.getName() + ":\n" + cause.getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    void addLayer(final Layer layer) {
        if (!wwd.getModel().getLayers().contains(layer)) {
            LayerConfiguration.insertBelowOverlays(wwd.getModel().getLayers(), layer);
        }
        if (!layers.contains(layer)) {
            layers.add(layer);
        }
        wwd.redraw();
    }

    private void addWmsLayer(final Layer layer) {
        wmsLayers.add(layer);
        addLayer(layer);
    }

    /**
     * A WMS layer unchecked in the dialog.
     */
    private void wmsLayerRemoved(final Layer layer) {
        layers.remove(layer);
    }

    /**
     * Removes an external layer from the globe; a WMS layer is also unchecked in the WMS dialog.
     */
    void removeLayer(final Layer layer) {
        if (!layers.remove(layer)) {
            return;
        }
        wwd.getModel().getLayers().remove(layer);
        if (wmsLayers.contains(layer)) {
            if (wmsDialog != null) {
                wmsDialog.deselect(layer);
            }
        } else {
            layer.dispose();
        }
        wwd.redraw();
    }

    private void showWmsDialog() {
        final Component parent = dialogParent();
        showWmsDialog(parent != null ? SwingUtilities.getWindowAncestor(parent) : null);
    }

    /**
     * Shows the WMS dialog over {@code owner}; a dialog made for another window is moved to a new one, keeping its
     * servers and layers.
     */
    void showWmsDialog(final Window owner) {
        if (wmsDialog == null) {
            wmsDialog = new WmsBrowserDialog(owner, wwd, this::addWmsLayer, this::wmsLayerRemoved);
        } else {
            wmsDialog = wmsDialog.withOwner(owner);
        }
        wmsDialog.setVisible(true);
        wmsDialog.toFront();
    }

    /**
     * Hides the WMS dialog, e.g. while the view is hidden behind another document.
     */
    void hideWmsDialog() {
        if (wmsDialog != null) {
            wmsDialog.setVisible(false);
        }
    }

    /**
     * Closes the WMS dialog's window when the view closes; its servers and layers are kept for the next time it is
     * shown.
     */
    void disposeWmsDialog() {
        if (wmsDialog != null) {
            wmsDialog.dispose();
        }
    }

    WmsBrowserDialog getWmsDialog() {
        return wmsDialog;
    }
}
