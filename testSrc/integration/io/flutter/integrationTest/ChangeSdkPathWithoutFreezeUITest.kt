/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */

package io.flutter.integrationTest

import com.intellij.driver.sdk.invokeAction
import com.intellij.driver.sdk.ui.components.elements.JTreeUiComponent
import com.intellij.driver.sdk.ui.components.elements.tree
import com.intellij.driver.sdk.ui.components.UiComponent.Companion.waitFound
import com.intellij.driver.sdk.ui.components.elements.JTextFieldUI
import com.intellij.driver.sdk.ui.components.elements.button
import com.intellij.driver.sdk.ui.components.elements.dialog
import com.intellij.driver.sdk.ui.components.elements.textField
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.ui.xQuery
import com.intellij.openapi.util.SystemInfo
import io.flutter.integrationTest.utils.Platform
import io.flutter.integrationTest.utils.SecondFlutterSdk
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/**
 * Spec: `testSrc/integration/specs/change-sdk-path-without-freeze.md` (flutter/flutter-intellij#9013, MVP T2).
 *
 * Switches the project's Flutter SDK path on the Flutter settings page from SDK A (`FLUTTER_SDK`) to SDK B
 * ([SecondFlutterSdk]) and clicks Apply inside the freeze watch: the report's bug parked the EDT on a `Semaphore`
 * inside `FlutterSettingsConfigurable`, so the oracle for the trigger is [assertNoFreeze] with that frame.
 */
@Tag("agent-generated")
class ChangeSdkPathWithoutFreezeUITest : ExistingProjectUITest("sdk_switch_app") {

  private companion object {
    /** How long SDK B's tool takes to answer. Long enough for several 5 s thread dumps if the EDT waits on it. */
    const val SLOW_TOOL_SECONDS = 40
  }

  private val sdkA: Path by lazy { Platform.flutterSdk }
  /** SDK B with a `flutter` tool that answers after [SLOW_TOOL_SECONDS]: the spec's `slow-sdk` overlay. */
  private val sdkB: Path by lazy { SecondFlutterSdk.ensureSlow(SLOW_TOOL_SECONDS) }
  private val probeMode = System.getenv("AGENT_TESTING_PROBE").toBoolean()

  private fun pathText(p: Path) = p.toAbsolutePath().normalize().toString()

  @Test
  fun applyingANewSdkPathDoesNotFreezeTheIde() {
    timed("prepare second Flutter SDK (slow-sdk overlay)") { sdkB }
    startIdeOnProject()

    step("Open File > Settings > Languages & Frameworks > Flutter") {
      openFlutterSettings()
    }

    assertOracle("O1", "the Flutter page shows SDK A, and SDK B is a valid SDK on disk") {
      val shown = sdkPathField().text.trim()
      assertTrue(samePath(shown, sdkA), "Flutter SDK path field shows '$shown', expected SDK A $sdkA")
      assertTrue(Files.isExecutable(sdkB.resolve("bin").resolve(if (SystemInfo.isWindows) "flutter.bat" else "flutter")), "SDK B at $sdkB has no bin/flutter")
      assertFalse(samePath(pathText(sdkB), sdkA), "SDK A and SDK B are the same directory")
    }

    step("Replace the Flutter SDK path with SDK B's path") {
      // Type the path the way a user would: the Settings dialog re-checks the page's "modified" state on input
      // events inside the dialog, so a programmatic setText leaves Apply disabled (seen on the pre-fix build).
      val field = sdkPathField()
      field.click()
      field.text = ""
      driver.ui.keyboard { typeText(pathText(sdkB), 5) }
      waitUntil("the SDK path field to show SDK B", 20.seconds) { samePath(sdkPathField().text.trim(), sdkB) }
      // A user clicks Apply once it lights up; the dialog enables it when the page reports itself modified.
      waitUntil("the Apply button to become enabled", 30.seconds) { applyButton().isEnabled() }
    }

    // The trigger, inside the freeze watch. The report's dump: AWT-EventQueue-0 parked on Semaphore.acquire() under
    // FlutterSettingsConfigurable.reset(). The click runs on a worker thread; the watch takes thread dumps of the IDE
    // every 5 s with jstack and confirms a freeze only if two dumps 5 s apart show the EDT in that frame.
    assertNoFreeze(
      "O2",
      "Apply returns within 60 s and the EDT is never parked in FlutterSettingsConfigurable on a Semaphore",
      frame = Regex("""io\.flutter\.sdk\.FlutterSettingsConfigurable|java\.util\.concurrent\.Semaphore\.acquire"""),
      budget = 60.seconds,
    ) {
      step("Click Apply", trigger = true) {
        applyButton().click()
        // "Apply returned" means the dialog finished applying: it disables Apply again once the page is no longer
        // modified. Polling this from the worker thread is what makes the watch meaningful: with a parked EDT the
        // button never repaints as disabled, the poll runs out the budget, and the dumps decide.
        val deadline = System.nanoTime() + 55_000_000_000L
        while (System.nanoTime() < deadline && runCatching { applyButton().isEnabled() }.getOrDefault(true)) Thread.sleep(500)
      }
    }

    step("Click OK to close Settings") {
      settingsDialog().button("OK").click()
      waitUntil("the Settings dialog to close", 30.seconds) { driver.ui.xx(settingsDialogQuery()).list().isEmpty() }
    }

    assertOracle("O3", "Settings closed, the IDE answers, and the Flutter page now shows SDK B with a version") {
      inFrame { projectViewTreeOrEditorResponds() }
      openFlutterSettings()
      val shown = sdkPathField().text.trim()
      assertTrue(samePath(shown, sdkB), "after Apply + OK the Flutter SDK path is '$shown', expected SDK B $sdkB")
      // The slow tool answers after SLOW_TOOL_SECONDS; on the fixed build the label fills in once it does.
      waitUntil("the SDK version label to be filled in", 120.seconds) {
        val v = versionLabelText()
        v.isNotBlank() && !v.contains("error", ignoreCase = true) && !v.contains("unknown", ignoreCase = true)
      }
      settingsDialog().button("Cancel").click()
    }

    assertOracle("O4", "no SDK error balloon; idea.log and leaked-process checks run in teardown") {
      inFrame {
        val balloons = xx("//div[contains(@javaclass, 'Balloon') or contains(@javaclass, 'Notification')]//div[contains(@text, 'SDK') and (contains(@text, 'rror') or contains(@text, 'nvalid'))]").list()
        assertTrue(balloons.isEmpty(), "an SDK error notification is showing: ${balloons.map { it.getAllTexts().joinToString(" ") { t -> t.text } }}")
      }
    }
  }

