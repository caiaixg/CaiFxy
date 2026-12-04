package io.github.gcbond.openhc.platform.wifi

import android.annotation.SuppressLint
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import java.lang.reflect.Method
import java.security.SecureRandom
import java.util.BitSet

/**
 * 安卓 8.0 以下（API 16～25）开热点用的旧接口。
 *
 * 系统从安卓 8.0 才提供「只供本地通信」的 `startLocalOnlyHotspot`；更早的版本只有隐藏接口
 * `WifiManager.setWifiApEnabled(WifiConfiguration, boolean)`（安卓 4.1～7.1 上是 `@hide`，不在公开 SDK 里），
 * 它没有「只给本地用」的语义，就是把车机变成普通个人热点：**手机走这个热点上网时用的是车机的数据网络**
 * （车机没有联网时手机也上不了网，这一点和安卓 8.0 的本地热点不同）。
 *
 * 权限（AOSP 源码核实）：
 * - 安卓 4.0～5.1：`CHANGE_WIFI_STATE`（安装即授予）就够；这几个版本的 `WifiService.setWifiApEnabled` 只 `enforceChangePermission`；
 * - 安卓 6.0～7.1：`WifiServiceImpl.setWifiApEnabled` 还会调 `ConnectivityManager.enforceTetherChangePermission`，
 *   它要求 `WRITE_SETTINGS` 的 appop（用户在系统设置里授权，`Settings.ACTION_MANAGE_WRITE_SETTINGS`）。
 *
 * 名字、密码由我们自己定（`OpenHC-xxxx` + 8 位随机数字），不用像新接口那样等系统生成再读回来。
 * 系统没有「热点开好了」的回调，只能轮询 `getWifiApState()`。
 *
 * 反射读隐藏接口：安卓 9 起才有非公开接口限制，这些车机（≤ 7.1）上不存在这个问题；
 * 万一以后的系统把接口拿掉，[enable] 会抛 [UnsupportedOperationException]，由调用方按失败报。
 */
object LegacyHotspot {
    /** 热点名前缀，后面接 4 位数字。 */
    private const val SSID_PREFIX = "OpenHC-"

    /** 热点密码长度（WPA2 要求 8 位以上）。 */
    private const val PASSPHRASE_LENGTH = 8

    /** 只有安卓 8.0 以下才走这里。 */
    fun isLegacy(sdkInt: Int): Boolean = sdkInt < Build.VERSION_CODES.O

    /** 这个系统版本走旧接口时还要不要用户去系统设置里授权 `WRITE_SETTINGS`（安卓 6.0 起要）。 */
    fun needsWriteSettings(sdkInt: Int): Boolean = sdkInt in Build.VERSION_CODES.M until Build.VERSION_CODES.O

    /**
     * 旧接口能不能用（反射找得到 `setWifiApEnabled`）。两条路任一在就可用：
     * WifiManager 上的方法，或 IWifiManager binder 上的方法。
     */
    fun available(): Boolean = try {
        setApMethod() != null || serviceApMethodPresent()
    } catch (e: RuntimeException) {
        false
    }

    /** binder 接口上有没有 setWifiApEnabled（查 IWifiManager 接口，不依赖实例、不真的调用）。 */
    private fun serviceApMethodPresent(): Boolean = try {
        val iWifiManager = Class.forName("android.net.wifi.IWifiManager")
        iWifiManager.methods.any {
            it.name == "setWifiApEnabled" && it.parameterTypes.size == 2 && it.parameterTypes[1] == java.lang.Boolean.TYPE
        }
    } catch (e: ClassNotFoundException) {
        false
    } catch (e: Exception) {
        false
    }

