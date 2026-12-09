package io.github.nextoppowatch.protocol;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public final class ReleaseDownloadTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private static final byte[] FIXTURE = "abc".getBytes(StandardCharsets.US_ASCII);
    private static final String SHA256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test public void permitsOfficialReleaseHostsOverHttps() throws Exception {
        assertTrue(ReleaseDownload.allowed(new URL(ReleaseAsset.MAGISK.url)));
        assertTrue(ReleaseDownload.allowed(new URL(ReleaseAsset.VECTOR.url)));
        assertTrue(ReleaseDownload.allowed(new URL("https://release-assets.githubusercontent.com/path")));
        assertFalse(ReleaseDownload.allowed(new URL("http://github.com/path")));
        assertFalse(ReleaseDownload.allowed(new URL("https://github.com.example.org/path")));
        assertFalse(ReleaseDownload.allowed(new URL("https://github.com:8443/path")));
    }

    @Test public void writesExactVerifiedBytes() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ReleaseDownload.verifyBytes(new ByteArrayInputStream(FIXTURE), output, 3, SHA256, value -> {});
        assertArrayEquals(FIXTURE, output.toByteArray());
    }

    @Test public void rejectsTruncatedOversizedAndAlteredDownloads() {
        assertThrows(IOException.class, () -> verify(FIXTURE, 4));
        assertThrows(IOException.class, () -> verify(FIXTURE, 2));
        assertThrows(IOException.class, () -> verify(new byte[]{'a', 'b', 'd'}, 3));
    }

    @Test public void findsVerifiedLocalFileBySizeAndSha256() throws Exception {
        File firstDir = temp.newFolder("app-downloads");
        File secondDir = temp.newFolder("public-downloads");
        Files.write(new File(firstDir, "wrong-size.bin").toPath(), "abcd".getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(secondDir, "tampered.bin").toPath(), "abd".getBytes(StandardCharsets.US_ASCII));
        File renamedMatch = new File(secondDir, "custom-name.zip");
        Files.write(renamedMatch.toPath(), FIXTURE);

        File found = ReleaseDownload.findVerified("expected.zip", 3, SHA256, firstDir, secondDir);
        assertEquals(renamedMatch, found);

        File preferredMatch = new File(firstDir, "expected.zip");
        Files.write(preferredMatch.toPath(), FIXTURE);
        File foundPreferred = ReleaseDownload.findVerified("expected.zip", 3, SHA256, firstDir, secondDir);
        assertEquals(preferredMatch, foundPreferred);
    }

    private void verify(byte[] bytes, int size) throws IOException {
        ReleaseDownload.verifyBytes(new ByteArrayInputStream(bytes), null, size, SHA256, value -> {});
    }
}
