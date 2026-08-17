package com.fairyringorganizer;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

/**
 * Local RuneLite development launcher used by the Gradle run task. It lives under src/test and
 * is not part of the Plugin Hub runtime source set.
 */
public class FairyRingOrganizerPluginTest
{
    public static void main(String[] args) throws Exception
    {
        ExternalPluginManager.loadBuiltin(FairyRingOrganizerPlugin.class);
        RuneLite.main(args);
    }
}
