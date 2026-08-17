package com.fairyringorganizer;

import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.MenuEntry;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.config.ConfigManager;

/**
 * Persists a preferred favorite destination for an individual physical fairy ring.
 *
 * The source ring is keyed by its world tile. The saved value is only a fairy-ring code in
 * RuneLite ConfigManager; no game action, callback, or Menu Entry Swapper setting is persisted
 * or modified here.
 */
public class FairyRingQuickDestinationService
{
    private final Client client;
    private final ConfigManager configManager;

    @Inject
    public FairyRingQuickDestinationService(Client client, ConfigManager configManager)
    {
        this.client = client;
        this.configManager = configManager;
    }

    /**
     * Resolve a physical Fairy Ring from the actual object menu entry. Using the
     * MenuEntry world-view id avoids treating every copy of the shared Fairy Ring
     * object id as one global location (which is exactly how Menu Entry Swapper
     * stores its normal object swap).
     */
    public String keyForMenuEntry(MenuEntry entry)
    {
        if (entry == null)
        {
            return null;
        }

        WorldView worldView = client.getWorldView(entry.getWorldViewId());
        if (worldView == null)
        {
            return keyForScene(entry.getParam0(), entry.getParam1());
        }

        WorldPoint worldPoint = WorldPoint.fromScene(
            worldView, entry.getParam0(), entry.getParam1(), worldView.getPlane());
        return keyForWorldPoint(worldPoint);
    }

    public String keyForScene(int sceneX, int sceneY)
    {
        WorldPoint worldPoint = WorldPoint.fromScene(client, sceneX, sceneY, client.getPlane());
        return keyForWorldPoint(worldPoint);
    }

    private static String keyForWorldPoint(WorldPoint worldPoint)
    {
        if (worldPoint == null)
        {
            return null;
        }

        return "p" + worldPoint.getPlane() + "_x" + worldPoint.getX() + "_y" + worldPoint.getY();
    }

    public String get(String ringKey)
    {
        if (ringKey == null || ringKey.isEmpty())
        {
            return null;
        }

        String raw = configManager.getConfiguration(FairyRingOrganizerConfig.QUICK_GROUP, ringKey);
        String normalized = FairyRingOrderService.normalizeCode(raw);
        return FairyRingDestination.isValidCode(normalized) ? normalized : null;
    }

    public void set(String ringKey, String code)
    {
        if (ringKey == null || ringKey.isEmpty())
        {
            return;
        }

        String normalized = FairyRingOrderService.normalizeCode(code);
        if (!FairyRingDestination.isValidCode(normalized))
        {
            return;
        }

        configManager.setConfiguration(FairyRingOrganizerConfig.QUICK_GROUP, ringKey, normalized);
    }

    public void clear(String ringKey)
    {
        if (ringKey != null && !ringKey.isEmpty())
        {
            configManager.unsetConfiguration(FairyRingOrganizerConfig.QUICK_GROUP, ringKey);
        }
    }

    public void clearAll()
    {
        List<String> keys = configManager.getConfigurationKeys(FairyRingOrganizerConfig.QUICK_GROUP + ".");
        for (String key : keys)
        {
            int lastDot = key.lastIndexOf('.');
            if (lastDot <= 0 || lastDot >= key.length() - 1)
            {
                continue;
            }

            configManager.unsetConfiguration(key.substring(0, lastDot), key.substring(lastDot + 1));
        }
    }
}
