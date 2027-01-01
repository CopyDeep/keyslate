# KeySlate 架构设计与工程规范

本文档记录 KeySlate（`com.copydeep.keyslate`）的核心分层设计、关键交互不变量、DPI 免疫数学模型以及 Release 构建与发版约束，供后续迭代与协作维护参考。

---

## 一、总体分层架构

KeySlate 刻意不引入 Jetpack Compose 或 XML 布局体系，全量 UI 由纯 Kotlin + Android 原生 `View` 构建（运行期依赖仅有 `androidx.core:core-ktx`），换取极小安装包体积（Release ~690 KB）、瞬时冷启动以及对 `EditText` / `InputConnection` 底层生命周期的完全掌控。

```mermaid
flowchart TD
    UI["Activity 宿主层\nCanvasActivity / RotationRecreateActivity"]
    Gesture["双指手势层\nTwoFingerPullLayout"]
    Feature["功能视图层\nDemoStageView · TypeBenchView · AppearanceSheetView · ColorPickerModal"]
    Editor["协议编辑器层\nProtocolEditText · InputConnectionPipeline · CursorRenderer · PaperPatternRenderer"]
    Protocol["协议与遥测层\nInputCatalog · FieldSpec · EditorInfoCodec · TelemetryStore"]
    Session["状态与持久层\nSessionStore (UDF) · ConfigRepository · SystemNightModeController"]
    Design["设计系统层\nUiMetrics · DesignTokens · SquircleDrawable · ModalHost"]
    Auto["自动化 RPC 层\nKeySlateTestProvider · HarnessRouter · HostRegistry · WaitConditionEngine"]

    UI --> Gesture
    Gesture --> Feature
    Feature --> Editor
    Editor --> Protocol
    UI --> Session
    Feature --> Design
    Auto --> UI
    Auto --> Protocol
```

### 包职责边界

| 包 | 职责 |
|---|---|
| `com.copydeep.keyslate` | 两大 Activity 入口（`CanvasActivity`、`RotationRecreateActivity`）、共享系统栏/挖孔/方向辅助（`WindowChromeHelper`）与应用元信息（`AppAboutInfo`） |
| `design` | 强 DPI 免疫度量 `UiMetrics`、深浅色语义令牌 `DesignTokens`（含 `StrokeTokens` / `SurfacePalette`）、连续曲率圆角 `SquircleDrawable`、动效规范 `MotionSpec`、统一现代弹窗体系 `KeySlateModals`（`KeySlateModalShell` / `ConfirmModal` / `AdbNightModeGuideModal`）与动态配置感知弹窗注册表 `ModalHost` |
| `i18n` | 纯 Kotlin 强类型双语层：`AppLanguage`（`SYSTEM` / `ZH_CN` / `EN`）、`LanguageResolver`（`SYSTEM` 严格仅将简体中文 `zh-Hans*`/`zh-CN`/`zh-SG` 解析为中文，其余均解析为英文）、全局 UI 文案表 `AppStrings` 及 84 项测试目录双语映射 `CatalogL10n` |
| `session` | 单向数据流 `SessionStore`、版本化配置持久化 `ConfigRepository`、临时会话覆写 `SessionOverlay`、三级系统深浅色控制器 `SystemNightModeController` |
| `protocol` | 84 项内置输入目录 `InputCatalog`、不可变字段规格 `FieldSpec`、客观 `EditorInfo` 解码器 `EditorInfoCodec`、故障策略与触发器模型及线程安全环形遥测存储 `TelemetryStore` |
| `editor` | 原生 `ProtocolEditText` 壳层、可组合 `InputConnectionPipeline`、`InputFilter` 怪癖实现、自定义 `CursorRenderer` 与 `PaperPatternRenderer` |
| `feature` | `stage`（纯净双槽白板）、`gesture`（双指拦截容器）、`appearance`（顶部悬浮控制板 `AppearanceSheetView`、吸顶容器 `DetentSheetLayout`、水平切页 `SwipeTabDeckLayout`、行内色板 `InlineColorControlRow`、矢量图标 `DeckGlyphView` 与双模式取色器 `ColorPickerModal`）、`bench`（零依赖视口按需挂载测试台 `TypeBenchView`、卡片、吸顶检查器、无 `EditText` 分组选择器与分组弹窗） |
| `automation` | 同步 `ContentProvider` RPC v1.0 入口（含 Release 方案 A 鉴权 `CallerAuthGate`）、参数强校验、显式生命周期 `HostRegistry` 与 Binder 线程事件驱动等待引擎 `WaitConditionEngine` |

---

## 二、Activity 生命周期与配置变更策略

