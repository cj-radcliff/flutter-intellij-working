# REVISIT: #9013 freeze test (MVP T2) — parked 2026-12-02

Branch `agent-testing/REVISIT-9013-freeze-test`. Everything needed to pick this up again is here; nothing of it is
required by the MVP, which continues on `agent-testing-mvp` with easier tests.

## What is on this branch

| Piece | File | State |
|---|---|---|
| Spec (bug-to-spec, from the issue text) | `testSrc/integration/specs/change-sdk-path-without-freeze.md` | lint-clean; Fixture evolved through the attempts below |
| Test | `testSrc/integration/io/flutter/integrationTest/ChangeSdkPathWithoutFreezeUITest.kt` | runs green end to end on HEAD (IU 262 and 261); never red on the pre-fix build |
| Freeze oracle | `FlutterIdeUITest.assertNoFreeze`, `utils/FreezeDetector.kt` | **proven**: `HarnessSelfCheckUITest.freezeDetectorConfirmsABlockedEdtAndClearsAfterwards` confirms a deliberate 20 s EDT block from outside the IDE via `jstack` (also on `agent-testing-mvp`) |
| Two-SDK + slow-SDK fixtures | `utils/SecondFlutterSdk.kt` (`ensure`, `ensureSlow`) | work; SDKs live in `~/.cache/flutter-intellij-ui-tests/flutter-sdks/` |
| Pre-fix plugin build | built by `build-broken-plugin.sh --repo flutter --rev c6607333^` (the fix `c6607333` does not revert cleanly on HEAD: three later commits touched the file) | stamped `SNAPSHOT-broken-20261202-021108` |

## Why it is parked: nine broken-build runs, no reproduction

| # | IDE | Fixture | Result | What it taught |
|---|---|---|---|---|
| 1 | 262 | warm SDK B | invalid red (STEP 4) | Apply button was disabled; Settings window stacking under Xvfb |
| 2 | 262 | warm | invalid red (STEP 2) | programmatic `setText` doesn't make the Settings dialog re-check "modified" |
| 3 | 262 | warm | invalid red (STEP 2) | keystrokes went to the main frame: `bringIdeToFront` raised the frame over the dialog → fixed in the harness (owned windows last) |
| 4 | 262 | warm | **mutant survived** | test now runs cleanly; no freeze |
| 5 | 262 | slow SDK (40 s `flutter`) | mutant survived | O3 waited 40 s for the label, so the slow tool was used; Apply still returned in 2 s |
| 6 | 261 | slow | hung 9 min (harness) | modal Settings on 2026.1: a synchronous `showSettingsDialog` remote call never returns → use `ShowSettings` action with `now = false` |
| 7 | 261 | slow | mutant survived | the long lock holder on the Apply path is `queryFlutterChannel`, which asks **git** first and only runs the slow `flutter channel` when git fails |
| 8 | 261 | slow, no `.git` | mutant survived | git walked up from `build/out/...` into *this* repository and answered anyway |
| 9 | 261 | slow, SDK outside any git tree | mutant survived | Apply still 2.8 s, 0 dumps |

## Where the analysis stands (pre-fix `FlutterSettingsConfigurable`, `c6607333^`)

- `apply()` → pooled thread: `lock.acquire(); queryFlutterChannel(false); lock.release()`; then `reset()` on the EDT.
- `reset()` → `onVersionChanged()` (pooled: `updater.destroy(); lock.release(); sleep 100; lock.acquire(); start flutter --version`) and then, **only if `previousSdkVersion != null && previousSdkVersion != sdk.getVersion()`**, `lock.acquire()` on the EDT around `startPubGet`.
- The EDT blocks only if, at that instant, the fair semaphore is held or queued by a long runner. After run 9 the remaining candidates are: (a) `previousSdkVersion` is null in our fixture (set only at component creation when a project SDK already exists; check `FlutterSdk.getFlutterSdk(project)` at that moment with the pre-fix plugin, whose `FlutterInitializer` fails to instantiate on 26x — SEVERE at startup); (b) `queryFlutterChannel` still not reaching the slow tool (`LightGitUtilKt.getLocation` may not throw for a non-repo; check what it returns); (c) the 100 ms race in `onVersionChanged` simply not lost on this machine. Verify (a) first: it would explain every run.
- Reporter's environment: Android Studio 2026.1.1 (261.23567), io.flutter 93.0.0, Dart 506.1.0, macOS. A faithful attempt may need AI 261 rather than IU.

## How to resume

```bash
git checkout agent-testing/REVISIT-9013-freeze-test
./gradlew integration --tests io.flutter.integrationTest.HarnessSelfCheckUITest -Pide.version=262.10968.63   # oracle still works
AGENT_TESTING_MODE=red FLUTTER_SDK=... ./gradlew integration --tests io.flutter.integrationTest.ChangeSdkPathWithoutFreezeUITest \
  -Pide.version=261.25134.95 -Pflutter.plugin.zip=<pre-fix zip>
```
Rebuild the pre-fix zip with `tool/agent-testing/build-broken-plugin.sh --repo flutter --rev c6607333^`.
