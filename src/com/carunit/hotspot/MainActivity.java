package com.carunit.hotspot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private TextView mStatusText;
    private TextView mDetailText;
    private Button mToggleBtn;
    private Button mConfigBtn;
    private CheckBox mAutoDisableWifi;
    private CheckBox mRestoreWifi;
    private CheckBox mBootStart;

    private HotspotController mController;
    private SharedPreferences mPrefs;
    private final Handler mHandler = new Handler();
    private volatile boolean mWorking = false;
    private boolean mReceiverRegistered = false;

    private final Runnable mPoller = new Runnable() {
        public void run() {
            refresh();
            mHandler.postDelayed(this, 1200);
        }
    };

    private final BroadcastReceiver mStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refresh();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.main);

        mStatusText = (TextView) findViewById(R.id.statusText);
        mDetailText = (TextView) findViewById(R.id.detailText);
        mToggleBtn = (Button) findViewById(R.id.toggleBtn);
        mConfigBtn = (Button) findViewById(R.id.configBtn);
        mAutoDisableWifi = (CheckBox) findViewById(R.id.autoDisableWifi);
        mRestoreWifi = (CheckBox) findViewById(R.id.restoreWifi);
        mBootStart = (CheckBox) findViewById(R.id.bootStart);

        mController = HotspotController.get(this);
        mPrefs = getSharedPreferences(HotspotController.PREF_NAME, Context.MODE_PRIVATE);

        mAutoDisableWifi.setChecked(mPrefs.getBoolean(HotspotController.KEY_AUTO_DISABLE_WIFI, true));
        mRestoreWifi.setChecked(mPrefs.getBoolean(HotspotController.KEY_RESTORE_WIFI, true));
        mBootStart.setChecked(mPrefs.getBoolean(HotspotController.KEY_BOOT_START, false));

        View.OnClickListener saveOption = new View.OnClickListener() {
            public void onClick(View v) {
                mPrefs.edit()
                        .putBoolean(HotspotController.KEY_AUTO_DISABLE_WIFI, mAutoDisableWifi.isChecked())
                        .putBoolean(HotspotController.KEY_RESTORE_WIFI, mRestoreWifi.isChecked())
                        .putBoolean(HotspotController.KEY_BOOT_START, mBootStart.isChecked())
                        .commit();
            }
        };
        mAutoDisableWifi.setOnClickListener(saveOption);
        mRestoreWifi.setOnClickListener(saveOption);
        mBootStart.setOnClickListener(saveOption);

        mToggleBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                toggleHotspot();
            }
        });
        mConfigBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showConfigDialog();
            }
        });

        if (!mController.isSupported()) {
            mStatusText.setText(R.string.error_unsupported);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter();
        filter.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED");
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        try {
            registerReceiver(mStateReceiver, filter);
            mReceiverRegistered = true;
        } catch (Throwable t) {
            mReceiverRegistered = false;
        }
        mHandler.post(mPoller);
    }

    @Override
    protected void onPause() {
        mHandler.removeCallbacks(mPoller);
        if (mReceiverRegistered) {
            try {
                unregisterReceiver(mStateReceiver);
            } catch (Throwable t) {
                // ignore
            }
            mReceiverRegistered = false;
        }
        super.onPause();
    }

    private void refresh() {
        final int state = mController.getState();
        final String error = mController.getLastError();

        if (mWorking) {
            mStatusText.setText(R.string.status_busy);
            mStatusText.setTextColor(0xff8a94a2);
        } else {
            mStatusText.setText(HotspotController.describeState(state, this, error));
            mStatusText.setTextColor(state == HotspotController.STATE_ENABLED ? 0xff1e9e57 : 0xff17253a);
        }

        String ssid = mPrefs.getString(HotspotController.KEY_SSID, HotspotController.DEFAULT_SSID);
        String password = mPrefs.getString(HotspotController.KEY_PASSWORD, HotspotController.DEFAULT_PASSWORD);
        String security = (password == null || password.length() < 8)
                ? getString(R.string.open_network)
                : "WPA2 · 密码 " + password;
        mDetailText.setText("名称：" + ssid + "\n加密：" + security);

        mToggleBtn.setText(state == HotspotController.STATE_ENABLED
                ? R.string.btn_turn_off : R.string.btn_turn_on);
        mToggleBtn.setEnabled(!mWorking);
    }

    private void toggleHotspot() {
        if (mWorking) {
            return;
        }
        final boolean enable = mController.getState() != HotspotController.STATE_ENABLED;
        mWorking = true;
        mToggleBtn.setEnabled(false);
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = mController.apply(MainActivity.this, enable);
                final String error = mController.getLastError();
                mHandler.post(new Runnable() {
                    public void run() {
                        mWorking = false;
                        refresh();
                        if (!ok) {
                            Toast.makeText(MainActivity.this,
                                    HotspotController.describeError(error, MainActivity.this),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "hotspot-toggle").start();
    }

    private void showConfigDialog() {
        View view = LayoutInflater.from(this).inflate(R.layout.config_dialog, null);
        final EditText ssidEdit = (EditText) view.findViewById(R.id.ssidEdit);
        final EditText passwordEdit = (EditText) view.findViewById(R.id.passwordEdit);
        ssidEdit.setText(mPrefs.getString(HotspotController.KEY_SSID, HotspotController.DEFAULT_SSID));
        passwordEdit.setText(mPrefs.getString(HotspotController.KEY_PASSWORD, HotspotController.DEFAULT_PASSWORD));

        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_title)
                .setView(view)
                .setPositiveButton(R.string.save, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        String ssid = ssidEdit.getText().toString().trim();
                        String password = passwordEdit.getText().toString().trim();
                        if (ssid.length() == 0) {
                            ssid = HotspotController.DEFAULT_SSID;
                        }
                        mPrefs.edit()
                                .putString(HotspotController.KEY_SSID, ssid)
                                .putString(HotspotController.KEY_PASSWORD, password)
                                .commit();
                        Toast.makeText(MainActivity.this, R.string.saved, Toast.LENGTH_SHORT).show();

                        if (mController.getState() == HotspotController.STATE_ENABLED) {
                            new Thread(new Runnable() {
                                public void run() {
                                    mController.setEnabled(true,
                                            HotspotController.buildConfigFromPrefs(mPrefs));
                                }
                            }, "hotspot-reconfig").start();
                        }
                        refresh();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
