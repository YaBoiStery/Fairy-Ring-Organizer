package com.fairyringorganizer;

import java.awt.Color;
import java.util.Map;
import org.junit.Assert;
import org.junit.Test;

public class FairyRingColorServiceTest
{
    @Test
    public void parsesNamedAndHexColors()
    {
        Map<String, Color> colors = FairyRingColorService.parse(
            "DJR, Red\n" +
            "DKR, #12AB34\n" +
            "BJS, 0xABCDEF\n");

        Assert.assertEquals(new Color(0xFF0000), colors.get("DJR"));
        Assert.assertEquals(new Color(0x12AB34), colors.get("DKR"));
        Assert.assertEquals(new Color(0xABCDEF), colors.get("BJS"));
    }

    @Test
    public void ignoresBadLinesAndLetsLastValidLineWin()
    {
        Map<String, Color> colors = FairyRingColorService.parse(
            "not a rule\n" +
            "ZZZ, Red\n" +
            "DJR, not-a-color\n" +
            "DJR, Blue\n" +
            "DJR, #010203\n");

        Assert.assertEquals(1, colors.size());
        Assert.assertEquals(new Color(0x010203), colors.get("DJR"));
    }
}
