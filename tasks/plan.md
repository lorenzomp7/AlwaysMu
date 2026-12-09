# AlwaysMu implementation plan

Source: user-provided battle plan pasted in chat (revision 110), reconciled with its latest revision notes.

## Overview

The only still-open Critical item is #2: confirm a user pause from the complete flavor's media session even when the screen is off. The plan's `Fatta` value is stale for this latest decision. After that fix, work proceeds through security/reliability, playback and compatibility, output behavior, launch handling, and UX polish.

## Branch and role strategy

- Never work on `main`; keep all changes on secondary feature branches.
- Use at most four work branches total. Keep the current branch for the critical fix and create no more than three additional branches for independent workstreams.
- Architect/Planner: maintain dependencies and acceptance criteria.
- Coder/Developer: implement one vertical slice at a time.
- QA/Tester: run focused tests, then the documented flavor-specific checks.
- Reviewer: inspect each completed workstream before integration.
- Do not parallelize dependent slices; agree shared contracts first.

## Task list

### Phase 1 — Critical and release safety

- [ ] #2 — Screen-off pause fix and regression tests committed as `147eb09`; test execution is blocked by Android SDK setup.
- [ ] #68 — Scanner and push/PR workflow committed as `7e895aa`; scanner tests and tracked-file scan pass. GitHub settings and extra provider signatures remain unverified because the settings API/page is inaccessible and `windows/usageai/sanifica.py` is absent locally and in accessible GitHub search.
- [ ] #34 — Stale interval wording committed as `9a2a5f7 [skip ci]` on `lmainetti002-symmetrical-bassoon`; PR #1 is open against `main` and unmerged. `git diff --check` passes; manifest build verification is blocked by SDK setup.

### Phase 2 — Reliability and output timing

- [ ] #20 — Persistent escalating retry backoff committed as `365e3b7` on `lmainetti002-literate-guide`; diff review and XML parsing pass, but Gradle verification is blocked by SDK setup.
- [ ] #18 — Reduce wake-lock and polling while waiting for an allowed output or while snoozed.
- [ ] #11 — Stabilize per-device volume after connection while respecting user volume changes.
- [ ] #19 — Add CompanionDeviceManager wake-up support where the platform allows it.
- [ ] #52 — Add per-app initial timing defaults under the existing attempt budget.
- [ ] #17 — Adapt connection grace from measured connection-to-first-note timings.

### Phase 3 — Playback state and command methods

- [ ] #14 — Use AudioPlaybackCallback for standard-flavor media/game playback detection.
- [ ] #15 — React to complete-flavor media-session state changes rather than relying only on polling.
- [ ] #41 — Surface session `STATE_ERROR` and avoid repeated launches for a player error.
- [ ] #27 — Read Spotify playback broadcasts in standard flavor as an optional signal.
- [ ] #51 — Recover a MediaSession token from an active media notification.
- [ ] #12 — Add notification-based play as a separate fallback method.
- [ ] #22 — Verify the same track and approximate position after resume.

### Phase 4 — App compatibility and offline behavior

- [ ] #42 — Discover commandable apps and support the system's default music app.
- [ ] #54 — Populate manifest compatibility documentation from the audit output.
- [ ] #21 — Build app/method compatibility testing and record observed results.
- [ ] #33 — Treat Brave and other browsers as URL-backed players.
- [ ] #26 — Detect offline conditions, suppress futile retries, and resume when network returns.
- [ ] #13 — Add an opt-in play-from-search fallback when an app has no resumable queue.

### Phase 5 — Per-device behavior

- [ ] #24 — Remember open-app-first for a device that produces call-like audio.
- [ ] #25 — Add per-device “ask on connect” behavior.
- [ ] #29 — Add a per-output maximum volume.
- [ ] #28 — Add optional gradual volume ramping.
- [ ] #30 — Restore or learn volume on output disconnect.
- [ ] #43 — Add an opt-in volume nudge for devices that miss absolute-volume updates.
- [ ] #31 — Evaluate and, if supported, implement per-output equalizer settings.
- [ ] #53 — Handle call-stream volume for call-like playback without disturbing actual calls/ringing.

### Phase 6 — Launch behavior and platform UX

- [ ] #23 — Use background-start-authorized PendingIntent behavior on Android 14+.
- [ ] #38 — Add an opt-in keyguard launch bridge without bypassing device authentication.
- [ ] #39 — Offer a notification fallback when background launch is unavailable.
- [ ] #40 — Optionally return to Home only after playback is verified.
- [ ] #16 — Add quiet hours by day and time.
- [ ] #32 — Add an AlwaysMu Quick Settings tile.
- [ ] #64 — Add launcher shortcuts for check, pause, and stop.
- [ ] #44 — Evaluate an accessibility-service fallback; do not implement without compatibility and permission review.

### Phase 7 — Interface, accessibility, and performance

- [ ] #61 — Define Italian UI writing rules and revise existing strings.
- [ ] #55 — Keep status and primary action visible.
- [ ] #57 — Add first-run setup steps.
- [ ] #58 — Replace interval typing with quick choices and a stepper.
- [ ] #59 — Collapse advanced settings.
- [ ] #60 — Use anchored snackbars for undo/retry feedback.
- [ ] #63 — Add a searchable, sectioned app picker.
- [ ] #62 — Add TalkBack labels/state and verify enlarged text.
- [ ] #66 — Refine predictive back, dark theme, and landscape layout.
- [ ] #67 — Add restrained success animation and haptic feedback.
- [ ] #65 — Add a Baseline Profile only after the UI flows stabilize.

## Dependency order and checkpoints

- Checkpoint A: #2 test first, then implementation; run standard unit tests and the complete-flavor unit tests. Android SDK setup currently fails because `dl.google.com` is unreachable, so Gradle verification is pending.
- Checkpoint B: #20 → #18 → #11; #52 → #17.
- Checkpoint C: #14/#15 → #41; #51 → #12; #42 → #54 → #21; #26 → #13.
- Checkpoint D: #23 → #38/#39 → #40; verify launch behavior on supported Android versions.
- Checkpoint E: finish UX/accessibility and run both flavors plus manual device checks before release.

## Risks

| Risk | Mitigation |
|---|---|
| Session pause signals can be confused with service-issued pauses or playback failures | Keep existing state/event/call/output guards; test regressions explicitly |
| OEMs vary in background starts, CompanionDeviceManager, and audio routing | Treat platform behavior as device-tested, not inferred from JVM tests |
| Volume restoration can override user intent | Detect user volume changes and make restoration opt-in |
| Workstreams share attempt, notification, and playback-state contracts | Define interfaces first and integrate dependent work sequentially |
| Pushing to `main` or `main_claude` publishes APKs | Keep current work on feature branches; use `[skip ci]` for docs-only commits |
