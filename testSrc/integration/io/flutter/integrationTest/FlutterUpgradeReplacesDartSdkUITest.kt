/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */

package io.flutter.integrationTest

import com.intellij.driver.client.ProjectRef
import com.intellij.driver.client.Remote
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.ui
import io.flutter.integrationTest.utils.Platform
import io.flutter.integrationTest.utils.RunResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.minutes

/**
 * Run *Flutter Upgrade* from inside the IDE with a project open, and check that the upgrade replaces the SDK's cached
 * Dart SDK without file-lock errors (`Rename-Item ... being used by another process`), as it does from a terminal.
 *
 * Spec: `testSrc/integration/specs/flutter-upgrade-replaces-dart-sdk.md` (issue #7668; certified against the Dart-plugin
 * fix that stops running the Tooling Daemon and DevTools in the SDK directory).
 * Windows only. Changes its SDK, so it needs `FLUTTER_SDK` set to a throwaway SDK made by
 * `testData/integration/sdk-fixtures/make-disposable-sdk.ps1`.
 */
@Tag("agent-generated")
@EnabledOnOs(OS.WINDOWS)
class FlutterUpgradeReplacesDartSdkUITest : ExistingProjectUITest("upgrade_sdk_app") {

  private val sdk: Path = Platform.flutterSdk.toRealPath()
  private val cache: Path = sdk.resolve("bin").resolve("cache")
  private val dartSdk: Path = cache.resolve("dart-sdk")
  private val dartStamp: Path = cache.resolve("engine-dart-sdk.stamp")
  private val engineStamp: Path = cache.resolve("engine.stamp")

  private val lockSymptoms = listOf(
    "being used by another process",
    "Rename-Item",
    "Unable to update Dart SDK",
    "Input redirection is not supported",
  )

