package com.fairyringorganizer;

import java.util.Locale;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.SoundEffectID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.chatbox.ChatboxPanelManager;
import net.runelite.client.game.chatbox.ChatboxTextInput;
import net.runelite.client.util.Text;

/**
 * Adds local Rename/Reset actions to Configure rows and coordinates those edits with RuneLite's
 * native Fairy Ring search input. The ChatboxTextInput is Organizer configuration UI, not game
 * chat, and no RuneScape action is created or invoked by these entries.
 */
@Slf4j
public class FairyRingRenameController
{
    private final Client client;
    private final ClientThread clientThread;
    private final ChatboxPanelManager chatboxPanelManager;
    private final FairyRingLabelService labelService;
    private final FairyRingInterfaceController interfaceController;
    private final FairyRingSearchController searchController;
    private final FairyRingOrganizerConfig config;
    private ChatboxTextInput labelInput;

    @Inject
    public FairyRingRenameController(
        Client client,
        ClientThread clientThread,
        ChatboxPanelManager chatboxPanelManager,
        FairyRingLabelService labelService,
        FairyRingInterfaceController interfaceController,
        FairyRingSearchController searchController,
        FairyRingOrganizerConfig config)
    {
        this.client = client;
        this.clientThread = clientThread;
        this.chatboxPanelManager = chatboxPanelManager;
        this.labelService = labelService;
        this.interfaceController = interfaceController;
        this.searchController = searchController;
        this.config = config;
    }

    public void addRenameEntries(String option, String target, int param0, int param1, int identifier)
    {
        if (WidgetUtil.componentToInterface(param1) != InterfaceID.FAIRYRINGS_LOG
            || !"Use code".equals(option)
            || target == null
            || target.isEmpty())
        {
            return;
        }

        String code = parseCodeFromTarget(target);
        if (!FairyRingDestination.isValidCode(code))
        {
            return;
        }

        client.getMenu().createMenuEntry(-1)
            .setParam0(param0)
            .setParam1(param1)
            .setIdentifier(identifier)
            .setTarget(target)
            .setOption("Rename")
            .setType(MenuAction.RUNELITE)
            .onClick(entry -> openRename(code));

        if (labelService.getOwnCustomLabel(code) != null)
        {
            client.getMenu().createMenuEntry(-1)
                .setParam0(param0)
                .setParam1(param1)
                .setIdentifier(identifier)
                .setTarget(target)
                .setOption("Reset name")
                .setType(MenuAction.RUNELITE)
                .onClick(entry -> {
                    boolean searchWasOpen = searchController.isSearchActive()
                        || searchController.isSearchInputPending();
                    labelService.clearOwnCustomLabel(code);
                    if (config.debugDiagnostics())
                    {
                        log.debug("Fairy Ring Organizer: name reset: code={} searchActive={}", code, searchWasOpen);
                    }
                    refreshAfterImmediateLabelChange(searchWasOpen);
                });
        }
    }

    public void onGameTick()
    {
        // Do not use FairyRingInterfaceController.isOpen() to decide whether the rename prompt
        // should stay alive. Opening a RuneLite ChatboxTextInput can temporarily hide/rebuild the
        // FAIRYRINGS_LOG list containers even though the main fairy-ring chooser is still open.
        // That can make Organizer's presentation lifecycle briefly report closed and would
        // immediately dismiss the text input on the next game tick.
        //
        // Match RuneLite's own Fairy Rings "Edit Tags" lifecycle instead: the main CONFIRM
        // widget is the reliable indicator that the fairy-ring chooser itself is still open.
        Widget fairyRingTeleportButton = client.getWidget(InterfaceID.Fairyrings.CONFIRM);
        boolean fairyRingWidgetOpen = fairyRingTeleportButton != null && !fairyRingTeleportButton.isHidden();
        boolean inputOpen = labelInput != null && chatboxPanelManager.getCurrentInput() == labelInput;
        if (!fairyRingWidgetOpen && inputOpen)
        {
            chatboxPanelManager.close();
        }
    }

    private void openRename(String code)
    {
        client.playSoundEffect(SoundEffectID.UI_BOOP);
        String existing = labelService.getOwnCustomLabel(code);
        if (existing == null)
        {
            existing = labelService.getEffectiveName(code);
        }

        String prompt = "Name for " + code + " (max "
            + FairyRingLabelService.MAX_CUSTOM_LABEL_LENGTH + "):";
        labelInput = chatboxPanelManager.openTextInput(prompt)
            .value(existing)
            .onDone(value ->
            {
                labelService.setOwnCustomLabel(code, value);

                // Match RuneLite Fairy Rings' Edit Tags lifecycle: the local ChatboxTextInput
                // temporarily owns the message layer, then the native Fairy Ring Search UI is
                // reopened only after that local input has released it. This is UI state only;
                // no chat message is inserted, modified, or sent.
                int labelLength = value == null ? 0 : value.length();
                clientThread.invokeLater(() -> clientThread.invokeLater(
                    () -> refreshAfterLabelChange(code, labelLength)));
            })
            .build();
    }

