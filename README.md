# 车机热点开关（掌讯 SD8227 / Android 4.4.2）

一个面向安卓车机大屏的便携式 WLAN 热点开关。通过反射调用 Android 4.x 隐藏接口 `WifiManager.setWifiApEnabled()`，无需 Root 即可在多数 4.4 车机上开启/关闭热点。

## 功能

- 大按钮一键开启/关闭便携热点，界面按横屏车机尺寸设计（大字号、高对比度）
- 可修改热点名称（SSID）与密码（WPA2-PSK，至少 8 位；留空为开放网络）
- 自动处理 Android 4.4 上 Wi-Fi STA 与热点互斥：开启前可自动关闭 Wi-Fi，关闭热点后可恢复
- 可选“开机自动开启热点”
- 提供桌面小部件，1×1 即可一键切换

## 安装

1. 下载 `dist/CarHotspotSwitch_v1.0.apk`，拷贝到 U 盘或通过 `adb install` 安装到车机。
2. 在车机“设置 → 安全”中允许安装未知来源应用。
3. 首次打开后，在主界面设置热点名称和密码，再点击“开启热点”。

`adb install CarHotspotSwitch_v1.0.apk`

## 已知限制（重要）

- Android 从 6.0 起限制隐藏 API，但 **4.4.2 可以正常反射调用**；本应用仅支持 4.x 车机。
- 少数厂商 ROM 修改了 `WifiManager` 或要求调用方为系统签名应用。若提示“系统拒绝了热点操作”，可将 APK 放到 `/system/app/CarHotspot/`（权限 644）后重启车机；该操作需要 Root，属于可选兜底方案。
- 多数 Android 4.4 设备的 Wi-Fi 与热点共用同一网卡，无法同时连接外部 Wi-Fi 并开启热点。本应用默认在开启热点前关闭 Wi-Fi。
- APK 使用自签名证书（`CN=CarHotspot`）。覆盖安装时签名必须一致；如之前装过其他签名的同名应用，请先卸载。

## 云端构建

代码在 GitHub Actions 上使用 JDK 8 + Android API 19 + build-tools 19.1 编译，产物为 `dist/CarHotspotSwitch_v1.0.apk`。本地不需要安装 Android SDK。

构建流程见 `.github/workflows/build.yml` 与 `build.sh`：
1. 下载 API 19 platform 与 build-tools 19.1；
2. `aapt` 生成 `R.java`；
3. `javac -source 1.7 -target 1.7` 编译；
4. `dx` 生成 `classes.dex`，`aapt` 打包；
5. `zipalign` 对齐后用 `jarsigner`（SHA1withRSA，v1 签名）签名，确保 Android 4.4 可安装；
6. `aapt dump badging` 与 `jarsigner -verify` 做产物校验。

## 实现参考

- AOSP 4.4 `WifiApConfigStore`：确认 SSID/密码按原始字符串写入，默认 WPA2-PSK。
- Serval Project `WifiApControl`：隐藏方法扫描与热点状态值（10~14 减 10）处理。
- Commandr-Android `WifiAPUtils`：开启热点前关闭 Wi-Fi 的常见做法。

以上仅参考接口调用方式，代码为本项目独立实现（Apache-2.0 风格的接口用法，未复制第三方代码）。
