package io.github.nextoppowatch.protocol;

import org.junit.Test;

import static org.junit.Assert.*;

public final class RuntimeStatusTest {
    private static final String DEPLOYED = "NOW_UID=0\nNOW_MAGISK=30700\n"
            + "NOW_VECTOR_INSTALLED=1\nNOW_SCRIPT_MATCHES=1\nNOW_JOB=idle\n";

    @Test public void installedFilesAllowActivationAndDoNotImplyRuntimeReadiness() {
        RuntimeStatus status = RuntimeStatus.parse(DEPLOYED);
        assertTrue(status.canActivate());
        assertFalse(status.ready());
    }

    @Test public void requiresLiveZygoteVectorAndFramework() {
        String injected = "NOW_ZYGOTE_INJECTED=1\nNOW_VECTOR_RUNNING=1\n";
        assertFalse(RuntimeStatus.parse(DEPLOYED + injected).ready());
        assertTrue(RuntimeStatus.parse(DEPLOYED + injected + "NOW_FRAMEWORK_RUNNING=1\n").ready());
    }

    @Test public void blocksDuplicateOrAmbiguousActivation() {
        assertFalse(RuntimeStatus.parse(DEPLOYED + "NOW_JOB=running\n").canActivate());
        assertFalse(RuntimeStatus.parse(DEPLOYED + "NOW_JOB=interrupted\n").canActivate());
        assertFalse(RuntimeStatus.parse(DEPLOYED + "NOW_JOB=failed\n").canActivate());
        assertFalse(RuntimeStatus.parse(DEPLOYED + "NOW_VECTOR_RUNNING=1\n").canActivate());
    }

    @Test public void allowsRetryOnlyForAnEarlyFailureWithNoActiveRuntime() {
        String retry = DEPLOYED + "NOW_JOB=retryable\n";
        assertTrue(RuntimeStatus.parse(retry).canActivate());
        assertFalse(RuntimeStatus.parse(retry + "NOW_ZYGOTE_INJECTED=1\n").canActivate());
    }

    @Test public void onlyOneConfiguredBridgeAllowsDesktopShortcut() {
        String ready = DEPLOYED
                + "NOW_ZYGOTE_INJECTED=1\nNOW_VECTOR_RUNNING=1\nNOW_FRAMEWORK_RUNNING=1\n";
        assertTrue(RuntimeStatus.parse(ready + "NOW_BRIDGE=scoped\n").canOpenDesktop());
        assertFalse(RuntimeStatus.parse(ready + "NOW_BRIDGE=duplicate\n").canOpenDesktop());
        assertFalse(RuntimeStatus.parse(ready + "NOW_BRIDGE=unavailable\n").canOpenDesktop());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsUnverifiedRootOutput() {
        RuntimeStatus.parse("Permission denied");
    }

    @Test public void checksExactDeviceCompatibility() {
        assertTrue(SupportedWatch.matches(SupportedWatch.MODEL, SupportedWatch.BUILD,
                SupportedWatch.ABI, SupportedWatch.KERNEL));
        assertFalse(SupportedWatch.matches(SupportedWatch.MODEL, SupportedWatch.BUILD,
                SupportedWatch.ABI, "unknown"));
    }
}
