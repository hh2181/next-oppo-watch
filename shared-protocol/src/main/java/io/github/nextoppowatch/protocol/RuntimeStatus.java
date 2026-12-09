package io.github.nextoppowatch.protocol;

import java.util.HashMap;
import java.util.Map;

public final class RuntimeStatus {
    private final Map<String, String> values;

    private RuntimeStatus(Map<String, String> values) {
        this.values = values;
    }

    public static RuntimeStatus parse(String output) {
        Map<String, String> values = new HashMap<>();
        for (String line : output.split("\\r?\\n")) {
            int separator = line.indexOf('=');
            if (line.startsWith("NOW_") && separator > 4) {
                values.put(line.substring(4, separator), line.substring(separator + 1).trim());
            }
        }
        if (!"0".equals(values.get("UID"))) {
            throw new IllegalArgumentException("未收到本次 Root 状态");
        }
        return new RuntimeStatus(values);
    }

    public boolean ready() {
        return zygiskLoaded() && vectorRunning() && frameworkRunning();
    }

    public boolean zygiskLoaded() { return flag("ZYGOTE_INJECTED"); }
    public boolean vectorRunning() { return flag("VECTOR_RUNNING"); }
    public boolean frameworkRunning() { return flag("FRAMEWORK_RUNNING"); }
    public boolean installed() { return flag("VECTOR_INSTALLED"); }
    public boolean scriptMatches() { return flag("SCRIPT_MATCHES"); }
    public boolean prepared() { return flag("PREPARED"); }
    public String magiskVersion() { return value("MAGISK"); }
    public String job() { return value("JOB"); }
    public String bridge() { return value("BRIDGE"); }

    public boolean canOpenDesktop() {
        return ready() && !"running".equals(job()) && "scoped".equals(bridge());
    }

    public boolean canActivate() {
        return "30700".equals(magiskVersion()) && installed() && scriptMatches()
                && ("idle".equals(job()) || "retryable".equals(job()))
                && !vectorRunning() && !zygiskLoaded();
    }

    private boolean flag(String key) { return "1".equals(values.get(key)); }

    private String value(String key) {
        String value = values.get(key);
        return value == null ? "" : value;
    }
}
