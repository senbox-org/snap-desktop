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
package org.esa.snap.worldwind.preferences;

import gov.nasa.worldwind.WorldWind;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.rcp.util.Dialogs;
import org.esa.snap.runtime.Config;
import org.esa.snap.worldwind.LocalDemTerrain;
import org.esa.snap.worldwind.TextureBudget;
import org.esa.snap.worldwind.WWWorldViewToolView;
import org.esa.snap.worldwind.model.TileDiskCache;
import org.openide.awt.Mnemonics;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

final class WorldWindOptionsPanel extends JPanel {

    private final JCheckBox useFlatEarthCheckBox = new JCheckBox();
    private final JCheckBox offlineCheckBox = new JCheckBox("Work offline: show only map tiles already in the cache");
    private final JTextField cacheDirField = new JTextField(40);
    private final JLabel cacheLabel = new JLabel(" ");
    private final JButton clearCacheButton = new JButton("Clear Cache...");
    private final JCheckBox localDemCheckBox =
            new JCheckBox("Use DEM GeoTIFFs as terrain (lat/lon grids, e.g. the Copernicus tiles SNAP downloads)");
    private final JTextField localDemDirField = new JTextField(40);
    private final JSpinner textureCacheSpinner = new JSpinner(new SpinnerNumberModel(0, 0, 4096, 64));
    // the budget in use: the setting or the automatic size, at most a quarter of the heap
    private final JLabel textureInUseLabel = new JLabel();
    private final JCheckBox diskCacheCheckBox =
            new JCheckBox("Keep full-resolution tiles of saved products on disk, so they show at once next time");
    private final JSpinner diskCacheSpinner = new JSpinner(new SpinnerNumberModel(WorldWindPreferences.DEFAULT_DISK_CACHE_MB,
                                                                                  WorldWindPreferences.MIN_DISK_CACHE_MB, 1 << 20, 256));
    private final JLabel diskCacheLabel = new JLabel(" ");
    private final JButton clearDiskCacheButton = new JButton("Clear...");
    private final JCheckBox gpuColouringCheckBox =
            new JCheckBox("Colour product images on the GPU (experimental)");
    private final JTextArea wmsServersArea = new JTextArea(4, 50);

