package org.esa.snap.rcp.spectrum;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.esa.snap.ui.product.spectrum.SpectrumBand;
import org.junit.Test;

import static junit.framework.TestCase.assertEquals;
import static junit.framework.TestCase.assertNotNull;
import static org.junit.Assert.assertSame;

/**
 * @author Tonio Fincke
 */
public class SpectrumTopComponentTest {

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
                SpectrumTopComponent.createSpectraFromUngroupedBands(spectrumBands, 1, 0);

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
                SpectrumTopComponent.createSpectraFromUngroupedBands(spectrumBands, 1, 0);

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
}