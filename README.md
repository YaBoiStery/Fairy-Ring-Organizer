# Fairy Ring Organizer

Fairy Ring Organizer is a RuneLite Plugin Hub plugin that adds local organization and presentation controls to the existing Fairy Ring interface and menus.

The plugin does **not** create or invoke teleports. It reuses RuneLite/Jagex widgets and existing menu actions while storing Organizer preferences through RuneLite's `ConfigManager`.

## Features

- Sort Favorites and Remaining destinations independently by **Name**, **Code**, or **Manual** order.
- Drag rows to create persistent manual orders.
- Rename Fairy Ring destinations locally without changing the underlying destination or dial code.
- Search by RuneLite's native destination data plus Organizer custom names/codes.
- Keep RuneLite's native Search lifecycle after Rename/Reset.
- Reorder the existing right-click **Favourites** submenu to match the configured Favorites order.
- Optionally keep dial codes in customized menu labels.
- Hide the recent-destination shortcut or the top-level Zanaris shortcut from the local menu presentation.
- Recolor destination names with named or hex color rules.
- Optionally store a different Favorite default for each physical Fairy Ring through RuneLite's existing **Swap left-click** menu.

## Safety and scope

Fairy Ring Organizer is client-side and event-driven. It has:

- no networking or third-party services;
- no filesystem I/O;
- no telemetry;
- no custom threads, timers, executors, or blocking waits;
- no reflection, native libraries, external processes, or dynamic code loading;
- no additional runtime dependencies beyond RuneLite/client-provided dependencies.

The plugin does not synthesize a teleport action, select Fairy Ring letters, simulate input, change server-side Favorite membership, or automatically favorite/unfavorite destinations.

See [`REVIEW_NOTES.md`](REVIEW_NOTES.md) for implementation boundaries relevant to Plugin Hub review.

## Configuration

### Configure interface

**Favorite sort** and **Remaining sort** control their sections independently:

- **Name (A-Z)**
- **Code (A-Z)**
- **Manual**

Manual mode displays drag grips and persists the resulting order through RuneLite configuration.

### Custom names

Right-click a Configure row and choose **Rename** or **Reset name**. Custom names are presentation-only; the original code and native destination remain intact and searchable.

### Right-click menu

Available options include:

- **Keep code**
- **Reorder Favourites submenu**
- **Hide recent**
- **Hide Zanaris**
- **Allow Unique Codes on Rings**
- **Recolor Names**

When **Allow Unique Codes on Rings** is enabled, choosing a Favorite in RuneLite's existing Fairy Ring **Swap left-click** submenu stores only a local `physical ring -> destination code` preference. Unconfigured rings continue using RuneLite's global default. Choosing **Configure** on a configured ring clears only that ring's Organizer override before RuneLite/Menu Entry Swapper handles Configure normally.

### Diagnostics

**Debug diagnostics** is off by default. When enabled it records concise, explicit user-driven Organizer state changes such as sorting, manual-order saves, rename/reset, and per-ring default changes. Routine interface scanning and rendering are not logged.

## Project structure

```text
src/main/java/com/fairyringorganizer/
├── FairyRingOrganizerPlugin.java        Plugin lifecycle and event wiring
├── FairyRingOrganizerConfig.java        RuneLite configuration
├── FairyRingDestination.java            Destination catalogue and code helpers
├── FairyRingOrderService.java           Sort/manual-order persistence
├── FairyRingFavoriteStateService.java   Favorite membership policy
├── FairyRingLabelService.java           Custom-name storage/sanitization
├── FairyRingColorService.java           Menu color rules
├── FairyRingSearchController.java       Native search callback extension
├── FairyRingWidgetScanner.java          Live Fairy Ring widget discovery
├── FairyRingRow.java                    Logical Configure row
├── FairyRingNativeStateService.java     Native widget state capture/restore
├── FairyRingInterfaceController.java    Configure presentation
├── FairyRingDragController.java         Manual drag handling
├── FairyRingRenameController.java       Rename/Reset + native Search handoff
├── FairyRingMenuController.java         Fairy Ring menu presentation
├── FairyRingQuickDestinationService.java Per-ring preference persistence
└── FairyRingQuickDestinationController.java Per-ring menu integration
```

## Development

This project targets Java 11 and `latest.release` RuneLite. `runelite-plugin.properties` uses `build=standard` and the plugin has no additional runtime dependencies.

Common Gradle tasks:

```text
gradle run
```

Starts the RuneLite development client.

```text
gradle reviewCheck
```

Runs unit tests plus the local submission audit. The audit checks required Plugin Hub metadata and scans runtime source for common review blockers such as placeholder metadata, network/filesystem access, custom executors, reflection, process execution, direct stdout logging, TODO/FIXME markers, and compiled artifacts under `src/`.

The repository also includes `.github/workflows/verify.yml`, which runs `clean reviewCheck` automatically on every push and pull request.

## Manual regression testing

Widget/menu behavior still requires a RuneLite development-client smoke test because it depends on live Jagex/RuneLite interface lifecycle and menu ownership. The tested sequence is documented in [`MANUAL_TEST_CHECKLIST.md`](MANUAL_TEST_CHECKLIST.md).

## Stable baseline

**v0.5.91** is the current stable runtime baseline. It passed the complete manual regression checklist covering Configure layout, sorting/manual order, custom names/search, menus, per-ring defaults, and lifecycle restoration.

**v0.5.92 is the current Plugin Hub submission candidate.** It is based directly on the v0.5.91 stable runtime behavior. Changes are limited to source/readability cleanup, diagnostics refinement, metadata/documentation, automated checks, and pure-logic tests. Feature development is intentionally frozen until the initial Plugin Hub review is complete.

## License

BSD 2-Clause License. See [`LICENSE`](LICENSE).
