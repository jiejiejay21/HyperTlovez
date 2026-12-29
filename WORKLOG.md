# HyperTlovez 构建工作日志

## 1.0.0（2026-12-15 凌晨）

任务：从零创建 LSPosed 模块 HyperTlovez，实现第一个功能「状态栏返回」，按设计文档
`~/workspace/your_files/hypertlovez/HyperTlovez-状态栏返回-分析与设计.md` 执行。
全部代码自己写，未复制 HarmonyBar / HyperTweak 代码（仅借鉴机制与已验证套路）。

### 工程
- 目录 `~/workspace/hypertlovez-build/`：Gradle 工程（settings/build/gradle.properties）、
  `app/` 源码、构建日志、自建 keystore。
- 包名 `com.jiejie.hypertlovez`，versionName 1.0.0 / versionCode 1，
  compileSdk/targetSdk 37、minSdk 34，libxposed API 102（api compileOnly + service implementation）。
- 声明三件套在 `app/src/main/resources/META-INF/xposed/`：module.prop
  （minApi 101 / target 102 / staticScope=true / exceptionMode=protective）、
  java_init.list（HookEntry）、scope.list（仅 com.android.systemui）。
- 签名：自建 `hypertlovez.keystore`（RSA 2048，有效期 10000 天，alias hypertlovez），
  密码在 `keystore.properties`，两者均 chmod 600；release/debug 都用这把钥匙，
  后续覆盖安装靠它，勿删勿换。
- release 不混淆（isMinifyEnabled=false）：入口类名须与 java_init.list 精确一致，
  且便于看 LSPosed 日志定位；包小（2.4MB，主要是 Kotlin stdlib + libxposed service）。

### 构建环境（复用 HyperTweak 第 6 节）
- Maven 代理已挂，重启 `~/workspace/hypertweak-build/maven-proxy.py`
  （UPSTREAM_PROXY_HOST=hatch-egress-proxy / PORT=3128），探活 200。
- JAVA_HOME=jdk17-ipv4（daemon），GRADLE_USER_HOME=hypertweak-build/gradle-home
  （init.d 含代理重定向 + JDK25 toolchain），ANDROID_HOME 与 ANDROID_SDK_ROOT 都设
  hghub-build/tools/android-sdk，Gradle 9.8.1 二进制直跑，--no-configuration-cache。
- 踩坑记录：
  1. Kotlin daemon RMI 回调失败（non-JRMP server）且未自动 fallback →
     gradle.properties 加 `kotlin.compiler.execution.strategy=in-process`。
  2. Compose 编译器插件（借它拿 Kotlin 2.4.10 工具链，与 HyperTweak 已验证组合一致）
     要求 Compose Runtime 在编译 classpath → 加
     `compileOnly("androidx.compose.runtime:runtime:1.12.1")`，不打包、无 Compose 代码。
  3. 去掉 Compose 插件则 AGP 拉 kotlin-gradle-plugin 2.2.10，代理缓存里其
     POM/module 元数据截断损坏，解析失败；故保留 Compose 插件路线。
- 构建：`:app:assembleRelease` 成功（2m26s，含 lintVital）。无单元测试（一期）。

### 实现要点
- 入口 HookEntry：认进程，仅 com.android.systemui 主进程分发；远程偏好
  `hypertlovez_settings` 在 onModuleLoaded 挂载、onPackageReady 重试，变更监听实时生效。
- 检测（StatusBarReturn 状态机，全在 SystemUI 进程）：
  - 通用路 hook `MiuiTopActivityObserver.updateTopActivity`（after 只读），
    前台任务经 `ActivityManagerWrapper.getRunningTasks` 反射查询
    （isFocused 优先、activityType==1 过滤桌面/最近任务，查不到回退 hook 参数与
    公开 ActivityManager 查询）；包名变化 A→B 显示入口，回桌面（null）清入口且不作来源。
  - 通知路 hook `NotificationEntryAdapter.onEntryClicked`（before 只记录：
    来源=当前前台、目标包=PendingIntent creatorPackage + 通知包名、3 秒时间戳过期）
    + `PendingIntent.sendAndReturnResult` 全重载观察（同一 PendingIntent 且结果码 ≥0
    才算发出），目标应用到前台后显示。
  - 点击返回：hide + `ActivityManager.moveTaskToFront(sourceTaskId, 0)` +
    5 秒抑制期（时间戳比对，无定时器/轮询）；锁屏不执行。
  - 所有路径查开关；异常 fail-open：隐藏入口 + 停用功能（开关重开复位），只记日志。
- 渲染（ReturnSlotView/ReturnButton/ReturnSlotController）：
  - 槽插在时钟左侧（时钟父容器须为水平 LinearLayout，否则放弃挂载记日志），
    多状态栏实例各一份（WeakHashMap 管理，detach 自动还原时钟并注销）。
  - 尺寸复刻参考图：入口字号=时钟×0.8、字重 600、箭头 bounds=入口字号×0.68
    （自绘圆角三角）、箭头-文字间距 4dp、maxWidth 86dp 尾省略、颜色跟随钟。
  - 几何：时钟 translationY 在外部基准上叠加 -7dp×progress（只叠加/还原自己那份，
    PreDraw 每帧检测外部重写并以新基准纠正，防 HarmonyBar styleClock 重刷）；
    入口墨迹中心 = 原时钟墨迹中心 + (13+位移滑杆)dp×progress。
  - 动画：单一 progress 驱动槽宽（把钟右推）、时钟上移、入口 alpha 与 4dp 滑入；
    进入 240ms / 退出 190ms，PathInterpolator(0.2,0,0,1)；系统动画关时直接终态；
    中途反向从当前 progress 续跑。
  - 触摸：事件转发给状态栏（坐标换算），下拉手势不被吞；干净点按才 performClick，
    点击前给状态栏发 ACTION_CANCEL。
- Hook 优先级 10000 + ExceptionMode.PROTECTIVE；不碰 system_server、
  不碰 HyperTweak 的控制中心运营商行/信号区、不短路他人方法。
- 设置页（原生 View）：状态行（服务绑定/作用域检查）、状态栏返回开关（默认开）、
  返回入口上下位移滑杆（±6dp，默认 0）、HarmonyBar 双入口提示；
  服务未绑定时修改暂存本地、绑定后推送远程偏好。

### 验证（已做）
- assembleRelease 成功；aapt2 badging：包名 com.jiejie.hypertlovez、1.0.0/1、
  minSdk 34、targetSdk 37、label HyperTlovez、MainActivity 可启动。
- apksigner verify 通过（v2 方案，自建 keystore）；zipalign -c 4 通过。
- APK 内含 META-INF/xposed 三件套且内容正确；Manifest 含 MODULE_SETTINGS 入口与
  libxposed XposedProvider（authority com.jiejie.hypertlovez.XposedService）。
- dex 含入口类、偏好键、HOOK_OK 日志串、MiuiTopActivityObserver、moveTaskToFront。
- 成品 `~/workspace/your_files/hypertlovez/HyperTlovez-1.0.0.apk`（2,380,405 字节，
  SHA256 86b7bb14b4d2110065864928769c92643bf818a3e0edaf3dd82709614e433d27），
  同目录 README.md（安装/启用/关 HarmonyBar 同名功能/测试/恢复）。

### 待真机确认（未验证）
- LSPosed 识别与启用、重启 SystemUI 后日志 HOOK_OK 四条是否齐全。
- A→B 跳转入口出现、尺寸与参考图对比（字号比/箭头/时钟上移/入口位置）、
  点击真实返回、返回抑制期、回桌面清除、通知跳转精确路。
- 动画流畅度、时钟恢复无残留位移、下拉手势不被入口吞。
- 与 HarmonyBar（关其状态栏返回后）/ HyperTweak 共存无双入口、无布局打架。
- 设置页开关/滑杆即时生效；NotificationEntryAdapter 类名在 HyperOS 4.0.7.0
  上的实际命中情况（两个候选类名都试，日志 HOOK_SKIPPED 会写明）。

## 2026-12-15 1.0.0 真机故障定论与 1.0.1 修复

### 日志定论（推翻报告首选 H1）
- 用户 LSPosed 日志包 `LSPosed_20261215_021652_12_okj8.zip`：3 次 SystemUI ANR
  （02:02:47 pid 22950、02:03:48 pid 29854、02:05:13 pid 2157），均为
  "Input dispatching timed out (StatusBar is not responding. Waited 5000ms
  for MotionEvent(action=DOWN))"；SystemUI 死亡/重启链 02:02:06→02:05:20 共 5 轮。
- ANR traces 主线程栈：`ReturnButton.forward(ReturnSlotView.kt:225)` →
  `PhoneStatusBarView.dispatchTouchEvent` → `ReturnButton.onTouchEvent(:181)`
  → forward 循环嵌套，02:02 trace 467 层、02:05 trace 938 层。
  **根因 = 报告 H5 触摸转发无限递归**：DOWN 转发给状态栏、状态栏分发回入口、
  入口再转发，主线程卡死 → 输入超时 ANR → SystemUI 被杀重启 → 入口再现 → 再点再卡。
  点击从未生效因为 DOWN 本身就递归了。H1（PreDraw 打满）/H2（每帧抛异常）非主因，
  但相关防御缺陷属实，一并修。HarmonyBar 当时未启用，与故障无关。
- 触发路径（用户确认）：通知弹窗跳转 → 入口出现 → 点入口 → 卡死无限重启。
- ANR 栈另有混淆帧拦截 dispatchTouchEvent（h83.c/d83.intercept/l2.intercept/
  s0.callback）与怪类名 android.os.HaerseantPlaestndFlolor；米客/HyperHelper
  排查确认非此二者，疑其他已启用模块；即使无它，我们的转发设计本身必然递归。

### 真机 MiuiSystemUI 17.03.260226.r 核对（用户提供 APK 为准）
- MiuiTopActivityObserver.updateTopActivity 有两个重载 (Z) 与
  (Z, RunningTaskInfo)；1.0.0 只 hook 反射返回的第一个，args[1] hint 靠运气。
  1.0.1 两个都 hook，40ms 节流吸收双调。
- ActivityManagerWrapper.sInstance 存在；getRunningTasks(int) 返回
  RunningTaskInfo[] 数组，1.0.0 强转 List 永远失败静默回退。1.0.1 兼容数组/列表。
- NotificationEntryAdapter 实际在 ...notification.collection 包，
  onEntryClicked(ExpandableNotificationRow)；1.0.0 两个候选类名都错，
  通知路从未装上，通知跳转场景入口其实来自通用路。1.0.1 候选表已修正。
  row.getEntry() → NotificationEntry.mSbn（ExpandedNotification extends
  StatusBarNotification，getPackageName/getNotification 可用），原反射链可用。
- PendingIntent.sendAndReturnResult 在 SystemUI dex 有引用，框架方法存在；
  全部重载 hook，HOOK_OK 日志真机确认。
- MiuiPhoneStatusBarView extends PhoneStatusBarView，onFinishInflate() 存在。
- 布局 status_bar.xml：时钟 = MiuiClock（id/clock，wrap×match，gravity
  start|center_vertical，marginStart/End 3dp，布局无 padding，字号约
  13.45–14dp），父容器 phone_status_bar_left_container（水平 LinearLayout，
  clipChildren=false）；status_bar_contents paddingStart 4px、上下 0；
  根 MiuiPhoneStatusBarView clipChildren/clipToPadding 均 false，覆盖溢出可画。

### 五个已启用 SystemUI 模块冲突排查（全开计算）
- HyperIsland 3.3.9（io.github.hyperisland）：只魔改原生超级岛（几何/颜色/
  动画），不往状态栏 addView、不写时钟位置/translation/padding（只读时钟颜色）、
  dispatchTouchEvent 只 hook 岛窗口、不 hook PhoneStatusBarView 触摸、不用
  MiuiTopActivityObserver、不记录通知点击。重叠仅区域竞争：入口右缘不得进
  pill 触摸区（我们左缘 3% + 宽 ≤56dp，天然满足）；pref_hide_status_bar
  若开会隐藏入口（默认关，阶梯验证确认）；展开大岛盖住入口属窗口层级，接受。
- Hyper Helper 26.05（dev.lackluster.mihelper）+ 用户配置：时钟左内边距
  +10dp（statusbar_clock_padding_horizon/start_val=10.0）实际由
  MiuiClockFontWeight.updateClockMargin 给时钟 TextView 设 marginStart
  （构造器/时钟控制器事件时静态应用，不每帧重刷）；时钟字号/字重定制关
  （系统默认）。左容器图标（闹钟/定位/音量/勿扰/复合）开、left_container=2、
  自定义制式文字开。与我们：不写 translationY、不持续重刷，时钟上挤不打架；
  入口左缘固定 3% 不依赖该 margin；左图标可能与入口同区，阶梯验证看。
- 米客 Pengeek 26.11.18-test（name.monwf.customiuizer）+ 用户配置键
  （strings 只读，未反序列化）：双卡双行制式边距/样式、单制式字号/边距、
  状态栏图标热点/隐私/原厂图标、双行状态栏、网络指示。无时钟 padding 键。
- HyperChanger 1.2.3（btm.m.os4.systemuihook）/ HyperLight 1.2.5
  （com.kiminonawa.HyperLight）：详见冲突矩阵（汇报）。ANR 混淆触摸拦截帧
  归属未完全定论，阶梯验证逐个开回时观察。

### 1.0.1 修复清单
- 触摸：重入防护（forwarding 标志吞重入事件）；DOWN 不转发，拖动超 touchSlop
  才合成 DOWN + 转发把手势交状态栏；干净点按 performClick；触摸区 minHeight
  40dp；点击全链路日志（disabled/no target/no context/keyguard/
  moveTaskToFront 参数与完成），无静默返回。
- 几何（仿 iOS，保留时钟上挤）：槽恒测宽 0 覆盖定位，时钟水平不动；
  translationY 基准捕获一次、只叠加自己 -7dp×progress，恢复只动自己写过的值；
  入口墨中心 = 原时钟墨中心 +13dp×progress（中心距 20dp）+ 位移滑杆；
  左缘 3% 屏宽（RTL 镜像）；maxWidth 86→56dp。
- 保命：动画帧回调 runCatching→fail；取消 PreDraw 每帧同步；show/hide
  >24 次/2s 与 sync >600 次/1s 熔断停用；ArrowDrawable setAlpha/
  setColorFilter 变化判断；检测 40ms 节流合并；反射句柄缓存。
- 优先级 10000→50，保留 PROTECTIVE；插槽前检测 foreign return slot，
  其可见时避让不显示（防双入口）。
- 新功能：入口大小滑杆（相对时钟 55–100%，默认 80%，远程偏好实时生效）；
  长应用名省略（≤3 字符完整，>3 显示前 3 字符+…，按 code point 截断；
  「3 字符+…」解释待用户确认）。
- 版本 1.0.1 / versionCode 2，同 keystore。

### 构建与验证（已做）
- assembleRelease 成功（1m42s，含 lintVital；构建环境同 WORKLOG 前文，
  注意 /tmp 曾被反编译产物占满，scratch 移 workspace .check/）。
- aapt2：com.jiejie.hypertlovez、1.0.1/2、minSdk 34、targetSdk 37。
- apksigner verify 通过，证书与 1.0.0 相同（SHA-256
  298487d9907d15d5e978f3f7ed67bd782fe7dd881cf631589774e193fd0e4cbb），
  可覆盖安装；zipalign -c 4 通过。
- dex 含修正后 NotificationEntryAdapter 全名、大小偏好键、circuit breaker、
  点击链路日志串；META-INF/xposed 三件套在包内。
- 成品 `~/workspace/your_files/hypertlovez/HyperTlovez-1.0.1.apk`
  （2,389,641 字节，SHA256
  bee0b5563749f774e109eed424b52009dc969596b06f62b83082d6065172c13a）。

### 待真机确认（阶梯验证，见 README）
- 只开 HyperTlovez：通知跳转入口出现/几何对参考图/点返回真实切回/回桌面
  清除/入口处下拉通知栏/大小与位移滑杆即时生效/长名省略显示。
- HOOK_OK 四条齐全（含 notification click 本次应装上）、updateTopActivity
  overloads hooked: 2、attach 日志 clockMarginL 实际值。
- 逐个开回 Hyper Helper→米客→HyperIsland→HyperChanger→HyperLight，
  每步重复通知跳转+点返回+下拉；全开再测链接跳转/切第三应用。

### 冲突排查细化（子分析全量结论，修正上文简版）
- HyperHelper 时钟 margin 精确值：marginStart = dimen(status_bar_clock_
  margin_new=3dp) + dp(start_val=10) = 13dp，MiuiClock 构造后一次性写入，
  LayoutParams 为 null 时 post 重试一次；不持续重刷。LeftContainer 开时
  在时钟左侧自建图标容器（用户 left_container=2、左图标多项开），与入口
  同区；StatusBarClickTool 单/双击动作可能吞状态栏点击——入口自消费点击
  已避开。getClockWidth 岛占位修正可能把入口宽度算进岛占位，观察。
- 米客全方位但开关门控：PhoneStatusBarView onIntercept+onTouch 双 hook
  （statusbarcontrols 横滑亮度/音量）+ 长按手势三回调；时钟搬移
  （clock_position>1 时 removeView 重排+套容器）、clock_verticaloffset
  直接 setTranslationY、horizmargin/height 资源替换、dualrows/图标槽
  重排；updateTopActivity 仅 showcallui 开时只读；通知小窗 hook
  startNotificationIntentPublic/sendAndReturnResult。用户备份键只有
  dualsim 双行边距/样式、mobiletype_single 字号/边距、stock_icons、
  hotspot、privacy_prompt、dualrows、networkindicator——无 clocktweak/
  clock_position/statusbarcontrols 键，实际冲突面以双行/制式区为主。
  存在 MAX_VALUE 优先级回调。
- HyperChanger：左图标移位重度改写时钟左侧（搬图标、插 holder、bind
  排序、attach 重建），插槽面高重叠；全局 dimen 缩放（status_bar_height/
  padding/clock_size_new）；秒显/隐藏时钟文本改时钟宽度；不 hook 状态栏
  dispatchTouchEvent（6 个引用点全在副屏/通知栏/锁屏）；不碰
  MiuiTopActivityObserver/通知点击。
- HyperLight：液态玻璃开启且 Window 输入 hook 失败时回退 hook 全局
  View.dispatchTouchEvent（before 观察做光晕、proceed 不消费），ANR
  h83/d83 帧即其包装层；另 hook MiuiStatusBarTouchHandler.onTouchEvent；
  updateTopActivity after-hook 仅 auto_hide_navigation_bar 开时、只读；
  时钟只动通知中心大时钟。真机看 [LiquidGlassTouchGlow] 日志确认路径。
- l2.intercept/s0.callback/n.proceed/k2.proceed 与怪类名
  HaerseantPlaestndFlolor 在五模块中均未找到，疑其他已启用模块或运行时
  生成类；递归根除后不再相关。
- 据此追加硬化：show 时自检锚点（时钟被搬移/槽被摘除或换父容器时重新
  锚定到时钟左侧，仅 show 时做）；入口纵向定位改窗口坐标计算，不假设
  时钟与槽同父容器；入口尺寸/颜色每次 sync 现读时钟实测值；不重置时钟
  LayoutParams。
- 追加硬化后重构建：assembleRelease 成功，成品更新为 2,390,365 字节，
  SHA256 cf9543a3f1b7365b520cf56e88916a932affc1af5dedc809d3f0ca4be25a8e8b
  （取代上文 bee0b556…），证书不变，zipalign 通过。

## 1.0.2（2026-12-15 03:xx）

1.0.1 真机定论（录屏两段 + LSPosed 日志包 030352 + HarmonyBar 逐行对照）：
- 入口出现/时钟上挤/长名省略正常；点击无任何 tap/click 日志；回桌面入口
  不消失；入口黑字不跟随反色。关 HyperHelper/HyperChanger/米客仍复现，
  自身缺陷。日志保留段内只有一条 HyperTlovez 记录（03:03:41
  facebook.aura -> com.android.shell），HOOK_OK/attach/show 前段被日志
  缓冲冲掉；但该条本身实证清除失效：回桌面后 lastForeground 仍是 Muse。
- 根因一（点击）：槽测宽 0 覆盖定位，ViewGroup 触摸 hit-test 只认真实
  边界，溢出绘制接不到点按。HarmonyBar 槽是布局流内真实动画宽度。
  修：槽真实宽 56dp + marginEnd=-56dp 抵消布局，slot.translationX 定位
  （触摸区随视觉边界走）；拖动转发改 bar.onTouchEvent（HarmonyBar 原法，
  dexdump 实证），不用 dispatchTouchEvent。
- 根因二（清除）：queryRunningTasks 无聚焦时回退 firstParsed 标准任务，
  桌面上仍报最近应用。HarmonyBar 只取 isFocused 标准任务、否则 null。
  修：三态 ForegroundState（App/NonApp/Unknown）；hint 权威；顶任务为
  桌面/最近/SystemUI/shell 即 NonApp 立即清除；标准未聚焦为 Unknown
  保持状态（保 A->B->C）。shell 加入非应用名单。
- 根因三（时钟恢复）：restoreClock 只在当前值≈自己上次写入时还原，
  外部改写后拒绝；且基准可能捕获已位移值。修：hide 动画末帧
  （progress=0，同步熔断不吞）无条件强制复位基准；animator end 监听
  落精确终态；show 前发现残留位移先复位再捕获基准；hide 脱钩守卫。
  用户报时钟后来自己回来：靠后续事件（外观/重布局）重置 translationY，
  1.0.2 与入口消失动画耦合、不依赖后续事件。
- 颜色：hook TextView.setTextColor（身份匹配时钟）+ 前台切换现读 +
  PreDraw 同步（写全带变化守卫，HarmonyBar updateSlot 同理）。
- 动画：300/240ms，PathInterpolator(0.32,0.72,0,1)，滑入 6dp，
  时钟/入口/alpha 同一 progress。
- 版本 1.0.2 / versionCode 3，同 keystore（证书 SHA-256 与 1.0.0/1.0.1
  相同 298487d9…）。assembleRelease 成功（2m6s，含 lintVital），
  aapt2 1.0.2/3，zipalign 通过，dex 含 return entry clear/clock restore
  日志串，xposed 三件套在包内。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.2.apk
  （2,400,725 字节，SHA256
  a216ca30d943ba0ce68d2b5370ba26e8f10bab84efd253e87478ab456ae88cc6）。
- 待真机确认：点入口真实切回（最高优先级）、回桌面入口消失且时钟立刻
  复原、深浅背景入口与时钟同色、动画流畅度、HOOK_OK 五条。

## 1.0.3（2026-12-15 03:xx）入口过早消失修复

1.0.2 真机：不重启、能复位，但点消息弹窗进 B 后入口一出现就消失。
用户日志包 LSPosed_20261215_032215 中未保留 HyperTlovez 的 show/clear
记录（verbose/modules 均无该 TAG 行，HOOK_OK 无法从日志核对），定论靠
录屏时序 + 代码审查 + HarmonyBar 对照：
- 根因：1.0.2 前台判定把过渡态当离开。classifyTaskList 只要列表顶部是
  SystemUI/shell 就报 NonApp 立即清除（哪怕 B 是聚焦任务在列表深处）；
  观察者 hint 不要求 isFocused 就权威采信，未聚焦快照同样误清；停留
  判定按 taskId，B 内部换任务（聊天独立任务）误判离开。通知跳转的
  横幅收起/通知栏关闭必然产生这类快照，故入口到 B 即消失；清除后
  lastForeground 被置空，通用路也无法重建。
- HarmonyBar 对照：foregroundTask 只取 isFocused 标准任务、否则 null
  保持状态，从不以非聚焦快照清除。
- 修复状态机（用户逻辑）：入口 show 后保持；仅聚焦启动器（Home）或
  点击返回（及手动回源应用）清除+时钟复原；SystemUI/shell/最近/权限/
  无聚焦为 Transient 保持，一次 350ms 延迟 settle 复查确认落定（非
  轮询）；show 后 700ms 宽限忽略陈旧事件；停留按包名判定、dest
  taskId 随内部切换更新；A->B->C 更新为返回 B；通知路 PendingIntent
  已发出且聚焦到异于来源的任意应用即 show（不要求包名精确命中记录
  集合）；清除全记 reason 日志。
- 回归保护：回桌面清除+时钟末帧强制复原、点击真实返回、重入防护、
  熔断均保留。
- 版本 1.0.3 / versionCode 4，同 keystore（证书 SHA-256
  298487d9907d15d5e978f3f7ed67bd782fe7dd881cf631589774e193fd0e4cbb，
  与 1.0.2 一致）。assembleRelease 成功（2m7s，含 lintVital），
  aapt2 1.0.3/4，zipalign 通过，xposed 三件套在包内。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.3.apk
  （2,403,745 字节，SHA256
  1543d78e52b15ddca18eac01a4985f238e3fa19cb8717d790e0730c37b10f570）。
- 待真机确认：微信点 QQ 横幅进 QQ 入口持续显示、点入口回微信、
  再跳后回桌面入口消失时钟复原、日志 clear reason 与 show 记录。

## 1.0.4（2026-12-15 09:0x）设置界面美化（UI only）

1.0.3 真机确认完美、模块全开共存正常。用户要求美化界面。只改
`ui/MainActivity.kt` + 版本号（1.0.4 / versionCode 5）；hook/ 三文件、
偏好键、状态机、远程偏好写入路径一律未动（mtime 与 dex 字符串核对）。
- iOS 分组卡片：大标题、16dp 圆角卡、组内分隔线（左缩进 16dp）、
  iOS 系统色（浅 #F2F2F7/白卡，深 黑/#1C1C1E，accent #007AFF/#0A84FF，
  绿 #34C759/#30D158）；uiMode 在 configChanges 内，onConfigurationChanged
  重建布局换调色板并恢复当前值/状态/预览深浅；状态栏/导航栏颜色随主题。
- 实时预览卡（自绘 PreviewView，112dp）：渐变壁纸底、灵动岛、实时时钟
  （H:mm）、信号/5G/电量；几何与 hook 一致（时钟上挤 7dp、入口中心
  +13dp+位移、箭头 0.68 倍、间距 4dp、入口字号=时钟×大小%）；滑杆拖动
  实时重绘；开关切换 300/240ms PathInterpolator(0.32,0.72,0,1) 淡入淡出
  +时钟复原；点按预览切换深/浅底色（350ms 颜色插值）看反色。
- 自绘控件：IosSwitch 51×31 绿开关带滑动动画；IosSlider 蓝填充+白钮+
  默认值刻度+两端范围标签，右侧数值标签默认值标「· 默认」；每项标题+
  副标题；开关关时滑杆区 alpha 0.35 并禁用。
- 状态卡（圆点绿/黄/灰 + 原状态文案）、HarmonyBar 橙色提示卡、页脚
  即时生效说明 + 版本号 1.0.4。
- assembleRelease 成功（2m41s，含 lintVital），aapt2 1.0.4/5，
  apksigner 证书 SHA-256 298487d9… 与 1.0.3 逐字一致，zipalign 通过，
  dex 含原偏好键与 clear reason 日志串，xposed 三件套在包内。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.4.apk
  （2,423,709 字节，SHA256
  b6aab9a78b3e87b949b2cfefc2736ad4ec71701578ab11e8fe1c593bacff3eb9）。
- 待真机确认：深/浅模式观感与对比度、预览实时性（拖滑杆/拨开关/
  点预览换底色）、状态卡圆点颜色、覆盖安装后设置保留且返回功能如常。

## 1.0.5（2026-12-15 09:2x）提示卡文案调整（只改文案）

用户看 1.0.4 截图后要求：「避免双入口」提示卡不要提到 HarmonyBar，
改成不要与其他具有相同效果的模块重叠使用，并润色；且强调不要改动
任何代码、只修改界面。
- 改动仅三处：`ui/MainActivity.kt` 提示卡正文文案、页脚版本号
  1.0.4→1.0.5、`app/build.gradle.kts` versionName 1.0.5 / versionCode 6。
  hook 逻辑、状态机、偏好键、动画一律未碰。设置页全部用户可见文案
  已排查，HarmonyBar 字样仅此卡一处（代码注释与双入口启发式判断
  `name.contains("harmony")` 属逻辑/注释，未动）。
- 新文案：标题「避免双入口」；正文「请不要与其他具有相同效果的模块
  重叠使用。若同时开启其他模块的同类功能，状态栏会出现两个返回入口；
  请关掉其他模块的同类功能，只保留 HyperTlovez 的这一处。」
- README 同步：标题/安装包名升 1.0.5、提示卡描述去点名、新增 1.0.5
  小节；历史技术记录中的 HarmonyBar 提及保留。
- assembleRelease 成功（2m13s，含 lintVital），aapt2 1.0.5/6，
  apksigner 证书 SHA-256 298487d9… 与 1.0.4 逐字一致，zipalign 通过，
  xposed 三件套在包内；dex 含新文案且无 "HarmonyBar" 字符串。
  成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.5.apk
  （2,423,785 字节，SHA256
  73afc7a0530ff20881c306f9d0946067cd36328df48f75fe345e1b658d06d3d5）。

## 1.0.6（2026-12-15 09:3x）底部导航与「关于」页（只改 UI）

用户要求：界面仿 HyperLight 结构——首页保持现状原封不动，加底栏
（左首页、右关于，悬浮胶囊双 tab），关于页仿其结构描述模块，
作者栏杰Jay（本人）+ 小八。只借鉴结构与风格，代码与素材全部自写。

- 首页：1.0.5 内容零改动（预览卡/开关/滑杆/状态卡/避免双入口通用
  文案），仅外层加 FrameLayout 导航容器、内容底部留白 36→116dp
  防底栏遮挡、页脚版本号改动态读取。hook/ 四文件未动（mtime 核对）。
- 底栏 BottomBarView（自绘）：248×62dp 悬浮胶囊，阴影+发丝边框，
  蓝色指示胶囊 320ms PathInterpolator(0.32,0.72,0,1) 滑动，图标
  （房子/人像自绘）+文字，选中白字、未选次级色随指示器插值；
  页面切换 300ms 淡入+28dp 横移。深浅模式跟随，tab 状态跨
  uiMode 重建保留。
- 关于页：自绘 Logo（暖渐变圆角方块+白返回箭头与爱心）+ HyperTlovez
  + 标语「让返回，回到状态栏」+ 版本胶囊；开发者卡（杰Jay 主开发者
  徽标/J 字标头像，小八 共同作者徽标/黄色小怪兽+兔耳自绘头像）；
  当前系统信息实时读 ro.product.marketname、ro.build.version.
  incremental 解析 HyperOS 版本 + Android 版本，读不到降级不编造；
  功能卡（状态栏返回已上线/更多功能敬请期待）；关于模块描述段。
  无捐赠/群组/GitHub 等不存在链接。
- assembleRelease 成功（2m13s，含 lintVital），aapt2 1.0.6/7，
  apksigner 证书 SHA-256 298487d9… 与 1.0.5 逐字一致，zipalign
  通过，xposed 三件套在包内；dex 含杰Jay/小八/标语/主开发者/
  共同作者/当前系统信息与原偏好键、clear reason 日志串，
  无 HarmonyBar 字符串。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.6.apk
  （2,440,089 字节，SHA256
  44411d1a691f483d36808d84e4a195e569d1b7d9d9b1232d1f5dd9a29a3ec91a）。
- 源码快照 snapshots/HyperTlovez-1.0.6-source-2026-12-15.tar.gz
  （不含 keystore 与密码文件）。
- 待真机确认：底栏切换动画与选中态、关于页观感（深/浅）、系统
  信息读数（机型/HyperOS 版本）、首页如常且滚动不被底栏遮挡。

## 1.0.7（2026-12-15 09:44）液态玻璃底栏 + 作者头像换图（只改 UI）

用户反馈 1.0.6 底栏「不像玻璃、外面还有方框」，要求把 HyperLight
液态玻璃悬浮底栏效果抄过来（借鉴风格、自写代码）；主作者头像换
用户图片（金发角色图），小八头像换黄色小怪兽抱兔子原图。

