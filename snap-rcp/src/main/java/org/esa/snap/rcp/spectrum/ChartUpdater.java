package org.esa.snap.rcp.spectrum;

import com.bc.ceres.multilevel.MultiLevelModel;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Placemark;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.image.ImageManager;
import org.esa.snap.core.util.ProductUtils;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.axis.ValueAxis;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.xy.XYLineAndShapeRenderer;
import org.jfree.data.Range;
import org.jfree.data.xy.XYSeries;
import org.jfree.data.xy.XYSeriesCollection;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Point;

import javax.media.jai.PlanarImage;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

class ChartUpdater {

    private final static int domain_axis_index = 0;
    private final static int range_axis_index = 1;
    private final static double relativePlotInset = 0.05;

    private final ChartUpdaterContext context;
    private final Map<Placemark, Map<Band, Double>> pinToEnergies;
    private boolean showsValidCursorSpectra;
    private boolean pixelPosInRasterBounds;
    private int rasterPixelX;
    private int rasterPixelY;
    private int rasterLevel;
    private final Range[] plotBounds;
    private XYSeriesCollection dataset;
    private SamplePosition cursorPosition;

    private static final class SamplePosition {
        final Point2D modelPos;
        final GeoPos geoPos;
        final Map<Product, ProductCoverage> coverage = new IdentityHashMap<>();
        final Map<GeoCoding, PixelPos> pixels = new IdentityHashMap<>();

        SamplePosition(Point2D modelPos, GeoPos geoPos) {
            this.modelPos = modelPos;
            this.geoPos = geoPos;
        }
    }

    private enum ProductCoverage {
        COMPATIBLE, INSIDE_INTERSECTION, OUTSIDE_INTERSECTION
    }

    ChartUpdater(ChartUpdaterContext context) {
        this.context = context;
        pinToEnergies = new HashMap<>();
        plotBounds = new Range[2];
        invalidatePlotBounds();
    }

    void invalidatePlotBounds() {
        plotBounds[domain_axis_index] = null;
        plotBounds[range_axis_index] = null;
    }

    void clearPositionCaches() {
        pinToEnergies.clear();
        if (cursorPosition != null) {
            cursorPosition.coverage.clear();
            cursorPosition.pixels.clear();
        }
    }

    void setPosition(int pixelX, int pixelY, int level, boolean pixelPosInRasterBounds) {
        rasterPixelX = pixelX;
        rasterPixelY = pixelY;
        rasterLevel = level;
        this.pixelPosInRasterBounds = pixelPosInRasterBounds;
        final AffineTransform i2m = context.getImageToModelTransform(level);
        final Point2D modelPos = i2m.transform(new Point2D.Double(pixelX + 0.5, pixelY + 0.5), null);
        cursorPosition = new SamplePosition(modelPos, pixelPosInRasterBounds ? getGeoPos(modelPos) : null);
    }

    private GeoPos getGeoPos(Point2D modelPos) {
        if (modelPos == null || !context.hasCurrentView()) {
            return null;
        }
        final GeoCoding coding = context.getGeoCoding();
        if (coding == null || !coding.canGetGeoPos()) {
            return null;
        }
        final PixelPos pos = new PixelPos();
        context.getModelToImageTransform(0).transform(modelPos, pos);
        return pos.isValid() ? coding.getGeoPos(pos, null) : null;
    }

    void updateData(JFreeChart chart, List<DisplayableSpectrum> spectra) {
        dataset = new XYSeriesCollection();
        if (rasterLevel >= 0) {
            fillDatasetWithPinSeries(spectra, dataset, chart);
            fillDatasetWithCursorSeries(spectra, dataset, chart);
        }
    }

    void updateChart(JFreeChart chart, List<DisplayableSpectrum> spectra) {
        final XYPlot plot = chart.getXYPlot();
        if (!plot.getDomainAxis().isAutoRange() && !context.isDomainAxisAdjustmentIsFrozen()) {
            context.setCodeInducedAxisChange(true);
            updatePlotBounds(dataset.getDomainBounds(true), plot.getDomainAxis(), domain_axis_index);
            context.setCodeInducedAxisChange(false);
        }
        if (!plot.getRangeAxis().isAutoRange() && !context.isRangeAxisAdjustmentIsFrozen()) {
            context.setCodeInducedAxisChange(true);
            updatePlotBounds(dataset.getRangeBounds(true), plot.getRangeAxis(), range_axis_index);
            context.setCodeInducedAxisChange(false);
        }
        plot.setDataset(dataset);
        setPlotUnit(spectra, plot);
    }

