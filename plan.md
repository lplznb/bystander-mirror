# plan.md · 路人镜 v1.0 技术蓝图

## 1. 模块划分

| 文件 | 职责 | 行数 |
|---|---|---|
| `MainActivity.kt` | 权限、UI 装配、相机绑定、快门调度、设置面板、会话生命周期 | ~430 |
| `ImageIo.kt` | YUV_420_888 → ARGB Bitmap（含旋转与镜像），纯函数、可单测 | ~95 |
| `res/layout/activity_main.xml` | 全屏 FrameLayout + 各控件 | — |
| `AGENTS.md` / `spec.md` / `plan.md` / `tasks.md` | 规格层（随代码走） | — |

**没有** ViewModel / Repository / DI / Navigation。一个 Activity 到底，因为整个 App 只有一屏。

## 2. 相机链路

```
ProcessCameraProvider
   └─ CameraSelector.DEFAULT_FRONT_CAMERA
        ├─ Preview ──surfaceProvider──> PreviewView(scaleX = ±1)
        └─ ImageAnalysis(KEEP_ONLY_LATEST, YUV_420_888)
              └─ Camera2Interop: NOISE_REDUCTION=OFF / EDGE=OFF / VIDEO_STAB=OFF
        ↑ 两者用同一个 UseCaseGroup + ViewPort 绑定
```

**为什么 Preview 和拍照共用 ImageAnalysis 而不是 ImageCapture**：
- 厂商对 `ImageCapture` 这条用例会挂私有后期（三星被实证涂成"油画"）。`ImageAnalysis` 输出更接近原始。
- 更关键：ImageCapture 的成片与预览之间存在取景/色彩差异，破坏「所见即所拍」。
- 代价：放弃 ImageCapture 的多帧合成与更高静态画质。**已知取舍，接受**（spec N-3 的必然结果）。

**视图变换**：`PreviewView.scaleX = -1f` 抵消 CameraX 对前摄的默认镜像。这是 graphicsLayer 级变换，每帧零开销、不重建用例（`MirrorMode` 实验 API 在 API 33 以下无效且切换会重绑相机，不用）。

## 3. 抓帧时序（为什么快门延迟只有一帧）

```
用户点快门 → captureRequested = true
                    ↓ (下一帧, ≤33ms)
analyzer: 看到标志为真 → 置回 false → 转 Bitmap → 写临时文件 → runOnUiThread 出缩略图
                    ↓ (标志为假时)
analyzer: 直接 close() 丢帧，零转换开销
```
不在内存里常驻任何 `ImageProxy`——常驻帧会阻塞 KEEP_ONLY_LATEST 管线。

## 4. 数据结构

- `Shot(file: File, bitmap: Bitmap)` —— 内存里只放缩放后的 720px 缩略图（5 张 ≈ 5MB），原图在 `cacheDir`。
- 会话上限 5 张，FIFO 淘汰，淘汰时同步 `delete()` + `recycle()`。
- `onDestroy` 全清；`onCreate` 清理上次崩溃残留（`purgeStaleShots`）。

## 5. 配置持久化

`SharedPreferences("bystander")` 只存两项：`crop`（float）、`hint`（boolean）。照片不进 prefs。

## 6. 已知风险与缓解

| 风险 | 缓解 |
|---|---|
| 某些机型 `scaleX=-1f` 叠加后方向反了（厂商已自行不镜像） | 左下角一键切换，用户可自纠；关于页写明 |
| `Camera2Interop` 参数被个别 HAL 忽略或抛异常 | 全部 `runCatching` 包裹，失败只记日志不崩 |
| 全屏 `FIT_CENTER` 会有上下黑边 | **有意为之**：画面不被裁剪，符合"如实"；填满会裁掉额头与下巴 |
| 荣耀 ISP 级肤色/人脸增强关不掉 | 写进「关于」的能力边界，不吹 100% 原生 |
| 1.4× 裁切被误解为能改善透视 | 设置面板内嵌一行说明：裁切只收窄取景，不改变透视（见 spec D-3） |
| 5 张 1080p Bitmap 撑内存 | 内存只留 720px 缩略图 |

## 7. 验证策略

- **能做的**：Gradle 编译零警告通过；APK 装进 Android 34 模拟器，验证启动、权限流、预览、镜像切换、快门、连拍上限、全屏查看不可缩放。
- **不能做的**：真机 ISP 行为、荣耀机型的前摄方向。**必须他在自己手机上验**（照一张写有字母的纸，看屏幕上字母是否可读）。

## 8. 不做的事（明确）

- 不做 `MirrorMode` 实验 API（API 33 以下无效）。
- 不做透视翘曲（变形即修饰）。
- 不做 Exif 方向修正的额外分支（ImageAnalysis 不走 Exif）。
