package ai.opencode.feature.settings

import ai.opencode.core.dependencies.DependencyKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class AppReleaseInfo(val version: String, val size: Long) {
    internal val fileName get() = "MYOC-V$version-Android.apk"
    internal val apkUrl get() = "$GITEA/$REPOSITORY/releases/download/v$version/$fileName"
}

sealed interface AppUpdateCheckResult {
    data object UpToDate : AppUpdateCheckResult
    data class Available(val release: AppReleaseInfo) : AppUpdateCheckResult
    data object Failed : AppUpdateCheckResult
}

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data class Available(
        val release: AppReleaseInfo,
        val dialogVisible: Boolean = true,
        val step: UpdateStep = UpdateStep.Offer,
    ) : AppUpdateState
    data object Failed : AppUpdateState
}

internal data class ParsedAppVersion(
    val parts: List<BigInteger>,
    val prerelease: List<String>?,
) : Comparable<ParsedAppVersion> {
    val normalized: String
        get() = parts.joinToString(".") + (prerelease?.let { "-" + it.joinToString(".") } ?: "")

    override fun compareTo(other: ParsedAppVersion): Int {
        val length = maxOf(parts.size, other.parts.size)
        for (index in 0 until length) {
            val compared = (parts.getOrNull(index) ?: BigInteger.ZERO).compareTo(other.parts.getOrNull(index) ?: BigInteger.ZERO)
            if (compared != 0) return compared
        }
        val ownPrerelease = prerelease ?: return if (other.prerelease == null) 0 else 1
        val otherPrerelease = other.prerelease ?: return -1
        val common = minOf(ownPrerelease.size, otherPrerelease.size)
        for (index in 0 until common) {
            val compared = comparePrereleaseIdentifier(ownPrerelease[index], otherPrerelease[index])
            if (compared != 0) return compared
        }
        return ownPrerelease.size.compareTo(otherPrerelease.size)
    }
}

private fun comparePrereleaseIdentifier(a: String, b: String): Int {
    val aNumeric = a.all { it in '0'..'9' }
    val bNumeric = b.all { it in '0'..'9' }
    if (aNumeric && bNumeric) return BigInteger(a).compareTo(BigInteger(b))
    if (aNumeric != bNumeric) return if (aNumeric) -1 else 1
    return a.compareTo(b)
}

private val APP_VERSION_PREFIX = Regex("^(?:android/v|android/V|v|V)(.*)$", RegexOption.DOT_MATCHES_ALL)

internal fun parseAppVersion(raw: String): ParsedAppVersion? {
    val stripped = APP_VERSION_PREFIX.matchEntire(raw)?.groupValues?.get(1) ?: raw
    if (stripped.isEmpty()) return null
    val coreWithPrerelease = stripped.substringBefore('+')
    if (stripped.contains('+') && !validIdentifiers(stripped.substringAfter('+'))) return null
    val dash = coreWithPrerelease.indexOf('-')
    val core = if (dash < 0) coreWithPrerelease else coreWithPrerelease.substring(0, dash)
    val prerelease = if (dash < 0) null else coreWithPrerelease.substring(dash + 1)
    val coreSegments = core.split('.')
    if (coreSegments.isEmpty() || coreSegments.any { segment -> segment.isEmpty() || !segment.all { it in '0'..'9' } }) return null
    val prereleaseIds = prerelease?.let { text ->
        if (!validIdentifiers(text)) return null
        text.split('.')
    }
    return ParsedAppVersion(coreSegments.map { BigInteger(it) }, prereleaseIds)
}

