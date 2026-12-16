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
package org.esa.snap.graphbuilder.rcp.dialogs.support;

import com.bc.ceres.binding.ConversionException;
import com.bc.ceres.binding.Converter;
import com.bc.ceres.binding.ConverterRegistry;
import com.bc.ceres.binding.Property;
import com.bc.ceres.binding.PropertyContainer;
import com.bc.ceres.binding.PropertyDescriptor;
import com.bc.ceres.binding.ValidationException;
import com.bc.ceres.binding.dom.DefaultDomConverter;
import com.bc.ceres.binding.dom.DomConverter;
import com.bc.ceres.binding.dom.DomElement;
import com.bc.ceres.binding.dom.XppDomElement;
import com.thoughtworks.xstream.io.xml.xppdom.XppDom;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.gpf.GPF;
import org.esa.snap.core.gpf.OperatorSpi;
import org.esa.snap.core.gpf.annotations.ParameterDescriptorFactory;
import org.esa.snap.core.gpf.graph.GraphException;
import org.esa.snap.core.gpf.graph.Node;
import org.esa.snap.core.gpf.graph.NodeSource;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.graphbuilder.gpf.ui.OperatorUI;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;

import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * Represents a node of the graph for the GraphBuilder
 * Stores, saves and loads the display position for the node
 * User: lveci
 * Date: Jan 17, 2008
 */
public class GraphNode {

    private final Node node;
    private final Map<String, Object> parameterMap = new HashMap<>(10);
    private OperatorUI operatorUI = null;
    // false when the operator is not installed: its configuration is then never rewritten
    private boolean operatorKnown = false;
    // parameter names (and aliases) declared by the operator
    private final Set<String> knownParameterNames = new HashSet<>();
    // parameter name or alias -> parameter (field) name
    private final Map<String, String> canonicalNames = new HashMap<>();
    // parameters whose value from the graph could not be converted: written back unchanged
    private final Set<String> unconvertibleNames = new HashSet<>();
    // what the UI wrote for a kept parameter at the first update; a different value later is a user edit
    private final Map<String, String> keptBaselines = new HashMap<>();
    // kept parameters the user has edited: the UI wins from then on
    private final Set<String> releasedNames = new HashSet<>();
    // parameters set by code (e.g. the batch target of each product), kept whatever the UI writes
    private final Set<String> fixedNames = new HashSet<>();
    // gpt template variable: the whole value is $name or ${name} (not e.g. Collocate's "${ORIGINAL_NAME}_M")
    private static final java.util.regex.Pattern TEMPLATE_VARIABLE =
            java.util.regex.Pattern.compile("\\$\\{?[A-Za-z_][A-Za-z0-9_.]*\\}?");
    // placeholders that operators resolve themselves, never gpt template variables
    private static final Set<String> OPERATOR_PLACEHOLDERS = new HashSet<>(java.util.Arrays.asList(
            "${ORIGINAL_NAME}", "${SLAVE_NUMBER_ID}", "${SECONDARY_NUMBER_ID}"));

    private int nodeWidth = 60;
    private int nodeHeight = 25;
    private int halfNodeHeight = 0;
    private int halfNodeWidth = 0;
    private static final int hotSpotSize = 10;
    private static final int halfHotSpotSize = hotSpotSize / 2;
    private int hotSpotOffset = 0;

    private Point displayPosition = new Point(0, 0);

    private XppDom displayParameters;
    //private static Color shadowColor = new Color(0, 0, 0, 64);

    public GraphNode(final Node n) throws IllegalArgumentException {
        node = n;
        displayParameters = new XppDom("node");
        displayParameters.setAttribute("id", node.getId());

        initParameters();
    }

    public void setOperatorUI(final OperatorUI ui) {
        operatorUI = ui;
    }

    public OperatorUI getOperatorUI() {
        return operatorUI;
    }

