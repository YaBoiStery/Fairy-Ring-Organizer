package com.fairyringorganizer;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.inject.Singleton;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;

/**
 * Tracks only the Fairy Ring Travel Log row widgets handed to it by FairyRingWidgetScanner.
 * Capturing the native presentation before edits lets disabling the plugin restore the already-
 * open Configure interface without deleting saved Organizer preferences. No game-world, dial,
 * confirm-button, inventory, combat, equipment, prayer, or spellbook geometry is stored/changed.
 *
 * The service also remembers the last values applied by this plugin. If Jagex later changes
 * a still-live widget (for example after favorite membership changes), the new value is
 * recognized as external/native state and replaces the older snapshot instead of being
 * mistaken for another Organizer edit.
 */
@Singleton
public class FairyRingNativeStateService
{
    private final Map<FairyRingSection, SectionSnapshot> snapshots = new EnumMap<>(FairyRingSection.class);

    // Keep one untouched Jagex label template per code for the lifetime of the open Fairy Ring
    // interface. Search deliberately clears/rebuilds the section snapshots, but a custom label
    // must still be able to Reset immediately after that rebuild instead of waiting for the
    // entire interface to be closed and reconstructed.
    private final Map<String, NativeLabelTemplate> nativeLabelsByCode = new HashMap<>();

    public void capture(FairyRingSection section, Widget container, List<FairyRingRow> rows)
    {
        if (container == null || rows == null)
        {
            return;
        }

        SectionSnapshot snapshot = snapshots.get(section);
        if (snapshot == null || snapshot.container != container)
        {
            snapshot = new SectionSnapshot(container);
            snapshots.put(section, snapshot);
        }

        for (FairyRingRow row : rows)
        {
            for (Widget widget : row.getMemberWidgets())
            {
                removeWidgetFromOtherSections(section, widget);
                snapshot.touchedWidgets.add(widget);
                int currentY = widget.getOriginalY();
                Integer lastApplied = snapshot.lastAppliedY.get(widget);
                if (!snapshot.originalY.containsKey(widget)
                    || (lastApplied != null && currentY != lastApplied))
                {
                    snapshot.originalY.put(widget, currentY);
                }

                // Custom names can change the number of rendered text lines. Capture every
                // text member's untouched Jagex height once so a later refresh/search/disable
                // can return the row to native geometry before applying the current custom name.
                if (widget.getType() == WidgetType.TEXT)
                {
                    snapshot.originalTextHeightInput.putIfAbsent(widget, widget.getOriginalHeight());
                    snapshot.originalTextHeightMode.putIfAbsent(widget, widget.getHeightMode());
                }
            }

            Widget labelWidget = row.getLabelWidget();
            if (labelWidget != null)
            {
                removeLabelFromOtherSections(section, labelWidget);

                // Capture the untouched Jagex template by code before Organizer substitutes a
                // custom name. This code-level template intentionally survives search/layout
                // snapshot clears so Reset can restore a newly rebuilt Widget immediately.
                nativeLabelsByCode.putIfAbsent(row.getCode(), new NativeLabelTemplate(
                    labelWidget.getText(),
                    labelWidget.getOriginalHeight(),
                    labelWidget.getHeightMode(),
                    labelWidget.getYTextAlignment(),
                    Math.max(1, labelWidget.getHeight())));

                // Keep the widget-local snapshot as well for native-state restoration on disable.
                if (!snapshot.originalLabel.containsKey(labelWidget))
                {
                    snapshot.originalLabel.put(labelWidget, labelWidget.getText());
                    snapshot.originalLabelHeightInput.put(labelWidget, labelWidget.getOriginalHeight());
                    snapshot.originalLabelHeightMode.put(labelWidget, labelWidget.getHeightMode());
                    snapshot.originalLabelRenderedHeight.put(labelWidget, Math.max(1, labelWidget.getHeight()));
                    snapshot.originalLabelYTextAlignment.put(labelWidget, labelWidget.getYTextAlignment());
                }
            }
        }
    }

