/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */

package io.flutter.integrationTest.utils

import com.intellij.openapi.util.SystemInfo
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit

/**
 * A second Flutter SDK for specs whose Fixture says `two-sdks`: workflows that switch the project's SDK path (the
 * Settings page, #9013) need somewhere to switch *to*.
 *
 * Resolution order: `FLUTTER_SDK_2` if set (any SDK root), otherwise a shallow clone of `flutter/flutter` at [DEFAULT_TAG]
 * under `build/out/flutter-sdks/<tag>`, created on first use and warmed up with one `flutter --version` so the Dart
 * SDK and the tool snapshot are in place before the IDE ever sees the path (the plugin runs the tool when it
 * validates an SDK, and a cold SDK would turn that into a multi-minute download inside the test). The clone is kept
 * between runs; delete the directory to rebuild it.
 */
object SecondFlutterSdk {
  /** A stable tag different from any SDK a developer is likely to have as `FLUTTER_SDK`. */
  const val DEFAULT_TAG = "3.47.9"

  private val root: Path = Paths.get(System.getProperty("user.dir"), "build", "out", "flutter-sdks")

  /** Returns the second SDK's root, preparing it if needed. Throws with the command output if preparation fails. */
  fun ensure(tag: String = DEFAULT_TAG): Path {
    System.getenv("FLUTTER_SDK_2")?.takeIf { it.isNotBlank() }?.let { env ->
      val p = Paths.get(env)
      check(Files.isExecutable(flutterTool(p))) { "FLUTTER_SDK_2 is $p, but ${flutterTool(p)} does not exist" }
      require(p.toRealPath() != Platform.flutterSdk.toRealPath()) { "FLUTTER_SDK_2 must differ from FLUTTER_SDK ($p)" }
      return p
    }
    val sdk = root.resolve(tag)
    if (!Files.isExecutable(flutterTool(sdk))) {
      Files.createDirectories(root)
      if (Files.exists(sdk)) sdk.toFile().deleteRecursively()
      println("Preparing second Flutter SDK $tag at $sdk (shallow clone)")
      run(root, "git", "clone", "--depth", "1", "--branch", tag, "https://github.com/flutter/flutter.git", sdk.fileName.toString())
    }
    val dartSdk = sdk.resolve("bin").resolve("cache").resolve("dart-sdk")
    if (!Files.isDirectory(dartSdk)) {
      println("Warming up second Flutter SDK $tag (flutter --version downloads the Dart SDK once)")
      run(sdk, flutterTool(sdk).toString(), "--version")
    }
    return sdk
  }

  private fun flutterTool(sdk: Path): Path = sdk.resolve("bin").resolve(if (SystemInfo.isWindows) "flutter.bat" else "flutter")

  private fun run(dir: Path, vararg command: String) {
    val process = ProcessBuilder(*command).directory(dir.toFile()).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    if (!process.waitFor(20, TimeUnit.MINUTES)) {
      process.destroyForcibly()
      error("${command.joinToString(" ")} did not finish in 20 minutes")
    }
    check(process.exitValue() == 0) { "${command.joinToString(" ")} failed (${process.exitValue()}):\n${output.takeLast(2000)}" }
    println(output.lineSequence().filter { it.isNotBlank() }.lastOrNull() ?: "")
  }
}
