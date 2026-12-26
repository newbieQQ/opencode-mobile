package ai.opencode.feature.settings

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.scene.ActiveScene
import ai.opencode.core.scene.SceneWindowClient
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.File
import java.util.concurrent.TimeUnit

class AppUpdateFileProvider : FileProvider()

enum class InstallResult { Launched, PermissionRequired, Failed }

internal class AppUpdateTransfer(
    private val download: suspend (AppReleaseInfo, suspend (Int) -> Unit) -> Unit,
    private val install: suspend (AppReleaseInfo) -> InstallResult,
    val openSettings: () -> Unit = { throw AssertionError("Unimplemented: AppUpdateTransfer.openSettings") },
    val windows: UpdateInstallWindows = UpdateInstallWindows(),
) {
    private val transfer = Mutex()
    private var permission: CompletableDeferred<Unit>? = null

    // All window stores share one cache entry, through permission and the system installer.
    suspend fun update(
        release: AppReleaseInfo,
        progress: suspend (Int) -> Unit,
        requestPermission: suspend () -> Unit,
    ): InstallResult {
        if (!transfer.tryLock()) return InstallResult.Failed
        try {
            download(release, progress)
            while (true) {
                currentCoroutineContext().ensureActive()
                val result = install(release)
                if (result != InstallResult.PermissionRequired) return result
                val answer = CompletableDeferred<Unit>()
                permission = answer
                requestPermission()
                answer.await()
            }
        } finally {
            permission = null
            transfer.unlock()
        }
    }

    fun permissionReturned() {
        permission?.complete(Unit)
    }

    companion object Key : DependencyKey<AppUpdateTransfer> {
        override val liveValue by lazy {
            val context = dependency(AppContext)
            val target = File(context.cacheDir, "myoc-update/update.apk")
            val windows = UpdateInstallWindows()
            val http = OkHttpClient.Builder()
                .followRedirects(false)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
            AppUpdateTransfer(
                download = { release, progress -> downloadAppUpdate(http, release, target, progress) },
                windows = windows,
                install = { release -> context.installUpdate(release, target, windows) },
                openSettings = {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
            )
        }

        override val testValue get() = AppUpdateTransfer(
            download = { _, _ -> throw AssertionError("Unimplemented: AppUpdateTransfer.download") },
            install = { throw AssertionError("Unimplemented: AppUpdateTransfer.install") },
        )
    }
}

@Composable
internal fun UpdateInstallerHost() {
    val windows = remember { dependency(AppUpdateTransfer).windows }
    val scene = ActiveScene.sceneID(LocalContext.current) ?: return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        windows.returned(scene)
    }
    LifecycleResumeEffect(windows, scene) {
        windows.resume(scene) { launcher.launch(it) }
        onPauseOrDispose { windows.pause(scene) }
    }
}

internal class UpdateInstallWindows {
    private val resumed = MutableStateFlow<Map<String, (Intent) -> Unit>>(emptyMap())
    private var pending: CompletableDeferred<Unit>? = null
    private var origin: String? = null

    fun resume(scene: String, launch: (Intent) -> Unit) {
        resumed.value += scene to launch
    }

    fun pause(scene: String) {
        resumed.value -= scene
    }

    suspend fun awaitLauncher(scene: String?): (Intent) -> Unit = resumed.map {
        if (scene == null) it.values.singleOrNull() else it[scene]
    }.filterNotNull().first()

    suspend fun launch(intent: Intent) {
        val scene = dependency(SceneWindowClient).sceneID
        val launcher = awaitLauncher(scene)
        val answer = CompletableDeferred<Unit>()
        pending = answer
        origin = scene
        try {
            launcher(intent)
            answer.await()
        } finally {
            pending = null
            origin = null
        }
    }

    fun returned(scene: String) {
        if (origin == null || origin == scene) pending?.complete(Unit)
    }
}

private suspend fun Context.installUpdate(release: AppReleaseInfo, apk: File, windows: UpdateInstallWindows): InstallResult {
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
    windows.launch(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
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
