package dev.somnus.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads a release APK and hands it to the system installer.
 *
 * Somnus never installs anything itself. It fetches the file and opens the
 * platform's installer, so the confirmation she sees is Android's own, and
 * declining it leaves nothing changed.
 */
object UpdateInstaller {

    private const val APK_MIME = "application/vnd.android.package-archive"

    /** Reported when the server sends no Content-Length. */
    const val INDETERMINATE = -1f

    /**
     * Downloads into the cache, where the system can clean up after us.
     *
     * @param onProgress fraction complete in 0..1, or -1 when the server did
     *   not say how large the file is. The APK is tens of megabytes, so on a
     *   slow connection a download with no feedback is indistinguishable
     *   from a frozen app.
     */
    suspend fun download(
        context: Context,
        update: AvailableUpdate,
        onProgress: (Float) -> Unit = {},
    ): File? =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply {
                // Only ever one pending update; stale APKs are dead weight.
                if (exists()) deleteRecursively()
                mkdirs()
            }
            val target = File(dir, "somnus-${update.version}.apk")

            val connection = (URL(update.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Somnus-Updater")
            }
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null

                val total = connection.contentLengthLong
                onProgress(if (total > 0) 0f else INDETERMINATE)

                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        var lastReported = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (total > 0) {
                                // Only on a whole percent: a state write per
                                // 64 KB would recompose hundreds of times.
                                val percent = (copied * 100 / total).toInt()
                                if (percent != lastReported) {
                                    lastReported = percent
                                    onProgress(percent / 100f)
                                }
                            }
                        }
                    }
                }
                target
            } catch (_: Exception) {
                target.delete()
                null
            } finally {
                connection.disconnect()
            }
        }

    /** True when the system will let Somnus ask to install an APK at all. */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    /** Send the user to the one settings screen that can grant it. */
    fun requestInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.updates",
            apk,
        )
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}
