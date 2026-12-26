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

import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.core.gpf.graph.NodeSource;
import org.esa.snap.core.util.StringUtils;
import org.esa.snap.graphbuilder.gpf.ui.OperatorUIRegistry;
import org.esa.snap.rcp.util.Dialogs;
import org.esa.snap.ui.help.HelpDisplayer;
import org.openide.filesystems.FileObject;

import javax.swing.ImageIcon;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingWorker;
import javax.swing.border.BevelBorder;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

/**
 * Draws and Edits the graph graphically
 * User: lveci
 * Date: Jan 15, 2008
 */
public class GraphPanel extends JPanel implements ActionListener, PopupMenuListener, MouseListener, MouseMotionListener {

    private final GraphExecuter graphEx;
    private JMenu addMenu;
    private Point lastMousePos = null;
    private final AddMenuListener addListener = new AddMenuListener(this);
    private final ConnectMenuListener connectListener = new ConnectMenuListener(this);
    private final RemoveSourceMenuListener removeSourceListener = new RemoveSourceMenuListener(this);

    private static final ImageIcon opIcon = new ImageIcon(GraphPanel.class.getClassLoader().
            getResource("org/esa/snap/graphbuilder/icons/operator.png"));
    private static final ImageIcon folderIcon = new ImageIcon(GraphPanel.class.getClassLoader().
            getResource("org/esa/snap/graphbuilder/icons/folder.png"));

    private static final Font font = new Font("Arial", Font.BOLD, 10);
    private static final Color opColor = new Color(0, 177, 255, 128);
    private static final Color selColor = new Color(200, 255, 200, 150);
    private static final char[] folderDelim = new char[]{'/'};//'\\'};

    private GraphNode selectedNode = null;
    // the node the context menu was opened on; hover changes while the menu is open must not retarget actions
    private GraphNode popupNode = null;
    private boolean showHeadHotSpot = false;
    private boolean showTailHotSpot = false;
    private boolean connectingSourceFromHead = false;
    private boolean connectingSourceFromTail = false;
    private Point connectingSourcePos = null;
    private GraphNode connectSourceTargetNode = null;
    private boolean showRightClickHelp = false;
    private final ActionFileSystem actionFileSystem;

    public GraphPanel(GraphExecuter graphExec) {

        graphEx = graphExec;

        createAddOpMenu();

        addMouseListener(this);
        addMouseMotionListener(this);

        actionFileSystem = new ActionFileSystem();
    }

    /**
     * Creates a menu containing the list of operators to the addMenu
     */
    private void createAddOpMenu() {
        addMenu = new JMenu("Add");
        final MenuThread menuThread = new MenuThread(addMenu, addListener, graphEx);
        menuThread.execute();
    }

    private static class MenuThread extends SwingWorker<List<String[]>, Object> {
        private final JMenu addMenu;
        private final AddMenuListener addListener;
        private final GraphExecuter graphEx;

        MenuThread(final JMenu addMenu, final AddMenuListener addListener, final GraphExecuter graphEx) {
            this.addMenu = addMenu;
            this.addListener = addListener;
            this.graphEx = graphEx;
        }

        /**
         * Collects (alias, category) pairs off the EDT; the menus are built on the EDT in done().
         */
        @Override
        protected List<String[]> doInBackground() {
            final Set<String> gpfOperatorSet = graphEx.GetOperatorList();
            final String[] gpfOperatorList = gpfOperatorSet.toArray(new String[0]);
            Arrays.sort(gpfOperatorList);

            final List<String[]> entries = new ArrayList<>();
            for (String anAlias : gpfOperatorList) {
                try {
                    if (!graphEx.isOperatorInternal(anAlias) && OperatorUIRegistry.showInGraphBuilder(anAlias)) {
                        entries.add(new String[]{anAlias, graphEx.getOperatorCategory(anAlias)});
                    }
                } catch (Exception e) {
                    SystemUtils.LOG.log(Level.WARNING, "Unable to add operator " + anAlias + " to the menu", e);
                }
            }
            return entries;
        }

        @Override
        protected void done() {
            final List<String[]> entries;
            try {
                entries = get();
            } catch (Exception e) {
                SystemUtils.LOG.log(Level.SEVERE, "Unable to create the operator menu", e);
                return;
            }
            for (String[] entry : entries) {
                final String category = entry[1];
                JMenu menu = addMenu;
                if (category != null && !category.isEmpty()) {
                    final String[] categoryPath = StringUtils.split(category, folderDelim, true);
                    for (String folder : categoryPath) {
                        menu = getMenuFolder(folder, menu);
                    }
                }

                final JMenuItem item = new JMenuItem(entry[0], opIcon);
                item.setHorizontalTextPosition(JMenuItem.RIGHT);
                item.addActionListener(addListener);
                menu.add(item);
            }
        }
    }

