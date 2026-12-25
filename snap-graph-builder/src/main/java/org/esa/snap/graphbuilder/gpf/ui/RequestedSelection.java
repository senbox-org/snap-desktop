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
package org.esa.snap.graphbuilder.gpf.ui;

import javax.swing.JList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Connects a list of band (or mask) names to a parameter. The parameter holds what the user or the graph requests;
 * the list shows the part of it that the current product has. Only a selection made by the user changes the
 * parameter, so a product without the requested bands does not turn the request into "all bands".
 */
final class RequestedSelection {

    private final JList list;
    private final String paramName;
    private final String alias;
    private boolean filling = false;
    private boolean edited = false;

    RequestedSelection(final JList list, final String paramName, final String alias) {
        this.list = list;
        this.paramName = paramName;
        this.alias = alias;
        list.addListSelectionListener(e -> {
            if (!filling) {
                edited = true;
            }
        });
    }

    /**
     * Fills the list with the names of a product and selects the requested ones.
     */
    void show(final Map<String, Object> paramMap, final String[] availableNames) {
        update(paramMap);
        filling = true;
        try {
            list.clearSelection();
            OperatorUIUtils.initParamList(list, availableNames, getRequested(paramMap));
        } finally {
            filling = false;
        }
    }

    /**
     * Writes a selection made by the user; deselecting everything requests all. Otherwise the parameter is kept.
     */
    void update(final Map<String, Object> paramMap) {
        final Object aliasValue = paramMap.remove(alias);
        if (paramMap.get(paramName) == null && aliasValue != null) {
            paramMap.put(paramName, aliasValue);
        }
        if (edited) {
            final List<String> names = new ArrayList<>();
            for (Object value : list.getSelectedValuesList()) {
                names.add(String.valueOf(value));
            }
            paramMap.put(paramName, names.toArray(new String[0]));
            edited = false;
        }
    }

    /**
     * Requests all.
     */
    void clear(final Map<String, Object> paramMap) {
        paramMap.remove(paramName);
        paramMap.remove(alias);
        filling = true;
        try {
            list.clearSelection();
        } finally {
            filling = false;
        }
        edited = false;
    }

    /**
     * @return the requested names the listed product does not have; the operators refuse them
     */
    List<String> getMissing(final Map<String, Object> paramMap) {
        final int size = list.getModel().getSize();
        if (edited || size == 0) {
            return new ArrayList<>();
        }
        final List<String> missing = new ArrayList<>();
        for (Object name : getRequested(paramMap)) {
            missing.add(String.valueOf(name));
        }
        for (int i = 0; i < size; i++) {
            missing.remove(String.valueOf(list.getModel().getElementAt(i)));
        }
        return missing;
    }

    /**
     * @return the names requested by the graph or the user, empty for all
     */
    List<String> getRequestedNames(final Map<String, Object> paramMap) {
        final List<String> names = new ArrayList<>();
        for (Object name : getRequested(paramMap)) {
            names.add(String.valueOf(name));
        }
        return names;
    }

    private Object[] getRequested(final Map<String, Object> paramMap) {
        Object value = paramMap.get(paramName);
        if (value == null) {
            value = paramMap.get(alias);
        }
        if (value instanceof Object[]) {
            return Arrays.stream((Object[]) value).filter(v -> v != null && !v.toString().isEmpty()).toArray();
        }
        return value != null && !value.toString().isEmpty() ? value.toString().split(",") : new Object[0];
    }
}
