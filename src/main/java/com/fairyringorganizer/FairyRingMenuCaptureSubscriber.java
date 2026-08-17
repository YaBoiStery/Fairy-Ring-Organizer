package com.fairyringorganizer;

import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.PostMenuSort;
import net.runelite.client.eventbus.Subscribe;

/**
 * Early menu-phase subscriber used only to capture raw fairy-ring menu identity before
 * Menu Entry Swapper and the Organizer's late presentation pass modify visible entries.
 *
 * RuneLite's EventBus requires subscribed methods to be named on<EventClass>. Keeping
 * these early handlers on a separate subscriber lets the main plugin retain its own
 * correctly named late handlers for the same event types at a lower priority.
 */
public class FairyRingMenuCaptureSubscriber
{
    private final Client client;
    private final FairyRingMenuController menuController;

    @Inject
    public FairyRingMenuCaptureSubscriber(Client client, FairyRingMenuController menuController)
    {
        this.client = client;
        this.menuController = menuController;
    }

    @Subscribe(priority = 1)
    public void onPostMenuSort(PostMenuSort event)
    {
        if (!client.isMenuOpen())
        {
            menuController.prepareCaptureIfRelevant(false);
        }
    }

    @Subscribe(priority = 1)
    public void onMenuOpened(MenuOpened event)
    {
        menuController.prepareCaptureIfRelevant(true);
    }
}
