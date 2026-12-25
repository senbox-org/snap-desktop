/*
 * Copyright (C) 2014 by Array Systems Computing Inc. http://www.array.ca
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
package org.esa.snap.graphbuilder.gpf.ui.rtv;

import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.util.Map;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;

import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.graphbuilder.gpf.ui.BaseOperatorUI;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;
import org.esa.snap.graphbuilder.rcp.utils.DialogUtils;
import org.esa.snap.ui.AppContext;

/**
 * User interface for Raster To Vector
 */
public class RasterToVectorUI extends BaseOperatorUI {

	private final SourceBandBox bandCombo = new SourceBandBox();

	@Override
	public JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext) {

		initializeOperatorUI(operatorName, parameterMap);

		final JComponent panel = createPanel();

		initParameters();

		return new JScrollPane(panel);
	}

	@Override
	public void initParameters() {
		bandCombo.load(paramMap, hasUsableSourceProducts() ? sourceProducts[0] : null);
	}

	@Override
	public UIValidation validateParameters() {
		if (hasUsableSourceProducts()) {
			final String bandError = bandCombo.getErrorMessage(sourceProducts[0]);
			if (bandError != null) {
				return new UIValidation(UIValidation.State.ERROR, bandError);
			}
			final Band band = bandCombo.getBand(sourceProducts[0]);
			if (band.getDataType() >= ProductData.TYPE_FLOAT32) {	// condition of the operator
				return new UIValidation(UIValidation.State.ERROR, "The band " + band.getName() + " must be of integer type");
			}
		}
		return new UIValidation(UIValidation.State.OK, "");
	}

	@Override
	public void updateParameters() {
		bandCombo.store(paramMap);
	}

	private JComponent createPanel() {

		final JPanel contentPane = new JPanel(new GridBagLayout());
		final GridBagConstraints gbc = DialogUtils.createGridBagConstraints();

		gbc.gridx = 0;
		contentPane.add(new JLabel("Source band:"), gbc);
		gbc.gridx = 1;
		contentPane.add(bandCombo, gbc);

		DialogUtils.fillPanel(contentPane, gbc);

		return contentPane;
	}
}
