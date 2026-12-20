# Cue

Cue 是一款基于视觉识别与 Android 无障碍手势的自动点击工具。它会观察屏幕上的水平指示条：当指定颜色的指示器进入目标区域时，在预先标定的坐标执行一次模拟点击。适合带水平判定条的小游戏、重复性点击验证和自动化测试场景。

[English](README_EN.md) · 简体中文 · [MIT License](LICENSE)

![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF)
![License](https://img.shields.io/badge/License-MIT-yellow)

## 功能

- **水平测试条**：白色轨道、彩色目标区域和持续左右往返扫描的指示器；可调宽高、周期、目标区范围、点击间隔、冷却时间和灵敏度。
- **可视化标定**：在目标画面上截取一帧，拖拽框选检测区域，点选目标颜色，再选择模拟点击位置，全程使用全屏覆盖层完成。
- **多种标定状态**：每个状态独立保存检测区域、HSV 颜色范围、点击目标、测试条参数等。可在悬浮球的「标定状态」菜单里设为当前、重命名、重新标定或删除。
- **保存时可选新建或覆盖**：保存当前标定时可输入新名称创建状态，也可选择覆盖已有状态；重复名称会被拒绝。
- **悬浮球控制**：悬浮球菜单可开始/停止捕获、开始/暂停测试条扫描、保存当前标定、进入标定、管理标定状态。
- **两种触发模式**：边缘触发（指示器进入目标区时触发）和电平触发（在目标区内按冷却间隔持续触发）。
- **内置测试页面**：内置测试条和测试场景，可在正式使用前验证颜色识别与模拟点击。
- **免 Root**：通过无障碍服务发送手势，通过 Android 屏幕捕获 API 获取画面。
- **本地存储**：标定状态保存在本机 SharedPreferences 中，带版本化数据迁移。

## 工作原理

```text
屏幕画面 ──► CaptureService（MediaProjection + ImageReader）
                 │
                 ▼
          Detector（在检测区域内进行 HSV 颜色匹配）
                 │
                 ▼
     TriggerRule / CueSession（边缘/电平触发 + 冷却）
                 │
                 ▼
   ClickAccessibilityService（在标定的点击坐标 dispatchGesture）
```

标定时优先使用无障碍服务截图，因此 Android 11+ 上已开启无障碍时不需要额外弹出投影授权；不可用时自动回退到 MediaProjection。开始新的屏幕捕获会话时，Android 系统始终会要求用户确认捕获整个屏幕。

## 环境要求

- Android 8.0（API 26）及以上
- 已在 Android 15（API 35）模拟器上验证
- 构建需要 JDK 17、Android SDK Platform 34 和可用的网络连接（首次下载 Gradle 依赖）
- 开发工具：Android Studio 或命令行 Gradle Wrapper（Gradle 8.12 + Android Gradle Plugin 8.5.2 + Kotlin 2.0.21）

> 当前版本号为 `0.1`，主要用于 Debug 构建和本地测试，未配置正式发布签名。

## 权限说明

首次使用请打开 Cue 主界面的「权限」面板并完成以下授权：

| 权限 | 用途 |
| --- | --- |
| 悬浮窗权限（显示在其他应用的上层） | 显示悬浮球、全屏标定层、标定状态面板和保存对话框 |
| 无障碍服务（Cue） | 截取全屏画面、向指定坐标发送模拟点击手势 |
| 通知权限 | 显示前台服务通知（捕获服务、悬浮球服务） |
| 省电策略豁免（可选） | 降低后台捕获服务被系统杀死的概率 |
| 屏幕捕获授权（运行时） | 开始捕获时由系统弹窗授权，选择「整个屏幕」 |

部分国产 ROM 还需要在系统设置中单独允许自启动、后台运行，并把电池策略设为「不限制」。

## 快速开始

1. 安装并打开 Cue，在「权限」页开启悬浮窗、无障碍和通知权限（建议同时开启省电策略豁免）。
2. 进入目标游戏或应用，让带有水平指示条的画面显示出来，然后点击悬浮球。
3. 在悬浮球菜单选择「**标定**」：
   1. 标定层会显示当前画面的截图。拖拽框出要识别的**检测区域**；
   2. 在区域中点击要识别的**目标颜色**；
   3. 点击希望自动执行的**模拟点击位置**；
   4. 点击确认并保存。选择已有状态覆盖，或输入名称新建标定状态。
4. 在悬浮球菜单选择「**开始捕获**」，在系统弹窗中选择「**整个屏幕**」并授权。若从 Cue 主界面开始捕获，授权后请手动切回目标应用；若是在目标应用里通过悬浮球开始捕获，授权后通常会自动回到目标应用。
5. 保持目标应用在前台。当指定颜色的指示器进入目标区域时，Cue 会在标定的位置模拟点击。点击悬浮球即可开始/停止捕获或开始/暂停扫描。
6. 「**标定状态**」菜单可以快速切换多个状态的当前状态，也可重命名、重新标定、删除或从当前测试条保存新的状态。

### 用测试条验证

打开 Cue 主界面的「测试条」：

- 可调整宽/高、周期、目标区起止位置、点击间隔、冷却时间、灵敏度和目标色/指示器色；
- 点击「开始扫描」后，指示器会在白色水平条上持续左右往返，进入目标区时使用当前标定状态保存的点击目标进行模拟点击；
- 也可以在悬浮球菜单点击「开始扫描 / 暂停扫描」控制测试条；
- 「保存当前标定」可把当前测试条参数保存到已有状态或新状态。

## 标定状态与数据

- 所有标定状态保存在应用私有目录的 `shared_prefs/cue_profiles.xml` 中。
- 每个状态包含检测区域 ROI、HSV 颜色范围、模拟点击坐标、冷却时间、灵敏度模式和测试条配置。
- 数据结构带 `schemaVersion`，旧版本配置会自动迁移；默认提供一个空白的「默认配置」状态。
- 活动状态 ID、捕获是否运行等运行期状态由全局 `CueSession` 统一管理，界面和悬浮球菜单共享同一份状态。

## 常见问题

**Q：为什么开始捕获后还要切换回目标应用？**

屏幕捕获的是当前屏幕。如果从 Cue 主界面点击「开始捕获」，授权完成后前台仍是 Cue，需要手动切回目标应用，否则捕获到的是 Cue 自己的画面。推荐在目标应用里通过悬浮球发起「开始捕获」。

**Q：每次开始捕获都要重新授权吗？**

需要。Android 的 MediaProjection 授权属于单次捕获会话。已授权的捕获会话会持续运行，直到手动停止；再次「开始捕获」需要系统重新确认。标定流程在无障碍服务可用时使用无障碍截图，不会额外弹出投影授权。

**Q：指示器到了目标区域但不会点击？**

请检查：无障碍服务是否已开启；当前标定状态是否为「已配置」（检测区域有效、点击目标有效）；当前捕获是否处于运行状态；目标颜色 HSV 阈值是否选得合适；目标应用是否被其他弹窗遮挡。

**Q：标定截图和游戏画面不一致？**

在系统屏幕捕获弹窗中选择「整个屏幕」，不要选择单个应用窗口；并在目标画面本身显示时发起标定。如果系统或模拟器有多个屏幕，请确认目标窗口位于系统默认主屏或当前捕获所在的屏幕。

**Q：悬浮球点击没反应或扫描突然停止？**

不要同时使用 `uiautomator`、无障碍调试工具等会临时占用或断开无障碍服务的工具；它们可能导致 Cue 的无障碍连接被释放。关闭这类工具后重新开启 Cue 无障碍服务即可。

**Q：模拟器上点击位置偏了？**

请为当前目标应用所在屏幕生成或使用当前活动标定状态重新标定；Cue 在派发手势时会指定当前窗口所在的 `displayId`。不同模拟器的多屏映射可能不同，重新标定后即可修正。

## 从源码构建

```bash
# macOS / Linux
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest

# Windows
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
```

Debug APK 输出位置：`app/build/outputs/apk/debug/app-debug.apk`。

当前 Debug 构建配置引用了 `app/debug.keystore`（该文件在 `.gitignore` 中被忽略，不随仓库提交）。克隆仓库后如不存在，请先生成自己的调试密钥：

```bash
keytool -genkeypair -v -keystore app/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
```

本地 Android SDK 路径请写入 `local.properties`（同样不会提交到 Git），例如：

```properties
sdk.dir=/path/to/Android/Sdk
```

## 项目结构

```text
app/src/main/java/com/mingsiamz/cue/
├── MainActivity.kt                 主界面
├── CueApp.kt                       应用入口
├── CueRuntime.kt                   运行时协调与 Intent/窗口桥接
├── CaptureService.kt               屏幕捕获前台服务
├── Detector.kt                     ROI 内 HSV 颜色检测
├── FloatingBallService.kt          悬浮球与悬浮菜单
├── CalibrationOverlayController.kt 全屏标定覆盖层
├── ProfilesOverlayController.kt    标定状态列表面板
├── SaveCalibrationOverlay.kt       保存标定状态对话框
├── TestBarActivity.kt              测试条与扫描验证
├── TestGameActivity.kt             测试场景
├── accessibility/
│   └── ClickAccessibilityService.kt 无障碍截图与手势派发
├── config/                         标定模型、编解码与持久化
└── session/
    └── CueSession.kt               全局会话状态、触发规则与业务操作

app/src/test/java/com/mingsiamz/cue/    JVM 单元测试（40 项）
docs/specs/                             功能规格
docs/adr/                               架构决策记录
```

## 测试与验证

- JVM 单元测试：`./gradlew :app:testDebugUnitTest`，当前 40 项全部通过，覆盖标定配置编解码、会话状态与触发规则。
- 已在 Android 15（API 35）模拟器上完成手动验证：悬浮球菜单、标定状态列表/新建/切换/覆盖、全屏标定流程、测试条扫描以及无障碍坐标点击。
- 更多设计背景见 [标定状态与覆盖层标定规格](docs/specs/2026-12-20-calibration-overlay-capture-profiles.md) 和 [混合截图方案的 ADR](docs/adr/0001-hybrid-calibration-screenshot.md)。

## 免责声明

本项目仅用于学习、自动化测试和效率辅助。请遵守目标应用或游戏的服务条款及当地法律法规，使用风险自负。

## 许可证

[MIT](LICENSE) © 2026 MingsiAmz
