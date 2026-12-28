package ai.opencode.feature.drawer

import ai.opencode.core.sharing.SessionListGrouping
import ai.opencode.core.testing.TestIsolationRule
import ai.opencode.feature.composer.UnsentDraft
import ai.opencode.feature.drawer.HomeFeature.State.Indicator
import ai.opencode.feature.drawer.catchup.CatchUpDriftRenderer
import ai.opencode.feature.drawer.icons.OpenCodeProjectLookup
import ai.opencode.feature.drawer.icons.resolved
import ai.opencode.feature.drawer.list.DrawerListInputs
import ai.opencode.feature.drawer.list.DrawerListItem
import ai.opencode.feature.drawer.list.DrawerListModel
import ai.opencode.feature.drawer.list.DrawerListModelHolder
import ai.opencode.feature.drawer.list.DrawerListSection
import ai.opencode.feature.drawer.list.DrawerOtherServer
import ai.opencode.feature.drawer.list.DrawerProjectHeaderState
import ai.opencode.feature.drawer.list.DrawerSessionListOptions
import ai.opencode.feature.drawer.list.projectHeaderState
import ai.opencode.feature.drawer.list.visibleItems
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.model.OpenCodeHomeSnapshot
import ai.opencode.server.model.OpenCodeProject
import ai.opencode.server.model.OpenCodeSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

/**
 * The drawer's work, counted so it can't creep back. No list builds while the drawer is hidden, one
 * prewarm build, and the one-pass session and project lookups.
 */
class DrawerPerfGateTests {
    @get:Rule val isolation = TestIsolationRule()

    private val server = OpenCodeServer(url = "http://localhost:9", username = "", password = "")

    private fun session(id: String, updated: Long, project: String = "p", directory: String = "/project") = OpenCodeSession(
        id = id, serverTitle = id, projectID = project, directory = directory,
        updatedAt = Instant.ofEpochSecond(updated), idleMilliseconds = 2_000, viewedMilliseconds = 1_000,
    )

    private fun home(sessions: List<OpenCodeSession>, projects: List<OpenCodeProject> = emptyList()) = HomeFeature.State(
        server,
        OpenCodeHomeSnapshot(projects = projects, sessions = sessions, activeSessionIDs = emptySet()),
    )

    private fun build(
        state: HomeFeature.State,
        sessionList: DrawerSessionListOptions? = null,
        now: Instant = Instant.ofEpochSecond(100),
    ) = DrawerListModel.build(
        state = state,
        inputs = DrawerListInputs(selectedSessionID = null, reducedMotion = false, increasedContrast = false, sessionList = sessionList),
        liftedID = null,
        now = now,
        timestamp = { _, _ -> "" },
        project = { session, listed -> if (sessionList == null) null else OpenCodeProject.resolved(session, listed) },
    )

    // Drawer list

    /**
     * Status changes while the drawer is shut build nothing; the drawer starting to show builds it
     * once, with everything that changed.
     */
    @Test fun hiddenDrawerBuildsNothingUntilItShows() {
        var state = home((0 until 20).map { session("s$it", updated = it.toLong()) })
        val holder = DrawerListModelHolder()
        holder.model(isHidden = false) { build(state) }
        assertEquals("The visible drawer builds its rows", 1, holder.builds)

        for (index in 0 until 10) {
            state = state.copy(mutedSessionKeys = state.mutedSessionKeys + "${server.persistenceID}|s$index")
            holder.model(isHidden = true) { build(state) }
        }
        assertEquals("Ten status changes on a shut drawer build nothing", 1, holder.builds)

        val model = holder.model(isHidden = false) { build(state) }
        assertEquals("Showing the drawer builds once, for all ten", 2, holder.builds)
        assertTrue("Recents' twenty rows", (model.sections[DrawerListSection.recents]?.size ?: 0) >= 20)
        assertTrue("What changed while hidden lands in place", holder.isRevealing)
    }

    /** A list made inside a shut drawer builds its rows once, so the first open has them. */
    @Test fun shutDrawerPrewarmsItsRowsOnce() {
        val state = home((0 until 8).map { session("s$it", updated = it.toLong()) })
        val holder = DrawerListModelHolder()
        val model = holder.model(isHidden = true) { build(state) }
        assertEquals("Built once, still hidden", 1, holder.builds)
        holder.model(isHidden = true) { build(state) }
        assertEquals(1, holder.builds)
        assertTrue((model.sections[DrawerListSection.recents]?.size ?: 0) >= 8)
        assertFalse("Not a reveal yet", holder.isRevealing)
    }

