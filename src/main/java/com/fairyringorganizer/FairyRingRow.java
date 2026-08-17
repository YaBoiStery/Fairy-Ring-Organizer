package com.fairyringorganizer;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.runelite.api.widgets.Widget;

/**
 * A logical row in one of the two Jagex fairy ring containers.
 * A row can contain more than one top-level widget; offsets are retained while the row moves.
 */
public final class FairyRingRow
{
    private final String code;
    private final FairyRingSection section;
    private final Widget container;
    private int baseY;
    private final List<RowWidget> widgets;
    private final Widget labelWidget;

    public FairyRingRow(
        String code,
        FairyRingSection section,
        Widget container,
        int baseY,
        int nativeOriginalY,
        List<Widget> widgets,
        Widget labelWidget)
    {
        this.code = code;
        this.section = section;
        this.container = container;
        this.baseY = baseY;
        List<RowWidget> positioned = new ArrayList<>();
        for (Widget widget : widgets)
        {
            // Preserve the widget's *rendered* native geometry, not its originalY input.
            // The fairy-ring code and destination-label widgets can share originalY while
            // ending up at different relative Y coordinates because of their positioning
            // modes. Using relativeY keeps the exact native two-line row presentation.
            // setForcedPosition(-1, -1) is RuneLite's documented clear sentinel. During
            // a favorite/unfavorite rebuild the old row widgets can briefly report -1 for
            // their relative coordinates before Jagex revalidates them. Using those -1s as
            // real geometry produces enormous negative offsets and stacks the entire list.
            // Fall back to the newly rebuilt native original coordinates for that transient
            // window; on a settled interface the normal relative coordinates are used.
            int effectiveX = FairyRingWidgetScanner.effectiveRelativeX(widget);
            int relativeY = widget.getRelativeY();
            int originalOffset = widget.getOriginalY() - nativeOriginalY;
            int candidateY = relativeY >= 0 ? relativeY : widget.getOriginalY();

            // An unfavorite rebuild can leave one half of a logical row on the previous
            // Organizer coordinate while the destination label has already returned to its
            // native position. This can happen even when the stale member still reports a
            // non-negative relativeY, so checking only for the (-1,-1) clear sentinel is not
            // sufficient. Native members of a fairy-ring row share essentially the same Y;
            // if either the original or rendered candidate is far from the label anchor,
            // normalize that member back onto the row rather than preserving a bogus offset.
            int effectiveY;
            if (Math.abs(originalOffset) > 8 || Math.abs(candidateY - baseY) > 16)
            {
                effectiveY = baseY;
            }
            else
            {
                effectiveY = candidateY;
            }
            positioned.add(new RowWidget(
                widget,
                effectiveX,
                effectiveY - baseY));
        }
        this.widgets = Collections.unmodifiableList(positioned);
        this.labelWidget = labelWidget;
    }

    public String getCode()
    {
        return code;
    }

    public FairyRingSection getSection()
    {
        return section;
    }

    public Widget getContainer()
    {
        return container;
    }

    public int getBaseY()
    {
        return baseY;
    }

    public Widget getLabelWidget()
    {
        return labelWidget;
    }

    /** Package-level access for native-state snapshots; callers must stay on the client thread. */
    List<Widget> getMemberWidgets()
    {
        List<Widget> result = new ArrayList<>();
        for (RowWidget positioned : widgets)
        {
            result.add(positioned.widget);
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Returns the visible bounds occupied by the widgets in this logical row.
     * Calculated on the client thread so drag placement does not rely on one specific
     * Jagex child (such as the destination-name text) always existing.
     */
    public Rectangle getBounds()
    {
        Rectangle result = null;
        for (RowWidget positioned : widgets)
        {
            Rectangle bounds = positioned.widget.getBounds();
            if (bounds == null || bounds.isEmpty())
            {
                continue;
            }

            result = result == null ? new Rectangle(bounds) : result.union(bounds);
        }
        return result;
    }

    /**
     * Height of the logical row using the normalized member offsets captured at scan time.
     * Unlike Widget#getBounds(), this does not depend on stale screen bounds while RuneLite
     * is clearing/reapplying forced positions during an in-place list rebuild.
     */
    public int getLogicalHeight()
    {
        int minY = 0;
        int maxY = 0;
        boolean seen = false;
        for (RowWidget positioned : widgets)
        {
            if (positioned.widget == null || positioned.widget.isSelfHidden())
            {
                continue;
            }

            int height = Math.max(0, positioned.widget.getHeight());
            if (!seen)
            {
                minY = positioned.offsetY;
                maxY = positioned.offsetY + height;
                seen = true;
            }
            else
            {
                minY = Math.min(minY, positioned.offsetY);
                maxY = Math.max(maxY, positioned.offsetY + height);
            }
        }
        return seen ? Math.max(1, maxY - minY) : 1;
    }

    public void moveTo(int newBaseY)
    {
        for (RowWidget positioned : widgets)
        {
            // RuneLite's forced position is intentionally used instead of repeatedly
            // rewriting originalY. Every member here was discovered inside the Fairy Ring Travel
            // Log by FairyRingWidgetScanner; this changes row position only, not width/height or
            // any game-world/combat/inventory click zone.
            positioned.widget.setForcedPosition(positioned.relativeX, newBaseY + positioned.offsetY);
        }
        baseY = newBaseY;
    }

    private static final class RowWidget
    {
        private final Widget widget;
        private final int relativeX;
        private final int offsetY;

        private RowWidget(Widget widget, int relativeX, int offsetY)
        {
            this.widget = widget;
            this.relativeX = relativeX;
            this.offsetY = offsetY;
        }
    }
}
