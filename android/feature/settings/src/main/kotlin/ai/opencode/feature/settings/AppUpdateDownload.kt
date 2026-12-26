package ai.opencode.feature.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.File
import java.security.MessageDigest

internal suspend fun downloadAppUpdate(
    http: OkHttpClient,
    release: AppReleaseInfo,
    target: File,
    progress: suspend (Int) -> Unit,
) = withContext(Dispatchers.IO) {
    val checksum = http.readAsset("${release.apkUrl}.sha256") { body ->
        val source = body.source()
        require(!source.request(MAX_CHECKSUM_SIZE + 1))
        val line = source.readUtf8().trimEnd('\r', '\n')
        val hash = line.take(64)
        require(hash.matches(Regex("[a-fA-F0-9]{64}")) && line == "$hash  ${release.fileName}")
        hash.lowercase()
    }
    val directory = requireNotNull(target.parentFile)
    directory.mkdirs()
    val partial = File.createTempFile("download-", ".part", directory)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        http.readAsset(release.apkUrl) { body ->
            require(body.contentLength() == -1L || body.contentLength() == release.size)
            val buffer = ByteArray(64 * 1024)
            val input = body.byteStream()
            var total = 0L
            var percent = 0
            partial.outputStream().use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= release.size)
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    val next = (total * 100 / release.size).toInt()
                    if (next > percent && next < 100) {
                        progress(next)
                        percent = next
                    }
                }
            }
            require(total == release.size)
        }
        require(digest.digest().toHexString() == checksum)
        currentCoroutineContext().ensureActive()
        check(partial.renameTo(target))
        progress(100)
    } finally {
        partial.delete()
    }
}

private suspend fun <T> OkHttpClient.readAsset(url: String, read: suspend (ResponseBody) -> T): T = coroutineScope {
    val call = newCall(Request.Builder().url(url).build())
    // Cancelling the awaiting coroutine must also unblock a socket read on the I/O worker.
    val transfer = async {
        call.execute().use { response ->
            require(response.code == 200)
            read(response.body)
        }
    }
    try {
        transfer.await()
    } finally {
        if (!transfer.isCompleted) call.cancel()
    }
}