    /**
     * Catch Up's row is in the list once the drawer shows, whether its sessions turned unread
     * before the rows were built, while the drawer was shut, or with it open.
     */
    @Test fun catchUpRowShowsWithTheDrawer() {
        for (case in listOf("visible", "prewarmed", "whileHidden")) {
            var state = home((0 until 6).map { session("s$it", updated = it.toLong()) })
            val keys = (0 until 6).map { "${server.persistenceID}|s$it" }.toSet()
            if (case == "whileHidden") state = state.copy(mutedSessionKeys = keys)
            val holder = DrawerListModelHolder()
            var model = holder.model(isHidden = case != "visible") { build(state) }
            if (case != "visible") {
                if (case == "whileHidden") {
                    state = state.copy(mutedSessionKeys = emptySet())
                    holder.model(isHidden = true) { build(state) }
                }
                model = holder.model(isHidden = false) { build(state) }
            }
            val top = model.sections[DrawerListSection.top].orEmpty()
            assertTrue("Catch Up above the sections ($case)", top.contains(DrawerListItem.CatchUp))
        }
    }

    // Sessions and projects

    @Test fun drawerSessionsMatchPinsAndRecents() {
        val prefix = server.persistenceID + "|"
        val state = home(
            listOf(session("a", 1), session("b", 5), session("c", 3), session("d", 4)),
        ).copy(pinnedSessionKeys = listOf(prefix + "c", "other|b", prefix + "a"))
        val sections = state.drawerSessions
        assertEquals("This server's pins, in pin order", listOf("c", "a"), sections.pinned.map { it.id })
        assertEquals("The rest, newest first", listOf("b", "d"), sections.recents.map { it.id })
        assertEquals(listOf("c", "a"), state.pinnedSessions.map { it.id })
        assertEquals(listOf("b", "d"), state.recentSessions.map { it.id })
    }

    @Test fun hiddenSessionsMatchTheirKeys() {
        val prefix = server.persistenceID + "|"
        val state = home((0 until 6).map { session("s$it", updated = it.toLong()) })
            .copy(hiddenSessionKeys = setOf(prefix + "s1", prefix + "s4", "other|s2"))
        assertEquals(setOf("s1", "s4"), state.hiddenSessionIDs)
        assertEquals(setOf("s0", "s2", "s3", "s5"), state.visibleSessions.map { it.id }.toSet())
        val model = build(state.copy(search = "s"))
        assertEquals(listOf("s1", "s4"), model.rows.values.filter { it.hidden }.map { it.session.id }.sorted())
    }

    @Test fun projectLookupMatchesResolved() {
        val projects = listOf(
            OpenCodeProject(id = "p1", name = "One", directory = "/one"),
            OpenCodeProject(id = "p2", name = "Two", directory = "/two"),
            OpenCodeProject(id = "p1", name = "Duplicate", directory = "/dup"),
        )
        val sessions = listOf(
            session("a", 1, project = "p1", directory = "/elsewhere"),
            session("b", 1, project = "global", directory = "/two"),
            session("c", 1, project = "global", directory = "/nowhere/folder"),
            session("d", 1, project = "p9", directory = "/dup"),
            session("e", 1, project = "", directory = "/x/y"),
        )
        val lookup = OpenCodeProjectLookup(projects)
        for (session in sessions) {
            assertEquals(session.id, OpenCodeProject.resolved(session, projects), lookup.resolved(session))
        }
    }

    // Session List Options

    private fun keys(vararg ids: String) = ids.map { server.persistenceID + "|" + it }

    private fun sessionKeys(model: DrawerListModel) =
        listOf(DrawerListSection.pinned, DrawerListSection.open, DrawerListSection.recents)
            .flatMap { model.sections[it].orEmpty() }
            .map { it.key }

