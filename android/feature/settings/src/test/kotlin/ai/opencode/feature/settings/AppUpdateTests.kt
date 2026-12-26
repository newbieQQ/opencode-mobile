package ai.opencode.feature.settings

import ai.opencode.core.store.TestStore
import ai.opencode.core.testing.TestIsolationRule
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
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

class AppUpdateTests {
    @get:Rule val isolation = TestIsolationRule()

    @get:Rule val tmp = TemporaryFolder()
    private val release = AppReleaseInfo("0.0.2", 3)
    private val fileName = "MYOC-V0.0.2-Android.apk"
    private val download = "https://git.qyhhh.top/newbie/myoc-android/releases/download/v0.0.2/$fileName"
    private val apk = """{"name":"$fileName","size":3,"browser_download_url":"$download"}"""
    private val checksum = """{"name":"$fileName.sha256","size":90,"browser_download_url":"$download.sha256"}"""
    private val payload = """{"tag_name":"v0.0.2","assets":[$apk,$checksum],"draft":false,"prerelease":false}"""

    @Test fun incompleteOrUntrustedReleaseCannotOfferAnUpdate() {
        val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String, current: String = "0.0.1") = response(200, text).use { readLatestReleaseResult(it, current, json) }
        assertEquals(AppUpdateCheckResult.UpToDate, parse(payload, "0.0.2"))
        assertEquals(AppUpdateCheckResult.UpToDate, parse(payload, "0.0.3"))
        for (invalid in listOf(
            payload.replace(",\"draft\":false", ""), payload.replace(",\"prerelease\":false", ""),
            payload.replace(",$checksum", ""), payload.replace("$apk,", ""),
            payload.replace(apk, "$apk,$apk"), payload.replace(checksum, "$checksum,$checksum"),
            payload.replace("https:", "http:"), payload.replace("git.qyhhh.top", "git.qyhhh.top.evil.example"),
            payload.replace("/newbie/", "/another/"), payload.replace("/v0.0.2/", "/v0.0.1/"),
            payload.replace("$download.sha256", "$download.sha256?next=other"), payload.replace(fileName, "other.apk"),
            payload.replace(":3,", ":0,"), payload.replace(":3,", ":9999999999,"), payload.replace(":90,", ":65536,"),
        )) assertEquals(invalid, AppUpdateCheckResult.Failed, parse(invalid))
    }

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
        val result = awaitAppUpdateResult(
            enqueue = { onResponse, _ -> onResponse(response(200, payload)) },
            cancel = {},
            parse = { response -> readLatestReleaseResult(response, "0.0.1", json) },
        )
        assertEquals(AppUpdateCheckResult.Available(release), result)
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
                .request(Request.Builder().url(LATEST_RELEASE_URL).build())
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
        .request(Request.Builder().url(LATEST_RELEASE_URL).build())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    private val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    private fun server(bytes: String, sum: String = "$sha  $fileName\n", code: Int = 200) =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertNull(request.header("Authorization"))
            when (val url = request.url.toString()) {
                "$download.sha256" -> response(200, sum)
                download -> response(code, bytes)
                else -> error("Unexpected URL $url")
            }.newBuilder().request(request).build()
        }.build()

    @Test fun onlyVerifiedBytesReachTheInstallerCache() = runTest {
        assertEquals("https://git.qyhhh.top/api/v1/repos/newbie/myoc-android/releases/latest", LATEST_RELEASE_URL)
        val target = tmp.root.resolve("update.apk")
        for (http in listOf(
            server("ab"), server("abcd"), server("abd"), server("abc", "bad"),
            server("abc", "$sha  other.apk"), server("abc", code = 302), server("abc", code = 503),
        )) {
            assertTrue(runCatching { downloadAppUpdate(http, release, target) {} }.isFailure)
            assertTrue(tmp.root.listFiles()!!.isEmpty())
        }
        val progress = mutableListOf<Int>()
        downloadAppUpdate(server("abc"), release, target) { progress.add(it) }
        assertEquals("abc", target.readText())
        assertEquals(listOf(100), progress)
    }

    @Test fun cancellingAStreamCleansPartialBytesAndAllowsRetry() = runTest {
        val target = tmp.root.resolve("update.apk")
        val bytes = "abc".repeat(36000)
        val http = server(bytes, "4ce72b4a11d95e5f096e0d4adcfa35cb4399bcdd5e67b59ab45d65a5a0191fc0  $fileName\n")
        val big = release.copy(size = 108000)
        val cancelled = runCatching {
            downloadAppUpdate(http, big, target) { throw CancellationException("stop") }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertTrue(tmp.root.listFiles()!!.isEmpty())
        val progress = mutableListOf<Int>()
        downloadAppUpdate(http, big, target) { progress.add(it) }
        assertEquals(bytes, target.readText())
        assertEquals(100, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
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

    private val available = AppUpdateState.Available(release)
    private fun downloading(percent: Int) = available.copy(step = UpdateStep.Downloading(percent))

    @Test fun installationWaitsForItsOwnSettingsWindowToResume() = runTest {
        val windows = UpdateInstallWindows()
        val store = TestStore(SettingsFeature.State(appUpdate = available), SettingsFeature(), this) {
            this[AppUpdateTransfer] = AppUpdateTransfer(
                download = { _, progress -> progress(100) },
                install = { windows.awaitLauncher("left"); InstallResult.Launched },
            )
        }
        windows.resume("left") {}
        windows.pause("left")
        windows.resume("right") {}
        store.send(SettingsFeature.Action.DownloadUpdateTapped) { it.copy(appUpdate = downloading(0)) }
        store.receive(SettingsFeature.Action.DownloadProgress(100)) { it.copy(appUpdate = downloading(100)) }
        yield()
        store.send(SettingsFeature.Action.DownloadUpdateTapped)
        windows.resume("left") {}
        store.receive(SettingsFeature.Action.InstallFinished(InstallResult.Launched)) {
            it.copy(appUpdate = available.copy(dialogVisible = false))
        }
        store.finish()
    }

    @Test fun twoWindowsCannotStartCompetingTransfersOrInstallers() = runTest {
        val gate = CompletableDeferred<Unit>()
        var transfers = 0
        var installs = 0
        val client = AppUpdateTransfer(
            download = { _, _ -> transfers++; gate.await() },
            install = { installs++; InstallResult.Launched },
        )
        fun window() = TestStore(SettingsFeature.State(appUpdate = available), SettingsFeature(), this) {
            this[AppUpdateTransfer] = client
        }
        val first = window()
        val second = window()
        first.send(SettingsFeature.Action.DownloadUpdateTapped) { it.copy(appUpdate = downloading(0)) }
        second.send(SettingsFeature.Action.DownloadUpdateTapped) { it.copy(appUpdate = downloading(0)) }
        gate.complete(Unit)
        first.receive(SettingsFeature.Action.InstallFinished(InstallResult.Launched)) {
            it.copy(appUpdate = available.copy(dialogVisible = false))
        }
        second.receive(SettingsFeature.Action.InstallFinished(InstallResult.Failed)) {
            it.copy(appUpdate = available.copy(step = UpdateStep.Failed))
        }
        first.finish()
        second.finish()
        assertEquals(1, transfers)
        assertEquals(1, installs)
    }

    @Test fun confirmedUpdateDownloadsOnceBeforeStartingInstaller() = runTest {
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val store = TestStore(SettingsFeature.State(), SettingsFeature(), this) {
            this[AppUpdateClient] = AppUpdateClient { AppUpdateCheckResult.Available(release) }
            this[AppUpdateTransfer] = AppUpdateTransfer(
                download = { info, progress -> calls.add(info.version); gate.await(); progress(50) },
                install = { calls.add("install"); InstallResult.Launched },
            )
        }
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = AppUpdateState.Checking) }
        store.receive(SettingsFeature.Action.AppUpdateChecked(AppUpdateCheckResult.Available(release))) {
            it.copy(appUpdate = AppUpdateState.Available(release, dialogVisible = true))
        }
        assertTrue(calls.isEmpty())
        store.send(SettingsFeature.Action.DownloadUpdateTapped) { it.copy(appUpdate = downloading(0)) }
        store.send(SettingsFeature.Action.DownloadUpdateTapped)
        store.send(SettingsFeature.Action.CheckForUpdatesTapped)
        gate.complete(Unit)
        store.receive(SettingsFeature.Action.DownloadProgress(50)) { it.copy(appUpdate = downloading(50)) }
        store.receive(SettingsFeature.Action.InstallFinished(InstallResult.Launched)) {
            it.copy(appUpdate = available.copy(dialogVisible = false))
        }
        store.finish()
        assertEquals(listOf("0.0.2", "install"), calls)
    }

    @Test fun dismissingDownloadStopsTransferAndRetainsConfirmationForRetry() = runTest {
        val cancelled = CompletableDeferred<Unit>()
        val store = TestStore(SettingsFeature.State(appUpdate = available), SettingsFeature(), this) {
            this[AppUpdateTransfer] = AppUpdateTransfer(
                download = { _, _ ->
                    try {
                        kotlinx.coroutines.awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                },
                install = { throw AssertionError("Cancelled update reached the installer") },
            )
        }
        store.send(SettingsFeature.Action.DownloadUpdateTapped) { it.copy(appUpdate = downloading(0)) }
        store.send(SettingsFeature.Action.DismissUpdateDialogTapped) {
            it.copy(appUpdate = available.copy(dialogVisible = false))
        }
        store.send(SettingsFeature.Action.DownloadProgress(50))
        store.send(SettingsFeature.Action.DownloadUpdateTapped)
        store.send(SettingsFeature.Action.CheckForUpdatesTapped) { it.copy(appUpdate = available) }
        store.finish()
        assertTrue(cancelled.isCompleted)
    }

    @Test fun failedVerificationCanRetryWithoutLaunchingBadApk() = runTest {
        var attempts = 0
        var installs = 0
        val store = TestStore(SettingsFeature.State(appUpdate = available), SettingsFeature(), this) {
            this[AppUpdateTransfer] = AppUpdateTransfer(
                download = { _, _ -> if (++attempts == 1) throw IOException("incomplete") },
                install = { installs++; InstallResult.Launched },
            )
        }
        store.send(SettingsFeature.Action.DownloadUpdateTapped) { it.copy(appUpdate = downloading(0)) }
        store.receive(SettingsFeature.Action.InstallFinished(InstallResult.Failed)) {
            it.copy(appUpdate = available.copy(step = UpdateStep.Failed))
        }
        assertEquals(0, installs)
        store.send(SettingsFeature.Action.DownloadUpdateTapped) { it.copy(appUpdate = downloading(0)) }
        store.receive(SettingsFeature.Action.InstallFinished(InstallResult.Launched)) {
            it.copy(appUpdate = available.copy(dialogVisible = false))
        }
        store.finish()
        assertEquals(1, installs)
    }

    @Test fun permissionRefusalCanRecoverWithoutDownloadingTwice() = runTest {
        var allowed = false
        var downloads = 0
        var settings = 0
        val store = TestStore(SettingsFeature.State(appUpdate = available), SettingsFeature(), this) {
            this[AppUpdateTransfer] = AppUpdateTransfer(
                download = { _, _ -> downloads++ },
                install = { if (allowed) InstallResult.Launched else InstallResult.PermissionRequired },
                openSettings = { settings++ },
            )
        }
        store.send(SettingsFeature.Action.DownloadUpdateTapped) { it.copy(appUpdate = downloading(0)) }
        repeat(2) {
            store.receive(SettingsFeature.Action.InstallFinished(InstallResult.PermissionRequired)) {
                it.copy(appUpdate = available.copy(step = UpdateStep.Permission))
            }
            store.send(SettingsFeature.Action.DownloadUpdateTapped) {
                it.copy(appUpdate = available.copy(step = UpdateStep.AwaitingPermission))
            }
            allowed = settings == 2
            store.send(SettingsFeature.Action.InstallPermissionReturned) { it.copy(appUpdate = downloading(100)) }
        }
        store.receive(SettingsFeature.Action.InstallFinished(InstallResult.Launched)) {
            it.copy(appUpdate = available.copy(dialogVisible = false))
        }
        store.send(SettingsFeature.Action.InstallPermissionReturned)
        store.finish()
        assertEquals(1, downloads)
        assertEquals(2, settings)
    }

    @Test fun onlyTheSamePackageAndSignerWithAHigherCodeAndExpectedVersionCanInstall() {
        val installed = UpdatePackage("myoc", "0.0.1", 9, setOf("signer".encodeUtf8()))
        val incoming = installed.copy(version = "0.0.2", code = 10)
        assertTrue(incoming.canUpdate(installed, release))
        for (bad in listOf(
            incoming.copy(name = "other"), incoming.copy(version = "0.0.3"), incoming.copy(code = 9), incoming.copy(code = 8),
            incoming.copy(signers = emptySet()), incoming.copy(signers = setOf("other".encodeUtf8())),
        )) assertFalse(bad.canUpdate(installed, release))
    }

    @Test fun downloadWithoutAvailableUpdateDoesNothing() = runTest {
        val store = TestStore(SettingsFeature.State(appUpdate = AppUpdateState.UpToDate), SettingsFeature(), this)
        store.send(SettingsFeature.Action.DownloadUpdateTapped)
        store.send(SettingsFeature.Action.DismissUpdateDialogTapped)
        store.finish()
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
