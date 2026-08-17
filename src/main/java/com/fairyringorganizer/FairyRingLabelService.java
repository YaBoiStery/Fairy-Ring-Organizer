package com.fairyringorganizer;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.util.Text;

/** Resolves/sanitizes local display names and persists them only through RuneLite ConfigManager. */
@Singleton
public class FairyRingLabelService
{
    public static final int MAX_CUSTOM_LABEL_LENGTH = 40;
    private static final int MAX_OBSERVED_NAME_LENGTH = 120;

    private final ConfigManager configManager;

    // Fallback names observed directly from Jagex's Configure rows. This lets a newly
    // added valid fairy-ring code work before FairyRingDestination is updated.
    private final Map<String, String> observedDefaultNames = new ConcurrentHashMap<>();

    // Effective labels are read frequently by sorting, search callbacks, and menu presentation.
    // Cache them so those hot paths do not repeatedly hit ConfigManager and sanitize strings.
    private final Map<String, String> effectiveNameCache = new ConcurrentHashMap<>();

    @Inject
    public FairyRingLabelService(ConfigManager configManager)
    {
        this.configManager = configManager;
    }

    /** Priority: Organizer custom label -> known destination -> observed Jagex name -> code. */
    public String getEffectiveName(String code)
    {
        String normalized = FairyRingOrderService.normalizeCode(code);
        if (!FairyRingDestination.isValidCode(normalized))
        {
            return normalized;
        }
        return effectiveNameCache.computeIfAbsent(normalized, this::resolveEffectiveName);
    }

    private String resolveEffectiveName(String normalized)
    {
        String own = getOwnCustomLabel(normalized);
        if (own != null)
        {
            return own;
        }

        FairyRingDestination destination = FairyRingDestination.forCode(normalized);
        if (destination != null)
        {
            return destination.getDestination();
        }

        return observedDefaultNames.getOrDefault(normalized, normalized);
    }

    /**
     * Captures Jagex's own row label before this plugin replaces it. Known catalogue
     * entries are ignored because their stable local name is preferred.
     */
    public void observeDefaultName(String code, String widgetText)
    {
        String normalized = FairyRingOrderService.normalizeCode(code);
        if (!FairyRingDestination.isValidCode(normalized) || FairyRingDestination.forCode(normalized) != null)
        {
            return;
        }

        String clean = sanitizeDisplayText(widgetText, MAX_OBSERVED_NAME_LENGTH);
        if (!clean.isEmpty() && !clean.equalsIgnoreCase(normalized)
            && observedDefaultNames.putIfAbsent(normalized, clean) == null)
        {
            effectiveNameCache.remove(normalized);
        }
    }

    public String getOwnCustomLabel(String code)
    {
        String normalized = FairyRingOrderService.normalizeCode(code);
        if (!FairyRingDestination.isValidCode(normalized))
        {
            return null;
        }

        String value = configManager.getConfiguration(FairyRingOrganizerConfig.LABEL_GROUP, normalized);
        if (value == null)
        {
            return null;
        }

        value = sanitizeCustomLabel(value);
        return value.isEmpty() ? null : value;
    }

    public void setOwnCustomLabel(String code, String label)
    {
        String normalized = FairyRingOrderService.normalizeCode(code);
        if (!FairyRingDestination.isValidCode(normalized))
        {
            return;
        }

        String clean = sanitizeCustomLabel(label);
        if (clean.isEmpty())
        {
            configManager.unsetConfiguration(FairyRingOrganizerConfig.LABEL_GROUP, normalized);
        }
        else
        {
            configManager.setConfiguration(FairyRingOrganizerConfig.LABEL_GROUP, normalized, clean);
        }
        effectiveNameCache.remove(normalized);
    }

    /**
     * Recover a code from a human-readable menu label after another presentation plugin has
     * already replaced the original bare code. Known catalogue aliases are supported, and
     * live Jagex names learned from Configure are accepted as a second compatibility path.
     */
    public String resolveCodeFromDisplayLabel(String displayLabel)
    {
        String clean = sanitizeDisplayText(displayLabel, MAX_OBSERVED_NAME_LENGTH);
        if (clean.isEmpty())
        {
            return null;
        }

        FairyRingDestination known = FairyRingDestination.forDisplayAlias(clean);
        if (known != null)
        {
            return known.getCode();
        }

        String resolved = null;
        for (Map.Entry<String, String> entry : observedDefaultNames.entrySet())
        {
            if (!entry.getValue().equalsIgnoreCase(clean))
            {
                continue;
            }

            // Do not guess if two future/native rows ever expose the exact same display name.
            if (resolved != null && !resolved.equals(entry.getKey()))
            {
                return null;
            }
            resolved = entry.getKey();
        }
        return resolved;
    }

    public void clearOwnCustomLabel(String code)
    {
        setOwnCustomLabel(code, null);
    }

    public void clearAllOwnLabels()
    {
        // Clear every current/future label key instead of only codes compiled into the enum.
        // ConfigManager returns flattened keys such as "fairyringorganizer.labels.DKR".
        List<String> keys = configManager.getConfigurationKeys(FairyRingOrganizerConfig.LABEL_GROUP + ".");
        for (String key : keys)
        {
            int lastDot = key.lastIndexOf('.');
            if (lastDot <= 0 || lastDot >= key.length() - 1)
            {
                continue;
            }

            configManager.unsetConfiguration(key.substring(0, lastDot), key.substring(lastDot + 1));
        }
        observedDefaultNames.clear();
        effectiveNameCache.clear();
    }

    public void invalidateAll()
    {
        effectiveNameCache.clear();
    }

    /**
     * Removes Jagex/RuneLite markup, control characters, repeated whitespace, and caps
     * labels at a UI-friendly length. Punctuation and normal Unicode text are retained.
     */
    public static String sanitizeCustomLabel(String label)
    {
        return sanitizeDisplayText(label, MAX_CUSTOM_LABEL_LENGTH);
    }

    private static String sanitizeDisplayText(String value, int maxLength)
    {
        if (value == null)
        {
            return "";
        }

        String clean = Text.removeTags(value)
            .replaceAll("[\\p{Cntrl}&&[^\\t\\n\\r]]", "")
            .replaceAll("[\\t\\n\\r]+", " ")
            .replaceAll("\\s{2,}", " ")
            .trim();

        int codePoints = clean.codePointCount(0, clean.length());
        if (codePoints > maxLength)
        {
            int end = clean.offsetByCodePoints(0, maxLength);
            clean = clean.substring(0, end).trim();
        }
        return clean;
    }

}
