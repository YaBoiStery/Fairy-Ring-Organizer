package com.fairyringorganizer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.FontTypeFace;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;

/**
 * Applies ordering and labels to Jagex's existing Fairy Ring Travel Log list widgets.
 *
 * Scope is limited to the Favorites/Remaining rows, their divider, and scroll presentation.
 * The fairy-ring dials, confirm/teleport control, game-world click zones, and unrelated game
 * interfaces are never moved or resized. During Search, Jagex remains the sole owner of row
 * visibility and filtered-list geometry.
 */
public class FairyRingInterfaceController
{
    private final Client client;
    private final ClientThread clientThread;
    private final FairyRingOrganizerConfig config;
    private final FairyRingWidgetScanner scanner;
    private final FairyRingOrderService orderService;
    private final FairyRingLabelService labelService;
    private final FairyRingDragController dragController;
    private final FairyRingSearchController searchController;
    private final FairyRingNativeStateService nativeStateService;
    private final FairyRingFavoriteStateService favoriteStateService;

    private boolean refreshPending;
    private boolean interfaceActive;
    private boolean initialRenderRefreshPending;
    private boolean fairyBuildCallbackSeen;
    private boolean refreshOnNextGameTick;
    private boolean deferCurrentBuildToGameTick;
    private boolean waitForNativeGeometry;
    private Widget dividerOverrideWidget;
    // Search owns row visibility/compaction. While non-empty search text is present,
    // Organizer deliberately yields row positioning to the native interface and only
    // resumes saved ordering once the search is cleared.
    private boolean searchPresentationActive;

    @Inject
    public FairyRingInterfaceController(
        Client client,
        ClientThread clientThread,
        FairyRingOrganizerConfig config,
        FairyRingWidgetScanner scanner,
        FairyRingOrderService orderService,
        FairyRingLabelService labelService,
        FairyRingDragController dragController,
        FairyRingSearchController searchController,
        FairyRingNativeStateService nativeStateService,
        FairyRingFavoriteStateService favoriteStateService)
    {
        this.client = client;
        this.clientThread = clientThread;
        this.config = config;
        this.scanner = scanner;
        this.orderService = orderService;
        this.labelService = labelService;
        this.dragController = dragController;
        this.searchController = searchController;
        this.nativeStateService = nativeStateService;
        this.favoriteStateService = favoriteStateService;
    }

    /**
     * Marks the interface as active. Jagex can finish/rebuild the log after WidgetLoaded, so
     * a one-shot game-tick fallback is armed here. The script callback path can still apply
     * sooner when it is emitted, but the game-tick pass guarantees a final post-build layout.
     */
    public void onWidgetLoaded()
    {
        interfaceActive = true;

        // Reopening with an existing search is fundamentally different from a normal open:
        // Jagex is already responsible for compacting the filtered result set. Do not arm a
        // normal Organizer permutation that can briefly move those filtered widgets.
        if (searchController.isSearchActive() || searchController.isSearchInputPending())
        {
            enterSearchPresentation();
            initialRenderRefreshPending = false;
            refreshOnNextGameTick = false;
            return;
        }

        searchPresentationActive = false;
        // Do not wait for the next 600 ms game tick for the first Organizer layout.
        // BeforeRender runs after the interface-building client scripts but before the frame is
        // painted, giving us a chance to replace the native order before the player sees it.
        initialRenderRefreshPending = true;
        refreshOnNextGameTick = true;
    }

    /**
     * First-open fast path. The Configure widgets must exist before they can be sorted, so it is
     * impossible to reorder them before Jagex constructs them. What we can do is apply the first
     * permutation at RuneLite's BeforeRender boundary: after the construction scripts have run,
     * but before that frame is drawn. This removes the visible native-order -> Organizer-order
     * flash without weakening the slower GameTick safeguards used for in-place favorite rebuilds.
     */
    public void onBeforeRender()
    {
        if (!interfaceActive)
        {
            return;
        }

        // Search/filter presentation is native-owned. This is intentionally idempotent and
        // performs no sort/repack, so even if Jagex runs its filter script repeatedly while
        // the text box has focus there is nothing for the two layouts to fight over.
        if (searchController.isSearchActive() || searchController.isSearchInputPending())
        {
            enterSearchPresentation();
            initialRenderRefreshPending = false;
            refreshOnNextGameTick = false;
            refreshPending = false;
            return;
        }

        if (!initialRenderRefreshPending)
        {
            return;
        }

        refreshNow();

        // A successful scan/capture means the rows existed and were laid out. Cancel the
        // fallback/delayed pass so it cannot clear and reapply the same positions a frame later.
        if (nativeStateService.hasLiveState() && !waitForNativeGeometry)
        {
            initialRenderRefreshPending = false;
            refreshOnNextGameTick = false;
            refreshPending = false;
        }
    }