    private void initParameters() throws IllegalArgumentException {

        if (node.getConfiguration() == null) {
            // gpt accepts nodes without <parameters>
            node.setConfiguration(new XppDomElement("parameters"));
        }

        final OperatorSpi operatorSpi = GPF.getDefaultInstance().getOperatorSpiRegistry().getOperatorSpi(node.getOperatorName());
        if (operatorSpi == null) {
            SystemUtils.LOG.warning("Operator " + node.getOperatorName() + " of node " + node.getId() +
                    " is not installed; its parameters are kept unchanged");
            return;
        }
        operatorKnown = true;

        final ParameterDescriptorFactory parameterDescriptorFactory = new ParameterDescriptorFactory();
        final PropertyContainer valueContainer = PropertyContainer.createMapBacked(parameterMap,
                operatorSpi.getOperatorClass(), parameterDescriptorFactory);
        for (Property p : valueContainer.getProperties()) {
            final PropertyDescriptor descriptor = p.getDescriptor();
            knownParameterNames.add(descriptor.getName());
            canonicalNames.put(descriptor.getName(), descriptor.getName());
            if (descriptor.getAlias() != null) {
                knownParameterNames.add(descriptor.getAlias());
                canonicalNames.put(descriptor.getAlias(), descriptor.getName());
            }
        }

        final DomElement config = node.getConfiguration();
        final int count = config.getChildCount();
        for (int i = 0; i < count; ++i) {
            final DomElement child = config.getChild(i);
            final String name = child.getName();
            final String value = child.getValue();
            if (name == null || isTemplateElement(child)) {
                continue;
            }

            try {
                if (child.getChildCount() == 0) {
                    if (value == null) {
                        continue;
                    }
                    final Converter converter = getConverter(valueContainer, name);
                    if (converter == null) {
                        final String msg = "Graph parameter " + name + " not found for Operator " + operatorSpi.getOperatorAlias();
                        SystemUtils.LOG.warning(msg);
                    } else {
                        parameterMap.put(name, converter.parse(value));
                    }
                } else {
                    final DomConverter domConverter = getDomConverter(valueContainer, name);
                    if(domConverter != null) {
                        try {
                            final Object obj = domConverter.convertDomToValue(child, null);
                            parameterMap.put(name, obj);
                        } catch (Exception e) {
                            // kept as written in the graph instead of being lost on the next save
                            unconvertibleNames.add(canonicalName(name));
                            SystemUtils.LOG.log(Level.WARNING, "Unable to convert graph parameter " + name +
                                    "; it is kept unchanged", e);
                        }
                    } else {
                        final PropertyDescriptor descriptor = getDescriptor(valueContainer, name);
                        final Object array = parseArray(descriptor, child);
                        parameterMap.put(name, array);
                    }
                }

            } catch (ConversionException | ValidationException e) {
                throw new IllegalArgumentException("Invalid value for parameter " + name + " of node " +
                        node.getId() + ": " + e.getMessage(), e);
            }
        }
    }

    /**
     * Parses an array parameter written element-wise. The array is created with the declared component type
     * (e.g. String[], int[], BandDescriptor[]), not as an untyped Object[].
     */
    private static Object parseArray(final PropertyDescriptor descriptor, final DomElement child)
            throws ConversionException, ValidationException {
        final DomElement[] items = child.getChildren();
        Class<?> componentType = Object.class;
        Converter converter = null;
        if (descriptor != null && descriptor.getType().isArray()) {
            componentType = descriptor.getType().getComponentType();
            converter = ConverterRegistry.getInstance().getConverter(componentType);
        } else if (descriptor != null) {
            converter = descriptor.getConverter();
        }
        final Object array = Array.newInstance(componentType, items.length);
        for (int i = 0; i < items.length; i++) {
            final DomElement item = items[i];
            final Object value;
            if (converter != null) {
                value = item.getValue() == null ? null : converter.parse(item.getValue());
            } else if (componentType != Object.class && item.getChildCount() > 0) {
                // structure items such as BandMathsOp.BandDescriptor / Variable
                value = new DefaultDomConverter(componentType, new ParameterDescriptorFactory()).convertDomToValue(item, null);
            } else {
                value = item.getValue();
            }
            if (value != null || !componentType.isPrimitive()) {
                Array.set(array, i, value);
            }
        }
        return array;
    }

    /**
     * Elements the GraphBuilder UI cannot represent and which must be written back unchanged:
     * gpt template variables ({@code $input}) and references to other parameters ({@code refid}).
     */
    static boolean isTemplateElement(final DomElement element) {
        final String value = element.getValue();
        if (value != null) {
            final String v = value.trim();
            if (TEMPLATE_VARIABLE.matcher(v).matches() && !OPERATOR_PLACEHOLDERS.contains(v)) {
                return true;
            }
        }
        return element.getAttribute("refid") != null;
    }

