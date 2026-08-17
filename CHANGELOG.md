# Changelog

## v0.5.92 — SUBMISSION CANDIDATE

- Submission candidate prepared for RuneLite Plugin Hub review without redesigning the v0.5.91 runtime architecture.
- Cleaned source comments/imports and removed stale version-specific troubleshooting references from runtime code.
- Refined Debug diagnostics to concise user-driven state changes; routine search/interface refresh logging remains removed.
- Added Plugin Hub-oriented metadata cleanup and BSD-2-Clause licensing.
- Added `reviewCheck` / `submissionAudit` Gradle verification tasks.
- Added GitHub Actions verification for every push and pull request.
- Added a maintained manual regression checklist and reviewer-focused implementation notes.
- Added pure-logic destination/code tests.

## v0.5.91 — STABLE

- Restored the validated native Fairy Ring Search lifecycle after abandoned experimental search-state work.
- Rename always returns through RuneLite's native Fairy Ring Search operation after the temporary rename input closes.
- Reset preserves the active native Search while re-evaluating filtered membership.
- Preserves native-name fallback search, custom-name/code search, dynamic custom-name sizing, and search-owned filtered geometry.
- Full live regression passed for Configure layout, sorting/manual order, menus, per-ring defaults, and lifecycle restoration.

## v0.5.79–v0.5.81 — validated maintenance

- Fixed first-open Favorites/Remaining boundary spacing.
- Cleaned player-facing configuration names/descriptions.
- Reduced routine diagnostics so normal operation remains quiet.

## v0.5.74 — archived stable milestone

- Completed and live-validated per-physical-ring Favorite defaults through RuneLite's existing Swap left-click menu.
- Preserved Configure as the neutral global fallback and cleared only the selected ring's Organizer override when returning it to Configure.

## v0.5.62 — archived stable milestone

- Stable Configure sorting/manual drag/custom names/right-click menu foundation.

## v0.5.48 — archived stable milestone

- Stable native-search ownership and forced-position restoration foundation.