    private void setPlotUnit(List<DisplayableSpectrum> spectra, XYPlot plot) {
        String unitToBeDisplayed = "";
        if (!spectra.isEmpty()) {
            unitToBeDisplayed = spectra.getFirst().getUnit();
            int i = 1;
            while (i < spectra.size() && !unitToBeDisplayed.equals(DisplayableSpectrum.MIXED_UNITS)) {
                DisplayableSpectrum displayableSpectrum = spectra.get(i);
                i++;
                if (displayableSpectrum.hasSelectedBands() && !unitToBeDisplayed.equals(displayableSpectrum.getUnit())) {
                    unitToBeDisplayed = DisplayableSpectrum.MIXED_UNITS;
                }
            }
        }
        context.setCodeInducedAxisChange(true);
        plot.getRangeAxis().setLabel(unitToBeDisplayed);
        context.setCodeInducedAxisChange(false);
    }

    private void updatePlotBounds(Range newBounds, ValueAxis axis, int index) {
        if (newBounds != null) {
            final Range axisBounds = axis.getRange();
            final Range oldBounds = plotBounds[index];
            plotBounds[index] = getNewRange(newBounds, plotBounds[index], axisBounds);
            if (oldBounds != plotBounds[index]) {
                axis.setRange(getNewPlotBounds(plotBounds[index]));
            }
        }
    }

    private Range getNewRange(Range newBounds, Range currentBounds, Range plotBounds) {
        if (currentBounds == null) {
            currentBounds = newBounds;
        } else {
            if (plotBounds.getLowerBound() > 0 && newBounds.getLowerBound() < currentBounds.getLowerBound() ||
                    newBounds.getUpperBound() > currentBounds.getUpperBound()) {
                currentBounds = new Range(Math.min(currentBounds.getLowerBound(), newBounds.getLowerBound()),
                        Math.max(currentBounds.getUpperBound(), newBounds.getUpperBound()));
            }
        }
        return currentBounds;
    }

    private Range getNewPlotBounds(Range bounds) {
        double range = bounds.getLength();
        double delta = range * relativePlotInset;
        return new Range(Math.max(0, bounds.getLowerBound() - delta),
                bounds.getUpperBound() + delta);
    }

    private void fillDatasetWithCursorSeries(List<DisplayableSpectrum> spectra, XYSeriesCollection dataset, JFreeChart chart) {
        showsValidCursorSpectra = false;
        if (cursorPosition == null || !pixelPosInRasterBounds || !context.isShowingCursorSpectrum()
                || !context.hasCurrentView()) {
            return;
        }

        for (DisplayableSpectrum spectrum : spectra) {
            final XYSeries series = new XYSeries(spectrum.getName());
            final Band[] bands = spectrum.getSelectedBands();
            if (bands.length > 0) {
                final ProductCoverage coverage = getCoverage(cursorPosition, bands[0].getProduct());
                if (coverage != ProductCoverage.OUTSIDE_INTERSECTION) {
                    for (Band band : bands) {
                        final int level = getLevel(band.getMultiLevelModel());
                        addEnergy(series, band, readEnergy(cursorPosition, coverage, band, level));
                    }
                }
            }
            showsValidCursorSpectra |= series.getItemCount() > 0;
            updateRenderer(dataset.getSeriesCount(), spectrum.getColor(), spectrum, chart);
            dataset.addSeries(series);
        }
    }

    private ProductCoverage getCoverage(SamplePosition position, Product product) {
        return position.coverage.computeIfAbsent(product, p -> determineProductCoverage(p, position.geoPos));
    }

    private ProductCoverage determineProductCoverage(Product product, GeoPos geoPos) {
        final Geometry intersection = context.getProductIntersection(product);
        if (intersection == null) {
            return ProductCoverage.COMPATIBLE;
        }
        if (geoPos != null && geoPos.isValid()) {
            final Coordinate coordinate = new Coordinate(geoPos.getLon(), geoPos.getLat());
            if (intersection.covers(intersection.getFactory().createPoint(coordinate))) {
                return ProductCoverage.INSIDE_INTERSECTION;
            }
        }
        return ProductCoverage.OUTSIDE_INTERSECTION;
    }

