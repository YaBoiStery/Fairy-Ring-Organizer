package com.fairyringorganizer;

import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;

/**
 * Implements local drag grips for manual ordering inside the Fairy Ring Travel Log.
 *
 * Mouse events that begin on the Organizer-drawn grip are consumed so they cannot fall through
 * to the underlying row. No synthetic MouseEvent is dispatched and no RuneScape widget op or
 * teleport action is invoked; a completed drag only persists a code order in ConfigManager.
 */
@Slf4j
@Singleton
public class FairyRingDragController
{
    static final int HANDLE_WIDTH = 12;
    static final int HANDLE_HEIGHT = 12;
    // The native favorite/add heart occupies the upper-left of each row. The manual
    // reorder grip lives directly underneath it, beside the destination text.
    static final int HANDLE_X = 2;
    static final int HANDLE_Y_OFFSET = 15;
    // A press on the grip is only an armed drag. The user must move vertically by this
    // many pixels before preview/reorder behavior begins, matching the feel of native
    // inventory dragging and preventing a simple click from changing the order.
    static final int DRAG_START_THRESHOLD = 6;

    private final Client client;
    private final MouseManager mouseManager;
    private final ClientThread clientThread;
    private final FairyRingOrganizerConfig config;
    private final FairyRingOrderService orderService;

    private final Map<FairyRingSection, List<FairyRingRow>> rowsBySection = new EnumMap<>(FairyRingSection.class);
    private final Map<FairyRingSection, Widget> containersBySection = new EnumMap<>(FairyRingSection.class);
    private final Map<FairyRingSection, LayoutSignature> layoutSignatures = new EnumMap<>(FairyRingSection.class);
    // Row spans belong to the destination row, not to a fixed slot. Keeping them beside the
    // live rows lets a Manual drop repack only the affected section without clearing every
    // forced position and briefly exposing Jagex's intermediate icon state.
    private final Map<FairyRingSection, Map<String, Integer>> rowSpansBySection = new EnumMap<>(FairyRingSection.class);

    // Mouse callbacks do not run on the RuneLite client thread. Cache bounds on the
    // client thread so the AWT listener never inspects live Widget state.
    private final Map<String, HandleTarget> activeHandleTargets = new ConcurrentHashMap<>();
    // Screen-space row geometry is cached separately from handle visibility so the drag preview
    // can show an insertion point even when a row itself is partially outside the scroll viewport.
    private final Map<String, RowTarget> activeRowTargets = new ConcurrentHashMap<>();
    private final Map<FairyRingSection, List<String>> orderedCodesBySection = new ConcurrentHashMap<>();
    private final Map<FairyRingSection, Rectangle> viewportBoundsBySection = new ConcurrentHashMap<>();
    private volatile DragState dragState;

    private final MouseAdapter mouseListener = new MouseAdapter()
    {
        @Override
        public MouseEvent mousePressed(MouseEvent event)
        {
            if (!SwingUtilities.isLeftMouseButton(event))
            {
                return event;
            }

            DragState state = findHandle(event.getX(), event.getY());
            if (state == null)
            {
                return event;
            }

            dragState = state;
            event.consume();
            return event;
        }

        @Override
        public MouseEvent mouseDragged(MouseEvent event)
        {
            DragState state = dragState;
            if (state == null)
            {
                return event;
            }

            state.lastMouseY = event.getY();
            if (!state.active
                && Math.abs(state.lastMouseY - state.pressMouseY) >= DRAG_START_THRESHOLD)
            {
                state.active = true;
            }

            // The grip is Organizer-owned local UI. Consume every movement that began on it
            // so the underlying Fairy Ring row never receives a partial click/drag.
            event.consume();
            return event;
        }

        @Override
        public MouseEvent mouseReleased(MouseEvent event)
        {
            DragState completed = dragState;
            if (completed == null)
            {
                return event;
            }

            completed.lastMouseY = event.getY();
            dragState = null;
            event.consume();

            // A click (or tiny hand jitter) is deliberately a no-op. Only a drag that
            // crossed the activation threshold is allowed to save a new order.
            if (completed.active)
            {
                clientThread.invokeLater(() -> completeDrag(completed));
            }
            return event;
        }
    };

