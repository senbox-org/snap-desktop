package org.esa.snap.rcp.spectrum;

import com.bc.ceres.glayer.support.ImageLayer;
import org.esa.snap.ui.PixelPositionListener;

import javax.swing.*;
import java.awt.event.MouseEvent;

class CursorSpectrumPixelPositionListener implements PixelPositionListener {

    private final SpectrumTopComponent topComponent;
    private final WorkerChain workerChain;
    private final WorkerChainSupport support;

    CursorSpectrumPixelPositionListener(SpectrumTopComponent topComponent) {
        this.topComponent = topComponent;
        workerChain = new WorkerChain();
        support = new WorkerChainSupport() {
            @Override
            public void removeWorkerAndStartNext(SwingWorker worker) {
                workerChain.removeCurrentWorkerAndExecuteNext(worker);
            }
        };
    }

    @Override
    public void pixelPosChanged(ImageLayer imageLayer,
                                int pixelX,
                                int pixelY,
                                int currentLevel,
                                boolean pixelPosValid,
                                MouseEvent e) {
        topComponent.setPixelPosNotAvailable(false);
        CursorSpectraUpdater worker = new CursorSpectraUpdater(pixelPosValid, pixelX, pixelY, currentLevel, e.isShiftDown(), support);
        workerChain.setOrExecuteNextWorker(worker, false);
    }

    @Override
    public void pixelPosNotAvailable() {
        topComponent.setPixelPosNotAvailable(true);
        CursorSpectraRemover worker = new CursorSpectraRemover(support);
        workerChain.setOrExecuteNextWorker(worker, false);
    }

    private boolean shouldUpdateCursorPosition() {
        return topComponent.isVisible() && topComponent.isShowingCursorSpectrum();
    }

    //todo copied (and changed very slightly) from time-series-tool: Move to BEAM or Ceres
    interface WorkerChainSupport {

        void removeWorkerAndStartNext(SwingWorker worker);
    }

    private class CursorSpectraRemover extends SwingWorker<Void, Void> {

        private final WorkerChainSupport support;

        CursorSpectraRemover(WorkerChainSupport support) {
            this.support = support;
        }

        @Override
        protected Void doInBackground() throws Exception {
            return null;
        }

        @Override
        protected void done() {
            try {
                if (shouldUpdateCursorPosition()) {
                    topComponent.removeCursorSpectraFromDataset();
                }
                topComponent.updateChart();
            } finally {
                support.removeWorkerAndStartNext(this);
            }
        }
    }

    private class CursorSpectraUpdater extends SwingWorker<Void, Void> {

        private final boolean pixelPosValid;
        private final int pixelX;
        private final int pixelY;
        private final int currentLevel;
        private final boolean adjustAxes;
        private boolean messageShown;
        private final WorkerChainSupport support;

        CursorSpectraUpdater(boolean pixelPosValid, int pixelX, int pixelY, int currentLevel, boolean adjustAxes,
                             WorkerChainSupport support) {
            this.pixelPosValid = pixelPosValid;
            this.pixelX = pixelX;
            this.pixelY = pixelY;
            this.currentLevel = currentLevel;
            this.adjustAxes = adjustAxes;
            this.support = support;
        }

        @Override
        protected Void doInBackground() throws Exception {
            if (shouldUpdateCursorPosition()) {
                // XYPlot iterates over its annotations while painting on the EDT.
                SwingUtilities.invokeLater(() -> {
                    if (!isDone() && shouldUpdateCursorPosition()) {
                        topComponent.setPrepareForUpdateMessage();
                        messageShown = true;
                    }
                });
                topComponent.updateData(pixelX, pixelY, currentLevel, pixelPosValid);
            }
            return null;
        }

        @Override
        protected void done() {
            try {
                if (messageShown) {
                    topComponent.clearPrepareForUpdateMessage();
                }
                topComponent.updateChart(adjustAxes);
            } finally {
                support.removeWorkerAndStartNext(this);
            }
        }
    }

}