两个 Activity 在 `AndroidManifest.xml` 中承担截然相反但互补的职责：

1. **`CanvasActivity`（不重建）**
   - 声明 `android:configChanges="density|fontScale|keyboard|keyboardHidden|locale|navigation|orientation|screenLayout|screenSize|smallestScreenSize|uiMode"`。
   - 旋转屏幕、修改系统 DPI（`wm density`）、放大系统字号、切换系统语言或切换深浅色时，白板文本、测试台状态与遥测流完整保留；在 `onConfigurationChanged` 或应用内切换语言时重算 `UiMetrics` / `AppStrings`，就地刷新全量视图与 `ModalHost` 中所有打开的弹窗。
2. **`RotationRecreateActivity`（刻意重建）**
   - 刻意省略 `orientation|screenSize`，使旋转屏幕或调用 `recreate()` 触发真实的 Activity 销毁与重建，并在 `onSaveInstanceState` 中持久化 `FieldSpec`、焦点态、软键盘可见态与 `recreateCount`，重建后通过 `onWindowFocusChanged` 精准恢复软键盘。
3. **`HostRegistry` 三态宿主路由**
   - 区分 `primary`（`CanvasActivity`）与 `overlay`（`RotationRecreateActivity`），并显式维护 `ATTACHED` / `RECREATING` / `DETACHED` 状态。
   - 当 `RotationRecreateActivity` 销毁重建时进入 `RECREATING` 窗口（最长 6 秒），避免过渡期间 RPC 被静默错误路由到后台的 `CanvasActivity`。

---

## 三、强 DPI 免疫与响应式布局体系（`UiMetrics`）

- **手机短边归一化**：直接基于原始屏幕物理像素，以 `DESIGN_SHORT_EDGE_PT = 390f` 归一化计算 `scale = shortDisplayPx / 390f`，所有控件尺寸与文字均通过 `TypedValue.COMPLEX_UNIT_PX` 应用，对 `adb shell wm density` 和系统 `fontScale` 100% 免疫。
- **平板 / 展开折叠屏**：当可信硬件短边物理尺寸 `>= 3.6 in` 时，改用人体工学 PPI 锁定缩放（`min(phoneScale, (shortAxisDpi / 160f) * 1.05f)`），避免控件等比膨胀，将多出的物理空间转化为更宽的响应式布局。
- **窄分屏防护**：窗口短边小于屏幕短边 75% 时平滑收紧缩放系数（下限 `0.82x`），并配合 `fitRowItemPx()` 防止 7 色板等密集行溢出。
- **响应式断点**：
  - `useWideSheetLayout`：`usableWidthPt >= 520pt` → 顶部控制板与取色器切换为紧凑宽屏布局（白板「外观」2 行、「高级」2×2、「工具」与「关于」单行分栏）。
  - `isCompactHeight`：`usableHeightPt < 520pt` → 启用超薄竖向间距，确保控制板完整悬浮于软键盘上方。
  - `useBenchLandscapeSidebar`：`isLandscape && usableWidthPt >= 600pt` → 测试台启用左侧单列导航栏 + 吸顶 2 栏检查器，并对称镜像较大一侧的挖孔安全边距。
  - `benchColumnCount`：卡片可用区域 `>= 780pt` 时启用双列卡片网格；单列卡片宽度 `>= 460pt` 且处于侧边栏模式时启用紧凑单行卡片头（`useBenchCompactCardHeader`）。

---

## 四、关键交互与协议不变量

1. **零光标跳动（`TwoFingerPullLayout`）**
   - 单指触摸在控制板关闭时完全透传子视图（零输入延迟）。
   - 第二指落屏（`ACTION_POINTER_DOWN` 且 `pointerCount == 2`）时立即拦截并向子视图派发 `ACTION_CANCEL`，从机制上杜绝 `EditText` 光标跳动与选择句柄弹出。
   - 重写 `requestDisallowInterceptTouchEvent` 为空操作，确保子级 `ScrollView`/`EditText` 单指滚动不会阻断双指下拉/上滑手势。
   - 出现第三指（`pointerCount >= 3`）时立即中止当前双指手势，让出系统三指截屏。
2. **控制板全程不抢焦点（`DetentSheetLayout` + `AppearanceSheetView`）**
   - 顶部悬浮卡片设置 `FOCUS_BLOCK_DESCENDANTS`，全部交互控件均保持 `isFocusable = false`。
   - 控制板展开期间，`DemoStageView.computeClearanceShiftPx()` 实时计算最小垂直避让位移，让当前光标行清晰暴露在卡片底部与软键盘顶部之间。
   - `SwipeTabDeckLayout` 维护按舞台排序的三段 Tab 列表（Demo：`[APPEARANCE, OPTIONS, ABOUT]`；Bench：`[TOOLS, OPTIONS, ABOUT]`），支持中途反向拖动的 1:1 邻页切换与高度实时插值。
