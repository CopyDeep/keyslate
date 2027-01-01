# KeySlate 自动化测试与 Protocol v1.0 契约手册

KeySlate（`com.copydeep.keyslate` v1.0.0）是一个**输入法无关（IME-Agnostic）、强 DPI 免疫的 Android 输入协议测试台与演示白板**，在自动化测试体系中定位为纯粹的**「协议事实层」**：

- **只负责造场景与报事实**：精确构造标准与真实生态野生 `EditorInfo` 位掩码、任意叠加 6 种命名怪癖（`EditorQuirk`）与方法级故障策略（`icPolicy`）、事件触发式宿主干预（`triggers`）、双槽真切焦与可真实销毁重建的旋转 Activity，并客观记录 23 项 `InputConnection` 指标与有序事件流。
- **全 App 代码可控 & Release 包零折损**：除输入协议测试外，外部代码可控制本 App 的全部核心界面操作；**正式签名且开启 R8 压缩的 Release APK（约 690 KB）完整保留全部 15 个 RPC 方法与 61 个稳定 View Resource ID**，并启用 Release 鉴权守卫（仅允许 ADB Shell、Root、同签名测试包及本应用自身调用），无需使用 Debug 包即可通过 ADB / Python 驱动安全开展真机 IME 自动化测试。

---

## 一、快速上手

### 1. 零依赖 Python CLI（推荐）

仓库内置 [tools/keyslate_driver.py](../tools/keyslate_driver.py)（仅用 Python 标准库），全程采用 **`payloadB64` + `jsonB64`** 传输，彻底规避 Windows PowerShell / Git Bash / ADB 的引号与中文转义问题。

```bash
# 安装 Debug APK（默认）或正式 Release APK（ColorOS 安全 --no-streaming）
python tools/keyslate_driver.py install
python tools/keyslate_driver.py install --release

# 查看协议自描述与设备状态
python tools/keyslate_driver.py describe
python tools/keyslate_driver.py ping

# 查看 / 切换当前默认输入法
python tools/keyslate_driver.py imes
python tools/keyslate_driver.py set-ime com.example.ime/.ExampleImeService

# 列出内置分类、自定义分组或指定组内的测试字段
python tools/keyslate_driver.py groups list
python tools/keyslate_driver.py fields --group password_privacy

# 原子准备用例并等待 InputConnection 就绪
python tools/keyslate_driver.py prepare --field text_email --text "你好" --wait-ic

# 运行全链路真机冒烟示例（分类遍历 + 双槽切焦 + 分组/UI 控制 + 旋转重建）
python tools/examples/smoke_ime_suite.py
```

### 2. Python SDK 脚本示例

```python
from tools.keyslate_driver import KeySlateClient

client = KeySlateClient()
client.ensure_ready()

# 推荐使用 fast_session()：1 次握手开启 SO_PEERCRED + Token 鉴权的 LocalServerSocket 通道
# 与常驻 adb shell 输入通道，单次 RPC 从 ~1s（每次启动 content 进程）降至 ~3-8ms，
# 退出 with 块自动关闭桥接并清理 adb forward（旧版 APK 自动无感降级回 content call）
with client.fast_session():
    # 0) 单次 batch RPC 批量执行多步协议操作（最多 128 步，compact=True 可精简返回体）
    sweep = client.batch(
        [{"method": "prepare_case", "payload": {"fieldId": fid, "showIme": True, "waitForInputConnection": True}}
         for fid in ("text_password", "text_email", "action_send_multiline")],
        compact=True,
    )
    assert sweep["ok"] and sweep["completedSteps"] == 3

    # 1) 按内置分类或自定义分组遍历测试（共 84 项，核心 38 项）
    for idx, total, meta, state in client.iter_group("ime_actions", show_ime=True, wait_for_ic=True):
        ime_box = client.ime_rect(state)  # 根据 geometry 自动换算软键盘区域
        print(f"[{idx+1}/{total}] {meta['id']} ime={ime_box}")

# 2) 双槽真切焦（独立 View ID，真实触发 onFinishInputView -> onStartInput(restarting=false)）
client.prepare_dual_slot(
    primary={"fieldId": "text_password", "text": "pw"},
    secondary={
        "fieldId": "text_multiline_default",
        "icPolicy": {"nullContextMethods": ["getSurroundingText"], "allowRegex": "^[a-zA-Z ]*$"},
        "triggers": [{"onEvent": "set_composing", "afterCount": 2, "action": "cancel_composing"}],
    },
    focus_slot="primary",
)
client.focus(slot="secondary")

# 3) 旋转页真实销毁重建并等待恢复
client.launch_stage("rotation_recreate", field_id="text_email")
recreated = client.recreate_rotation(wait_for_ready=True, timeout_ms=5000)
assert recreated["host"]["recreateCount"] >= 1
client.close_rotation(wait_for_ready=True)
client.reset()
```