    /**
     * Called from the fairy-ring filter callbacks while Jagex is constructing list rows.
     *
     * If the interface is already Organizer-sorted, those still-live widgets can retain forced
     * coordinates while Jagex rebuilds the Favorites/Remaining membership after a heart click.
     * The build script then sees a mixture of native and Organizer geometry, and a later scan can
     * faithfully preserve that corrupted mixture. Clear our live presentation on the *first*
     * callback of each build burst so Jagex completes the rebuild against native coordinates.
     */
    public void onFairyRingBuildCallback()
    {
        interfaceActive = true;
        boolean searchActive = searchController.isSearchActive();
        boolean firstKeyPending = !searchActive && searchController.isSearchInputPending();

        if (searchActive || firstKeyPending)
        {
            // The filter callback can run repeatedly while the search field has focus. Enter
            // native-owned search presentation once, then leave every later callback alone.
            // firstKeyPending covers the one-frame gap before FAIRYRINGS_SEARCHSTRING updates,
            // but only after stripping RuneScape's otherwise-always-present '*' cursor marker.
            enterSearchPresentation();
            fairyBuildCallbackSeen = true;
            refreshOnNextGameTick = false;
            return;
        }

        if (searchPresentationActive)
        {
            // Search has just been cleared. Jagex is rebuilding the full native list now; wait
            // for this script to finish, then apply the saved Organizer order exactly once.
            searchPresentationActive = false;
            deferCurrentBuildToGameTick = false;
            waitForNativeGeometry = false;
            dragController.clear();
            nativeStateService.clearForcedPositions();
            clearDividerOverride();
            nativeStateService.clear();
            fairyBuildCallbackSeen = true;
            refreshOnNextGameTick = false;
            return;
        }

        if (!fairyBuildCallbackSeen)
        {
            // A favorite/unfavorite rebuilds the already-open log in place. If Organizer has
            // live state, do not race the middle of that rebuild. Clear our presentation
            // immediately, but defer the next permutation until the next GameTick so Jagex has
            // completed its native membership/layout pass first.
            deferCurrentBuildToGameTick = nativeStateService.hasLiveState();
            if (deferCurrentBuildToGameTick)
            {
                waitForNativeGeometry = true;
            }
            dragController.clear();
            nativeStateService.clearForcedPositions();
            clearDividerOverride();
            nativeStateService.clear();
        }

        fairyBuildCallbackSeen = true;
        refreshOnNextGameTick = true;
    }

    /**
     * ScriptPostFired is the earliest reliable point after the row-building callback's script
     * has completed. Coalesce all row callbacks into one post-script Organizer refresh.
     */
    public void onScriptPostFired()
    {
        if (!fairyBuildCallbackSeen)
        {
            return;
        }

        fairyBuildCallbackSeen = false;

        // Native search/filter layout is intentionally left untouched. ScriptPostFired can
        // happen many times while typing (including for whitespace); never enqueue a sort here.
        if (searchController.isSearchActive() || searchController.isSearchInputPending() || searchPresentationActive)
        {
            return;
        }

        if (deferCurrentBuildToGameTick)
        {
            // Keep refreshOnNextGameTick armed. An immediate invokeLater refresh here is early
            // enough to catch partially compacted rows when a Favorite is removed.
            deferCurrentBuildToGameTick = false;
            return;
        }

        refreshSoon();
    }

    /**
     * Update only destination labels while Jagex owns an active Fairy Ring search. This must not
     * sort, move, hide, or otherwise compact rows: the native search script remains the sole
     * owner of filtered-list geometry. After this repaint the rename controller reopens the
     * current search, causing the normal filter callbacks to re-evaluate membership against the
     * updated effective name.
     */
    public void refreshLabelsDuringSearch()
    {
        if (!searchController.isSearchActive() && !searchController.isSearchInputPending())
        {
            refreshNow();
            return;
        }

        Widget favorites = client.getWidget(InterfaceID.FairyringsLog.FAVES);
        Widget remaining = client.getWidget(InterfaceID.FairyringsLog.CONTENTS);
        if (!isVisible(favorites) && !isVisible(remaining))
        {
            return;
        }

        List<FairyRingRow> favoriteRows = scanner.scan(favorites, FairyRingSection.FAVORITES);
        Set<String> favoriteCodes = favoriteRows.stream()
            .map(FairyRingRow::getCode)
            .collect(Collectors.toSet());
        List<FairyRingRow> remainingRows = scanner.scan(remaining, FairyRingSection.REMAINING);
        remainingRows.removeIf(row -> favoriteCodes.contains(row.getCode()));

        for (FairyRingRow row : favoriteRows)
        {
            applyLabel(row);
        }
        for (FairyRingRow row : remainingRows)
        {
            applyLabel(row);
        }

        if (favorites != null)
        {
            favorites.revalidateScroll();
        }
        if (remaining != null)
        {
            remaining.revalidateScroll();
        }
    }

