package com.carunit.hotspot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(final Context context, Intent intent) {
        SharedPreferences prefs = context.getSharedPreferences(
                HotspotController.PREF_NAME, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(HotspotController.KEY_BOOT_START, false)) {
            return;
        }
        final PendingResult pendingResult = goAsync();
        new Thread(new Runnable() {
            public void run() {
                try {
                    // 等 Wi-Fi 服务在开机后完成初始化
                    Thread.sleep(1500);
                    HotspotController.get(context).apply(context, true);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    pendingResult.finish();
                }
            }
        }, "hotspot-boot").start();
    }
}