### 3. Kotlin `androidTest` 跨进程调用与权限矩阵

| 场景 | 目标包 | 推荐调用路径 |
|---|---|---|
| PC / CI / Agent / Shell 脚本 | **Release** / Debug | `tools/keyslate_driver.py` 或 `adb shell content call`（`SHELL_UID`，直接放行） |
| 外部 `androidTest` 跨进程测试 **Debug 版**或**同签名 Release 版** | Debug / 同签名 Release | `ContentResolver.call()` 直接同步调用 |
| 外部不同签名 `androidTest` 测试官方 **Release 版** | **Release** | 通过 `InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("content call ...")` 走 `SHELL_UID`（进程内直连会被拦截并返回 `PERMISSION_DENIED`） |

在 **Android 11（API 30）+** 的外部测试 App（如输入法工程的 `androidTest` Manifest）中使用 `ContentResolver.call()` 时，需先声明包可见性：

```xml
<queries>
    <provider android:authorities="com.copydeep.keyslate.test" />
</queries>
```

随后在 **Debug 版或同签名 Release 版** KeySlate 上可通过 `ContentResolver.call()` 同步调用：

```kotlin
val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
val uri = Uri.parse("content://com.copydeep.keyslate.test")
val payload = JSONObject()
    .put("fieldId", "action_send_multiline")
    .put("focus", true)
    .put("showIme", true)
    .put("waitForInputConnection", true)
    .toString()
val res = resolver.call(uri, "prepare_case", null, Bundle().apply { putString("payload", payload) })!!
val json = JSONObject(res.getString("json")!!)
```

---

## 二、传输协议与信封约定（Protocol v1.0）

- **Provider Authority / URI**：`content://com.copydeep.keyslate.test`（`KeySlateTestProvider`，`android:exported="true"`）
  - **Debug 包（`FLAG_DEBUGGABLE`）**：对所有本地测试进程开放。
  - **Release 包（鉴权方案 A）**：校验 `Binder.getCallingUid()`，仅放行 **ADB Shell（`SHELL_UID`）**、**Root（`ROOT_UID`）**、**本应用自身（`myUid()`）** 及 **同签名测试应用（`SIGNATURE_MATCH`）**；未授权第三方应用调用返回 `PERMISSION_DENIED`。
- **请求编码（任选其一，优先级从高到低）**：
  1. Bundle extra `payloadB64`：UTF-8 JSON 的标准 Base64 编码字符串（**推荐**，纯 ASCII 零转义）
  2. Bundle extra `payload`：原始 JSON 字符串
  3. `arg` 参数：支持 `b64:<base64-utf8-json>` 或 `{...}` JSON 字符串
  4. 扁平 Bundle extras（如 `--extra fieldId:s:text_email`），会与解析后的 JSON 对象合并（JSON 中已有字段优先；仅结构化白名单键会自动按 JSON 对象/数组解析，普通文本如 `text` 原样保留）
- **响应 Bundle 固定头字段**：
  - `ok`（`Boolean`）：调用是否成功
  - `protocolVersion`（`String`）：固定 `"1.0"`
  - `errorCode`（`String`）：见下方错误码表
  - `errorMessage`（`String`，仅失败时存在）：具体错误描述
  - `seq`（`Long`）：当前目标编辑器的最新事件序号
  - `json`（`String`，默认模式返回）：完整结构化响应 JSON
  - `jsonB64`（`String`，当请求含 `"responseEncoding": "base64"` 时返回）：`json` 的单行 UTF-8 Base64 编码（此时不再重复下发 `json` 以减半 Binder 载荷）

### 载荷预算与安全上限

为避免超长粘贴（如 5K+ 字符用例）触发 Android Binder `TransactionTooLargeException`，`get_state` 与带快照返回的接口受以下上限保护：

