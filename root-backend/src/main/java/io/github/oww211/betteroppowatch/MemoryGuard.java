package io.github.oww211.betteroppowatch;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.*;
import android.system.Os;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

/** Root-only process importance owner. No relaunch, wake lock, or boot receiver. */
final class MemoryGuard {
    private static final File DIR=new File("/data/adb/betteroppowatch/memory");
    private static final String ENTRY=ShellEntry.class.getName();
    private static final String GUARD_ENTRY=GuardEntry.class.getName();
    private static final int API=1;
    private static final String GBOARD_PKG="com.google.android.inputmethod.latin";
    private static final long GBOARD_SCREEN_OFF_IDLE_MS=8000L;
    private static final long GBOARD_HIDDEN_IDLE_MS=20000L;
    private static final Pattern PACKAGE_NAME=Pattern.compile("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+");
    private static final Pattern PID_NAME=Pattern.compile("[0-9]+");
    private static Object packageManager;
    private static Method getApplicationInfo;
    private static File file(String name){return new File(DIR,name);}
    private static String read(File f)throws Exception{return new String(java.nio.file.Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}
    private static JSONObject json(String name)throws Exception{try{return new JSONObject(new String(new AtomicFile(file(name)).readFully(),StandardCharsets.UTF_8));}catch(FileNotFoundException absent){return new JSONObject();}}
    private static void save(String name,JSONObject value)throws Exception{
        AtomicFile a=new AtomicFile(file(name));FileOutputStream stream=a.startWrite();
        try{stream.write(value.toString().getBytes(StandardCharsets.UTF_8));a.finishWrite(stream);Os.chmod(file(name).getPath(),0600);}catch(Exception e){a.failWrite(stream);throw e;}
    }
    private static String boot()throws Exception{return read(new File("/proc/sys/kernel/random/boot_id")).trim();}
    private static String startTime(int pid)throws Exception{
        String stat=read(new File("/proc/"+pid+"/stat"));return stat.substring(stat.lastIndexOf(") ")+2).trim().split(" +")[19];
    }
    private static String processName(int pid)throws Exception{return read(new File("/proc/"+pid+"/cmdline")).split("\u0000",2)[0];}
    private static boolean daemonAlive(JSONObject state){
        try{
            int pid=state.getInt("pid");String command=read(new File("/proc/"+pid+"/cmdline"));
            return state.optInt("api")==API&&boot().equals(state.getString("boot_id"))&&Os.stat("/proc/"+pid).st_uid==0
                &&startTime(pid).equals(state.getString("start_time"))&&(command.contains(ENTRY)||command.contains(GUARD_ENTRY))&&command.contains(state.getString("token"));
        }catch(Exception gone){return false;}
    }
    private static boolean sameProcess(JSONObject p){
        try{
            int pid=p.getInt("pid");return Os.stat("/proc/"+pid).st_uid==p.getInt("uid")&&startTime(pid).equals(p.getString("start_time"))&&processName(pid).equals(p.getString("process"));
        }catch(Exception gone){return false;}
    }
    private static JSONObject status()throws Exception{
        JSONObject state=json("state.json"),config=json("config.json");boolean alive=daemonAlive(state)&&state.optString("state").equals("RUNNING");
        JSONObject out=new JSONObject();out.put("api",API);out.put("boot_id",boot());out.put("read_at",System.currentTimeMillis());out.put("running",alive);
        out.put("state",alive?state.optString("state","STARTING"):"STOPPED");out.put("error",!alive&&state.optString("state").equals("RUNNING")?"守护进程已退出，请重新启动":state.optString("error",""));
        out.put("packages",alive?config.optJSONArray("packages"):new JSONArray());out.put("gboard_idle_clean",alive&&config.optBoolean("gboard_idle_clean",false));out.put("gboard_clean_count",alive?state.optInt("gboard_clean_count",0):0);out.put("heartbeat_age_ms",alive?Math.max(0,SystemClock.elapsedRealtime()-state.optLong("heartbeat")):0);
        JSONArray live=new JSONArray(),old=state.optJSONArray("processes");
        if(alive&&old!=null)for(int i=0;i<old.length();i++){JSONObject p=old.getJSONObject(i);if(sameProcess(p)){
            JSONObject fresh=new JSONObject(p.toString());fresh.put("oom_score_adj",Integer.parseInt(read(new File("/proc/"+p.getInt("pid")+"/oom_score_adj")).trim()));live.put(fresh);
        }}
        out.put("processes",live);out.put("protected_process_count",live.length());out.put("effect_verified",false);return out;
    }
    private static void pin(String path,String expected)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");try(InputStream in=new FileInputStream(path)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
        StringBuilder actual=new StringBuilder();for(byte v:md.digest())actual.append(String.format(Locale.ROOT,"%02x",v&255));
        if(!expected.equals(actual.toString()))throw new IOException("系统版本校验不符，未启动内存保护");
    }
    private static ApplicationInfo applicationInfo(Context c,String pkg)throws Exception{
        if(c!=null)return c.getPackageManager().getApplicationInfo(pkg,0);
        if(packageManager==null){
            packageManager=Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null);
            getApplicationInfo=Class.forName("android.content.pm.IPackageManager").getMethod("getApplicationInfo",String.class,int.class,int.class);
        }
        return (ApplicationInfo)getApplicationInfo.invoke(packageManager,pkg,0,0);
    }
    private static int resolveUid(Context c,String pkg){
        try{ApplicationInfo app=applicationInfo(c,pkg);return (app!=null&&app.uid>=10000&&app.enabled)?app.uid:-1;}catch(Exception ignored){return -1;}
    }
    private static TreeMap<String,Integer> targets(Context c,JSONArray packages,boolean allowEmpty)throws Exception{
        TreeMap<String,Integer> result=new TreeMap<>();
        if(packages==null||packages.length()==0){if(allowEmpty)return result;throw new IOException("请先选择需要保护的应用");}
        for(int i=0;i<packages.length();i++){
            String pkg=packages.getString(i);if(!PACKAGE_NAME.matcher(pkg).matches()||pkg.equals(Config.PKG))throw new IOException("应用选择无效");
            ApplicationInfo app=applicationInfo(c,pkg);
            if(app==null)throw new IOException("所选应用已卸载："+pkg);
            if(app.uid<10000||(app.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0)throw new IOException("本版仅保护第三方应用："+pkg);
            result.put(pkg,app.uid);
        }return result;
    }
    private static JSONObject request(Context c,String path)throws Exception{
        File f=new File(path).getCanonicalFile(),expected=new File("/data/user/0/"+Config.PKG+"/files/memory-request.json").getCanonicalFile();
        if(!f.equals(expected)||f.length()>65536||Os.stat(f.getPath()).st_uid!=c.getPackageManager().getApplicationInfo(Config.PKG,0).uid)throw new SecurityException("请求文件身份不符");
        JSONObject raw=new JSONObject(read(f));boolean gboardClean=raw.optBoolean("gboard_idle_clean",false);
        TreeMap<String,Integer> chosen=targets(c,raw.optJSONArray("packages"),gboardClean);
        return new JSONObject().put("packages",new JSONArray(chosen.keySet())).put("gboard_idle_clean",gboardClean);
    }
    private static void stop()throws Exception{
        JSONObject state=json("state.json");if(!daemonAlive(state))return;
        save("stop.json",new JSONObject().put("token",state.getString("token")));
        long until=SystemClock.elapsedRealtime()+8000;
        while(daemonAlive(state)&&SystemClock.elapsedRealtime()<until)Thread.sleep(120);
        if(daemonAlive(state))throw new IOException("停止尚未确认，保留运行状态，请重试查询");
    }
    static JSONObject control(Context c,String[] args)throws Exception{
        if(android.os.Process.myUid()!=0||!Config.supported()||args.length<2)throw new SecurityException();
        if(!DIR.exists()&&!DIR.mkdirs())throw new IOException("无法创建保护状态目录");Os.chmod(DIR.getParent(),0700);Os.chmod(DIR.getPath(),0700);
        try(RandomAccessFile f=new RandomAccessFile(file("control.lock"),"rw");FileLock lock=f.getChannel().tryLock()){
            if(lock==null)throw new IOException("另一项内存保护操作正在执行");
            if(args[1].equals("status"))return status();
            if(args[1].equals("stop")){stop();return status();}
            if(!args[1].equals("start")||args.length!=3)throw new SecurityException("不支持的固定操作");
            JSONObject req=request(c,args[2]);JSONArray packages=req.getJSONArray("packages");boolean gboardClean=req.optBoolean("gboard_idle_clean",false);
            pin("/system/framework/wear-services.jar",TargetPins.WEAR);pin("/system/framework/framework.jar",TargetPins.FRAMEWORK);
            stop();
            for(int i=0;i<packages.length();i++){
                String dump=Backend.exec(5,"/system/bin/dumpsys","activity","processes",packages.getString(i));
                if(Pattern.compile("forcingToImportant=(?!null)(\\S+)").matcher(dump).find())throw new IOException("应用已有其他重要性保护，请先停用："+packages.getString(i));
            }
            String token=UUID.randomUUID().toString().replace("-","");
            JSONObject config=new JSONObject().put("api",API).put("boot_id",boot()).put("token",token).put("packages",packages).put("gboard_idle_clean",gboardClean);save("config.json",config);
            String apk=c.getPackageManager().getApplicationInfo(Config.PKG,0).sourceDir;
            ProcessBuilder builder=new ProcessBuilder("/system/bin/setsid","/system/bin/app_process","/system/bin",GUARD_ENTRY,token);
            builder.environment().put("CLASSPATH",apk);builder.environment().put("LD_LIBRARY_PATH","/debug_ramdisk/cleanlibs");
            builder.redirectInput(new File("/dev/null"));builder.redirectOutput(file("daemon.log"));builder.redirectErrorStream(true);builder.start();
            long until=SystemClock.elapsedRealtime()+9000;
            do{
                JSONObject state=json("state.json");if(token.equals(state.optString("token"))){
                    if(state.optString("state").equals("RUNNING")&&daemonAlive(state))return status();
                    if(state.optString("state").equals("STOPPED"))throw new IOException("保护启动失败："+state.optString("error"));
                }
                Thread.sleep(150);
            }while(SystemClock.elapsedRealtime()<until);
            save("stop.json",new JSONObject().put("token",token));throw new IOException("保护启动未确认，请读取状态；不会自动重试");
        }
    }

    private static final class Held {
        final Binder token=new Binder();final JSONObject identity;
        Held(JSONObject value){identity=value;}
    }
    private static final class GboardCleaner {
        private Method getService,forceStop,isInteractiveM,isShownM,winVisM;
        private Object power,imm,wm;
        long screenOffSince=-1L,hiddenSince=-1L;
        int uid=-1,cleanCount=0;
        private Object service(String name,String stubClass){
            try{
                if(getService==null)getService=Class.forName("android.os.ServiceManager").getMethod("getService",String.class);
                IBinder b=(IBinder)getService.invoke(null,name);
                return b==null?null:Class.forName(stubClass).getMethod("asInterface",IBinder.class).invoke(null,b);
            }catch(Exception ignored){return null;}
        }
        private Boolean isInteractive(){
            try{
                if(power==null){power=service("power","android.os.IPowerManager$Stub");if(power!=null)isInteractiveM=Class.forName("android.os.IPowerManager").getMethod("isInteractive");}
                return power==null?null:(Boolean)isInteractiveM.invoke(power);
            }catch(Exception e){power=null;return null;}
        }
        private Boolean isImeShown(){
            try{
                if(imm==null){imm=service("input_method","com.android.internal.view.IInputMethodManager$Stub");if(imm!=null)isShownM=Class.forName("com.android.internal.view.IInputMethodManager").getMethod("isInputViewShown");}
                return imm==null?null:(Boolean)isShownM.invoke(imm);
            }catch(Exception e){imm=null;return null;}
        }
        private Boolean hasVisibleWindow(){
            if(uid<10000)return false;
            try{
                if(wm==null){wm=service("window","android.view.IWindowManager$Stub");if(wm!=null)winVisM=Class.forName("android.view.IWindowManager").getMethod("isProcessHasWindowVisible",int.class);}
                return wm==null?null:(Boolean)winVisM.invoke(wm,uid);
            }catch(Exception e){wm=null;return null;}
        }
        private boolean stop(Object am){
            try{
                if(forceStop==null)forceStop=Class.forName("android.app.IActivityManager").getMethod("forceStopPackage",String.class,int.class);
                forceStop.invoke(am,GBOARD_PKG,0);cleanCount++;screenOffSince=-1L;hiddenSince=-1L;return true;
            }catch(Exception ignored){return false;}
        }
        boolean update(long now,boolean alive,int minAdj,Object am){
            if(!alive){screenOffSince=-1L;hiddenSince=-1L;return false;}
            Boolean interactive=isInteractive();
            if(interactive==null){screenOffSince=-1L;hiddenSince=-1L;return false;}
            if(!interactive){
                hiddenSince=-1L;if(screenOffSince<0)screenOffSince=now;
                if(now-screenOffSince>=GBOARD_SCREEN_OFF_IDLE_MS&&Boolean.FALSE.equals(isInteractive()))return stop(am);
                return false;
            }
            screenOffSince=-1L;
            Boolean shown=isImeShown();
            if(shown==null||shown||Boolean.TRUE.equals(hasVisibleWindow())||minAdj<=100){hiddenSince=-1L;return false;}
            if(hiddenSince<0)hiddenSince=now;
            if(now-hiddenSince>=GBOARD_HIDDEN_IDLE_MS){
                if(Boolean.TRUE.equals(isInteractive())&&Boolean.FALSE.equals(isImeShown())&&!Boolean.TRUE.equals(hasVisibleWindow()))return stop(am);
                hiddenSince=-1L;
            }
            return false;
        }
    }
    static void daemon(Context c,String token)throws Exception{
        if(android.os.Process.myUid()!=0||!Config.supported()||!token.matches("[a-f0-9]{32}"))throw new SecurityException();
        JSONObject config=json("config.json");if(!token.equals(config.optString("token"))||!boot().equals(config.optString("boot_id")))throw new SecurityException("运行请求已过期");
        try(RandomAccessFile f=new RandomAccessFile(file("daemon.lock"),"rw");FileLock lock=f.getChannel().tryLock()){
            if(lock==null)throw new IOException("已有保护进程");
            Object manager=Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
            Method method=Class.forName("android.app.IActivityManager").getMethod("setProcessImportant",IBinder.class,int.class,boolean.class,String.class);
            boolean gboardIdleClean=config.optBoolean("gboard_idle_clean",false);
            JSONArray rawPackages=config.optJSONArray("packages");
            Map<Integer,Held> held=new TreeMap<>();TreeMap<String,Integer> selected=targets(c,rawPackages,gboardIdleClean);
            GboardCleaner cleaner=new GboardCleaner();cleaner.uid=gboardIdleClean?resolveUid(c,GBOARD_PKG):-1;
            JSONObject state=new JSONObject().put("api",API).put("token",token).put("boot_id",boot()).put("pid",android.os.Process.myPid()).put("start_time",startTime(android.os.Process.myPid())).put("engine",c==null?"lean_java":"legacy_context").put("gboard_idle_clean",gboardIdleClean);
            long lastSaved=0,lastTargets=0;String failure="";
            try{
                while(token.equals(json("config.json").optString("token"))&&!token.equals(json("stop.json").optString("token"))){
                    long now=SystemClock.elapsedRealtime();
                    if(now-lastTargets>10000){
                        selected=targets(c,rawPackages,gboardIdleClean);
                        cleaner.uid=gboardIdleClean?resolveUid(c,GBOARD_PKG):-1;
                        lastTargets=now;
                    }
                    boolean changed=false;Iterator<Map.Entry<Integer,Held>> iterator=held.entrySet().iterator();
                    while(iterator.hasNext()){
                        Map.Entry<Integer,Held> entry=iterator.next();JSONObject p=entry.getValue().identity;
                        boolean same=sameProcess(p);Integer uid=selected.get(p.getString("package"));
                        if(!same||uid==null||uid.intValue()!=p.getInt("uid")){
                            if(same)method.invoke(manager,entry.getValue().token,entry.getKey(),false,"BetterOppoWatch selection changed");
                            iterator.remove();changed=true;
                        }
                    }
                    String[] proc=new File("/proc").list();if(proc==null)throw new IOException("无法读取进程状态");
                    boolean gboardAlive=false;int gboardMinAdj=Integer.MAX_VALUE;
                    for(String process:proc){
                        if(!PID_NAME.matcher(process).matches())continue;int pid=Integer.parseInt(process);
                        try{
                            int uid=Os.stat("/proc/"+process).st_uid;
                            if(gboardIdleClean&&uid==cleaner.uid){
                                try{
                                    String gname=processName(pid);
                                    if(gname.equals(GBOARD_PKG)||gname.startsWith(GBOARD_PKG+":")){
                                        gboardAlive=true;
                                        int adj=Integer.parseInt(read(new File("/proc/"+process+"/oom_score_adj")).trim());
                                        if(adj<gboardMinAdj)gboardMinAdj=adj;
                                    }
                                }catch(Exception ignored){}
                            }
                            if(held.containsKey(pid)||!selected.containsValue(uid))continue;
                            String name=processName(pid),pkg=null;
                            for(Map.Entry<String,Integer> chosen:selected.entrySet())if(chosen.getValue()==uid&&(name.equals(chosen.getKey())||name.startsWith(chosen.getKey()+":"))){pkg=chosen.getKey();break;}
                            if(pkg==null)continue;JSONObject identity=new JSONObject().put("pid",pid).put("uid",uid).put("package",pkg).put("process",name).put("start_time",startTime(pid));
                            if(!sameProcess(identity))continue;Held mark=new Held(identity);method.invoke(manager,mark.token,pid,true,"BetterOppoWatch memory guard");held.put(pid,mark);changed=true;
                        }catch(FileNotFoundException|java.nio.file.NoSuchFileException gone){}catch(android.system.ErrnoException gone){}
                    }
                    if(gboardIdleClean&&cleaner.update(now,gboardAlive,gboardMinAdj,manager))changed=true;
                    if(changed||now-lastSaved>15000){
                        JSONArray values=new JSONArray();for(Held mark:held.values())values.put(mark.identity);
                        state.put("state","RUNNING").put("heartbeat",now).put("processes",values).put("gboard_idle_clean",gboardIdleClean).put("gboard_clean_count",cleaner.cleanCount).put("error","");save("state.json",state);lastSaved=now;
                    }
                    Thread.sleep(2000);
                }
            }catch(Throwable e){failure=e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage());}
            finally{
                for(Map.Entry<Integer,Held> entry:held.entrySet())if(sameProcess(entry.getValue().identity))try{method.invoke(manager,entry.getValue().token,entry.getKey(),false,"BetterOppoWatch stopped");}catch(Exception ignored){}
                if(token.equals(json("config.json").optString("token"))){state.put("state","STOPPED").put("heartbeat",SystemClock.elapsedRealtime()).put("processes",new JSONArray()).put("gboard_idle_clean",gboardIdleClean).put("gboard_clean_count",cleaner.cleanCount).put("error",failure);save("state.json",state);}
            }
        }
    }
}
