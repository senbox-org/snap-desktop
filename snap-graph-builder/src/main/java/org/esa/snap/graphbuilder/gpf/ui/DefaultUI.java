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
package org.esa.snap.graphbuilder.gpf.ui;

import org.esa.snap.core.util.SystemUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.bc.ceres.binding.Property;
import com.bc.ceres.binding.PropertyDescriptor;
import com.bc.ceres.binding.ValidationException;
import com.bc.ceres.binding.ValueSet;
import com.bc.ceres.swing.binding.BindingContext;
import com.bc.ceres.swing.binding.PropertyPane;
import org.esa.snap.ui.AppContext;

import javax.swing.JComponent;
import javax.swing.JScrollPane;
import java.util.Map;

/**
 * Default OperatorUI for operators using @parameter
 */
public class DefaultUI extends BaseOperatorUI {

    // the source band chosen here because the graph has none; follows the product
    private String automaticBand = null;

    @Override
    public JComponent CreateOpTab(final String operatorName,
                                  final Map<String, Object> parameterMap, final AppContext appContext) {

        initializeOperatorUI(operatorName, parameterMap);
        applyDefaultsForMissingParameters();
        final BindingContext context = new BindingContext(propertySet);

        initParameters();

        final PropertyPane parametersPane = new PropertyPane(context);
        return new JScrollPane(parametersPane.createPanel());
    }

    @Override
    public void initParameters() {
        updateSourceBands();
    }

    @Override
    public UIValidation validateParameters() {
        final Property sourceBands = getSourceBandsProperty();
        if (sourceBands != null && sourceBands.getValue() != null && hasUsableSourceProducts()) {
            final Object value = sourceBands.getValue();
            final List<String> missing = new ArrayList<>();
            for (Object name : value instanceof Object[] ? (Object[]) value : new Object[]{value}) {
                if (name != null && !name.toString().isEmpty()) {
                    missing.add(name.toString());
                }
            }
            missing.removeAll(Arrays.asList(getBandNames()));
            if (!missing.isEmpty()) {
                return new UIValidation(UIValidation.State.ERROR, operatorName + ": the source product has no band " +
                        String.join(", ", missing));
            }
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    @Override
    public void updateParameters() {

    }

    private Property getSourceBandsProperty() {
        if (propertySet != null) {
            for (Property p : propertySet.getProperties()) {
                if ("sourceBands".equals(p.getDescriptor().getAlias())) {
                    return p;
                }
            }
        }
        return null;
    }

    /**
     * Offers the bands of the source products. Requested bands are kept, also if a product does not have them, and
     * no request (all bands) stays none: the next product may have other bands.
     */
    private void updateSourceBands() {
        final Property p = getSourceBandsProperty();
        if (p == null || !hasUsableSourceProducts()) {
            return;
        }
        final String[] bandNames = getBandNames();
        if (bandNames.length == 0) {
            return;
        }
        final PropertyDescriptor descriptor = p.getDescriptor();
        final Object requested = paramMap.get(descriptor.getName());
        // the bound component reduces the value to the bands it can show
        descriptor.setValueSet(new ValueSet(bandNames));

        if (descriptor.getType().isArray()) {
            if (requested != null) {
                paramMap.put(descriptor.getName(), requested);
            }
        } else if (requested == null || requested.toString().isEmpty() ||
                (requested.equals(automaticBand) && !Arrays.asList(bandNames).contains(automaticBand))) {
            // a single band is needed: the first one, until the user chooses
            automaticBand = bandNames[0];
            try {
                p.setValue(automaticBand);
            } catch (ValidationException e) {
                SystemUtils.LOG.warning("Unable to set source bands of " + operatorName + ": " + e.getMessage());
            }
        } else {
            paramMap.put(descriptor.getName(), requested);
        }
    }
}