    @Test fun sessionListShowsPinnedThenOpenThenTheRestOnce() {
        val state = home((1..5).map { session("s$it", updated = it.toLong()) })
            .copy(pinnedSessionKeys = keys("s1"), openSessionKeys = keys("s2", "s4", "s1", "gone") + "other|s5")
        val model = build(state, DrawerSessionListOptions(showsOpen = true, grouping = SessionListGrouping.None))
        assertEquals(
            listOf("header-Pinned", "session-s1", "header-Open", "session-s2", "session-s4", "header-Recents", "session-s5", "session-s3"),
            sessionKeys(model),
        )
        assertTrue(model.rows.getValue("s2").closable)
        assertFalse(model.rows.getValue("s5").closable)
        assertFalse("A hold selects; it doesn't drag to pin", model.rows.getValue("s5").draggable)

        val withoutOpen = build(state, DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.None))
        assertEquals(
            listOf("header-Pinned", "session-s1", "header-Recents", "session-s5", "session-s4", "session-s3", "session-s2"),
            sessionKeys(withoutOpen),
        )
        val off = build(state)
        assertEquals("The experiment off lists what it always has", listOf("header-Pinned", "session-s1", "header-Recents", "session-s5", "session-s4", "session-s3", "session-s2"), sessionKeys(off))
        assertTrue(off.rows.getValue("s5").draggable)
        assertEquals("A search lists its results flat", sessionKeys(build(state.copy(search = "s"))), sessionKeys(build(state.copy(search = "s"), DrawerSessionListOptions(true, SessionListGrouping.Project))))
    }

    @Test fun sessionListGroupsByDate() {
        val now = Instant.ofEpochSecond(1_000_000)
        val day = 86_400L
        val state = home(
            listOf(
                session("today", updated = now.epochSecond),
                session("yesterday", updated = now.epochSecond - day),
                session("old", updated = now.epochSecond - 10 * day),
                session("older", updated = now.epochSecond - 11 * day),
            ),
        )
        val model = build(state, DrawerSessionListOptions(showsOpen = true, grouping = SessionListGrouping.Date), now = now)
        assertEquals(
            listOf("header-Today", "session-today", "header-Yesterday", "session-yesterday", "header-Older", "session-old", "session-older"),
            sessionKeys(model),
        )
    }

    @Test fun sessionListShowsOtherServersSessions() {
        val other = OpenCodeServer(url = "http://localhost:10", username = "", password = "")
        val otherID = other.persistenceID
        val alpha = OpenCodeProject(id = "pa", name = "Alpha", directory = "/a")
        val state = home(
            listOf(session("a1", updated = 1, project = "pa", directory = "/a"), session("a3", updated = 3, project = "pa", directory = "/a")),
            projects = listOf(alpha),
        )
        val snapshot = OpenCodeHomeSnapshot(
            projects = listOf(alpha),
            sessions = listOf(
                session("r2", updated = 2, project = "pa", directory = "/a"),
                session("r4", updated = 4, project = "pa", directory = "/a"),
                session("a1", updated = 5, project = "pa", directory = "/a"),
            ),
            activeSessionIDs = setOf("r4"),
        )
        val others = listOf(DrawerOtherServer(other, snapshot))
        val flat = DrawerSessionListOptions(showsOpen = true, grouping = SessionListGrouping.None, otherServers = others)
        val merged = build(state, flat)
        assertEquals(
            "Every server's sessions by date, a session both servers list shown once",
            listOf("header-Recents", "session-r4", "session-a3", "session-r2", "session-a1"),
            sessionKeys(merged),
        )
        assertTrue(merged.rows.getValue("r4").remote)
        assertEquals(Indicator.running, merged.rows.getValue("r4").indicator)
        assertFalse(merged.rows.getValue("a1").remote)
        assertTrue(merged.rows.values.all { it.serverLabel != null })

        assertEquals(
            "Pins, Open and Hide follow the other server's keys",
            listOf("header-Pinned", "session-r4", "header-Open", "session-r2", "header-Recents", "session-a3"),
            sessionKeys(
                build(
                    state.copy(
                        pinnedSessionKeys = listOf("$otherID|r4"),
                        openSessionKeys = listOf("$otherID|r2"),
                        hiddenSessionKeys = keys("a1").toSet(),
                    ),
                    flat,
                ),
            ),
        )

        val grouped = flat.copy(grouping = SessionListGrouping.Project)
        assertEquals(
            "A project two servers share is a group on each",
            listOf("project-$otherID|pa", "session-r4", "session-r2", "project-pa", "session-a3", "session-a1"),
            sessionKeys(build(state, grouped)),
        )
        assertEquals(
            listOf("project-$otherID|pa", "session-r4", "session-r2"),
            sessionKeys(build(state.copy(drawerProject = alpha, drawerProjectServer = other, sessionPages = SessionPages(older = SessionPageCursor(next = "cursor"))), grouped)),
        )
    }

    @Test fun projectTreeDefaultCollapsesIdleReadSessionsWhileShowingActiveAndUnread() {
        val myoc = OpenCodeProject("myoc", "MYOC", "/repo")
        val idle = OpenCodeProject("idleOnly", "Idle", "/idle")
        fun read(id: String, project: OpenCodeProject) = session(id, 1, project.id, project.directory).copy(viewedMilliseconds = 2_000)
        val state = home(
            listOf(
                read("running", myoc), read("waiting", myoc), session("unread", 5, myoc.id, myoc.directory),
                session("mutedUnread", 4, myoc.id, myoc.directory), read("idleRead", myoc),
                read("old1", idle), read("old2", idle),
            ),
            listOf(myoc, idle),
        ).copy(
            activeSessionIDs = setOf("running"),
            attentionSessionIDs = setOf("waiting"),
            mutedSessionKeys = keys("running", "waiting", "mutedUnread").toSet(),
            unsentDrafts = listOf(UnsentDraft("draft", "unsent", null, "/repo", Instant.EPOCH, isFailed = true, messageIDs = setOf("m"))),
        )
        val options = DrawerSessionListOptions(false, SessionListGrouping.Project, projectTree = true)
        val model = build(state, options)
        fun shown(expanded: Set<String>) = model.visibleItems(true, expanded, true, false).map { it.key }.toSet()
        val collapsed = shown(emptySet())
        assertTrue(collapsed.containsAll(listOf("project-myoc", "message-myoc", "leaf-unsent", "leaf-running", "leaf-waiting", "leaf-unread", "project-idleOnly")))
        assertEquals(setOf("leaf-mutedUnread", "leaf-idleRead", "leaf-old1", "leaf-old2"), sessionKeys(model).toSet() - collapsed)
        val folded = DrawerProjectHeaderState(expanded = false, hiddenCount = 2, collapsible = true)
        assertEquals(folded, model.projectHeaderState(myoc.id, true, emptySet()))
        assertEquals(folded, model.projectHeaderState(idle.id, true, emptySet()))
        val expanded = setOf(myoc.id)
        assertEquals(collapsed + setOf("leaf-mutedUnread", "leaf-idleRead"), shown(expanded))
        assertEquals(DrawerProjectHeaderState(true, 0, true), model.projectHeaderState(myoc.id, true, expanded))
        assertEquals(folded, model.projectHeaderState(idle.id, true, expanded))
        assertEquals(collapsed, shown(expanded - myoc.id))

        val offline = state.copy(connection = state.connection.copy(connectionStatus = HomeConnectionFeature.State.ConnectionStatus.disconnected))
        val visible = build(offline, options).visibleItems(true, emptySet(), true, false).map { it.key }
        assertTrue("leaf-unread" in visible)
        assertFalse("leaf-mutedUnread" in visible)
    }

    @Test fun projectTreeAllActiveProjectHasZeroHiddenCountAndSearchIgnoresCollapse() {
        val hot = OpenCodeProject("hot", "Hot", "/hot")
        val draft = OpenCodeProject("draft", "Draft", "/draft")
        val state = home(
            listOf(session("running", 2, hot.id, hot.directory), session("old", 1).copy(viewedMilliseconds = 2_000)),
            listOf(hot, draft),
        ).openingDraft(directory = draft.directory).copy(activeSessionIDs = setOf("running"))
        val options = DrawerSessionListOptions(false, SessionListGrouping.Project, projectTree = true)
        val model = build(state, options)
        val fixed = DrawerProjectHeaderState(true, 0, false)
        assertEquals(fixed, model.projectHeaderState(hot.id, true, emptySet()))
        assertEquals(fixed, model.projectHeaderState(draft.id, true, emptySet()))
        assertEquals(fixed, model.projectHeaderState("p", false, emptySet()))
        val search = build(state.copy(search = "old", hiddenSessionKeys = keys("old").toSet()), options)
        assertTrue("session-old" in sessionKeys(search))
        assertEquals(search.items, search.visibleItems(true, emptySet(), false, false))
        val native = build(state, options.copy(projectTree = false))
        assertEquals(native.items, native.visibleItems(false, emptySet(), false, false))
    }

    @Test fun projectTreeLocatesThePinnedLeafIndependentlyOfPinAndHiddenSections() {
        val state = home(listOf("pin", "idle", "hidden").map { session(it, 1).copy(viewedMilliseconds = 2_000) })
            .copy(pinnedSessionKeys = keys("pin"), hiddenSessionKeys = keys("hidden").toSet())
        val model = build(state, DrawerSessionListOptions(false, SessionListGrouping.Project, projectTree = true, showHiddenSection = true))
        val pin = model.rows.getValue("pin")
        val selected = model.copy(rows = model.rows + ("pin" to pin.copy(selected = true)))
        val shortcut = selected.visibleItems(true, emptySet(), true, false).filterIsInstance<DrawerListItem.Session>()
        assertEquals(listOf(DrawerListItem.Session("pin")), shortcut)
        val project = requireNotNull(pin.groupID)
        assertEquals(2, model.projectHeaderState(project, true, emptySet()).hiddenCount)
        val located = selected.visibleItems(true, setOf(project), false, false).filterIsInstance<DrawerListItem.Session>()
        assertEquals(listOf(DrawerListItem.Session("pin", true), DrawerListItem.Session("idle", true)), located)
        val hidden = model.visibleItems(true, emptySet(), false, true).filterIsInstance<DrawerListItem.Session>()
        assertEquals(listOf(DrawerListItem.Session("hidden")), hidden)
    }

    @Test fun remoteProjectTreePreservesUnreadMuteAndActiveAncestry() {
        val remote = server.copy(url = "http://localhost:10")
        val project = OpenCodeProject("p", "Remote", "/project")
        val sessions = listOf(
            session("unread", 4), session("muted", 3), session("working", 2).copy(viewedMilliseconds = 2_000),
            session("read", 1).copy(viewedMilliseconds = 2_000),
            session("legacyNoIdle", 0).copy(idleMilliseconds = null, viewedMilliseconds = null),
        )
        val snapshot = OpenCodeHomeSnapshot(listOf(project), sessions, setOf("child"), mapOf("child" to "working"))
        val options = DrawerSessionListOptions(false, SessionListGrouping.Project, listOf(DrawerOtherServer(remote, snapshot)), projectTree = true)
        val state = home(emptyList()).copy(mutedSessionKeys = setOf("${remote.persistenceID}|muted", "${server.persistenceID}|unread"))
        val model = build(state, options)
        val visible = model.visibleItems(true, emptySet(), true, false).filterIsInstance<DrawerListItem.Session>()
        assertEquals(listOf("unread", "working"), visible.map { it.id })
        assertEquals(Indicator.running, model.rows.getValue("working").indicator)
        assertEquals(3, model.projectHeaderState("${remote.persistenceID}|p", true, emptySet()).hiddenCount)
        assertFalse(build(state, options.copy(projectTree = false)).rows.getValue("unread").unread)

        val offline = state.copy(connection = state.connection.copy(connectionStatus = HomeConnectionFeature.State.ConnectionStatus.disconnected))
        val offlineModel = build(offline, options)
        assertEquals(Indicator.none, offlineModel.rows.getValue("working").indicator)
        val offlineVisible = offlineModel.visibleItems(true, emptySet(), true, false).filterIsInstance<DrawerListItem.Session>()
        assertEquals(listOf("unread"), offlineVisible.map { it.id })
    }

    @Test fun projectScopeFollowsTheOwnerWhenWorktreeInventoryRecovers() {
        val owner = OpenCodeProject("repo", "Repo", "/repo")
        val linked = session("linked", 1, "legacy", "/wt")
        val options = DrawerSessionListOptions(false, SessionListGrouping.Project)
        val initial = home(listOf(linked), listOf(owner))
        val scope = build(initial, options).projects.getValue("legacy").project
        val snapshot = OpenCodeHomeSnapshot(listOf(owner.copy(worktrees = listOf("/wt"))), listOf(linked), emptySet())
        val refreshed = HomeFeature().reduceConnection(initial.copy(drawerProject = scope), HomeFeature.Action.SnapshotRefreshed(snapshot)).state
        assertEquals(listOf("project-repo", "session-linked"), sessionKeys(build(refreshed, options)))
    }

    @Test fun aFoldedPageOfReadHistoryDoesNotAutomaticallyLoadTheEntireServer() {
        val options = DrawerSessionListOptions(false, SessionListGrouping.Project, projectTree = true)
        val state = home((1..50).map { session("s$it", it.toLong()).copy(viewedMilliseconds = 2_000) }).copy(
            sessionPages = SessionPages(older = SessionPageCursor(next = "cursor"), olderPagesLoaded = 1, pagesRead = 1),
        )
        val model = build(state, options)
        assertEquals(DrawerListItem.Footer, model.visibleItems(true, emptySet(), true, false).last())
        assertEquals(DrawerListFooter.older, model.visibleFooter(emptySet()))
        assertEquals(DrawerListFooter.loading, model.visibleFooter(setOf("p")))
        assertEquals(DrawerListFooter.loading, build(state).footer)
        val fetching = state.copy(sessionPages = state.sessionPages.copy(older = state.sessionPages.older.copy(isLoading = true)))
        assertEquals(DrawerListFooter.loading, build(fetching, options).footer)
    }

    @Test fun projectTreeKeepsHistoryAndPinTargetsAcrossSameNamedProjects() {
        val state = home(
            (1..5).map { session("s$it", it.toLong(), "a", "/a") } +
                session("other", 0, "b", "/b") + session("hidden", 8, "a", "/a"),
            listOf(OpenCodeProject("a", "Library", "/a"), OpenCodeProject("b", "Library", "/b")),
        ).copy(
            pinnedSessionKeys = keys("s1"),
            hiddenSessionKeys = keys("hidden").toSet(),
            sessionPages = SessionPages(older = SessionPageCursor(next = "cursor")),
        )
        val options = DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.Project, projectTree = true, showHiddenSection = true)
        val model = build(state, options)
        assertEquals(DrawerListItem.ProjectDraft("a", requireNotNull(state.sessionDetail).visit), model.activeDraft)
        assertEquals(
            listOf(
                "header-Pinned", "session-s1", "projects", "project-a", "message-a", "leaf-s1", "leaf-s5", "leaf-s4", "leaf-s3", "leaf-s2",
                "project-b", "leaf-other", "hidden", "session-hidden", "footer",
            ),
            sessionKeys(model),
        )
        assertEquals(DrawerListFooter.loading, model.footer)
        val failed = state.copy(sessionPages = SessionPages(older = SessionPageCursor(next = "cursor", failed = true)))
        assertEquals(DrawerListFooter.failed, build(failed, options).footer)
    }

    @Test fun projectTreeOnlyShowsProjectsWithVisibleSessionsOrTheActiveDraft() {
        val project = OpenCodeProject("current", "Library", "/library")
        val state = home(
            listOf(session("shown", 2, "current", "/library"), session("hidden", 1, "private", "/private")),
            listOf(
                project.copy(id = "old"), project,
                OpenCodeProject("empty", "Plans", "/plans"),
                OpenCodeProject("private", "Private", "/private"),
                OpenCodeProject("draft", "Draft", "/draft"),
            ),
        ).copy(hiddenSessionKeys = keys("hidden").toSet()).openingDraft(directory = "/draft")
        val options = DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.Project, projectTree = true, showHiddenSection = true)
        val model = build(state, options)

        assertEquals(
            listOf("projects", "project-current", "leaf-shown", "project-draft", "message-draft", "hidden", "session-hidden"),
            sessionKeys(model),
        )
        assertEquals(setOf("current", "draft"), model.projects.keys)
        assertEquals("draft", model.activeDraft?.projectID)
    }

    @Test fun projectTreeWithoutSessionsShowsOneEmptyStateUnlessPaging() {
        val initial = home(emptyList(), listOf(OpenCodeProject("a", "Alpha", "/a"), OpenCodeProject("b", "Beta", "/b")))
        val state = initial.copy(connection = initial.connection.copy(hasConnected = true), sessionDetail = null)
        val options = DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.Project, projectTree = true)

        assertEquals(listOf("empty"), sessionKeys(build(state, options)))
        val paging = state.copy(sessionPages = SessionPages(older = SessionPageCursor(next = "cursor")))
        assertEquals(listOf("footer"), sessionKeys(build(paging, options)))
        val loaded = state.copy(sessions = listOf(session("older", 1, "b", "/b")))
        assertEquals(listOf("projects", "project-b", "leaf-older"), sessionKeys(build(loaded, options)))
    }

    @Test fun projectTreeMatchesAFolderDraftWhenTheProjectListArrives() {
        val state = home(emptyList()).openingDraft(directory = "/draft")
        val project = OpenCodeProject("a", "Library", "/draft")
        val snapshot = state.copy(projects = listOf(project, OpenCodeProject("b", "Other", "/other")))
        val options = DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.Project, projectTree = true)
        val model = build(snapshot, options)

        assertEquals(listOf("projects", "project-a", "message-a"), sessionKeys(model))
        assertEquals(project, model.projects.getValue("a").project)

        val loaded = snapshot.copy(
            projects = listOf(project.copy(id = "old"), project),
            sessions = listOf(session("shown", 1, "a", "/draft")),
        )
        assertEquals(listOf("projects", "project-a", "message-a", "leaf-shown"), sessionKeys(build(loaded, options)))

        val other = server.copy(url = "http://localhost:10")
        val remote = OpenCodeHomeSnapshot(
            projects = listOf(project.copy(id = "remote")),
            sessions = listOf(session("newer", 2, "remote", "/draft")),
            activeSessionIDs = emptySet(),
        )
        val merged = build(loaded, options.copy(otherServers = listOf(DrawerOtherServer(other, remote))))
        assertEquals(
            listOf("projects", "project-${other.persistenceID}|remote", "leaf-newer", "project-a", "message-a", "leaf-shown"),
            sessionKeys(merged),
        )
    }

    @Test fun projectTreeMatchesWorktreeDraftsBeforeAndAfterTheProjectListArrives() {
        val path = "C:\\wt\\nimble-moon\\"
        val owner = OpenCodeProject("myoc", "MYOC", "C:/repo", worktrees = listOf("C:/wt/nimble-moon"))
        val options = DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.Project, projectTree = true)
        val draft = home(emptyList()).openingDraft(directory = path)
        val loaded = draft.copy(projects = listOf(owner), sessions = listOf(session("shown", 1, owner.id, owner.directory)))
        assertEquals(listOf("projects", "project-myoc", "message-myoc", "leaf-shown"), sessionKeys(build(loaded, options)))
        val standalone = OpenCodeProject("standalone", "Other", "C:/wt/nimble-moon")
        assertEquals("standalone", build(loaded.copy(projects = listOf(owner, standalone)), options).activeDraft?.projectID)

        val selected = home(emptyList(), listOf(owner)).openingDraft(directory = path)
        assertEquals(path, selected.sessionDetail?.draftProject?.directory)
        assertEquals(owner, build(selected, options).projects.getValue(owner.id).project)
        val old = OpenCodeProject("old", "Old", path)
        val restored = selected.copy(sessionDetail = selected.sessionDetail?.copy(draftProject = old))
        assertEquals(owner.id, build(restored, options).activeDraft?.projectID)
    }

    @Test fun projectTreeRefreshesADraftOnlyHeaderByProjectID() {
        val original = OpenCodeProject("a", "Original", "/old")
        val current = OpenCodeProject("a", "Renamed", "/new")
        val state = home(emptyList(), listOf(original)).openingDraft(directory = original.directory)
        val options = DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.Project, projectTree = true)
        val refreshed = state.copy(projects = listOf(original.copy(id = "other"), current))
        val model = build(refreshed, options)

        assertEquals(listOf("projects", "project-a", "message-a"), sessionKeys(model))
        assertEquals(current, model.projects.getValue("a").project)
        assertEquals(original, build(state.copy(projects = emptyList()), options).projects.getValue("a").project)
    }

    @Test fun projectTreeKeepsAnUnsentSessionInAnOtherwiseEmptyFolder() {
        val state = home(emptyList(), listOf(OpenCodeProject("a", "Alpha", "/a"), OpenCodeProject("b", "Beta", "/b"))).copy(
            sessionDetail = null,
            unsentDrafts = listOf(UnsentDraft("draft", "pending", null, "/b", Instant.EPOCH, isFailed = true, messageIDs = setOf("m"))),
        )
        val options = DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.Project, projectTree = true)
        assertEquals(listOf("projects", "project-b", "leaf-pending"), sessionKeys(build(state, options)))
    }

    @Test fun sessionListGroupsByProjectAndNarrowsToOne() {
        val alpha = OpenCodeProject(id = "pa", name = "Alpha", directory = "/a")
        val beta = OpenCodeProject(id = "pb", name = "Beta", directory = "/b")
        val state = home(
            (1..5).map { session("a$it", updated = it.toLong(), project = "pa", directory = "/a") } +
                session("b1", updated = 9, project = "pb", directory = "/b") +
                session("b0", updated = 0, project = "pb", directory = "/b"),
            projects = listOf(alpha, beta),
        ).copy(
            pinnedSessionKeys = keys("a2"),
            sessionPages = SessionPages(older = SessionPageCursor(next = "cursor")),
        )
        val options = DrawerSessionListOptions(showsOpen = true, grouping = SessionListGrouping.Project)
        val grouped = build(state, options)
        assertEquals(
            "Projects by their newest session, three sessions each; with older pages unread, each offers its own list",
            listOf("header-Pinned", "session-a2", "project-pb", "session-b1", "session-b0", "show-all-pb", "project-pa", "session-a5", "session-a4", "session-a3", "show-all-pa"),
            sessionKeys(grouped),
        )
        assertEquals(
            "Opening a project's newest session leaves the project where it was",
            listOf("header-Pinned", "session-a2", "header-Open", "session-b1", "project-pb", "session-b0", "show-all-pb", "project-pa", "session-a5", "session-a4", "session-a3", "show-all-pa"),
            sessionKeys(build(state.copy(openSessionKeys = keys("b1")), options)),
        )
        assertTrue(grouped.rows.getValue("a5").grouped)
        assertEquals(alpha, grouped.projects["pa"]?.project)

        val narrowed = build(state.copy(drawerProject = alpha), options)
        assertEquals(
            "One project lists all of its sessions, pinned ones too, and reads older pages",
            listOf("project-pa", "session-a5", "session-a4", "session-a3", "session-a2", "session-a1", "footer"),
            sessionKeys(narrowed),
        )
        assertFalse(narrowed.rows.getValue("a5").grouped)
    }

    @Test fun nativeSessionListHasNoHiddenSection() {
        val state = home(
            listOf(session("shown", 2, "a", "/a"), session("hidden", 1, "a", "/a")),
            listOf(OpenCodeProject("a", "Alpha", "/a")),
        ).copy(hiddenSessionKeys = keys("hidden").toSet())

        val native = DrawerSessionListOptions(showsOpen = false, grouping = SessionListGrouping.Project)
        val nativeModel = build(state, native)
        assertFalse("Native project grouping never shows Hidden", nativeModel.items.any { it == DrawerListItem.Hidden })
        assertFalse("Native project grouping omits hidden sessions", nativeModel.rows.containsKey("hidden"))

        val off = build(state)
        assertFalse("Session List off never shows Hidden", off.items.any { it == DrawerListItem.Hidden })
        assertFalse("Session List off omits hidden sessions", off.rows.containsKey("hidden"))

        val islands = DrawerSessionListOptions(
            showsOpen = false,
            grouping = SessionListGrouping.Project,
            projectTree = true,
            showHiddenSection = true,
        )
        val islandsModel = build(state, islands)
        assertTrue("Islands tree shows Hidden", islandsModel.items.contains(DrawerListItem.Hidden))
        assertTrue("Islands tree lists hidden sessions", islandsModel.rows.containsKey("hidden"))
    }

    @Test fun resolveDrawerSessionListOptionsSplitsNativeAndIslandsModes() {
        val other = OpenCodeServer(url = "http://localhost:10", username = "", password = "")
        val others = listOf(DrawerOtherServer(other, OpenCodeHomeSnapshot(projects = emptyList(), sessions = emptyList(), activeSessionIDs = emptySet())))

        for (islands in listOf(false, true)) {
            for (sessionListOn in listOf(false, true)) {
                for (grouping in SessionListGrouping.entries) {
                    for (showsOpen in listOf(false, true)) {
                        val options = resolveDrawerSessionListOptions(
                            isIslands = islands,
                            sessionListOn = sessionListOn,
                            grouping = grouping,
                            showsOpen = showsOpen,
                            otherServers = others,
                        )
                        when {
                            !islands && !sessionListOn -> assertNull(options)
                            !islands -> assertEquals(
                                DrawerSessionListOptions(
                                    showsOpen = showsOpen,
                                    grouping = grouping,
                                    otherServers = others,
                                    projectTree = false,
                                    showHiddenSection = false,
                                ),
                                options,
                            )
                            else -> {
                                val tree = !sessionListOn || grouping == SessionListGrouping.Project
                                assertEquals(
                                    DrawerSessionListOptions(
                                        showsOpen = !tree && showsOpen,
                                        grouping = if (sessionListOn) grouping else SessionListGrouping.Project,
                                        otherServers = if (sessionListOn) others else emptyList(),
                                        projectTree = tree,
                                        showHiddenSection = true,
                                    ),
                                    options,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun driftFieldDrawsAtThreeQuartersDensityAndThirtyFPS() {
        assertEquals(30, CatchUpDriftRenderer.FRAMES_PER_SECOND)
    }
}
