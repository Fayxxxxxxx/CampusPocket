# 开发文档

## 环境

- Android SDK Platform 34、Build Tools 34.0.0
- Android Gradle Plugin 8.2.2；Gradle 8.2+；JDK 17（Android Studio 自带 JDK 即可）
- 离线测试：JDK 17+、Python 3（不需要手机、网络或 API Key）

## 准备本机英文转写

在仓库根目录运行 `python prepare_offline.py`，再打开 source 工程。脚本下载并校验 sherpa-onnx 1.12.27、ONNX Runtime 许可和 Zipformer 英文模型，将 Java 依赖、两个 ARM 架构的运行库和模型放入应用目录。可传入目录参数指定缓存路径。模型和运行库不直接提交到 Git。来源见[第三方说明](../source/app/src/main/assets/zip-en/NOTICE.txt)。

仅运行 Python 和 JDK 离线回归时，无需下载模型。

## 构建

```bash
cd source
gradle assembleDebug      # 或使用 Android Studio 打开 source 目录
```

- debug 变体沿用分享版包名 dev.campuspocket.app.practice.share.r504，版本 6.0.0（600）。
- 项目自带 `build.gradle` 使用 Gradle 属性注入密钥：
  ```groovy
  buildConfigField "String", "BUNDLED_DEEPSEEK_KEY", "\"${project.findProperty('DEEPSEEK_API_KEY') ?: ''}\""
  ```
  默认空字符串，即 APK 不内置密钥，用户在 App 设置里填写。
- 若确实需要在构建时注入（**不要公开分发**），在 `~/.gradle/gradle.properties` 中添加 `DEEPSEEK_API_KEY=...` 与 `PERSONAL_VOICE_API_KEY=...`，或使用 `-P` 参数。
- 公开仓库不包含 `private-provider.properties`；`.gitignore` 已忽略该文件、keystore、构建产物。

> 说明：本项目代码的历史本地构建使用过自定义 d8 脚本（JDK 8）。仓库现在以标准 Gradle 工程为准；如遇 Gradle/AGP 版本问题，请按 Android Studio 提示对齐 Gradle 与 JDK。

## 离线回归

```bash
python verify.py            # 全部：core + flow + audio
python verify.py core       # 仅 core
python verify.py flow       # 仅 flow
python verify.py audio      # 仅 audio
```

回归使用 `source/app` 中的纯逻辑类 + `lab/` 中的 Android 桩/fake（Handler、AccessibilityService、MediaPlayer 等），不启动设备。

- **core**：`TrainingPage`、`TrainingScore`、`Step2*` 解析/遍历、`TrainingSafety`、`TrainingWave`、`TrainingRestartPolicy` 等纯逻辑检查。
- **flow**：`Step2FlowCheck`（30 场景）、`Step2EdgeCheck`（19 场景，含持久三次封顶、pending 恢复）、`DialogueFlowCheck`（对话 10 轮、语音只有气泡时的文本显示处理、评价/报告）、`RepeatHintsCheck`（Step3 英文提示词复述链路）等。
- **audio**：`NaturalPlaybackRegression`（播放进度、重复/缺失完成回调、提前停止、解码错误）。
- **听力专项**：`verify.py` 末尾依次运行 `verify_mic/q4/transitions/listening/wav/offline/guard/journal.py`，覆盖麦克风就绪、题目数、阶段切换、转写切分与音频头、报告轮次门控、复盘日志序列化与导出。

关键测试文件：

- `source/checks/`：核心逻辑检查（如 `Step2RoutingCheck` 含英文提示词题型识别与 `hintCandidates`，共 17 项断言）
- `lab/flow/src/dev/campuspocket/app/`：流程测试与 fake
- `lab/audio/`：音频相关测试

## 代码结构

