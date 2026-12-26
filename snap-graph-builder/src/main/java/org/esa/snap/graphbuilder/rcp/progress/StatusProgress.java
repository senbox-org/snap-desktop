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
package org.esa.snap.graphbuilder.rcp.progress;

import org.esa.snap.core.dataop.downloadable.ProgressMonitorList;
import org.esa.snap.core.dataop.downloadable.StatusProgressMonitor;
import org.esa.snap.core.util.SystemUtils;
import org.openide.awt.StatusLineElementProvider;
import org.openide.util.lookup.ServiceProvider;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.util.HashMap;
import java.util.Map;

@ServiceProvider(service = StatusLineElementProvider.class, position = 1)
public class StatusProgress implements StatusLineElementProvider, ProgressMonitorList.Listener
{
    private final JPanel statusPanel = new JPanel();
    private final Map<StatusProgressMonitor, StatusProgressPanel> progressPanelMap = new HashMap<>();

    public StatusProgress() {
        ProgressMonitorList.instance().addListener(this);
    }

    @Override
    public Component getStatusLineElement()
    {
        return statusPanel;
    }

    /**
     * May be called from any thread (download threads); the panel and the map are only touched on the EDT.
     */
    public void notifyMsg(final ProgressMonitorList.Notification msg, final StatusProgressMonitor pm) {
        if (SwingUtilities.isEventDispatchThread()) {
            handleMsg(msg, pm);
        } else {
            SwingUtilities.invokeLater(() -> handleMsg(msg, pm));
        }
    }

    private void handleMsg(final ProgressMonitorList.Notification msg, final StatusProgressMonitor pm) {
        try {
            if (msg.equals(ProgressMonitorList.Notification.ADD)) {
                final StatusProgressPanel progressPanel = new StatusProgressPanel(pm);
                progressPanelMap.put(pm, progressPanel);

                statusPanel.add(progressPanel);

            } else if (msg.equals(ProgressMonitorList.Notification.REMOVE)) {
                final StatusProgressPanel progressPanel = progressPanelMap.get(pm);
                if(progressPanel != null) {
                    statusPanel.remove(progressPanel);
                }
                progressPanelMap.remove(pm);
            }
            statusPanel.revalidate();
            statusPanel.repaint();
        } catch (Exception e) {
            SystemUtils.LOG.severe("StatusProgress "+e.getMessage());
        }
    }
}
