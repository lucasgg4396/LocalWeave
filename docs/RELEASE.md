# 发布新版本

本文件是发版操作的唯一依据，供维护者和 AI 助手执行。CI 与发布工作流分别位于
`.github/workflows/ci.yml`、`.github/workflows/release.yml`，校验逻辑位于 `scripts/release.py`。

## 执行边界

- AI 可以完成：改版本号、写 CHANGELOG、提交并推送、打 tag 并推送；但版本号与版本类型必须先与用户确认（见「版本确认与独立提交」）。
- 必须由人在 GitHub 网页完成：配置 Secrets、手动运行 `Prepare release draft`、点击 Publish。
  没有 `gh` CLI 时无法用 `gh workflow run` / `gh release edit` 代劳；即使本机装了并已登录，
  Publish 这一步仍建议人工确认草稿内容后再执行。
- Secrets 无法通过代码读取或写入。缺失时工作流会在签名步骤报
  `Missing release configuration: <名称>`。
- 用户没有明确要求发布时，不要创建或推送 tag，也不要修改版本号。

## 一次性准备

1. 仓库存在且默认分支为 `main`；本地 `git remote -v` 能看到 origin，否则先
   `git remote add origin https://github.com/lucasgg4396/LocalWeave.git`。
2. Settings → Secrets and variables → Actions 配置以下 5 项：

   | Secret | 内容 |
   |---|---|
   | `SIGNING_KEYSTORE_BASE64` | 发布 keystore 文件的 Base64 |
   | `SIGNING_ALIAS` | 密钥别名 |
   | `SIGNING_STORE_PASSWORD` | keystore 存储密码 |
   | `SIGNING_KEY_PASSWORD` | 密钥口令 |
   | `SIGNING_CERT_SHA256` | 发布证书 SHA-256 指纹（64 位十六进制，可带冒号） |

3. `release` environment 在首次运行时自动创建；需要人工审批时在
   Settings → Environments 里给 `release` 加保护规则。
4. CI 不需要任何 Secret，任何人都能复现。

## CI 触发规则（与本文件相关部分）

- push 到任意分支触发；tag push **不触发**，因为 tag 指向的提交在分支上已验证过。
- pull request 触发，且没有路径过滤，避免必需检查一直「等待报告」。
- 只改 `*.md`、`LICENSE`、`.gitignore` 的 push 不触发。
- 同一 ref 的新 run 会取消还在跑的旧 run。

## 版本号规则

- `app/build.gradle` 中 `versionName` 使用 SemVer（`1.2.0`，预发布如 `1.2.0-beta.1`），
  tag 必须是 `v` + 完全一致的 `versionName`（`v1.2.0`）。
- `versionCode` 必须是整数，且**严格大于所有历史 `v*` tag 中记录的 versionCode**；
  脚本会对每个历史 tag 读取 `app/build.gradle` 逐一比较。
- tag 必须指向 `origin/main` 历史中的提交。
- `versionName` 含 `-` 时，工作流会自动把 Release 标记为 prerelease。
- 每次发布 `versionCode` 加 1；`versionName` 由用户选择小版本（patch，`1.0.0` → `1.0.1`）
  或大版本（minor，`1.0.0` → `1.1.0`；需要时 major，`1.1.0` → `2.0.0`）。不要自行决定版本号。

## 版本确认与独立提交

新功能开发完成后，**先停下来等用户确认**，不要把版本号直接写进功能提交：

1. 向用户说明本次改动的性质，交互式询问要发小版本还是大版本，并给出候选值。
   例如当前为 `1.0.0` 时：小版本 `1.0.1` / `versionCode 2`，大版本 `1.1.0` / `versionCode 2`。
2. 用户确认后，下面两处改动必须是**一个独立的发布提交**，不夹带任何功能代码：
   - `app/build.gradle`：`versionName '1.0.1'`、`versionCode 2`（`versionCode` 在当前值上加 1）
   - `CHANGELOG.md`：顶部新增 `## [1.0.1]` 条目，内容由用户确认
3. 该提交的说明固定为 `Release <版本号>`，例如 `Release 1.0.1`。
4. 版本号必须比上一个已发布版本递增，不能重复使用已经发布过的 `versionName`。

## 操作步骤

1. 功能开发完成后先提交并推送到 `main`，这一步只包含功能代码，不含版本号与 CHANGELOG，
   等 CI 变绿。
2. 按「版本确认与独立提交」一节与用户确认版本类型、版本号和 CHANGELOG 文案。
3. 只改这两处并单独提交（示例为小版本 `1.0.0` → `1.0.1`）：

   ```groovy
   // app/build.gradle
   versionCode 2
   versionName '1.0.1'
   ```

   ```markdown
   <!-- CHANGELOG.md 顶部 -->
   ## [1.0.1] - 2026-12-25

   - 新增某项功能
   - 修复某个问题
   ```

   ```powershell
   git add app/build.gradle CHANGELOG.md
   git commit -m "Release 1.0.1"
   git push
   ```

   提交说明必须为 `Release <版本号>`，不要把功能代码混进这个提交。
