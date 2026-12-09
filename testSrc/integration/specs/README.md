# Workflow spec catalog

One row per user **Goal** for the Flutter and Dart IntelliJ plugins. A Goal with
no spec is a coverage gap and is the input to `agent-testing-workflow-to-spec`.
The spec format is [`TEMPLATE.md`](TEMPLATE.md); the design is
[`agent-integration-testing.md`](../../../.agents/design-docs/agent-integration-testing.md).

| Goal | Tasks | Spec | Level | Status | Priority | Owner |
|---|---|---|---|---|---|---|
| Run an app and see an edit after hot reload | Launch, Edit, Reload, Stop | `hot-reload-applies-edit.md` | `ui` | certified 2026-11-12 (red: reload→restart fault at O3; green 3/3 on IU 262.10968.63, Linux) | P0 | plugin team |
| Create a new Flutter project from the wizard after backing out of another project type ([#9106](https://github.com/flutter/flutter-intellij/issues/9106)) | Open wizard, Pick another type, Cancel, Pick Flutter, Pick SDK, Create | `new-project-after-cancel.md` | `ui` | planned (MVP T2) | P0 | plugin team |
| Run a widget test whose name is not ASCII ([#7985](https://github.com/flutter/flutter-intellij/issues/7985)) | Open test, Run from gutter, Read result | `run-test-non-ascii-name.md` | `platform` | planned (MVP T3) | P1 | plugin team |
| Open an existing Flutter project that has no `.idea/` ([#8845](https://github.com/flutter/flutter-intellij/issues/8845)) | Open folder, Wait for indexing, Confirm Flutter module | `open-project-without-idea-dir.md` | `ui` | certified on IU 252.28238.7 (MVP T4; passes on 262 with either build) | P1 | plugin team |
| See an error in the editor after typing invalid Dart | Open file, Type invalid code, Read error | `invalid-dart-shows-error.md` | `ui` | planned (MVP T5, Dart plugin seam) | P1 | plugin team |
| Change the Flutter SDK path in Settings without freezing the IDE ([#9013](https://github.com/flutter/flutter-intellij/issues/9013)) | Open settings, Change path, Apply | `change-sdk-path-without-freeze.md` on branch `agent-testing/REVISIT-9013-freeze-test` | `ui` | **parked 2026-12-02**: green on HEAD, never red on the pre-fix build in nine runs (race-dependent freeze; see `FINDINGS.md` and the branch's `REVISIT-9013-freeze-test.md`) | P1 | plugin team |
| Open a project whose Flutter SDK path is invalid without freezing the IDE ([#9093](https://github.com/flutter/flutter-intellij/issues/9093)) | Open project, Wait | *none* (needs `invalid-sdk-path` overlay, freeze oracle; reported on Windows) | `ui` | gap | P2 | plugin team |
| Extract a Flutter widget with the Dart plugin's LSP code actions enabled ([#9202](https://github.com/flutter/flutter-intellij/pull/9202)) | Prepare, Select, Extract, Confirm | `extract-widget-via-lsp.md` | `ui` | authored-spec 2026-11-23 (MVP M2, `change-to-spec` path; test not written) | P2 | plugin team |
| Upgrade the Flutter SDK from inside the IDE on Windows ([#7668](https://github.com/flutter/flutter-intellij/issues/7668)) | Open project, Flutter Upgrade, Watch Messages | `flutter-upgrade-replaces-dart-sdk.md` | `ui` | **certified 2026-12-08 against a Dart-plugin fix** (IU 262.10968.63, Windows): red with Dart `upstream/main` 512.0.0 (fails at `O3`), green 3/3 with the working-directory fix (`dart-intellij-third-party` branch `fix/7668-dtd-devtools-cwd`), Flutter plugin held at `HEAD`. Cause: the Dart plugin starts `dart tooling-daemon` and `dart devtools` with the SDK as their working directory. PR [#9092](https://github.com/flutter/flutter-intellij/pull/9092) (warning dialog) is not a fix. Throwaway SDK fixture; Windows only | P2 | plugin team |
| Find text in the project with *Find in Files* (for example `MaterialApp` in `lib/main.dart`) | Open project, Find in Files, Read results | *rejected: ownership* (platform text search; no `io.flutter` or Dart-plugin code on the path. Nearest qualifying workflow: *Find Usages* of a Dart symbol, which goes through the Dart plugin's `DartServerFindUsagesHandlerFactory`) | — | rejected 2026-11-23 (MVP M1, gate check 2b) | — | — |

**Status values:** `planned` (spec being written), `authored` (test exists,
not certified), `certified` (red and green proven; see the evidence report),
`unvalidated-repro` (red proven on an open bug, no fix yet), `gap` (no spec),
`rejected: <reason>` (the seam gate said no; keep the row so the decision is
recorded), `parked: <reason>` (spec and test exist on a `REVISIT-*` branch;
certification stopped after repeated `mutant-survived`).

Findings from certification runs that are not test defects (platform behaviour, third-party bugs, environment traps): [`FINDINGS.md`](FINDINGS.md).
