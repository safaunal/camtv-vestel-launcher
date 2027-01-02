package tr.vestel.glasslauncher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val notes: String,
    val apkUrl: String
)

/**
 * Checks GitHub Releases for newer CamTV builds, downloads the signed APK into cacheDir,
 * and hands it to Android TV's PackageInstaller (no phone / Bugjaeger required!).
 */
class UpdateManager(private val context: Context) {

    companion object {
        const val REQ_INSTALL_APK = 4101
        const val REQ_UNKNOWN_SOURCES = 4102
        private const val LATEST_API =
            "https://api.github.com/repos/safaunal/camtv-vestel-launcher/releases/latest"
        private const val RAW_BASE =
            "https://raw.githubusercontent.com/safaunal/camtv-vestel-launcher/v1.5/releases/"
    }

    fun getInstalledVersionName(): String {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            pi.versionName?.trim().orEmpty().ifEmpty { "3.1.0" }
        } catch (_: Throwable) {
            "3.1.0"
        }
    }

    /** Returns Pair(ReleaseInfo, isNewerThanInstalled). ReleaseInfo is null on network error. */
    fun checkLatestReleaseBlocking(): Pair<ReleaseInfo?, Boolean> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "CamTV-Updater/${getInstalledVersionName()}")
            }
            if (conn.responseCode != 200) return Pair(null, false)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty()) return Pair(null, false)
            val ver = tag.removePrefix("v").removePrefix("V").trim()
            val title = json.optString("name", "CamTV $tag").trim()
            val rawNotes = json.optString("body", "").trim()
            val cleanNotes = rawNotes
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("![") && !it.startsWith("### Doğrudan") && !it.startsWith("### Ekran") }
                .map { it.removePrefix("## ").removePrefix("### ").replace("**", "") }
                .take(7)
                .joinToString("\n")
            val apkUrl = "${RAW_BASE}CamTV-Vestel-Glass-$tag.apk"
            val info = ReleaseInfo(tag, ver, title, cleanNotes, apkUrl)
            Pair(info, isNewerVersion(ver, getInstalledVersionName()))
        } catch (_: Throwable) {
            Pair(null, false)
        } finally {
            conn?.disconnect()
        }
    }

    private val updatePrefs by lazy {
        context.getSharedPreferences("ohalos_updater", Context.MODE_PRIVATE)
    }

    private fun updateApkFile(): File = File(context.filesDir, ApkFileProvider.UPDATE_FILENAME)

    fun hasPendingDownloadedApk(): Boolean {
        val f = updateApkFile()
        return f.exists() && f.length() >= 100_000L
    }

    fun isPendingInstall(): Boolean = updatePrefs.getBoolean("pending_install", false)

    fun setPendingInstall(pending: Boolean) {
        updatePrefs.edit().putBoolean("pending_install", pending).commit()
    }

    fun downloadApkBlocking(apkUrl: String, onProgress: (Int) -> Unit): File? {
        var conn: HttpURLConnection? = null
        val outFile = updateApkFile()
        val tmpFile = File(context.filesDir, "${ApkFileProvider.UPDATE_FILENAME}.tmp")
        return try {
            conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 20000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "CamTV-Updater/${getInstalledVersionName()}")
            }
            if (conn.responseCode != 200) return null
            val totalLen = conn.contentLengthLong
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(tmpFile).use { fos ->
                    val buf = ByteArray(16384)
                    var downloaded = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        downloaded += n
                        if (totalLen > 0L) {
                            val pct = ((downloaded * 100L) / totalLen).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                    fos.flush()
                }
            }
            // Verify basic APK/ZIP header (PK\x03\x04) & minimum size
            if (tmpFile.length() < 100_000L) {
                tmpFile.delete()
                return null
            }
            val header = ByteArray(4)
            tmpFile.inputStream().use { it.read(header) }
            if (header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                tmpFile.delete()
                return null
            }
            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            onProgress(100)
            outFile
        } catch (_: Throwable) {
            tmpFile.delete()
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(activity: android.app.Activity? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                )
                if (activity != null) {
                    @Suppress("DEPRECATION")
                    activity.startActivityForResult(intent, REQ_UNKNOWN_SOURCES)
                } else {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
            } catch (_: Throwable) {
                try {
                    val fallback = Intent(Settings.ACTION_SECURITY_SETTINGS)
                    if (activity != null) {
                        activity.startActivity(fallback)
                    } else {
                        fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(fallback)
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * Launches the dedicated standard-mode UpdateInstallActivity so PackageInstaller receives
     * our verified Binder UID / callingPackage without singleTask HOME-launcher stripping.
     */
    fun launchInstaller(activity: android.app.Activity): Boolean {
        val apkFile = updateApkFile()
        if (!apkFile.exists() || apkFile.length() < 100_000L) return false
        return try {
            UpdateInstallActivity.start(activity)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Primary Android 10/11 install path: Official PackageInstaller.Session API.
     * Binds our verified UID & originatingUid directly in system_server via Binder and delivers
     * STATUS_PENDING_USER_ACTION straight to UpdateInstallActivity.onNewIntent via PendingIntent.getActivity.
     */
    fun commitPackageInstallerSession(activity: android.app.Activity): Boolean {
        val apkFile = updateApkFile()
        if (!apkFile.exists() || apkFile.length() < 100_000L) return false

        return try {
            val installer = context.packageManager.packageInstaller
            // Abandon any stale previous sessions from this app before starting a fresh one
            try {
                for (info in installer.mySessions) {
                    if (info.installerPackageName == context.packageName) {
                        installer.abandonSession(info.sessionId)
                    }
                }
            } catch (_: Throwable) {
            }

            val params = android.content.pm.PackageInstaller.SessionParams(
                android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(context.packageName)
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setOriginatingUid(android.os.Process.myUid())
                }
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("camtv_update.apk", 0L, apkFile.length()).use { out ->
                    apkFile.inputStream().use { input ->
                        input.copyTo(out, 16384)
                    }
                    session.fsync(out)
                }
                val callbackIntent = Intent(activity, UpdateInstallActivity::class.java).apply {
                    action = UpdateInstallActivity.ACTION_SESSION_CALLBACK
                }
                val flags = if (Build.VERSION.SDK_INT >= 31) {
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
                } else {
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT
                }
                val pending = android.app.PendingIntent.getActivity(
                    activity,
                    sessionId,
                    callbackIntent,
                    flags
                )
                session.commit(pending.intentSender)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Secondary fallback (called from standard-mode UpdateInstallActivity only if Session API fails).
     */
    @Suppress("DEPRECATION")
    fun launchInstallPackageFallback(activity: android.app.Activity): Boolean {
        val apkFile = updateApkFile()
        if (!apkFile.exists() || apkFile.length() < 100_000L) return false
        return try {
            val uri = ApkFileProvider.getUpdateUri()
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                clipData = android.content.ClipData.newRawUri("OHALOS Update", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                putExtra(Intent.EXTRA_RETURN_RESULT, true)
                putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, activity.packageName)
            }
            val resolved = activity.packageManager.queryIntentActivities(intent, 0)
            for (ri in resolved) {
                try {
                    activity.grantUriPermission(
                        ri.activityInfo.packageName,
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Throwable) {
                }
            }
            activity.startActivityForResult(intent, REQ_INSTALL_APK)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        val r = remote.split(".").mapNotNull { it.toIntOrNull() }
        val l = local.split(".").mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }
}
