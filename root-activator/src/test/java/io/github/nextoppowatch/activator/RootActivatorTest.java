package io.github.nextoppowatch.activator;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class RootActivatorTest {
    private static File moduleDir() {
        File cwd = new File(System.getProperty("user.dir"));
        if (new File(cwd, "src/main/assets/taproot").isDirectory()) return cwd;
        return new File(cwd, "root-activator");
    }

    private static String sha256(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest(data)) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    @Test public void bundledAssetsMatchPinnedDigests() throws Exception {
        File mod = moduleDir();
        File assets = new File(mod, "src/main/assets/taproot");
        File nativeLib = new File(mod, "src/main/jniLibs/armeabi-v7a/libghost.so");
        assertTrue(nativeLib.isFile());
        assertEquals(TapRootManifest.NATIVE_SHA, sha256(Files.readAllBytes(nativeLib.toPath())));

        assertEquals(TapRootManifest.ROOT_INIT_SHA,
                sha256(Files.readAllBytes(new File(assets, "root-init.sh").toPath())));
        assertEquals(TapRootManifest.APP_COMPAT_SHA,
                sha256(Files.readAllBytes(new File(assets, "app-compat.sh").toPath())));
        assertEquals(TapRootManifest.R_SH_SHA,
                sha256(Files.readAllBytes(new File(assets, "r.sh").toPath())));

        File gz = new File(assets, "m.img.gz");
        assertEquals(TapRootManifest.M_IMG_GZ_SHA, sha256(Files.readAllBytes(gz.toPath())));
        MessageDigest imgDigest = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try (InputStream raw = new FileInputStream(gz); GZIPInputStream in = new GZIPInputStream(raw)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                imgDigest.update(buf, 0, n);
                total += n;
            }
        }
        StringBuilder imgHex = new StringBuilder();
        for (byte b : imgDigest.digest()) imgHex.append(String.format("%02x", b & 0xff));
        assertEquals(16777216L, total);
        assertEquals(TapRootManifest.M_IMG_SHA, imgHex.toString());

        assertEquals(36, TapRootManifest.BLOCKS.size());
        for (Map.Entry<String, String> entry : TapRootManifest.BLOCKS.entrySet()) {
            File block = new File(assets, "blocks/" + entry.getKey());
            assertTrue(block.getName(), block.isFile());
            byte[] data = Files.readAllBytes(block.toPath());
            assertEquals(16, data.length);
            assertEquals(entry.getKey(), entry.getValue(), sha256(data));
        }
    }

    @Test public void writePlanMatchesAuditedSequence() {
        List<RootEngine.Write> one = RootEngine.plan(0, 17, true);
        List<RootEngine.Write> two = RootEngine.plan(18, 27, false);
        assertEquals(25, one.size());
        assertEquals(16, two.size());
        assertEquals("h3", one.get(0).name);
        assertEquals(0x9600, one.get(0).offset);
        assertEquals("s00", one.get(1).name);
        assertEquals("p00", one.get(7).name);
        assertEquals("p17", one.get(24).name);
        assertEquals("s00", two.get(0).name);
        assertEquals("p18", two.get(6).name);
        assertEquals("p27", two.get(15).name);

        List<RootEngine.Write> all = new ArrayList<>(one);
        all.addAll(two);
        all.add(new RootEngine.Write(0x3f64, "h1"));
        assertEquals(42, all.size());
    }
}