    @Inject
    public FairyRingDragController(
        Client client,
        MouseManager mouseManager,
        ClientThread clientThread,
        FairyRingOrganizerConfig config,
        FairyRingOrderService orderService)
    {
        this.client = client;
        this.mouseManager = mouseManager;
        this.clientThread = clientThread;
        this.config = config;
        this.orderService = orderService;
        rowsBySection.put(FairyRingSection.FAVORITES, new ArrayList<>());
        rowsBySection.put(FairyRingSection.REMAINING, new ArrayList<>());
    }

    public void start()
    {
        // This listener only observes/consumes the user's real mouse events when they begin on
        // Organizer's overlay grip. It never dispatches or synthesizes mouse input.
        mouseManager.registerMouseListener(mouseListener);
    }

    public void stop()
    {
        mouseManager.unregisterMouseListener(mouseListener);

        // Plugin shutdown may be initiated outside the RuneLite client thread. Do not
        // touch live widgets here; FairyRingInterfaceController.restoreNative() performs
        // the visual cleanup on the client thread. Clearing these thread-safe/local
        // mouse targets immediately prevents any further drag from being recognized.
        dragState = null;
        activeHandleTargets.clear();
        activeRowTargets.clear();
        orderedCodesBySection.clear();
        viewportBoundsBySection.clear();
        rowSpansBySection.clear();
    }

    /** Must be called on the RuneLite client thread. */
    public void updateRows(FairyRingSection section, List<FairyRingRow> rows, SortMode mode, boolean draggingAllowed)
    {
        updateRows(section, rows, mode, draggingAllowed, null);
    }

    /** Must be called on the RuneLite client thread. */
    public void updateRows(
        FairyRingSection section,
        List<FairyRingRow> rows,
        SortMode mode,
        boolean draggingAllowed,
        Map<String, Integer> rowSpans)
    {
        rowsBySection.put(section, new ArrayList<>(rows));
        if (rows.isEmpty())
        {
            rowSpansBySection.remove(section);
        }
        else if (rowSpans != null && !rowSpans.isEmpty())
        {
            rowSpansBySection.put(section, new java.util.HashMap<>(rowSpans));
        }
        else if (!rowSpansBySection.containsKey(section))
        {
            rowSpansBySection.put(section, deriveDisplayedRowSpans(rows));
        }
        List<String> orderedCodes = new ArrayList<>();
        for (FairyRingRow row : rows)
        {
            orderedCodes.add(row.getCode());
        }
        orderedCodesBySection.put(section, java.util.Collections.unmodifiableList(orderedCodes));

        if (rows.isEmpty())
        {
            containersBySection.remove(section);
            layoutSignatures.remove(section);
        }
        else
        {
            containersBySection.put(section, rows.get(0).getContainer());
        }
        boolean manual = draggingAllowed && mode == SortMode.MANUAL && config.showDragHandles();
        String sectionPrefix = section.name() + ':';
        Set<String> liveKeys = new HashSet<>();

        // Deactivate this section first; current rows will be added back below.
        activeHandleTargets.keySet().removeIf(key -> key.startsWith(sectionPrefix));
        activeRowTargets.keySet().removeIf(key -> key.startsWith(sectionPrefix));
        viewportBoundsBySection.remove(section);
        if (!manual && dragState != null && dragState.section == section)
        {
            dragState = null;
        }

        for (FairyRingRow row : rows)
        {
            String key = handleKey(row);
            liveKeys.add(key);

            if (!manual)
            {
                continue;
            }

            // Keep the drag target local to RuneLite instead of injecting a custom Widget child.
            // Jagex rebuilds the fairy-ring dynamic child list and deletes injected children;
            // FairyRingDragOverlay renders the persistent visual grip and drag preview from the
            // cached screen-space geometry produced here.
            cacheRowAndHandleBounds(key, section, row);
        }

        // Remove stale targets left by an older membership/interface build.
        activeHandleTargets.keySet().removeIf(key -> key.startsWith(sectionPrefix) && !liveKeys.contains(key));
        activeRowTargets.keySet().removeIf(key -> key.startsWith(sectionPrefix) && !liveKeys.contains(key));

        Widget container = containersBySection.get(section);
        if (container != null && manual)
        {
            layoutSignatures.put(section, LayoutSignature.capture(container, visibleViewportBounds(container)));
        }
        else
        {
            layoutSignatures.remove(section);
        }
    }

