package com.fairyringorganizer;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;

/**
 * Player-facing settings plus Organizer-owned persistence group names. Legacy key names are
 * intentionally retained where noted so existing RuneLite profiles are not silently reset.
 */
@ConfigGroup(FairyRingOrganizerConfig.GROUP)
public interface FairyRingOrganizerConfig extends Config
{
    String GROUP = "fairyringorganizer";
    String LABEL_GROUP = GROUP + ".labels";
    String QUICK_GROUP = GROUP + ".quick";

    @ConfigSection(
        name = "Configure interface",
        description = "Sort and customize the Configure list.",
        position = 0
    )
    String interfaceSection = "interface";

    @ConfigItem(
        keyName = "favoriteSort",
        name = "Favorites sort",
        description = "Sort favorited rings by name, code, or manual order.",
        section = interfaceSection,
        position = 0
    )
    default SortMode favoriteSort()
    {
        return SortMode.MANUAL;
    }

    @ConfigItem(
        keyName = "reorderFavoriteSubmenu",
        name = "Reorder Favourites submenu",
        description = "Match the right-click Favourites submenu to the Favorites order in Configure.",
        section = interfaceSection,
        position = 1
    )
    default boolean reorderFavoriteSubmenu()
    {
        return false;
    }

    @ConfigItem(
        keyName = "remainingSort",
        name = "Remaining codes sort",
        description = "Sort non-favorite rings by name, code, or manual order.",
        section = interfaceSection,
        position = 2
    )
    default SortMode remainingSort()
    {
        return SortMode.CODE;
    }

    @ConfigItem(
        keyName = "showDragHandles",
        name = "Show drag handles",
        description = "Show drag grips when using Manual sorting.",
        section = interfaceSection,
        position = 3
    )
    default boolean showDragHandles()
    {
        return true;
    }

    @ConfigItem(
        keyName = "renameInterfaceRows",
        name = "Show custom names in list",
        description = "Show custom names in the Configure list. Names are limited to 40 characters.",
        section = interfaceSection,
        position = 4
    )
    default boolean renameInterfaceRows()
    {
        return true;
    }

    @ConfigSection(
        name = "Labels",
        description = "Customize Fairy Ring names shown in menus.",
        position = 1
    )
    String labelSection = "labels";

    @ConfigItem(
        keyName = "labelMenus",
        name = "Label fairy ring menus",
        description = "Show destination names on Fairy Ring menu entries, using custom names when set.",
        section = labelSection,
        position = 0
    )
    default boolean labelMenus()
    {
        return true;
    }

    @ConfigItem(
        keyName = "showCodeInMenuLabel",
        name = "Keep code in menu label",
        description = "Show labels as Name (CODE) instead of only Name.",
        section = labelSection,
        position = 1
    )
    default boolean showCodeInMenuLabel()
    {
        return true;
    }

    // Internal section id retained from earlier releases; player-facing name is "Right-click menu".
    @ConfigSection(
        name = "Right-click menu",
        description = "Customize the Fairy Ring right-click menu.",
        position = 2
    )
    String menuSection = "colors";

    @ConfigItem(
        keyName = "hideRecentDestination",
        name = "Hide recent",
        description = "Hide Last-destination and its matching duplicate in Favourites.",
        section = menuSection,
        position = 0
    )
    default boolean hideRecentDestination()
    {
        return false;
    }

    @ConfigItem(
        keyName = "hideZanaris",
        name = "Hide Zanaris",
        description = "Hide the top-level Zanaris (BKS) shortcut. Favorited BKS entries remain.",
        section = menuSection,
        position = 1
    )
    default boolean hideZanaris()
    {
        return false;
    }

    @ConfigItem(
        keyName = "favoriteMenuColors",
        name = "Recolor Names",
        description = "Recolor names in Favourites. One rule per line: CODE, Color (e.g. DKR, Red or AIQ, #FF0000).",
        section = menuSection,
        position = 2
    )
    default String favoriteMenuColors()
    {
        return "";
    }

    // Keep the original keyName so existing users retain their saved setting.
    @ConfigItem(
        keyName = "perRingFavorites",
        name = "Allow Unique Codes on Rings",
        description = "Lets each Fairy Ring remember its own favorite code for left-click. "
            + "Set it through Swap left-click; unconfigured rings use the normal default.",
        section = menuSection,
        position = 3
    )
    default boolean perRingFavorites()
    {
        return false;
    }

    @ConfigSection(
        name = "Diagnostics",
        description = "Troubleshooting options.",
        position = 3
    )
    String diagnosticsSection = "diagnostics";

    // Legacy persistence key retained to avoid resetting existing diagnostics settings.
    @ConfigItem(
        keyName = "debugWidgetScan",
        name = "Debug diagnostics",
        description = "Log troubleshooting details to the developer console.",
        section = diagnosticsSection,
        position = 0
    )
    default boolean debugDiagnostics()
    {
        return false;
    }

}
