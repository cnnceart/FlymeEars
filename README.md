# FlymeEars

**让第三方蓝牙耳机在 Flyme 上获得魅族耳机的系统级体验。**

<p>
  <img alt="version" src="https://img.shields.io/badge/version-2.1.0-blue?style=flat-square">
  <img alt="license" src="https://img.shields.io/badge/license-GPL--3.0--only-blue?style=flat-square">
  <img alt="platform" src="https://img.shields.io/badge/platform-Android%2012%2B-green?style=flat-square">
  <img alt="framework" src="https://img.shields.io/badge/framework-LSPosed-orange?style=flat-square">
</p>

FlymeEars 是一个 LSPosed 模块：它在**自己的进程**里用耳机私有 RFCOMM 协议读取第三方耳机（当前 OPPO Enco 系列）的状态，再把这些状态投影成魅族耳机 SDK 的数据，让连接弹窗、设备列表、详情页和设备中心卡片按原生逻辑工作。模块不重绘界面，不改蓝牙栈，也不依赖 OPPO「欢律」。

> **非官方项目**，与魅族、OPPO 无隶属关系。模块会注入 SystemUI 与魅族耳机 App，属于系统级改动，安装前请阅读[免责声明](#免责声明)。
>
> 当前版本 **2.1.0**（2026-12-29），仅 **OPPO Enco X2** 实机验证。验证环境：魅族 21 Pro（Flyme 12.6.0.0A / Android 16）+ 魅族耳机 App `100.12.23` + OPPO Enco X2。
>
> **2.0.0 已因严重耗电/系统卡顿问题撤回，请勿安装；如已安装请先卸载。** 2.0.1 修复了 Broker 事件环路，并支持直接通过文件管理器安装，不再需要 `--force-queryable` 或 `-g`。

**适用**：已 root 并安装 LSPosed 的 Flyme 用户，使用 OPPO Enco 系列耳机。

**不适用**：非 Flyme 系统、未 root，或想要通用蓝牙增强工具的用户。

## 目录

- [功能](#功能)
- [兼容性](#兼容性)
- [能力与协议](#能力与协议)
- [实验能力授权](#实验能力授权)
- [安装](#安装)
- [已知限制](#已知限制)
- [常见问题](#常见问题)
- [工作原理](#工作原理)
- [构建与测试](#构建与测试)
- [致谢](#致谢)
- [许可](#许可)
- [免责声明](#免责声明)

## 功能

### 连接与展示

- **连接弹窗**：耳机连上时由 SystemUI 拉起原生弹窗，显示名称、配图、左右耳与充电盒电量；弹窗使用独立隐藏任务，由原生超时或用户操作关闭，不留在最近任务、也不会带出后台详情页。
- **设备列表**：第三方耳机出现在「我的设备」，行内显示连接状态与电量；车载等非耳机设备被过滤。
- **设备详情**：原生页面展示电量（含充电状态）、降噪三态与四档、噪声方式、声效调节、高级功能入口；顶部产品图按适配器替换。
- **设备中心**：向系统设备中心推送连接/模式回调；卡片名称、电量文字与大图由 SystemUI 侧 Hook 修正。
- **添加设备**：原生扫描页可发现耳机，点「连接」走原生配对流程，图标按适配器替换。

### 控制

- **降噪**：关闭 / 降噪 / 通透三态，智能 / 深度 / 均衡 / 轻度四档；界面高亮只在耳机回读确认后变化。
- **设备双连**：原生「设备双连」页开关下发命令，页面列出耳机记录的两台设备。
- **重命名**：详情页重命名，模块侧按 MAC 持久化到 SQLite。
- **佩戴 / 在盒检测**：状态驱动的提示与弹窗。

### 音频

- **高品质音频**：AAC / LHDC 行，勾选态由耳机回读；LDAC 仅在本机提供 LDAC 编码库时才显示。
- **预设 EQ**：声效调节里的原生预设（默认 / 高音增强 / 均衡调音）。
- **自定义 EQ（实验能力）**：宿主「自定义」项由模块门禁；授权后打开原生 10 段滑杆页，曲线折叠为耳机 6 段下发，**只有耳机回读确认才算成功**。

### 系统集成

- **零重绘**：所有界面由魅族耳机 App / SystemUI 自己渲染，模块只提供数据。
- **无厂商 App**：不依赖「欢律」，通过 RFCOMM 直连耳机。
- **原生回调**：状态经魅族 SDK 的回调链回传，页面刷新、断开弹窗等行为与真机一致。
- **失败放行**：宿主版本不匹配时不安装任何 Hook；命令没有回读证据时界面不承诺成功。

## 兼容性

### 环境

| 项目 | 要求 / 已验证 |
|---|---|
| 系统 | Flyme；实机验证 Flyme 12.6.0.0A / Android 16（APK `minSdk 31`） |
| 机型 | 魅族 21 Pro；其他机型未验证 |
| 框架 | LSPosed（libxposed API 102） |
| 宿主 | 魅族耳机 App **必须精确为 `100.12.23`**；其他版本不安装 Hook（失败放行） |
| 模块版本 | 2.1.0（`versionCode 20100`） |

### 耳机

| 耳机 | 状态 | 说明 |
|---|---|---|
| OPPO Enco X2 | ✅ 实机验证 | 魅族 21 Pro + Flyme 12.6.0.0A |
| 其他 OPPO Enco 型号 | 🧪 按型号映射 | 未逐一验证 |
| 其他品牌（通用适配器） | 🧪 仅代码与单测 | 只提供真实名称、连接状态与本地重命名；无第二台硬件实机验证 |

## 能力与协议

以下能力以 OPPO Enco X2 为准；协议列为耳机侧 opcode，`0x84xx` 是 ACK，**设置是否生效以回读为准**。

| 能力 | 原生入口 | 协议 | 状态 |
|---|---|---|---|
| 连接弹窗（名称 / 配图 / 电量） | 连接耳机时自动弹出 | `0x0106` + 私有握手 | ✅ |
| 设备列表（行内电量 / 降噪） | 耳机 App → 我的设备 | — | ✅ |
| 详情页电量（左 / 右 / 盒 + 充电） | 设备详情 → 电量卡片 | `0x8106` | ✅ |
| 降噪三态（关闭 / 降噪 / 通透） | 详情页 → 噪声控制 | `0x0404` / `0x810C` | ✅ |
| 降噪四档（智能 / 深度 / 均衡 / 轻度） | 详情页 → 降噪方式 | `0x0404`（档位） | ✅ |
| 预设 EQ | 详情页 → 声效调节 | `0x0406` / `0x010F` | ✅ |
| 自定义 EQ（10 段 → 6 段） | 声效调节 → 自定义 | `0x0411` + `0x040E` + `0x0116` | 🧪 下发成功，实机回读未确认（TIMEOUT） |
| 高品质音频（AAC / LHDC，含 Hi-Res） | 详情页 → 高品质音频 | `0x041A` / `0x0114` | ✅ 页面与回读；LDAC 按本机能力门禁（本机无编码库故不提供）；Hi-Res 需授权，开启会触发一次重连 |
| 设备双连 | 详情页 → 设备双连 | `0x0403`（`11`）+ `0x0112` | ✅ 页面与回读；开关切换未实机切换 |
| 佩戴 / 在盒检测 | 状态驱动（提示 / 弹窗） | `0x0109` / `0x0204` | ✅ |
| 重命名 | 详情页 → 重命名 | —（模块侧持久化） | ✅ |
| 设备中心推送 | 控制中心耳机卡片 | —（宿主 Binder 回调） | ✅ 推送日志；卡片外观保持宿主原生（未改动） |
| 低延迟 / 高分辨率 / 查找耳机 | 视宿主入口 | `0x0403` 等 | 🧪 实验能力，无可靠回读，不伪造确认 |

> ✅ 实机验证　🧪 部分验证 / 实验性　⬜ 未接 UI

## 实验能力授权

没有可靠回读证据的能力（自定义 EQ、低延迟、高分辨率、查找耳机）默认**不下发**。

1. 打开 LSPosed → 模块 → **FlymeEars** → 打开设置页（模块设置了 `MODULE_SETTINGS` 入口，桌面不显示独立图标；系统安装器的「打开」如可用也可进入）。
2. 首次进入设置页会先说明权限用途，点击「授予附近设备权限」后再弹出系统授权框；授权后显示已识别的耳机与 LSPosed 宿主接入状态。系统弹窗由 Android 的“附近设备”权限组生成，实际申请的只是 `BLUETOOTH_CONNECT`，模块不调用扫描 API。
3. 在「实验功能」卡片中用中文名称按设备开启或关闭实验能力；取消勾选即恢复默认。原始 `adapterId`、状态枚举和能力枚举等诊断信息只在 debug 构建的「开发者信息」中显示。

授权按设备 MAC 持久化在模块进程的 SQLite 中（`flymeears_broker.db`），模块进程重启后仍然生效；宿主进程通过 `BrokerProvider` 读取，约 1.5 秒内生效，无需重启魅族耳机 App。

## 安装

### 前置条件

- 已 root（Magisk / KernelSU / APatch 等），安装并启用 LSPosed。
- Flyme 系统（实机验证 Flyme 12.6.0.0A / Android 16），魅族耳机 App 版本为 `100.12.23`。
- 耳机已在系统蓝牙里完成配对。

### 步骤

1. 从 [Releases](https://github.com/cnnceart/FlymeEars/releases) 下载 APK，在文件管理器/系统安装器中直接安装。无需 `--force-queryable`，也无需预先授予蓝牙权限。
2. 打开 LSPosed → 模块 → 启用 **FlymeEars**，点击模块页的打开/设置入口进入 **FlymeEars 设置**，点击页面上的「授予附近设备权限」并在系统弹窗中允许。这一步还会为本机宿主授予 `BrokerProvider` 的 URI 可见性并启动模块进程。
3. 在 LSPosed 中勾选作用域：`com.android.systemui`、`com.meizu.earphone`（可选 `com.meizu.connectivitysettings`）。
4. 重启手机。开机广播会重新确认宿主可见性并拉起模块进程。

如果跳过第 2 步直接重启，应用仍处于 stopped 状态，宿主无法连接；从 LSPosed 模块页打开一次设置页并重启即可。

### 验证是否生效

- 打开魅族耳机 App，设备列表出现耳机并显示「已连接」。
- 连接耳机，系统弹出原生连接弹窗。
- 进入详情页，电量、噪声控制、声效调节可用；日志（tag `FlymeEars`）出现 `host hooks: 安装完成` 与 `eq hooks: 安装完成`。

### 升级与卸载

- **升级**：下载新 APK 直接覆盖安装 → 从 LSPosed 模块页打开一次 FlymeEars 设置 → 重启手机。
- **卸载**：在 LSPosed 中停用模块 → 卸载 APK → 重启手机。

## 已知限制

- 仅 Enco X2 实机验证；其他 OPPO Enco 型号按型号映射处理，未逐一验证。
- 自定义 EQ 在当前固件上**回读未确认**：命令会下发，但耳机没有返回可匹配的 `0x0116` 滤波系数，模块按 TIMEOUT 处理并把滑杆恢复为回读值，不会伪造成功提示。
- **Hi-Res 需要重连**：开启 Hi-Res 会重新协商编码，A2DP 会断开并自动重连（不是重启耳机）；未在 FlymeEars 设置里授权 HIGH_RESOLUTION 时该开关不会下发、也不会引发重连。
- 设备中心卡片：推送链路已验证；卡片图标与标题**保持宿主原生小耳机样式**，模块不做外观替换。
- 设备双连开关切换会重启耳机，未在本次验收中实机切换。
- **断开/连接**：详情页与设备中心卡片的「断开连接」由 SystemUI 侧真正断开 A2DP/HEADSET/LE_AUDIO，只有音频事实变化后界面才显示已断开；失败会提示「未生效，请在系统蓝牙设置中…」。「重新连接」（列表按钮与设备中心卡片）走同一通道，已真机验证；连接进行中会忽略「仍未连上」的中间事实刷新，不会误报失败。
- 通用适配器与多设备隔离只有单测，没有第二台第三方耳机实机。
- 充电状态：耳机在盒内不置 bit7，模块按「在盒 = 充电」推断；进盒瞬间可能有 2–3 秒延迟。
- 降噪切换需要佩戴耳机；未佩戴时原生页面会提示并回滚。
- 宿主 App 或系统更新可能改变内部方法签名；非 `100.12.23` 版本直接不安装 Hook。

## 常见问题

**装完没有效果？**
先看设置页的「LSPosed 宿主状态」：若系统界面/魅族耳机显示「尚未接入」，检查 LSPosed 中模块是否启用、作用域是否勾选、安装后是否重启；再看日志里有没有 `FlymeEars` 的输出。

**宿主报 `Unknown authority …broker` 或 `Failed to find provider info …`？**
确认已经从 LSPosed 模块页打开过 FlymeEars 设置并授予「附近设备」权限，然后勾选宿主作用域并重启手机。2.0.1 起模块会在启动时向宿主授予 Provider URI 权限，不再需要 `--force-queryable`。如果应用被系统设置「强行停止」，需要重新从 LSPosed 模块页打开设置；Android 不会向处于 forced-stop 状态的应用派发后台广播。

**耳机连上了但没有弹窗？**
确认耳机名称没有被改成非 OPPO / Enco；首次连接后稍等几秒。

**系统或耳机 App 更新后失效？**
模块只支持 `100.12.23`，其他版本会失败放行。请附上版本号提 issue。

**调试时 `uiautomator dump` 报 `already registered` 或进程被 `Killed`？**
手机上启用了 GKD 的 root 特权服务（`pk-…-li.songe.gkd:priv-server`）占用 UiAutomation。临时 `pm disable-user --user 0 li.songe.gkd` 后再抓，用完 `pm enable li.songe.gkd` 还原。这只影响调试手段，不影响模块功能。

**怎么反馈问题？**
附机型、Flyme 版本、耳机型号与固件、模块版本，以及 `FlymeEars` 日志；不要贴隐私数据。

## 工作原理

模块分五层，宿主只做「规范能力 ∩ 宿主可表达能力」的版本化投影：

```text
耳机帧 → :protocol-oppo（OPPO 协议 / OppoEncoAdapter）
        → :runtime（每设备唯一 Broker / DeviceRuntime，命令回读确认，按 MAC 持久化）
        → :ipc（ContentProvider Parcelable IPC，调用方 UID 白名单）
        → :host-meizu（版本符号表 + 能力投影 + 宿主 Hook）
        → 魅族耳机 App / SystemUI 原生界面
```

- `:core` 是不依赖 Android / LSPosed / 品牌的规范模型（设备身份、能力、观察值、命令、归并器、适配器 SPI）。
- 命令只有在与回读匹配时才标记 CONFIRMED；ACK 不等于成功，超时恢复最后一次确认状态。
- 跨进程控制不用 `bindService`（Flyme 包可见性会 not found），而是导出的 `BrokerProvider` + `ContentObserver`。
- 模块启动时向三个宿主包授予 `BrokerProvider` 的只读 URI 权限；Android 的包自动可见规则因此允许宿主访问 Provider，普通安装无需 `force-queryable`。
- Provider 的读取方法无副作用；系统事实只来自蓝牙/音频回调和首次启动、授权后的显式刷新。快照只在语义变化时发布。

## 构建与测试

需要 JDK 17、Android SDK 37（`platforms;android-37.0`）；Gradle 9.6.0 由 wrapper 提供。先在 `local.properties` 里配置 `sdk.dir`。

```powershell
.\gradlew.bat :core:test :protocol-oppo:test :runtime:test :host-meizu:test :app:testDebugUnitTest :app:assembleDebug
```

当前全量单测 **86 项，0 失败**。产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

release 构建（`assembleRelease`）沿用 debug 签名，便于直接覆盖安装；版本号在 `app/build.gradle.kts` 的 `versionCode` / `versionName`。

### 普通构建与开发者构建

- `assembleDebug`：显示「开发者信息」卡片（版本/进程/宿主最近调用时间、设备 MAC/adapterId/连接状态/epoch/revision、能力验证与原始观察值），支持复制诊断文本；版本名带 `-dev` 后缀，模块显示名带 `Dev`。
- `assembleRelease`：只显示面向用户的设置、权限、宿主接入状态和设备/实验功能，不编译显示原始诊断面板（由 `BuildConfig.DEVELOPER_UI` 控制）。
- 权限仍由用户在首次打开设置页时通过系统弹窗授予；release 不自动申请 root 或绕过权限。开发者安装 debug 包后可用 `adb shell pm grant io.github.cnnceart.flymeears android.permission.BLUETOOTH_CONNECT` 预授权，但不要在正式用户流程中依赖。
- 设置页使用 Android 平台控件、平台 DayNight 主题与 XML drawable，不引入 AppCompat/Material/AndroidX UI 依赖；权限请求使用平台 `requestPermissions`/`onRequestPermissionsResult`，首次先展示用途说明，用户点击后请求；拒绝后保留重试提示，永久拒绝后提供「去系统设置开启权限」。

## 致谢

- [HyperEars](https://github.com/silverpoetry/HyperEars)（GPL-3.0-only）—— OPPO Enco 私有协议实现与耳机渲染素材；本项目的协议层移植自它
- [flyme-mod](https://github.com/rikumi/flyme-mod)（MIT）—— 魅族耳机 SDK 的 Binder 通道用法参考
- [MelodyCodecTweaker](https://github.com/Andrea-lyz/MelodyCodecTweaker)（Apache-2.0）—— 宿主注入与诊断结构参考
- [LSPosed](https://github.com/LSPosed/LSPosed) / libxposed（Apache-2.0）—— 模块框架

完整出处与许可说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 许可

Copyright (C) 2026 cnnceart

本项目以 **GPL-3.0-only** 发布，完整条款见 [LICENSE](LICENSE)。协议层移植自 HyperEars（GPL-3.0-only），因此本项目作为衍生作品同样只能按 GPL-3.0-only 分发，而非「GPL-3.0 或更高版本」。

## 免责声明

- 本项目为非官方项目，与魅族、OPPO 及其关联公司无隶属关系，也未获其授权；相关商标与产品名称归各自权利人所有。
- 模块通过 Hook 注入系统进程，可能导致系统不稳定、耳机异常或数据丢失，请自行评估风险。
- 因使用本项目产生的任何直接或间接损失，作者不承担责任。
- 安装前请确认了解如何停用 LSPosed 模块或进入 Recovery，并备份重要数据。
