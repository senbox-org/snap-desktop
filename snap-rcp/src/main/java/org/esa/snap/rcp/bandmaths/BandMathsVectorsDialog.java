package org.esa.snap.rcp.bandmaths;

import org.esa.snap.core.dataop.barithm.BandMathsVector;
import org.esa.snap.rcp.actions.help.HelpAction;
import org.esa.snap.ui.ModelessDialog;
import org.openide.util.HelpCtx;

import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.io.IOException;
import java.util.List;


final class BandMathsVectorsDialog extends ModelessDialog {


    private static final String HELP_ID = "bandMathVectors";


    private final BandMathsVectorController controller;
    private final DefaultListModel<String> names = new DefaultListModel<>();
    private final JList<String> vectorList = new JList<>(names);
    private final BandMathsVectorEditorPanel editor = new BandMathsVectorEditorPanel();
    private final JButton deleteButton = new JButton("Delete");
    private String selectedName;
    private boolean updatingSelection;


    BandMathsVectorsDialog(Window parent, BandMathsVectorController controller) {
        super(parent, "Band Math Vectors", ID_CLOSE, HELP_ID);
        this.controller = controller;

        editor.addSaveListener(event -> saveVector());
        setContent(createContent());
        setResizable(true);
        refreshList(null);
    }

    private JPanel createContent() {
        vectorList.setName("savedVectors");
        vectorList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        vectorList.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && !updatingSelection) {
                selectVector(vectorList.getSelectedValue());
            }
        });

        JPanel listPanel = new JPanel(new BorderLayout(5, 5));
        listPanel.setBorder(BorderFactory.createTitledBorder("Saved vectors"));
        listPanel.add(new JScrollPane(vectorList), BorderLayout.CENTER);
        JPanel listButtons = new JPanel(new FlowLayout(FlowLayout.LEADING));
        JButton newButton = new JButton("New");
        newButton.addActionListener(event -> newVector());
        listButtons.add(newButton);
        deleteButton.addActionListener(event -> deleteVector());
        listButtons.add(deleteButton);
        listPanel.add(listButtons, BorderLayout.NORTH);

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listPanel, editor);
        splitPane.setResizeWeight(0.3);
        splitPane.setPreferredSize(new Dimension(760, 420));

        JPanel content = new JPanel(new BorderLayout(5, 5));
        content.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        content.add(splitPane, BorderLayout.CENTER);
        return content;
    }

    @Override
    protected void collectButtons(List<AbstractButton> buttons) {
        JButton help = new JButton(new HelpAction(new HelpCtx(HELP_ID)));
        help.setName("bandMathVectorsHelp");
        buttons.add(help);
    }

    private void selectVector(String name) {
        if (name == null ? selectedName == null : name.equals(selectedName)) {
            return;
        }

        if (!discardChanges()) {
            updatingSelection = true;
            vectorList.setSelectedValue(selectedName, true);
            updatingSelection = false;
            return;
        }
        loadVector(name);
    }

    private void newVector() {
        if (!discardChanges()) {
            return;
        }

        updatingSelection = true;
        vectorList.clearSelection();
        updatingSelection = false;
        loadVector(null);
    }

    private void loadVector(String name) {
        BandMathsVector selected = null;
        for (BandMathsVector vector : controller.getVectors()) {
            if (vector.getName().equals(name)) {
                selected = vector;
                break;
            }
        }

        selectedName = selected == null ? null : selected.getName();
        deleteButton.setEnabled(selectedName != null);
        editor.setVector(selected);
    }

    private void saveVector() {
        try {
            BandMathsVector vector = editor.getVector();
            controller.save(selectedName, vector);
            refreshList(vector.getName());
        } catch (IllegalArgumentException | IOException e) {
            showErrorDialog(e.getMessage(), "Save Band Maths Vector");
        }
    }

    private void deleteVector() {
        if (selectedName == null) {
            return;
        }

        String message = "Delete vector '" + selectedName + "'?";
        if (editor.isDirty()) {
            message += "\nUnsaved changes will also be discarded.";
        }

        if (JOptionPane.showConfirmDialog(getJDialog(), message, "Delete Band Maths Vector", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.YES_OPTION) {
            return;
        }

        try {
            controller.remove(selectedName);
            refreshList(null);
        } catch (IllegalArgumentException | IOException e) {
            showErrorDialog(e.getMessage(), "Delete Band Maths Vector");
        }
    }

    private void refreshList(String name) {
        updatingSelection = true;
        names.clear();

        for (BandMathsVector vector : controller.getVectors()) {
            names.addElement(vector.getName());
        }

        if (name != null) {
            vectorList.setSelectedValue(name, true);
        }
        updatingSelection = false;
        loadVector(name);
    }

    private boolean discardChanges() {
        return !editor.isDirty() || JOptionPane.showConfirmDialog(getJDialog(), "Discard unsaved changes?", "Band Math Vectors", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    }

    @Override
    protected void onClose() {
        if (discardChanges()) {
            super.onClose();
            getJDialog().dispose();
        }
    }
}