  @Test
  fun upgradeReplacesDartSdk() {
    // Never change an SDK that wasn't made to be changed. This is a precondition, not an oracle: failing here is SETUP.
    check(sdk.resolve(".disposable-sdk").exists()) {
      "FLUTTER_SDK ($sdk) has no .disposable-sdk marker. This test changes its SDK; make a throwaway one with " +
      "testData/integration/sdk-fixtures/make-disposable-sdk.ps1 and point FLUTTER_SDK at it."
    }

    startIdeOnProject()

    var consoleBefore = 0
    step("2 (fixture) The SDK on disk is now older than the engine it is about to upgrade to") {
      dartStamp.writeText("0000000000000000000000000000000000000000")
      inFrame { consoleBefore = consoleOffset() }
    }

    assertOracle("O1", "throwaway SDK is the project's SDK; dart-sdk present; Dart SDK stamp stale; no Dart SDK check in the console yet") {
      assertTrue(sdk.resolve(".disposable-sdk").exists(), "FLUTTER_SDK has no .disposable-sdk marker")
      val projectSdk = driver.utility(FlutterSdkStatics::class).getFlutterSdk(driver.singleProject())
      assertNotNull(projectSdk, "the plugin has no Flutter SDK for the project")
      assertEquals(sdk, Path.of(projectSdk!!.getHomePath()).toRealPath(), "the project's Flutter SDK is not FLUTTER_SDK")
      assertTrue(dartSdk.resolve("bin").resolve("dart.exe").exists(), "bin/cache/dart-sdk/bin/dart.exe is missing")
      assertNotEquals(engineStamp.readText().trim(), dartStamp.readText().trim(), "engine-dart-sdk.stamp is not stale")
      inFrame {
        assertFalse(consoleText().contains("Checking Dart SDK version"), "a Dart SDK check already ran before the upgrade")
      }
    }

    var confirmationShown = false
    step("3 Choose Tools > Flutter > Flutter Upgrade; if the IDE asks to confirm, choose Continue with upgrade", trigger = true) {
      // now = false: a build may show a modal confirmation first (PR #9092), and a synchronous call would block on it.
      invokeFlutterAction("flutter.upgrade", now = false)
      waitUntil("the upgrade to start, or a confirmation dialog to appear", timeout = 1.minutes) {
        val continueButton = driver.ui.xx("//div[@class='JButton' and contains(@visible_text, 'Continue with upgrade')]").list().firstOrNull()
        if (continueButton != null) {
          confirmationShown = true
          println("The IDE asked to confirm the upgrade; choosing 'Continue with upgrade'")
          continueButton.click()
          false
        }
        else {
          var text = ""
          inFrame { text = consoleText(sinceOffset = consoleBefore) }
          text.lowercase().contains("flutter.bat") && text.contains("upgrade")
        }
      }
    }

    var console = ""
    step("4 Watch the Messages tool window until the Dart SDK update finishes or fails") {
      waitUntil("the Dart SDK phase of flutter upgrade to finish or fail", timeout = 10.minutes) {
        inFrame { console = consoleText(sinceOffset = consoleBefore) }
        stampsMatch() || console.contains("Unable to update Dart SDK after") || processFinished(console)
      }
      // Let the rest of `flutter upgrade` end, so the IDE closes without a running flutter process. Not an oracle.
      runCatching {
        waitUntil("flutter upgrade to exit", timeout = 5.minutes) {
          inFrame { console = consoleText(sinceOffset = consoleBefore) }
          processFinished(console)
        }
      }.onFailure { println("flutter upgrade still running after 5 minutes; continuing") }
      recordDiagnostics(console, confirmationShown)
    }

    assertOracle("O2", "the console shows flutter.bat from the throwaway SDK running upgrade") {
      val bin = sdk.resolve("bin").toString().lowercase()
      val commandLine = console.lineSequence().firstOrNull { it.lowercase().contains("flutter.bat") && it.contains("upgrade") }
      assertNotNull(commandLine, "no flutter.bat ... upgrade command line in the Messages console:\n${console.take(2000)}")
      assertTrue(
        commandLine!!.lowercase().contains(bin) || commandLine.lowercase().contains(sdk.toString().lowercase()),
        "the upgrade command line doesn't run the throwaway SDK ($bin): $commandLine"
      )
    }

    assertOracle("O3", "Dart SDK replaced: stamp matches the engine again, dart.exe present, console moved past the Dart SDK check") {
      assertTrue(console.contains("Checking Dart SDK version"), "the console never showed 'Checking Dart SDK version'")
      assertTrue(dartSdk.resolve("bin").resolve("dart.exe").exists(), "bin/cache/dart-sdk/bin/dart.exe is missing after the upgrade")
      assertTrue(
        stampsMatch(),
        "engine-dart-sdk.stamp was not rewritten: the Dart SDK was not replaced. Console:\n${console.take(4000)}"
      )
    }

    assertOracle("O4", "no file-lock or Dart SDK update errors in the console") {
      val found = lockSymptoms.filter { console.contains(it) }
      assertTrue(found.isEmpty(), "the Messages console shows $found. Console:\n${console.take(4000)}")
    }
  }

  /** Renames `dart-sdk` away and back; returns null on success or the error. */
  private fun tryRename(): String? = runCatching {
    val moved = cache.resolve("dart-sdk.renameprobe")
    Files.move(dartSdk, moved)
    Files.move(moved, dartSdk)
  }.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" }

  private fun stampsMatch(): Boolean =
    runCatching { dartStamp.readText().trim() == engineStamp.readText().trim() }.getOrDefault(false)

  private fun processFinished(console: String): Boolean =
    Regex("Process finished with exit code -?\\d+").containsMatchIn(console)

