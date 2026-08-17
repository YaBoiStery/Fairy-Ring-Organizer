package com.fairyringorganizer;

import com.google.inject.Provides;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.ScriptCallbackEvent;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;

/**
 * Event wiring for client-side Fairy Ring list and menu presentation.
 *
 * The plugin does not synthesize or invoke server actions and does not inject mouse/keyboard
 * input. Game-facing edits are limited to the existing Fairy Ring Travel Log widgets/menu
 * entries plus the same native Search widget operation used by RuneLite's core Fairy Rings plugin.
 */
@PluginDescriptor(
    name = "Fairy Ring Organizer",
    description = "Sort, reorder, rename, and color fairy ring destinations",
    tags = {"fairy", "ring", "favorites", "favourites", "sort", "organize", "rename", "color", "colour"}
)
public class FairyRingOrganizerPlugin extends Plugin
{
    private volatile boolean active;

    @Inject
    private Client client;

    @Inject
    private ClientThread clientThread;

    @Inject
    private ConfigManager configManager;

    @Inject
    private EventBus eventBus;

    @Inject
    private FairyRingMenuCaptureSubscriber menuCaptureSubscriber;

    @Inject
    private FairyRingInterfaceController interfaceController;

    @Inject
    private FairyRingDragController dragController;

    @Inject
    private OverlayManager overlayManager;

    @Inject
    private FairyRingDragOverlay dragOverlay;

    @Inject
    private FairyRingMenuController menuController;

    @Inject
    private FairyRingRenameController renameController;

    @Inject
    private FairyRingSearchController searchController;

    @Inject
    private FairyRingLabelService labelService;

    @Inject
    private FairyRingOrderService orderService;

    @Inject
    private FairyRingColorService colorService;

    @Inject
    private FairyRingFavoriteStateService favoriteStateService;

    @Inject
    private FairyRingQuickDestinationController quickDestinationController;

    @Inject
    private FairyRingQuickDestinationService quickDestinationService;