| 参数 | 默认值 | 允许上限 | 说明 |
|---|---|---|---|
| `maxTextChars` | `4096` | `65536` | 返回文本截断长度；同时始终返回完整 `textLength`、`textTruncated` 与 `textSha256` |
| `maxEvents` | `64` | `256` | 单次返回的最新事件条数；事件环形缓冲区总容量为 `256` |
| `timeoutMs` | `3000` | `30000` | `wait_for` / `waitForInputConnection` / `waitForReady` 等待上限（毫秒） |
| 主线程派发超时 | `4000` | — | 单次主线程同步动作超时返回 `MAIN_THREAD_TIMEOUT` |

### 错误码规范（`errorCode`）

| ErrorCode | 含义 |
|---|---|
| `OK` | 调用成功 |
| `UNKNOWN_METHOD` | 未识别的 RPC 方法名 |
| `INVALID_JSON` | `payload` / `payloadB64` / `arg` JSON 语法错误 |
| `INVALID_ARGUMENT` | 参数缺失、枚举非法、正则非法、数值越界或出现 `NaN`/`Infinity` |
| `FIELD_NOT_FOUND` | 指定的 `fieldId` 或自定义 `groupId` 不存在 |
| `HOST_NOT_ATTACHED` | 未检测到存活的 `CanvasActivity` 或 `RotationRecreateActivity` 宿主 |
| `HOST_RECREATING` | `RotationRecreateActivity` 正处于销毁重建过渡窗口中（可配合 `wait_for(hostReady=true)` 等待） |
| `MAIN_THREAD_TIMEOUT` | 主线程阻塞导致同步调度超时 |
| `CLIPBOARD_ERROR` | 剪贴板服务不可用或读写失败 |
| `PERMISSION_DENIED` | Release 包下调用方 UID 不属于 ADB Shell、Root、本应用或同签名应用 |
| `INTERNAL_ERROR` | 未预期的内部异常 |

---

## 三、RPC 方法总表（15 个方法）

