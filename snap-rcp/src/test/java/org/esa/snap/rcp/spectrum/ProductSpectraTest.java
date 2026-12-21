package org.esa.snap.rcp.spectrum;

import com.bc.ceres.annotation.STTM;
import eu.esa.snap.core.datamodel.group.BandGroup;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.FlagCoding;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.esa.snap.ui.product.spectrum.SpectrumBand;
import org.junit.Test;

import java.awt.BasicStroke;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author Sabine Embacher
 */
public class ProductSpectraTest {

    @Test
    @STTM("SNAP-4235")
    public void testCreateSpectraFromUngroupedBands_noUnits() {
        final Product product = new Product("test", "test", 1, 1);
        final String prefix = "[" + product.getRefNo() + "]";
        final Band band_1 = product.addBand("cfsvbzt", ProductData.TYPE_INT8);
        final Band band_2 = product.addBand("cgvg", ProductData.TYPE_INT8);
        final Band band_3 = product.addBand("hbhn", ProductData.TYPE_INT8);
        final Band band_4 = product.addBand("nhbjz", ProductData.TYPE_INT8);
        final Band band_5 = product.addBand("tjbu", ProductData.TYPE_INT8);
        SpectrumBand[] spectrumBands = {
                new SpectrumBand(band_1, false),
                new SpectrumBand(band_2, false),
                new SpectrumBand(band_3, false),
                new SpectrumBand(band_4, false),
                new SpectrumBand(band_5, false)
        };

        final DisplayableSpectrum[] spectraFromUngroupedBands =
                ProductSpectra.createSpectraFromUngroupedBands(spectrumBands, 1, 0);

        assertNotNull(spectraFromUngroupedBands);
        assertEquals(1, spectraFromUngroupedBands.length);
        final Band[] spectralBands = spectraFromUngroupedBands[0].getSpectralBands();
        assertEquals(prefix + DisplayableSpectrum.DEFAULT_SPECTRUM_NAME, spectraFromUngroupedBands[0].getName());
        assertEquals(5, spectralBands.length);
        assertSame(band_1, spectralBands[0]);
        assertSame(band_2, spectralBands[1]);
        assertSame(band_3, spectralBands[2]);
        assertSame(band_4, spectralBands[3]);
        assertSame(band_5, spectralBands[4]);
    }

    @Test
    @STTM("SNAP-4235")
    public void testCreateSpectraFromUngroupedBands() {
        final Product product = new Product("test", "test", 1, 1);
        final String prefix = "[" + product.getRefNo() + "]";
        final Band band_1 = product.addBand("cfsvbzt", ProductData.TYPE_INT8);
        final Band band_2 = product.addBand("cgvg", ProductData.TYPE_INT8);
        final Band band_3 = product.addBand("hbhn", ProductData.TYPE_INT8);
        final Band band_4 = product.addBand("nhbjz", ProductData.TYPE_INT8);
        final Band band_5 = product.addBand("tjbu", ProductData.TYPE_INT8);
        final Band band_6 = product.addBand("fgzvf", ProductData.TYPE_INT8);

        // 0
        band_1.setUnit("dvgf");
        band_4.setUnit("dvgf");
        // 1
        band_2.setUnit("bzhui");
        // 2
        band_3.setUnit("drstf");
        band_6.setUnit("drstf");
        // 3
        // no unit for band_5

        SpectrumBand[] spectrumBands = {
                new SpectrumBand(band_1, false),
                new SpectrumBand(band_2, false),
                new SpectrumBand(band_3, false),
                new SpectrumBand(band_4, false),
                new SpectrumBand(band_5, false),
                new SpectrumBand(band_6, false)
        };

        final DisplayableSpectrum[] spectraFromUngroupedBands =
                ProductSpectra.createSpectraFromUngroupedBands(spectrumBands, 1, 0);

        assertNotNull(spectraFromUngroupedBands);
        assertEquals(4, spectraFromUngroupedBands.length);
        // 0
        assertEquals(prefix + "Bands measured in dvgf", spectraFromUngroupedBands[0].getName());
        assertEquals(2, spectraFromUngroupedBands[0].getSpectralBands().length);
        assertSame(band_1, spectraFromUngroupedBands[0].getSpectralBands()[0]);
        assertSame(band_4, spectraFromUngroupedBands[0].getSpectralBands()[1]);
        // 1
        assertEquals(prefix + "Bands measured in bzhui", spectraFromUngroupedBands[1].getName());
        assertEquals(1, spectraFromUngroupedBands[1].getSpectralBands().length);
        assertSame(band_2, spectraFromUngroupedBands[1].getSpectralBands()[0]);
        // 2
        assertEquals(prefix + "Bands measured in drstf", spectraFromUngroupedBands[2].getName());
        assertEquals(2, spectraFromUngroupedBands[2].getSpectralBands().length);
        assertSame(band_3, spectraFromUngroupedBands[2].getSpectralBands()[0]);
        assertSame(band_6, spectraFromUngroupedBands[2].getSpectralBands()[1]);
        // 3
        assertEquals(prefix + DisplayableSpectrum.REMAINING_BANDS_NAME, spectraFromUngroupedBands[3].getName());
        assertEquals(1, spectraFromUngroupedBands[3].getSpectralBands().length);
        assertSame(band_5, spectraFromUngroupedBands[3].getSpectralBands()[0]);
    }

