package io.github.oww211.betteroppowatch;

import android.system.Os;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.regex.*;

/** Fixed density operations with an independent original-value journal. */
final class DisplayWidthRoot {
    private static final File DIR=new File("/data/adb/betteroppowatch");
    private static final File JOURNAL=new File(DIR,"display.json");
    private static JSONObject load()throws Exception{
        try{return new JSONObject(new String(new AtomicFile(JOURNAL).readFully(),StandardCharsets.UTF_8));}
        catch(FileNotFoundException absent){return new JSONObject();}
    }
    private static void save(JSONObject record)throws Exception{
        AtomicFile a=new AtomicFile(JOURNAL);FileOutputStream stream=a.startWrite();
        try{stream.write(record.toString().getBytes(StandardCharsets.UTF_8));a.finishWrite(stream);Os.chmod(JOURNAL.getPath(),0600);}catch(Exception e){a.failWrite(stream);throw e;}
    }
    private static Integer nullable(JSONObject j,String key)throws Exception{return !j.has(key)||j.isNull(key)?null:j.getInt(key);}
    private static void put(JSONObject j,String key,Integer value)throws Exception{j.put(key,value==null?JSONObject.NULL:value);}
    private static final class Current {
        int width,height,physicalDensity,density;Integer override;
        JSONObject json()throws Exception{
            JSONObject j=new JSONObject().put("pixel_width",width).put("pixel_height",height).put("physical_density",physicalDensity).put("density",density);
            j.put("width_dp",Math.round(Math.min(width,height)*160f/density));put(j,"override_density",override);return j;
        }
    }
    private static Current current()throws Exception{
        String size=Backend.exec(4,"/system/bin/cmd","window","size"),density=Backend.exec(4,"/system/bin/cmd","window","density");
        Matcher pixels=Pattern.compile("Physical size:\\s*(\\d+)x(\\d+)").matcher(size),original=Pattern.compile("Physical density:\\s*(\\d+)").matcher(density);
        if(!pixels.find()||!original.find())throw new IOException("无法解析当前显示参数，未修改");
        Current c=new Current();c.width=Integer.parseInt(pixels.group(1));c.height=Integer.parseInt(pixels.group(2));c.physicalDensity=Integer.parseInt(original.group(1));
        Matcher resized=Pattern.compile("Override size:\\s*(\\d+)x(\\d+)").matcher(size);if(resized.find()){c.width=Integer.parseInt(resized.group(1));c.height=Integer.parseInt(resized.group(2));}
        Matcher overridden=Pattern.compile("Override density:\\s*(\\d+)").matcher(density);c.override=overridden.find()?Integer.valueOf(overridden.group(1)):null;
        c.density=c.override==null?c.physicalDensity:c.override;if(c.width<=0||c.height<=0||c.density<=0)throw new IOException("显示参数无效，未修改");return c;
    }
    // A.142 drops the override whenever the requested density equals the physical density.
    private static Integer canonical(Integer override,int physical){
        return override!=null&&override==physical?null:override;
    }

    private static boolean matches(Current current,JSONObject record,String key)throws Exception{
        return Objects.equals(current.override,canonical(nullable(record,key),current.physicalDensity));
    }

    private static void finish(JSONObject record,Current current)throws Exception{
        put(record,"last_override",current.override);
        record.put("pending",false);
        record.remove("before_override");
        record.remove("planned_override");
        if(matches(current,record,"original_override"))record.put("owned",false);
    }

    private static boolean reconcile(JSONObject record,Current current)throws Exception{
        if(!record.optBoolean("owned"))return false;
        if(matches(current,record,"original_override")&&
                (record.optBoolean("pending")||!matches(current,record,"last_override"))){
            finish(record,current);
            return true;
        }
        if(record.optBoolean("pending")&&
                (matches(current,record,"planned_override")||matches(current,record,"before_override"))){
            finish(record,current);
            return true;
        }
        return false;
    }

    private static boolean conflict(JSONObject record,Current current)throws Exception{
        return record.optBoolean("owned")&&(record.optBoolean("pending")||!matches(current,record,"last_override"));
    }

    private static Current change(JSONObject record,Current before,Integer target)throws Exception{
        record.put("pending",true);put(record,"before_override",before.override);put(record,"planned_override",target);save(record);
        Backend.exec(5,"/system/bin/cmd","window","density",target==null?"reset":String.valueOf(target));
        Current after=current();if(!Objects.equals(after.override,target))throw new IOException("密度回读不一致，恢复记录已保留");
        finish(record,after);
        save(record);
        return after;
    }
    static JSONObject control(String[] args)throws Exception{
        if(android.os.Process.myUid()!=0||!Config.supported()||args.length<2)throw new SecurityException("当前设备或 Root 状态不匹配");
        String action=args[1];Integer requested=null;
        if(action.equals("apply")){
            if(args.length!=3||!args[2].matches("[0-9]{2,3}"))throw new IOException("请输入 160–600 之间的整数 dp");
            requested=Integer.valueOf(args[2]);if(requested<160||requested>600)throw new IOException("宽度范围为 160–600 dp");
        }else if(action.equals("accept-current")){
            if(args.length!=3||!args[2].matches("default|[1-9][0-9]{1,3}"))throw new IOException("请重新读取当前宽度");
        }else if(args.length!=2||(!action.equals("status")&&!action.equals("restore")&&!action.equals("default")))throw new SecurityException("不支持的显示操作");
        if(!DIR.exists()&&!DIR.mkdirs())throw new IOException("无法保存显示原值");Os.chmod(DIR.getPath(),0700);
        try(RandomAccessFile f=new RandomAccessFile(new File(DIR,"display.lock"),"rw");FileLock lock=f.getChannel().tryLock()){
            if(lock==null)throw new IOException("另一项显示操作正在执行");
            Current now=current();JSONObject record=load();
            if(reconcile(record,now))save(record);
            if(action.equals("accept-current")){
                String actual=now.override==null?"default":now.override.toString();
                if(!actual.equals(args[2]))throw new IOException("当前密度再次变化，请重新读取后确认");
                if(conflict(record,now)){finish(record,now);save(record);}
            }else if(!action.equals("status")){
                if(conflict(record,now))throw new IOException("当前密度与记录不同，请先读取当前宽度，再选择「按当前密度继续」");
                if(!action.equals("restore")||record.optBoolean("owned")){
                    Integer target=action.equals("restore")?nullable(record,"original_override"):null;
                    if(requested!=null){
                        target=Math.round(Math.min(now.width,now.height)*160f/requested);
                        if(target<72||target>480)throw new IOException("该宽度超出本机允许的密度范围，未修改");
                    }
                    target=canonical(target,now.physicalDensity);
                    if(!Objects.equals(now.override,target)){
                        if(!record.optBoolean("owned")){
                            record=new JSONObject().put("owned",true);
                            put(record,"original_override",now.override);put(record,"last_override",now.override);
                        }
                        now=change(record,now,target);
                    }else if(action.equals("restore")){
                        finish(record,now);save(record);
                    }
                }
            }
            JSONObject result=now.json();result.put("read_at",System.currentTimeMillis()).put("owned",record.optBoolean("owned")).put("pending",record.optBoolean("pending"));
            result.put("conflict",conflict(record,now));
            if(record.optBoolean("owned"))put(result,"original_override",nullable(record,"original_override"));return result;
        }
    }
}