| Method | 说明 | 关键参数 |
|---|---|---|
| `describe` | 返回协议版本、全部方法说明、分类、光标/纹理/语言枚举、`resolvedLanguage`、`quirks`、`icPolicy`、`triggerActions`、`eventTypes`、`stages`、`errorCodes` 与载荷上限 | 无 |
| `ping` | 检查应用版本、`hostState`（`ATTACHED` / `RECREATING` / `DETACHED`）、当前 `stage`、`recreateCount`、设备尺寸、DPI/缩放比与当前默认 IME | 无 |
| `list_fields` | 列出内置目录与中立解码 `decodedEditorInfo`（`title` / `specLabel` / `description` 跟随当前 App 生效语言，并附带 `resolvedLanguage`） | `scope` (`all`/`core`), `category`, `group`（自定义组 ID/名称或分类键，保持原序）, `quirk` |
| `manage_groups` | 查询内置分类（名称跟随当前 App 生效语言）并增删改查用户自定义测试组（实时同步 UI 与持久化） | `action` (`list`/`create`/`update`/`rename`/`delete`), `groupId`, `name`, `fieldIds[]` |
| `get_state` | 返回原子快照：`host`（含完整 UI 状态）、`geometry`、`appearance`（含 3×7 色板）、`editor`（含 `textSha256`、`metrics`、`events`） | `fieldId`, `slot` (`primary`/`secondary`), `sinceSeq`, `maxEvents`, `maxTextChars`, `includeEvents` |
| `wait_for` | 在 Binder 线程事件驱动等待，条件满足或超时即返回最新快照与 `matched`/`waitedMs` | `fieldId`, `slot`, `sinceSeq`, `eventTypes[]`, `textEquals`, `textContains`, `composingEmpty`, `imeVisible`, `focused`, `minInputConnectionCount`, `minRecreateCount`, `hostReady`, `expectedStage`, `timeoutMs`, `maxEvents`, `maxTextChars` |
| `prepare_case` | 单次原子准备测试场景（支持单槽、双槽真切焦、自定义原始位掩码、多 Quirk、`icPolicy`、`triggers`、旋转页） | `stage`, `slot`, `dualSlot`, `secondary{}`, `fieldId` 或自定义位掩码 (`inputType`, `imeOptions`, `exactRaw`, `clearNoEnterAction`, `actionLabel`, `actionId`, `privateImeOptions`, `maxLength`, `multiLine`, `isPassword`), `quirks[]`, `icPolicy{}`, `triggers[]`, `note`, `appearance{}`, `clipboard{}`, `text`/`textB64`, `selectionStart`, `selectionEnd`, `useSample`, `clear`, `resetEvents`, `focus`, `showIme`, `waitForInputConnection`, `timeoutMs` |
| `edit_action` | 执行编辑与焦点操作 | `action` (`set_text`/`insert_text`/`delete_range`/`clear`/`set_selection`/`reset_events`/`focus`/`unfocus`), `fieldId`, `slot`, `scope` (`active`/`all`), `text`/`textB64`, `offset`, `start`, `end`, `selectionStart`, `selectionEnd`, `resetEvents`, `keepFocus`, `restartIme`, `showIme` |
| `host_action` | 主动触发宿主侧协议事件、旋转重建或页面切换 | `action` (`toggle_password`/`restart_input`/`fill_sample`/`select_all`/`replace_text`/`cancel_composing`/`finish_composing`/`clear_clipboard`/`recreate`/`set_orientation`/`close_rotation`/`reset_demo_field`/`launch_stage`/`set_bench_filter`), `fieldId`, `slot`, `visible`, `stage`, `category`, `orientation` (`portrait`/`landscape`/`sensor`/`unspecified`), `waitForReady`, `text`/`textB64`, `start`, `end` |
| `ui_action` | 控制 App 内核心界面交互 | `action` (`open_deck`/`close_deck`/`deck_tab`/`expand_color_row`/`bench_step`/`bench_fill_samples`/`bench_inspector`/`bench_picker`/`open_tools`/`dismiss_modals`/`back`/`set_system_night_mode`), `tab` (`appearance`/`tools`/`options`/`about`), `row` (`text`/`cursor`/`background`/`none`), `direction` (`next`/`prev`), `index`, `expanded`, `open`, `groupId`, `dark`, `showIme`, `timeoutMs` |
| `set_appearance` | 会话级或持久化外观、语言与色板控制（默认 `persist=false`，不污染用户配置） | `targetMode` (`current`/`light`/`dark`), `backgroundColor`, `backgroundPattern` (`none`/`ruled`), `textColor`, `fontSize` (16–60), `cursorShape` (`ios_bar`/`thin_bar`/`terminal_block`/`terminal_underline`), `cursorColor`, `cursorVisible`, `centered`, `hideStatusBar`, `reclaimStatusBarSpace`, `twoFingerSwipeUpUnfocus`, `autoFocusOnLaunch`, `language` (`system`/`zh_cn`/`en`), `replaceSwatch{row,index,color}`, `textPalette[]`, `cursorPalette[]`, `backgroundPalette[]`, `resetProfile`, `resetDemoField`, `clearOverrides`, `persist` |
| `set_clipboard` | 写入普通/敏感剪贴板、清空剪贴板或读取当前剪贴板内容与元信息 | `text`/`textB64`, `sensitive`, `clear`, `read` |
| `reset_session` | 一键幂等恢复默认纯净白板、关闭双槽/控制板/弹窗、清空会话覆写/模拟策略与遥测 | 无 |
| `batch` | 单次顺序执行最多 128 步 RPC（禁止嵌套），适合高频多字段遍历与批量状态构造 | `steps[{method, payload, compact}]`, `stopOnError`, `compact` |
| `session_bridge` | 按需启停高速 `LocalServerSocket` 持久 RPC 桥（默认关闭；内核 `SO_PEERCRED` + 128-bit Token 双重鉴权，空闲超时自动关闭） | `action` (`start`/`status`/`stop`), `idleTimeoutMs` (10s–600s) |

---

## 四、内置目录分类、怪癖、故障策略与触发器

### 1. 8 大内置分类（共 84 项，核心 38 项）

| `category` key | 中文名称 | 总数 | 典型测试目的 |
|---|---|---:|---|
| `text_basic` | 基础文本 | 10 | 默认多行/单行、短/长消息、`IME_MULTI_LINE`、自动纠错/补全、禁用联想、API 33 转换建议 |
| `text_caps` | 大小写与冲突控制 | 6 | 全大写/词首/句首大写，及邮箱/URI/密码与大写标志的冲突屏蔽 |
| `text_semantic` | 语义文本变体 | 10 | 邮箱、网页邮箱、URL、人名、邮寄地址、音标、列表筛选、网页文本框 |
| `password_privacy` | 密码与隐私标志 | 5 | 文本密码、网页密码、明文密码、数字 PIN、`IME_FLAG_NO_PERSONALIZED_LEARNING` |
| `number_phone_time` | 数字、电话与时间 | 10 | 纯数字、正负号（验证与 `CAP_CHARACTERS` 同位无冲突）、小数、`FORCE_ASCII`、脏多行位、电话、日期时间 |
| `ime_actions` | 回车动作键 (`ImeOptions`) | 21 | 搜索/发送/前往/完成/下一项/上一项/无动作、多行清除 `NO_ENTER_ACTION`、隐式导航、自定义文案、无效/保留动作码 |
| `ime_flags_edge` | 真实生态与协议边界 | 14 | 直播间无类多行发送 `0x20000`、Termux `0x80090`、无类密文、未知输入类 `0xF`、限长截断、OTP、`TYPE_NULL` |
| `behavior_sandbox` | 编辑器行为与交互沙盒 | 8 | 严格裸终端、Termux 空回显、发后清空重启、Filter 强改写、WebView 空 Span、Emoji 字素簇、AutoCaps 句界、5200+ 字符大粘贴 |

