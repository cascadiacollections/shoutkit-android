package com.cascadiacollections.sir.benchmark;

import androidx.benchmark.macro.MacrobenchmarkScope;
import androidx.benchmark.macro.junit4.BaselineProfileRule;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import kotlin.Unit;

/**
 * Generates the app's Baseline Profile: the classes and methods a cold start and a first
 * look around the app use, which ART compiles ahead of time on install.
 * <p>
 * Run on a device with API 33 or later (docs/baseline-profile.md), then copy the profile the
 * run writes over app/src/main/baseline-prof.txt.
 */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class BaselineProfileGenerator {

    private static final long FIND_TIMEOUT_MS = 3_000;
    private static final long STREAM_START_MS = 3_000;

    @Rule
    public BaselineProfileRule baselineProfileRule = new BaselineProfileRule();

    @Test
    public void generateBaselineProfile() {
        baselineProfileRule.collect(
            Target.packageName(),
            10,  // maxIterations
            3,   // stableIterations
            null, // outputFilePrefix
            true, // includeInStartupProfile
            true, // strictStability
            (MacrobenchmarkScope scope) -> {
                UiDevice device = scope.getDevice();
                scope.pressHome();
                Target.grantRuntimePermissions(device);
                // Cold start: the path that matters most.
                scope.startActivityAndWait();
                device.waitForIdle();

                // First run only.
                tap(device, By.text("Get started"));

                // Each tab once, ending on Listen.
                tap(device, By.text("Browse"));
                tap(device, By.text("Library"));
                tap(device, By.text("Settings"));
                tap(device, By.text("Listen"));

                // Start the stream, give it time to connect, and stop it: the playback
                // service and the player's set-up. "Cancel" is the button while it connects.
                if (tap(device, By.desc("Play"))) {
                    sleep(STREAM_START_MS);
                    if (!tap(device, By.desc("Pause"))) {
                        tap(device, By.desc("Cancel"));
                    }
                }
                return Unit.INSTANCE;
            }
        );
    }

    /** Taps what the selector finds, if it turns up in time. */
    private static boolean tap(UiDevice device, BySelector selector) {
        UiObject2 found = device.wait(Until.findObject(selector), FIND_TIMEOUT_MS);
        if (found == null) {
            return false;
        }
        found.click();
        device.waitForIdle();
        return true;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
