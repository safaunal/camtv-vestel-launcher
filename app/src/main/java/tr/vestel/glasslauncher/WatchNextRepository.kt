package tr.vestel.glasslauncher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * CamTV — Live MediaSession + Watch Next Continue Watching Repository:
 * 1. Priority 1: Real captured MediaSession history (YouTube, Nuvio, Netflix, Prime, Disney+,
 *    beIN Connect, Stremio, VLC, Plex...) with real artwork/banner + exact timestamp (42:15 / 1:54:00).
 * 2. Priority 2: Android TV official Watch Next channel (content://android.media.tv/watch_next_program)
 *    with automatic season/episode forwarding into Dizilerim (SeriesTrackerRepository).
 * 3. Priority 3: Hybrid recent/favorite media app shortcuts when fewer than 4 real items exist.
 *
 * Memory & 60fps design for low-RAM Android TV 11:
 * - Bounded 6 MB LruCache (by allocationByteCount) prevents unbounded bitmap heap growth.
 * - 2-pass inSampleSize downsampling (max 560x315, RGB_565) cuts poster RAM ~95% vs full 2K/4K decodes.
 * - Disk thumbnail cache (cacheDir/watch_next_thumbs, max 24 files) enables 0ms cold-start artwork.
 */
class WatchNextRepository(
    private val context: Context,
    private val prefs: PrefsStore
) {
    private val posterCache = object : LruCache<String, Bitmap>(6 * 1024) { // 6 MB cap (in KB)
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }
    private val cinemetaUrlCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val thumbDir = File(context.cacheDir, "watch_next_thumbs").apply { mkdirs() }

    companion object {
        private val WATCH_NEXT_URI = Uri.parse("content://android.media.tv/watch_next_program")
        private const val POSTER_MAX_W = 560
        private const val POSTER_MAX_H = 315
        private const val MAX_DISK_THUMBS = 24
        private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024

        fun formatClock(ms: Long): String {
            if (ms <= 0L) return "0:00"
            val totalSec = ms / 1000L
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            val s = totalSec % 60L
            return if (h > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            } else {
                String.format(Locale.US, "%d:%02d", m, s)
            }
        }

        fun formatTimeBadge(posMs: Long, durMs: Long): String? {
            if (posMs <= 0L && durMs <= 0L) return null
            return when {
                posMs > 0L && durMs > 0L -> "${formatClock(posMs)} / ${formatClock(durMs)}"
                posMs > 0L -> formatClock(posMs)
                else -> null
            }
        }

        fun formatRemaining(posMs: Long, durMs: Long): String? {
            if (durMs <= posMs || durMs < 60_000L) return null
            val remMin = ((durMs - posMs) / 60_000L).toInt().coerceAtLeast(1)
            return if (remMin >= 60) {
                val h = remMin / 60
                val m = remMin % 60
                if (m > 0) "$h sa $m dk kaldı" else "$h sa kaldı"
            } else {
                "$remMin dk kaldı"
            }
        }
    }

    fun loadItems(allApps: List<AppItem>): List<WatchNextItem> {
        val result = mutableListOf<WatchNextItem>()
        val seenKeys = HashSet<String>()
        val appByPkg = allApps.associateBy { it.packageName }

        // 1. Priority 1: Live captured MediaSession watch history (works across YouTube, Nuvio, etc.)
        val mediaHistory = prefs.getMediaHistory()
        for (entry in mediaHistory) {
            if (result.size >= 8) break
            if (isExcludedFromWatchNext(entry.packageName, entry.title)) continue
            val dedupKey = "${entry.packageName}|${entry.title.trim().lowercase()}"
            if (!seenKeys.add(dedupKey)) continue

            val matchedApp = appByPkg[entry.packageName]
            val appLabel = matchedApp?.label ?: prettifyPackage(entry.packageName)
            val accent = matchedApp?.accentColor ?: GlassTheme.ACCENT_AZURE

            val pct = if (entry.durationMs > 0L && entry.positionMs > 0L) {
                ((entry.positionMs * 100L) / entry.durationMs).toInt().coerceIn(3, 98)
            } else 0

            val timeBadge = formatTimeBadge(entry.positionMs, entry.durationMs)
            val subParts = mutableListOf<String>()
            if (entry.subtitle.isNotBlank() && !entry.subtitle.equals(entry.title, ignoreCase = true)) {
                subParts.add(entry.subtitle)
            }
            val rem = formatRemaining(entry.positionMs, entry.durationMs)
            if (rem != null) {
                subParts.add(rem)
            } else if (pct > 0) {
                subParts.add("%$pct izlendi")
            } else {
                subParts.add("Kaldığın yerden devam et")
            }

            // Use captured artwork, or smart Cinemeta backdrop fallback if artwork was hidden (e.g. Netflix)
            val poster = entry.artUri?.takeIf { it.isNotBlank() } ?: "cinemeta://${entry.title}"

            result.add(
                WatchNextItem(
                    id = "ms_${entry.packageName}_${entry.title.hashCode()}",
                    title = entry.title,
                    subtitle = subParts.joinToString(" · "),
                    appLabel = appLabel,
                    packageName = entry.packageName,
                    posterUri = poster,
                    intentUri = entry.mediaUri,
                    progressPct = pct,
                    accentColor = accent,
                    isRealWatchNext = true,
                    timeBadge = timeBadge
                )
            )
        }

        // 2. Priority 2: Official Android TV Watch Next database (schema-safe fallback if any column differs on Vestel TV 11)
        try {
            val cursor = try {
                context.contentResolver.query(
                    WATCH_NEXT_URI,
                    null,
                    null,
                    null,
                    "last_engagement_time_utc_millis DESC"
                )
            } catch (_: Throwable) {
                context.contentResolver.query(WATCH_NEXT_URI, null, null, null, null)
            }
            cursor?.use { c ->
                val idxId = c.getColumnIndex("_id")
                val idxPkg = c.getColumnIndex("package_name")
                val idxTitle = c.getColumnIndex("title")
                val idxEpTitle = c.getColumnIndex("episode_title")
                val idxSeason = c.getColumnIndex("season_display_number")
                val idxEp = c.getColumnIndex("episode_display_number")
                val idxPoster = c.getColumnIndex("poster_art_uri")
                val idxThumb = c.getColumnIndex("thumbnail_uri")
                val idxIntent = c.getColumnIndex("intent_uri")
                val idxPos = c.getColumnIndex("last_playback_position_millis")
                val idxDur = c.getColumnIndex("duration_millis")

                while (c.moveToNext() && result.size < 8) {
                    val pkg = if (idxPkg >= 0) c.getString(idxPkg).orEmpty() else ""
                    val title = if (idxTitle >= 0) c.getString(idxTitle).orEmpty().trim() else ""
                    if (title.isEmpty() || isExcludedFromWatchNext(pkg, title)) continue

                    val dedupKey = "$pkg|${title.lowercase()}"
                    if (!seenKeys.add(dedupKey)) continue

                    val epTitle = if (idxEpTitle >= 0) c.getString(idxEpTitle).orEmpty().trim() else ""
                    val season = if (idxSeason >= 0) c.getString(idxSeason).orEmpty().trim() else ""
                    val ep = if (idxEp >= 0) c.getString(idxEp).orEmpty().trim() else ""
                    val posterRaw = if (idxPoster >= 0) c.getString(idxPoster) else null
                    val thumbRaw = if (idxThumb >= 0) c.getString(idxThumb) else null
                    val poster = posterRaw?.takeIf { it.isNotBlank() }
                        ?: thumbRaw?.takeIf { it.isNotBlank() }
                        ?: "cinemeta://$title"
                    val intentUri = if (idxIntent >= 0) c.getString(idxIntent) else null
                    val posMs = if (idxPos >= 0) c.getLong(idxPos) else 0L
                    val durMs = if (idxDur >= 0) c.getLong(idxDur) else 0L

                    // Automatically sync Watch Next series episodes (Netflix/Prime/Disney+) into Dizilerim
                    if (season.isNotEmpty() && ep.isNotEmpty()) {
                        SeriesTrackerRepository.recordPlaybackIfSeries(prefs, pkg, title, "S${season}E${ep}")
                    } else if (epTitle.isNotEmpty()) {
                        SeriesTrackerRepository.recordPlaybackIfSeries(prefs, pkg, title, epTitle)
                    }

                    val pct = if (durMs > 0L && posMs > 0L) {
                        ((posMs * 100L) / durMs).toInt().coerceIn(4, 96)
                    } else 0

                    val subParts = mutableListOf<String>()
                    if (season.isNotEmpty() && ep.isNotEmpty()) {
                        subParts.add("S$season · B$ep")
                    } else if (epTitle.isNotEmpty() && epTitle != title) {
                        subParts.add(epTitle)
                    }
                    val rem = formatRemaining(posMs, durMs)
                    if (rem != null) {
                        subParts.add(rem)
                    } else if (pct > 0) {
                        subParts.add("%$pct izlendi")
                    } else {
                        subParts.add("Kaldığın yerden devam et")
                    }

                    val matchedApp = appByPkg[pkg]
                    val appLabel = matchedApp?.label ?: prettifyPackage(pkg)
                    val accent = matchedApp?.accentColor ?: GlassTheme.ACCENT_AZURE

                    result.add(
                        WatchNextItem(
                            id = if (idxId >= 0) c.getString(idxId) else title,
                            title = title,
                            subtitle = subParts.joinToString(" · "),
                            appLabel = appLabel,
                            packageName = pkg,
                            posterUri = poster,
                            intentUri = intentUri,
                            progressPct = pct,
                            accentColor = accent,
                            isRealWatchNext = true,
                            timeBadge = formatTimeBadge(posMs, durMs)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }

        // 3. Hybrid fallback: ONLY real media/streaming apps (NEVER Settings/Ayarlar or system utilities!)
        if (result.size < 4) {
            val seenPkgs = result.map { it.packageName }.toMutableSet()
            val recentPkgs = prefs.getRecentPackages()
            val candidates = mutableListOf<AppItem>()
            recentPkgs.forEach { pkg ->
                appByPkg[pkg]?.takeIf { isMediaAppForWatchNext(it) }?.let { candidates.add(it) }
            }
            allApps.filter { isMediaAppForWatchNext(it) }.forEach { candidates.add(it) }

            for (app in candidates) {
                if (result.size >= 6) break
                if (seenPkgs.contains(app.packageName)) continue
                seenPkgs.add(app.packageName)
                val isRecent = recentPkgs.contains(app.packageName)
                result.add(
                    WatchNextItem(
                        id = "app_${app.packageName}",
                        title = app.label,
                        subtitle = if (isRecent) "Son açılan · Devam et" else "Kaldığın yerden devam et",
                        appLabel = app.label,
                        packageName = app.packageName,
                        posterUri = null,
                        intentUri = null,
                        progressPct = 0,
                        accentColor = app.accentColor,
                        isRealWatchNext = false,
                        timeBadge = null
                    )
                )
            }
        }

        val dismissed = prefs.getDismissedWatchNextIds()
        return if (dismissed.isEmpty()) result else result.filterNot { dismissed.contains(it.id) }
    }

    private fun isExcludedFromWatchNext(pkg: String, label: String): Boolean {
        val k = "${pkg.lowercase()} ${label.lowercase()}"
        return k.contains("settings") || k.contains("ayarlar") ||
            k.contains("glasslauncher") || k.contains("launcher") ||
            k.contains("vending") || k.contains("play store") ||
            k.contains("packageinstaller") || k.contains("documentsui") ||
            k.contains("filemanager") || k.contains("file commander") ||
            k.contains("explorer") || k.contains("bugjaeger") ||
            k.contains("downloader") || k.contains("systemui") ||
            k.contains("setupwraith") || k.contains("tvsettings")
    }

    private fun isMediaAppForWatchNext(app: AppItem): Boolean {
        if (isExcludedFromWatchNext(app.packageName, app.label)) return false
        val k = "${app.packageName.lowercase()} ${app.label.lowercase()}"
        return k.contains("youtube") || k.contains("smartube") || k.contains("netflix") ||
            k.contains("nuvio") || k.contains("prime") || k.contains("amazon") ||
            k.contains("disney") || k.contains("bein") || k.contains("digiturk") ||
            k.contains("tod") || k.contains("exxen") || k.contains("gain") ||
            k.contains("blutv") || k.contains("tabii") || k.contains("tivibu") ||
            k.contains("tvplus") || k.contains("mubi") || k.contains("appletv") ||
            k.contains("stremio") || k.contains("cloudstream") || k.contains("plex") ||
            k.contains("kodi") || k.contains("jellyfin") || k.contains("emby") ||
            k.contains("vlc") || k.contains("twitch") || k.contains("spotify") ||
            k.contains("iptv") || k.contains("tivimate") || k.contains("ssport") ||
            k.contains("trt") || k.contains("puhu") || k.contains("max") || k.contains("hbo")
    }

    private fun prettifyPackage(pkg: String): String {
        val low = pkg.lowercase()
        return when {
            low.contains("youtube") -> "YouTube"
            low.contains("netflix") -> "Netflix"
            low.contains("nuvio") -> "Nuvio"
            low.contains("bein") -> "beIN Connect"
            low.contains("prime") || low.contains("amazon") -> "Prime Video"
            low.contains("disney") -> "Disney+"
            low.contains("stremio") -> "Stremio"
            low.contains("spotify") -> "Spotify"
            low.contains("vlc") -> "VLC"
            else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    fun loadPosterBlocking(uriStr: String?): Bitmap? {
        if (uriStr.isNullOrBlank()) return null
        posterCache.get(uriStr)?.let { if (!it.isRecycled) return it }

        // 0ms Disk thumbnail cache hit for remote / cinemeta artwork
        val isRemote = uriStr.startsWith("http://") || uriStr.startsWith("https://") || uriStr.startsWith("cinemeta://")
        val diskFile = if (isRemote) File(thumbDir, "wn_${uriStr.hashCode().toUInt().toString(16)}.jpg") else null
        if (diskFile != null && diskFile.exists() && diskFile.length() > 1024L) {
            decodeSampledFile(diskFile, POSTER_MAX_W, POSTER_MAX_H)?.let { cached ->
                posterCache.put(uriStr, cached)
                return cached
            }
        }

        return try {
            val bmp = when {
                uriStr.startsWith("file://") -> {
                    val f = File(Uri.parse(uriStr).path ?: "")
                    if (f.exists()) decodeSampledFile(f, POSTER_MAX_W, POSTER_MAX_H) else null
                }
                uriStr.startsWith("cinemeta://") -> {
                    val title = uriStr.removePrefix("cinemeta://").trim()
                    val resolvedUrl = resolveCinemetaArtUrl(title)
                    if (resolvedUrl != null) downloadSampledBitmap(resolvedUrl) else null
                }
                uriStr.startsWith("http://") || uriStr.startsWith("https://") -> {
                    downloadSampledBitmap(uriStr)
                }
                else -> {
                    val bytes = context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { readCappedBytes(it) }
                    if (bytes != null) decodeSampledBytes(bytes, POSTER_MAX_W, POSTER_MAX_H) else null
                }
            }
            if (bmp != null) {
                posterCache.put(uriStr, bmp)
                if (diskFile != null) saveThumbToDisk(diskFile, bmp)
            }
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    private fun downloadSampledBitmap(urlStr: String): Bitmap? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "CamTV/3.2 AndroidTV")
        }
        return try {
            if (conn.responseCode == 200) {
                val bytes = BufferedInputStream(conn.inputStream).use { readCappedBytes(it) } ?: return null
                decodeSampledBytes(bytes, POSTER_MAX_W, POSTER_MAX_H)
            } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun readCappedBytes(input: java.io.InputStream): ByteArray? {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_DOWNLOAD_BYTES) return null
            bos.write(buf, 0, n)
        }
        return bos.toByteArray()
    }

    private fun computeInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var sample = 1
        while ((srcW / sample) > reqW * 2 || (srcH / sample) > reqH * 2) {
            sample *= 2
        }
        return sample
    }

    private fun decodeSampledBytes(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeSampledFile(file: File, reqW: Int, reqH: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun saveThumbToDisk(file: File, bmp: Bitmap) {
        val tmp = File(thumbDir, "${file.name}.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos)
            }
            if (!tmp.renameTo(file)) {
                tmp.delete()
            }
            val files = thumbDir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: return
            if (files.size > MAX_DISK_THUMBS) {
                files.sortedBy { it.lastModified() }
                    .take(files.size - MAX_DISK_THUMBS)
                    .forEach { it.delete() }
            }
        } catch (_: Throwable) {
            try { tmp.delete() } catch (_: Throwable) {}
        }
    }

    /** Keyless Cinemeta lookup to match 16:9 cinema artwork if an app hides its poster (e.g. Netflix). */
    private fun resolveCinemetaArtUrl(title: String): String? {
        if (title.length < 2) return null
        cinemetaUrlCache[title]?.let { return it.ifBlank { null } }
        val clean = title.replace(Regex("\\s*\\(.*?\\)"), "").trim()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val endpoints = listOf(
            "https://v3-cinemeta.strem.io/catalog/movie/top/search=$encoded.json",
            "https://v3-cinemeta.strem.io/catalog/series/top/search=$encoded.json"
        )
        for (ep in endpoints) {
            try {
                val conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                }
                val body = try {
                    if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
                } finally {
                    conn.disconnect()
                }
                if (body != null) {
                    val metas = JSONObject(body).optJSONArray("metas")
                    if (metas != null && metas.length() > 0) {
                        val first = metas.getJSONObject(0)
                        val art = first.optString("background", "").ifBlank { first.optString("poster", "") }
                        if (art.startsWith("http")) {
                            cinemetaUrlCache[title] = art
                            return art
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        cinemetaUrlCache[title] = ""
        return null
    }

    fun launchItem(item: WatchNextItem, appRepo: AppRepository, allApps: List<AppItem>): Boolean {
        if (!item.intentUri.isNullOrBlank()) {
            try {
                val intent = if (item.intentUri.startsWith("http://") || item.intentUri.startsWith("https://")) {
                    Intent(Intent.ACTION_VIEW, Uri.parse(item.intentUri)).apply {
                        if (item.packageName.isNotBlank()) setPackage(item.packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                } else {
                    Intent.parseUri(item.intentUri, Intent.URI_INTENT_SCHEME).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(intent)
                if (item.packageName.isNotBlank()) prefs.recordAppLaunch(item.packageName)
                return true
            } catch (_: Throwable) {
            }
        }
        val app = allApps.firstOrNull { it.packageName == item.packageName }
        if (app != null && appRepo.launchApp(app)) {
            prefs.recordAppLaunch(app.packageName)
            return true
        }
        return false
    }
}
