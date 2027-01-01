# Changelog

All notable changes to **KeySlate** (`com.copydeep.keyslate`) are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.0] - 2026-12-31

KeySlate 首个正式版本，统一包名为 `com.copydeep.keyslate`，自动化测试协议定版为 **Protocol v1.0**。

### Added

- **纯净演示白板（`DEMO`）**
  - 全屏无干扰演示画布，支持 16–60 pt 字号调节（步进、长按加速、水平拖动数值速调）。
  - 支持 4 种自定义光标样式（圆角竖线、常规细线、终端方块、终端下划线）与隐藏光标/选择句柄模式，适配 Android 9–16（API 28–36）及双语/RTL 文本定位。
  - 支持纯色与随文本 1:1 滚动的横线纸背景及自适应对比度滚动条。
  - 浅色 / 深色双套独立持久化外观配置与 3×7 可自定义色板，长按色点唤起「色谱 / RGB」双模式取色器。
  - 支持状态栏隐藏与顶部空间回收，以及控制板展开时的智能垂直避让位移。
  - 按需支持双槽独立输入框焦点沙盒（`primary` / `secondary`），用于自动化验证真实跨框切焦。

- **双指交互与顶部悬浮控制板**
  - 零光标跳动的双指下拉 1:1 跟手控制板、双指上滑失焦收键盘，三指触屏立即让出以避让系统截屏。
  - 演示页（`外观 | 高级 | 关于`）与测试台（`工具 | 高级 | 关于`）统一三段式控制板，支持 1:1 跟手左右滑动切换 Tab，全程非聚焦不收起软键盘。
  - 「关于」页展示应用图标、版本徽章（`v1.0.0`）、作者（`CopyDeep`）、协议徽章（`MIT`）以及一键复制的 GitHub 仓库与哔哩哔哩主页入口，支持竖屏双段与横屏超薄单行自适应布局。
  - 「高级 / More」页内置「跟随系统 / 简体中文 / English」三段式非聚焦语言切换，实现全界面、弹窗与 84 项测试目录的零重建实时热切换（「跟随系统」仅将简体中文解析为简体中文，其余语言含繁中均显示为英文）。
  - 快捷切换系统深浅色（支持 Root、ADB `WRITE_SECURE_SETTINGS` 与内置一键复制 ADB 命令指引三级回退）。

- **多字段输入协议测试台（`BENCH`）**
  - 内置 8 大类、共 84 项（含 38 项核心）标准与真实生态边界 `EditorInfo` 输入用例，默认定位在首位「全部」分组并按视口按需挂载卡片。
  - 吸顶实时 `EditorInfo` / `InputConnection` 事实检查器，提供十六进制位掩码解码、23 项调用计数、可展开事件流与组内 `‹ ›` 步进切换。
  - 零输入框的按序自定义分组选择器，支持创建、编辑成员顺序、重命名、删除与持久化。
  - 统一清空 / 清事件语义与所见即所得分组统计栏；横屏与平板自适应左侧导航栏、双栏检查器与双列卡片布局。

- **真实旋转重建测试页（`ROTATION_RECREATE`）**
  - 独立页面不拦截方向与尺寸变更，支持手动触发重建或物理旋转以真实触发 `onFinishInput -> rebuild -> onStartInputView`，验证 IME 组合态、聚焦与软键盘恢复。
  - 支持竖屏上下布局与横屏对称防挖孔分栏布局，并支持双指上滑失焦。

- **自动化协议 Protocol v1.0 与零依赖 Python SDK**
  - 导出自动化测试 `ContentProvider`（`content://com.copydeep.keyslate.test`），提供 15 个同步 RPC 方法（`describe`, `ping`, `list_fields`, `manage_groups`, `get_state`, `wait_for`, `prepare_case`, `edit_action`, `host_action`, `ui_action`, `set_appearance`, `set_clipboard`, `reset_session`, `batch`, `session_bridge`）。
  - 支持 `payloadB64` + `jsonB64` 零转义传输、`LocalServerSocket` 高速持久会话桥（`fast_session()`）、载荷安全截断与 `textSha256` 校验、6 种可组合宿主怪癖（`quirks`）、方法级故障策略注入（`icPolicy`）、12 种事件触发式宿主干预（`triggers`）与会话级语言切换。
  - 正式签名 Release APK（约 690 KB）完整保留全部 15 个 RPC 方法与 61 个稳定 View Resource ID，并内置 Release 调用方鉴权守卫（放行 ADB Shell、Root、本应用及同签名调用方）。
  - 提供零依赖 Python SDK / CLI（`tools/keyslate_driver.py`）、离线单元测试（`tools/test_keyslate_driver.py`）与端到端真机冒烟示例（`tools/examples/smoke_ime_suite.py`）。

- **视觉与缩放一致性**
  - 强 DPI 与系统 `fontScale` 免疫自适应缩放体系、深浅色语义视觉规范、连续曲率圆角与统一现代弹窗交互。
  - 提供完整的用户使用指南与 [Protocol v1.0 接口档案](docs/PROTOCOL_V1.md)。