```
source/app/src/main/java/dev/campuspocket/app/
├── USpeakingActivity.java      主入口/主页
├── TrainingSettingsActivity.java  API 与语音设置
├── VoiceActivity.java          我的音色（录音样本 + 硅基流动）
├── USpeakingTraining.java      训练状态机（核心）
├── USpeakingMonitor.java       监测循环、浮窗面板、自动续跑熔断
├── CampusService.java          无障碍服务：采集/手势/截图/长按
├── TrainingPage.java           页面识别与解析
├── SpeakingCards.java          Step2 卡片句子解析
├── Step2Traversal.java / Step2Scroll.java / Step2Sweep.java / Step2OpenGate.java / Step2RetryGuard.java / Step2Result.java / Step2Checkpoint.java
├── TrainingModel.java          文本模型提示与校验
├── ModelClient.java            HTTP 调用、重试与错误映射
├── TrainingAudio.java          本地 TTS/在线语音播放与时长处理
├── VoiceClient.java            硅基流动语音 API
├── TrainingHold.java           长按录音手势（单段长按）
├── TrainingSafety.java / TrainingStallGuard.java
├── TrainingWave.java / TrainingScore.java / TrainingRestartPolicy.java
├── Store.java                  配置/密钥/断点存储
├── OverlayWindow.java          无障碍浮窗
└── KeepAliveService.java       前台保活
```

训练阶段：`ROUTE → NAVIGATING / OPENING_CARD / SCROLLING → GENERATING_REPLY → PREPARING_AUDIO → AUDIO_READY → WAIT_RECORD → SPEAKING → WAIT_STOP → WAIT_RESULT`。每阶段由 `USpeakingTraining.tick()` 驱动；`USpeakingEngine` 负责把无障碍节点快照解析成页面状态。

## 听力模块

- `ListeningTraining.java`：U听力状态机（`tick()` 驱动），依次处理首页/导学、Pre（选词、释义、跟读、视听单词跟读）、While（长对话/短文选择、视听视频要题/选择/填空/订正、配音）、Post（错题讲解、口头填空、整句跟读）、定位精听与训练报告。
- `ListeningPage.java`：只读解析当前屏幕文字（`HOME/GUIDE/PRE/WHILE/POST/SPOT/REPORT/OTHER`），识别不到 15 秒即暂停。
- `ListeningRoundGate.java` / `ListeningPlaybackEnd.java` / `ListeningMicGate.java` / `ListeningQuestionCheck.java`：轮次与旧报告拦截、播放结束判定、麦克风就绪判定、题目完整性检查。
- `PlaybackCapture.java`：Android 10+ `AudioPlaybackCapture` 系统内录，课程音频 16 kHz 单声道（最长 600 秒/24 MB），需要一次性系统授权并在同一会话内复用。
- `OfflineEnglish.java`：sherpa-onnx Zipformer 英文本机转写，模型来自 `source/app/src/main/assets/zip-en`，三栏转写配置全空时启用；否则走 `ModelClient.transcribe()` 云端转写。
- `ListeningJournal.java`：本机结构化复盘日志（`listening_journal_v1`，最近 30 轮，Base64URL 行格式，无 Android 依赖），在 `ListeningTraining.saveReport()/finish()` 写入；`ListeningReviewActivity` 展示、复制、导出 TXT，旧版 `review_*` 缓存仍兼容显示。
- 日志 tag：流程 `CPB-L`、内录 `CPB-Audio`、本机识别 `CPB-ASR`。

自动续跑：`USpeakingMonitor.trainingFinished()` 根据 `run.verifiedProgress()` 和 `run.restartForbidden()` 决定是否自动重启，使用 `TrainingRestartPolicy`（连续 4 次无进展熔断，退避 4/8/16 秒）。

## 添加/修复一个页面题型

1. 在 `TrainingPage` 中加识别规则和字段（如 Step3 提示词复述的 `repeatHints/hintWords`）。
2. 在 `USpeakingTraining` 的 `route()`/`cloze()` 等分支接入。
3. 在 `source/checks` 或 `lab/flow` 补离线用例。
4. 跑 `python verify.py`；改完后在真机确认，日志前缀 `CPB-T`。

## 日志与诊断

- 业务日志 tag：`CPB-T`。
- App 内诊断：主页/浮窗「保存诊断包」（不记录朗读原文；页面快照可能包含屏幕文字）。
- 真机调试不建议用 `uiautomator dump`（会清掉无障碍）。

## 贡献

- 只提交源码、测试和文档，不提交 API Key、签名文件、个人设备信息或截图里的姓名/学号。
- PR 前请跑 `python verify.py`，并在描述里说明测试设备/系统与复现步骤。
