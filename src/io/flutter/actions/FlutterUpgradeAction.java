/*
 * Copyright 2016 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.actions;

import com.intellij.execution.process.ColoredProcessHandler;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessListener;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.SystemInfo;
import io.flutter.FlutterBundle;
import io.flutter.FlutterMessages;
import io.flutter.pub.PubRoot;
import io.flutter.sdk.FlutterSdk;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;

public class FlutterUpgradeAction extends FlutterSdkAction {
  @Override
  public void startCommand(@NotNull Project project, @NotNull FlutterSdk sdk, @Nullable PubRoot root, @NotNull DataContext context) {
    final ColoredProcessHandler handler = sdk.flutterUpgrade().startInConsole(project);
    if (handler != null && SystemInfo.isWindows) {
      handler.addProcessListener(new DartSdkLockListener(project));
    }
  }

  /**
   * True if a line of `flutter upgrade` output says the Dart SDK in bin/cache couldn't be replaced because a process
   * holds it. On Windows that happens while the IDE runs Dart tooling processes from the SDK directory
   * (https://github.com/flutter/flutter-intellij/issues/7668).
   */
  static boolean isDartSdkLockFailure(@NotNull String text) {
    return text.contains("Unable to update Dart SDK") ||
           (text.contains("Rename-Item") && text.contains("being used by another process"));
  }

  /**
   * After a failed upgrade, tells the user why the Dart SDK couldn't be replaced and what to do, instead of leaving them
   * with the script's retry output.
   */
  private static final class DartSdkLockListener implements ProcessListener {
    private final @NotNull Project project;
    private final AtomicBoolean lockFailureSeen = new AtomicBoolean();

    DartSdkLockListener(@NotNull Project project) {
      this.project = project;
    }

    @Override
    public void onTextAvailable(@NotNull ProcessEvent event, @NotNull Key outputType) {
      if (isDartSdkLockFailure(event.getText())) {
        lockFailureSeen.set(true);
      }
    }

    @Override
    public void processTerminated(@NotNull ProcessEvent event) {
      if (lockFailureSeen.get() && !project.isDisposed()) {
        FlutterMessages.showWarning(FlutterBundle.message("flutter.upgrade.dart.sdk.locked.title"),
                                    FlutterBundle.message("flutter.upgrade.dart.sdk.locked.message"),
                                    project);
      }
    }
  }
}
