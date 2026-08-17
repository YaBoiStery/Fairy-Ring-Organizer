package com.fairyringorganizer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.inject.Inject;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

/**
 * Converts only the live Fairy Ring Travel Log Favorites/Remaining containers into logical rows.
 *
 * Discovery is intentionally isolated from sorting and does not traverse unrelated interfaces.
 * If Jagex changes the Travel Log widget hierarchy, this is the primary adaptation boundary.
 */
public class FairyRingWidgetScanner
{
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-D][I-L][P-S]$");
    static final String HANDLE_NAME = "Fairy Ring Organizer Drag Handle";

    @Inject
    public FairyRingWidgetScanner()
    {
    }

    public List<FairyRingRow> scan(Widget container, FairyRingSection section)
    {
        if (container == null || container.isHidden())
        {
            return new ArrayList<>();
        }

        // Jagex exposes the row presentation through a mixture of dynamic/static/nested
        // children. In the live FairyringsLog hierarchy, CONTENTS can also expose the FAVES
        // subtree through its nested view. Never allow that nested Favorites subtree to be
        // treated as Remaining rows.
        List<Widget> topLevel = directChildren(container).stream()
            .filter(widget -> widget != null && !isOrganizerHandle(widget))
            .filter(widget -> belongsToSection(widget, container, section))
            .collect(Collectors.toList());
        if (topLevel.isEmpty())
        {
            return new ArrayList<>();
        }

        // The code text widget is the row anchor. Destination-label widgets expose the same
        // code in Widget#getName(), which gives us an identity link that does not depend on
        // current Y positions. This is important because Jagex may revalidate positions after
        // we have already applied an Organizer order.
        Map<String, Widget> anchorsByCode = new LinkedHashMap<>();
        for (Widget child : topLevel)
        {
            String code = codeFromText(child);
            if (code != null)
            {
                anchorsByCode.putIfAbsent(code, child);
            }
        }

        Set<Widget> claimed = identitySet();
        List<FairyRingRow> rows = new ArrayList<>();

        for (Map.Entry<String, Widget> anchorEntry : anchorsByCode.entrySet())
        {
            String code = anchorEntry.getKey();
            Widget anchor = anchorEntry.getValue();
            List<Widget> members = new ArrayList<>();

            // First attach widgets that explicitly identify themselves as this code, either
            // through their visible code text or their operation/name metadata. Identity is
            // deliberately resolved before geometry. During an unfavorite rebuild Jagex can
            // temporarily rewrite the reusable plain-code widget's originalY using the old
            // Organizer-packed order, while the destination label already has the correct
            // native row coordinate. The code widget remains a good identity anchor, but not
            // a trustworthy geometry anchor in that transition.
            for (Widget candidate : topLevel)
            {
                if (claimed.contains(candidate))
                {
                    continue;
                }

                String identityCode = codeIdentity(candidate);
                if (code.equals(identityCode))
                {
                    members.add(candidate);
                }
            }

            if (!members.contains(anchor))
            {
                members.add(anchor);
            }

            Widget labelWidget = findBestLabelWidget(members, code);
            Widget geometryAnchor = labelWidget != null && !labelWidget.isSelfHidden() ? labelWidget : anchor;
            int nativeOriginalY = geometryAnchor.getOriginalY();
            int baseY = effectiveRelativeY(geometryAnchor);

            // Row icons/action graphics do not carry the code. Attach them by the destination
            // label's native row Y, not by the plain code widget's Y: during an in-place Favorite
            // rebuild the reusable code widget can already reflect a compacted/transitional Y.
            for (Widget candidate : topLevel)
            {
                if (claimed.contains(candidate) || members.contains(candidate))
                {
                    continue;
                }

                if (codeIdentity(candidate) == null
                    && candidate.getOriginalY() == nativeOriginalY
                    && candidate.getOriginalX() > 1)
                {
                    members.add(candidate);
                }
            }

            claimed.addAll(members);
            rows.add(new FairyRingRow(code, section, container, baseY, nativeOriginalY, members, labelWidget));
        }

        rows.sort(Comparator.comparingInt(FairyRingRow::getBaseY));

        return rows;
    }

    /**
     * Return the rendered parent-relative Y when it is valid. RuneLite documents (-1, -1)
     * as the sentinel used to clear a forced widget position; immediately after that clear,
     * the live client can briefly report relativeY=-1 until the interface is revalidated.
     * The fairy-ring build script has already written the new native originalY by then, so
     * originalY is the correct geometry fallback for this interface.
     */
    static int effectiveRelativeY(Widget widget)
    {
        int relativeY = widget.getRelativeY();
        return relativeY >= 0 ? relativeY : widget.getOriginalY();
    }

    static int effectiveRelativeX(Widget widget)
    {
        int relativeX = widget.getRelativeX();
        return relativeX >= 0 ? relativeX : widget.getOriginalX();
    }

    private static boolean belongsToSection(Widget widget, Widget requestedContainer, FairyRingSection section)
    {
        if (section == FairyRingSection.REMAINING)
        {
            if (widget.getId() == InterfaceID.FairyringsLog.FAVES
                || hasAncestorId(widget, InterfaceID.FairyringsLog.FAVES))
            {
                return false;
            }
        }

        return true;
    }

    private static boolean hasAncestorId(Widget widget, int widgetId)
    {
        for (Widget parent = widget == null ? null : widget.getParent(); parent != null; parent = parent.getParent())
        {
            if (parent.getId() == widgetId)
            {
                return true;
            }
        }
        return false;
    }

    private static String codeFromText(Widget widget)
    {
        String normalized = normalizeWidgetText(widget == null ? null : widget.getText());
        return CODE_PATTERN.matcher(normalized).matches() && FairyRingDestination.isValidCode(normalized)
            ? normalized : null;
    }

    private static String codeIdentity(Widget widget)
    {
        String fromText = codeFromText(widget);
        if (fromText != null)
        {
            return fromText;
        }

        String normalizedName = normalizeWidgetText(widget == null ? null : widget.getName());
        return CODE_PATTERN.matcher(normalizedName).matches() && FairyRingDestination.isValidCode(normalizedName)
            ? normalizedName : null;
    }

    private static Widget findBestLabelWidget(List<Widget> roots, String code)
    {
        List<Widget> candidates = new ArrayList<>();
        Set<Widget> visited = identitySet();
        for (Widget root : roots)
        {
            collectTextWidgets(root, candidates, visited);
        }

        return candidates.stream()
            .filter(widget -> {
                String text = Text.removeTags(nullToEmpty(widget.getText())).trim();
                String normalized = text.replace(" ", "").toUpperCase();
                return !text.isEmpty()
                    && !normalized.equals(code)
                    && !CODE_PATTERN.matcher(normalized).matches();
            })
            .max(Comparator.comparingInt(widget -> Text.removeTags(nullToEmpty(widget.getText())).length()))
            .orElse(null);
    }

    private static void collectTextWidgets(Widget widget, List<Widget> output, Set<Widget> visited)
    {
        if (widget == null || !visited.add(widget) || isOrganizerHandle(widget))
        {
            return;
        }

        if (widget.getText() != null && !widget.getText().isEmpty())
        {
            output.add(widget);
        }

        for (Widget child : directChildren(widget))
        {
            collectTextWidgets(child, output, visited);
        }
    }

    /**
     * RuneLite exposes static, dynamic, and nested child views. They can contain the same
     * Widget object more than once, so object identity is used rather than widget id.
     */
    private static List<Widget> directChildren(Widget widget)
    {
        Set<Widget> unique = identitySet();
        addAll(unique, widget.getDynamicChildren());
        addAll(unique, widget.getStaticChildren());
        addAll(unique, widget.getNestedChildren());
        return new ArrayList<>(unique);
    }

    private static void addAll(Set<Widget> unique, Widget[] widgets)
    {
        if (widgets == null)
        {
            return;
        }

        for (Widget widget : widgets)
        {
            if (widget != null && !isOrganizerHandle(widget))
            {
                unique.add(widget);
            }
        }
    }

    private static Set<Widget> identitySet()
    {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static String normalizeWidgetText(String text)
    {
        return Text.removeTags(nullToEmpty(text)).replace(" ", "").trim().toUpperCase();
    }

    private static boolean isOrganizerHandle(Widget widget)
    {
        return widget != null && widget.getName() != null && widget.getName().startsWith(HANDLE_NAME);
    }

    private static String nullToEmpty(String value)
    {
        return value == null ? "" : value;
    }
}