    /**
     * ClientTick-safe fast path. Only the two section containers are sampled every frame.
     * Individual handle bounds are refreshed only after scrolling, resizing, or moving the
     * list container, avoiding dozens of widget reads/allocations every 20 ms.
     */
    public void refreshHandleBoundsIfLayoutChanged()
    {
        for (FairyRingSection section : FairyRingSection.values())
        {
            Widget container = containersBySection.get(section);
            LayoutSignature previous = layoutSignatures.get(section);
            if (container == null || previous == null || previous.matches(container, visibleViewportBounds(container)))
            {
                continue;
            }

            refreshSectionHandleBounds(section);
            layoutSignatures.put(section, LayoutSignature.capture(container, visibleViewportBounds(container)));
        }
    }

    private void refreshSectionHandleBounds(FairyRingSection section)
    {
        String prefix = section.name() + ':';
        activeHandleTargets.keySet().removeIf(key -> key.startsWith(prefix));
        activeRowTargets.keySet().removeIf(key -> key.startsWith(prefix));
        viewportBoundsBySection.remove(section);

        List<FairyRingRow> rows = rowsBySection.get(section);
        if (rows == null)
        {
            return;
        }

        for (FairyRingRow row : rows)
        {
            cacheRowAndHandleBounds(handleKey(row), section, row);
        }
    }

    public void cancelActiveDrag()
    {
        dragState = null;
    }

    public void clear()
    {
        dragState = null;
        activeHandleTargets.clear();
        activeRowTargets.clear();
        orderedCodesBySection.clear();
        viewportBoundsBySection.clear();
        containersBySection.clear();
        layoutSignatures.clear();
        rowSpansBySection.clear();
        rowsBySection.get(FairyRingSection.FAVORITES).clear();
        rowsBySection.get(FairyRingSection.REMAINING).clear();
    }

    private void cacheRowAndHandleBounds(String key, FairyRingSection section, FairyRingRow row)
    {
        Widget container = row.getContainer();
        Rectangle containerBounds = container == null ? null : container.getBounds();
        if (container == null || containerBounds == null || containerBounds.isEmpty())
        {
            activeHandleTargets.remove(key);
            activeRowTargets.remove(key);
            return;
        }

        Rectangle viewportBounds = visibleViewportBounds(container);
        if (viewportBounds == null || viewportBounds.isEmpty())
        {
            activeHandleTargets.remove(key);
            activeRowTargets.remove(key);
            return;
        }
        viewportBoundsBySection.put(section, new Rectangle(viewportBounds));

        int rowTop = containerBounds.y + row.getBaseY() - container.getScrollY();
        int rowHeight = Math.max(1, row.getLogicalHeight());

        // Keep the preview lane inside the list content and stop before the native scrollbar.
        int laneLeft = Math.max(containerBounds.x, viewportBounds.x);
        int laneRight = Math.min(containerBounds.x + containerBounds.width,
            viewportBounds.x + viewportBounds.width);
        Widget scrollbar = client.getWidget(InterfaceID.FairyringsLog.SCROLLBAR);
        Rectangle scrollbarBounds = scrollbar == null || scrollbar.isHidden() ? null : scrollbar.getBounds();
        if (scrollbarBounds != null && !scrollbarBounds.isEmpty() && scrollbarBounds.x > laneLeft)
        {
            laneRight = Math.min(laneRight, scrollbarBounds.x);
        }
        int laneWidth = Math.max(1, laneRight - laneLeft);

        Rectangle fullRowBounds = new Rectangle(laneLeft, rowTop, laneWidth, rowHeight);
        Rectangle visibleRowBounds = fullRowBounds.intersection(viewportBounds);
        activeRowTargets.put(key, new RowTarget(section, row.getCode(), fullRowBounds, visibleRowBounds));

        // Overlay graphics do not inherit Jagex's scroll-widget clipping. Calculate the grip at
        // the row's current scrolled screen position, then only expose it when the complete
        // 12x12 target is inside the actual visible Fairy Ring list viewport. This keeps both
        // the painted grip and its mouse target from floating above/below the Travel Log when
        // a row scrolls out of view.
        int x = containerBounds.x + HANDLE_X;
        int y = rowTop + HANDLE_Y_OFFSET;
        Rectangle desiredBounds = new Rectangle(x, y, HANDLE_WIDTH, HANDLE_HEIGHT);

        if (!viewportBounds.contains(desiredBounds))
        {
            activeHandleTargets.remove(key);
            return;
        }

        activeHandleTargets.put(key, new HandleTarget(section, row.getCode(), desiredBounds));
    }