private fun validIdentifiers(text: String): Boolean {
    if (text.isEmpty()) return false
    return text.split('.').all { id ->
        id.isNotEmpty() && id.all { c -> c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z' || c == '-' }
    }
}

internal fun isNewerVersion(current: String, latestTag: String): Boolean {
    val currentVersion = parseAppVersion(current) ?: return false
    val latestVersion = parseAppVersion(latestTag) ?: return false
    return latestVersion > currentVersion
}

private const val GITEA = "https://git.qyhhh.top"
private const val REPOSITORY = "newbie/myoc-android"
internal const val LATEST_RELEASE_URL = "$GITEA/api/v1/repos/$REPOSITORY/releases/latest"
internal const val MAX_CHECKSUM_SIZE = 1024L
private const val MAX_APK_SIZE = 500L * 1024 * 1024
private val stableTag = Regex("v[0-9]+\\.[0-9]+\\.[0-9]+")

@Serializable
private data class LatestRelease(
    @SerialName("tag_name") val tagName: String = "",
    val assets: List<ReleaseAsset> = emptyList(),
    val draft: Boolean? = null,
    val prerelease: Boolean? = null,
)

@Serializable
private data class ReleaseAsset(
    val name: String,
    val size: Long,
    @SerialName("browser_download_url") val url: String,
)

class AppUpdateClient(val checkLatest: suspend () -> AppUpdateCheckResult) {
    companion object Key : DependencyKey<AppUpdateClient> {
        override val liveValue: AppUpdateClient by lazy {
            val http = OkHttpClient.Builder()
                .callTimeout(15, TimeUnit.SECONDS)
                .followRedirects(false)
                .build()
            val json = Json { ignoreUnknownKeys = true }
            AppUpdateClient { checkLatestMyocRelease(http, json) }
        }

        override val testValue = AppUpdateClient { throw AssertionError("Unimplemented: AppUpdateClient.checkLatest") }
    }
}

private suspend fun checkLatestMyocRelease(http: OkHttpClient, json: Json): AppUpdateCheckResult {
    val currentVersion = AppVersion.current.version
    if (parseAppVersion(currentVersion) == null) return AppUpdateCheckResult.Failed
    val request = Request.Builder()
        .url(LATEST_RELEASE_URL)
        .header("Accept", "application/json")
        .header("User-Agent", "MYOC-Android/$currentVersion")
        .get()
        .build()
    val call = http.newCall(request)
    return try {
        awaitAppUpdateResult(
            enqueue = { onResponse, onFailure ->
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = onFailure(e)
                    override fun onResponse(call: Call, response: Response) = onResponse(response)
                })
            },
            cancel = { call.cancel() },
            parse = { response -> readLatestReleaseResult(response, currentVersion, json) },
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        AppUpdateCheckResult.Failed
    }
}

internal suspend fun awaitAppUpdateResult(
    enqueue: (onResponse: (Response) -> Unit, onFailure: (IOException) -> Unit) -> Unit,
    cancel: () -> Unit,
    parse: (Response) -> AppUpdateCheckResult,
): AppUpdateCheckResult = suspendCancellableCoroutine { continuation ->
    val completed = AtomicBoolean(false)
    continuation.invokeOnCancellation { cancel() }
    enqueue(
        { response ->
            if (!continuation.isActive) {
                response.close()
            } else {
                try {
                    val result = response.use(parse)
                    if (completed.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resume(result)
                    }
                } catch (cancellation: CancellationException) {
                    if (completed.compareAndSet(false, true)) {
                        continuation.cancel(cancellation)
                    }
                } catch (_: Exception) {
                    if (completed.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resume(AppUpdateCheckResult.Failed)
                    }
                }
            }
        },
        { _ ->
            if (completed.compareAndSet(false, true) && continuation.isActive) {
                continuation.resume(AppUpdateCheckResult.Failed)
            }
        },
    )
}

internal fun readLatestReleaseResult(response: Response, currentVersion: String, json: Json): AppUpdateCheckResult {
    if (response.code == 404) return AppUpdateCheckResult.UpToDate
    if (response.code != 200) return AppUpdateCheckResult.Failed
    val source = response.body.source()
    if (source.request(1024 * 1024L)) return AppUpdateCheckResult.Failed
    val release = json.decodeFromString(LatestRelease.serializer(), source.readUtf8())
    if (release.draft == true || release.prerelease == true) return AppUpdateCheckResult.UpToDate
    if (!stableTag.matches(release.tagName)) return AppUpdateCheckResult.Failed
    if (!isNewerVersion(currentVersion, release.tagName)) return AppUpdateCheckResult.UpToDate
    if (release.draft == null || release.prerelease == null) return AppUpdateCheckResult.Failed

    val apk = release.assets.singleOrNull { it.name.endsWith(".apk") } ?: return AppUpdateCheckResult.Failed
    val info = AppReleaseInfo(release.tagName.drop(1), apk.size)
    if (apk.name != info.fileName || apk.url != info.apkUrl || apk.size !in 1..MAX_APK_SIZE) return AppUpdateCheckResult.Failed
    val sum = release.assets.singleOrNull { it.name == "${info.fileName}.sha256" } ?: return AppUpdateCheckResult.Failed
    if (sum.url != "${info.apkUrl}.sha256" || sum.size !in 64..MAX_CHECKSUM_SIZE) return AppUpdateCheckResult.Failed
    return AppUpdateCheckResult.Available(info)
}

sealed interface UpdateStep {
    data object Offer : UpdateStep
    data class Downloading(val percent: Int) : UpdateStep
    data object Permission : UpdateStep
    data object AwaitingPermission : UpdateStep
    data object Failed : UpdateStep
}