    private double readEnergy(SamplePosition position, ProductCoverage coverage, Band band, int level) {
        if (coverage == ProductCoverage.OUTSIDE_INTERSECTION) {
            return band.getGeophysicalNoDataValue();
        }
        final MultiLevelModel model = band.getMultiLevelModel();
        Point2D modelPos = position.modelPos;
        if (coverage == ProductCoverage.INSIDE_INTERSECTION) {
            final GeoCoding coding = band.getGeoCoding();
            if (coding == null || !coding.canGetPixelPos()) {
                return band.getGeophysicalNoDataValue();
            }
            // Keep full-resolution coordinates, including failed lookups, for this position only.
            if (!position.pixels.containsKey(coding)) {
                position.pixels.put(coding, coding.getPixelPos(position.geoPos, null));
            }
            final PixelPos pixel = position.pixels.get(coding);
            if (pixel == null || !pixel.isValid()) {
                return band.getGeophysicalNoDataValue();
            }
            if (level == 0) {
                return readSample(band, pixel.getX(), pixel.getY(), level);
            }
            modelPos = model.getImageToModelTransform(0).transform(pixel, null);
        } else if (position == cursorPosition && level == rasterLevel &&
                band.getImageToModelTransform().equals(context.getRasterImageToModelTransform())) {
            return readSample(band, rasterPixelX, rasterPixelY, level);
        }
        if (modelPos == null) {
            return band.getGeophysicalNoDataValue();
        }
        final Point2D pixel = model.getModelToImageTransform(level).transform(modelPos, null);
        return readSample(band, pixel.getX(), pixel.getY(), level);
    }

    private double readSample(Band band, double x, double y, int level) {
        if (Double.isFinite(x) && Double.isFinite(y)) {
            final int pixelX = (int) Math.floor(x);
            final int pixelY = (int) Math.floor(y);
            if (coordinatesAreInRasterBounds(band, pixelX, pixelY, level) && isPixelValid(band, pixelX, pixelY, level)) {
                return ProductUtils.getGeophysicalSampleAsDouble(band, pixelX, pixelY, level);
            }
        }
        return band.getGeophysicalNoDataValue();
    }

    private static void addEnergy(XYSeries series, Band band, double energy) {
        if (!Double.isNaN(energy) && energy != band.getGeophysicalNoDataValue()) {
            series.add(band.getSpectralWavelength(), energy);
        }
    }

    private boolean coordinatesAreInRasterBounds(RasterDataNode raster, int x, int y, int level) {
        final RenderedImage levelImage = raster.getSourceImage().getImage(level);
        return x >= 0 && y >= 0 && x < levelImage.getWidth() && y < levelImage.getHeight();
    }

    private void fillDatasetWithPinSeries(List<DisplayableSpectrum> spectra, XYSeriesCollection dataset, JFreeChart chart) {
        Placemark[] pins = context.getDisplayedPins();
        for (Placemark pin : pins) {
            List<XYSeries> pinSeries = createXYSeriesFromPin(pin, dataset.getSeriesCount(), spectra, chart);
            pinSeries.forEach(dataset::addSeries);
        }
    }

    private List<XYSeries> createXYSeriesFromPin(Placemark pin, int seriesCount, List<DisplayableSpectrum> spectra, JFreeChart chart) {
        final Map<Band, Double> energies = pinToEnergies.computeIfAbsent(pin, p -> new HashMap<>());
        SamplePosition position = null;
        List<XYSeries> pinSeries = new ArrayList<>();
        Color pinColor = context.getPinColor(pin);
        int numberOfSpectra = spectra.size();
        for (DisplayableSpectrum spectrum : spectra) {
            String seriesKey;
            if (numberOfSpectra == 1) {
                seriesKey = spectrum.getName() + "_" + pin.getLabel();
            } else {
                seriesKey = "[" + seriesCount + "]" + spectrum.getName() + "_" + pin.getLabel();
            }
            XYSeries series = new XYSeries(seriesKey);
            final Band[] spectralBands = spectrum.getSelectedBands();
            for (Band band : spectralBands) {
                Double energy = energies.get(band);
                if (energy == null) {
                    if (position == null) {
                        position = createPinPosition(pin);
                    }
                    // Pin values are exported and cached independently of the current zoom.
                    energy = readEnergy(position, getCoverage(position, band.getProduct()), band, 0);
                    energies.put(band, energy);
                }
                addEnergy(series, band, energy);
            }
            updateRenderer(seriesCount, pinColor, spectrum, chart);
            seriesCount++;
            pinSeries.add(series);
        }
        return pinSeries;
    }