    /**
     * Fast path for a user changing one section's sort mode while Configure is already open.
     * Reuses the settled rows/spans cached by the drag controller and never clears the untouched
     * section, preventing the native-heart/Remaining flicker caused by a full refresh.
     */
    public boolean applySortModeChange(FairyRingSection section)
    {
        if (!interfaceActive || waitForNativeGeometry || fairyBuildCallbackSeen
            || searchPresentationActive || searchController.isSearchActive()
            || searchController.isSearchInputPending())
        {
            return false;
        }

        SortMode mode = section == FairyRingSection.FAVORITES
            ? config.favoriteSort()
            : config.remainingSort();
        boolean dragAllowed = !searchPresentationActive
            && !searchController.isSearchActive()
            && !searchController.isSearchInputPending();
        return dragController.applySortModeLocally(section, mode, dragAllowed);
    }

    /** Coalesces many Jagex list-building callbacks into one post-script refresh. */
    public void refreshSoon()
    {
        if (refreshPending)
        {
            return;
        }

        refreshPending = true;
        clientThread.invokeLater(() -> clientThread.invokeLater(() -> {
            // The first-open BeforeRender path can satisfy/cancel this queued refresh before
            // it executes. Do not perform a redundant clear/rescan/reapply after that.
            if (!refreshPending)
            {
                return;
            }
            refreshPending = false;
            refreshNow();
        }));
    }

    public void refreshNow()
    {
        Widget favorites = client.getWidget(InterfaceID.FairyringsLog.FAVES);
        Widget remaining = client.getWidget(InterfaceID.FairyringsLog.CONTENTS);
        if (!isVisible(favorites) && !isVisible(remaining))
        {
            closeInterface();
            return;
        }

        interfaceActive = true;

        // Do not sort a filtered list. Jagex owns row visibility and compaction while any
        // search text exists; Organizer resumes only after the filter has been cleared.
        if (searchController.isSearchActive() || searchController.isSearchInputPending())
        {
            enterSearchPresentation();
            refreshOnNextGameTick = false;
            return;
        }
        searchPresentationActive = false;

        if (waitForNativeGeometry && !isNativeInterfaceSettled(favorites, remaining))
        {
            // Do not mutate anything while Jagex is still compacting an in-place rebuild.
            // A later GameTick will retry against the same untouched native widgets.
            refreshOnNextGameTick = true;
            return;
        }
        waitForNativeGeometry = false;

        // A previous Organizer order can leave forced coordinates on still-live widgets.
        // Clear those first so every refresh starts from Jagex's native geometry, then apply
        // exactly one fresh permutation. This is especially important when changing sort modes.
        nativeStateService.clearForcedPositions();
        clearDividerOverride();

        // Capture the native relationship between the Favorites rows, the dedicated divider,
        // and the first Remaining row before applying any custom label heights. A short custom
        // name can legitimately shrink a Favorites row (for example 44 -> 32px). Without moving
        // this section boundary in the same pass, Jagex's divider/Remaining rows briefly stay at
        // the old native Y and render as an empty gap until a later interface revalidation.
        SectionBoundary boundary = captureSectionBoundary(favorites, remaining);

        boolean dragAllowed = !searchPresentationActive
            && !searchController.isSearchActive()
            && !searchController.isSearchInputPending();
        SectionLayoutResult favoriteLayout = applySection(
            favorites, FairyRingSection.FAVORITES, config.favoriteSort(), dragAllowed,
            java.util.Collections.emptySet(), null);

        Integer remainingStartY = null;
        Integer targetDividerY = null;
        if (!waitForNativeGeometry && boundary != null && favoriteLayout.hasRows())
        {
            targetDividerY = favoriteLayout.getPackedEndY() + boundary.dividerOffsetFromFavoriteEnd;
            remainingStartY = targetDividerY + boundary.remainingOffsetFromDivider;
        }

        SectionLayoutResult remainingLayout = applySection(
            remaining, FairyRingSection.REMAINING, config.remainingSort(), dragAllowed,
            new HashSet<>(favoriteLayout.getCodes()), remainingStartY);

        // CONTENTS owns the combined scrolling extent. If Favorites changed height, force one
        // synchronous scroll-layout recomputation after both sections and the divider have their
        // final positions so the first rendered frame already has the settled section boundary.
        if (!waitForNativeGeometry && boundary != null && targetDividerY != null
            && remainingStartY != null && remainingLayout.hasRows())
        {
            applyDividerOverride(boundary.divider, targetDividerY);
            if (remainingStartY != boundary.nativeRemainingStartY && remaining != null)
            {
                remaining.revalidateScroll();
            }
        }
    }

