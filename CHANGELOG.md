# 更新日志

本项目的重要变更都记录在这里。格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循[语义化版本](https://semver.org/lang/zh-CN/)。

## [2.1.0] - 2026-12-29

### 变更

- 重做 FlymeEars 设置页：使用 Android 平台控件、DayNight 主题与 XML drawable 实现卡片布局与资源化文案，面向普通用户展示权限、LSPosed 宿主接入状态、已识别耳机和中文实验功能开关；不再展示 `adapterId`、`READY`、原始能力枚举等开发信息。
- 权限流程使用平台 `requestPermissions`/`onRequestPermissionsResult`：首次进入先说明用途，用户点击「授予附近设备权限」后请求；拒绝后保留重试，永久拒绝时提供「去系统设置开启权限」并支持从系统设置返回/撤销后的状态恢复。
- 不引入 AppCompat/Material/AndroidX UI 依赖，release APK 从 Material 版本的约 14.35 MB 降回约 5.18 MB。
- BrokerProvider 记录白名单宿主包最近调用时间，设置页显示 SystemUI/魅族耳机是否已接入，便于确认 LSPosed 作用域和重启是否生效。
- 引入 debug/release 构建差异：`BuildConfig.DEVELOPER_UI` 仅在 debug 构建打开「开发者信息」卡片，显示版本/进程/宿主时间戳/设备原始快照并提供复制诊断；release 构建不渲染该面板。debug 版本名带 `-dev`，显示名带 `Dev`。
- release 构建仍不自动申请 root 或绕过运行时权限；开发者可在 debug 构建使用 `adb shell pm grant` 预授权。

## [2.0.1] - 2026-12-29

### 修复

- 修复 Broker 读取触发系统事实刷新、重复未连接事实又无条件发布快照所造成的 `读取 → 刷新 → 发布 → 通知 → 读取` 自激环路；只读 Provider RPC 不再有副作用，系统事实只由启动、显式刷新和蓝牙/音频回调驱动。
- `DeviceRuntime` 对重复未连接事实保持幂等，不再每次增加 epoch/revision 或发送快照；真实连接、断开与身份变化仍正常发布。
- 音频动作队列改用独立 `/audio-actions` 通知；修复 SystemUI 音频桥每次执行都新增一条兜底定时链的问题，任意时刻至多一个待执行 drain。
- `BrokerClient` 合并通知拉取，修复事件游标恒被截断的问题，并在 Provider 日志出现 gap 时回到新 head；连接失败改为最长 30 秒的指数退避重试。
- 宿主客户端每 30 秒做一次只读存活探测，Broker 进程重建时发送一次启动唤醒，使模块被回收或重建后宿主无需用户操作即可重新同步快照。
- 支持通过文件管理器/系统安装器直接安装：模块启动时向宿主包授予 `BrokerProvider` 的只读 URI 权限，满足 Android 自动包可见性，不再需要 `adb install --force-queryable` 或 `-g`。
- 设置页支持首次授权（申请「附近设备」权限、清除 stopped 状态后显式刷新设备列表）；使用 `MAIN/INFO` 与 `de.robv.android.xposed.category.MODULE_SETTINGS` 入口，不注册桌面 `LAUNCHER`，可从 LSPosed 模块页打开，不再显示独立桌面图标。移除未使用的 `BLUETOOTH_SCAN` 权限申请。
- 原生连接弹窗在独立的隐藏任务中启动（`NEW_TASK | MULTIPLE_TASK | EXCLUDE_FROM_RECENTS`），任务随弹窗结束回收；既不留最近任务卡，也不会在弹窗收起后把后台详情页带回前台。
- 移除宿主侧在收到快照时主动 `finish()` 原生弹窗的逻辑，改由原生弹窗自行收起，避免其延迟 `dismiss()` 在 fragment 脱离管理器后触发致命异常。
- 更新安装/升级/故障排查文档与宿主失败提示，去掉 adb 强制参数指引。

### 撤回

- **2.0.0 因严重耗电、系统卡顿与 SystemUI 反复被杀问题从 GitHub 两个发布仓库撤回**，请勿安装；已安装用户请先卸载。

## [1.0.0] - 2026-10-31

首个正式版本，已在魅族 21 Pro（Flyme 12.6 / Android 16）+ OPPO Enco X2（固件 154.154.120）实机验证。

### 新增

- 原生连接弹窗：名称、配图、左右耳与充电盒电量。
- 设备列表与详情页：行内电量 / 降噪状态、电量卡片（含充电）、降噪三态与四档。
- 音频：AAC / LHDC / LDAC 三行、Hi-Res 开关、预设 EQ、10 段自定义 EQ。
- 设备双连、重命名、低延迟（游戏模式）、佩戴 / 在盒检测。
- 控制中心耳机卡片：图标、电量、降噪与连接状态。
- 添加设备：原生扫描页发现并连接第三方耳机。

### 变更

- 状态回传改为模拟魅族 SDK 回调链，页面不再被直接调用。
- 状态轮询间隔 30 s → 6 s；连接回调 10 s 节流，避免重复弹窗。
- 耳机配图切换为官方黑色 Enco X2 素材。
- 版本号 1.0.0 / versionCode 10000；release 构建沿用 debug 签名，支持覆盖安装。

### 修复

- 设备中心卡片首次打开时补齐电量、音量与连接状态。
- 充电标志在 RFCOMM 断开（进盒、合盖、插电）后不再闪断。
- 降噪命令 400 ms 去重；回读确认前保持选中态，避免选择回跳。
- 听力补偿先读取耳机滤波系数（`0x0116`），再按原样回放（`0x0415`）。
- 用户主动断开时停止私有链路并断开 A2DP，避免看门狗重连。

[1.0.0]: https://github.com/cnnceart/FlymeEars/releases/tag/v1.0.0
