package com.fairyringorganizer;

import java.awt.Color;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javax.inject.Inject;

/** Parses optional per-code colours used only to restyle text on existing Favourites entries. */
public class FairyRingColorService
{
    private static final Map<String, Color> NAMED_COLORS;

    static
    {
        Map<String, Color> colors = new HashMap<>();
        colors.put("red", new Color(0xFF0000));
        colors.put("blue", new Color(0x3F7FFF));
        colors.put("green", new Color(0x00C853));
        colors.put("lime", new Color(0x7CFC00));
        colors.put("yellow", new Color(0xFFFF00));
        colors.put("orange", new Color(0xFF981F));
        colors.put("purple", new Color(0xA855F7));
        colors.put("magenta", new Color(0xFF00FF));
        colors.put("cyan", new Color(0x00FFFF));
        colors.put("pink", new Color(0xFF69B4));
        colors.put("white", new Color(0xFFFFFF));
        colors.put("gray", new Color(0xA0A0A0));
        colors.put("grey", new Color(0xA0A0A0));
        colors.put("black", new Color(0x000000));
        NAMED_COLORS = Collections.unmodifiableMap(colors);
    }

    private final FairyRingOrganizerConfig config;
    private String cachedRaw;
    private Map<String, Color> cachedColors = Collections.emptyMap();

    @Inject
    public FairyRingColorService(FairyRingOrganizerConfig config)
    {
        this.config = config;
    }

    public Color getFavoriteMenuColor(String code)
    {
        String normalized = FairyRingOrderService.normalizeCode(code);
        if (!FairyRingDestination.isValidCode(normalized))
        {
            return null;
        }

        String raw = config.favoriteMenuColors();
        raw = raw == null ? "" : raw;
        if (!raw.equals(cachedRaw))
        {
            cachedRaw = raw;
            cachedColors = parse(raw);
        }
        return cachedColors.get(normalized);
    }

    public void invalidate()
    {
        cachedRaw = null;
        cachedColors = Collections.emptyMap();
    }

    static Map<String, Color> parse(String raw)
    {
        if (raw == null || raw.trim().isEmpty())
        {
            return Collections.emptyMap();
        }

        Map<String, Color> result = new LinkedHashMap<>();
        for (String line : raw.split("\\R"))
        {
            String trimmed = line.trim();
            if (trimmed.isEmpty())
            {
                continue;
            }

            int comma = trimmed.indexOf(',');
            if (comma <= 0 || comma >= trimmed.length() - 1)
            {
                continue;
            }

            String code = FairyRingOrderService.normalizeCode(trimmed.substring(0, comma));
            if (!FairyRingDestination.isValidCode(code))
            {
                continue;
            }

            Color color = parseColor(trimmed.substring(comma + 1));
            if (color != null)
            {
                // Last valid line wins if a code appears more than once.
                result.put(code, color);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    static Color parseColor(String value)
    {
        if (value == null)
        {
            return null;
        }

        String normalized = value.trim().toLowerCase(Locale.ROOT);
        Color named = NAMED_COLORS.get(normalized);
        if (named != null)
        {
            return named;
        }

        if (normalized.startsWith("#"))
        {
            normalized = normalized.substring(1);
        }
        else if (normalized.startsWith("0x"))
        {
            normalized = normalized.substring(2);
        }

        if (!normalized.matches("[0-9a-f]{6}"))
        {
            return null;
        }

        try
        {
            return new Color(Integer.parseInt(normalized, 16));
        }
        catch (NumberFormatException ignored)
        {
            return null;
        }
    }
}
