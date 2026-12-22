package org.esa.snap.rcp.spectrum;

import com.bc.ceres.swing.TableLayout;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.ui.DecimalTableCellRenderer;
import org.esa.snap.ui.ModalDialog;
import org.esa.snap.ui.UIUtils;
import org.esa.snap.ui.color.ColorComboBox;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.esa.snap.ui.product.spectrum.SpectrumShapeProvider;
import org.esa.snap.ui.product.spectrum.SpectrumStrokeProvider;
import org.esa.snap.ui.tool.ToolButtonFactory;
import org.jspecify.annotations.NonNull;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.*;
import java.text.DecimalFormat;
import java.util.Arrays;

public class ModalSpectrumChooser extends ModalDialog {

    private static final int index_band_selected = 0;
    private static final int index_band_name = 1;
    private static final int index_band_description = 2;
    private static final int index_band_wavelength = 3;
    private static final int index_band_bandwidth = 4;
    private static final int index_band_unit = 5;
    private static final String[] band_columns = {
            "",
            "Band name",
            "Band description",
            "Spectral wavelength (nm)",
            "Spectral bandwidth (nm)",
            "Unit"};
    private final static ImageIcon[] collapse_expand_icons = {
            UIUtils.loadImageIcon("icons/PanelDown12.png"),
            UIUtils.loadImageIcon("icons/PanelUp12.png"),
    };
    private final static ImageIcon[] roll_over_icons = {
            ToolButtonFactory.createRolloverIcon(collapse_expand_icons[0]),
            ToolButtonFactory.createRolloverIcon(collapse_expand_icons[1]),
    };

    private final DisplayableSpectrum[] _spectra;
    private final JPanel[] _bandTableContents;
    private final JPanel[] _bandTablePanels;
    private final JSeparator[] _horizontalSeparator;
    private final boolean[] _collapsed;

    private TableLayout _spectraPanelLayout;
    private JPanel _spectraPanel;

    public ModalSpectrumChooser(final Window parent, DisplayableSpectrum[] originalSpectra) {
        super(parent, "Available Spectra", ModalDialog.ID_OK_CANCEL_HELP, "showSpectrumWnd");
        _spectra = createClone(originalSpectra);
        final int length = _spectra.length;
        _bandTableContents = new JPanel[length];
        _bandTablePanels = new JPanel[length];
        _collapsed = new boolean[length];
        _horizontalSeparator = new JSeparator[length];
        Arrays.fill(_collapsed, true);
        initUI();
    }

    /**
     * Copies the spectra and their band selections, retaining references to the original product bands.
     */
    static DisplayableSpectrum[] createClone(final DisplayableSpectrum[] originalSpectra) {
        final DisplayableSpectrum[] clonedSpectra = new DisplayableSpectrum[originalSpectra.length];
        for (int i = 0; i < originalSpectra.length; i++) {
            final DisplayableSpectrum spectrum = originalSpectra[i];
            if (spectrum != null) {
                clonedSpectra[i] = DisplayableSpectrum.createClone(spectrum);
            }
        }
        return clonedSpectra;
    }

    private void initUI() {
        final JPanel content = new JPanel(new BorderLayout());
        _spectraPanel = initSpectraPanel();
        final JScrollPane spectraScrollPane = new JScrollPane(_spectraPanel);
        spectraScrollPane.setWheelScrollingEnabled(true);
        spectraScrollPane.getHorizontalScrollBar().setUnitIncrement(20);
        spectraScrollPane.getVerticalScrollBar().setUnitIncrement(20);
        content.add(spectraScrollPane, BorderLayout.CENTER);
        setContent(content);

        // Measure the whole dialog, including window decorations and the button bar.
        JDialog dialog = getJDialog();
        dialog.pack();
        Dimension available = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().getSize();
        dialog.setPreferredSize(calculatePreferredSize(dialog.getSize(), available,
                spectraScrollPane.getVerticalScrollBar().getPreferredSize().width,
                spectraScrollPane.getHorizontalScrollBar().getPreferredSize().height));
    }

