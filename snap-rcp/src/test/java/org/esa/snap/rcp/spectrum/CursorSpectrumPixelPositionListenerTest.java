package org.esa.snap.rcp.spectrum;

import com.bc.ceres.annotation.STTM;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.awt.event.MouseEvent;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.*;

public class CursorSpectrumPixelPositionListenerTest {

    @Test
    @STTM("SNAP-4235")
    public void changesAnnotationsOnEdtWhileReadingSamplesInBackground() throws Exception {
        SpectrumTopComponent component = mock(SpectrumTopComponent.class);
        when(component.isVisible()).thenReturn(true);
        when(component.isShowingCursorSpectrum()).thenReturn(true);
        CountDownLatch shown = new CountDownLatch(1);
        CountDownLatch updated = new CountDownLatch(1);
        AtomicBoolean shownOnEdt = new AtomicBoolean();
        AtomicBoolean clearedOnEdt = new AtomicBoolean();
        AtomicBoolean readInBackground = new AtomicBoolean();
        doAnswer(call -> {
            shownOnEdt.set(SwingUtilities.isEventDispatchThread());
            shown.countDown();
            return null;
        }).when(component).setPrepareForUpdateMessage();
        doAnswer(call -> {
            readInBackground.set(!SwingUtilities.isEventDispatchThread());
            shown.await(5, TimeUnit.SECONDS);
            return null;
        }).when(component).updateData(1, 2, 0, true);
        doAnswer(call -> {
            clearedOnEdt.set(SwingUtilities.isEventDispatchThread());
            return null;
        }).when(component).clearPrepareForUpdateMessage();
        doAnswer(call -> {
            updated.countDown();
            return null;
        }).when(component).updateChart(false);

        CursorSpectrumPixelPositionListener listener = new CursorSpectrumPixelPositionListener(component);
        MouseEvent event = mock(MouseEvent.class);
        SwingUtilities.invokeAndWait(() -> listener.pixelPosChanged(null, 1, 2, 0, true, event));
        assertTrue(updated.await(10, TimeUnit.SECONDS));
        assertTrue(shownOnEdt.get());
        assertTrue(clearedOnEdt.get());
        assertTrue(readInBackground.get());
    }
}
