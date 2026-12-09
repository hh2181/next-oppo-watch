package io.github.oww211.betteroppowatch;

/** Root keeper entry: no ActivityThread, SystemContext, UI resources or main Looper. */
public final class GuardEntry {
    public static void main(String[] args)throws Exception {
        if(android.os.Process.myUid()!=0||!Config.supported()||args.length!=1)throw new SecurityException();
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        MemoryGuard.daemon(null,args[0]);
    }
}
