package io.github.oww211.watchfacemanager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class WatchfacePathsPipeTest {
    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    public static final class StdinProbe {
        public static void main(String[] args) throws Exception {
            String mode = args.length > 0 ? args[0] : "hash";
            if ("fail-early".equals(mode)) {
                System.err.println("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]");
                System.err.flush();
                System.in.close();
                System.exit(1);
                return;
            }
            if ("sleep".equals(mode)) {
                Thread.sleep(10_000L);
                return;
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            long total = 0L;
            int n;
            while ((n = System.in.read(buf)) != -1) {
                md.update(buf, 0, n);
                total += n;
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) {
                hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            System.out.println("COUNT=" + total + " SHA256=" + hex);
        }
    }

    private static String[] probeCommand(String mode) {
        File javaHome = new File(System.getProperty("java.home"));
        File javaBin = new File(javaHome, "bin/java");
        if (!javaBin.isFile()) {
            javaBin = new File(javaHome, "bin/java.exe");
        }
        return new String[] {
            javaBin.getAbsolutePath(),
            "-cp",
            System.getProperty("java.class.path"),
            StdinProbe.class.getName(),
            mode
        };
    }

    private File createPayload(int sizeBytes) throws IOException {
        File payload = tempFolder.newFile("payload-" + sizeBytes + ".bin");
        byte[] chunk = new byte[8192];
        for (int i = 0; i < chunk.length; i++) {
            chunk[i] = (byte) ((i * 31 + 17) & 0xff);
        }
        try (FileOutputStream out = new FileOutputStream(payload)) {
            int remaining = sizeBytes;
            while (remaining > 0) {
                int toWrite = Math.min(remaining, chunk.length);
                out.write(chunk, 0, toWrite);
                remaining -= toWrite;
            }
        }
        return payload;
    }

    @Test
    public void streamsLargeInputFileThroughPipeWithoutDeadlock() throws Exception {
        File payload = createPayload(256 * 1024 + 137);
        String expectedSha = WatchfacePaths.sha256Hex(payload);
        WatchfacePaths.CmdResult result =
            WatchfacePaths.runCommandWithInput(payload, 15, probeCommand("hash"));
        assertEquals(0, result.exitCode);
        assertEquals(
            "COUNT=" + payload.length() + " SHA256=" + expectedSha,
            result.stdout.trim());
    }

    @Test
    public void returnsChildErrorWhenChildExitsEarlyBeforeConsumingStdin() throws Exception {
        File payload = createPayload(512 * 1024);
        WatchfacePaths.CmdResult result =
            WatchfacePaths.runCommandWithInput(payload, 15, probeCommand("fail-early"));
        assertEquals(1, result.exitCode);
        assertTrue(result.stdout.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE"));
    }

    @Test
    public void failsFastWhenInputFileDoesNotExist() throws Exception {
        File missing = new File(tempFolder.getRoot(), "does-not-exist.apk");
        try {
            WatchfacePaths.runCommandWithInput(missing, 5, probeCommand("hash"));
            fail("Expected IOException for missing input file");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("输入文件不存在"));
        }
    }

    @Test
    public void enforcesTimeoutForHungChildProcess() throws Exception {
        try {
            WatchfacePaths.runCommandWithInput(null, 1, probeCommand("sleep"));
            fail("Expected IOException on timeout");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("超时"));
        }
    }

    @Test
    public void notificationDefaultsAssetIsPresentAndValid() throws Exception {
        File asset = new File("src/main/assets/notification-defaults.json");
        assertTrue("Missing assets/notification-defaults.json", asset.isFile());
        byte[] raw = Files.readAllBytes(asset.toPath());
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        assertFalse("notification-defaults.json should use LF line endings", text.contains("\r"));
        assertTrue(text.startsWith("[") && text.endsWith("]"));

        Matcher matcher = Pattern.compile("\"([^\"]+)\"").matcher(text);
        List<String> packages = new ArrayList<>();
        while (matcher.find()) {
            String pkg = matcher.group(1);
            assertTrue("Invalid package name in notification-defaults.json: " + pkg,
                pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"));
            packages.add(pkg);
        }
        assertEquals(30, packages.size());
        assertTrue(packages.contains("com.heytap.wearable.systemui"));
        assertTrue(packages.contains("com.heytap.wearable.launcher"));
        assertTrue(packages.contains("com.tencent.watchwechat"));
    }

    @Test
    public void deployVectorScriptUsesPipeForPackageInstallAndLfEndings() throws Exception {
        File script = new File("src/main/assets/deploy-vector.sh");
        assertTrue(script.isFile());
        String text = new String(Files.readAllBytes(script.toPath()), StandardCharsets.UTF_8);
        assertFalse("deploy-vector.sh must not contain CRLF", text.contains("\r"));
        assertFalse("Direct file redirection into cmd package install breaks SELinux Enforcing",
            Pattern.compile("cmd package install[^\\n]*<").matcher(text).find());
        assertTrue(text.contains("cat \"$stage/magisk.apk\" 2>/dev/null | cmd package install"));
        assertTrue(text.contains("cat \"$mod/manager.apk\" 2>/dev/null | cmd package install"));
    }
}
