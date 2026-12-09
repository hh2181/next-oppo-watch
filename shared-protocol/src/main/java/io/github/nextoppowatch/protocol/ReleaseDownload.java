package io.github.nextoppowatch.protocol;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class ReleaseDownload {
    private static final int BUFFER_BYTES = 32768;
    private static final long TIME_LIMIT_NS = 240_000_000_000L;

    public interface Progress {
        void onPercent(int percent);
    }

    private ReleaseDownload() {}

    public static boolean verified(File file, ReleaseAsset asset) throws IOException {
        return verifiedFile(file, asset.bytes, asset.sha256);
    }

    public static File findVerified(ReleaseAsset asset, File... directories) {
        return findVerified(asset.fileName, asset.bytes, asset.sha256, directories);
    }

    static File findVerified(String preferredName, int expectedBytes, String expectedHash, File... directories) {
        if (directories == null) return null;
        for (File dir : directories) {
            if (dir == null || !dir.isDirectory()) continue;
            File preferred = new File(dir, preferredName);
            if (isVerifiedQuietly(preferred, expectedBytes, expectedHash)) return preferred;
            File[] children = dir.listFiles();
            if (children == null) continue;
            for (File candidate : children) {
                if (candidate == null || candidate.equals(preferred) || !candidate.isFile()) continue;
                if (Files.isSymbolicLink(candidate.toPath())) continue;
                if (isVerifiedQuietly(candidate, expectedBytes, expectedHash)) return candidate;
            }
        }
        return null;
    }

    private static boolean isVerifiedQuietly(File file, int expectedBytes, String expectedHash) {
        try {
            return verifiedFile(file, expectedBytes, expectedHash);
        } catch (IOException ignored) {
            return false;
        }
    }

    private static boolean verifiedFile(File file, int expectedBytes, String expectedHash) throws IOException {
        if (file == null || !file.isFile() || file.length() != expectedBytes) return false;
        try (InputStream input = new FileInputStream(file)) {
            verifyBytes(input, null, expectedBytes, expectedHash, percent -> {});
            return true;
        } catch (IntegrityFailure failure) {
            return false;
        }
    }

    public static void fetch(ReleaseAsset asset, File directory, Progress progress) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("无法创建下载目录");
        }
        File destination = new File(directory, asset.fileName);
        File pending = new File(directory, asset.fileName + ".part");
        HttpURLConnection connection = null;
        try {
            connection = connect(new URL(asset.url));
            long declaredSize = connection.getContentLengthLong();
            if (declaredSize >= 0 && declaredSize != asset.bytes) {
                throw new IntegrityFailure("GitHub 返回的文件大小不符");
            }
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(pending)) {
                verifyBytes(input, output, asset.bytes, asset.sha256, progress);
                output.getFD().sync();
            }
            Files.move(pending.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (connection != null) connection.disconnect();
            Files.deleteIfExists(pending.toPath());
        }
    }

    private static HttpURLConnection connect(URL url) throws IOException {
        for (int redirects = 0; redirects <= 5; redirects++) {
            if (!allowed(url)) throw new IOException("GitHub 跳转地址无法验证");
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            boolean keep = false;
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setRequestProperty("Accept-Encoding", "identity");
                int response = connection.getResponseCode();
                if (response == HttpURLConnection.HTTP_OK) {
                    keep = true;
                    return connection;
                }
                String location = connection.getHeaderField("Location");
                if (response >= 300 && response < 400 && location != null) {
                    url = new URL(url, location);
                } else {
                    throw new IOException("GitHub 返回 HTTP " + response);
                }
            } finally {
                if (!keep) connection.disconnect();
            }
        }
        throw new IOException("GitHub 跳转次数过多");
    }

    static boolean allowed(URL url) {
        String host = url.getHost();
        return "https".equals(url.getProtocol()) && url.getUserInfo() == null
                && (url.getPort() == -1 || url.getPort() == 443)
                && ("github.com".equalsIgnoreCase(host)
                    || "release-assets.githubusercontent.com".equalsIgnoreCase(host)
                    || "objects.githubusercontent.com".equalsIgnoreCase(host)
                    || "github-releases.githubusercontent.com".equalsIgnoreCase(host));
    }

    static void verifyBytes(InputStream input, OutputStream output, int expectedBytes,
                            String expectedHash, Progress progress) throws IOException {
        MessageDigest digest = sha256();
        long start = System.nanoTime();
        byte[] buffer = new byte[BUFFER_BYTES];
        int count = 0;
        int reported = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            count += read;
            if (count > expectedBytes) throw new IntegrityFailure("文件大小超过预期");
            if (System.nanoTime() - start > TIME_LIMIT_NS) throw new IOException("下载超时");
            digest.update(buffer, 0, read);
            if (output != null) output.write(buffer, 0, read);
            int percent = (int) ((100L * count) / expectedBytes);
            if (percent - reported >= 2 && percent < 100) {
                progress.onPercent(percent);
                reported = percent;
            }
        }
        if (count != expectedBytes) throw new IntegrityFailure("文件未完整下载");
        if (!expectedHash.equals(hex(digest.digest()))) throw new IntegrityFailure("SHA-256 校验失败");
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    private static String hex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            chars[i * 2] = Character.forDigit((bytes[i] & 0xff) >>> 4, 16);
            chars[i * 2 + 1] = Character.forDigit(bytes[i] & 15, 16);
        }
        return new String(chars);
    }

    private static final class IntegrityFailure extends IOException {
        IntegrityFailure(String detail) { super(detail); }
    }
}
