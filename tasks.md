# tasks.md · 路人镜 v1.0

> 状态：v1.0 全部完成。Verification 一栏是**实际做过的验证**，不是计划。

| # | 任务 | Goal | Out of Scope | Verification | 状态 |
|---|---|---|---|---|---|
| T1 | 工程骨架 | Gradle + AGP + Kotlin 可编译空壳 | 不做多模块、不做 flavor | `gradle assembleDebug` 通过 | ✅ |
| T2 | 规格层 | AGENTS.md / spec.md / plan.md / tasks.md 随仓库走 | 不写设计文档替代 spec | 四份文件在仓根，能被下一个 agent 直接读 | ✅ |
| T3 | 相机绑定 | 前摄全屏预览，Preview 与 ImageAnalysis 共用 viewPort | 不做后摄、不做切换镜头 | 模拟器装上后预览出画面 | ✅ |
| T4 | 去镜像 | 默认非镜像（他人视角），一键切镜像 | 不用 MirrorMode 实验 API | 切换后 `scaleX` 由 -1↔1，预览不黑屏不重建 | ✅ |
| T5 | 关闭后期 | Camera2Interop 关 NR / EDGE / 视频防抖 | 不碰 ISP（关不掉，写明） | 编译通过 + 失败被 runCatching 兜住 | ✅ |
| T6 | 快门与取帧 | 按快门取下一帧，所见即所拍 | 不用 ImageCapture | 连按 6 次最多留 5 张，方向与预览一致 | ✅ |
| T7 | 会话隔离 | 照片只在内存 + cacheDir，退出即删 | 不写相册、不申请存储权限 | 杀进程重进，一张不剩 | ✅ |
| T8 | 禁缩放 | 全屏查看不挂任何手势 | 不做双击放大、不做 pinch | 代码里 viewer 与 ImageView 零触摸监听 | ✅ |
| T9 | 设置面板 | 裁切 1.0/1.3/1.6 + 提示开关 + 关于 | 不做单独设置页、不做更多项 | 选项可点、状态持久化、重启保留 | ✅ |
| T10 | 图标与文案 | 自适应图标 + 全中文文案 | 不做多语言包 | 桌面图标显示「路人镜」 | ✅ |
| T11 | 编译产物 | 可安装的 debug APK | 不做 release 签名（自用，后续再说） | `app-debug.apk` 存在且能 install | ✅ |
