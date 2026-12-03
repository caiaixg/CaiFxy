package com.carunit.hotspot;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.util.Log;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Android 4.x 便携式热点控制。
 * 参考 AOSP 4.4 WifiManager / WifiApConfigStore / NetworkManagementService。
 */
public final class HotspotController {

    public static final int STATE_DISABLING = 0;
    public static final int STATE_DISABLED = 1;
    public static final int STATE_ENABLING = 2;
    public static final int STATE_ENABLED = 3;
    public static final int STATE_FAILED = 4;

    /** WifiConfiguration.KeyMgmt.WPA2_PSK 在 API19 SDK 中为 @hide，运行时值为 4 */
    private static final int KEY_MGMT_WPA2_PSK = 4;

    public static final String PREF_NAME = "hotspot_settings";
    public static final String KEY_SSID = "ssid";
    public static final String KEY_PASSWORD = "password";
    public static final String KEY_AUTO_DISABLE_WIFI = "auto_disable_wifi";
    public static final String KEY_RESTORE_WIFI = "restore_wifi";
    public static final String KEY_BOOT_START = "boot_start";
    public static final String KEY_WIFI_WAS_ON = "wifi_was_on";

    public static final String DEFAULT_SSID = "CAR_HOTSPOT";
    public static final String DEFAULT_PASSWORD = "12345678";

    private static final String TAG = "CarHotspot";
    private static volatile HotspotController sInstance;

    private final WifiManager mWifiManager;
    private Method mSetWifiApEnabled;
    private Method mGetWifiApState;
    private Method mIsWifiApEnabled;
    private volatile String mLastError = "";

    public static HotspotController get(Context context) {
        if (sInstance == null) {
            synchronized (HotspotController.class) {
                if (sInstance == null) {
                    sInstance = new HotspotController(context);
                }
            }
        }
        return sInstance;
    }

    private HotspotController(Context context) {
        mWifiManager = (WifiManager) context.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        discoverMethods();
    }

    private void discoverMethods() {
        if (mWifiManager == null) {
            return;
        }
        Method[] methods = WifiManager.class.getDeclaredMethods();
        for (Method method : methods) {
            String name = method.getName();
            Class<?>[] params = method.getParameterTypes();
            if ("setWifiApEnabled".equals(name) && params.length == 2
                    && params[0] == WifiConfiguration.class
                    && params[1] == boolean.class) {
                mSetWifiApEnabled = method;
            } else if ("getWifiApState".equals(name) && params.length == 0) {
                mGetWifiApState = method;
            } else if ("isWifiApEnabled".equals(name) && params.length == 0) {
                mIsWifiApEnabled = method;
            }
        }
        try {
            if (mSetWifiApEnabled != null) mSetWifiApEnabled.setAccessible(true);
            if (mGetWifiApState != null) mGetWifiApState.setAccessible(true);
            if (mIsWifiApEnabled != null) mIsWifiApEnabled.setAccessible(true);
        } catch (Throwable t) {
            Log.w(TAG, "setAccessible failed: " + t.getMessage());
        }
    }

    public boolean isSupported() {
        return mSetWifiApEnabled != null
                && (mGetWifiApState != null || mIsWifiApEnabled != null);
    }

    public String getLastError() {
        return mLastError;
    }

    /** 返回与 WifiManager.WIFI_STATE_* 一致的 0..4 状态值 */
    public int getState() {
        mLastError = "";
        int state = rawApState();
        if (state != -1) {
            return state;
        }
        if (mIsWifiApEnabled != null) {
            try {
                Boolean on = (Boolean) mIsWifiApEnabled.invoke(mWifiManager);
                return Boolean.TRUE.equals(on) ? STATE_ENABLED : STATE_DISABLED;
            } catch (Throwable t) {
                mLastError = explain(t);
            }
        }
        return STATE_FAILED;
    }

    /** 读取 AP 状态但不修改 mLastError，用于内部等待 */
    private int rawApState() {
        if (mGetWifiApState == null || mWifiManager == null) {
            return -1;
        }
        try {
            Integer raw = (Integer) mGetWifiApState.invoke(mWifiManager);
            return normalize(raw == null ? -1 : raw.intValue());
        } catch (InvocationTargetException e) {
            mLastError = explain(e);
            return -1;
        } catch (Throwable t) {
            mLastError = explain(t);
            return -1;
        }
    }

    private static int normalize(int state) {
        // Android 4.x: 10/11/12/13/14 -> 0/1/2/3/4
        if (state >= 10 && state <= 20) {
            state -= 10;
        }
        return (state >= STATE_DISABLING && state <= STATE_FAILED) ? state : STATE_FAILED;
    }

