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

import org.esa.snap.graphbuilder.rcp.dialogs.BatchGraphDialog;
import org.esa.snap.graphbuilder.rcp.dialogs.GraphBuilderDialog;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Round 3: a wizard leaves the processing state when the embedded processing ends (also on success).
 */
public class WizardPanelListenerTest {

    private static class RecordingPanel extends WizardPanel {
        final List<Boolean> states = new ArrayList<>();
        int disposeRequests = 0;

        RecordingPanel() {
            super("test");
        }

        @Override
        protected void processingStateChanged(boolean processing) {
            states.add(processing);
        }

        @Override
        protected void processingDone() {
            super.processingDone();
            if (finishing) {
                disposeRequests++;
            }
        }

        public boolean validateInput() { return true; }
        public void returnFromLaterStep() { }
        public boolean canRedisplayNextPanel() { return false; }
        public boolean hasNextPanel() { return false; }
        public boolean canFinish() { return true; }
        public WizardPanel getNextPanel() { return null; }
    }

    @Test
    public void testGraphRunSuccessClearsProcessing() {
        final RecordingPanel panel = new RecordingPanel();
        final WizardPanel.GraphProcessListener l = panel.new GraphProcessListener();
        l.notifyMSG(GraphBuilderDialog.ProcessingListener.MSG.STARTED, "started");
        l.notifyMSG(GraphBuilderDialog.ProcessingListener.MSG.DONE, new File[]{new File("out.dim")});
        assertEquals(java.util.Arrays.asList(true, false), panel.states);
        assertEquals(1, panel.getTargetFileList().length);
        assertEquals(0, panel.disposeRequests);
    }

    @Test
    public void testGraphRunFailureClearsProcessingAndFinishing() {
        final RecordingPanel panel = new RecordingPanel();
        panel.finishing = true;
        final WizardPanel.GraphProcessListener l = panel.new GraphProcessListener();
        l.notifyMSG(GraphBuilderDialog.ProcessingListener.MSG.STARTED, "started");
        l.notifyMSG(GraphBuilderDialog.ProcessingListener.MSG.UPDATE, "failed");
        assertEquals(java.util.Arrays.asList(true, false), panel.states);
        assertFalse(panel.finishing);
    }

    @Test
    public void testFinishingRunClosesWizard() {
        final RecordingPanel panel = new RecordingPanel();
        panel.finishing = true;
        panel.new GraphProcessListener().notifyMSG(GraphBuilderDialog.ProcessingListener.MSG.DONE, new File[0]);
        assertEquals(1, panel.disposeRequests);
        assertEquals(java.util.Arrays.asList(false), panel.states);
    }

    @Test
    public void testBatchRun() {
        final RecordingPanel panel = new RecordingPanel();
        final WizardPanel.MyBatchProcessListener l = panel.new MyBatchProcessListener();
        l.notifyMSG(BatchGraphDialog.BatchProcessListener.BatchMSG.STARTED, "started");
        l.notifyMSG(BatchGraphDialog.BatchProcessListener.BatchMSG.DONE, new File[0], new File[]{new File("a.dim")});
        assertEquals(java.util.Arrays.asList(true, false), panel.states);
        assertEquals(1, panel.getTargetFileList().length);
    }
}
