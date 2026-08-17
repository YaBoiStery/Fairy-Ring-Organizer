package com.fairyringorganizer;

import org.junit.Assert;
import org.junit.Test;

public class FairyRingDestinationTest
{
    @Test
    public void acceptsValidDialCodesWithoutRequiringCatalogueEntry()
    {
        Assert.assertTrue(FairyRingDestination.isValidCode("AIP"));
        Assert.assertTrue(FairyRingDestination.isValidCode(" a i p "));
        Assert.assertFalse(FairyRingDestination.isValidCode("EIP"));
        Assert.assertFalse(FairyRingDestination.isValidCode("AIT"));
    }

    @Test
    public void resolvesKnownCodesAndLegacyDisplayAliases()
    {
        Assert.assertEquals(FairyRingDestination.DKR, FairyRingDestination.forCode("dkr"));
        Assert.assertEquals("Edgeville", FairyRingDestination.DKR.getDestination());
        Assert.assertEquals(FairyRingDestination.DKR, FairyRingDestination.forDisplayAlias("Edgeville / GE"));
        Assert.assertEquals(FairyRingDestination.DKR, FairyRingDestination.forDisplayAlias("Edgeville, Grand Exchange"));
        Assert.assertEquals(FairyRingDestination.AIQ, FairyRingDestination.forDisplayAlias("Mudskipper Point"));
    }
}
