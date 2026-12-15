package io.github.oww211.betteroppowatch;

import android.content.*;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.system.Os;
import android.util.AtomicFile;
import android.util.Base64;
import org.json.*;
import org.xmlpull.v1.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

/** Fixed, journalled Root operations. No framework, boot modification or general shell endpoint. */
final class DirectRoot implements AutoCloseable {
    static final String KEY="apps_systemui_notification_allownotifynotificationwhitelist";
    private static final String RUS="com.heytap.wearable.romupdate.provider.db";
    private static final Uri URI=Uri.parse("content://"+RUS+"/update_list");
    private static final String UI="com.heytap.wearable.systemui";
    private static final String PREF="/data/user_de/0/"+UI+"/shared_prefs/rus_white_list.xml";
    private static final String CHARGE="aging_test_systemui";
    private static final File DIR=new File("/data/adb/betteroppowatch");
    private static final String[] COLS={"_id","filterName","version","isOpen","md5","url","xml","binary"};
    private final Context context;private JSONObject journal;private final ExternalProvider settings,rus;
    private DirectRoot(Context c)throws Exception{context=c;settings=new ExternalProvider(c,"settings");try{rus=new ExternalProvider(c,RUS);}catch(Exception e){settings.close();throw e;}}
    public void close(){rus.close();settings.close();}
    private static final class ExternalProvider implements AutoCloseable {
        final String authority;final IBinder token=new Binder();final Object manager;final Class<?> api;final ContentProviderClient client;
        ExternalProvider(Context c,String name)throws Exception{
            authority=name;api=Class.forName("android.app.IActivityManager");manager=Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
            Object holder=api.getMethod("getContentProviderExternal",String.class,int.class,IBinder.class,String.class).invoke(manager,name,0,token,"BetterOppoWatch");
            if(holder==null)throw new IOException("系统配置服务不可用："+name);Object provider=holder.getClass().getField("provider").get(holder);
            java.lang.reflect.Constructor<?> ctor=ContentProviderClient.class.getDeclaredConstructor(ContentResolver.class,Class.forName("android.content.IContentProvider"),String.class,boolean.class);ctor.setAccessible(true);client=(ContentProviderClient)ctor.newInstance(c.getContentResolver(),provider,name,true);
        }
        public void close(){try{client.close();}catch(Exception ignored){}try{api.getMethod("removeContentProviderExternalAsUser",String.class,IBinder.class,int.class).invoke(manager,authority,token,0);}catch(Exception ignored){}}
    }
    static JSONObject run(Context c,String[] args)throws Exception{
        if(android.os.Process.myUid()!=0||!Config.supported()||args.length<2)throw new SecurityException("当前设备或 Root 状态不匹配");
        if(!"1".equals(prop("sys.boot_completed")))throw new IOException("请等待系统启动完成");
        if(!DIR.exists()&&!DIR.mkdir())throw new IOException("无法创建本地恢复记录");
        Os.chmod(DIR.getPath(),0700);
        try(RandomAccessFile f=new RandomAccessFile(new File(DIR,"controls.lock"),"rw");FileChannel channel=f.getChannel();FileLock lock=channel.tryLock()){
            if(lock==null)throw new IOException("另一项配置正在执行");
            try(DirectRoot d=new DirectRoot(c)){d.journal=d.load();String action=args[1];
            if(!action.equals("status")){d.pin(c.getPackageManager().getApplicationInfo(UI,0).sourceDir,TargetPins.SYSTEMUI);d.pin(c.getPackageManager().getApplicationInfo("com.heytap.wearable.romupdate",0).sourceDir,TargetPins.RUS);}
            switch(action){
                case "status":break;
                case "charging-on":d.charge(true);break;
                case "charging-restore":d.charge(false);break;
                case "notifications-apply":if(args.length!=3)throw new IllegalArgumentException();d.notifications(d.request(args[2]));break;
                case "notifications-restore":d.restoreNotifications();break;
                case "restore-all":d.restoreNotifications();d.charge(false);break;
                default:throw new IllegalArgumentException("不支持的固定操作");
            }
            return d.status();}
        }
    }
    private static String prop(String name)throws Exception{return (String)Class.forName("android.os.SystemProperties").getMethod("get",String.class).invoke(null,name);}
    private JSONObject load()throws Exception{AtomicFile a=new AtomicFile(new File(DIR,"controls.json"));try{return new JSONObject(new String(a.readFully(),StandardCharsets.UTF_8));}catch(FileNotFoundException absent){return new JSONObject();}}
    private void save()throws Exception{
        AtomicFile a=new AtomicFile(new File(DIR,"controls.json"));FileOutputStream out=a.startWrite();
        try{out.write(journal.toString().getBytes(StandardCharsets.UTF_8));a.finishWrite(out);Os.chmod(new File(DIR,"controls.json").getPath(),0600);}catch(Exception e){a.failWrite(out);throw e;}
    }
    private void pin(String path,String expected)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");try(InputStream in=new FileInputStream(path)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
        StringBuilder hex=new StringBuilder();for(byte v:md.digest())hex.append(String.format(Locale.ROOT,"%02x",v&255));
        if(!expected.equals(hex.toString()))throw new IOException("系统代码版本不匹配，未修改配置");
    }
    private void charge(boolean on)throws Exception{
        String current=global(CHARGE);JSONObject record=journal.optJSONObject("charging");
        if(on){
            if(record==null||!record.optBoolean("owned")){record=new JSONObject();record.put("original",current==null?JSONObject.NULL:current);record.put("owned",true);journal.put("charging",record);save();}
            else if(!"1".equals(current)&&!Objects.equals(nullable(record,"original"),current))throw new IOException("充电配置已被其他工具改变，请先检查当前值");
            putGlobal(CHARGE,"1");
            if(!"1".equals(global(CHARGE)))throw new IOException("充电设置回读不一致");
        }else if(record!=null&&record.optBoolean("owned")){
            String original=nullable(record,"original");
            if(!"1".equals(current)&&!Objects.equals(original,current))throw new IOException("检测到外部充电配置变更，未覆盖");
            putGlobal(CHARGE,original);
            if(!Objects.equals(original,global(CHARGE)))throw new IOException("充电原值回读不一致");
            record.put("owned",false);save();
        }
        save();
    }
    private static String nullable(JSONObject j,String k){return j.isNull(k)?null:j.optString(k,null);}
    private String global(String key)throws Exception{try(Cursor c=settings.client.query(Uri.parse("content://settings/global/"+key),new String[]{"value"},null,null,null)){if(c==null)throw new IOException("设置服务未返回数据");return c.moveToFirst()?c.getString(0):null;}}
    private void putGlobal(String key,String value)throws Exception{Uri uri=Uri.parse("content://settings/global");if(value==null)settings.client.delete(Uri.withAppendedPath(uri,key),null,null);else{ContentValues values=new ContentValues();values.put("name",key);values.put("value",value);if(settings.client.insert(uri,values)==null)throw new IOException("系统设置写入失败");}}
    private JSONObject request(String path)throws Exception{
        File f=new File(path).getCanonicalFile();File expected=new File("/data/user/0/"+Config.PKG+"/files/direct-notify.json").getCanonicalFile();
        if(!f.equals(expected)||f.length()>65536)throw new SecurityException("配置文件位置无效");
        ApplicationInfo app=context.getPackageManager().getApplicationInfo(Config.PKG,0);if(Os.stat(f.getPath()).st_uid!=app.uid)throw new SecurityException("配置文件身份无效");
        JSONObject input=new JSONObject(Backend.read(f));JSONObject normalized=new JSONObject();normalized.put("all",input.optBoolean("all"));
        TreeSet<String> packages=new TreeSet<>();JSONArray values=input.optJSONArray("packages");
        if(values!=null)for(int i=0;i<values.length();i++){String pkg=values.getString(i);if(!pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))throw new IOException("应用包名无效");packages.add(pkg);}
        normalized.put("packages",new JSONArray(packages));return normalized;
    }
    private JSONObject row()throws Exception{
        try(Cursor c=rus.client.query(URI,COLS,"filterName=?",new String[]{KEY},null)){
            if(c==null)throw new IOException("厂商配置服务不可用");if(c.getCount()>1)throw new IOException("该通知配置存在重复记录，未修改");if(!c.moveToFirst())return null;
            JSONObject j=new JSONObject();for(int i=0;i<COLS.length;i++){
                if(c.isNull(i))j.put(COLS[i],JSONObject.NULL);
                else if(c.getType(i)==Cursor.FIELD_TYPE_BLOB)j.put(COLS[i],Base64.encodeToString(c.getBlob(i),Base64.NO_WRAP));
                else j.put(COLS[i],c.getString(i));
            }return j;
        }
    }
    private boolean same(JSONObject a,JSONObject b){return a==null?b==null:b!=null&&a.toString().equals(b.toString());}
    private ContentValues values(JSONObject j,boolean includeId)throws Exception{
        ContentValues v=new ContentValues();for(String k:COLS){if(k.equals("_id")&&!includeId)continue;if(!j.has(k))continue;
            if(j.isNull(k))v.putNull(k);else if(k.equals("binary"))v.put(k,Base64.decode(j.getString(k),Base64.NO_WRAP));else v.put(k,j.getString(k));
        }return v;
    }
    private void replace(JSONObject before,JSONObject after)throws Exception{
        if(!same(before,row()))throw new IOException("通知配置已被其他工具或系统更新改变，未覆盖");
        ArrayList<ContentProviderOperation> ops=new ArrayList<>();
        ContentProviderOperation.Builder assertion=ContentProviderOperation.newAssertQuery(URI).withSelection("filterName=?",new String[]{KEY}).withExpectedCount(before==null?0:1);
        if(before!=null)assertion.withValues(values(before,true));ops.add(assertion.build());
        if(after==null){if(before!=null)ops.add(ContentProviderOperation.newDelete(URI).withSelection("filterName=?",new String[]{KEY}).withExpectedCount(1).build());}
        else if(before==null)ops.add(ContentProviderOperation.newInsert(URI).withValues(values(after,true)).build());
        else ops.add(ContentProviderOperation.newUpdate(URI).withSelection("filterName=?",new String[]{KEY}).withValues(values(after,false)).withExpectedCount(1).build());
        rus.client.applyBatch(ops);
    }
    private TreeSet<String> parseXml(String xml)throws Exception{
        if(xml==null||xml.isEmpty())return null;TreeSet<String> result=new TreeSet<>();XmlPullParser parser=XmlPullParserFactory.newInstance().newPullParser();parser.setInput(new StringReader(xml));
        for(int type=parser.getEventType();type!=XmlPullParser.END_DOCUMENT;type=parser.next())if(type==XmlPullParser.START_TAG&&parser.getName().equals("white_list"))result.add(parser.nextText());return result;
    }
    private TreeSet<String> prefs()throws Exception{
        File f=new File(PREF);if(!f.exists())return null;XmlPullParser parser=XmlPullParserFactory.newInstance().newPullParser();TreeSet<String> result=null;boolean inside=false;
        try(InputStream in=new FileInputStream(f)){parser.setInput(in,"UTF-8");for(int type=parser.getEventType();type!=XmlPullParser.END_DOCUMENT;type=parser.next()){
            if(type==XmlPullParser.START_TAG&&parser.getName().equals("set")){inside=KEY.equals(parser.getAttributeValue(null,"name"));if(inside)result=new TreeSet<>();}
            else if(type==XmlPullParser.START_TAG&&inside&&parser.getName().equals("string"))result.add(parser.nextText());
            else if(type==XmlPullParser.END_TAG&&parser.getName().equals("set"))inside=false;
        }}return result;
    }
    private TreeSet<String> defaults()throws Exception{
        String apk=context.getPackageManager().getApplicationInfo(Config.PKG,0).sourceDir;
        try(java.util.zip.ZipFile z=new java.util.zip.ZipFile(apk)){
            java.util.zip.ZipEntry entry=z.getEntry("assets/notification-defaults.json");
            if(entry==null)throw new IOException("缺少内置默认通知名单资源");
            try(InputStream in=z.getInputStream(entry);ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)bytes.write(b,0,n);return set(new JSONArray(bytes.toString("UTF-8")));
            }
        }
    }
    private static TreeSet<String> set(JSONArray a){TreeSet<String> s=new TreeSet<>();if(a!=null)for(int i=0;i<a.length();i++)s.add(a.optString(i));return s;}
    private String log()throws Exception{return Backend.exec(4,"/system/bin/logcat","-d","-v","threadtime","-t","600","-s","RUS:I");}
    private int nextVersion(JSONObject current)throws Exception{
        int n=Math.max(journal.optInt("counter",0),current==null?0:current.optInt("version",0));
        boolean target=false;Pattern version=Pattern.compile("update version=(\\d+) mVersion=(null|\\d+)");
        for(String line:log().split("\n")){if(line.contains("[RomUpdateService]filterName:"))target=line.contains(KEY);if(!target)continue;Matcher m=version.matcher(line);if(m.find()){n=Math.max(n,Integer.parseInt(m.group(1)));if(!m.group(2).equals("null"))n=Math.max(n,Integer.parseInt(m.group(2)));}}
        if(n>Integer.MAX_VALUE-10)throw new IOException("通知配置版本过高，未修改");journal.put("counter",n+1);save();return n+1;
    }
    private String pid()throws Exception{return Backend.exec(3,"/system/bin/pidof",UI).trim();}
    private JSONObject push(JSONObject current,Set<String> packages,JSONObject record)throws Exception{return push(current,packages,record,0);}
    private JSONObject push(JSONObject current,Set<String> packages,JSONObject record,int retry)throws Exception{
        int version=nextVersion(current);JSONObject updated=current==null?new JSONObject():new JSONObject(current.toString());updated.put("filterName",KEY);updated.put("version",String.valueOf(version));updated.put("isOpen","1");
        StringBuilder xml=new StringBuilder("<config>");for(String pkg:packages){if(!pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))throw new IOException("原通知名单含无法处理的条目");xml.append("<white_list>").append(pkg).append("</white_list>");}xml.append("</config>");updated.put("xml",xml.toString());
        record.put("pending",true);record.put("planned",updated);record.put("before",current==null?JSONObject.NULL:current);save();
        replace(current,updated);JSONObject written=row();record.put("last_row",written);record.remove("planned");record.remove("before");save();
        String broadcast=Backend.exec(5,"/system/bin/am","broadcast","--user","0","-a","oppo.intent.action.ROM_UPDATE_CONFIG_SUCCESS","-p",UI,"--esal","ROM_UPDATE_CONFIG_LIST",KEY);record.put("broadcast_result",broadcast);save();
        if(!broadcast.contains("Broadcast completed"))throw new IOException("通知更新广播未完成；恢复记录已保留");
        String process=pid();Pattern ack=Pattern.compile("\\s"+Pattern.quote(process)+"\\s+\\d+\\s+I\\s+RUS\\s*:\\s*\\[RomUpdateWhiteListParser\\]update version="+version+" mVersion=(null|\\d+) xml is exist == true");
        long until=SystemClock.elapsedRealtime()+7000;boolean accepted=false;
        do{
            Matcher match=ack.matcher(log());while(match.find()){
                if(match.group(1).equals("null")||Long.parseLong(match.group(1))<version)accepted=true;
                else if(retry==0){journal.put("counter",Math.max(journal.optInt("counter"),Integer.parseInt(match.group(1))));save();return push(written,packages,record,retry+1);}
            }
            if(accepted&&packages.equals(prefs())){record.put("pending",false);record.put("verified_pid",process);record.put("packages",new JSONArray(new TreeSet<>(packages)));record.put("verified_at",System.currentTimeMillis());save();return written;}
            Thread.sleep(150);
        }while(SystemClock.elapsedRealtime()<until);
        throw new IOException("厂商通知服务未确认更新；恢复记录已保留，可点恢复原通知名单");
    }
    private JSONObject recoverExpected(JSONObject record)throws Exception{
        JSONObject current=row();
        if(record.optBoolean("restoring_row")){
            JSONObject original=record.isNull("original_row")?null:record.optJSONObject("original_row");
            if(same(current,original)){record.put("owned",false);record.put("pending",false);record.remove("last_row");record.remove("selection");record.remove("restoring_row");save();return current;}
        }
        if(record.has("planned")){
            JSONObject planned=record.getJSONObject("planned"),before=record.isNull("before")?null:record.optJSONObject("before");
            if(same(current,before))return current;
            if(current!=null&&current.optString("xml").equals(planned.optString("xml"))&&current.optString("version").equals(planned.optString("version"))){record.put("last_row",current);record.remove("planned");record.remove("before");save();return current;}
            throw new IOException("中断后发现外部通知配置变更，恢复记录已保留");
        }
        JSONObject expected=record.optJSONObject("last_row");if(!same(current,expected))throw new IOException("通知配置存在外部变更，未覆盖；恢复记录已保留");return current;
    }
    private void notifications(JSONObject spec)throws Exception{
        JSONObject current=row(),record=journal.optJSONObject("notifications");TreeSet<String> baseline;
        if(record==null||!record.optBoolean("owned")){
            baseline=current==null?null:parseXml(nullable(current,"xml"));if(baseline==null)baseline=prefs();if(baseline==null)baseline=defaults();
            record=new JSONObject();record.put("original_row",current==null?JSONObject.NULL:current);record.put("baseline",new JSONArray(baseline));record.put("owned",true);record.put("last_row",current==null?JSONObject.NULL:current);journal.put("notifications",record);save();
        }else{current=recoverExpected(record);baseline=set(record.getJSONArray("baseline"));if(!record.optBoolean("owned")){notifications(spec);return;}}
        TreeSet<String> chosen=set(spec.getJSONArray("packages"));if(spec.optBoolean("all"))for(ApplicationInfo app:context.getPackageManager().getInstalledApplications(0))if((app.flags&(ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0)chosen.add(app.packageName);
        TreeSet<String> desired=new TreeSet<>(baseline);desired.addAll(chosen);push(current,desired,record);record.put("selection",spec);save();
    }
    private void restoreNotifications()throws Exception{
        JSONObject record=journal.optJSONObject("notifications");if(record==null||!record.optBoolean("owned"))return;
        JSONObject current=recoverExpected(record);if(!record.optBoolean("owned"))return;TreeSet<String> baseline=set(record.getJSONArray("baseline"));JSONObject written=push(current,baseline,record);
        JSONObject original=record.isNull("original_row")?null:record.getJSONObject("original_row");record.put("restoring_row",true);save();replace(written,original);if(!same(original,row()))throw new IOException("通知原始记录回读不一致");
        record.put("owned",false);record.put("pending",false);record.remove("last_row");record.remove("selection");record.remove("restoring_row");save();
    }
    private JSONObject status()throws Exception{
        JSONObject result=new JSONObject();String value=global(CHARGE);result.put("charging_value",value==null?JSONObject.NULL:value);result.put("charging_hidden","1".equals(value));JSONObject charge=journal.optJSONObject("charging");result.put("charging_owned",charge!=null&&charge.optBoolean("owned"));
        JSONObject record=journal.optJSONObject("notifications");boolean owned=record!=null&&record.optBoolean("owned");result.put("notification_owned",owned);result.put("notification_verified",false);result.put("notification_pending",owned&&record.optBoolean("pending"));
        if(owned){JSONObject current=row();boolean intact=same(current,record.optJSONObject("last_row"));result.put("notification_conflict",!intact);result.put("notification_count",record.optJSONArray("packages")==null?0:record.getJSONArray("packages").length());result.put("selection",record.optJSONObject("selection"));
            result.put("notification_verified",intact&&!record.optBoolean("pending")&&pid().equals(record.optString("verified_pid"))&&set(record.optJSONArray("packages")).equals(prefs()));}
        result.put("read_at",System.currentTimeMillis());result.put("boot",Integer.parseInt(global("boot_count")));return result;
    }
}