  /**
   * Opens Settings on the Flutter page the way the menu does: the `ShowSettings` action, invoked without waiting
   * (`now = false`), then *Languages & Frameworks > Flutter* in the settings tree. On 2026.1 the dialog is modal and
   * on 2026.2 it is a separate non-modal window; either way the action call returns at once, which matters: a
   * synchronous remote call that opens a modal dialog never returns and stalls every later Driver call. In probe mode
   * a hierarchy dump is saved whether or not the expected components were found.
   */
  private fun openFlutterSettings() {
    driver.invokeAction("ShowSettings", now = false)
    try {
      waitUntil("the Settings dialog to open", 30.seconds) { driver.ui.xx(settingsDialogQuery()).list().isNotEmpty() }
      if (probeMode) probe("settings-dialog-open")
      settingsTree().clickPath("Languages & Frameworks", "Flutter", fullMatch = true)
      sdkPathField().waitFound(30.seconds)
      if (probeMode) probe("flutter-settings-page")
    }
    catch (t: Throwable) {
      if (probeMode) probe("settings-not-found")
      throw t
    }
  }

  // --------------------------------------------------------------------------------------------------------------
  // Locators. Verified with one probe run (AGENT_TESTING_PROBE=true) against IU 262; see the spec's Drives column.

  /** On 2026.2 Settings is a non-modal `FloatDialog` titled `Settings – <project>`; on older builds a modal `MyDialog` titled `Settings`. */
  private fun settingsDialogQuery() = xQuery { contains(byTitle("Settings")) }
  private fun settingsDialog() = driver.ui.dialog(settingsDialogQuery())
  private fun applyButton() = settingsDialog().button("Apply")
  private fun settingsTree(): JTreeUiComponent = settingsDialog().tree(xQuery { byClass("MyTree") })

  /** The editable text field inside the Flutter SDK path combo box (`ComboBox` with a text editor) on the Flutter page. */
  /** The Flutter SDK path combo's editor: an `ExtendableTextField` (probe, IU 262) inside the page's `ComboBox`. */
  private fun sdkPathField(): JTextFieldUI = settingsDialog().textField("//div[@class='ComboBox']//div[contains(@classhierarchy, 'JTextField')]")

  /** The version label under the path field reads like `Flutter 3.44.7 • channel stable • https://…` (probe, IU 262). */
  private fun versionLabelText(): String =
    settingsDialog().xx("//div[@class='JBLabel' and starts-with(@accessiblename, 'Flutter ')]").list()
      .map { it.getAllTexts().joinToString(" ") { t -> t.text } }.firstOrNull() ?: ""

  private fun samePath(text: String, p: Path): Boolean =
    runCatching { Path.of(text).toAbsolutePath().normalize().toRealPath() == p.toAbsolutePath().normalize().toRealPath() }.getOrDefault(false)

  private fun com.intellij.driver.sdk.ui.components.common.IdeaFrameUI.projectViewTreeOrEditorResponds() {
    // Any UI query that returns proves the EDT is serving events.
    assertTrue(xx("//div[@class='JBTabsImpl' or @class='ProjectViewTree' or @class='EditorComponentImpl']").list().isNotEmpty(), "no frame component answered")
  }
}