    /**
     * Returns the screen-space rectangle in which this section is actually visible. The Fairy
     * Ring favorites/remaining widgets are scroll contents, so their own bounds can move outside
     * the Travel Log while scrolling. Intersecting their ancestor bounds supplies normal Jagex
     * clipping, and the shared Fairy Ring scrollbar supplies an additional stable vertical clip.
     */
    private Rectangle visibleViewportBounds(Widget container)
    {
        Rectangle clip = null;
        for (Widget parent = container.getParent(); parent != null; parent = parent.getParent())
        {
            Rectangle bounds = parent.getBounds();
            if (bounds == null || bounds.isEmpty())
            {
                continue;
            }

            clip = clip == null ? new Rectangle(bounds) : clip.intersection(bounds);
            if (clip.isEmpty())
            {
                return clip;
            }
        }

        // The Favorites and Remaining sections share the same visible scroll window. Use the
        // scrollbar's fixed screen-space vertical range so an overlay grip can never render in
        // the title/header or outside the Travel Log merely because the content widget itself
        // has scrolled there.
        Widget scrollbar = client.getWidget(InterfaceID.FairyringsLog.SCROLLBAR);
        Rectangle scrollbarBounds = scrollbar == null || scrollbar.isHidden() ? null : scrollbar.getBounds();
        if (scrollbarBounds != null && !scrollbarBounds.isEmpty())
        {
            Rectangle verticalClip = new Rectangle(
                0, scrollbarBounds.y, Math.max(1, client.getCanvasWidth()), scrollbarBounds.height);
            clip = clip == null ? verticalClip : clip.intersection(verticalClip);
        }

        // Fallback for an unexpected future hierarchy: keep the handle constrained to the
        // section widget rather than allowing an unbounded overlay target.
        return clip == null ? new Rectangle(container.getBounds()) : clip;
    }

    List<Rectangle> getVisibleHandleBounds()
    {
        List<Rectangle> bounds = new ArrayList<>();
        for (HandleTarget target : activeHandleTargets.values())
        {
            if (target != null && target.bounds != null && !target.bounds.isEmpty())
            {
                bounds.add(new Rectangle(target.bounds));
            }
        }
        return bounds;
    }

