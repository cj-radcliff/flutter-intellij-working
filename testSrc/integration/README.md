# Integration Tests

> **Note:** The tests in this directory are **experimental**.

## Current Status

- **No CI Integration:** These integration tests do not currently run in our Continuous Integration (CI) environment. `tool/github.sh` has an `INTEGRATION_BOT` branch, but the GitHub presubmit matrix does not include it.
- **Brittle & Environment-Dependent:** While these tests executed successfully on the creator's local setup when written, steps have not been taken to ensure reproducibility across different systems. Additionally, they are not routinely checked or maintained to confirm they still pass.
- **Manual Execution:** They can be run manually, but execution results may vary or fail depending on local configuration.

## Running

Run `./gradlew integration`. This directory is the `integration` source set in [`build.gradle.kts`](../../build.gradle.kts), and the tests use the [IntelliJ IDE Starter](https://github.com/JetBrains/intellij-ide-starter) framework with JUnit 5. The `integration` task runs them one at a time (`maxParallelForks = 1`) with a 1g–4g heap, against the plugin zip built by `buildPlugin`.

## Contents

All files are under `io/flutter/integrationTest/`:

- [`Setup.kt`](io/flutter/integrationTest/Setup.kt): Configures the IDE Starter test context: paths, plugin installation, VM options, and OS-specific settings.
- [`FlutterIdeUITest.kt`](io/flutter/integrationTest/FlutterIdeUITest.kt): Base class for every certified UI test (plugin-loaded gate, `step`/`assertOracle`/`probe`, `run-result.json`, `idea.log` gate, and leaked-process check).
- [`ExistingProjectUITest.kt`](io/flutter/integrationTest/ExistingProjectUITest.kt): Base class for UI tests against IntelliJ IDEA 2026.2 opened on an existing Flutter project created with `flutter create`.
- [`HarnessSelfCheckUITest.kt`](io/flutter/integrationTest/HarnessSelfCheckUITest.kt): Commented smoke test for quickstart step 0.
- [`NewProjectUITest.kt`](io/flutter/integrationTest/NewProjectUITest.kt): Legacy UI test for the new Flutter project flow (predates `FlutterIdeUITest`).
- [`DeepLinksToolWindowTest.kt`](io/flutter/integrationTest/DeepLinksToolWindowTest.kt): UI test for the Deep Links tool window.
- [`vmService/VmServiceTest.kt`](io/flutter/integrationTest/vmService/VmServiceTest.kt): Launches a `flutter test` process and exchanges VM Service messages with it over WebSocket.
- [`utils/NewProject.kt`](io/flutter/integrationTest/utils/NewProject.kt): Helpers for creating new projects in UI tests.
- [`utils/Platform.kt`](io/flutter/integrationTest/utils/Platform.kt): Cross-platform paths, display modes, SDK executables, and retry-based project cleanup for Linux, macOS, and Windows.
- [`utils/WalkthroughSteps.kt`](io/flutter/integrationTest/utils/WalkthroughSteps.kt): Step markers for test walkthrough recordings.

## Guidance & Strategy

- **Do Not Rely on These Tests:** Do not depend on these integration tests to verify plugin functionality or test for regressions.
- **Ongoing Evaluation:** We are currently evaluating:
  - The overall reliability and stability of the integration testing framework.
  - How effectively we can maintain these tests over time.
  - How best to incorporate integration testing into our overall plugin maintenance and testing strategy.

## Running the Tests Yourself

The UI tests start a real IntelliJ IDEA (downloaded on first run into `build/out/ide-tests/`) with your locally
built Flutter plugin, and drive it with the IntelliJ IDE Starter / Driver framework: they click, type, and read the
UI like a user would.

### Prerequisites

- Linux, Windows, or macOS, with a Flutter SDK. Point `FLUTTER_SDK` at it (for example
  `export FLUTTER_SDK=~/develop/flutter`, or `$env:FLUTTER_SDK = "C:\path\to\flutter"` in PowerShell).
- For recordings (optional, **Linux only**): `xvfb`, `xserver-xephyr`, `x11-utils`, `xauth`, `imagemagick`, and `python3`.
- About 2 GB of disk for the first IDE download.

### Run one test

From the repository root, on Linux:

```bash
unset DISPLAY WAYLAND_DISPLAY
./gradlew --no-daemon integration --tests io.flutter.integrationTest.<TestClass>
```

On Windows (PowerShell):

```powershell
.\gradlew.bat --no-daemon integration --tests io.flutter.integrationTest.<TestClass>
```

On macOS, run the same `./gradlew` command as on Linux, without the `unset` line.

- **Why `unset DISPLAY WAYLAND_DISPLAY` (Linux):** IDE Starter then runs the IDE on a hidden virtual display (Xvfb).
  On a Wayland desktop, synthetic `java.awt.Robot` input goes through the `xdg-desktop-portal` `RemoteDesktop`
  interface (`-Dawt.robot.screenshotMethod=dbusRemoteDesktop`), which prompts once for permission and moves your real
  pointer; unsetting `DISPLAY` and `WAYLAND_DISPLAY` keeps tests isolated on Xvfb.
- **Windows and macOS have no hidden display:** the IDE opens on your desktop. Keep the desktop unlocked and don't
  click or type in the IDE while the test runs.
- **Why `--no-daemon`:** a running Gradle daemon keeps the environment it started with, so the test might not see
  `FLUTTER_SDK` or the display settings above.
- A run takes about 2 to 3 minutes once the IDE is downloaded. The test result is in
  `build/reports/tests/integration/index.html`, and the IDE's own log is in
  `build/out/ide-tests/tests/<IDE build>/<TestName>/log/idea.log`.
- On Windows, test projects are created under `%USERPROFILE%\ft` (a short path, to stay under the 260-character path
  limit).

### Watch a test, or record it as a walkthrough

Recording walkthroughs is supported on **Linux only**, so record on a Linux machine even if you develop on Windows
or macOS. On Windows and macOS you can still watch a test, because it runs on your desktop.

To see what a test does, use the walkthrough recorder. It runs the test on its own display and saves a step-by-step
screenshot walkthrough (a single self-contained HTML page) to `~/walkthroughs/`:

```bash
# Watch it live: a window opens on your desktop with the IDE inside (don't click in it while it runs)
.agents/skills/record-test-walkthrough/scripts/record_walkthrough.sh --mode visible --size 1600x900 \
  --test io.flutter.integrationTest.<TestClass>

# Or record it without showing anything on screen
.agents/skills/record-test-walkthrough/scripts/record_walkthrough.sh \
  --test io.flutter.integrationTest.<TestClass>

# Pass extra Gradle flags (for example -Pide.version) after `--` instead of `--test` (do not combine both)
.agents/skills/record-test-walkthrough/scripts/record_walkthrough.sh -- \
  ./gradlew --no-daemon integration --tests io.flutter.integrationTest.<TestClass> -Pide.version=262.10968.63

# Browse all recorded walkthroughs
xdg-open ~/walkthroughs/index.html
```

Run the recorder with `--help` for all options. For full details, see
[`.agents/skills/record-test-walkthrough/SKILL.md`](../../.agents/skills/record-test-walkthrough/SKILL.md).

### Useful environment variables

| Variable | Effect |
|---|---|
| `FLUTTER_SDK` | Flutter SDK used by the tests (required) |
| `DART_PLUGIN_VERSION=<v>` or `latest` | Install exactly this Dart plugin version (or the newest one compatible with the IDE build). Rarely needed: without it the harness uses `dartPluginVersion` from `gradle.properties`, or the newest compatible version if the IDE build can't load that. Don't leave it exported; an incompatible version fails the run before the IDE starts |
| `KEEP_TEST_PROJECT=true` | Keep the test's Flutter project instead of deleting it afterwards |
| `KEEP_IDE_OPEN_MINUTES=<n>` | Leave the IDE running for `n` minutes after the test, for inspection |
| `FLUTTER_UI_TEST_WITHOUT_PLUGIN=true` | Install no Flutter plugin: the control run in which every UI test must fail on its own checks |
| `AGENT_TESTING_MODE=red` | Record `idea.log` errors and leaked processes instead of failing on them (used when certifying against a deliberately broken build) |
| `DART_PLUGIN_ZIP=<zip>` | Install a locally built Dart plugin instead of the Marketplace version (checked against the IDE build like `DART_PLUGIN_VERSION`) |

Gradle properties: `-Pflutter.plugin.zip=<zip>` runs the tests against that plugin build instead of the one
`buildPlugin` just made; `-Pide.version=<build>` pins the IDE build (for example `262.10968.63`). Each run writes
`build/agent-testing/run-result.json` with the outcome of every `step` and `assertOracle` block, the Dart plugin it
installed and why, and how long each harness phase took (`timings`). The same timings are printed as `[timing]` lines
in the test output, with a summary at the end; read those first when a run is slow. See
`.agents/skills/ui-test-reference/SKILL.md` for the harness and
`.agents/design-docs/agent-integration-testing.md` for how tests are certified.

### If something goes wrong

- **IntelliJ shows its license screen and the test hangs.** IntelliJ's licensing isn't deterministic. Start the same
  IntelliJ version yourself (`./gradlew runTarget -Pide=Ultimate -PideV=2026.2.3`), sign in and start the trial,
  activate a license, or choose the free option, then run the test again.
- **The test can't find the Flutter SDK.** Check that `FLUTTER_SDK` is exported in the same shell, and use `--no-daemon`.
- **Nothing happens in the IDE window.** You're probably running against a display that blocks synthetic input;
  `unset DISPLAY WAYLAND_DISPLAY` on Linux to run under Xvfb.

## Agent-driven tests: quickstart

The tests under `specs/` are produced and certified by an AI agent following the skills in
`.agents/skills/agent-testing-*`. Each one comes with a one-page **spec** (what the user does, what must be true
afterwards) and proof that the test **fails on a deliberately broken plugin and passes on the real one**. This section
is the 15-minute path from a clean checkout to seeing that proof, and then to adding a test of your own.

### 0. Check the harness on your machine (3 minutes)

```bash
export FLUTTER_SDK=~/develop/flutter      # your Flutter SDK
unset DISPLAY WAYLAND_DISPLAY             # Linux only
./gradlew --no-daemon integration --tests io.flutter.integrationTest.HarnessSelfCheckUITest
python3 .agents/skills/agent-testing-run-integration-test/scripts/parse_run_result.py build/agent-testing/run-result.json --expect green
```

The last line must print `VALID-GREEN`. If it doesn't, nothing else here means anything yet: fix the environment
first (see "If something goes wrong" above). The self-check is also the best first test to *read*: it is commented
line by line.

### 1. See a certified test go red and green (about 25 minutes, mostly waiting)

Take `OpenProjectWithoutIdeaDirUITest` (spec: [`specs/open-project-without-idea-dir.md`](specs/open-project-without-idea-dir.md),
flutter/flutter-intellij#8845). Build the plugin **without the fix** in a throwaway worktree, run the test against it,
then against the real plugin:

```bash
ZIP=$(tool/agent-testing/build-broken-plugin.sh --repo flutter --revert e965bb8d9 \
      --patch testSrc/integration/specs/red-builds/open-project-without-idea-dir.import.patch)   # prints the zip path; ~3 min
DART_PLUGIN_VERSION=506.1.0 AGENT_TESTING_MODE=red ./gradlew --no-daemon integration \
  --tests io.flutter.integrationTest.OpenProjectWithoutIdeaDirUITest -Pide.version=252.28238.7 -Pflutter.plugin.zip="$ZIP"
python3 .agents/skills/agent-testing-run-integration-test/scripts/parse_run_result.py build/agent-testing/run-result.json --expect red --expect-oracle O2
#   -> VALID-RED ... phase=ORACLE id=O2   (the welcome screen stayed; the plugin version is stamped "-broken-")
DART_PLUGIN_VERSION=506.1.0 ./gradlew --no-daemon integration \
  --tests io.flutter.integrationTest.OpenProjectWithoutIdeaDirUITest -Pide.version=252.28238.7
python3 .agents/skills/agent-testing-run-integration-test/scripts/parse_run_result.py build/agent-testing/run-result.json --expect green
#   -> VALID-GREEN
```

(The `--patch` restores one import the reverted code needs; the spec's certification plan names it. `252.28238.7` is
IntelliJ IDEA 2025.2, the build in the bug report; on 2026.2 the bug doesn't reproduce, which is
why the spec pins it. `DART_PLUGIN_VERSION=506.1.0` is the last Dart plugin that runs on 2025.2.) The script, not a
person reading logs, decides what counts as red: the plugin must be the broken one, every step before the trigger
must have passed, and the failure must be an assertion in the oracle part the spec names.

To watch the two runs yourself instead of trusting the script, add `--mode visible` to the walkthrough recorder
(see "Watch a test, or record it as a walkthrough" above) around either command; a window opens on your desktop with the IDE inside
while the test drives it. To drive the same builds **by hand**, use the launcher:

```bash
tool/agent-testing/launch-ide.sh --label broken --ide-version 252.28238.7 --dart-version 506.1.0 \
  --plugin-zip "$ZIP" --project /tmp/some_flutter_app --delete-idea-dir
```

It opens the IDE on your desktop only after verifying, from the IDE's own log, that it loaded the build you asked for.

### 2. Add a test of your own: what to ask the agent

Give the agent one of these, and point it at the skills:

| You have | Say | Skill the agent follows | Output |
|---|---|---|---|
| A workflow in words ("open a project, run on Chrome, hot reload") | *write a spec for …* | `agent-testing-workflow-to-spec` | `specs/<name>.md`, or a rejection with the reason |
| A bug report | *write a spec for issue #N* | `agent-testing-bug-to-spec` | spec whose oracle says what should happen |
| A diff or PR | *add integration coverage for PR #N* | `agent-testing-change-to-spec` | spec(s) + a red-build strategy |
| A spec | *author the test for `specs/<name>.md`* | `agent-testing-author-integration-test` | a test class, one `assertOracle` block per oracle part |
| A test | *certify `<TestClass>`* | `agent-testing-run-integration-test` | red → green ×3, `run-result.json`s, an evidence report |

**The agent stops and waits for you eight times**: after the seam gate (CP1), with the spec (CP2) and the red-build
strategy (CP3), with the test before any run (CP4), to let you watch the test run and fail on the broken build (CP5), on any
non-mechanical repair (CP6), to let you watch it run and pass on the fixed build (CP7), and for sign-off (CP8). At each one it shows a short
card and waits for `approve`, `change: <what>`, or `stop`; you can ask questions first, and asking never advances it.
What to look for at each checkpoint is in [`specs/CHECKPOINTS.md`](specs/CHECKPOINTS.md). Every approval is recorded
in one place, the Approvals table of the evidence report, and a spec is only `certified` after your CP8.

Things the agent will do that are by design, not bugs: refuse workflows with no plugin code on the path (the
"seam gate"); refuse to weaken an oracle to get a green; stop and ask you before touching the `idea.log` allowlist;
park a test after three `mutant-survived` results instead of trying harder. Expect a certification to take 20–30
minutes of IDE time when nothing needs repair, plus your time at the checkpoints (a few minutes each; CP5 and CP7 are
the two where you drive the IDE yourself).

Where things are: catalog of Goals and their status in [`specs/README.md`](specs/README.md); things learned the hard
way in [`specs/FINDINGS.md`](specs/FINDINGS.md); the design in
[`.agents/design-docs/agent-integration-testing.md`](../../.agents/design-docs/agent-integration-testing.md); the
harness manual in `.agents/skills/ui-test-reference/SKILL.md`.
