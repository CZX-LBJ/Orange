<p align="center">
  <img src="docs/images/orange.svg" width="100%" alt="Orange 小橙。一次唤醒，接着说。语音交互示意，先打开 QQ 邮箱，再询问第一封邮件。">
</p>

<p align="center">
  <strong><a href="https://github.com/CZX-LBJ/Orange/releases/download/v1.0.9-orange.10/Orange-1.0.9-orange.10-arm64-v8a.apk">下载 Android 版 · ARM64</a></strong>
  &nbsp; · &nbsp; <a href="https://github.com/CZX-LBJ/Orange/releases/download/v1.0.9-orange.10/Orange-1.0.9-orange.10-universal.apk">通用 APK</a>
  &nbsp; · &nbsp; <a href="https://github.com/CZX-LBJ/Orange/releases/tag/v1.0.9-orange.10">版本说明与校验</a>
  &nbsp; · &nbsp; <a href="docs/build.md">从源码构建</a>
</p>

# Orange 小橙｜在 Android 上，体验类似 Skydive 的语音操作

**快速了解：** Android 12+（推荐 Android 14+），优先选择 ARM64 安装包。使用前开启无障碍服务和语音唤醒，并授权麦克风与通知。复杂任务可能将页面文字、截图和指令发送给所配置的模型；本地唤醒不等于所有任务离线。

**English:** Orange is a Chinese-language Android voice assistant built on Mika. Wake it once and give successive voice commands in your current app. Requires Android 12+ (14+ recommended); ARM64 is preferred. Complex tasks may send screen text, screenshots and commands to your configured model.