    public boolean setEnabled(boolean enabled, WifiConfiguration config) {
        if (mSetWifiApEnabled == null) {
            mLastError = "unsupported";
            return false;
        }
        mLastError = "";
        try {
            Object result = mSetWifiApEnabled.invoke(mWifiManager,
                    enabled ? config : null, Boolean.valueOf(enabled));
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            mLastError = explain(t);
            Log.w(TAG, "setWifiApEnabled failed: " + mLastError);
            return false;
        }
    }

    /**
     * 按车机习惯执行开/关。请在后台线程调用。
     */
    public boolean apply(Context context, boolean enable) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        if (enable) {
            if (prefs.getBoolean(KEY_AUTO_DISABLE_WIFI, true)
                    && mWifiManager != null && mWifiManager.isWifiEnabled()) {
                prefs.edit().putBoolean(KEY_WIFI_WAS_ON, true).commit();
                mWifiManager.setWifiEnabled(false);
                // AOSP 4.4: supplicant 仍在运行时启动 SoftAp 会直接 FAILED
                waitForWifiDisabled();
            }
            return setEnabled(true, buildConfigFromPrefs(prefs));
        }

        boolean ok = setEnabled(false, null);
        waitForApDisabled();
        if (prefs.getBoolean(KEY_RESTORE_WIFI, true)
                && prefs.getBoolean(KEY_WIFI_WAS_ON, false)
                && mWifiManager != null) {
            mWifiManager.setWifiEnabled(true);
        }
        prefs.edit().putBoolean(KEY_WIFI_WAS_ON, false).commit();
        return ok;
    }

    private void waitForWifiDisabled() {
        if (mWifiManager == null) {
            return;
        }
        for (int i = 0; i < 30; i++) {
            if (mWifiManager.getWifiState() == WifiManager.WIFI_STATE_DISABLED) {
                return;
            }
            sleep(150);
        }
    }

    private void waitForApDisabled() {
        for (int i = 0; i < 30; i++) {
            int state = rawApState();
            if (state == STATE_DISABLED || state == STATE_FAILED) {
                return;
            }
            sleep(150);
        }
    }

    /**
     * AOSP 4.4 的 softap.conf 直接保存原始 SSID / 密码，无需加引号。
     * NetworkManagementService 根据 getAuthType() 映射为 wpa2-psk / open。
     */
    public static WifiConfiguration buildConfigFromPrefs(SharedPreferences prefs) {
        WifiConfiguration config = new WifiConfiguration();
        String ssid = prefs.getString(KEY_SSID, DEFAULT_SSID);
        String password = prefs.getString(KEY_PASSWORD, DEFAULT_PASSWORD);
        if (ssid == null || ssid.length() == 0) {
            ssid = DEFAULT_SSID;
        }
        if (ssid.length() > 32) {
            ssid = ssid.substring(0, 32);
        }
        config.SSID = ssid;
        config.hiddenSSID = false;

        if (password == null || password.length() < 8) {
            config.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
            config.preSharedKey = null;
        } else {
            if (password.length() > 63) {
                password = password.substring(0, 63);
            }
            // 只设置 bit 4；getAuthType() 返回 WPA2_PSK -> netd 使用 wpa2-psk
            config.allowedKeyManagement.set(KEY_MGMT_WPA2_PSK);
            config.preSharedKey = password;
            config.allowedPairwiseCiphers.set(WifiConfiguration.PairwiseCipher.CCMP);
            config.allowedGroupCiphers.set(WifiConfiguration.GroupCipher.CCMP);
        }
        return config;
    }

    public static String describeState(int state, Context context, String error) {
        switch (state) {
            case STATE_ENABLED:
                return context.getString(R.string.status_on);
            case STATE_DISABLED:
                return context.getString(R.string.status_off);
            case STATE_ENABLING:
            case STATE_DISABLING:
                return context.getString(R.string.status_busy);
            default:
                if (error != null && error.length() > 0) {
                    return context.getString(R.string.status_failed);
                }
                return context.getString(R.string.status_unknown);
        }
    }

    public static String describeError(String error, Context context) {
        if ("unsupported".equals(error)) {
            return context.getString(R.string.error_unsupported);
        }
        if (error != null && error.contains("SecurityException")) {
            return context.getString(R.string.error_denied);
        }
        return context.getString(R.string.error_failed);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String explain(Throwable t) {
        Throwable cause = t;
        if (t instanceof InvocationTargetException && t.getCause() != null) {
            cause = t.getCause();
        }
        String name = cause.getClass().getSimpleName();
        String message = cause.getMessage();
        return name + (message == null ? "" : ": " + message);
    }
}
