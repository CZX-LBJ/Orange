# 构建 Orange 109

仓库只放当前 Android 源码和开发所需文件。APK 和运行环境对应源码请从 [v1.0.9-orange.10](https://github.com/CZX-LBJ/Orange/releases/tag/v1.0.9-orange.10) 下载。根目录下的 `android/` 是 Gradle 工程，Android Studio 也请打开这个目录。

## 本地构建

准备 JDK 17、Android SDK Platform 36、Python 3.10 或更高版本。设置 `JAVA_HOME` 和 `ANDROID_HOME`，或在本机的 `android/local.properties` 指定 SDK。首次构建需要联网下载依赖。

```bash
git clone --depth 1 --branch v1.0.9-orange.10 https://github.com/CZX-LBJ/Orange.git
cd Orange/android
python3 tools/prepare.py
./gradlew :app:assemblePerf
```

Windows PowerShell 在仓库根目录运行以下命令。

```powershell
Set-Location android
py -3 tools/prepare.py
.\gradlew.bat :app:assemblePerf
```

输出目录为 `app/build/outputs/apk/perf/`。优先安装 `app-arm64-v8a-perf.apk`，另一份是 `app-universal-perf.apk`。两个文件都可独立安装。

**签名与数据。** 109 是体验版，采用 Android 调试证书签名的 perf 构建。私钥不在仓库中。自行构建的包使用自己的本地证书，通常不能覆盖安装下载的 APK。希望并行安装测试时，构建命令加上 `-PdevInstall`，使用独立的 `.dev` 应用 ID。卸载前请先备份自己的数据。

## 为什么要运行 prepare.py

[依赖清单](../android/tools/assets.json) 固定两个 Android 库、Alpine 运行环境和 SenseVoice Small 量化模型的公开下载地址、文件大小和 SHA-256。准备脚本只依赖 Python 标准库。它不需要账号或 API 密钥。四个文件合计约 336 MiB，已存在且校验通过时跳过下载。如果文件不匹配，先检查再手动移走异常文件。

```bash
python3 tools/prepare.py --check
```

使用上述命令可以只校验本地文件。代码中的上游包名和部分构建任务保留自 Mika。此仓库专注 Android，未包含上游的其他客户端、开发评测数据和发布签名配置。

## 快速检查

在 `android/` 下运行单元测试。以下命令只验证语音分段、指令分流、人名搜索和页面读取，无法替代真机测试。

```bash
./gradlew :app:testDebugUnitTest --tests '*VoiceCaptureTest' --tests '*VoiceTurnsTest' --tests '*PersonSearchTest' --tests '*LiveReadTest'
```

发布页提供 `SHA256SUMS.txt`。Linux 下载对应文件后可运行 `sha256sum --check --ignore-missing SHA256SUMS.txt`。Windows 可用 `Get-FileHash -Algorithm SHA256 .\Orange-1.0.9-orange.10-arm64-v8a.apk` 比对。

内置运行环境各有独立许可。请一并查看 [NOTICE](../NOTICE)、[第三方声明](../android/licenses/THIRD_PARTY_NOTICES.md)、[构建脚本](../android/tools/sandbox/) 和发布页的 `Orange-1.0.9-orange.10-runtime-sources.tar.gz`。
