package io.github.nextoppowatch.backend;

import android.os.Build;

import io.github.nextoppowatch.protocol.SupportedWatch;

public final class DeviceCompatibility {
    private DeviceCompatibility() {}

    public static boolean isSupported() {
        return Build.SUPPORTED_ABIS.length > 0
                && SupportedWatch.matches(Build.MODEL, Build.DISPLAY, Build.SUPPORTED_ABIS[0],
                        System.getProperty("os.version"));
    }

    public static void requireSupported() {
        if (!isSupported()) {
            throw new IllegalStateException("当前设备或固件不在 OWW211 A.142 适配范围");
        }
    }
}
