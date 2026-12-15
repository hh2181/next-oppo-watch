package io.github.nextoppowatch.activator;

import android.os.SystemClock;
import android.system.Os;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local UID 0 file channel; every reply must match a fresh request token. */
final class RootChannel {
    static final File DIR = new File("/data/local/tmp/.dfr");

    private RootChannel() {}

    static synchronized String run(String script, int seconds) throws Exception {
        String token = "TAPROOT_" + UUID.randomUUID().toString().replace("-", "");
        File temporary = new File(DIR, "request-" + token);
        File command = new File(DIR, "cmd");
        String request = "printf '%s\\n' " + FilesUtil.quote(token) + "\n" + script + "\n";
        FilesUtil.write(temporary, request);
        try {
            Os.link(temporary.getPath(), command.getPath());
            long end = SystemClock.elapsedRealtime() + seconds * 1000L;
            while (SystemClock.elapsedRealtime() < end) {
                try {
                    String output = FilesUtil.text(new File(DIR, "out")).replace("\r", "");
                    Matcher rc = Pattern.compile("(?m)^--- rc=(\\d+) ---$").matcher(output);
                    if (output.startsWith(token + "\n") && rc.find()) {
                        if (!rc.group(1).equals("0")) throw new IOException("Root 步骤失败：" + output);
                        return output.substring(token.length() + 1, rc.start()).trim();
                    }
                } catch (FileNotFoundException ignored) { }
                SystemClock.sleep(150);
            }
            throw new IOException("Root 通道未在时限内回应");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
            try {
                if (FilesUtil.text(command).equals(request)) {
                    //noinspection ResultOfMethodCallIgnored
                    command.delete();
                }
            } catch (Exception ignored) { }
        }
    }

    static boolean alive() {
        try {
            return run("id -u", 3).equals("0");
        } catch (Exception ignored) {
            return false;
        }
    }
}
