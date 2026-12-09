# AGENTS.md · 路人镜（Bystander Mirror）项目铁律

> 任何 agent / 任何人进这个仓库，先读这一页。这份文件是常驻锚（L0），不要靠对话记忆。

## 0. 这个 App 是什么（一句话）

用前置摄像头把「别人眼中的你」呈现出来：**不左右翻转、不美颜、不缩放、不修饰**。

它不是相机，不是美颜工具，不是自拍 App。它是**一面不带判断的镜子**。

## 1. 产品宪法（改任何代码前先自检）

1. **不评判**：代码、文案、UI 里不得出现「美/丑/真实/正确/更好」这类对用户外貌或自我认知的价值判断。名字叫「路人镜」，不叫「真实镜」。
2. **不修饰**：任何像素级的算法（磨皮、锐化、降噪、HDR、色彩增强、美颜）一律禁止默认开启。能关的都要关。
3. **不放大**：照片**禁止任何形式的手势缩放**（pinch / double-tap zoom）。这条是产品的核心防线，见 spec.md N-2。
4. **不落盘**：照片只在本次会话内存在。不写 MediaStore、不留相册、不做云端。
5. **不联网**：APK 不申请 INTERNET 权限。零网络、零分析、零埋点。
6. **不打扰**：全屏、无引导流程、无启动页广告、无权限之外的弹窗。

## 2. 技术栈锁死

| 项 | 值 |
|---|---|
| 语言 | Kotlin（不用 Java、不用 C++、不用 Flutter/RN） |
| UI | 传统 View + XML（不用 Compose，减少依赖与编译时间） |
| 相机 | CameraX 1.4.1（camera-core / camera-camera2 / camera-lifecycle / camera-view） |
| compileSdk / targetSdk | 35 |
| minSdk | 26 |
| AGP | 8.7.3 |
| Kotlin | 2.0.21 |
| Gradle | 8.13（本机 `D:\Android\gradle\gradle-8.13`） |
| JDK | 17（本机 `D:\Android\jdk-17.0.21.1+2`） |
| SDK | `D:\Android\Sdk` |

## 3. 镜像与方向的唯一真相（改之前必须看懂）

- CameraX 对 `DEFAULT_FRONT_CAMERA` **默认把预览镜像**（所以它像照镜子）。
- 本 App 默认 `mirror=false` → 对 `PreviewView` 施加 `scaleX = -1f` **抵消**默认镜像 → 屏幕上是「他人视角」。
- `scaleX = 1f` = 保留默认镜像 = 用户熟悉的自己（仅作参照，非默认）。
- `ImageAnalysis` 的 `ImageProxy` 是 sensor 原始帧，**不带镜像**，所以「他人视角」下预览与成片天然一致。
- 若 `mirror=true`，成片必须在保存前做一次水平翻转，保证「所见即所拍」。

## 4. 禁止改的东西

- 不引入任何第三方 SDK（统计、广告、崩溃上报、图片库）。
- 不申请 `INTERNET` / `READ_MEDIA_IMAGES` / `WRITE_EXTERNAL_STORAGE` 权限。
- 不给照片加任何滤镜预设、水印、边框。
- 不加「对称度评分」「脸型分析」这类功能 —— 直接违背产品宪法第 1 条。

## 5. 编译

```bash
cd /d/Projects/BystanderMirror
JAVA_HOME="D:/Android/jdk-17.0.21.1+2" \
  "D:/Android/gradle/gradle-8.13/bin/gradle.bat" assembleDebug
# 产物 app/build/outputs/apk/debug/app-debug.apk
```
