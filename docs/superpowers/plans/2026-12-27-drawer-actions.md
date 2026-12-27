# MYOC Android 0.0.3 Drawer Actions Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal** 在孤岛侧栏左侧保留设置组，右侧呈现紧凑蓝色「新建」。

**Architecture** 在 `HomeDrawer` 使用 Compose 的逻辑起止方向排列两组独立操作，复用现有状态、主题、手势和遮挡层。短文案仅供孤岛按钮展示。

**Tech Stack** Kotlin、Compose、Android 资源、API 36 模拟器。

**Spec** [底栏设计](../specs/2026-12-27-drawer-actions-design.md)

## Global Constraints

仅限 `mobile/android`。本地调试包 `OC_VERSION_NAME=0.0.3`、`OC_VERSION_CODE=13`，保留线上构建 12。使用独立本地分支，所有命令从 Android 目录执行。

## Review Focus

- 有语音时保留两个独立目标，设置与新建仍可用。
- 断线只禁用不可用的动作，设置仍可打开。
- 窄屏或大字号下按钮不重叠，读屏名称保留全称。
- 右到左布局和横屏开孔下两端安全可达。
- 中间空白不透字、不误点，列表末行能滚出底栏。

---

### Task 1 — 孤岛底栏样式与本地验收

**Files** `feature/drawer/src/main/kotlin/ai/opencode/feature/drawer/HomeViewDrawer.kt`、`feature/drawer/src/main/res/values*/strings.xml`、`docs/parity/drawer.md`。用临时 `myoc_drawer_check.py` 比较新旧截图和设备界面。

**Interfaces** 沿用 `HomeDrawer` 的 `startNewSessionFromDrawer()`、`openSettings()` 和语音回调。`DrawerNewSessionButton(enabled: Boolean, onClick: () -> Unit)` 仅在孤岛显示 `drawer_new_session_short`，保留 `drawer_new_session` 供无障碍使用。

- [ ] 用 `py -3 myoc_drawer_check.py before` 对构建 12 的手机截图检查 `assert start > drawer_width / 2 and abs(end - (drawer_width - 32)) <= 2 and abs(height - 100) <= 2`。原版的蓝条从左缘开始，应失败。
- [ ] 补充本地化短标签 `New`、`新建` 及对应翻译。左右边距 16 dp，胶囊高度 50 dp。左端线框齿轮与可选语音共用细边表面，右端使用蓝底、方框写字图标和短标签。保留原生主题布局，同步 parity。
- [ ] 运行 `py -3 scripts/translations.py all` 和 `gradlew.bat :feature:drawer:testDebugUnitTest :feature:drawer:lintDebug :app:assembleDebug`。资源检查、测试和构建成功，核对包名、版本、lint 和变更范围。
- [ ] 在 API 36 上运行 `py -3 myoc_drawer_check.py after` 并检查浅色、暗色和 1280 × 800 dp 横屏图。验证上述位置断言、左右独立点击、空白区、末行、语音、断线、大字号、英语与阿拉伯语方向。保存对比图。
- [ ] `git diff --check` 通过后仅提交上述变更，交付本地截图和验证结果。
