# 安卓自动化工具技术栈

## 核心架构
悬浮窗UI → 屏幕捕获 → 视觉检测 → 手势注入 → 前台保活

## 技术选型
- **语言**：Kotlin + Jetpack Compose
- **屏幕捕获**：MediaProjection + ImageReader（降采样，取最新帧）
- **视觉检测**：HSV颜色空间 + 一维投影统计（可选OpenCV Android，+6MB）
- **手势注入**：AccessibilityService.dispatchGesture（免root）
- **悬浮窗**：TYPE_APPLICATION_OVERLAY（吸管取色 + ROI框选 + 点击标定）
- **保活**：ForegroundService + 电池白名单

## 检测逻辑
1. 裁剪ROI（进度条区域）
2. 转HSV，用inRange分离：重点色/普通色/指针/空白
3. 沿进度条主轴做列统计，argmax定位指针
4. 指针中心落入重点色区间 → 触发点击（边沿触发，防重复）

## 性能要点
- ROI裁剪后再算，不全屏
- VirtualDisplay降采样（360p~540p），坐标映射回真实屏幕
- 只处理acquireLatestImage()，丢弃中间帧
- 检测独立线程，不阻塞帧回调
- 颜色用HSV+容差，不用RGB硬比

## 权限
- 无障碍服务（手势注入）
- 悬浮窗（Overlay）
- 前台服务通知
- 电池优化白名单（可选，防杀后台）

## 依赖
implementation 'org.opencv:opencv-android:4.9.0'  # 可选
implementation 'androidx.core:core-ktx:1.13.0'