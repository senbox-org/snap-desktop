package org.esa.snap.rcp.spectrum;

import org.esa.snap.core.datamodel.*;

/// //////////////////////////////////////////////////////////////////////
// Product change handling

class ProductNodeHandler extends ProductNodeListenerAdapter {

    private final SpectrumTopComponent spectrumTopComponent;

    public ProductNodeHandler(SpectrumTopComponent spectrumTopComponent) {
        this.spectrumTopComponent = spectrumTopComponent;
    }

    @Override
    public void nodeChanged(final ProductNodeEvent event) {
        boolean chartHasChanged = false;
        if (event.getSourceNode() instanceof Band) {
            final String propertyName = event.getPropertyName();
            if (DataNode.PROPERTY_NAME_UNIT.equals(propertyName)
                    || Band.PROPERTY_NAME_SAMPLE_CODING.equals(propertyName)
                    || Band.PROPERTY_NAME_SPECTRAL_WAVELENGTH.equals(propertyName)) {
                spectrumTopComponent.setUpSpectra(event.getSourceNode().getProduct());
                chartHasChanged = true;
            }
        } else if (event.getSourceNode() instanceof Placemark) {
            if ("geoPos".equals(event.getPropertyName()) || "pixelPos".equals(event.getPropertyName())) {
                spectrumTopComponent.getChartHandler().removePinInformation((Placemark) event.getSourceNode());
            }
            if (spectrumTopComponent.isShowingPinSpectra()) {
                chartHasChanged = true;
            }
        } else if (event.getSourceNode() instanceof Product) {
            if ("autoGrouping".equals(event.getPropertyName())) {
                spectrumTopComponent.setUpSpectra((Product) event.getSourceNode());
                chartHasChanged = true;
            }
        }
        if (isActive() && chartHasChanged) {
            spectrumTopComponent.recreateChart();
        }
    }

    @Override
    public void nodeAdded(final ProductNodeEvent event) {
        if (event.getSourceNode() instanceof Band band) {
            refreshBands(band.getProduct());
        } else if (isActive() && event.getSourceNode() instanceof Placemark) {
            if (spectrumTopComponent.isShowingPinSpectra()) {
                spectrumTopComponent.recreateChart();
            } else {
                spectrumTopComponent.updateUIState();
            }
        }
    }

    @Override
    public void nodeRemoved(final ProductNodeEvent event) {
        if (event.getSourceNode() instanceof Band band) {
            spectrumTopComponent.getChartHandler().removeBandInformation(band);
            refreshBands(event.getGroup() != null ? event.getGroup().getProduct() : band.getProduct());
        } else if (isActive() && event.getSourceNode() instanceof Placemark) {
            if (spectrumTopComponent.isShowingPinSpectra()) {
                spectrumTopComponent.recreateChart();
            }
        }
    }

    private void refreshBands(Product product) {
        spectrumTopComponent.setUpSpectra(product);
        if (isActive()) {
            spectrumTopComponent.recreateChart();
        }
    }

    private boolean isActive() {
        return spectrumTopComponent.isVisible() && spectrumTopComponent.getCurrentProduct() != null;
    }
}
