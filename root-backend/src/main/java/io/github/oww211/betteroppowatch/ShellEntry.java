package io.github.oww211.betteroppowatch;

import android.content.Context;
import android.content.pm.*;
import android.os.Looper;
import org.json.*;
import java.util.*;

/** Fixed Root operations, executed only by the explicitly authorized su process. */
public final class ShellEntry {
    public static void main(String[] args)throws Exception{
        if(android.os.Process.myUid()!=0||!Config.supported()||args.length==0||(!args[0].equals("apps")&&!args[0].equals("direct")&&!args[0].equals("memory")&&!args[0].equals("display")&&!args[0].equals("wireless")&&!args[0].equals("trim")))throw new SecurityException("Fixed local Root actions only");
        if(args[0].equals("memory")&&args.length==3&&args[1].equals("daemon")){GuardEntry.main(new String[]{args[2]});return;}
        if(Looper.myLooper()==null)Looper.prepareMainLooper();
        Class<?> at=Class.forName("android.app.ActivityThread");Object thread=at.getMethod("systemMain").invoke(null);
        Context context=(Context)at.getMethod("getSystemContext").invoke(thread);
        if(args[0].equals("wireless")){try{System.out.println("BOW_WIRELESS="+WirelessAdbRoot.control(context,args));System.out.flush();System.exit(0);}catch(Exception e){System.err.println("无线调试操作未完成："+e.getMessage());System.exit(2);}return;}
        if(args[0].equals("display")){try{System.out.println("BOW_DISPLAY="+DisplayWidthRoot.control(args));System.out.flush();System.exit(0);}catch(Exception e){System.err.println("显示操作未完成："+e.getMessage());System.exit(2);}return;}
        if(args[0].equals("trim")){try{System.out.println("BOW_TRIM="+OemTrimRoot.control(args));System.out.flush();System.exit(0);}catch(Exception e){System.err.println("精简操作未完成："+e.getMessage());System.exit(2);}return;}
        if(args[0].equals("memory")){
            if(args.length==3&&args[1].equals("daemon")){MemoryGuard.daemon(context,args[2]);System.exit(0);return;}
            try{System.out.println("BOW_MEMORY="+MemoryGuard.control(context,args));System.out.flush();System.exit(0);}catch(Exception e){System.err.println("内存保护操作未完成："+e.getMessage());System.exit(2);}return;
        }
        if(args[0].equals("direct")){try{System.out.println("BOW_RESULT="+DirectRoot.run(context,args));System.out.flush();System.exit(0);}catch(Exception e){System.err.println("操作未完成："+e.getMessage());System.exit(2);}return;}
        if(args.length!=1)throw new IllegalArgumentException();PackageManager pm=context.getPackageManager();
        List<ApplicationInfo> apps=new ArrayList<>(pm.getInstalledApplications(0));
        apps.sort((a,b)->a.packageName.compareTo(b.packageName));JSONArray result=new JSONArray();
        for(ApplicationInfo app:apps){JSONObject j=new JSONObject();j.put("package",app.packageName);j.put("label",String.valueOf(pm.getApplicationLabel(app)));j.put("system",(app.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0);result.put(j);}
        System.out.println(result.toString());System.out.flush();System.exit(0);
    }
}
