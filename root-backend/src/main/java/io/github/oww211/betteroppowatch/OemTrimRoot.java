package io.github.oww211.betteroppowatch;

import android.content.pm.PackageManager;
import android.os.Process;
import android.system.Os;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Fixed, reversible OEM service & .qtidataservices trim operations via Root. */
final class OemTrimRoot {
    private static final File DIR=new File("/data/adb/betteroppowatch");
    private static final File JOURNAL=new File(DIR,"oem-trim.json");
    private static final String[] BG_PKGS={
        "com.nearme.statistics.rom",
        "com.heytap.wearable.oobe",
        "com.oppo.lfeh"
    };
    private static final String QTI_PKG="vendor.qti.hardware.cacert.server";
    private static final String QTI_PROC=".qtidataservices";

    private final Object pm,am;
    private final Method getEnabled,getHidden,setEnabled,setHidden,forceStop;

    private OemTrimRoot()throws Exception{
        pm=Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null);
        am=Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Class<?> ipm=Class.forName("android.content.pm.IPackageManager");
        getEnabled=ipm.getMethod("getApplicationEnabledSetting",String.class,int.class);
        getHidden=ipm.getMethod("getApplicationHiddenSettingAsUser",String.class,int.class);
        setEnabled=ipm.getMethod("setApplicationEnabledSetting",String.class,int.class,int.class,int.class,String.class);
        setHidden=ipm.getMethod("setApplicationHiddenSettingAsUser",String.class,boolean.class,int.class);
        forceStop=Class.forName("android.app.IActivityManager").getMethod("forceStopPackage",String.class,int.class);
    }

    private static String prop(String name)throws Exception{
        return (String)Class.forName("android.os.SystemProperties").getMethod("get",String.class).invoke(null,name);
    }

    private static String readText(File file)throws Exception{
        return new String(java.nio.file.Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8);
    }

    private static JSONObject loadJournal()throws Exception{
        try{return new JSONObject(new String(new AtomicFile(JOURNAL).readFully(),StandardCharsets.UTF_8));}
        catch(FileNotFoundException absent){return new JSONObject();}
    }

    private static void saveJournal(JSONObject journal)throws Exception{
        AtomicFile a=new AtomicFile(JOURNAL);FileOutputStream out=a.startWrite();
        try{out.write(journal.toString().getBytes(StandardCharsets.UTF_8));a.finishWrite(out);Os.chmod(JOURNAL.getPath(),0600);}
        catch(Exception e){a.failWrite(out);throw e;}
    }

    private static boolean isDisabledState(int state){
        return state==PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            ||state==PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
            ||state==PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
    }

    private static int restoreStateOrDefault(int recorded){
        return (recorded==PackageManager.COMPONENT_ENABLED_STATE_DEFAULT||recorded==PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            ?recorded:PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
    }

    private int enabledState(String pkg)throws Exception{
        return ((Integer)getEnabled.invoke(pm,pkg,0)).intValue();
    }

    private boolean hiddenState(String pkg)throws Exception{
        return ((Boolean)getHidden.invoke(pm,pkg,0)).booleanValue();
    }

    private void applyPackageState(String pkg,int enabled,boolean updateHidden,boolean hidden,boolean stop)throws Exception{
        if(updateHidden&&!hidden){
            boolean ok=((Boolean)setHidden.invoke(pm,pkg,false,0)).booleanValue();
            if(!ok)throw new IOException("取消隐藏失败："+pkg);
        }
        setEnabled.invoke(pm,pkg,enabled,0,0,Config.PKG);
        if(updateHidden&&hidden){
            boolean ok=((Boolean)setHidden.invoke(pm,pkg,true,0)).booleanValue();
            if(!ok)throw new IOException("隐藏失败："+pkg);
        }
        if(stop){
            try{forceStop.invoke(am,pkg,0);}catch(Exception ignored){}
        }
    }

    private static Set<String> runningProcesses(){
        Set<String> names=new HashSet<>();
        File[] entries=new File("/proc").listFiles();
        if(entries==null)return names;
        for(File entry:entries){
            String pid=entry.getName();
            if(!pid.matches("[0-9]+"))continue;
            try{
                String cmd=readText(new File(entry,"cmdline")).split("\u0000",2)[0];
                if(!cmd.isEmpty())names.add(cmd);
            }catch(Exception ignored){}
        }
        return names;
    }

    private static boolean matchesProcess(Set<String> procs,String base){
        for(String proc:procs){
            if(proc.equals(base)||proc.startsWith(base+":"))return true;
        }
        return false;
    }

    private void setBg(JSONObject journal,boolean on)throws Exception{
        JSONObject bg=journal.optJSONObject("bg");
        if(bg==null)bg=new JSONObject();
        JSONObject originals=bg.optJSONObject("originals");
        if(originals==null)originals=new JSONObject();
        if(on){
            if(!bg.optBoolean("owned")){
                for(String pkg:BG_PKGS){
                    int cur=enabledState(pkg);
                    originals.put(pkg,restoreStateOrDefault(cur));
                }
                bg.put("originals",originals);bg.put("owned",true);journal.put("bg",bg);saveJournal(journal);
            }
            for(String pkg:BG_PKGS){
                applyPackageState(pkg,PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,false,false,true);
                if(!isDisabledState(enabledState(pkg)))throw new IOException("停用回读不一致："+pkg);
            }
        }else{
            for(String pkg:BG_PKGS){
                int target=restoreStateOrDefault(originals.optInt(pkg,PackageManager.COMPONENT_ENABLED_STATE_DEFAULT));
                applyPackageState(pkg,target,false,false,false);
                if(isDisabledState(enabledState(pkg)))throw new IOException("恢复启用回读不一致："+pkg);
            }
            bg.put("owned",false);journal.put("bg",bg);saveJournal(journal);
        }
    }

    private void setQti(JSONObject journal,boolean on)throws Exception{
        JSONObject qti=journal.optJSONObject("qti");
        if(qti==null)qti=new JSONObject();
        if(on){
            if(!qti.optBoolean("owned")){
                qti.put("original_enabled",restoreStateOrDefault(enabledState(QTI_PKG)));
                qti.put("original_hidden",false);
                qti.put("owned",true);journal.put("qti",qti);saveJournal(journal);
            }
            applyPackageState(QTI_PKG,PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,true,true,true);
            if(!isDisabledState(enabledState(QTI_PKG))||!hiddenState(QTI_PKG))throw new IOException("停用或隐藏 .qtidataservices 回读不一致");
        }else{
            int target=restoreStateOrDefault(qti.optInt("original_enabled",PackageManager.COMPONENT_ENABLED_STATE_DEFAULT));
            applyPackageState(QTI_PKG,target,true,false,false);
            if(hiddenState(QTI_PKG)||isDisabledState(enabledState(QTI_PKG)))throw new IOException("恢复 .qtidataservices 回读不一致");
            qti.put("owned",false);journal.put("qti",qti);saveJournal(journal);
        }
    }

    private JSONObject status(JSONObject journal)throws Exception{
        Set<String> procs=runningProcesses();
        JSONArray bgItems=new JSONArray();
        int bgDisabled=0,bgRunning=0;
        for(String pkg:BG_PKGS){
            JSONObject item=new JSONObject().put("package",pkg);
            try{
                int en=enabledState(pkg);boolean hid=hiddenState(pkg);boolean run=matchesProcess(procs,pkg);
                boolean off=isDisabledState(en)||hid;
                if(off)bgDisabled++;
                if(run)bgRunning++;
                item.put("installed",true).put("enabled_state",en).put("hidden",hid).put("disabled",off).put("running",run);
            }catch(Exception missing){
                item.put("installed",false).put("disabled",false).put("running",false);
            }
            bgItems.put(item);
        }
        boolean qtiInstalled=true,qtiHidden=false,qtiDisabled=false,qtiRunning=matchesProcess(procs,QTI_PROC);
        int qtiEnabled=0;
        try{
            qtiEnabled=enabledState(QTI_PKG);
            qtiHidden=hiddenState(QTI_PKG);
            qtiDisabled=isDisabledState(qtiEnabled);
        }catch(Exception missing){
            qtiInstalled=false;
        }
        JSONObject bgRecord=journal.optJSONObject("bg"),qtiRecord=journal.optJSONObject("qti");
        JSONObject out=new JSONObject();
        out.put("read_at",System.currentTimeMillis());
        out.put("boot_id",readText(new File("/proc/sys/kernel/random/boot_id")).trim());
        out.put("bg_total",BG_PKGS.length);
        out.put("bg_disabled_count",bgDisabled);
        out.put("bg_running_count",bgRunning);
        out.put("bg_trimmed",bgDisabled==BG_PKGS.length);
        out.put("bg_owned",bgRecord!=null&&bgRecord.optBoolean("owned"));
        out.put("bg_items",bgItems);
        out.put("qti_installed",qtiInstalled);
        out.put("qti_enabled_state",qtiEnabled);
        out.put("qti_disabled",qtiDisabled);
        out.put("qti_hidden",qtiHidden);
        out.put("qti_trimmed",qtiInstalled&&qtiDisabled&&qtiHidden);
        out.put("qti_running",qtiRunning);
        out.put("qti_owned",qtiRecord!=null&&qtiRecord.optBoolean("owned"));
        return out;
    }

    static JSONObject control(String[] args)throws Exception{
        if(Process.myUid()!=0||!Config.supported()||args.length!=2)throw new SecurityException("当前设备或 Root 状态不匹配");
        String action=args[1];
        if(!Arrays.asList("status","bg-on","bg-off","qti-on","qti-off","restore-all").contains(action))throw new IllegalArgumentException("不支持的精简操作");
        if(!action.equals("status")&&!"1".equals(prop("sys.boot_completed")))throw new IOException("请等待系统启动完成");
        if(!DIR.exists()&&!DIR.mkdirs())throw new IOException("无法创建恢复记录目录");
        Os.chmod(DIR.getPath(),0700);
        try(RandomAccessFile f=new RandomAccessFile(new File(DIR,"oem-trim.lock"),"rw");FileLock lock=f.getChannel().tryLock()){
            if(lock==null)throw new IOException("另一项精简操作正在执行");
            JSONObject journal=loadJournal();
            OemTrimRoot root=new OemTrimRoot();
            switch(action){
                case "status":break;
                case "bg-on":root.setBg(journal,true);break;
                case "bg-off":root.setBg(journal,false);break;
                case "qti-on":root.setQti(journal,true);break;
                case "qti-off":root.setQti(journal,false);break;
                case "restore-all":root.setBg(journal,false);root.setQti(journal,false);break;
            }
            return root.status(journal);
        }
    }
}