4. 确认这个发布提交的 CI 为绿。tag 不会触发 CI，未验证的提交一旦打成 tag 就会直接进入发版流程。
5. 在这个发布提交上打 tag 并推送：

   ```powershell
   git tag -a v1.0.1 -m "Release 1.0.1"
   git push origin v1.0.1
   ```

6. 网页操作：Actions → `Prepare release draft` → Run workflow
   - 分支选择 `main`（工作流含 `if: github.ref == 'refs/heads/main'`，其它分支会被跳过）
   - `tag` 填 `v1.0.1`（必须是已存在的 tag，工作流使用 `--verify-tag`）
   - `release_body` 可留空：留空时自动取 `CHANGELOG.md` 中该版本的条目作为 Release 说明；
     填写时按下一节格式校验，并用填写内容替换 Release 说明（不修改仓库里的 `CHANGELOG.md`）
   - `artifact_only` 保持不勾（勾选时只上传 artifact，不创建 Release）
7. 等待 run 成功，到 Releases 页面检查草稿内容与三个附件，确认后点 Publish。
   Publish 之后 `/releases/latest` 才指向该版本。

## release_body 格式（仅在填写时校验）

留空时 Release 说明直接使用 `CHANGELOG.md` 里该版本的条目，不需要重复填写。
需要更精炼或双语的说明时再填写，填写后必须满足：

- 两个块，中间一个空行；每个块 3–5 行；每行以 `- ` 开头；不要写标题。
- 第一个块必须是中文，第二个块必须是英文且不含中文字符。
- 网页端的输入框是单行，换行用字面 `\n` 表示（工作流会用 `printf '%b'` 展开）；
  直接粘贴带真实换行的文本也可以，但单行框里通常只能得到 `\n`。

填写的 `release_body` 只替换本次 Release 的说明正文，**不会改写仓库里的 `CHANGELOG.md`**，
也不会产生任何提交；`CHANGELOG.md` 的条目无论如何都必须存在且非空。

```text
- 新增某项功能\n- 优化某项交互\n- 修复某个问题\n\n- Add a new feature\n- Improve an interaction\n- Fix an issue
```

展开后等价于：

```text
- 新增某项功能
- 优化某项交互
- 修复某个问题

- Add a new feature
- Improve an interaction
- Fix an issue
```

## 工作流实际校验的内容

按执行顺序：

1. `check-body`：仅在填写了 release_body 时执行，校验块数、行数、bullet 形式与中英文顺序。
2. tag 必须是 `origin/main` 的祖先（`git merge-base --is-ancestor`）。
3. `identity`：tag 等于 `v` + `versionName`；HEAD 等于 tag 提交；工作区干净；
   versionCode 大于每个历史 tag；`CHANGELOG.md` 有该版本的非空条目；写出 `identity.json`
   和（留空 release_body 时使用的）`changelog-notes.md`。
4. 同名 Release 或草稿不存在，否则直接失败且不替换已有附件。
5. `bash gradlew :app:assembleRelease` 产出未签名 APK。
6. `zipalign -P 16 -f 4`、`apksigner sign`、`apksigner verify --print-certs`。
7. `verify-apk`：包名、版本名、版本号、minSdk 与 tag 一致；16KB 页对齐；
   证书指纹等于 `SIGNING_CERT_SHA256`；写出 `release.json` 与 `<apk>.sha256`。
8. 创建草稿 Release，附件为 `localweave-<版本>.apk`、同名的 `.apk.sha256`
   和 `release.json`。

## 失败对照

| 现象 | 原因与处理 |
|---|---|
| `Missing release configuration: XXX` | 对应 Secret 未配置或拼错 |
| `Tag must be v followed by the exact Gradle versionName` | tag 与 `versionName` 不一致 |
| `Checked-out commit does not match the existing release tag` | tag 指向的提交与检出的提交不同，重打 tag |
| `Release source must be clean` | tag 提交里有未提交内容（极少出现在 CI，多为本地调试） |
| `versionCode must exceed reserved release vX.Y.Z` | 忘记递增 `versionCode` |
| `CHANGELOG.md needs a nonempty entry for this public version` | 缺少条目、版本号不一致或条目为空 |
| `A release or draft already exists for this tag` | 同名 Release/草稿已存在，先删除或换版本号 |
| `Release body needs Chinese and English bullet lists separated by a blank line` | release_body 块数或空行不对 |
| `... release notes need three to five bullets without a heading` | 块内行数不在 3–5 行或写了标题 |
| `Release body needs Chinese first and English second` | 中英文顺序颠倒或英文块含中文 |
| job 直接 skipped | 触发时选的分支不是 `main` |
| 签名步骤 401/证书不匹配 | `SIGNING_CERT_SHA256` 与实际 keystore 不一致 |

## 重打 tag 与回滚

- 尚未创建 Release 或草稿：可删除本地与远端 tag 后重打。

  ```powershell
  git tag -d v1.1.0
  git push origin :refs/tags/v1.1.0
  ```

- 已创建草稿：先在 Releases 页面删除草稿，再按上一步删 tag。
- 已 Publish：不要删除 tag 或改动已发布附件；用新的 `versionCode` 与新版本号重新走一遍流程。
