# Upgrade the Flutter SDK from inside the IDE

**Goal:** as a Flutter developer on Windows, I want to run *Flutter Upgrade*
from inside the IDE with my project open and have the SDK upgrade finish,
including replacing the cached Dart SDK, the same way `flutter upgrade` does
from a terminal.
**Source:** https://github.com/flutter/flutter-intellij/issues/7668 (open;
reported on Android Studio 2024.1, Flutter 3.24.2 → 3.24.3, Windows 11).
Written through the `bug-to-spec` path.
**Seam gate result:** `ui`. The bug needs files under the SDK's
`bin/cache/dart-sdk` to be held by processes or handles the running IDE owns
(the Dart analysis server, the tooling daemon, the Flutter device daemon,
the IDE's file watcher, or something else) at the moment
`update_dart_sdk.ps1` renames the folder. A platform test has no real SDK
processes and no file watcher. No existing spec shares this fixture: it needs
a throwaway Flutter SDK that the test is allowed to change.

## Target seam

- **Dart plugin (the cause, established 2026-12-08):**
  `com.jetbrains.lang.dart.ide.toolingDaemon.createDtdCommandLine` and
  `com.jetbrains.lang.dart.ide.devtools.DartDevToolsService.startService`
  start `dart tooling-daemon` and `dart devtools` with
  `withWorkDirectory(sdk.homePath)`. On Windows a running process holds its
  working directory, so `bin/cache/dart-sdk` can't be renamed while either
  runs. Evidence: the same `dart tooling-daemon` blocks the rename with its
  working directory inside `dart-sdk` and doesn't block it with its working
  directory elsewhere (`cwd_experiment.ps1`). In a live IDE, the rename
  worked only once both the tooling daemon and DevTools were stopped; the
  analysis server, the device daemon, and `fsnotifier` kept running and
  didn't block it (`lock_holder_probe.py`). The earlier conclusion that the
  analysis server held the folder was wrong: the bisection retried the rename
  immediately after each kill, and the lock releases a few seconds after the
  process ends.
- **Flutter plugin (the path the user drives):** `flutter.upgrade` →
  `io.flutter.actions.FlutterUpgradeAction.startCommand` →
  `FlutterCommand.startInConsole` (`Type.UPGRADE`). It can't release the lock
  without depending on the Dart plugin's internals. With an unfixed Dart
  plugin, its job is to explain the failure.

**Why not a unit test:** the observable is whether a real
`flutter.bat upgrade`, started by our action with the IDE and its SDK
processes running, can rename `bin/cache/dart-sdk`. Neither the lock nor
the script exist in a unit test.

## Fixture

- Base project: `flutter create` counter app (`ExistingProjectUITest`).
  Device: none.
- **SDK:** a throwaway clone of a Flutter SDK, prepared by
  `testData/integration/sdk-fixtures/make-disposable-sdk.ps1` into
  `%USERPROFILE%\.cache\flutter-intellij-ui-tests\flutter-sdks\upgrade-7668`
  (outside any git work tree, see `specs/FINDINGS.md`), with a
  `.disposable-sdk` marker file. The run sets `FLUTTER_SDK` to it. The test
  refuses to run against an SDK without the marker, because it changes the
  SDK.
- **Trigger.** Just before the trigger step, the test writes a wrong engine
  hash into `bin/cache/engine-dart-sdk.stamp`. The next `flutter.bat` (the
  upgrade the user starts) then sees an out-of-date Dart SDK, downloads it
  again (about 250 MB, network required), and renames `dart-sdk` to
  `dart-sdk.old<N>`. That is the step that fails in the report. A real upgrade
  from an older version reaches the same rename. Here it is made
  deterministic, without fetching a newer Flutter. *What would make this bug
  not appear with this fixture:* the stamp being stale while the IDE starts
  (the daemon or a version check would update the Dart SDK before the
  analysis server has started). So the stamp is changed only after the
  project is open and indexed.
- **Scope of the outcome.** The clone's `origin` is the local SDK it was
  cloned from, so the rest of `flutter upgrade` (fetching from upstream) may
  report that it can't upgrade or that the SDK is up to date. The oracle is
  about the Dart SDK replacement phase, where the report fails. It does not
  require the upgrade to report success.
- Product: `IU` (the harness's product). The report is on Android Studio
  2024.1 (assumed equivalent: both run the same Flutter and Dart plugins and
  the same action). `ide.version`: harness default.
- Platform: **Windows only**. The rename lock is a Windows file-locking
  behavior; on Linux and macOS a directory with open files renames freely.

## Preconditions

- `FLUTTER_SDK` points at the throwaway SDK (marker present). The project's
  Flutter SDK, as the plugin sees it, is that SDK.
- The project is open and indexed, so the IDE has started its SDK processes
  (analysis server, tooling daemon, device daemon) (assumed: this is the
  reporter's normal state, "upgrading from inside Android Studio").
- No app is running (assumed: the report doesn't mention one).
- Network access to `storage.googleapis.com` for the Dart SDK download.

## Steps

| # | Task | User interaction | Drives |
|---|---|---|---|
| 1 | Prepare | Open the existing Flutter project and wait for indexing | `startIdeOnProject()` |
| 2 | Prepare | (fixture) The SDK on disk is now older than the engine it is about to upgrade to | write a wrong hash into `bin/cache/engine-dart-sdk.stamp` |
| 3 | Upgrade | **(trigger)** Choose *Tools › Flutter › Flutter Upgrade*. If the IDE asks to confirm (PR #9092's Windows warning), choose *Continue with upgrade*: the user wants to upgrade from the IDE | `invokeFlutterAction("flutter.upgrade", now = false)`, then click the `Continue with upgrade` button if it appears |
| 4 | Upgrade | Watch the *Messages* tool window until the Dart SDK update finishes or fails | `waitUntil` on the stamp file and the *Messages* console |

## Expected outcome

The *Messages* tool window shows `flutter upgrade` running from the project's
SDK. The script downloads the Dart SDK, replaces `bin/cache/dart-sdk`, and
moves on with no file-lock errors, as it does from a terminal with the IDE
closed.

**Requirements:** the Dart SDK phase finishes (stamp matches the engine
again, or the script gives up) within 10 minutes of step 3. That covers the
download. The current Flutter script retries 3 times and then exits, so the
"endless" part of the report is gone upstream. The rename failure itself is
what this spec catches.

## Oracle

- **O1 — Pre-state** (after step 2, before step 3):
  - `FLUTTER_SDK` has the `.disposable-sdk` marker, and the plugin's Flutter
    SDK for the project (`FlutterSdk.getFlutterSdk(project).getHomePath()`)
    is that same directory.
  - `bin/cache/dart-sdk/bin/dart.exe` exists, and
    `bin/cache/engine-dart-sdk.stamp` differs from `bin/cache/engine.stamp`.
  - The *Messages* console doesn't show `Checking Dart SDK version` yet.
- **O2 — Attribution** (after step 3):
  - The `flutter.upgrade` action was enabled and ran (`invokeFlutterAction`
    accepted it).
  - The *Messages* console shows a command line that runs
    `flutter.bat` from the throwaway SDK's `bin` with `upgrade`.
- **O3 — Positive postconditions:**
  - Within 10 minutes, `bin/cache/engine-dart-sdk.stamp` equals
    `bin/cache/engine.stamp` again, and `bin/cache/dart-sdk/bin/dart.exe`
    exists: the Dart SDK was replaced.
  - The *Messages* console shows `Checking Dart SDK version`, then output from
    after the Dart SDK phase (no `Unable to update Dart SDK`).
- **O4 — Negative / analysis postconditions:**
  - The *Messages* console has none of: `being used by another process`,
    `Rename-Item`, `Unable to update Dart SDK`,
    `Input redirection is not supported`. These are the report's symptoms.
  - No `SEVERE` `idea.log` entries with `io.flutter` frames (harness, green runs).

Diagnostics (not oracle): when O3 or O4 fails, the test records every process
whose executable or command line is under the SDK, with its parent. If the
test still can't rename `dart-sdk` itself, it then stops those processes one
at a time (newest first, then the IDE's `fsnotifier`) and retries the rename
after each one. That names the process holding the lock. This runs after
the outcome is fixed on disk, so it can't change O2–O4.

## Test level

`ui` — `ExistingProjectUITest` subclass, `@Tag("agent-generated")`.

## Certification plan

- **Red build:** `HEAD` (open issue, `repro` mode). Expected failure: `O3`
  and/or `O4` (the rename fails, the stamp is never rewritten, the console
  shows the lock error), after steps 1–3 and `O1` complete. If `O2` fails, the
  action or SDK wiring is wrong. If everything passes on `HEAD`, the bug
  doesn't reproduce with this fixture and IDE. Report that with the process
  list; don't change the fixture without the user.
- **Green build:** waits for a candidate fix. The test is tagged
  `unvalidated-repro` until then. `N_green = 3`.
- **N_red:** 1 for the first attempt. If the lock holder turns out to be
  something started on a timer (indexing, antivirus), raise it to 3 and treat
  a partial red as *intermittent*.
- **Dart-plugin fix (2026-12-08):** the seam is the Dart plugin's, so the
  certification runs on the Dart side, with the Flutter plugin held at `HEAD`
  (`-Pflutter.plugin.zip=<HEAD build>`). Red: `DART_PLUGIN_ZIP` built from
  `flutter/dart-intellij-third-party` `upstream/main` (512.0.0, `60b21c02a`).
  Green: the same base plus the working-directory fix
  (branch `fix/7668-dtd-devtools-cwd`).
