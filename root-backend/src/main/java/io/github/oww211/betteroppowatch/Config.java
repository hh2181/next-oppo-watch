package io.github.oww211.betteroppowatch;

import android.content.*;
import io.github.nextoppowatch.backend.DeviceCompatibility;
import org.json.*;
import java.util.*;

final class Config {
    static final String PKG="io.github.nextoppowatch.app";
    static final String[] FLAGS={"notifications","notification_all","charging","background","background_memory","background_return","background_process","background_wake","background_alarm","background_start","applist","gboard_idle_clean"};
    static final String[] SETS={"notification_apps","background_apps","applist_apps"};
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("controls",Context.MODE_PRIVATE);}
    static boolean supported(){return DeviceCompatibility.isSupported();}
    static synchronized JSONObject read(Context c){
        SharedPreferences p=prefs(c);JSONObject j=new JSONObject();
        try{
            j.put("schema",1);j.put("revision",p.getLong("revision",0));j.put("enabled",supported());
            for(String k:FLAGS)j.put(k,p.getBoolean(k,false));
            for(String k:SETS)j.put(k,new JSONArray(new TreeSet<>(p.getStringSet(k,Collections.emptySet()))));
        }catch(JSONException impossible){throw new IllegalStateException(impossible);}
        return j;
    }
    static synchronized void flag(Context c,String key,boolean value){
        if(!Arrays.asList(FLAGS).contains(key))throw new IllegalArgumentException();
        if(!prefs(c).edit().putBoolean(key,value).putLong("revision",prefs(c).getLong("revision",0)+1).commit())throw new IllegalStateException("配置保存失败");
    }
    static synchronized void packages(Context c,String key,Set<String> values){
        if(!Arrays.asList(SETS).contains(key))throw new IllegalArgumentException();
        for(String value:values)if(!value.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))throw new IllegalArgumentException("包名无效");
        if(!prefs(c).edit().putStringSet(key,new HashSet<>(values)).putLong("revision",prefs(c).getLong("revision",0)+1).commit())throw new IllegalStateException("配置保存失败");
    }
    static synchronized void reset(Context c){long revision=prefs(c).getLong("revision",0)+1;if(!prefs(c).edit().clear().putLong("revision",revision).commit())throw new IllegalStateException("配置保存失败");}
}