  /**
   * Not an oracle: writes what held the SDK, for the report. Lists every process whose executable or command line is
   * under the SDK (with its parent), the `dart-sdk.old*` folders left behind, and whether the test itself can rename
   * `dart-sdk` now (renamed straight back).
   */
  private fun recordDiagnostics(console: String, confirmationShown: Boolean) {
    val out = RunResult.defaultPath().parent.resolve("diagnostics-7668")
    Files.createDirectories(out)
    Files.writeString(out.resolve("messages-console.txt"), console)
    val sdkLiteral = sdk.toString().replace("'", "''")
    val ps = """
      ${'$'}all = Get-CimInstance Win32_Process
      ${'$'}all | Where-Object { (${'$'}_.ExecutablePath -and ${'$'}_.ExecutablePath.StartsWith('$sdkLiteral', 'OrdinalIgnoreCase')) -or
                         (${'$'}_.CommandLine -and ${'$'}_.CommandLine.IndexOf('$sdkLiteral', [StringComparison]::OrdinalIgnoreCase) -ge 0) } |
        ForEach-Object { ${'$'}p = ${'$'}_; ${'$'}parent = ${'$'}all | Where-Object { ${'$'}_.ProcessId -eq ${'$'}p.ParentProcessId } | Select-Object -First 1
          "{0} (parent {1} {2}): {3}" -f ${'$'}p.ProcessId, ${'$'}p.ParentProcessId, ${'$'}parent.Name, ${'$'}p.CommandLine }
    """.trimIndent()
    val processes = runCatching {
      // -EncodedCommand: Windows argument parsing strips the double quotes from a -Command string.
      val encoded = java.util.Base64.getEncoder().encodeToString(ps.toByteArray(Charsets.UTF_16LE))
      val proc = ProcessBuilder("powershell", "-NoProfile", "-EncodedCommand", encoded).redirectErrorStream(true).start()
      val text = proc.inputStream.bufferedReader().readText()
      proc.waitFor(60, TimeUnit.SECONDS)
      text
    }.getOrElse { "could not list processes: ${it.message}" }
    val leftovers = runCatching { cache.listDirectoryEntries("dart-sdk.old*").joinToString { it.name } }.getOrDefault("?")
    val renameProbe = tryRename()?.let { "rename failed now: $it" } ?: "renamed and restored: nothing holds dart-sdk now"
    // Find the holder: the outcome is already fixed on disk (stamp, dart.exe), so stop the processes running from the SDK
    // one at a time, newest first, and retry the rename after each. Then fsnotifier (the IDE's file watcher).
    val bisect = StringBuilder()
    if (tryRename() != null) {
      val sdkPrefix = sdk.toString().lowercase()
      val candidates = ProcessHandle.allProcesses()
        .filter { p -> p.info().command().map { it.lowercase().startsWith(sdkPrefix) }.orElse(false) }
        .toList().sortedByDescending { it.info().startInstant().orElse(null) }
      val fsnotifier = ProcessHandle.current().descendants()
        .filter { p -> p.info().command().map { it.lowercase().endsWith("fsnotifier.exe") }.orElse(false) }.toList()
      for (p in candidates + fsnotifier) {
        val desc = "${p.pid()} ${p.info().command().orElse("?")} (parent ${p.parent().map { it.info().command().orElse("?") }.orElse("?")})"
        p.descendants().forEach { it.destroyForcibly() }
        p.destroyForcibly()
        runCatching { p.onExit().get(10, TimeUnit.SECONDS) }
        val after = tryRename()
        bisect.appendLine("stopped $desc -> ${after?.let { "still blocked" } ?: "RENAME WORKS: this process held dart-sdk"}")
        if (after == null) break
      }
      if (bisect.isEmpty()) bisect.appendLine("no processes under the SDK and no fsnotifier to stop")
      if (tryRename() != null) bisect.appendLine("still blocked after stopping all of them: the IDE process itself holds a handle under dart-sdk")
    }
    val report = buildString {
      appendLine("SDK: $sdk")
      appendLine("Confirmation dialog shown before the upgrade: $confirmationShown")
      appendLine("engine.stamp: ${runCatching { engineStamp.readText().trim() }.getOrDefault("?")}")
      appendLine("engine-dart-sdk.stamp: ${runCatching { dartStamp.readText().trim() }.getOrDefault("?")}")
      appendLine("dart-sdk.old* left behind: ${leftovers.ifEmpty { "none" }}")
      appendLine("Test-side rename of dart-sdk after the upgrade: $renameProbe")
      appendLine("Processes under the SDK:")
      appendLine(processes.ifBlank { "(none)" })
      appendLine("Lock-holder bisection:")
      appendLine(bisect.ifEmpty { "(not needed)" })
    }
    Files.writeString(out.resolve("report.txt"), report)
    println("Diagnostics for #7668 ($out):\n$report")
  }

  @Remote("io.flutter.sdk.FlutterSdk", plugin = "io.flutter")
  interface FlutterSdkStatics {
    fun getFlutterSdk(project: ProjectRef): FlutterSdkRef?
  }

  @Remote("io.flutter.sdk.FlutterSdk", plugin = "io.flutter")
  interface FlutterSdkRef {
    fun getHomePath(): String
  }
}
