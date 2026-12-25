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
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class AppReleaseInfo(val version: String, val releaseUri: URI)

sealed interface AppUpdateCheckResult {
    data object UpToDate : AppUpdateCheckResult
    data class Available(val release: AppReleaseInfo) : AppUpdateCheckResult
    data object Failed : AppUpdateCheckResult
}

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data class Available(val release: AppReleaseInfo, val dialogVisible: Boolean = true) : AppUpdateState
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

internal val MYOC_MOBILE_RELEASES_URI: URI = URI("https://github.com/newbieQQ/opencode-mobile/releases")

internal fun resolveMyocReleaseUri(tag: String, htmlUrl: String?): URI {
    val raw = htmlUrl ?: return MYOC_MOBILE_RELEASES_URI
    if (raw.isEmpty() || raw.any { it.code < 0x20 || it.code == 0x7f || it.isWhitespace() }) return MYOC_MOBILE_RELEASES_URI
    if (raw.contains('\\') || raw.contains("..") || raw.contains(":443") || raw.contains('@') || raw.contains('?') || raw.contains('#')) {
        return MYOC_MOBILE_RELEASES_URI
    }
    if (tag.isEmpty() || tag.contains("..")) return MYOC_MOBILE_RELEASES_URI
    val allowedTagChar = { c: Char -> c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z' || c == '.' || c == '_' || c == '-' }
    val validTag = tag.all(allowedTagChar) ||
        (tag.startsWith("android/") && tag.length > "android/".length && tag.removePrefix("android/").all(allowedTagChar))
    if (!validTag) return MYOC_MOBILE_RELEASES_URI
    val base = "https://github.com/newbieQQ/opencode-mobile/releases/tag/"
    val expected = base + tag
    val encoded = if (tag.startsWith("android/")) base + "android%2F" + tag.removePrefix("android/") else null
    if (raw != expected && raw != encoded && raw != MYOC_MOBILE_RELEASES_URI.toString()) return MYOC_MOBILE_RELEASES_URI
    val parsed = runCatching { URI(raw) }.getOrNull() ?: return MYOC_MOBILE_RELEASES_URI
    if (parsed.scheme != "https" || parsed.host != "github.com" || parsed.port != -1 || parsed.userInfo != null ||
        parsed.query != null || parsed.fragment != null
    ) {
        return MYOC_MOBILE_RELEASES_URI
    }
    return parsed
}

@Serializable
private data class GitHubLatestRelease(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("html_url") val htmlUrl: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
)

private const val LATEST_RELEASE_URL = "https://api.github.com/repos/newbieQQ/opencode-mobile/releases/latest"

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
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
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

internal fun readLatestReleaseResult(response: Response, currentVersion: String, json: Json): AppUpdateCheckResult =
    when (response.code) {
        404 -> AppUpdateCheckResult.UpToDate
        200 -> {
            val release = json.decodeFromString(GitHubLatestRelease.serializer(), response.body.string())
            if (release.draft || release.prerelease) {
                AppUpdateCheckResult.UpToDate
            } else {
                val parsed = parseAppVersion(release.tagName)
                if (parsed == null) {
                    AppUpdateCheckResult.Failed
                } else if (isNewerVersion(currentVersion, release.tagName)) {
                    AppUpdateCheckResult.Available(
                        AppReleaseInfo(parsed.normalized, resolveMyocReleaseUri(release.tagName, release.htmlUrl)),
                    )
                } else {
                    AppUpdateCheckResult.UpToDate
                }
            }
        }
        else -> AppUpdateCheckResult.Failed
    }