- 方框成因：1.0.6 BottomBarView 用 LAYER_TYPE_SOFTWARE +
  Paint.setShadowLayer(14dp 模糊) 画胶囊阴影，内边距仅 5dp，阴影
  被 View 矩形边界裁切，露出方形痕迹；填充为实心 cardBg 故不像玻璃。
- 液态玻璃（真毛玻璃）：页面移入独立 content 容器，底栏采样其
  下方区域（缩至 22%）→ RenderNode + RenderEffect.createBlurEffect
  (16dp) 模糊透出；叠半透明色调渐变（浅透白/深透黑灰）、上半部
  镜面高光、折射描边（顶亮底淡）；选中胶囊渐变+高光+白描边；
  未选中文字改高对比（浅 argb190 深字/深 argb205 白字）。
  滚动（两页 OnScrollChangeListener）、tab 切换动画帧、applyValues
  时 invalidateBackdrop 重采样；非硬件加速画布回退直绘采样图。
- 去方框：胶囊 ViewOutlineProvider + clipToOutline + elevation 14dp
  系统阴影跟随胶囊轮廓；根布局 clipChildren/clipToPadding=false
  防阴影裁切；全部绘制裁剪在胶囊路径内。
- 头像：res/drawable-nodpi/avatar_jay.jpg（原图 1320²，裁
  (10,0,1090,1080) 偏上保脸→384²，24KB）、avatar_xiaoba.jpg
  （原图 1600²，裁 (160,40,1440,1320) 保头部与兔子去脚→384²，
  23KB）；AvatarView 圆形裁剪绘位图，解码失败回退 1.0.6 自绘。
- hook/ 四文件未动（mtime 核对）；assembleRelease 成功（2m23s，
  含 lintVital），aapt2 1.0.7/8、minSdk 34、targetSdk 37，
  apksigner 证书 SHA-256 298487d9… 与 1.0.6 逐字一致，zipalign
  通过，xposed 三件套在包内，dex 含 glass 节点名与 clear reason
  日志串、无 HarmonyBar 字符串，avatar 两资源在包内。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.7.apk
  （2,493,857 字节，SHA256
  79a2fc8712455ab96d3a7ec478159241f31434b925068266a7fc85476101d3d0）。
- 源码快照 snapshots/HyperTlovez-1.0.7-source-2026-12-15.tar.gz
  （不含 keystore 与密码文件）。
- 待真机确认：滚动时底栏毛玻璃透出与流畅度、深/浅模式观感与
  文字对比度、方框消失、两位作者头像观感、首页/关于切换如常。

## 1.0.8（2026-12-15 10:01）点击震动反馈

用户采纳轻震动反馈，特别强调不能因加功能产生其他 bug、要好好审查；
并确认关键要求：他平时不开系统触感反馈，模块震动必须在系统触感
关闭时仍能震、与系统触感共存不冲突。

- 选型：Vibrator + VibrationEffect.createOneShot 直接驱动，不用
  View.performHapticFeedback（受系统 HAPTIC_FEEDBACK_ENABLED 控制，
  关了就不震，且强度不可调）。Vibrator 不受系统触感开关影响，
  只由模块开关控制；入口是自有 View，系统不额外震，无双震。
- 权限依据：hook 跑在 SystemUI 进程，真机 MiuiSystemUI
  17.03.260226.r 经 aapt2 核对声明 android.permission.VIBRATE；
  模块 Manifest 新增 VIBRATE 供设置页试震（自身进程，普通权限
  自动授予、无弹窗）。
- 隔离：新增 hook/Haptics.kt 独立封装；hook 侧唯一调用点在
  returnToSource 成功路径、moveTaskToFront 前一行（守卫全过才到）；
  全程 runCatching fail-open、失败只记一条日志；vibrate 为异步
  binder 调用不阻塞主线程；80ms 最小间隔防连点叠加；快速连点
  第二下 target 已空被忽略、不震。
- 强度 1–5 档映射（时长/振幅）：10ms/45、14/75、18/110、24/160、
  32/220，默认最轻 1 档。偏好键新增 hypertlovez_haptic_enabled
  （默认开）/ hypertlovez_haptic_strength（默认 1），远程偏好实时
  监听；haptic-only 变更触发的 onSettingsChanged 只做 refreshOffset，
  幂等无副作用。
- 设置页：控件卡内新增「点击震动」开关 + 「震动强度」滑杆（随
  功能开关整组变淡禁用，震动关时强度行变淡禁用）；拖滑杆换档、
  拨开开关、点预览卡入口均可试震，点预览其他区域仍切换深浅底色。
  IosSwitch 补 isEnabled 触摸守卫（主开关恒启用，无回归）。
- 回归审查：ReturnSlotView/HookEntry 未动（mtime 核对）；
  StatusBarReturn 仅 +调用点 6 行，状态机/触摸转发/熔断/颜色跟随/
  动画未碰；底栏玻璃/关于页未碰；开关关时零震动零开销。
- assembleRelease 成功（2m25s，含 lintVital），aapt2 1.0.8/9、
  minSdk 34、targetSdk 37、VIBRATE 权限在包内；apksigner 证书
  SHA-256 298487d9… 与 1.0.7 逐字一致；zipalign 通过；xposed
  三件套在包内；dex 含新偏好键/点击震动/震动强度/clear reason
  日志串、无 HarmonyBar 字符串。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.8.apk
  （2,500,649 字节，SHA256
  965b60c3f132147011ad6929baf0edf9e1e2c61c0cd62733f7a7de21ed11e7f9）。
- 源码快照 snapshots/HyperTlovez-1.0.8-source-2026-12-15.tar.gz
  （不含 keystore 与密码文件）。
- 待真机确认：系统触感关闭时点入口有轻震、强度五档可感差异、
  关模块开关不震、返回/回桌面/动画/底栏如常。

## 1.0.9（2026-12-15 10:10）震动改独立通道

用户真机实测 1.0.8：系统触感关 → 模块震动消失；系统触感开 →
模块震动有。要求单独调用模块自己的触感反馈、不受系统触感开关影响。

- 根因：1.0.8 的 `vibrate(effect)` 未带振动属性，HyperOS 把默认
  （未知/触感类）振动按系统「触感反馈」开关门控并按触感强度缩放。
  直接驱动 Vibrator 不等于独立通道，通道由 VibrationAttributes
  的 usage 决定。
- 修复：Haptics.ATTRIBUTES = VibrationAttributes.createForUsage
  (USAGE_ALARM)，vibrate(effect, ATTRIBUTES)。闹钟类通道不被触感
  开关门控、不随铃声模式静默、振幅不被触感强度缩放，只由模块
  开关控制。代价：静音/勿扰下点入口也轻震（10–32ms 主动点按
  确认，类 iOS 静音下触感照常），设置页副标题已注明。未选
  USAGE_NOTIFICATION（随铃声模式，静音无反馈）、USAGE_MEDIA
  （可能被媒体振动设置缩放/门控）。
- hook 侧（SystemUI 进程）与设置页试震（模块进程）共用 Haptics
  同一封装，一处修改两处生效。隔离/单调用点/fail-open/80ms 防
  叠加/开关关零震动保持；状态机/动画/颜色/底栏/关于页未碰。
  仅改 Haptics.kt、MainActivity 副标题文案、版本号。
- assembleRelease 成功（2m24s，含 lintVital，离线缓存构建），
  aapt2 1.0.9/10、minSdk 34、targetSdk 37、VIBRATE 权限在包内；
  apksigner 证书 SHA-256 298487d9… 与 1.0.8 逐字一致；zipalign
  通过；xposed 三件套在包内；dex 含 VibrationAttributes/
  createForUsage 与震动偏好键。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.9.apk
  （2,500,909 字节，SHA256
  1fbfb968ed89fd6de69b791c4af9ab79b46bd146c49195d1158defc4e21714c9）。
- 源码快照 snapshots/HyperTlovez-1.0.9-source-2026-12-15.tar.gz
  （不含 keystore 与密码文件）。
- 待真机确认：系统触感关闭时点入口仍轻震且真实返回、强度五档
  可感差异、关模块开关不震、静音模式下轻震可接受、返回/回桌面/
  动画如常。覆盖安装后需重启 SystemUI 注入新 hook。

## 1.0.10（2026-12-15 10:19）全屏/横屏时自动隐藏入口

用户从新想法里选定「小配角」：全屏/横屏时入口自动隐藏（打游戏实用），
并再次强调好好审查、不要让新功能与旧功能冲突、不要让系统界面崩溃；
冲突审查与防崩作为交付门槛。

- 设计：逻辑状态与视觉进度分离。入口保持态时进入横屏/沉浸式全屏，
  只把视觉进度动画到 0（入口淡出、时钟同步复原、不挡画面、触摸穿透
  不可点），源应用记录与返回状态保留；回竖屏/退出全屏后若状态仍
  有效，入口与时钟上挤同曲线（300/240ms）动画恢复。设置页新增开关
  「全屏/横屏时隐藏入口」默认开（用户选定此功能，副标题写清行为），
  偏好键 hypertlovez_hide_fullscreen，远程偏好实时生效，本地暂存/
  服务绑定推送/远程读取三条路径齐全。
- 检测信号（无新 hook 点、事件驱动无轮询）：方向读 bar 的
  Configuration.orientation，旋转事件走槽自身 onConfigurationChanged
  分发（MiuiPhoneStatusBarView 在 17.03.260226.r dump 中声明该方法）；
  沉浸式读状态栏窗口可见性（windowVisibility/isShown/alpha）与
  statusBars 窗口 insets 可见性，事件来自槽的 insets 监听（自有 View、
  insets 不消费原样返回）、attach、前台切换 refreshStyle、设置变更。
  只在抑制状态翻转时动作，重复调用 no-op；视觉翻转不计入熔断的
  show/hide 计数，旋转抖动不会误触发熔断。
- 冲突与防崩审查（逐项）：
  - 状态机：StatusBarReturn.kt 未改；抑制不清除 target、不动
    lastForeground/pendingLaunch/抑制期，隐藏中回桌面清除、点通知进
    第三应用、A→B→C 换标签均走原逻辑，换标签时只更新文字保持隐藏，
    恢复时显示新标签。
  - 触摸：抑制时按钮 entryTouchEnabled=false + isClickable=false，
    onTouchEvent 直接 return false 穿透（仅关 isClickable 不够，自有
    onTouchEvent 覆盖会照常消费并 performClick，审查中发现并修复）；
    拖动转发/重入防护未碰。
  - 时钟：抑制动画走同一 progress 同步，末帧强制复原基准；抑制静止
    期 PreDraw 只读信号不写时钟（避免每帧重写基准与外部改写打架）；
    恢复/换标签后 progress=0 时重捕获基准，旋转前旧基准不会错位时钟。
  - 熔断：视觉翻转不计数；sync 熔断与 final-frame 保障未碰。
  - 震动：单调用点未碰，抑制期入口不可点故不震，恢复后点按照常震。
  - 颜色：恢复时 syncStyle 现读时钟色，抑制期不写颜色，PreDraw 颜色
    同步路径未改。
  - 动画：复用 animateTo 同曲线/时长，动画帧回调兜底与终态保障未改；
    抑制/恢复中途反向旋转由 animateTo 从当前 progress 反向续播。
  - 底栏玻璃/关于页/预览卡：未碰（预览以开关副标题文案说明效果）。
  - 防崩：suppressedNow 全程 runCatching，异常回退「不抑制」入口正常
    显示；reevaluateSuppression 异常只停用本功能（恢复可点+正常显示），
    不抛进 SystemUI 主线程；配置/insets 回调均 post 后执行且带守卫；
    无新 hook、无新权限、无定时器/轮询。
- 边界结论：横屏内新跳转 show 只记录不显示；隐藏中回桌面照常清除且
  时钟不残留；隐藏中通知跳第三应用更新来源保持隐藏；开关中途切换
  即时隐藏/恢复；锁屏/解锁方向变化经配置/insets/前台事件恢复，
  keyguard 点击拦截原逻辑不变。
- assembleRelease 成功（2m20s，含 lintVital，离线缓存构建），aapt2
  1.0.10/11、minSdk 34、targetSdk 37、VIBRATE 权限在包内；apksigner
  证书 SHA-256 298487d9… 与 1.0.9 逐字一致；zipalign 通过；xposed
  三件套在包内；dex 含新偏好键/开关文案/visual suppressed 日志串、
  无 HarmonyBar 字符串。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.10.apk
  （2,509,881 字节，SHA256
  f13187f1973fe437385bf648c656a3a9a65317b30aed1697f3d882efb1de0c0f）。
- 源码快照 snapshots/HyperTlovez-1.0.10-source-2026-12-15.tar.gz
  （不含 keystore 与密码文件）。
- 待真机确认：横屏游戏入口隐藏+时钟复原、回竖屏恢复且点按真实
  返回、竖屏全屏视频隐藏/恢复、关开关横屏照常显示、返回/回桌面/
  震动/动画如常。覆盖安装后需重启 SystemUI 注入新 hook。

## 1.0.11 紧急修复：1.0.10 主功能失效（2026-12-15 10:29 用户报告）
- 症状：装 1.0.10 后入口从不出现（录屏：时钟正常、切微信小窗也无
  入口），主功能完全失效。日志包 LSPosed_20261215_102935 保留段内
  仅一条 HyperTlovez 记录：10:28:21 `return entry clear reason=home
  source=com.tencent.mm dest=com.ss.android.ugc.aweme`——hook 与状态
  机活着（来源记录与清除照常），排除 hook 未装/熔断；show/suppressed
  记录已被日志缓冲冲掉。
- 定论：抑制误判常开。1.0.10 suppressedNow 四信号中，竖屏录屏下
  orientation 非横屏、时钟可见 ⇒ windowVisibility/isShown/alpha 必
  正常，唯一能在状态栏可见时为「隐藏」的是
  `rootWindowInsets.isVisible(statusBars)`：状态栏窗口是该 inset 的
  提供者而非消费者，对自身报告不可见，于是 show() 每次都走抑制
  早退、progress 永不升起，入口永不出现且无恢复事件能翻转。
- 修复（宁可不隐藏、不可误隐藏）：删除 insets/isShown/alpha 三信号，
  只保留 orientation==LANDSCAPE 与 windowVisibility!=VISIBLE（后者
  在时钟可见时构造上必为 VISIBLE，沉浸式时 WMS 置窗口不可见）；
  suppressedNow 改 suppressionReason() 返回原因并记日志
  （`return entry suppressed reason=...`）；hide() 复位抑制状态且
  入口保持不可点，触摸闸门不跨周期残留。开关默认仍开（信号已可靠）。
- 回归审查：StatusBarReturn/Haptics/HookEntry/MainActivity 未改；
  返回保持/清除、点返回+震动、回桌面时钟复原、颜色、动画、底栏、
  关于页路径与 1.0.9 一致，唯一行为变化是抑制判定收紧。
- assembleRelease 成功（2m10s，含 lintVital，离线缓存构建），aapt2
  1.0.11/12、minSdk 34、targetSdk 37；apksigner 证书 SHA-256
  298487d9… 与 1.0.10 逐字一致；zipalign 通过；xposed 三件套在包内；
  dex 含 `suppressed reason` 日志串。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.11.apk
  （2,509,813 字节，SHA256
  fa1e7d2015d350276de6ee664a656ea432475a28e712dae91974c5bb7bb52332）。
- 源码快照 snapshots/HyperTlovez-1.0.11-source-2026-12-15.tar.gz
  （不含 keystore 与密码文件）。
- 待真机确认：竖屏跳应用入口正常出现+点按真实返回+震动、横屏游戏
  隐藏+时钟复原、回竖屏恢复、回桌面消失时钟复原。覆盖安装后需重启
  SystemUI 注入新 hook。日志搜 `suppressed reason` 可判读抑制来源。
- **最终处置（用户决定， supersede 上条保留修复方案）**：横屏隐藏若不能
  完美解决就舍弃，主功能恢复完美第一优先；抑制判定无零误判把握
  （剩余 orientation/windowVisibility 信号未经真机验证，分屏/小窗/
  强制旋转等场景不敢保证），故 1.0.11 完整移除该功能：
  ReturnSlotView/Prefs/MainActivity 回退 1.0.9 快照逐字一致
  （diff -rq app/src 与 1.0.9 快照零差异，设置页开关一并消失，
  dex 无 hide_fullscreen/抑制相关字符串），仅版本号 1.0.11/12。
  重建 assembleRelease 成功（1m9s，含 lintVital，离线缓存），
  aapt2 1.0.11/12、minSdk 34、targetSdk 37，apksigner 证书
  298487d9… 一致，zipalign 通过，xposed 三件套在包内；APK 大小与
  1.0.9 相同（2,500,909 字节），SHA256
  cd2236500d388e53da54f487ae851a8a35ba8369a2179544d05a901e5d84819f。
  成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.0.11.apk；
  README 已同步事故与移除说明；源码快照重做（不含 keystore/密码）。
  待真机确认：入口正常出现、点按真实返回+震动、回桌面时钟复原
  （即 1.0.9 完美行为）；覆盖安装后重启 SystemUI。

## 2026-12-15 基线决定
用户决定：舍弃 1.0.10 与 1.0.11，后续所有修改以 1.0.9 为基线（源码快照 snapshots/HyperTlovez-1.0.9-source-2026-12-15.tar.gz）。新构建版本号从 1.0.9 之后递增（versionCode 须大于已安装版本以便覆盖安装）。

## 1.1.0 三岛居中 + 时钟左挤（2026-12-15 晚，基于 1.0.9 基线）

- 用户需求：三岛共存时超级岛整体自动居中、按岛组长度把时钟往左挤
  （iOS 参考录屏）；入口与三岛共存时入口独立可见可点、时钟再多挤
  一点点；无入口时三岛同样居中+时钟左挤（独立于入口有无）；岛减少
  后岛组与时钟恢复。versionName 1.1.0 / versionCode 13（>1.0.11 vc12）。
- 结构核对（真机 MiuiSystemUI 17.03.260226.r + HyperIsland 3.3.9
  io.github.hyperisland）：岛在独立插件窗口
  miui.systemui.dynamicisland.window.DynamicIslandWindowView
  （FrameLayout），经 WindowInspector.getGlobalWindowViews() 发现
  （HyperIsland ThreeIslandHook 同机制）；每岛为
  DynamicIslandContentView（getState/getCurrentIslandData->getKey/
  getBackgroundView，背景 getActualLeft/Top/Width/Height）；
  DynamicIslandController.onIslandViewChanged(Bundle) 以 action_key
  分发 add/remove/width/data/expand，作事件驱动触发。islandMap/
  extra_data_size 不证明可见岛数（第三岛由 HyperIsland 自行管理，
  ThreeIslandHook+宽度预留+自动平衡），故以可见紧凑岛边界计数为准，
  Bundle 信号只触发+日志诊断（展开标志不作门控，防粘滞误判，
  1.0.10 教训）。真机截图 17430_0_4q3n.jpg（943px）测量：岛组
  x≈252–754、中心≈503、屏心 471.5，偏右≈31.5px，居中左缘≈220.5。
- 实现（新文件 hook/ThreeIslandCenter.kt，隔离安装）：
  - 恰好 3 个紧凑可见岛（宽≥20dp、高 18–64dp、alpha>0.05、去重
    同 key/重叠）且未展开时触发；展开（状态 Expanded/AppExpanded/
    SubAppExpanded 或高>64dp）抑制并恢复。
  - 居中只偏移整个岛窗口 WindowManager.LayoutParams.x（绘制+触摸
    一起移动，插件局部坐标不变），不移动单个内容、不拦截
    HyperIsland 几何写入；外部改写 params.x 时按
    当前值-已应用分量+新分量保留其基准。
  - 时钟只写自有 translationX 分量（appliedClockOffset），纵向
    translationY 仍归 ReturnSlotController 独占；恢复只减自有分量。
    左挤量=岛组居中后左缘-8dp间距-时钟未移右缘（只左不右），
    入口显示时再减 4dp×入口进度；时钟左缘钳制≥栏左+6dp；岛组
    左缘受入口触摸槽右缘+6dp、时钟最小左位+宽+8dp、右侧电池/信号
    左缘约束，冲突时牺牲精确居中保入口/时钟。
  - 入口锚点与时钟 translationX 解耦：ReturnSlotController 槽位
    按栏宽 3% 独立定位，只新增只读几何/进度回调（观察性，
    runCatching），状态机/熔断/震动/颜色未动；Prefs 新增多监听
    注册表，旧单回调仍归状态栏返回，新功能不覆盖。
  - 8 组合：0/1/2 岛×入口无/有=岛原生、时钟横向基准（有入口只
    上挤）；3 岛无入口=居中+左挤；3 岛有入口=居中（入口净空）+
    左挤+额外挤+上挤、入口锚点不变。所有过渡从当前已应用偏移
    指数平滑（时间常数 110ms，帧跟随最长 3s 后落精确目标），
    稳定后停帧，无轮询。
  - fail-open：异常只停用本功能、恢复岛窗口与时钟、记日志
    （three island disabled），开关关/开重新武装；安装失败不影响
    状态栏返回安装。设置页新增「超级岛/三岛居中」开关默认开
    （用户明确要求）、实时生效，预览卡显示三岛居中+时钟左挤+
    入口锚点不变；关于页功能列表同步。
- 构建验证：assembleRelease 成功（含 lintVital，离线缓存，
  build-1.1.0.log）；aapt2 包名 com.jiejie.hypertlovez、1.1.0/13、
  minSdk 34、targetSdk 37、VIBRATE 权限；apksigner 证书 SHA-256
  298487d9907d15d5e978f3f7ed67bd782fe7dd881cf631589774e193fd0e4cbb
  与 1.0.9 逐字一致（同签名覆盖安装、设置保留）；zipalign 通过；
  xposed 三件套在包内（scope 仅 com.android.systemui）；dex 含
  hypertlovez_three_island_center/ThreeIslandCenter/
  DynamicIslandWindowView/onIslandViewChanged/三岛居中。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.1.0.apk
  （2,543,525 字节，SHA256
  2a9895317cc8af7eef62c97c813b8e9e5aeee5c5ba2174b846979627e23f0a07）。
- 待真机确认（覆盖安装后重启 SystemUI）：三岛居中、时钟左挤量、
  无入口三岛同样左挤、三岛+入口共存入口可见可点且真实返回、
  岛减少/展开/关开关恢复无残留、岛点按滑动命中、与 HyperIsland
  自动平衡/第三岛/紧时隐藏不抖动打架、SystemUI 不崩。日志搜
  `three island`（n=岛数、边界、targetRoot/targetClock）与
  `HOOK_OK island controller`；若 n 恒为 2 说明第三岛非
  ContentView 形态，需按日志签名再适配，不硬上。

## 1.1.1 双岛/三岛居中修复（2026-12-15 晚，1.1.0 真机无效果）
- 用户反馈：1.1.0 装上无任何效果（主功能正常，fail-open）；录屏显示
  双岛（长任务岛+常驻岛）与三岛组均偏右约 40–50px，用户要求扩展
  到双岛：双岛/三岛同一套居中+时钟左挤，单岛原生。
- 日志定论（LSPosed_20261215_205547）：three island 签名恒为 n=1、
  targetRoot/targetClock=0；唯一计入的 pill 边界 0,0-289,39（签名
  中坐标除以 4，即 0,0-1156,156 全窗口宽），状态在 Hidden/SmallIsland/
  BigIsland 间变化，key 为 0|包名|…；同期 dataSize=2/3、region=
  Rect(295,31-948,131)。根因：背景视图 getGlobalVisibleRect 是整个
  岛窗口大小，bestBounds 优先信任它，每个岛都读成全宽同一矩形，
  重叠去重把计数压到 1，永不达到触发阈值。hook/根发现/开关均正常
  （日志有检测签名），HyperIsland 配置（常驻岛开、小岛宽 45、固定宽
  120、偏移 3）与「上岛动画」dev.island.iosanim 0.3.11（改岛动画/
  几何、收拢胶囊 134×36.67dp，不写根 translationX）均非无效果主因，
  但其几何改动要求实际矩形读取为准。
- 修复：①边界改以 getActualLeft/Top/Width/Height 实际矩形为主，
  全窗口宽矩形直接拒绝；②排除 Hidden 状态；③去重只按几何重叠、
  不按 key（第三岛可能复用 key）、不排除 Fake 内容视图；④触发改
  ≥2 岛且岛组宽≥100dp（双岛/三岛同算法），单岛原生；⑤兜底信号：
  计数<2 时用 bundle 的 dataSize≥2 + back island region 作岛组；
  ⑥根发现加 WindowManagerGlobal.addView 捕获 + 反射
  WindowInspector 兜底；⑦偏移改根 translationX 自有分量（不再
  updateViewLayout）；⑧失败冷却 5s 后自动重新武装；bundle 后
  300/900ms 事件重试。入口独立锚点、时钟横/纵分量独立、fail-open
  不变。设置文案改「双岛/三岛居中」。
- 构建：assembleRelease 成功（2m26s，含 lintVital，离线，
  build-1.1.1.log）；aapt2 1.1.1/14、minSdk 34；apksigner 证书
  298487d9… 与 1.0.9/1.1.0 一致；zipalign 通过；xposed 三件套在包内。
  成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.1.1.apk
  （2,545,981 字节，SHA256
  39e110e8601ffd372b9f0bb26cbfee6baba2a72a2814a3c46416f52fde3e9cb5）。
  源码快照 snapshots/HyperTlovez-1.1.1-source-2026-12-15.tar.gz
  （不含 keystore/密码）。
- 待真机确认：双岛居中+时钟左挤、三岛居中+左挤、无入口同样触发、
  与入口共存入口可见可点、单岛/展开/关开关恢复、岛点按命中、
  与 HyperIsland/上岛动画不抖动、SystemUI 不崩。日志搜 three island
  看 n/边界/targetRoot/targetClock/root/bar/clock。

## 1.1.2 三岛滑动共存修复（2026-12-15 晚）
- 用户反馈：1.1.1 居中/左挤生效（录屏测量双岛组中心≈屏心），但
  HyperIsland 三岛样式划不出来（以前可划）；隐私点显示不全经用户
  确认是摄像头挖孔遮挡，与模块无关，不处理。日志包
  LSPosed_20261215_212217 未保留 HyperTlovez 记录（缓冲轮转），
  定论靠录屏+代码：滑动揭示第三岛时岛几何连续变化，1.1.1 帧跟随
  每帧重算居中目标并反向平移岛根 translationX，抵消滑动位移，
  第三岛永不达到揭示阈值（录屏中岛只合并/分裂、内容轮换，无三岛）。
- 修复（ThreeIslandCenter 几何运动冻结）：跟踪原生岛组边界（实测
  边界减已应用偏移）与岛数，变化期间及稳定后 400ms 内目标=已应用
  偏移（岛根与时钟都不动）；几何稳定后才指数平滑居中。展开/关
  开关绕过冻结立即恢复。冻结期间帧循环保活（不计 stable、超
  MAX_LOOP 不落目标），签名日志带 frozen=1。主功能/入口锚点/
  fail-open 不变。
- 构建：assembleRelease 成功（2m32s，含 lintVital，离线，
  build-1.1.2.log）；aapt2 1.1.2/15、minSdk 34、targetSdk 37；
  apksigner 证书 298487d9… 与 1.0.9/1.1.1 一致；zipalign 通过；
  xposed 三件套在包内。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.1.2.apk
  （2,546,701 字节，SHA256
  6ff497d3c17929107844ac3ce3f40b462a283812d8e34e2c3c482daf5e8a8072）。
  源码快照 snapshots/HyperTlovez-1.1.2-source-2026-12-15.tar.gz
  （不含 keystore/密码）。
- 待真机确认：三岛样式可划出、划出后岛组居中+时钟左挤、双岛
  居中、入口共存可见可点、单岛/展开/关开关恢复、SystemUI 不崩。

## 1.1.3 HyperIsland 三岛样式兼容（2026-12-15 晚，基于 1.1.1，1.1.2 已删除）
- 用户反馈：1.1.2 动画不连贯、三岛样式仍划不出，判定负优化并删除，
  后续优化都在 1.1.1 上；要求翻 HyperIsland 三岛代码、多路并行、
  其他功能与三岛同时正常。录屏逐帧：始终双岛、内容轮换、时钟被
  岛左缘相压的重叠帧多次、入口 ◀ QQ 可见。日志
  LSPosed_20261215_213034 签名：n 恒 1/2、dataSize 1/2（从未到 3）、
  frozen=1 占 41/65 条、appliedRoot 锁 -47/-8 等非零值、exp 切换时
  target 0 而 applied 指数释放与岛展开不同步。
- 反编译 HyperIsland 3.3.9（jadx，ThreeIslandHook/t54/m64/oi3/f64）：
  三岛样式由原生 SwipeLeft/SwipeRight 事件 + SwipeEventCoordinator
  拦截 + hiddenList 状态操纵 + calculateBigIslandWidth 宽度预留
  （用 getClockWidth/getBatteryWidth 算界）实现；dispatchTouchEvent
  钩子以 MotionEvent.getX() 本地坐标对第三岛区域 q54.d 做 contains
  命中；协调器有 getSwiping()/getWindowAnimRunning()/
  isSwipeTowardsSmallIsland(float)。定论：1.1.1 根 translationX 只移
  绘制不移窗口输入区，视觉/触摸错位=已应用偏移，滑动命中与阈值
  错位；1.1.2 冻结把非零偏移锁进手势期且冻结/解冻跳变、时钟
  不同步重叠，故动画不连贯且仍划不出。
- 换路（1.1.1 基线 ThreeIslandCenter 最小改动）：①居中改窗口
  LayoutParams.x 平移（绘制/触摸/本地坐标一致，只写自有分量，
  非窗口根回退 translationX）；②原生 getSwiping/getWindowAnimRunning
  门控：为真保持偏移、清除后平滑居中，帧循环保活，签名 gated=1，
  反射失败回退 1.1.1 行为；③时钟防重叠钳制：computeTargets 附带
  按本帧实测岛组的安全方向钳制（含展开/低计数时），即时生效、
  释放平滑，RTL 镜像。入口锚点/横纵分量独立/fail-open/主功能不变。
- 构建：assembleRelease 成功（2m27s，含 lintVital，离线，
  build-1.1.3.log）；aapt2 1.1.3/16、minSdk 34、targetSdk 37；
  apksigner 证书 298487d9… 与 1.0.9/1.1.1 一致；zipalign 通过；
  xposed 三件套在包内；dex 含 gated=1/getSwiping/getWindowAnimRunning。
  成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.1.3.apk
  （2,549,889 字节，SHA256
  0f534b1f15ebe8049710dcb9810e989bbb8490a02207f537600797e678a79a9c）。
  源码快照 snapshots/HyperTlovez-1.1.3-source-2026-12-15.tar.gz
  （不含 keystore/密码）。
- 待真机确认：三岛样式可划出、划出后居中+时钟左挤、动画连贯无
  重叠帧、双岛居中、入口共存可见可点真实返回、单岛/展开/关开关
  恢复无残留、与 HyperIsland/上岛动画不抖动、SystemUI 不崩。

## 1.1.4 三岛居中/挤时钟修复（2026-12-15 晚，恢复 1.1.1 动画基准）
- 用户反馈：1.1.3 三岛样式能划出，但动画不连贯；双岛差不多正常，
  三岛模式岛组整体偏右、不能像双岛那样挤左上角时间。用户确认
  1.1.1 是目前最完美版本（虽不能调出三岛样式，动画连贯性最强），
  修复标准：以 1.1.1 动画连贯性为基准不得退步，在其上叠加三岛
  兼容与三岛居中挤时钟；牺牲连贯宁可换路。录屏逐帧：三岛出现
  （计时/红点/头像），岛组偏右、时钟 21:48 多帧被岛左缘相压，
  入口 ◀ 微信可见；双岛居中挤时钟基本正常。
