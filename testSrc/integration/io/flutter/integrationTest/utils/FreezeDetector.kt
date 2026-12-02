/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */

package io.flutter.integrationTest.utils

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Thread dumps of the IDE under test, taken from outside it.
 *
 * A freeze oracle can't ask a frozen IDE anything: when the EDT is blocked, every Driver call that touches the UI
 * blocks with it. So dumps are taken with the IDE's own JBR `jstack` against the IDE's JVM process, which IDE Starter
 * launches as a child of the test JVM. `jstack` sits next to the `java` binary the IDE runs on, so no extra tooling
 * is needed on any platform.
 */
object FreezeDetector {

  /** One thread dump: when it was taken and the full `jstack` text. */
  data class Sample(val at: Instant, val text: String) {
    /** The stack of [thread] (the block that starts with its `"name"` header), or null if no such thread. */
    fun stackOf(thread: String): String? {
      val header = text.indexOf("\"$thread\"")
      if (header < 0) return null
      val end = text.indexOf("\n\n", header).let { if (it < 0) text.length else it }
      return text.substring(header, end)
    }

    /** The first frame line of [thread]'s stack that matches [frame], or null. */
    fun blockedFrame(thread: String, frame: Regex): String? =
      stackOf(thread)?.lineSequence()?.map { it.trim() }?.firstOrNull { frame.containsMatchIn(it) }
  }

  /**
   * The IDE's JVM. The IDE writes its own pid to `<system dir>/.pid` on startup, so with [testHome] (IDE Starter's
   * per-test home, whose `system/` is the IDE's system dir) the process is found directly. Without it, or if the
   * file is missing, falls back to the most recently started `java` under Starter's `ide-tests` directory. The JVM
   * is not a child of the test JVM: Starter launches the IDE through its start script, which detaches.
   */
  fun ideJvm(testHome: Path? = null): ProcessHandle? {
    testHome?.resolve("system")?.resolve(".pid")?.let { pidFile ->
      if (Files.isRegularFile(pidFile)) {
        val pid = Files.readString(pidFile).trim().toLongOrNull()
        if (pid != null) ProcessHandle.of(pid).orElse(null)?.takeIf { it.isAlive }?.let { return it }
      }
    }
    return ProcessHandle.allProcesses()
      .filter { it.pid() != ProcessHandle.current().pid() }
      .filter { p ->
        val cmd = p.info().command().orElse("")
        (cmd.contains("/ide-tests/") || cmd.contains("\\ide-tests\\")) &&
        cmd.replace('\\', '/').substringAfterLast('/').removeSuffix(".exe") == "java"
      }
      .toList()
      .maxByOrNull { it.info().startInstant().orElse(Instant.EPOCH) }
  }

  /**
   * Takes a thread dump of [jvm] with `jstack` from the same JBR: next to the process's `java` when the OS reports
   * it, otherwise under [ideHome]`/jbr/bin`. Throws if neither exists or `jstack` fails.
   */
  fun dump(jvm: ProcessHandle, ideHome: Path? = null, timeout: Duration = Duration.ofSeconds(20)): Sample {
    val fromProcess = jvm.info().command().map { Path.of(it) }.orElse(null)
    val isWindows = System.getProperty("os.name").startsWith("Windows")
    val tool = if (isWindows) "jstack.exe" else "jstack"
    val candidates = listOfNotNull(
      fromProcess?.resolveSibling(tool),
      ideHome?.resolve("jbr")?.resolve("bin")?.resolve(tool),
      ideHome?.resolve("jbr")?.resolve("Contents")?.resolve("Home")?.resolve("bin")?.resolve(tool), // macOS layout
    )
    val jstack = candidates.firstOrNull { Files.isExecutable(it) }
                 ?: error("no jstack for the IDE's JVM ${jvm.pid()}; looked at $candidates")
    val process = ProcessBuilder(jstack.toString(), "-l", jvm.pid().toString()).redirectErrorStream(true).start()
    val text = process.inputStream.bufferedReader().use { it.readText() }
    if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
      process.destroyForcibly()
      error("jstack ${jvm.pid()} did not finish within $timeout")
    }
    check(process.exitValue() == 0) { "jstack ${jvm.pid()} exited with ${process.exitValue()}: ${text.take(300)}" }
    return Sample(Instant.now(), text)
  }

  /**
   * Whether [samples] prove a freeze: at least [minMatches] of them show [thread] in a frame matching [frame], and
   * the first and last matching samples are at least [minSpan] apart. Two snapshots a few seconds apart in the same
   * frame distinguish a hang from a thread that merely passed through the frame.
   */
  fun confirmed(samples: List<Sample>, thread: String, frame: Regex, minMatches: Int = 2, minSpan: Duration = Duration.ofSeconds(5)): Boolean {
    val matching = samples.filter { it.blockedFrame(thread, frame) != null }
    if (matching.size < minMatches) return false
    return Duration.between(matching.first().at, matching.last().at) >= minSpan
  }
}
