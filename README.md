# KeySlate

<p align="center">
  <img src="https://img.shields.io/badge/version-v1.0.0-007AFF" alt="v1.0.0">
  <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/license-MIT-blue" alt="MIT">
  <img src="https://img.shields.io/badge/protocol-v1.0-orange" alt="Protocol v1.0">
</p>

<p align="center">
  <b>简体中文</b> · <a href="README_EN.md">English</a>
</p>

**KeySlate**（`com.copydeep.keyslate`）是一款专为 Android 打造的**极简演示白板**与**输入法协议测试台**。

它采用纯原生 Android View 实现，安装包体积仅约 **690 KB**，兼顾日常干净录屏演示与专业输入法兼容性验收：支持 **中英双语实时热切换**，内置覆盖 **8 大类、84 项** 输入场景的多字段协议测试台，并提供面向自动化脚本、设备端测试与 AI Agent 的 **Protocol v1.0** 同步 RPC 通道及零依赖 Python SDK/CLI。

| 项目 | 说明 |
|---|---|
| **当前版本** | `v1.0.0` |
| **包名** | `com.copydeep.keyslate` |
| **系统支持** | Android 9+（`minSdk 28` / `targetSdk 36`） |
| **构建目标** | `compileSdk 37` / Java 17 / Gradle 9.x |
| **架构支持** | `arm64-v8a`（通用纯 DEX） |
| **自动化协议** | Protocol v1.0（`content://com.copydeep.keyslate.test`） |
| **开源协议** | [MIT License](LICENSE) |

> **仓库说明**：本仓库为 KeySlate 的公开源码仓库，包含完整 Android 应用源码、使用指南、[Protocol v1.0 接口档案](docs/PROTOCOL_V1.md)、架构与自动化测试文档及零依赖 Python 驱动工具；正式签名 APK 通过 **GitHub Releases** 发布。

---

## 界面预览

<p align="center">
  <img src="docs/screenshots/01-demo-light-deck.webp" alt="浅色演示白板与展开顶部外观控制板" width="30%" />
  &nbsp;
  <img src="docs/screenshots/02-demo-dark-swatch.webp" alt="深色演示白板、终端方块光标与展开光标色板胶囊" width="30%" />
  &nbsp;
  <img src="docs/screenshots/03-bench-light-inspector.webp" alt="协议测试台竖屏与吸顶实时事件流检查器" width="30%" />
</p>

<p align="center">
  <img src="docs/screenshots/04-bench-dark-landscape.webp" alt="协议测试台深色横屏左侧导航与双栏检查器" width="92%" />
</p>

<p align="center">
  <sub>左至右：浅色横线纸白板 + 悬浮控制板 · 深色白板 + 终端方块光标与 7 色胶囊 · 竖屏 84 项协议测试台与实时事件流；下：深色横屏左侧导航与双栏检查器</sub>
</p>

---

## 核心特性

- **纯净演示白板（`DEMO`）**
  - 全屏无干扰输入画布，支持 **16–60 pt** 字号调节（步进、加速长按、水平拖动字号数值速调）、4 种光标形态（圆角 / 细线 / 终端方块 / 终端下划线）+ 隐藏光标与句柄、纯色 / 随文本 1:1 滚动的横线纸背景，以及浅色 / 深色双套独立持久化外观配置（含 3×7 可自定义色板与「色谱 / RGB」双模式取色器）。
  - 强 DPI 与系统 `fontScale` 免疫（手机按短边物理尺度归一化，平板与折叠屏按物理 PPI 锁定控件尺寸），在修改 `wm density` 或开启系统超大字体时依然保持一致观感与可点按热区。
  - 支持状态栏隐藏与顶部空间回收，适配纯净演示与录屏。
- **零光标跳动双指交互**
  - **双指下拉**：在白板或测试台任意位置双指下拉 1:1 跟手呼出顶部悬浮控制板；第二指落屏瞬间拦截事件，杜绝光标跳动与选区误触。
  - **双指上滑**：快速失焦并收起软键盘（可在「高级」页开关）。
  - **三指自动让出**：检测到三指触屏立即中止手势，不干扰系统三指截屏。
  - 顶部控制板全程不抢焦点，调字号、换颜色、切语言、切工具、看关于均不会收起软键盘。
- **中英双语实时热切换**
  - 「高级 / More」页内置 **跟随系统 / 简体中文 / English** 三段式语言切换，点击秒切不重建页面、不收起软键盘，涵盖全部界面、弹窗与 84 项测试目录。
  - 「跟随系统」仅将简体中文系统（`zh-Hans*` / `zh-CN` / `zh-SG`）显示为简体中文，其余语言环境（含繁中 `zh-TW` / `zh-HK`）均自动显示为英文。