    /** Restore one row label to the untouched Jagex value captured for this code. */
    public void restoreLabel(FairyRingSection section, String code, Widget labelWidget)
    {
        if (labelWidget == null)
        {
            return;
        }

        NativeLabelTemplate template = nativeLabelsByCode.get(FairyRingOrderService.normalizeCode(code));
        if (template != null)
        {
            restoreTemplate(labelWidget, template);
            return;
        }

        // Fallback for a code first encountered before a code-level template was available.
        SectionSnapshot snapshot = snapshots.get(section);
        if (snapshot != null && snapshot.originalLabel.containsKey(labelWidget))
        {
            Integer heightMode = snapshot.originalLabelHeightMode.get(labelWidget);
            Integer heightInput = snapshot.originalLabelHeightInput.get(labelWidget);
            Integer yTextAlignment = snapshot.originalLabelYTextAlignment.get(labelWidget);
            if (heightMode != null)
            {
                labelWidget.setHeightMode(heightMode);
            }
            if (heightInput != null)
            {
                labelWidget.setOriginalHeight(heightInput);
            }
            if (yTextAlignment != null)
            {
                labelWidget.setYTextAlignment(yTextAlignment);
            }
            labelWidget.setText(snapshot.originalLabel.get(labelWidget));
            labelWidget.revalidate();
        }
    }

    /**
     * Apply one calculated rendered height to both text widgets that make up a Fairy Ring row
     * (the three-letter code and destination label). Jagex gives those widgets the same height;
     * keeping them synchronized preserves the clickbox while allowing a short custom label to
     * collapse a formerly multi-line native row.
     */
    public void applyDynamicRowTextHeight(FairyRingSection section, FairyRingRow row, int renderedHeight)
    {
        if (row == null || renderedHeight <= 0)
        {
            return;
        }

        SectionSnapshot snapshot = snapshots.get(section);
        for (Widget widget : row.getMemberWidgets())
        {
            if (widget == null || widget.getType() != WidgetType.TEXT)
            {
                continue;
            }

            int nativeMode = snapshot == null
                ? widget.getHeightMode()
                : snapshot.originalTextHeightMode.getOrDefault(widget, widget.getHeightMode());
            widget.setHeightMode(nativeMode);
            widget.setOriginalHeight(renderedHeight);
            widget.revalidate();
        }
    }

    /** Restore both row text widgets to the untouched Jagex height captured for this interface. */
    public void restoreRowTextHeight(FairyRingSection section, FairyRingRow row)
    {
        if (row == null)
        {
            return;
        }

        SectionSnapshot snapshot = snapshots.get(section);
        NativeLabelTemplate template = nativeLabelsByCode.get(FairyRingOrderService.normalizeCode(row.getCode()));

        for (Widget widget : row.getMemberWidgets())
        {
            if (widget == null || widget.getType() != WidgetType.TEXT)
            {
                continue;
            }

            Integer mode = snapshot == null ? null : snapshot.originalTextHeightMode.get(widget);
            Integer input = snapshot == null ? null : snapshot.originalTextHeightInput.get(widget);

            // Active search intentionally clears the widget-level section snapshots. The
            // code-level native label template survives that handoff, and Fairy Ring rows use
            // the same native text height for both the code and destination widgets. Use that
            // template as the reset fallback so a custom label changed during search cannot
            // leave the row stuck at its old expanded/contracted height.
            if (mode == null && template != null)
            {
                mode = template.heightMode;
            }
            if (input == null && template != null)
            {
                input = template.heightInput;
            }

            if (mode != null)
            {
                widget.setHeightMode(mode);
            }
            if (input != null)
            {
                widget.setOriginalHeight(input);
            }
            widget.revalidate();
        }
    }

