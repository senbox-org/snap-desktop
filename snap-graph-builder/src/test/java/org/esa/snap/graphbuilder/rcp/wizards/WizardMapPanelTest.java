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
package org.esa.snap.graphbuilder.rcp.wizards;

import com.bc.ceres.annotation.STTM;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import java.io.File;
import java.util.concurrent.atomic.AtomicReference;

import static org.esa.snap.graphbuilder.gpf.ui.UiTestSupport.*;
import static org.junit.Assert.*;

public class WizardMapPanelTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static class MapPanel extends AbstractMapPanel {
        MapPanel(File... files) {
            super(files, null);
        }

        @Override
        public WizardPanel getNextPanel() {
            return null;
        }
    }

    @Test
    @STTM("SNAP-4409")
    public void testProductsWithoutFootprintAreReported() throws Exception {
        final File notAProduct = tmp.newFile("notes.xyz");
        final AtomicReference<MapPanel> panel = new AtomicReference<>();
        onEdt(() -> panel.set(new MapPanel(notAProduct)));
        final AtomicReference<JLabel> message = new AtomicReference<>();
        for (int i = 0; i < 300; i++) {
            onEdt(() -> message.set(find(panel.get(), JLabel.class).stream()
                    .filter(l -> "footprintMessage".equals(l.getName())).findFirst().orElseThrow()));
            if (message.get().getText().startsWith("1 of 1")) {
                break;
            }
            Thread.sleep(100);
        }
        assertTrue(message.get().getText(), message.get().getText().startsWith("1 of 1"));
        assertTrue(message.get().getToolTipText().contains("notes.xyz"));
        onEdt(() -> panel.get().dispose());
    }

    @Test
    @STTM("SNAP-4409")
    public void testInstructionsAreReadOnly() throws Exception {
        onEdt(() -> {
            final JPanel textPanel = WizardPanel.createTextPanel("Instructions", "text");
            assertFalse(find(textPanel, JTextArea.class).get(0).isEditable());
        });
    }
}