    private static JMenu getMenuFolder(final String folderName, final JMenu currentMenu) {
        int insertPnt = 0;
        for (int i = 0; i < currentMenu.getItemCount(); ++i) {
            JMenuItem item = currentMenu.getItem(i);
            if (item instanceof JMenu) {
                int comp = item.getText().compareToIgnoreCase(folderName);
                if (comp == 0) {
                    return (JMenu) item;
                } else if (comp < 0) {
                    insertPnt++;
                }
            }
        }

        final JMenu newMenu = new JMenu(folderName);
        newMenu.setIcon(folderIcon);
        currentMenu.insert(newMenu, insertPnt);
        return newMenu;
    }

    private boolean isEditable() {
        if (graphEx.isExecuting()) {
            Toolkit.getDefaultToolkit().beep();
            return false;
        }
        return true;
    }

    private void addOperatorAction(String name) {
        if (!isEditable()) return;
        final GraphNode newGraphNode = graphEx.addOperator(name);
        newGraphNode.setPos(lastMousePos != null ? lastMousePos : new Point(20, 20));
        repaint();
    }

    private void removeSourceAction(String id) {
        if (popupNode != null && isEditable()) {
            // disconnect by id: the source may refer to a node that no longer exists
            popupNode.disconnectOperatorSources(id);
            graphEx.notifyConnection();
            repaint();
        }
    }

    private void autoConnectGraph() {
        if (!isEditable()) return;
        if (!graphEx.getGraphNodeList().isGraphComplete()) {
            graphEx.autoConnectGraph();
            repaint();
        }
    }

    /**
     * Handles menu item pressed events
     *
     * @param event the action event
     */
    public void actionPerformed(ActionEvent event) {

        final String name = event.getActionCommand();
        final GraphNode node = popupNode;
        if (node == null) {
            return;
        }
        switch (name) {
            case "Delete":
                if (isEditable()) {
                    graphEx.removeOperator(node);
                    if (selectedNode == node) {
                        selectedNode = null;
                    }
                    repaint();
                }
                break;
            case "Operator Help":
                callOperatorHelp(node.getOperatorName());
                break;
        }
    }

    private void callOperatorHelp(final String operatorName) {
        FileObject file = ActionFileSystem.findOperatorFile(operatorName);
        if(file != null) {
            HelpDisplayer.show((String) file.getAttribute("helpId"));
        } else {
            Dialogs.showWarning("Operator help for " + operatorName +" not found.");
        }
    }

    private void checkPopup(MouseEvent e) {
        if (e.isPopupTrigger()) {

            final JPopupMenu popup = new JPopupMenu();
            popup.add(addMenu);

            popupNode = findNode(e.getPoint());
            final GraphNode selectedNode = popupNode;
            if (selectedNode != null) {
                final JMenuItem item = new JMenuItem("Delete");
                popup.add(item);
                item.setHorizontalTextPosition(JMenuItem.RIGHT);
                item.addActionListener(this);

                if(actionFileSystem.getOperatorFile(selectedNode.getOperatorName()) != null) {
                    final JMenuItem operatorHelp = new JMenuItem("Operator Help");
                    popup.add(operatorHelp);
                    operatorHelp.setHorizontalTextPosition(JMenuItem.RIGHT);
                    operatorHelp.addActionListener(this);
                }

                final NodeSource[] sources = selectedNode.getNode().getSources();
                if (sources.length > 0) {
                    final JMenu removeSourcedMenu = new JMenu("Remove Source");
                    for (NodeSource ns : sources) {
                        final JMenuItem nsItem = new JMenuItem(ns.getSourceNodeId());
                        removeSourcedMenu.add(nsItem);
                        nsItem.setHorizontalTextPosition(JMenuItem.RIGHT);
                        nsItem.addActionListener(removeSourceListener);
                    }
                    popup.add(removeSourcedMenu);
                }
            }

            if (!graphEx.getGraphNodeList().isGraphComplete()) {
                final JMenuItem connectItem = new JMenuItem("Connect Graph", null);
                connectItem.setHorizontalTextPosition(JMenuItem.RIGHT);
                connectItem.addActionListener(connectListener);
                popup.add(connectItem);
            }

            popup.setLabel("Justification");
            popup.setBorder(new BevelBorder(BevelBorder.RAISED));
            popup.addPopupMenuListener(this);
            popup.show(this, e.getX(), e.getY());
            showRightClickHelp = false;
        }
    }

    private static final int MARGIN = 100;

    /**
     * Grows with the graph, so that every node can be scrolled to.
     */
    @Override
    public Dimension getPreferredSize() {
        final Dimension size = new Dimension(super.getPreferredSize());
        for (GraphNode n : graphEx.getGraphNodes()) {
            size.width = Math.max(size.width, n.getPos().x + n.getWidth() + MARGIN);
            size.height = Math.max(size.height, n.getPos().y + n.getHeight() + MARGIN);
        }
        return size;
    }

