package io.github.oww211.betteroppowatch;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.*;
import android.util.Xml;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Uses the existing TLS ADB service; never changes authentication or runs a daemon. */
final class WirelessAdbRoot {
    private final Context context;private final Class<?> api;private final Object manager;
    private WirelessAdbRoot(Context c)throws Exception{
        context=c;api=Class.forName("android.debug.IAdbManager");
        IBinder binder=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"adb");
        if(binder==null)throw new IOException("系统 ADB 服务不可用");
        manager=Class.forName("android.debug.IAdbManager$Stub").getMethod("asInterface",IBinder.class).invoke(null,binder);
    }
    private Object invoke(String method,Class<?>[] types,Object...args)throws Exception{
        try{return api.getMethod(method,types).invoke(manager,args);}catch(InvocationTargetException e){Throwable cause=e.getCause();throw new IOException(cause==null?"系统 ADB 调用失败":cause.toString());}
    }
    private static String prop(String name)throws Exception{return (String)Class.forName("android.os.SystemProperties").getMethod("get",String.class).invoke(null,name);}
    private static String setting(String...args)throws Exception{
        String[] command=new String[args.length+1];command[0]="/system/bin/settings";System.arraycopy(args,0,command,1,args.length);return Backend.exec(5,command).trim();
    }
    private static String token(WifiInfo info)throws Exception{
        if(info==null||info.getNetworkId()<0||info.getBSSID()==null||info.getBSSID().isEmpty()||info.getBSSID().equals("02:00:00:00:00:00"))return "";
        String identity=info.getNetworkId()+"\n"+info.getBSSID()+"\n"+info.getSSID();
        byte[] hash=MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));StringBuilder out=new StringBuilder();
        for(byte b:hash)out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();
    }
    private WifiInfo wifi(){return ((WifiManager)context.getSystemService(Context.WIFI_SERVICE)).getConnectionInfo();}
    private boolean activeWifi(){NetworkInfo n=((ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE)).getActiveNetworkInfo();return n!=null&&n.isConnected()&&n.getType()==ConnectivityManager.TYPE_WIFI;}
    private int port()throws Exception{return (Integer)invoke("getAdbWirelessPort",new Class<?>[0]);}
    private static Boolean trusted(String bssid){
        if(bssid==null)return null;
        File file=new File("/data/misc/adb/adb_temp_keys.xml");if(!file.exists())return false;
        // Read only network entries. Host public keys never enter the result or logs.
        try(FileInputStream in=new FileInputStream(file)){
            XmlPullParser parser=Xml.newPullParser();parser.setInput(in,"UTF-8");
            for(int event=parser.getEventType();event!=XmlPullParser.END_DOCUMENT;event=parser.next())
                if(event==XmlPullParser.START_TAG&&"wifiAP".equals(parser.getName())&&bssid.equals(parser.getAttributeValue(null,"bssid")))return true;
            return false;
        }catch(Exception unreadable){return null;}
    }
    private JSONObject state()throws Exception{
        WifiInfo info=wifi();String current=token(info);boolean connected=activeWifi()&&!current.isEmpty();
        boolean enabled="1".equals(setting("get","global","adb_wifi_enabled")),tls="1".equals(prop("persist.adb.tls_server.enable"));int port=port();
        JSONObject out=new JSONObject().put("api",1).put("read_at",SystemClock.elapsedRealtime()).put("boot_id",Backend.read(new File("/proc/sys/kernel/random/boot_id")).trim())
            .put("supported",invoke("isAdbWifiSupported",new Class<?>[0])).put("active_wifi",connected).put("enabled",enabled).put("tls_enabled",tls).put("port",port).put("ready",connected&&enabled&&tls&&port>0);
        if(connected){
            String ssid=info.getSSID();if(ssid==null||ssid.equals("<unknown ssid>"))ssid="当前热点";else if(ssid.length()>1&&ssid.startsWith("\"")&&ssid.endsWith("\""))ssid=ssid.substring(1,ssid.length()-1);
            int ip=info.getIpAddress();String address=(ip&255)+"."+((ip>>>8)&255)+"."+((ip>>>16)&255)+"."+((ip>>>24)&255);
            out.put("ssid",ssid).put("ip",address).put("network_token",current);Boolean remembered=trusted(info.getBSSID());out.put("trusted_known",remembered!=null);if(remembered!=null)out.put("trusted",remembered);
            if(out.getBoolean("ready")&&!address.equals("0.0.0.0"))out.put("endpoint",address+":"+port);
        }
        return out;
    }
    static JSONObject control(Context c,String[] args)throws Exception{
        if(android.os.Process.myUid()!=0||!Config.supported()||args.length<2)throw new SecurityException("当前设备或 Root 状态不匹配");
        String action=args[1];boolean enable=action.equals("enable");
        if(enable){if(args.length!=4||(!args[2].equals("once")&&!args[2].equals("remember"))||!args[3].matches("[0-9a-f]{64}"))throw new SecurityException("无线调试参数无效");}
        else if(args.length!=2||(!action.equals("status")&&!action.equals("disable")))throw new SecurityException("不支持的无线调试操作");
        WirelessAdbRoot control=new WirelessAdbRoot(c);if(action.equals("status"))return control.state();
        if(action.equals("disable")){
            setting("put","global","adb_wifi_enabled","0");long until=SystemClock.elapsedRealtime()+5000;
            while(SystemClock.elapsedRealtime()<until&&("1".equals(prop("persist.adb.tls_server.enable"))||control.port()>0))Thread.sleep(200);
            JSONObject result=control.state();if(result.getBoolean("enabled")||result.getBoolean("tls_enabled")||result.getInt("port")>0)throw new IOException("关闭尚未确认，请重新读取状态");return result;
        }
        JSONObject before=control.state();if(!before.getBoolean("supported"))throw new IOException("固件未提供无线调试服务");
        if(!before.getBoolean("active_wifi"))throw new IOException("请先连接 Wi-Fi，再重新开启");
        if(!args[3].equals(before.optString("network_token")))throw new IOException("Wi-Fi 已变化，请重新确认当前热点");
        boolean remember=args[2].equals("remember");
        if(before.getBoolean("enabled")){
            if(remember&&!before.optBoolean("trusted"))throw new IOException("请先关闭无线调试，再选择记住此热点重新开启");
            if(!before.getBoolean("ready"))throw new IOException("服务尚未就绪，请先关闭后重试");return before;
        }
        WifiInfo current=control.wifi();if(!control.activeWifi()||!args[3].equals(token(current)))throw new IOException("Wi-Fi 已变化，请重新确认当前热点");
        boolean started=false;
        try{
            control.invoke("allowWirelessDebugging",new Class<?>[]{boolean.class,String.class},remember,current.getBSSID());started=true;
            long until=SystemClock.elapsedRealtime()+8000;
            while(SystemClock.elapsedRealtime()<until){
                if(control.port()>0&&"1".equals(prop("persist.adb.tls_server.enable"))){
                    JSONObject result=control.state();if(result.getBoolean("ready")&&args[3].equals(result.optString("network_token")))return result;
                    throw new IOException("Wi-Fi 或调试状态已变化，请重新确认");
                }
                Thread.sleep(200);
            }
            throw new IOException("无线调试未就绪，请检查 Wi-Fi 后重试");
        }catch(Exception failure){if(started)try{setting("put","global","adb_wifi_enabled","0");}catch(Exception ignored){}throw failure;}
    }
}
