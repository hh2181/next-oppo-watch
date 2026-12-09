package io.github.oww211.betteroppowatch;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/** Fixed bridge for the missing A.142 Wi-Fi action. Intent extras are never forwarded. */
public final class WifiSettingsBridgeActivity extends Activity {
    public void onCreate(Bundle state){
        super.onCreate(state);
        if(!"android.settings.WIFI_SETTINGS2".equals(getIntent().getAction())||!Config.supported()){finish();return;}
        TextView status=new TextView(this);status.setTextSize(14);status.setGravity(Gravity.CENTER);int pad=Math.round(12*getResources().getDisplayMetrics().density);status.setPadding(pad,pad,pad,pad);status.setText("正在打开 Android Wi-Fi…");setContentView(status);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        new Thread(()->{
            try{Backend.openWifiFromMenu();runOnUiThread(()->finish());}
            catch(Exception e){android.util.Log.w("BetterWatchWifi","Wi-Fi bridge did not complete",e);runOnUiThread(()->{getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);status.setText("未能打开 Android Wi-Fi。\n可从 NextOPPO Watch 的设置入口重试；需要已激活 Root 并授权本应用。\n\n点此返回");status.setOnClickListener(v->finish());});}
        },"BetterWatch-Wifi").start();
    }
}
