/*
 * Copyright (C) 2010 Brockmann Consult GmbH (info@brockmann-consult.de)
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation; either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program; if not, see http://www.gnu.org/licenses/
 */

package org.esa.snap.ui.crs;

import com.bc.ceres.swing.TableLayout;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.util.StringUtils;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.ModalDialog;
import org.opengis.referencing.FactoryException;
import org.opengis.referencing.crs.CoordinateReferenceSystem;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextField;
import java.util.List;
import java.util.function.Predicate;

/**
 * @author Marco Peters
 * @since BEAM 4.7
 */
public class PredefinedCrsForm extends CrsForm {

    private CrsInfo selectedCrsInfo;
    private JTextField crsCodeField;
    private List<CrsInfo> crsInfoList;

    public PredefinedCrsForm(AppContext appContext) {
        super(appContext);
    }

    @Override
    protected String getLabelText() {
        return "Predefined CRS";
    }

    @Override
    public CoordinateReferenceSystem getCRS(GeoPos referencePos) throws FactoryException {
        if (selectedCrsInfo != null) {
            return selectedCrsInfo.getCrs(referencePos);
        } else {
            return null;
        }
    }

    /**
     * Slow: the CRSs are created one after the other until the name is found. Use {@link #selectCrsInfoByCode} if
     * the code is known.
     */
    public boolean selectCrsInfoByCrsName(String authCode){
        return !StringUtils.isNullOrEmpty(authCode) && selectCrsInfo(c -> authCode.equals(c.getCrsName()));
    }

    /**
     * @param code the authority code, e.g. EPSG:32633
     * @return false if it is not one of the predefined CRSs
     */
    public boolean selectCrsInfoByCode(String code) {
        return !StringUtils.isNullOrEmpty(code) && selectCrsInfo(c -> code.equals(c.getCrsCode()));
    }

    private boolean selectCrsInfo(Predicate<CrsInfo> filter) {
        if (crsInfoList == null) {
            return false;
        }
        CrsInfo crsInfo = crsInfoList.stream().filter(filter).findFirst().orElse(null);
        if (crsInfo != null) {
            selectedCrsInfo = crsInfo;
                crsCodeField.setText(selectedCrsInfo.toString());
                fireCrsChanged();
                return true;
        }
        return false;
    }

    @Override
    public void prepareShow() {
    }

    @Override
    public void prepareHide() {
    }

    @Override
    protected JComponent createCrsComponent() {
        final TableLayout tableLayout = new TableLayout(2);
        final JPanel panel = new JPanel(tableLayout);
        tableLayout.setTableAnchor(TableLayout.Anchor.WEST);
        tableLayout.setTableFill(TableLayout.Fill.HORIZONTAL);
        tableLayout.setColumnWeightX(0, 1.0);
        tableLayout.setColumnWeightX(1, 0.0);

        crsInfoList = CrsInfo.generateCRSList();
        crsCodeField = new JTextField();
        crsCodeField.setEditable(false);
        final JButton crsButton = new JButton("Select...");
        final PredefinedCrsPanel predefinedCrsForm = new PredefinedCrsPanel(
                new CrsInfoListModel(crsInfoList));
        crsButton.addActionListener(e -> {
            final ModalDialog dialog = new ModalDialog(null,
                                                       "Select Coordinate Reference System",
                                                       predefinedCrsForm,
                                                       ModalDialog.ID_OK_CANCEL, null);
            if (dialog.show() == ModalDialog.ID_OK) {
                if (predefinedCrsForm.getSelectedCrsInfo() != null) {       // else keep the CRS that is shown
                    selectedCrsInfo = predefinedCrsForm.getSelectedCrsInfo();
                    crsCodeField.setText(selectedCrsInfo.toString());
                    fireCrsChanged();
                }
            }
        });
        panel.add(crsCodeField);
        panel.add(crsButton);
        panel.addPropertyChangeListener("enabled", evt -> {
            crsCodeField.setEnabled((Boolean) evt.getNewValue());
            crsButton.setEnabled((Boolean) evt.getNewValue());
        });
        return panel;
    }

}