    /**
     * Returns an immutable screen-space preview for the current drag. The overlay uses this to
     * highlight the row being moved and draw a lighter-brown insertion marker at the exact slot
     * that completeDrag() will save if the mouse is released now.
     */
    DragVisual getDragVisual()
    {
        DragState state = dragState;
        if (state == null || !state.active)
        {
            return null;
        }

        DropPlan plan = calculateDropPlan(state);
        if (plan == null)
        {
            return null;
        }

        RowTarget source = activeRowTargets.get(state.section.name() + ':' + state.code);
        Rectangle viewport = viewportBoundsBySection.get(state.section);

        /*
         * Once a drag has activated, the held-row preview belongs to the mouse, not to the
         * scrolling list. Keep the press-time row rectangle as the visual anchor and translate
         * it only by the mouse's vertical displacement. If the user wheel-scrolls while holding
         * the mouse still, the list moves underneath this rectangle while the rectangle stays
         * under the cursor. This matches native inventory-style dragging much more closely.
         */
        Rectangle sourceHighlight = null;
        Rectangle pressBounds = state.pressSourceBounds;
        if (pressBounds != null && !pressBounds.isEmpty())
        {
            int mouseDeltaY = state.lastMouseY - state.pressMouseY;
            int laneX = source == null || source.fullBounds == null
                ? pressBounds.x : source.fullBounds.x;
            int laneWidth = source == null || source.fullBounds == null
                ? pressBounds.width : source.fullBounds.width;
            sourceHighlight = new Rectangle(
                laneX,
                pressBounds.y + mouseDeltaY,
                laneWidth,
                pressBounds.height);

            if (viewport != null && !viewport.isEmpty())
            {
                sourceHighlight = sourceHighlight.intersection(viewport);
                if (sourceHighlight.isEmpty())
                {
                    sourceHighlight = null;
                }
            }
        }

        if (viewport == null || viewport.isEmpty())
        {
            return sourceHighlight == null ? null : new DragVisual(sourceHighlight, null);
        }

        Rectangle lane = plan.referenceLane;
        if (lane == null || lane.isEmpty())
        {
            return new DragVisual(sourceHighlight, null);
        }

        Rectangle insertion = new Rectangle(lane.x, plan.insertionY - 2, lane.width, 5)
            .intersection(viewport);
        if (insertion.isEmpty())
        {
            insertion = null;
        }
        return new DragVisual(sourceHighlight, insertion);
    }

    private DragState findHandle(int x, int y)
    {
        for (HandleTarget target : activeHandleTargets.values())
        {
            if (target.bounds.contains(x, y))
            {
                RowTarget source = activeRowTargets.get(target.section.name() + ':' + target.code);
                Rectangle sourceBounds = source == null || source.fullBounds == null
                    ? null : new Rectangle(source.fullBounds);
                return new DragState(target.section, target.code, y, sourceBounds);
            }
        }
        return null;
    }

    /** Runs on the RuneLite client thread. */
    private void completeDrag(DragState state)
    {
        DropPlan plan = calculateDropPlan(state);
        if (plan == null)
        {
            return;
        }

        int sourceIndex = plan.currentOrder.indexOf(state.code);
        if (sourceIndex < 0 || sourceIndex == plan.targetIndex)
        {
            // The user activated a drag but never crossed a neighboring row's snap point.
            // Do not rewrite configuration for a no-op drop.
            return;
        }

        List<String> movedOrder = orderService.move(
            state.section, plan.currentOrder, state.code, plan.targetIndex);
        if (movedOrder.isEmpty())
        {
            return;
        }

        // Do not schedule a full Configure refresh for a local Manual reorder. A full refresh
        // begins by clearing forced positions in BOTH sections, which can expose Jagex's
        // intermediate image-widget state for a frame (Remaining icons vanish
        // and a green add-favourite heart can flash). We already have every live row and its
        // native span, so repack only the section that changed and refresh its local hitboxes.
        applyManualOrderLocally(state.section, movedOrder);
    }

    private void applyManualOrderLocally(FairyRingSection section, List<String> orderedCodes)
    {
        applyOrderLocally(section, orderedCodes, SortMode.MANUAL, true);
        if (config.debugDiagnostics())
        {
            log.debug("Fairy Ring Organizer: manual order saved: section={} codes={}",
                section, String.join(",", orderedCodes));
        }
    }

    /**
     * Applies a sort-mode transition using the already-settled live rows for only the affected
     * section. This intentionally avoids InterfaceController.refreshNow(), whose first step clears
     * forced positions in BOTH sections and can briefly expose Jagex's native green heart/icon
     * state before the Organizer permutation is restored.
     *
     * @return true when a live section was available and the transition was applied locally.
     */
    public boolean applySortModeLocally(FairyRingSection section, SortMode mode, boolean draggingAllowed)
    {
        List<FairyRingRow> currentRows = rowsBySection.get(section);
        if (currentRows == null || currentRows.isEmpty())
        {
            return false;
        }

        List<String> visibleCodes = new ArrayList<>();
        for (FairyRingRow row : currentRows)
        {
            visibleCodes.add(row.getCode());
        }

        List<String> orderedCodes = orderService.sortCodes(visibleCodes, section, mode);
        if (orderedCodes.isEmpty())
        {
            return false;
        }

        applyOrderLocally(section, orderedCodes, mode, draggingAllowed);
        if (config.debugDiagnostics())
        {
            log.debug("Fairy Ring Organizer: sort changed: section={} mode={}", section, mode);
        }
        return true;
    }

