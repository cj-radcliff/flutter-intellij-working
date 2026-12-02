# Change the Flutter SDK path in Settings without freezing the IDE

**Goal:** as a Flutter developer with more than one Flutter SDK installed, I want
to switch the project's Flutter SDK path in *Settings › Languages & Frameworks ›
Flutter* and click *Apply*, and keep working.
**Source:** https://github.com/flutter/flutter-intellij/issues/9013 (closed; the
fix is hidden from this spec and reverted by the runner). MVP test T2, run
through the `bug-to-spec` path. The report's thread dump names the blocked
frame; nothing after the fix was read. (Disclosure: the person running the
certification listed the fix commits' one-line titles when planning the red
build; this spec was written from the issue text and the current page source
only.)
**Seam gate result:** `ui` — the symptom is a blocked Event Dispatch Thread
after a button click in a modal Settings dialog; only a running IDE has an EDT,
a Settings dialog, and the background tasks the page starts when the path
changes. A platform test can call `apply()`, but it cannot show that the UI
thread stays responsive while the real SDK validation runs. No existing spec
shares this fixture (two SDKs on disk; T1 and T4 use one).

## Target seam

- `io.flutter.sdk.FlutterSettingsConfigurable` — the Flutter settings page:
  `apply()` (persists the new path), `reset()` (re-reads state into the form;
  the report's dump shows the EDT parked on a `Semaphore.acquire()` under
  `reset()`), and the version refresh it triggers (`onVersionChanged()` →
  `FlutterSdk.forPath(...)` → version lookup on a pooled thread).
- Registered as `projectConfigurable` id `flutter.settings` (`plugin.xml`).

**Why not a unit test:** the bug is an ordering/threading failure between the
EDT and the pooled thread that validates the new SDK; it needs the real
Settings dialog lifecycle (`apply` followed by the platform's `reset`), a real
`flutter` tool answering (or not) on the pooled thread, and an EDT that can be
observed from outside. A unit test could call the methods in sequence but not
prove the thread stays free.

## Fixture

- Base project: `flutter create` counter app. Device: none.
- Overlay: **`two-sdks` + `slow-sdk`** — a second Flutter SDK on disk to switch
  to, whose `flutter` tool is slow to answer. Provided by the harness
  (`SecondFlutterSdk.ensureSlow(40)`: `FLUTTER_SDK_2`, or a shallow clone of
  `flutter/flutter` at tag `3.47.9` under `~/.cache/flutter-intellij-ui-tests/flutter-sdks/`
  (outside any git work tree, so the plugin's git-based channel lookup fails
  over to the tool as it would for an unpacked SDK), warmed up once; then a hard-linked copy, without `.git`, whose `bin/flutter` waits 40 s
  before running the real tool, so both the version lookup and the channel
  query go through the slow tool). The delay is the trigger: the report's dump shows the EDT
  waiting on a `Semaphore` for the background `flutter --version` of the new
  SDK, and the reporter's "installed" SDK took over a minute to answer (cold
  cache or pending upgrade). A warm SDK answers in a second and hides the bug:
  certification attempt 1 (2026-12-02) with a warm SDK B passed on the pre-fix
  build (`mutant-survived`). New overlays; nothing existing fits. Linux and
  macOS only (shell wrapper).
- Product: `IU` (the report is Android Studio Quail 2026.1.1 = platform 261;
  the page is the same class in both products). `ide.version`: start on the
  harness default (262.10968.63) because the seam is plugin code, not the
  platform; **if the red build does not reproduce on 262, pin 261.x** (the
  reported line) per the IDE-version rule learned on #8845.
- Platform: reported on macOS (Apple Silicon); Linux is the reference. The
  freeze mechanism is not OS-specific.

## Preconditions

- Flutter SDK A (`FLUTTER_SDK`) configured for the project; SDK B
  (`FLUTTER_SDK_2`) present on disk and valid (`bin/flutter` exists, tool warmed up).
