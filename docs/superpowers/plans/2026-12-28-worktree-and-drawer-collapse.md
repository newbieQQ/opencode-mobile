# MYOC Android Worktree Attribution & Islands Drawer Default Collapse Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Map worktree directories back to their owning project in Android (fetching `/api/worktree` in home snapshots) and make the Islands drawer default-collapse idle read sessions while surfacing running, attention, unread, unsent, and draft items.

**Architecture:** Task 1 extends `:server` (`OpenCodeProject`, `Payloads`, `LiveFamily`) to fetch and carry project worktree inventories safely. Task 2 extends `:feature:drawer` project lookup and `HomeFeatureServerEvents.upserting` to resolve worktrees and preserve them across `project.updated`. Task 3 extracts pure Islands project-tree visibility and header-state helpers in `DrawerListModel.kt` and wires them into `DrawerListView.kt` and `DrawerListSupportCells.kt`, plus parity doc updates.

**Tech Stack:** Kotlin, Jetpack Compose, kotlinx.serialization, OkHttp, JUnit4, Gradle (JDK at `D:\myoc-app-2307845\jdk`, Android SDK at `D:\myoc-app-2307845\sdk`).

**Spec:** `docs/superpowers/specs/2026-12-28-worktree-and-drawer-collapse-design.md`

## Global Constraints

- Follow `mobile/android/AGENTS.md`: no side effects in composables, no unnecessary comments, no changes in `../ios`.
- Reuse numeric count styling (`OpenCodeTextStyles.footnote`, `colors.secondaryText`) without adding new UI strings so no 62-language translation updates are required.
- Preserve backward compatibility with persisted `OpenCodeHomeSnapshot` JSON on disk (`worktrees: List<String> = emptyList()`).
- Update `android/docs/parity/server.md` and `android/docs/parity/drawer.md` for intentional Android behavior.

## Review Focus