    /**
     * Rename always returns to the native Fairy Ring Search input after Enter. This deliberately
     * mirrors RuneLite Fairy Rings' Edit Tags flow and avoids trying to rediscover Search state
     * after the temporary ChatboxTextInput has already displaced the shared message layer.
     */
    private void refreshAfterLabelChange(String code, int labelLength)
    {
        // During a live search, update labels without taking ownership of filtering; outside
        // search this falls back to the normal Configure refresh. Rename then returns through
        // RuneLite's native Fairy Ring Search operation.
        interfaceController.refreshLabelsDuringSearch();
        clientThread.invokeLater(() -> openSearch(code, labelLength));
    }

    /**
     * Reset name is different from Rename: there is no ChatboxTextInput and the native Fairy Ring
     * search field is still open when the menu callback runs. Calling openSearch() once in that
     * state toggles the search UI closed. Refresh the native filter by cycling that same native
     * operation closed->open synchronously in one client task while preserving both search varcs.
     * No intermediate closed state is rendered, and Jagex remains the owner of filtered geometry.
     */
    private void refreshAfterImmediateLabelChange(boolean searchWasOpen)
    {
        if (!searchWasOpen)
        {
            interfaceController.refreshNow();
            return;
        }

        interfaceController.refreshLabelsDuringSearch();
        clientThread.invokeLater(this::refreshOpenSearch);
    }

    private void refreshOpenSearch()
    {
        Widget search = client.getWidget(InterfaceID.FairyringsLog.SEARCH);
        if (search == null || search.getOnOpListener() == null)
        {
            return;
        }

        String filter = client.getVarcStrValue(VarClientID.FAIRYRINGS_SEARCHSTRING);
        String messageInput = client.getVarcStrValue(VarClientID.MESLAYERINPUT);
        if (filter == null)
        {
            filter = "";
        }
        if (messageInput == null)
        {
            messageInput = "";
        }

        // First invocation closes the already-open search and rebuilds the list. Restore the
        // query immediately, then invoke the same native operation again to reopen Search before
        // the next rendered client frame.
        runSearchOp(search);
        client.setVarcStrValue(VarClientID.FAIRYRINGS_SEARCHSTRING, filter);
        client.setVarcStrValue(VarClientID.MESLAYERINPUT, "");
        runSearchOp(search);

        // Preserve the exact Fairy Ring Search input representation (including its native
        // trailing cursor marker, when present) and canonical filter after reopening. These varcs
        // are the Fairy Ring Search/message-layer UI state, not an outgoing chat message.
        client.setVarcStrValue(VarClientID.FAIRYRINGS_SEARCHSTRING, filter);
        client.setVarcStrValue(VarClientID.MESLAYERINPUT, messageInput);
    }

    private void openSearch(String code, int labelLength)
    {
        Widget search = client.getWidget(InterfaceID.FairyringsLog.SEARCH);
        boolean searchAvailable = search != null && search.getOnOpListener() != null;
        if (searchAvailable)
        {
            client.setVarcStrValue(VarClientID.MESLAYERINPUT, "");
            runSearchOp(search);
        }

        if (config.debugDiagnostics())
        {
            String query = client.getVarcStrValue(VarClientID.FAIRYRINGS_SEARCHSTRING);
            log.debug(
                "Fairy Ring Organizer: name changed: code={} chars={} searchRestored={} queryChars={}",
                code, labelLength, searchAvailable, query == null ? 0 : query.length());
        }
    }

    /**
     * Runs the Search widget's own op listener, matching RuneLite core FairyRingPlugin.openSearch().
     * This is a client-interface operation: it opens/closes the Fairy Ring search field and does
     * not select dials, confirm a destination, inject input, or send a server action.
     */
    private void runSearchOp(Widget search)
    {
        client.createScriptEventBuilder(search.getOnOpListener())
            .setOp(1)
            .build()
            .run();
    }

    private static String parseCodeFromTarget(String target)
    {
        return Text.removeTags(target).replace(" ", "").trim().toUpperCase(Locale.ROOT);
    }
}
