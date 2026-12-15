package io.github.nextoppowatch.activator;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

final class FilesUtil {
    private FilesUtil() {}

    static byte[] read(File f) throws Exception {
        try (InputStream in = new FileInputStream(f); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) != -1) out.write(b, 0, n);
            return out.toByteArray();
        }
    }

    static String text(File f) throws Exception {
        return new String(read(f), StandardCharsets.UTF_8);
    }

    static String sha(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x & 255));
        return s.toString();
    }

    static String sha(File f) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) != -1) digest.update(b, 0, n);
        }
        StringBuilder s = new StringBuilder();
        for (byte x : digest.digest()) s.append(String.format("%02x", x & 255));
        return s.toString();
    }

    static void write(File f, byte[] b) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("mkdir " + parent);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(b);
            out.getFD().sync();
        }
    }

    static void write(File f, String s) throws Exception {
        write(f, s.getBytes(StandardCharsets.UTF_8));
    }

    static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    static String exec(int timeoutSeconds, String... args) throws Exception {
        Process p = new ProcessBuilder(args).redirectErrorStream(true).start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) != -1) out.write(b, 0, n);
            } catch (IOException ignored) { }
        });
        reader.start();
        if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("命令超时");
        }
        reader.join(1500);
        String result = out.toString("UTF-8").replace("\r", "");
        if (p.exitValue() != 0) throw new IOException("命令返回 " + p.exitValue() + ": " + result);
        return result.trim();
    }

    static String property(String name) throws Exception {
        return exec(3, "/system/bin/getprop", name);
    }
}