    /**
     * Replace only the visible destination text while preserving Jagex's own row markup and
     * automatic text sizing. The native destination text contains layout markup which reserves
     * the first line for the three-letter code. Replacing the raw text with plain custom text
     * stripped that layout marker in earlier test builds, which is why short labels overlapped
     * the code.
     *
     * Restore the native sizing inputs before replacing the text. The controller then measures
     * the replacement and synchronizes both row text widgets to the required rendered height.
     */
    public void applyLabelPreservingNativeLayout(
        FairyRingSection section, String code, Widget labelWidget, String text)
    {
        if (labelWidget == null || text == null)
        {
            return;
        }

        NativeLabelTemplate template = nativeLabelsByCode.get(FairyRingOrderService.normalizeCode(code));
        if (template == null)
        {
            SectionSnapshot snapshot = snapshots.get(section);
            if (snapshot != null && snapshot.originalLabel.containsKey(labelWidget))
            {
                template = new NativeLabelTemplate(
                    snapshot.originalLabel.get(labelWidget),
                    snapshot.originalLabelHeightInput.getOrDefault(labelWidget, labelWidget.getOriginalHeight()),
                    snapshot.originalLabelHeightMode.getOrDefault(labelWidget, labelWidget.getHeightMode()),
                    snapshot.originalLabelYTextAlignment.getOrDefault(labelWidget, labelWidget.getYTextAlignment()),
                    snapshot.originalLabelRenderedHeight.getOrDefault(
                        labelWidget, Math.max(1, labelWidget.getHeight())));
            }
        }

        if (template == null)
        {
            // Last-resort fallback: still reserve the native code line.
            labelWidget.setText("<br>" + text);
            labelWidget.revalidate();
            return;
        }

        // Restore the native auto-sizing inputs first. The custom label then gets the same
        // dynamic wrapping behavior as a normal Jagex destination instead of an absolute height.
        labelWidget.setHeightMode(template.heightMode);
        labelWidget.setOriginalHeight(template.heightInput);
        labelWidget.setYTextAlignment(template.yTextAlignment);
        labelWidget.setText(nativeLinePrefix(template.rawText) + text);
        labelWidget.revalidate();
    }

    private static void restoreTemplate(Widget widget, NativeLabelTemplate template)
    {
        widget.setHeightMode(template.heightMode);
        widget.setOriginalHeight(template.heightInput);
        widget.setYTextAlignment(template.yTextAlignment);
        widget.setText(template.rawText);
        widget.revalidate();
    }

    /**
     * Preserve only the leading native line-break layout tags. Other style tags are intentionally
     * left to the Widget's native color/font properties so an opening formatting tag can never be
     * copied without its matching closing tag. If the client ever omits the line break entirely,
     * add one so the custom destination can never occupy the code line.
     */
    private static String nativeLinePrefix(String rawText)
    {
        if (rawText == null || rawText.isEmpty())
        {
            return "<br>";
        }

        int index = 0;
        int breaks = 0;
        while (index < rawText.length())
        {
            char ch = rawText.charAt(index);
            if (Character.isWhitespace(ch))
            {
                index++;
                continue;
            }
            if (ch != '<')
            {
                break;
            }

            int close = rawText.indexOf('>', index + 1);
            if (close < 0)
            {
                break;
            }

            String tag = rawText.substring(index + 1, close).trim();
            if ("br".equalsIgnoreCase(tag))
            {
                breaks++;
            }
            index = close + 1;
        }

        if (breaks <= 0)
        {
            breaks = 1;
        }

        StringBuilder prefix = new StringBuilder(breaks * 4);
        for (int i = 0; i < breaks; i++)
        {
            prefix.append("<br>");
        }
        return prefix.toString();
    }

    /**
     * Native rendered destination height captured before Organizer replaces the text.
     * This survives search snapshot clears so dynamic custom-name packing can always return
     * a row to its real Jagex baseline instead of treating a previously-expanded Organizer
     * gap as the new native size.
     */
    public int getNativeLabelRenderedHeight(String code)
    {
        NativeLabelTemplate template = nativeLabelsByCode.get(FairyRingOrderService.normalizeCode(code));
        return template == null ? -1 : template.renderedHeight;
    }

