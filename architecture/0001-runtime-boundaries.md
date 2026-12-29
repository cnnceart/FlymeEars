# ADR 0001：以每设备 Broker 和宿主适配层取代全局单实例

- 状态：已采纳并完成实施（默认构建即新架构，旧实现已删除）
- 日期：2026-12-28（2026-12-29 更新真机验收）

## 背景

项目唯一目标是让第三方蓝牙耳机获得魅族原生耳机体验。旧实现把单台 Enco X2 的会话、HF 控制状态和宿主字段写入进程级静态变量，宿主 `com.meizu.earphone` 的 Hook 直接依赖 OPPO 协议常量，且扫描页和命令成功状态存在模拟与乐观写入。这无法支持多品牌、多设备和宿主升级。

## 决策

1. 不修改 Bluetooth/Audio 栈；系统 A2DP/LE 连接仍是连接事实。
2. `:core` 保存与 Android、LSPosed、品牌和宿主无关的规范模型：设备身份、能力等级、带来源/会话代号的观察值、强类型命令与纯归并器。
3. 厂商协议放在独立适配器（当前 `:protocol-oppo`），只通过 ByteTransport 和 SessionListener 与运行时交互。
4. `:runtime` 的 Broker 是唯一会话所有者：按 MAC 独立线程/连接代号/socket，命令同 key 合并、ACK 不等于确认、只有匹配回读才成功，超时恢复最后确认状态。
5. 宿主层只做「规范能力 ∩ 宿主可表达能力」的版本化投影；页面 Hook 仅限宿主数据层无法提供的最小展示扩展。
6. 跨进程总线必须做调用方 UID 白名单和类型化命令；禁止无权限导出广播承载控制。

## 当前落地

- `:core`：模型、能力、观察值、状态归并器、命令协调器、适配器 SPI、`EqCurveMapper`（10 段 ↔ 6 段，整数 dB）。
- `:protocol-oppo`：OPPO 协议与 `OppoEncoAdapter` / `OppoEncoSession`；无可靠回读的 Hi-Res、查找耳机、自定义 EQ、低延迟标为 EXPERIMENTAL。
- `:runtime`：每设备 `DeviceRuntime` 与 `Broker`、命令回读确认、按 MAC 的 SQLite 设置存储（本地别名 + 实验授权）、Android RFCOMM 传输、系统音频事实源（过滤车载/音箱）、`GenericAudioAdapter`。
- `:ipc`：导出 `BrokerProvider`（authority `${applicationId}.broker`）+ Parcelable 快照/命令/结果 + `ContentObserver` 拉取；调用方 UID 白名单仅允许本进程、`com.android.systemui`、`com.meizu.earphone`、`com.meizu.connectivitysettings`。模块启动时向这些宿主包授予根 URI、`/events`、`/audio-actions` 的只读 URI 权限，使宿主获得 Provider 可见性，普通安装无需 `force-queryable`。
- `:host-meizu`：版本化符号表（仅精确支持 `100.12.23`，未知版本空配置并失败放行）、宿主会话/缓存桥、命令映射、`EqCurveProjection`、`CardNameRewriter`，以及 `host/hooks` 下的 SDK / 页面 / 设备中心 / 视觉 / EQ 五组 Hook。
- `:app`：纯 v2 单路径 `XposedInit`（SystemUI 主进程启动 `BrokerSystemUiSession` + `SystemUiCardHooks`；耳机 App 启动 `MeizuHostEntry`）、`SetupActivity`（权限 + 设备列表 + 实验能力授权）、`ArtProvider`。
- 旧实现（`EncoIntents` / `EncoLink` / `EncoSnapshot` / `EncoSession` / 旧 `hook/*` 12 个类与 2 个旧测试）已删除，仓库内无引用；`hostV2` 开关与 `HOST_V2_ENABLED` 已移除。

## 真机验证记录（2026-12-28 ~ 29，MEIZU 21 Pro / Flyme 12.6.0.0A / Android 16 / 魅族耳机 100.12.23 / OPPO Enco X2）

### 通过