    static Dimension calculatePreferredSize(Dimension preferred, Dimension available,
                                            int verticalBarWidth, int horizontalBarHeight) {
        int maxWidth = (int) (available.width * 0.8);
        int maxHeight = (int) (available.height * 0.8);
        // Leave room for a scrollbar without forcing a second one on the other axis.
        int width = preferred.width + (preferred.height > maxHeight ? verticalBarWidth : 0);
        int height = preferred.height + (preferred.width > maxWidth ? horizontalBarHeight : 0);
        return new Dimension(Math.min(width, maxWidth), Math.min(height, maxHeight));
    }

    private JPanel initSpectraPanel() {
        _spectraPanelLayout = new TableLayout(8);
        _spectraPanelLayout.setTableFill(TableLayout.Fill.HORIZONTAL);
        _spectraPanelLayout.setTableWeightY(0.0);
        _spectraPanelLayout.setTableWeightX(1.0);
        _spectraPanelLayout.setColumnWeightX(0, 0.0);
        _spectraPanelLayout.setColumnWeightX(1, 0.0);
        _spectraPanelLayout.setTablePadding(3, 3);
//        _spectraPanelLayout.setColumnPadding(2, new Insets(0, 0, 3, 3));
//        _spectraPanelLayout.setCellPadding(0, 2, new Insets(3, 0, 3, 10));

        for (int col = 0; col < 8; col++) {
            _spectraPanelLayout.setCellPadding(0, col, new Insets(3, 0, 3, 0));
            _spectraPanelLayout.setCellFill(0, col, TableLayout.Fill.BOTH);
        }

        final JPanel spectraPanel = new JPanel(_spectraPanelLayout);
//        spectraPanel.add(new JLabel(""));
//        spectraPanel.add(new JLabel(""));
//        spectraPanel.add(new JLabel("Spectrum Name"));
//        spectraPanel.add(new JLabel("Unit"));
//        spectraPanel.add(new JLabel("Color"));
//        spectraPanel.add(new JLabel("Line Style"));
//        spectraPanel.add(new JLabel("Symbol"));
//        spectraPanel.add(new JLabel("Symbol Size"));

        spectraPanel.add(createHeaderLabel(" ", false));
        spectraPanel.add(createHeaderLabel(" ", false));
        spectraPanel.add(createHeaderLabel("Spectrum Name", true));
        spectraPanel.add(createHeaderLabel("Unit", true));
        spectraPanel.add(createHeaderLabel("Color", true));
        spectraPanel.add(createHeaderLabel("Line Style", true));
        spectraPanel.add(createHeaderLabel("Symbol", true));
        spectraPanel.add(createHeaderLabel("Symbol Size", false));

        for (int spectrumIndex = 0; spectrumIndex < _spectra.length; spectrumIndex++) {
            JCheckBox spectrumCheckBox = new JCheckBox();
            addSpectrumComponentsToSpectraPanel(spectrumIndex, spectraPanel, spectrumCheckBox);
            _spectraPanelLayout.setCellColspan((spectrumIndex * 2) + 2, 1, 7);
            spectraPanel.add(new JLabel());
            final JPanel bandTablePanel = new JPanel(new BorderLayout());
            final JSeparator horizontalSeparator = new JSeparator(SwingConstants.HORIZONTAL);
            bandTablePanel.add(horizontalSeparator, BorderLayout.SOUTH);
            spectraPanel.add(bandTablePanel);
            _horizontalSeparator[spectrumIndex] = horizontalSeparator;
            _bandTablePanels[spectrumIndex] = bandTablePanel;
            _bandTableContents[spectrumIndex] = createBandsTable(_spectra[spectrumIndex], spectrumCheckBox);
        }
        final Component verticalSpacer = _spectraPanelLayout.createVerticalSpacer();
        spectraPanel.add(verticalSpacer);
        spectraPanel.updateUI();
        return spectraPanel;
    }

