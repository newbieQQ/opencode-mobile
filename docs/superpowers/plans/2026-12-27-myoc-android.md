# MYOC Android 0.0.3 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal** 交付有整行底栏和 Gitea 应用内下载的 0.0.3，保留已发布版本。

**Architecture** 复用 HomeDrawer 的现有点击和安全区处理。SettingsFeature 驱动更新状态，依赖客户端处理发布信息、文件校验和系统安装。

**Tech Stack** Kotlin、Jetpack Compose、OkHttp、Android 13+、Gitea 1.21.11。

**Spec** [选定设计](../specs/2026-12-27-myoc-android-design.md)

## Global Constraints

包名 `io.github.newbieqq.myoc`，版本 `0.0.3`，代码大于 9。原签名，保留 GitHub v0.0.3，使用 `newbie/myoc-android` 公开分发。仅 Android。以下路径从 `android/` 开始，D 代表 `feature/drawer/src/main/kotlin/ai/opencode/feature/drawer`，S 代表 `feature/settings/src/main/kotlin/ai/opencode/feature/settings`。

## Review Focus

- 大字号、横屏和系统手势栏下，按钮边缘与列表末行可操作。
- 语音按钮出现、断线及切换主题时，设置仍可打开。
- 发布信息不全、跨站附件、损坏或签名不符的 APK 不能进入安装器。
- 重复点击、取消下载和网络失败后的重试不会产生第二个安装请求。
- 首次安装授权被拒后可以恢复，旧包保留数据，重制版不会再提示自己。

---

### Task 1 — 孤岛底栏

**Files** `D/HomeViewDrawer.kt`、`docs/parity/drawer.md`。沿用 `DrawerNewSessionButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier)` 与 `DrawerFooterTrailing`。

- [ ] 在原正式包记录按钮背景与点击宽度差异，以 `assert blue_width >= drawer_width - trailing_width - edge_padding` 验证旧图失败。
- [ ] 只为孤岛使用不透底的连续操作行。让主表面在最小点击尺寸修饰器内部填宽，主色、加号和半粗体居中，保留设置与语音的独立语义，更新 parity。
- [ ] 运行 `./gradlew :feature:drawer:testDebugUnitTest`，在 API 36 复核浅色、深色、断线、按钮端点和 1280 × 800 dp，验证上述宽度断言并按路径提交底栏。

### Task 2 — 正式版本和文件校验

**Files** `S/AppUpdateClient.kt`、新建 `S/AppUpdateDownload.kt`、`feature/settings/src/test/kotlin/ai/opencode/feature/settings/AppUpdateTests.kt`。`readLatestReleaseResult(response: Response, currentVersion: String, json: Json): AppUpdateCheckResult` 输出 `AppReleaseInfo`，携带版本、APK 与校验附件及字节数。

- [ ] 在已有测试文件加入 Gitea 附件、同版本、无效来源、重复附件、截断和错误摘要的断言。对同版断言 `assertEquals(AppUpdateCheckResult.UpToDate, result)`，对缺少新版附件断言 `assertEquals(AppUpdateCheckResult.Failed, result)`。
- [ ] 运行 `./gradlew :feature:settings:testDebugUnitTest --tests '*AppUpdateTests*'`，确认旧 GitHub 解析与新契约不符。
- [ ] 解析指定 Gitea 仓库的稳定版本和同站附件，禁用跳转。用 OkHttp 流式读取，校验 `.sha256`、长度和内容，取消时中断请求、清理临时文件。限制进度通知频率。
- [ ] 重跑目标测试，核对成功、损坏、重试以及取消的响应关闭，提交解析与下载改动。

### Task 3 — 应用内进度和安装

**Files** `S/SettingsFeature.kt`、`S/SettingsView.kt`、`S/AppUpdateDownload.kt`、`feature/settings/src/main/AndroidManifest.xml`、`feature/settings/src/main/res/xml/`、各语言 `values*/strings.xml`、同一 `AppUpdateTests.kt`、`docs/parity/settings.md` 和 `docs/releasing.md`。

- [ ] 将原打开网页的预期改为用户确认下载。用 TestStore 断言重复点击只调用一次，取消或校验失败调用安装器零次，重试成功调用一次，拒绝授权保留可恢复入口。运行任务 2 命令确认失败。
- [ ] 增加可取消的下载和安装依赖。校验包名、签名、名称和更高代码后用仅授权缓存路径的 FileProvider 交给系统。只在用户下载后引导允许来自 MYOC 的安装。
- [ ] 让现有对话框显示下载进度和重试，复用通用操作及翻译。保持工作流和密钥隔离，补全设置与发布文档。
- [ ] 运行 `py -3 scripts/translations.py all`、`./gradlew :feature:settings:testDebugUnitTest :feature:settings:lintDebug :app:assembleDebug`。检查语言和安装分支后按路径提交。

### Task 4 — 交付

**Files** 上述改动、独立 Gitea 发布仓库及本机单独的重制版产物目录。

- [ ] 审查全量变更，确认合并至 mobile/main 后推送。按发布文档顺序运行完整 CI、默认试构建和 `version=0.0.3` 的未签名构建，核对相同提交。
- [ ] 验证构建摘要，以现有证书本地签名，用 `apksigner verify --verbose --print-certs`、`zipalign -c -P 16 4`、`aapt dump badging` 核实身份、版本、对齐和旧包兼容性。
- [ ] 在公开发布仓库中用 `tea` 上传 APK、摘要、许可和版本说明。核对匿名接口、下载摘要、旧版覆盖、使用较低版本测试客户端的真实应用内更新以及新版检查，解码二维码并交付。保留原 GitHub 发布及本地原件。
