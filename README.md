# CampusPocket（校园随练）

**[下载 6.1.1 测试版 APK](https://github.com/Fayxxxxxxx/CampusPocket/releases/download/v6.1.1-test/CampusPocket-6.1.1-no-key.apk)** · [听力使用说明书](docs/听力使用说明书.md) · [更新记录](CHANGELOG.md) · [稳定版 6.0.0](https://github.com/Fayxxxxxxx/CampusPocket/releases/tag/v6.0.0)

大家一定要记得打开无障碍
现已支持听力 口语部分
6.1.1 修复了连续训练重复计算旧报告的问题。完成一轮后会等首页刷新，确认做过新题才记录下一份报告。浮窗会显示当前版本和朗读音色。

分享版支持在 ARM 手机上识别英文听力。使用 DeepSeek 时，配置文本模型，将「转写接口」下的地址、密钥和模型 ID 三栏全部留空，保存后点「离线识别自检」。安装包不含 API 密钥。题目、选项和识别出的文字仍会发给文本模型，可能产生费用。

听力训练需要 Android 10 或以上。首次建议在 U听力首页展开浮窗，点「仅续答本轮」。训练会自动提交。音频播完后若仍在采集，可点「结束采集并转写」。要退出才点「停止听力训练」。同一时间只开启一个版本的无障碍服务。

> 面向 U校园「自适应训练·口语」的 Android 无障碍自动化助手：自动完成 Step 2 跟读 → Step 3 → AI 口语对话 10 轮 → 评价 → 自由表达 → 提交 → 回主页，并自动进入下一话题，直到你手动停止。

![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white)
![License](https://img.shields.io/badge/License-MIT-yellow)
![Version](https://img.shields.io/badge/version-6.1.1--test-blue)
![GitHub](https://img.shields.io/badge/GitHub-Fayxxxxxxx%2FCampusPocket-181717?logo=github)
![verify](https://github.com/Fayxxxxxxx/CampusPocket/actions/workflows/verify.yml/badge.svg)

- 仓库：<https://github.com/Fayxxxxxxx/CampusPocket>
- 下载：<https://github.com/Fayxxxxxxx/CampusPocket/releases>

> 本项目与 U校园 官方无关，仅用于个人学习与练习场景。请先阅读文末[免责声明](#免责声明)与[隐私说明](docs/PRIVACY.md)。

---

## 界面预览

| 主页 | API 与语音设置 |
|---|---|
| ![主页](docs/screenshots/home.png) | ![设置](docs/screenshots/settings.png) |

---

## 它能做什么

- **Step 2 自动跟读**：逐句展开、朗读、录音、等待评分；达标自动下一页；低分最多重录 3 次（次数跨重启记住，满 3 次仍低分时保留成绩并继续）。
- **Step 3 自动作答**：支持选词填空、中文提示翻译/复述、英文提示词复述（从本轮 Step 2 原句里选择包含提示词的原句，不编造句子）。
- **AI 口语对话**：自动按「按住说话 → 朗读 → 松开发送」，完成 10/10 话轮后自动结束对话并选择「还不错」。
- **自由表达**：自动录音、提交、确认提交。
- **自动下一轮**：回主页等待卡片刷新，自动点「开始训练/继续训练」，循环直到手动停止。
- **自动续跑防呆**：按“本轮是否有已验证进展”计数，连续 4 次无进展会暂停并等待（退避 4/8/16 秒）；安全上限、配置缺失、离开前台、无障碍中断等情况不会自动重启。
- **本机运行**：界面读取、点击/滑动/长按都在本机由无障碍服务完成；本机英文转写在手机上处理练习音频，选择云端转写时才向转写服务发送音频。两种模式都会向文本接口发送题目和相关原文。详见[隐私说明](docs/PRIVACY.md)。

### 已验证内容（版本 5.0.4-local）

在 Android 16 的一台小米手机上真机跑通：完整一轮（Step2 → Step3 → 对话 10 轮 → 评价 → 自由表达 → 提交 → 回主页 → 自动进入新话题）；Step2 三次封顶跨重启；pending 自动恢复；对话长按时长修复；自动续跑熔断。  
Step3 英文提示词复述题已离线测试通过，完整真机轮次仍建议按教程验证。详见 [CHANGELOG.md](CHANGELOG.md)。

---

## 旧版口语 5.0.4 下载与安装

1. 打开 [Releases](https://github.com/Fayxxxxxxx/CampusPocket/releases) 下载口语稳定版 APK（`CampusPocket-5.0.4-local.apk`）。
2. 传到手机安装（允许「安装未知应用」）。
3. 按教程开启权限并配置 API Key。**本仓库的 APK 不内置任何 API Key**，需要你自己填写。

**详细教程**：见 [docs/使用教程.md](docs/使用教程.md)（含逐项权限、小米/ColorOS 设置、日志排查）。

### 必需 / 可选权限

| 权限 | 作用 | 是否必需 |
|---|---|---|
| 无障碍服务 | 识别 U校园 页面文字、派发点击/滑动/长按 | **必需** |
| 麦克风（U校园 与 校园随练） | U校园 录音评分；本 App 的录音相关功能 | 必须给 U校园；本 App 也请允许 |
| 通知 / 前台服务 | 保活与状态提示 | 建议 |
| 网络 | 调用你配置的文本模型和语音服务；U校园 自身联网 | 必需 |

> 浮窗使用无障碍覆盖层（`TYPE_ACCESSIBILITY_OVERLAY`），开启无障碍后即出现，**不需要**单独授予“显示在其他应用上层/悬浮窗”权限。部分系统设置里仍能手动开启悬浮窗权限，但本项目不依赖它。

### 配置 API Key

打开 App →「API 与语音」：

- **文本模型**（必需）：用于对话回答、填空题、复述题选句。
  - 接口地址、API 密钥、模型 ID 请按你的服务商填写；
  - 作者测试时默认值是 `https://api.deepseek.com` 与 `deepseek-flash`，如果你的账号使用别的模型 ID（例如 `deepseek-chat`），直接在设置里改成可用的即可。
- **语音**（可选）：
  - 不配置时使用 Android 系统英语 TTS（质量取决于手机自带语音引擎，部分机型会把单词逐个字母读出）；
  - 想要更自然的朗读，可在「API 与语音」→「我的音色」中填写硅基流动 API Key 并录制一段样本创建个人音色；不创建音色但保存过 Key 时会使用预置女声。
- **阈值**：Step 2 默认 80 分、其他题型默认 85 分，可在设置里调整；不建议随意改动。
- 密钥只保存在本机（`SharedPreferences` 加密存储），不会上传到本项目作者的任何服务器。

---

## 开始使用

1. 打开 U校园 → U听说 → 口语 → 当前话题的**口语训练目录页**（能看到 范例学习 / AI口语对话 / 自由表达）。
2. 点浮窗气泡展开「U听说监测」面板。
3. 选择：
   - **「开始口语训练」**：完整流程并自动下一轮；
   - **「只练 Step 2」**：需先在 U校园 打开 Step 2 跟读页，核对完停在跟读页。
4. 手动停止：点浮窗「停止口语训练」。停止后不会自动重启。

详细流程、常见问题、日志排查见 [docs/使用教程.md](docs/使用教程.md) 与 [docs/FAQ.md](docs/FAQ.md)。

---

## 已知限制

- **听力训练**需要 Android 10 及以上与 ARM 设备；本机英文转写目前只支持英文，页面结构不符时会安全暂停，不自动猜答案。
- 只在 Android 16 的一台小米真机上做过深度验证；不同系统/分辨率/U校园 版本可能页面结构不同，无法识别的页面会安全暂停而不是乱点。
- **Step 3 英文提示词复述题**：需要本轮先用本版本跑过 Step 2 收集原句。若从 Step 2 已完成的旧话题中途进入，或重装后直接从 Step 3 开始，会提示找不到原句并停止自动续跑（故意如此，避免编造句子）。详见教程第 8 节。
- 本版本**不会自动点 Step 3 的喇叭图标**：程序根据 Step 2 原句和提示词确定要复述的句子，喇叭仅供真人核对。
- 朗读依赖系统 TTS 或第三方语音服务；网络不稳定时会重试，可能增加等待时间。
- 本项目通过无障碍模拟操作，U校园 更新可能使部分步骤失效。

---

## 项目结构

```
.
├── source/                 Android 工程（Java，零第三方依赖）
│   ├── app/               应用模块（AndroidManifest、源码、资源、build.gradle）
│   └── checks/            核心逻辑离线检查
├── lab/                   离线回放/流程测试（JDK 即可运行，无需手机）
├── verify.py              一键离线回归：core / flow / audio
├── docs/                  使用教程、FAQ、开发文档、隐私说明、分享文案
├── CHANGELOG.md           版本与修复记录
└── LICENSE                MIT
```

核心文件简述：

| 文件 | 作用 |
|---|---|
| `USpeakingTraining.java` | 训练状态机：路由、Step2/Step3、对话、自由表达、报告、自动下一轮 |
| `USpeakingMonitor.java` | 浮窗面板、监测循环、自动续跑监督与熔断 |
| `CampusService.java` | 无障碍采集、手势注入、截图/长按 |
| `SpeakingCards.java` / `Step2*.java` | Step2 句子解析、遍历、核对与结果绑定 |
| `TrainingPage.java` | 页面分类与解析（题目、选项、对话、报告等） |
| `TrainingModel.java` / `VoiceClient.java` | 文本模型提示与校验、在线语音合成 |
| `TrainingAudio.java` / `TrainingHold.java` | 语音播放、长按录音 |
| `ListeningTraining.java` / `ListeningPage.java` | U听力流程状态机、页面识别 |
| `PlaybackCapture.java` / `OfflineEnglish.java` | 系统音频内录、本机英文转写 |
| `ListeningJournal.java` / `ListeningReviewActivity.java` | 听力复盘的结构化本机记录、查看与导出 |

---

## 构建

要求：Android SDK Platform 34、Build Tools 34.0.0、JDK 17+（Gradle 8.2+ 与 AGP 8.2.2）。

```bash
# 在仓库根目录准备并校验英文模型和 ARM 运行库
python prepare_offline.py
cd source
# 方式一：用 Android Studio 打开 source 目录并 Sync，然后 Run/Build APK
# 方式二：已安装 Gradle 8.2+ 时
gradle assembleDebug
```

- 默认不注入任何 API Key，构建出的 APK 与 Release 一样需要用户在 App 内填写自己的 Key。
- 如果你想在**构建时**内置 Key（注意：这样 APK 会包含你的 Key，**不要公开分发**），可以在 `~/.gradle/gradle.properties` 中写：
  ```properties
  DEEPSEEK_API_KEY=你的文本模型Key
  PERSONAL_VOICE_API_KEY=你的硅基流动Key
  ```
  或使用 `gradle assembleDebug -PDEEPSEEK_API_KEY=... -PPERSONAL_VOICE_API_KEY=...`。
- debug 构建包名为 dev.campuspocket.app.practice.share.r504，版本为 6.1.1-test（602）。

### 离线测试

只需要 JDK 17+ 和 Python 3（不需要手机、账号或网络）：

```bash
python verify.py
# 全部通过时最后输出 PASS
```

回归分为 `core`（页面解析/评分/安全/音频时长等）、`flow`（Step2 30 场景、Step3、对话 10 轮、提示词复述等）、`audio`（音频与播放回归）以及听力专项检查（`verify_*.py`，含复盘日志 `verify_journal.py`）。

更多见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

---

## 隐私与数据

见 [docs/PRIVACY.md](docs/PRIVACY.md)。简要说明：

- 本 App 不上传界面数据到作者服务器；只把你配置的文本/语音服务所需的文本发给对应第三方接口。
- 不采集、不保存 U校园 账号密码；不修改 U校园 服务端数据。
- API Key 加密保存在本机；仓库和 Release APK 均不内置任何 Key。
- 诊断日志不记录朗读原文；分享诊断包前请自行检查其中的屏幕文字。

---

## 贡献与反馈

- 欢迎提 Issue / PR：页面结构变化、机型适配、解析规则改进、测试用例补充都很有价值。
- 提交日志前请删掉 API Key、账号、姓名、学号等敏感信息。
- 发现安全问题请勿公开贴 Key，先通过 Issue 或私下联系维护者。
- 提交前请跑一遍 `python verify.py`。

---

## 免责声明

- 本项目仅供**个人学习、研究和自动化技术交流**使用，**与 U校园 官方及其关联方无关**，“U校园”等名称与商标归其权利人所有。
- 请遵守你所在学校、课程和 U校园 平台的用户协议；不要用于考试作弊、替考、伪造成绩或其他违反学术诚信的行为；由此产生的一切后果由使用者自行承担。
- 自动化操作可能受 U校园 版本更新、系统限制、网络状况影响而失败；本项目按“现状”提供，不保证可用性与适用性。
- 本项目不提供 API Key、不代充、不提供任何破解/绕过付费能力。

---

## License

[MIT](LICENSE) © 2026 CampusPocket Contributors