- 冷启动：`FlymeEars 模块已加载` → `install step ok: meizu-host-entry` → host / page / device center / visual / eq 五组 Hook 全部 `安装完成`，宿主会话绑定 `com.meizu.earphone@100.12.23`。
- 设备列表：仅显示 `OPPO Enco X2 / 已连接`，车载蓝牙被 `AndroidFactSource.isHeadphoneLike` 过滤。
- 详情页：电量（盒 / 左 / 右）、重命名、噪声控制三态、降噪方式、顶部产品图按适配器替换（日志 `visual: 详情页产品图已按 oppo-enco 替换`，注入 ImageView 覆盖 hero 区域）。
- 原生弹窗：`popup: 已唤起原生弹窗 2C:4D:79:66:AE:74 / OPPO Enco X2`，界面显示名称与三段电量。
- 预设 EQ：对话框四项（默认 / 高音增强 / 均衡调音 / 自定义）勾选态与投影一致；选择后行文案回填，协议层 `handleEqValue` 仅在回读匹配时以 `Source.CONFIRMED` 发布。
- 自定义 EQ 门禁：未授权点「自定义」→ `eq: 自定义项未授权，已拦截`，不下发预设 3、不进页面；授权后 → `eq: 已打开自定义 EQ 页面`，原生 10 段滑杆页打开。
- 自定义 EQ 下发与诚实失败：拖动滑杆 / 恢复默认 → `eq: 提交自定义曲线 delivered=true curve=[…]`；原生「EQ重置成功」提示被抑制（`eq: 暂缓原生重置提示，等待耳机回读确认`）；耳机未回读 → `SET_CUSTOM_EQ -> TIMEOUT no confirmed readback`，滑杆恢复为回读值。
- 实验授权：设置页勾选 CUSTOM_EQ 生效且在模块进程 force-stop 后仍保持；取消勾选恢复默认。
- 设备中心推送：`device center: 已捕获 RemotePrefServiceImpl`、`device center: 推送 2C:4D:79:66:AE:74 已连接`。
- 设备双连页：开关「开启」，从 `0x0112` 回读列出 MEIZU 21 Pro 与 Mi 10 Pro。
- 权限拒绝：撤销 `BLUETOOTH_CONNECT` 后模块进程不崩溃循环；恢复授权后列表回到「已连接」。
- 构建：`assembleDebug`（默认，无 `-PhostV2`）通过；全量单测 74 项 0 失败。

### 本轮修复（真机暴露）

1. **符号表使用 jadx 重命名后的字段名**：`f7813a` / `f7814b` / `f4560b` / `f8095b` 在运行时分别对应 `a` / `b` / `b` / `b`，`HostReflect.readOptional` 取不到值会静默放行，导致 EQ 页回填与对话框门禁失效。已按反编译 `renamed from:` 注释修正为真实字段名。
2. **EQ 模式对话框的「自定义」项不经过 `handleCustomEQBtnClick`**：宿主用 `SOUND_EFFECT_EQ_MODE` 特性构造该行，点击「自定义」只是 `setEQMode(3)`。已新增对 `o5.c.onClick`（case=1、which=3）的拦截，统一走 opt-in 门禁。
3. **宿主侧 opt-in 缓存不刷新**：`MeizuBrokerBridge.optIn` 命中缓存即返回，模块设置页的改动要重启宿主才生效。已加 1.5 秒再验证窗口。
4. **模块 App 处于 stopped 状态时 Provider 未发布**：重装或 force-stop 后宿主报 `Unknown authority …broker`，需先手动启动一次模块 App。

### 未覆盖 / 限制

- 设备中心卡片视觉（大图 / 电量文字 / 全名）：面板未能在真机打开目视确认，仅推送链路与代码路径验证。
- 设备双连开关切换（会重启耳机）：未实机切换。
- 实验能力 LOW_LATENCY / HIGH_RESOLUTION / FIND_EARPHONE：未在真机下发验证；代码层不伪造确认（无回读即 TIMEOUT）。
- 通用适配器与多设备：仅单测，无第二台第三方耳机实机。
- 未知宿主版本：仅 `MeizuHostProfileTest` + `MeizuHostEntry` 失败放行代码路径验证，未篡改系统宿主 APK。

