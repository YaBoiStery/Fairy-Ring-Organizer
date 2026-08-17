package com.fairyringorganizer;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.List;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Draws the manual-sort grip without adding custom children to Jagex's fairy-ring widgets.
 * Jagex rebuilds the Configure child list during interface scripts, so injected Widget children
 * are not durable. An overlay is purely client-side presentation and follows the stable hitboxes
 * calculated by FairyRingDragController.
 */
@Singleton
public class FairyRingDragOverlay extends Overlay
{
    private static final Color GRIP_COLOR = new Color(0xFF981F);
    private static final Color GRIP_SHADOW = new Color(0, 0, 0, 180);
    // Inventory-like drag feedback: a soft lighter-brown wash marks the row being moved,
    // while a brighter brown bar shows the exact slot that will receive it on release.
    private static final Color DRAGGED_ROW_FILL = new Color(188, 145, 88, 72);
    private static final Color DRAGGED_ROW_BORDER = new Color(232, 194, 139, 180);
    private static final Color DROP_MARKER_FILL = new Color(214, 171, 107, 220);
    private static final Color DROP_MARKER_BORDER = new Color(255, 221, 166, 230);

    private final FairyRingDragController dragController;

    @Inject
    public FairyRingDragOverlay(FairyRingDragController dragController)
    {
        this.dragController = dragController;
        setPosition(OverlayPosition.DYNAMIC);
        setLayer(OverlayLayer.ABOVE_WIDGETS);
        setPriority(PRIORITY_HIGH);
    }

    @Override
    public Dimension render(Graphics2D graphics)
    {
        FairyRingDragController.DragVisual dragVisual = dragController.getDragVisual();
        if (dragVisual != null)
        {
            drawDragPreview(graphics, dragVisual);
        }

        List<Rectangle> handles = dragController.getVisibleHandleBounds();
        for (Rectangle bounds : handles)
        {
            drawGrip(graphics, bounds);
        }
        return null;
    }

    private static void drawDragPreview(Graphics2D graphics, FairyRingDragController.DragVisual dragVisual)
    {
        Rectangle source = dragVisual.getSourceHighlight();
        if (source != null && !source.isEmpty())
        {
            graphics.setColor(DRAGGED_ROW_FILL);
            graphics.fillRoundRect(source.x, source.y, source.width, source.height, 4, 4);
            graphics.setColor(DRAGGED_ROW_BORDER);
            graphics.drawRoundRect(source.x, source.y,
                Math.max(0, source.width - 1), Math.max(0, source.height - 1), 4, 4);
        }

        Rectangle marker = dragVisual.getInsertionMarker();
        if (marker != null && !marker.isEmpty())
        {
            graphics.setColor(DROP_MARKER_FILL);
            graphics.fillRoundRect(marker.x, marker.y, marker.width, marker.height, 4, 4);
            graphics.setColor(DROP_MARKER_BORDER);
            graphics.drawRoundRect(marker.x, marker.y,
                Math.max(0, marker.width - 1), Math.max(0, marker.height - 1), 4, 4);
        }
    }

    private static void drawGrip(Graphics2D graphics, Rectangle bounds)
    {
        // Three short horizontal bars: visually equivalent to a compact "drag" handle and
        // independent of RuneScape font glyph support. Keep it within the same mouse target.
        int left = bounds.x + 2;
        int right = bounds.x + Math.max(7, bounds.width - 2);
        int centerY = bounds.y + bounds.height / 2;

        graphics.setColor(GRIP_SHADOW);
        graphics.drawLine(left + 1, centerY - 3 + 1, right + 1, centerY - 3 + 1);
        graphics.drawLine(left + 1, centerY + 1, right + 1, centerY + 1);
        graphics.drawLine(left + 1, centerY + 3 + 1, right + 1, centerY + 3 + 1);

        graphics.setColor(GRIP_COLOR);
        graphics.drawLine(left, centerY - 3, right, centerY - 3);
        graphics.drawLine(left, centerY, right, centerY);
        graphics.drawLine(left, centerY + 3, right, centerY + 3);
    }
}