    /**
     * 生成一份热点配置：WPA2-PSK/AES(CCMP)、2.4 GHz、由系统挑信道。
     *
     * 关键点（安卓 4.4 实测，参照 AOSP 4.4 的 WifiApConfigStore / NetworkManagementService）：
     * - `allowedKeyManagement` 必须置 WPA2_PSK 位。这个常量在 API 19 的 SDK 里是 @hide，运行时值是 4；
     *   本模块用高版本 compileSdk 编译，直接引用 `WifiConfiguration.KeyMgmt.WPA2_PSK` 会拿到编译期的值，
     *   与老系统不一致时 netd 会按 open 网络配置、热点开不起来。因此**运行时反射读常量值**，读不到再用 4。
     * - `allowedPairwiseCiphers` / `allowedGroupCiphers` 必须置 CCMP（AES），否则 WPA2 的加密套件不完整，
     *   部分 4.x ROM 的 netd 会拒绝启动 SoftAp。之前只设了 keyManagement，就是这里开不起来。
     * - `apBand`、`apChannel` 是隐藏字段，不写即默认值 0 = 2.4 GHz、0 = 系统挑信道。
     */
    @Suppress("DEPRECATION")
    fun configuration(random: SecureRandom = SecureRandom()): WifiConfiguration {
        val config = WifiConfiguration()
        config.SSID = SSID_PREFIX + (1000 + random.nextInt(9000))
        config.preSharedKey = randomPassphrase(random)
        config.allowedKeyManagement = BitSet().apply { set(wpa2PskBit()) }
        // WPA2 必须用 CCMP(AES)：缺这两位时部分 4.x ROM 建热点失败。
        // PairwiseCipher.CCMP / GroupCipher.CCMP 是公开常量、各 SDK 值稳定，直接引用编译期常量。
        config.allowedPairwiseCiphers = BitSet().apply { set(WifiConfiguration.PairwiseCipher.CCMP) }
        config.allowedGroupCiphers = BitSet().apply { set(WifiConfiguration.GroupCipher.CCMP) }
        return config
    }

    /**
     * WPA2_PSK 在 KeyMgmt 里的位号。优先运行时反射读（拿老系统上的真实值），读不到用 AOSP 4.4 的 4。
     * `WifiConfiguration.KeyMgmt` 是静态内部类，常量是 `static final int`，反射 Field.get(null) 可拿到。
     */
    private fun wpa2PskBit(): Int = try {
        val cls = Class.forName("android.net.wifi.WifiConfiguration\$KeyMgmt")
        val field = cls.getField("WPA2_PSK")
        (field.get(null) as? Int)?.takeIf { it >= 0 } ?: WPA2_PSK_FALLBACK
    } catch (e: Exception) {
        WPA2_PSK_FALLBACK
    }

    /** WPA2_PSK 位号兜底（AOSP 4.4 的值）。 */
    private const val WPA2_PSK_FALLBACK = 4

    /** 读旧配置里的频段、信道（隐藏字段，反射读；读不到传 null）。频段 0 = 2.4 GHz、1 = 5 GHz。 */
    fun bandHint(config: WifiConfiguration?): io.github.gcbond.openhc.platform.wifi.HotspotBandHint? {
        if (config == null) return null
        return io.github.gcbond.openhc.platform.wifi.LocalHotspotRules.bandHintFromLegacy(
            intField(config, "apBand"),
            intField(config, "apChannel"),
        )
    }

