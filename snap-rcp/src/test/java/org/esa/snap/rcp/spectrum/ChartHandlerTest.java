package org.esa.snap.rcp.spectrum;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Placemark;
import org.esa.snap.ui.product.ProductSceneView;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.jfree.chart.ChartFactory;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.annotations.XYTitleAnnotation;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.xy.XYLineAndShapeRenderer;
import org.jfree.chart.title.TextTitle;
import org.jfree.chart.ui.RectangleEdge;
import org.jfree.data.xy.XYSeriesCollection;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedConstruction;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * @author Sabine Embacher
 */
public class ChartHandlerTest {

    private SpectrumTopComponent component;
    private ChartUpdater updater;
    private JFreeChart chart;
    private XYPlot plot;
    private ChartHandler handler;

    @Before
    public void setUp() {
        component = mock(SpectrumTopComponent.class);
        chart = ChartFactory.createXYLineChart("Spectrum", "Wavelength", "Value", new XYSeriesCollection());
        plot = chart.getXYPlot();
        try (MockedConstruction<ChartUpdater> construction = mockConstruction(ChartUpdater.class)) {
            handler = new ChartHandler(component, chart);
            updater = construction.constructed().getFirst();
        }
    }

    @Test
    @STTM("SNAP-4235")
    public void initializesLegendRendererAndMessage() {
        assertEquals(RectangleEdge.BOTTOM, chart.getLegend().getPosition());
        XYLineAndShapeRenderer renderer = (XYLineAndShapeRenderer) plot.getRenderer();
        assertTrue(renderer.getDefaultLinesVisible());
        assertFalse(renderer.getDefaultShapesFilled());
        assertMessage("No product scene view selected");
    }

    @Test
    @STTM("SNAP-4235")
    public void replacesPreviousMessageAndClearsBlankOrNullMessages() {
        handler.setCollectingSpectralInformationMessage();
        assertMessage("Collecting spectral information...");
        handler.setPlotMessage("  ");
        assertTrue(plot.getAnnotations().isEmpty());
        handler.setPlotMessage("Custom message");
        assertMessage("Custom message");
        handler.setPlotMessage(null);
        assertTrue(plot.getAnnotations().isEmpty());
    }

    @Test
    @STTM("SNAP-4235")
    public void updatesBothGridDirections() {
        handler.setGridVisible(false);
        assertFalse(plot.isDomainGridlinesVisible());
        assertFalse(plot.isRangeGridlinesVisible());
        handler.setGridVisible(true);
        assertTrue(plot.isDomainGridlinesVisible());
        assertTrue(plot.isRangeGridlinesVisible());
    }

    @Test
    @STTM("SNAP-4235")
    public void enablesAutomaticAdjustmentOnlyForManualAxes() {
        plot.getDomainAxis().setAutoRange(false);
        plot.getRangeAxis().setAutoRange(true);
        handler.setAutomaticRangeAdjustments(true);

        assertTrue(handler.isAutomaticDomainAdjustmentSet());
        assertTrue(handler.isAutomaticRangeAdjustmentSet());
        verify(component).setAutomaticAdjustment(true);
        verify(component).setDomainAxisAdjustmentIsFrozen(false);
        verify(component, never()).setRangeAxisAdjustmentIsFrozen(anyBoolean());
        verify(updater).invalidatePlotBounds();
    }

    @Test
    @STTM("SNAP-4235")
    public void disablesAutomaticAdjustmentForBothAxesAndInvalidatesBoundsOnce() {
        when(component.isAutomaticAdjustment()).thenReturn(true);
        plot.getDomainAxis().setAutoRange(true);
        plot.getRangeAxis().setAutoRange(true);
        handler.setAutomaticRangeAdjustments(false);

        assertFalse(handler.isAutomaticDomainAdjustmentSet());
        assertFalse(handler.isAutomaticRangeAdjustmentSet());
        verify(component).setAutomaticAdjustment(false);
        verify(component).setDomainAxisAdjustmentIsFrozen(false);
        verify(component).setRangeAxisAdjustmentIsFrozen(false);
        verify(updater).invalidatePlotBounds();
    }

    @Test
    @STTM("SNAP-4235")
    public void unchangedAdjustmentModePreservesManualAxesAndCachedBounds() {
        when(component.isAutomaticAdjustment()).thenReturn(true);
        plot.getDomainAxis().setAutoRange(false);
        handler.setAutomaticRangeAdjustments(true);
        assertFalse(handler.isAutomaticDomainAdjustmentSet());
        verify(component, never()).setAutomaticAdjustment(anyBoolean());
        verify(updater, never()).invalidatePlotBounds();
    }

