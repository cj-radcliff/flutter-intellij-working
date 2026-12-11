#!/usr/bin/env python3
"""Windows counterpart of launch-ide.sh: launch the IDE the UI tests use, by hand, with a chosen Flutter plugin build,
in a private sandbox, and PROVE from the running IDE's own log which build it loaded. For witness mode of
agent-testing-run-integration-test on Windows, where launch-ide.sh (idea.sh, setsid) can't run.

Usage:
  python tool/agent-testing/launch-ide-windows.py --label <word> --plugin-zip <Flutter.zip> --ide-version <build>
         [--project <dir>] [--open] [--dart-version <v>] [--lsp4ij-version <v>] [--sandbox-root <dir>] [--fresh]
  python tool/agent-testing/launch-ide-windows.py report <sandbox-dir> [--grep <regex>]

Guarantees, same as launch-ide.sh (or it exits 1 and kills the IDE):
  1. The IDE's config/system/plugins/log paths are the sandbox's. Starter leaves <ide-home>.vmoptions next to the IDE
     with -Didea.*.path pointing at the LAST TEST's sandbox; we pass our own file through IDEA_VM_OPTIONS and check
     the JVM options the IDE logs (paths and a sentinel property).
  2. The plugins dir holds exactly the given Flutter zip (main jar sha256 checked against the installed one), the
     chosen Dart and LSP4IJ versions, nothing else.
  3. idea.log's "Loaded custom plugins" line names the Flutter version the zip carries and the chosen Dart version.
  4. No other instance of this IDE is running.
--open passes --project to the IDE so it opens on start (launch-ide.sh only prints it).
"""
import argparse, datetime, hashlib, io, json, os, re, shutil, subprocess, sys, time, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = Path(subprocess.check_output(["git", "-C", str(HERE), "rev-parse", "--show-toplevel"], text=True).strip())
CACHE = REPO / "build" / "out" / "ide-tests" / "cache"


def log(msg): print(f"[launch-ide] {msg}", file=sys.stderr, flush=True)


def die(msg):
    log(f"ERROR: {msg}")
    sys.exit(1)


def sha256_bytes(b): return hashlib.sha256(b).hexdigest()


def sha256_file(p): return sha256_bytes(Path(p).read_bytes())


def ps(command):
    return subprocess.run(["powershell", "-NoProfile", "-Command", command], capture_output=True, text=True).stdout


def ide_processes(ide_home):
    out = ps("Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -like '%s*' } | "
             "ForEach-Object { $_.ProcessId }" % str(ide_home).replace("'", "''"))
    return [int(x) for x in out.split() if x.strip().isdigit()]


def report(sb, grep=None):
    sb = Path(sb)
    idea_log = sb / "log" / "idea.log"
    if not idea_log.exists(): die(f"no idea.log in {sb / 'log'}")
    lines = idea_log.read_text(encoding="utf-8", errors="replace").splitlines()
    print("== manifest")
    print((sb / "manifest.json").read_text() if (sb / "manifest.json").exists() else "(none)")
    print("\n== identity lines from idea.log")
    for i, l in enumerate(lines, 1):
        if "IDE: IntelliJ" in l or "Loaded custom plugins" in l or "agent.testing.label" in l:
            print(f"{i}:{l[:220]}")
    severe = sum(" SEVERE - " in l for l in lines)
    frames = sum(l.strip().startswith("at io.flutter") for l in lines)
    print(f"\n== SEVERE entries: {severe}; stack frames in io.flutter: {frames}")
    if grep:
        print(f"\n== lines matching /{grep}/")
        for i, l in [(i, l) for i, l in enumerate(lines, 1) if re.search(grep, l)][-40:]:
            print(f"{i}:{l[:220]}")


def newest_cached(name):
    found = [d.name for d in (CACHE / "plugins").iterdir() if (d / name).exists()] if (CACHE / "plugins").exists() else []
    key = lambda v: [int(x) if x.isdigit() else x for x in re.split(r"[.-]", v)]
    return sorted(found, key=key)[-1] if found else None