    private String canonicalName(final String name) {
        final String canonical = canonicalNames.get(name);
        return canonical != null ? canonical : name;
    }

    private static PropertyDescriptor getDescriptor(final PropertyContainer valueContainer, final String name) {
        for (Property p : valueContainer.getProperties()) {
            final PropertyDescriptor descriptor = p.getDescriptor();
            if (descriptor != null && (descriptor.getName().equals(name) ||
                    (descriptor.getAlias() != null && descriptor.getAlias().equals(name)))) {
                return descriptor;
            }
        }
        return null;
    }

    private static Converter getConverter(final PropertyContainer valueContainer, final String name) {
        final Property[] properties = valueContainer.getProperties();

        for (Property p : properties) {

            final PropertyDescriptor descriptor = p.getDescriptor();
            if (descriptor != null && (descriptor.getName().equals(name) ||
                    (descriptor.getAlias() != null && descriptor.getAlias().equals(name)))) {
                return descriptor.getConverter();
            }
        }
        return null;
    }

    private static DomConverter getDomConverter(final PropertyContainer valueContainer, final String name) {
        final Property[] properties = valueContainer.getProperties();

        for (Property p : properties) {

            final PropertyDescriptor descriptor = p.getDescriptor();
            if (descriptor != null && (descriptor.getName().equals(name) ||
                    (descriptor.getAlias() != null && descriptor.getAlias().equals(name)))) {
                return descriptor.getDomConverter();
            }
        }
        return null;
    }

    void setDisplayParameters(final XppDom presentationXML) {
        for (XppDom params : presentationXML.getChildren()) {
            final String id = params.getAttribute("id");
            if (id != null && id.equals(node.getId())) {
                displayParameters = params;
                final XppDom dpElem = displayParameters.getChild("displayPosition");
                if (dpElem != null) {
                    displayPosition.x = parseCoordinate(dpElem.getAttribute("x"));
                    displayPosition.y = parseCoordinate(dpElem.getAttribute("y"));
                }
                return;
            }
        }
    }

    private static int parseCoordinate(final String value) {
        if (value == null) {
            return 0;
        }
        try {
            final float f = Float.parseFloat(value.trim());
            return Float.isFinite(f) ? Math.max(0, (int) f) : 0;
        } catch (NumberFormatException e) {
            SystemUtils.LOG.warning("Invalid node display position " + value);
            return 0;
        }
    }

    /**
     * Rewrites the node configuration from the operator UI. The UI is authoritative for every parameter the
     * operator declares. Elements it cannot represent are carried over unchanged: parameters unknown to the
     * installed operator, gpt template variables and refid references. Nodes whose operator is not installed
     * keep their configuration as loaded.
     */
    void updateParameters() throws GraphException {
        // a UI whose tab was never created has no parameters yet: the configuration is kept as loaded
        if (operatorUI != null && operatorKnown && operatorUI.getParameters() != null) {
            final XppDomElement uiConfig = new XppDomElement("parameters");
            updateParameterMap(uiConfig);

            final DomElement oldConfig = node.getConfiguration();
            final DomElement[] oldChildren = oldConfig != null ? oldConfig.getChildren() : new DomElement[0];
            // parameters kept as in the graph (templates, values that could not be converted), compared by
            // parameter name so that name and alias match; kept only until the user edits them in the UI
            final Set<String> keptNames = new HashSet<>(unconvertibleNames);
            for (DomElement oldChild : oldChildren) {
                if (oldChild.getName() != null && isTemplateElement(oldChild)) {
                    keptNames.add(canonicalName(oldChild.getName()));
                }
            }
            keptNames.removeAll(releasedNames);
            for (String kept : new ArrayList<>(keptNames)) {
                final String uiValue = uiValueOf(uiConfig, kept);
                final String baseline = keptBaselines.get(kept);
                if (baseline == null) {
                    keptBaselines.put(kept, uiValue);
                } else if (!baseline.equals(uiValue)) {
                    // the user changed the parameter: the UI value replaces the kept one
                    releasedNames.add(kept);
                    unconvertibleNames.remove(kept);
                    keptNames.remove(kept);
                }
            }
            keptNames.addAll(fixedNames);

            final XppDomElement config = new XppDomElement("parameters");
            for (DomElement child : uiConfig.getChildren()) {
                if (!keptNames.contains(canonicalName(child.getName()))) {
                    config.addChild(copyOf(child));
                }
            }
            for (DomElement oldChild : oldChildren) {
                final String name = oldChild.getName();
                if (name == null) {
                    continue;
                }
                final boolean kept = keptNames.contains(canonicalName(name));
                final boolean unknown = !knownParameterNames.contains(name) && config.getChild(name) == null;
                if ((kept && config.getChild(name) == null) || unknown) {
                    config.addChild(copyOf(oldChild));
                }
            }
            node.setConfiguration(config);
        }
    }