    /** Call after the Organizer has finished moving/relabeling a section. */
    public void recordApplied(FairyRingSection section, List<FairyRingRow> rows)
    {
        SectionSnapshot snapshot = snapshots.get(section);
        if (snapshot == null || rows == null)
        {
            return;
        }

        for (FairyRingRow row : rows)
        {
            for (Widget widget : row.getMemberWidgets())
            {
                snapshot.lastAppliedY.put(widget, widget.getOriginalY());
            }

            Widget labelWidget = row.getLabelWidget();
            if (labelWidget != null)
            {
                snapshot.lastAppliedLabel.put(labelWidget, labelWidget.getText());
            }
        }
    }

    /**
     * Clears only Organizer forced coordinates from still-live widgets. Native originalY values
     * and captured labels remain untouched, so the same refresh can immediately rescan and
     * apply a different sort without carrying geometry from the previous mode.
     */
    public void clearForcedPositions()
    {
        // Clearing a forced position only removes the override; the widget can continue to
        // expose the sentinel relative coordinates (-1, -1) until its layout is recomputed.
        // That is particularly visible when the Fairy Ring search immediately starts hiding
        // and compacting rows. Clear every override first, then revalidate the affected widgets
        // and section containers before Jagex's filter layout is allowed to render.
        Set<Widget> touched = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Widget> containers = Collections.newSetFromMap(new IdentityHashMap<>());

        for (SectionSnapshot snapshot : snapshots.values())
        {
            if (snapshot.container != null)
            {
                containers.add(snapshot.container);
            }

            for (Widget widget : snapshot.touchedWidgets)
            {
                if (widget != null)
                {
                    touched.add(widget);
                }
            }
        }

        // Clear all Organizer overrides as one logical operation before recomputing any widget.
        // Also restore text-member heights here. Every normal refresh therefore starts from the
        // untouched native row geometry, and active search receives native sizing rather than a
        // custom-label expansion left over from the sorted presentation.
        for (SectionSnapshot snapshot : snapshots.values())
        {
            for (Widget widget : snapshot.touchedWidgets)
            {
                if (widget == null)
                {
                    continue;
                }
                widget.setForcedPosition(-1, -1);
                Integer mode = snapshot.originalTextHeightMode.get(widget);
                Integer input = snapshot.originalTextHeightInput.get(widget);
                if (mode != null)
                {
                    widget.setHeightMode(mode);
                }
                if (input != null)
                {
                    widget.setOriginalHeight(input);
                }
            }
        }

        // RuneLite's own widget-overlay restore path follows forced-position removal with a
        // revalidate so the native x/y/w/h are available immediately instead of on a later
        // client-script/layout pass.
        for (Widget widget : touched)
        {
            widget.revalidate();
        }

        for (Widget container : containers)
        {
            container.revalidateScroll();
        }
    }

    public void restoreAll()
    {
        for (SectionSnapshot snapshot : snapshots.values())
        {
            for (Map.Entry<Widget, Integer> entry : snapshot.originalY.entrySet())
            {
                Widget widget = entry.getKey();
                if (widget != null)
                {
                    widget.setForcedPosition(-1, -1);
                    widget.setOriginalY(entry.getValue());
                    Integer heightMode = snapshot.originalTextHeightMode.get(widget);
                    Integer heightInput = snapshot.originalTextHeightInput.get(widget);
                    if (heightMode != null)
                    {
                        widget.setHeightMode(heightMode);
                    }
                    if (heightInput != null)
                    {
                        widget.setOriginalHeight(heightInput);
                    }
                    widget.revalidate();
                }
            }

            for (Map.Entry<Widget, String> entry : snapshot.originalLabel.entrySet())
            {
                Widget widget = entry.getKey();
                if (widget != null)
                {
                    String code = FairyRingOrderService.normalizeCode(widget.getName());
                    NativeLabelTemplate template = nativeLabelsByCode.get(code);
                    if (template != null)
                    {
                        restoreTemplate(widget, template);
                    }
                    else
                    {
                        Integer heightMode = snapshot.originalLabelHeightMode.get(widget);
                        Integer heightInput = snapshot.originalLabelHeightInput.get(widget);
                        Integer yTextAlignment = snapshot.originalLabelYTextAlignment.get(widget);
                        if (heightMode != null)
                        {
                            widget.setHeightMode(heightMode);
                        }
                        if (heightInput != null)
                        {
                            widget.setOriginalHeight(heightInput);
                        }
                        if (yTextAlignment != null)
                        {
                            widget.setYTextAlignment(yTextAlignment);
                        }
                        widget.setText(entry.getValue());
                        widget.revalidate();
                    }
                }
            }

            for (Widget widget : snapshot.touchedWidgets)
            {
                if (widget != null)
                {
                    widget.setForcedPosition(-1, -1);
                }
            }

            if (snapshot.container != null)
            {
                snapshot.container.revalidateScroll();
            }
        }
        snapshots.clear();
        nativeLabelsByCode.clear();
    }

