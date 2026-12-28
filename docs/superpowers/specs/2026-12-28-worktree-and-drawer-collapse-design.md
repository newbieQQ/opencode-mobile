# MYOC Android Worktree 项目归属与「孤岛」侧栏默认折叠

## 问题

1. **Worktree 会话被当成新项目**：手机端只拉取 `GET /api/project`（每个项目只有 `canonical` 主目录），不拉取 `/api/worktree`。当会话的 `projectID` 未命中已知项目（如旧项目 ID 归档、缓存滞后）或在 worktree 目录起草稿时，`OpenCodeProjectLookup` 和 `OpenCodeProject.folder` 仅比对 `project.directory`，无法识别 worktree 目录，只能按末级目录名合成一个独立项目（如 `nimble-moon`）。
2. **「孤岛」侧栏默认全部展开**：`DrawerListView` 初始 `collapsedProjects = emptySet()`，所有项目默认完全展开，包含十余条历史已读会话的项目会把列表拉得很长，找正在运行或未读任务需要频繁滑动。

## 设计

### 1. Worktree 项目归属（`:server` + `:feature:drawer`）

- 在 `OpenCodeProject` 增加 `worktrees: List<String> = emptyList()`（带默认值，兼容本地旧快照反序列化）。
- 在 `ProjectPayload` 解码 `vcs: String? = null` 和 `sandboxes: List<String> = emptyList()`；`requestHomeSnapshot` 拿到项目列表后，对 `vcs != null` 的项目并发拉取 `GET /api/worktree?projectID=<id>`（并发上限 4，单次失败或旧服务端返回 404 时静默降级为 `sandboxes` / 空列表，绝不阻塞或导致快照失败），去重后写入 `OpenCodeProject.worktrees`。
- 收到 SSE `project.updated` 更新项目元数据时，若事件未携带 worktree，保留该 `project.id` 已有 `worktrees`。
- 路径匹配（统一斜杠 `\` → `/` 并去除尾部斜杠）扩展到：
  - `OpenCodeProject.Companion.folder(directory, projects)`：先匹配 `project.directory`，未命中再匹配 `project.worktrees`。
  - `OpenCodeProject.Companion.resolved(session, projects)` 与 `OpenCodeProjectLookup`：先按 `projectID` 匹配，再按主目录精确匹配，再按 `worktrees` 匹配，最后才回退到 `unlisted(session)`（确保独立注册为项目的目录优先于别的项目的 worktree 列表）。

### 2. 「孤岛」侧栏默认折叠（方式 A：默认只露活跃/未读任务）

- 仅作用于 Islands 项目树模式（`tree = projectTree && model.search.isEmpty()`），Native 列表与搜索结果平铺逻辑保持不变。
- 将 `collapsedProjects: Set<String>` 改为 `expandedProjects: Set<String>`（初始为空，所有项目默认处于收起态）。
- 在收起态（`projectID !in expandedProjects`）下：
  - 项目内**默认显示的会话**为：`indicator != Indicator.none`（运行中 / 待输入 / 未读）或 `(unread && !muted)`（离线/重连快照期间也保持未读可见，且尊重静音）或 `unsent != null`（发送中/发送失败）。
  - 当前项目下的新草稿行（`DrawerListItem.ProjectDraft`）在收起态下也保持可见，不再因打开草稿就把同项目下全部历史已读会话强行展开。
  - 同项目下其余已读空闲会话默认隐藏。
- 在展开态（`projectID in expandedProjects`）下：显示该项目全部会话。
- **项目头交互与计数提示**：
  - 当项目存在可折叠的普通会话（`collapsibleCount > 0`）时，项目头可点击在收起/展开之间切换；收起态下在项目名右侧（`+` 左边）以 `OpenCodeTextStyles.footnote` + `colors.secondaryText` 显示当前隐藏的会话条数（复用 `DrawerTreeHeading` 的数字样式，不新增翻译文案），图标随展开/收起切换为 `Folder` / `FolderFill`。
  - 当项目下全部会话都是活跃/未读（或仅有一条新草稿，`collapsibleCount == 0`）时，项目头保持展开外观且隐藏数为 0。
  - 从置顶区点击「定位」时，将目标项目加入 `expandedProjects` 再滚动并聚焦对应行；普通点击打开置顶会话不再自动展开下方整棵项目树。

## 约束

- 遵守 `mobile/android/AGENTS.md`：不在 composable 里放副作用、不引入新硬编码可见英文文案（复用数字计数）、同步更新 `android/docs/parity/drawer.md` 和 `android/docs/parity/server.md`。
- 不修改 `ios/`（`ios/` 仅作只读参考）。

## 验收

- `:server:testDebugUnitTest`、`:feature:drawer:testDebugUnitTest`、`:feature:drawer:lintDebug`、`:server:lintDebug`、`:app:assembleDebug` 全部通过。
- 单元测试覆盖：worktree 拉取/降级/去重、SSE `project.updated` 保留 worktree、worktree 目录解析与草稿归属、Islands 树默认折叠/活跃未读露出/静音隐藏/草稿不摊开历史/点击展开收起/置顶定位展开/搜索不受折叠影响。