    @Provides
    FairyRingOrganizerConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(FairyRingOrganizerConfig.class);
    }

    @Override
    protected void startUp()
    {
        // Remove the obsolete Organizer-owned toggle that previously enabled labels from another
        // plugin. This migration touches only Fairy Ring Organizer configuration.
        configManager.unsetConfiguration(FairyRingOrganizerConfig.GROUP, "useFavouritesPluginLabels");

        // The early menu-capture handlers live on a separate subscriber because RuneLite's
        // EventBus requires subscribed methods to be named exactly on<EventClass>.
        eventBus.register(menuCaptureSubscriber);

        active = true;
        favoriteStateService.reset();
        colorService.invalidate();
        overlayManager.add(dragOverlay);
        dragController.start();
        clientThread.invokeLater(interfaceController::refreshNow);
    }

    @Override
    protected void shutDown()
    {
        active = false;
        eventBus.unregister(menuCaptureSubscriber);
        // Restore the already-open Configure interface immediately, but deliberately keep
        // every saved Organizer setting so re-enabling reapplies the user's preferences.
        clientThread.invoke(interfaceController::restoreNative);
        dragController.stop();
        overlayManager.remove(dragOverlay);
        favoriteStateService.reset();
        colorService.invalidate();
        menuController.clearIdentityCache();
    }

    @Override
    public void resetConfiguration()
    {
        // RuneLite's config panel calls this after its built-in Reset button restores all
        // declared config items to defaults. Clear our hidden per-code/order keys too.
        labelService.clearAllOwnLabels();
        orderService.clearOrders();
        quickDestinationService.clearAll();
        colorService.invalidate();
        favoriteStateService.reset();
        menuController.clearIdentityCache();
        if (active)
        {
            clientThread.invoke(() ->
            {
                interfaceController.restoreNative();
                interfaceController.resetRuntimeState();
                interfaceController.refreshNow();
            });
        }
    }

    @Subscribe
    public void onWidgetLoaded(WidgetLoaded event)
    {
        if (event.getGroupId() == InterfaceID.FAIRYRINGS_LOG)
        {
            interfaceController.onWidgetLoaded();
        }
    }

    @Subscribe
    public void onScriptCallbackEvent(ScriptCallbackEvent event)
    {
        // Extend the same client-side search callbacks used by RuneLite's built-in Fairy
        // Rings plugin so custom labels are searchable. This never invokes a teleport.
        if (searchController.extendFilter(event))
        {
            interfaceController.onFairyRingBuildCallback();
        }
    }

    @Subscribe
    public void onScriptPostFired(ScriptPostFired event)
    {
        interfaceController.onScriptPostFired();
    }

    @Subscribe
    public void onConfigChanged(ConfigChanged event)
    {
        String group = event.getGroup();
        if (FairyRingOrganizerConfig.GROUP.equals(group)
            || FairyRingOrganizerConfig.LABEL_GROUP.equals(group))
        {
            colorService.invalidate();
            if (FairyRingOrganizerConfig.LABEL_GROUP.equals(group))
            {
                labelService.invalidateAll();

                // Per-code labels are written by FairyRingRenameController. That controller
                // owns the live UI sequence because its ChatboxTextInput temporarily replaces
                // the Fairy Ring search field. A generic refresh here races that prompt and can
                // mistake the rename text in MESLAYERINPUT for an active Fairy Ring search.
                return;
            }

            // favoriteOrder/remainingOrder are hidden Organizer persistence keys. Manual drag
            // applies its new row geometry directly to the affected section, so reacting to the
            // synchronous ConfigChanged event with refreshSoon() would clear BOTH sections' forced
            // positions and cause the native icon flash we are avoiding.
            if (FairyRingOrganizerConfig.GROUP.equals(group)
                && FairyRingOrderService.isOrderKey(event.getKey()))
            {
                return;
            }

            // Sort selectors are also presentation-only changes. Repack only the section whose
            // mode changed using its already-settled live rows. This is the same no-clear strategy
            // used by Manual drops and prevents the green-heart/Remaining flicker that a full refresh
            // can expose between sort modes. Fall back to the guarded full refresh
            // only when there is no usable live section (closed/building/transitional interface).
            if (FairyRingOrganizerConfig.GROUP.equals(group)
                && ("favoriteSort".equals(event.getKey()) || "remainingSort".equals(event.getKey())))
            {
                FairyRingSection section = "favoriteSort".equals(event.getKey())
                    ? FairyRingSection.FAVORITES
                    : FairyRingSection.REMAINING;
                clientThread.invoke(() ->
                {
                    if (!interfaceController.applySortModeChange(section))
                    {
                        interfaceController.refreshSoon();
                    }
                });
                return;
            }

            interfaceController.refreshSoon();
        }
    }

    @Subscribe
    public void onMenuEntryAdded(MenuEntryAdded event)
    {
        menuController.observeMenuEntryAdded(event.getMenuEntry());
        renameController.addRenameEntries(
            event.getOption(),
            event.getTarget(),
            event.getActionParam0(),
            event.getActionParam1(),
            event.getIdentifier());
    }

    // Early PostMenuSort capture is handled by FairyRingMenuCaptureSubscriber.
    @Subscribe(priority = -2)
    public void onPostMenuSort(PostMenuSort event)
    {
        if (!client.isMenuOpen())
        {
            menuController.processPendingMenu();
        }
    }

    // Early MenuOpened capture is handled by FairyRingMenuCaptureSubscriber.

    // Run late so Menu Entry Swapper has had a chance to construct/modify its submenus.
    // Our identity cache survives our own text changes.
    @Subscribe(priority = -2)
    public void onMenuOpened(MenuOpened event)
    {
        menuController.processPendingMenu();
        quickDestinationController.configurePerRingLeftClickChoices();

        // MES builds object-swap helper submenus from MenuOpened. The normal late pass
        // handles them immediately; retry once on the client thread for builds where the
        // submenu attachment finishes at the end of the event cycle.
        clientThread.invokeLater(() ->
        {
            menuController.refreshMenuEntrySwapperLabels();
            quickDestinationController.configurePerRingLeftClickChoices();
        });
    }

    @Subscribe
    public void onBeforeRender(BeforeRender event)
    {
        interfaceController.onBeforeRender();
    }

    @Subscribe
    public void onClientTick(ClientTick event)
    {
        interfaceController.onClientTick();
    }

    @Subscribe
    public void onGameTick(GameTick event)
    {
        renameController.onGameTick();
        interfaceController.onGameTick();
        if (interfaceController.isOpen())
        {
            interfaceController.observeFavoriteMembership();
        }
    }
}