    private SectionLayoutResult applySection(
        Widget container, FairyRingSection section, SortMode sortMode, boolean dragAllowed,
        Set<String> excludedCodes, Integer startYOverride)
    {
        List<FairyRingRow> rows = scanner.scan(container, section);
        if (excludedCodes != null && !excludedCodes.isEmpty())
        {
            rows.removeIf(row -> excludedCodes.contains(row.getCode()));
        }
        if (rows.isEmpty())
        {
            dragController.updateRows(section, new ArrayList<>(), sortMode, dragAllowed);
            return SectionLayoutResult.empty();
        }

        // Record the live pre-plugin presentation before moving or relabeling anything.
        // The snapshot is tied to the current Jagex container and can be restored on disable.
        nativeStateService.capture(section, container, rows);

        // Capture Jagex's label before this plugin potentially replaces it. This gives
        // future valid codes a fallback name even before our local enum is updated.
        for (FairyRingRow row : rows)
        {
            if (row.getLabelWidget() != null)
            {
                labelService.observeDefaultName(row.getCode(), row.getLabelWidget().getText());
            }
        }

        // Apply/reset destination text before measuring row footprints. Custom labels preserve
        // Jagex's native leading layout markup and auto-sizing, so a long label can grow the
        // destination widget downward without ever moving the three-letter code. Measuring after
        // this step lets Organizer expand following row slots only when the rendered label truly
        // needs more vertical room.
        for (FairyRingRow row : rows)
        {
            applyLabel(row);
        }

        // Preserve the *native row layout*, not just the old row starting coordinates.
        // Fairy-ring rows have variable heights because long destination names wrap. Reusing
        // the old slot starts after sorting can put a multi-line row into a shorter slot and
        // make later rows overlap. Capture each row's native vertical footprint, then pack the
        // sorted rows back-to-back using that row's own footprint.
        List<FairyRingRow> nativeRows = rows.stream()
            .sorted(Comparator.comparingInt(FairyRingRow::getBaseY))
            .collect(Collectors.toList());

        List<String> visibleCodes = nativeRows.stream()
            .map(FairyRingRow::getCode)
            .collect(Collectors.toList());

        List<String> sortedCodes = orderService.sortCodes(visibleCodes, section, sortMode);
        boolean positionsChange = !sortedCodes.equals(visibleCodes);
        Map<String, FairyRingRow> byCode = new HashMap<>();
        for (FairyRingRow row : rows)
        {
            byCode.put(row.getCode(), row);
        }

        Map<String, Integer> rowSpans = calculateNativeRowSpans(nativeRows);
        boolean dynamicSpanChange = hasDynamicSpanChange(nativeRows, rowSpans);

        // Final fail-safe: never convert transitional/native corruption into persistent forced
        // positions. Normal live Fairy Ring rows are 32/44 px in current Jagex layouts; allow
        // a broad 28..128 range for future wrapping, but reject the 8/24/488 style spans seen
        // during a partially rebuilt favorite transition; retry on the next game tick instead.
        if (!areCalculatedSpansSane(rowSpans))
        {
            waitForNativeGeometry = true;
            refreshOnNextGameTick = true;
            dragController.updateRows(section, new ArrayList<>(), sortMode, false);
            return new SectionLayoutResult(
                nativeRows.stream().map(FairyRingRow::getCode).collect(Collectors.toList()),
                nativeRows.get(0).getBaseY(),
                calculateCurrentSectionEnd(nativeRows));
        }

        int packedStartY = startYOverride == null
            ? nativeRows.get(0).getBaseY()
            : startYOverride;
        boolean sectionStartChange = packedStartY != nativeRows.get(0).getBaseY();
        int nextY = packedStartY;
        List<FairyRingRow> sortedRows = new ArrayList<>();
        for (String code : sortedCodes)
        {
            FairyRingRow row = byCode.get(code);
            if (row == null)
            {
                continue;
            }

            if (positionsChange || dynamicSpanChange || sectionStartChange)
            {
                row.moveTo(nextY);
            }
            sortedRows.add(row);
            nextY += rowSpans.getOrDefault(code, 32);
        }

        // Record exactly what this plugin applied. A future capture can then distinguish
        // our own state from a new native/Jagex rebuild on the same Widget objects.
        nativeStateService.recordApplied(section, sortedRows);

        // A custom label may legitimately add another wrapped line. Recompute the scrollable
        // extent only in that case so rows moved below the old native content height remain
        // reachable without adding work to ordinary refreshes. Forced positions survive this
        // revalidation.
        if (dynamicSpanChange && container != null)
        {
            container.revalidateScroll();
        }

        // Searching can temporarily expose only a subset of rows. The list remains sorted,
        // but manual drag is disabled until the filter is empty so a subset can never be
        // accidentally persisted as the whole manual order.
        dragController.updateRows(section, sortedRows, sortMode, dragAllowed, rowSpans);
        return new SectionLayoutResult(
            sortedRows.stream().map(FairyRingRow::getCode).collect(Collectors.toList()),
            packedStartY,
            nextY);
    }

