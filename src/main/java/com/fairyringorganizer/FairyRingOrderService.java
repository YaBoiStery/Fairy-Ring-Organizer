package com.fairyringorganizer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.inject.Inject;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.util.Text;

/**
 * Computes display order and persists only fairy-ring code sequences through ConfigManager.
 * This service has no widget, menu, input, or game-action access.
 */
public class FairyRingOrderService
{
    private static final String FAVORITE_ORDER_KEY = "favoriteOrder";
    private static final String REMAINING_ORDER_KEY = "remainingOrder";

    private final ConfigManager configManager;
    private final FairyRingLabelService labelService;

    @Inject
    public FairyRingOrderService(ConfigManager configManager, FairyRingLabelService labelService)
    {
        this.configManager = configManager;
        this.labelService = labelService;
    }

    public List<String> sortCodes(List<String> visibleCodes, FairyRingSection section, SortMode mode)
    {
        List<String> normalized = visibleCodes.stream()
            .map(FairyRingOrderService::normalizeCode)
            .filter(FairyRingDestination::isValidCode)
            .distinct()
            .collect(Collectors.toCollection(ArrayList::new));

        if (mode == SortMode.CODE)
        {
            normalized.sort(String.CASE_INSENSITIVE_ORDER);
            return normalized;
        }

        if (mode == SortMode.NAME)
        {
            // Resolve each label once. Comparator-based sorting can otherwise ask for the
            // same name many times, causing needless config/string work.
            Map<String, String> sortNames = new HashMap<>();
            for (String code : normalized)
            {
                sortNames.put(code, labelService.getEffectiveName(code).toLowerCase(Locale.ROOT));
            }
            normalized.sort(Comparator
                .comparing((String code) -> sortNames.getOrDefault(code, code))
                .thenComparing(Function.identity(), String.CASE_INSENSITIVE_ORDER));
            return normalized;
        }

        List<String> saved = getSavedOrder(section);
        Set<String> visible = new LinkedHashSet<>(normalized);
        List<String> result = new ArrayList<>();

        for (String code : saved)
        {
            if (visible.remove(code))
            {
                result.add(code);
            }
        }

        // Newly seen codes are appended in their current interface order.
        result.addAll(visible);
        return result;
    }

    public List<String> move(FairyRingSection section, List<String> currentCodes, String code, int targetIndex)
    {
        List<String> current = currentCodes.stream()
            .map(FairyRingOrderService::normalizeCode)
            .filter(FairyRingDestination::isValidCode)
            .distinct()
            .collect(Collectors.toCollection(ArrayList::new));

        String normalizedCode = normalizeCode(code);
        if (!current.remove(normalizedCode))
        {
            return new ArrayList<>();
        }

        int boundedIndex = Math.max(0, Math.min(targetIndex, current.size()));
        current.add(boundedIndex, normalizedCode);

        // Preserve temporarily absent codes while the current section is rearranged.
        // Favorite re-entry is handled separately: when a code actually becomes a favorite
        // again, appendFavoritesToBottom(...) explicitly discards its old Favorite rank.
        saveOrderPreservingMissing(section, current);
        return new ArrayList<>(current);
    }

    /**
     * A ring newly added to Jagex Favorites is treated as a new priority and placed at
     * the bottom of the saved manual Favorites order. Removing it first therefore
     * intentionally discards its previous Favorite rank without deleting other settings.
     */
    public void appendFavoritesToBottom(List<String> currentFavoriteCodes, List<String> newlyFavoritedCodes)
    {
        if (newlyFavoritedCodes == null || newlyFavoritedCodes.isEmpty())
        {
            return;
        }

        List<String> saved = getSavedOrder(FairyRingSection.FAVORITES);
        Set<String> newSet = newlyFavoritedCodes.stream()
            .map(FairyRingOrderService::normalizeCode)
            .filter(FairyRingDestination::isValidCode)
            .collect(Collectors.toCollection(LinkedHashSet::new));

        // Make sure every already-existing favorite has a rank before the new entries.
        // This matters when Manual has never been moved/saved yet: adding a favorite must
        // still put it at the bottom rather than making it the only ranked (and first) code.
        if (currentFavoriteCodes != null)
        {
            for (String code : currentFavoriteCodes)
            {
                String normalized = normalizeCode(code);
                if (FairyRingDestination.isValidCode(normalized)
                    && !newSet.contains(normalized)
                    && !saved.contains(normalized))
                {
                    saved.add(normalized);
                }
            }
        }

        for (String normalized : newSet)
        {
            saved.remove(normalized);
            saved.add(normalized);
        }
        saveOrder(FairyRingSection.FAVORITES, saved);
    }