- Older OpenCode servers (or transient 404/500 on `/api/worktree?projectID=...`) must not fail `requestHomeSnapshot`: worktree fetch fails open to `sandboxes` / empty list.
- Windows vs POSIX path separator / trailing slash differences (`C:\Users\...\nimble-moon\` vs `C:/Users/.../nimble-moon`) must still match in `OpenCodeProjectLookup` and `OpenCodeProject.folder`.
- A standalone project whose canonical `directory` happens to equal another project's worktree entry must keep its own canonical match instead of being hijacked by the worktree map.
- A muted unread idle session must stay hidden when its project is collapsed; a running or attention session must stay visible even if muted; an active draft on launch must NOT auto-expand all idle read sessions of its project.
- SSE `project.updated` (which carries no worktree inventory) must preserve existing `worktrees` on the updated project so worktree matching doesn't regress mid-session.

---

### Task 1: Fetch and model project worktrees in `:server`

**Files:**
- Modify: `android/server/src/main/kotlin/ai/opencode/server/model/Models.kt`
- Modify: `android/server/src/main/kotlin/ai/opencode/server/live/Payloads.kt`
- Modify: `android/server/src/main/kotlin/ai/opencode/server/live/LiveFamily.kt`
- Test: `android/server/src/test/kotlin/ai/opencode/server/OpenCodeClientFamilyTests.kt`
- Test: `android/server/src/test/kotlin/ai/opencode/server/model/ProjectIconTests.kt`

**Interfaces:**
- Consumes: `GET /api/worktree?projectID=<id>` returning `List<WorktreePayload>` (`{ directory: String, strategy?: String }`)
- Produces:
  - `OpenCodeProject(..., val worktrees: List<String> = emptyList())`
  - `OpenCodeProject.ownsDirectory(path: String): Boolean`
  - `OpenCodeProject.Companion.normalizeDirectory(path: String): String`
  - `OpenCodeProject.Companion.folder(directory: String, projects: List<OpenCodeProject>): OpenCodeProject` (matches canonical `directory` first, then `worktrees`, using normalized paths)
  - `requestHomeSnapshot(server)` populates `OpenCodeProject.worktrees` for `vcs != null` projects (concurrency-bounded to 4, failing open on non-cancellation errors)

- [ ] **Step 1: Write failing unit tests in `:server`**

1. In `android/server/src/test/kotlin/ai/opencode/server/model/ProjectIconTests.kt`, add tests:
   - `folderMatchesWorktreeAndNormalizesSeparators`: verifies `OpenCodeProject.folder("C:\\Users\\demo\\.local\\share\\opencode\\worktree\\a1f5ac\\nimble-moon\\", listOf(myocWithWorktree))` returns `myocWithWorktree`, and an exact canonical project match wins over another project's worktree entry.
   - `projectDeserializesWithoutWorktreesField`: decodes legacy JSON `{"id":"p","name":"App","directory":"/app"}` and asserts `worktrees == emptyList()`.
2. In `android/server/src/test/kotlin/ai/opencode/server/OpenCodeClientFamilyTests.kt`, add tests using `WireFixture` (or existing HTTP fixture pattern):
   - `homeSnapshotLoadsWorktreesForVcsProjectsAndIgnoresFailures`: serves `/api/project` with two projects (`p_git` with `"vcs":"git"`, `p_plain` without `vcs`, and `p_fail` with `"vcs":"git"` whose `/api/worktree?projectID=p_fail` returns 404), plus `/api/worktree?projectID=p_git` returning `[{"directory":"/repo"},{"directory":"/wt/nimble-moon","strategy":"git"}]`. Asserts `p_git.worktrees == listOf("/wt/nimble-moon")` (excluding canonical `/repo`), `p_plain` never requests `/api/worktree`, and `p_fail` succeeds with `worktrees == emptyList()`.

- [ ] **Step 2: Run `:server:testDebugUnitTest` to confirm tests fail**

Run in `C:\Users\qyh15\MYOC\mobile\android` with `JAVA_HOME=D:\myoc-app-2307845\jdk`, `ANDROID_HOME=D:\myoc-app-2307845\sdk`:
```powershell
.\gradlew.bat :server:testDebugUnitTest --tests "ai.opencode.server.model.ProjectIconTests" --tests "ai.opencode.server.OpenCodeClientFamilyTests"
```
Expected: Compile/test failure (`worktrees` not defined yet).

- [ ] **Step 3: Implement worktree model, payload decoding, and snapshot fetch**

1. In `Models.kt`:
   - Add `val worktrees: List<String> = emptyList()` to `OpenCodeProject`.
   - Add `fun ownsDirectory(path: String): Boolean` on `OpenCodeProject`: compares `normalizeDirectory(path)` against `normalizeDirectory(directory)` or any entry in `worktrees`.
   - Add `fun normalizeDirectory(path: String): String` in `OpenCodeProject.Companion`: trims whitespace, replaces `\` with `/`, strips trailing `/` while preserving root `/` and Windows drive root `C:/`.
   - Update `OpenCodeProject.Companion.folder(directory, projects)`: match normalized `it.directory == target` first, then normalized `it.worktrees.any { w -> normalizeDirectory(w) == target }`, else synthesize `"folder:$directory"`.
2. In `Payloads.kt`:
   - Add `val vcs: String? = null` and `val sandboxes: List<String> = emptyList()` to `ProjectPayload`, and `fun project(worktrees: List<String> = emptyList())` that deduplicates `(worktrees + sandboxes)` excluding entries matching `canonical` (via `OpenCodeProject.normalizeDirectory`).
   - Add `@Serializable internal data class WorktreePayload(val directory: String, val strategy: String? = null)`.
3. In `LiveFamily.kt`:
   - In `requestHomeSnapshot`, after `projectPayloads` resolves, fetch `GET /api/worktree?projectID=<id>` concurrently (using a `Semaphore(4)`) for each payload with `!payload.vcs.isNullOrBlank()`.
   - Catch `OpenCodeClientError` per project and fall back to `emptyList()` (let `CancellationException` propagate). Pass fetched directories into `payload.project(worktrees)`.

- [ ] **Step 4: Run `:server:testDebugUnitTest` and verify green**

```powershell
.\gradlew.bat :server:testDebugUnitTest
```
Expected: All `:server` tests PASS.

---

### Task 2: Resolve worktree directories in `:feature:drawer` and preserve them on `project.updated`

**Files:**
- Modify: `android/feature/drawer/src/main/kotlin/ai/opencode/feature/drawer/icons/ProjectIcon.kt`
- Modify: `android/feature/drawer/src/main/kotlin/ai/opencode/feature/drawer/HomeFeatureServerEvents.kt`
- Modify: `android/feature/drawer/src/main/kotlin/ai/opencode/feature/drawer/list/DrawerListModel.kt`
- Test: `android/feature/drawer/src/test/kotlin/ai/opencode/feature/drawer/icons/ProjectIconTests.kt`
- Test: `android/feature/drawer/src/test/kotlin/ai/opencode/feature/drawer/DrawerPerfGateTests.kt`

**Interfaces:**
- Consumes: `OpenCodeProject.worktrees`, `OpenCodeProject.normalizeDirectory`, `OpenCodeProject.ownsDirectory` from Task 1
- Produces:
  - `OpenCodeProject.Companion.resolved(session, projects)` and `OpenCodeProjectLookup.resolved(session)` match `byID`, then canonical `directory` (normalized), then `worktrees` (normalized), then `unlisted(session)`
  - `List<OpenCodeProject>.upserting(project)` preserves existing `worktrees` when `project.worktrees` is empty
  - `DrawerListModel.build` matches `"folder:<worktree>"` active drafts onto the owning project via `ownsDirectory`

- [ ] **Step 1: Write failing unit tests in `ProjectIconTests.kt`**

Add tests:
1. `resolvedMatchesWorktreeWhenProjectIDIsMissingOrArchived`:
   - Given `myoc = OpenCodeProject("cc6840", "MYOC", "C:/Users/demo/MYOC", worktrees = listOf("C:/Users/demo/.local/share/opencode/worktree/a1f5ac/nimble-moon"))` and a session with archived `projectID = "a1f5ac"` and `directory = "C:\\Users\\demo\\.local\\share\\opencode\\worktree\\a1f5ac\\nimble-moon\\"`:
   - Both `OpenCodeProject.resolved(session, listOf(myoc))` and `OpenCodeProjectLookup(listOf(myoc)).resolved(session)` return `myoc`.
   - When another project `standalone` has canonical `directory = "C:/Users/demo/.local/share/opencode/worktree/a1f5ac/nimble-moon"`, canonical match (`standalone`) wins over `myoc`'s worktree entry.
2. `projectUpdatedPreservesKnownWorktrees`:
   - In `HomeFeature`, seed `state.projects` with `myoc` having `worktrees = listOf("/wt/nimble-moon")`, send `OpenCodeServerEvent.ProjectUpdated(myoc.copy(name = "MYOC Renamed", worktrees = emptyList()))`, assert `store.state.projects.single().worktrees == listOf("/wt/nimble-moon")` and `name == "MYOC Renamed"`.

- [ ] **Step 2: Run `ProjectIconTests` to confirm tests fail**

```powershell
.\gradlew.bat :feature:drawer:testDebugUnitTest --tests "ai.opencode.feature.drawer.icons.ProjectIconTests"
```
Expected: Both new tests FAIL.

- [ ] **Step 3: Implement worktree matching in `ProjectIcon.kt` and `upserting` merge in `HomeFeatureServerEvents.kt`**

1. In `ProjectIcon.kt`:
   - Update `OpenCodeProject.Companion.resolved(session, projects)`:
     - Check `projectID != "global"` → match `it.id == session.projectID`.
     - Compute `target = OpenCodeProject.normalizeDirectory(session.directory)`.
     - Check `projects.firstOrNull { OpenCodeProject.normalizeDirectory(it.directory) == target }`.
     - Check `projects.firstOrNull { it.worktrees.any { w -> OpenCodeProject.normalizeDirectory(w) == target } }`.
     - Fallback `OpenCodeProject.unlisted(session)`.
   - Update `OpenCodeProjectLookup(projects)`:
     - Pass 1: populate `byID` and `byDirectory` (keyed by `OpenCodeProject.normalizeDirectory(project.directory)`).
     - Pass 2: for each project's `worktrees`, `byDirectory.putIfAbsent(OpenCodeProject.normalizeDirectory(worktree), project)` so canonical roots always take precedence.
     - In `resolved(session)`: look up `byID`, else `byDirectory[OpenCodeProject.normalizeDirectory(session.directory)]`, else `unlisted(session)`.
2. In `HomeFeatureServerEvents.kt`:
   - Update `List<OpenCodeProject>.upserting(project)`: if `project.worktrees.isEmpty()` and `this[index].worktrees.isNotEmpty()`, copy `worktrees = this[index].worktrees` before comparing/storing.
   - Update `detail.draftProject` refresh in `ProjectUpdated` handler to use the merged project from `s.projects`.
3. In `DrawerListModel.kt`:
   - In the `activeProject.id == "folder:$directory"` branch of `build(...)`, match local groups and `state.projects` with `it.ownsDirectory(directory)` (preferring exact canonical match first, then worktree match) so a folder draft opened on a worktree path merges into its owning project once the snapshot arrives. Add a regression test in `DrawerPerfGateTests.kt`.

- [ ] **Step 4: Run `ProjectIconTests` to confirm green**

```powershell
.\gradlew.bat :feature:drawer:testDebugUnitTest --tests "ai.opencode.feature.drawer.icons.ProjectIconTests"
```
Expected: All `ProjectIconTests` PASS.

---

### Task 3: Default-collapse idle read sessions in Islands drawer project tree (Option A)

**Files:**
- Modify: `android/feature/drawer/src/main/kotlin/ai/opencode/feature/drawer/list/DrawerListModel.kt`
- Modify: `android/feature/drawer/src/main/kotlin/ai/opencode/feature/drawer/list/DrawerListView.kt`
- Modify: `android/feature/drawer/src/main/kotlin/ai/opencode/feature/drawer/list/DrawerListSupportCells.kt`
- Modify: `android/docs/parity/drawer.md`
- Modify: `android/docs/parity/server.md`
- Test: `android/feature/drawer/src/test/kotlin/ai/opencode/feature/drawer/DrawerPerfGateTests.kt`

**Interfaces:**
- Consumes: `DrawerListModel`, `DrawerListRow`, `DrawerListItem`, `HomeFeature.State.Indicator`
- Produces:
  - `DrawerListRow.showsWhenProjectCollapsed: Boolean` (`indicator != Indicator.none || (unread && !muted) || unsent != null`)
  - `internal data class DrawerProjectHeaderState(val expanded: Boolean, val hiddenCount: Int, val collapsible: Boolean)`
  - `internal fun DrawerListModel.visibleItems(tree: Boolean, expandedProjects: Set<String>, pinsExpanded: Boolean, hiddenExpanded: Boolean): List<DrawerListItem>`
  - `internal fun DrawerListModel.projectHeaderState(projectID: String, tree: Boolean, expandedProjects: Set<String>): DrawerProjectHeaderState`
  - `DrawerListProjectHeaderCell(..., hiddenCount: Int = 0)`

- [ ] **Step 1: Write failing unit tests in `DrawerPerfGateTests.kt`**

Add unit tests exercising `DrawerListModel.visibleItems(...)` and `DrawerListModel.projectHeaderState(...)`:
1. `projectTreeDefaultCollapsesIdleReadSessionsWhileShowingActiveAndUnread`:
   - Project `myoc` has: `running` (active), `waiting` (attention), `unread` (unread, unmuted), `mutedUnread` (unread + muted), `idleRead` (read, idle), plus an `unsent` draft row and an active `ProjectDraft`.
   - Project `idleOnly` has 2 read idle sessions.
   - With `expandedProjects = emptySet()`, `tree = true`:
     - Under `myoc`: `project-myoc`, `message-myoc`, `leaf-unsent`, `leaf-running`, `leaf-waiting`, `leaf-unread` ARE visible; `leaf-mutedUnread` and `leaf-idleRead` are HIDDEN.
     - `projectHeaderState("myoc", tree = true, expandedProjects = emptySet())` returns `DrawerProjectHeaderState(expanded = false, hiddenCount = 2, collapsible = true)`.
     - Under `idleOnly`: `project-idleOnly` header IS visible, both leaf sessions are HIDDEN; `projectHeaderState("idleOnly", ...)` returns `DrawerProjectHeaderState(expanded = false, hiddenCount = 2, collapsible = true)`.
   - With `expandedProjects = setOf("myoc")`:
     - All `myoc` sessions (including `mutedUnread` and `idleRead`) are visible; `projectHeaderState("myoc", ...)` returns `DrawerProjectHeaderState(expanded = true, hiddenCount = 0, collapsible = true)`.
     - `idleOnly` remains collapsed.
2. `projectTreeAllActiveProjectHasZeroHiddenCountAndSearchIgnoresCollapse`:
   - Project `hot` has only 1 running session (0 collapsible rows): `projectHeaderState("hot", tree = true, expandedProjects = emptySet())` returns `DrawerProjectHeaderState(expanded = true, hiddenCount = 0, collapsible = false)`.
   - When `model.search.isNotEmpty()`, `visibleItems` returns all search items regardless of `expandedProjects`.
   - When `tree = false` (Native mode), all non-hidden items stay visible.

- [ ] **Step 2: Run `DrawerPerfGateTests` to confirm new tests fail**

```powershell
.\gradlew.bat :feature:drawer:testDebugUnitTest --tests "ai.opencode.feature.drawer.DrawerPerfGateTests"
```
Expected: Compile/test failure (`visibleItems` / `projectHeaderState` not defined yet).

- [ ] **Step 3: Implement pure visibility & header-state helpers in `DrawerListModel.kt`**

1. On `DrawerListRow`:
   - Add `val showsWhenProjectCollapsed: Boolean get() = indicator != Indicator.none || (unread && !muted) || unsent != null`.
2. Add `DrawerProjectHeaderState(val expanded: Boolean, val hiddenCount: Int, val collapsible: Boolean)`.
3. Add `DrawerListModel.visibleItems(tree: Boolean, expandedProjects: Set<String>, pinsExpanded: Boolean, hiddenExpanded: Boolean): List<DrawerListItem>`:
   - If `search.isNotEmpty()`, return `items`.
   - Keep `DrawerListItem.ProjectDraft` visible even when its project is collapsed (so opening a draft never forces idle history open).
   - For `DrawerListItem.Session`:
     - `row.hidden` → `hiddenExpanded`
     - `!tree` → `true`
     - `item.inProject` → `(row.groupID in expandedProjects) || row.showsWhenProjectCollapsed`
     - `row.isPinnedSection` → `pinsExpanded`
     - else → `true`
4. Add `DrawerListModel.projectHeaderState(projectID: String, tree: Boolean, expandedProjects: Set<String>): DrawerProjectHeaderState`:
   - If `!tree`: return `DrawerProjectHeaderState(expanded = true, hiddenCount = 0, collapsible = false)`.
   - Count `inProject` sessions in `sections[DrawerListSection.recents]` whose `row.groupID == projectID && !row.showsWhenProjectCollapsed` as `collapsibleCount`.
   - If `collapsibleCount == 0`: return `DrawerProjectHeaderState(expanded = true, hiddenCount = 0, collapsible = false)`.
   - `val isExpanded = projectID in expandedProjects`
   - Return `DrawerProjectHeaderState(expanded = isExpanded, hiddenCount = if (isExpanded) 0 else collapsibleCount, collapsible = true)`.

- [ ] **Step 4: Wire `expandedProjects` and `hiddenCount` in `DrawerListView.kt` and `DrawerListSupportCells.kt`**

1. In `DrawerListView.kt`:
   - Replace `var collapsedProjects by remember(...) { mutableStateOf(emptySet<String>()) }` with `var expandedProjects by remember(model.serverID, isIslands, projectTree) { mutableStateOf(emptySet<String>()) }`.
   - Remove the `LaunchedEffect`s that force-expanded a project whenever `activeDraft` or `selectedPin` changed (draft stays visible in collapsed projects; tapping a pinned row doesn't dump idle history).
   - Compute `visibleItems` via `model.visibleItems(tree = tree, expandedProjects = expandedProjects, pinsExpanded = pinsExpanded, hiddenExpanded = hiddenExpanded)`.
   - For `DrawerListItem.ProjectHeader`: read `val headerState = current.projectHeaderState(item.projectID, tree, expandedProjects)` and pass `expanded = headerState.expanded`, `hiddenCount = headerState.hiddenCount`, and `toggle = if (!headerState.collapsible) null else ({ expandedProjects = if (item.projectID in expandedProjects) expandedProjects - item.projectID else expandedProjects + item.projectID })`.
   - Keep `locate` on pinned shortcuts adding `groupID` to `expandedProjects` before scrolling to `locateID`.
2. In `DrawerListSupportCells.kt`:
   - Add `hiddenCount: Int = 0` parameter to `DrawerListProjectHeaderCell`.
   - In the Islands branch (`islands == true`), when `hiddenCount > 0`, render `Text(hiddenCount.toString(), style = OpenCodeTextStyles.footnote, color = colors.secondaryText)` inside the header `Row` before the `+` button.
3. Update `android/docs/parity/drawer.md` and `android/docs/parity/server.md` noting the Android worktree inventory lookup and Islands default-collapsed project tree behavior.

- [ ] **Step 5: Run full module test, lint, and debug APK build verification**

Run in `C:\Users\qyh15\MYOC\mobile\android` with `JAVA_HOME=D:\myoc-app-2307845\jdk`, `ANDROID_HOME=D:\myoc-app-2307845\sdk`:
```powershell
.\gradlew.bat :server:testDebugUnitTest :feature:drawer:testDebugUnitTest :server:lintDebug :feature:drawer:lintDebug :app:assembleDebug
```
Expected: All unit tests, lint checks, and debug APK assembly PASS with zero errors.