    private String uiValueOf(final DomElement uiConfig, final String canonical) {
        for (DomElement child : uiConfig.getChildren()) {
            if (child.getName() != null && canonical.equals(canonicalName(child.getName()))) {
                return child.toXml();
            }
        }
        return "";
    }

    /**
     * Marks a parameter set by code (e.g. by the batch dialog for each product) so that the operator UI does not
     * overwrite it.
     */
    void fixParameter(final String name) {
        fixedNames.add(canonicalName(name));
    }

    static DomElement copyOf(final DomElement element) {
        final XppDomElement copy = new XppDomElement(element.getName());
        for (String attr : element.getAttributeNames()) {
            copy.setAttribute(attr, element.getAttribute(attr));
        }
        if (element.getChildCount() == 0) {
            copy.setValue(element.getValue());
        } else {
            for (DomElement child : element.getChildren()) {
                copy.addChild(copyOf(child));
            }
        }
        return copy;
    }

    boolean isOperatorKnown() {
        return operatorKnown;
    }

    void assignParameters(final XppDom presentationXML) throws GraphException {

        updateParameters();
        assignDisplayParameters(presentationXML);
    }

    private void assignDisplayParameters(final XppDom presentationXML) {
        XppDom nodeElem = null;
        for (XppDom elem : presentationXML.getChildren()) {
            final String id = elem.getAttribute("id");
            if (id != null && id.equals(node.getId())) {
                nodeElem = elem;
                break;
            }
        }
        if (nodeElem == null) {
            presentationXML.addChild(displayParameters);
        }

        XppDom dpElem = displayParameters.getChild("displayPosition");
        if (dpElem == null) {
            dpElem = new XppDom("displayPosition");
            displayParameters.addChild(dpElem);
        }

        dpElem.setAttribute("y", String.valueOf(displayPosition.getY()));
        dpElem.setAttribute("x", String.valueOf(displayPosition.getX()));
    }

    /**
     * Gets the display position of a node
     *
     * @return Point The position of the node
     */
    public Point getPos() {
        return displayPosition;
    }

    /**
     * Sets the display position of a node and writes it to the xml
     *
     * @param p The position of the node
     */
    public void setPos(Point p) {
        displayPosition = p;
    }

    public Node getNode() {
        return node;
    }

    public int getWidth() {
        return nodeWidth;
    }

    public int getHeight() {
        return nodeHeight;
    }

    static int getHotSpotSize() {
        return hotSpotSize;
    }

    private int getHalfNodeWidth() {
        return halfNodeWidth;
    }

    int getHalfNodeHeight() {
        return halfNodeHeight;
    }

    private void setSize(final int width, final int height) {
        nodeWidth = width;
        nodeHeight = height;
        halfNodeHeight = nodeHeight / 2;
        halfNodeWidth = nodeWidth / 2;
        hotSpotOffset = halfNodeHeight - halfHotSpotSize;
    }

    int getHotSpotOffset() {
        return hotSpotOffset;
    }

    /**
     * Gets the unique node identifier.
     *
     * @return the identifier
     */
    public String getID() {
        return node.getId();
    }

    /**
     * Gets the name of the operator.
     *
     * @return the name of the operator.
     */
    public String getOperatorName() {
        return node.getOperatorName();
    }

    public Map<String, Object> getParameterMap() {
        return parameterMap;
    }

    public Map<String, Object> getOperatorUIParameterMap() {
        if (this.operatorUI == null) {
            return parameterMap;
        }
        this.operatorUI.updateParameters();
        return this.operatorUI.getParameters();
    }

