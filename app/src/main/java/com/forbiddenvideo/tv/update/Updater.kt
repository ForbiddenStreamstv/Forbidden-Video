package com.forbiddenvideo.tv.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.forbiddenvideo.tv.BuildConfig
import com.forbiddenvideo.tv.data.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

@Serializable
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String = "",
    val notes: String = "",
    val apkUrl: String = DEFAULT_APK_URL,
)

const val UPDATE_INFO_URL = "https://github.com/ForbiddenStreamstv/Forbidden-Video/releases/latest/download/version.json"
const val DEFAULT_APK_URL = "https://github.com/ForbiddenStreamstv/Forbidden-Video/releases/latest/download/ForbiddenVideo.apk"

/**
 * In-app updates from the GitHub release: every new build publishes version.json next to the APK.
 * If its versionCode is higher than this app's, we download the APK and hand it to Android's installer.
 */
class Updater(private val context: Context, private val http: OkHttpClient) {

    /** The newer build, or null when this one is up to date (or GitHub can't be reached). */
    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(UPDATE_INFO_URL).header("Cache-Control", "no-cache").build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                AppJson.decodeFromString(UpdateInfo.serializer(), r.body?.string().orEmpty())
            }
        }.getOrNull()?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
    }

    suspend fun download(info: UpdateInfo, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "ForbiddenVideo.apk")
        http.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Download failed (HTTP ${r.code})")
            val body = r.body ?: throw IOException("Empty download")
            val total = body.contentLength()
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                }
            }
        }
        file
    }

    /** True when Android still needs the user to allow this app to install updates. */
    fun needsInstallPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Opens Android's installer for the downloaded APK. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
