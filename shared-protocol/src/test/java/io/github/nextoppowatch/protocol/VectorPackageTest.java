package io.github.nextoppowatch.protocol;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class VectorPackageTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void extractsAndPatchesVectorArchive() throws Exception {
        File archive = temp.newFile("vector.zip");
        String placeholder = VectorPackage.DEV_PATH_PLACEHOLDER;
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(archive))) {
            for (String src : VectorPackage.moduleFiles().keySet()) {
                byte[] payload;
                if ("daemon.apk".equals(src)) {
                    payload = ("A:" + placeholder + "|B:" + placeholder + ":END")
                            .getBytes(StandardCharsets.US_ASCII);
                } else if ("bin/armeabi-v7a/dex2oat".equals(src)) {
                    payload = ("ELF\0" + placeholder + "\0SECOND:" + placeholder)
                            .getBytes(StandardCharsets.US_ASCII);
                } else {
                    payload = ("content-of-" + src).getBytes(StandardCharsets.UTF_8);
                }
                addEntry(out, src, payload);
                addEntry(out, src + ".sha256",
                        (VectorPackage.sha256Hex(payload) + "  " + src + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }

        File outputDir = temp.newFolder("out");
        String devPath = "abc123def456ghi789jkl012mno345pq";
        VectorPackage.ExtractionResult result =
                VectorPackage.extractVectorUncheckedArchive(archive, outputDir, devPath);

        assertEquals(devPath, result.devPath);
        assertEquals(2, result.daemonPatchCount);
        assertEquals(1, result.dex2oatPatchCount);
        assertTrue(result.managerApk.isFile());

        for (Map.Entry<String, String> entry : VectorPackage.moduleFiles().entrySet()) {
            assertTrue("Missing " + entry.getValue(), new File(outputDir, entry.getValue()).isFile());
        }

        String daemonText = new String(
                Files.readAllBytes(new File(outputDir, "daemon.apk").toPath()), StandardCharsets.US_ASCII);
        assertEquals("A:" + devPath + "|B:" + devPath + ":END", daemonText);
        assertFalse(daemonText.contains(placeholder));

        String dex2oatText = new String(
                Files.readAllBytes(new File(outputDir, "bin/dex2oat32").toPath()), StandardCharsets.US_ASCII);
        assertEquals("ELF\0" + devPath + "\0SECOND:" + placeholder, dex2oatText);
    }

    @Test
    public void rejectsTamperedInnerSha256() throws Exception {
        File archive = temp.newFile("bad-vector.zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(archive))) {
            for (String src : VectorPackage.moduleFiles().keySet()) {
                byte[] payload = ("data-" + src).getBytes(StandardCharsets.UTF_8);
                addEntry(out, src, payload);
                String sha = "module.prop".equals(src)
                        ? "0000000000000000000000000000000000000000000000000000000000000000"
                        : VectorPackage.sha256Hex(payload);
                addEntry(out, src + ".sha256", (sha + "\n").getBytes(StandardCharsets.UTF_8));
            }
        }

        File outputDir = temp.newFolder("bad-out");
        try {
            VectorPackage.extractVectorUncheckedArchive(archive, outputDir, VectorPackage.randomDevPath());
            fail("Expected IOException for tampered inner sha256");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("module.prop"));
        }
    }

    @Test
    public void extractsVerifiedStubApk() throws Exception {
        File magiskApk = temp.newFile("magisk.apk");
        byte[] fakeStub = "PK\3\4stub-bytes".getBytes(StandardCharsets.US_ASCII);
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(magiskApk))) {
            addEntry(out, VectorPackage.STUB_ENTRY, fakeStub);
        }

        File outStub = new File(temp.newFolder("stub-out"), "stub.apk");
        VectorPackage.extractStubUncheckedArchive(magiskApk, outStub, VectorPackage.sha256Hex(fakeStub));
        assertEquals(VectorPackage.sha256Hex(fakeStub),
                VectorPackage.sha256Hex(Files.readAllBytes(outStub.toPath())));
    }

    @Test
    public void generatesValidRandomDevPath() {
        String first = VectorPackage.randomDevPath();
        String second = VectorPackage.randomDevPath();
        assertTrue(first.matches("[a-z0-9]{32}"));
        assertTrue(second.matches("[a-z0-9]{32}"));
        assertFalse(first.equals(second));
    }

    private static void addEntry(ZipOutputStream out, String name, byte[] data) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(data);
        out.closeEntry();
    }
}
