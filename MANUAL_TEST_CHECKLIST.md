# Manual Regression Checklist

Automated tests can validate pure logic and repository hygiene, but RuneLite widget/menu lifecycle behavior still requires an in-game development-client smoke test.

## Configure layout

- Open and close Configure repeatedly; no first-open gap or flicker.
- Scroll from top to bottom repeatedly; no stale drag markers or misplaced rows.
- Disable Fairy Ring Organizer while Configure is open; native presentation returns.
- Re-enable; saved presentation returns.

## Sorting and manual order

For both Favorites and Remaining codes:

- Name sorting works.
- Code sorting works.
- Manual sorting works.
- Drag multiple rows and verify persistence after closing/reopening Configure.
- Favourites submenu order follows Configure Favorites when enabled.

## Custom names and search

- Short rename.
- Long rename.
- Long -> short rename.
- Search by custom name.
- Search by native name after a custom rename.
- Search by code after a custom rename.
- Rename while filtered; Search returns with the prior query.
- Rename so the custom name no longer matches; result membership updates.
- Reset name while filtered; Search stays open and membership updates.
- Repeat rename/reset several times without closing Configure.
- No blank or marker-only filtered list state.

## Menus

- Custom labels update in Fairy Ring menus.
- Keep code in menu label works on/off.
- Hide recent removes Last-destination and its matching Favourites duplicate only.
- Hide Zanaris removes only the top-level BKS shortcut.
- Recolor Names accepts valid named/hex rules and ignores malformed rules.

## Unique codes on rings

- Configure Ring A with one Favorite.
- Configure Ring B with a different Favorite.
- Verify each physical ring retains its own setting.
- Change Ring A without affecting Ring B.
- Choose Configure on Ring A; only Ring A's local override clears.
- Unconfigured Ring C follows RuneLite's global default.
- World hop/relog and verify persistence.

## Diagnostics

- Debug diagnostics OFF: routine Organizer operation is silent.
- Debug diagnostics ON: only explicit user actions produce concise Organizer logs.