def main():
    if len(sys.argv) > 1 and sys.argv[1] == "report":
        ap = argparse.ArgumentParser()
        ap.add_argument("cmd"); ap.add_argument("sandbox"); ap.add_argument("--grep")
        a = ap.parse_args()
        report(a.sandbox, a.grep)
        return

    ap = argparse.ArgumentParser()
    ap.add_argument("--label", required=True)
    ap.add_argument("--plugin-zip", required=True)
    ap.add_argument("--ide-version", required=True)
    ap.add_argument("--project")
    ap.add_argument("--open", action="store_true")
    ap.add_argument("--dart-version", default=os.environ.get("DART_PLUGIN_VERSION"))
    ap.add_argument("--lsp4ij-version", default=os.environ.get("LSP4IJ_PLUGIN_VERSION"))
    ap.add_argument("--sandbox-root", default=str(Path(os.environ.get("TEMP", "C:/tmp")) / "agent-testing" / "manual"))
    ap.add_argument("--fresh", action="store_true")
    ap.add_argument("--wait", action="store_true", help="stay alive until the IDE exits, then print the report "
                    "(needed when the caller kills its children on exit, e.g. an agent's command runner)")
    a = ap.parse_args()

    if not re.fullmatch(r"[A-Za-z0-9._-]+", a.label): die("--label must be a single word")
    zip_path = Path(a.plugin_zip).resolve()
    if not zip_path.exists(): die(f"no plugin zip at {zip_path}")
    project = Path(a.project).resolve() if a.project else None
    if a.open and not project: die("--open needs --project")

    ide = CACHE / "builds" / f"IU-{a.ide_version}"
    exe = ide / "bin" / "idea64.exe"
    if not exe.exists(): die(f"IDE build {a.ide_version} is not in Starter's cache ({ide}). Run any UI test once with -Pide.version={a.ide_version}.")

    dart_version = a.dart_version or newest_cached("Dart.zip")
    lsp4ij_version = a.lsp4ij_version or newest_cached("com-redhat-devtools-lsp4ij.zip")
    dart_zip = CACHE / "plugins" / str(dart_version) / "Dart.zip"
    lsp4ij_zip = CACHE / "plugins" / str(lsp4ij_version) / "com-redhat-devtools-lsp4ij.zip"
    if not dart_zip.exists(): die(f"Dart {dart_version} is not in Starter's cache ({CACHE / 'plugins'})")
    if not lsp4ij_zip.exists(): die(f"LSP4IJ {lsp4ij_version} is not in Starter's cache")

    running = ide_processes(ide)
    if running: die(f"an IDE from {ide} is already running (pids {running}). Close it first.")

    sb = Path(a.sandbox_root) / f"IU-{a.ide_version}-{a.label}"
    if a.fresh and sb.exists(): shutil.rmtree(sb)
    for d in ("config", "system", "log", "reports"): (sb / d).mkdir(parents=True, exist_ok=True)
    if (sb / "plugins").exists(): shutil.rmtree(sb / "plugins")
    (sb / "plugins").mkdir()
    for z in (zip_path, dart_zip, lsp4ij_zip):
        with zipfile.ZipFile(z) as zf: zf.extractall(sb / "plugins")

    with zipfile.ZipFile(zip_path) as zf:
        entries = [n for n in zf.namelist() if re.fullmatch(r"[^/]+/lib/flutter-intellij[^/]*\.jar", n) and "searchableOptions" not in n]
        if not entries: die("no flutter-intellij jar in the zip")
        zip_jar_sha = sha256_bytes(zf.read(entries[0]))
    installed_jar = sb / "plugins" / entries[0]
    installed_jar_sha = sha256_file(installed_jar)
    if zip_jar_sha != installed_jar_sha: die("installed jar sha256 differs from the zip's")
    expected_version = subprocess.check_output([sys.executable, str(HERE / "stamp_plugin_version.py"), str(zip_path), "--show"], text=True).strip()
    zip_sha = sha256_file(zip_path)

    base = [l for l in (ide / "bin" / "idea64.exe.vmoptions").read_text().splitlines() if l.strip() and not l.startswith("-Didea.")]
    ours = [
        f"-Didea.config.path={sb / 'config'}", f"-Didea.system.path={sb / 'system'}",
        f"-Didea.plugins.path={sb / 'plugins'}", f"-Didea.log.path={sb / 'log'}",
        f"-XX:ErrorFile={sb / 'log' / 'java_error_%p.log'}", f"-XX:HeapDumpPath={sb / 'log' / 'heap-dump.hprof'}",
        "-Dij.load.shell.env=false", "-Dide.instant.shutdown=false", "-Dfeature.usage.event.log.send.on.ide.close=false",
        "-Dvcs.log.index.enable=false", "-Dide.slow.operations.assertion=false", "-Didea.local.statistics.without.report=true",
        "-Didea.updates.url=http://127.0.0.1", "-Dide.enable.notification.trace.data.sharing=false",
        "-Didea.trust.all.projects=true", "-Djb.consents.confirmation.enabled=false",
        "-Djb.privacy.policy.text=<!--999.999-->", "-Djb.privacy.policy.ai.assistant.text=<!--999.999-->",
        "-Dide.show.tips.on.startup.default.value=false", "-Dplatform.feedback=false", "-Dcsat.survey.enabled=false",
        "-Deditor.ux.survey.enabled=false", "-Dshared.indexes.download.auto.consent=true", "-Dide.experimental.ui=true",
        "-Dide.open.project.at.startup=false", "-Dmarketplace.eula.reviewed.and.accepted=true",
        "-Dwriterside.eula.reviewed.and.accepted=true", "-Dide.newUsersOnboarding=false", "-Dfreeze.reporter.profiling=false",
        "-Didea.fatal.error.notification=true", "-Didea.is.integration.test=true", f"-Dagent.testing.label={a.label}",
    ]
    vm = sb / "idea64.vmoptions"
    vm.write_text("\n".join(base + ours) + "\n")

    idea_log = sb / "log" / "idea.log"
    idea_log.write_text("")
    env = dict(os.environ)
    env["IDEA_VM_OPTIONS"] = str(vm)
    env.pop("IDEA_PROPERTIES", None)
    args = [str(exe)] + ([str(project)] if a.open else [])
    log(f"launching IDE {a.ide_version}, label '{a.label}', plugin {zip_path.name} (version {expected_version}, jar sha256 {installed_jar_sha[:12]}...)")
    flags = subprocess.DETACHED_PROCESS | subprocess.CREATE_NEW_PROCESS_GROUP
    proc = subprocess.Popen(args, env=env, creationflags=flags, stdout=open(sb / "launch.out", "w"), stderr=subprocess.STDOUT)

    deadline = time.time() + 180
    text = ""
    while time.time() < deadline:
        text = idea_log.read_text(encoding="utf-8", errors="replace") if idea_log.exists() else ""
        if "Loaded custom plugins" in text: break
        time.sleep(2)

    fail = []
    norm = lambda s: s.replace("\\", "/").lower()
    jvm_lines = [l for l in text.splitlines() if "JVM options" in l or "agent.testing.label" in l]
    jvm = norm(" ".join(jvm_lines))
    if f"-dagent.testing.label={a.label.lower()}" not in jvm:
        fail.append(f"sentinel -Dagent.testing.label={a.label} missing from the JVM options the IDE logged: our vmoptions were not read")
    for key in ("plugins", "config"):
        if norm(f"-Didea.{key}.path={sb / key}") not in jvm:
            fail.append(f"idea.{key}.path in the logged JVM options is not {sb / key}")
    loaded = ([l for l in text.splitlines() if "Loaded custom plugins" in l] or [""])[-1]
    if not loaded: fail.append(f"no 'Loaded custom plugins' line within 180 s (IDE died? see {sb / 'launch.out'})")
    elif f"Flutter ({expected_version})" not in loaded: fail.append(f"IDE loaded '{loaded[-200:]}', expected 'Flutter ({expected_version})'")
    elif f"Dart ({dart_version})" not in loaded: fail.append(f"Dart ({dart_version}) not in the loaded plugins")
    m = re.search(r"Problems found loading plugins(.{0,3000})", text, re.S)
    if m and re.search(r"flutter|dart|lsp4ij", m.group(1), re.I):
        fail.append("plugin loading problems for our plugins in idea.log")

    pids = ide_processes(ide)
    manifest = {
        "label": a.label, "ide": f"IU-{a.ide_version}", "ideHome": str(ide), "pluginZip": str(zip_path),
        "pluginZipSha256": zip_sha, "pluginJarSha256": installed_jar_sha, "pluginVersion": expected_version,
        "dartVersion": dart_version, "lsp4ijVersion": lsp4ij_version, "project": str(project) if project else "",
        "opened": a.open, "sandbox": str(sb), "ideaLog": str(idea_log),
        "launchedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "pids": pids, "verified": not fail, "failures": fail,
    }
    (sb / "manifest.json").write_text(json.dumps(manifest, indent=2))

    if fail:
        log(f"VERIFICATION FAILED; killing the IDE (pids {pids})")
        for f in fail: log(f"  - {f}")
        for pid in pids: subprocess.run(["taskkill", "/F", "/T", "/PID", str(pid)], capture_output=True)
        sys.exit(1)

    print(f"""
============================== VERIFIED ==============================
 Label:    {a.label}
 IDE:      IU-{a.ide_version}
 Flutter:  {expected_version}   (jar sha256 {installed_jar_sha})
           from {zip_path}
 Dart:     {dart_version}   LSP4IJ: {lsp4ij_version}
 Sandbox:  {sb}
 Log:      {idea_log}
 Project:  {project or '(none given)'}{'   (opened on start)' if a.open else ''}
 Manifest: {sb / 'manifest.json'}
 Afterwards: python {Path(__file__).name} report {sb} [--grep '<regex>']
======================================================================""", file=sys.stderr, flush=True)

    if a.wait:
        log(f"waiting for the IDE to exit (pids {pids})")
        while ide_processes(ide):
            time.sleep(3)
        report(sb)


if __name__ == "__main__":
    main()
