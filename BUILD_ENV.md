# 构建环境最小化安装计划（全部装 D 盘，不占用 C 盘）

> 本机 C 盘仅剩约 5.8GB，故 JDK / Android SDK / Gradle 全部安装到 D 盘。

## 需要安装的组件

| 组件 | 版本 | 安装位置 | 大小（约） |
|---|---|---|---|
| JDK | Temurin 17 (LTS) | `D:\build-env\jdk-17` | ~320MB |
| Android cmdline-tools | latest | `D:\android-sdk\cmdline-tools\latest` | ~130MB |
| Android SDK Platform | android-35 | `D:\android-sdk\platforms\android-35` | ~70MB |
| Build-Tools | 35.0.0 | `D:\android-sdk\build-tools\35.0.0` | ~60MB |
| Platform-tools (adb) | latest | `D:\android-sdk\platform-tools` | ~60MB |
| Gradle | 8.9（wrapper 自动下载） | `D:\gradle\gradle-8.9` | ~130MB |

合计磁盘占用约 800MB，全部在 D 盘。

## 安装步骤

1. **下载 Temurin JDK 17 zip**（免安装版），解压到 `D:\build-env\jdk-17`
2. **下载 Android commandline tools zip**，解压到 `D:\android-sdk\cmdline-tools\latest`
3. **设置环境变量**（用户级，不写 C 盘系统目录之外的东西）：
   - `JAVA_HOME = D:\build-env\jdk-17`
   - `ANDROID_HOME = D:\android-sdk`（同时写进项目 `local.properties`：`sdk.dir=D:\\android-sdk`）
   - `GRADLE_USER_HOME = D:\gradle-home`（Gradle 缓存也放 D 盘，C 盘默认会占几个 GB）
4. **用 sdkmanager 装组件**：
   ```
   sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"
   ```
5. **构建**：项目根目录执行 `gradle assembleDebug`，APK 产物在
   `app/build/outputs/apk/debug/app-debug.apk`

## 注意事项

- 构建首次运行需联网下载 Gradle 发行版和依赖（约 500MB），可在 `settings.gradle.kts`
  中切换阿里云镜像加速。
- 手机开启「开发者选项 → USB 调试」后，用 `adb install app-debug.apk` 直接安装。
- syndication 接口和 `video.twimg.com` 直链在国内直连可能不稳定，手机端建议网络
  能正常访问 X。