    WorldWindOptionsPanel(final WorldWindOptionsPanelController controller) {
        super(new GridBagLayout());
        initComponents();
        // listen to changes in form fields and call controller.changed()
        useFlatEarthCheckBox.addItemListener(e -> controller.changed());
        offlineCheckBox.addItemListener(e -> controller.changed());
        localDemCheckBox.addItemListener(e -> {
            localDemDirField.setEnabled(localDemCheckBox.isSelected());
            controller.changed();
        });
        final DocumentListener documentListener = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                controller.changed();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                controller.changed();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                controller.changed();
            }
        };
        for (JTextComponent field : new JTextComponent[]{cacheDirField, localDemDirField, wmsServersArea}) {
            field.getDocument().addDocumentListener(documentListener);
        }
        textureCacheSpinner.addChangeListener(e -> controller.changed());
        clearCacheButton.addActionListener(e -> clearCache());
        diskCacheCheckBox.addItemListener(e -> {
            diskCacheSpinner.setEnabled(diskCacheCheckBox.isSelected());
            controller.changed();
        });
        diskCacheSpinner.addChangeListener(e -> controller.changed());
        clearDiskCacheButton.addActionListener(e -> clearDiskCache());
        gpuColouringCheckBox.addItemListener(e -> controller.changed());
    }

    private void initComponents() {
        Mnemonics.setLocalizedText(useFlatEarthCheckBox, "Use flat Earth projection");

        final GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1.0;
        c.insets = new Insets(2, 2, 2, 2);
        add(useFlatEarthCheckBox, c);

        addSection(c, offlineCheckBox);
        addRow(c, new JLabel("Tile cache folder (empty for WorldWind's default; used after a restart):"));
        addRow(c, withBrowseButton(cacheDirField));
        final JPanel cachePanel = new JPanel(new BorderLayout(4, 0));
        cachePanel.add(cacheLabel, BorderLayout.CENTER);
        cachePanel.add(clearCacheButton, BorderLayout.EAST);
        addRow(c, cachePanel);

        addSection(c, localDemCheckBox);
        addRow(c, withBrowseButton(localDemDirField));

        final JPanel texturePanel = new JPanel(new BorderLayout(8, 0));
        texturePanel.add(new JLabel("Texture cache (MB, 0 = automatic):"), BorderLayout.WEST);
        final JPanel spinnerPanel = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        spinnerPanel.add(textureCacheSpinner);
        spinnerPanel.add(textureInUseLabel);
        texturePanel.add(spinnerPanel, BorderLayout.CENTER);
        addSection(c, texturePanel);

        addSection(c, diskCacheCheckBox);
        final JPanel diskCachePanel = new JPanel(new BorderLayout(8, 0));
        diskCachePanel.add(new JLabel("Product tile cache limit (MB):"), BorderLayout.WEST);
        final JPanel diskSpinnerPanel = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
        diskSpinnerPanel.add(diskCacheSpinner);
        diskCachePanel.add(diskSpinnerPanel, BorderLayout.CENTER);
        addRow(c, diskCachePanel);
        final JPanel diskClearPanel = new JPanel(new BorderLayout(4, 0));
        diskClearPanel.add(diskCacheLabel, BorderLayout.CENTER);
        diskClearPanel.add(clearDiskCacheButton, BorderLayout.EAST);
        addRow(c, diskClearPanel);

        gpuColouringCheckBox.setToolTipText("Colour changes then show at once instead of rendering the images again; " +
                                            "applies to images shown from now on");
        addSection(c, gpuColouringCheckBox);

        addSection(c, new JLabel("WMS servers of \"Add WMS\" in the Analysis view, one address per line:"));
        addRow(c, new JScrollPane(wmsServersArea));

        // push everything to the top
        c.gridy++;
        c.weighty = 1.0;
        add(new JPanel(), c);
    }

    private void addSection(final GridBagConstraints c, final JComponent component) {
        c.gridy++;
        c.insets = new Insets(12, 2, 2, 2);
        add(component, c);
        c.insets = new Insets(2, 2, 2, 2);
    }

    private void addRow(final GridBagConstraints c, final JComponent component) {
        c.gridy++;
        add(component, c);
    }

    private JPanel withBrowseButton(final JTextField field) {
        final JButton browseButton = new JButton("...");
        browseButton.addActionListener(e -> {
            final JFileChooser chooser = new JFileChooser(field.getText().trim().isEmpty() ? null : field.getText().trim());
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                field.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        final JPanel panel = new JPanel(new BorderLayout(4, 0));
        panel.add(field, BorderLayout.CENTER);
        panel.add(browseButton, BorderLayout.EAST);
        return panel;
    }

    private void updateCacheLabel() {
        final File location = TileCache.getLocation();
        cacheLabel.setText("Current cache: " + location + " (computing size...)");
        new SwingWorker<Long, Void>() {
            @Override
            protected Long doInBackground() {
                return TileCache.sizeOf(location);
            }

            @Override
            protected void done() {
                try {
                    cacheLabel.setText("Current cache: " + location + " (" + TileCache.formatSize(get()) + ")");
                } catch (Exception e) {
                    cacheLabel.setText("Current cache: " + location);
                }
            }
        }.execute();
    }

    private void clearCache() {
        final File location = TileCache.getLocation();
        final Dialogs.Answer answer = Dialogs.requestDecision("Clear Tile Cache",
                "Delete all map tiles downloaded to\n" + location + "?\nThey are downloaded again when needed.",
                false, null);
        if (answer != Dialogs.Answer.YES) {
            return;
        }
        clearCacheButton.setEnabled(false);
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                TileCache.clear(location);
                return null;
            }

            @Override
            protected void done() {
                clearCacheButton.setEnabled(true);
                try {
                    get();
                } catch (Exception e) {
                    Dialogs.showError("Clear Tile Cache", "Unable to clear the cache: " + e.getMessage());
                }
                updateCacheLabel();
            }
        }.execute();
    }

    private void updateDiskCacheLabel() {
        diskCacheLabel.setText("Product tiles on disk: computing size...");
        new SwingWorker<Long, Void>() {
            @Override
            protected Long doInBackground() {
                // without creating the cache and its writer, which a disabled cache does not need
                final TileDiskCache cache = WorldWindPreferences.getProductTileCacheIfCreated();
                return cache != null ? cache.size() : TileDiskCache.sizeOf(TileDiskCache.defaultRoot());
            }

            @Override
            protected void done() {
                try {
                    diskCacheLabel.setText("Product tiles on disk: " + TileCache.formatSize(get()));
                } catch (Exception e) {
                    diskCacheLabel.setText("Product tiles on disk");
                }
            }
        }.execute();
    }

    private void clearDiskCache() {
        final Dialogs.Answer answer = Dialogs.requestDecision("Clear Product Tile Cache",
                "Delete all product tiles kept on disk in\n" + TileDiskCache.defaultRoot() +
                "?\nThey are rendered again when needed.", false, null);
        if (answer != Dialogs.Answer.YES) {
            return;
        }
        clearDiskCacheButton.setEnabled(false);
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                final TileDiskCache cache = WorldWindPreferences.getProductTileCacheIfCreated();
                if (cache != null) {
                    cache.clear();
                } else {
                    TileDiskCache.clear(TileDiskCache.defaultRoot());
                }
                return null;
            }

            @Override
            protected void done() {
                clearDiskCacheButton.setEnabled(true);
                updateDiskCacheLabel();
            }
        }.execute();
    }

    /**
     * Shows the texture budget in use, which the heap may limit below the setting.
     */
    private void showTextureInUse() {
        textureInUseLabel.setText("  in use: " + TextureBudget.effectiveMB() + " MB (at most a quarter of the memory)");
    }

    void load() {
        final Preferences preferences = Config.instance().preferences();
        useFlatEarthCheckBox.setSelected(preferences.getBoolean(WWWorldViewToolView.useFlatEarth, false));
        offlineCheckBox.setSelected(WorldWindPreferences.isOffline());
        final File cacheDir = WorldWindPreferences.getCacheDir();
        cacheDirField.setText(cacheDir != null ? cacheDir.getPath() : "");
        localDemCheckBox.setSelected(WorldWindPreferences.isLocalDemEnabled());
        localDemDirField.setText(WorldWindPreferences.getLocalDemDir().getPath());
        localDemDirField.setEnabled(localDemCheckBox.isSelected());
        textureCacheSpinner.setValue(WorldWindPreferences.getTextureCacheMB());
        showTextureInUse();
        wmsServersArea.setText(String.join("\n", WorldWindPreferences.getWmsServers()));
        diskCacheCheckBox.setSelected(WorldWindPreferences.isDiskCacheEnabled());
        diskCacheSpinner.setValue(WorldWindPreferences.getDiskCacheMB());
        diskCacheSpinner.setEnabled(diskCacheCheckBox.isSelected());
        gpuColouringCheckBox.setSelected(WorldWindPreferences.isGpuColouringEnabled());
        updateCacheLabel();
        updateDiskCacheLabel();
    }

    void store() {
        final Preferences preferences = Config.instance().preferences();
        preferences.putBoolean(WWWorldViewToolView.useFlatEarth, useFlatEarthCheckBox.isSelected());

        preferences.putBoolean(WorldWindPreferences.OFFLINE, offlineCheckBox.isSelected());
        WorldWind.setOfflineMode(offlineCheckBox.isSelected());
        preferences.put(WorldWindPreferences.CACHE_DIR, cacheDirField.getText().trim());

        final boolean demChanged = localDemCheckBox.isSelected() != WorldWindPreferences.isLocalDemEnabled() ||
                !new File(localDemDirField.getText().trim()).equals(WorldWindPreferences.getLocalDemDir());
        preferences.putBoolean(WorldWindPreferences.LOCAL_DEM, localDemCheckBox.isSelected());
        WorldWindPreferences.setLocalDemDir(localDemDirField.getText());

        WorldWindPreferences.setWmsServers(WorldWindPreferences.parseLines(wmsServersArea.getText()));

        final int textureCacheMB = (Integer) textureCacheSpinner.getValue();
        final boolean textureChanged = textureCacheMB != WorldWindPreferences.getTextureCacheMB();
        WorldWindPreferences.setTextureCacheMB(textureCacheMB);

        WorldWindPreferences.setDiskCacheEnabled(diskCacheCheckBox.isSelected());
        WorldWindPreferences.setDiskCacheMB((Integer) diskCacheSpinner.getValue());
        preferences.putBoolean(WorldWindPreferences.GPU_COLOURING, gpuColouringCheckBox.isSelected());

        try {
            preferences.flush();
        } catch (BackingStoreException e) {
            SnapApp.getDefault().getLogger().severe(e.getMessage());
        }
        if (demChanged) {
            LocalDemTerrain.reload();
        }
        if (textureChanged) {
            TextureBudget.applyToAll();
            showTextureInUse();
        }
    }

    boolean valid() {
        // WorldWind silently falls back to another folder if the cache folder cannot be written
        if (!WorldWindPreferences.isUsableCacheDir(cacheDirField.getText())) {
            return false;
        }
        // an empty field means SNAP's DEM folder
        final String demDir = localDemDirField.getText().trim();
        return !localDemCheckBox.isSelected() || demDir.isEmpty() || new File(demDir).isDirectory();
    }
}
