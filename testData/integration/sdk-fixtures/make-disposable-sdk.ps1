# Makes a throwaway Flutter SDK for tests that are allowed to change their SDK (the #7668 Flutter Upgrade spec).
#
#   pwsh testData/integration/sdk-fixtures/make-disposable-sdk.ps1 -Source C:\path\to\flutter [-Name upgrade-7668]
#
# Clones -Source (git clone --local: hard-linked objects, same commit), copies its bin/cache so no engine artifacts
# have to be downloaded, writes the `.disposable-sdk` marker the test checks for, and runs `flutter --version` once so
# the tool snapshot is built before the IDE starts. Prints the SDK path to pass as FLUTTER_SDK.
param(
  [Parameter(Mandatory = $true)][string]$Source,
  [string]$Name = "upgrade-7668",
  [switch]$Force
)
$ErrorActionPreference = "Stop"

$root = Join-Path $env:USERPROFILE ".cache\flutter-intellij-ui-tests\flutter-sdks"
$dest = Join-Path $root $Name
if (-not (Test-Path (Join-Path $Source "bin\flutter.bat"))) { throw "$Source is not a Flutter SDK (no bin\flutter.bat)" }

if (Test-Path $dest) {
  if (-not $Force) { throw "$dest exists; pass -Force to recreate it" }
  if (-not (Test-Path (Join-Path $dest ".disposable-sdk"))) { throw "$dest has no .disposable-sdk marker; refusing to delete it" }
  Remove-Item $dest -Recurse -Force
}
New-Item -ItemType Directory -Force $root | Out-Null

Write-Host "Cloning $Source -> $dest"
git clone --quiet --local $Source $dest
if ($LASTEXITCODE -ne 0) { throw "git clone failed" }

# flutter.version.json caches the SDK's own path; leave it out so the clone reports its own location.
Write-Host "Copying bin\cache (without old Dart SDKs, lock files, and the cached version file)"
robocopy (Join-Path $Source "bin\cache") (Join-Path $dest "bin\cache") /E /NFL /NDL /NJH /NJS /NP `
  /XD dart-sdk.old* /XF lockfile flutter.bat.lock flutter.version.json | Out-Null
if ($LASTEXITCODE -ge 8) { throw "robocopy failed with $LASTEXITCODE" }

Set-Content (Join-Path $dest ".disposable-sdk") "Throwaway Flutter SDK made by make-disposable-sdk.ps1 from $Source. Tests may change or delete it."

Write-Host "Running flutter --version once (builds the tool snapshot if needed)"
& (Join-Path $dest "bin\flutter.bat") --version
if ($LASTEXITCODE -ne 0) { throw "flutter --version failed in $dest" }

$engine = Get-Content (Join-Path $dest "bin\cache\engine.stamp")
$dartStamp = Get-Content (Join-Path $dest "bin\cache\engine-dart-sdk.stamp")
if ($engine -ne $dartStamp) { throw "engine-dart-sdk.stamp ($dartStamp) != engine.stamp ($engine) after flutter --version" }

Write-Host ""
Write-Host "FLUTTER_SDK=$dest"
