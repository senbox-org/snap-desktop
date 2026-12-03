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

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.Model;
import gov.nasa.worldwind.WorldWindow;
import gov.nasa.worldwind.layers.Layer;
import gov.nasa.worldwind.layers.LayerList;
import org.junit.Test;

import javax.swing.JCheckBox;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class MeasurePanelTest {

    private static JCheckBox checkBox(final Container container, final String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JCheckBox && text.equals(((JCheckBox) component).getText())) {
                return (JCheckBox) component;
            }
            if (component instanceof Container) {
                final JCheckBox found = checkBox((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    @STTM("SNAP-4380")
    public void testClosingTheWindowHidesTheTerrainProfile() throws Exception {
        final WorldWindow wwd = mock(WorldWindow.class, RETURNS_DEEP_STUBS);
        final Model model = mock(Model.class);
        final LayerList layers = new LayerList();
        when(wwd.getModel()).thenReturn(model);
        when(model.getLayers()).thenReturn(layers);
        final MeasurePanel[] panel = new MeasurePanel[1];
        SwingUtilities.invokeAndWait(() -> panel[0] = new MeasurePanel(wwd));
        final Layer profile = layers.getLayerByName(MeasurePanel.TERRAIN_PROFILE_NAME);
        assertNotNull(profile);
        final JCheckBox profileCheck = checkBox(panel[0], "Terrain profile");
        assertNotNull(profileCheck);

        SwingUtilities.invokeAndWait(profileCheck::doClick);
        assertTrue(profile.isEnabled());

        // the measure window is closed: the profile graph would stay on the globe with no way to switch it off
        SwingUtilities.invokeAndWait(() -> panel[0].disarm());
        assertFalse(profile.isEnabled());
        assertFalse("ticked again when the window reopens", profileCheck.isSelected());
    }
}