    @Test
    @STTM("SNAP-4235")
    public void reconcileBandsTracksEligibilityAndKeepsExistingWrappers() {
        Product product = new Product("test", "test", 1, 1);
        Band first = product.addBand("first", ProductData.TYPE_INT16);
        Band second = product.addBand("second", ProductData.TYPE_INT16);
        second.setSpectralWavelength(500);
        List<SpectrumBand> bands = new ArrayList<>();
        ProductSpectra.reconcileBands(product, bands);
        SpectrumBand retained = bands.get(0);
        retained.setSelected(false);

        first.setSpectralWavelength(400);
        ProductSpectra.reconcileBands(product, bands);
        assertEquals(2, bands.size());
        assertSame(first, bands.get(0).getOriginalBand());
        assertSame(retained, bands.get(1));
        assertFalse(retained.isSelected());

        first.setSpectralWavelength(0);
        second.setSampleCoding(new FlagCoding("flags"));
        ProductSpectra.reconcileBands(product, bands);
        assertTrue(bands.isEmpty());
        second.setSampleCoding(null);
        ProductSpectra.reconcileBands(product, bands);
        assertEquals(1, bands.size());
        product.removeBand(second);
        ProductSpectra.reconcileBands(product, bands);
        assertTrue(bands.isEmpty());
    }

    @Test
    @STTM("SNAP-4235")
    public void emptySpectrumIsHiddenAndReusedWhenAnotherBandAppears() {
        Product product = new Product("test", "test", 1, 1);
        ProductSpectra spectra = new ProductSpectra(product);
        Band first = product.addBand("first", ProductData.TYPE_INT16);
        first.setSpectralWavelength(400);
        spectra.update(new BandGroup[0], null, true);
        DisplayableSpectrum original = spectra.getSpectra().get(0);
        DisplayableSpectrum edited = DisplayableSpectrum.createClone(original);
        edited.setColor(Color.RED);
        edited.setSymbolSize(4);
        edited.setSymbolIndex(3);
        edited.setLineStyle(new BasicStroke(2));
        ProductSpectra.applySettings(original, edited);
        assertSame(original, spectra.getSelectedSpectra().get(0));

        product.removeBand(first);
        spectra.update(new BandGroup[0], null, true);
        assertFalse(original.hasBands());
        assertTrue(spectra.getSpectra().isEmpty());
        assertTrue(spectra.getSelectedSpectra().isEmpty());

        Band second = product.addBand("second", ProductData.TYPE_INT16);
        second.setSpectralWavelength(500);
        spectra.update(new BandGroup[0], null, true);
        assertSame(original, spectra.getSelectedSpectra().get(0));
        assertSame(second, original.getSpectralBands()[0]);
        assertEquals(edited.getColor(), original.getColor());
        assertEquals(edited.getSymbolSize(), original.getSymbolSize());
        assertEquals(edited.getSymbolIndex(), original.getSymbolIndex());
        assertSame(edited.getLineStyle(), original.getLineStyle());
    }

    @Test
    @STTM("SNAP-4235")
    public void temporarilyEmptyGroupKeepsItsOwnBandAndSpectrumSelection() {
        Product product = new Product("test", "test", 1, 1);
        Band band = product.addBand("first", ProductData.TYPE_INT16);
        band.setSpectralWavelength(400);
        ProductSpectra spectra = new ProductSpectra(product);
        spectra.update(new BandGroup[0], null, true);
        DisplayableSpectrum original = spectra.getSpectra().get(0);
        original.setSelected(false);
        original.setBandSelected(0, false);

        band.setUnit("nm");
        spectra.update(new BandGroup[0], null, true);
        assertFalse(original.hasBands());
        DisplayableSpectrum measured = spectra.getSelectedSpectra().get(0);
        assertTrue(measured.isBandSelected(0));

        band.setUnit(null);
        spectra.update(new BandGroup[0], null, true);
        assertFalse(measured.hasBands());
        assertSame(original, spectra.getSpectra().get(0));
        assertFalse(original.isSelected());
        assertFalse(original.isBandSelected(0));
        assertTrue(spectra.getSelectedSpectra().isEmpty());
    }