- 日志定论（LSPosed_20261215_215001，21:49:07–21:49:51，899 条
  three island 签名）：n 恒 1/2（n=3 为 0）、dataSize 最大 2、
  gated=1 为 0；三岛组边界 292-948（中心 620，屏心 578，应左移
  约 42）；appliedRoot 发散至 -3056，targetRoot 恒为 applied-42
  左右（21:49:46 applied -261→21:49:51 applied -2243，签名不变
  期间仍每帧累积）。根因：1.1.3 窗口 LayoutParams.x 平移后，
  getActual*/transformMatrixToGlobal 读到的岛边界不含窗口 x，
  computeTargets 仍按 translationX 语义减已应用偏移求原生边界，
  目标反馈发散 + updateViewLayout 每帧 churn，动画不连贯、三岛
  永不居中、时钟挤压量按未真正移动的岛组计算（targetClock -39
  但岛组视觉未左移）。门控非主因（gated 从未触发）。
- 修复（ThreeIslandCenter 恢复 1.1.1 逐字基线后叠加）：①居中恢复
  岛根 translationX（边界含平移、目标稳定、双岛/三岛同一指数
  平滑；三岛样式计数 n=2 但组边界覆盖三岛，数学一致）；②新增
  岛窗口根 dispatchTouchEvent 触摸补偿钩子（priority 10000，
  HyperIsland 三岛钩子同挂窗口根、用 getX 命中、默认 priority
  50，已反编译 base_10_8466.apk io.github.hyperisland 3.3.9 核对；
  libxposed 数值越大越先执行）：ACTION_DOWN 捕获 appliedRootOffset，
  手势全程 offsetLocation(-offset) 分发、finally 还原，视觉岛与
  命中坐标一致；③触摸期间 frame target 保持已应用偏移（仅触摸
  期，非 1.1.2 几何冻结），松手 schedule 平滑居中；touchActive
  10s 超时兜底防 UP 丢失卡死；仅 thisObject===已捕获岛根时补偿。
  入口独立锚点/横纵分量独立/fail-open/主功能不变。已知边界：
  窗口触摸区在原生坐标，视觉岛最外侧边缘条带起滑可能落在触摸
  区外，需真机专门验证。
- 构建：assembleRelease 成功（2m6s，含 lintVital，离线，
  build-1.1.4.log）；aapt2 1.1.4/17、minSdk 34、targetSdk 37；
  apksigner 证书 298487d9… 与 1.0.9/1.1.1 一致；zipalign 通过；
  xposed 三件套在包内；dex 含 touch compensate 字符串。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.1.4.apk
  （2,548,009 字节，SHA256
  5620d91f7c40efecc4544a679a0ab6c29a30a512e0285f0bdeb9e4a3c4768acf）。
  源码快照 snapshots/HyperTlovez-1.1.4-source-2026-12-15.tar.gz
  （不含 keystore/密码）。
- 待真机确认：三岛居中+时钟左挤（与双岛同一效果）、双岛正常、
  动画连贯无跳变无相压帧、三岛样式可划出（中部与边缘起滑）、
  第三岛点按/长按、入口共存可见可点真实返回、单岛/展开/关开关
  恢复无残留、SystemUI 不崩。日志搜 three island 看 targetRoot
  稳定约 -42 不发散、touch compensate 记录。

## 1.1.5 三岛兼容换路（2026-12-15 晚，窗口平移+边界修正）
- 用户反馈：1.1.4 三岛样式仍无法正常调出，问现有架构是否根本不足以
  支撑三岛样式。录屏逐帧（105s）：双岛居中/时钟左挤正常，滑动只使
  内容在计时/音乐/常驻间轮换，始终无三岛，入口 ◀ QQ 独立可见。
  日志 LSPosed_20261215_220710 缓冲轮转：full.log 仅剩 4 条
  HyperTlovez 记录（22:06:16 show、22:06:57 两条 three island n=1
  target/applied=0、22:07:04 clear），无 touch compensate 记录保留，
  补偿是否执行无法由日志证实/证伪。
- 机理评估：补偿符号本身正确（视觉=原生+offset，事件 x 减 offset
  回原生），且 priority 10000 先于 HyperIsland 默认 50；但补偿只修
  窗口本地 getX() 命中。translationX 下窗口输入区仍在原生位置，
  视觉岛最外侧边缘起滑进不了窗口；三岛揭示还依赖原生
  SwipeLeft/Right 事件、SwipeEventCoordinator（getSwiping/
  isSwipeTowardsSmallIsland/hiddenList，m64 反射表核对）与
  calculateBigIslandWidth 宽度预留（getClockWidth/getBatteryWidth）。
  外层 translationX 偏移架构与三岛手势路径存在硬冲突，补偿治标。
  可行性边界：1.1.3 已证明三岛能调出（窗口平移时），难点是
  居中+滑动+动画三者兼得，非根本不可支撑；架构级替代即窗口平移
  （手势期完全让位=触摸期保持偏移）而非坐标补偿。
- 换路实现（ThreeIslandCenter）：①居中改窗口 LayoutParams.x 自有
  分量（绘制/输入区/本地坐标一致，外部基准保留，取整变化才
  updateViewLayout，非窗口根回退 translationX）；②computeTargets
  边界按原生处理（实测 actual-rect 不含窗口 x，不再减已应用偏移，
  region 兜底同样不调整），desiredRoot 为绝对分量、目标稳定，
  修 1.1.3 发散；③触摸钩子改纯观察：DOWN 记 touch hold、手势期
  目标保持已应用偏移、UP/CANCEL 松手 schedule 平滑居中，绝不改
  事件；④detach/根丢失时恢复窗口 x 分量防重挂双倍/孤儿偏移。
  动画 110ms 指数平滑、时钟左挤、入口锚点、fail-open、主功能不变。
- 构建：assembleRelease 成功（2m32s，含 lintVital，离线，
  build-1.1.5.log，JAVA_HOME=jdk17-ipv4）；aapt2 1.1.5/18、
  minSdk 34、targetSdk 37；apksigner 证书 298487d9… 与 1.1.4 一致；
  zipalign 通过；xposed 三件套在包内；dex 含 touch hold offset、
  无 touch compensate。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.1.5.apk
  （2,548,681 字节，SHA256
  89311c6a6792cb47d0433c1f94e63c02f28ad4b6e42b40b276459e5fcea93cd8）。
  源码快照 snapshots/HyperTlovez-1.1.5-source-2026-12-15.tar.gz
  （不含 keystore/密码）。
- 待真机确认：三岛样式可划出（中部与边缘起滑）、划出后岛组居中+
  时钟左挤、双岛正常、动画连贯无跳变无相压帧、入口共存可见可点
  真实返回、单岛/展开/关开关恢复无残留、SystemUI 不崩。日志搜
  three island：targetRoot 稳定约 -42 不发散，touch hold 记录。

## 1.1.6 岛未移动修复（2026-12-15 晚，恢复 translationX 移岛）
- 用户反馈：1.1.5 根本没有动超级岛位置、只动时间，岛组未居中，
  三岛时时间自动复位。录屏逐帧测量（1156px 宽，屏心 578）：
  双岛稳定帧岛组 306-936、中心 621、恒偏右 +43px（原生偏移，
  目标应左移约 43px 居中），证实岛未移动；三岛组 308-797
  中心 552。日志 LSPosed_20261215_222215 缓冲轮转，无
  HyperTlovez/three island 签名保留，无法由日志证实/证伪。
- 定论：岛插件窗口全宽，LayoutParams.x 被窗口布局忽略/钳制，
  写 x 屏幕上什么都不动（1.1.3 岛同样未动，其三岛能调出是因为
  岛实际处于原生位置；时钟 translationX 有效故只动时钟）。
  唯一真机证明能移动岛的是根 translationX（1.1.1 居中生效、
  动画连贯）。
- 修复：①居中恢复根 translationX 自有分量 + 1.1.1 边界数学
  （实测边界含平移、减已应用偏移求原生组）；②触摸补偿重试并
  堵 1.1.4 漏洞：去掉 root 身份校验（rootRef 实例不匹配会静默
  跳过补偿），DOWN 捕获偏移、手势全程 offsetLocation(-offset)
  分发、finally 还原，UP/CANCEL 同样补偿后释放；③展开误判
  修复：Expanded 状态须同时高度 >56dp 才判展开，避免三岛样式
  下紧凑岛被误判展开导致 target 归零、时钟复位；④detach 时
  直接减 translationX 分量防重挂双倍。入口独立、fail-open、
  主功能不变。
- 构建：assembleRelease 成功（2m37s，含 lintVital，离线，
  build-1.1.6.log）；aapt2 1.1.6/19、minSdk 34、targetSdk 37；
  apksigner 证书 298487d9… 与此前一致；zipalign 通过；xposed
  三件套在包内；dex 含 touch compensate。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.1.6.apk
  （2,548,657 字节，SHA256
  149b97dfd14fd49e2f609ca94b5ef77fd43f63385b2d7f0c2de91db00b2ed2c4）。
  源码快照 snapshots/HyperTlovez-1.1.6-source-2026-12-15.tar.gz
  （不含 keystore/密码）。
- 待真机确认：双岛/三岛岛组真正居中（中心≈屏心）+时钟左挤、
  三岛样式可划出、动画连贯、入口共存、单岛/展开/关开关恢复、
  SystemUI 不崩。日志搜 three island / touch compensate。

## 最终决定：1.1.1 为最终完美版本（2026-12-15 晚）
- 用户决定：放弃 HyperIsland 三岛样式兼容——底层不支持（岛根
  translationX 只移绘制不移窗口输入区，与三岛滑动手势路径硬冲突；
  窗口 LayoutParams.x 因岛窗口全宽被布局忽略、根本移不动岛；
  几何冻结/触摸补偿/窗口平移多轮换路均无法同时兼得居中、三岛
  划出与动画连贯）。不再在意三岛样式划不出。
- **1.1.1 为模块最终完美版本**（双岛/三岛居中+时钟左挤生效、
  动画连贯性最强、状态栏返回+独立震动完美）；1.1.2–1.1.6
  已删除（APK 移入回收站），后续不再基于其优化。
- 收尾执行：从 snapshots/HyperTlovez-1.1.1-source-2026-12-15.tar.gz
  恢复源码树为当前基线（app/src 与根/app gradle 文件与快照逐字
  一致，diff 核对仅 ThreeIslandCenter.kt 与版本号曾不同、已还原）；
  仅 versionCode 14→20（用户手机可能已装 1.1.6 vc19，覆盖安装
  需递增），versionName 保持 1.1.1，源码其余逐字一致（diff 仅
  versionCode 一行）。
- 构建：assembleRelease 成功（1m34s，含 lintVital，离线，
  build-1.1.1-final.log）；aapt2 com.jiejie.hypertlovez 1.1.1/20、
  minSdk 34、targetSdk 37；apksigner 证书 SHA-256
  298487d9907d15d5e978f3f7ed67bd782fe7dd881cf631589774e193fd0e4cbb
  与 1.1.1 一致；zipalign 通过；xposed 三件套在包内。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.1.1-final.apk
  （2,545,981 字节，SHA256
  3a597606421f0087c7c2dbbdcc1d5170ae549b43a5cfe3625b9c47be543c9b88）。
  覆盖安装、设置保留，覆盖后重启 SystemUI。

## 1.2.0 入口点击面积扩大（2026-12-16，基于 1.1.1 最终版基线）
- 用户反馈：有人说状态栏返回入口点击面积太小、不容易点击；要求扩大
  可点击生效面积，视觉大小不变；强调新功能不得与原有功能冲突，
  逐项回归、隔离 fail-open、交付前审查。
- 原触摸区：槽宽 56dp（负 margin 抵消），但真正命中只有按钮内容宽
  （≤56dp，短名更窄）× minHeight 40dp；槽内按钮外区域不响应。
- 实现（最小改动，仅 ReturnSlotView + ThreeIslandCenter 净空计算）：
  ①触摸槽宽 56→84dp（TOUCH_WIDTH_DP，负 margin 同步抵消，时钟
  横向不动）；②槽 onTouchEvent 把槽内按钮外触摸坐标平移后委托给
  按钮原 handleTouch，命中区为 84dp 宽、按钮顶上方 6dp 至状态栏
  底部；按钮顶上方 6dp 以外返回 false，时钟/状态栏点击区保持原生；
  ③视觉入口不变（文字/箭头/截断/锚点/动画全未动）；④三岛居中
  入口净空改用视觉宽（visualWidthPx/visualLeftOffsetPx，含 RTL），
  扩大命中区不把居中岛组往右推；⑤不加设置选项，默认即易点，
  减少回归面。
- 共存审查：返回保持/清除状态机未动；点按仍走 performClick→真实
  返回+独立震动；拖动超 touchSlop 仍合成 DOWN 转发下拉（委托坐标
  已平移，forward 绝对坐标正确）；岛窗口在上层，扩大的右缘与三岛
  重叠区岛点击优先；入口消失槽 GONE，触摸区完全释放；委托异常
  runCatching 返回 false 交回状态栏（fail-open）；底栏/关于页/预览
  未动（版本号动态读取）。
- 构建：assembleRelease 成功（2m17s，含 lintVital，离线，
  build-1.2.0.log）；aapt2 1.2.0/21、minSdk 34、targetSdk 37；
  apksigner 证书 298487d9… 与此前一致；zipalign 通过；xposed
  三件套在包内。成品 ~/workspace/your_files/hypertlovez/
  HyperTlovez-1.2.0.apk（2,547,045 字节，SHA256
  d5c834b3c76efee759490e6e665738c82acf00df798262fd5743042f95b9bef2）。
  源码快照 snapshots/HyperTlovez-1.2.0-source-2026-12-16.tar.gz
  （不含 keystore/密码）。
- 待真机确认：入口边缘/下方点按易触发、视觉不变、下拉通知栏
  正常、岛点击正常、双岛三岛居中挤时钟不变、动画连贯、回桌面
  入口消失后左上角触摸恢复原生。

## 2026-12-16 1.2.1 岛两侧内容居中

- 用户需求：像 iPhone 一样，有岛时状态栏左右内容自动居于屏幕
  边缘与岛的中间，不管岛长如何两侧保持各自区域中心（截图时钟
  在左区偏左不协调，应挪到左区中心）；须与状态栏返回、双岛/
  三岛居中两主功能共存共同作用。用户确认设置加独立开关并写
  注意事项（与双岛/三岛居中开关互不影响）。
- 设计：ThreeIslandCenter 内统一计算三目标（岛组/时钟/右区），
  同 110ms 指数平滑。岛组先按原逻辑居中（双岛/三岛），两侧再
  按居中后岛缘计算：时钟中心=左缘与岛左缘中点，右区内容
  （system_icons 容器可见子视图并集：状态图标/隐私/电池，真机
  SystemUI status_bar.xml/system_icons.xml 核对结构）中心=岛右缘
  与右缘中点；单岛不居中岛组但两侧照常居中；无岛/展开/关
  开关三目标归零平滑恢复。时钟只保留一个自有 translationX
  分量：两侧居中替代原左挤、绝不叠加；关两侧居中时原左挤
  逻辑原样。右区整体平移 system_icons 自有分量，布局/点击
  随行，原生边界=实测减已应用分量，外部模块右区改动作基准
  保留；岛居中右限改用原生图标位置防反馈。入口锚点独立、
  时钟上挤叠加、入口视觉净空约束不变；时钟/右区子视图布局
  变化事件驱动重算（信号/电量宽度变化跟随），无轮询。
  RTL 镜像。异常 fail-open 只停用本功能并恢复三处偏移。
- 设置：超级岛卡新增「岛两侧内容居中」独立开关（默认开，
  hypertlovez_island_side_center），副标题写清共存方式、关掉
  恢复原生、不影响岛居中、其他模块改两侧位置可能互相影响；
  预览卡时钟/右图标随开关动画居中；关于页功能列表与介绍同步。
- 构建：assembleRelease 成功（2m52s，含 lintVital，离线，
  build-1.2.1.log，JAVA_HOME=jdk17-ipv4、
  GRADLE_USER_HOME=hypertweak-build/gradle-home）；aapt2
  1.2.1/22、minSdk 34、targetSdk 37；apksigner 证书
  298487d9… 与 1.2.0 逐字一致；zipalign 通过；xposed 三件套
  在包内；dex 含新偏好键与开关文案。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.2.1.apk
  （2,554,789 字节，SHA256
  a606bb01c367f8196937a52ccc674d1a59bc34969cf132e16bdd42261e4d31a5）。
  源码快照 snapshots/HyperTlovez-1.2.1-source-2026-12-16.tar.gz
  （不含 keystore/密码）。
- 待真机确认：单岛时钟居左区中心、信号电量居右区中心；双岛/
  三岛岛组居中且两侧随岛缘居中；入口共存可见可点真实返回；
  关开关两侧恢复原生且岛居中不受影响；无岛恢复；动画连贯；
  下拉/岛点击正常；SystemUI 不崩。

## 1.2.2 状态栏左右边距（常驻基准，2026-12-16）

- 视频分析（34.8s，1156×2510）：单岛帧岛 412–742px 居中，
  时钟+静音图标 135–322px，信号/5G/电量 915–1113px；右区
  可见内容中心 1014px vs 右区中点 949px，偏右约 65px
  （≈22dp），岛到信号空档 173px、电池到右缘仅 43px——
  两侧分得太开且右区贴边。双岛帧右区只剩 5G/电量或仅
  电量，时钟贴左。根因之一：右区按容器直接子视图并集测量，
  空图标槽位/隐私区把中心算偏，可见内容没真居中。
- 新功能：左右独立边距滑杆 0–32dp、默认各 12dp
  （hypertlovez_side_margin_left/right_dp），常驻基准——
  无岛/展开/关开关目标=边距偏移而非零，调 0 回原生；
  两侧居中目标=中点∓边距、岛居中左挤在基准上叠加、
  返回上挤（Y）与横移基准共存；岛组左右限计入基准防重叠。
  右区改可见叶子视图测量（跳过无图 ImageView/空 TextView）。
  设置注意事项与关于页同步，预览常驻边距+居中叠加。
- 构建：assembleRelease 成功（2m43s，含 lintVital，离线，
  build-1.2.2.log）；aapt2 1.2.2/23、minSdk 34、targetSdk 37；
  apksigner 证书 298487d9… 与 1.2.1 逐字一致；zipalign 通过；
  xposed 三件套在包内；dex 含两边距偏好键。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.2.2.apk
  （2,560,525 字节，SHA256
  01107b49a36f2396165621bdbc0c102de13af5d64680fd8e435e76d915440f81）。
  源码快照 snapshots/HyperTlovez-1.2.2-source-2026-12-16.tar.gz
  （不含 keystore/密码）。
- 待真机确认：没岛时时钟/右区停在边距位置；单岛两侧收拢
  不贴边；双岛/三岛居中+两侧居中+入口共存；关居中开关回
  边距位、边距调 0 回原生；下拉/岛点击/震动/扩大点击区
  正常；动画连贯；SystemUI 不崩。

## 1.2.3 边距按岛数量独立自定义（2026-12-16）

- 用户确认：1.2.2 边距能调、其他功能正常；两岛时边距完美
  （左 32dp / 右 27dp），单岛时奇怪。要求无岛/单岛/双岛
  参数独立自定义。材料：设置截图 17507_0_9n84.jpg + 两段视频。
- 设计：Prefs 新增 6 键 hypertlovez_margin_{none,single,multi}
  _{left,right}_dp，readMargins() 迁移——新键缺失时旧左右值
  成为无岛与双岛+（双岛完美值保留），单岛默认 8/8dp（空档
  宽、大边距过度拉向岛）；全新安装默认无岛/双岛+ 12/12、
  单岛 8/8。范围仍 0–32dp（单岛需更小而非更大，不扩围）。
  保存时旧键镜像双岛+ 值兼容降级。设置页分段选择器
  （无岛/单岛/双岛+，默认选双岛+）切换两滑杆编辑对象，
  标题/副标题/预览随状态（无岛不画岛、单岛单 pill、
  双岛+ 三岛组，sideFrac 乘 islandShowFrac）；注意事项与
  关于页同步三状态逻辑。
- Hook：computeTargets 按 pills 数/bundle fallback 定 rawState
  （展开/双开关关/无 root=无岛），150ms 防抖采纳（延迟
  schedule 保证帧循环停后仍采纳），baselineTargets(state)
  与居中/左挤/岛限全部改用当前状态边距；110ms 指数平滑
  携带切换无跳变。返回/点击区/震动文件未改。
- 构建：assembleRelease 成功（3m10s，含 lintVital，离线，
  build-1.2.3.log）；aapt2 1.2.3/24、minSdk 34、targetSdk 37；
  apksigner 证书 298487d9… 与 1.2.2 逐字一致；zipalign 通过；
  xposed 三件套在包内；dex 含 6 新偏好键。成品
  ~/workspace/your_files/hypertlovez/HyperTlovez-1.2.3.apk
  （2,569,985 字节，SHA256
  b1d295f0d29fd7667d00e9505b72a4a593044d3bd9749d40d8cd1d7701a11835）。
  源码快照 snapshots/HyperTlovez-1.2.3-source-2026-12-16.tar.gz
  （不含 keystore/密码）。
- 待真机确认：双岛边距保持左32/右27 完美效果；单岛默认
  8/8 不再奇怪且可独立调；无岛停在迁移值；岛数量变化
  边距平滑切换无跳变/抖动；分段选择器与预览三状态正确；
  返回/扩大点击区/震动/居中/下拉/岛点击正常；SystemUI 不崩。


## 1.2.4 左边距扩围 0-100dp（2026-12-16）
- 用户确认单岛/双岛正常；无岛左边距 32dp 上限无法把时间调居中，要求最大 100dp。
- 左边距三状态统一 0-100dp（Prefs.MAX_LEFT_MARGIN_DP），右边距保持 0-32dp。
- 钳制：两侧居中时钟 shift 已有岛左缘净空钳制；岛组居中左限边距项封顶 32dp 防推岛；挤压路径 base 大值被岛缘钳制；预览时钟钳制不压岛/不出卡。
- 现有值不丢失，滑杆 1dp 步进，副标题写明范围与钳制。
- 构建 assembleRelease 成功（3m20s，含 lintVital，离线，build-1.2.4.log）；aapt2 1.2.4/25 minSdk34 targetSdk37；证书与 1.2.3 一致；zipalign 通过；xposed 三件套在包内。
- 待真机确认：无岛左边距调大时间可居中；单/双岛大左边距不压岛不推岛；返回入口/点击区/震动/居中/下拉/岛点击正常。

## 1.2.5 无岛左边距真实右移 + 左区整体平移（2026-12-16）
- 用户反馈：1.2.4 无岛左边距拉 100dp 时钟仍在左上角未真实右移；静音图标（HyperHelper 左移至左区）与时间重合。材料截图 17514_1_4a2d.jpg + 视频 f7cc1d00（36.7s，1156×2510）。逐秒抽帧量化：无岛帧时钟墨迹 x=48–180px、静音图标 x=266–302px 固定不动；有岛帧时钟被两侧居中推右、静音不动故重叠。
- 根因（代码审查）：①偏移应用用 current-applied+target 算术，一旦外部模块把时钟 translationX 重置回基准、丢失我们的分量，算式恒等于基准、永不再移动（无岛常驻基准最易中招）；②只平移时钟、HyperHelper 左图标容器不动，两侧居中/大边距时必然重叠。
- 兼容 vs 移植评估：选兼容修复。HyperHelper 左图标容器与时钟同在 phone_status_bar_left_container 内（WORKLOG 早期核对），把同一平移分量施加到时钟全部兄弟容器（排除返回槽、排除过宽占位）即可整体移动，相对位置不变、不重叠；移植图标左移需重排 SystemUI 图标父子关系、与 HyperHelper 双份冲突，风险远高。兼容路线加诊断日志（left group siblings 类名/尺寸、marginState/margins/clockTx），真机若容器不在兄弟层，凭日志再评估移植。
- 修复：applyOffsetState 绝对基准（捕获外部基准，desired=baseline+offset；当前值回到基准且分量丢失时全量重加，外部增量则保留为新基准）；applyLeftGroup 时钟+兄弟容器同分量，成员变化时旧成员恢复、新成员即时跟随；岛净空钳制改用左区整体左右缘（静音不压岛）；返回槽排除、入口锚点独立；fail-open 恢复时钟+左区+右区+岛根。设置副标题同步「时钟与左侧图标整体」。
- 构建 assembleRelease 成功（3m15s，含 lintVital，离线，build-1.2.5.log）；aapt2 1.2.5/26 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.2.4 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.2.5.apk（2,574,965 字节，SHA256 caee85d6dd888bc03c7955a78cfa2f1f170e1eb2179a8a8b43ef75a5d0649057）。源码快照 snapshots/HyperTlovez-1.2.5-source-2026-12-16.tar.gz（不含 keystore/密码）。
- 待真机确认：无岛左边距 100dp 时钟真实右移可居中、静音图标跟随不重叠；单/双岛居中与边距正常、左区不压岛；返回/点击区/震动/下拉/岛点击正常；动画连贯；SystemUI 不崩。若静音仍不跟随，需 LSPosed 日志中 left group siblings 一行。

## 1.2.6 紧急修复 1.2.5 改废（2026-12-16）
- 用户反馈：1.2.5 无岛时间可右移，但其他功能全部错位、双岛移到屏幕外；单岛左边距怎么调都不生效。材料：视频 b12e2621（23.6s）+ 614edcb9（30.8s，设置页调无岛左边距100dp/岛展开双岛错位）+ LSPosed 日志 101928。日志最新 modules/verbose 无 HyperTlovez 行（缓冲轮转，诊断行未保留），以视频量化+代码 diff 为证据。
- 视频量化（1156宽）：多帧岛组 561–913/565–917 右移贴右区、电池贴屏缘 1110–1135；另有帧时钟回贴左缘而岛 328–828，两侧与岛位置互相矛盾。
- 根因：1.2.5 leftGroupSiblings 把时钟全部兄弟容器（宽≤45%屏宽）当左区成员，含岛占位/通知图标等容器；groupRight0-groupLeft0 被撑至数百 px，岛居中 minFinalLeft=clockMinLeft+groupWidth+gap+margin 把岛组整体推右出屏；两侧居中 shift 被 finalLeft-gap-groupRight0 钳制压死，故单岛左边距不生效；兄弟容器同分量平移再叠加错位。
- 教训：兄弟容器不可凭宽度猜测归属；无法确切识别 HyperHelper 左图标容器（类名/层级）前，绝不平移时钟以外的任何容器。左区整体方案废弃。
- 修复：ThreeIslandCenter/MainActivity 回退 1.2.4 快照，仅保留时钟绝对基准（applyClockOffset：基准捕获+分量丢失全量重加，外部增量保留新基准，setClock 重置基准），无兄弟平移、无 group 边缘计算。静音图标暂不跟随，待确切识别容器后再议。
- 构建 assembleRelease 成功（3m18s，含 lintVital，离线，build-1.2.6.log）；aapt2 1.2.6/27 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.2.4 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.2.6.apk（2,570,537 字节，SHA256 4ee8ce302581b676c2a2787969cf7b3a26af7275143846f9dfaaaa488144f0bf）。源码快照 snapshots/HyperTlovez-1.2.6-source-2026-12-16.tar.gz（不含 keystore/密码）。
- 待真机确认：无岛左边距100dp时钟真实右移居中；单岛/双岛/三岛边距真实生效、岛组居中不移出屏幕；返回/点击区/震动/下拉/岛点击/三状态切换正常；动画连贯；SystemUI 不崩。

## 1.2.7 有岛时隐藏隐私图标（2026-12-16）
- 用户方案：无岛显示静音等隐私图标，单岛/双岛隐藏；加开关「只隐藏状态栏，不隐藏控制中心」。更正左移来源为 HyperTweak（非 HyperHelper），源码 hypertweak-src 可查。
- 识别依据（源码确切）：LeftContainerHooker 在 phone_status_bar_left_container 内时钟后插入 LinearLayout，tag="hypertweak_left_container"，内含 StatusBarIconView 克隆（getSlot()，槽位 zen/volume/mute/alarm_clock/location/gps/hotspot/bluetooth/nfc/vpn/airplane/headset/wireless_headset/hypertweak_rotation_lock）。只在已捕获状态栏内按 tag 精确查找（时钟兄弟快路径+深度受限递归），找不到 fail-open 不隐藏。原生 privacy_area（相机/麦克风点）、时钟、返回入口、通知图标、信号电量不碰。注：HyperTweak 自身 islandShowing 时已 GONE 该容器，但超级岛 pill 场景未覆盖（用户真机仍重叠），故本功能按我们岛计数判定。
- 显隐：alpha 200ms 淡入淡出而非 visibility——HyperTweak 1.5s reconcile 与岛事件会重写 container.visibility，GONE 会闪回；container.alpha 仅 shade hand-over 完成时被复位 1，下个事件我们重申。保留布局占位，时钟/岛几何不跳。岛存在判定独立于居中开关：pills≥1 或展开或 bundle dataSize≥1+region，150ms 防抖（复用边距防抖时长）。
- 控制中心区分：状态栏容器与 CC header 行是不同 View。子开关开（默认）只淡状态栏容器，CC 不碰；关则 hook CC 三行类（ControlCenterStatusBarIcon/MiuiQSHeaderView/ControlCenterFakeStatusIcons，HyperTweak CC_ROW_CLASSES 核对）onAttachedToWindow 捕获行，按 getSlot 槽位集淡出同类图标，恢复时还原保存的 alpha。
- 设置：超级岛卡新增双开关（总开关默认开、只隐藏状态栏默认开，子开关随总开关置灰），注意事项文案写清；预览时钟旁静音铃铛随岛淡出；关于页功能行+介绍同步。Prefs 新键 hypertlovez_hide_privacy_with_island / hypertlovez_privacy_hide_status_bar_only，本地暂存/服务推送/远程读取三路齐全。
- 原有功能回归（用户强调不丢失）：与 1.2.6 快照 diff 仅 Prefs/ThreeIslandCenter/MainActivity 三文件且纯新增（删除行仅日志串与参数行改写）；StatusBarReturn/ReturnSlotView/Haptics/HookEntry 未改。返回/扩大点击区/震动、双岛三岛居中、岛两侧居中、三状态边距、底栏关于页逻辑原样；fail() 与 restoreImmediate 均恢复隐私图标 alpha。
- 构建 assembleRelease 成功（2m33s，含 lintVital，离线，build-1.2.7.log）；aapt2 1.2.7/28 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.2.6 逐字一致；zipalign 通过；xposed 三件套在包内；dex 含两新偏好键与容器 tag。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.2.7.apk（2,585,749 字节，SHA256 86828ee5c2720a48a17b4fb76dbc67e604ffcd63933d170badce22510b8fb2b6）。源码快照 snapshots/HyperTlovez-1.2.7-source-2026-12-16.tar.gz（不含 keystore/密码）。
- 待真机确认：无岛静音显示、单岛/双岛淡出不重叠、没岛恢复；只隐藏状态栏开时下拉控制中心顶部图标仍显示，关时一起隐藏；边距/居中/返回/点击区/震动/下拉/岛点击/底栏关于页正常；日志 privacy hide container found 一行；SystemUI 不崩。

