package io.github.nextoppowatch.protocol;

public final class SupportedWatch {
    public static final String MODEL = "OWW211";
    public static final String BUILD = "OWW211_11_A.142";
    public static final String ABI = "armeabi-v7a";
    public static final String KERNEL = "5.4.134-perf-00522-gb29f81177a79";

    private SupportedWatch() {}

    public static boolean matches(String model, String build, String abi, String kernel) {
        return MODEL.equals(model) && BUILD.equals(build) && ABI.equals(abi) && KERNEL.equals(kernel);
    }
}
