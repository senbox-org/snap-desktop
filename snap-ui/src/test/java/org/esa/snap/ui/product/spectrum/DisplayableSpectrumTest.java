package org.esa.snap.ui.product.spectrum;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ProductData;
import org.junit.Test;

import java.awt.Color;

import static org.junit.Assert.*;

/**
 * Created by E1001827 on 21.2.2014.
 */
public class DisplayableSpectrumTest {

    @Test
    public void testNewDisplayableSpectrumIsSetupCorrectly() {
        String spectrumName = "name";
        DisplayableSpectrum displayableSpectrum = new DisplayableSpectrum(spectrumName, 1);

        assertEquals(spectrumName, displayableSpectrum.getName());
        assertEquals(DisplayableSpectrum.NO_UNIT, displayableSpectrum.getUnit());
        assertEquals(Color.BLACK, displayableSpectrum.getColor());
        assertNull(displayableSpectrum.getLineStyle());
        assertEquals(SpectrumShapeProvider.DEFAULT_SCALE_GRADE, displayableSpectrum.getSymbolSize());
        assertEquals(SpectrumShapeProvider.getScaledShape(1, SpectrumShapeProvider.DEFAULT_SCALE_GRADE),
                displayableSpectrum.getScaledShape());
        assertEquals(1, displayableSpectrum.getSymbolIndex());
        assertTrue(displayableSpectrum.isSelected());
        assertFalse(displayableSpectrum.isRemainingBandsSpectrum());
        assertFalse(displayableSpectrum.hasBands());
        assertEquals(0, displayableSpectrum.getSpectralBands().length);
        assertEquals(0, displayableSpectrum.getSelectedBands().length);
    }

    @Test
    @STTM("SNAP-4235")
    public void testNewDisplayableSpectrumIsSetUpCorrectlyWithBands() {
        String spectrumName = "name";
        SpectrumBand[] spectralBands = new SpectrumBand[2];
        for (int i = 0; i < spectralBands.length; i++) {
            Band band = createBand(i);
            band.setUnit("unit");
            spectralBands[i] = new SpectrumBand(band, i % 2 == 0);
        }
        DisplayableSpectrum displayableSpectrum = new DisplayableSpectrum(spectrumName, spectralBands, 1);

        assertEquals(spectrumName, displayableSpectrum.getName());
        assertEquals("unit", displayableSpectrum.getUnit());
        assertTrue(displayableSpectrum.hasBands());
        assertEquals(2, displayableSpectrum.getSpectralBands().length);
        assertEquals(1, displayableSpectrum.getSelectedBands().length);
        assertEquals(true, displayableSpectrum.isBandSelected(0));
        assertEquals(false, displayableSpectrum.isBandSelected(1));
    }

    @Test
    @STTM("SNAP-4235")
    public void testDisplayableSpectrumWithBandsIsClonedCorrectly() {
        String spectrumName = "name";
        SpectrumBand[] spectralBands = new SpectrumBand[2];
        for (int i = 0; i < spectralBands.length; i++) {
            Band band = createBand(i);
            band.setUnit("unit");
            spectralBands[i] = new SpectrumBand(band, i % 2 == 0);
        }
        DisplayableSpectrum source = new DisplayableSpectrum(spectrumName, spectralBands, 1);

        final DisplayableSpectrum clone = DisplayableSpectrum.createClone(source);

        assertNotSame(source, clone);
        assertEquals(source.getName(), clone.getName());
        assertEquals(source.getUnit(), clone.getUnit());
        assertEquals(source.hasBands(), clone.hasBands());
        assertArrayEquals(source.getSpectralBands(), clone.getSpectralBands());
        assertArrayEquals(source.getSelectedBands(), clone.getSelectedBands());
        assertEquals(source.isBandSelected(0), clone.isBandSelected(0));
        assertEquals(source.isBandSelected(1), clone.isBandSelected(1));
    }

    @Test
    public void testBandsAreAddedCorrectlyToDisplayableSpectrum() {
        String spectrumName = "name";
        DisplayableSpectrum displayableSpectrum = new DisplayableSpectrum(spectrumName, 1);
        SpectrumBand[] bands = new SpectrumBand[3];
        for (int i = 0; i < bands.length; i++) {
            Band band = createBand(i);
            band.setUnit("unit" + i);
            bands[i] = new SpectrumBand(band, i % 2 == 0);
            displayableSpectrum.addBand(bands[i]);
        }

        assertEquals(spectrumName, displayableSpectrum.getName());
        assertEquals(DisplayableSpectrum.MIXED_UNITS, displayableSpectrum.getUnit());
        assertTrue(displayableSpectrum.hasBands());
        assertEquals(3, displayableSpectrum.getSpectralBands().length);
        assertEquals(bands[0].getOriginalBand(), displayableSpectrum.getSpectralBands()[0]);
        assertEquals(bands[1].getOriginalBand(), displayableSpectrum.getSpectralBands()[1]);
        assertEquals(bands[2].getOriginalBand(), displayableSpectrum.getSpectralBands()[2]);
        assertEquals(2, displayableSpectrum.getSelectedBands().length);
        assertEquals(bands[0].getOriginalBand(), displayableSpectrum.getSpectralBands()[0]);
        assertEquals(bands[2].getOriginalBand(), displayableSpectrum.getSpectralBands()[2]);
        assertTrue(displayableSpectrum.isBandSelected(0));
        assertFalse(displayableSpectrum.isBandSelected(1));
        assertTrue(displayableSpectrum.isBandSelected(2));
    }

    @Test
    public void testColor() {
        DisplayableSpectrum displayableSpectrum = new DisplayableSpectrum("name", 1);
        assertEquals(Color.BLACK, displayableSpectrum.getColor());
        displayableSpectrum.setColor(Color.RED);
        assertEquals(Color.RED, displayableSpectrum.getColor());
    }

    private Band createBand(int number) {
        return new Band("name" + number, ProductData.TYPE_INT8, 1, 1);
    }
}