    public boolean hasLiveState()
    {
        return !snapshots.isEmpty();
    }

    /** Clear transient widget/layout snapshots but retain native label templates across search. */
    public void clear()
    {
        snapshots.clear();
    }

    /** Clear all live-interface state, including native label templates. */
    public void clearAll()
    {
        snapshots.clear();
        nativeLabelsByCode.clear();
    }

    private void removeWidgetFromOtherSections(FairyRingSection currentSection, Widget widget)
    {
        for (Map.Entry<FairyRingSection, SectionSnapshot> entry : snapshots.entrySet())
        {
            if (entry.getKey() == currentSection)
            {
                continue;
            }
            entry.getValue().originalY.remove(widget);
            entry.getValue().lastAppliedY.remove(widget);
            entry.getValue().originalTextHeightInput.remove(widget);
            entry.getValue().originalTextHeightMode.remove(widget);
        }
    }

    private void removeLabelFromOtherSections(FairyRingSection currentSection, Widget widget)
    {
        for (Map.Entry<FairyRingSection, SectionSnapshot> entry : snapshots.entrySet())
        {
            if (entry.getKey() == currentSection)
            {
                continue;
            }
            entry.getValue().originalLabel.remove(widget);
            entry.getValue().originalLabelHeightInput.remove(widget);
            entry.getValue().originalLabelHeightMode.remove(widget);
            entry.getValue().originalLabelRenderedHeight.remove(widget);
            entry.getValue().originalLabelYTextAlignment.remove(widget);
            entry.getValue().lastAppliedLabel.remove(widget);
        }
    }

    private static final class NativeLabelTemplate
    {
        private final String rawText;
        private final int heightInput;
        private final int heightMode;
        private final int yTextAlignment;
        private final int renderedHeight;

        private NativeLabelTemplate(
            String rawText, int heightInput, int heightMode, int yTextAlignment, int renderedHeight)
        {
            this.rawText = rawText == null ? "" : rawText;
            this.heightInput = heightInput;
            this.heightMode = heightMode;
            this.yTextAlignment = yTextAlignment;
            this.renderedHeight = Math.max(1, renderedHeight);
        }
    }

    private static final class SectionSnapshot
    {
        private final Widget container;
        private final Set<Widget> touchedWidgets = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<Widget, Integer> originalY = new IdentityHashMap<>();
        private final Map<Widget, Integer> lastAppliedY = new IdentityHashMap<>();
        private final Map<Widget, Integer> originalTextHeightInput = new IdentityHashMap<>();
        private final Map<Widget, Integer> originalTextHeightMode = new IdentityHashMap<>();
        private final Map<Widget, String> originalLabel = new IdentityHashMap<>();
        private final Map<Widget, Integer> originalLabelHeightInput = new IdentityHashMap<>();
        private final Map<Widget, Integer> originalLabelHeightMode = new IdentityHashMap<>();
        private final Map<Widget, Integer> originalLabelRenderedHeight = new IdentityHashMap<>();
        private final Map<Widget, Integer> originalLabelYTextAlignment = new IdentityHashMap<>();
        private final Map<Widget, String> lastAppliedLabel = new IdentityHashMap<>();

        private SectionSnapshot(Widget container)
        {
            this.container = container;
        }
    }
}
