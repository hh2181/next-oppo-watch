package io.github.nextoppowatch.activator;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

import io.github.nextoppowatch.protocol.MagiskPackage;
import io.github.nextoppowatch.protocol.ReleaseAsset;
import io.github.nextoppowatch.protocol.ReleaseDownload;

/**
 * Manages verified activator resources in private storage:
 * - built-in scripts and verified metadata from APK assets
 * - Magisk 30.7 ARMv7 runtime files extracted on demand from a verified Magisk-v30.7.apk (Plan B)
 * - clean /system/lib/liblog.so backup captured on-device prior to activation
 */
final class Materials {
    final File dir;
    private final Context context;

    Materials(Context c) throws Exception {
        this.context = c.getApplicationContext();
        this.dir = ActivationState.payloadDir(this.context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("无法准备运行材料目录");
        }
        extractAssetVerified("taproot/root-init.sh", "root-init.sh", TapRootManifest.ROOT_INIT_SHA);
        extractAssetVerified("taproot/app-compat.sh", "app-compat.sh", TapRootManifest.APP_COMPAT_SHA);
        extractAssetVerified("taproot/r.sh", "r.sh", TapRootManifest.R_SH_SHA);
        for (Map.Entry<String, String> entry : TapRootManifest.BLOCKS.entrySet()) {
            String rel = "blocks/" + entry.getKey();
            extractAssetVerified("taproot/" + rel, rel, entry.getValue());
        }
    }

    File get(String name) {
        return new File(dir, name);
    }

    void verifyNative(Context c) throws Exception {
        File library = new File(c.getApplicationInfo().nativeLibraryDir, "libghost.so");
        if (!library.isFile() || !FilesUtil.sha(library).equals(TapRootManifest.NATIVE_SHA)) {
            throw new IOException("原生组件校验失败");
        }
    }

    void prepareMagiskRuntime() throws Exception {
        if (MagiskPackage.isBundleReady(dir)) return;
        File found = ReleaseDownload.findVerified(ReleaseAsset.MAGISK, ActivationState.magiskSearchDirs(context));
        if (found == null) {
            throw new IOException("缺少 Magisk 30.7 运行时文件，请先在「资源」页下载或扫描 /sdcard/Download 中的 Magisk-v30.7.apk");
        }
        MagiskPackage.extractVerifiedBundle(found, dir);
        if (!MagiskPackage.isBundleReady(dir)) {
            throw new IOException("Magisk 30.7 运行时解包校验失败");
        }
    }

    boolean tryPrepareMagiskRuntime() {
        try {
            prepareMagiskRuntime();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    void ensureCleanLiblog() throws Exception {
        File target = get("clean/liblog.so");
        if (target.isFile() && TapRootManifest.CLEAN_LIBLOG_SHA.equals(FilesUtil.sha(target))) {
            return;
        }
        File[] candidates = new File[] {
                new File("/system/lib/liblog.so"),
                new File("/debug_ramdisk/cleanlibs/liblog.so")
        };
        for (File candidate : candidates) {
            if (!candidate.isFile() || !candidate.canRead()) continue;
            byte[] bytes = FilesUtil.read(candidate);
            if (TapRootManifest.CLEAN_LIBLOG_SHA.equals(FilesUtil.sha(bytes))) {
                writeAtomically(target, bytes, TapRootManifest.CLEAN_LIBLOG_SHA);
                return;
            }
        }
        throw new IOException("本地缺少干净原版 liblog.so 备份，请先正常重启后再试");
    }

    boolean tryBackupCleanLiblog() {
        try {
            ensureCleanLiblog();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    void writeRuntimeChecksumFile() throws Exception {
        if (!MagiskPackage.isBundleReady(dir)) {
            throw new IOException("Magisk 30.7 运行时文件未就绪");
        }
        File clean = get("clean/liblog.so");
        if (!clean.isFile() || !TapRootManifest.CLEAN_LIBLOG_SHA.equals(FilesUtil.sha(clean))) {
            throw new IOException("干净 liblog.so 备份校验失败");
        }
        TreeMap<String, String> hashes = new TreeMap<>();
        for (Map.Entry<String, MagiskPackage.BundleEntry> entry : MagiskPackage.entries().entrySet()) {
            hashes.put(entry.getKey(), entry.getValue().sha256);
        }
        hashes.put("clean/liblog.so", TapRootManifest.CLEAN_LIBLOG_SHA);
        hashes.put("root-init.sh", TapRootManifest.ROOT_INIT_SHA);
        hashes.put("app-compat.sh", TapRootManifest.APP_COMPAT_SHA);
        StringBuilder content = new StringBuilder();
        for (Map.Entry<String, String> row : hashes.entrySet()) {
            content.append(row.getValue()).append("  ").append(row.getKey()).append('\n');
        }
        byte[] bytes = content.toString().getBytes(StandardCharsets.US_ASCII);
        FilesUtil.write(get("assets.sha256"), bytes);
    }

    void extractImageTo(File target) throws Exception {
        byte[] gzBytes = readAsset("taproot/m.img.gz");
        if (!TapRootManifest.M_IMG_GZ_SHA.equals(FilesUtil.sha(gzBytes))) {
            throw new IOException("内置引导镜像压缩包校验失败");
        }
        File temporary = new File(target.getParentFile(), ".nextoppo-" + System.nanoTime() + ".img");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream rawIn = context.getAssets().open("taproot/m.img.gz");
                 GZIPInputStream gzip = new GZIPInputStream(rawIn);
                 FileOutputStream out = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = gzip.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                    digest.update(buffer, 0, n);
                }
                out.getFD().sync();
            }
            StringBuilder hex = new StringBuilder();
            for (byte x : digest.digest()) hex.append(String.format("%02x", x & 255));
            if (!TapRootManifest.M_IMG_SHA.equals(hex.toString()) || target.exists() || !temporary.renameTo(target)) {
                throw new IOException("无法准备引导镜像 m.img");
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
        }
    }

    private void extractAssetVerified(String assetPath, String targetRel, String expectedSha) throws Exception {
        File target = new File(dir, targetRel);
        if (target.isFile() && expectedSha.equals(FilesUtil.sha(target))) return;
        byte[] bytes = readAsset(assetPath);
        if (!expectedSha.equals(FilesUtil.sha(bytes))) {
            throw new IOException("内置材料校验失败：" + targetRel);
        }
        writeAtomically(target, bytes, expectedSha);
    }

    private byte[] readAsset(String assetPath) throws IOException {
        try (InputStream in = context.getAssets().open(assetPath);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private static void writeAtomically(File target, byte[] bytes, String expectedSha) throws Exception {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("无法创建材料目录");
        }
        File temp = new File(parent, target.getName() + ".new");
        try {
            FilesUtil.write(temp, bytes);
            if (!expectedSha.equals(FilesUtil.sha(temp))) {
                throw new IOException("材料写入校验失败：" + target.getName());
            }
            if (!temp.renameTo(target)) {
                throw new IOException("材料写入失败：" + target.getName());
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }
}
