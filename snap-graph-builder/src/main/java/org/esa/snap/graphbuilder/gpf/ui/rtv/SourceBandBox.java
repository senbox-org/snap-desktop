/*
 * Copyright (C) 2026 by SkyWatch Space Applications Inc. http://www.skywatch.com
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

import java.util.Map;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;

import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;

/**
 * Selection of the source band. The band requested by the graph or the user is kept when a product does not have it:
 * the user interface is shared by all products of a batch.
 */
class SourceBandBox extends JComboBox<String> {

	private static final String BAND_NAME = "bandName";

	private String requestedBand = null;
	// value of the parameter as last read or written: another value is new input
	private Object knownParameter = null;
	private boolean updating = false;

	SourceBandBox() {
		addActionListener(e -> {
			if (!updating && getSelectedItem() != null) {
				requestedBand = (String) getSelectedItem();
			}
		});
	}

	/**
	 * Reads the parameter and shows the bands.
	 *
	 * @param product the source product, null if there is none
	 */
	void load(final Map<String, Object> paramMap, final Product product) {
		final Object parameter = paramMap.get(BAND_NAME);
		if (parameter != null && !parameter.equals(knownParameter)) {
			requestedBand = parameter.toString();
			knownParameter = parameter;
		}
		updating = true;
		try {
			if (product != null) {
				setModel(new DefaultComboBoxModel<>(product.getBandNames()));
				final Band band = requestedBand != null ? product.getBand(requestedBand) : null;
				setSelectedItem(band != null ? band.getName() : null);
			} else if (getItemCount() == 0 && requestedBand != null) {
				addItem(requestedBand);
				setSelectedItem(requestedBand);
			}
		} finally {
			updating = false;
		}
	}

	void store(final Map<String, Object> paramMap) {
		if (requestedBand != null && !requestedBand.isBlank()) {
			paramMap.put(BAND_NAME, requestedBand);
			knownParameter = requestedBand;
		}
	}

	/**
	 * @return the requested band, null if the product does not have it
	 */
	Band getBand(final Product product) {
		return requestedBand != null ? product.getBand(requestedBand) : null;
	}

	String getErrorMessage(final Product product) {
		if (requestedBand == null) {
			return "Select the source band";
		}
		return getBand(product) != null ? null : "Band " + requestedBand + " does not exist in the source product " +
				product.getName() + ". Select the source band.";
	}
}