## 约束与验收

- 禁止同时运行旧 `EncoLink` 和新 Broker 两条私有链路（现已删除旧链路）。
- 没有可靠回读证据的控制能力必须标为 EXPERIMENTAL 或 UNKNOWN；在盒不等于充电。
- 未知宿主版本失败放行，不把反射异常抛进宿主主线程。
- 任何 UI 显示值必须来自当前会话代号的观察值，按钮不自行承诺成功。

## 本轮修复（2026-12-29，断开 / 连接 / 包可见性）

- **真实断开**：`DeviceRuntime` 不再在收到 `Command.Disconnect` 时提前翻转连接态或关闭私有链路；只有 `AndroidFactSource` 报告音频真正断开后才确认、才推送断开。真机验证：详情页断开后蓝牙 `NotConnected`、音频回到扬声器，连接态在事实变化后才推送。
- **系统进程执行 profile 操作**：模块进程不再调用 profile proxy（隐藏 API 在普通应用进程被拒，异常还会被吞掉）。新增 `AudioActionQueue` + `QueuedAudioController`，由 SystemUI 侧 `SystemUiAudioBridge` 执行 A2DP/HEADSET/LE_AUDIO 的 connect/disconnect 并回报结果；Broker 通过 `pollAudioActions` / `reportAudioAction` 下发与回读。
- **补上 `connectToDevice` 钩子**：此前符号表有 `connectToDevice` 但没有安装钩子，宿主「重新连接」直接走魅族 SDK 而失败。
- **失败如实提示**：`DISCONNECT` / `CONNECT` 终态非 CONFIRMED 时宿主弹出「未生效，请在系统蓝牙设置中…」提示。
- **包可见性**：`android:forceQueryable` 对用户应用不生效；必须用 `adb install -r -g --force-queryable` 安装，否则宿主解析不到 `BrokerProvider`（`Failed to find provider info`）。另加了开机自启 `BootReceiver` 与宿主唤醒广播作为兜底。
- **未完成**：真机上宿主「重新连接」按钮点击后无任何日志（疑似 `DeviceListActivity.f4666j` ActionMode 守卫或 ViewHolder 状态），待定位；编码能力诚实化与设备中心卡片图标仍未实现。
- **列表「重新连接」可用化**：宿主只在扫描发现过的行上启用该按钮（`DeviceListActivity.onDeviceDiscovered` 置位行标记，点击处理首句即判断该标记）。第三方设备是注入行、永远没有发现事件，因此在列表适配器 `onBindViewHolder` 时对受管行直接置位——这是宿主 UI 补丁，属于「最小展示扩展」的例外，已在此登记。
- **连接不再误报失败**：连接在途时，忽略仍报告「未连接」的中间事实刷新（否则会把待确认命令取消/判失败并弹出错误提示）；只有命令超时、显式被拒或音频真正连上才决定结果。
- **清理**：删除验证无效的握手广播与宿主唤醒接收器（`BrokerClient` 本来就周期重试）；清单 `android:forceQueryable` 对用户应用无效，改为注释说明安装参数。
- **可见性自检**：宿主 8 秒内连不上 Broker 时打印明确日志并在耳机 App 弹提示（引导用 `--force-queryable` 重装），不再静默失败。
- **编码能力诚实化**：`PlatformCodecs` 探测本机是否存在 LDAC 编码库；缺失时不再注入 LDAC 行，`setHighQualityMode` 也拒绝下发 LDAC（本机实测无 `libldac*.so`，此前注入的 LDAC 行属伪造能力）。
- **Hi-Res 门禁与语义**：`setLhdcEnable` / `setLhdcAudioMode(17|18)` 在未授权 HIGH_RESOLUTION 时不下发、不重连、返回失败；真机确认开启 Hi-Res 会触发一次 A2DP 重连（编码重协商），不是重启耳机。
- **设备中心控件卡片**：保持宿主原生外观（用户要求保留原小耳机图标），模块不替换图标与标题；卡片上的断开/连接仍走统一的真实 profile 通道。

## 本轮修复（2026-12-29，2.0.1）

