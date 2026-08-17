# Fairy Ring Organizer — Stable Baseline

**Stable version:** v0.5.91  
**Promoted:** 2026-08-16

v0.5.91 is the canonical runtime rollback/development baseline.

## Validated behavior

The complete live regression suite passed:

- Configure open/close, scrolling, boundary spacing, and disable/enable restoration.
- Favorites and Remaining Name/Code/Manual sorting.
- Manual drag persistence and Favourites submenu order synchronization.
- Short, long, and long-to-short custom names.
- Rename/Reset while native Search is active.
- Search by custom name, native destination, and code after rename.
- Rename that changes active-search membership without blank/marker-only rows.
- Custom menu labels, Keep Code, Hide Recent, Hide Zanaris, and Recolor Names.
- Independent physical-ring defaults, reassignment, Configure reset, global fallback, world-hop/relog persistence.

## Runtime invariants

- RuneLite/Jagex owns Fairy Ring filtering and filtered-list geometry.
- Organizer never creates or invokes a teleport action.
- Right-click Favourites ordering reuses existing action-bearing `MenuEntry` objects.
- Per-ring defaults reuse existing native Fairy Ring action/callback ownership and remain separate from RuneLite's global object swap.
- Custom names preserve the native destination/code identity.
- Disable/shutdown restores Organizer-owned widget/menu presentation state.

## Branching rule

New runtime work must branch from **v0.5.91 STABLE**. If a new branch regresses core behavior, v0.5.91 is the first rollback target.

v0.5.92 is the Plugin Hub **SUBMISSION CANDIDATE**. v0.5.91 remains the stable rollback baseline until the submission candidate is accepted and explicitly promoted. Feature development is frozen on the submission line during initial review.
