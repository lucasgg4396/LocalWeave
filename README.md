# LocalWeave

局域网文件共享应用。使用原生 Android（Java + XML + Gradle）实现，无第三方运行时依赖。当前版本提供通用界面与访问控制基座——外观、语言、自动锁定、剪贴板清理、防截屏和指纹解锁（应用密码作为回退），文件共享能力在此基础上扩展。

## 已包含

- 首页和设置入口
- 外观选择，支持跟随系统、浅色、深色
- 语言选择，支持跟随系统、英语、简体中文
- 设置持久化和页面重建
- 后台自动锁定，支持立即、延时和从不
- 剪贴板敏感内容定时清理，避免覆盖其他应用写入的新内容
- 防截屏保护，默认关闭
- 指纹解锁，应用密码作为回退方式
- 关于页面，只读展示应用、设备与性能三段信息，签名指纹可点击复制
- 系统设置直达页，集中跳转常用系统页面
- 统一的语义色、深浅色主题和设置行布局
- 自适应应用图标，同时保留 API 26 以下的 PNG 图标

## 环境要求

- JDK 17
- Android SDK Platform 35、Build-Tools 35.0.0
- Gradle 8.14.5（仓库自带 wrapper，无需另行安装）
- minSdk 24 / targetSdk 34 / compileSdk 35

## 构建

在项目根目录执行（Windows PowerShell）：

```powershell
.\gradlew.bat clean
.\gradlew.bat assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
.\gradlew.bat assembleRelease    # app/build/outputs/apk/release/app-release-unsigned.apk（未签名）
.\gradlew.bat bundleRelease      # app/build/outputs/bundle/release/app-release.aab（未签名）
```

debug 包可直接安装到真机验证：

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

> `app/build.gradle` 未配置发布签名，`assembleRelease` 产出的是**未签名** APK，不能直接安装，仅用于验证发布构建能否通过。

## 签名发布

本地签名有两种方式。

### 方式一（推荐）：`scripts/sign-release.bat`

脚本会自动完成 zipalign → apksigner sign → apksigner verify，并打印签名证书指纹与文件 SHA-256。

1. 生成 keystore（仅首次，妥善离线备份，不要提交进仓库）：

```powershell
keytool -genkeypair -v -keystore release.keystore -alias localweave `
  -keyalg RSA -keysize 2048 -validity 10000
```

2. 在仓库根目录创建 `local.properties`（已被 `.gitignore` 忽略，不会提交）：

```properties
sdk.dir=xxx
signing.keystore=xxx
signing.alias=localweave
signing.storePassword=你的store密码
signing.keyPassword=你的key密码
```

3. 构建并签名：

```powershell
.\gradlew.bat assembleRelease
.\scripts\sign-release.bat
```

签名产物默认为 `localweave-<versionName>.apk`，可直接 `adb install`。也可在命令行一次性传入参数，或在 `local.properties` 中用 `signing.inputApk` / `signing.outputApk` 自定义路径：

```powershell
.\scripts\sign-release.bat release.keystore localweave storePwd keyPwd
```

### 方式二：手动

```powershell
$bt = "$env:ANDROID_HOME\build-tools\35.0.0"
& "$bt\zipalign.exe" -P 16 -f 4 `
  app\build\outputs\apk\release\app-release-unsigned.apk `
  app\build\outputs\apk\release\app-release-aligned.apk

& "$bt\apksigner.bat" sign `
  --ks release.keystore --ks-key-alias localweave `
  --out app\build\outputs\apk\release\app-release.apk `
  app\build\outputs\apk\release\app-release-aligned.apk

& "$bt\apksigner.bat" verify --print-certs app\build\outputs\apk\release\app-release.apk
(Get-FileHash app\build\outputs\apk\release\app-release.apk -Algorithm SHA256).Hash
```

> 也可在 `app/build.gradle` 中配置 `signingConfigs`，从本地 `keystore.properties` 或环境变量读取口令，避免把密钥写进仓库。

## 持续集成与发布

### CI（[`.github/workflows/ci.yml`](.github/workflows/ci.yml)）

在 Ubuntu runner 上使用 JDK 17 执行：