    @Test
    @STTM("SNAP-4235")
    public void updatesDataWithSelectedSpectraWithoutRedrawing() {
        List<DisplayableSpectrum> selected = List.of(mock(DisplayableSpectrum.class));
        when(component.getSelectedSpectra()).thenReturn(selected);
        handler.updateData();
        verify(updater).updateData(same(chart), same(selected));
        verifyNoMoreInteractions(updater);
    }

    @Test
    @STTM("SNAP-4235")
    public void drawsSelectedSpectraAndClearsMessageWhenDataIsAvailable() {
        List<DisplayableSpectrum> selected = List.of(mock(DisplayableSpectrum.class));
        when(component.getSelectedSpectra()).thenReturn(selected);
        when(updater.isDatasetEmpty()).thenReturn(false);
        handler.updateChart();
        verify(updater).updateChart(same(chart), same(selected));
        assertTrue(plot.getAnnotations().isEmpty());
    }

    @Test
    @STTM("SNAP-4235")
    public void emptyDatasetClearsPlotWithoutDrawingSpectra() {
        when(updater.isDatasetEmpty()).thenReturn(true);
        handler.setCollectingSpectralInformationMessage();
        handler.updateChart();
        assertNull(plot.getDataset());
        assertMessage("No product scene view selected");
        verify(updater, never()).updateChart(any(), any());
        verify(component, never()).getSelectedSpectra();
    }

    @Test
    @STTM("SNAP-4235")
    public void emptyPlotReportsMissingSpectraForActiveView() {
        when(component.getCurrentView()).thenReturn(mock(ProductSceneView.class));
        when(updater.showsValidCursorSpectra()).thenReturn(true);
        when(component.getAllSpectra()).thenReturn(new DisplayableSpectrum[0]);
        handler.setEmptyPlot();
        assertNull(plot.getDataset());
        assertMessage("No spectra selected");
    }

    @Test
    @STTM("SNAP-4235")
    public void emptyPlotReportsMissingBandsWhenSpectraExist() {
        when(component.getCurrentView()).thenReturn(mock(ProductSceneView.class));
        when(updater.showsValidCursorSpectra()).thenReturn(true);
        when(component.getAllSpectra()).thenReturn(new DisplayableSpectrum[]{mock(DisplayableSpectrum.class)});
        handler.setEmptyPlot();
        assertNull(plot.getDataset());
        assertMessage("No spectral bands available");
    }

    @Test
    @STTM("SNAP-4235")
    public void invalidCursorClearsDatasetWithoutRequestingSpectra() {
        when(component.getCurrentView()).thenReturn(mock(ProductSceneView.class));
        when(updater.showsValidCursorSpectra()).thenReturn(false);
        handler.setEmptyPlot();
        assertNull(plot.getDataset());
        verify(component, never()).getAllSpectra();
    }

    @Test
    @STTM("SNAP-4235")
    public void forwardsCursorPositionAndCacheOperations() {
        handler.setPosition(12, 34, 2, true);
        handler.clearPositionCaches();
        handler.removeCursorSpectraFromDataset();
        verify(updater).setPosition(12, 34, 2, true);
        verify(updater).clearPositionCaches();
        verify(updater).removeCursorSpectraFromDataset();
    }

    @Test
    @STTM("SNAP-4235")
    public void forwardsPinAndBandRemoval() {
        Placemark pin = mock(Placemark.class);
        Band band = mock(Band.class);
        handler.removePinInformation(pin);
        handler.removeBandInformation(band);
        verify(updater).removePinInformation(pin);
        verify(updater).removeBandinformation(band);
    }

    @Test
    @STTM("SNAP-4235")
    public void returnsCursorValidityAndPinEnergiesFromUpdater() {
        Map<Placemark, Map<Band, Double>> energies = Map.of();
        when(updater.getPinToEnergies()).thenReturn(energies);
        when(updater.showsValidCursorSpectra()).thenReturn(true, false);
        assertSame(energies, handler.getPinToEnergies());
        assertTrue(handler.showsValidCursorSpectra());
        assertFalse(handler.showsValidCursorSpectra());
    }

    private void assertMessage(String expected) {
        assertEquals(1, plot.getAnnotations().size());
        XYTitleAnnotation annotation = (XYTitleAnnotation) plot.getAnnotations().getFirst();
        assertEquals(expected, ((TextTitle) annotation.getTitle()).getText());
    }
}
