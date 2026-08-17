package com.fairyringorganizer;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.client.util.ColorUtil;
import net.runelite.client.util.Text;

/**
 * Changes the presentation/order of the existing Fairy Ring menu while preserving
 * RuneLite/Jagex action semantics. It adds only RUNELITE-local configuration entries; it never
 * adds a new menu entry whose callback sends a game action. Per-ring overrides reuse an existing
 * root action slot, and Organizer never invokes the copied Favorite/teleport action itself.
 */
public class FairyRingMenuController
{
    private static final Pattern BARE_CODE = Pattern.compile("^([A-D][I-L][P-S])$");
    private static final Pattern CODE_IN_PARENS = Pattern.compile(".*\\(([A-D][I-L][P-S])\\)\\s*$");
    private static final Pattern LAST_DESTINATION = Pattern.compile(
        "^Last-destination \\(([A-D][I-L][P-S])\\)$",
        Pattern.CASE_INSENSITIVE);

    private final Client client;
    private final FairyRingOrganizerConfig config;
    private final FairyRingOrderService orderService;
    private final FairyRingLabelService labelService;
    private final FairyRingColorService colorService;
    private final FairyRingQuickDestinationService quickDestinationService;

    // Identity-by-object cache: continue recognizing the same existing MenuEntry after
    // the Organizer changes its visible option from DKR to "GE". The cache is
    // reset at the beginning of each menu build/open, so old menu objects do not accumulate.
    private final Map<MenuEntry, String> menuEntryCodes = new IdentityHashMap<>();
    private String recentDestinationCode;
    private boolean fairyMenuSeen;
    private boolean captureActive;
    private List<String> favoriteCodesSnapshot = new ArrayList<>();

    @Inject
    public FairyRingMenuController(
        Client client,
        FairyRingOrganizerConfig config,
        FairyRingOrderService orderService,
        FairyRingLabelService labelService,
        FairyRingColorService colorService,
        FairyRingQuickDestinationService quickDestinationService)
    {
        this.client = client;
        this.config = config;
        this.orderService = orderService;
        this.labelService = labelService;
        this.colorService = colorService;
        this.quickDestinationService = quickDestinationService;
    }

    /** Very cheap MenuEntryAdded gate used to keep PostMenuSort dormant elsewhere. */
    public void observeMenuEntryAdded(MenuEntry entry)
    {
        if (entry == null)
        {
            return;
        }

        boolean fairyRingEntry = isFairyRingEntry(entry);
        if (fairyRingEntry)
        {
            fairyMenuSeen = true;
        }

        // Capture identity on the MenuEntry object itself as soon as RuneLite creates it.
        // This survives another plugin replacing the visible option text later in the same
        // menu build. Submenu entries commonly arrive after their Fairy Ring parent, so once
        // this menu is known to be relevant we can safely learn any valid bare fairy code.
        if (fairyRingEntry || fairyMenuSeen)
        {
            String code = extractCode(entry.getOption());
            if (code != null)
            {
                rememberCode(entry, code);
            }
        }
    }

    /**
     * Called in the early menu phase. PostMenuSort uses only the MenuEntryAdded flag so
     * unrelated menus stay O(1); MenuOpened may enable the root fallback for timing safety.
     */
    public boolean prepareCaptureIfRelevant(boolean allowRootFallback)
    {
        if (!fairyMenuSeen)
        {
            if (!allowRootFallback || !rootContainsFairyRing())
            {
                captureActive = false;
                return false;
            }

            // MenuOpened commonly follows the already-processed PostMenuSort for the same
            // MenuEntry objects. Preserve their code identities so a code-hidden label such
            // as "Grand Exchange" does not become unrecognizable at open time.
            if (currentMenuContainsCachedIdentity())
            {
                captureActive = true;
                captureCodes();
                return true;
            }
        }

        captureActive = true;
        beginCapture();
        return true;
    }

    /** Called in the late menu phase after Menu Entry Swapper and other menu builders. */
    public void processPendingMenu()
    {
        if (!captureActive && !fairyMenuSeen)
        {
            return;
        }

        try
        {
            if (!captureActive)
            {
                beginCapture();
            }
            processMenus();
        }
        finally
        {
            fairyMenuSeen = false;
            captureActive = false;
        }
    }

