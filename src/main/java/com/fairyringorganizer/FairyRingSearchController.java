package com.fairyringorganizer;

import java.util.Locale;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.events.ScriptCallbackEvent;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;

/**
 * Integrates custom labels with Jagex/RuneLite's existing fairy-ring search.
 * This only changes whether an existing row passes the client-side filter callback.
 */
public class FairyRingSearchController
{
    private static final String FILTER_FAVORITE = "fairyringFilterFavorite";
    private static final String FILTER_DB_ROW = "fairyringFilterDbrow";

    private final Client client;
    private final FairyRingLabelService labelService;

    @Inject
    public FairyRingSearchController(Client client, FairyRingLabelService labelService)
    {
        this.client = client;
        this.labelService = labelService;
    }

    public boolean isSearchActive()
    {
        // Match the native UI state, not our normalized matching text. A whitespace-only
        // search still causes Jagex to run its filter/build scripts, so treating it as
        // "inactive" makes Organizer fight those scripts and repeatedly reapply sorting.
        return !getRawFilter().isEmpty();
    }

    /**
     * The shared message-layer input can receive the first typed character slightly before
     * FAIRYRINGS_SEARCHSTRING is updated. RuneScape appends a literal '*' cursor marker to this
     * value, including when the field is otherwise empty. Strip only that final cursor marker so
     * '*' means no pending search while 'e*' correctly means the user has started typing.
     *
     * Whitespace is deliberately preserved: a value such as ' *' is still a native search
     * transition even though it does not meaningfully filter the list.
     */
    public boolean isSearchInputPending()
    {
        if (isSearchActive())
        {
            return false;
        }

        return !getMessageLayerSearchText().isEmpty();
    }

    /** Returns true when this was one of the two fairy-ring filter callbacks. */
    public boolean extendFilter(ScriptCallbackEvent event)
    {
        String eventName = event.getEventName();
        if (!FILTER_FAVORITE.equals(eventName) && !FILTER_DB_ROW.equals(eventName))
        {
            return false;
        }

        String code = extractCode(eventName);
        if (!FairyRingDestination.isValidCode(code))
        {
            return true;
        }

        String filter = getFilter();
        if (filter.isEmpty())
        {
            return true;
        }

        String effectiveName = labelService.getEffectiveName(code).toLowerCase(Locale.ROOT);
        if (code.toLowerCase(Locale.ROOT).contains(filter) || effectiveName.contains(filter))
        {
            int stackSize = client.getIntStackSize();
            if (stackSize > 0)
            {
                // These callbacks expose their boolean "include this existing row" result in
                // the top int-stack slot. RuneLite's core Fairy Rings plugin uses the same
                // contract for code/tag matches; Organizer only adds custom-name/code matches.
                client.getIntStack()[stackSize - 1] = 1;
            }
        }
        return true;
    }

    private String extractCode(String eventName)
    {
        int stackSize = client.getIntStackSize();
        if (stackSize < 2)
        {
            return "";
        }

        if (FILTER_FAVORITE.equals(eventName))
        {
            Widget widget = client.getWidget(client.getIntStack()[stackSize - 2]);
            return widget == null ? "" : FairyRingOrderService.normalizeCode(widget.getText());
        }

        Object[] values = client.getDBTableField(
            client.getIntStack()[stackSize - 2],
            DBTableID.Fairyring.COL_CODE,
            0);
        if (values == null || values.length == 0 || !(values[0] instanceof String))
        {
            return "";
        }
        return FairyRingOrderService.normalizeCode((String) values[0]);
    }

    private String getFilter()
    {
        return getRawFilter().trim().toLowerCase(Locale.ROOT);
    }

    private String getRawFilter()
    {
        String filter = client.getVarcStrValue(VarClientID.FAIRYRINGS_SEARCHSTRING);
        return filter == null ? "" : filter;
    }

    private String getMessageLayerSearchText()
    {
        String input = client.getVarcStrValue(VarClientID.MESLAYERINPUT);
        if (input == null || input.isEmpty())
        {
            return "";
        }

        // The native message-layer input renders its insertion cursor as a trailing '*'.
        // Remove exactly one final marker; do not trim spaces because whitespace itself keeps
        // the native fairy-ring filter scripts active.
        if (input.charAt(input.length() - 1) == '*')
        {
            input = input.substring(0, input.length() - 1);
        }
        return input;
    }
}