    public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
    }

    public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
    }

    public void popupMenuCanceled(PopupMenuEvent e) {
    }

    /**
     * Paints the panel component
     *
     * @param g The Graphics
     */
    @Override
    protected void paintComponent(java.awt.Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        

        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        drawGraph(g2, graphEx.getGraphNodes());
    }

    /**
     * Draw the graphical representation of the Graph
     *
     * @param g        the Graphics
     * @param nodeList the list of graphNodes
     */
    private void drawGraph(Graphics2D g, GraphNode[] nodeList) {

        g.setFont(font);
        if (showRightClickHelp || nodeList.length == 0) {
            drawHelp(g);
        }
        if(nodeList.length == 0)
            return;

        for (GraphNode n : nodeList) {

            if (n == selectedNode)
                n.drawNode(g, selColor);
            else
                n.drawNode(g, opColor);
        }

        // first pass sets the Size in drawNode according to string length
        for (GraphNode n : nodeList) {
            // connect source nodes
            g.setColor(Color.red);
            final NodeSource[] nSources = n.getNode().getSources();
            for (NodeSource nSource : nSources) {
                final GraphNode srcNode = graphEx.getGraphNodeList().findGraphNode(nSource.getSourceNodeId());
                if (srcNode != null)
                    n.drawConnectionLine(g, srcNode);
            }
        }

        if (showHeadHotSpot && selectedNode != null) {
            selectedNode.drawHeadHotspot(g, Color.red);
        }
        if (showTailHotSpot && selectedNode != null) {
            selectedNode.drawTailHotspot(g, Color.red);
        }
        if (connectingSourceFromHead && connectSourceTargetNode != null) {
            final Point p1 = connectSourceTargetNode.getPos();
            final Point p2 = connectingSourcePos;
            if (p1 != null && p2 != null) {
                g.setColor(Color.red);
                g.drawLine(p1.x, p1.y + connectSourceTargetNode.getHalfNodeHeight(), p2.x, p2.y);
            }
        } else if (connectingSourceFromTail && connectSourceTargetNode != null) {
            final Point p1 = connectSourceTargetNode.getPos();
            final Point p2 = connectingSourcePos;
            if (p1 != null && p2 != null) {
                g.setColor(Color.red);
                g.drawLine(p1.x + connectSourceTargetNode.getWidth(),
                        p1.y + connectSourceTargetNode.getHalfNodeHeight(),
                        p2.x, p2.y);
            }
        }
    }

    public void showRightClickHelp(boolean flag) {
        showRightClickHelp = flag;
    }

    private void drawHelp(final Graphics g) {
        // the panel is larger than its scroll pane: centre in the visible part
        final Rectangle visible = getVisibleRect();
        final int x = visible.x + visible.width / 2;
        final int y = visible.y + visible.height / 2;

        final FontMetrics metrics = g.getFontMetrics();
        final String name = "Right click here to add an operator";
        final Rectangle2D rect = metrics.getStringBounds(name, g);
        final int stringWidth = (int) rect.getWidth();

        g.setColor(Color.black);
        g.drawString(name, x - stringWidth / 2, y);
    }

    /**
     * Handle mouse pressed event
     *
     * @param e the mouse event
     */
    public void mousePressed(MouseEvent e) {
        checkPopup(e);

        if (connectSourceTargetNode != null && !graphEx.isExecuting()) {
            if (showHeadHotSpot) {
                connectingSourceFromHead = true;
            } else if (showTailHotSpot) {
                connectingSourceFromTail = true;
            }
        }

        lastMousePos = e.getPoint();
    }

    /**
     * Handle mouse clicked event
     *
     * @param e the mouse event
     */
    public void mouseClicked(MouseEvent e) {
        checkPopup(e);
        showRightClickHelp = false;

        if (e.getButton() == 1 && selectedNode != null) {
            graphEx.setSelectedNode(selectedNode);
        }
    }

    public void mouseEntered(MouseEvent e) {
    }

    public void mouseExited(MouseEvent e) {
    }

    /**
     * Handle mouse released event
     *
     * @param e the mouse event
     */
    public void mouseReleased(MouseEvent e) {
        checkPopup(e);

        boolean connected = false;
        final GraphNode n = findNode(e.getPoint());
        if (connectSourceTargetNode != null && n != null && n != connectSourceTargetNode && !graphEx.isExecuting()) {
            // head: the dragged-from node gets n as source; tail: n gets the dragged-from node as source
            final GraphNode target = connectingSourceFromHead ? connectSourceTargetNode : n;
            final GraphNode source = connectingSourceFromHead ? n : connectSourceTargetNode;
            if (connectingSourceFromHead || connectingSourceFromTail) {
                if (graphEx.getGraphNodeList().wouldCreateCycle(target, source)) {
                    Toolkit.getDefaultToolkit().beep();
                } else {
                    final int before = target.getNode().getSources().length;
                    target.connectOperatorSource(source.getID());
                    // readers accept no sources: only a real new connection re-initialises the graph
                    connected = target.getNode().getSources().length > before;
                    if (!connected) {
                        Toolkit.getDefaultToolkit().beep();
                    }
                }
            }
        }
        connectingSourceFromHead = false;
        connectingSourceFromTail = false;
        connectSourceTargetNode = null;
        showHeadHotSpot = false;
        showTailHotSpot = false;
        if (connected && graphEx.getGraphNodeList().isGraphComplete()) {
            graphEx.notifyConnection();
        }

        revalidate();       // a node may have been moved beyond the current size
        repaint();
    }

    /**
     * Handle mouse dragged event
     *
     * @param e the mouse event
     */
    public void mouseDragged(MouseEvent e) {

        if (selectedNode != null && lastMousePos != null && !connectingSourceFromHead && !connectingSourceFromTail) {
            // keep nodes reachable: never drag to negative coordinates
            final Point p = new Point(Math.max(0, e.getX() - (lastMousePos.x - selectedNode.getPos().x)),
                    Math.max(0, e.getY() - (lastMousePos.y - selectedNode.getPos().y)));
            selectedNode.setPos(p);
            lastMousePos = e.getPoint();
            repaint();
        }
        if (connectingSourceFromHead || connectingSourceFromTail) {
            connectingSourcePos = e.getPoint();
            repaint();
        }
    }

    /**
     * Handle mouse moved event
     *
     * @param e the mouse event
     */
    public void mouseMoved(MouseEvent e) {

        GraphNode n = findNode(e.getPoint());
        if (n == null && showTailHotSpot && selectedNode != null &&
                isWithinRect(selectedNode.getPos(), selectedNode.getWidth() + GraphNode.getHotSpotSize(),
                        selectedNode.getHeight(), e.getPoint())) {
            n = selectedNode;       // on the tail triangle, which is drawn beside the node
        }
        if (selectedNode != n) {
            showHeadHotSpot = false;
            showTailHotSpot = false;
            selectedNode = n;

            repaint();
        }
        if (selectedNode != null) {
            final int hotspotSize = GraphNode.getHotSpotSize();
            final Point headPoint = new Point(n.getPos().x, n.getPos().y + selectedNode.getHotSpotOffset());
            final Point tailPoint = new Point(n.getPos().x + n.getWidth() - hotspotSize, n.getPos().y + selectedNode.getHotSpotOffset());
            final boolean onTail = isWithinRect(tailPoint, 2 * hotspotSize, hotspotSize, e.getPoint());

            if (isWithinRect(headPoint, hotspotSize, hotspotSize, e.getPoint())) {
                showHeadHotSpot = true;
                connectSourceTargetNode = selectedNode;
                repaint();
            } else if (onTail) {
                showTailHotSpot = true;
                connectSourceTargetNode = selectedNode;
                repaint();
            } else if (showHeadHotSpot || showTailHotSpot) {
                showHeadHotSpot = false;
                showTailHotSpot = false;
                repaint();
            }
        }
    }

    /**
     * Finds the top-most node at p (nodes are painted in list order, so the last one is on top).
     */
    private GraphNode findNode(Point p) {
        final GraphNode[] nodes = graphEx.getGraphNodes();
        for (int i = nodes.length - 1; i >= 0; i--) {
            final GraphNode n = nodes[i];
            if (isWithinRect(n.getPos(), n.getWidth(), n.getHeight(), p))
                return n;
        }
        return null;
    }

    private static boolean isWithinRect(Point o, int width, int height, Point p) {
        return p.x > o.x && p.y > o.y && p.x < o.x + width && p.y < o.y + height;
    }

    static class AddMenuListener implements ActionListener {

        final GraphPanel graphPanel;

        AddMenuListener(GraphPanel panel) {
            graphPanel = panel;
        }

        public void actionPerformed(java.awt.event.ActionEvent event) {
            graphPanel.addOperatorAction(event.getActionCommand());
        }
    }

    static class ConnectMenuListener implements ActionListener {

        final GraphPanel graphPanel;

        ConnectMenuListener(GraphPanel panel) {
            graphPanel = panel;
        }

        public void actionPerformed(java.awt.event.ActionEvent event) {
            graphPanel.autoConnectGraph();
        }
    }

    static class RemoveSourceMenuListener implements ActionListener {

        final GraphPanel graphPanel;

        RemoveSourceMenuListener(GraphPanel panel) {
            graphPanel = panel;
        }

        public void actionPerformed(java.awt.event.ActionEvent event) {
            graphPanel.removeSourceAction(event.getActionCommand());
        }
    }
}
