package io.github.nextoppowatch.protocol;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Extracts and verifies the ARMv7 Magisk 30.7 runtime files directly from an official
 * Magisk-v30.7.apk provided at runtime (no Magisk binaries are bundled in the app).
 */
public final class MagiskPackage {
    public static final class BundleEntry {
        public final String archivePath;
        public final String targetPath;
        public final int bytes;
        public final String sha256;

        BundleEntry(String archivePath, String targetPath, int bytes, String sha256) {
            this.archivePath = archivePath;
            this.targetPath = targetPath;
            this.bytes = bytes;
            this.sha256 = sha256;
        }
    }

    private static final Map<String, BundleEntry> ENTRIES;

    static {
        Map<String, BundleEntry> entries = new LinkedHashMap<>();
        put(entries, "assets/stub.apk", "assets/stub.apk", 70013,
                "f0230e0864be255d963befa929ae1c0bb85c4df3e3578bb6cecc3049b6881eb0");
        put(entries, "lib/armeabi-v7a/libbusybox.so", "bin/busybox", 1282828,
                "7edf6024ed2305dc7bc5d91bad6a8f0ebffbecdd41b8a861d0ced297a5ea1b6d");
        put(entries, "lib/armeabi-v7a/libmagisk.so", "bin/magisk", 256808,
                "750da5f48869be0dd90ed268e06ae5c324008b3342fba0e501f52ec0ce8e3b32");
        put(entries, "lib/armeabi-v7a/libmagiskboot.so", "bin/magiskboot", 751684,
                "0b19472b291ce9033c29a83155ff4c1b18be9d1d17d901d63e50f57436378762");
        put(entries, "lib/armeabi-v7a/libmagiskinit.so", "bin/magiskinit", 165624,
                "992245a7327481dff7a791b5b4db46d80b730c7aebfe992247d8bc785fc54c0b");
        put(entries, "lib/armeabi-v7a/libmagiskpolicy.so", "bin/magiskpolicy", 256104,
                "e5fafc1fa9486950ce9ba476f5723754d260014515ced72b4560238e6c560f3a");
        put(entries, "assets/app_functions.sh", "scripts/app_functions.sh", 5518,
                "6c0acfadcfca72dcdc1a6bd37874ef0ef10ff793a19ead34a4b77e5b2ca13f0b");
        put(entries, "assets/boot_patch.sh", "scripts/boot_patch.sh", 7197,
                "20de7208d610a267aaafafe09846c4458a240ba51656d05252fc1c9c7e7ada8f");
        put(entries, "assets/module_installer.sh", "scripts/module_installer.sh", 612,
                "bcf4b1d9913f3af17755569c853e0b5a75b8005f6a18eb3f86dadcc0e968c29d");
        put(entries, "assets/util_functions.sh", "scripts/util_functions.sh", 20418,
                "efe385ffdb72c7fc9b5bcef4267acc4f68ad73b2ac02bb577328f77ea66643eb");
        ENTRIES = Collections.unmodifiableMap(entries);
    }

    private static void put(Map<String, BundleEntry> map, String archivePath, String targetPath,
            int bytes, String sha256) {
        map.put(targetPath, new BundleEntry(archivePath, targetPath, bytes, sha256));
    }

    private MagiskPackage() {}

    public static Map<String, BundleEntry> entries() {
        return ENTRIES;
    }

    public static boolean isBundleReady(File bundleDir) {
        if (bundleDir == null || !bundleDir.isDirectory()) return false;
        for (BundleEntry entry : ENTRIES.values()) {
            File file = new File(bundleDir, entry.targetPath);
            if (!file.isFile() || file.length() != entry.bytes) return false;
            try {
                if (!entry.sha256.equals(sha256File(file))) return false;
            } catch (IOException ignored) {
                return false;
            }
        }
        return true;
    }

    public static void extractVerifiedBundle(File magiskApk, File targetDir) throws IOException {
        if (!ReleaseDownload.verified(magiskApk, ReleaseAsset.MAGISK)) {
            throw new IOException("Magisk 30.7 安装包缺失或 SHA-256 校验未通过");
        }
        extractBundleUncheckedArchive(magiskApk, targetDir, ENTRIES);
    }

    static void extractBundleUncheckedArchive(File magiskApk, File targetDir, Map<String, BundleEntry> expected)
            throws IOException {
        if (!targetDir.isDirectory() && !targetDir.mkdirs()) {
            throw new IOException("无法创建 Magisk 运行时缓存目录");
        }
        String rootCanonical = targetDir.getCanonicalPath() + File.separator;
        try (ZipFile zip = new ZipFile(magiskApk)) {
            for (BundleEntry entry : expected.values()) {
                byte[] raw = readRequiredEntry(zip, entry.archivePath);
                if (raw.length != entry.bytes || !entry.sha256.equals(VectorPackage.sha256Hex(raw))) {
                    throw new IOException("Magisk 运行时条目校验未通过：" + entry.targetPath);
                }
                File outFile = new File(targetDir, entry.targetPath);
                if (!outFile.getCanonicalPath().startsWith(rootCanonical)) {
                    throw new IOException("非法的目标路径：" + entry.targetPath);
                }
                writeAtomically(outFile, raw);
            }
        }
    }

    private static byte[] readRequiredEntry(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory()) {
            throw new IOException("Magisk 安装包缺少必需条目：" + name);
        }
        try (InputStream in = zip.getInputStream(entry);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[32768];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private static void writeAtomically(File destination, byte[] content) throws IOException {
        File parent = destination.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("无法创建目录：" + parent.getName());
        }
        File temp = new File(parent, destination.getName() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(content);
                out.getFD().sync();
            }
            Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp.toPath());
        }
    }

    private static String sha256File(File file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(file)) {
                byte[] buffer = new byte[32768];
                int read;
                while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            byte[] hash = digest.digest();
            char[] chars = new char[hash.length * 2];
            for (int i = 0; i < hash.length; i++) {
                chars[i * 2] = Character.forDigit((hash[i] & 0xff) >>> 4, 16);
                chars[i * 2 + 1] = Character.forDigit(hash[i] & 15, 16);
            }
            return new String(chars);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