    /**
     * Capture the live native section boundary before Organizer changes custom row heights.
     * FairyringsLog exposes a dedicated DIVIDER widget between FAVES and CONTENTS; keeping the
     * existing native offsets around that divider lets this stay robust if Jagex changes the
     * exact number of pixels between the two sections.
     */
    private SectionBoundary captureSectionBoundary(Widget favorites, Widget remaining)
    {
        Widget divider = client.getWidget(InterfaceID.FairyringsLog.DIVIDER);
        if (!isVisible(divider) || !isVisible(favorites) || !isVisible(remaining))
        {
            return null;
        }

        List<FairyRingRow> favoriteRows = scanner.scan(favorites, FairyRingSection.FAVORITES).stream()
            .sorted(Comparator.comparingInt(FairyRingRow::getBaseY))
            .collect(Collectors.toList());
        if (favoriteRows.isEmpty())
        {
            return null;
        }

        Set<String> favoriteCodes = favoriteRows.stream()
            .map(FairyRingRow::getCode)
            .collect(Collectors.toSet());
        List<FairyRingRow> remainingRows = scanner.scan(remaining, FairyRingSection.REMAINING).stream()
            .filter(row -> !favoriteCodes.contains(row.getCode()))
            .sorted(Comparator.comparingInt(FairyRingRow::getBaseY))
            .collect(Collectors.toList());
        if (remainingRows.isEmpty())
        {
            return null;
        }

        int nativeFavoriteEndY = calculateCurrentSectionEnd(favoriteRows);
        int nativeDividerY = FairyRingWidgetScanner.effectiveRelativeY(divider);
        int nativeRemainingStartY = remainingRows.get(0).getBaseY();

        return new SectionBoundary(
            divider,
            nativeDividerY - nativeFavoriteEndY,
            nativeRemainingStartY - nativeDividerY,
            nativeRemainingStartY);
    }

    /**
     * Current section end using the live pre-Organizer row geometry. The last row has no next-row
     * start from which to derive its span, so use its rendered row footprint plus Jagex's normal
     * 3px trailing spacing (29 -> 32, 41 -> 44).
     */
    private static int calculateCurrentSectionEnd(List<FairyRingRow> rows)
    {
        if (rows == null || rows.isEmpty())
        {
            return 0;
        }

        List<FairyRingRow> ordered = rows.stream()
            .sorted(Comparator.comparingInt(FairyRingRow::getBaseY))
            .collect(Collectors.toList());
        FairyRingRow last = ordered.get(ordered.size() - 1);
        return last.getBaseY() + Math.max(32, last.getLogicalHeight() + 3);
    }

    private void applyDividerOverride(Widget divider, int targetY)
    {
        if (divider == null)
        {
            return;
        }

        int x = FairyRingWidgetScanner.effectiveRelativeX(divider);
        if (FairyRingWidgetScanner.effectiveRelativeY(divider) != targetY)
        {
            divider.setForcedPosition(x, targetY);
            dividerOverrideWidget = divider;
        }
    }

    private void clearDividerOverride()
    {
        if (dividerOverrideWidget == null)
        {
            return;
        }

        dividerOverrideWidget.setForcedPosition(-1, -1);
        dividerOverrideWidget.revalidate();
        dividerOverrideWidget = null;
    }

    private static final class SectionBoundary
    {
        private final Widget divider;
        private final int dividerOffsetFromFavoriteEnd;
        private final int remainingOffsetFromDivider;
        private final int nativeRemainingStartY;

        private SectionBoundary(
            Widget divider,
            int dividerOffsetFromFavoriteEnd,
            int remainingOffsetFromDivider,
            int nativeRemainingStartY)
        {
            this.divider = divider;
            this.dividerOffsetFromFavoriteEnd = dividerOffsetFromFavoriteEnd;
            this.remainingOffsetFromDivider = remainingOffsetFromDivider;
            this.nativeRemainingStartY = nativeRemainingStartY;
        }
    }

    private static final class SectionLayoutResult
    {
        private final List<String> codes;
        private final int packedStartY;
        private final int packedEndY;