### 2. 6 种可组合宿主怪癖（`quirks[]`）

- `raw_strict`：上下文查询返回 `null`，`deleteSurrounding*` / `setSelection` 返回 `false`
- `empty_echo_raw`：`getTextBeforeCursor` / `getTextAfterCursor` 返回 `""`，`getSurroundingText` 返回空文本
- `chat_clear_restart`：`performEditorAction` 同步清空输入并调用 `imm.restartInput()`（零异步竞态）
- `uppercase_strip_space`：附加 `InputFilter` 实时转大写并去除空白，记录 `quirk_triggered`
- `webview_empty_composing`：`setComposingText("")` 时折叠空 composing region
- `password_rebind`：切换明密文时真实变更 `inputType` 变体并重连 IME

### 3. 方法级策略注入（`icPolicy{}`）

- `nullContextMethods[]` / `emptyContextMethods[]`：
  `getTextBeforeCursor`, `getTextAfterCursor`, `getSelectedText`, `getSurroundingText`, `getExtractedText`, `takeSnapshot`, `getCursorCapsMode`
- `rejectMethods[]`：
  `commitText`, `setComposingText`, `setComposingRegion`, `finishComposingText`, `deleteSurroundingText`, `deleteSurroundingTextInCodePoints`, `replaceText`, `setSelection`, `performEditorAction`, `sendKeyEvent`, `requestCursorUpdates`, `commitContent`
- `allowRegex`（整框匹配拒收）/ `rejectRegex`（匹配片段剥离）
- `clampSelectionMax`（强行钳位 `setSelection` 上限）

### 4. 事件触发规则（`triggers[]`）

在捕获到第 `afterCount` 次指定 `onEvent` 后（支持 `delayMs` 与 `repeat`）自动执行宿主干预并记录 `trigger_fired` 事件：

- 支持的 `action`（12 种）：`cancel_composing`、`finish_composing`、`clear`、`clear_and_restart`、`replace_text`、`insert_text`、`delete_range`、`set_selection`、`restart_input`、`toggle_password`、`unfocus`、`focus_other_slot`。

---

## 五、全景遥测快照（`get_state`）

- **`host`**：`state`、`isResumed`、`stage`、`deckOpen`、`deckTab`、`expandedColorRow`、`benchFilter`、`benchVisibleCount`、`benchFocusedIndex`、`inspectorExpanded`、`pickerOpen`、`openModalCount`、`requestedOrientation`、`customGroupCount`、`dualSlotActive`、`activeSlot`、`recreateCount`、`lastEventFieldId`
- **`geometry`**：`screenWidthPx`、`screenHeightPx`、`usableWidthPx`、`usableHeightPx`、`rotationDegrees`、`densityDpi`、`fontScale`、`effectiveScale`、`imeVisible`、`imeBottomInsetPx`、`editorBoundsPx`、`cursorScreenRectPx`、`canvasVisibleRectPx`、`currentIme`
- **`appearance`**：`isSystemDark`、`backgroundHex`、`backgroundPattern`、`textColorHex`、`fontSize`、`cursorShape`、`cursorColorHex`、`cursorVisible`、`centered`、`statusBarHidden`、`reclaimStatusBarSpace`、`statusBarSpaceReclaimed`、`twoFingerSwipeUpUnfocus`、`autoFocusOnLaunch`、`language`、`resolvedLanguage`、`hasSessionOverlay`、`textPalette[]`、`cursorPalette[]`、`backgroundPalette[]`
- **`editor`**：`fieldId`、`fieldTitle`、`specLabel`、`quirks[]`、`icPolicy`、`activeTriggerCount`、`slot`、`viewId`、`viewIdHex`、`callerNote`、`text`、`textLength`、`textTruncated`、`textSha256`、`isEmpty`、`selectionStart`、`selectionEnd`、`composingStart`、`composingEnd`、`composingText`、`hasComposing`、`isFocused`、`isCursorVisible`、`inputConnectionCount`、`actualEditorInfo`、`decodedEditorInfo`、`metrics`、`latestSeq`、`totalBufferedEvents`、`eventsTruncated`、`events[]`
- **23 项 `metrics` 计数**：`contextReadCount`（汇总 5 项读取）及 `getTextBeforeCursorCount`、`getTextAfterCursorCount`、`getSelectedTextCount`、`getSurroundingTextCount`、`getExtractedTextCount`、`setSelectionCount`、`batchEditCount`、`commitTextCount`、`setComposingCount`、`setComposingRegionCount`、`finishComposingCount`、`deleteSurroundingCount`、`replaceTextCount`、`commitCorrectionCount`、`commitContentCount`、`editorActionCount`、`keyEventCount`、`requestCursorUpdatesCount`、`contextMenuActionCount`、`privateCommandCount`、`textChangedCount`、`selectionChangedCount`、`triggerFiredCount`。
- **23 种 `eventTypes`**：`input_connection_created`、`commit_text`、`commit_newline`、`set_composing`、`set_composing_region`、`finish_composing`、`delete_surrounding`、`replace_text`、`commit_correction`、`commit_content`、`set_selection`、`batch_edit`、`editor_action`、`key_event`、`request_cursor_updates`、`context_menu_action`、`private_command`、`text_changed`、`selection_changed`、`restart_input`、`quirk_triggered`、`trigger_fired`、`cleared`。

