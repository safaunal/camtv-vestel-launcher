package tr.vestel.glasslauncher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Hybrid Continue Watching repository for Android TV 11:
 * 1. Queries Android TV's official Watch Next channel (content://android.media.tv/watch_next_program)
 *    for real half-watched episodes/movies with poster artwork, playback progress, and deep-link intents.
 * 2. Smoothly supplements with recently launched / favorite media apps if Watch Next is empty or restricted
 *    so the 2nd-layer Continue Watching strip is always rich and immediately useful.
 */
class WatchNextRepository(
    private val context: Context,
    private val prefs: PrefsStore
) {
    private val posterCache = HashMap<String, Bitmap>()

    companion object {
        private val WATCH_NEXT_URI = Uri.parse("content://android.media.tv/watch_next_program")
    }

    fun loadItems(allApps: List<AppItem>): List<WatchNextItem> {
        val result = mutableListOf<WatchNextItem>()
        val appByPkg = allApps.associateBy { it.packageName }

        // 1. Try official Android TV Watch Next database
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
                    if (durMs > posMs && durMs > 60_000L) {
                        val remMin = ((durMs - posMs) / 60_000L).toInt().coerceAtLeast(1)
                        subParts.add("$remMin dk kaldı")
                    } else if (pct > 0) {
                        subParts.add("%$pct izlendi")
                    } else {
                        subParts.add("Kaldığın yerden devam et")
                    }

                    val matchedApp = appByPkg[pkg]
                    val appLabel = matchedApp?.label ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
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
                            isRealWatchNext = true
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            // Permission restricted or no Watch Next provider — silently fall back to hybrid recent apps
        }

        // 2. Hybrid fallback: ensure Continue Watching strip always has useful recent/favorite media shortcuts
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
                        isRealWatchNext = false
                    )
                )
            }
        }

        return result
    }

    fun loadPosterBlocking(uriStr: String?): Bitmap? {
        if (uriStr.isNullOrBlank()) return null
        posterCache[uriStr]?.let { return it }
        return try {
            val bmp = if (uriStr.startsWith("http")) {
                val conn = (URL(uriStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = true
                }
                try {
                    if (conn.responseCode == 200) {
                        BufferedInputStream(conn.inputStream).use { stream ->
                            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                            BitmapFactory.decodeStream(stream, null, opts)
                        }
                    } else null
                } finally {
                    conn.disconnect()
                }
            } else {
                context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }
            if (bmp != null) posterCache[uriStr] = bmp
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    fun launchItem(item: WatchNextItem, appRepo: AppRepository, allApps: List<AppItem>): Boolean {
        if (!item.intentUri.isNullOrBlank()) {
            try {
                val intent = Intent.parseUri(item.intentUri, Intent.URI_INTENT_SCHEME).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