        private SectionLayoutResult(List<String> codes, int packedStartY, int packedEndY)
        {
            this.codes = codes;
            this.packedStartY = packedStartY;
            this.packedEndY = packedEndY;
        }

        private static SectionLayoutResult empty()
        {
            return new SectionLayoutResult(java.util.Collections.emptyList(), 0, 0);
        }

        private List<String> getCodes()
        {
            return codes;
        }

        private int getPackedEndY()
        {
            return packedEndY;
        }

        private boolean hasRows()
        {
            return !codes.isEmpty() && packedEndY > packedStartY;
        }
    }

    /**
     * During an in-place Favorite rebuild RuneLite can expose old row widgets with relative
     * coordinates of -1 until Jagex finishes revalidation. Applying a
     * permutation during that window corrupts the row spans. Wait until every visible member
     * widget has real rendered coordinates and both sections have plausible row spacing.
     */
    private boolean isNativeInterfaceSettled(Widget favorites, Widget remaining)
    {
        List<FairyRingRow> favoriteRows = scanner.scan(favorites, FairyRingSection.FAVORITES);
        Set<String> favoriteCodes = favoriteRows.stream()
            .map(FairyRingRow::getCode)
            .collect(Collectors.toSet());
        List<FairyRingRow> remainingRows = scanner.scan(remaining, FairyRingSection.REMAINING);
        remainingRows.removeIf(row -> favoriteCodes.contains(row.getCode()));

        boolean settled = isRenderedGeometrySettled(favoriteRows)
            && isRenderedGeometrySettled(remainingRows)
            && isNativeGeometrySane(favoriteRows.stream()
                .sorted(Comparator.comparingInt(FairyRingRow::getBaseY))
                .collect(Collectors.toList()))
            && isNativeGeometrySane(remainingRows.stream()
                .sorted(Comparator.comparingInt(FairyRingRow::getBaseY))
                .collect(Collectors.toList()));

        return settled;
    }

