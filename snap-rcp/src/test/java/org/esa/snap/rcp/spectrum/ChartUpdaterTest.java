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
import org.jfree.data.xy.XYDataset;
import org.junit.Before;
import org.junit.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.GeometryFactory;
import org.opengis.feature.simple.SimpleFeature;

import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.*;

/**
 * @author Sabine Embacher
 */
public class ChartUpdaterTest {

    private final GeoPos inside = new GeoPos(50, 10);
    private final GeoPos outside = new GeoPos(52, 10);
    private final GeometryFactory geometryFactory = new GeometryFactory();
    private ChartUpdater.ChartUpdaterContext context;
    private ChartUpdater updater;
    private JFreeChart chart;
    private Product product;
    private GeoCoding source;
    private GeoCoding target;
    private List<DisplayableSpectrum> spectra;
    private Placemark outsidePin;

    @Before
    public void setUp() {
        context = mock(ChartUpdater.ChartUpdaterContext.class);
        when(context.hasCurrentView()).thenReturn(true);
        when(context.isDomainAxisAdjustmentIsFrozen()).thenReturn(true);
        when(context.isRangeAxisAdjustmentIsFrozen()).thenReturn(true);

        source = mock(GeoCoding.class);
        when(context.getGeoCoding()).thenReturn(source);
        when(source.canGetGeoPos()).thenReturn(true);
        when(source.getGeoPos(any(PixelPos.class), isNull())).thenReturn(inside);

        product = new Product("secondary", "test", 2, 2);
        when(context.getProductIntersection(product)).thenReturn(
                geometryFactory.toGeometry(new Envelope(9, 11, 49, 51)));
        target = mock(GeoCoding.class);
        when(target.getImageCRS()).thenReturn(Product.findModelCRS(null));
        when(target.canGetPixelPos()).thenReturn(true);
        when(target.getPixelPos(inside, null)).thenReturn(new PixelPos(1.5, 0.5));

        spectra = List.of(createSpectrum("a"), createSpectrum("b"));
        updater = new ChartUpdater(context);
        chart = ChartFactory.createXYLineChart("test", "x", "y", null);
    }

    @Test
    @STTM("SNAP-4235")
    public void cursorShowsSampleValuesForBothSpectra() {
        configureCursorSpectra();
        setCursorPosition(0, 0);
        updateChart();

        assertEquals(42, getDataset().getYValue(0, 0), 0);
        assertEquals(42, getDataset().getYValue(1, 0), 0);
    }

    @Test
    @STTM("SNAP-4235")
    public void cursorSharesCoverageAndPixelPositionAcrossSpectra() {
        configureCursorSpectra();
        setCursorPosition(0, 0);
        updater.updateData(chart, spectra);

        verify(context).getProductIntersection(product);
        verify(target).getPixelPos(inside, null);
    }

    @Test
    @STTM("SNAP-4235")
    public void cursorOutsideIntersectionSkipsPixelLookup() {
        configureCursorSpectra();
        when(source.getGeoPos(any(PixelPos.class), isNull())).thenReturn(outside);
        setCursorPosition(1, 0);
        updater.updateData(chart, spectra);

        assertFalse(updater.showsValidCursorSpectra());
        verify(target, never()).getPixelPos(any(GeoPos.class), isNull());
    }

    @Test
    @STTM("SNAP-4235")
    public void movingCursorInvalidatesCachedCoverageAndPixelPosition() {
        configureCursorSpectra();
        when(source.getGeoPos(any(PixelPos.class), isNull())).thenReturn(inside, outside, inside);
        setCursorPosition(0, 0);
        updater.updateData(chart, spectra);

        setCursorPosition(1, 0);
        updater.updateData(chart, spectra);
        assertFalse(updater.showsValidCursorSpectra());
        verify(context, times(2)).getProductIntersection(product);
        verify(target).getPixelPos(any(GeoPos.class), isNull());

        setCursorPosition(0, 0);
        updater.updateData(chart, spectra);
        verify(target, times(2)).getPixelPos(inside, null);
    }

    @Test
    @STTM("SNAP-4235")
    public void movingCursorVerticallyInvalidatesCachedCoverageAndPixelPosition() {
        configureCursorSpectra();
        GeoPos lowerRow = new GeoPos(49.5, 10);
        when(source.getGeoPos(any(PixelPos.class), isNull()))
                .thenAnswer(invocation -> invocation.<PixelPos>getArgument(0).getY() == 1.5 ? lowerRow : inside);
        when(target.getPixelPos(lowerRow, null)).thenReturn(new PixelPos(1.5, 1.5));

        setCursorPosition(0, 0);
        updateChart();
        assertEquals(42, getDataset().getYValue(0, 0), 0);

        setCursorPosition(0, 1);
        updateChart();
        verify(context, times(2)).getProductIntersection(product);
        verify(target).getPixelPos(lowerRow, null);
        assertEquals(84, getDataset().getYValue(0, 0), 0);
        assertEquals(84, getDataset().getYValue(1, 0), 0);
    }

