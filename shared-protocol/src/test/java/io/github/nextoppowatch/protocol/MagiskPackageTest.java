package io.github.nextoppowatch.protocol;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class MagiskPackageTest {
    @Test public void pinnedEntriesCoverFullArmv7Runtime() {
        Map<String, MagiskPackage.BundleEntry> entries = MagiskPackage.entries();
        assertEquals(10, entries.size());
        assertEquals(VectorPackage.STUB_SHA256, entries.get("assets/stub.apk").sha256);
        assertTrue(entries.containsKey("bin/magisk"));
        assertTrue(entries.containsKey("bin/magiskpolicy"));
        assertTrue(entries.containsKey("bin/busybox"));
        assertTrue(entries.containsKey("bin/magiskinit"));
        assertTrue(entries.containsKey("bin/magiskboot"));
        assertTrue(entries.containsKey("scripts/util_functions.sh"));
    }

    @Test public void extractsAndVerifiesEntriesFromArchive() throws Exception {
        File root = Files.createTempDirectory("magisk-bundle-test").toFile();
        File apk = new File(root, "fake-magisk.apk");
        File out = new File(root, "bundle");

        byte[] magiskBytes = "fake-magisk-elf".getBytes(StandardCharsets.US_ASCII);
        byte[] scriptBytes = "MAGISK_VER='30.7'\n".getBytes(StandardCharsets.US_ASCII);
        Map<String, MagiskPackage.BundleEntry> expected = new LinkedHashMap<>();
        expected.put("bin/magisk", new MagiskPackage.BundleEntry(
                "lib/armeabi-v7a/libmagisk.so", "bin/magisk",
                magiskBytes.length, VectorPackage.sha256Hex(magiskBytes)));
        expected.put("scripts/util_functions.sh", new MagiskPackage.BundleEntry(
                "assets/util_functions.sh", "scripts/util_functions.sh",
                scriptBytes.length, VectorPackage.sha256Hex(scriptBytes)));

        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(apk))) {
            putEntry(zip, "lib/armeabi-v7a/libmagisk.so", magiskBytes);
            putEntry(zip, "assets/util_functions.sh", scriptBytes);
        }

        MagiskPackage.extractBundleUncheckedArchive(apk, out, expected);
        assertTrue(new File(out, "bin/magisk").isFile());
        assertEquals("MAGISK_VER='30.7'\n",
                new String(Files.readAllBytes(new File(out, "scripts/util_functions.sh").toPath()),
                        StandardCharsets.UTF_8));
        assertFalse(MagiskPackage.isBundleReady(out)); // only 2 of 10 real entries present
    }

    @Test public void rejectsTamperedArchiveEntry() throws Exception {
        File root = Files.createTempDirectory("magisk-bundle-bad").toFile();
        File apk = new File(root, "tampered.apk");
        File out = new File(root, "bundle");

        byte[] expectedBytes = "good-binary".getBytes(StandardCharsets.US_ASCII);
        byte[] tamperedBytes = "evil-binary".getBytes(StandardCharsets.US_ASCII);
        Map<String, MagiskPackage.BundleEntry> expected = new LinkedHashMap<>();
        expected.put("bin/magisk", new MagiskPackage.BundleEntry(
                "lib/armeabi-v7a/libmagisk.so", "bin/magisk",
                expectedBytes.length, VectorPackage.sha256Hex(expectedBytes)));

        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(apk))) {
            putEntry(zip, "lib/armeabi-v7a/libmagisk.so", tamperedBytes);
        }

        try {
            MagiskPackage.extractBundleUncheckedArchive(apk, out, expected);
            fail("Expected checksum mismatch");
        } catch (IOException expectedError) {
            assertTrue(expectedError.getMessage().contains("校验未通过"));
        }
    }

    private static void putEntry(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }
}
