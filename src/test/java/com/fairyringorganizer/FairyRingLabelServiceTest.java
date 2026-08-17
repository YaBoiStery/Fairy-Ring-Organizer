package com.fairyringorganizer;

import org.junit.Assert;
import org.junit.Test;

public class FairyRingLabelServiceTest
{
    @Test
    public void sanitizesMarkupWhitespaceAndControlCharacters()
    {
        Assert.assertEquals(
            "Grand Exchange GE",
            FairyRingLabelService.sanitizeCustomLabel(" <col=ff0000>Grand Exchange</col>\n\tGE "));
    }

    @Test
    public void limitsCustomLabelsToFortyCodePoints()
    {
        String input = "1234567890123456789012345678901234567890EXTRA";
        Assert.assertEquals(
            "1234567890123456789012345678901234567890",
            FairyRingLabelService.sanitizeCustomLabel(input));
    }
}
