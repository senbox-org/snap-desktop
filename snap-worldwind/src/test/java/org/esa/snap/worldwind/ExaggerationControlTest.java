package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.SceneController;
import org.junit.Test;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ExaggerationControlTest {

    static <T extends Component> T find(final Container container, final Class<T> type) {
        for (Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                return type.cast(component);
            }
            if (component instanceof Container) {
                final T found = find((Container) component, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    @STTM("SNAP-4380")
    public void testClampAndSliderMapping() throws Exception {
        final SceneController sceneController = mock(SceneController.class);
        when(sceneController.getVerticalExaggeration()).thenReturn(1.0);
        final AtomicInteger redraws = new AtomicInteger();
        final ExaggerationControl control = new ExaggerationControl(sceneController, redraws::incrementAndGet);
        // SNAP's default, not WorldWind's 1.0, applied to the globe as soon as the control exists
        assertEquals(ExaggerationControl.DEFAULT, control.get(), 0);
        assertEquals(3.0, control.get(), 0);
        verify(sceneController).setVerticalExaggeration(3.0);

        SwingUtilities.invokeAndWait(() -> {
            control.set(12);
            assertEquals(ExaggerationControl.MAX, control.get(), 0);
            assertEquals(10.0, control.get(), 0);
            verify(sceneController).setVerticalExaggeration(10.0);
            assertTrue(redraws.get() > 0);

            control.set(-3);
            assertEquals(ExaggerationControl.MIN, control.get(), 0);

            control.set(1.0);
            final JPanel panel = control.createPanel();
            final JSlider slider = find(panel, JSlider.class);
            final JLabel label = find(panel, JLabel.class);
            assertNotNull(slider);
            assertNotNull(label);
            assertEquals(0, slider.getMinimum());
            assertEquals(100, slider.getMaximum());
            assertEquals(10, slider.getValue());
            assertEquals("Vertical exaggeration 1.0×", label.getText());

            slider.setValue(15);
            assertEquals(1.5, control.get(), 1e-9);
            verify(sceneController).setVerticalExaggeration(1.5);
            assertEquals("Vertical exaggeration 1.5×", label.getText());

            // set from elsewhere (the terrain notice) moves the slider
            control.set(0);
            assertEquals(0, slider.getValue());
            assertEquals("Vertical exaggeration 0.0×", label.getText());
        });
    }
}