## 1.2.8 修复隐私图标隐藏只一瞬间生效（2026-12-16）
- 用户反馈：1.2.7 有岛隐藏隐私图标只有一瞬间生效，下一秒又显示。材料视频 ba2e6d7f（16.4s）+ LSPosed 日志 105434（无 verbose/modules 日志文件，仅 full/dmesg，privacy hide 诊断行未保留）。
- 根因（HyperTweak 源码确切）：LeftContainerHooker reconcileTick 每 1500ms -> reconcileAll -> applyHandoverGuarded(panelProgress=0) -> restoreHandover() 把 leftContainer.alpha 复位 1（及 clones alpha=1）。我方 updatePrivacyHide 只在 onFrame 调用，帧循环 settled 后停止，无事件重申，故约 1s 后图标闪回。另 animatePrivacyAlpha 结束未清 privacyAnimator 引用，alpha 重申检查被旧引用挡住。
- 修复：容器挂 OnPreDrawListener 守卫，有岛目标 alpha=0 且无动画时绘制前纠正 alpha=0（复位帧不闪现），事件驱动无轮询；10s 内纠正 >60 次熔断停守卫 fail-open；首次纠正打日志 privacy hide guard re-asserted。控制中心隐藏图标同守卫、恢复时摘除。动画 end/cancel 清引用。无岛目标 alpha=1 守卫不干预，恢复显示与控制中心开关逻辑不变。
- 原有功能回归：仅改 ThreeIslandCenter 隐私隐藏段+版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry/MainActivity/Prefs 未改，返回/点击区/震动/岛居中/两侧居中/三状态边距/底栏关于页逻辑原样；restore/fail 摘守卫恢复 alpha。
- 构建 assembleRelease 成功（2m42s，含 lintVital，离线，build-1.2.8.log）；aapt2 1.2.8/29 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.2.7 一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.2.8.apk（2,589,069 字节，SHA256 bdf28e4226ec96769694568301801fad79d8873c443841ffdd914aefabb6626d）。源码快照 snapshots/HyperTlovez-1.2.8-source-2026-12-16.tar.gz（核对不含 keystore/密码）。
- 待真机确认：有岛静音持续隐藏不闪回（等 >5s）、无岛恢复显示、控制中心开关两态、边距/居中/返回/点击区/震动/下拉/岛点击正常、SystemUI 不崩。

## 1.2.9 隐私图标持续隐藏防闪：源头拦截 setAlpha（2026-12-16）
- 用户反馈：1.2.8 方向对，但 HyperTweak 每次复位我方重申隐藏，导致一直闪；问如何有岛一直保持隐藏。材料视频 419953e0（有岛多数隐藏，复位瞬间闪现如 3.2s/11.7s 与时钟重叠）。
- 方案评估：①事后纠正（1.2.8 pre-draw）复位落点在 pre-draw 之后/观察者失效时仍闪一帧，淘汰为主机制；②hook HyperTweak LeftContainerHooker.restoreHandover/reconcile——其类在 SystemUI 进程但类名/方法随版本混淆变化、耦合重，且 reconcile 还承担图标同步，拦截可能扰动其状态，淘汰；③visibility GONE+守卫——HyperTweak 重写 visibility 且 isShown 参与 hand-over 判定，风险高，淘汰；④hook View.setAlpha 按 tag 精确过滤改写参数——复位值不落地、无闪、无状态扰动，选此。libxposed Chain.proceed(array) 改写参数（HyperTweak BooleanArgumentOverride/GlassMaterialHooker 同法核对）。
- 实现：ThreeIslandCenter 新增 hookPrivacyAlphaLock。快路径锁关时一次 volatile 读放行；锁定时仅 tag=hypertweak_left_container 容器与控制中心已隐藏图标（identity 集）被改写，其余 SystemUI 视图不碰。外部写入高于当前动画上限 privacyAnimatedAlpha 时钳到上限（淡出中上限随动画下降、settled 后 0）；我方写入 setPrivacyAlpha 自写标志放行，淡入淡出照常；无岛/恢复先解锁再淡入，不被拦截。控制中心开关不变：只隐藏状态栏开时 CC 不入锁集，关时 CC 图标入 identity 锁集同拦截、恢复先清锁集再还原 alpha。不 hook visibility。1.2.8 pre-draw 守卫保留兜底（拦截生效后不再触发纠正）。首次拦截打日志 privacy hide alpha reset intercepted。fail/restore 解锁恢复 alpha，fail-open。
- 原有功能回归：仅改 ThreeIslandCenter 隐私段+版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry/MainActivity/Prefs 未改，返回/扩大点击区/震动、双岛三岛居中、岛两侧居中、三状态边距、底栏关于页逻辑原样。
- 构建 assembleRelease 成功（2m48s，含 lintVital，离线，build-1.2.9.log）；aapt2 1.2.9/30 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.2.8 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.2.9.apk（2,590,925 字节，SHA256 c86c5a82964bb3befbf04e3fa4742dac85eaade901170baa78a81fd49819e25f）。源码快照 snapshots/HyperTlovez-1.2.9-source-2026-12-16.tar.gz（不含 keystore/密码）。
- 待真机确认：有岛静音持续隐藏不闪（等 >10s 跨多次复位）、无岛恢复显示、控制中心开关两态、边距/居中/返回/点击区/震动/下拉/岛点击正常、SystemUI 不崩；日志 privacy hide alpha reset intercepted 一行。

## 1.3.0 三岛左小岛漏避让修复（HyperIsland 作者芥子/1812z 反馈，2026-12-16）
- 作者判断核实属实：collectSnapshot 过滤 Hidden/None/Idle；computeTargets 扫到 ≥2 pill 直接用 pill 边界，extra_back_island_region 仅 pill<2 fallback；snapshot.expanded 直接 return baseline。左岛队列投影可见但原生 Hidden 时 n=2（大岛+右小岛），时钟按大岛左缘避让。
- 修复：computeTargets 始终合并 Region——pill 边界减 appliedRootOffset 得原生坐标，Region 按原生屏幕坐标（旧 fallback +offset 再 -offset 等价原样）union；合理性校验（宽度/顶底/屏幕范围）+ 与计数岛组重叠或邻近 160dp 防旧占位；仅 dataSize≥2 或 pill≥2 时合并。收岛 dataSize<2、根窗口更换/分离清 lastRegionRect。展开态：有紧凑 pill 时不回默认，islandCentering 关（不移展开岛）、时钟走 side-center/squeeze 按合并左缘避让、右侧回基线；无紧凑 pill 仍 baseline。边距状态展开时按实际 pill 数（原强制 NONE）。
- 日志：three island 行新增 regionLeft/merged/mergedLeft/mergedRight，配合 n=/exp= 定责（n=2 时 regionLeft 是否覆盖左岛、mergedLeft 是否等于 regionLeft）。
- 共存回归：仅改 ThreeIslandCenter 岛几何段+版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry/MainActivity/Prefs 未改。返回/点击区/震动、双岛三岛居中、岛两侧居中、三状态边距、有岛隐藏隐私图标（alpha 锁）、控制中心开关、底栏关于页逻辑原样；fail-open 不变。
- 构建 assembleRelease 成功（2m30s，离线，build-1.3.0.log，JAVA_HOME=jdk17-ipv4、GRADLE_USER_HOME=hypertweak-build/gradle-home）；aapt2 1.3.0/32 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.2.9 逐字一致。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.0.apk（2,591,905 字节，SHA256 66e481dce2c15fea87753f80f2396236b0ad5378abbe5b690d342d6b2db79e4e）。源码快照 snapshots/HyperTlovez-1.3.0-source-2026-12-16.tar.gz（核对不含 keystore/密码）。
- 待真机确认：三岛左小岛出现时钟按左小岛左缘避让不重叠；展开大岛时左小岛在时钟继续避让；收岛/换窗口时钟恢复不被旧占位推住；双岛居中/两侧居中/三状态边距/隐私隐藏不闪/返回点击区震动/控制中心开关正常；日志 n=2 regionLeft/mergedLeft 对齐回传作者。

## 1.3.1 三岛滑动抖动修复（2026-12-16）
- 用户反馈：1.3.0 三岛只一瞬间出现马上回去，滑动切换时钟与岛重叠/跳动。材料视频 414ba916 + LSPosed 日志 192211（full.log 5373 行 three island，19:21:22-19:22:16）。
- 日志定责：Region 已覆盖左岛——dataSize=3 时 regionLeft=267/295、mergedLeft 与 regionLeft 一致、targetClock=-9/13 稳定，1.3.0 合并生效，我方已用上 Region（回传芥子：占位发布无问题）。抖动根因在我方计数：19:21:32.479 滑动时 n=3 状态 [Deleted, SmallIsland, BigIsland]，Deleted 过渡药丸边界膨胀 merged=152-1003（region 369-875），targetRoot -44→+77→-44、targetClock 跳 -23，约 50-100ms 后 Deleted 消失目标弹回；19:21:36.154 dataSize=1 同样 [Deleted, BigIsland] merged=153-1002 targetRoot=72。另 n 在 1↔2 间数十 ms 抖动（19:21:23.926-24.009、32.523-32.818）。
- 修复：isHiddenState 增 Deleted/Deleting/Removed/Dismissed 不计数；collectSnapshot 剔除超出 Region 48dp 以上的几何离群药丸（Region 合并仍覆盖真左缘）；computeTargets 400ms 几何保持——bundle 仍报多岛（dataSize>=2+Region）而计数抖到 <2 时保持上一多岛目标，dataSize<2/展开/关开关立即释放，收岛不拖沓。
- 共存回归：仅改 ThreeIslandCenter 岛几何段+版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry/MainActivity/Prefs 未改。返回/点击区/震动、双岛三岛居中、岛两侧居中、三状态边距、有岛隐藏隐私图标 alpha 锁、控制中心开关、底栏关于页逻辑原样；fail-open 不变。
- 构建 assembleRelease 成功（2m47s，离线，build-1.3.1.log）；aapt2 1.3.1/33 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.0 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.1.apk（2,593,369 字节，SHA256 c2fc60af8b9b02054a03ff9b31bcb0cc4bac86682e08897efe3d0aeb9fafd641）。源码快照 snapshots/HyperTlovez-1.3.1-source-2026-12-16.tar.gz（不含 keystore/密码）。
- 待真机确认：三岛滑动切换持续显示不闪回、时钟不被压不跳；展开/收岛恢复；双岛居中/两侧居中/三状态边距/隐私隐藏不闪/返回点击区震动/控制中心开关正常；日志不再出现 Deleted 计入 n、targetRoot 不再 +77 量级跳变。

## 1.3.2 三岛居中保留：窗口平移同步触摸区（2026-12-16）
- 用户反馈：1.3.1 真机仍无法正常显示三岛，滑动时岛组左扩压住时钟（19:31 被盖），三岛样式调不出/一闪回去；明确反对三岛不平移（就不居中了），要求优先保留三岛居中找同步触摸区平移。
- 根因：居中用岛根 translationX 只移绘制，岛窗口输入区仍在原生坐标，视觉/触摸错位=已应用偏移（1.1.2-1.1.6 已证）；HyperIsland 三岛揭示依赖窗口本地 getX 命中+原生 SwipeLeft/Right+SwipeEventCoordinator，错位下滑动命中/阈值全错。1.1.3/1.1.5 写 LayoutParams.x 但窗口宽 MATCH_PARENT，x 被布局忽略岛根本未动；其三岛能调出恰因岛在原生位置。时钟被压：避让只按最终岛缘算，根偏移动画途中实际岛缘更靠左/右。
- 修复：①居中改移岛窗口本身——显式宽度=显示宽+gravity 水平 LEFT（保留垂直分量）+LayoutParams.x 自有分量，绘制/输入区/本地坐标一起移动，本地命中保持原生坐标；基线 x/gravity/width 捕获、offset 0 精确恢复，整数像素量化、参数漂移（插件重置）时重申，updateViewLayout 失败回退 translationX 并日志。②岛窗口 dispatchTouchEvent 纯观察触摸保持：DOWN 冻结目标于已应用偏移、手势期窗口不动，UP/CANCEL 释放平滑居中，10s 超时兜底，绝不改事件。③时钟/右区避让改用动画途中实际岛缘与最终岛缘的最差值（avoidLeft/Right），防左扩压时钟。④desiredRoot 钳制 ±20% 屏宽防边界数学发散（1.1.3 教训）。日志新增 windowOffset/touch 与 window move/touch hold 行。
- 共存回归：与 1.3.1 快照 diff 仅 ThreeIslandCenter 岛几何/平移段+版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry/MainActivity/Prefs 未改。返回/扩大点击区/震动、双岛居中、岛两侧居中、三状态边距、有岛隐藏隐私图标 alpha 锁、控制中心开关、底栏关于页逻辑原样；fail-open 不变（窗口移动失败回退旧平移）。
- 构建 assembleRelease 成功（2m48s，离线，build-1.3.2.log）；aapt2 1.3.2/34 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.1 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.2.apk（2,596,945 字节，SHA256 c57bdd626a30865c7214b1f78a5156a4dd0c423e2f6017db8aafa27e1f3bbcd2）。源码快照 snapshots/HyperTlovez-1.3.2-source-2026-12-16.tar.gz（核对不含 keystore/密码）。
- 待真机确认：三岛样式滑动可调出且持续显示、岛组居中（中心≈屏心）、时钟不被压不跳；双岛居中/两侧居中/三状态边距/隐私隐藏不闪/返回点击区震动/控制中心开关正常；展开/收岛恢复无残留偏移；日志 window move 一行、滑动时 touch hold down、targetRoot 稳定不发散、windowOffset 与 targetRoot 一致。若仍调不出，需 LSPosed 日志 three island/touch hold/window move 行回传芥子。

## 1.3.3 预测动画（2026-12-16）
- 芥子建议：岛往左动，状态栏组件也一起往同方向弹一下；不只是布局动了组件才动；三岛宽度不变时再怎么滑动状态栏内容都不会弹。用户确认加预测动画，基于 1.3.2（真机确认差不多都可以）构建。
- 实现：复用 1.3.2 岛窗口 dispatchTouchEvent 纯观察（抽 onIslandTouchObserved，runCatching 隔离），MOVE 按滑动距离+平滑速度算 drive，tanh 软钳制到强度幅度（Prefs 新键 hypertlovez_predictive_animation 默认开 / hypertlovez_predictive_strength_dp 默认 6dp、0-12dp）；仅有岛时 engage（dataSize>=1 或边距状态非无岛或隐私岛存在）。弹簧积分（刚度 260、阻尼 17.6，子步进）松手回弹、精确归零。
- 共存记账：appliedClock/Right 仍为写入总量（基础+预测，几何原生恢复减法精确）；新增 baseClock/Right 基础平滑状态，computeTargets 触摸冻结返回基础偏移，预测分量只在 onFrame 写入时叠加，岛窗口平移/居中/边距/两侧居中/避让目标不感知预测；settled 含预测未停，restoreImmediate/fail 清预测与基础。绝不改触摸事件。设置页超级岛卡新增开关+强度滑杆（本地暂存/服务推送/远程读取三路），预览演示回弹，关于页功能行+介绍同步。
- 共存回归：与 1.3.2 快照 diff 仅 Prefs/ThreeIslandCenter/MainActivity+版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry 未改。返回/扩大点击区/震动、双岛三岛居中滑动、两侧居中、三状态边距、隐私隐藏 alpha 锁、控制中心开关、底栏关于页逻辑原样；fail-open 不变。
- 构建 assembleRelease 成功（2m34s，离线含 lintVital，build-1.3.3.log，Gradle 9.8.1/JDK17）；aapt2 1.3.3/35 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.2 逐字一致；zipalign 通过；xposed 三件套在包内；dex 含两新偏好键。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.3.apk（2,605,097 字节，SHA256 e5f827637203e9f5b0e442ff3c665c505c611a33bd74da229440882bbee32cfb）。源码快照 snapshots/HyperTlovez-1.3.3-source-2026-12-16.tar.gz（核对不含 keystore/密码）。
- 待真机确认：三岛滑动时钟/右区同向轻弹、松手回弹归零无残留；强度 0/6/12 与开关关即时生效；三岛滑动调出/居中不被破坏；双岛/两侧居中/三状态边距/隐私隐藏不闪/返回点击区震动/控制中心开关/底栏关于页正常；日志 predictive= 随滑动变化、松手回 0。

## 1.3.4 预测动画真机不生效修复（2026-12-16）
- 用户反馈：1.3.3 三岛左右滑动，时钟与电池组件根本不随方向回弹；设置截图确认开关开、强度 6dp 默认。材料视频 4467fccb + LSPosed 日志 211101。
- 日志定责：full.log 21:10:00–21:11:07 共 7709 行 three island，全部 touch=false、predictive=0/0，touch hold down 零条——触摸观察从未收到 DOWN/MOVE。根因：1.3.3 hookIslandTouchHold 用 DynamicIslandWindowView.getDeclaredMethod("dispatchTouchEvent")，该类若未自声明重写则抛 NoSuchMethodException、installFeature 整项 HOOK_SKIPPED（1.3.2 触摸保持同样静默缺席，靠窗口平移本身工作）；或滑动触摸走内容视图/状态栏窗口未被观察。次因：驱动归一化 42dp/1800dp·s⁻¹ + 弹簧 ω≈16，正常短滑动（15–25dp、~100ms）目标仅 2–3dp 且弹簧只到一半，肉眼不可见。
- 修复：①多路触摸观察——岛窗口根 DynamicIslandWindowView、岛内容 DynamicIslandContentView、状态栏 MiuiPhoneStatusBarView 三处，沿类层次解析最近声明 dispatchTouchEvent（共享父类 View/ViewGroup 方法按精确类名过滤，其余 SystemUI 视图不观察），每处打 predictive touch observe 日志注明解析到哪层；同一 MotionEvent 多级分发（根→内容）按 downTime/eventTime/action 去重；坐标统一 rawX/getRawX（各视图本地坐标不同会污染距离/速度）；状态栏触摸仅岛组 bounds+28dp 内 engage，防下拉通知栏误弹；岛根/内容触摸不依赖 dataSize 判定 engage。②驱动增强：14dp 行程/700dp·s⁻¹ 速度 tanh 饱和，弹簧刚度 260→900、阻尼 17.6→42（ω≈30、ζ≈0.7，子步 4ms），默认强度 6→8dp（已保存 6dp 亦可见）；左右滑同向跟随、松手回弹精确归零。③帧循环 predictiveActive 时强制续帧，不被 MAX_LOOP 停帧吞掉。④日志：touch hold down 带 src/开关/强度/dataSize，predictive drive 节流 120ms 打 dx/vel/target/offset/max。
- 共存回归：仅改 ThreeIslandCenter 触摸观察/预测段+Prefs 默认强度+版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry/MainActivity 未改。返回/扩大点击区/震动、双岛三岛居中滑动（窗口平移同步触摸区）、两侧居中、三状态边距、隐私隐藏 alpha 锁、控制中心开关、底栏关于页逻辑原样；绝不修改/消费触摸事件，观察 runCatching 隔离，fail-open 不变。
- 构建 assembleRelease 成功（2m40s，离线含 lintVital，build-1.3.4.log，Gradle 9.8.1/JDK17）；aapt2 1.3.4/36 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.3 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.4.apk（2,607,533 字节，SHA256 d1ea845bc823a0fdb1b3763746ae39b1873dc09e082cb9b95dfd3cd3096dfa7c）。源码快照 snapshots/HyperTlovez-1.3.4-source-2026-12-16.tar.gz（不含 keystore/密码）。
- 待真机确认：三岛/单岛左右滑动时钟与电池同向跟随回弹、松手回弹归零无残留，幅度肉眼可见；强度 0/6/12 与开关关即时生效；三岛滑动调出/居中不被破坏；双岛/两侧居中/三状态边距/隐私隐藏不闪/返回点击区震动/控制中心开关/底栏关于页正常；下拉通知栏不误弹；日志 predictive touch observe 三行、touch hold down src=、predictive drive target 非零、松手 predictive 回 0。

## 1.3.5 预测动画换信号源：插件 classloader 触摸 hook（2026-12-16）
- 用户反馈：1.3.4 真机滑动三岛，时钟与电池组件仍不会动。材料视频 331b1fdf（14.86s，21:18 三岛左右滑动切换侧岛内容）+ LSPosed 日志 211946。
- 日志定责：full.log 中 HyperTlovez 行 21:18:48.570–21:19:51.749 共 7254 行（7252 行 three island + 2 行 return），全部 touch=false、predictive=0/0；predictive touch observe / touch hold down / predictive drive 零条；同期 n=1、dataSize=1、merged=Rect(401,31-754,131) 全程不变，targetClock=98（左边距 37dp）targetRight=-94/-95。安装记录 21:16:10、SystemUI 重启 21:16:30，install/HOOK 日志已被日志环形缓冲冲掉不可见。
- 根因：miui.systemui.dynamicisland.* 在超级岛插件 classloader，install 传入的 SystemUI 包 classloader Class.forName 解析不到岛根/岛内容类，1.3.4 三路观察实际只装上 MiuiPhoneStatusBarView 一路；岛触摸投递给岛窗口，不经过状态栏视图，故零事件。1.3.4 假设「岛根未重写 dispatchTouchEvent」不成立：对照 HyperIsland 公开源码 NativeIslandContract，DynamicIslandWindowView 自声明 dispatchTouchEvent 且其 TouchRoutingBinder 正 hook 它（默认优先级、before 不短路）。岛几何/状态亦非信号：三岛样式滑动时侧岛为 Hidden 态投影，n/dataSize/merged 不变，只换内容。
- 修复：ensureIslandTouchHooks(root) 在岛根捕获时（ensureRootListeners）用岛根自带插件 classloader hook，每类一次：①岛根类 dispatchTouchEvent（沿层次解析、精确类名过滤）主信号喂 onIslandTouchObserved；②DynamicIslandTouchInteractor.onTouchEvent(MotionEvent,String) 备份同喂（事件去重）；③SwipeEventCoordinator.handleSwipe(float,float,boolean,ArrayList) 方向脉冲备份（触摸活跃时不介入，220ms 后释放，参数打 predictive swipe signal 日志待真机核对单位）。结果打 predictive island touch hooks 一行（dispatchVia/interactor/swipe）。绝不修改/消费触摸事件，fail-open 不变。
- 共存回归：仅改 ThreeIslandCenter 触摸观察段+版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry/MainActivity/Prefs 未改。返回/扩大点击区/震动、双岛三岛居中滑动（窗口平移同步触摸区）、两侧居中、三状态边距、隐私隐藏 alpha 锁、控制中心开关、底栏关于页逻辑原样；预测分量记账（base+predictive 写入总量）不变。
- 构建 assembleRelease 成功（2m49s，离线含 lintVital，build-1.3.5.log，Gradle 9.8.1/JDK17）；aapt2 1.3.5/37 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.4 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.5.apk（2,612,593 字节，SHA256 e6d33d7bf26bc0b3201074730c9e050639280219d49e289a056dbf2f930efae3）。源码快照 snapshots/HyperTlovez-1.3.5-source-2026-12-16.tar.gz（不含 keystore/密码）。
- 待真机确认：三岛/单岛左右滑动时钟与电池同向跟弹、松手回弹归零、幅度肉眼可见；日志 predictive island touch hooks 三路结果、touch hold down src=、predictive drive target 非零（或 predictive swipe signal 参数）；强度/开关即时生效；三岛滑动调出/居中不被破坏；下拉通知栏不误弹；双岛/两侧居中/边距/隐私隐藏/返回/控制中心回归。

## 1.3.6 显示完整包名开关（2026-12-16）
- 用户反馈：有人想要返回入口显示完整软件名。状态栏返回卡新增开关「显示完整包名」（用户命名），默认关；开启显示完整软件名不截断，关闭保持原有逻辑（长名 3 字+…）。本版只做开关功能，界面美化下一版再做（用户明确不要混在一起）。
- 实现：Prefs 新键 hypertlovez_show_full_label（本地暂存/服务推送/远程读取三路齐全）；StatusBarReturn.displayLabel 按开关取完整名/截断名，设置变化时已显示的入口即时重显新标签。完整名布局：入口视觉上限 56→132dp、取消 ellipsize，超宽时字号微缩至刚好放下（下限基础字号 60%）；槽位宽度随视觉宽动态调整（下限原 84dp 点击区）且始终等量负边距抵消，布局净空间为零、时钟不横移；ThreeIslandCenter 岛避让读 visualWidthPx 实际视觉宽，长名时岛组自动让位不重叠。设置页预览入口同步演示「腾讯会议」完整 vs「腾讯会…」截断；关于页功能行同步。
- 共存回归：与 1.3.5 快照 diff 仅 Prefs/StatusBarReturn/ReturnSlotView/MainActivity+版本号；ThreeIslandCenter/Haptics/HookEntry 未改。返回/扩大点击区/震动、双岛三岛居中滑动、预测动画、两侧居中、三状态边距、隐私隐藏 alpha 锁、控制中心开关、底栏关于页逻辑原样；fail-open 不变。
- 构建 assembleRelease 成功（2m38s，离线含 lintVital，build-1.3.6.log，Gradle 9.8.1/JDK17）；aapt2 1.3.6/38 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.5 逐字一致；zipalign 通过；xposed 三件套在包内；dex 含新偏好键。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.6.apk（2,616,149 字节，SHA256 18e1f55d9c42d76b62ca955c68e92d5dda780a17cf51d334d05cc802f95bc992）。源码快照 snapshots/HyperTlovez-1.3.6-source-2026-12-16.tar.gz（不含 keystore/密码）。
- 待真机确认：开关开长名应用（如腾讯会议）入口完整显示不截断、过长名字字号微缩不挤时钟/岛；开关关恢复 3 字+…；入口已显示时拨开关即时变化；点击区/震动/返回、三岛居中滑动、预测动画、两侧居中、边距、隐私隐藏、控制中心开关、底栏关于页正常；预览同步切换。

## 1.3.7 界面美化分类 + 关于页链接（纯 UI，2026-12-16）
- 用户要求：首页功能太多，按类归类；实时预览不能丢（首页顶部保留、随设置实时变化，子页改设置回首页同步）；关于页加酷安作者页与 GitHub 仓库可点击跳转。
- UI 结构：首页 = 大标题 + 实时预览（顶部常驻）+「功能分类」卡四入口（彩色图标色块+标题+实时状态摘要+箭头）+ 模块状态 + 避免双入口 + 页脚。分类：状态栏返回（总开关/完整包名/大小/位移/震动）、超级岛（双岛三岛居中/岛两侧居中/预测动画+强度）、边距布局（无岛/单岛/双岛+三状态左右边距）、隐私图标（有岛隐藏/只隐藏状态栏）。点入口进子页（‹首页返回行+大标题+副标题+预览+设置卡），系统返回键与底栏重 tap 首页均可回分类首页；页面淡入横移过渡，深浅模式重建保持所在子页。
- 预览不丢：同一 PreviewView 实例，首页顶部常驻；进子页时移动到子页预览槽实时调参，回首页移回，状态本就同步（applyValues/各控件回调不变）。分类摘要随 applyValues 与每次 save 刷新（返回开/关+入口%+完整包名/长名省略；居中/两侧/预测强度；三状态边距左右值；隐私隐藏范围）。
- 关于页新增「链接」卡：酷安作者页 https://www.coolapk.com/u/42379352 、GitHub 仓库 https://github.com/jiejiejay21/HyperTlovez ，点按 ACTION_VIEW 浏览器打开（runCatching 兜底）。液态玻璃悬浮底栏、关于页其余内容不变。卡片圆角 16→18dp，分类分隔线内缩对齐图标。
- 共存回归（纯 UI）：与 1.3.6 diff 仅 ui/MainActivity.kt + 版本号；hook 全部文件（StatusBarReturn/ReturnSlotView/ThreeIslandCenter/Haptics/HookEntry/Prefs）未改，偏好键/默认值/即时生效/本地暂存与远程推送逻辑未动，控件构造与 wireControls 回调原样（仅父容器从首页改为对应子页、隐私/边距从超级岛卡拆为独立卡）。返回/点击区/震动/完整包名、三岛居中滑动、预测动画、两侧居中、边距、隐私隐藏、控制中心开关逻辑零改动。
- 构建 assembleRelease 成功（2m20s，离线含 lintVital，build-1.3.7.log，Gradle 9.8.1/JDK17）；aapt2 1.3.7/39 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.6 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.7.apk（2,628,213 字节，SHA256 7363377b2d69009f25763e78cdb99da3127fd63e95322e5b7c44157aac772dcb）。源码快照 snapshots/HyperTlovez-1.3.7-source-2026-12-16.tar.gz（23 文件，核对不含 keystore/密码）。
- 待真机确认：首页预览常驻、四分类入口摘要准确、点进子页预览跟随且调参实时变化、回首页预览与摘要同步；系统返回键/底栏重 tap 首页回分类首页；关于页两链接点按浏览器打开；深浅模式切换停留在当前子页；各开关滑杆即时生效与原有功能（返回/三岛/预测/边距/隐私）正常。

## 1.3.8 关于页链接移到开发者卡 + 硬编码防改（纯 UI，2026-12-16）
- 用户要求：酷安主页与 GitHub 项目链接都放在关于页开发者卡那里，一定要醒目，并且让别人不能修改的那种（原 1.3.7 链接卡在页面底部）。
- 实现：开发者卡（杰Jay/小八）下方新增两行醒目链接（彩色图标色块「酷」绿/「GH」黑白 + 加粗标题「酷安主页」/「GitHub 项目」+ 蓝色地址 + ↗ 箭头，整行可点 ACTION_VIEW 跳转）；页面底部旧「链接」卡移除避免重复。链接硬编码为 AuthorLinks 常量（分段拼接 + hashCode 校验和，打开前校验、校验失败拒绝打开），不读偏好/远程配置，设置里无任何可改入口。诚实边界：有源码者仍可改后重编，但签名证书不同、无法覆盖安装官方包。
- 共存回归（纯 UI）：与 1.3.7 快照 diff 仅 ui/MainActivity.kt + 版本号；hook 全部文件（StatusBarReturn/ReturnSlotView/ThreeIslandCenter/Haptics/HookEntry/Prefs）未改，偏好键/默认值/即时生效逻辑未动，首页预览/四分类/子页/液态玻璃底栏不变。返回/点击区/震动/完整包名、三岛居中滑动、预测动画、两侧居中、边距、隐私隐藏、控制中心开关逻辑零改动。
- 构建 assembleRelease 成功（2m47s，离线含 lintVital，build-1.3.8.log，Gradle 9.8.1/JDK17）；aapt2 1.3.8/40 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.7 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.8.apk（2,630,245 字节，SHA256 beadfdcfd2c707ccda5aded5b86229de2d6a0b3beb15e1daf223eb4eac132905）。源码快照 snapshots/HyperTlovez-1.3.8-source-2026-12-16.tar.gz（23 文件，核对不含 keystore/密码）。
- 待真机确认：关于页开发者卡下两链接醒目、点按分别跳酷安主页/GitHub 项目；页面底部无重复链接卡；深浅模式图标色块正常；首页预览/分类/底栏与原有功能正常。

## 1.3.9 重启系统界面按钮（root，仅 SystemUI，2026-12-16）
- 用户要求：自己加调 root 重启系统界面的功能，不用去其他软件；作用域严格理清，只能重启系统界面，绝不能硬重启手机。
- 实现：首页「模块状态/避免双入口」下方新增「工具」卡，「重启系统界面」整行可点；点击二次确认弹窗（说明只重启状态栏/系统界面、不重启手机、需 root 授权、短暂黑屏几秒恢复）。确认后后台线程 su 执行 `pid=$(pidof com.android.systemui); [ -n "$pid" ] && kill $pid`——只解析并 kill com.android.systemui 这一个进程的 pid，SystemUI 自行重生；全源码无 reboot/powerctl 等重启手机命令（grep 核对，仅注释提及）。10s 等待超时/无 root/拒绝授权均 Toast 友好提示不崩溃；执行中与结果均有 Toast。
- 共存回归：与 1.3.8 快照 diff 仅 ui/MainActivity.kt + 版本号；hook 全部文件（StatusBarReturn/ReturnSlotView/ThreeIslandCenter/Haptics/HookEntry/Prefs）未改，偏好键/默认值/即时生效逻辑未动，首页预览/四分类/子页/液态玻璃底栏/关于页链接不变。返回/点击区/震动/完整包名、三岛居中滑动、预测动画、两侧居中、边距、隐私隐藏、控制中心开关逻辑零改动。
- 构建 assembleRelease 成功（2m46s，离线含 lintVital，build-1.3.9.log，Gradle 9.8.1/JDK17）；aapt2 1.3.9/41 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.8 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.3.9.apk（2,634,081 字节，SHA256 065f80ddc86c56e2d45f84980ab82c2905321cc99b909de891be3b6de214bc76）。源码快照 snapshots/HyperTlovez-1.3.9-source-2026-12-16.tar.gz（23 文件，核对不含 keystore/密码）。
- 待真机确认：首页工具卡点「重启系统界面」弹二次确认；确认后弹 root 授权、授权后状态栏/系统界面短暂黑屏几秒恢复、手机不重启；拒绝授权有友好提示不崩溃；原有功能正常。

