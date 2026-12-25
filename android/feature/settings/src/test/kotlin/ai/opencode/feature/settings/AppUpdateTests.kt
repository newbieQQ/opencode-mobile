package ai.opencode.feature.settings

import ai.opencode.core.store.TestStore
import ai.opencode.core.testing.TestIsolationRule
import ai.opencode.feature.settings.serverdetails.OpenURLClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.net.URI
import kotlin.time.Duration.Companion.seconds

class AppUpdateTests {
    @get:Rule val isolation = TestIsolationRule()

    private val release = AppReleaseInfo("0.0.2", URI("https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2"))

    @Test fun versionComparisonHandlesPrefixesPrereleaseAndLargeSegments() {
        val cases = listOf(
            Triple("0.0.1", "v0.0.2", true),
            Triple("0.0.9", "v0.0.10", true),
            Triple("1.9.9", "V1.10.0", true),
            Triple("1.0.0", "v1.0.0", false),
            Triple("2.0.0", "v1.9.9", false),
            Triple("1.0.0-beta.1", "v1.0.0", true),
            Triple("1.0.0", "v1.0.0-beta.1", false),
            Triple("1.0.0+abc", "v1.0.0+def", false),
            Triple("0.0.1", "android/v0.0.2", true),
            Triple("0.0.1", "android/V0.0.2", true),
            Triple("?", "v1.0.0", false),
            Triple("1.0.0", "not-a-version", false),
            Triple("1.0.0", "v1.0.99999999999999999999999999999", true),
        )
        for ((current, latest, expected) in cases) {
            assertEquals("$current -> $latest", expected, isNewerVersion(current, latest))
        }
        assertNull(parseAppVersion("?"))
        assertNull(parseAppVersion(""))
        assertNull(parseAppVersion("v"))
        assertNull(parseAppVersion("v1.0.x"))
        assertNull(parseAppVersion("vV1.2.3"))
        assertNull(parseAppVersion("android/vv1.2.3"))
        assertFalse(isNewerVersion("1.0.0", "vV1.2.3"))
        assertFalse(isNewerVersion("1.0.0", "android/vv1.2.3"))
        assertFalse(isNewerVersion("1.0.0", "v1.0"))
        assertTrue(isNewerVersion("1.0.0-beta.1", "v1.0.0"))
    }

    @Test fun callbackReadsAndParsesTheResponseBodyIntoAnImmutableResult() = runTest {
        val json = Json { ignoreUnknownKeys = true }
        val payload = """{"tag_name":"v0.0.2","html_url":"https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2","draft":false,"prerelease":false}"""
        val result = awaitAppUpdateResult(
            enqueue = { onResponse, _ -> onResponse(response(200, payload)) },
            cancel = {},
            parse = { response -> readLatestReleaseResult(response, "0.0.1", json) },
        )
        assertEquals(
            AppUpdateCheckResult.Available(AppReleaseInfo("0.0.2", URI("https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2"))),
            result,
        )
    }

    @Test fun responseStatusesAndMalformedBodiesMapToResults() = runTest {
        val json = Json { ignoreUnknownKeys = true }
        suspend fun ask(code: Int, body: String) = awaitAppUpdateResult(
            enqueue = { onResponse, _ -> onResponse(response(code, body)) },
            cancel = {},
            parse = { response -> readLatestReleaseResult(response, "0.0.1", json) },
        )
        assertEquals(AppUpdateCheckResult.UpToDate, ask(404, "{}"))
        assertEquals(AppUpdateCheckResult.Failed, ask(503, "{}"))
        assertEquals(AppUpdateCheckResult.Failed, ask(200, "not json"))
        assertEquals(AppUpdateCheckResult.UpToDate, ask(200, """{"tag_name":"v0.0.2","draft":true}"""))
        assertEquals(AppUpdateCheckResult.UpToDate, ask(200, """{"tag_name":"v0.0.2","prerelease":true}"""))
        assertEquals(AppUpdateCheckResult.Failed, ask(200, """{"tag_name":"not-a-version"}"""))
        assertEquals(AppUpdateCheckResult.UpToDate, ask(200, """{"tag_name":"v0.0.1"}"""))
    }

    @Test fun callbackFailureMapsToFailed() = runTest {
        val result = awaitAppUpdateResult(
            enqueue = { _, onFailure -> onFailure(IOException("offline")) },
            cancel = {},
            parse = { AppUpdateCheckResult.UpToDate },
        )
        assertEquals(AppUpdateCheckResult.Failed, result)
    }