    private static boolean isRenderedGeometrySettled(List<FairyRingRow> rows)
    {
        for (FairyRingRow row : rows)
        {
            for (Widget widget : row.getMemberWidgets())
            {
                if (widget == null || widget.isSelfHidden())
                {
                    continue;
                }
                if (widget.getRelativeX() < 0 || widget.getRelativeY() < 0)
                {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Healthy Fairy Ring rows occupy distinct, monotonically increasing native slots. Current
     * rows use 32/44 px spacing; allow a generous 12..128 px window for future wrapping while
     * rejecting duplicate, 1 px, or implausibly large transitional rebuild geometry.
     */
    private static boolean isNativeGeometrySane(List<FairyRingRow> nativeRows)
    {
        if (nativeRows == null || nativeRows.size() <= 1)
        {
            return true;
        }

        for (int i = 0; i + 1 < nativeRows.size(); i++)
        {
            int gap = nativeRows.get(i + 1).getBaseY() - nativeRows.get(i).getBaseY();
            if (gap < 12 || gap > 128)
            {
                return false;
            }
        }
        return true;
    }

    /**
     * Calculate the vertical slot each row should own. Untouched/reset rows use the Jagex height
     * captured before Organizer changes anything. Custom rows instead use the current measured
     * text footprint, so replacing a two-line native destination with a one-line custom name can
     * legitimately shrink 44 -> 32, while a wrapped custom label can grow 32 -> 44 -> 56.
     *
     * Fairy-ring rows use three pixels of trailing space after their text widgets (29 -> 32 and
     * 41 -> 44 in the live layouts).
     */
    private Map<String, Integer> calculateNativeRowSpans(List<FairyRingRow> nativeRows)
    {
        Map<String, Integer> spans = new HashMap<>();

        for (int i = 0; i < nativeRows.size(); i++)
        {
            FairyRingRow row = nativeRows.get(i);
            int currentSpan;
            if (i + 1 < nativeRows.size())
            {
                currentSpan = Math.max(1, nativeRows.get(i + 1).getBaseY() - row.getBaseY());
            }
            else
            {
                currentSpan = spans.isEmpty() ? 32 : median(new ArrayList<>(spans.values()));
            }

            int nativeLabelHeight = nativeStateService.getNativeLabelRenderedHeight(row.getCode());
            int nativeBaselineSpan = nativeLabelHeight > 0
                ? nativeLabelHeight + 3
                : currentSpan;

            // Native Jagex rows keep their original 32/44px footprint. A user-supplied label is
            // different: its footprint is content-driven, so a one-line custom name is allowed
            // to shrink a ring whose original destination occupied two lines. applyLabel() has
            // already synchronized both text widgets to the calculated custom height, therefore
            // getLogicalHeight() is the current custom footprint rather than stale native height.
            boolean hasCustomLabel = config.renameInterfaceRows()
                && labelService.getOwnCustomLabel(row.getCode()) != null;
            int logicalHeight = row.getLogicalHeight();
            int desiredSpan;
            if (hasCustomLabel)
            {
                desiredSpan = logicalHeight > 0 ? Math.max(32, logicalHeight + 3) : 32;
            }
            else
            {
                desiredSpan = nativeBaselineSpan;
            }

            spans.put(row.getCode(), desiredSpan);
        }

        return spans;
    }

    private static boolean hasDynamicSpanChange(List<FairyRingRow> nativeRows, Map<String, Integer> spans)
    {
        for (int i = 0; i + 1 < nativeRows.size(); i++)
        {
            FairyRingRow row = nativeRows.get(i);
            int currentSpan = Math.max(1, nativeRows.get(i + 1).getBaseY() - row.getBaseY());
            if (spans.getOrDefault(row.getCode(), currentSpan) != currentSpan)
            {
                return true;
            }
        }
        return false;
    }

    private static boolean areCalculatedSpansSane(Map<String, Integer> spans)
    {
        if (spans == null || spans.isEmpty())
        {
            return true;
        }

        for (Integer span : spans.values())
        {
            if (span == null || span < 28 || span > 128)
            {
                return false;
            }
        }
        return true;
    }

    private static int median(List<Integer> values)
    {
        if (values.isEmpty())
        {
            return 0;
        }
        values.sort(Integer::compareTo);
        return values.get(values.size() / 2);
    }

    private void applyLabel(FairyRingRow row)
    {
        if (row.getLabelWidget() == null)
        {
            return;
        }

        // "Show custom names in list" should only replace Jagex's label when the user has
        // actually created a custom label. Known catalogue names are used for sorting/search,
        // but they must not silently replace the native Configure text/category formatting.
        String customLabel = config.renameInterfaceRows() ? labelService.getOwnCustomLabel(row.getCode()) : null;
        if (customLabel == null)
        {
            nativeStateService.restoreLabel(row.getSection(), row.getCode(), row.getLabelWidget());
            nativeStateService.restoreRowTextHeight(row.getSection(), row);
            return;
        }

        nativeStateService.applyLabelPreservingNativeLayout(
            row.getSection(), row.getCode(), row.getLabelWidget(), customLabel);

        // The Fairy Ring code widget and destination widget share one rendered row height. Jagex
        // normally bakes that height into the interface (29px for code + one destination line,
        // 41px for code + two destination lines). Replacing a two-line native destination with
        // "Beach" must therefore reduce both text widgets to the one-line height; preserving the
        // keeping the old native height would leave an apparently-empty second row.
        int customTextHeight = calculateCustomRowTextHeight(row.getLabelWidget(), customLabel);
        nativeStateService.applyDynamicRowTextHeight(row.getSection(), row, customTextHeight);

    }

    /**
     * Measure the custom destination using the actual RuneScape font and live widget width. The
     * first line belongs to the three-letter code, so total row height is one code line plus the
     * number of destination lines needed by the custom text. We wrap only at whitespace, matching
     * the behavior users expect from normal fairy-ring labels; a single long token stays on one
     * line instead of manufacturing an extra blank row.
     */
    private static int calculateCustomRowTextHeight(Widget labelWidget, String customLabel)
    {
        if (labelWidget == null)
        {
            return 29;
        }

        FontTypeFace font = labelWidget.getFont();
        int lineHeight = labelWidget.getLineHeight();
        if (lineHeight <= 0 && font != null)
        {
            lineHeight = font.getBaseline();
        }
        if (lineHeight <= 0)
        {
            lineHeight = 12;
        }

        int width = labelWidget.getWidth();
        if (width <= 0)
        {
            width = Math.max(1, labelWidget.getOriginalWidth());
        }

        int destinationLines = measureWrappedLineCount(font, customLabel, width);

        // Live Fairy Ring text widgets consistently include ~5px of vertical padding around the
        // line grid (29px for 2 total lines, 41px for 3). Preserve that presentation while making
        // the number of destination lines content-driven.
        int verticalPadding = 5;
        return Math.max(29, verticalPadding + lineHeight * (1 + destinationLines));
    }

    private static int measureWrappedLineCount(FontTypeFace font, String text, int width)
    {
        if (text == null || text.trim().isEmpty() || font == null || width <= 0)
        {
            return 1;
        }

        String[] words = text.trim().split("\\s+");
        int lines = 1;
        String current = "";

        for (String word : words)
        {
            if (current.isEmpty())
            {
                current = word;
                continue;
            }

            String candidate = current + " " + word;
            if (font.getTextWidth(candidate) <= width)
            {
                current = candidate;
            }
            else
            {
                lines++;
                current = word;
            }
        }

        return Math.max(1, lines);
    }

    /**
     * One-shot post-build fallback. The live client can create/revalidate the fairy-ring rows
     * after WidgetLoaded without producing a callback sequence we can reliably key from.
     * Waiting until the next game tick gives Jagex one full build cycle, then the flag is cleared.
     */
    public void onGameTick()
    {
        if (!refreshOnNextGameTick || !interfaceActive)
        {
            return;
        }

        refreshOnNextGameTick = false;
        refreshNow();
    }

    /**
     * Called once per game tick while Configure is open. Membership changes are debounced
     * so a newly favorited ring is appended to the bottom of the saved Favorites order.
     */
    public void observeFavoriteMembership()
    {
        // Search can temporarily hide/filter rows, so never interpret a filtered view as
        // a real favorite/unfavorite membership transition.
        if (searchPresentationActive || searchController.isSearchActive()
            || searchController.isSearchInputPending())
        {
            return;
        }

        Widget favorites = client.getWidget(InterfaceID.FairyringsLog.FAVES);
        if (favorites == null || favorites.isHidden())
        {
            return;
        }

        List<String> codes = scanner.scan(favorites, FairyRingSection.FAVORITES).stream()
            .sorted(Comparator.comparingInt(FairyRingRow::getBaseY))
            .map(FairyRingRow::getCode)
            .collect(Collectors.toList());

        if (favoriteStateService.observe(codes))
        {
            refreshSoon();
        }
    }

    /**
     * Cheap per-client-frame lifecycle hook. When inactive it does no widget lookups. While
     * Configure is active it checks only the two section containers, and the drag controller
     * performs deeper work only if their scroll/layout signature changed.
     */
    public void onClientTick()
    {
        if (!interfaceActive)
        {
            return;
        }

        Widget remaining = client.getWidget(InterfaceID.FairyringsLog.CONTENTS);
        Widget favorites = client.getWidget(InterfaceID.FairyringsLog.FAVES);
        if (!isVisible(remaining) && !isVisible(favorites))
        {
            closeInterface();
            return;
        }

        if (searchPresentationActive || searchController.isSearchActive()
            || searchController.isSearchInputPending())
        {
            return;
        }

        dragController.refreshHandleBoundsIfLayoutChanged();
    }

    private void enterSearchPresentation()
    {
        if (searchPresentationActive)
        {
            return;
        }

        searchPresentationActive = true;
        deferCurrentBuildToGameTick = false;
        waitForNativeGeometry = false;
        dragController.clear();

        // Remove only Organizer's coordinate overrides. The native filter script then owns the
        // compacted result positions, which prevents Edgeville/single-result rows and their
        // heart graphics from being pulled back toward full-list Manual/Code slots.
        nativeStateService.clearForcedPositions();
        clearDividerOverride();
        nativeStateService.clear();

    }

    private void closeInterface()
    {
        refreshPending = false;
        initialRenderRefreshPending = false;
        fairyBuildCallbackSeen = false;
        refreshOnNextGameTick = false;
        deferCurrentBuildToGameTick = false;
        waitForNativeGeometry = false;
        searchPresentationActive = false;
        dragController.clear();
        // The containers are already hidden, so clearing Organizer-owned coordinates here cannot
        // flash. It also prevents stale full-list positions from surviving into a searched reopen.
        nativeStateService.clearForcedPositions();
        clearDividerOverride();
        nativeStateService.clearAll();
        favoriteStateService.reset();
        interfaceActive = false;
    }

    private static boolean isVisible(Widget widget)
    {
        return widget != null && !widget.isHidden();
    }

    /** Restores the currently open interface to the state captured before this plugin edited it. */
    public void restoreNative()
    {
        refreshPending = false;
        initialRenderRefreshPending = false;
        fairyBuildCallbackSeen = false;
        refreshOnNextGameTick = false;
        deferCurrentBuildToGameTick = false;
        waitForNativeGeometry = false;
        searchPresentationActive = false;
        dragController.clear();
        clearDividerOverride();
        nativeStateService.restoreAll();
        favoriteStateService.reset();
        interfaceActive = false;
    }

    /** Clears transient snapshots/state without touching saved Organizer preferences. */
    public void resetRuntimeState()
    {
        refreshPending = false;
        initialRenderRefreshPending = false;
        fairyBuildCallbackSeen = false;
        refreshOnNextGameTick = false;
        deferCurrentBuildToGameTick = false;
        waitForNativeGeometry = false;
        searchPresentationActive = false;
        dragController.clear();
        clearDividerOverride();
        nativeStateService.clearAll();
        favoriteStateService.reset();
        interfaceActive = false;
    }

    public boolean isOpen()
    {
        return interfaceActive;
    }
}
