package org.esa.snap.rcp.spectrum;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Placemark;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.jfree.chart.ChartFactory;
import org.jfree.chart.JFreeChart;
import org.junit.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.GeometryFactory;

import java.awt.geom.AffineTransform;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.*;

public class ChartUpdaterTest {

    @Test
    @STTM("SNAP-4235")
    public void sharesCoverageAndPixelPositionAcrossSpectraUntilCursorMoves() {
        SpectrumTopComponent component = mock(SpectrumTopComponent.class, RETURNS_DEEP_STUBS);
        when(component.isDomainAxisAdjustmentIsFrozen()).thenReturn(true);
        when(component.isRangeAxisAdjustmentIsFrozen()).thenReturn(true);
        when(component.isShowingCursorSpectrum()).thenReturn(true);
        when(component.getDisplayedPins()).thenReturn(new Placemark[0]);
        when(component.getCurrentView().getBaseImageLayer().getImageToModelTransform(0))
                .thenReturn(new AffineTransform());
        when(component.getCurrentView().getRaster().getMultiLevelModel().getModelToImageTransform(0))
                .thenReturn(new AffineTransform());
        GeoCoding source = component.getCurrentView().getRaster().getGeoCoding();
        when(source.canGetGeoPos()).thenReturn(true);
        GeoPos inside = new GeoPos(50, 10);
        when(source.getGeoPos(any(PixelPos.class), isNull())).thenReturn(inside, new GeoPos(52, 10), inside);

        Product product = new Product("secondary", "test", 2, 1);
        when(component.getProductIntersection(product)).thenReturn(
                new GeometryFactory().toGeometry(new Envelope(9, 11, 49, 51)));
        GeoCoding target = mock(GeoCoding.class);
        when(target.getImageCRS()).thenReturn(Product.findModelCRS(null));
        when(target.canGetPixelPos()).thenReturn(true);
        when(target.getPixelPos(inside, null)).thenReturn(new PixelPos(1.5, 0.5));
        List<DisplayableSpectrum> spectra = List.of(spectrum(product, target, "a"), spectrum(product, target, "b"));
        ChartUpdater updater = new ChartUpdater(component);
        JFreeChart chart = ChartFactory.createXYLineChart("test", "x", "y", null);
        updater.setPosition(0, 0, 0, true);
        updater.updateData(chart, spectra);
        updater.updateChart(chart, spectra);
        assertEquals(42, chart.getXYPlot().getDataset().getYValue(0, 0), 0);
        assertEquals(42, chart.getXYPlot().getDataset().getYValue(1, 0), 0);
        verify(component).getProductIntersection(product);
        verify(target).getPixelPos(inside, null);

        updater.setPosition(1, 0, 0, true);
        updater.updateData(chart, spectra);
        assertFalse(updater.showsValidCursorSpectra());
        verify(component, times(2)).getProductIntersection(product);
        verify(target).getPixelPos(any(GeoPos.class), isNull());

        updater.setPosition(0, 0, 0, true);
        updater.updateData(chart, spectra);
        verify(target, times(2)).getPixelPos(inside, null);
    }

    @Test
    @STTM("SNAP-4235")
    public void pinsUseViewRasterForMissingGeoPosAndCacheNoDataForExport() {
        SpectrumTopComponent component = mock(SpectrumTopComponent.class, RETURNS_DEEP_STUBS);
        when(component.isDomainAxisAdjustmentIsFrozen()).thenReturn(true);
        when(component.isRangeAxisAdjustmentIsFrozen()).thenReturn(true);
        GeometryFactory factory = new GeometryFactory();
        Placemark inside = mock(Placemark.class, RETURNS_DEEP_STUBS);
        Placemark outside = mock(Placemark.class, RETURNS_DEEP_STUBS);
        when(inside.getStyleCss()).thenReturn("");
        when(outside.getStyleCss()).thenReturn("");
        when(inside.getLabel()).thenReturn("inside");
        when(outside.getLabel()).thenReturn("outside");
        when(inside.getFeature().getDefaultGeometry()).thenReturn(factory.createPoint(new Coordinate(5, 1)));
        when(inside.getGeoPos()).thenReturn(null);
        when(outside.getGeoPos()).thenReturn(new GeoPos(52, 10));
        when(component.getDisplayedPins()).thenReturn(new Placemark[]{inside, outside});
        when(component.getCurrentView().getRaster().getMultiLevelModel().getModelToImageTransform(0))
                .thenReturn(AffineTransform.getScaleInstance(0.5, 0.5));
        GeoCoding source = component.getCurrentView().getRaster().getGeoCoding();
        when(source.canGetGeoPos()).thenReturn(true);
        GeoPos geoPos = new GeoPos(50, 10);
        when(source.getGeoPos(any(PixelPos.class), isNull())).thenReturn(geoPos);

        Product product = new Product("secondary", "test", 2, 1);
        when(component.getProductIntersection(product)).thenReturn(factory.toGeometry(new Envelope(9, 11, 49, 51)));
        GeoCoding target = mock(GeoCoding.class);
        when(target.getImageCRS()).thenReturn(Product.findModelCRS(null));
        when(target.canGetPixelPos()).thenReturn(true);
        when(target.getPixelPos(geoPos, null)).thenReturn(new PixelPos(1.5, 0.5));
        List<DisplayableSpectrum> spectra = List.of(spectrum(product, target, "a"), spectrum(product, target, "b"));
        ChartUpdater updater = new ChartUpdater(component);
        JFreeChart chart = ChartFactory.createXYLineChart("test", "x", "y", null);
        updater.updateData(chart, spectra);
        updater.updateData(chart, spectra);
        updater.updateChart(chart, spectra);
        verify(source).getGeoPos(argThat(p -> p.getX() == 2.5 && p.getY() == 0.5), isNull());
        verify(target).getPixelPos(geoPos, null);
        verify(component, times(2)).getProductIntersection(product);
        for (int i = 0; i < spectra.size(); i++) {
            assertEquals(42, chart.getXYPlot().getDataset().getYValue(i, 0), 0);
            assertEquals(0, chart.getXYPlot().getDataset().getItemCount(i + 2));
            Band band = spectra.get(i).getSelectedBands()[0];
            assertEquals(band.getGeophysicalNoDataValue(), updater.getPinToEnergies().get(outside).get(band), 0);
        }

        when(source.getGeoPos(any(PixelPos.class), isNull())).thenReturn(new GeoPos(53, 10));
        updater.clearPositionCaches();
        updater.updateData(chart, spectra);
        updater.updateChart(chart, spectra);
        assertEquals(0, chart.getXYPlot().getDataset().getItemCount(0));
        verify(target).getPixelPos(any(GeoPos.class), isNull());
    }

    private static DisplayableSpectrum spectrum(Product product, GeoCoding coding, String name) {
        Band band = product.addBand(name, ProductData.TYPE_INT32);
        band.setRasterData(ProductData.createInstance(new int[]{10, 42}));
        band.setGeoCoding(coding);
        DisplayableSpectrum spectrum = mock(DisplayableSpectrum.class);
        when(spectrum.getUnit()).thenReturn("K");
        when(spectrum.getName()).thenReturn(name);
        when(spectrum.getSelectedBands()).thenReturn(new Band[]{band});
        return spectrum;
    }
}
