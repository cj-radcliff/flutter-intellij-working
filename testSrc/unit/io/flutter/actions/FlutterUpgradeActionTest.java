/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.actions;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FlutterUpgradeActionTest {
  @Test
  public void recognizesTheDartSdkLockFailure() {
    // The lines `flutter upgrade` prints on Windows when bin/cache/dart-sdk is in use (#7668).
    assertTrue(FlutterUpgradeAction.isDartSdkLockFailure("Error: Unable to update Dart SDK. Retrying..."));
    assertTrue(FlutterUpgradeAction.isDartSdkLockFailure("Error: Unable to update Dart SDK after 3 retries."));
    assertTrue(FlutterUpgradeAction.isDartSdkLockFailure(
      "Rename-Item : The process cannot access the file because it is being used by another process."));
  }

  @Test
  public void ignoresOrdinaryUpgradeOutput() {
    assertFalse(FlutterUpgradeAction.isDartSdkLockFailure("Checking Dart SDK version..."));
    assertFalse(FlutterUpgradeAction.isDartSdkLockFailure("Downloading Dart SDK from Flutter engine 41de58d0..."));
    assertFalse(FlutterUpgradeAction.isDartSdkLockFailure("Flutter is already up to date on channel stable"));
  }
}
