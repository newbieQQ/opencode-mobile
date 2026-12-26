package ai.opencode.feature.settings

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.File
import java.util.concurrent.TimeUnit

class AppUpdateFileProvider : FileProvider()

enum class InstallResult { Launched, PermissionRequired, Failed }

internal class AppUpdateTransfer(
    val download: suspend (AppReleaseInfo, suspend (Int) -> Unit) -> Unit,
    val install: suspend (AppReleaseInfo) -> InstallResult,
    val openSettings: () -> Unit = { throw AssertionError("Unimplemented: AppUpdateTransfer.openSettings") },
) {
    companion object Key : DependencyKey<AppUpdateTransfer> {
        override val liveValue by lazy {
            val context = dependency(AppContext)
            val target = File(context.cacheDir, "myoc-update/update.apk")
            val http = OkHttpClient.Builder()
                .followRedirects(false)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
            AppUpdateTransfer(
                download = { release, progress -> downloadAppUpdate(http, release, target, progress) },
                install = { release -> context.installUpdate(release, target) },
                openSettings = {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
            )
        }

        override val testValue = AppUpdateTransfer(
            download = { _, _ -> throw AssertionError("Unimplemented: AppUpdateTransfer.download") },
            install = { throw AssertionError("Unimplemented: AppUpdateTransfer.install") },
        )
    }
}

private suspend fun Context.installUpdate(release: AppReleaseInfo, apk: File): InstallResult {
    val valid = withContext(Dispatchers.IO) {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val installed = packageManager.getPackageInfo(packageName, flags).updatePackage()
        val incoming = packageManager.getPackageArchiveInfo(apk.absolutePath, flags)?.updatePackage()
        val matches = apk.length() == release.size && incoming?.canUpdate(installed, release) == true
        if (!matches) apk.delete()
        matches
    }
    if (!valid) return InstallResult.Failed
    if (!packageManager.canRequestPackageInstalls()) return InstallResult.PermissionRequired
    val uri = FileProvider.getUriForFile(this, "$packageName.update", apk)
    startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
    return InstallResult.Launched
}

private fun PackageInfo.updatePackage() = UpdatePackage(
    name = packageName,
    version = versionName,
    code = longVersionCode,
    signers = signingInfo?.apkContentsSigners.orEmpty().map { it.toByteArray().toByteString() }.toSet(),
)

internal data class UpdatePackage(val name: String, val version: String?, val code: Long, val signers: Set<ByteString>) {
    fun canUpdate(installed: UpdatePackage, release: AppReleaseInfo): Boolean =
        name == installed.name && version == release.version && code > installed.code &&
            signers.isNotEmpty() && signers == installed.signers
}
