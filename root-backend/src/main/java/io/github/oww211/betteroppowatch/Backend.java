package io.github.oww211.betteroppowatch;

import android.content.*;
import android.os.*;
import android.provider.Settings;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class Backend {
    private static volatile String cachedBootId;
    private static volatile int cachedBootCount = Integer.MIN_VALUE;

    static String quote(String s){return "'"+s.replace("'","'\\''")+"'";}
    private static String bootId() throws Exception {
        String value = cachedBootId;
        if (value == null) {
            value = read(new File("/proc/sys/kernel/random/boot_id")).trim();
            cachedBootId = value;
        }
        return value;
    }
    static int bootCount(Context c) {
        int value = cachedBootCount;
        if (value == Integer.MIN_VALUE) {
            value = Settings.Global.getInt(c.getContentResolver(), "boot_count", -1);
            cachedBootCount = value;
        }
        return value;
    }
    static void markRootVerified(Context c) {
        int boot = bootCount(c);
        SharedPreferences prefs = c.getSharedPreferences("runtime", 0);
        if (prefs.getInt("root_boot", -2) != boot) {
            prefs.edit().putInt("root_boot", boot).putLong("root_checked", SystemClock.elapsedRealtime()).apply();
        }
    }
    static String exec(int seconds,String...args)throws Exception{
        ProcessBuilder builder=new ProcessBuilder(args).redirectErrorStream(true);
        if(android.os.Process.myUid()==0&&new File("/debug_ramdisk/cleanlibs/liblog.so").isFile())builder.environment().put("LD_LIBRARY_PATH","/debug_ramdisk/cleanlibs");
        java.lang.Process p=builder.start();ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        Thread reader=new Thread(()->{try(InputStream in=p.getInputStream()){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)bytes.write(b,0,n);}catch(IOException ignored){}});reader.start();
        if(!p.waitFor(seconds,TimeUnit.SECONDS)){p.destroyForcibly();throw new IOException("等待超时，请在 Magisk 授权");}
        reader.join(1200);String out=bytes.toString("UTF-8").replace("\r","").trim();
        if(p.exitValue()!=0)throw new IOException(out.isEmpty()?"命令未获准执行":out);return out;
    }
    static String root(String command)throws Exception{io.github.nextoppowatch.backend.DeviceCompatibility.requireSupported();return exec(20,"/system/xbin/su","-c",command);}
    static String detect(Context c)throws Exception{
        if(!Config.supported())throw new IOException("当前固件不在适配范围");
        if(!root("id -u").equals("0"))throw new IOException("未获得 Root 授权");
        int boot=bootCount(c);
        c.getSharedPreferences("runtime",0).edit().putInt("root_boot",boot).putLong("root_checked",SystemClock.elapsedRealtime()).commit();
        String magisk=root("magisk -V");
        if("30700".equals(magisk))magisk="30.7";
        return "Root 已授权 · MagiskSU "+magisk;
    }
    static String rootStatus(Context c){return c.getSharedPreferences("runtime",0).getInt("root_boot",-2)==bootCount(c)?"Root 已授权":"未授权 Root";}
    static JSONArray apps(Context c)throws Exception{
        if(!root("id -u").equals("0"))throw new IOException("请先在启动页激活并授权 Root");
        String command="export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\nexport CLASSPATH="+quote(c.getApplicationInfo().sourceDir)+"\n/system/bin/app_process /system/bin "+ShellEntry.class.getName()+" apps";
        String result=root(command);JSONArray data=new JSONArray(result);
        if(data.length()==0)throw new IOException("应用列表为空");
        File cache=new File(c.getFilesDir(),"apps.json");try(FileOutputStream out=new FileOutputStream(cache)){out.write(data.toString().getBytes(StandardCharsets.UTF_8));out.getFD().sync();}
        return data;
    }
    static JSONArray cachedApps(Context c){try{return new JSONArray(read(new File(c.getFilesDir(),"apps.json")));}catch(Exception e){return new JSONArray();}}
    static JSONObject wirelessState(Context c){try{return new JSONObject(c.getSharedPreferences("runtime",0).getString("wireless","{}"));}catch(Exception e){return new JSONObject();}}
    static JSONObject wireless(Context c,String action,String mode,String token)throws Exception{
        if(!Config.supported()||!Arrays.asList("status","enable","disable").contains(action))throw new IOException("不支持的无线调试操作");
        String tail="";if(action.equals("enable")){
            if(!Arrays.asList("once","remember").contains(mode)||token==null||!token.matches("[0-9a-f]{64}"))throw new IOException("请重新读取当前 Wi-Fi");
            tail=" "+mode+" "+token;
        }
        String command="export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\nexport CLASSPATH="+quote(c.getApplicationInfo().sourceDir)+"\n/system/bin/app_process /system/bin "+ShellEntry.class.getName()+" wireless "+action+tail;
        String output=exec(30,"/system/xbin/su","-c",command);int mark=output.lastIndexOf("BOW_WIRELESS=");if(mark<0)throw new IOException("无线调试未返回状态");
        JSONObject result=new JSONObject(output.substring(mark+13).trim());c.getSharedPreferences("runtime",0).edit().putString("wireless",result.toString()).putInt("root_boot",bootCount(c)).putLong("root_checked",SystemClock.elapsedRealtime()).commit();return result;
    }
    static String wirelessSummary(Context c){
        JSONObject state=wirelessState(c);if(!state.has("read_at"))return "未读取";
        try{if(!bootId().equals(state.optString("boot_id")))return "重启需刷新";}catch(Exception unreadable){return "请刷新";}
        if(state.optBoolean("ready")){
            String endpoint=state.optString("endpoint","");
            int colon=endpoint.lastIndexOf(':');
            return colon>0&&colon<endpoint.length()-1?"已开启 · 端口 "+endpoint.substring(colon+1):"已开启";
        }
        return state.optBoolean("enabled")?"未就绪，请刷新":"已关闭";
    }
    static String wirelessLabel(Context c){
        JSONObject state=wirelessState(c);if(!state.has("read_at"))return "未读取";
        try{if(!bootId().equals(state.optString("boot_id")))return "重启需刷新";}catch(Exception unreadable){return "请刷新";}
        return state.optBoolean("ready")?"已开启 · "+state.optString("endpoint","地址不可用"):state.optBoolean("enabled")?"未就绪，请刷新":"已关闭";
    }
    static JSONObject memoryState(Context c){try{return new JSONObject(c.getSharedPreferences("runtime",0).getString("memory","{}"));}catch(Exception e){return new JSONObject();}}
    static JSONObject displayState(Context c){try{return new JSONObject(c.getSharedPreferences("runtime",0).getString("display","{}"));}catch(Exception e){return new JSONObject();}}
    static JSONObject display(Context c,String action,int width)throws Exception{
        if(!Config.supported()||!Arrays.asList("status","apply","restore","default","accept-current").contains(action))throw new IOException("不支持的显示操作");
        if(action.equals("apply")&&(width<160||width>600))throw new IOException("范围 160–600 dp");
        String argument="";
        if(action.equals("apply"))argument=" "+width;
        if(action.equals("accept-current")){
            if(width<0||width>9999)throw new IOException("请先刷新当前宽度");
            argument=width==0?" default":" "+width;
        }
        String command="export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\nexport CLASSPATH="+quote(c.getApplicationInfo().sourceDir)+"\n/system/bin/app_process /system/bin "+ShellEntry.class.getName()+" display "+action+argument;
        String output=exec(25,"/system/xbin/su","-c",command);int mark=output.lastIndexOf("BOW_DISPLAY=");if(mark<0)throw new IOException("显示操作未返回状态");
        JSONObject result=new JSONObject(output.substring(mark+12).trim());c.getSharedPreferences("runtime",0).edit().putString("display",result.toString()).putInt("root_boot",bootCount(c)).putLong("root_checked",SystemClock.elapsedRealtime()).commit();return result;
    }
    static String displayLabel(Context c){
        JSONObject state=displayState(c);if(!state.has("read_at"))return "未读取";
        return "约 "+state.optInt("width_dp")+" dp · "+state.optInt("density")+" dpi"+(state.optBoolean("conflict")?"\n密度已被外部改动":"");
    }
    static JSONObject trimState(Context c){try{return new JSONObject(c.getSharedPreferences("runtime",0).getString("trim","{}"));}catch(Exception e){return new JSONObject();}}
    static JSONObject trim(Context c,String action)throws Exception{
        if(!Config.supported()||!Arrays.asList("status","bg-on","bg-off","qti-on","qti-off","restore-all").contains(action))throw new IOException("不支持的精简操作");
        String command="export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\nexport CLASSPATH="+quote(c.getApplicationInfo().sourceDir)+"\n/system/bin/app_process /system/bin "+ShellEntry.class.getName()+" trim "+action;
        String output=exec(25,"/system/xbin/su","-c",command);int mark=output.lastIndexOf("BOW_TRIM=");if(mark<0)throw new IOException("精简操作未返回状态");
        JSONObject result=new JSONObject(output.substring(mark+9).trim());c.getSharedPreferences("runtime",0).edit().putString("trim",result.toString()).putInt("root_boot",bootCount(c)).putLong("root_checked",SystemClock.elapsedRealtime()).commit();return result;
    }
    private static boolean trimBootFresh(JSONObject state){
        try{return bootId().equals(state.optString("boot_id"));}catch(Exception e){return false;}
    }
    static String trimLabel(Context c){
        JSONObject state=trimState(c);if(!state.has("read_at"))return "未读取";
        String prefix=trimBootFresh(state)?"":"上次：";
        int disabled=state.optInt("bg_disabled_count"),total=state.optInt("bg_total",3);
        String bg=state.optBoolean("bg_trimmed")?"冗余已关":(disabled==0?"冗余默认":"冗余 "+disabled+"/"+total);
        String qti=state.optBoolean("qti_trimmed")?(state.optBoolean("qti_running")?"高通重启生效":"高通已关"):"高通默认";
        return prefix+bg+" · "+qti;
    }
    static String trimDetails(Context c){
        JSONObject state=trimState(c);if(!state.has("read_at"))return "点「刷新状态」读取当前情况。";
        StringBuilder out=new StringBuilder();
        if(!trimBootFresh(state))out.append("上次开机记录，点「刷新状态」更新。\n");
        out.append("冗余后台：").append(state.optInt("bg_disabled_count")).append("/").append(state.optInt("bg_total",3)).append(" 已停用 · 运行中 ").append(state.optInt("bg_running_count"));
        out.append("\n高通服务：").append(state.optBoolean("qti_trimmed")?(state.optBoolean("qti_running")?"已停用，重启后彻底停止":"已停用 · 0 进程"):"默认启用");
        return out.toString();
    }
    static JSONObject memory(Context c,String action)throws Exception{
        if(!Config.supported()||!Arrays.asList("start","stop","status").contains(action))throw new IOException("不支持的保护操作");
        String tail="";
        if(action.equals("start")){
            Set<String> selected=new TreeSet<>(Config.prefs(c).getStringSet("background_apps",Collections.emptySet()));
            boolean gboardIdleClean=Config.prefs(c).getBoolean("gboard_idle_clean",false);
            if(selected.isEmpty()&&!gboardIdleClean)throw new IOException("请先选应用或开启清理 Gboard");
            File request=new File(c.getFilesDir(),"memory-request.json");try(FileOutputStream out=new FileOutputStream(request)){out.write(new JSONObject().put("packages",new JSONArray(selected)).put("gboard_idle_clean",gboardIdleClean).toString().getBytes(StandardCharsets.UTF_8));out.getFD().sync();}tail=" "+quote(request.getAbsolutePath());
        }
        String command="export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\nexport CLASSPATH="+quote(c.getApplicationInfo().sourceDir)+"\n/system/bin/app_process /system/bin "+ShellEntry.class.getName()+" memory "+action+tail;
        String output=exec(35,"/system/xbin/su","-c",command);int mark=output.lastIndexOf("BOW_MEMORY=");if(mark<0)throw new IOException("后台保护未返回状态");
        JSONObject result=new JSONObject(output.substring(mark+11).trim());c.getSharedPreferences("runtime",0).edit().putString("memory",result.toString()).putInt("root_boot",bootCount(c)).putLong("root_checked",SystemClock.elapsedRealtime()).commit();
        if(!action.equals("status"))Config.flag(c,"background_memory",result.optBoolean("running"));return result;
    }
    static String memoryLabel(Context c){
        JSONObject state=memoryState(c);if(!state.has("read_at"))return "未读取";
        String boot;try{boot=bootId();}catch(Exception e){return "请刷新";}
        if(!boot.equals(state.optString("boot_id")))return "重启需重开";
        if(!state.optBoolean("running"))return "已停止"+(state.optString("error").isEmpty()?"":" · "+state.optString("error"));
        JSONArray processes=state.optJSONArray("processes");int count=processes==null?0:processes.length();boolean gboardClean=state.optBoolean("gboard_idle_clean");
        return count==0?(gboardClean?"仅清理 Gboard":"等待进程"):"保护中 · "+count+" 进程";
    }
    static String memoryDetails(Context c){
        JSONObject state=memoryState(c);JSONArray processes=state.optJSONArray("processes");StringBuilder out=new StringBuilder(memoryLabel(c));
        if(state.optBoolean("running")&&state.optBoolean("gboard_idle_clean"))out.append("\nGboard 已清理 ").append(state.optInt("gboard_clean_count",0)).append(" 次");
        if(processes!=null)for(int i=0;i<processes.length();i++){JSONObject p=processes.optJSONObject(i);if(p!=null)out.append('\n').append(p.optString("process")).append(" · PID ").append(p.optInt("pid"));}
        return out.toString();
    }
    static JSONObject directState(Context c){try{return new JSONObject(c.getSharedPreferences("runtime",0).getString("direct","{}"));}catch(Exception e){return new JSONObject();}}
    static JSONObject direct(Context c,String action)throws Exception{
        if(!Config.supported())throw new IOException("固件不匹配");
        String tail="";
        if(action.equals("notifications-apply")){
            JSONObject input=new JSONObject();input.put("all",Config.prefs(c).getBoolean("notification_all",false));input.put("packages",new JSONArray(new TreeSet<>(Config.prefs(c).getStringSet("notification_apps",Collections.emptySet()))));
            File request=new File(c.getFilesDir(),"direct-notify.json");try(FileOutputStream out=new FileOutputStream(request)){out.write(input.toString().getBytes(StandardCharsets.UTF_8));out.getFD().sync();}tail=" "+quote(request.getAbsolutePath());
        }
        if(!Arrays.asList("status","charging-on","charging-restore","notifications-apply","notifications-restore","restore-all").contains(action))throw new IllegalArgumentException();
        String command="export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\nexport CLASSPATH="+quote(c.getApplicationInfo().sourceDir)+"\n/system/bin/app_process /system/bin "+ShellEntry.class.getName()+" direct "+action+tail;
        String output;try{output=exec(40,"/system/xbin/su","-c",command);}catch(Exception e){if(!action.equals("status"))try{direct(c,"status");}catch(Exception ignored){}throw e;}
        int mark=output.lastIndexOf("BOW_RESULT=");if(mark<0)throw new IOException("操作未返回状态");
        JSONObject result=new JSONObject(output.substring(mark+11).trim());c.getSharedPreferences("runtime",0).edit().putString("direct",result.toString()).putInt("root_boot",bootCount(c)).putLong("root_checked",SystemClock.elapsedRealtime()).commit();return result;
    }
    static String notificationStatus(Context c){
        JSONObject j=directState(c);
        if(!j.has("read_at"))return "未读取";
        if(j.optBoolean("notification_conflict"))return "外部已改动";
        if(j.optBoolean("notification_pending"))return "未完成，可恢复";
        if(!j.optBoolean("notification_owned"))return "默认名单";
        if(!j.optBoolean("notification_verified"))return "需重新应用";
        JSONObject selected=j.optJSONObject("selection");boolean matches=Config.prefs(c).getBoolean("notifications",false)&&selected!=null&&selected.optBoolean("all")==Config.prefs(c).getBoolean("notification_all",false)&&new TreeSet<>(Config.prefs(c).getStringSet("notification_apps",Collections.emptySet())).equals(jsonSet(selected.optJSONArray("packages")));
        return "已放行 "+j.optInt("notification_count")+" 项"+(matches?"":" · 待应用");
    }
    private static Set<String> jsonSet(JSONArray a){Set<String> s=new TreeSet<>();if(a!=null)for(int i=0;i<a.length();i++)s.add(a.optString(i));return s;}
    static String chargingStatus(Context c){JSONObject j=directState(c);if(!j.has("read_at"))return "未读取";return j.optBoolean("charging_hidden")?"已隐藏":"默认";}
    static String read(File file)throws Exception{try(InputStream in=new FileInputStream(file);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toString("UTF-8");}}
    static String openRootSetting(String component)throws Exception{
        return openRootSetting(component,null);
    }
    static String openRootSetting(String component,String fragment)throws Exception{
        return startRootSetting(component,fragment,false);
    }
    static String openWifiFromMenu()throws Exception{
        return startRootSetting("com.android.settings/.Settings$WifiSettings2Activity",null,true);
    }
    private static String startRootSetting(String component,String fragment,boolean keepStack)throws Exception{
        if(!Config.supported())throw new IOException("固件不匹配");
        String extra="";
        if(fragment!=null){
            if(!component.equals("com.android.settings/.SubSettings")||!Arrays.asList("com.android.settings.homepage.TopLevelSettings","com.android.settings.development.WirelessDebuggingFragment").contains(fragment))throw new IllegalArgumentException("页面不在适配范围");
            extra=" --es ':settings:show_fragment' "+quote(fragment)+" --es ':settings:show_fragment_title' "+quote(fragment.endsWith("WirelessDebuggingFragment")?"无线调试":"Android 设置");
        }
        String result=root("/system/bin/cmd activity start-activity -W --user 0 -f "+(keepStack?"0x10000000":"0x10008000")+" -n "+quote(component)+extra);
        if(result.contains("Error:")||result.contains("Exception")||(!result.contains("Status: ok")&&!result.contains("Warning: Activity not started")))throw new IOException("未能打开页面："+result);
        if(result.contains("Activity:")&&!result.contains("Activity: "+component)){
            boolean reached=false;
            for(int i=0;i<8;i++){
                String top=root("/system/bin/dumpsys activity activities | /system/bin/grep mResumedActivity");
                if(top.contains(component)){reached=true;break;}Thread.sleep(200);
            }
            if(!reached){android.util.Log.w("BetterWatchWifi",result);throw new IOException("未能停留在目标页面，请重试");}
        }
        return "已打开系统页面";
    }
}