- **多字段输入协议测试台（`BENCH`）**
  - 默认定位在首位「全部」分组并采用视口按需挂载，内置 **84 项**（含 **38 项核心用例**）标准与真实生态边界 `EditorInfo` 输入框，覆盖基础文本、大小写冲突位、语义变体、密码隐私、数字电话时间、回车动作键、畸形无类位掩码与宿主行为沙盒。
  - 吸顶实时 `EditorInfo` / `InputConnection` 事实检查器（支持组内 `‹ ›` 步进切框、十六进制位掩码解码、23 项调用计数与事件流展开），配合零输入框的按序自定义分组选择器。
  - 横屏与平板自适应左侧导航栏、双栏检查器与双列卡片，对称避让挖孔区域。
- **真实旋转重建测试页（`ROTATION_RECREATE`）**
  - 独立页面刻意触发真实的 Activity 销毁与重建（`onFinishInput -> rebuild -> onStartInputView`），用于验证输入法在旋屏或重建后的组合态、光标选区与软键盘恢复。
- **输入法无关的自动化事实层（Protocol v1.0）**
  - 通过导出的 `ContentProvider`（`content://com.copydeep.keyslate.test`）暴露 **15 个同步 RPC 方法**（含 `batch` 批量执行与 `session_bridge` 高速持久通道），支持任意自定义 `EditorInfo` 位掩码、6 种可组合宿主怪癖（`quirks`）、方法级故障策略注入（`icPolicy`）、12 种事件触发器（`triggers`）、双槽跨输入框真切焦与会话级语言切换。
  - 正式签名 **Release APK 完整保留全部 15 个 RPC 方法与 61 个稳定 View Resource ID**，配合本仓库内置零依赖 Python SDK/CLI（[tools/keyslate_driver.py](tools/keyslate_driver.py)）开箱即用。

---

## 安装与基础配置

### 系统要求

- **Android**：Android 9.0（API 28）及以上（目标适配至 Android 16 / API 36）
- **Python（可选，仅自动化测试需要）**：Python 3.9+（仅依赖标准库，无需 `pip install`）与已连接的 `adb`

### 安装 APK

