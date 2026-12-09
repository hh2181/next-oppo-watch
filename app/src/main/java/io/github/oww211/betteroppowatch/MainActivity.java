package io.github.oww211.betteroppowatch;

import android.app.*;
import io.github.nextoppowatch.app.R;
import io.github.nextoppowatch.app.WatchStyle;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

import static io.github.nextoppowatch.app.WatchStyle.*;

public final class MainActivity extends Activity {
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout root,page;private TextView live,message;private ScrollView scroll;
    private String screen="home",entryPage="home",lastMessage="",pickerKey,search="";
    private Set<String> picking;private boolean showSystem,busy;private int width;
    private float crownDistance;
    private JSONArray inventory=new JSONArray();
    private Runnable refreshPickerView;
    public void onCreate(Bundle state){
        super.onCreate(state);
        navigate(getIntent());
        if(state!=null)screen=state.getString("screen",entryPage);
        render();
        worker.execute(()->{
            JSONArray cached=Backend.cachedApps(this);
            handler.post(()->{
                if(isDestroyed()||isFinishing())return;
                inventory=cached;
                if(refreshPickerView!=null)refreshPickerView.run();
                else if(screen.equals("notifications")||screen.equals("background")||screen.equals("diagnostics"))render();
            });
        });
    }
    public void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);navigate(intent);render();}
    private void navigate(Intent intent){String wanted=intent.getStringExtra("page");if(wanted!=null&&Arrays.asList("home","settings","display","wireless","notifications","background","trim","charging","diagnostics").contains(wanted))screen=entryPage=wanted;}
    public void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putString("screen",screen.equals("picker")?parentPage(pickerKey):screen);}
    public void onResume(){super.onResume();refreshStatus();}
    public void onDestroy(){handler.removeCallbacksAndMessages(null);worker.shutdownNow();super.onDestroy();}
    public void onConfigurationChanged(Configuration next){super.onConfigurationChanged(next);int y=scroll==null?0:scroll.getScrollY();render();if(scroll!=null)scroll.post(()->scroll.scrollTo(0,y));}
    public void onBackPressed(){if(screen.equals(entryPage)||screen.equals("home")){super.onBackPressed();return;}screen=screen.equals("picker")?parentPage(pickerKey):entryPage;render();}
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event){
        if(scroll!=null&&event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)&&event.getAction()==MotionEvent.ACTION_SCROLL){
            float delta=-event.getAxisValue(MotionEvent.AXIS_SCROLL)*ViewConfiguration.get(this).getScaledVerticalScrollFactor();
            int before=scroll.getScrollY();
            scroll.scrollBy(0,Math.round(delta));
            crownDistance+=scroll.getScrollY()-before;
            if(Math.abs(crownDistance)>=dp(28)){crownDistance%=dp(28);scroll.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);}
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }
    private String parentPage(String key){return key.equals("notification_apps")?"notifications":"background";}
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private float titleSize(){return width<=210?17:21;}
    private float bodySize(){return width<=210?12:13;}
    private LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private TextView text(String value,float size,int color){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setIncludeFontPadding(true);return t;}
    private void space(int value){page.addView(new Space(this),new LinearLayout.LayoutParams(1,dp(value)));}
    private void note(String value){TextView t=text(value,bodySize(),MUTED);t.setPadding(dp(2),dp(5),dp(2),dp(7));page.addView(t);}
    private void sectionTitle(String value){TextView t=text(value,12,ACCENT);t.setTypeface(null,Typeface.BOLD);t.setPadding(dp(2),dp(8),dp(2),dp(4));page.addView(t);}
    private Button button(String value,Runnable action){
        Button b=new Button(this);
        b.setText(value);b.setTextSize(width<=210?13:14);b.setAllCaps(false);b.setMinHeight(dp(44));
        b.setPadding(dp(8),dp(6),dp(8),dp(6));
        WatchStyle.styleButton(b,SURFACE,TEXT);
        b.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams position=new LinearLayout.LayoutParams(-1,-2);
        position.bottomMargin=dp(GAP);
        page.addView(b,position);
        return b;
    }
    private void header(String title){
        if(!screen.equals("home")){TextView back=text("‹ 返回",13,ACCENT);back.setMinHeight(dp(44));back.setGravity(Gravity.CENTER_VERTICAL);back.setOnClickListener(v->onBackPressed());page.addView(back);}
        TextView t=text(title,titleSize(),TEXT);t.setTypeface(null,android.graphics.Typeface.BOLD);t.setPadding(0,dp(4),0,dp(3));page.addView(t);
        live=text("",width<=210?10:11,ACCENT);live.setPadding(0,dp(2),0,dp(5));page.addView(live);
    }
    private void render(){
        refreshPickerView=null;
        crownDistance=0;
        width=Math.round(getResources().getDisplayMetrics().widthPixels/getResources().getDisplayMetrics().density);
        root=column();root.setBackgroundColor(BACKGROUND);root.setFocusableInTouchMode(true);int pad=WatchStyle.pageInset(this);root.setPadding(pad,dp(7),pad,dp(9));setContentView(root);
        if(screen.equals("picker")){renderPicker();return;}
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,-1));page=column();scroll.addView(page,new ScrollView.LayoutParams(-1,-2));
        switch(screen){
            case "settings":settingsPage();break;
            case "display":displayPage();break;
            case "wireless":wirelessPage();break;
            case "notifications":notificationsPage();break;
            case "background":backgroundPage();break;
            case "trim":trimPage();break;
            case "charging":chargingPage();break;
            case "diagnostics":diagnosticsPage();break;
            default:screen="home";home();
        }
        message=text(lastMessage,bodySize(),ACCENT);message.setPadding(dp(3),dp(8),dp(3),dp(10));page.addView(message);refreshStatus();
    }
    private void open(String name){screen=name;lastMessage="";render();}
    private void row(String title,String description,String target){
        LinearLayout card=column();card.setPadding(dp(12),dp(10),dp(10),dp(10));card.setBackground(WatchStyle.touch(this,SURFACE,CARD_RADIUS));card.setMinimumHeight(dp(62));
        card.addView(text(title+"  ›",width<=210?15:16,TEXT));TextView sub=text(description,width<=210?11:12,MUTED);sub.setPadding(0,dp(4),0,0);card.addView(sub);
        card.setOnClickListener(v->open(target));page.addView(card,new LinearLayout.LayoutParams(-1,-2));space(7);
    }
    private void home(){
        header("调优");note("OWW211 · A.142 · "+version());
        if(!Config.supported())note("设备不匹配，已停用修改。");
        row("显示宽度",currentWidth(this)+" dp","display");
        row("无线调试",Backend.wirelessSummary(this),"wireless");
        row("通知解锁",Backend.notificationStatus(this),"notifications");
        row("后台保护",Backend.memoryLabel(this),"background");
        row("后台精简",Backend.trimLabel(this),"trim");
        row("充电界面",Backend.chargingStatus(this),"charging");
        row("设置入口","系统与隐藏设置","settings");
        row("运行诊断","状态检测与重置","diagnostics");
    }
    private String version(){try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception e){return "版本未知";}}

    public static void markRootVerified(Context context) {
        Backend.markRootVerified(context);
    }

    public static String pageSummary(Context context, String page) {
        switch (page) {
            case "display": return currentWidth(context) + " dp";
            case "wireless": return Backend.wirelessSummary(context);
            case "notifications": return Backend.notificationStatus(context);
            case "background": return Backend.memoryLabel(context);
            case "trim": return Backend.trimLabel(context);
            case "charging": return Backend.chargingStatus(context);
            case "settings": return "系统与隐藏设置";
            case "diagnostics": return "状态检测与重置";
            default: return "";
        }
    }

    private static int currentWidth(Context context) {
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        return Math.round(Math.min(metrics.widthPixels, metrics.heightPixels) / metrics.density);
    }
    private void toggle(String title,String key,String explanation,String applyHint){
        CheckBox check=new CheckBox(this);check.setText(title);check.setTextSize(width<=210?14:15);check.setTextColor(TEXT);check.setMinHeight(dp(48));check.setPadding(0,dp(4),0,dp(4));check.setChecked(Config.prefs(this).getBoolean(key,false));check.setEnabled(Config.supported());
        check.setOnCheckedChangeListener((v,value)->{
            try{Config.flag(this,key,value);lastMessage=applyHint;if(message!=null)message.setText(lastMessage);refreshStatus();}
            catch(Exception e){showError(e);}
        });page.addView(check);if(explanation!=null)note(explanation);
    }
    private void choose(String key){pickerKey=key;picking=new HashSet<>(Config.prefs(this).getStringSet(key,Collections.emptySet()));search="";screen="picker";render();}
    private void selected(String key){Set<String> set=Config.prefs(this).getStringSet(key,Collections.emptySet());if(set.isEmpty()){note("未选应用");return;}StringBuilder s=new StringBuilder("已选 "+set.size()+" 个");int count=0;for(String pkg:new TreeSet<>(set)){if(count++>=5){s.append("\n…");break;}s.append('\n').append(label(pkg));}note(s.toString());}
    private String label(String pkg){for(int i=0;i<inventory.length();i++){JSONObject j=inventory.optJSONObject(i);if(j!=null&&pkg.equals(j.optString("package")))return j.optString("label",pkg);}return pkg;}
    private void settingsPage(){
        header("设置入口");
        sectionTitle("Android 原生设置");
        button("Android 系统设置",()->task("正在打开…",()->Backend.openRootSetting("com.android.settings/.SubSettings","com.android.settings.homepage.TopLevelSettings"),null));
        button("Android Wi-Fi 设置",()->setting("com.android.settings/.Settings$WifiSettings2Activity"));
        button("Wi-Fi 热点设置",()->task("正在打开…",()->Backend.openRootSetting("com.android.settings/.Settings$WifiTetherSettingsActivity"),null));
        button("无障碍服务",()->setting("com.android.settings/.Settings$AccessibilitySettingsActivity"));
        button("通知使用权",()->task("正在打开…",()->Backend.openRootSetting("com.android.settings/.Settings$NotificationAccessSettingsActivity"),null));
        button("应用管理",()->setting("com.android.settings/.Settings$ManageApplicationsActivity"));
        button("开发者选项",()->setting("com.android.settings/.Settings$DevelopmentSettingsDashboardActivity"));
        sectionTitle("OPPO 原生设置");
        button("OPPO 系统设置",()->setting("com.android.settings/.heytap.SettingsMainActivity"));
        button("OPPO Wi-Fi 设置",()->setting("com.android.settings/.heytap.network.wifi.WifiActivity"));
    }
    private void setting(String component){
        try{ComponentName name=ComponentName.unflattenFromString(component);android.content.pm.ActivityInfo info=getPackageManager().getActivityInfo(name,0);
            if(info.exported&&(info.permission==null||checkSelfPermission(info.permission)==android.content.pm.PackageManager.PERMISSION_GRANTED)){startActivity(new Intent().setComponent(name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));return;}
        }catch(Exception ignored){}
        task("正在打开…",()->Backend.openRootSetting(component),null);
    }
    private void notificationsPage(){
        header("通知解锁");note("将所选应用加入通知白名单，解除系统通知拦截。");
        button("刷新状态",()->task("正在刷新…",()->{Backend.direct(this,"status");return "状态已刷新";},()->render()));
        toggle("允许全部第三方应用","notification_all","按点击「应用通知名单」时已装应用生效，后续新装需再点一次。","选择已保存，点击「应用通知名单」生效");
        button("选择允许通知的应用",()->choose("notification_apps"));selected("notification_apps");
        button("应用通知名单",()->task("正在应用…",()->{Backend.direct(this,"notifications-apply");Config.flag(this,"notifications",true);return "通知名单已生效";},()->render()));
        button("恢复默认名单",()->task("正在恢复…",()->{Backend.direct(this,"notifications-restore");Config.flag(this,"notifications",false);return "已恢复默认名单";},()->render()));
        button("发送测试通知",()->testNotification(true));button("清除测试通知",()->testNotification(false));
    }
    private void chargingPage(){
        header("充电界面");note("隐藏普通充电时的全屏动画（已弹出的可按表冠退出）。开启会影响下次开机的时钟同步方式，关闭可恢复。");
        CheckBox check=new CheckBox(this);check.setText("隐藏普通充电全屏");check.setTextSize(width<=210?14:15);check.setTextColor(TEXT);check.setMinHeight(dp(48));check.setChecked(Config.prefs(this).getBoolean("charging",false));check.setEnabled(Config.supported());
        check.setOnClickListener(v->{boolean next=check.isChecked();check.setChecked(!next);task(next?"正在开启…":"正在恢复…",()->{Backend.direct(this,next?"charging-on":"charging-restore");Config.flag(this,"charging",next);return next?"已隐藏充电全屏":"已恢复默认界面";},()->render());});page.addView(check);
        button("刷新状态",()->task("正在刷新…",()->{Backend.direct(this,"status");return "状态已刷新";},()->render()));
        button("恢复默认界面",()->task("正在恢复…",()->{Backend.direct(this,"charging-restore");Config.flag(this,"charging",false);return "已恢复默认界面";},()->render()));
    }
    private void displayPage(){
        header("显示宽度");
        LinearLayout current=column();
        current.setBackground(WatchStyle.fill(this,ACTIVE,CARD_RADIUS));
        current.setPadding(dp(12),dp(10),dp(12),dp(10));
        current.addView(text("当前宽度",11,MUTED));
        TextView widthValue=text(currentWidth(this)+" dp",21,TEXT);
        widthValue.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        current.addView(widthValue);
        current.addView(text(getResources().getDisplayMetrics().densityDpi+" dpi",11,MUTED));
        page.addView(current,new LinearLayout.LayoutParams(-1,-2));
        note("数值越大，画面越小，同屏显示内容越多。");
        JSONObject state=Backend.displayState(this);
        if(state.optBoolean("conflict")){
            note("显示密度已被外部改动，确认后可按当前值继续调整。");
            button("按当前密度继续",()->new AlertDialog.Builder(this).setTitle("按当前密度继续")
                    .setMessage("按当前 "+state.optInt("density")+" dpi 继续调整，首次修改前的原值仍会保留。")
                    .setNegativeButton("取消",null)
                    .setPositiveButton("继续",(d,w)->displayAction("accept-current",state.optInt("override_density",0))).show());
        }
        button("189 dp（系统默认）",()->displayAction("apply",189));
        button("211 dp（适中）",()->displayAction("apply",211));
        button("320 dp（紧凑）",()->displayAction("apply",320));
        EditText input=new EditText(this);input.setTextColor(TEXT);input.setHintTextColor(MUTED);input.setTextSize(15);input.setInputType(InputType.TYPE_CLASS_NUMBER);input.setSingleLine(true);input.setSelectAllOnFocus(true);input.setHint("自定义 160–600 dp");input.setText(String.valueOf(state.optInt("width_dp",width)));page.addView(input,new LinearLayout.LayoutParams(-1,dp(48)));
        button("应用自定义宽度",()->{try{String value=input.getText().toString().trim();if(!value.matches("[0-9]{2,3}"))throw new Exception("请输入 160–600 的整数");int target=Integer.parseInt(value);if(target<160||target>600)throw new Exception("范围 160–600 dp");displayAction("apply",target);}catch(Exception e){showError(e);}});
        button("刷新当前宽度",()->displayAction("status",0));
        button("恢复修改前宽度",()->displayAction("restore",0));
        button("重置为系统默认",()->displayAction("default",0));
    }
    private void displayAction(String action,int value){
        String title=action.equals("status")||action.equals("accept-current")?"正在刷新…":"正在调整宽度…";
        task(title,()->{JSONObject state=Backend.display(this,action,value);return "当前 "+state.optInt("width_dp")+" dp · "+state.optInt("density")+" dpi";},()->render());
    }
    private void wirelessPage(){
        header("无线调试");
        JSONObject state=Backend.wirelessState(this);
        if(state.optBoolean("active_wifi"))note("当前 Wi-Fi："+state.optString("ssid")+"\n"+(state.optBoolean("trusted_known")?(state.optBoolean("trusted")?"已记住此网络":"未记住此网络（仅本次允许）"):"网络信任状态暂不可读"));
        button("刷新地址",()->wirelessAction("status","",""));
        button("开启无线调试",()->confirmWireless());
        button("关闭无线调试",()->wirelessAction("disable","",""));
        button("复制连接地址",()->{
            final JSONObject[] result=new JSONObject[1];task("正在读取…",()->{result[0]=Backend.wireless(this,"status","","");if(!result[0].optBoolean("ready")||result[0].optString("endpoint").isEmpty())throw new Exception("请先开启无线调试");return "已复制 "+result[0].optString("endpoint");},()->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("无线调试地址",result[0].optString("endpoint")));Toast.makeText(this,"已复制连接地址",Toast.LENGTH_SHORT).show();render();});
        });
        button("打开系统配对",()->task("正在打开…",()->Backend.openRootSetting("com.android.settings/.SubSettings","com.android.settings.development.WirelessDebuggingFragment"),null));
        note("电脑或手机需连同一 Wi-Fi；端口可能变化，连接前可点「刷新地址」。");
    }
    private void confirmWireless(){
        final JSONObject[] current=new JSONObject[1];task("正在读取 Wi-Fi…",()->{current[0]=Backend.wireless(this,"status","","");if(!current[0].optBoolean("active_wifi"))throw new Exception("请先连接 Wi-Fi");if(!current[0].optBoolean("supported"))throw new Exception("固件不支持无线调试");return "请确认当前网络";},()->{
            if(isFinishing()||isDestroyed()||!screen.equals("wireless"))return;render();
            LinearLayout content=column();content.setPadding(dp(20),dp(5),dp(20),0);content.addView(text("当前 Wi-Fi："+current[0].optString("ssid")+"\n允许已授权设备通过此网络连接。",bodySize(),TEXT));
            CheckBox remember=new CheckBox(this);remember.setText("记住此网络");remember.setTextColor(TEXT);remember.setTextSize(bodySize());remember.setMinHeight(dp(48));content.addView(remember);
            ScrollView body=new ScrollView(this);body.addView(content);
            new AlertDialog.Builder(this).setTitle("开启无线调试？").setView(body).setNegativeButton("取消",null).setPositiveButton("开启",(d,w)->wirelessAction("enable",remember.isChecked()?"remember":"once",current[0].optString("network_token"))).show();
        });
    }
    private void wirelessAction(String action,String mode,String token){
        task(action.equals("status")?"正在刷新…":action.equals("enable")?"正在开启…":"正在关闭…",()->{
            JSONObject state=Backend.wireless(this,action,mode,token);
            if(state.optBoolean("ready"))return "已开启 · "+state.optString("endpoint");
            return state.optBoolean("enabled")?"未就绪，请刷新":"已关闭";
        },()->render());
    }
    private void backgroundPage(){
        header("后台保护");note("降低所选应用被系统清理的概率，不会自动打开应用；手表重启后需重新开启。");
        button("刷新状态",()->task("正在刷新…",()->{Backend.memory(this,"status");return "状态已刷新";},()->render()));
        button("选择保护应用",()->choose("background_apps"));selected("background_apps");
        toggle("闲时自动清理 Gboard","gboard_idle_clean","收起键盘 20 秒或熄屏 8 秒后停止输入法释放内存，下次输入自动唤起。","选择已保存，点击「启动 / 更新保护」生效");
        button("启动 / 更新保护",()->task("正在启动…",()->{JSONObject result=Backend.memory(this,"start");if(!result.optBoolean("running"))throw new Exception("未确认启动");return "后台保护已启动";},()->render()));
        button("停止保护",()->task("正在停止…",()->{JSONObject result=Backend.memory(this,"stop");if(result.optBoolean("running"))throw new Exception("未确认停止");return "后台保护已停止";},()->render()));
        note(Backend.memoryDetails(this));
        note("保护过多会增加内存与耗电，建议只选常用应用；更新应用前建议先停止保护。");
    }
    private void trimPage(){
        header("后台精简");note("停用安全的系统后台，不改系统分区，重启后保持生效，可随时恢复。");
        button("刷新状态",()->trimAction("status"));
        JSONObject state=Backend.trimState(this);
        trimToggle("精简冗余系统后台",state.optBoolean("bg_trimmed"),"bg-on","bg-off","停用统计上报、配对向导和充电日志，不影响蓝牙、健康、表盘和通知。");
        trimToggle("停用高通异常服务",state.optBoolean("qti_trimmed"),"qti-on","qti-off","解决 Root 后该服务持续崩溃耗电；首次开启需重启手表后彻底停止。");
        note(Backend.trimDetails(this));
        button("全部恢复默认",()->new AlertDialog.Builder(this).setMessage("恢复统计上报、配对向导、充电日志和高通服务为系统默认？").setNegativeButton("取消",null).setPositiveButton("恢复",(d,w)->trimAction("restore-all")).show());
    }
    private void trimToggle(String title,boolean checked,String onAction,String offAction,String explanation){
        CheckBox check=new CheckBox(this);check.setText(title);check.setTextSize(width<=210?14:15);check.setTextColor(TEXT);check.setMinHeight(dp(48));check.setPadding(0,dp(4),0,dp(4));check.setChecked(checked);check.setEnabled(Config.supported());
        check.setOnClickListener(v->{boolean next=check.isChecked();check.setChecked(!next);trimAction(next?onAction:offAction);});
        page.addView(check);note(explanation);
    }
    private void trimAction(String action){
        task(action.equals("status")?"正在刷新…":"正在应用…",()->{
            JSONObject r=Backend.trim(this,action);
            if(action.equals("status"))return "状态已刷新";
            if(action.equals("bg-on"))return "冗余后台已停用（"+r.optInt("bg_disabled_count")+"/"+r.optInt("bg_total",3)+"）";
            if(action.equals("bg-off"))return "冗余后台已恢复";
            if(action.equals("qti-on"))return r.optBoolean("qti_running")?"已停用，重启后彻底生效":"高通异常服务已停用";
            if(action.equals("qti-off"))return "高通服务已恢复";
            return "已全部恢复默认";
        },()->render());
    }
    private void diagnosticsPage(){
        header("运行诊断");
        note("当前宽度："+width+" dp（"+getResources().getDisplayMetrics().densityDpi+" dpi）"
            +"\n后台保护："+Backend.memoryLabel(this)
            +"\n已缓存应用："+inventory.length()+" 个");
        button("刷新通知与充电状态",()->task("正在刷新…",()->{Backend.direct(this,"status");return "状态已刷新";},()->render()));
        button("重新检测 Root",()->task("正在检测…",()->Backend.detect(this),null));
        button("刷新应用列表",()->task("正在读取…",()->{inventory=Backend.apps(this);return "已读取 "+inventory.length()+" 个应用";},()->render()));
        button("重置调优设置",()->new AlertDialog.Builder(this).setMessage("将停止后台保护，并恢复显示宽度、通知名单和充电界面为默认（不影响后台精简）。").setNegativeButton("取消",null).setPositiveButton("重置",(d,w)->task("正在重置…",()->{Backend.memory(this,"stop");Backend.display(this,"restore",0);Backend.direct(this,"restore-all");Config.reset(this);return "调优设置已重置";},()->render())).show());
    }
    private void renderPicker(){
        scroll=null;page=root;live=null;message=null;
        TextView title=text("‹ 选择应用",titleSize(),TEXT);title.setMinHeight(dp(40));title.setGravity(Gravity.CENTER_VERTICAL);title.setOnClickListener(v->onBackPressed());root.addView(title,new LinearLayout.LayoutParams(-1,-2));
        EditText filter=new EditText(this);filter.setTextColor(TEXT);filter.setHintTextColor(MUTED);filter.setTextSize(13);filter.setSingleLine(true);filter.setHint("搜索名称或包名");filter.setText(search);filter.setImeOptions(EditorInfo.IME_ACTION_DONE);filter.setOnEditorActionListener((v,action,event)->{((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(filter.getWindowToken(),0);root.requestFocus();return true;});root.addView(filter,new LinearLayout.LayoutParams(-1,dp(46)));root.requestFocus();
        LinearLayout tools=new LinearLayout(this);tools.setOrientation(LinearLayout.HORIZONTAL);root.addView(tools,new LinearLayout.LayoutParams(-1,-2));
        CheckBox system=new CheckBox(this);system.setText("显示系统应用");system.setTextSize(12);system.setTextColor(MUTED);system.setMinHeight(dp(42));system.setChecked(showSystem);tools.addView(system,new LinearLayout.LayoutParams(0,-2,1.2f));
        Button refresh=new Button(this);refresh.setText(inventory.length()==0?"读取列表":"刷新");refresh.setTextSize(12);refresh.setMinWidth(0);refresh.setMinHeight(dp(44));WatchStyle.styleButton(refresh,SURFACE,TEXT);refresh.setOnClickListener(v->task("正在读取…",()->{inventory=Backend.apps(this);return "已刷新应用列表";},()->render()));tools.addView(refresh,new LinearLayout.LayoutParams(0,-2,0.8f));
        ListView list=new ListView(this);list.setDividerHeight(dp(1));root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        Button save=new Button(this);save.setMinHeight(dp(48));save.setTextSize(13);WatchStyle.styleButton(save,ACCENT,ACCENT_TEXT);root.addView(save,new LinearLayout.LayoutParams(-1,-2));
        Runnable count=()->save.setText("保存（"+picking.size()+"）");count.run();
        List<JSONObject> visible=new ArrayList<>();BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return visible.size();}public Object getItem(int p){return visible.get(p);}public long getItemId(int p){return p;}
            public View getView(int pos,View old,android.view.ViewGroup parent){
                CheckBox row=old instanceof CheckBox?(CheckBox)old:new CheckBox(MainActivity.this);JSONObject app=visible.get(pos);String pkg=app.optString("package");
                row.setOnCheckedChangeListener(null);row.setText(app.optString("label")+"\n"+pkg);row.setTextSize(width<=210?11:12);row.setTextColor(TEXT);row.setPadding(0,dp(6),0,dp(6));row.setMinHeight(dp(51));row.setChecked(picking.contains(pkg));
                row.setOnCheckedChangeListener((v,checked)->{if(checked)picking.add(pkg);else picking.remove(pkg);count.run();});return row;
            }
        };list.setAdapter(adapter);
        Runnable rebuild=()->{visible.clear();String q=search.toLowerCase(Locale.ROOT);for(int i=0;i<inventory.length();i++){JSONObject app=inventory.optJSONObject(i);if(app==null||(!showSystem&&app.optBoolean("system")))continue;if((app.optString("label")+" "+app.optString("package")).toLowerCase(Locale.ROOT).contains(q))visible.add(app);}visible.sort((a,b)->a.optString("label").compareToIgnoreCase(b.optString("label")));refresh.setText(inventory.length()==0?"读取列表":"刷新");adapter.notifyDataSetChanged();};
        refreshPickerView=rebuild;
        rebuild.run();
        filter.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int n,int a){}public void onTextChanged(CharSequence s,int st,int before,int count){search=s.toString();rebuild.run();}public void afterTextChanged(Editable e){}});
        system.setOnCheckedChangeListener((v,value)->{showSystem=value;rebuild.run();});
        save.setOnClickListener(v->{try{Config.packages(this,pickerKey,picking);screen=parentPage(pickerKey);lastMessage=pickerKey.equals("notification_apps")?"选择已保存，点击「应用通知名单」生效":"选择已保存，点击「启动 / 更新保护」生效";render();}catch(Exception e){showError(e);}});refreshStatus();
    }
    private void refreshStatus(){
        if(live==null)return;
        String value=Backend.rootStatus(this);
        if(screen.equals("notifications"))value+="\n"+Backend.notificationStatus(this);
        else if(screen.equals("display"))value+="\n"+Backend.displayLabel(this);
        else if(screen.equals("wireless"))value+="\n"+Backend.wirelessLabel(this);
        else if(screen.equals("charging"))value+="\n"+Backend.chargingStatus(this);
        else if(screen.equals("background"))value+="\n"+Backend.memoryLabel(this);
        else if(screen.equals("trim"))value+="\n"+Backend.trimLabel(this);
        if(busy)value="正在处理，请稍候…";live.setText(value);
    }
    private void testNotification(boolean send){
        NotificationManager manager=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if(!send){manager.cancel("BOW_TEST",2142);lastMessage="测试通知已清除";if(message!=null)message.setText(lastMessage);return;}
        NotificationChannel channel=new NotificationChannel("betterwatch_test","NextOPPO Watch 测试",NotificationManager.IMPORTANCE_DEFAULT);channel.setSound(null,null);channel.enableVibration(false);manager.createNotificationChannel(channel);
        Intent open=new Intent(this,MainActivity.class).putExtra("page","notifications");PendingIntent pending=PendingIntent.getActivity(this,2142,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        manager.notify("BOW_TEST",2142,new Notification.Builder(this,"betterwatch_test").setSmallIcon(R.drawable.ic_bow).setContentTitle("NextOPPO Watch 测试").setContentText("用于验证通知名单放行。").setContentIntent(pending).setOnlyAlertOnce(true).setAutoCancel(true).build());
        lastMessage="已发测试通知，请查看通知中心";if(message!=null)message.setText(lastMessage);
    }
    private void task(String title,Callable<String> action,Runnable success){
        if(busy){Toast.makeText(this,"已有操作执行中",Toast.LENGTH_SHORT).show();return;}busy=true;getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);lastMessage=title;if(message!=null)message.setText(title);refreshStatus();
        worker.execute(()->{try{String result=action.call();handler.post(()->{if(isDestroyed()||isFinishing())return;busy=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);lastMessage=result;if(success!=null)success.run();else if(message!=null)message.setText(result);refreshStatus();});}catch(Exception e){handler.post(()->{if(isDestroyed()||isFinishing())return;busy=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);showError(e);refreshStatus();});}});
    }
    private void showError(Exception e){lastMessage="失败："+e.getMessage();if(message!=null)message.setText(lastMessage);Toast.makeText(this,lastMessage,Toast.LENGTH_LONG).show();}
}
