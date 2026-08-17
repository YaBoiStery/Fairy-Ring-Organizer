# RuneLite Review Notes

**Candidate:** Fairy Ring Organizer v0.5.92  
**Author:** `YaBoiStery`  
**Build type:** `standard`  


This file summarizes the boundaries that are most relevant when reviewing Fairy Ring Organizer.

## Runtime scope

The plugin is entirely client-side and event-driven.

It has:

- no networking or third-party services;
- no filesystem I/O;
- no telemetry;
- no custom threads, timers, executors, or blocking work;
- no reflection, JNI/JNA, `Unsafe`, external processes, or dynamic code loading;
- no additional runtime dependencies beyond RuneLite/client-provided dependencies.

## Fairy Ring actions

The plugin does not construct or invoke a Fairy Ring teleport.

- Configure sorting moves existing widgets only.
- Rename/Reset use `MenuAction.RUNELITE` entries for local configuration changes only.
- Favourites submenu reordering rearranges existing `MenuEntry` objects.
- Per-ring defaults reuse an existing native Fairy Ring action slot and an existing Favorite callback. The Organizer stores only `ring world tile -> destination code` configuration.
- Choosing Configure on a ring with a local override clears that local mapping, then preserves RuneLite/Menu Entry Swapper's original Configure callback.

## Search ownership

RuneLite/Jagex remains the owner of Fairy Ring filtering and filtered-list geometry.

`FairyRingSearchController` only extends the two existing Fairy Ring filter callbacks so an Organizer custom label can also match. During an active search the interface controller avoids sorting/compacting the filtered subset.

`FairyRingRenameController` intentionally returns through RuneLite's native Fairy Ring Search widget operation after its temporary `ChatboxTextInput` closes. Reset refreshes an already-open search in one client-thread pass while preserving the native search variables.

## Persistence

All persistence uses RuneLite `ConfigManager` groups under `fairyringorganizer`.

Legacy config key names that differ from their current player-facing label are intentionally retained to avoid resetting existing users' settings.

## Shutdown/reset

`shutDown()` unregisters the early menu subscriber, restores an already-open Configure interface, stops drag handling, removes the overlay, and clears transient caches. Saved user settings remain intact.

RuneLite's plugin Reset additionally clears Organizer-owned hidden order, label, and per-ring mapping keys.