    private fun intField(target: Any, name: String): Int? = try {
        target.javaClass.getField(name).getInt(target)
    } catch (e: NoSuchFieldException) {
        null
    } catch (e: IllegalAccessException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    private fun randomPassphrase(random: SecureRandom): String =
        (1..PASSPHRASE_LENGTH).map { DIGITS[random.nextInt(DIGITS.length)] }.joinToString("")

    /**
     * 开或关热点。[config] 为 null 表示关掉。返回系统有没有收下这次调用（`false` = 系统说没成功）。
     *
     * 依次尝试两条路，任一成功即返回：
     * 1. [WifiManager] 上的公开隐藏方法 `setWifiApEnabled`（绝大多数 4.x ROM 都有）；
     * 2. 直接调 `WifiManager.mService`（IWifiManager binder）的同名方法——有的定制 ROM 把 WifiManager 的
     *    公开方法裁了或改了签名，但底层 binder 接口还在，这条路能救回来。
     *
     * 两条都试过仍失败时抛出带完整诊断的异常，调用方把 message 写进日志就能看出卡在哪一步。
     *
     * @throws SecurityException 没有 `CHANGE_WIFI_STATE`，或安卓 6.0 起没有 `WRITE_SETTINGS`。
     * @throws UnsupportedOperationException 这个系统两条路都没有（安卓 8.0 起用本地热点）。
     */
    @SuppressLint("MissingPermission")
    fun enable(manager: WifiManager, config: WifiConfiguration?, enabled: Boolean): Boolean {
        val failures = ArrayList<String>()

        // 路 1：WifiManager 公开隐藏方法。
        setApMethod()?.let { method ->
            try {
                val result = method.invoke(manager, config, enabled) as? Boolean ?: false
                if (result) return true
                failures += "WifiManager.setWifiApEnabled 返回 false"
            } catch (e: java.lang.reflect.InvocationTargetException) {
                val cause = e.cause ?: e
                if (cause is SecurityException) throw cause
                failures += "WifiManager.setWifiApEnabled 抛 ${cause.javaClass.simpleName}: ${cause.message}"
            } catch (e: IllegalAccessException) {
                failures += "WifiManager.setWifiApEnabled 读不到：${e.message}"
            } catch (e: RuntimeException) {
                failures += "WifiManager.setWifiApEnabled 出错：${e.javaClass.simpleName}: ${e.message}"
            }
        } ?: run {
            failures += "WifiManager 上没有 setWifiApEnabled 方法"
        }

        // 路 2：直接调 IWifiManager binder（mService 字段，从 4.2 到 13 都没改过名字）。
        try {
            val result = enableViaService(manager, config, enabled)
            if (result == true) return true
            failures += if (result == null) "IWifiManager binder 上没有 setWifiApEnabled" else "IWifiManager.setWifiApEnabled 返回 false"
        } catch (e: SecurityException) {
            throw e
        } catch (e: RuntimeException) {
            failures += "IWifiManager.setWifiApEnabled 出错：${e.javaClass.simpleName}: ${e.message}"
        }

        throw UnsupportedOperationException("开热点两条路都失败：${failures.joinToString("；")}")
    }

    /**
     * 备用路径：反射 `WifiManager.mService` 拿到 IWifiManager binder，直接调它的 `setWifiApEnabled`。
     * 返回 null 表示这条路上某个环节找不到（binder 字段/方法不存在），由调用方记进诊断。
     */
    private fun enableViaService(manager: WifiManager, config: WifiConfiguration?, enabled: Boolean): Boolean? = try {
        val field = WifiManager::class.java.getDeclaredField("mService").apply { isAccessible = true }
        val service = field.get(manager) ?: return null
        val method = try {
            service.javaClass.getMethod("setWifiApEnabled", WifiConfiguration::class.java, java.lang.Boolean.TYPE)
        } catch (e: NoSuchMethodException) {
            // 方法可能声明在父类/接口上（Stub.Proxy），沿继承链找。
            service.javaClass.methods.firstOrNull {
                it.name == "setWifiApEnabled" && it.parameterTypes.size == 2 &&
                    it.parameterTypes[1] == java.lang.Boolean.TYPE
            } ?: return null
        }
        method.invoke(service, config, enabled) as? Boolean
    } catch (e: NoSuchFieldException) {
        null
    } catch (e: IllegalAccessException) {
        null
    } catch (e: java.lang.reflect.InvocationTargetException) {
        val cause = e.cause ?: e
        if (cause is SecurityException) throw cause
        throw IllegalStateException(cause.message ?: cause.javaClass.simpleName, cause)
    }

    /** 热点现在的状态（[WifiManager.WIFI_AP_STATE_ENABLED] 等）；读不到返回 -1。 */
    fun state(manager: WifiManager): Int = try {
        val method = WifiManager::class.java.getMethod("getWifiApState")
        method.invoke(manager) as? Int ?: -1
    } catch (e: Exception) {
        -1
    } catch (e: RuntimeException) {
        -1
    }

    /** 系统现在的热点配置（读回来核对名字和密码）；读不到返回 null。 */
    fun currentConfiguration(manager: WifiManager): WifiConfiguration? = try {
        val method = WifiManager::class.java.getMethod("getWifiApConfiguration")
        method.invoke(manager) as? WifiConfiguration
    } catch (e: Exception) {
        null
    } catch (e: RuntimeException) {
        null
    }

    /**
     * 开热点失败时的一句诊断：把当时系统热点状态、WiFi 开关、系统里存的热点配置摊开，
     * 便于区分「station 没关」「系统配置缺失」「接口被拒」等情形。只做只读调用，不改任何状态。
     */
    fun diagnose(manager: WifiManager): String {
        val parts = ArrayList<String>()
        parts += "AP 状态 ${state(manager)}（13=已开 12=开启中 11=关闭中 10=关 14=失败）"
        parts += "WiFi ${if (manager.isWifiEnabled) "开" else "关"}"
        val current = currentConfiguration(manager)
        parts += if (current == null) {
            "系统热点配置读不到"
        } else {
            "系统热点配置 SSID=${current.SSID?.takeIf { it.isNotBlank() } ?: "空"}，" +
                "口令${if (current.preSharedKey.isNullOrEmpty()) "空" else "有"}"
        }
        parts += "接口 ${if (setApMethod() != null) "WifiManager 有" else "WifiManager 无"}，" +
            "${if (serviceApMethodPresent()) "binder 有" else "binder 无"}"
        return parts.joinToString("；")
    }

    /** 反射拿 `setWifiApEnabled(WifiConfiguration, boolean)`；拿不到返回 null。 */
    private fun setApMethod(): Method? = try {
        WifiManager::class.java.getMethod("setWifiApEnabled", WifiConfiguration::class.java, Boolean::class.javaPrimitiveType)
    } catch (e: NoSuchMethodException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    private const val DIGITS = "0123456789"
}