    @Test
    @STTM("SNAP-4235")
    public void pinWithoutGeoPositionUsesViewRasterTransform() {
        configurePinSpectra();
        updater.updateData(chart, spectra);

        verify(source).getGeoPos(argThat(p -> p.getX() == 2.5 && p.getY() == 0.5), isNull());
    }

    @Test
    @STTM("SNAP-4235")
    public void pinValuesAreReusedAcrossUpdates() {
        configurePinSpectra();
        updater.updateData(chart, spectra);
        updateChart();

        verify(source).getGeoPos(any(PixelPos.class), isNull());
        verify(target).getPixelPos(inside, null);
        verify(context, times(2)).getProductIntersection(product);
        for (int i = 0; i < spectra.size(); i++) {
            assertEquals(42, getDataset().getYValue(i, 0), 0);
        }
    }

    @Test
    @STTM("SNAP-4235")
    public void pinOutsideIntersectionProducesEmptySeries() {
        configurePinSpectra();
        updateChart();

        assertEquals(2 * spectra.size(), getDataset().getSeriesCount());
        for (int i = 0; i < spectra.size(); i++) {
            assertEquals(0, getDataset().getItemCount(i + spectra.size()));
        }
    }

    @Test
    @STTM("SNAP-4235")
    public void pinOutsideIntersectionCachesNoDataForExport() {
        configurePinSpectra();
        updater.updateData(chart, spectra);

        for (DisplayableSpectrum spectrum : spectra) {
            Band band = spectrum.getSelectedBands()[0];
            assertEquals(band.getGeophysicalNoDataValue(), updater.getPinToEnergies().get(outsidePin).get(band), 0);
        }
    }

    @Test
    @STTM("SNAP-4235")
    public void clearingPositionCachesRecomputesPinCoverage() {
        configurePinSpectra();
        updateChart();
        assertEquals(1, getDataset().getItemCount(0));

        when(source.getGeoPos(any(PixelPos.class), isNull())).thenReturn(outside);
        updater.clearPositionCaches();
        updateChart();

        assertEquals(0, getDataset().getItemCount(0));
        verify(target).getPixelPos(any(GeoPos.class), isNull());
    }

    private void configureCursorSpectra() {
        when(context.isShowingCursorSpectrum()).thenReturn(true);
        when(context.getDisplayedPins()).thenReturn(new Placemark[0]);
        when(context.getImageToModelTransform(0)).thenReturn(new AffineTransform());
        when(context.getModelToImageTransform(0)).thenReturn(new AffineTransform());
    }

    private void configurePinSpectra() {
        Placemark insidePin = createPin("inside", null);
        when(insidePin.getFeature().getDefaultGeometry()).thenReturn(geometryFactory.createPoint(new Coordinate(5, 1)));
        outsidePin = createPin("outside", outside);
        when(context.getDisplayedPins()).thenReturn(new Placemark[]{insidePin, outsidePin});
        when(context.getPinColor(any(Placemark.class))).thenReturn(Color.BLUE);
        when(context.getModelToImageTransform(0)).thenReturn(AffineTransform.getScaleInstance(0.5, 0.5));
    }

    private static Placemark createPin(String label, GeoPos geoPos) {
        Placemark pin = mock(Placemark.class);
        SimpleFeature feature = mock(SimpleFeature.class);
        when(pin.getFeature()).thenReturn(feature);
        when(pin.getLabel()).thenReturn(label);
        when(pin.getGeoPos()).thenReturn(geoPos);
        return pin;
    }

    private void setCursorPosition(int x, int y) {
        updater.setPosition(x, y, 0, true);
    }

    private void updateChart() {
        updater.updateData(chart, spectra);
        updater.updateChart(chart, spectra);
    }

    private XYDataset getDataset() {
        return chart.getXYPlot().getDataset();
    }

    private DisplayableSpectrum createSpectrum(String name) {
        Band band = product.addBand(name, ProductData.TYPE_INT32);
        band.setRasterData(ProductData.createInstance(new int[]{10, 42, 20, 84}));
        band.setGeoCoding(target);
        DisplayableSpectrum spectrum = mock(DisplayableSpectrum.class);
        when(spectrum.getUnit()).thenReturn("K");
        when(spectrum.getName()).thenReturn(name);
        when(spectrum.getSelectedBands()).thenReturn(new Band[]{band});
        return spectrum;
    }
}
