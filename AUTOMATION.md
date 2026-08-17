# Development and Review Automation

Fairy Ring Organizer uses three layers of verification.

## 1. Local one-command verification

Run:

```powershell
./review.ps1
```

or directly:

```text
gradle clean reviewCheck
```

This runs unit tests plus `submissionAudit`.

`submissionAudit` verifies:

- required `runelite-plugin.properties` fields;
- no placeholder author metadata;
- `build=standard`;
- expected plugin main class metadata;
- no reflection/dynamic loading;
- no direct network or filesystem access;
- no custom process/thread/scheduler patterns;
- no direct stdout/stack-trace logging;
- no TODO/FIXME markers in runtime source;
- no compiled `.class` artifacts under `src/`.

## 2. GitHub Actions

`.github/workflows/verify.yml` runs the same `clean reviewCheck` task on every push and pull request.

A failed check blocks confidence in a branch before live RuneLite testing. The workflow is intentionally read-only and uses no secrets.

## 3. Live RuneLite regression

Some behavior cannot be reliably validated with ordinary unit tests because it depends on live RuneLite/Jagex widget rebuilds, menu ownership, chatbox input lifecycle, and Menu Entry Swapper integration.

Use `MANUAL_TEST_CHECKLIST.md` for the remaining live smoke test. Over time, pure logic from that checklist should be moved into JUnit tests when it can be isolated without mocking RuneLite internals unrealistically.

## ChatGPT + GitHub workflow

When the repository is connected and visible through the GitHub connector, ChatGPT can help with repository work such as:

- inspect the current branch and changed files;
- review diffs before submission;
- inspect GitHub Actions results and failed job logs;
- create/maintain review branches and pull requests when repository write access is available;
- summarize reviewer comments and prepare targeted fixes;
- re-run failed GitHub Actions jobs where connector permissions allow it.

The live in-game checklist still requires a RuneLite client session on the user's machine; ChatGPT does not have access to the user's running game client or mouse/keyboard session.
