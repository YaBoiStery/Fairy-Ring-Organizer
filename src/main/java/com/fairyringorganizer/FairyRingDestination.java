package com.fairyringorganizer;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Client-side destination catalogue used only for labels, matching, and sorting.
 * It is not an action table and does not invoke, select, or teleport to any fairy ring.
 *
 * The catalogue is intentionally not used as the validity gate. New Jagex codes that
 * match the three fairy-ring dials remain usable even before this enum is updated.
 */
public enum FairyRingDestination
{
    AIQ("Mudskipper Point"),
    AIR("South-east of Ardougne"),
    AIS("Auburn Valley"),
    AJP("Avium Savannah"),
    AJQ("Cave south of Dorgesh-Kaan"),
    AJR("Slayer cave"),
    AJS("Penguins near Miscellania"),
    AKP("Necropolis"),
    AKQ("Piscatoris Hunter area"),
    AKR("Hosidius Vinery"),
    AKS("Feldip Hunter area"),
    ALP("Lighthouse"),
    ALQ("Haunted Woods"),
    ALR("Abyssal Area"),
    ALS("McGrubor's Wood"),
    BIP("South-west of Mort Myre"),
    BIQ("Kalphite Hive"),
    BIS("Ardougne Zoo"),
    BJP("Isle of Souls"),
    BJR("Fisher King Realm"),
    BJS("Near Zul-Andra"),
    BKP("South of Castle Wars"),
    BKQ("Enchanted Valley"),
    BKR("Mort Myre Swamp"),
    BKS("Zanaris"),
    BLP("TzHaar area"),
    BLQ("Yu'biusk"),
    BLR("Legends' Guild"),
    BLS("Mount Quidamortem"),
    CIP("Miscellania"),
    CIQ("North-west of Yanille"),
    CIR("Farming Guild"),
    CIS("Arceuus Library"),
    CJQ("The Great Conch"),
    CJR("Sinclair Mansion"),
    CKP("Cosmic entity's plane"),
    CKQ("Aldarin"),
    CKR("Tai Bwo Wannai"),
    CKS("Canifis"),
    CLP("South of Draynor Village"),
    CLR("Ape Atoll"),
    CLS("Hazelmere's home"),
    DIP("Abyssal Nexus"),
    DIQ("Player-owned house"),
    DIR("Gorak's Plane"),
    DIS("Wizards' Tower"),
    DJP("Tower of Life"),
    DJR("Chasm of Fire"),
    DKP("South of Musa Point"),
    DKR("Edgeville", "Edgeville / GE", "Edgeville, Grand Exchange"),
    DKS("Polar Hunter area"),
    DLP("Grimstone Dungeon"),
    DLQ("North of Nardah"),
    DLR("Poison Waste"),
    DLS("The Hollows");

    // The three dials are A-D, I-L, and P-S respectively.
    private static final Pattern VALID_CODE = Pattern.compile("^[A-D][I-L][P-S]$");

    private static final Map<String, FairyRingDestination> BY_CODE = Arrays.stream(values())
        .collect(Collectors.toUnmodifiableMap(Enum::name, value -> value));

    private final String destination;
    private final String[] aliases;

    FairyRingDestination(String destination, String... aliases)
    {
        this.destination = destination;
        this.aliases = aliases == null ? new String[0] : aliases;
    }

    public String getCode()
    {
        return name();
    }

    public String getDestination()
    {
        return destination;
    }

    public static FairyRingDestination forCode(String code)
    {
        if (code == null)
        {
            return null;
        }
        return BY_CODE.get(normalize(code));
    }

    /**
     * Resolve a human-readable menu label back to its fairy-ring code. This is primarily
     * a compatibility path for other client-side menu-label plugins which can replace the
     * original bare code before Organizer's final menu presentation pass.
     */
    public static FairyRingDestination forDisplayAlias(String displayName)
    {
        String normalized = normalizeDisplayName(displayName);
        if (normalized.isEmpty())
        {
            return null;
        }

        for (FairyRingDestination destination : values())
        {
            if (normalizeDisplayName(destination.destination).equals(normalized))
            {
                return destination;
            }

            for (String alias : destination.aliases)
            {
                if (normalizeDisplayName(alias).equals(normalized))
                {
                    return destination;
                }
            }
        }
        return null;
    }

    private static String normalizeDisplayName(String value)
    {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /**
     * Validates the shape of a fairy-ring code without requiring the code to already be
     * present in this local catalogue. This makes the plugin fail open when Jagex adds a
     * destination before the plugin catalogue is updated.
     */
    public static boolean isValidCode(String code)
    {
        return VALID_CODE.matcher(normalize(code)).matches();
    }

    public static String normalize(String code)
    {
        return code == null ? "" : code.replace(" ", "").trim().toUpperCase(Locale.ROOT);
    }
}