- **撤回 2.0.0**：其 Provider 每次读取都会强制刷新系统事实，而重复的未连接事实又会无条件开启新 epoch 并发布快照，形成 `读取 → 刷新 → 发布 → 通知 → 读取` 的自激环路；SystemUI 音频桥还因 `removeCallbacks(this::drain)` 每次生成新对象而累积定时链。2.0.0 已从两个发布仓库撤回。
- **读取无副作用**：Provider 的 `poll`、`listSnapshots`、`getSnapshot`、`getOptIn`、`pollAudioActions` 全部纯读取；只有新增的显式 `refresh` RPC、蓝牙/音频系统回调与启动时刷新事实。
- **发布幂等**：`DeviceRuntime.updateSystemFacts` 对已经断开且无活动会话/重连/待处理断开命令的重复事实不开启新 epoch、不增加 revision、不发布快照；身份变化仍只发布一次。
- **有界通知**：音频动作队列使用独立 `/audio-actions` 通知；`SystemUiAudioBridge` 使用单个 Handler 消息保证至多一个待执行 drain 和一个 5 秒兜底任务；`BrokerClient` 用 `CoalescingDrain` 合并通知，并用 `BrokerEventCursor` 正确跨批推进、在日志 gap 时回到新 head。连接失败采用最长 30 秒的指数退避，宿主客户端每 30 秒做一次只读存活探测；Broker 进程重建时发送一次启动唤醒，让仍存活的宿主观察者重新同步。
- **普通安装**：`BrokerProvider` 启用 `grantUriPermissions`，模块启动时为三个宿主包授予根 URI、`/events`、`/audio-actions` 的只读 URI 权限；Android 自动可见性规则允许宿主直接调用，无需 `--force-queryable`。`SetupActivity` 使用 `MAIN/INFO` 与 `de.robv.android.xposed.category.MODULE_SETTINGS` 入口，不注册桌面 `LAUNCHER`；只申请 `BLUETOOTH_CONNECT`，授权后显式刷新事实；安装/更新后从 LSPosed 模块页打开设置再启用并重启。`SetupActivity` 保留清单 `excludeFromRecents` 声明，但 Flyme 实测不会据此隐藏设置页任务；它是用户主动打开的前台页面，完成后即移除。原生弹窗 Intent 使用 `NEW_TASK | MULTIPLE_TASK | EXCLUDE_FROM_RECENTS`：已实测弹窗不会把临时任务计入最近任务，任务在原生弹窗 30 秒自动收起后由系统移除，且不会带出后台详情页。宿主侧不再在快照回调里调用 `activity.finish()` 强关原生弹窗——实测提前结束 Activity 会让原生延迟的 Fragment `dismiss()` 崩溃。
- **2.0.1 验收**：单测与 MEIZU 21 Pro 真机普通安装、重启、已配对未连接空闲、连接/断开回归（详见发布说明）。

## 设置页与权限流程（2026-12-29，2.1.0）

- **普通用户界面**：设置页使用 Android 平台控件 + XML drawable + 平台 DayNight 主题，不引入 AppCompat/Material/AndroidX UI 依赖；包含权限状态、LSPosed 宿主接入状态、已识别耳机和按设备实验功能。普通用户只看到中文名称与行为说明，不显示 `adapterId`、`READY` 或原始能力枚举。
- **权限**：仍只申请 `BLUETOOTH_CONNECT`。首次进入不立即弹系统框，先说明用途，用户点击按钮后通过平台 `requestPermissions/onRequestPermissionsResult` 请求；拒绝后可重试，永久拒绝后打开系统应用详情页。应用不请求 root 权限，也不 Hook 系统权限检查。
- **宿主接入状态**：`BrokerProvider` 记录白名单宿主包最近调用时间，通过只读 `getHostStatus` RPC 提供给设置页；90 秒内视为已接入，用于提示用户检查 LSPosed 作用域和重启状态。不记录或暴露用户隐私数据。
- **开发者模式**：由构建类型注入 `BuildConfig.DEVELOPER_UI`；debug 为 true，显示原始设备快照、宿主时间戳与复制诊断功能，版本名带 `-dev`；release 为 false，不渲染开发者卡片。