    private boolean rootContainsFairyRing()
    {
        for (MenuEntry entry : client.getMenu().getMenuEntries())
        {
            if (isFairyRingEntry(entry))
            {
                return true;
            }
        }
        return false;
    }

    private boolean currentMenuContainsCachedIdentity()
    {
        for (MenuEntry entry : client.getMenu().getMenuEntries())
        {
            if (entryTreeContainsCachedIdentity(entry))
            {
                return true;
            }
        }
        return false;
    }

    private boolean entryTreeContainsCachedIdentity(MenuEntry entry)
    {
        if (menuEntryCodes.containsKey(entry))
        {
            return true;
        }
        Menu submenu = entry.getSubMenu();
        if (submenu == null)
        {
            return false;
        }
        for (MenuEntry child : submenu.getMenuEntries())
        {
            if (entryTreeContainsCachedIdentity(child))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Starts a fresh menu identity snapshot and captures raw fairy-ring codes before the
     * Organizer or other presentation plugins change visible menu text.
     */
    private void beginCapture()
    {
        menuEntryCodes.clear();
        // Keep the recent code across multiple presentation passes for the same menu. A fresh
        // native Last-destination entry will overwrite it during captureCodes().
        captureCodes();
    }

    /** Safe to call repeatedly within the same menu build. */
    public void captureCodes()
    {
        Menu root = client.getMenu();
        for (MenuEntry entry : root.getMenuEntries())
        {
            String target = Text.removeTags(nullToEmpty(entry.getTarget())).toLowerCase(Locale.ROOT);
            if (target.contains("fairy ring"))
            {
                captureEntryTree(entry);
            }
        }
    }

    private void processMenus()
    {
        // Also capture here so entries created later in the menu-build pipeline are learned.
        captureCodes();

        Menu root = client.getMenu();

        // Capture the remembered destination before any presentation filtering removes its
        // Last-destination row. Keep the value for later passes over the same open menu, where
        // the Last row may already have been filtered out by an earlier Organizer pass.
        String currentRecentCode = findLastDestinationCode(root);
        if (currentRecentCode != null)
        {
            recentDestinationCode = currentRecentCode;
        }
        else if (!config.hideRecentDestination())
        {
            // With Hide recent disabled, a missing Last entry is real rather than the result
            // of our own filtering, so do not carry a stale destination into Favourites.
            recentDestinationCode = null;
        }
        currentRecentCode = recentDestinationCode;

        // Preserve the complete current Favorites membership before Hide recent removes any
        // presentation-only row. The per-ring selector uses this snapshot so a temporarily
        // hidden recent favorite is still available as a choice.
        snapshotFavoriteCodes(root);

        // Per-ring quick destinations reuse the existing native Fairy Ring root action slot.
        // If Configure currently occupies that slot, applyPerRingQuickDestination preserves a
        // root-owned Configure copy before reusing the original slot for the ring-local Favorite.
        // MES's persisted global object swap is never changed here.
        if (config.perRingFavorites())
        {
            applyPerRingQuickDestination(root);
        }

        // Menu Entry Swapper creates separate RUNELITE-only "Swap left-click" and
        // "Swap shift-click" submenus. Give their destination choices the same Organizer
        // presentation as the action-bearing fairy-ring entries. This dedicated pass changes
        // only the visible option text; MES keeps its original onClick callback and swap index.
        if (config.labelMenus())
        {
            labelMenuEntrySwapperChoices(root);
        }

        // Optional presentation filter: remove only Jagex's existing Last-destination entry
        // from the current Fairy Ring menu tree. This is a static user-configured Fairy Ring
        // menu preference; it does not depend on NPC/player/combat state, clear the remembered
        // destination, or create/invoke/replace a teleport action.
        if (config.hideRecentDestination())
        {
            hideLastDestinationEntries(root);
        }

        // Hide only the dedicated top-level Zanaris shortcut as a static user-configured Fairy
        // Ring menu preference. A BKS entry inside the user's Favourites submenu is untouched.
        if (config.hideZanaris())
        {
            hideTopLevelZanarisEntries(root);
        }

        for (MenuEntry entry : root.getMenuEntries())
        {
            String target = Text.removeTags(nullToEmpty(entry.getTarget())).toLowerCase(Locale.ROOT);
            if (!target.contains("fairy ring"))
            {
                continue;
            }

            // Walk the complete existing menu tree. Menu Entry Swapper and Fairy Ring
            // Favourites can nest the native Favourites destinations more than one level
            // below the Fairy Ring root, so a one-level pass can miss the actual DKR/AIQ
            // entries after another plugin has already relabelled them.
            processEntryTree(entry, false, currentRecentCode);
        }

    }

    /**
     * Applies the saved quick destination for the physical ring currently under the mouse.
     *
     * MenuEntry objects are owned by the Menu that created them, so a Favourites submenu entry
     * cannot be inserted directly into the root menu. Reuse the existing root-native action slot
     * instead, copying the selected Favorite's action metadata into that root-owned entry.
     *
     * When Configure is the current root action, preserve a root-owned copy immediately below the
     * reused slot first. This keeps Configure available on right-click without synthesizing a new
     * teleport action or re-parenting a submenu-owned MenuEntry.
     *
     * If the saved code is no longer favorited, the menu is left unchanged.
     */
    private void applyPerRingQuickDestination(Menu root)
    {
        String ringKey = findCurrentRingKey(root);
        String desiredCode = quickDestinationService.get(ringKey);
        if (desiredCode == null)
        {
            return;
        }

        Menu favoritesMenu = findFavoritesMenu(root);
        if (favoritesMenu == null)
        {
            return;
        }

        MenuEntry desiredEntry = findCodeEntry(favoritesMenu, desiredCode);
        if (desiredEntry == null)
        {
            return;
        }

        MenuEntry defaultAction = findDefaultFairyRingActionEntry(root);
        if (defaultAction == null)
        {
            return;
        }

        // If the desired Favorite is already a direct root action (for example because it is
        // also RuneLite's global MES default), there is nothing to apply.
        for (MenuEntry entry : root.getMenuEntries())
        {
            if (entry.getSubMenu() != null || !isFairyRingEntry(entry))
            {
                continue;
            }

            String option = Text.removeTags(nullToEmpty(entry.getOption())).trim();
            if (option.regionMatches(true, 0, "Last", 0, 4))
            {
                continue;
            }

            if (desiredCode.equals(resolveCode(entry)))
            {
                return;
            }
        }

        String currentLabel = Text.removeTags(nullToEmpty(defaultAction.getOption())).trim();

        // A submenu-owned MenuEntry cannot be appended directly to the root menu. RuneLite
        // correctly rejects that because desiredEntry belongs to the Favourites submenu. Instead,
        // preserve Configure with a new ROOT-owned non-teleport entry, inserted immediately below
        // the existing action slot, then safely reuse the original root-owned slot for the Favorite.
        if (currentLabel.equalsIgnoreCase("Configure"))
        {
            MenuEntry[] rootEntries = root.getMenuEntries();
            int defaultIndex = identityIndexOf(rootEntries, defaultAction);
            if (defaultIndex >= 0)
            {
                MenuEntry preservedConfigure = root.createMenuEntry(defaultIndex);
                copyAction(defaultAction, preservedConfigure);
            }
        }

        copyAction(desiredEntry, defaultAction);
        rememberCode(defaultAction, desiredCode);

    }

    private static int identityIndexOf(MenuEntry[] entries, MenuEntry target)
    {
        for (int i = 0; i < entries.length; i++)
        {
            if (entries[i] == target)
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * Copies an already-existing MenuEntry action into another entry owned by the current menu.
     * The callback is copied by reference and is not executed here; Organizer does not synthesize
     * a new server action or call the copied Favorite action programmatically.
     */
    private static void copyAction(MenuEntry source, MenuEntry target)
    {
        target
            .setOption(source.getOption())
            .setTarget(source.getTarget())
            .setIdentifier(source.getIdentifier())
            .setType(source.getType())
            .setParam0(source.getParam0())
            .setParam1(source.getParam1())
            .setWorldViewId(source.getWorldViewId())
            .setForceLeftClick(source.isForceLeftClick())
            .setDeprioritized(source.isDeprioritized())
            .onClick(source.onClick());
    }

    private String findCurrentRingKey(Menu root)
    {
        MenuEntry entry = findCurrentPhysicalRingEntry(root);
        return quickDestinationService.keyForMenuEntry(entry);
    }

    /**
     * Return a native entry for the physical Fairy Ring currently under the mouse.
     * Prefer Examine because RuneLite uses it as the stable object anchor for custom
     * object swaps; fall back to native action entries when Examine is unavailable.
     */
    MenuEntry findCurrentPhysicalRingEntry(Menu root)
    {
        if (root == null)
        {
            return null;
        }

        // EXAMINE_OBJECT is the most reliable physical-object anchor. RuneLite's own
        // object customization code uses the Examine entry to resolve the object under
        // the mouse, and its scene coordinates are not affected by a Favorite sub-op
        // being promoted to left-click.
        for (MenuEntry entry : root.getMenuEntries())
        {
            if (isFairyRingEntry(entry) && entry.getType() == MenuAction.EXAMINE_OBJECT)
            {
                return entry;
            }
        }

        MenuEntry fallback = null;
        for (MenuEntry entry : root.getMenuEntries())
        {
            if (!isFairyRingEntry(entry) || entry.getType() == null)
            {
                continue;
            }

            switch (entry.getType())
            {
                case GAME_OBJECT_FIRST_OPTION:
                case GAME_OBJECT_SECOND_OPTION:
                case GAME_OBJECT_THIRD_OPTION:
                case GAME_OBJECT_FOURTH_OPTION:
                case GAME_OBJECT_FIFTH_OPTION:
                    if (fallback == null)
                    {
                        fallback = entry;
                    }
                    String option = Text.removeTags(nullToEmpty(entry.getOption())).trim();
                    if (option.equalsIgnoreCase("Configure"))
                    {
                        return entry;
                    }
                    break;
                default:
                    break;
            }
        }
        return fallback;
    }

    String resolveMenuCode(MenuEntry entry)
    {
        return resolveCode(entry);
    }

    List<String> getFavoriteCodesSnapshot()
    {
        return new ArrayList<>(favoriteCodesSnapshot);
    }

    private void snapshotFavoriteCodes(Menu root)
    {
        Menu favoritesMenu = findFavoritesMenu(root);
        if (favoritesMenu == null)
        {
            favoriteCodesSnapshot = new ArrayList<>();
            return;
        }

        Set<String> codes = new LinkedHashSet<>();
        collectCodes(favoritesMenu, codes);
        favoriteCodesSnapshot = orderService.sortCodes(
            new ArrayList<>(codes), FairyRingSection.FAVORITES, config.favoriteSort());
    }

    private Menu findFavoritesMenu(Menu menu)
    {
        if (menu == null)
        {
            return null;
        }

        // There can be more than one entry named Favourites in the Fairy Ring menu tree.
        // In particular, Menu Entry Swapper can create a helper/configuration Favourites
        // entry in addition to Jagex's real action-bearing Favourites submenu. Returning
        // the first match can therefore select an empty/helper submenu and make the
        // per-ring feature believe there are no Favorites even while the real submenu is
        // visible and populated. Choose the Favourites branch containing the most
        // recognized fairy-ring destination codes instead.
        List<Menu> candidates = new ArrayList<>();
        collectFavoritesMenus(menu, candidates);

        Menu best = null;
        int bestCodeCount = 0;
        for (Menu candidate : candidates)
        {
            Set<String> codes = new LinkedHashSet<>();
            collectCodes(candidate, codes);
            if (codes.size() > bestCodeCount)
            {
                best = candidate;
                bestCodeCount = codes.size();
            }
        }

        return best;
    }

    private void collectFavoritesMenus(Menu menu, List<Menu> result)
    {
        if (menu == null)
        {
            return;
        }

        for (MenuEntry entry : menu.getMenuEntries())
        {
            Menu submenu = entry.getSubMenu();
            if (submenu == null)
            {
                continue;
            }

            if (isFavoritesParent(entry))
            {
                result.add(submenu);
            }

            collectFavoritesMenus(submenu, result);
        }
    }

    private MenuEntry findCodeEntry(Menu menu, String code)
    {
        if (menu == null)
        {
            return null;
        }

        for (MenuEntry entry : menu.getMenuEntries())
        {
            if (code.equals(resolveCode(entry)))
            {
                return entry;
            }

            Menu submenu = entry.getSubMenu();
            if (submenu != null)
            {
                MenuEntry nested = findCodeEntry(submenu, code);
                if (nested != null)
                {
                    return nested;
                }
            }
        }
        return null;
    }

    private void collectCodes(Menu menu, Set<String> result)
    {
        if (menu == null)
        {
            return;
        }

        for (MenuEntry entry : menu.getMenuEntries())
        {
            String code = resolveCode(entry);
            if (code != null)
            {
                result.add(code);
            }

            Menu submenu = entry.getSubMenu();
            if (submenu != null)
            {
                collectCodes(submenu, result);
            }
        }
    }

    /**
     * Find the action-bearing Fairy Ring entry RuneLite currently treats as the default
     * left-click. RuneLite menu arrays are ordered bottom-to-top for display/default
     * priority, so scan from the end and take the first native object action for this ring.
     * RUNELITE helper entries, submenus, Walk here, and Examine are intentionally skipped.
     */
    private MenuEntry findDefaultFairyRingActionEntry(Menu root)
    {
        MenuEntry[] entries = root.getMenuEntries();
        for (int i = entries.length - 1; i >= 0; i--)
        {
            MenuEntry entry = entries[i];
            if (!isFairyRingEntry(entry) || entry.getSubMenu() != null || entry.getType() == null)
            {
                continue;
            }

            switch (entry.getType())
            {
                case GAME_OBJECT_FIRST_OPTION:
                case GAME_OBJECT_SECOND_OPTION:
                case GAME_OBJECT_THIRD_OPTION:
                case GAME_OBJECT_FOURTH_OPTION:
                case GAME_OBJECT_FIFTH_OPTION:
                    return entry;
                default:
                    break;
            }
        }
        return null;
    }

    /**
     * Applies Organizer presentation recursively to the existing Fairy Ring menu tree.
     * Nothing is created or invoked here; the same MenuEntry objects are only relabelled,
     * optionally reordered inside a Favourites submenu, and cosmetically colored.
     */
    private void processEntryTree(MenuEntry entry, boolean insideFavorites, String currentRecentCode)
    {
        if (entry == null)
        {
            return;
        }

        if (config.labelMenus())
        {
            labelExistingEntry(entry);
        }

        // A destination below a Favourites parent is a favorite even when MES inserts an
        // intermediate submenu layer. Carry that context down the complete descendant tree.
        if (insideFavorites)
        {
            colorFavoriteEntry(entry);
        }

        Menu submenu = entry.getSubMenu();
        if (submenu == null)
        {
            return;
        }

        boolean favoritesParent = isFavoritesParent(entry);
        boolean favoritesBranch = insideFavorites || favoritesParent;

        // Hide recent applies to both representations of the same destination: the top-level
        // Last shortcut and, when present, its duplicate inside the user's Favourites submenu.
        // This does not unfavorite it, alter saved manual order, or touch Jagex's remembered
        // destination. Filtering is recursive so MES-created wrapper menus are handled without
        // flattening or recreating any action-bearing entry.
        if (favoritesParent && config.hideRecentDestination() && currentRecentCode != null)
        {
            hideDestinationCodeEntries(submenu, currentRecentCode);
        }

        MenuEntry[] children = submenu.getMenuEntries();

        // Reorder only the existing entries belonging to the actual Favourites submenu.
        // Nested wrapper menus are traversed but never flattened or recreated.
        if (config.reorderFavoriteSubmenu() && favoritesParent)
        {
            children = reorderExistingFavoriteEntries(children);
            submenu.setMenuEntries(children);
        }

        for (MenuEntry child : children)
        {
            processEntryTree(child, favoritesBranch, currentRecentCode);
        }
    }

    /**
     * Relabels only the choices inside RuneLite Menu Entry Swapper's object-swap helper
     * submenus for a Fairy Ring. The helper entries are RUNELITE configuration callbacks,
     * not teleport actions; changing their displayed option leaves the callback untouched.
     */
    public void refreshMenuEntrySwapperLabels()
    {
        if (!config.labelMenus() || !client.isMenuOpen() || !rootContainsFairyRing())
        {
            return;
        }

        // A tick-end retry covers clients/plugins that finish attaching their helper
        // submenus after the MenuOpened subscriber chain has begun.
        captureCodes();
        labelMenuEntrySwapperChoices(client.getMenu());
    }

    private void labelMenuEntrySwapperChoices(Menu root)
    {
        for (MenuEntry entry : root.getMenuEntries())
        {
            if (!isFairyRingSwapMenu(entry))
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
                labelMenuEntrySwapperChoiceTree(child);
            }
        }
    }

    private void labelMenuEntrySwapperChoiceTree(MenuEntry entry)
    {
        if (entry == null)
        {
            return;
        }

        String code = resolveCode(entry);
        if (code != null)
        {
            labelExistingEntry(entry);
        }

        Menu submenu = entry.getSubMenu();
        if (submenu != null)
        {
            for (MenuEntry child : submenu.getMenuEntries())
            {
                labelMenuEntrySwapperChoiceTree(child);
            }
        }
    }

    private static boolean isFairyRingSwapMenu(MenuEntry entry)
    {
        if (!isFairyRingEntry(entry))
        {
            return false;
        }

        String option = Text.removeTags(nullToEmpty(entry.getOption())).trim();
        return option.equalsIgnoreCase("Swap left-click")
            || option.equalsIgnoreCase("Swap shift-click");
    }

    public void clearIdentityCache()
    {
        menuEntryCodes.clear();
        recentDestinationCode = null;
        fairyMenuSeen = false;
        captureActive = false;
        favoriteCodesSnapshot = new ArrayList<>();
    }

    private void captureEntryTree(MenuEntry entry)
    {
        String code = resolveCode(entry);
        if (code != null && isLastDestinationOption(entry))
        {
            recentDestinationCode = code;
        }

        Menu submenu = entry.getSubMenu();
        if (submenu == null)
        {
            return;
        }
        for (MenuEntry child : submenu.getMenuEntries())
        {
            captureEntryTree(child);
        }
    }

    /**
     * Finds the code carried by Jagex's current Last-destination entry before any optional
     * Organizer filtering removes it from the visible menu.
     */
    private String findLastDestinationCode(Menu menu)
    {
        for (MenuEntry entry : menu.getMenuEntries())
        {
            if (isLastDestinationOption(entry))
            {
                String code = resolveCode(entry);
                if (code != null)
                {
                    return code;
                }
            }

            Menu submenu = entry.getSubMenu();
            if (submenu != null)
            {
                String nested = findLastDestinationCode(submenu);
                if (nested != null)
                {
                    return nested;
                }
            }
        }
        return null;
    }

    private boolean isLastDestinationOption(MenuEntry entry)
    {
        if (!isFairyRingEntry(entry))
        {
            return false;
        }

        String option = Text.removeTags(nullToEmpty(entry.getOption())).trim();
        return LAST_DESTINATION.matcher(option).matches()
            || option.regionMatches(true, 0, "Last:", 0, 5);
    }

    /** Remove only root-level BKS/Zanaris presentation; nested favorite BKS entries are untouched. */
    private void hideTopLevelZanarisEntries(Menu root)
    {
        MenuEntry[] entries = root.getMenuEntries();
        if (entries.length == 0)
        {
            return;
        }

        List<MenuEntry> kept = new ArrayList<>(entries.length);
        boolean changed = false;
        for (MenuEntry entry : entries)
        {
            if (isFairyRingEntry(entry)
                && !isLastDestinationOption(entry)
                && "BKS".equals(resolveCode(entry)))
            {
                changed = true;
                continue;
            }
            kept.add(entry);
        }

        if (changed)
        {
            root.setMenuEntries(kept.toArray(new MenuEntry[0]));
        }
    }

    /**
     * Removes a matching destination from an existing submenu tree without changing the
     * action-bearing MenuEntry objects that remain. Used only for presentation filtering.
     */
    private void hideDestinationCodeEntries(Menu menu, String codeToHide)
    {
        String normalized = FairyRingOrderService.normalizeCode(codeToHide);
        if (!FairyRingDestination.isValidCode(normalized))
        {
            return;
        }

        MenuEntry[] entries = menu.getMenuEntries();
        if (entries.length == 0)
        {
            return;
        }

        List<MenuEntry> kept = new ArrayList<>(entries.length);
        boolean changed = false;
        for (MenuEntry entry : entries)
        {
            Menu submenu = entry.getSubMenu();
            if (submenu != null)
            {
                hideDestinationCodeEntries(submenu, normalized);
            }

            if (normalized.equals(resolveCode(entry)))
            {
                changed = true;
                continue;
            }

            kept.add(entry);
        }

        if (changed)
        {
            menu.setMenuEntries(kept.toArray(new MenuEntry[0]));
        }
    }

    private MenuEntry[] reorderExistingFavoriteEntries(MenuEntry[] entries)
    {
        List<MenuEntry> codeEntries = new ArrayList<>();
        Map<MenuEntry, String> codes = new HashMap<>();

        for (MenuEntry entry : entries)
        {
            String code = resolveCode(entry);
            if (code != null)
            {
                codeEntries.add(entry);
                codes.put(entry, code);
            }
        }

        if (codeEntries.size() < 2)
        {
            return entries;
        }

        List<String> currentInternalCodes = codeEntries.stream().map(codes::get).collect(Collectors.toList());
        List<String> desiredVisibleCodes = orderService.sortCodes(
            currentInternalCodes,
            FairyRingSection.FAVORITES,
            config.favoriteSort());

        // RuneLite stores menu entries in the inverse of their top-to-bottom visual order:
        // the last entry in the MenuEntry[] is drawn at the top of the submenu. Therefore
        // the existing entry array must be arranged bottom-to-top so the rendered submenu
        // mirrors the Favorites order shown in Configure.
        List<String> desiredInternalCodes = new ArrayList<>(desiredVisibleCodes);
        Collections.reverse(desiredInternalCodes);

        Map<String, Integer> rank = new HashMap<>();
        for (int index = 0; index < desiredInternalCodes.size(); index++)
        {
            rank.put(desiredInternalCodes.get(index), index);
        }

        codeEntries.sort(Comparator.comparingInt(entry -> rank.getOrDefault(codes.get(entry), Integer.MAX_VALUE)));

        // Preserve every non-code entry and its slot. Only replace slots occupied by
        // recognized fairy-ring codes with the same existing entries in a different order.
        MenuEntry[] result = entries.clone();
        int replacement = 0;
        for (int index = 0; index < result.length; index++)
        {
            if (resolveCode(result[index]) != null)
            {
                result[index] = codeEntries.get(replacement++);
            }
        }
        return result;
    }

    /**
     * Removes native Last-destination entries from the currently relevant fairy-ring menu
     * tree. The underlying Jagex destination state is untouched; only the current local
     * menu presentation is filtered.
     */
    private void hideLastDestinationEntries(Menu menu)
    {
        MenuEntry[] entries = menu.getMenuEntries();
        if (entries.length == 0)
        {
            return;
        }

        List<MenuEntry> kept = new ArrayList<>(entries.length);
        boolean changed = false;

        for (MenuEntry entry : entries)
        {
            Menu submenu = entry.getSubMenu();
            if (submenu != null)
            {
                hideLastDestinationEntries(submenu);
            }

            if (isLastDestinationEntry(entry))
            {
                changed = true;
                continue;
            }

            kept.add(entry);
        }

        if (changed)
        {
            menu.setMenuEntries(kept.toArray(new MenuEntry[0]));
        }
    }

    private boolean isLastDestinationEntry(MenuEntry entry)
    {
        if (!isFairyRingEntry(entry))
        {
            return false;
        }

        String option = Text.removeTags(nullToEmpty(entry.getOption())).trim();
        if (LAST_DESTINATION.matcher(option).matches())
        {
            return true;
        }

        // A second presentation pass can see the Organizer's own reformatted Last: label.
        // Require a cached/parseable fairy-ring code so unrelated entries beginning with
        // "Last:" are never removed.
        return option.regionMatches(true, 0, "Last:", 0, 5) && resolveCode(entry) != null;
    }

    private void labelExistingEntry(MenuEntry entry)
    {
        String option = Text.removeTags(nullToEmpty(entry.getOption())).trim();

        Matcher originalLast = LAST_DESTINATION.matcher(option);
        if (originalLast.matches())
        {
            String code = originalLast.group(1);
            rememberCode(entry, code);
            setLastDestinationLabel(entry, code);
            return;
        }

        // If this Organizer pass has already changed Last-destination to "Last: GE",
        // the identity cache still tells us which code this existing MenuEntry represents.
        if (option.regionMatches(true, 0, "Last:", 0, 5))
        {
            String code = resolveCode(entry);
            if (code != null)
            {
                setLastDestinationLabel(entry, code);
            }
            return;
        }

        String code = resolveCode(entry);
        if (code == null)
        {
            return;
        }

        String label = labelService.getEffectiveName(code);
        String newOption = config.showCodeInMenuLabel() ? label + " (" + code + ')' : label;
        entry.setOption(newOption);
    }

    private void colorFavoriteEntry(MenuEntry entry)
    {
        String code = resolveCode(entry);
        if (code == null)
        {
            return;
        }

        Color color = colorService.getFavoriteMenuColor(code);
        if (color == null)
        {
            return;
        }

        String plainOption = Text.removeTags(nullToEmpty(entry.getOption()));
        entry.setOption(ColorUtil.prependColorTag(plainOption, color));
    }

    private void setLastDestinationLabel(MenuEntry entry, String code)
    {
        String label = labelService.getEffectiveName(code);
        entry.setOption(config.showCodeInMenuLabel()
            ? "Last: " + label + " (" + code + ')'
            : "Last: " + label);
    }

    private static boolean isFairyRingEntry(MenuEntry entry)
    {
        return entry != null && isFairyRingTarget(entry.getTarget());
    }

    private static boolean isFairyRingTarget(String target)
    {
        if (target == null)
        {
            return false;
        }

        // MenuEntryAdded is a hot path. Tags do not split the visible words, so avoid
        // allocating a tag-stripped/lower-cased copy just to identify the target.
        final String needle = "fairy ring";
        for (int index = 0; index <= target.length() - needle.length(); index++)
        {
            if (target.regionMatches(true, index, needle, 0, needle.length()))
            {
                return true;
            }
        }
        return false;
    }

    private static boolean isFavoritesParent(MenuEntry entry)
    {
        String option = Text.removeTags(nullToEmpty(entry.getOption())).trim();
        return option.equalsIgnoreCase("Favourites") || option.equalsIgnoreCase("Favorites");
    }

    private String resolveCode(MenuEntry entry)
    {
        String cached = menuEntryCodes.get(entry);
        if (cached != null)
        {
            return cached;
        }

        String parsed = extractCode(entry.getOption());
        if (parsed == null)
        {
            // Compatibility with Fairy Ring Favourites and similar presentation plugins:
            // if they have already converted a bare code to a destination name (and possibly
            // hidden the code), map that known alias back to the original MenuEntry identity.
            parsed = labelService.resolveCodeFromDisplayLabel(entry.getOption());
        }
        if (parsed != null)
        {
            rememberCode(entry, parsed);
        }
        return parsed;
    }

    private void rememberCode(MenuEntry entry, String code)
    {
        String normalized = FairyRingOrderService.normalizeCode(code);
        if (entry != null && FairyRingDestination.isValidCode(normalized))
        {
            menuEntryCodes.put(entry, normalized);
        }
    }

    /** Supports both Jagex bare codes and the Organizer's own Name (CODE) display format. */
    private static String extractCode(String option)
    {
        String plain = Text.removeTags(nullToEmpty(option)).trim().toUpperCase(Locale.ROOT);
        Matcher bare = BARE_CODE.matcher(plain);
        if (bare.matches())
        {
            return bare.group(1);
        }

        Matcher parens = CODE_IN_PARENS.matcher(plain);
        if (parens.matches())
        {
            return parens.group(1);
        }
        return null;
    }

    private static String nullToEmpty(String value)
    {
        return value == null ? "" : value;
    }
}
