# 项目说明

LocalWeave 是一个局域网文件共享应用，原生 Android 实现（Java + XML + Gradle），包名 `com.lucas.localweave`，无第三方运行时依赖。

当前版本在通用界面与访问控制基座（外观、语言、自动锁定、剪贴板清理、防截屏、指纹与应用密码）之上，提供匿名 FTP 共享（一键启停、共享目录切换、按一级文件夹配置的写权限）与局域网设备发现/浏览；FTP 服务端与发现逻辑均为自行实现，仍不引入第三方运行时依赖。

## 日常协作规则

- 修改前先读相关代码与 Gradle 配置，使用仓库自带的 Gradle Wrapper 构建，不擅自升级 AGP、Gradle 或 SDK 版本。
- 目前不引入第三方运行时依赖；确实需要时先与用户确认原因与替代方案。
- 业务页面继承 `BaseActivity`，以继承外观、语言与防截屏配置；全局状态从 `LocalWeaveApp.get()` 获取。
- 复制敏感内容使用 `ClipboardHelper.copySensitive`，清理时长取自 `LocalWeaveApp.get().settings().getClipboardSeconds()`。
- 新增或改动界面文案时同时更新 `values/strings.xml` 与 `values-zh-rCN/strings.xml`，深浅色资源分别在 `values/` 与 `values-night/` 中维护。
- 不要随意改动 `applicationId`、`namespace` 与已有签名配置；变更包名会影响已安装应用的数据与升级路径。
- 做commit操作时，要让用户确认，而不是直接commit。

## 构建与检查

```powershell
.\gradlew.bat clean assembleDebug
.\gradlew.bat lintDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 发布

发布新版本严格按 `docs/RELEASE.md` 执行：功能开发完成后先与用户确认发小版本还是大版本，再把 `versionCode` / `versionName` 与 `CHANGELOG.md` 改动作为一个独立的 `Release x.y.z` 提交，确认该提交 CI 通过后在这一个提交上打 tag；tag 推送不触发 CI，`Prepare release draft` 与 Publish 由用户在 GitHub 网页手动完成。未获明确要求不要创建 tag、改版本号或试图读写仓库 Secrets。

CI 与发版校验逻辑位于 `.github/workflows/` 与 `scripts/release.py`；改动这两个位置时同步更新 `docs/RELEASE.md` 与 README 的发布说明。

## 本地 Release 打包、签名与安装

- 生成未签名 Release APK：在仓库根目录运行 `.\gradlew.bat assembleRelease`。输出为 `app/build/outputs/apk/release/app-release-unsigned.apk`。
- `local.properties` 可能含有签名密码等敏感信息。AI 不得读取、搜索、打印、复制或以其他方式检查该文件内容，也不得把其中的值放入命令、日志或回答中。签名时只运行 `scripts\\sign-release.bat`，让脚本自行读取本机配置；不要要求用户把密码发给 AI。
- 签名并验证后的 APK 默认输出到 unsigned APK 同目录，文件名默认保留项目名前缀和版本号：`androidlocaltemplate-<versionName>.apk`；读取不到版本号时为 `androidlocaltemplate-signed.apk`。脚本成功后继续使用该文件。若脚本执行失败、退出码非零或预期 APK 未生成，不要读取 `local.properties` 排查；告知用户签名步骤未完成，并请用户自行检查 `local.properties` 中的本机配置及 keystore 路径，然后再运行脚本。
- 签名完成后运行 `adb devices -l` 查看可安装设备。只选择状态为 `device` 的序列号；排除 `emulator-*` 和已识别为模拟器的设备。选定设备后安装：`adb -s <设备序列号> install -r app/build/outputs/apk/release/androidlocaltemplate-<versionName>.apk`。若没有可用设备，跳过安装；若有多台设备，先确认目标设备。
- 本节是与项目名称、包名无关的通用操作。初始化新项目并重写 `AGENTS.md` 时必须保留并同步维护本节，不能因移除模板初始化说明而删除。
