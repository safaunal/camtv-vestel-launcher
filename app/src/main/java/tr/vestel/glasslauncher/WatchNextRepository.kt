package tr.vestel.glasslauncher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * CamTV v2.5.0 — Live MediaSession + Watch Next Continue Watching Repository:
 * 1. Priority 1: Real captured MediaSession history (YouTube, Nuvio, Netflix, Prime, Disney+,
 *    beIN Connect, Stremio, VLC, Plex...) with real artwork/banner + exact timestamp (42:15 / 1:54:00).
 * 2. Priority 2: Android TV official Watch Next channel (content://android.media.tv/watch_next_program).
 * 3. Priority 3: Hybrid recent/favorite media app shortcuts when fewer than 4 real items exist.
 */
class WatchNextRepository(
    private val context: Context,
    private val prefs: PrefsStore
) {
    private val posterCache = HashMap<String, Bitmap>()
    private val cinemetaUrlCache = HashMap<String, String>()

    companion object {
        private val WATCH_NEXT_URI = Uri.parse("content://android.media.tv/watch_next_program")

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

        // 2. Priority 2: Official Android TV Watch Next database (if permitted)
        try {
            val projection = arrayOf(
                "_id",
                "package_name",
                "title",
                "episode_title",
                "season_display_number",
                "episode_display_number",
                "poster_art_uri",
                "intent_uri",
                "last_playback_position_millis",
                "duration_millis"
            )
            context.contentResolver.query(
                WATCH_NEXT_URI,
                projection,
                null,
                null,
                "last_engagement_time_utc_millis DESC"
            )?.use { c ->
                val idxId = c.getColumnIndex("_id")
                val idxPkg = c.getColumnIndex("package_name")
                val idxTitle = c.getColumnIndex("title")
                val idxEpTitle = c.getColumnIndex("episode_title")
                val idxSeason = c.getColumnIndex("season_display_number")
                val idxEp = c.getColumnIndex("episode_display_number")
                val idxPoster = c.getColumnIndex("poster_art_uri")
                val idxIntent = c.getColumnIndex("intent_uri")
                val idxPos = c.getColumnIndex("last_playback_position_millis")
                val idxDur = c.getColumnIndex("duration_millis")

                while (c.moveToNext() && result.size < 8) {
                    val pkg = if (idxPkg >= 0) c.getString(idxPkg).orEmpty() else ""
                    val title = if (idxTitle >= 0) c.getString(idxTitle).orEmpty().trim() else ""
                    if (title.isEmpty()) continue

                    val dedupKey = "$pkg|${title.lowercase()}"
                    if (!seenKeys.add(dedupKey)) continue

                    val epTitle = if (idxEpTitle >= 0) c.getString(idxEpTitle).orEmpty().trim() else ""
                    val season = if (idxSeason >= 0) c.getString(idxSeason).orEmpty().trim() else ""
                    val ep = if (idxEp >= 0) c.getString(idxEp).orEmpty().trim() else ""
                    val poster = if (idxPoster >= 0) c.getString(idxPoster) else null
                    val intentUri = if (idxIntent >= 0) c.getString(idxIntent) else null
                    val posMs = if (idxPos >= 0) c.getLong(idxPos) else 0L
                    val durMs = if (idxDur >= 0) c.getLong(idxDur) else 0L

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

        // 3. Hybrid fallback: ensure Continue Watching strip always has useful recent/favorite media shortcuts
        if (result.size < 4) {
            val seenPkgs = result.map { it.packageName }.toMutableSet()
            val recentPkgs = prefs.getRecentPackages()
            val candidates = mutableListOf<AppItem>()
            recentPkgs.forEach { pkg -> appByPkg[pkg]?.let { candidates.add(it) } }
            allApps.filter { app ->
                val k = (app.packageName + " " + app.label).lowercase()
                k.contains("nuvio") || k.contains("youtube") || k.contains("bein") ||
                    k.contains("netflix") || k.contains("prime") || k.contains("disney") ||
                    k.contains("stremio") || k.contains("cloudstream")
            }.forEach { candidates.add(it) }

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
        posterCache[uriStr]?.let { return it }
        return try {
            val bmp = when {
                uriStr.startsWith("file://") -> {
                    val f = File(Uri.parse(uriStr).path ?: "")
                    if (f.exists()) {
                        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                        BitmapFactory.decodeFile(f.absolutePath, opts)
                    } else null
                }
                uriStr.startsWith("cinemeta://") -> {
                    val title = uriStr.removePrefix("cinemeta://").trim()
                    val resolvedUrl = resolveCinemetaArtUrl(title)
                    if (resolvedUrl != null) downloadBitmap(resolvedUrl) else null
                }
                uriStr.startsWith("http://") || uriStr.startsWith("https://") -> {
                    downloadBitmap(uriStr)
                }
                else -> {
                    context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }
            }
            if (bmp != null) posterCache[uriStr] = bmp
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    private fun downloadBitmap(urlStr: String): Bitmap? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            instanceFollowRedirects = true
        }
        return try {
            if (conn.responseCode == 200) {
                BufferedInputStream(conn.inputStream).use { stream ->
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            } else null
        } finally {
            conn.disconnect()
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