    @Test fun cancellationCancelsTheCallAndIgnoresALateResponse() = runTest {
        val cancelled = Locked(false)
        val callback = CompletableDeferred<(Response) -> Unit>()
        var parseCalled = false
        val job = launch {
            awaitAppUpdateResult(
                enqueue = { onResponse, _ -> callback.complete(onResponse) },
                cancel = { cancelled.set(true) },
                parse = {
                    parseCalled = true
                    AppUpdateCheckResult.UpToDate
                },
            )
        }
        val onResponse = callback.await()
        yield()
        job.cancel()
        job.join()
        assertTrue(cancelled.value)
        val body = TrackingResponseBody("""{"tag_name":"v9.9.9"}""")
        onResponse(
            Response.Builder()
                .request(Request.Builder().url("https://api.github.com/repos/newbieQQ/opencode-mobile/releases/latest").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("")
                .body(body)
                .build(),
        )
        assertFalse(parseCalled)
        assertTrue(body.closed)
    }

    @Test fun parseCancellationCancelsTheCallerInsteadOfHanging() = runTest {
        val pending = CompletableDeferred<(Response) -> Unit>()
        val deferred = async {
            runCatching {
                awaitAppUpdateResult(
                    enqueue = { onResponse, _ -> pending.complete(onResponse) },
                    cancel = {},
                    parse = { throw CancellationException("cancelled during parse") },
                )
            }
        }
        val onResponse = withTimeout(1.seconds) { pending.await() }
        yield()
        onResponse(response(200, "{}"))
        val result = withTimeout(1.seconds) { deferred.await() }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }

    private fun response(code: Int, body: String): Response = Response.Builder()
        .request(Request.Builder().url("https://api.github.com/repos/newbieQQ/opencode-mobile/releases/latest").build())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    @Test fun releaseUriAcceptsOnlyCanonicalMyocGitHubUrls() {
        val releases = URI("https://github.com/newbieQQ/opencode-mobile/releases")
        assertEquals(releases, MYOC_MOBILE_RELEASES_URI)
        assertEquals(releases, resolveMyocReleaseUri("v0.0.2", releases.toString()))
        val tagUri = URI("https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2")
        assertEquals(tagUri, resolveMyocReleaseUri("v0.0.2", tagUri.toString()))
        val androidTag = URI("https://github.com/newbieQQ/opencode-mobile/releases/tag/android/v0.0.2")
        assertEquals(androidTag, resolveMyocReleaseUri("android/v0.0.2", androidTag.toString()))
        val encodedTag = URI("https://github.com/newbieQQ/opencode-mobile/releases/tag/android%2Fv0.0.2")
        assertEquals(encodedTag, resolveMyocReleaseUri("android/v0.0.2", encodedTag.toString()))

        val rejected = listOf(
            "http://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2",
            "https://gitlab.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2",
            "https://github.com/someone/opencode-mobile/releases/tag/v0.0.2",
            "https://github.com/newbieQQ/other/releases/tag/v0.0.2",
            "https://github.com/newbieQQ/opencode-mobile/releases-other/tag/v0.0.2",
            "https://user@github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2",
            "https://github.com:443/newbieQQ/opencode-mobile/releases/tag/v0.0.2",
            "https://github.com:8443/newbieQQ/opencode-mobile/releases/tag/v0.0.2",
            "https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2\n",
            "https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2\t",
            "https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2 ",
            "https://github.com\\newbieQQ\\opencode-mobile\\releases/tag/v0.0.2",
            "https://github.com/newbieQQ/opencode-mobile/releases/../releases/tag/v0.0.2",
            "https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2?x=1",
            "https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2#frag",
            "https://github.com/newbieQQ/opencode-mobile/releases/tag/v0.0.2%",
            "https://github.com/newbieQQ/opencode-mobile/releases/tag/..%2F..%2Fevil",
            "",
        )
        for (url in rejected) {
            assertEquals(url, releases, resolveMyocReleaseUri("v0.0.2", url))
        }
        assertEquals(releases, resolveMyocReleaseUri("v0.0.2", null))
        assertEquals(releases, resolveMyocReleaseUri("..", tagUri.toString()))
        assertEquals(releases, resolveMyocReleaseUri("v0.0.2?", tagUri.toString()))
        assertEquals(releases, resolveMyocReleaseUri("v0.0.2", "https://github.com/newbieQQ/opencode-mobile/releases/other"))
    }

    @Test fun checkingUpdatesMovesIdleToCheckingThenUpToDate() = runTest {
        val calls = Locked(0)
        val store = TestStore(SettingsFeature.State(), SettingsFeature(), this) {
            this[AppUpdateClient] = AppUpdateClient {
                calls.update { it + 1 }
                AppUpdateCheckResult.UpToDate
            }
        }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        store.receive(SettingsFeature.Action.AppUpdateChecked(AppUpdateCheckResult.UpToDate)) {
            it.copy(appUpdate = AppUpdateState.UpToDate)
        }
        store.finish()
        assertEquals(1, calls.value)
    }

    @Test fun availableUpdateShowsDialogAndDownloadOpensReleaseOnce() = runTest {
        val opened = Locked(listOf<URI>())
        val store = TestStore(SettingsFeature.State(), SettingsFeature(), this) {
            this[AppUpdateClient] = AppUpdateClient { AppUpdateCheckResult.Available(release) }
            this[OpenURLClient] = OpenURLClient { url -> opened.update { it + url } }
        }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        store.receive(SettingsFeature.Action.AppUpdateChecked(AppUpdateCheckResult.Available(release))) {
            it.copy(appUpdate = AppUpdateState.Available(release, dialogVisible = true))
        }
        store.send(SettingsFeature.Action.DownloadUpdateTapped) {
            it.copy(appUpdate = AppUpdateState.Available(release, dialogVisible = false))
        }
        store.finish()
        assertEquals(listOf(release.releaseUri), opened.value)
    }

    @Test fun dismissingDialogKeepsBadgeAndNextRowTapDownloads() = runTest {
        val opened = Locked(listOf<URI>())
        val store = TestStore(SettingsFeature.State(), SettingsFeature(), this) {
            this[AppUpdateClient] = AppUpdateClient { AppUpdateCheckResult.Available(release) }
            this[OpenURLClient] = OpenURLClient { url -> opened.update { it + url } }
        }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        store.receive(SettingsFeature.Action.AppUpdateChecked(AppUpdateCheckResult.Available(release))) {
            it.copy(appUpdate = AppUpdateState.Available(release, dialogVisible = true))
        }
        store.send(SettingsFeature.Action.DismissUpdateDialogTapped) {
            it.copy(appUpdate = AppUpdateState.Available(release, dialogVisible = false))
        }
        assertTrue(store.state.appUpdate is AppUpdateState.Available)
        store.send(SettingsFeature.Action.DownloadUpdateTapped) {
            it.copy(appUpdate = AppUpdateState.Available(release, dialogVisible = false))
        }
        store.finish()
        assertEquals(listOf(release.releaseUri), opened.value)
    }

    @Test fun downloadWithoutAvailableUpdateDoesNothing() = runTest {
        val opened = Locked(listOf<URI>())
        val store = TestStore(SettingsFeature.State(appUpdate = AppUpdateState.UpToDate), SettingsFeature(), this) {
            this[OpenURLClient] = OpenURLClient { url -> opened.update { it + url } }
        }
        store.send(SettingsFeature.Action.DownloadUpdateTapped)
        store.send(SettingsFeature.Action.DismissUpdateDialogTapped)
        store.finish()
        assertTrue(opened.value.isEmpty())
    }

    @Test fun tappingWhileCheckingDoesNotStartAnotherRequest() = runTest {
        val calls = Locked(0)
        val gate = CompletableDeferred<Unit>()
        val store = TestStore(SettingsFeature.State(), SettingsFeature(), this) {
            this[AppUpdateClient] = AppUpdateClient {
                calls.update { it + 1 }
                gate.await()
                AppUpdateCheckResult.UpToDate
            }
        }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped)
        assertEquals(1, calls.value)
        gate.complete(Unit)
        store.receive(SettingsFeature.Action.AppUpdateChecked(AppUpdateCheckResult.UpToDate)) {
            it.copy(appUpdate = AppUpdateState.UpToDate)
        }
        store.finish()
    }