## 1.4.0 外观/主题系统（2026-12-16）
- 需求：参考番茄下载器截图与 miuix/COUI 链接（suqi8/coui、ChuxinNeko/flutter_miuix、limczhh/miuix-skill），加主题：深浅色模式、液态玻璃底栏、主题样式。参考 APK base_5_8z4w.apk（com.caspion.tomato 1.7.3）仅解包核对思路：其为 miuix/COUI Compose 实现，玻璃含 backdrop blur/edge/refract 等参数；未抄代码/资产/图标，未引入依赖，全部自有 View 实现。COUI 链接 browser.open 失败未重试，另两链接已读（miuix HyperOS 风格、OS4 玻璃材质/底栏/下拉弹窗）。
- 实现：首页第五类「外观 / 主题」子页（预览跟随）；深浅色下拉行（跟随系统/浅色/深色）+ PopupWindow 浮动勾选菜单（选中强调色+✓+浅底）；液态玻璃底栏开关（开：原 backdrop 模糊采样+饱和 1.35 提升+半透明渐变+高光边；关：不透明卡片底+发丝分隔线、无采样）；主题样式下拉（默认/HyperOS 3/HyperOS 4/ColorOS 17）。Palette 扩展 style 维度：默认保持原 iOS 观感（圆角18/绿开关/蓝药丸白字）；HyperOS 3 圆角16/MIUI 蓝开关；HyperOS 4 圆角24/蓝开关/浅灰指示药丸+蓝选中字（同截图）；ColorOS 17 圆角20/青绿强调与开关/浅绿药丸。分区标签蓝灰色随主题。
- 偏好：ui_dark_mode/ui_liquid_glass/ui_theme_style 只存 localPrefs（hook 不读），即时生效；深浅/主题切换 rebuildUiPreservingPage 保持 tab/子页/滚动；系统深浅变化同路径。液态玻璃开关即时改底栏不重建。
- 共存回归：与 1.3.9 快照 diff 仅 ui/MainActivity.kt + 版本号；hook 全部文件未改，远程偏好键/默认值/即时生效未动；实时预览、四分类、关于页开发者卡链接、重启系统界面按钮保留。
- 构建：JAVA_HOME=jdk17-ipv4、GRADLE_USER_HOME=hypertweak-build/gradle-home，assembleRelease 成功 2m50s（build-1.4.0.log，含 lintVital；注：默认 jdk17/默认 gradle home 时 daemon dispatch Broken pipe，与源码无关）。aapt2 1.4.0/42 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.3.9 逐字一致；zipalign 通过；xposed 三件套在包内；dex 含 ui_* 三键。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.4.0.apk（2,645,949 字节，SHA256 3b77d6222e738d81a2d108d715ebe3f5196df902dfb8cf4ff576c590ba484fd5）。源码快照 snapshots/HyperTlovez-1.4.0-source-2026-12-16.tar.gz（23 文件，核对不含 keystore/密码）。
- 待真机确认：外观子页三项下拉/开关即时生效且停留本页；四主题切换圆角/开关色/底栏药丸差异可见；液态玻璃关为不透明底栏、开透出滚动模糊；深色/浅色/跟随系统正确；预览/四分类/关于链接/重启系统界面/原有功能正常。

## 1.4.1 真液态玻璃底栏（2026-12-16）
- 用户对比视频：番茄下载器滑动底栏是液态效果（指示药丸滑动形变/折射扭曲背景），我们 1.4.0 只是高斯模糊+高光，不是真液态。要求认真读三 skill 链接并分析番茄下载器，自己实现真液态，禁抄代码资产图标。
- 分析：三 skill 已读（suqi8/coui 本次克隆成功读 SKILL/components；limczhh glass-and-blur；flutter_miuix 110_os4）。要点：玻璃必须采样不含自身的背景子树、GlassNavigationBar 可跨项拖拽（拖动尾缘上限 60 物理像素）、仿生玻璃=折射/反射/色调/内光/方向光、栏类=高斯模糊+至多三层混色、shader 不可用回退实色、快照一帧延迟。番茄 APK（com.caspion.tomato 1.7.3）dex 字符串核对：miuix/COUI Compose，AGSL 含 roundedBoxSdf/supercircleSdf SDF、edgeCurve 边缘曲线、refractionHeight/refractionAmount 沿梯度折射、7 tap 色散（red/orange/yellow/green/cyan/blue/purple 分档偏移）、rimNormal+双向光 rim 光照、liftToward；参数 GlassBlur(small=36,big=500)、GlassEdge(width=60,pow=4,thickness=80,reflectOffset=600)、GlassRefract(ior=3.0)、GlassReflect(lighten=1.0,strength=0.8)、GlassBlend(amount=0.2,saturation=2.0,brightness=0.2)。仅借鉴原理与量级，未抄 shader 代码/资产/图标，参数自定。
- 实现（自有 AGSL，BottomBarView 重写）：背景捕获扩边距 26dp+半分辨率（边缘折射可采到胶囊外内容）；轻模糊 5.5dp 后链 AGSL：胶囊与药丸双 SDF，采样坐标沿 SDF 梯度按边缘因子（20dp 带、最大弯 15dp）外弯、RGB 三 tap 色散 2.6dp、饱和 1.45、玻璃 tint、左上主光+右下反弹光的发丝边缘高光、顶部 sheen。选中药丸=第二层更强透镜（向中心放大 8.5%+边缘弯 1.25 倍+半透明指示色 tint 0.58-0.78），滑动时背景透过药丸可见扭曲。药丸形变：速度拉伸宽至 +24%/高压缩、中心拖尾偏移、选中图标文字同步横向形变；可拖动（弹性越界 0.32 系数、速度跟踪）、松手吸附最近 tab、阻尼弹簧（刚度210/阻尼21）带速度继承小幅过冲回弹。液态开关关=普通不透明底栏+简单滑动无形变；shader 创建失败/非硬件加速回退旧毛玻璃模糊路径。性能：捕获仅滚动/切页时脏标记重采，shader 为小面积 GPU 单 pass。
- 共存回归：与 1.4.0 快照 diff 仅 ui/MainActivity.kt（BottomBarView+外观文案）+ app/build.gradle.kts 版本号；hook 全部文件未改，偏好键/默认值/即时生效未动；主题四样式/深浅色/实时预览/四分类/关于链接/重启系统界面保留。返回/点击区/震动/完整包名、三岛居中滑动、预测动画、两侧居中、边距、隐私隐藏、控制中心开关逻辑零改动。
- 构建：JAVA_HOME=jdk17-ipv4、GRADLE_USER_HOME=hypertweak-build/gradle-home、gradle-9.8.1 assembleRelease --offline 成功 2m47s（build-1.4.1.log，含 lintVital）。aapt2 1.4.1/43 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.4.0 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.4.1.apk（2,654,369 字节，SHA256 a8a1c9c5fcd0ce171ed0beca58b78f6b8f0a871c2b25b38956cedacee3f47b30）。源码快照 snapshots/HyperTlovez-1.4.1-source-2026-12-16.tar.gz（核对不含 keystore/密码）。
- 待真机确认：底栏边缘背景折射扭曲+色散可见（滚动到卡片/文字压底栏时最明显）；点切/拖动药丸形变拉伸、松手弹簧回弹、背景透过药丸扭曲；液态开关关为普通底栏；四主题/深浅色下药丸 tint 与文字可读；滚动不卡顿；原有功能正常。回滚基线 1.4.0。

## 1.4.2 液态玻璃底栏黑边修复（2026-12-16）
- 现象：用户视频（bf00552a）1.4.1 浅色下底栏底部+右端一圈粗黑边（「雷霆大黑边」），带彩虹色散边。
- 根因：①AGSL 折射采样沿 SDF 梯度向外弯（最大 15dp），边缘采到胶囊外下方/右侧的黑色正文与投影，拉成暗带；②模糊 RenderNode 边界=胶囊大小，blur 在边界外采透明黑混入边缘（毛玻璃回退路径同病）；③饱和提升 1.45 全域生效放大边缘暗色；色散 2.6dp 向外展开成彩边。顶部有 sheen+主光洗白所以不明显，底部/右端最黑。
- 修复（仅 ui/MainActivity.kt BottomBarView）：折射改向内弯（胶囊+药丸透镜同步，真实透镜边缘呈现胶囊内压缩内容）；采样坐标 clamp 到胶囊内缩 2px，胶囊外内容永不进入；glassNode 扩边距（position -26dp 起、尺寸+52dp，shader 新增 in_origin  uniform 换算坐标），模糊采真实背景；参数收敛：边缘带 20→14dp、最大弯 15→9dp、色散 2.6→1.4dp；饱和提升向边缘淡出（1.45→1.08）；边缘带向玻璃白（浅色 0.98）/浅灰（深色 0.42）提亮混色成细腻高光边；elevation 14→8dp 轻阴影。折射/色散/药丸形变/拖动/弹簧/开关关普通底栏/shader 失败回退（同步扩边距）保留。深浅四主题共用同一路径，rimTone 按 dark 分档。
- 共存回归：与 1.4.1 快照 diff 仅 ui/MainActivity.kt + app/build.gradle.kts 版本号（逐文件 cmp 核对）；hook 全部文件未改，偏好键/默认值未动。返回/点击区/震动/完整包名、三岛居中滑动、预测动画、两侧居中、边距、隐私隐藏、控制中心开关、主题/预览/分类/关于链接/重启系统界面逻辑零改动。
- 构建：JAVA_HOME=jdk17-ipv4、GRADLE_USER_HOME=hypertweak-build/gradle-home、gradle-9.8.1 assembleRelease --offline 成功 2m54s（build-1.4.2.log，含 lintVital）。aapt2 1.4.2/44 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.4.1 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.4.2.apk（2,655,641 字节，SHA256 14eedfb09a6002e67f7f3d497e5a29eada125cda0628320efa39075205849e3a）。源码快照 snapshots/HyperTlovez-1.4.2-source-2026-12-16.tar.gz（核对不含 keystore/密码）。
- 待真机确认：浅色下底栏底部/右端黑边消失、只剩细高光边+轻阴影；滚动文字压底栏时边缘折射仍可见但不发黑；拖动药丸形变/色散适度；深色+四主题边缘不粗黑；液态开关关普通底栏；原有功能正常。回滚基线 1.4.1。

## 1.4.3 返回入口点击区再扩大（2026-12-16）
- 需求：1.2.0 已扩到 84dp 宽至状态栏底部，仍有人反馈不好点击；再扩大命中区，视觉不变，不挡时钟点击/通知图标/岛滑动，误触可控，完整包名长名时命中区随视觉宽。
- 实现（仅 ReturnSlotView + 版本号）：①TOUCH_WIDTH_DP 84→120，槽宽=max(120dp, 入口内容宽)，完整名视觉宽最高 132dp 时槽随之加宽，负 margin 等量抵消、布局净空间为零、时钟不横移；②槽测量高度取父容器给的全高（MATCH_PARENT，AT_MOST/EXACTLY 均取 spec 尺寸，测量异常回退 48dp 不再 0 高），命中纵向覆盖状态栏全高至底部，墨迹仍由 syncFrame 窗口坐标定位、视觉不动；③去掉旧 hitTop 上限，改时钟字形保护区：controller 每帧按时钟实际墨迹 bounds（layout 行左右+基线+字形上下，含多行）换算槽内坐标、横向 pad 4dp/纵向 1dp、底部钳制不覆盖入口墨迹，slot dispatchTouchEvent 在子分发前判定，DOWN 落在时钟字形上返回 false 交回状态栏原生（下拉/时钟点击），日志 return slot down rejected: clock guard；保护区随 syncFrame/PreDraw 更新，岛挤压与预测动画横移时钟时跟随，计算失败清空保护区 fail-open（入口仍可点）；④点按容差 max(系统 touchSlop, 12dp)，手指滚动不再轻易被误判拖动，下拉转发阈值同步略延后、仍在一次下拉手势内；点按时限 500ms 不变。
- 误触审查：岛在独立上层窗口，重叠区岛点按/滑动优先（1.2.0 已证）；时钟/通知图标等后置兄弟在 ViewGroup 分发中先于入口槽；时钟字形保护区防全高命中吞时钟点按；拖动超容差合成 DOWN 转发下拉（原路径+重入防护未动）；入口消失槽 GONE 触摸区完全释放；三岛居中净空仍读 visualWidthPx/visualLeftOffsetPx，扩大命中区不推岛；RTL 槽额外宽度朝屏幕中心、保护区窗口坐标换算与方向无关。
- 共存回归：与 1.4.2 快照 diff 仅 hook/ReturnSlotView.kt + app/build.gradle.kts 版本号（逐文件 cmp 核对）；StatusBarReturn/ThreeIslandCenter/Haptics/HookEntry/Prefs/MainActivity 未改，偏好键/默认值未动。返回状态机/震动/完整包名、三岛居中滑动、预测动画、两侧居中、三状态边距、隐私隐藏、控制中心开关、主题/预览/分类/关于链接/重启系统界面逻辑零改动。
- 构建：JAVA_HOME=jdk17-ipv4、GRADLE_USER_HOME=hypertweak-build/gradle-home、gradle-9.8.1 assembleRelease --offline 成功 2m30s（build-1.4.3.log，含 lintVital；首轮一处 Float/Int minOf 类型错误已修）。aapt2 1.4.3/45 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.4.2 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.4.3.apk（2,657,505 字节，SHA256 55f5e0a31c6a9b1185911ea69373e2695f26ed5cdf20a294a4f6f3ecdfb33bb0）。源码快照 snapshots/HyperTlovez-1.4.3-source-2026-12-16.tar.gz（23 文件，核对不含 keystore/密码）。
- 待真机确认：入口左右/上下边缘与下方空白点按易触发、视觉不变；点时钟字形不触发返回（下拉/时钟原生行为正常，日志 clock guard）；通知图标区点按/下拉正常；岛点按/三岛滑动正常；完整包名长名整名可点；下拉通知栏从入口起手正常；回桌面入口消失后左上角触摸恢复原生；原有功能正常。回滚基线 1.4.2。

## 1.4.4 单长岛时钟/电池颤抖修复（2026-12-17）
- 现象：只有一个长岛时时间和电池组件一直颤抖（用户视频 b3d738d3，08:31 双岛切单长岛后时钟/右区约 ±1-2px 高频抖）。
- 日志定根因（LSPosed_20261217_083351）：08:31-08:33 共 11939 行 three island，n=1、dataSize=1、merged 恒定 Rect(401,31-754,131)、targetRoot=0、predictive=0/0、touch=false，但 targetClock 每帧 86↔87（另一时段 89↔90）、targetRight -103↔-104（-98↔-99）交替，applied 同步跳变。排除 Region 合并震荡、预测弹簧未归零、窗口平移量化。
- 根因：原生位置用整数屏幕坐标（getLocationOnScreen）减我们分数 applied offset 恢复，applied 跨 .5 边界时恢复的原生边缘翻 1px，目标随之翻转，<0.5px snap 每帧落满 1px 跳变，形成反馈极限环；signature 含取整目标，stableFrames 每帧清零，帧循环永不停（日志刷屏）。
- 修复（仅 ThreeIslandCenter + 版本号）：①原生边缘恢复取整到整像素（时钟左缘、右区内容 bounds、左右图标 limit）；②目标死区 TARGET_DEADBAND_PX=1.25，root/clock/right 目标与当前差 ≤1.25px 不追，真移动超死区照常平滑动画；③signature 目标 /4 量化（同 pill rect），日志行新增 tRoot/tClock/tRight 实际值，稳定后停帧不再刷屏。
- 共存回归：与 1.4.3 快照逐文件 diff 仅 hook/ThreeIslandCenter.kt + app/build.gradle.kts 版本号；StatusBarReturn/ReturnSlotView/Haptics/HookEntry/Prefs/MainActivity 未改，偏好键/默认值未动。返回/点击区/震动/完整包名、三岛居中滑动、预测动画、两侧居中、边距、隐私隐藏、控制中心开关、主题/液态玻璃/预览/分类/关于链接/重启系统界面逻辑零改动。
- 构建：JAVA_HOME=jdk17-ipv4、GRADLE_USER_HOME=hypertweak-build/gradle-home、gradle-9.8.1 assembleRelease --offline 成功 2m51s（build-1.4.4.log，含 lintVital）。aapt2 1.4.4/46 minSdk34 targetSdk37；apksigner 证书 298487d9… 与 1.4.3 逐字一致；zipalign 通过；xposed 三件套在包内。成品 ~/workspace/your_files/hypertlovez/HyperTlovez-1.4.4.apk（2,657,901 字节，SHA256 036556fe7a53e5556a028e7725b66b935b6e8dee801e20a852451b55b2afa5ea）。源码快照 snapshots/HyperTlovez-1.4.4-source-2026-12-17.tar.gz（核对不含 keystore/密码）。
- 待真机确认：单长岛时钟/电池不再颤抖；双岛/三岛居中滑动、预测动画跟弹、边距滑杆小步调整仍即时、隐私隐藏不闪、返回点击区正常；日志 three island 不再每帧刷屏、tClock/tRight 稳定。回滚基线 1.4.3。

## 1.4.5 (2026-12-17, versionCode 47) — privacy left-move + hide launcher icon + settings back gesture

Base: 1.4.4 device-confirmed no tremble. Three items, original
implementations only (no HyperTweak code copied).

1. Privacy icon left-move (Coolapk request: 米客 left-moved icons do
   not follow the clock). New switch 隐私图标左移 (default OFF, copy
   warns to disable HyperTweak/米客 equivalent first) + 隐私图标边距
   slider -8..24dp default 0. ThreeIslandCenter: own container
   tag hypertlovez_left_container inserted right after the clock;
   native icon views identified by exact getSlot() match
   (zen/mute/volume/alarm_clock/location/gps/hotspot/bluetooth/
   nfc/vpn/airplane/headset/wireless_headset; signal/wifi/battery,
   camera/mic dots and HyperTweak rotation-lock excluded) are
   reparented into it with original parent/index/params/translation
   recorded for exact restore on switch-off / fail-open cooldown.
   Container translationX = appliedClockOffset (same total written
   to the clock, incl. predictive bounce) every frame + settle
   branch, so squeeze/margins/side-centering/predictive move icons
   and clock together. Island-hide refactored to a container list:
   own + HyperTweak containers fade together, alpha lock and
   pre-draw guard cover both tags, control-centre sub-switch
   unchanged. slotOf cache is now per-class. Preview mute icon
   lerps to beside the clock with margin offset; hide fade scales
   with left-move fraction.
2. Hide desktop icon: launcher entry moved to activity-alias
   .ui.LauncherAlias (default enabled); MainActivity keeps
   MODULE_SETTINGS so LSPosed list always opens settings. Tools
   card switch 隐藏桌面图标 (default off) toggles alias via
   PackageManager DONT_KILL_APP, verifies state, reverts on
   failure. SecretCodeReceiver for *#*#HYPERTLOVEZ#*#*
   (android_secret_code host 49737856839 + HYPERTLOVEZ) opens
   MainActivity; OEM dialer support not guaranteed, LSPosed entry
   is the guaranteed path (stated in UI copy).
3. Settings back gesture: targetSdk 37 predictive back bypasses
   onBackPressed, so sub-page edge swipe finished to desktop.
   OnBackInvokedCallback (API 33+, manifest
   enableOnBackInvokedCallback=true) + shared handleBack():
   sub-page -> category home, about -> home tab, home -> exit.
   onBackPressed kept as fallback with identical routing.

Coexistence review: StatusBarReturn/ReturnSlotView/Haptics/
HookEntry untouched (diff vs 1.4.4 snapshot: only build.gradle,
AndroidManifest, MainActivity, Prefs, ThreeIslandCenter changed
+ new SecretCodeReceiver). Return slot sits before the clock
(net-zero width); left container after the clock cannot disturb
it. Default-off left-move path is inert (no container, hide list
= HyperTweak container only, as before). Moved icons leave the
right cluster, so right side-centering recentres on remaining
signal/wifi/battery (intended). Island present + hide on fades
icons; hide off + island may overlap (user choice, same as
HyperTweak). Guard budget reset on new-container attach matches
pre-1.4.5 behaviour.

Build: assembleRelease --offline BUILD SUCCESSFUL, lintVital pass.
APK 2,679,589 bytes, SHA256
19dcd0a75e6b7c3ac1970210069398799943b342966f8b99f205add4d5665a75,
cert SHA-256 298487d9... identical to 1.4.4, zipalign OK,
xposed metadata present, manifest verified (alias/secret
code/back callback). Pending device test: disable HyperTweak
left-move first, then enable ours; icon slot presence/reparent
survival, restore-on-off, hide icon + LSPosed/secret-code entry,
sub-page swipe back.

## 1.4.6 (2026-12-17) left-move jank + hidden alarm fix
Device: laggy with left-move on; hidden alarm_clock reappeared
beside clock (screenshot mute+alarm). Log: no left-move lines
in window, island targets normal; code audit found per-frame
reconcile (full system_icons traversal + reflective slotOf +
child reorder) on animation path, per-frame privacy container
scan + CC slot traversal. Hidden icons are GONE/alpha0/zero-
width inside system_icons; reparenting with fresh WRAP_CONTENT
bypassed hiding. Fix (own scheme kept, no HyperTweak code):
reconcile throttled 300ms, privacy scan cached 500ms, CC
traversal throttled, per-frame only translation sync; only
move showing icons; yield+restore if HyperTweak container
populated. Only ThreeIslandCenter + version changed.
Build assembleRelease --offline SUCCESS 2m53s. APK 2,680,853
bytes SHA256 e2c0e3fdfe9f4facf03563ed0f482767c6cfedb7b169af93
73b6dd9a99473934, cert 298487d9... same as 1.4.5, zipalign OK.
Pending device: smoothness, alarm stays hidden, left-move
still follows clock, yield behaviour if HT left-move on.

## 1.4.7 (2026-12-17) clone left-move + hidden alarm + perf
Device 1.4.6: hidden alarm_clock still beside clock when no
island (video frames mute+alarm; island fade worked). Root
cause: reparenting native view bypasses block-list hiding
(blocked holders unmeasured in system_icons, view itself
VISIBLE/sized), so 1.4.6 visibility check could never see it.
Fix per user request: adapt HyperTweak clone mechanism
(TakeKazeX/HyperTweak GPL-3.0, attribution in code comment,
README, About; this module GPL-3.0): StatusBarIconView clones
after clock (payload mirror, LP copy, dark receiver), right
originals hidden via IconManager.setBlockList append of
migrated slots; pristine system list remembered, clone shown
only if isIconVisible && slot not in pristine (system-hidden
alarm never renders; HT itself does not gate this). Margin
slider -8..24dp kept as container marginStart, translation
sync + island fade unchanged, yield to HT container kept,
teardown re-applies pristine. Perf: no polling ticker
(onIconAdded/onSetIcon/onRemoveIcon/setBlockList events),
frame loop settles, 300ms reconcile with early-out frame
path, reflection cached, island log capped 500ms; predictive/
centering/return animation params untouched.
Diff vs 1.4.6: ThreeIslandCenter + MainActivity credit +
version. Build assembleRelease --offline SUCCESS 2m40s
(build-1.4.7.log). APK 2,684,405 bytes SHA256
33854cd50ab4dd8e3bde7e9f5e4af712012145c0792487addd4b21519b27e6e7,
cert 298487d9... same as 1.4.6, zipalign OK, xposed present.
Pending device: alarm stays hidden no-island, mute/zen clones
follow clock, margin slider, island fade no flash, right
icons return on switch-off, smoothness/battery.

## 1.4.8 (2026-12-17) whole icon-left block port
Device 1.4.7: alarm still beside clock. User: port the whole
HyperTweak icon-left block (GPL-3.0, attribution kept) +
privacy icons as its own category (already separate since
1.3.7; kept, preview follows). Prefs: LEFT_MODE off/home/
home+lock migrating legacy boolean to home; per-icon toggles
zen/volume/hotspot/alarm/location/bluetooth/nfc/vpn/airplane/
headset/rotation_lock, defaults zen+volume+location on, rest
off (user HT screenshot) so alarm off = never cloned/blocked,
stays right under system hiding. Hook: syncLeftClones filters
selected slots, drops deselected clones + reapplies pristine;
keyguard scope captures MiuiKeyguardStatusBarView via
controller onViewAttached, clone container overlay in
keyguard_left_frame after keyguard clock (host views never
reparented), MiuiLightDarkIconManager block-list merge with
own pristine list, yield to populated HT container, teardown
on detach/mode change. UI: privacy sub-page scope segmented
+ margin slider + per-icon switches, summary shows scope/
count/margin. Perf: event-driven, 300ms reconcile, settle
stop, no polling; animation params untouched. Diff vs 1.4.7:
Prefs + ThreeIslandCenter + MainActivity + version only.
Build assembleRelease --offline SUCCESS 2m56s (build-1.4.8.log).
APK 2,700,777 bytes SHA256 a61ae2ca823a99ca3bb6ac4b0db41347503cb
2245f21c36df3116b98c3d81c8a, cert 298487d9... same as 1.4.7,
zipalign OK, xposed present, aapt2 1.4.8/50.
Pending device: alarm absent beside clock (toggle off),
zen/volume/location follow clock, scope home vs home+lock,
per-icon toggle live both ways, margin slider, island fade,
smoothness/battery, HT left-move off first.

## 1.4.9 (2026-12-17) animation spring + icon tint/scope gating
Changes (diff vs 1.4.8 snapshot verified: only
ThreeIslandCenter.kt + app/build.gradle.kts version):
1. Animation: critically-damped spring for smoothing (no
   overshoot), frame-path caches reused with zero allocation
   per frame, clone icons fade in/out instead of hard cut.
2. Privacy icon tint sync: dark receiver registration retries
   on failure and registers after payload is written; clones
   follow clock color, with setTextColor hook on the clock
   for live color changes, so clones match clock on dark/light
   background switches.
3. Scope strict gating: home-only mode never renders clones
   on keyguard; orphan containers left on lockscreen are swept.
GPL attribution retained (icon-left adapted from
TakeKazeX/HyperTweak GPL-3.0, credited in About/README/code;
this module GPL-3.0). Coexistence review: return/tap area,
three-island centering/slide, predictive animation, side
centering, margins, island hide, hide-desktop-icon, sub-page
back, theme/liquid glass, per-icon toggles, margin slider
untouched.
Build: JAVA_HOME=jdk17-ipv4,
GRADLE_USER_HOME=hypertweak-build/gradle-home, gradle-9.8.1
assembleRelease --offline SUCCESS 3m02s (build-1.4.9.log,
lintVital pass; note default jdk21/jdk17 + default gradle home
fails "Could not dispatch a message to the daemon", known
environment issue, unrelated to source). APK 2,709,625 bytes
SHA256 fe7bf770d867368edd208147e5bd15d922e82969189133c512afe
5331960a8b9, cert SHA-256 298487d9907d15d5e978f3f7ed67bd782
fe7dd881cf631589774e193fd0e4cbb identical to 1.4.8, zipalign
OK, xposed trio present (module.prop/java_init.list/
scope.list), aapt2 1.4.9/51 minSdk34 targetSdk37.
Pending device: animation smoothness/no overshoot, clone fade,
icon tint matches clock on dark/light switch, home-only scope
shows nothing on lockscreen (incl. after scope switch),
home+lock still renders, island fade, smoothness/battery,
HT left-move off first.

## 1.5.0 (2026-12-17) extreme smoothness + scope strict + scope dropdown UI
Device: 1.4.9 "too laggy"; video island slide clock/signal
jumping; HOME mode lockscreen still mute beside carrier + right.
Log 150114: right target jumped -105 -> -75 -> -101 within
seconds (geometry/bounds churn), privacy hide toggled.
Jank sources cut:
1. Geometry decoupled from animation frames: island scan/
   reflection/target compute only on dirty events or every
   64ms while loop runs; touch hold freezes geometry,
   predictive rides cached targets. Other frames only spring
   integrate + translationX/alpha writes, zero scan/reflection/
   allocation/requestLayout.
2. Island discovery (full tree walk) at most 1/s or new root;
   between, re-read known contents only; no data/key reflection.
3. Window relayout throttle: updateViewLayout only on >=2px
   delta or >=32ms, force on settle/touch-down/restore.
4. Schedule/layout feedback: framePosted guard, no lambda
   alloc, layout listeners react to size change only.
5. Privacy reconcile 300ms -> 1200ms event-dirty driven;
   clone payload re-set only when native icon instance changes;
   tint not reset per reconcile; container scan 2s; right
   bounds cache 1s; alpha-lock hook single volatile fast path;
   clock setTextColor hook no post alloc on main thread.
6. Spring Pair alloc removed; return progress no WeakRef churn;
   ReturnSlotView PreDraw sync reuses arrays + ink-bounds cache.
7. Diagnostic logs default off (DEBUG_DIAG=false); warnings kept.
Scope strict: capture keyguard frame/clock first (old early
return left kgFrameRef null, sweep no-oped); HOME/OFF sweep
orphans every geometry refresh + on capture + OFF teardown;
known container removed wherever parented; pristine block
list re-applied. Note: another module's container is never
removed -- HT left-move must stay off for the test.
UI: enable scope segmented -> dropdown row (title+subtitle,
value+chevron, floating check menu, same component as theme),
card order scope -> note -> margin slider -> per-icon rows
with leading chip; theme/preview unchanged.
GPL attribution retained (icon-left adapted from
TakeKazeX/HyperTweak GPL-3.0). Diff vs 1.4.9 snapshot:
ThreeIslandCenter, ReturnSlotView, MainActivity, version only.
Build: JAVA_HOME=jdk17-ipv4,
GRADLE_USER_HOME=hypertweak-build/gradle-home, gradle-9.8.1
assembleRelease --offline SUCCESS 3m11s (build-1.5.0.log,
lintVital pass). APK 2,710,717 bytes SHA256
f89606491897b93eeb4ba2a768a3c9a161214d9dce29e7f764218d48899881da,
cert SHA-256 298487d9... identical to 1.4.9, zipalign OK,
xposed trio present, aapt2 1.5.0/52 minSdk34 targetSdk37.
Pending device: island slide smoothness, clock/signal no
jumping, three-island centering/swipe, predictive feel,
tint inversion, alarm hidden, HOME lockscreen clean /
HOME_LOCK renders, dropdown UI, full regression, battery.

## 1.5.1 (2026-12-17) lockscreen hide privacy icons switch
Device: 1.5.0 smoothness confirmed very satisfactory; HOME
scope lockscreen still shows mute. Root-cause call (user
priority: fix residue first, switch only if needed): HOME/OFF
already sweeps own clone orphans + restores pristine keyguard
block list, so the remaining lockscreen mute is the native
right-cluster original showing per stock behaviour -- orphan
sweep alone can never make lockscreen clean; hiding selected
slots on keyguard is required, hence the switch (default ON).
Evidence video has no lockscreen frames (smoothness demo);
log has no module lines. Also hardened: deep sweep of whole
keyguard status-bar tree on attach.
Impl: Prefs KEY_PRIVACY_LOCK_HIDE default true. kgClonesActive
= HOME_LOCK && !lockHide. desiredKgBlockList: lockHide ->
pristine+selected slots (any scope incl OFF, independent
feature); else HOME_LOCK clone merge / pristine as before.
ensureKeyguardBlockList signature-cached (mode/lock/selected
mask/pristine identity), event-driven via prefs/icon/blocklist
events; frame path untouched (1.5.0 geometry decoupling kept,
steady state int+ref compare). UI: switch row under scope
dropdown, copy states independence; per-icon switches enabled
when leftMove OR lockHide. Alarm off = never cloned/blocked.
GPL attribution retained. Diff vs 1.5.0 snapshot: Prefs,
ThreeIslandCenter, MainActivity, version only.
Build: JAVA_HOME=hghub-build/tools/jdk17-ipv4,
GRADLE_USER_HOME=hypertweak-build/gradle-home, gradle-9.8.1
assembleRelease --offline SUCCESS 3m00s (build-1.5.1.log,
lintVital pass). APK 2,714,097 bytes SHA256
23b4e0d43a454fee856a2a5f0371a8436085bbb56a39e26bbfe8fae7343ca9a8,
cert SHA-256 298487d9... identical to 1.5.0, zipalign OK,
xposed trio present, aapt2 1.5.1/53 minSdk34 targetSdk37.
Pending device: HOME lockscreen no mute/zen/location left or
right; lockHide off restores right icons (HOME) / clones
(HOME_LOCK); OFF scope + lockHide on still hides; per-icon
deselect restores that icon; smoothness unchanged; HT
left-move off first.