    public List<String> getSources() {
        ArrayList<String> srcList = new ArrayList<>();
        for (NodeSource src: this.node.getSources()) {
            srcList.add(src.getSourceNodeId());
        }
        return srcList;
    }

    private boolean canConnect() {
        return !node.getOperatorName().equals("Read") && !node.getOperatorName().equals("ProductSet-Reader");
    }

    String getSourceName(final String sourceID) {

        for (int i = 0; i < node.getSources().length; ++i) {
            final NodeSource ns = node.getSource(i);
            if (ns.getSourceNodeId().equals(sourceID)) {
                return ns.getName();
            }
        }
        return null;
    }

    void setSourceName(final String sourceName, final String sourceID) {
        for (int i = 0; i < node.getSources().length; ++i) {
            final NodeSource ns = node.getSource(i);
            if (ns.getSourceNodeId().equals(sourceID)) {
                ns.setName(sourceName);
            }
        }
    }

    /**
     * Connects the node with the given id as a source. Connecting an existing source is a no-op, so the order of
     * sources (reference/secondary for stacking operators) is never changed. Source names are unique.
     */
    public void connectOperatorSource(final String id) {
        if(!canConnect() || id == null || id.equalsIgnoreCase(node.getId())) {
            return;
        }

        if (isSource(id)) {
            return;
        }

        node.addSource(new NodeSource(createUniqueSourceName(), id));
    }

    private String createUniqueSourceName() {
        final Set<String> names = new HashSet<>();
        for (NodeSource ns : node.getSources()) {
            names.add(ns.getName());
        }
        if (!names.contains("sourceProduct")) {
            return "sourceProduct";
        }
        int cnt = 1;
        while (names.contains("sourceProduct." + cnt)) {
            ++cnt;
        }
        return "sourceProduct." + cnt;
    }

    /**
     * Replaces every source reference to oldID by newID, keeping position and name.
     * If newID is already a source, the old reference is dropped instead.
     */
    void replaceOperatorSource(final String oldID, final String newID) {
        final NodeSource[] sources = node.getSources();
        boolean alreadySource = false;
        for (NodeSource ns : sources) {
            if (ns.getSourceNodeId().equalsIgnoreCase(newID)) {
                alreadySource = true;
            }
        }
        boolean changed = false;
        final List<NodeSource> newSources = new ArrayList<>(sources.length);
        for (NodeSource ns : sources) {
            if (ns.getSourceNodeId().equalsIgnoreCase(oldID)) {
                changed = true;
                if (!alreadySource) {
                    newSources.add(new NodeSource(ns.getName(), newID));
                    alreadySource = true;
                }
            } else {
                newSources.add(ns);
            }
        }
        if (changed) {
            for (NodeSource ns : sources) {
                node.removeSource(ns);
            }
            for (NodeSource ns : newSources) {
                node.addSource(ns);
            }
        }
    }

    /**
     * Replaces the source existingID by the given sources at the same position. The first replacement keeps the
     * name of the replaced source (e.g. "sourceProduct", so single-input operators still find their source);
     * further ones get unique names.
     */
    void substituteOperatorSource(final String existingID, final List<String> newIDs) {
        final NodeSource[] sources = node.getSources();
        final List<NodeSource> newSources = new ArrayList<>(sources.length + newIDs.size());
        final Set<String> names = new HashSet<>();
        for (NodeSource ns : sources) {
            names.add(ns.getName());
        }
        boolean replaced = false;
        for (NodeSource ns : sources) {
            if (!replaced && ns.getSourceNodeId().equalsIgnoreCase(existingID)) {
                replaced = true;
                boolean first = true;
                for (String id : newIDs) {
                    if (isSource(id)) {
                        continue;
                    }
                    String name = ns.getName();
                    if (!first) {
                        int cnt = 1;
                        while (names.contains("sourceProduct." + cnt)) {
                            ++cnt;
                        }
                        name = "sourceProduct." + cnt;
                    }
                    names.add(name);
                    newSources.add(new NodeSource(name, id));
                    first = false;
                }
            } else if (!ns.getSourceNodeId().equalsIgnoreCase(existingID)) {
                newSources.add(ns);
            }
        }
        if (!replaced) {
            return;
        }
        for (NodeSource ns : sources) {
            node.removeSource(ns);
        }
        for (NodeSource ns : newSources) {
            node.addSource(ns);
        }
    }

