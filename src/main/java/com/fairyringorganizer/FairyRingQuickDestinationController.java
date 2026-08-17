package com.fairyringorganizer;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.client.util.Text;

/**
 * Adds optional per-location Fairy Ring defaults to RuneLite's existing Swap left-click menu.
 *
 * The submenu entries modified here are RuneLite configuration helpers, not game actions.
 * Selecting a Favorite stores only an Organizer ring-location -> destination-code preference;
 * it does not invoke the Favorite action, and RuneLite's global Menu Entry Swapper object swap
 * remains unchanged. A teleport can occur only later from the user's normal click on an existing
 * Fairy Ring action entry.
 */
@Slf4j
public class FairyRingQuickDestinationController
{
    private static final String USE_GLOBAL_OPTION = "Use global default (this ring)";

    private final Client client;
    private final FairyRingOrganizerConfig config;
    private final FairyRingQuickDestinationService quickDestinationService;
    private final FairyRingLabelService labelService;
    private final FairyRingMenuController menuController;

    @Inject
    public FairyRingQuickDestinationController(
        Client client,
        FairyRingOrganizerConfig config,
        FairyRingQuickDestinationService quickDestinationService,
        FairyRingLabelService labelService,
        FairyRingMenuController menuController)
    {
        this.client = client;
        this.config = config;
        this.quickDestinationService = quickDestinationService;
        this.labelService = labelService;
        this.menuController = menuController;
    }

    /**
     * Rewire only Favorite choices inside RuneLite's existing Fairy Ring Swap left-click helper
     * submenu so a click stores the ring-local preference. These helper choices remain local
     * configuration actions; Configure, Last-destination, Zanaris, Favourites, Walk here, Reset,
     * and the entire Swap shift-click submenu remain RuneLite-owned.
     */
    public void configurePerRingLeftClickChoices()
    {
        if (!config.perRingFavorites())
        {
            return;
        }

        Menu root = client.getMenu();
        MenuEntry sourceEntry = menuController.findCurrentPhysicalRingEntry(root);
        if (sourceEntry == null)
        {
            return;
        }

        String ringKey = quickDestinationService.keyForMenuEntry(sourceEntry);
        if (ringKey == null)
        {
            return;
        }

        List<String> favoriteCodes = menuController.getFavoriteCodesSnapshot();
        Set<String> favoriteSet = new HashSet<>(favoriteCodes);
        boolean hasFavoriteSnapshot = !favoriteSet.isEmpty();

        String current = quickDestinationService.get(ringKey);

        for (MenuEntry entry : root.getMenuEntries())
        {
            if (!isFairyRingLeftClickSwapMenu(entry))
            {
                continue;
            }

            Menu submenu = entry.getSubMenu();
            if (submenu == null)
            {
                continue;
            }

            for (MenuEntry child : submenu.getMenuEntries())
            {
                String plain = plainOption(child);

                // When this physical ring already has an Organizer override, choosing
                // RuneLite's normal Configure option must first remove that local override.
                // Then preserve/invoke MES's original callback so Configure is still saved as
                // the global fallback for unconfigured rings. Without this wrapper, MES would
                // switch globally to Configure while Organizer immediately reapplied the stale
                // per-ring destination, making it look impossible to switch this ring back.
                if (current != null && plain.equalsIgnoreCase("Configure"))
                {
                    // This is MES's existing RUNELITE configuration callback for choosing
                    // Configure as the object swap; it is not a RuneScape/game-action callback.
                    final java.util.function.Consumer<MenuEntry> originalOnClick = child.onClick();
                    child.onClick(clicked ->
                    {
                        boolean hadLocalDefault = quickDestinationService.get(ringKey) != null;
                        quickDestinationService.clear(ringKey);
                        if (hadLocalDefault && config.debugDiagnostics())
                        {
                            log.debug("Fairy Ring Organizer: ring default cleared: ring={} source=Configure", ringKey);
                        }
                        if (originalOnClick != null)
                        {
                            originalOnClick.accept(clicked);
                        }
                    });
                    continue;
                }

                // Last-destination can carry the same destination code as a Favorite.
                // It must remain RuneLite's normal global Last-destination choice.
                if (plain.regionMatches(true, 0, "Last", 0, 4))
                {
                    continue;
                }

                String code = menuController.resolveMenuCode(child);
                if (code == null)
                {
                    continue;
                }

                // Normally the populated Jagex Favourites submenu supplies the membership
                // snapshot. If another presentation plugin wraps that submenu so the snapshot
                // is unavailable, fall back to the ordinary destination-code choices already present
                // in RuneLite's Swap left-click helper. Last-destination is excluded above and
                // Zanaris is excluded here, so this fallback cannot turn those global special
                // choices into per-ring Favorites.
                if (hasFavoriteSnapshot)
                {
                    if (!favoriteSet.contains(code))
                    {
                        continue;
                    }
                }
                else if (plain.regionMatches(true, 0, "Zanaris", 0, 7))
                {
                    continue;
                }

                final String selectedCode = code;
                child.setOption(formatChoiceLabel(code, code.equals(current)))
                    .onClick(clicked ->
                    {
                        boolean changed = !selectedCode.equals(quickDestinationService.get(ringKey));
                        quickDestinationService.set(ringKey, selectedCode);
                        if (changed && config.debugDiagnostics())
                        {
                            log.debug("Fairy Ring Organizer: ring default set: ring={} code={}", ringKey, selectedCode);
                        }
                    });
            }

            if (current != null && !containsOption(submenu, USE_GLOBAL_OPTION))
            {
                submenu.createMenuEntry(0)
                    .setOption(USE_GLOBAL_OPTION)
                    .setType(MenuAction.RUNELITE)
                    .onClick(clicked ->
                    {
                        boolean hadLocalDefault = quickDestinationService.get(ringKey) != null;
                        quickDestinationService.clear(ringKey);
                        if (hadLocalDefault && config.debugDiagnostics())
                        {
                            log.debug("Fairy Ring Organizer: ring default cleared: ring={} source=global", ringKey);
                        }
                    });
            }
        }

    }

    private static boolean isFairyRingLeftClickSwapMenu(MenuEntry entry)
    {
        if (entry == null)
        {
            return false;
        }

        String target = Text.removeTags(entry.getTarget() == null ? "" : entry.getTarget());
        if (!target.toLowerCase(Locale.ROOT).contains("fairy ring"))
        {
            return false;
        }

        return plainOption(entry).equalsIgnoreCase("Swap left-click");
    }

    private static boolean containsOption(Menu menu, String option)
    {
        for (MenuEntry entry : menu.getMenuEntries())
        {
            if (plainOption(entry).equalsIgnoreCase(option))
            {
                return true;
            }
        }
        return false;
    }

    private String formatChoiceLabel(String code, boolean selected)
    {
        String label;
        if (!config.labelMenus())
        {
            label = code;
        }
        else
        {
            String name = labelService.getEffectiveName(code);
            label = config.showCodeInMenuLabel() ? name + " (" + code + ')' : name;
        }

        return selected ? "* " + label : label;
    }

    private static String plainOption(MenuEntry entry)
    {
        if (entry == null)
        {
            return "";
        }
        return Text.removeTags(entry.getOption() == null ? "" : entry.getOption()).trim();
    }
}