    @Test
    @STTM("SNAP-4235")
    public void autoGroupingSelectsRasterGroupAndKeepsRemainingBandsByUnit() {
        Product product = new Product("test", "test", 1, 1);
        product.setAutoGrouping("red:green:unused");
        Band green = addBand(product, "green_1");
        Band red = addBand(product, "red_1");
        Band first = addBand(product, "first");
        Band second = addBand(product, "second");
        first.setUnit("nm");
        second.setUnit("nm");
        Band unitless = addBand(product, "other");

        ProductSpectra spectra = new ProductSpectra(product);
        spectra.update(new BandGroup[0], green.getName(), true);

        List<DisplayableSpectrum> groups = spectra.getSpectra();
        assertEquals(4, groups.size());
        assertArrayEquals(new Band[]{red}, groups.get(0).getSpectralBands());
        assertArrayEquals(new Band[]{green}, groups.get(1).getSpectralBands());
        assertArrayEquals(new Band[]{first, second}, groups.get(2).getSpectralBands());
        assertArrayEquals(new Band[]{unitless}, groups.get(3).getSpectralBands());
        assertFalse(groups.get(0).isSelected());
        assertTrue(groups.get(1).isSelected());
    }

    @Test
    @STTM("SNAP-4235")
    public void userAndAutoGroupsWithSameNameKeepIndependentSettings() {
        Product product = new Product("test", "test", 1, 1);
        product.setAutoGrouping("red:green");
        Band red = addBand(product, "red_1");
        Band green = addBand(product, "green_1");
        BandGroup user = mock(BandGroup.class);
        when(user.getName()).thenReturn("red");
        when(user.getMatchingBandNames(product)).thenReturn(new String[]{green.getName(), red.getName()});
        ProductSpectra spectra = new ProductSpectra(product);
        spectra.update(new BandGroup[]{user}, red.getName(), true);
        DisplayableSpectrum custom = spectra.getSpectra().get(0);
        DisplayableSpectrum automatic = spectra.getSpectra().get(1);
        assertEquals(custom.getName(), automatic.getName());
        assertArrayEquals(new Band[]{green, red}, custom.getSpectralBands());
        custom.setSelected(true);
        custom.setBandSelected(1, false);
        custom.setColor(Color.BLUE);
        automatic.setSelected(false);

        spectra.update(new BandGroup[]{user}, red.getName(), true);

        assertEquals(List.of(custom), spectra.getSelectedSpectra());
        assertSame(automatic, spectra.getSpectra().get(1));
        assertEquals(Color.BLUE, custom.getColor());
        assertArrayEquals(new Band[]{green}, custom.getSelectedBands());
        assertArrayEquals(new Band[]{red}, automatic.getSelectedBands());
    }

    @Test
    public void selectedSpectrumWithNoSelectedBandsRemainsVisibleUntilEmpty() {
        Product product = new Product("test", "test", 1, 1);
        Band band = addBand(product, "red");
        ProductSpectra spectra = new ProductSpectra(product);
        spectra.update(new BandGroup[0], null, true);
        DisplayableSpectrum spectrum = spectra.getSpectra().get(0);
        spectrum.setSelected(true);
        spectrum.setBandSelected(0, false);
        assertEquals(List.of(spectrum), spectra.getSelectedSpectra());

        product.removeBand(band);
        spectra.update(new BandGroup[0], null, true);
        assertTrue(spectra.getSpectra().isEmpty());
        assertTrue(spectra.getSelectedSpectra().isEmpty());
    }

    @Test
    public void onlyPrimaryProductGetsAnInitialFallbackSelection() {
        Product product = new Product("test", "test", 1, 1);
        product.setAutoGrouping("red:green");
        addBand(product, "red_1");
        addBand(product, "green_1");
        ProductSpectra primary = new ProductSpectra(product);
        ProductSpectra secondary = new ProductSpectra(product);
        primary.update(new BandGroup[0], null, true);
        secondary.update(new BandGroup[0], null, false);
        assertEquals(List.of(primary.getSpectra().get(0)), primary.getSelectedSpectra());
        assertTrue(secondary.getSelectedSpectra().isEmpty());

        primary.getSpectra().get(0).setSelected(false);
        primary.update(new BandGroup[0], null, true);
        assertTrue(primary.getSelectedSpectra().isEmpty());
    }

    @Test
    public void applySettingsMatchesBandsByIdentityAndLeavesNewBandsUntouched() {
        Product product = new Product("test", "test", 1, 1);
        Band red = addBand(product, "red");
        Band green = addBand(product, "green");
        Band blue = addBand(product, "blue");
        DisplayableSpectrum edited = new DisplayableSpectrum("test", 1);
        edited.addBand(new SpectrumBand(red, false));
        edited.addBand(new SpectrumBand(green, true));
        DisplayableSpectrum target = new DisplayableSpectrum("test", 0);
        target.addBand(new SpectrumBand(green, false));
        target.addBand(new SpectrumBand(red, true));
        target.addBand(new SpectrumBand(blue, false));

        ProductSpectra.applySettings(target, edited);

        assertArrayEquals(new Band[]{green}, target.getSelectedBands());
    }

    private static Band addBand(Product product, String name) {
        Band band = product.addBand(name, ProductData.TYPE_INT16);
        band.setSpectralWavelength(500);
        return band;
    }
}
