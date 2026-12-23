# 聆章（ChapterPulse）— Android 原生有声小说与同步歌词播放器

专为 **`textToVideoTool`（NovelVoice Studio）** 产出的小说章节音频与同步字幕打造的 **Android 原生播放器**，采用 **Kotlin + Jetpack Compose + Google Material Design 3（Material You）+ AndroidX Media3**。

## 核心功能

- **精准同步歌词阅读**：
  - 优先自动匹配同目录下的同名 **`.lrc` / `.srt`** 外挂字幕文件（内置 UTF-8 / BOM / UTF-16 / GB18030 自动解码，杜绝中文乱码）；
  - 自动兜底解析 MP3 内嵌的 **ID3v2.3 / ID3v2.4 `SYLT` 同步歌词帧与 `USLT` LRC 歌词文本**；
  - 独立高亮 `角色名：对白` 中的角色标签，支持标准封面视图与全屏沉浸歌词视图切换、点击任意句跳转进度、字号与时间偏移微调。
- **顺序播放与智能章节排序**：
  - 自动识别 `001_第1章 正文.mp3`、中文数字章节（如 `第十二章`、`第一百零五回`）、卷号（`第一卷`）、`序章/楔子`、`番外/尾声`、ID3 `TRCK` 音轨号及自然数字排序；
  - 默认顺序播放（支持切换列表循环 / 单章循环），支持按书目文件夹自动分组与按书自动断点续播。
- **定时关闭（关闭前等当前章节播放完毕）**：
  - 内置 15 / 30 / 45 / 60 / 90 分钟、自定义时长滑块与「播完本章」；
  - 默认开启 **「关闭前等当前章节播放完毕」**：倒计时归零时不粗暴打断剧情，自动等待本章自然播放完毕后暂停并定格到下一章起点。
- **原生硬件 DSP 音效与 5 段均衡器**：
  - 基于 Android 原生 `Equalizer` + `BassBoost` + `Virtualizer` + `LoudnessEnhancer`；
  - 预置 6 套听书与音乐调校方案：**原声平衡 / 清澈人声 / 深夜助眠 / 影院环绕 / 浑厚低音 / 播客通透**，支持 5 段 EQ 与声场参数自定义。
- **优雅的 Google Material Design 3 体验**：
  - 支持 Android 12+ Material You 壁纸动态取色与浅色 / 深色 / 跟随系统切换；
  - 完整后台播放服务、系统通知栏与锁屏控制、蓝牙/线控切歌、拔耳机自动暂停、0.5x–2.5x 变速不变调、快退 10s / 快进 30s。
- **应用内自动与手动检查更新**：
  - 支持启动时静默自动检测与首页顶栏一键手动检测 **GitHub Releases** 最新版本；
  - 支持查看更新日志、应用内实时进度下载 APK 并通过 `FileProvider` 一键拉起安装，也支持一键跳转浏览器下载。

## 项目结构

```text
├── core/                                # 纯 Kotlin 领域核心模块（零 Android 依赖，可独立单测）
│   └── src/main/kotlin/com/chapterpulse/core/
│       ├── chapter/ChapterSorter.kt     # 智能网文章节与自然排序引擎
│       ├── lyrics/                      # LRC / SRT / ID3v2.3&2.4 解析、编码检测与二分同步
│       ├── timer/SleepTimerController.kt# 定时关闭与「等本章播完」状态机
│       └── audio/SoundEffectPresets.kt  # 6 套音效预设与多设备 EQ 频段映射
├── app/                                 # Android 原生应用（Jetpack Compose + Material 3 + Media3）
│   └── src/main/kotlin/com/chapterpulse/player/
│       ├── data/                        # SAF 目录扫描、歌词仓储、DataStore 断点续播配置
│       ├── playback/                    # Media3 后台播放服务、原生 AudioEffect DSP、播放控制器
│       └── ui/                          # Material 3 主题、书架、迷你播控条、全屏播放与 BottomSheet
└── .github/workflows/android-build.yml  # GitHub Actions 自动单测与 APK 构建
```

## 构建与打包 APK

### 方式一：GitHub Actions 一键自动出包（推荐，免本地装 SDK）
1. 将本仓库推送到 GitHub；
2. 打开仓库的 **Actions → Android CI & APK Build**（推送到 `main`/`master` 自动触发，也可点击 **Run workflow** 手动触发）；
3. 构建完成后在底部 **Artifacts** 下载 `ChapterPulse-debug-apk`，解压即可直接安装到安卓手机。

### 方式二：Android Studio 本地编译
1. 使用 **Android Studio Ladybug (2024.2)+** 打开本目录（需 JDK 17+ 与 Android SDK API 35）；
2. 等待 Gradle Sync 完成；
3. 点击 **Build → Build Bundle(s) / APK(s) → Build APK(s)**，或连接手机直接点击 **Run** 安装。

### 方式三：运行核心引擎单元测试（仅需 JDK 17+，无需 Android SDK）
```bash
./gradlew :core:test
```
