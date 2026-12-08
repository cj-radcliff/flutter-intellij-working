# SDK fixtures

Scripts that build a Flutter SDK for a UI test that needs a specific SDK state. The SDKs live in
`%USERPROFILE%\.cache\flutter-intellij-ui-tests\flutter-sdks\` (`~/.cache/...` elsewhere), outside any git work
tree. If they were inside this repository, `git rev-parse` in the plugin would find this repository instead
(see `testSrc/integration/specs/FINDINGS.md`).

| Script | Makes | Used by |
|---|---|---|
| `make-disposable-sdk.ps1` | A throwaway clone of a Flutter SDK, with its `bin/cache`, and a `.disposable-sdk` marker. Tests that change their SDK refuse to run without the marker | `specs/flutter-upgrade-replaces-dart-sdk.md` (`FlutterUpgradeReplacesDartSdkUITest`, issue #7668) |
