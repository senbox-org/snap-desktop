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
package org.esa.snap.graphbuilder.rcp.dialogs.support;

import org.esa.snap.core.gpf.graph.GraphException;

import javax.swing.SwingUtilities;
import java.lang.reflect.InvocationTargetException;

/**
 * Runs the parts of graph initialisation that touch operator UIs (Swing components) on the event dispatch thread,
 * while the rest (opening products, initialising operators) stays on the calling worker thread.
 * <p>
 * Callers must not hold the EDT while waiting for the worker, otherwise this would deadlock; the dialogs only
 * wait for their workers through SwingWorker.done().
 */
public final class UiThread {

    public interface GraphTask {
        void run() throws GraphException;
    }

    private UiThread() {
    }

    /**
     * Runs the task on the EDT and waits for it; runs it directly when already on the EDT.
     */
    public static void run(final GraphTask task) throws GraphException {
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
            return;
        }
        final GraphException[] graphError = new GraphException[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    task.run();
                } catch (GraphException e) {
                    graphError[0] = e;
                }
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GraphException("Interrupted while updating the operator parameters", e);
        } catch (InvocationTargetException e) {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new GraphException(GraphExecuter.messageOf(cause), cause);
        }
        if (graphError[0] != null) {
            throw graphError[0];
        }
    }
}