- Project open and indexed; no run in progress.
- The Flutter settings page shows SDK A's path before the change (checked in O1).
- (assumed) The report doesn't say whether the Dart SDK path was also changed;
  only the Flutter SDK path is changed here.
- (assumed) The report's "installed version to another" are both valid SDKs;
  neither is a broken checkout.

## Steps

| # | Task | User interaction | Drives |
|---|---|---|---|
| 1 | Open settings | Open *File › Settings… › Languages & Frameworks › Flutter* | `ShowSettings` action, then select the `Flutter` configurable (`probe` for the settings tree locator) |
| 2 | Change path | In *Flutter SDK path*, replace SDK A's path with SDK B's path | type into the SDK path field (`probe` for the field locator; it is a `ComboBox` with an editable text field) |
| 3 | Apply | **(trigger)** Click *Apply* | click the dialog's `Apply` button — **inside the freeze watch** (`assertNoFreeze`), so the click is issued from a worker thread while thread dumps are taken |
| 4 | Continue | Click *OK* to close Settings and go back to the editor | `OK` button |

## Expected outcome

*Apply* returns within a few seconds; the page shows SDK B's path and version;
the IDE stays responsive. After *OK*, the project uses SDK B (the Flutter
settings page, reopened, shows SDK B).

**Requirements (mandatory for a freeze bug):** with SDK B's tool taking 40 s
to answer, the Event Dispatch Thread (`AWT-EventQueue-0`) must not be parked in
`io.flutter.sdk.FlutterSettingsConfigurable` (any method) on a
`java.util.concurrent.Semaphore` for 5 s or more after *Apply*; *Apply* must
complete within 60 s regardless of the tool's latency, and the version text may
fill in later (within 120 s). The report says the freeze is permanent and
100% reproducible on the reporter's machine.

## Oracle

- **O1 — Pre-state** (before step 3):
  - The Flutter settings page is open and its *Flutter SDK path* field shows SDK B's path (typed in step 2) while the project's persisted SDK is still SDK A.
  - SDK B is a valid SDK on disk (`bin/flutter` exists).
- **O2 — Attribution / freeze watch** (step 3 runs inside it):
  - The *Apply* click returns within 60 s, and no two thread dumps 5 s apart show `AWT-EventQueue-0` in a frame matching `io\.flutter\.sdk\.FlutterSettingsConfigurable.*` together with `java\.util\.concurrent\.Semaphore` (the report's frame). A confirmed match is the bug (`FREEZE`); it is also the attribution, since the blocked frame is our class.
- **O3 — Positive postconditions:**
  - After step 4 the Settings dialog is closed and the editor is usable (a Driver UI call completes).
  - The project's Flutter SDK path is now SDK B: the settings page, reopened, shows SDK B's path and, once the slow tool has answered (within 120 s), a version text that is not empty and not an error.
- **O4 — Negative / analysis postconditions:**
  - No "Cannot …" / error balloon about the SDK after *Apply*.
  - No `SEVERE` `idea.log` entries with `io.flutter` frames (harness, green runs).
  - No leaked `flutter`/`dart` processes from the version lookup (harness).

## Test level

`ui` — `ExistingProjectUITest` subclass, `@Tag("agent-generated")`.

## Certification plan

- **Red build:** `HEAD` with the fix reverted by the runner (closed issue).
  Expected failure: `O2` as a **confirmed freeze** (`failurePhase: FREEZE`,
  `freeze.confirmed: true`, frame in `FlutterSettingsConfigurable` on a
  `Semaphore`), after steps 1–2 and `O1` complete. If the red run instead
  trips `O1`, the pre-state (two valid SDKs, page open) is wrong; if *Apply*
  times out without the frame, the freeze is unconfirmed and the run is not a red.
- **Green build:** `HEAD`, `N_green = 3`.
- **N_red:** 3 (freeze bug; the report says 100%, but threading bugs are
  certified with three reds).
- **IDE:** 262 first; fall back to 261.x if the reverted build does not freeze
  on 262 (then pin it in Fixture and say so in the catalog).