3. **测试台视口按需挂载（`TypeBenchView`）**
   - 默认定位在首位的「全部」分组，但不预创建 84 枚 `EditText`：列表以轻量 `CardSlotView` 占位，首屏仅挂载开屏视口前 6/8 槽及当前焦点槽，其余卡片在滚动进入缓冲视口或被 RPC 精准定位时再按需实例化并缓存。
   - 样式刷新通过 `visualStyleVersion` 延迟同步给离屏缓存卡片，避免主题/DPI 切换时一次性重绘全部 84 枚视图。
4. **协议保真（`ProtocolEditText` + `InputConnectionPipeline`）**
   - `exactRawEditorInfo = true` 时在 `onCreateInputConnection` 中原样写入 `inputType` / `imeOptions` / `actionLabel` / `actionId` / `privateImeOptions`，绕过 `TextView` 自动规范化。
   - `clearNoEnterAction = true` 主动剥离多行 `TextView` 自动附加的 `IME_FLAG_NO_ENTER_ACTION`。
   - `CHAT_CLEAR_RESTART` 怪癖在主线程同步执行清空与 `restartInput()`，消除自动化立即读状态时的异步竞态。
   - `CursorRenderer` 在构造期即绑定单个持久 `DynamicCursorDrawable` 实例（规避 AOSP API 29+ 一次缓存光标 Drawable 的已知行为），并在 API 28 与方框/下划线模式使用自定义 Canvas 叠加绘制。
5. **状态隔离（`SessionStore`）**
   - 持久化配置（`CanvasConfig`）与自动化临时覆写（`SessionOverlay`）严格分离；`set_appearance` 默认 `persist = false`，不污染用户本地配置。
   - 用户在 UI 中主动修改某一字段时，仅清除该字段对应的 `SessionOverlay` 槽位，不误伤其他会话覆写项。
   - `SystemNightModeController` 使用代际单飞门控 `NightModeFlightGate`，防止取消或并发调用泄漏子进程或回传过期结果。

---

## 五、Release 构建、混淆与发版清单

### 签名、产物输出与 R8 策略

- **构建配置**：[app/build.gradle.kts](../app/build.gradle.kts) 开启 `isMinifyEnabled = true` 与 `isShrinkResources = true`，启用 V1/V2/V3 签名。
- **密钥隔离**：Release 签名密钥与签名配置不纳入版本控制，可通过环境变量或未纳入版本控制的本机配置文件注入；仓库内不硬编码任何本机绝对路径，且 `.gitignore` 已屏蔽 `dist/`、`*.apk`、`*.jks`、`*.keystore` 与 `*keystore.properties`。
- **产物输出**：保留 AGP 默认 `app/build/outputs/apk/{debug,release}/` 路径的同时，`assembleDebug` / `assembleRelease` 自动将规范命名 APK 及 Release R8 混淆映射表同步输出至仓库根目录的 `dist/`。
- **混淆规则**：[app/proguard-rules.pro](../app/proguard-rules.pro) 保留所有导出组件（`CanvasActivity`、`RotationRecreateActivity`、`KeySlateTestProvider`）、协议相关枚举成员以及 `R$id` 字段名，确保 Release 包的 15 个 RPC 方法与 61 个 UIAutomator 稳定 ID 与 Debug 包 100% 一致。

### 发版前自检清单

1. 更新 [app/build.gradle.kts](../app/build.gradle.kts) 中的 `versionCode` / `versionName`（`AppAboutInfo` 自动读取 `versionName`）与 [CHANGELOG.md](../CHANGELOG.md)。
2. 确认 [AppAboutInfo.kt](../app/src/main/java/com/copydeep/keyslate/AppAboutInfo.kt) 中的版本回退值与外链（`GITHUB_REPO_URL`、`BILIBILI_HOME_URL`）准确无误。
3. 运行完整验证：
   ```bash
   gradle testDebugUnitTest assembleDebug assembleRelease assembleDebugAndroidTest
   ```
4. 安装正式签名 Release APK 并执行端到端真机自动化冒烟与关键界面检查：
   ```bash
   python tools/keyslate_driver.py install --release
   python tools/examples/smoke_ime_suite.py
   ```
5. 验证 UIAutomator 控件 ID、竖屏/横屏及浅色/深色观感无异常后打 Tag 发布。