## 1.5.2 (2026-12-17) keyguard left clone stubborn residue
Device: 1.5.1 lock-hide ON, right hidden, but mute beside
carrier on lockscreen AND top-left in AOD; disabling module
removes it = own clone residue, not HyperTweak. Video frames
confirm lockscreen carrier+mute overlap, AOD black frames mute
only top-left. Normal-state log zip has no module lines.
Root cause: sweep searched only single kgFrameRef instance and
ran only on geometry frames; lockscreen/AOD may use different
MiuiKeyguardStatusBarView instances (or controller attached
before hook install) and frames do not run while locked/dozing.
Fix: capture every keyguard view instance (controller attach +
view onFinishInflate/onAttachedToWindow) into kgRootRefs; sweep
collects/removes own-tag containers across ALL roots (depth 12);
immediate sweep on settings change / keyguard icon events /
capture (force), geometry-path sweep throttled 1s; belt: lock-hide
alpha-locks left-side selected-slot icon views outside right
cluster in keyguard trees (own/HT/native left copies; HT never
removed, alpha restored on lock-hide off) via setAlpha source
interception. Frame path untouched.
Build: JAVA_HOME=hghub-build/tools/jdk17-ipv4,
GRADLE_USER_HOME=hypertweak-build/gradle-home, gradle-9.8.1
assembleRelease --offline SUCCESS 3m01s (build-1.5.2.log).
APK 2,719,097 bytes SHA256
038ecec3039236ccbf084271f90a405325ad139d386b679ea9b6723c86ce8b6b,
cert SHA-256 298487d9... identical to 1.5.1, zipalign OK,
xposed trio present, aapt2 1.5.2/54 minSdk34 targetSdk37.
Pending device: lock-hide on lockscreen+AOD no mute/zen/location
left or right; lock-hide off restores; HOME_LOCK clones render;
smoothness unchanged.

## 1.5.3 (2026-12-17) lockscreen left mute deep-dive + right rebound lag
Device: 1.5.2 lock-hide ON, mute beside carrier STILL on
lockscreen (and AOD earlier). Re-diagnosis: residue is most
likely the MAIN status-bar clone container showing through the
transparent keyguard bar -- it lives in the phone status-bar
tree, not any keyguard tree, so all keyguard sweeps/alpha-locks
since 1.4.9 missed it; system hides only the clock view, our
sibling container stays drawn. HyperTweak gates its home
container exactly so (LeftContainerHooker.shouldRender: home
only when !keyguardShowing via KeyguardManager.isKeyguardLocked,
else container GONE; GPL-3.0, attribution retained).
Fix: main container GONE while keyguard showing (isKeyguardLocked
|| isDeviceLocked || shown keyguard root; 500ms cache, binder
call never on frame path), restored exactly on unlock; triggers:
View.setVisibility hook filtered to MiuiKeyguardStatusBarView /
MiuiPhoneStatusBarView, keyguard root attach/detach listeners,
controller onViewDetached, capture, settings, kg icon events,
reconcile/sweep. Locked: main clone sync skipped (power),
leftReconcileDirty cleared so geometry does not refresh per
frame; unlock re-arms. Keyguard own containers GONE before
removal. Diagnostic `lock dump` log (throttled 1s, sig-deduped):
keyguard signals + main container/clock/bar/kg roots/kg own
containers/kg left icons tag/class/vis/alpha/slot/screen loc.
Same-version bug: dual-island right cluster (battery) rebound
lagged half a beat, signal dots overlapped 4G (video; log zip
has no module lines). Causes: right bounds cache 1000ms (comment
said 250) -> target from stale content width, jump on expiry;
geometry targets stepping at 64ms while root travels; right
travel > clock but same spring. Fix: bounds cache 250ms +
invalidate on touch release; geometry refresh 32ms while root
unsettled or <350ms after release; right spring omega 26
critically damped (676/52, clock/root omega 20 unchanged);
margin-state debounce 150->80ms. Predictive/frame path intact.
Build: jdk17-ipv4 + hypertweak gradle-home, gradle-9.8.1
assembleRelease --offline SUCCESS 2m48s (build-1.5.3.log,
lintVital pass; first attempt lint internal crash from editing
source mid-build, clean rebuild passed).
APK 2,729,701 bytes SHA256
59a33629b338b57814246c53cd9bde61e50b9453f2b8c8ef2b056007fbda5e27,
cert SHA-256 298487d9... identical to 1.5.2, zipalign OK,
xposed trio present, aapt2 1.5.3/55 minSdk34 targetSdk37.
Pending device: lock-hide on lockscreen+AOD left/right clean;
unlock main clones back; HOME_LOCK lockscreen clones render;
dual-island swipe battery rebound in sync, no dot/4G overlap;
smoothness unchanged. If mute persists, send log: `lock dump`
lines name the tree/container/slot/position of the residue.

## 1.5.4 (2026-12-17) shade clock hold + extreme smoothness
Device video: pull notification shade down and return, top-left
clock lands left-shifted (16:06 separated from mute clone), then
rebounds. Log zip has no module lines. Root causes: (1) shade
expansion hides island pills from snapshot, margin state falls
back to no-island, clock springs to no-island margin while open
and rebounds on close; (2) host panel hand-over rewrites
clock/right translationX, baseline adoption mistook it for a new
external baseline. Fix per user: hold at configured rebound
position while expanded, nothing hard-coded, no conflict with
other features. Observe notification/CC expansion callbacks
(NotificationHeaderExpandController$notificationCallback,
CombinedHeaderExpandController$notificationCallback,
ControlCenterExpandControllerDelegate,
ControlCenterHeaderExpandController$controlCenterCallback$1;
adapted from HyperTweak NotificationHeaderHooker /
LeftContainerHooker, GPL-3.0 attribution retained, fail-open
per candidate). On first progress/visible: freeze cached
settled targets, reset predictive; computeTargets returns held,
margin state not re-debounced; applyClock/Right refuse baseline
adoption while held (right now absolute baseline like clock);
panel callbacks re-assert applied component only (drift
correction, spring never snapped); dismissal releases +
geometryDirty, progress-0 quiet 600ms fallback release so a
callback owner without onVisibleChanged cannot stick the hold.
Smoothness: geometry suspended while shade held (no island scan
/ privacy reconcile / allocation during panel drag, springs +
translationX writes only); dumpLockState gated behind
DEBUG_DIAG (was tree scans + string building on visibility/
settings/icon events); updatePrivacyHide fast path when target
unchanged + no fade + within scan window; findPrivacyContainers
scratch reuse zero-alloc (fade copies list once); shade
reassert direct on main thread. Spring params / rebound feel,
predictive, three-island centering/swipe, keyguard gate,
dual-island right rebound, tint, alarm hidden unchanged.
Diff vs 1.5.3: ThreeIslandCenter + version only.
Build: jdk17-ipv4 + hypertweak gradle-home, gradle-9.8.1
assembleRelease --offline SUCCESS 3m08s (build-1.5.4.log,
lintVital pass). APK 2,733,533 bytes SHA256
33bbc8f326ebf3d04362e8be2e87314af53d18fcf7c4d5f9a1c7f651810adbba,
cert SHA-256 298487d9... identical to 1.5.3, zipalign OK,
xposed trio present, aapt2 1.5.4/56 minSdk34 targetSdk37.
Pending device: shade pull/return clock stays at configured
position (no left shift, mute clone stays adjacent), CC pull
same, island avoidance resumes after close, dual/triple island
swipe + predictive feel, lockscreen/AOD clean, smoothness.
If clock still shifts, send log: `shade hold begin/end` lines
name held clock/right/root + marginState; `shade hold hooks=`
shows callback resolution.