    private void applyOrderLocally(
        FairyRingSection section, List<String> orderedCodes, SortMode mode, boolean draggingAllowed)
    {
        List<FairyRingRow> currentRows = rowsBySection.get(section);
        if (currentRows == null || currentRows.isEmpty())
        {
            return;
        }

        Map<String, FairyRingRow> byCode = new java.util.HashMap<>();
        int nextY = Integer.MAX_VALUE;
        for (FairyRingRow row : currentRows)
        {
            byCode.put(row.getCode(), row);
            nextY = Math.min(nextY, row.getBaseY());
        }
        if (nextY == Integer.MAX_VALUE)
        {
            return;
        }

        Map<String, Integer> spans = rowSpansBySection.get(section);
        if (spans == null || spans.isEmpty())
        {
            spans = deriveDisplayedRowSpans(currentRows);
            rowSpansBySection.put(section, spans);
        }

        List<FairyRingRow> reorderedRows = new ArrayList<>();
        for (String code : orderedCodes)
        {
            FairyRingRow row = byCode.remove(code);
            if (row == null)
            {
                continue;
            }

            row.moveTo(nextY);
            reorderedRows.add(row);
            nextY += Math.max(1, spans.getOrDefault(code, Math.max(32, row.getLogicalHeight())));
        }

        // Normal sort transitions operate against the same complete live section. If a future
        // client change leaves an unmatched row, append it rather than dropping it from local
        // state or forcing a full cross-section refresh solely for that defensive edge case.
        for (FairyRingRow row : currentRows)
        {
            if (!byCode.containsKey(row.getCode()))
            {
                continue;
            }
            row.moveTo(nextY);
            reorderedRows.add(row);
            nextY += Math.max(1, spans.getOrDefault(row.getCode(), Math.max(32, row.getLogicalHeight())));
            byCode.remove(row.getCode());
        }

        updateRows(section, reorderedRows, mode, draggingAllowed, spans);
    }

    /**
     * Derives the destination-owned vertical footprint from the currently displayed layout.
     * InterfaceController normally supplies the authoritative native spans. This fallback is
     * retained for safety if updateRows is ever called by a future path without that map.
     */
    private static Map<String, Integer> deriveDisplayedRowSpans(List<FairyRingRow> rows)
    {
        Map<String, Integer> result = new java.util.HashMap<>();
        if (rows == null || rows.isEmpty())
        {
            return result;
        }

        List<FairyRingRow> ordered = new ArrayList<>(rows);
        ordered.sort(java.util.Comparator.comparingInt(FairyRingRow::getBaseY));
        List<Integer> trailingPads = new ArrayList<>();
        for (int i = 0; i + 1 < ordered.size(); i++)
        {
            FairyRingRow row = ordered.get(i);
            int span = Math.max(1, ordered.get(i + 1).getBaseY() - row.getBaseY());
            result.put(row.getCode(), span);
            trailingPads.add(Math.max(0, span - row.getLogicalHeight()));
        }

        FairyRingRow last = ordered.get(ordered.size() - 1);
        int pad = 3;
        if (!trailingPads.isEmpty())
        {
            trailingPads.sort(Integer::compareTo);
            pad = trailingPads.get(trailingPads.size() / 2);
        }
        result.put(last.getCode(), Math.max(1, last.getLogicalHeight() + pad));
        return result;
    }

