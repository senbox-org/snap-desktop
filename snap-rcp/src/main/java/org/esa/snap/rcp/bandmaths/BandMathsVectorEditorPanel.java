package org.esa.snap.rcp.bandmaths;

import org.esa.snap.core.dataop.barithm.BandMathsVector;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.ActionListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;


final class BandMathsVectorEditorPanel extends JPanel {


    private final JTextField nameField = new JTextField();
    private final DefaultTableModel components = new DefaultTableModel(new Object[]{"Vector Components"}, 0);
    private final JTable table = new JTable(components);
    private final DefaultListModel<Integer> rowNumbers = new DefaultListModel<>();
    private final JButton saveButton = new JButton("Save");
    private String originalName;
    private List<String> originalComponents;


    BandMathsVectorEditorPanel() {
        super(new BorderLayout(5, 5));
        setBorder(BorderFactory.createTitledBorder("Vector definition"));

        JPanel namePanel = new JPanel(new BorderLayout(5, 0));
        JLabel nameLabel = new JLabel("Name:");
        nameLabel.setLabelFor(nameField);
        namePanel.add(nameLabel, BorderLayout.WEST);
        nameField.setName("vectorName");
        namePanel.add(nameField, BorderLayout.CENTER);
        add(namePanel, BorderLayout.NORTH);

        table.setName("vectorComponents");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setShowGrid(true);
        table.setGridColor(table.getForeground());
        table.setIntercellSpacing(new Dimension(1, 1));
        table.setRowHeight(Math.max(24, table.getRowHeight()));
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        components.addTableModelListener(event -> updateRowNumbers());

        JList<Integer> rowHeader = new JList<>(rowNumbers);
        rowHeader.setName("vectorComponentNumbers");
        rowHeader.setFixedCellWidth(32);
        rowHeader.setFixedCellHeight(table.getRowHeight());
        rowHeader.setBackground(table.getTableHeader().getBackground());
        rowHeader.setEnabled(false);
        JScrollPane componentScrollPane = new JScrollPane(table);
        componentScrollPane.setRowHeaderView(rowHeader);
        add(componentScrollPane, BorderLayout.CENTER);

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING));
        controls.add(button("Add", "addComponent", () -> {
            if (finishEditing()) {
                components.addRow(new Object[]{""});
                int row = components.getRowCount() - 1;
                table.setRowSelectionInterval(row, row);
                table.editCellAt(row, 0);

                if (table.getEditorComponent() != null) {
                    table.getEditorComponent().requestFocusInWindow();
                }
            }
        }));

        controls.add(button("Remove", "removeComponent", () -> {
            if (finishEditing() && table.getSelectedRow() >= 0) {
                components.removeRow(table.getSelectedRow());
            }
        }));

        controls.add(button("Up", "moveComponentUp", () -> moveSelected(-1)));
        controls.add(button("Down", "moveComponentDown", () -> moveSelected(1)));

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(controls, BorderLayout.WEST);
        JPanel savePanel = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        saveButton.setName("saveVector");
        savePanel.add(saveButton);
        bottom.add(savePanel, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);
        setVector(null);
    }

    void setVector(BandMathsVector vector) {
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
        }

        nameField.setText(vector == null ? "" : vector.getName());
        components.setRowCount(0);

        if (vector != null) {
            for (String expression : vector.getComponents()) {
                components.addRow(new Object[]{expression});
            }
        }

        originalName = nameField.getText();
        originalComponents = componentValues();
    }

    void addSaveListener(ActionListener listener) {
        saveButton.addActionListener(listener);
    }

    BandMathsVector getVector() {
        if (!finishEditing()) {
            throw new IllegalArgumentException("Finish editing the selected component first.");
        }

        List<String> expressions = new ArrayList<>();
        for (String value : componentValues()) {
            expressions.add(value.trim());
        }
        return new BandMathsVector(nameField.getText().trim(), expressions);
    }

    boolean isDirty() {
        return !finishEditing() || !originalName.equals(nameField.getText()) || !originalComponents.equals(componentValues());
    }

    private List<String> componentValues() {
        List<String> values = new ArrayList<>(components.getRowCount());

        for (int i = 0; i < components.getRowCount(); i++) {
            values.add(Objects.toString(components.getValueAt(i, 0), ""));
        }
        return values;
    }

    private void updateRowNumbers() {
        while (rowNumbers.size() < components.getRowCount()) {
            rowNumbers.addElement(rowNumbers.size() + 1);
        }

        while (rowNumbers.size() > components.getRowCount()) {
            rowNumbers.removeElementAt(rowNumbers.size() - 1);
        }
    }

    private void moveSelected(int offset) {
        if (!finishEditing()) {
            return;
        }

        int row = table.getSelectedRow();
        int target = row + offset;

        if (row >= 0 && target >= 0 && target < components.getRowCount()) {
            components.moveRow(row, row, target);
            table.setRowSelectionInterval(target, target);
        }
    }

    private boolean finishEditing() {
        return !table.isEditing() || table.getCellEditor().stopCellEditing();
    }

    private static JButton button(String label, String name, Runnable action) {
        JButton button = new JButton(label);
        button.setName(name);
        button.addActionListener(event -> action.run());
        return button;
    }
}