    private boolean isSource(final String id) {
        for (NodeSource ns : node.getSources()) {
            if (ns.getSourceNodeId().equalsIgnoreCase(id)) {
                return true;
            }
        }
        return false;
    }

    public void disconnectOperatorSources(final String id) {

        for (NodeSource ns : node.getSources()) {
            if (ns.getSourceNodeId().equalsIgnoreCase(id)) {
                node.removeSource(ns);
            }
        }
    }

    public void disconnectAllSources() {
        final NodeSource[] sources = node.getSources();
        for (NodeSource source : sources) {
            node.removeSource(source);
        }
    }

    boolean isNodeSource(final GraphNode source) {

        final NodeSource[] sources = node.getSources();
        for (NodeSource ns : sources) {
            if (ns.getSourceNodeId().equalsIgnoreCase(source.getID())) {
                return true;
            }
        }
        return false;
    }

    boolean hasSources() {
        return node.getSources().length > 0;
    }

    public UIValidation validateParameterMap() {
        if (operatorUI != null) {
            return operatorUI.validateParameters();
        }
        return new UIValidation(UIValidation.State.OK, "");
    }

    void setSourceProducts(final Product[] products) {
        if (operatorUI != null) {
            operatorUI.setSourceProducts(products);
        }
    }

    private void updateParameterMap(final XppDomElement parentElement) throws GraphException {
        //if(operatorUI.hasSourceProducts())
        operatorUI.updateParameters();
        operatorUI.convertToDOM(parentElement);
    }

    /**
     * Draw a GraphNode as a rectangle with a name
     *
     * @param g   The Java2D Graphics
     * @param col The color to draw
     */
    void drawNode(final Graphics2D g, final Color col) {
        final int x = displayPosition.x;
        final int y = displayPosition.y;

        g.setFont(g.getFont().deriveFont(Font.BOLD, 11));
        final FontMetrics metrics = g.getFontMetrics();
        final String name = node.getId();
        final Rectangle2D rect = metrics.getStringBounds(name, g);
        final int stringWidth = (int) rect.getWidth();
        setSize(Math.max(stringWidth, 50) + 10, 25);

        int step = 4;
        int alpha = 96;
        for (int i = 0; i < step; ++i) {
            g.setColor(new Color(0, 0, 0, alpha - (32 * i)));
            g.drawLine(x + i + 1, y + nodeHeight + i, x + nodeWidth + i - 1, y + nodeHeight + i);
            g.drawLine(x + nodeWidth + i, y + i, x + nodeWidth + i, y + nodeHeight + i);
        }

        Shape clipShape = new Rectangle(x, y, nodeWidth, nodeHeight);

        final Composite oldComposite = g.getComposite();
        g.setComposite(AlphaComposite.SrcAtop);
        g.setPaint(new GradientPaint(x, y, col, x + nodeWidth, y + nodeHeight, col.darker()));
        g.fill(clipShape);
        g.setComposite(oldComposite);

        g.setColor(Color.blue);
        g.draw3DRect(x, y, nodeWidth - 1, nodeHeight - 1, true);

        g.setColor(Color.BLACK);
        g.drawString(name, x + (nodeWidth - stringWidth) / 2, y + 15);
    }

    /**
     * Draws the hotspot where the user can join the node to a source node
     *
     * @param g   The Java2D Graphics
     * @param col The color to draw
     */
    void drawHeadHotspot(final Graphics g, final Color col) {
        final Point p = displayPosition;
        g.setColor(col);
        g.drawOval(p.x - halfHotSpotSize, p.y + hotSpotOffset, hotSpotSize, hotSpotSize);
    }

    /**
     * Draws the hotspot where the user can join the node to a source node
     *
     * @param g   The Java2D Graphics
     * @param col The color to draw
     */
    void drawTailHotspot(final Graphics g, final Color col) {
        final Point p = displayPosition;
        g.setColor(col);

        final int x = p.x + nodeWidth;
        final int y = p.y + halfNodeHeight;
        final int[] xpoints = {x, x + hotSpotOffset, x, x};
        final int[] ypoints = {y - halfHotSpotSize, y, y + halfHotSpotSize, y - halfHotSpotSize};
        g.fillPolygon(xpoints, ypoints, xpoints.length);
    }

