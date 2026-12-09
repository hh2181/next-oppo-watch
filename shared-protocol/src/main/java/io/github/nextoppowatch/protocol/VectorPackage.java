package io.github.nextoppowatch.protocol;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class VectorPackage {
    public static final String STUB_ENTRY = "assets/stub.apk";
    public static final String STUB_SHA256 =
            "f0230e0864be255d963befa929ae1c0bb85c4df3e3578bb6cecc3049b6881eb0";
    public static final String ACTIVATE_SCRIPT_SHA256 =
            "85b19514d4f7834a86bec2f4f3fe15af2ffe42658d75d6c5ccd2c9e80a3e9b44";
    public static final String DEV_PATH_PLACEHOLDER = "5291374ceda0aef7c5d86cd2a4f6a3ac";

    private static final String DEV_PATH_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final byte[] PLACEHOLDER_BYTES =
            DEV_PATH_PLACEHOLDER.getBytes(StandardCharsets.US_ASCII);
    private static final Map<String, String> MODULE_FILES;

    static {
        Map<String, String> files = new LinkedHashMap<>();
        String[] direct = {
                "module.prop",
                "action.sh",
                "service.sh",
                "uninstall.sh",
                "sepolicy.rule",
                "framework/vector.dex",
                "cli",
                "daemon.apk",
                "daemon",
                "manager.apk"
        };
        for (String name : direct) files.put(name, name);
        files.put("lib/armeabi-v7a/libzygisk.so", "zygisk/armeabi-v7a.so");
        files.put("bin/armeabi-v7a/dex2oat", "bin/dex2oat32");
        files.put("bin/armeabi-v7a/liboat_hook.so", "bin/liboat_hook32.so");
        MODULE_FILES = Collections.unmodifiableMap(files);
    }

    public static final class ExtractionResult {
        public final String devPath;
        public final int daemonPatchCount;
        public final int dex2oatPatchCount;
        public final File managerApk;

        ExtractionResult(String devPath, int daemonPatchCount, int dex2oatPatchCount, File managerApk) {
            this.devPath = devPath;
            this.daemonPatchCount = daemonPatchCount;
            this.dex2oatPatchCount = dex2oatPatchCount;
            this.managerApk = managerApk;
        }
    }

    private VectorPackage() {}

    public static Map<String, String> moduleFiles() {
        return MODULE_FILES;
    }

    public static String randomDevPath() {
        SecureRandom random = new SecureRandom();
        char[] chars = new char[DEV_PATH_PLACEHOLDER.length()];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = DEV_PATH_ALPHABET.charAt(random.nextInt(DEV_PATH_ALPHABET.length()));
        }
        return new String(chars);
    }

    public static void extractVerifiedStub(File magiskApk, File destination) throws IOException {
        if (!ReleaseDownload.verified(magiskApk, ReleaseAsset.MAGISK)) {
            throw new IOException("Magisk 30.7 安装包缺失或 SHA-256 校验未通过");
        }
        extractStubUncheckedArchive(magiskApk, destination, STUB_SHA256);
    }

    static void extractStubUncheckedArchive(File magiskApk, File destination, String expectedStubSha256)
            throws IOException {
        try (ZipFile zip = new ZipFile(magiskApk)) {
            byte[] stubBytes = readRequiredEntry(zip, STUB_ENTRY);
            if (!expectedStubSha256.equals(sha256Hex(stubBytes))) {
                throw new IOException("Magisk 内置 stub.apk 校验未通过");
            }
            writeAtomically(destination, stubBytes);
        }
    }

    public static ExtractionResult extractVerifiedVector(File vectorZip, File targetDir, String devPath)
            throws IOException {
        if (!ReleaseDownload.verified(vectorZip, ReleaseAsset.VECTOR)) {
            throw new IOException("Vector 2.2 压缩包缺失或 SHA-256 校验未通过");
        }
        return extractVectorUncheckedArchive(vectorZip, targetDir, devPath);
    }

    static ExtractionResult extractVectorUncheckedArchive(File vectorZip, File targetDir, String devPath)
            throws IOException {
        if (devPath == null || !devPath.matches("[a-z0-9]{32}")) {
            throw new IllegalArgumentException("无效的 Vector 随机通信标识");
        }
        if (!targetDir.isDirectory() && !targetDir.mkdirs()) {
            throw new IOException("无法创建 Vector 暂存目录");
        }
        String rootCanonical = targetDir.getCanonicalPath() + File.separator;
        byte[] replacement = devPath.getBytes(StandardCharsets.US_ASCII);
        int daemonPatches = 0;
        int dex2oatPatches = 0;

        try (ZipFile zip = new ZipFile(vectorZip)) {
            for (Map.Entry<String, String> entry : MODULE_FILES.entrySet()) {
                String src = entry.getKey();
                String dst = entry.getValue();
                byte[] raw = readRequiredEntry(zip, src);
                String expectedSha = parseSha256File(readRequiredEntry(zip, src + ".sha256"), src);
                String actualSha = sha256Hex(raw);
                if (!expectedSha.equals(actualSha)) {
                    throw new IOException("Vector 压缩包内文件校验失败：" + src);
                }
                if ("daemon.apk".equals(dst)) {
                    daemonPatches = replaceBytesInPlace(raw, PLACEHOLDER_BYTES, replacement, Integer.MAX_VALUE);
                    if (daemonPatches <= 0) {
                        throw new IOException("Vector daemon.apk 未找到预期占位标记");
                    }
                } else if ("bin/dex2oat32".equals(dst)) {
                    dex2oatPatches = replaceBytesInPlace(raw, PLACEHOLDER_BYTES, replacement, 1);
                    if (dex2oatPatches != 1) {
                        throw new IOException("Vector dex2oat32 未找到预期占位标记");
                    }
                }
                File outFile = new File(targetDir, dst);
                if (!outFile.getCanonicalPath().startsWith(rootCanonical)) {
                    throw new IOException("非法的目标路径：" + dst);
                }
                writeAtomically(outFile, raw);
            }
        }
        return new ExtractionResult(devPath, daemonPatches, dex2oatPatches, new File(targetDir, "manager.apk"));
    }

    static int replaceBytesInPlace(byte[] data, byte[] target, byte[] replacement, int maxReplacements) {
        if (target.length == 0 || target.length != replacement.length || maxReplacements <= 0) {
            throw new IllegalArgumentException("替换字节长度必须一致");
        }
        int count = 0;
        int limit = data.length - target.length;
        int i = 0;
        while (i <= limit && count < maxReplacements) {
            if (matchesAt(data, i, target)) {
                System.arraycopy(replacement, 0, data, i, replacement.length);
                count++;
                i += target.length;
            } else {
                i++;
            }
        }
        return count;
    }

    private static boolean matchesAt(byte[] data, int offset, byte[] target) {
        for (int j = 0; j < target.length; j++) {
            if (data[offset + j] != target[j]) return false;
        }
        return true;
    }

    private static byte[] readRequiredEntry(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory()) {
            throw new IOException("安装包缺少必需条目：" + name);
        }
        try (InputStream in = zip.getInputStream(entry);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[32768];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private static String parseSha256File(byte[] raw, String sourceName) throws IOException {
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        int space = -1;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                space = i;
                break;
            }
        }
        String hex = (space >= 0 ? text.substring(0, space) : text).toLowerCase();
        if (!hex.matches("[0-9a-f]{64}")) {
            throw new IOException("Vector 校验文件格式异常：" + sourceName + ".sha256");
        }
        return hex;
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

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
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
