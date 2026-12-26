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
package org.esa.snap.graphbuilder.rcp.wizards;

import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.util.GeoUtils;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.engine_utilities.gpf.CommonReaders;
import org.esa.snap.graphbuilder.gpf.ui.worldmap.WorldMapUI;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import javax.swing.SwingWorker;

/**
 * Map Panel
 */
public abstract class AbstractMapPanel extends WizardPanel {

    protected final File[] productFileList;
    protected final File targetFolder;

    private final JLabel messageLabel = new JLabel();
    // filled by the worker, read when it is done
    private final List<String> productsWithoutFootprint = new ArrayList<>();

    public AbstractMapPanel(final File[] productFileList, final File targetFolder) {
        super("Viewing the footprint");
        this.productFileList = productFileList;
        this.targetFolder = targetFolder;

        createPanel(productFileList);
    }

    public void returnFromLaterStep() {
    }

    public boolean canRedisplayNextPanel() {
        return false;
    }

    public boolean hasNextPanel() {
        return true;
    }

    public boolean canFinish() {
        return false;
    }

    public abstract WizardPanel getNextPanel();

    public boolean validateInput() {
        return true;
    }

    protected String getInstructions() {
        return "View the footprint of the input products on the world map\n" +
                "Use the mouse wheel to zoom in and out. Hold and drag the right mouse button to pan\n";
    }

    private void createPanel(final File[] productFileList) {

        final JPanel textPanel = createTextPanel("Instructions", getInstructions());
        this.add(textPanel, BorderLayout.NORTH);

        final WorldMapUI worldMapUI = new WorldMapUI();
        this.add(worldMapUI.getWorlMapPane(), BorderLayout.CENTER);

        messageLabel.setName("footprintMessage");
        messageLabel.setText("Reading the product footprints...");
        this.add(messageLabel, BorderLayout.SOUTH);

        // reading the products is slow: done off the EDT, the boundaries are shown when ready
        boundaryWorker = new SwingWorker<List<GeoPos[]>, Object>() {
            @Override
            protected List<GeoPos[]> doInBackground() {
                return getGeoBoundaries(productFileList);
            }

            @Override
            protected void done() {
                if (isCancelled()) {
                    return;
                }
                try {
                    worldMapUI.setAdditionalGeoBoundaries(get());
                    showProductsWithoutFootprint();
                } catch (Exception e) {
                    messageLabel.setText("The product footprints cannot be shown");
                    SystemUtils.LOG.log(Level.WARNING, "Unable to show the product boundaries", e);
                }
            }
        };
        boundaryWorker.execute();
    }

    private SwingWorker<List<GeoPos[]>, Object> boundaryWorker;

    private void showProductsWithoutFootprint() {
        if (productsWithoutFootprint.isEmpty()) {
            messageLabel.setText("");
            return;
        }
        messageLabel.setText(productsWithoutFootprint.size() + " of " + productFileList.length +
                " products cannot be shown on the map (see tooltip)");
        messageLabel.setToolTipText("<html>" + String.join("<br>", productsWithoutFootprint) + "</html>");
    }

    @Override
    public void dispose() {
        if (boundaryWorker != null) {
            boundaryWorker.cancel(false);     // stops reading further products
        }
        super.dispose();
    }

    private List<GeoPos[]> getGeoBoundaries(final File[] productFileList) {
        final List<GeoPos[]> geoBoundaryList = new ArrayList<>();
        for(File file : productFileList) {
            if (boundaryWorker != null && boundaryWorker.isCancelled()) {
                break;
            }
            Product product = null;
            try {
                product = CommonReaders.readProduct(file);
                if (product == null) {
                    SystemUtils.LOG.warning("No reader found for " + file);
                    productsWithoutFootprint.add(file.getName() + ": no reader found");
                    continue;
                }
                if (product.getSceneGeoCoding() == null) {
                    productsWithoutFootprint.add(file.getName() + ": not geocoded");
                    continue;
                }
                final int step = Math.max(30, (product.getSceneRasterWidth() + product.getSceneRasterHeight()) / 10);
                GeoPos[] geoPoints = GeoUtils.createGeoBoundary(product, null, step, true);
                geoBoundaryList.add(geoPoints);
            } catch (Exception e) {
                SystemUtils.LOG.log(Level.SEVERE, "Unable to load " + file, e);
                productsWithoutFootprint.add(file.getName() + ": " + e.getMessage());
            } finally {
                if (product != null) {
                    product.dispose();
                }
            }
        }
        return geoBoundaryList;
    }
}
