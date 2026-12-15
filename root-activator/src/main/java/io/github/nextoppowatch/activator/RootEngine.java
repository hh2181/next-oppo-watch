package io.github.nextoppowatch.activator;

import android.annotation.TargetApi;
import android.content.Context;
import android.net.*;
import android.net.wifi.WifiManager;
import android.content.pm.PackageInstaller;
import android.os.*;
import android.os.storage.StorageManager;
import android.system.Os;
import com.ghost.exploit.Native;
import java.io.*;
import java.net.*;
import java.lang.reflect.Method;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

final class RootEngine {
    static final String TARGET = "/system/lib/liblog.so";
    static final String ORIGINAL = TapRootManifest.CLEAN_LIBLOG_SHA;
    final EngineService service;
    final Materials materials;
    final Map<Integer,Byte> expected = new HashMap<>();
    byte[] original;
    Boolean originalWifi;
    RootEngine(EngineService service, Materials materials) { this.service = service; this.materials = materials; this.originalWifi=service.previousWifiToRestore(); }

    @TargetApi(Build.VERSION_CODES.P)
    void run(boolean checkOnly) throws Exception {
        Context c = service;
        service.phase("检查设备与运行状态", 5);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !Build.MODEL.equals("OWW211") || !Build.DISPLAY.equals("OWW211_11_A.142")
                || !Os.uname().release.equals("5.4.134-perf-00522-gb29f81177a79")
                || !Build.SUPPORTED_ABIS[0].equals("armeabi-v7a")) throw new IOException("型号、系统或内核不匹配，已停止");
        if (!FilesUtil.property("sys.boot_completed").equals("1")) throw new IOException("请等待系统启动完成");
        service.log("App UID=" + android.os.Process.myUid() + "；boot=" + ActivationState.boot(c));
        materials.verifyNative(c);
        byte[] read = Native.dfReadOrig(TARGET, 0, 16);
        byte[] javaRead = Arrays.copyOf(FilesUtil.read(new File(TARGET)), 16);
        if (!Arrays.equals(read, javaRead)) throw new IOException("原生读取校验失败");
        if (checkOnly) {
            service.log("JNI 读取正常；Wi-Fi state=" + ((WifiManager)c.getSystemService(Context.WIFI_SERVICE)).getWifiState());
            if (!FilesUtil.sha(new File(ActivationState.BOOTSTRAP_PATH)).equals(TapRootManifest.R_SH_SHA))
                throw new IOException("首次引导脚本 /data/local/tmp/r.sh 缺失或版本不同，请先通过 ADB 推送 r.sh");
            File image = new File(Environment.getExternalStorageDirectory(), "m.img");
            if (image.isFile()) {
                if (!FilesUtil.sha(image).equals(TapRootManifest.M_IMG_SHA))
                    throw new IOException("已有 /sdcard/m.img 与预期不同，请移除后重试");
                service.log("引导脚本和 /sdcard/m.img 已核对");
            } else {
                service.log("引导脚本已核对；/sdcard/m.img 将在激活时自动释放");
            }
            boolean libBackup = materials.tryBackupCleanLiblog();
            service.log(libBackup ? "原版 liblog.so 备份已就绪" : "当前 liblog.so 非原版且尚无备份");
            boolean magiskReady = materials.tryPrepareMagiskRuntime();
            service.log(magiskReady ? "Magisk 30.7 运行时已就绪" : "尚未检测到 Magisk 30.7，请先在「资源」页下载或扫描");
            probeServices();
            service.checked(magiskReady ? "接口与运行材料检查完成" : "接口正常；激活前请先在「资源」页准备 Magisk 30.7");
            return;
        }
        if (RootChannel.alive()) {
            service.log("已有真实 UID 0 通道，跳过全部页缓存写入");
            materials.tryBackupCleanLiblog();
            if (!new File("/debug_ramdisk/magisk").isFile()) {
                materials.prepareMagiskRuntime();
                materials.ensureCleanLiblog();
                materials.writeRuntimeChecksumFile();
            }
            startMagisk(); return;
        }
        materials.prepareMagiskRuntime();
        if (service.ownsPreviousWrites() && materials.tryBackupCleanLiblog() && matchesCompletePatch()) {
            materials.writeRuntimeChecksumFile();
            verifyBootstrap();
            service.log("本次开机的全部写入和入口仍完全一致，只继续接力，不重复写入");
            service.markEntryVerified();
            acquireRoot();startMagisk();return;
        }
        service.assertMayWrite();
        // Some Android 11 app domains cannot read selinuxfs at all. A denied
        // diagnostic is not evidence of an existing Root session. The exact
        // original-library hash and durable same-boot write latch remain required.
        String enforcing=null;
        try{enforcing=FilesUtil.exec(3,"/system/bin/getenforce");}
        catch(Exception denied){service.log("系统未开放 SELinux 状态读取；继续使用原始库与任务记录校验");}
        if(enforcing!=null&&!enforcing.equals("Enforcing"))throw new IOException("已有未接管的临时权限状态，请正常重启后再试");
        original = FilesUtil.read(new File(TARGET));
        if (!FilesUtil.sha(original).equals(ORIGINAL)) throw new IOException("日志库不是已核对的原始版本，请重启后再试");
        materials.ensureCleanLiblog();
        materials.writeRuntimeChecksumFile();
        verifyBootstrap();
        service.phase("准备本机执行环境", 12);
        byte[] key = new byte[32]; for (int i=0;i<32;i++) key[i]=(byte)i;
        Cipher decrypt = Cipher.getInstance("AES/ECB/NoPadding");
        decrypt.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"));
        IpSecManager manager = (IpSecManager)c.getSystemService(Context.IPSEC_SERVICE);
        try (IpSecManager.UdpEncapsulationSocket udp = manager.openUdpEncapsulationSocket();
             IpSecManager.SecurityParameterIndex spi = manager.allocateSecurityParameterIndex(InetAddress.getByName("127.0.0.1"))) {
            int port; try (DatagramSocket socket = new DatagramSocket()) { port = socket.getLocalPort(); }
            try (IpSecTransform transform = new IpSecTransform.Builder(c)
                    .setEncryption(new IpSecAlgorithm(IpSecAlgorithm.CRYPT_AES_CBC, key))
                    .setIpv4Encapsulation(udp, port)
                    .buildTransportModeTransform(InetAddress.getByName("127.0.0.1"), spi)) {
                List<Write> one = plan(0,17,true), two = plan(18,27,false);
                stage("主体 1/2", one, decrypt, udp.getPort(), port, spi.getSpi(), 16);
                verify(false);
                stage("主体 2/2", two, decrypt, udp.getPort(), port, spi.getSpi(), 43);
                verify(false);
                service.phase("更新最终入口", 68);
                stage("最终入口", Collections.singletonList(new Write(0x3f64,"h1")), decrypt,udp.getPort(),port,spi.getSpi(),68);
                verify(true);
                service.markEntryVerified();
            }
        }
        acquireRoot();
        startMagisk();
    }
    void verifyBootstrap() throws Exception {
        if (!FilesUtil.sha(new File(ActivationState.BOOTSTRAP_PATH)).equals(TapRootManifest.R_SH_SHA))
            throw new IOException("首次引导脚本 /data/local/tmp/r.sh 缺失或版本不同，请先通过 ADB 推送 r.sh");
        prepareImage();
    }
    static byte[] applyPlan(byte[] baseline,Map<String,byte[]> blocks)throws Exception {
        byte[] result=baseline.clone();
        List<Write> writes=new ArrayList<>(plan(0,17,true));writes.addAll(plan(18,27,false));writes.add(new Write(0x3f64,"h1"));
        for(Write w:writes){byte[] b=blocks.get(w.name);if(b==null||b.length!=16||w.offset<0||w.offset+16>result.length)throw new IOException("无效已验证布局");System.arraycopy(b,0,result,w.offset,16);}
        return result;
    }
    boolean matchesCompletePatch()throws Exception {
        Map<String,byte[]> blocks=new HashMap<>();
        List<Write> writes=new ArrayList<>(plan(0,17,true));writes.addAll(plan(18,27,false));writes.add(new Write(0x3f64,"h1"));
        for(Write w:writes)blocks.put(w.name,FilesUtil.read(materials.get("blocks/"+w.name)));
        return Arrays.equals(FilesUtil.read(new File(TARGET)),applyPlan(FilesUtil.read(materials.get("clean/liblog.so")),blocks));
    }
    void acquireRoot()throws Exception {
        long deadline=SystemClock.elapsedRealtime()+75000;
        service.phase("请求本机服务事件",74);probeServices();
        if(!RootChannel.alive()) {
            WifiManager wm=(WifiManager)service.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if(originalWifi==null){originalWifi=wm.isWifiEnabled();service.rememberWifi(originalWifi);}
            requestWifi(wm,!originalWifi,deadline);
            probeServices();
            if(!RootChannel.alive())requestWifi(wm,originalWifi,deadline);
        }
        while(SystemClock.elapsedRealtime()<deadline) {
            probeServices();
            if(RootChannel.alive()){
                service.log("Root 实际身份："+RootChannel.run("id; getenforce; grep '^CapEff:' /proc/self/status",5));return;
            }
            SystemClock.sleep(900);
        }
        throw new IOException("等待系统服务接力超时；可在系统确认后再次点击激活，不会重复已核对的写入");
    }
    @SuppressWarnings("deprecation")
    void prepareImage() throws Exception {
        File image = new File(Environment.getExternalStorageDirectory(), "m.img");
        if (image.exists()) {
            if (!FilesUtil.sha(image).equals(TapRootManifest.M_IMG_SHA))
                throw new IOException("已有 /sdcard/m.img 与预期不同，保留原文件并停止");
            return;
        }
        materials.extractImageTo(image);
    }
    static final class Write { final int offset; final String name; Write(int offset,String name){this.offset=offset;this.name=name;} }
    static List<Write> plan(int first,int last,boolean header) {
        List<Write> p=new ArrayList<>(); if(header)p.add(new Write(0x9600,"h3"));
        for(int i=0;i<6;i++)p.add(new Write(0x97fc+i*16,String.format(Locale.ROOT,"s%02d",i)));
        for(int i=first;i<=last;i++)p.add(new Write(0x9604+i*16,String.format(Locale.ROOT,"p%02d",i)));
        return p;
    }
    void stage(String name,List<Write> writes,Cipher decrypt,int encap,int port,int spi,int progress) throws Exception {
        service.phase(name+"："+writes.size()+" 次",progress);
        File source = new File(service.getFilesDir(),"block.bin");
        for(int i=0;i<writes.size();i++) {
            Write w=writes.get(i); byte[] want=FilesUtil.read(materials.get("blocks/"+w.name));
            if(want.length!=16)throw new IOException("材料块长度错误");
            byte[] before=Native.dfReadOrig(TARGET,w.offset,16);
            if(before==null||before.length!=16)throw new IOException("无法读取目标块");
            byte[] iv=decrypt.doFinal(before); for(int j=0;j<16;j++)iv[j]^=want[j];
            FilesUtil.write(source,want);
            service.markNativeStarted();
            int rc=Native.dfPatch(encap,port,spi,iv,source.getPath(),TARGET,w.offset);
            if(rc!=0||!Arrays.equals(Native.dfReadOrig(TARGET,w.offset,16),want))throw new IOException(name+"块 "+i+" 校验失败 rc="+rc);
            for(int j=0;j<16;j++)expected.put(w.offset+j,want[j]);
            service.log(name+" "+(i+1)+"/"+writes.size()+" 已核对");
        }
    }
    void verify(boolean entry) throws Exception {
        byte[] current=FilesUtil.read(new File(TARGET));
        if(current.length!=original.length)throw new IOException("日志库长度改变");
        for(int i=0;i<current.length;i++) {
            byte want=expected.containsKey(i)?expected.get(i):original[i];
            if(current[i]!=want)throw new IOException("完整回读不同：0x"+Integer.toHexString(i));
        }
        if(!entry)service.log("主体回读一致，入口保持原样");
        else service.log("最终入口和全部写入已回读核对");
    }
    void probeServices() throws Exception {
        try {
            StorageManager sm=(StorageManager)service.getSystemService(Context.STORAGE_SERVICE);
            HandlerThread thread=new HandlerThread("taproot-fd");thread.start();
            try (ParcelFileDescriptor fd=sm.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY,new ProxyFileDescriptorCallback(){
                public long onGetSize(){return 1;}
                public int onRead(long offset,int size,byte[] data){if(offset!=0||size==0)return 0;data[0]=0;return 1;}
                public void onRelease(){}
            },new Handler(thread.getLooper()))) { service.log("本机文件代理事件已完成"); }
            finally {thread.quitSafely();}
        }catch(Exception e){service.log("文件代理事件："+e.getClass().getSimpleName());}
        try {
            File dir=service.getExternalFilesDir(null), probe=new File(dir,"directory-probe");
            if(!probe.exists())FilesUtil.write(probe,"taproot");
            // Framework directory preparation calls the storage service when
            // mkdir fails. All paths remain within this app's external files.
            try {service.getExternalFilesDir("directory-probe/child");service.log("本应用目录事件已完成");}
            finally{probe.delete();}
        }catch(Exception e){service.log("目录事件已返回："+e.getClass().getSimpleName());}
        try {
            PackageInstaller pi=service.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params=new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(service.getPackageName());
            int id=pi.createSession(params);
            try(PackageInstaller.Session session=pi.openSession(id)) {
                try(OutputStream out=session.openWrite("probe.bin",0,4)){out.write(new byte[]{0,0,0,0});session.fsync(out);}
            }finally{pi.abandonSession(id);}
            service.log("空安装会话已放弃，没有提交安装");
        }catch(Exception e){service.log("安装服务事件："+e.getClass().getSimpleName()+" "+e.getMessage());}
    }
    void requestWifi(WifiManager wm,boolean enabled,long deadline)throws Exception {
        if(RootChannel.alive())return;
        service.phase("如有 Wi-Fi 系统弹窗，请手动允许",75);
        boolean accepted=wm.setWifiEnabled(enabled);
        service.log("请求 Wi-Fi="+enabled+"，立即返回="+accepted+"；继续等待实际状态和 Root 接力");
        long limit=Math.min(deadline,SystemClock.elapsedRealtime()+35000);
        int wanted=enabled?WifiManager.WIFI_STATE_ENABLED:WifiManager.WIFI_STATE_DISABLED;
        while(SystemClock.elapsedRealtime()<limit) {
            if(RootChannel.alive())return;
            if(wm.getWifiState()==wanted){SystemClock.sleep(700);return;}
            SystemClock.sleep(400);
        }
        service.log("Wi-Fi 确认尚未完成，继续检查本机服务；需要时可打开 Wi-Fi 设置手动切换");
    }
    void startMagisk() throws Exception {
        service.phase("核对并接入 MagiskSU",88);
        StringBuilder env=new StringBuilder();
        for(String name:new String[]{"ANDROID_ROOT","ANDROID_DATA","ANDROID_ART_ROOT","ANDROID_I18N_ROOT","ANDROID_TZDATA_ROOT","ANDROID_STORAGE","EXTERNAL_STORAGE","BOOTCLASSPATH","DEX2OATBOOTCLASSPATH"}) {
            String value=System.getenv(name);
            if(value==null||!value.matches("[A-Za-z0-9_./:-]+"))throw new IOException("Android 环境缺少 "+name);
            env.append("export ").append(name).append("=").append(FilesUtil.quote(value)).append('\n');
        }
        FilesUtil.write(materials.get("runtime-env.sh"),env.toString());
        int appUid = android.os.Process.myUid();
        String root = "set -eu\n[ \"$(id -u)\" = 0 ]\n[ \"$(sha256sum " + FilesUtil.quote(materials.get("root-init.sh").getPath())
                + " | cut -d ' ' -f 1)\" = " + TapRootManifest.ROOT_INIT_SHA + " ]\n/system/bin/sh "
                + FilesUtil.quote(materials.get("root-init.sh").getPath()) + " "
                + FilesUtil.quote(materials.dir.getPath()) + " " + appUid;
        service.log(RootChannel.run(root, 75));
        service.phase("核对应用兼容配置", 94);
        try {
            String script = FilesUtil.quote(materials.get("app-compat.sh").getPath());
            String task = "set -eu\nexport LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\n. "
                    + FilesUtil.quote(materials.get("runtime-env.sh").getPath())
                    + "\n[ \"$(sha256sum " + script + " | cut -d ' ' -f 1)\" = "
                    + TapRootManifest.APP_COMPAT_SHA + " ]\n/system/bin/sh " + script;
            String command="export LD_LIBRARY_PATH=/debug_ramdisk/cleanlibs\n/debug_ramdisk/su -c "+FilesUtil.quote(task);
            String result=RootChannel.run(command,15);
            String message;
            switch(result){
                case "SALT_COMPAT=applied":case "SALT_COMPAT=already":message="SaltPlayer 兼容配置已就绪";break;
                case "SALT_COMPAT=not_installed":message="未安装 SaltPlayer，兼容处理已跳过";break;
                case "SALT_COMPAT=preserved":message="SaltPlayer 已有其他启动配置，已保留";break;
                default:throw new IOException("应用兼容步骤返回异常");
            }
            service.compatibility(result.substring("SALT_COMPAT=".length()),message);
        }catch(Exception e){
            service.compatibility("failed","SaltPlayer 兼容未完成，请查看日志");
            service.log("应用兼容步骤未完成；保留已运行的 Root："+e.getMessage());
        }
        if(originalWifi!=null) {
            try {
                String command="/system/bin/svc wifi "+(originalWifi?"enable":"disable");
                RootChannel.run("/debug_ramdisk/su -c "+FilesUtil.quote(command),10);
                WifiManager wm=(WifiManager)service.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                int wanted=originalWifi?WifiManager.WIFI_STATE_ENABLED:WifiManager.WIFI_STATE_DISABLED;
                long until=SystemClock.elapsedRealtime()+6000;
                while(wm.getWifiState()!=wanted&&SystemClock.elapsedRealtime()<until)SystemClock.sleep(300);
                if(wm.getWifiState()==wanted){service.wifiRestored();service.log("激活前的 Wi-Fi 状态已恢复");}
                else service.log("已请求恢复 Wi-Fi，系统状态仍在变化，请在设置中检查");
            }catch(Exception e){service.log("Wi-Fi 自动恢复未完成，请在设置中检查："+e.getMessage());}
        }
        String uid;
        try {uid=FilesUtil.exec(5,"/system/xbin/su","-c","id -u");}
        catch(Exception e){service.ready("Root 与 MagiskSU 已启动；请在管理器的超级用户列表为本应用授权",false);return;}
        if(!uid.equals("0"))throw new IOException("普通 App 的 su 验证未通过");
        service.ready("Root 已激活 · MagiskSU 30.7",true);
    }
}
