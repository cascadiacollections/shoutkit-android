package com.cascadiacollections.sir.benchmark;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import java.io.IOException;

/** The app the benchmarks drive. */
final class Target {

    private static final String DEFAULT_PACKAGE = "com.cascadiacollections.sir";

    private static final String[] RUNTIME_PERMISSIONS = {
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.BLUETOOTH_CONNECT",
    };

    private Target() {
    }

    /**
     * The Play build's package, or the one named by the {@code sirPackage} instrumentation
     * argument (the FOSS build is {@code com.cascadiacollections.sir.foss}).
     */
    static String packageName() {
        return InstrumentationRegistry.getArguments().getString("sirPackage", DEFAULT_PACKAGE);
    }

    /**
     * Grants the permissions the app asks for at launch, so no system dialog sits over it:
     * a dialog would be what the run measures, and it swallows the taps meant for the app.
     */
    static void grantRuntimePermissions(UiDevice device) {
        for (String permission : RUNTIME_PERMISSIONS) {
            try {
                device.executeShellCommand("pm grant " + packageName() + " " + permission);
            } catch (IOException e) {
                // Not declared by this build, or already granted: nothing to dismiss either way.
            }
        }
    }
}