从 **[GitHub Releases](https://github.com/CopyDeep/keyslate/releases)** 下载最新正式包 `keyslate-v1.0.0-arm64-release.apk`：

- 手机直接安装，或通过电脑 ADB 安装（自动附加 ColorOS 兼容参数 `--no-streaming`）：

```bash
python tools/keyslate_driver.py install keyslate-v1.0.0-arm64-release.apk
```

### 可选：授权系统深浅色一键切换

应用内顶部控制板支持一键切换系统深浅色（支持 Root → ADB 授权 → 内置命令指引三级回退）。如需免 Root 一键生效，通过 ADB 授予以下权限即可：

```bash
adb shell pm grant com.copydeep.keyslate android.permission.WRITE_SECURE_SETTINGS
```

### 从源码构建

本仓库包含完整 Android 工程源码，可使用 Android Studio 或命令行 Gradle 直接构建：

- **Android SDK**：`compileSdk = 37`、`targetSdk = 36`、`minSdk = 28`
- **JDK**：Java 17
- **Gradle**：9.x（AGP 9.5.3）

```bash
# 运行 JVM 单元测试
gradle testDebugUnitTest

# 构建 Debug APK 与设备端测试包
gradle assembleDebug assembleDebugAndroidTest

# 构建 Release APK（开启 R8 压缩与资源裁剪）
gradle assembleRelease

# 在已连接设备上运行设备端测试（需使用 Debug 变体）
gradle connectedDebugAndroidTest
```

> 首次构建前请通过 Android Studio 生成 `local.properties`（或配置 `ANDROID_HOME`）指向本机 Android SDK。Release 签名可通过环境变量或未纳入版本控制的本机配置文件注入；未配置签名时会输出未签名 Release APK。`dist/`、`local.properties` 与签名文件均已加入 `.gitignore`，不会进入版本控制。

---

## 手势与交互速查

| 场景 | 操作 | 效果 |
|---|---|---|
| 演示白板 / 测试台 | **双指下拉** | 1:1 跟手呼出顶部控制板（不移动光标） |
| 演示白板 / 测试台 / 旋转重建页 | **双指上滑** | 失焦并收起软键盘（可在「高级」页关闭） |
| 控制板已打开 | **左右滑动面板 / 底部横条** | 1:1 跟手切换 Tab（白板：`外观 ↔ 高级 ↔ 关于`；测试台：`工具 ↔ 高级 ↔ 关于`） |
| 控制板已打开 | **双指上滑 / 点击或上滑空白背景** | 收起顶部控制板 |
| 外观页色点 | **点击 / 长按** | 点击展开 7 色预设胶囊；长按打开「色谱 / RGB」取色器替换色块 |
| 外观页字号 | **点按或长按 `−`/`+`、左右拖动数值** | 精细步进、加速连调或滑动速调（16–60 pt） |
| 关于页链接按钮 | **点击或长按** | 一键复制 GitHub 仓库或哔哩哔哩主页地址 |
| 高级页语言胶囊 | **点按** | 实时热切换「跟随系统 / 简体中文 / English」（不重建页面、不收起软键盘） |
| 测试台自定义分组标签 | **长按分组胶囊** | 编辑成员顺序、重命名或删除分组 |

---

## 自动化测试快速上手

```bash
# 查看设备连接状态、协议自描述与当前默认输入法
python tools/keyslate_driver.py ping
python tools/keyslate_driver.py describe
python tools/keyslate_driver.py imes

# 列出内置分类或查看某个分类内的全部测试字段
python tools/keyslate_driver.py groups list
python tools/keyslate_driver.py fields --group password_privacy

# 原子准备一个用例并等待输入法连接就绪
python tools/keyslate_driver.py prepare --field text_email --text "你好" --wait-ic

# 运行全链路真机冒烟套件（分类遍历 + 双槽切焦 + 分组/控制板 + 旋转重建）
python tools/examples/smoke_ime_suite.py
```

### Release 安装包自动化权限说明

正式 Release 安装包内置调用方鉴权保护，防止设备上无关第三方应用静默读写测试数据，同时对常规自动化流程完全透明：

| 调用方式 | Release 安装包 | 说明 |
|---|---|---|
| **手工测试**（直接打开 App 操作） | 完全支持 | 无任何权限限制 |
| **PC / CI / Agent 自动化**（`tools/keyslate_driver.py`、`adb shell content call`、`am start`） | 完全支持 | 运行在 `SHELL_UID`，鉴权守卫直接放行 |
| **设备端外部 `androidTest` / 第三方 App** | 需走 Shell 通道 | 进程内直连 `ContentResolver.call()` 会因签名不同返回 `PERMISSION_DENIED`；改用 `uiAutomation.executeShellCommand("content call ...")` 即可直接驱动 Release 安装包 |

完整 15 个 RPC 方法契约、错误码、8 大分类、怪癖/策略/触发器参数与 61 个稳定 View Resource ID 请查阅 **[docs/PROTOCOL_V1.md](docs/PROTOCOL_V1.md)**。

---

## 仓库目录结构

```text
KeySlate/
├── README.md                           # 简体中文使用说明、构建指南、手势速查与自动化快速上手
├── README_EN.md                        # English README（与中文文档同步）
├── CHANGELOG.md                        # 版本更新日志
├── LICENSE                             # MIT 开源协议
├── build.gradle.kts                    # 根工程 Gradle 配置
├── settings.gradle.kts                 # 模块与仓库配置
├── gradle.properties                   # Gradle / Android 构建属性
├── app/
│   ├── build.gradle.kts                # 应用构建、R8 压缩与可选 Release 签名配置
│   ├── proguard-rules.pro              # Release 混淆保留规则（RPC 与稳定 ID）
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml     # Activity 与自动化 ContentProvider 声明
│       │   ├── java/com/copydeep/keyslate/
│       │   │   ├── CanvasActivity.kt   # 主宿主 Activity（演示白板 + 测试台）
│       │   │   ├── RotationRecreateActivity.kt
│       │   │   ├── design/             # 缩放度量、视觉令牌、圆角与弹窗组件
│       │   │   ├── i18n/               # 纯 Kotlin 中英双语层与 84 项目录映射
│       │   │   ├── session/            # UDF 状态、配置持久化与深浅色控制
│       │   │   ├── protocol/           # 84 项输入目录、EditorInfo 解码与遥测模型
│       │   │   ├── editor/             # ProtocolEditText、InputConnection 管道与渲染器
│       │   │   ├── feature/            # 白板舞台、双指手势、控制板、取色器与测试台
│       │   │   └── automation/         # Protocol v1.0 同步 RPC 路由、校验与等待引擎
│       │   └── res/                    # 矢量图标、主题与稳定 View Resource ID
│       ├── test/                       # JVM 单元测试
│       └── androidTest/                # 设备端端到端测试套件
├── docs/
│   ├── ARCHITECTURE.md                 # 分层架构、DPI 免疫、手势仲裁与 Release 构建说明
│   ├── PROTOCOL_V1.md                  # Protocol v1.0 接口档案与自动化接入指南
│   ├── TEST_INTEGRATION.md             # 自动化测试接入与 RPC / View ID 契约手册
│   └── screenshots/                    # README 实机界面截图（WebP）
└── tools/
    ├── keyslate_driver.py              # 零依赖 Python SDK 与 CLI 驱动
    ├── test_keyslate_driver.py         # 驱动离线单元测试（无需连接设备）
    └── examples/
        └── smoke_ime_suite.py          # 全链路真机冒烟测试示例
```

---

## 文档导航

- [docs/PROTOCOL_V1.md](docs/PROTOCOL_V1.md)：Protocol v1.0 完整接口档案、15 个 RPC 契约、错误码、遥测结构与 61 个稳定 View ID
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)：系统分层架构、强 DPI 免疫模型、手势仲裁与 Release 构建说明
- [docs/TEST_INTEGRATION.md](docs/TEST_INTEGRATION.md)：自动化测试接入指南、RPC / View ID 契约与遥测字段说明
- [CHANGELOG.md](CHANGELOG.md)：版本变更记录与 `v1.0.0` 功能清单

---

## 开源协议

- **开源协议**：本仓库内容基于 [MIT License](LICENSE) 开源发布。Copyright © 2026 CopyDeep。
