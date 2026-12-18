package org.esa.snap.rcp.bandmaths;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.dataop.barithm.BandMathsVector;
import org.junit.Test;

import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;


public class BandMathsVectorEditorPanelTest {


    @Test
    @STTM("SNAP-4335")
    public void editsAndReordersWholeExpressions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BandMathsVectorEditorPanel panel = new BandMathsVectorEditorPanel();
            panel.setVector(new BandMathsVector("blue", List.of("B1", "avg(B2, B3)", "2.5")));
            JTable table = find(panel, "vectorComponents", JTable.class);
            assertFalse(panel.isDirty());

            table.setRowSelectionInterval(1, 1);
            find(panel, "moveComponentUp", JButton.class).doClick();
            find(panel, "vectorName", JTextField.class).setText("renamed");

            assertTrue(panel.isDirty());
            BandMathsVector vector = panel.getVector();
            assertEquals("renamed", vector.getName());
            assertEquals(List.of("avg(B2, B3)", "B1", "2.5"), vector.getComponents());

            find(panel, "moveComponentDown", JButton.class).doClick();
            assertEquals(List.of("B1", "avg(B2, B3)", "2.5"), panel.getVector().getComponents());
            panel.setVector(vector);
            assertFalse(panel.isDirty());
        });
    }

    @Test
    @STTM("SNAP-4335")
    public void rejectsEmptyNamesAndComponents() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BandMathsVectorEditorPanel panel = new BandMathsVectorEditorPanel();
            JTextField name = find(panel, "vectorName", JTextField.class);
            JTable table = find(panel, "vectorComponents", JTable.class);
            JList<?> numbers = find(panel, "vectorComponentNumbers", JList.class);
            assertEquals("Vector Components", table.getColumnName(0));
            assertEquals(0, table.getRowCount());
            assertEquals(0, numbers.getModel().getSize());
            assertThrows(IllegalArgumentException.class, panel::getVector);

            name.setText("blue");
            assertThrows(IllegalArgumentException.class, panel::getVector);
            find(panel, "addComponent", JButton.class).doClick();
            assertEquals(1, table.getRowCount());
            assertEquals(1, numbers.getModel().getSize());
            assertEquals(1, numbers.getModel().getElementAt(0));
            assertTrue(table.getShowHorizontalLines());
            table.getCellEditor().stopCellEditing();
            assertThrows(IllegalArgumentException.class, panel::getVector);
            find(panel, "addComponent", JButton.class).doClick();
            table.getCellEditor().stopCellEditing();
            table.clearSelection();
            assertEquals(2, table.getRowCount());
            assertEquals(2, numbers.getModel().getSize());
            assertEquals(2, numbers.getModel().getElementAt(1));
            assertThrows(IllegalArgumentException.class, panel::getVector);
            table.setRowSelectionInterval(1, 1);
            find(panel, "removeComponent", JButton.class).doClick();
            table.setValueAt("sqrt(B1)", 0, 0);
            assertEquals(List.of("sqrt(B1)"), panel.getVector().getComponents());

            table.setRowSelectionInterval(0, 0);
            find(panel, "removeComponent", JButton.class).doClick();
            assertEquals(0, numbers.getModel().getSize());
            assertThrows(IllegalArgumentException.class, panel::getVector);
            find(panel, "addComponent", JButton.class).doClick();
            ((JTextField) table.getEditorComponent()).setText("3.5");
            assertEquals(List.of("3.5"), panel.getVector().getComponents());
        });
    }

    @Test
    @STTM("SNAP-4335")
    public void saveButtonNotifiesItsListener() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BandMathsVectorEditorPanel panel = new BandMathsVectorEditorPanel();
            AtomicInteger saves = new AtomicInteger();
            panel.addSaveListener(event -> saves.incrementAndGet());
            find(panel, "saveVector", JButton.class).doClick();
            assertEquals(1, saves.get());
        });
    }

    private static <T extends Component> T find(Container root, String name, Class<T> type) {
        for (Component component : root.getComponents()) {
            if (name.equals(component.getName()) && type.isInstance(component)) {
                return type.cast(component);
            }

            if (component instanceof Container) {
                T child = find((Container) component, name, type);

                if (child != null) {
                    return child;
                }
            }
        }
        return null;
    }
}