```bash
./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

触发条件刻意收窄，避免同一次提交重复跑：

- 所有分支的 push 都触发，但 **tag push 不触发**——打 tag 的那个提交在分支上已经验证过了。
- pull request 也触发；同一分支的连续推送会由 `concurrency` 取消旧的一次。
- 只改文档（`*.md`、`LICENSE`、`.gitignore`）的提交跳过，不占运行记录。

不依赖任何仓库 Secrets，任何人都能复现同样的检查。

### 发布草稿（[`.github/workflows/release.yml`](.github/workflows/release.yml)）

1. 更新 `app/build.gradle` 的 `versionName` / `versionCode`，在 [`CHANGELOG.md`](CHANGELOG.md) 顶部添加同名版本的条目，提交说明使用 `Release x.y.z`。
2. 创建并推送 tag：

   ```powershell
   git tag -a vx.y.z -m "Release x.y.z"
   git push origin vx.y.z
   ```

3. 在 GitHub Actions 页面手动运行 **Prepare release draft**：填入已存在的 tag；`release_body` 可留空，留空时自动用 `CHANGELOG.md` 中该版本的条目作为发布说明，填写则按双语 bullet 格式校验并覆盖。
4. 工作流会：校验 tag 与 Gradle 版本一致、`versionCode` 高于历史 tag、`CHANGELOG.md` 有该版本条目 → 构建未签名 APK → 用仓库 Secrets 中的 keystore 做 zipalign + apksigner 签名 → 校验包名、版本、16KB 页对齐、证书指纹与 SHA-256 → 生成 `release.json` 与 `.sha256` → 创建**草稿** Release。
5. 在 Releases 页检查草稿内容后点击 Publish 正式发布。

校验逻辑在 [`scripts/release.py`](scripts/release.py)（`check-body` / `identity` / `verify-apk`），只依赖 Python 3 标准库和 Android SDK 自带工具；`CHANGELOG.md` 是发布记录的唯一来源，`release_body` 仅在需要精炼或双语说明时作为覆盖项。

逐条操作清单、`release_body` 格式、失败对照与重打 tag 的方法见 [`docs/RELEASE.md`](docs/RELEASE.md)。

发布所需的仓库配置（Settings → Secrets and variables → Actions）：

| 类型 | 名称 | 说明 |
|---|---|---|
| Secret | `SIGNING_KEYSTORE_BASE64` | 发布 keystore 文件的 Base64 内容 |
| Secret | `SIGNING_ALIAS` | 密钥别名 |
| Secret | `SIGNING_STORE_PASSWORD` | keystore 存储密码 |
| Secret | `SIGNING_KEY_PASSWORD` | 密钥口令 |
| Secret | `SIGNING_CERT_SHA256` | 发布证书 SHA-256 指纹（公开值，用于校验） |

> keystore 与密码只保存在 GitHub Secrets 和本地离线备份中，绝不提交进仓库。

## 检查

```powershell
.\gradlew.bat lintDebug    # Android Lint
```

仓库目前未内置单元测试与设备测试用例，需要时可在 `app/src/test`、`app/src/androidTest` 下补充。

## 开始使用

用 Android Studio 打开本目录，安装 Android SDK 35，使用 JDK 17 同步工程。

业务页面可继承 `BaseActivity`，以应用已保存的外观、语言和防截屏配置。启用指纹解锁后，`LocalWeaveApp` 会在应用进入后台时按设置执行自动锁定。首页位于 `HomeActivity`，设置行与选择对话框位于 `SettingsActivity`。

复制敏感内容时调用 `ClipboardHelper.copySensitive`，并将 `LocalWeaveApp.get().settings().getClipboardSeconds()` 的返回值作为清理时间。自动锁定与指纹解锁提供通用界面访问控制，不替代业务数据加密。

## 应用密码

启用指纹解锁时需先设置应用密码，用于指纹不可用（未录入、传感器失效、系统锁屏被移除）时解锁。

- 规则：至少 4 个字符，仅允许字母、数字和 `!@#$%^&*()_+={}[];:,?`。
- 仅保存 PBKDF2 派生值与随机盐（API 24–25 回退 PBKDF2WithHmacSHA1），不保存明文。
- 可填写一段密码提示，输错后显示在锁屏页，帮助回忆。
- 每次启用都需重新设置，旧密码在关闭指纹解锁时清除。
- 关闭指纹解锁优先验证指纹，仅在指纹不可用时才要求输入应用密码。
- 密码派生耗时较高，设置与校验期间弹窗显示 loading 并禁用其它操作。

也可选择「无密码」方式开启指纹解锁：此时不设置应用密码，指纹不可用时应用直接放行进入，需在开启前了解该风险。

应用密码同样只是界面门禁，数据层仍需自行加密。

## 目录结构

```
app/src/main/java/com/lucas/localweave/
├── LocalWeaveApp.java          应用入口，外观/语言/自动锁定配置
├── BaseActivity.java           公共基类，应用外观、语言与防截屏
├── HomeActivity.java           首页
├── SettingsActivity.java       设置列表与关于入口
├── AboutActivity.java          关于页
├── SystemSettingsActivity.java 系统设置直达页
├── OptionPickerActivity.java   单选项选择页
├── LockActivity.java           锁屏页，指纹与应用密码解锁
├── BiometricSetupActivity.java 指纹解锁开启流程
├── BiometricAuthenticator.java 生物识别兼容层
├── AppPassword.java            应用密码派生与校验
├── AppSettings.java            设置持久化
├── ClipboardHelper.java        剪贴板敏感内容定时清理
└── SegmentedSwitchView.java    设置项分段/滑动开关控件

app/src/main/res/
├── layout/                     页面与设置行布局
├── drawable/                   图标、分隔符等 drawable 资源
├── mipmap-anydpi-v26/          自适应图标
├── mipmap-*/                   各密度 PNG 图标与自适应图标前景
├── values/                     默认语义色、主题、字符串
├── values-night/               深色语义色与主题
└── values-zh-rCN/              简体中文字符串
```

主题与语言通过覆盖 `Configuration` 的 `uiMode` 与 `locale` 全局生效，切换后重建页面，未引入 AppCompat 等第三方依赖。

## 范围

当前版本提供通用界面与访问控制（外观、语言、自动锁定、剪贴板清理、防截屏、指纹与应用密码），尚未实现局域网发现、文件传输与业务数据存储。这些能力在 `BaseActivity` 与 `LocalWeaveApp` 的基座上继续扩展。

## 许可证

MIT License，见 [LICENSE](LICENSE)。