    public void saveOrder(FairyRingSection section, List<String> codes)
    {
        List<String> normalized = codes.stream()
            .map(FairyRingOrderService::normalizeCode)
            .filter(FairyRingDestination::isValidCode)
            .distinct()
            .collect(Collectors.toList());

        configManager.setConfiguration(
            FairyRingOrganizerConfig.GROUP,
            keyFor(section),
            Text.toCSV(normalized));
    }

    /**
     * Replaces the relative order of currently present codes while retaining previously
     * saved codes that are absent. Missing codes are inserted at their nearest historical
     * boundary so a temporary favorite transition does not destroy manual-order history.
     */
    private void saveOrderPreservingMissing(FairyRingSection section, List<String> currentOrderedCodes)
    {
        List<String> current = currentOrderedCodes.stream()
            .map(FairyRingOrderService::normalizeCode)
            .filter(FairyRingDestination::isValidCode)
            .distinct()
            .collect(Collectors.toCollection(ArrayList::new));

        List<String> previous = getSavedOrder(section);
        if (previous.isEmpty())
        {
            saveOrder(section, current);
            return;
        }

        Set<String> currentSet = new LinkedHashSet<>(current);
        List<String> missing = previous.stream()
            .filter(code -> !currentSet.contains(code))
            .collect(Collectors.toList());

        if (missing.isEmpty())
        {
            saveOrder(section, current);
            return;
        }

        List<String> merged = new ArrayList<>(current);
        for (String missingCode : missing)
        {
            int oldIndex = previous.indexOf(missingCode);
            String previousAnchor = null;
            String nextAnchor = null;

            for (int index = oldIndex - 1; index >= 0; index--)
            {
                if (currentSet.contains(previous.get(index)))
                {
                    previousAnchor = previous.get(index);
                    break;
                }
            }
            for (int index = oldIndex + 1; index < previous.size(); index++)
            {
                if (currentSet.contains(previous.get(index)))
                {
                    nextAnchor = previous.get(index);
                    break;
                }
            }

            int insertAt;
            if (previousAnchor != null)
            {
                insertAt = merged.indexOf(previousAnchor) + 1;
                // Keep multiple missing codes in their historical sequence after the anchor.
                while (insertAt < merged.size() && missing.contains(merged.get(insertAt))
                    && previous.indexOf(merged.get(insertAt)) < oldIndex)
                {
                    insertAt++;
                }
            }
            else if (nextAnchor != null)
            {
                insertAt = Math.max(0, merged.indexOf(nextAnchor));
            }
            else
            {
                insertAt = merged.size();
            }
            merged.add(Math.max(0, Math.min(insertAt, merged.size())), missingCode);
        }

        saveOrder(section, merged);
    }

    public List<String> getSavedOrder(FairyRingSection section)
    {
        String raw = configManager.getConfiguration(FairyRingOrganizerConfig.GROUP, keyFor(section));
        if (raw == null || raw.trim().isEmpty())
        {
            return new ArrayList<>();
        }

        return Text.fromCSV(raw).stream()
            .map(FairyRingOrderService::normalizeCode)
            .filter(FairyRingDestination::isValidCode)
            .distinct()
            .collect(Collectors.toCollection(ArrayList::new));
    }

    public void clearOrders()
    {
        configManager.unsetConfiguration(FairyRingOrganizerConfig.GROUP, FAVORITE_ORDER_KEY);
        configManager.unsetConfiguration(FairyRingOrganizerConfig.GROUP, REMAINING_ORDER_KEY);
    }

    public static boolean isOrderKey(String key)
    {
        return FAVORITE_ORDER_KEY.equals(key) || REMAINING_ORDER_KEY.equals(key);
    }

    private static String keyFor(FairyRingSection section)
    {
        return section == FairyRingSection.FAVORITES ? FAVORITE_ORDER_KEY : REMAINING_ORDER_KEY;
    }

    public static String normalizeCode(String code)
    {
        return FairyRingDestination.normalize(code);
    }
}