    private void updateRenderer(int seriesIndex, Color seriesColor, DisplayableSpectrum spectrum, JFreeChart chart) {
        final XYLineAndShapeRenderer renderer = (XYLineAndShapeRenderer) chart.getXYPlot().getRenderer();

        final Stroke lineStyle = spectrum.getLineStyle();
        renderer.setSeriesStroke(seriesIndex, lineStyle);

        Shape symbol = spectrum.getScaledShape();
        renderer.setSeriesShape(seriesIndex, symbol);
        renderer.setSeriesShapesVisible(seriesIndex, true);

        renderer.setSeriesPaint(seriesIndex, seriesColor);
    }

    private SamplePosition createPinPosition(Placemark pin) {
        final Object geometry = pin.getFeature().getDefaultGeometry();
        final Point2D modelPos = geometry instanceof Point point && !point.isEmpty()
                ? new Point2D.Double(point.getX(), point.getY()) : null;
        final GeoPos geoPos = pin.getGeoPos();
        return new SamplePosition(modelPos, geoPos != null && geoPos.isValid() ? geoPos : getGeoPos(modelPos));
    }

    void removePinInformation(Placemark pin) {
        pinToEnergies.remove(pin);
    }

    void removeBandinformation(Band band) {
        for (Placemark pin : pinToEnergies.keySet()) {
            Map<Band, Double> bandToEnergiesMap = pinToEnergies.get(pin);
            bandToEnergiesMap.remove(band);
        }
    }

    public boolean showsValidCursorSpectra() {
        return showsValidCursorSpectra;
    }

    void removeCursorSpectraFromDataset() {
        cursorPosition = null;
        showsValidCursorSpectra = false;
        if (dataset != null) {
            int numberOfSelectedSpectra = context.getSelectedSpectrumCount();
            int numberOfPins = context.getDisplayedPins().length;
            int numberOfDisplayedGraphs = numberOfPins * numberOfSelectedSpectra;
            while (dataset.getSeriesCount() > numberOfDisplayedGraphs) {
                dataset.removeSeries(dataset.getSeriesCount() - 1);
            }
        }
    }

    public boolean isDatasetEmpty() {
        return dataset == null || dataset.getSeriesCount() == 0;
    }

    //todo code duplication with pixelinfoviewmodelupdater - move to single class - tf 20151119
    private boolean isPixelValid(RasterDataNode raster, int pixelX, int pixelY, int level) {
        if (raster.isValidMaskUsed()) {
            PlanarImage image = ImageManager.getInstance().getValidMaskImage(raster, level);
            Raster data = getRasterTile(image, pixelX, pixelY);
            return data.getSample(pixelX, pixelY, 0) != 0;
        } else {
            return true;
        }
    }

    //todo code duplication with pixelinfoviewmodelupdater - move to single class - tf 20151119
    private Raster getRasterTile(PlanarImage image, int pixelX, int pixelY) {
        final int tileX = image.XToTileX(pixelX);
        final int tileY = image.YToTileY(pixelY);
        return image.getTile(tileX, tileY);
    }

    //todo code duplication with pixelinfoviewmodelupdater - move to single class - tf 20151119
    private int getLevel(MultiLevelModel multiLevelModel) {
        if (rasterLevel < multiLevelModel.getLevelCount()) {
            return rasterLevel;
        }
        return context.getViewportLevel(multiLevelModel);
    }

    Map<Placemark, Map<Band, Double>> getPinToEnergies() {
        return pinToEnergies;
    }

    interface ChartUpdaterContext {

        boolean hasCurrentView();

        boolean isShowingCursorSpectrum();

        boolean isDomainAxisAdjustmentIsFrozen();

        boolean isRangeAxisAdjustmentIsFrozen();

        void setCodeInducedAxisChange(boolean active);

        Placemark[] getDisplayedPins();

        Color getPinColor(Placemark pin);

        int getSelectedSpectrumCount();

        Geometry getProductIntersection(Product product);

        GeoCoding getGeoCoding();

        AffineTransform getImageToModelTransform(int level);

        AffineTransform getRasterImageToModelTransform();

        AffineTransform getModelToImageTransform(int level);

        int getViewportLevel(MultiLevelModel model);
    }
}