    /**
     * Draw a line between source and target nodes
     *
     * @param g   The Java2D Graphics
     * @param src the source GraphNode
     */
    void drawConnectionLine(final Graphics2D g, final GraphNode src) {

        final Point nodePos = displayPosition;
        final Point srcPos = src.displayPosition;

        final int nodeEndX = nodePos.x + nodeWidth;
        final int nodeMidY = nodePos.y + halfNodeHeight;
        final int srcEndX = srcPos.x + src.getWidth();
        final int srcMidY = srcPos.y + src.getHalfNodeHeight();

        if (srcEndX <= nodePos.x) {
            if (srcPos.y > nodePos.y + nodeHeight) {
                // to UR
                drawArrow(g, nodePos.x + halfNodeWidth, nodePos.y + nodeHeight,
                        srcEndX, srcMidY);
            } else if (srcPos.y + src.getHeight() < nodePos.y) {
                // to DR
                drawArrow(g, nodePos.x + halfNodeWidth, nodePos.y,
                        srcEndX, srcMidY);
            } else {
                // to R
                drawArrow(g, nodePos.x, nodeMidY,
                        srcEndX, srcMidY);
            }
        } else if (srcPos.x >= nodeEndX) {
            if (srcPos.y > nodePos.y + nodeHeight) {
                // to UL
                drawArrow(g, nodePos.x + halfNodeWidth, nodePos.y + nodeHeight,
                        srcPos.x, srcPos.y + halfNodeHeight);
            } else if (srcPos.y + src.getHeight() < nodePos.y) {
                // to DL
                drawArrow(g, nodePos.x + halfNodeWidth, nodePos.y,
                        srcPos.x, srcPos.y + halfNodeHeight);
            } else {
                // to L
                drawArrow(g, nodeEndX, nodeMidY,
                        srcPos.x, srcPos.y + halfNodeHeight);
            }
        } else {
            if (srcPos.y > nodePos.y + nodeHeight) {
                // U
                drawArrow(g, nodePos.x + halfNodeWidth, nodePos.y + nodeHeight,
                        srcPos.x + src.getHalfNodeWidth(), srcPos.y);
            } else {
                // D
                drawArrow(g, nodePos.x + halfNodeWidth, nodePos.y,
                        srcPos.x + src.getHalfNodeWidth(), srcPos.y + src.getHeight());
            }
        }
    }

    /**
     * Draws an arrow head at the correct angle
     *
     * @param g     The Java2D Graphics
     * @param tailX position X on target node
     * @param tailY position Y on target node
     * @param headX position X on source node
     * @param headY position Y on source node
     */
    private static void drawArrow(final Graphics2D g, final int tailX, final int tailY, final int headX, final int headY) {

        final double t1 = Math.abs(headY - tailY);
        final double t2 = Math.abs(headX - tailX);
        double theta = Math.atan(t1 / t2);
        if (headX >= tailX) {
            if (headY > tailY)
                theta = Math.PI + theta;
            else
                theta = -(Math.PI + theta);
        } else if (headX < tailX && headY > tailY)
            theta = 2 * Math.PI - theta;
        final double cosTheta = Math.cos(theta);
        final double sinTheta = Math.sin(theta);

        final Point p2 = new Point(-8, -3);
        final Point p3 = new Point(-8, +3);

        int x = (int) Math.round((cosTheta * p2.x) - (sinTheta * p2.y));
        p2.y = (int) Math.round((sinTheta * p2.x) + (cosTheta * p2.y));
        p2.x = x;
        x = (int) Math.round((cosTheta * p3.x) - (sinTheta * p3.y));
        p3.y = (int) Math.round((sinTheta * p3.x) + (cosTheta * p3.y));
        p3.x = x;

        p2.translate(tailX, tailY);
        p3.translate(tailX, tailY);

        Stroke oldStroke = g.getStroke();
        g.setStroke(new BasicStroke(2));
        g.drawLine(tailX, tailY, headX, headY);
        g.drawLine(tailX, tailY, p2.x, p2.y);
        g.drawLine(p3.x, p3.y, tailX, tailY);
        g.setStroke(oldStroke);
    }

}