---

## 六、启动 Intent Extras 与稳定 View Resource ID

### Launch Intent Extras（`am start -n com.copydeep.keyslate/.CanvasActivity ...`）

| Extra | 类型 | 说明 |
|---|---|---|
| `resetSession` | `Boolean` | 启动时重置全部会话覆写与遥测 |
| `stage` | `String` | 指定落地舞台：`demo` / `bench` / `rotation_recreate` |
| `fieldId` | `String` | 指定初始字段 ID |
| `text` | `String` | 预填初始文本 |
| `focus` | `Boolean` | 是否主动聚焦（传入后会覆盖默认自动聚焦逻辑） |
| `showIme` | `Boolean` | 配合 `focus=true` 控制是否弹出软键盘 |

### 稳定 View Resource ID（Debug 与 Release R8 包均完整保留）

- **根容器与顶部控制板**：`keyslate_pull_layout`, `keyslate_stage_host`, `deck_btn_appearance`, `deck_btn_options`, `deck_btn_about`, `deck_btn_demo`, `deck_btn_bench`, `deck_btn_color_mode`, `deck_btn_tools`, `deck_tool_clip_normal`, `deck_tool_clip_sensitive`, `deck_tool_rotation`, `deck_about_github_btn`, `deck_about_bilibili_btn`
- **演示白板（含双槽）**：`demo_stage_root`, `demo_editor`, `demo_editor_secondary`
- **外观与高级控制项**：`appearance_sheet_root`, `appearance_sheet_grabber`, `appearance_font_minus_btn`, `appearance_font_plus_btn`, `appearance_font_value`, `appearance_font_reset_btn`, `appearance_cursor_hide_btn`, `appearance_reset_btn`, `advanced_two_finger_unfocus_row`, `advanced_auto_focus_row`, `advanced_hide_status_bar_row`, `advanced_reclaim_status_bar_row`, `advanced_language_row`, `advanced_language_system_btn`, `advanced_language_zh_btn`, `advanced_language_en_btn`, `advanced_reset_field_row`
- **协议测试台**：`bench_root`, `bench_filter_bar`, `bench_add_group_btn`, `bench_categories_toggle_btn`, `bench_inspector_bar`, `bench_inspector_title`, `bench_inspector_meta`, `bench_inspector_event`, `bench_inspector_prev_btn`, `bench_inspector_pos_text`, `bench_inspector_next_btn`, `bench_inspector_toggle_btn`, `bench_inspector_reset_btn`, `bench_inspector_events_log`, `bench_summary_bar`, `bench_summary_text`, `bench_edit_group_btn`, `bench_clear_btn`, `bench_list_container`, `bench_group_picker_root`, `bench_picker_select_all_btn`, `bench_picker_select_none_btn`, `bench_picker_save_btn`
- **旋转重建页**：`rotation_stage_root`, `rotation_stage_status`, `rotation_stage_editor`, `rotation_recreate_btn`
