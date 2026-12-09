# 路人镜 · Bystander Mirror

用前置摄像头显示「别人眼中的你」。不左右翻转，不加修饰。

Android 8.0 以上，4.2 MB，不联网。

<p align="center">
  <img src="docs/screenshot-main.png" width="300" alt="主界面">
  &nbsp;&nbsp;
  <img src="docs/screenshot-about.png" width="300" alt="设计理念">
</p>

---

## 为什么有这个东西

镜子是左右翻的。

人脸左右不对称。眼睑高度、鼻翼宽度、下颌线的弧度、分头的位置，都差几毫米。单看一项没什么，凑在一起就是两张不同的脸：同一套五官，不同的排布。

我看了十几年的那张，是翻过来的。别人每天看的是另一张。

所以这个 App 打开就把画面翻回去，不做别的。这是它唯一跟普通相机不一样的地方。

## 它做什么

| | |
|---|---|
| 默认他人视角 | CameraX 对前摄默认镜像，这里施加 `scaleX = -1f` 抵消 |
| 五个后期开关全关 | 降噪、锐化、电子防抖、色彩效果、光学防抖，走 `Camera2Interop` 逐条推 OFF |
| 所见即所拍 | 成像直接取 `ImageAnalysis` 当前帧，YUV 转 ARGB 时做整数定点换算，不过 JPEG |
| 临时镜像 | 按住画面会切回照镜子的方向，方便摆姿势，松手看真实那一面 |
| 长按倒计时 | 长按快门 5 秒延时，够把手机支起来退到 1.5 米 |
| 单手操作 | 6.7 寸机型右手握持，拇指不蜷不换握就能碰到全部控件 |

## 它不做什么

| 没做 | 原因 |
|---|---|
| 网络权限 | 不申请，就不用回答数据去哪了。APK 里没有 `INTERNET` |
| 写相册 | 存下来就会回看，回看就会放大，放大就回到「挑毛病」那一步 |
| 手势缩放 | 全屏看图没接 pinch 也没接双击。这条是产品的核心防线，见 `spec.md` N-2 |
| 对称度评分、脸型分析 | 把挑毛病这件事自动化，不做 |
| 美颜、滤镜、水印 | 改了只是好看一点、不是准一点，就不改 |
| 云端、账号、分享 | 照个镜子不需要身份 |
| 启动页、引导流程 | 打开就该看见自己 |
| 3D 翘曲矫正、模拟 1.5 米 | 2D 图里没有第二个机位的几何信息。论证见 `spec.md` §8 |

照片只在这次会话里存在，退出就没了。

## 装

到 [Releases](../../releases) 下最新的 `BystanderMirror-v1.0-debug.apk`，传到手机安装。

或者：

```bash
adb install -r BystanderMirror-v1.0-debug.apk
```

首次打开会请求相机权限。没有别的权限。

> 是 debug 签名，系统可能会提示「未知来源」。它确实不是从应用商店装的。

## 怎么用

手机支起来，退到 1.5 米左右，长按快门等倒计时。

调位置的时候按住画面，会临时切回镜像。用顺手的方向摆姿势，松手看真实那一面。

这么做是因为我自己试的时候老挪反：想让脸往左，手往右去了。这个反应改不掉，所以给了个临时镜像。

## 已知边界

华为、荣耀这类机型会在 ISP 和固件里做肤色优化，位置在 Camera2 下面，第三方应用碰不到。画面进到应用之前，可能已经被处理过一轮。

所以不承诺 100% 原始。能承诺的是应用能控制的部分一个都没加。

补光也没做。补了光，看到的是被照亮的自己，不是别人站在这个房间里看到的你。

自动曝光留着。关掉就是全黑或者偏色，那是坏掉，不是原始。这条线划在「画面得能看见」为止。

## 编译

要求 JDK 17、Android SDK 35、Gradle 8.13。

```bash
git clone https://github.com/lplznb/bystander-mirror.git
cd bystander-mirror

# 在 local.properties 里写 sdk.dir=/path/to/Android/Sdk
JAVA_HOME=/path/to/jdk-17 gradle assembleDebug
# 产物 app/build/outputs/apk/debug/app-debug.apk
```

依赖只有 CameraX 1.4.1 四件套和 AndroidX 基础库。没有三方 SDK。

## 仓库里有什么

```
app/src/main/java/top/lplblog/bystander/
  MainActivity.kt      单 Activity，相机链路、镜像切换、手势、设置面板
  ImageIo.kt           YUV_420_888 → ARGB，整数定点换算

AGENTS.md              产品宪法与技术栈锁死表，改代码前先读这页
spec.md                需求、非目标、验收标准、决策记录
plan.md                模块划分、相机链路图、抓帧时序、风险表
tasks.md               11 个原子任务及验收方式
DESIGN.md              上面那份设计理念的完整版
```

`spec.md` 里有两处值得看：§8 是为什么不做「模拟 1.5 米」的三层论证，§9 是单手布局的可达区规则。

## 一个坑，写给后来的人

`PreviewView` 默认用 `ImplementationMode.PERFORMANCE`，底下是 `SurfaceView`。这种模式下 View 级别的 `scaleX` 会被 `SurfaceControl` 吞掉，镜像切换看起来完全没反应。

改成 `COMPATIBLE`（TextureView）才生效。切换前后截图像素级比对：镜像 diff 0.118，同向 diff 38.8。改之前这两个数都是 0.000。

## 许可证

MIT。见 [LICENSE](LICENSE)。
