# SIM Auto DNS

[中文](#中文) | [English](#english)

![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-1.9-7F52FF?logo=kotlin&logoColor=white)
![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-blue.svg)
[![Build APK](https://github.com/intjinfj/sim-auto-dns/actions/workflows/build-apk.yml/badge.svg)](https://github.com/intjinfj/sim-auto-dns/actions/workflows/build-apk.yml)

---

## 中文

**双卡安卓手机上，只在指定 SIM 卡的移动数据下自动启用「私人 DNS（DoT）」，其余时候自动切回「自动」模式。免 Root、纯本地运行（仅手动点连接测试时联网）。**

### 为什么做这个

安卓系统的「私人 DNS」是全局设置，不会区分你在用哪张卡上网。如果你只想在**某一张卡**（例如旅行用的境外 eSIM）的移动数据下使用指定的 DoT 服务器，而连 Wi-Fi 或用另一张卡时保持默认，就只能每次手动进设置改来改去。

SIM Auto DNS 在后台监听网络和默认上网卡的变化，替你自动改这个系统设置。浏览器和所有应用都会跟着生效，不需要浏览器自己支持 DoH，也不需要额外安装其他 DNS 工具。

### 切换规则

| 场景 | 私人 DNS |
| --- | --- |
| 未连 Wi-Fi + 移动数据已连接 + 当前上网卡 = 目标卡 | **指定 DNS 服务器**（你填的 DoT 主机名） |
| 其他所有情况（连了 Wi-Fi、切到另一张卡、关闭移动数据、无网络…） | **自动**（不清空已保存的主机名） |

### 功能

- 分别独立监听 Wi-Fi 与蜂窝网络，判断更准确，不会误判
- 监听默认上网卡切换（系统广播 + `multi_sim_data_call` 设置变化）
- 800 ms 防抖；写入前先比对，已经一致就不重复写
- 一键「将当前上网卡设为目标卡」，不用自己查卡 ID
- DoT 主机名可自定义（默认 `1dot1dot1dot1.cloudflare-dns.com`），带格式校验；点输入框有常用 DNS 下拉列表（Cloudflare / Google / Quad9 / AdGuard），自己输入的会保存为历史记录
- 静默的前台服务常驻，开机自启
- 显示权限状态、当前网络、当前上网卡、系统私人 DNS 状态，以及最近 10 条切换记录
- 可选：在最近任务列表中隐藏本应用的卡片（应用内开关）
- 连接测试：底部一键实测当前 DNS 是否连通（加密查询 + 延迟），预设和自定义都可测
- 纯本地运行：除手动点连接测试外无网络请求、无统计、无广告

### 系统要求

- **Android 9（API 28）及以上**（「私人 DNS」从 Android 9 开始提供）
- 双卡手机（单卡也能用，但意义不大）
- 一台装有 [ADB](https://developer.android.com/tools/releases/platform-tools) 的电脑（只用于授权一次）

### 安装与设置

1. **下载 APK**：在 [Releases](https://github.com/intjinfj/sim-auto-dns/releases/latest) 下载最新版的 `app-release.apk`，传到手机安装。
2. **ADB 授权一次**：手机开启「开发者选项 → USB 调试」，连上电脑后执行：

   ```bash
   adb shell pm grant com.custom.simautodns android.permission.WRITE_SECURE_SETTINGS
   ```

   App 首页也显示了这条命令，可以一键复制。授权会一直保留，卸载重装后才需要重新授权。

3. **绑定目标卡**：关闭 Wi-Fi，把移动数据切到你想使用 DoT 的那张卡，打开 App 点「将当前上网卡设为目标卡」。
4. **填写 DoT 主机名**（只填域名，例如 `dns.google`，不要带 `https://` 或斜杠），点保存。
5. **打开主开关**。建议再点「电池优化设置」把本应用设为「不限制」，防止被系统杀后台。可以点「立即检测并执行一次」验证效果。

### 国产系统授权注意

部分系统默认会拦截 ADB 修改权限，`pm grant` 时会报错 `SecurityException`：

- **小米 / Redmi（MIUI / HyperOS）**：在开发者选项中额外打开「**USB 调试（安全设置）**」（需要登录小米账号并插 SIM 卡）。
- **OPPO / 一加 / realme（ColorOS）**：在开发者选项底部打开「**禁止权限监控**」。
- **vivo / iQOO（OriginOS）**：如果授权失败，可以尝试在开发者选项中查找类似「USB 调试（安全设置）」的选项。

授权成功后，这些开关可以关回去，不影响已授予的权限。

### 自己验证

```bash
adb shell settings get global private_dns_mode       # opportunistic / hostname / off
adb shell settings get global private_dns_specifier  # 当前 DoT 主机名
```

### 说明

- 本应用只会修改 `private_dns_mode` 和 `private_dns_specifier` 这两个系统设置。
- 如果你填写的 DoT 服务器在当前网络下不可用，系统可能会提示「无法访问私人 DNS 服务器」，这时请换一个主机名。
- 如果你同时使用代理类工具，DNS 通常由它们接管，私人 DNS 可能不会生效。

### 自行编译

```bash
gradle assembleDebug   # 需要 JDK 17、Gradle 8.7、Android SDK 34
```

### 许可证

[MIT + NO CLAUDE (MITNC-1.0)](LICENSE)

---

## English

**On dual-SIM Android phones, automatically turn on Private DNS (DNS-over-TLS) only while you're on a specific SIM's mobile data, and switch back to Automatic everywhere else. No root, fully local.**

### Why

Android's Private DNS is a single global setting. It doesn't care which SIM you're using. If you want a DoT server only on **one particular SIM** (for example a travel or overseas eSIM), and the default behavior on Wi-Fi or the other SIM, you'd normally have to flip the setting by hand every time.

SIM Auto DNS watches network and default-data-SIM changes in the background and changes that system setting for you. Every browser and app follows it automatically. No in-browser DoH support or extra DNS app is needed.

### Rules

| Situation | Private DNS |
| --- | --- |
| No Wi-Fi + mobile data connected + current data SIM = target SIM | **Private DNS provider hostname** (your DoT host) |
| Anything else (Wi-Fi, other SIM, mobile data off, no network…) | **Automatic** (the saved hostname is kept) |

### Features

- Separate, independent Wi-Fi and cellular network callbacks for accurate detection
- Reacts to default data SIM changes (system broadcast + `multi_sim_data_call` setting observer)
- 800 ms debounce; settings are compared first and only written when they differ
- One-tap "use current data SIM as target", no need to look up subscription IDs
- Custom DoT hostname (default `1dot1dot1dot1.cloudflare-dns.com`) with validation; tap the field for a dropdown of well-known servers (Cloudflare / Google / Quad9 / AdGuard), and custom hostnames you enter are saved as history
- Silent foreground service, starts on boot
- Shows permission status, current network, current data SIM, system Private DNS state, and the last 10 switch events
- Optional: hide the app's card from the recents list (in-app toggle)
- Connectivity test: one tap at the bottom probes the current DNS server (encrypted query + latency), presets and custom hostnames alike
- Fully local: no network requests except the manual connectivity test, no analytics, no ads
- UI is in Simplified Chinese

### Requirements

- **Android 9 (API 28) or newer** (Private DNS was introduced in Android 9)
- A dual-SIM phone
- A computer with [ADB](https://developer.android.com/tools/releases/platform-tools), used once to grant the permission

### Install & setup

1. **Download the APK**: get `app-release.apk` from the latest [Release](https://github.com/intjinfj/sim-auto-dns/releases/latest) and install it on your phone.
2. **Grant the permission once over ADB** (enable Developer options → USB debugging first):

   ```bash
   adb shell pm grant com.custom.simautodns android.permission.WRITE_SECURE_SETTINGS
   ```

   The command is also shown in the app with a copy button. The grant persists until the app is uninstalled.

3. **Bind the target SIM**: turn off Wi-Fi, switch mobile data to the SIM that should use DoT, then tap "将当前上网卡设为目标卡" (set current data SIM as target).
4. **Enter your DoT hostname** (hostname only, e.g. `dns.google`, with no `https://` or slashes) and save.
5. **Turn on the main switch.** It's recommended to set battery usage to "Unrestricted" via the shortcut button. Use "立即检测并执行一次" (check now) to test.

### Notes for Xiaomi / OPPO and similar ROMs

Some ROMs block permission changes over ADB, and `pm grant` then fails with `SecurityException`:

- **Xiaomi / Redmi (MIUI / HyperOS)**: also enable "**USB debugging (Security settings)**" in Developer options (requires a Mi account and a SIM card).
- **OPPO / OnePlus / realme (ColorOS)**: enable "**Disable permission monitoring**" at the bottom of Developer options.
- **vivo / iQOO (OriginOS)**: if the grant fails, look for a similar "USB debugging (security settings)" option.

You can turn these back off after the grant succeeds.

### Verify

```bash
adb shell settings get global private_dns_mode       # opportunistic / hostname / off
adb shell settings get global private_dns_specifier  # current DoT hostname
```

### Notes

- The app only changes two system settings: `private_dns_mode` and `private_dns_specifier`.
- If your DoT server is unreachable on that network, Android may show "Private DNS server cannot be accessed". Try another hostname.
- If you use a proxy tool, it usually handles DNS itself, so Private DNS may not take effect.

### Build from source

```bash
gradle assembleDebug   # requires JDK 17, Gradle 8.7, Android SDK 34
```

### License

[MIT + NO CLAUDE (MITNC-1.0)](LICENSE)