    /**
     * Calculates both the saved target index and the matching visual insertion position from the
     * same cached geometry. Keeping these together guarantees the brown preview cannot advertise
     * a different destination than the order that will actually be written on mouse release.
     */
    private DropPlan calculateDropPlan(DragState state)
    {
        List<String> current = orderedCodesBySection.get(state.section);
        if (current == null || current.isEmpty() || !current.contains(state.code))
        {
            return null;
        }

        String sourceKey = state.section.name() + ':' + state.code;
        RowTarget source = activeRowTargets.get(sourceKey);
        if (source == null || source.fullBounds == null || source.fullBounds.isEmpty())
        {
            return null;
        }

        /*
         * Treat the dragged row's CENTER as following the mouse displacement from the
         * PRESS-TIME row position. Do not re-anchor this center to source.fullBounds after a
         * scroll: source.fullBounds intentionally moves with the list, while the held row should
         * stay under a stationary cursor. Neighboring RowTargets are still refreshed on scroll,
         * so they move underneath this fixed dragged center and the insertion slot updates.
         */
        int mouseDeltaY = state.lastMouseY - state.pressMouseY;
        Rectangle dragAnchor = state.pressSourceBounds == null
            ? source.fullBounds : state.pressSourceBounds;
        double draggedCenterY = dragAnchor.getCenterY() + mouseDeltaY;

        List<String> remaining = new ArrayList<>(current);
        remaining.remove(state.code);

        // Each neighboring row center is a snap threshold. Until the dragged row's center
        // crosses one of those centers, the placement marker remains on its current slot.
        int target = remaining.size();
        for (int index = 0; index < remaining.size(); index++)
        {
            RowTarget rowTarget = activeRowTargets.get(state.section.name() + ':' + remaining.get(index));
            Rectangle bounds = rowTarget == null ? null : rowTarget.fullBounds;
            if (bounds != null && draggedCenterY < bounds.getCenterY())
            {
                target = index;
                break;
            }
        }

        int boundedTarget = Math.max(0, Math.min(target, remaining.size()));

        /*
         * Make the placement marker direction-aware, matching the visual language of
         * dragging through a native list:
         *
         * - moving UP:    draw on the TOP edge of the row the dragged entry would precede;
         * - moving DOWN:  draw on the BOTTOM edge of the row the dragged entry would follow.
         *
         * boundedTarget is still the one authoritative saved insertion index. This block
         * only chooses which physical edge represents that same insertion boundary.
         */
        int sourceIndex = current.indexOf(state.code);
        boolean movingUp = boundedTarget < sourceIndex
            || (boundedTarget == sourceIndex && mouseDeltaY < 0);
        boolean movingDown = boundedTarget > sourceIndex
            || (boundedTarget == sourceIndex && mouseDeltaY > 0);

        Rectangle referenceLane = source.fullBounds;
        int insertionY = movingUp
            ? source.fullBounds.y
            : source.fullBounds.y + source.fullBounds.height;

        if (movingUp && boundedTarget >= 0 && boundedTarget < current.size())
        {
            // Inserting at index N while moving upward means the dragged row will appear
            // immediately BEFORE the row currently occupying index N.
            String slotCode = current.get(boundedTarget);
            RowTarget slot = activeRowTargets.get(state.section.name() + ':' + slotCode);
            if (slot != null && slot.fullBounds != null && !slot.fullBounds.isEmpty())
            {
                referenceLane = slot.fullBounds;
                insertionY = slot.fullBounds.y;
            }
        }
        else if (movingDown && boundedTarget >= 0 && boundedTarget < current.size())
        {
            // Inserting at index N while moving downward means the dragged row will appear
            // immediately AFTER the row currently occupying index N.
            String slotCode = current.get(boundedTarget);
            RowTarget slot = activeRowTargets.get(state.section.name() + ':' + slotCode);
            if (slot != null && slot.fullBounds != null && !slot.fullBounds.isEmpty())
            {
                referenceLane = slot.fullBounds;
                insertionY = slot.fullBounds.y + slot.fullBounds.height;
            }
        }

        return new DropPlan(new ArrayList<>(current), boundedTarget, insertionY,
            referenceLane == null ? null : new Rectangle(referenceLane));
    }

    private static String handleKey(FairyRingRow row)
    {
        return row.getSection().name() + ':' + row.getCode();
    }

    private static final class LayoutSignature
    {
        private final int scrollY;
        private final Rectangle bounds;
        private final Rectangle viewportBounds;

