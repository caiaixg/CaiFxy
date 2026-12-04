package io.github.gcbond.openhc.settings

import android.content.Context
import androidx.core.content.edit

/**
 * 方向盘、媒体键切歌的开关（单独一个 SharedPreferences 文件），默认开。改动在下一次连接时生效。任意线程可读写。
 *
 * 开：投屏协商时声明按键（手机不选也不影响投屏），车机的媒体键转给手机。关：不声明，媒体键照车机原来的方式处理。
 */
class MediaKeyPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_ENABLED, value) }

    /**
     * 投屏画面开始显示时，自动向手机发一次「播放」键，让手机上的音乐 App 开始播放（不打开界面）。默认关。
     * 依赖按键通道：只有 [enabled] 开、且手机接受了 PLAY 时才会发；手机停在静音或没有音乐 App 时按了也不会响。
     */
    var autoPlayOnProjection: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PLAY, false)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_PLAY, value) }

    private companion object {
        const val FILE = "openhc-media-keys"
        const val KEY_ENABLED = "enabled"
        const val KEY_AUTO_PLAY = "auto_play_on_projection"
    }
}
