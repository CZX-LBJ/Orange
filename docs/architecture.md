# 一句指令怎样落到当前页面

下面两条路径共享同一个语音会话。默认路径无需创建 Android 整屏共享会话。需要更细的画面信息时，用户可以单独开启共享。

```mermaid
flowchart TD
    A(["小橙小橙"]) --> B["本机检测人声与停顿，识别指令"]
    B --> C{"用户的意图"}
    C -->|切换屏幕| D["更新目标，清空旧页面待执行指令"]
    C -->|打开看屏执行| E{"系统共享授权"}
    E -->|拒绝| F["丢弃待执行指令"]
    E -->|同意| G["本次会话按需获取画面"]
    C -->|执行任务| H{"目标屏幕和当前页面"}
    H -->|真实屏幕常用操作| I["本机定位控件，核对结果"]
    H -->|复杂任务或虚拟屏幕| J["任务引擎与所选模型"]
    I --> K["悬浮字幕"]
    J --> K
    D --> B
    F --> B
    G --> B
    K --> B
    C -->|停止| L(["结束对话，回到等待唤醒"])
```

## 唤醒后怎样接住第一句话

[WakeAudio](../android/app/src/main/java/com/wangzan101/mika/assistant/live/WakeAudio.kt) 在等待唤醒时只检测关键词。唤醒后，Silero VAD 每次处理 32 毫秒的新音频，在约 480 毫秒的停顿后结束这一句。持续的环境声不再单凭音量决定一句话是否结束。

如果唤醒和指令连在一起，识别器会先尝试整句话。如果没有识别出完整称呼，只有唤醒命中之后的音频可以单独重试。唤醒前已经说完的话不会作为指令提交。[语音边界测试](../android/app/src/test/java/com/wangzan101/mika/assistant/live/VoiceCaptureTest.kt)

## 分清输入、判断和执行

- [VoiceTurns](../android/app/src/main/java/com/wangzan101/mika/assistant/live/VoiceTurns.kt) 识别唤醒词、单次指令、连续对话与停止。长句在本地分段识别，等一句结束再提交。
- [VoiceDisplay](../android/app/src/main/java/com/wangzan101/mika/assistant/live/VoiceDisplay.kt) 区分“打开看屏执行”和“搜索打开看屏执行”。前者是控制命令，后者保留为搜索内容。
- [HandsFreeService](../android/app/src/main/java/com/wangzan101/mika/assistant/live/HandsFreeService.kt) 串行处理短指令。上一条手势结束后才解析下一次“搜索”的目标应用。切换屏幕时使旧操作队列失效，避免把待执行的点击带到另一块屏幕。
- [OnDeviceScreen](../android/app/src/main/java/com/wangzan101/mika/cap/phone/a11y/OnDeviceScreen.kt) 核对焦点、目标应用和页面状态。需要输入密码或画面不可用时，不能依靠先前坐标继续盲点。
- [VisibleMail](../android/app/src/main/java/com/wangzan101/mika/assistant/live/VisibleMail.kt) 根据当前 QQ 邮箱列表解析序号。这里的第一封指当前可识别列表的第一项，不保证是整个账号收到的最新一封。

## 搜索为什么要等两次

假设要找“林晨”，语音识别成了“林辰”。小橙先把“林辰”交给目标应用。第一次没有看见匹配时，可能只是列表还没加载完。

| 页面证据 | 下一步 |
| --- | --- |
| 出现匹配项 | 保留汉字结果 |
| 列表还在变化、界面无法确认 | 等待或停下，不擅自改字 |
| 支持的微信或抖音人名搜索连续出现相同的未命中结果 | 只把人名转成拼音，如 `linchen`，再尝试一次 |

拼音重试不是身份验证。相同读音可能指向不同的人，发送消息前仍须核对对象。参见 [PersonSearch](../android/app/src/main/java/com/wangzan101/mika/capsule/PersonSearch.kt)、[PersonResults](../android/app/src/main/java/com/wangzan101/mika/capsule/PersonResults.kt) 和 [测试](../android/app/src/test/java/com/wangzan101/mika/capsule/PersonSearchTest.kt)。