## Rollback to 1.5.3 baseline (2026-12-17 16:25)
Device: 1.5.3 lockscreen mute residue confirmed clean, user
said "非常完美". 1.5.4 then broke right margin (user:
"右边距失效了"); user decided not to fix it ("算了，这个
我们不修了") and ordered rollback to 1.5.3. Source tree
restored from snapshots/HyperTlovez-1.5.3-source-2026-12-17.tar.gz
(ThreeIslandCenter.kt + app/build.gradle.kts; those were the
only code diffs vs 1.5.4). 1.5.4 snapshot kept for reference
only -- do NOT build on it. Next version builds from 1.5.3
(55), the confirmed baseline. Note: shade clock shift and
extra smoothness work from 1.5.4 are NOT in this baseline;
reapply smaller, one at a time, if user asks again.

## 1.5.5 (2026-12-17) smoothness/rebound, from 1.5.3 baseline
User: not smooth enough, suspects SystemUI load; some params
feel dead. Videos: margin page right cluster jump/overlap,
clock jitter, island appear/disappear steps. Log zip no module
lines. NOT based on 1.5.4 (right-margin regression stays out;
no shade hold, no right absolute baseline).
Cuts: (1) dumpLockState gated behind DEBUG_DIAG (ungated in
1.5.3: keyguard tree scans + string building on visibility/
settings/icon events); (2) settings listener keyguard heavy
work (orphan sweep/block list/gate) only when scope/lock-hide/
icon selection tuple changed -- every slider tick previously
re-ran it, margin-page jank + sliders feeling delayed;
(3) return-entry progress no longer marks geometryDirty per
animation frame (full snapshot+privacy reconcile bypassing
64ms throttle); lightweight cached-snapshot target refresh at
32ms; (4) findPrivacyContainers empty-cache bypassed throttle
(full bar tag scan every 64ms with no container), now 500ms;
(5) dropped per-tick settings-changed log in Prefs.
Param audit: margins x3 states L/R, privacy margin, predictive
strength, entry size/offset all live via remote-prefs notify;
non-current margin state / idle predictive / hidden entry
show no immediate change (expected); wide island saturates
margin clamps (anti-overlap). Springs/rebound, right margin,
keyguard gate, tint, alarm hidden unchanged.
Build assembleRelease --offline SUCCESS 3m11s (build-1.5.5.log).
APK 2,726,773 bytes SHA256
2f2d48e242cf401dd35e67f6df7627c13bc462f631308465205f08de7915f82f,
cert 298487d9... identical to 1.5.3, zipalign OK, xposed trio,
aapt2 1.5.5/57. Snapshot snapshots/HyperTlovez-1.5.5-source-2026-12-17.tar.gz (40 files, clean).
Pending device: smoothness, margin sliders live L/R all states,
lockscreen/AOD clean, dual-island rebound sync.

## 1.5.6 (2026-12-17) right cluster slides off screen on island return
Device video: hide all islands, bring them back -> right
signal/5G/battery cluster slides to/past the right edge
(battery half off screen one frame, signal/5G missing under
the group), clock jitter. Log zip has no module lines
(DEBUG_DIAG off). Causes: (1) right-content bounds cache
(250ms) measured in the other island state -- hide/show swaps
signal/5G visibility, stale bounds centre/clamp the new
target wrong; (2) external writers (system island hide/show
animation / other modules) move system_icons translationX,
bounds recovered by subtracting only our component go stale
by that delta and the clamp lets content out when it
reverts; (3) spring velocity inherited across the target
reversal can overshoot a correctly clamped target.
Fix (ThreeIslandCenter only): bounds cache invalidated on
pill-count/expanded transition and on extra_data_size
change, re-measured in the new state before targets;
right-baseline drift detection in applyRightOffset (write
stays RELATIVE -- 1.5.4 absolute baseline NOT reintroduced,
right margin safe), drift adopts new baseline for tracking
+ forces bounds re-measure/target recompute; final hard
clamp both edges in computeTargets (right edge wins, island
overlaps briefly instead of battery exiting); hard screen
cap on applied component (base+predictive) in onFrame that
also pulls spring state/velocity back inside for smooth
rebound. Springs/rebound feel, right margin, keyguard gate,
tint, alarm hidden unchanged. Diff vs 1.5.5:
ThreeIslandCenter + version only.
Build assembleRelease --offline SUCCESS 3m08s
(build-1.5.6.log, lintVital pass). APK 2,727,669 bytes
SHA256 90b959d0749bdf71d699c610e61b46b540152fff518ac3f5210c62f812bb00e3,
cert 298487d9... identical to 1.5.5, zipalign OK, xposed
trio, aapt2 1.5.6/58 minSdk34 targetSdk37.
Pending device: hide all islands -> bring back, battery
never exits, signal/5G return in place, clock steady;
right margin sliders live; lockscreen/AOD clean; dual/
triple swipe + predictive feel.

## 1.5.7 (2026-12-17) right rebound force reduced
Device video: hide three islands, swipe them all out at once
-> right cluster rebound too forceful, flung off screen.
Log zip no module lines (DEBUG_DIAG off). Cause: right
spring omega=26 (1.5.3 anti-lag speedup vs clock omega=20);
one-frame large target jump + inherited velocity = peak
speed flings cluster out. Fix (ThreeIslandCenter only):
right spring back to omega=20 critically damped (400/40,
same as clock, normalised sync, no overshoot); hard velocity
cap 380dp/s clamped per sub-step in springStep (new optional
maxVelocity param, other springs uncapped); target jump
>40dp in one frame sheds inherited velocity to 30%
(lastTargetRightForVel tracking, cached density read once,
frame path stays alloc-free). 1.5.6 screen hard cap retained
as backstop. Smoothness, right margin, keyguard gate, tint,
alarm hidden, predictive, centering/swipe unchanged.
Diff vs 1.5.6: ThreeIslandCenter + version only.
Build assembleRelease --offline SUCCESS 3m10s
(build-1.5.7.log, lintVital pass). APK 2,728,417 bytes
SHA256 481c512ea9f670c7f20ed58603f63da4614c3165860b587697cd2c34910c454a,
cert 298487d9... identical to 1.5.6, zipalign OK, xposed
trio, aapt2 1.5.7/59 minSdk34 targetSdk37.
Snapshot snapshots/HyperTlovez-1.5.7-source-2026-12-17.tar.gz
(40 files, clean).
Pending device: hide three islands -> swipe all out, right
cluster rebounds gently, never exits; clock/right sync;
dual-island swipe battery not lagging; right margin live;
lockscreen/AOD clean.

## 1.5.8 (2026-12-17) sponsor entry on About page
User asked for a sponsorship QR entry, then supplied the real
WeChat appreciation code image (1110x1110 JPEG). About page gains
a "赞助支持" section card ("请我们喝杯奶茶", pink heart icon)
under the developers/links; tapping opens a dialog with warm
non-mandatory copy (module free + GPL-3.0 open source, all
features equal for everyone, sponsoring unlocks nothing, Star /
suggestions equally welcome), the appreciation code shown in
full (272dp, FIT_CENTER, never cropped, white rounded backing),
long-press or "保存收款码" button saves it to
Pictures/HyperTlovez via MediaStore (no storage permission,
minSdk 34) for WeChat scan. Image resource
res/drawable-nodpi/sponsor_qr.jpg (original bytes; the supplied
.png was actually JPEG, AAPT rejects mislabeled PNG). UI only:
MainActivity + new drawable + version; hook logic, prefs,
preview, categories, liquid glass untouched. Diff vs 1.5.7:
MainActivity, sponsor_qr.jpg, version only.
Build assembleRelease --offline SUCCESS 2m44s (build-1.5.8.log,
lintVital pass). APK 2,789,617 bytes SHA256
338167a4bab336fa0ac67aa0ab4827aec559a29907a7eb62094ecdebe25adb87,
cert 298487d9... identical to 1.5.7, zipalign OK, xposed trio,
aapt2 1.5.8/60 minSdk34 targetSdk37.
Snapshot snapshots/HyperTlovez-1.5.8-source-2026-12-17.tar.gz
(41 files, clean, no keystore/password).
Pending device: About sponsor card opens dialog, code fully
visible, long-press/button saves to gallery and scans in WeChat.

## 1.5.9 (2026-12-17) smoothness/power/occupancy audit vs HyperTweak
User: very laggy, suspects memory/code fighting; then: HT
left-move + our module was smooth, lag came with our own
privacy left-move. Log zip has zero module lines (diag off),
so evidence is code audit + HT LeftContainerHooker compare:
HT = event sync (onIconAdded/onSetIcon/onRemoveIcon) + 1.5s
ticker reconcile, zero per-frame work, no alpha lock, no tint
sync, no preDraw guard. Ours added on top of geometry-coupled
privacy updates every 32-64ms while the loop lived, per-frame
clone tint, permanent preDraw guard, unconditional double
delayed bundle retries restarting the loop after settle,
per-pill allocations (key toString, candidate Rect list,
filter/sortedBy copies, container map/filter lists), per-frame
getLocationOnScreen in the right hard cap.
Cuts (ThreeIslandCenter + version only): privacy update
signature gate (skip while island/settings unchanged, 1.2s
cadence, events force); per-frame tint removed (dark
receiver + clock colour hook + reconcile); preDraw guard
attached only while hiding; bundle retries only when root/
snapshot missing; allocation cuts (Int pill key, inline
bestActualRect, cached container list returned as-is, no
filter without outliers, in-place sort); cached bar screen X
for right cap; dead code removed (dataKeyMethods,
LEFT_MOVE_SLOTS, lastSignature, kgSweptForMode, lastRegionAtMs,
lastBundleExpanded). Springs/rebound/margins/lock gate/
inversion/alarm-hide unchanged. Kept after audit: dual
setTextColor hooks (different consumers, identity fast path),
global setAlpha/setVisibility hooks (volatile/class-name fast
path), alpha lock + guard while hiding (island-hide feature
HT lacks), liquid-glass backdrop (settings only, dirty-gated).
Build assembleRelease --offline SUCCESS 2m43s (build-1.5.9.log,
lintVital pass; first attempt failed on dedupe sortBy type,
fixed return type). APK 2,789,013 bytes SHA256
b5f58e15b1783bdec0c167da1f2d449d793b6c53c80f72b4121c0d0cf40d22e9,
cert 298487d9... identical to 1.5.8, zipalign OK, xposed trio,
aapt2 1.5.9/61 minSdk34 targetSdk37.
Pending device: overall smoothness/power vs 1.5.8, island
swipe/three-island/predictive feel unchanged, privacy icons
follow clock + inversion, island hide fade no flash, margins
live, lockscreen/AOD clean, alarm stays hidden.

## 1.5.10 (2026-12-17) second thorough audit
Three parallel read-only audits (ThreeIslandCenter /
ReturnSlotView+StatusBarReturn / Prefs+MainActivity+entry).
Substantive fixes: geometry dirty no longer bypasses 32ms
floor (bundle/icon/slider events during island animation ran
geometry per frame; keepRunning holds loop incl.
leftReconcileDirty); privacy signature coarse (count/expanded,
was pill rects defeating 1.5.9 skip gate); sideListenedViews/
kgAttachListened weak keys (strong IdentityHashMap leaked
churned views); empty-clone/yield reconcile throttled by
timestamp (logged gate never throttled); setVisibility hook
fast gate; return entry: paint textSize restored after
full-name measure, animator nulled before cancel (sync
onAnimationEnd jumped to old target on reversal), detach
unregisters PreDraw/Attach + resets showing (listener lived
on window observer, per-frame sync + leak), dual ink cache
(single slot clock/button alternation never hit); settings
slider save coalesced 100ms leading+trailing + onPause flush
(was 71 puts + 2 apply + summary refresh per tick).
Springs/rebound/predictive/margins/lock gate/inversion/
alarm-hide/tap area/themes unchanged.
Build assembleRelease --offline SUCCESS 2m55s
(build-1.5.10.log). APK 2,791,129 bytes SHA256
246c5f82f4a9ee2861229b1e48f2ca59139c36e951750649a38c93b4a62b5482,
cert 298487d9... identical to 1.5.9, zipalign OK, xposed trio,
aapt2 1.5.10/62 minSdk34 targetSdk37.
Pending device: smoothness/power vs 1.5.9, island swipe/
three-island/predictive feel, return entry reversal + full
name, privacy follow/inversion/fade, margins live (slider
save coalesced), lockscreen/AOD clean, alarm hidden.

## 1.5.11 (2026-12-20) privacy icons lift with clock
User: return entry squeezes clock up but left-moved privacy
icons stayed at rest height, looked detached; iOS lifts
clock + privacy icons as one unit. Fix: both main-bar
left-move containers (own clone container + HyperTweak
tagged container) get translationY = -CLOCK_SHIFT_DP(7) *
density * clockLiftProgress, written in the progress
callback call stack right after syncFrame wrote the clock
(same frame, no choreographer lag), re-asserted at existing
frame/reconcile sync points. clockLiftProgress = progress
only while shiftApplied (detach/fail restore clock with
progress frozen; fail now notifies). HyperTweak
LeftContainerHooker never writes translation (source
checked), so no reconcile fight. Keyguard clone container
and CC rows untouched (scan is main-bar only); island-hide
alpha, margins, springs, predictive, lock gate unchanged.
Teardown/fail-open reset translationY=0.
Build assembleRelease --offline SUCCESS 2m59s
(build-1.5.11.log). APK 2,791,789 bytes SHA256
83d7c4d9ec55da04a15e1df9668edd8f72d4ec4715973802624fa0814cc1c3ac,
cert 298487d9... identical to 1.5.10, zipalign OK, xposed
trio, aapt2 1.5.11/63 minSdk34 targetSdk37. Snapshot
snapshots/HyperTlovez-1.5.11-source-2026-12-20.tar.gz
(no keystore). Not published.
Pending device: entry show/hide icons rise/fall in sync
with clock no lag/jump (own + HyperTweak container),
lockscreen/AOD clean, inversion, margin slider live,
island hide fade, three-island/predictive, smoothness.

## 1.5.12 (64) 2026-12-20
Bug: island hide/show privacy icons only flipped on notification;
clock/battery trembling. Root: 1.5.9 privacy signature gate swallowed
debounce second call (pending never adopted); anim_state_changed action
not in RELEVANT_ACTIONS (log 23x); leftReconcileDirty leaked on early
returns holding frame loop at 32ms geometry forever. Fixes: pending
gate pass, sig fallback bit, debounce/hold/retry handlers carry
geometryDirty, anim_state action added, dirty capture+clear at entry.
Build assembleRelease offline SUCCESS 3m. Not published. Device pending.

## 1.5.13 (65) 2026-12-20 lag/shade/power
Device log: six MIUIScout main-thread warnings 2.5-5.0s, all
slotOf via collectKgLeftIcons -- HashMap.getOrPut recomputed
null-cached reflective getSlot walk per non-icon class per
keyguard sweep. Fixes: explicit null cache; forced sweep 250ms
floor + trailing; anim_state coalesced trailing 120ms (was
immediate dirty doubling geometry to 32ms floor); pending
privacy gate only on elapsed adoption; hold/bundle-retry
wakeup coalescing; sub-1.5px target step refusal; shade window
visibility freeze: no geometry/baseline adoption while shade
showing, one refresh on close (clock lands on margin, right
margin untouched -- no 1.5.4 absolute baseline). Idle: frame
loop stops when settled, no timers/receivers/polling; delayed
wakeups all one-shot coalesced. Build SUCCESS 2m33s
(build-1.5.13.log). Not published. Device pending.

## 1.5.14 (66) 2026-12-20 strict island centering
Device: 1.5.13 confirmed very smooth. User: dual/triple island
group looks off-centre, left (clock) side wider than right.
Frame measure (1156px bar, centre 578): triple group
274-948 centre 611 (+33px, left gap 274 vs right 208);
dual big+right 321-917 centre 619 (+41); single long
352-803 centre 577.5 (centred). Group left edge pinned at
274 across states = minFinalLeft clamp (clock min margin +
clock width + gap + capped 32dp left margin) binding:
desired left 241 pushed to 274. Margins participated in
island centre. Fix (ThreeIslandCenter only): strict screen
centering -- remove clock-width/margin/right-icon-limit
terms from group bounds both LTR/RTL; only bar edges and
return entry bound the group. Margins still position clock/
right content, which squeeze against final island edges.
No frame/wakeup path change. Build SUCCESS 2m55s
(build-1.5.14.log), aapt2 1.5.14/66. Snapshot
snapshots/HyperTlovez-1.5.14-source-2026-12-20.tar.gz.
Not published. Device pending: triple/dual centred, clock
not overlapped, entry avoidance, smoothness = 1.5.13.

## 1.5.15 (67) 2026-12-20 island group truly centred + sides rest at margins
Device 1.5.14: user says only clock/battery moved to edges, island
not centred; also sides must not hug edges. Frame measure (1156px,
centre 578): triple 268-953 centre 610.5 (+32.5, gaps 268/202),
dual 316-922 centre 619 (+41, gaps 316/233), clock glyph left 52px
triple / 77px dual. Root: bundle Region is drawn screen coords
(includes our window shift) but was unioned raw with native pill
bounds -- group width inflated by applied offset, centre shifted
offset/2, centering closed only 2/3 of error (equilibrium +32/+41
matches). 1.5.14 clamp was not the binding constraint. Fix
(ThreeIslandCenter only): Region converted to native before union
+ fallback path same; outlier filter compares screen-vs-screen;
touchNearIsland adds offset back. Sides: while islandCentering,
clock/right rest at user set margins (squeeze/avoid caps only, screen
hard clamp last), no gap-midpoint side centering pushing to edges;
single-island side centering unchanged. Entry bound retained only
while entry visible. No frame/wakeup change (1.5.13 smoothness kept).
Build SUCCESS 2m41s (build-1.5.15.log), aapt2 1.5.15/67, cert
298487d9 identical to 1.5.13, APK 2,794,245 bytes SHA256
8373cf5d... Snapshot snapshots/HyperTlovez-1.5.15-source-2026-12-20.tar.gz.
Not published. Device pending: triple ~235-920 / dual gaps equal,
clock/battery at set margins not edges, entry, smoothness = 1.5.13.

## 1.5.16 (68) 2026-12-20 岛组居中根因修复（未发布，待真机）
- 量测：1.5.15 视频三岛 269-953 中心611(+33)、双岛 316-922 中心619(+41)，与 1.5.14 几乎相同；第二段视频单岛 347-808 中心577.5 居中、多岛仍不对称。1.5.15 坐标修复零效果，证伪 Region 坐标假设为绑定约束。
- 根因（定量反推）：岛窗口全宽 + gravity LEFT + x=-33/-41 时无 FLAG_LAYOUT_NO_LIMITS，窗口布局把 frame 钳回屏内，lp.x 是负值但绘制纹丝不动（A_drawn≈0，原生位置）；代码用 believed offset 做坐标换算，desired 每周期再减 33/41，发散到 ±20% 钳制 -231px；时钟左缘 52→110 只是 1.5.15 守边距分支生效。1.1.3/1.1.5 已有全宽窗口 x 被忽略的记录，1.3.2 钉 width=displayWidth 仍是全宽。
- 修复（仅 ThreeIslandCenter.kt）：①移动时 lp.flags |= FLAG_LAYOUT_NO_LIMITS，offset 0 精确恢复基线 flags；②settle 后 180ms 校验 root.getLocationOnScreen 与基线+offset，偏差>3px 则恢复插件参数并回退 root translationX（1.1.1 已证能移绘制），不再用 believed offset 发散；③hook WindowManagerGlobal.updateViewLayout，插件 settle 后重置 x/gravity/width/flags 时事件驱动重申（自身提交与 desired 一致不触发）；④drift 检测补 lp.x/flags；offset 0 静止时基线跟随插件当前参数；⑤Region 坐标双解释择近 counted 组中心 + 中心距 ≤40dp 守卫；⑥effectiveRootOffsetPx 覆盖 translation 回退；⑦常开节流诊断日志 three island centre diag（每种多岛几何一行，≥1s 间隔）：pills/data/measured/native/region/desired/applied/windowOffset/lpX/lpW/lpG/lpF/rootLocX/baseLocX/moveFailed/entry。
- 两轮审计：独立代码审查（根因排序+定量反推）+ 独立视频量测；第二轮 diff 审查确认回退路径/hook 自触发/Region 守卫 40dp 覆盖三岛 36dp 中心差。
- 构建：Gradle daemon 在本机持续 dispatch 失败（疑内存不足，avail ~200MB，多轮重试+子代理重试均失败），改手工管线：kotlinc 编译 ThreeIslandCenter.kt（其余类用 1.5.15 编译产物）→ d8 合并 external dex + project per-class dex（除旧 ThreeIslandCenter）+ 新类 + R.jar → 替换 1.5.15 APK classes.dex、patch manifest versionCode 68/versionName 1.5.16 → zipalign → 同 keystore apksigner。核实 aapt2 1.5.16/68、证书 298487d9… 与 1.5.15 一致、zipalign ok、xposed 元数据齐、dex 含 diag 字符串、类数 1374 vs 1371（lambda 合成命名差）。APK 2,803,508 字节 SHA256 b3b7d927…。源码快照 snapshots/HyperTlovez-1.5.16-source-2026-12-20.tar.gz。后续环境恢复后应以 Gradle 重打同源码复核。
- 未动：返回入口、隐私图标、预测动画、边距、主题、设置 UI、功耗路径（诊断日志节流、校验 one-shot、drift hook 事件驱动，无轮询）。

## 1.5.17 (69) 2026-12-20 三岛触发/展开抽搐/回落偏右
- 真机 1.5.16: 三岛无法触发、展开两侧抽搐、回落先偏右再居中。日志 diag: 窗口真移动 rootLocX=lpX=-45~-51 moveFailed=false; region 恒定 310-928 (native 坐标实证), morph 时 desired=-54/-67/-89 = -45+applied 正反馈 (1.5.16 双解释择近选错 region-applied)。展开期 desiredRoot 硬切 0 拉回原生。
- 视频量测 (592宽缩放): 双岛组约 283-912、三岛约 279-898 (换算1156), 滑动/展开两侧重影跳动。
- 修复仅 ThreeIslandCenter: region native 为真值 (删双解释+中心门限), data>=2 时以稳定 region 居中不用 morph pill union; expanded 与松手后700ms 冻结 held 多岛目标 (root+clock+right), 回落直接居中; drift 重申避开手势/展开/松手700ms, 不与插件 relayout 打架 (三岛揭示)。
- 构建: Gradle daemon 内存不足仍失败 (avail ~107-267Mi), 手工管线 kotlinc 编译 hook 源 + d8 合并 external/global/project dex (除旧 ThreeIslandCenter) + 新类, patch 1.5.16 APK 版本 69/1.5.17, zipalign, 同 keystore 签名 cert 298487d9 一致。APK SHA256 1e578edb... 环境恢复后 Gradle 重打复核。未发布, 待真机。
- 1.5.17 追加第二轮审计: 手势期窗口硬冻结 (targetRoot=applied), 去掉 DOWN force 提交; 重打 SHA256 df9fcca7...

## 1.5.18 (70) 2026-12-20 做减法: 回到1.5.13+最小居中
- 用户判定1.5.17负优化: 无三岛样式、无岛回位慢一拍。视频量测: 双岛静止270-887中心+0.5居中成立但漂移-7.5/停+40.5后单帧跳回; 全片无真三岛; 滑动两侧先同步平移~24px(predictive全额); 展开时钟先走51px岛单帧跳40-44px。日志diag仅3条: desired同几何恒-45, applied差44/34px追不上, 状态切换后偏移清零重追, moveFailed=false。
- 砍掉1.5.14-17叠加: updateViewLayout drift hook抢参数、Region双解释、700ms post-touch冻结、translation fallback校验、常开diag、rest-at-margin分支、两侧守边距等。源码回到1.5.13快照重做。
- 保留/最小新增: FLAG_LAYOUT_NO_LIMITS真移动(证实); 严格居中去时钟宽/边距/右图标钳制(1.5.14量测有效部分); data>=2 group=稳定native Region( desired恒定); avoid final-only(去actual阶梯耦合); predictive岛侧钳制只钳分量; expanded且data>=2 held冻结(15s过期/入口出现失效), 无岛单岛立即回位不冻结。
- 构建: Gradle daemon dispatch仍失败(内存), 手工管线kotlinc+d8以1.5.13 APK为底包patch版本70/1.5.18, zipalign, 同keystore签名cert 298487d9一致。APK 2,799,412字节 SHA256 3aef36d4... 快照 snapshots/HyperTlovez-1.5.18-source-2026-12-20.tar.gz。未发布, 待真机: 三岛滑动触发、无岛立即到位、双三岛居中、展开回落不抽搐不重叠、流畅=1.5.13。

## 1.5.19 (71) 2026-12-20 三岛真冻结+两侧守边距
- 1.5.18审查: 双/单岛居中成立; 三岛闪现<1s塌回、盖时钟电量出屏、两侧71次跳变、无岛晃慢、双岛信号5G被挤没、药丸重叠、展开回落偏右。
- 两轮审计定案: 冻结是假冻结(目标层冻、弹簧+窗口提交层手势/松手后仍移动并抢插件参数, 1.5.13窗口钳制时no-op, NO_LIMITS后变真实位移落在揭示窗); 坐标补偿不做(本地坐标天然正确)。
- 修复仅ThreeIslandCenter: rootFrozen手势+松手800ms多岛真冻结(弹簧目标+applyRootOffset提交层, force恢复放行, 820ms唤醒, 解冻lp.x对账不抢); DOWN去force commit改吸附已提交px; touchNearIsland补窗口偏移; 多岛两侧REST守设置边距(去间隙中点追morph, 单岛侧居中不变, 右区永不左拉进岛); predictive无岛严格门控(data>=1或有药丸, 单岛不误杀); margin NONE立即塌陷; expanded held不依赖data>=2; 节流diag日志1/s; 两侧审查追加: predictive钳制改0含区间只钳分量(total钳制瞬移盖时钟主因)+limits并入屏幕界, anim trailing不延长, predictive阻尼临界60, held展开多岛刷新去15s悬崖。
- 构建: Gradle daemon仍dispatch失败(内存avail~285Mi), 手工管线kotlinc2.0.21编译hook源+d8合并external/global/project dex(除旧ThreeIslandCenter)+新类+R.jar, patch1.5.18 APK版本71/1.5.19, zipalign, 同keystore签名cert298487d9一致。APK 2,848,564字节 SHA256 8681c425... 快照snapshots/HyperTlovez-1.5.19-source-2026-12-20.tar.gz。环境恢复后Gradle重打复核。未发布, 待真机。

## 1.5.20 (72) 2026-12-20 止血: 回1.5.13+最小居中全链路
- 1.5.19真机全乱套。证据审查: diag10条data/region全null、pills max2、desired0x9/-89x1 applied-44; 视频三岛266-956中心+33恒盖时钟从未居中、双岛双稳态268-881(-3.5)/312-925(+40.5)差44跳变、单岛/展开面板粘滞偏-44; 无崩溃掉帧。
- 根因: 多岛判定依赖data/region恒null+左小岛Hidden投影被过滤=>pills=1误判单岛desired=0; 窗口真移动后手势/展开期仍推动窗口; applied粘滞带偏单岛/面板。
- 源码回退1.5.13快照, 砍1.5.14-19全部叠加。最小新增(仅ThreeIslandCenter+版本): bundle先parse/空值不覆盖/显式data才更新+15s失效; Hidden投影药丸单独收集(compact+alpha+outlier+data否决)供几何effectiveCount, 隐私不变; NO_LIMITS只动一位+基线恢复; 严格居中去时钟/边距/右图标钳制只留屏边+入口; 可信组门(region覆盖/合并/data吻合/eff>=3, 否则hold不猜); 手势期root/两侧base/commit三层冻结+DOWN不force; 展开hold offset回落直接居中; 居中目标100ms稳定门(唤醒重排防死锁); diag节流含proj。
- 三轮审查: 代码审查+证据审查+最终diff审计(P1 settle死锁/恒真门/region无TTL/投影无校验已修)。
- 构建: 内存紧Gradle未跑, 手工管线kotlinc2.4.10编译ThreeIslandCenter+d8合并external/global/project per-class dex(除旧ThreeIslandCenter)+R.jar+新类, 以1.5.13 APK为底patch版本72/1.5.20, zipalign, 同keystore签名cert298487d9一致, aapt2核实, dex含diag/proj, 类数1373。APK 943K(压缩差异) SHA256 475a31f1... 快照 snapshots/HyperTlovez-1.5.20-source-2026-12-20.tar.gz(不含keystore/密码)。环境恢复后Gradle重打复核。未发布, 待真机。

## 1.5.21 (73) 2026-12-21 隐私图标挤压动画（进行中）
- 需求: 用户真 iOS 录屏指出定位箭头在时钟右侧出现时把时钟往左挤、消失时钟滑回, 全程动画。选定加隐私图标挤压动画。
- 基底: 源码树已从 snapshots/HyperTlovez-1.5.13-source-2026-12-20.tar.gz 精确恢复 (diff 仅 app/build 产物目录), 1.5.14-1.5.20 逻辑全部不带。公开基线仍 1.5.10, 不发布。
- 设计: 新增独立挤压分量 squeezeOffset (临界阻尼弹簧 omega=20 同 clock base), 总时钟位移 = base + predictive + squeeze; 自有容器随 appliedClockOffset 总量走 (现有 sync), HyperTweak 容器只写 squeeze 分量 (其从不写 translation, 1.5.11 已核)。挤压量 = 可见左移图标总宽 (自有克隆 fadeTarget=true / HT 容器 VISIBLE 子项, 取有货一路), 上限 40dp 且不超过时钟到最小边距 (6dp) 的可用空间。测量只在 geometry 路径隐私更新后, 帧路径只积分弹簧+写 translation。图标出现时钟左移让位 (组右缘锚定, 同 iOS), 消失滑回设置边距, 无图标静止与 1.5.13 完全一致。
- 状态矩阵:
  | 状态 | 挤压行为 |
  |---|---|
  | 无图标静止 | squeeze=0, 与 1.5.13 一致, 帧循环停 |
  | 一个/多个图标出现 | 弹簧左移 min(图标宽,40dp,可用空间), 与克隆淡入同步 |
  | 图标增减 | 目标按新总宽平滑增减, 不跳变 |
  | 图标全消失/左移开关关/让位 HT | 目标 0, 滑回设置边距 |
  | 岛出现+岛时隐藏开 | 冻结测量量 (不与岛避让反向打架), 仅空间上限可收挤压防出屏; 岛消失后重测 |
  | 岛出现+岛时隐藏关 | 继续测量, 空间上限随 base 左移收紧, 时钟不低于最小边距 |
  | 返回入口出现 | X 挤压与 Y 上移独立叠加, 入口锚点不动 |
  | 预测动画滑动 | predictive 分量叠加不变 |
  | 锁屏/AOD | 冻结测量量, 主容器 GONE 不释放挤压, 解锁无残留跳变 |
  | 下拉通知/控制中心 | geometry 不跑不测量, 不采纳临时偏移 (shadeShowing 现有门) |
  | 岛手势触摸期 | geometry 冻结不测量, 弹簧只收尾 |
  | 边距滑杆调小 | 空间上限收紧, 挤压平滑收一部分, 时钟守最小边距 |
  | RTL | 挤压方向镜像 (+x), 上限按右缘算 |
  | 动画关闭 (animators off) | 与 base 一样瞬时到位 |
  | fail-open/restoreImmediate | squeeze 清零, HT 容器 translationX 写回 0 |
- 两轮独立审查: 第一路(状态矩阵/死锁功耗)+第二路(冲突面/复位)均指出 P1 纯 HyperTweak 左移路径图标事件被自有开关门控不唤醒、测量读陈旧缓存容器可残留; 已修: 图标/blocklist 事件在缓存有 HT 容器时也唤醒, 测量改走 findPrivacyContainers 节流扫描+attached 检查。P2 宽度未知重试计数复位可拖满 6s 帧循环已修 (仅总宽为 0 才重试, 耗尽不清零)。P3 restorePrivacyIcons 补清 HT 容器 squeeze X。入口与挤压 X 几何 (时钟朝入口方向走) 列真机待测, Y 行错开不重叠预期。
- 补充证据 (2026-12-21 11:46 真机录屏+日志): 时钟重影/三岛盖时钟/右侧挤出/两侧跳变/展开重叠为 1.5.13 既有三岛严格居中未啃下问题, 本次不修不叠逻辑。日志扫查: MIUIScout 0、FATAL 0、Skipped frames 0、SystemUI 崩溃 0。本次挤压只把时钟+左图标朝远离岛方向移且有最小边距上限, 右区/岛窗口/居中逻辑零改动, 不加重上述问题 (真机回归对照)。
- 构建: Gradle daemon 仍 dispatch 失败 (avail ~330MB, 低 Xmx 亦失败), 手工管线: kotlinc 2.4.10 编译 ThreeIslandCenter.kt (classpath android-37+既有 classes+R.jar+libxposed api) -> d8 合并 external dex + project per-class dex (除旧 ThreeIslandCenter) + R jar dex + 新类 -> 以 1.5.13 APK 为底包替换 classes.dex (classes2 RecordTag 保留)、二进制 patch manifest versionCode 73/versionName 1.5.21 (结构化 AXML 解析非盲替换)、zip 重打包保留各条目原压缩方式 (resources.arsc stored)、zipalign -p 4、同 keystore apksigner。验证: aapt2 1.5.21/73、证书 298487d9... 与 1.5.13 逐字一致、zipalign -c 通过、arsc compress_type=0、dex 含 squeeze 字段、类数 1371。APK 2,799,412 字节 SHA256 cb0869ce... 快照 snapshots/HyperTlovez-1.5.21-source-2026-12-21.tar.gz (不含 keystore/密码)。环境恢复后 Gradle 重打复核。未发布, 待真机。

### 1.5.21 扩围: 修三岛 bug 组 (2026-12-21 录屏定根因)
- 录屏量测 (1156宽, 5fps抽帧): 无岛电池已贴右缘被切; 双岛右侧只剩电池、信号/5G消失; 三岛组约262-968中心615偏右37; 滑动期时钟左缘在78-110间跳 (重影=位置跳变非双View, 静帧无双时钟); 右侧白内容延伸到1151 (电池出屏)。日志 MIUIScout/FATAL/Skipped frames 均为0。
- 根因: 1.5.13 窗口全宽 x 负值无 FLAG_LAYOUT_NO_LIMITS 被系统钳回屏内, 绘制不动但代码 believed offset 已移动: 两侧避让按幻影岛缘算 (时钟多让33px、右区按幻影右缘居中把电池推向屏外/信号压到真岛下), 目标随 believed 量跳变。展开时 desiredRoot 切0 窗口回原生, 面板与两侧跳。Hidden 投影左小岛不计数, 三岛组宽/中心算错。bundle region/data 空值清掉好值 (1.5.19 diag 实证)。
- 修法 (最小, 吸收已验证教训不叠 1.5.14-20 逻辑): ①NO_LIMITS 只动一位真移动窗口, offset0 恢复基线 flags; ②手势期窗口提交冻结 + DOWN 不 force commit 改吸附已提交 px 并清速度; ③展开期保持多岛 desiredRoot 不切0, 回落直接居中; ④Hidden 投影药丸 (exact Hidden+compact+alpha链+data否决) 计入组宽/多岛判定, 隐私/展开语义不变; ⑤bundle 空 region/缺 data 不覆盖, 显式 data<2 才清, region 15s 过期; ⑥严格居中去掉时钟宽/边距/右图标钳制, 只留屏边+入口界, 两侧守设置边距由既有公式。
- 1.5.21 扩围版构建: 同手工管线重打 (kotlinc2.4.10+d8+1.5.13底包+manifest patch+arsc stored+zipalign-p4+同签名298487d9), aapt2 1.5.21/73, APK 2,803,508字节 SHA256 36356ac3... 快照已更新。未发布, 待真机逐bug验证: 三岛触发/停留、展开回落、两侧跳变、信号5G、电池出屏、时钟重影。真移动窗口在1.5.16-19曾致三岛揭示失败, 本次手势冻结/DOWN不commit/投影识别/展开hold为针对性缓解, 未经真机不声称修好。

### 1.5.22 放弃严格居中+保挤压+修右区 (2026-12-21)
- 真机反馈 1.5.21: 隐私挤压动画「做得挺完美」保留; 三岛又丢无法显示, 用户授权「实在做不出来三岛居中就算了吧」; 有岛切无岛右区飞出不落设定边距; 双岛右边有空间 5GA 消失。录屏 1d/1dd90195 + 日志 LSPosed_20261221_120853 (MIUIScout/FATAL/Skipped 0, 无 diag)。
- 录屏量测 (1156宽, 2fps抽帧+亮像素): 单岛右簇右缘 1010-1034 正常; 无岛帧右簇 986-1150 电池被切 (飞出约+130px); 双岛只剩电池约940-1010, 岛右缘约880到电池间约60px 空档信号/5GA 缺席。
- 根因: ①真移动窗口 (NO_LIMITS) 与插件手势/揭示抢窗口, 三岛调不出 (1.5.16-19 同病)。②右区 gap 居中按 bounds 算: 双岛时系统已藏信号/5G, bounds 只剩电池, 居中电池-only 簇把 5GA 持续挤出; 双->无目标大跳+速度继承飞出右缘。③两侧避让按 believed offset 幻影岛缘。
- 修法 (1.5.13 基底, 仅 ThreeIslandCenter.kt+版本号): 只保留 1.5.21 挤压 hunks (选择性 patch, 严格居中 hunk 剔除); desiredRoot 恒0, applyRootOffset offset=0 且 applied=0 直接 return 不碰 lp (两轮审查 P1/P2-1, 防 drift 写回抢窗口; legacy 非0 一次性恢复); avoidLeft/Right=岛组真实绘制边缘; 多岛右区 rest 在设置边距 (zero.right) 不 gap 居中, 仅真实重叠才推开+硬钳, 切无岛只动画边距差准确落位; 单岛 gap 居中不变。岛组原生位置不严格居中为用户接受取舍。审查 P2-3: 容器退出缓存清 squeeze X/Y。P2-2 入口净空随居中删除, 三岛+入口同屏待真机确认。
- 构建: Gradle daemon dispatch 仍失败 (avail ~850MB), 手工管线 kotlinc2.4.10 (gradle lib embeddable) 编译 ThreeIslandCenter -> d8 合并 external dex+global synthetics+R.jar+project classes (除旧 ThreeIslandCenter 换新) -> 1.5.13 底包替换 classes.dex (classes2 保留)、manifest patch 74/1.5.22、保留条目压缩方式、zipalign -p 4、同签名。验证: aapt2 1.5.22/74、证书 298487d9 与 1.5.13 一致、zipalign -c 通过、resources.arsc compress_type=0、dex 含 squeeze、类数1372。APK 2,811,700字节 SHA256 d2e4666a... 快照 snapshots/HyperTlovez-1.5.22-source-2026-12-21.tar.gz (无 keystore/密码)。未发布, 待真机: 三岛触发/停留、切无岛右落位、双岛5GA、挤压保持。
- 追加 (用户决定砍预测动画): 彻底删除预测动画——ThreeIslandCenter 驱动/弹簧/stepPredictive/onSwipeSignal/Interactor+SwipeCoordinator 钩子/MOVE 观察删 (触摸 hold 保留: 手势期冻结几何防两侧追滑动, 松手刷新; 岛长变化的避让挤压保留, 两侧随真实岛缘平滑让位/回落, 非预测弹跳); Prefs 键/变量/读取删 (旧键留存储不读); MainActivity 开关/滑杆/预览动画删。共删约430行 (ThreeIslandCenter ~215 + MainActivity 184 + Prefs 31), grep predictive 仅剩 predictive-back 与删除注释, dex 内 predictive 字符串0。重打包: APK 2,799,412字节 SHA256 28f44451..., 类数1366, 其余验证同上。快照已更新。
- 两轮审查 P2 追加修: shade/touchHeld dirty 不空转帧循环、returnProgressDirty 入 keepRunning、帧 cap 只用新鲜 bounds(<1s)、RTL 展开避让对称、挤压宽度 unknown 即重试、删 entryVisual/barCenter/rightIconLimit 等死代码。最终 APK SHA256 7d509c86... (覆盖上一行 28f44451), 快照已更新。

### 1.5.23 右区落位修复 (2026-12-21)
- 真机反馈 1.5.22: 预测动画已删好确认; 无岛切双岛右电池飞出屏; 超长岛消失后右簇错位不在设定边距; 重启 SystemUI 后右组件跑中间不自动落边距。录屏 c2/c2daf341 + 截图 18060_2 + 日志 LSPosed_20261221_123510 (无崩溃证据)。
- 录屏量测 (1156宽 4fps): 静止右缘约1046; 飞出帧右缘1127-1155持续约0.25s后回落; 截图无岛右簇比设定边距偏左约70px。
- 根因: ①多岛避让公式允许右簇越过设定边距推到屏幕硬钳边缘, bounds 为过渡前旧宽度 (250ms缓存) 目标持续偏右; 帧硬钳在 bounds 过期/被失效 (cachedRightBoundsMs=0) 时整段跳过。②pill消失后 data/region 无过期仍判 MULTI/SINGLE 边距, settled 后无事件纠正; margin debounce adoption 可能丢失。③重启捕获 bar/right 后未置 geometryDirty, 帧在64ms几何间隔内跳过几何、见 settled 停循环, 右簇停原生中间位置等无关事件。
- 修法 (仅 ThreeIslandCenter.kt+版本号, 1.5.22基底): 右目标永不越设定边距 (LTR min zero.right / RTL max); 帧硬钳不因 bounds 年龄跳过 (容器匹配即可), 安全落位同钳 (cappedRightOffset); onStatusBar/setRight/setClock 置 geometryDirty+schedule; pendingMarginState 保持帧循环至 adoption; pills空且data<1 立即 force NONE 边距; region 15s 过期 (lastRegionAtMs)。岛窗口不碰、预测不恢复、挤压/返回/隐私/锁屏scope/主题/赞助未动, 静止零唤醒无轮询。
- 构建: Gradle assembleRelease --no-daemon 成功 (3m17s, 内存恢复), APK 2,785,613字节 SHA256 2c15d15c... (审查补修后重打), aapt2 1.5.23/75, 证书 298487d9 与 1.5.22 一致, zipalign -c 通过, resources.arsc stored, dex 无 predictive 有 squeeze。快照 snapshots/HyperTlovez-1.5.23-source-2026-12-21.tar.gz (无keystore/密码)。未发布, 待真机: 无岛↔双岛不飞出、长岛消失落边距、重启SystemUI自动落边距、双岛5GA、挤压保持。
- 1.5.23 审查补修 (独立审查 P1): setRight 换 view applied 同步 bug (applied=base 使相对写入抵消边距, 重启必现) 改 applied=0+速度清零; settled 纳入 applied≈base; setBar/barLayout/root捕获/kg解锁置 dirty; bounds 对象随容器清; shade 期间跳帧钳; data/region 佐证 MULTI 限 2.5s 新鲜度+过期合并唤醒 (替代 15s 被动过期)。

### 1.5.24 iOS 定位箭头 (2026-12-24, 未发布, 待真机)
- 需求: 用户真 iOS 录屏逐帧: 天气 App 定位时时钟右侧先出现蓝色实心圆+白色定位箭头约3秒 (7.2-10.2s), 随后变无底色箭头持续显示 (11-17s), 时钟横向挤压让位; 切计时器箭头仍在; 定位结束箭头消失时钟滑回。明确不要 1.5 秒后露系统图标。
- 实现 (ThreeIslandCenter + 新 IosLocationArrowView + Prefs + MainActivity 开关): 状态机 IDLE->SHOWING(阶段1蓝圆白箭头2.5s)->DONE(阶段2箭头持续, 系统定位图标全程隐藏替代)->定位结束 IDLE。箭头自绘 Canvas (SF location.fill 剪影, 蓝 0xFF0A84FF), 占定位克隆同盒同边距, 挤压宽度不变; 阶段过渡蓝底300ms淡出+箭头放大变时钟色; 箭头色跟随时钟反色 (syncCloneTint)。
- 双左置路径: 自有克隆 (fadeTarget 逻辑判定, 克隆 GONE 隐藏) 与 HyperTweak 容器 (箭头作外来子 View 插入定位克隆位, 其 syncClones 只重排自有克隆不 cast/不删外来子项, 已核 HyperTweak 源码; 定位克隆 GONE 隐藏, 逻辑活动判定读右侧原图标 isIconVisible 防淡出期误判 DONE 锁死)。无左置定位图标时惰性不生效。
- 防闪: 定位持续不重复; 结束3秒内重现直达阶段2不重播蓝圆; 开关中途关->箭头撤、系统图标恢复本会话不再播; 中途开不补播; 图标/容器重建迁移箭头并隐藏新图标; 锁屏不触发 (keyguard 门); fail-open/restore/teardown 撤箭头恢复系统图标, 绝不留隐藏残留。事件驱动+one-shot 定时, 零轮询; hook 全 runCatching。
- 开关: 隐私图标区「iOS 定位箭头」默认开 (用户明确要求; 需定位已左置, 自有或 HyperTweak 均可)。
- 冲突审查: 返回主功能/入口锚点未动; 隐私左置/隐藏/锁屏隐藏/挤压/三岛/边距逻辑未动, 仅挤压测量 HT 路径箭头替 GONE 定位克隆计数 (同宽不跳), 自有路径克隆 fadeTarget 计数不变; 有岛隐藏容器 alpha 覆盖箭头同容器继承; 岛窗口不碰; 静止零唤醒 (仅图标事件/1.2s 对账点检查, 开关开时图标事件多一次唤醒)。
- 构建: Gradle daemon 内存 dispatch 失败 (avail ~570-720MB, 多轮重试), 手工管线: kotlinc 2.4.10 全源码编译 (类数 58->60, 仅新增箭头两类; 编译抓修 saveCurrent 参数错位) -> d8 合并 project+R+libxposed service+kotlin-stdlib -> 以 1.5.23 APK 为底替换 classes.dex (classes2 保留)、结构化 AXML patch versionCode 76/versionName 1.5.24、保留条目压缩方式 (resources.arsc stored)、zipalign -p 4、同 keystore apksigner。验证: aapt2 1.5.24/76、证书 298487d9 与 1.5.23 逐字一致、zipalign -c 通过、dex 含 IosLocationArrowView/开关键/IXposedService。APK 2,774,836 字节 SHA256 7f2c17f5... 快照 snapshots/HyperTlovez-1.5.24-source-2026-12-24.tar.gz (无 keystore/密码)。环境恢复后 Gradle 重打复核。未发布, 待真机: 蓝圆出现/时长/过渡、白箭头持续、切 App 保留、结束滑回、挤压不跳、与静音等图标共存、有岛/锁屏/开关关、流畅=1.5.23。

### 1.5.25 定位箭头改用户方案 (2026-12-24, 未发布, 待真机)
- 真机反馈 1.5.24: 走通但不好看。用户方案: 定位开始显示 iOS 定位隐私箭头图标 (无蓝圆底), 约2秒后消失并显示系统自带位置隐私图标。
- 改动 (ThreeIslandCenter + IosLocationArrowView + MainActivity 文案 + 版本77): 箭头去蓝圆/blueFraction 删除, 纯箭头跟随时钟反色; 状态机 IDLE->SHOWING(箭头2s, 系统图标同盒隐藏)->DONE(箭头200ms淡出后移除+系统图标恢复显示, 原子换位挤压宽度不变, 定位持续系统图标正常显示不重播)->定位结束 IDLE 全重置, 下次定位再播 (删3s冷却抑制)。淡出中定位结束/关开关/图标重建由 generation 守卫+既有 DONE 分支处理, 不留隐藏残留。开关默认开不变, 双左置路径 (自有克隆/HyperTweak 容器) 不变, 挤压/返回/三岛/隐私左置隐藏未动, 事件驱动+one-shot 零轮询。
- 构建: Gradle assembleRelease --offline --no-daemon 成功 2m51s (jdk17-ipv4 + hypertweak gradle-home + gradle-9.8.1; 前两次 dispatch 失败为 GRADLE_USER_HOME/JDK 不对)。aapt2 1.5.25/77, 证书 298487d9 与 1.5.24 一致, zipalign -c 通过, resources.arsc stored, dex 含 IosLocationArrowView/IXposedService 无 blueFraction。APK 2,796,577字节 SHA256 99ba4da4... 快照 snapshots/HyperTlovez-1.5.25-source-2026-12-24.tar.gz (无keystore/密码)。未发布, 待真机: 箭头出现/2秒消失/系统图标接续、持续不重播、结束重置下次再播、挤压不跳、浅色反色、开关中途关、有岛/锁屏、流畅对照。

### 1.5.26 定位箭头改用户符号原文 (2026-12-24, 未发布, 待真机)
- 真机反馈 1.5.25: 自绘箭头太小太实像小三角, 不是用户发的图标素材。用户纠正: 不用重绘/自己画, 直接把他发的符号加到状态栏。
- 符号原文码点: U+E0F9 (私有区, 他手机图标字体字形)。实现: IosLocationArrowView 改 TextView 直接显示 "\uE0F9", 系统默认字体, 15sp 与时钟协调, 颜色跟随时钟反色 (arrowColor), gravity center, includeFontPadding=false。逻辑不变: 定位开始时钟右侧显示约2秒后消失、系统位置图标接续, 持续不重播, 结束重置; 开关/双左置路径/挤压/返回/三岛/隐私左置隐藏未动, 仅换箭头 View 实现+版本号78。
- 风险明说: U+E0F9 是私有区码位, SystemUI 系统默认字体若无此字形真机显示方框 (tofu)。备选: 把他手机对应图标字体打包进模块用 Typeface 加载, 或回退自绘箭头。待真机一看便知。
- 构建: Gradle assembleRelease --offline --no-daemon 成功 2m32s (jdk17-ipv4 + hypertweak gradle-home + gradle-9.8.1)。aapt2 1.5.26/78, 证书 298487d9 与 1.5.25 逐字一致, zipalign -c 通过, resources.arsc stored, dex 含 U+E0F9 与 IosLocationArrowView。APK 2,796,177字节 SHA256 68482541... 快照 snapshots/HyperTlovez-1.5.26-source-2026-12-24.tar.gz (无keystore/密码)。未发布, 待真机: 符号是否正常显示 (非方框)、大小与时钟协调、2秒消失系统图标接续、反色、持续不重播、流畅对照。

### 1.5.27 右簇组件丢失自恢复 (2026-12-24, 未发布, 待真机)
- 用户反馈: 右侧状态栏组件莫名消失/与时间重叠/错位/不严格执行设置边距。日志 LSPosed_20261224_211059: full.log 无 hypertlovez 异常/AndroidRuntime 0/SystemUI 崩溃 0 (DEBUG_DIAG=false 本就无诊断行); SystemUI 作用域共存 HyperIsland/MiHelper/Customiuizer/HyperLight/HyperTweak/Bose 多个改状态栏模块; HyperTisland 不在 SystemUI 作用域; hyperappleglass v0.4.21 KSU 模块无 disable 文件 (疑似重新启用, 与 12-22 停用确认矛盾, 待用户确认)。
- 根因 (代码不对称): 时钟 applyClockOffset 有 1.2.6 lostComponent 保护, 右簇 applyRightOffset 没有。外部写入者 (下拉/岛动画/其他模块) 把 system_icons translationX 重置回 baseline 时, 纯相对写入 desired=baseline-applied+offset, settled 后 offset==applied 使右簇永久停在原生位置 (边距不执行/与岛时钟重叠/信号被挤没), 而 applied 仍宣称偏移已在, settled 判定通过帧循环停止, 无自恢复。drift 分支还把 baseline 误采纳为 baseline-applied 污染跟踪。
- 修法 (仅 applyRightOffset+版本号79): 镜像时钟保护 -- applied!=0 且 current 恰在 baseline±1px 判组件被抹, 全额重加 baseline+offset 且不污染 baseline; 其他外部 delta 仍采纳保留 (1.5.4 绝对基线不回来); 恢复时打一行 Log.i right component recovered 便于下次日志实证; bounds 失效+geometry 重算不变。返回/隐私左置/定位箭头/三岛/挤压/流畅未动, 静止零唤醒。
- 构建: Gradle assembleRelease --offline --no-daemon 成功 3m45s (jdk17-ipv4+hypertweak/gradle-home+gradle-9.8.1)。aapt2 1.5.27/79, 证书 298487d9 与 1.5.26 一致, zipalign -c 通过, resources.arsc stored, dex 含 recovered 日志/IXposedService。APK 2,796,357字节 SHA256 b70f5448... 快照 snapshots/HyperTlovez-1.5.27-source-2026-12-24.tar.gz (无keystore/密码)。未发布, 待真机: 右簇消失/重叠/边距是否自恢复, 下拉开关/岛出现消失/重启SystemUI后右落位, 返回/箭头/三岛/流畅对照 1.5.26。

### 1.5.28 右簇偏移双倍去重 (2026-12-24, 未发布, 待真机)
- 真机反馈 1.5.27: 状态栏右边电池太靠内。日志 LSPosed_20261224_213218: right component recovered 两次 (21:31:38/21:32:15, 第二次紧跟下拉关闭) applied=-94; 截图量测右簇右缘约944/1156, 右边距约212px ≈ 2x94+原生边距, 双倍叠加实证。
- 根因: 咱的偏移分量被算两次 -- 新实例/新 View 捕获基线时旧写已在 translationX 上 (applied 已重置0) 把 -94 当基线, 或 drift 采纳把双倍状态水泥化 (baseline=current-applied=-94); 此后 baseline==applied, 右簇停在 baseline+offset=-188, 1.5.27 恢复保护还在污染基线上反复全额重加。
- 修法 (仅 applyRightOffset+版本号80): 三种双倍形态去重, 只写 baseline+offset 一次 -- 捕获时已在目标位 (translation≈offset)、current≈baseline+2xapplied、baseline 本身≈applied (settled 且 |applied|>16px 才判, 防弹簧中途误触发, 基线先减回 applied)。去重打 Log.i right component deduped。返回/隐私左置/定位箭头/三岛/挤压/边距目标未动, 静止零唤醒。
- 构建: Gradle assembleRelease --offline --no-daemon 成功 3m04s。aapt2 1.5.28/80, 证书 298487d9 与 1.5.27 逐字一致, zipalign -c 通过, resources.arsc stored, dex 含 deduped/recovered。APK 2,796,821字节 SHA256 4eead00a... 快照 snapshots/HyperTlovez-1.5.28-source-2026-12-24.tar.gz (无keystore/密码)。未发布, 待真机: 电池右边距严格落设置值、下拉开关后不双倍、岛出现消失避让释放回落、返回/箭头/三岛/流畅对照 1.5.27; 再抓日志看 deduped 是否触发。

### 1.5.29 右簇随岛移动恢复 (2026-12-24, 未发布, 待真机)
- 真机反馈 1.5.28: 右簇被写死, 不会随着岛移动。根因: 1.5.23 钳制 min(rightShift, zero.right) 与多岛公式 max(zero.right, avoidRight+gap-bounds.left) 组合恒等于 zero.right, 右目标钉死在设置边距, 岛变长避让量被钳掉 (去重逻辑无辜, 其 settled 条件不钉动态目标)。
- 修法 (仅钳制+版本号81): 避让可从设置边距向原生位 (0) 旅行, 岛变长平滑挤压右移、岛缩短/消失回落设置边距; 永不越原生位, 1.5.23 陈旧 bounds 飞出不复现; 硬屏钳/弹簧/去重/恢复保护不变。返回/隐私左置/定位箭头/三岛未动, 静止零唤醒。
- 构建: Gradle assembleRelease --offline --no-daemon 成功 3m09s。aapt2 1.5.29/81, 证书 298487d9 与 1.5.28 一致, zipalign -c 通过, resources.arsc stored。APK 2,796,809字节 SHA256 ac2c8c89... 快照 snapshots/HyperTlovez-1.5.29-source-2026-12-24.tar.gz (无keystore/密码)。未发布, 待真机: 岛出现/变长右簇随动、岛消失回落设置边距、电池不飞出不靠内、返回/箭头/三岛/流畅对照。

### 1.5.30 右簇三状态边距全面审计修复 (2026-12-24, 未发布, 待真机)
- 真机反馈 1.5.29: 无岛右边距设置没用, 只有无岛恢复正常, 双岛三岛被遮挡不随岛长自适应。
- 审计公式: baselineTargets(state) 右=-marginRightFor(state)*density (三状态键 none/single/multi 读取保存均正常); 多岛 rightShift=max(zero.right, avoidRight+gap-bounds.left) 钳 min(...,0)+硬屏钳; 单岛 sideCenter 时 gap 居中。
- 根因三处: ①右避让整段门控 islandSideCenter, 且 islandCentering/sideCenter/expandedAvoid 全假时 early-return zero -- 开关组合不对时双/三岛零避让被遮挡; ②bounds 只量可见叶+250ms 缓存, 岛时信号/5G 被系统隐藏 bounds 缩成电池宽, 避让量算小, 图标回来滑到岛下; ③无岛判定 islandGone 要求 data<1, 过期 data>=2/region 把 marginState 钉在 MULTI, 无岛右边距滑杆不生效。
- 修法 (仅 ThreeIslandCenter+版本号82): 右避让只要有岛就跑 (单岛 gap 居中仍需 sideCenter, 否则守边距+避让推); early-return 仅 pills 空时; multi 时 bounds 强制新鲜测量; 预留历史最大右簇宽度 maxRightContentWidth, 有效左缘=right-最大宽; pills 空 marginState 立即 NONE。去重/恢复保护/硬钳/返回/隐私/定位箭头未动, 静止零唤醒。
- 构建: Gradle assembleRelease --offline --no-daemon 成功 3m19s。aapt2 1.5.30/82, zipalign 通过, resources.arsc stored。APK 2,797,129字节 SHA256 17e54da2... 快照 snapshots/HyperTlovez-1.5.30-source-2026-12-24.tar.gz (无keystore/密码)。未发布, 待真机: 无岛右边距滑杆立即生效、双/三岛信号5G电池完整不被遮挡随岛长移动、岛消失回落无岛边距、返回/箭头/流畅对照。

### 1.5.31 右簇回归1.5.23方向 (2026-12-24, 未发布, 待真机)
- 真机反馈 1.5.30: 右电池跟死了一样动画不丝滑, 无岛仍靠内收没停设置边距, 岛滑动时钟/右簇跳变。日志 LSPosed_20261224_221423 无 hypertlovez 诊断行 (DEBUG_DIAG关), 无崩溃证据。
- 对照 1.5.23 快照 (用户确认 very good): 1.5.27-30 叠的 recovered/deduped 守卫在 settled 时绝对写 baseline+offset 单帧跳变, 且去重条件 offset≈applied 在边距状态变化后失效, 双倍分量水泥化靠内; 1.5.30 预留全宽 effLeft 喂帧硬钳 minRight 单帧拽弹簧状态。
- 修法回归好版本方向: applyRightOffset 整段恢复 1.5.23 原文 (相对写入+drift采纳, 无 recovered/deduped); bounds 回真实左缘, 避让用 bounds.left (删 effLeft 预留); adoptTargets 改分量死区 (时钟/根目标移动不再拖右目标小步进)。保留: pills空立即 NONE 无岛边距 (1.5.30), 有岛就避让+避让可向原生位旅行随岛长自适应 (1.5.29/30), 硬屏钳/弹簧不变。
- 构建 Gradle assembleRelease offline 成功 2m48s, aapt2 1.5.31/83。未发布, 待真机: 无岛精确停设置边距、双/三岛随岛长平滑避让不遮挡、动画丝滑不跳不靠内、返回/箭头/流畅对照。

### 1.5.32 定位时隐藏模式图标 (2026-12-26, 未发布, 待真机)
- 用户确认 1.5.31 右边不乱了 (新基线)。需求: 静音/勿扰模式图标已显示时位置调用, 两图标把时钟挤太靠左 (截图 11:27 静音+位置箭头+返回入口◀抖音, 大R角时钟贴边)。定位期间暂时隐藏模式类图标只显示位置图标, 定位消失后丝滑动画恢复模式图标。改动不得影响其他功能、不得 SystemUI 无限重启。
- 实现: 独立开关「定位时隐藏模式图标」默认开 (Prefs KEY_LOCATION_SUPPRESS_MODE, 设置页隐私区, 可隔离)。模式槽 zen/volume/mute。自有克隆路径: syncLeftClones 以右原图标 isIconVisible 判定定位活动, updateLeftClone 对模式克隆 show=false, 复用 animateCloneVisibility 200ms 淡出/淡入, 挤压宽度随 fadeTarget 只算一个图标 (时钟目标基本不变)。HyperTweak 路径: updateLocationArrow 调 updateModeSuppressionHt, 模式子项 alpha 淡出后 GONE 并记录, 挤压测量排除被压视图; 定位结束/关开关按右原图标逻辑活动判定恢复 (定位中关掉静音不复活), 淡入恢复。定位全程压制 (不只箭头2秒)。锁屏 kg 克隆不压制 (主栏门控), 有岛隐藏容器 alpha 照常覆盖, 返回入口/右簇/三岛/边距未动。
- 安全: 无新 hook, reconcile 点触发 (图标事件/1.2s 对账, 无轮询), 不在 layout 增删视图 (仅 visibility/alpha 动画), 全 runCatching, fail-open restoreHtModeViews (restoreImmediate/异常), 幂等。状态矩阵: 无模式+定位 (只位置)、无定位+模式 (模式常显)、模式先定位后 (模式淡出)、定位中开模式 (不出现, 结束淡入)、定位中关模式 (结束不复活)、返回入口存在 (只挤一个图标宽)、锁屏/有岛隐藏 (原行为)、开关关 (双图标原样)。
- 构建: Gradle assembleRelease --offline --no-daemon 成功 2m51s (jdk17-ipv4+hypertweak gradle-home+gradle-9.8.1)。aapt2 1.5.32/84, 证书 298487d9 与 1.5.31 逐字一致, zipalign -c 通过, resources.arsc stored, dex 含 suppress 键/IXposedService。APK 2,802,081字节 SHA256 df9e4623... 快照 snapshots/HyperTlovez-1.5.32-source-2026-12-26.tar.gz (无keystore/密码), 1.5.31 基线快照同日补存。未发布, 待真机: 静音+定位只剩位置、结束静音丝滑回来、返回入口时时钟不贴边、定位中开关静音/勿扰、关开关双显、锁屏/有岛、流畅对照 1.5.31。

### 1.5.33 定位箭头/模式图标同步展开 (2026-12-26, 未发布, 待真机)
- 用户确认 1.5.32 功能走通, 需优化录屏两点: iOS定位箭头先在远处出现才把时钟挤开不连贯; 位置图标消失后静音类模式图标恢复太突然生硬。日志 LSPosed_20261226_184912 诊断开关关、无箭头时序行, 18:42 SystemUI 退出为装后重启时段, 未见相关崩溃证据。
- 根因: 挤压宽度二值计数。箭头/克隆一出现即占满盒宽且在最终位置淡入, 时钟弹簧后追; HT模式恢复 VISIBLE 即全宽计数、alpha 单独淡入, 宽度瞬间占满。
- 实现: 统一 340ms reveal fraction 驱动 alpha、scale(0.72→1)、向时钟侧一盒宽的 emergence translation 与挤压宽度贡献 (自有克隆/HT模式/定位箭头同曲线 AccelerateDecelerate)。箭头首帧 fraction0 贴时钟侧不可见, 随 fraction 增长从时钟旁平滑挤出, 时钟同步让位; 定位入场模式 fraction 1→0 与箭头/位置 0→1 同步交接总宽度连续; 定位结束模式以淡入+展开恢复。RTL 镜像。首帧状态采纳不动画; 动画关闭时瞬时落位; 无新 hook, 不在 layout 增删 (箭头既有 addView 不变), animator 更新只 geometryDirty+schedule (32ms 几何地板), fail-open 清理 pose。返回/右簇/三岛/边距/定位2秒换系统图标逻辑未动。
- 状态矩阵: 无模式开定位 (箭头挤出)、静音/勿扰中开定位 (模式收缩/箭头展开交接)、定位结束 (模式展开恢复)、定位中开关模式 (结束按逻辑状态)、返回入口存在、锁屏/有岛隐藏、关抑制开关双显、动画关闭瞬时。
- 构建: Gradle assembleRelease --offline --no-daemon 成功 3m05s (jdk17-ipv4+hypertweak gradle-home+gradle-9.8.1)。aapt2 1.5.33/85, 证书 298487d9 与 1.5.32 逐字一致, zipalign -c 通过, resources.arsc stored, dex 含 privacy-reveal/mode-suppression-reveal/ios-location-arrow-reveal/IXposedService。APK 2,805,017字节 SHA256 10effedd... 快照 snapshots/HyperTlovez-1.5.33-source-2026-12-26.tar.gz (无keystore/密码)。未发布, 待真机: 开地图箭头是否从时钟旁同步挤出、静音交接/恢复是否丝滑、返回入口/锁屏/有岛/流畅对照 1.5.32。

### 1.5.34 系统位置图标重叠修复+功耗审计 (2026-12-26, 未发布, 待真机)
- 用户确认 1.5.33 静音恢复动画不错保留; bug: 无蓝底系统位置图标与时间重叠没挤开时钟, 蓝箭头挤开动画奇怪。日志 LSPosed_20261226_190706 诊断关。
- 根因: hideLocSystemIcon 取消克隆 reveal animator 时 privacyRevealFractions 冻结在中间值; 箭头2秒交接后 measure 读该陈旧分数, 挤压宽度不足, 系统图标压时钟。修: hide/restore 时分数钉1+原生pose; measure 中 fadeTarget=true 且无 animator 恒全宽; 交接 fade 期间挤压预算保持满格, 系统图标以分数1接续。箭头入场: emergence 位移一盒宽->0.45盒、scale 0.72->0.85 起, reveal 期间挤压弹簧刚度400->900 (omega20->30) 跟随分数不滞后。
- 功耗审计 (performance-audit.md 两轮): 无轮询/无开机自启 receiver (manifest 仅 secret code); 帧循环 settled 后停 (stableFrames+MAX_LOOP), 几何32/64ms地板, 隐私 reconcile 1.2s 签名门控, 容器扫描500ms节流+缓存, 返回跟踪40ms节流+350ms settle one-shot, 箭头2s one-shot。优化: reconcile 路径 listOf/setOf 分配改常量 LOCATION_SLOTS/预建单槽 set。静止零唤醒不变。
- 构建 Gradle assembleRelease offline 成功3m04s, aapt2 1.5.34/86, zipalign通过, arsc stored。APK 2,805,893字节 SHA256 3770794a... 快照 snapshots/HyperTlovez-1.5.34-source-2026-12-26.tar.gz。未发布, 待真机: 系统位置图标阶段不重叠、蓝箭头入场连贯、静音恢复保持、流畅/发热对照。

### 1.5.35 位置图标原位淡出 (2026-12-26, 未发布, 待真机)
- 用户真 iOS 录屏: 位置隐私图标消失在原位渐渐淡出, 再显示其他图标, 不是往右滑走。日志 LSPosed_20261226_192100 无 hypertlovez/FATAL 证据。
- 根因: 退出时两股右移叠加 -- 模式图标恢复 VISIBLE 在 LinearLayout 里把位置图标 layout 推右一盒, 挤压宽度 fraction 下降又让容器/时钟弹簧右移回收, 旧退出 pose 只反向 0.45 盒, 净右滑。
- 修法: 退出专用 pose (privacyExitCounterPx): 反向补偿 max(进入图标 layout 推力, 挤压释放量 (1-f)*盒宽), alpha+轻微缩放 0.92->1 原位淡出, fraction 同曲线驱动挤压回收, 时钟平滑回位不跳; 模式图标淡入展开与之同曲线衔接 (总宽度连续)。自有克隆/箭头阶段定位结束 (箭头原位淡出不再瞬间移除, generation 守卫, 定位重现取消退出)/HyperTweak 路径 (模式恢复时对仍在淡出的 HT 位置子项反向补偿一盒, 淡完/再压制时清) 三路覆盖。入场 emergence、静音恢复、系统图标满格接续不重叠、返回/右簇/三岛未动; 无新 hook/轮询, fail-open 清补偿不留偏移残留。
- 构建 Gradle assembleRelease offline 成功 3m10s, aapt2 1.5.35/87, 证书 298487d9 与 1.5.34 逐字一致, zipalign 通过, arsc stored。APK 2,809,805字节 SHA256 9222c665... 快照 snapshots/HyperTlovez-1.5.35-source-2026-12-26.tar.gz (无keystore/密码)。未发布, 待真机: 定位结束位置图标原位淡出不右滑、静音/勿扰随后淡入展开、时钟回收不跳、箭头阶段关定位原位淡出、入场/交接/锁屏/有岛/流畅对照 1.5.34。

### 1.5.36 蓝箭头入场原位淡入 (2026-12-26, 未发布, 待真机)
- 用户录屏: 蓝色箭头入场先从右边放过来不好看。日志 LSPosed_20261226_194513 无 hypertlovez/FATAL 证据。根因: 1.5.33-35 emergence pose 只反向 0.45 盒, 容器随挤压左移 carrying 箭头, 净效果从右边滑入最终位。
- 修法 (仅箭头入场 pose): applyLocArrowEntryPose 把箭头钉在最终屏幕 x 原位淡入+缩放 0.85->1。入场捕获: 前方被压制模式图标 (仍 VISIBLE 占 layout 的推力, 每帧按仍可见重算, GONE 同帧释放)、其他图标挤压预算、挤压 cap (最小时钟边距空间/MAX_SQUEEZE)。counter-translate = layout 推力 + 剩余挤压行程 (cap 钳制后), 时钟同步平滑挤开、箭头静止。无模式: -(1-f)*盒宽; 静音交接: 恒定 -一盒, 模式 GONE 与 Tx 归零同帧净位不变; 模式 animator 迟结束有 one-shot 延迟落位。RTL 镜像。退出原位淡出 (1.5.35)、静音交接/恢复、系统图标满格接续不重叠、返回/右簇/三岛未动; 无新 hook/轮询, 捕获在 swap/退出/取消/关开关时清, fail-open 不留偏移。
- 构建 Gradle assembleRelease --offline --no-daemon 成功 3m50s (jdk17-ipv4+hypertweak gradle-home+gradle-9.8.1)。aapt2 1.5.36/88, 证书 298487d9 与 1.5.35 逐字一致, zipalign -c 通过, resources.arsc stored。APK 2,812,125字节 SHA256 69655de7... 快照 snapshots/HyperTlovez-1.5.36-source-2026-12-26.tar.gz (无 keystore/密码)。未发布, 待真机: 无静音开定位箭头原位淡入不从右滑、时钟同步挤开; 静音/勿扰中开定位交接箭头不跳; 2秒交接系统图标不重叠; 定位结束原位淡出+静音恢复; 返回入口存在重复; 锁屏/有岛/右簇/流畅对照 1.5.35。

### 1.5.37 定位箭头大小滑杆 (2026-12-28, 未发布, 待真机)
- 需求: 蓝色箭头隐私图标单独自定义大小, 不影响其他隐私图标, 不搞出其他功能bug, 逐项审查。
- 实现: Prefs 新键 hypertlovez_ios_location_arrow_size_sp, 10-24sp 默认15 (现大小); 设置隐私区「定位箭头大小」滑杆, 上方预览时钟旁箭头实时变大小, 开关关时滑杆禁用预览隐藏; IosLocationArrowView 只改 textSize, 盒宽/边距/挤压预算不变; 已显示箭头经 Prefs 监听实时改字号。其他隐私图标克隆/左置/隐藏/模式抑制/返回/右簇/三岛/边距/动画 pose 均未动, 无新 hook/定时器/层级增删。
- 构建 Gradle assembleRelease offline 成功3m06s, aapt2 1.5.37/89, 证书 298487d9 与1.5.36一致, zipalign通过, arsc stored。APK 2,815,465字节 SHA256 a912cef8... 快照 snapshots/HyperTlovez-1.5.37-source-2026-12-28.tar.gz。未发布, 待真机: 滑杆预览实时、定位箭头大小、其他隐私图标不变、入场原位淡入/2秒交接/退出淡出/静音恢复/返回/锁屏/流畅对照1.5.36。

### 1.5.38 箭头大小盒宽跟随 (2026-12-28, 未发布, 待真机)
- 真机反馈 1.5.37: 箭头调到18sp显示不完整, 右边下边被截。根因: 字号变大但盒宽/高仍复制原生图标固定盒, includeFontPadding=false 字形 descent 溢出行盒。
- 修法: IosLocationArrowView 按 paint ink bounds+advance+2dp安全边算 requiredBox, 盒宽/高=max(原生盒, required), 原生盒为地板默认15sp几何不变; includeFontPadding=true, padding清零, clipToOutline=false, host clipChildren/clipToPadding解除; 滑杆实时改大小 fitBoxToGlyph 同步扩缩盒; 自有克隆路径挤压预算取 max(克隆盒,箭头盒) 时钟让位跟随, HT路径本就量箭头盒。其他隐私图标/模式抑制/返回/右簇/三岛/边距/入场原位淡入/2秒交接/退出淡出 pose 未动, 无新 hook/定时器/层级增删。
- 构建 Gradle assembleRelease offline 成功2m55s, aapt2 1.5.38/90, 证书 298487d9 与1.5.37逐字一致, zipalign通过, arsc stored, scope仅systemui。APK 2,816,901字节 SHA256 49d40986... 快照 snapshots/HyperTlovez-1.5.38-source-2026-12-28.tar.gz (无keystore/密码), 改前快照 pre。未发布, 待真机: 18/24sp箭头完整不截、15sp对照不变、滑杆实时扩缩、时钟挤压/静音交接/退出淡出/其他隐私图标/流畅对照1.5.37。

### 1.5.39 箭头垂直对齐+显示时长滑杆 (2026-12-28, 未发布, 待真机)
- 真机反馈 1.5.38: 蓝色箭头放大后不与状态栏时间持平、更往下; 机友建议自定义显示时长 (想要5秒)。
- 对齐修法: IosLocationArrowView.alignInkToClock 按 paint fontMetrics+字形 ink bounds 算墨迹中心相对盒中心偏移, translationY 补偿到默认15sp 时的偏移 (15sp 与时钟齐平为基准), 放大不下沉; 只动 translationY, 盒宽/挤压预算/入场退出 translationX pose 不变。init 与滑杆实时改大小均调用。
- 时长: Prefs 新键 hypertlovez_ios_location_arrow_duration_sec, 1-10秒默认2; 设置隐私区「定位箭头显示时长」滑杆 (开关关禁用); ThreeIslandCenter 交接延迟改读该值 (原写死2000ms), 下次定位生效。其他隐私图标/模式抑制/返回/右簇/三岛/边距/动画未动, 无新 hook/定时器/层级增删。
- 构建 Gradle assembleRelease offline 成功4m10s, aapt2 1.5.39/91, zipalign通过, arsc stored。APK 2,819,417字节 SHA256 217a8260... 快照 snapshots/HyperTlovez-1.5.39-source-2026-12-28.tar.gz (无keystore/密码), 改前快照 pre。未发布, 待真机: 18/24sp箭头与时间齐平不下沉、时长调5秒显示5秒、15sp/2秒默认对照、其他隐私图标/交接淡出/静音恢复/流畅对照1.5.38。

### 1.5.40 箭头绝对居中对齐时钟 (2026-12-28, 未发布, 待真机)
- 真机反馈 1.5.39: 箭头仍未与时间持平。截图实测 (943宽): 数字中心比箭头圆心高约6px。根因: 1.5.39 只补偿相对15sp的下沉, 15sp基准本身就低于数字中心, 各尺寸整体偏低。
- 修法: alignInkToClock 改绝对居中 translationY=-inkCentreOffset, 墨迹中心钉盒中心 (盒在状态栏行 gravity 居中, 与时钟同中心), 15/18/24sp 一致上移持平; 设置预览箭头同步按墨迹中心对齐 clockCenterY。只动 translationY/预览基线, 盒宽/挤压/入场退出 pose/时长滑杆/其他隐私图标/模式抑制/返回/右簇/三岛未动, 无新 hook/定时器/层级增删。
- 构建 Gradle assembleRelease offline 成功4m01s, aapt2 1.5.40/92, 证书 298487d9 与1.5.39逐字一致, zipalign通过, arsc stored, scope仅systemui。APK 2,819,385字节 SHA256 73adb2c3... 快照 snapshots/HyperTlovez-1.5.40-source-2026-12-28.tar.gz (无keystore/密码), 改前快照 pre。未发布, 待真机: 15/18/24sp箭头与时间中心持平、预览对齐、时长/交接淡出/其他图标/流畅对照1.5.39。

### 1.5.41 箭头再上移+上下位置滑杆+返回触控加大 (2026-12-28, 未发布, 待真机)
- 真机反馈 1.5.40: 箭头仍偏下。截图实测 (943宽): 数字中心约70px、箭头圆心约75px, 低约5px, 折合1156面板约6px≈2dp。修法: alignInkToClock 在墨迹居中基础上再上移2.2dp (盒中心本身低于数字中心)。
- 新增自定义上下位置滑杆: Prefs 新键 hypertlovez_ios_location_arrow_offset_y_tenth_dp, -6.0~+6.0dp 步进0.1 默认0 (对齐), 设置隐私区「定位箭头上下位置」负上正下, 预览实时, 开关关禁用; 已显示箭头经 Prefs 监听 alignInkToClock 实时跟随。
- 状态栏返回触控面积加大: TOUCH_WIDTH_DP 120->150, 槽布局负边距净零、视觉入口/时钟位置不变, 岛窗口仍在上层; 下拉转发/tap容差未动。
- 其他隐私图标/模式抑制/右簇/三岛/边距/入场原位淡入/交接/退出淡出/时长滑杆未动, 无新 hook/定时器/层级增删。
- 构建 Gradle assembleRelease offline 成功2m42s, aapt2 1.5.41/93, 证书 298487d9 与1.5.40逐字一致, zipalign通过, arsc stored, scope仅systemui。APK 2,822,053字节 SHA256 3531d168... 快照 snapshots/HyperTlovez-1.5.41-source-2026-12-28.tar.gz (无keystore/密码), 改前快照 pre。未发布, 待真机: 箭头默认与时间持平、上下滑杆预览/实机实时、返回触控150dp好点且下拉/岛点击不误触、其他功能对照1.5.40。

### 1.5.42 解锁首帧隐私图标不重叠时钟 (2026-12-29, 未发布, 待真机)
- 真机反馈 1.5.41: 开静音隐私图标后锁屏再解锁, 图标与时间重叠, 时间没第一时间跳到静音图标边距。录屏逐帧: 解锁后约0.5秒静音压住时钟末位, 随后时钟弹簧左移落位。日志 LSPosed_20261229_163745: 16:37:30.054 main container GONE (keyguard), 16:37:31.700 restored (keyguard gone), 无 hypertlovez 崩溃。
- 根因: updateSqueezeTarget 锁屏时只冻结测量, 空间上限 cap 仍按锁屏瞬态时钟/bar 几何重算, 把挤压目标释放到0, 弹簧在锁屏后释放; 解锁重测目标恢复, 时钟再弹簧追赶约0.5秒, 期间容器已显示故重叠。
- 修法 (仅 ThreeIslandCenter+版本号94): 锁屏时挤压目标整段冻结 (不测量不算 cap) 并武装 squeezeSnapOnUnlock; 解锁 gate restore 在容器 VISIBLE 前先把 squeezeOffset 落到目标+applyClockOffset+syncLeftMoveTranslation, 首帧即在边距; onFrame 解锁首帧同样瞬时采纳目标, 覆盖 HyperTweak 容器/无自有容器路径。状态采纳非动画, 与首帧 reconcile 同理。其他隐私图标/模式抑制/返回触控150dp/右簇/三岛/边距/箭头大小时长上下位置/入场交接退出动画未动, 无新 hook/定时器/层级增删。
- 构建 Gradle assembleRelease offline 成功3m06s, aapt2 1.5.42/94, 证书 298487d9 与1.5.41逐字一致, zipalign通过, arsc stored, scope仅systemui。APK 2,822,297字节 SHA256 ce42fb91... 快照 snapshots/HyperTlovez-1.5.42-source-2026-12-29.tar.gz (无keystore/密码), 改前快照 pre。未发布, 待真机: 静音开锁屏解锁首帧不重叠时钟已在边距、多次锁解、勿扰/定位图标同测、无图标解锁不变、锁屏不露主栏图标、返回/箭头/流畅对照1.5.41。

### 1.5.43 解锁 adoption 落位点后移 (2026-12-29, 未发布, 待真机)
- 真机反馈 1.5.42: 截图 16:46 静音仍压时钟, 冻结未生效。诊断: gate restore 预落位用的是锁屏期陈旧 base/target, 且它提前清掉 squeezeSnapOnUnlock; 随后解锁首帧几何重测重瞄 base+squeeze, 容器已 VISIBLE, 弹簧追赶约0.5秒即重叠。另解锁后布局未落地时宽度未知被当 0 释放挤压。
- 修法 (仅 ThreeIslandCenter+版本号95): gate restore 不再清 snap 标记; onFrame 在解锁首帧几何之后统一 adoption -- squeeze 落目标、base 落 cachedTargetClock、速度清零, 几何被节流时保留标记到几何帧; adoption 期挤压目标只增不减; 宽度未知不释放 held 宽度。其他隐私图标/模式抑制/返回触控150dp/右簇/三岛/边距/箭头大小时长上下位置/入场交接退出动画未动, 无新 hook/定时器/层级增删。
- 构建 Gradle assembleRelease offline 成功3m11s, aapt2 1.5.43/95, 证书 298487d9 与1.5.42逐字一致, zipalign通过, arsc stored, scope仅systemui。APK 2,822,373字节 SHA256 71290611... 快照 snapshots/HyperTlovez-1.5.43-source-2026-12-29.tar.gz (无keystore/密码), 改前快照 pre。未发布, 待真机: 静音开锁屏解锁首帧不重叠、多次锁解、勿扰/定位同测、无图标解锁不变、锁屏不露主栏、返回/箭头/流畅对照1.5.42。

### 1.5.44 解锁信号改广播接收器 (2026-12-29, 未发布, 待真机)
- 真机反馈 1.5.43: 锁屏解锁进主屏静音仍压时钟, 改了没效果。录屏逐帧: 第一轮重叠约0.3秒分离, 第二轮重叠约2.4秒到分钟跳变才分离。日志 LSPosed_20261229_165350: 16:52:07 装 1.5.43, SystemUI 重启后五轮人脸解锁 (16:52:19/31/48/53/57 USER_PRESENT), HyperTlovez 全日志仅 3 行, gate hide 从未触发, gate restore 仅 16:52:57.380 一次 (与 USER_PRESENT 同毫秒)。
- 根因: 解锁 adoption 依赖 View.setVisibility hook (KEYGUARD_VIEW_CLASS/STATUS_BAR_CLASS) 武装 squeezeSnapOnUnlock+唤醒帧循环, 但该 hook 在此 HyperOS 构建上锁解时不 toggle; 帧循环 settled 停转后锁屏期间无几何运行, snap 从未武装, 解锁无人唤醒, 时钟偏移停在锁屏期状态与容器图标重叠, 直到无关事件 (分钟跳变/岛 bundle) 才 schedule。1.5.42/43 的冻结/adoption 逻辑本身没机会执行。
- 修法 (仅 ThreeIslandCenter+版本号96): bar 捕获时注册 BroadcastReceiver (SCREEN_OFF/SCREEN_ON/USER_PRESENT, mainHandler, runCatching, 只注册一次)。SCREEN_OFF 武装 snap+自有容器 GONE; SCREEN_ON 武装, 未锁直接 adoption, 已锁走 gate 隐藏; USER_PRESENT 强制刷 keyguard 缓存+gate 预落位 (时钟先落边距再容器 VISIBLE)+dirty+schedule。gate 预落位条件放宽到 snap 武装即可 (不再要求 gate 曾隐藏)。snap 武装期间 held 宽度只增不减 (瞬态测量收缩不擦除)。诊断日志: receiver registered / screen-off / user-present / gate pre-land / adoption 五类 unlock diag 行带 squeeze/held/base/applied/clockTx/containerVis, 下次日志可对号。其他隐私图标/模式抑制/返回触控150dp/右簇/三岛/边距/箭头大小时长上下位置/入场交接退出动画未动, 无新 hook/轮询/层级增删, 接收器事件驱动零常驻唤醒。
- 构建 Gradle assembleRelease offline 成功4m03s, aapt2 1.5.44/96, 证书 298487d9 与1.5.43逐字一致, zipalign通过, arsc stored, scope仅systemui, dex含 unlock diag。APK 2,826,077字节 SHA256 b53817de... 快照 snapshots/HyperTlovez-1.5.44-source-2026-12-29.tar.gz (无keystore/密码), 改前快照 pre。未发布, 待真机: 静音开锁屏解锁首帧不重叠、多次锁解、勿扰/定位同测、无图标解锁不变、锁屏不露主栏、返回/箭头/流畅对照1.5.43; 若仍重叠抓日志看 unlock diag 五类行是否齐全。

### 1.5.45 解锁后时钟守卫 (2026-12-29, 未发布, 待真机)
- 真机反馈 1.5.44: 静音仍压时钟, 用户不满意。日志 LSPosed_20261229_170412 对号: 四轮解锁 unlock diag 五类行齐全, 每轮 gate pre-land squeeze=-55 applied=-25 clockTx=-25 containerTx=-25, user-present held=55 base=30, adoption 正常 -- 预落位数值是对的, 唤醒/冻结/adoption 都执行了, 却仍重叠约30px(=base)。
- 根因推断: 预落位之后锁屏退出/状态栏揭示动画再写 clock translationX 把时钟推右, applyClockOffset 把外部位移采纳为新 baseline 水泥化, applied 账面仍 -25, settled 停帧, 重叠持续到无关事件重写。1.5.42-44 修的都是落位时机, 没防落位后外部重写。
- 修法 (仅 ThreeIslandCenter+版本号97): USER_PRESENT/screen-on-unlocked 武装 1.5s 解锁守卫; 守卫期内 applyClockOffset 冻结 clockBaseline 不采纳外部位移, 强制 baseline+offset; 帧循环守卫期内保持运行每帧重申 (有界, 过期零唤醒); adoption 诊断补 clockTx/containerTx, 守卫结束打 guard end 行对号。其他隐私图标/模式抑制/返回触控150dp/右簇/三岛/边距/箭头大小时长上下位置/入场交接退出动画未动, 无新 hook/轮询/层级增删。
- 构建 Gradle assembleRelease offline 成功5m45s, aapt2 1.5.45/97, 证书 298487d9 与1.5.44逐字一致, zipalign通过, arsc stored, scope仅systemui, dex含 guard end/IXposedService。APK 2,826,765字节 SHA256 fca61079... 快照 snapshots/HyperTlovez-1.5.45-source-2026-12-29.tar.gz (无keystore/密码), 改前快照 pre。未发布, 待真机: 静音开锁屏解锁首帧不重叠且守卫期不回弹、多次锁解、勿扰/定位同测、无图标解锁不变、锁屏不露主栏、返回/箭头/流畅对照1.5.44; 若仍重叠看 guard end clockTx 是否=-25。