        private LayoutSignature(int scrollY, Rectangle bounds, Rectangle viewportBounds)
        {
            this.scrollY = scrollY;
            this.bounds = bounds;
            this.viewportBounds = viewportBounds;
        }

        private static LayoutSignature capture(Widget container, Rectangle viewport)
        {
            Rectangle bounds = container.getBounds();
            return new LayoutSignature(
                container.getScrollY(),
                bounds == null ? null : new Rectangle(bounds),
                viewport == null ? null : new Rectangle(viewport));
        }

        private boolean matches(Widget container, Rectangle currentViewport)
        {
            if (container.getScrollY() != scrollY)
            {
                return false;
            }
            Rectangle currentBounds = container.getBounds();
            if (!(bounds == null ? currentBounds == null : bounds.equals(currentBounds)))
            {
                return false;
            }
            return viewportBounds == null ? currentViewport == null : viewportBounds.equals(currentViewport);
        }

        @Override
        public boolean equals(Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof LayoutSignature))
            {
                return false;
            }
            LayoutSignature that = (LayoutSignature) other;
            if (scrollY != that.scrollY)
            {
                return false;
            }
            if (!(bounds == null ? that.bounds == null : bounds.equals(that.bounds)))
            {
                return false;
            }
            return viewportBounds == null ? that.viewportBounds == null : viewportBounds.equals(that.viewportBounds);
        }

        @Override
        public int hashCode()
        {
            int result = 31 * scrollY + (bounds == null ? 0 : bounds.hashCode());
            return 31 * result + (viewportBounds == null ? 0 : viewportBounds.hashCode());
        }
    }

    private static final class RowTarget
    {
        private final FairyRingSection section;
        private final String code;
        private final Rectangle fullBounds;
        private final Rectangle visibleBounds;

        private RowTarget(FairyRingSection section, String code, Rectangle fullBounds, Rectangle visibleBounds)
        {
            this.section = section;
            this.code = code;
            this.fullBounds = new Rectangle(fullBounds);
            this.visibleBounds = visibleBounds == null ? null : new Rectangle(visibleBounds);
        }
    }

    private static final class DropPlan
    {
        private final List<String> currentOrder;
        private final int targetIndex;
        private final int insertionY;
        private final Rectangle referenceLane;

        private DropPlan(List<String> currentOrder, int targetIndex, int insertionY, Rectangle referenceLane)
        {
            this.currentOrder = currentOrder;
            this.targetIndex = targetIndex;
            this.insertionY = insertionY;
            this.referenceLane = referenceLane;
        }
    }

    static final class DragVisual
    {
        private final Rectangle sourceHighlight;
        private final Rectangle insertionMarker;

        private DragVisual(Rectangle sourceHighlight, Rectangle insertionMarker)
        {
            this.sourceHighlight = sourceHighlight == null ? null : new Rectangle(sourceHighlight);
            this.insertionMarker = insertionMarker == null ? null : new Rectangle(insertionMarker);
        }

        Rectangle getSourceHighlight()
        {
            return sourceHighlight == null ? null : new Rectangle(sourceHighlight);
        }

        Rectangle getInsertionMarker()
        {
            return insertionMarker == null ? null : new Rectangle(insertionMarker);
        }
    }

    private static final class HandleTarget
    {
        private final FairyRingSection section;
        private final String code;
        private final Rectangle bounds;

        private HandleTarget(FairyRingSection section, String code, Rectangle bounds)
        {
            this.section = section;
            this.code = code;
            this.bounds = bounds;
        }
    }

    private static final class DragState
    {
        private final FairyRingSection section;
        private final String code;
        private final int pressMouseY;
        private final Rectangle pressSourceBounds;
        private volatile int lastMouseY;
        private volatile boolean active;

        private DragState(FairyRingSection section, String code, int mouseY, Rectangle sourceBounds)
        {
            this.section = section;
            this.code = code;
            this.pressMouseY = mouseY;
            this.pressSourceBounds = sourceBounds == null ? null : new Rectangle(sourceBounds);
            this.lastMouseY = mouseY;
        }
    }
}
