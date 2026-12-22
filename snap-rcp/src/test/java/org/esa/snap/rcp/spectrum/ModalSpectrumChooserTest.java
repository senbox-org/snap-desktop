package org.esa.snap.rcp.spectrum;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.esa.snap.ui.product.spectrum.SpectrumBand;
import org.esa.snap.ui.product.spectrum.SpectrumStrokeProvider;
import org.junit.Test;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ModalSpectrumChooserTest {

    @Test
    @STTM("SNAP-4235")
    public void tenCollapsedSpectraFitWithoutScrollBars() throws Exception {
        org.junit.Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(() -> {
            DisplayableSpectrum[] spectra = new DisplayableSpectrum[10];
            for (int i = 0; i < spectra.length; i++) {
                spectra[i] = createSpectrum(true);
                spectra[i].setLineStyle(SpectrumStrokeProvider.getStroke(0));
            }
            ModalSpectrumChooser chooser = new ModalSpectrumChooser(null, spectra);
            JDialog dialog = chooser.getJDialog();
            try {
                dialog.pack();
                JScrollPane pane = (JScrollPane) ((JPanel) chooser.getContent()).getComponent(0);
                Dimension available = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().getSize();
                assertTrue(dialog.getWidth() <= available.width * 0.8);
                assertTrue(dialog.getHeight() <= available.height * 0.8);
                Dimension natural = pane.getPreferredSize();
                if (natural.width <= pane.getWidth() && natural.height <= pane.getHeight()) {
                    assertFalse(pane.getVerticalScrollBar().isVisible());
                    assertFalse(pane.getHorizontalScrollBar().isVisible());
                } else {
                    assertTrue(dialog.getWidth() == (int) (available.width * 0.8)
                            || dialog.getHeight() == (int) (available.height * 0.8));
                }
            } finally {
                dialog.dispose();
            }
        });
    }

    @Test
    @STTM("SNAP-4235")
    public void keepsPreferredSizeWhenContentFits() {
        Dimension available = new Dimension(1000, 800);
        assertEquals(new Dimension(560, 145), ModalSpectrumChooser.calculatePreferredSize(
                new Dimension(560, 145), available, 17, 15));
        assertEquals(new Dimension(800, 640), ModalSpectrumChooser.calculatePreferredSize(
                new Dimension(800, 640), available, 17, 15));
    }

    @Test
    @STTM("SNAP-4235")
    public void limitsHeightAndReservesSpaceForVerticalScrollBar() {
        assertEquals(new Dimension(617, 640), ModalSpectrumChooser.calculatePreferredSize(
                new Dimension(600, 3000), new Dimension(1000, 800), 17, 15));
    }

    @Test
    @STTM("SNAP-4235")
    public void limitsWidthAndReservesSpaceForHorizontalScrollBar() {
        assertEquals(new Dimension(800, 415), ModalSpectrumChooser.calculatePreferredSize(
                new Dimension(1200, 400), new Dimension(1000, 800), 17, 15));
    }

    @Test
    @STTM("SNAP-4235")
    public void limitsBothDimensionsEvenWhenScrollBarsNeedExtraSpace() {
        Dimension available = new Dimension(1000, 800);
        assertEquals(new Dimension(800, 640), ModalSpectrumChooser.calculatePreferredSize(
                new Dimension(790, 1000), available, 17, 15));
        assertEquals(new Dimension(800, 640), ModalSpectrumChooser.calculatePreferredSize(
                new Dimension(1200, 630), available, 17, 15));
    }

    @Test
    @STTM("SNAP-4235")
    public void testCreateClonePreservesSpectrumStateAndBandReferences() {
        Band selectedBand = new Band("red", ProductData.TYPE_FLOAT32, 1, 1);
        Band unselectedBand = new Band("green", ProductData.TYPE_FLOAT32, 1, 1);
        selectedBand.setUnit("reflectance");
        unselectedBand.setUnit("reflectance");

        SpectrumBand[] bands = {
                new SpectrumBand(selectedBand, true),
                new SpectrumBand(unselectedBand, false)
        };
        DisplayableSpectrum spectrum = new DisplayableSpectrum("Visible", bands, 2);
        spectrum.setSelected(false);
        spectrum.setColor(Color.BLUE);
        spectrum.setLineStyle(new BasicStroke(2.0f));
        spectrum.setSymbolSize(4);
        DisplayableSpectrum otherSpectrum = new DisplayableSpectrum("Infrared", 1);
        DisplayableSpectrum[] originals = {spectrum, null, otherSpectrum};

        DisplayableSpectrum[] clones = ModalSpectrumChooser.createClone(originals);

        assertNotSame(originals, clones);
        assertEquals(originals.length, clones.length);
        assertNull(clones[1]);
        assertNotSame(otherSpectrum, clones[2]);
        assertEquals(otherSpectrum.getName(), clones[2].getName());

        DisplayableSpectrum clone = clones[0];
        assertNotSame(spectrum, clone);
        assertEquals(spectrum.getName(), clone.getName());
        assertEquals(spectrum.getColor(), clone.getColor());
        assertEquals(spectrum.getLineStyle(), clone.getLineStyle());
        assertEquals(spectrum.getSymbolIndex(), clone.getSymbolIndex());
        assertEquals(spectrum.getSymbolSize(), clone.getSymbolSize());
        assertEquals(spectrum.getUnit(), clone.getUnit());
        assertFalse(clone.isSelected());

        Band[] clonedBands = clone.getSpectralBands();
        assertEquals(2, clonedBands.length);
        assertSame(selectedBand, clonedBands[0]);
        assertSame(unselectedBand, clonedBands[1]);
        assertTrue(clone.isBandSelected(0));
        assertFalse(clone.isBandSelected(1));

        clone.setSelected(true);
        clone.setBandSelected(0, false);
        clone.setBandSelected(1, true);

        assertFalse(spectrum.isSelected());
        assertTrue(spectrum.isBandSelected(0));
        assertFalse(spectrum.isBandSelected(1));
    }

    @Test
    @STTM("SNAP-4235")
    public void testCreateCloneOfEmptyArray() {
        DisplayableSpectrum[] originals = {};

        DisplayableSpectrum[] clones = ModalSpectrumChooser.createClone(originals);

        assertNotSame(originals, clones);
        assertEquals(0, clones.length);
    }

    @Test
    @STTM("SNAP-4235")
    public void createLabelButton() {
        final JButton looksLikeALabelButton = ModalSpectrumChooser.createLabelButton("SomeText");
        assertEquals("SomeText", looksLikeALabelButton.getText());
        assertEquals(false, looksLikeALabelButton.isBorderPainted());
        assertEquals(false, looksLikeALabelButton.isContentAreaFilled());
        assertEquals(false, looksLikeALabelButton.isOpaque());
    }

    @Test
    @STTM("SNAP-4235")
    public void testUpdateEnabledState() {
        final JButton selectAll = new JButton("select all");
        final JButton selectNone = new JButton("select none");

        // Case 1
        // All bands are selected
        ModalSpectrumChooser.updateEnabledState(selectAll, selectNone, 4, 4);
        assertEquals(false, selectAll.isEnabled());
        assertEquals(true, selectNone.isEnabled());

        // Case 2
        // No bands are selected
        ModalSpectrumChooser.updateEnabledState(selectAll, selectNone, 4, 0);
        assertEquals(true, selectAll.isEnabled());
        assertEquals(false, selectNone.isEnabled());

        // Case 3
        // Some bands are selected
        ModalSpectrumChooser.updateEnabledState(selectAll, selectNone, 4, 2);
        assertEquals(true, selectAll.isEnabled());
        assertEquals(true, selectNone.isEnabled());
    }

    @Test
    @STTM("SNAP-4235")
    public void selectingSpectrumSelectsAllBandsOnlyOnTheDialogCopy() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DisplayableSpectrum original = createSpectrum(false);
            DisplayableSpectrum copy = ModalSpectrumChooser.createClone(new DisplayableSpectrum[]{original})[0];
            JCheckBox checkBox = new JCheckBox();
            JButton all = new JButton();
            JButton none = new JButton();
            DefaultTableModel model = ModalSpectrumChooser.createBandTableModel(copy, checkBox, all, none);

            assertFalse(copy.hasSelectedBands());
            checkBox.doClick(0);

            assertTrue(copy.isSelected());
            assertEquals(2, copy.getSelectedBands().length);
            assertEquals(Boolean.TRUE, model.getValueAt(0, 0));
            assertEquals(Boolean.TRUE, model.getValueAt(1, 0));
            assertFalse(all.isEnabled());
            assertTrue(none.isEnabled());
            assertFalse(original.isSelected());
            assertFalse(original.hasSelectedBands());

            none.doClick(0);
            assertTrue(copy.isSelected());
            assertFalse(copy.hasSelectedBands());
            assertTrue(all.isEnabled());
            assertFalse(none.isEnabled());
            checkBox.doClick(0);
            assertFalse(copy.hasSelectedBands());
            all.doClick(0);
            assertEquals(2, copy.getSelectedBands().length);
        });
    }

    @Test
    @STTM("SNAP-4235")
    public void togglingSpectrumPreservesPartialSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DisplayableSpectrum spectrum = createSpectrum(true);
            JCheckBox checkBox = new JCheckBox();
            DefaultTableModel model = ModalSpectrumChooser.createBandTableModel(
                    spectrum, checkBox, new JButton(), new JButton());
            checkBox.doClick(0);
            assertTrue(spectrum.isSelected());
            assertTrue(spectrum.isBandSelected(0));
            assertFalse(spectrum.isBandSelected(1));
            checkBox.doClick(0);
            assertFalse(spectrum.isSelected());
            assertTrue(spectrum.isBandSelected(0));
            assertFalse(spectrum.isBandSelected(1));
            assertEquals(Boolean.TRUE, model.getValueAt(0, 0));
            assertEquals(Boolean.FALSE, model.getValueAt(1, 0));
        });
    }

    private static DisplayableSpectrum createSpectrum(boolean firstSelected) {
        DisplayableSpectrum spectrum = new DisplayableSpectrum("Visible", 1);
        spectrum.addBand(new SpectrumBand(new Band("red", ProductData.TYPE_FLOAT32, 1, 1), firstSelected));
        spectrum.addBand(new SpectrumBand(new Band("green", ProductData.TYPE_FLOAT32, 1, 1), false));
        spectrum.setSelected(false);
        return spectrum;
    }
}
