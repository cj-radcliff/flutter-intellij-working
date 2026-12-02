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
 * under `~/.cache/flutter-intellij-ui-tests/flutter-sdks/<tag>`, created on first use and warmed up with one `flutter --version` so the Dart
 * SDK and the tool snapshot are in place before the IDE ever sees the path (the plugin runs the tool when it
 * validates an SDK, and a cold SDK would turn that into a multi-minute download inside the test). The clone is kept
 * between runs; delete the directory to rebuild it.
 */
object SecondFlutterSdk {
  /** A stable tag different from any SDK a developer is likely to have as `FLUTTER_SDK`. */
  const val DEFAULT_TAG = "3.47.9"

  /**
   * Where the SDK fixtures live: the user's cache directory, **outside any git work tree**. The plugin asks git for
   * an SDK's channel (`git rev-parse` in the SDK directory), and git walks up to the nearest repository: an SDK under
   * this repository's `build/` would report *this* repository's branch instead of failing over to the SDK tool,
   * which changed what the plugin did on the Apply path (#9013 certification, 2026-12-02). Same filesystem as the
   * user's home, so the slow-sdk overlay can hard-link.
   */
  private val root: Path = Paths.get(System.getProperty("user.home"), ".cache", "flutter-intellij-ui-tests", "flutter-sdks")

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

  /**
   * The `slow-sdk` overlay: a copy of the second SDK (hard links, so it costs no space and is ready in seconds) whose
   * `bin/flutter` waits [delaySeconds] before running the real tool. It models the reporter's situation in #9013,
   * an SDK whose tool takes a long time to answer `flutter --version` (cold cache, pending upgrade), without any
   * network: the plugin must keep the EDT free however long the tool takes. Every other file is the real SDK (minus
   * `.git`, so channel detection also goes through the slow tool), so SDK validation (`bin/flutter` present,
   * `bin/cache/flutter.version.json`, `bin/cache/dart-sdk`) passes.
   *
   * Linux and macOS only: the wrapper is a shell script. On Windows the method throws; a spec that needs it says so.
   */
  fun ensureSlow(delaySeconds: Int = 40, tag: String = DEFAULT_TAG): Path {
    check(!SystemInfo.isWindows) { "the slow-sdk overlay (a shell wrapper around bin/flutter) is not available on Windows" }
    val real = ensure(tag)
    val slow = root.resolve("${real.fileName}-slow-${delaySeconds}s")
    val wrapper = slow.resolve("bin").resolve("flutter")
    if (!Files.isExecutable(wrapper)) {
      if (Files.exists(slow)) slow.toFile().deleteRecursively()
      println("Preparing slow second Flutter SDK at $slow (hard-linked copy of $real, flutter waits ${delaySeconds}s)")
      // No .git in the copy: the plugin asks git for the SDK's channel and only runs `flutter channel` when that
      // fails, and the slow tool is the point of this overlay. (An SDK unpacked from an archive has no .git either.)
      val gitDir = real.resolve(".git")
      Files.walk(real).use { paths ->
        paths.filter { !it.startsWith(gitDir) }.forEach { src ->
          val dst = slow.resolve(real.relativize(src).toString())
          when {
            Files.isDirectory(src, java.nio.file.LinkOption.NOFOLLOW_LINKS) -> Files.createDirectories(dst)
            Files.isSymbolicLink(src) -> Files.createSymbolicLink(dst, Files.readSymbolicLink(src))
            else -> runCatching { Files.createLink(dst, src) }.getOrElse { Files.copy(src, dst) }
          }
        }
      }
      Files.deleteIfExists(wrapper)
      Files.writeString(wrapper, "#!/bin/sh\n# slow-sdk overlay: the real tool answers only after a delay.\nsleep $delaySeconds\nexec \"${real.resolve("bin").resolve("flutter")}\" \"\$@\"\n")
      wrapper.toFile().setExecutable(true, false)
    }
    return slow
  }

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