    @Test fun failedCheckCanRetryAndSucceed() = runTest {
        var attempts = 0
        val store = TestStore(SettingsFeature.State(), SettingsFeature(), this) {
            this[AppUpdateClient] = AppUpdateClient {
                attempts += 1
                if (attempts == 1) AppUpdateCheckResult.Failed else AppUpdateCheckResult.Available(release)
            }
        }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        store.receive(SettingsFeature.Action.AppUpdateChecked(AppUpdateCheckResult.Failed)) {
            it.copy(appUpdate = AppUpdateState.Failed)
        }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        store.receive(SettingsFeature.Action.AppUpdateChecked(AppUpdateCheckResult.Available(release))) {
            it.copy(appUpdate = AppUpdateState.Available(release, dialogVisible = true))
        }
        store.finish()
        assertEquals(2, attempts)
    }

    @Test fun cancellingInFlightCheckLeavesStateUnchanged() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = TestStore(SettingsFeature.State(), SettingsFeature(), this) {
            this[AppUpdateClient] = AppUpdateClient {
                gate.await()
                AppUpdateCheckResult.UpToDate
            }
        }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        store.skipInFlightEffects()
        assertEquals(AppUpdateState.Checking, store.state.appUpdate)
        gate.complete(Unit)
        store.finish()
        assertEquals(AppUpdateState.Checking, store.state.appUpdate)
    }

    @Test fun defaultClientIsUnimplemented() = runTest {
        val store = TestStore(SettingsFeature.State(), SettingsFeature(), this)
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        var failure: Throwable? = null
        try {
            store.finish()
        } catch (error: AssertionError) {
            failure = error
        }
        assertTrue(failure != null)
        assertTrue(failure!!.message.orEmpty().contains("Unimplemented: AppUpdateClient.checkLatest"))
    }
}

private class TrackingResponseBody(private val text: String) : ResponseBody() {
    private val buffer = Buffer().writeUtf8(text)
    var closed = false
        private set

    override fun contentType(): MediaType? = "application/json".toMediaType()

    override fun contentLength(): Long = text.toByteArray().size.toLong()

    override fun source(): BufferedSource = buffer

    override fun close() {
        closed = true
        super.close()
    }
}