**在手机上，看到哪一步，就说下一步。** Orange 是一款基于 [Mika](https://github.com/wangzan101/Mika/tree/v0.1.68) 开发的 Android 中文语音助手。它能在其他应用上方显示结果，等你继续下指令。默认操作真实屏幕，唤醒时不申请整屏共享。

> **你**　小橙小橙，打开 QQ 邮箱。  
> *等收件箱出现，先看一眼列表。*  
> **你**　打开第一封邮件。  
> **你**　读一下这封邮件的内容。  
> **你**　停止。

这组指令可以分开说。小橙会根据**刚刚打开的页面**处理“第一封”和“这封”。邮箱示例需要已登录的 QQ 邮箱，且列表和正文能被系统读取。

### 1.0.9 · 喊完名字，停一下再说也可以

说“小橙小橙”，看到浮窗后再说“打开计算器”，接着说“返回桌面”。也可以一口气说“小橙小橙，打开计算器”。小橙在手机上判断人声和停顿，减少风扇声等持续噪声造成的等待。浮窗会显示“正在听”和“正在识别”。

两条独立指令之间留出约半秒。停顿太短时，识别器可能把它们合成一句。[查看语音使用说明](docs/usage.md)

## 为什么做 Orange

| 日常使用中的问题 | 小橙的做法 |
| --- | --- |
| 还没看见搜索结果，想不好下一步 | 本地检测“小橙小橙”。停顿后执行，完成后继续听，直到你说“停止”。[连续指挥](android/app/src/main/java/com/wangzan101/mika/assistant/live/HandsFreeService.kt) |
| 人名听对了音，写错了字 | 先搜汉字。对支持的人名搜索，只有连续两次看到相同的未命中结果，才试一次拼音。页面还在变时继续等。[判断逻辑](android/app/src/main/java/com/wangzan101/mika/capsule/PersonResults.kt) |
| 抖音还停在上次的视频，微信还在二级页面 | 在支持的页面寻找搜索入口，必要时回退再定位。遇到能明确识别主应用与分身的系统选择框，优先主应用。[页面导航](android/app/src/main/java/com/wangzan101/mika/capsule/AppLookup.kt) · [分身选择](android/app/src/main/java/com/wangzan101/mika/cap/phone/a11y/PrimaryApp.kt) |
| 说“返回”也要等模型规划 | 常用导航、部分搜索和可见文字读取有本机处理路径。复杂任务再交给配置的模型。[指令分流](android/app/src/main/java/com/wangzan101/mika/capsule/QuickNavigation.kt) |

## 开始使用

1. **安装。** 现代 Android 手机优先选 [ARM64 安装包](https://github.com/CZX-LBJ/Orange/releases/download/v1.0.9-orange.10/Orange-1.0.9-orange.10-arm64-v8a.apk)。手机操作功能需要 Android 12 或更新版本，推荐 Android 14 及以上。离线中文语音所需的原生库面向 ARM64，通用包不代表所有架构都有完整语音能力。
2. **开启语音。** 在「设置 → 手机操作」开启 Orange 无障碍服务和语音唤醒，允许麦克风与通知。需要复杂任务时，在「设置 → 模型」配置自己的模型服务。
3. **切到另一款应用。** 保持手机解锁，说“小橙小橙，打开抖音”。等页面出现，接着说“搜索人民日报”，再说“看一下搜索结果”。说“停止”回到等待唤醒。

### 什么时候需要共享屏幕？

| 想做什么 | 可以这样说 | 屏幕行为 |
| --- | --- | --- |
| 在当前页面继续操作 | “使用真实屏幕” | 默认模式。通过已授权的无障碍服务读取控件、执行手势，必要时使用系统允许的截图和文字识别。 |
| 让小橙每一步都核对共享画面 | “打开看屏执行” | 确认 Android 整屏共享后，按需读取新画面。拒绝授权时丢弃等待执行的指令。 |
| 结束共享并继续对话 | “关闭看屏执行” | 结束本轮语音共享，仍可接着说。 |
| 把新任务交给独立屏幕 | “使用虚拟屏幕” | 需要先连接手机助手。部分应用不支持虚拟屏幕。 |
| 结束本轮指挥 | “停止” | 返回等待唤醒。要停止使用麦克风，可以说“关闭语音唤醒”。 |

**隐私边界。** 本地唤醒不代表所有任务都离线。复杂任务可能把页面文字、截图和指令发送给你选择的模型。锁屏时暂停麦克风并结束共享。受系统保护的页面可能无法读取。微信通知预览需要另行授权，只能看到通知提供的内容。[了解权限与限制](docs/usage.md)

## 与同类开源项目的侧重点

| 项目 | 主要入口 | 适合的使用场景 |
| --- | --- | --- |
| **Orange** | Android 应用、中文唤醒词、悬浮字幕 | 自己使用手机时，一句话接一句话地操作，按需切换屏幕和共享状态。 |
| [Mika](https://github.com/wangzan101/Mika/tree/v0.1.68) | 手机上的通用智能助手 | 后台虚拟屏、网页和工具任务。Orange 继承了它的任务系统、模型接入和虚拟屏能力。 |
| [Open-AutoGLM](https://github.com/zai-org/Open-AutoGLM) | 手机智能体模型、Python 框架、ADB | 部署视觉模型，构建和研究自然语言手机控制流程。 |
| [Mobilerun](https://github.com/droidrun/mobilerun) | Python、CLI、MCP | 从开发工具编排本地或云端的 Android 与 iOS 设备。 |

比较依据是各项目公开文档描述的典型用法。这里没有跨项目的速度或成功率排名。

## 开发与许可

- [工作原理](docs/architecture.md) · [构建与测试](docs/build.md) · [使用与排错](docs/usage.md)
- [Android 应用](android/app/) · [任务引擎](android/core/) · [构建工具](android/tools/)
- Orange 原创贡献采用 [MIT](LICENSE)。继承自 Mika 的代码保留 [Apache 2.0](android/licenses/Apache-2.0.txt)。模型及第三方组件按其各自许可分发，详见 [NOTICE](NOTICE) 和 [依赖声明](android/licenses/THIRD_PARTY_NOTICES.md)。

欢迎提交可复现的 [问题](https://github.com/CZX-LBJ/Orange/issues)。请只写系统版本、操作步骤和脱敏后的现象，不要上传聊天记录、账号、密钥或设备标识。
