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


import com.bc.ceres.binding.dom.XppDomElement;
import com.bc.ceres.swing.selection.SelectionChangeListener;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.gpf.graph.GraphException;
import org.esa.snap.ui.AppContext;

import javax.swing.JComponent;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An <code>OperatorUI</code> is used as a user interface for an <code>Operator</code>.
 */
public interface OperatorUI {

    String getOperatorName();

    JComponent CreateOpTab(String operatorName, Map<String, Object> parameterMap, AppContext appContext);

    void initParameters();

    UIValidation validateParameters();

    void updateParameters();

    /**
     * Updates the parameters for processing the current source products. They may differ from those of
     * {@link #updateParameters()}, which are saved in the graph and also used for other products.
     */
    default void updateParametersForProcessing() {
        updateParameters();
    }

    void setSourceProducts(Product[] products);

    /**
     * Tells the UI by which names the sources are connected in the graph, also before their products are known.
     */
    default void setSourceNames(List<String> names) {
    }

    /**
     * @return true if the tab contains input that cannot be converted to parameters. {@link #updateParameters()} then
     * keeps the last valid values, which must not be processed: they are not what the tab shows.
     */
    default boolean hasInvalidInput() {
        return false;
    }

    boolean hasSourceProducts();

    void convertToDOM(XppDomElement parentElement) throws GraphException;

    Map<String, Object> getParameters();

    boolean hasError();

    String getErrorMessage();

    void addSelectionChangeListener(SelectionChangeListener listener);

    /**
     * @return names of parameters of which the operator accepts only one (e.g. the definitions of a region or of
     * the target size). A graph may give one of them as gpt variable, which the UI cannot show.
     */
    default Set<String> getAlternativeParameters() {
        return Collections.emptySet();
    }

    /**
     * @return true if the user has chosen one of the {@link #getAlternativeParameters()}. Those of the graph then
     * no longer apply.
     */
    default boolean isAlternativeChosen() {
        return false;
    }

    /**
     * Releases resources held by the UI (listeners registered with the application, products it opened).
     * Called when the node is removed or the dialog is closed. The default implementation does nothing.
     */
    default void dispose() {
    }
}