    private static JLabel createHeaderLabel(String text, boolean rightBorder) {
        JLabel label = new JLabel(text);

        label.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, rightBorder ? 1 : 0, Color.BLACK),
                BorderFactory.createEmptyBorder(0, 3, 2, 3)
        ));

        return label;
    }

    private void addSpectrumComponentsToSpectraPanel(int spectrumIndex, JPanel spectraPanel, JCheckBox spectrumSelectedCheckBox) {
        final DisplayableSpectrum spectrum = _spectra[spectrumIndex];
        final AbstractButton collapseButton = ToolButtonFactory.createButton(collapse_expand_icons[0], false);
        collapseButton.addActionListener(new ModalSpectrumChooser.CollapseListener(spectrumIndex));
        spectraPanel.add(collapseButton);
        final ImageIcon shapeIcon = SpectrumShapeProvider.getShapeIcon(spectrum.getSymbolIndex());
        spectraPanel.add(spectrumSelectedCheckBox);

        final JLabel spectrumNameLabel = new JLabel(spectrum.getName());
        Font font = spectrumNameLabel.getFont();
        font = new Font(font.getName(), Font.BOLD, font.getSize());
        spectrumNameLabel.setFont(font);
        spectraPanel.add(spectrumNameLabel);
        spectraPanel.add(new JLabel(spectrum.getUnit()));

        ColorComboBox colorComboBox = new ColorComboBox(spectrum.getColor());
        final String propertyName = ColorComboBox.SELECTED_COLOR_PROPERTY;
        colorComboBox.addPropertyChangeListener(
                propertyName,
                evt -> spectrum.setColor(colorComboBox.getSelectedColor()));
        colorComboBox.setPreferredSize(new Dimension(50, 20));
        spectraPanel.add(colorComboBox);

        final ImageIcon strokeIcon;
        final JComboBox<ImageIcon> strokeComboBox;
        if (spectrum.isDefaultOrRemainingBandsSpectrum()) {
            strokeIcon = new ImageIcon();
            strokeComboBox = new JComboBox<>(new ImageIcon[]{strokeIcon});
            strokeComboBox.setEnabled(false);
        } else {
            strokeIcon = SpectrumStrokeProvider.getStrokeIcon(spectrum.getLineStyle());
            strokeComboBox = new JComboBox<>(SpectrumStrokeProvider.getStrokeIcons());
            strokeComboBox.addActionListener(
                    e -> spectrum.setLineStyle(
                            SpectrumStrokeProvider.getStroke((ImageIcon) strokeComboBox.getSelectedItem())));
        }
        strokeComboBox.setPreferredSize(new Dimension(100, 20));
        strokeComboBox.setSelectedItem(strokeIcon);
        spectraPanel.add(strokeComboBox);

        JComboBox<ImageIcon> shapeComboBox = new JComboBox<>(SpectrumShapeProvider.getShapeIcons());
        JComboBox<Integer> shapeSizeComboBox = new JComboBox<>(SpectrumShapeProvider.getScaleGrades());
        shapeComboBox.setPreferredSize(new Dimension(100, 20));
        shapeSizeComboBox.setPreferredSize(new Dimension(100, 20));
        shapeComboBox.setSelectedItem(shapeIcon);
        shapeComboBox.addActionListener(e -> {
            final int shapeIndex = SpectrumShapeProvider.getShape((ImageIcon) shapeComboBox.getSelectedItem());
            spectrum.setSymbolIndex(shapeIndex);
            if (shapeIndex == SpectrumShapeProvider.EMPTY_SHAPE_INDEX) {
                shapeSizeComboBox.setSelectedItem("");
            } else {
                shapeSizeComboBox.setSelectedItem(spectrum.getSymbolSize());
            }
        });
        spectraPanel.add(shapeComboBox);
        shapeSizeComboBox.setSelectedItem(spectrum.getSymbolSize());
        shapeSizeComboBox.addActionListener(e -> {
            final Object item = shapeSizeComboBox.getSelectedItem();
            final String selectedItem = item != null ? item.toString().trim() : null;
            if (selectedItem != null && !selectedItem.isEmpty()) {
                spectrum.setSymbolSize(Integer.parseInt(selectedItem));
            }
        });
        spectraPanel.add(shapeSizeComboBox);
    }

    private void toggleCollapsed(int index) {
        final boolean isCollapsed = !_collapsed[index];
        _collapsed[index] = isCollapsed;
        int rowIndex = (index * 2) + 2;
        if (isCollapsed) {
            _spectraPanelLayout.setRowFill(rowIndex, TableLayout.Fill.HORIZONTAL);
            _spectraPanelLayout.setRowWeightY(rowIndex, 0.0);
            _bandTablePanels[index].remove(_bandTableContents[index]);
            _bandTablePanels[index].add(_horizontalSeparator[index], BorderLayout.SOUTH);
        } else {
            _spectraPanelLayout.setRowFill(rowIndex, TableLayout.Fill.BOTH);
            _spectraPanelLayout.setRowWeightY(rowIndex, 1.0);
            _bandTablePanels[index].add(_bandTableContents[index], BorderLayout.CENTER);
            _bandTablePanels[index].remove(_horizontalSeparator[index]);
        }
        _bandTablePanels[index].updateUI();
        _spectraPanel.updateUI();
    }

    static DefaultTableModel createBandTableModel(DisplayableSpectrum spectrum, JCheckBox spectrumCheckBox,
                                                  JButton selectAll, JButton selectNone) {
        final Band[] bands = spectrum.getSpectralBands();
        final int numSpectralBands = bands.length;
        final int numSelectedBands = spectrum.getSelectedBands().length;

        updateEnabledState(selectAll, selectNone, numSpectralBands, numSelectedBands);

        Object[][] spectrumData = new Object[numSpectralBands][band_columns.length];
        for (int bandIndex = 0; bandIndex < numSpectralBands; bandIndex++) {
            final Band spectralBand = bands[bandIndex];
            final boolean selected = spectrum.isBandSelected(bandIndex);
            spectrumData[bandIndex][index_band_selected] = selected;
            spectrumData[bandIndex][index_band_name] = spectralBand.getName();
            spectrumData[bandIndex][index_band_description] = spectralBand.getDescription();
            spectrumData[bandIndex][index_band_wavelength] = spectralBand.getSpectralWavelength();
            spectrumData[bandIndex][index_band_bandwidth] = spectralBand.getSpectralBandwidth();
            spectrumData[bandIndex][index_band_unit] = spectralBand.getUnit();
        }

        final ModalSpectrumChooser.BandTableModel bandTableModel = new ModalSpectrumChooser.BandTableModel(spectrumData, band_columns);
        SelectAllNoneActionListener listener = new SelectAllNoneActionListener(selectAll, selectNone, bands, bandTableModel);
        selectAll.addActionListener(listener);
        selectNone.addActionListener(listener);
        spectrumCheckBox.setSelected(spectrum.isSelected());
        spectrumCheckBox.addActionListener(e -> {
            boolean selected = spectrumCheckBox.isSelected();
            spectrum.setSelected(selected);
            if (selected && !spectrum.hasSelectedBands()) {
                listener.setAllBandsSelected(true);
            }
        });
        bandTableModel.addTableModelListener(e -> {
            if (e.getColumn() == index_band_selected) {
                final int bandRow = e.getFirstRow();
                final Boolean selected = (Boolean) bandTableModel.getValueAt(bandRow, e.getColumn());
                spectrum.setBandSelected(bandRow, selected);
                if (!listener.bulkChange) {
                    updateEnabledState(selectAll, selectNone, numSpectralBands, spectrum.getSelectedBands().length);
                }
            }
        });
        return bandTableModel;
    }

    private JPanel createBandsTable(DisplayableSpectrum spectrum, JCheckBox spectrumCheckBox) {
        final JButton selectAll = createLabelButton("Select all");
        final JButton selectNone = createLabelButton("Select none");
        DefaultTableModel bandTableModel = createBandTableModel(spectrum, spectrumCheckBox, selectAll, selectNone);
        JTable bandsTable = new JTable(bandTableModel);
        bandsTable.setRowSorter(new TableRowSorter<>(bandTableModel));

        final TableColumn selectionColumn = bandsTable.getColumnModel().getColumn(index_band_selected);
        final JCheckBox selectionCheckBox = new JCheckBox();
        selectionColumn.setCellEditor(new DefaultCellEditor(selectionCheckBox));
        selectionColumn.setMinWidth(20);
        selectionColumn.setMaxWidth(20);
        ModalSpectrumChooser.BooleanRenderer booleanRenderer = new ModalSpectrumChooser.BooleanRenderer();
        selectionColumn.setCellRenderer(booleanRenderer);

        final TableColumn wavelengthColumn = bandsTable.getColumnModel().getColumn(index_band_wavelength);
        wavelengthColumn.setCellRenderer(new DecimalTableCellRenderer(new DecimalFormat("###0.0##")));

        final TableColumn bandwidthColumn = bandsTable.getColumnModel().getColumn(index_band_bandwidth);
        bandwidthColumn.setCellRenderer(new DecimalTableCellRenderer(new DecimalFormat("###0.0##")));

        final JPanel selectAllNonePanel = new JPanel();
        selectAllNonePanel.setLayout(new BoxLayout(selectAllNonePanel, BoxLayout.X_AXIS));
        selectAllNonePanel.add(selectAll);
        selectAllNonePanel.add(Box.createHorizontalStrut(20));
        selectAllNonePanel.add(selectNone);

        final JPanel bandsTablePanel = new JPanel(new BorderLayout());
        bandsTablePanel.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        bandsTablePanel.add(bandsTable.getTableHeader(), BorderLayout.NORTH);
        bandsTablePanel.add(bandsTable, BorderLayout.CENTER);

        final JPanel entirePanel = new JPanel(new BorderLayout());
        entirePanel.setBorder(new EmptyBorder(0, 0, 0, 0));
        entirePanel.add(selectAllNonePanel, BorderLayout.NORTH);
        entirePanel.add(bandsTablePanel, BorderLayout.CENTER);

        return entirePanel;
    }

    /**
     * Creates a button styled to appear as a text label.
     * <br><br>
     * Designed to support people with disabilities! <br>
     * <br>
     * This is very helpful when the usability of UI elements needs to be
     * improved in terms of barrier-free access, as this button – which
     * looks like a label – can then be accessed not only with the mouse
     * but also via keyboard focus (using the &lt;Tab&gt; key) and can be
     * activated using the &lt;Space bar&gt;.
     *
     * @param text the text to display on the button
     * @return a non-null button with the given text and label-like visual styling
     */
    static @NonNull JButton createLabelButton(final String text) {
        final JButton button = new JButton(text);
        button.setBorderPainted(false);
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        return button;
    }

    static void updateEnabledState(final JButton selectAll, final JButton selectNone, final int numSpectralBands, final int numSelectedBands) {
        selectAll.setEnabled(numSpectralBands > numSelectedBands);
        selectNone.setEnabled(numSelectedBands > 0);
    }

    public DisplayableSpectrum[] getSpectra() {
        return _spectra;
    }

    private static class BandTableModel extends DefaultTableModel {

        private BandTableModel(Object[][] spectrumData, String[] bandColumns) {
            super(spectrumData, bandColumns);
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == index_band_selected;
        }

    }

    private static class BooleanRenderer extends JCheckBox implements TableCellRenderer {

        private BooleanRenderer() {
            this.setOpaque(true);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            if (isSelected) {
                setBackground(table.getSelectionBackground());
                setForeground(table.getSelectionForeground());
            } else {
                setBackground(table.getBackground());
                setForeground(table.getForeground());
            }
            boolean selected = (Boolean) value;
            setSelected(selected);
            return this;
        }
    }

    private class CollapseListener implements ActionListener {

        private final int index;

        CollapseListener(int index) {
            this.index = index;
        }

        @Override
        public void actionPerformed(ActionEvent e) {
            final Object source = e.getSource();
            if (source instanceof final AbstractButton collapseButton) {
                toggleCollapsed(index);
                if (_collapsed[index]) {
                    collapseButton.setIcon(collapse_expand_icons[0]);
                    collapseButton.setRolloverIcon(roll_over_icons[0]);
                } else {
                    collapseButton.setIcon(collapse_expand_icons[1]);
                    collapseButton.setRolloverIcon(roll_over_icons[1]);
                }
            }
        }

    }

    private static class SelectAllNoneActionListener implements ActionListener {
        private boolean bulkChange;
        private final JButton selectAll;
        private final JButton selectNone;
        private final Band[] bands;
        private final BandTableModel bandTableModel;

        public SelectAllNoneActionListener(final JButton selectAll, final JButton selectNone, final Band[] bands, final BandTableModel bandTableModel) {
            this.selectAll = selectAll;
            this.selectNone = selectNone;
            this.bands = bands;
            this.bandTableModel = bandTableModel;
        }

        @Override
        public void actionPerformed(final ActionEvent e) {
            setAllBandsSelected(selectAll == e.getSource());
        }

        private void setAllBandsSelected(boolean selectionValue) {
            updateEnabledState(selectAll, selectNone, bands.length, selectionValue ? bands.length : 0);
            bulkChange = true;
            try {
                for (int i = 0; i < bands.length; i++) {
                    bandTableModel.setValueAt(selectionValue, i, index_band_selected);
                }
            } finally {
                bulkChange = false;
            }
        }
    }
}
