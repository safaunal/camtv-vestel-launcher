package tr.vestel.glasslauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SeriesSearchHit(
    val imdbId: String,
    val title: String,
    val year: String,
    val posterUrl: String
)

data class ParsedEpisode(
    val seriesTitle: String,
    val season: Int,
    val episode: Int
)

/**
 * Automatic TV Series tracker & New Season / New Episode detector powered by keyless Cinemeta.
 * 1) Parses S02E05 / 2x05 / "2. Sezon 5. Bölüm" from live MediaSession playback
 * 2) Matches series against Cinemeta IMDb catalog & checks actual released dates of all episodes
 * 3) Surfaces "YENİ SEZON" and "YENİ BÖLÜM" alerts automatically in the Dizilerim tab
 */
class SeriesTrackerRepository(
    private val context: Context,
    private val prefs: PrefsStore
) {
    private val thumbDir = File(context.cacheDir, "series_thumbs").apply { mkdirs() }

    companion object {
        private const val SEARCH_BASE = "https://v3-cinemeta.strem.io/catalog/series/top/search="
        private const val META_BASE = "https://v3-cinemeta.strem.io/meta/series/"
        private const val SYNC_TTL_MS = 12L * 60L * 60L * 1000L // 12 hours

        private val PATTERNS = listOf(
            // S02E05, S2:E5, S02.E05, S2 E5
            Regex("(?i)\\bS(\\d{1,2})\\s*[:.\\-\\s]?\\s*E(\\d{1,3})\\b"),
            // 2x05
            Regex("(?i)\\b(\\d{1,2})x(\\d{1,3})\\b"),
            // 2. Sezon 5. Bölüm / Sezon 2 Bölüm 5
            Regex("(?i)(?:(\\d{1,2})\\.\\s*sezon|sezon\\s*(\\d{1,2}))\\s*[,:\\-·]?\\s*(?:(\\d{1,3})\\.\\s*b[oö]l[uü]m|b[oö]l[uü]m\\s*(\\d{1,3}))"),
            // Season 2 Episode 5
            Regex("(?i)season\\s*(\\d{1,2})\\s*[,:\\-·]?\\s*episode\\s*(\\d{1,3})")
        )

        fun parseSeriesEpisode(title: String, subtitle: String): ParsedEpisode? {
            val t = title.trim()
            val s = subtitle.trim()
            val combined = if (s.isNotEmpty()) "$t — $s" else t

            for (regex in PATTERNS) {
                val m = regex.find(combined) ?: continue
                val nums = m.groupValues.drop(1).filter { it.isNotBlank() }.mapNotNull { it.toIntOrNull() }
                if (nums.size >= 2) {
                    val season = nums[0].coerceIn(1, 50)
                    val ep = nums[1].coerceIn(1, 999)
                    // Extract clean series title: prefer the part before the match in title, or title itself if match was in subtitle
                    val mInTitle = regex.find(t)
                    val cleanName = if (mInTitle != null) {
                        t.substring(0, mInTitle.range.first)
                            .trim(' ', '-', ':', '·', '|', '—', '(', '[')
                            .ifBlank { s.replace(regex, "").trim(' ', '-', ':', '·', '|', '—') }
                    } else {
                        t
                    }
                    if (cleanName.length >= 2) {
                        return ParsedEpisode(cleanName, season, ep)
                    }
                }
            }
            return null
        }

        fun makeSlugId(title: String): String {
            return title.lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifEmpty { "series_${System.currentTimeMillis()}" }
        }

        /** Called automatically from MediaSessionTrackerService whenever playback updates. */
        fun recordPlaybackIfSeries(prefs: PrefsStore, pkg: String, title: String, subtitle: String) {
            val parsed = parseSeriesEpisode(title, subtitle) ?: return
            val existing = prefs.getTrackedSeries().firstOrNull {
                it.title.trim().equals(parsed.seriesTitle, ignoreCase = true) ||
                    it.id == makeSlugId(parsed.seriesTitle)
            }
            // Only advance forward if we already have a higher episode recorded, or create new entry
            val newSeason: Int
            val newEp: Int
            if (existing != null) {
                val isHigher = parsed.season > existing.watchedSeason ||
                    (parsed.season == existing.watchedSeason && parsed.episode >= existing.watchedEpisode)
                newSeason = if (isHigher) parsed.season else existing.watchedSeason
                newEp = if (isHigher) parsed.episode else existing.watchedEpisode
            } else {
                newSeason = parsed.season
                newEp = parsed.episode
            }
            prefs.upsertTrackedSeries(
                TrackedSeries(
                    id = existing?.id ?: makeSlugId(parsed.seriesTitle),
                    imdbId = existing?.imdbId.orEmpty(),
                    title = existing?.title ?: parsed.seriesTitle,
                    posterUrl = existing?.posterUrl.orEmpty(),
                    watchedSeason = newSeason,
                    watchedEpisode = newEp,
                    latestReleasedSeason = existing?.latestReleasedSeason ?: 0,
                    latestReleasedEpisode = existing?.latestReleasedEpisode ?: 0,
                    sourcePackage = pkg,
                    lastWatchedMs = System.currentTimeMillis(),
                    lastCheckedMs = existing?.lastCheckedMs ?: 0L
                )
            )
        }
    }

    fun getSortedSeries(): List<TrackedSeries> {
        return prefs.getTrackedSeries().sortedWith(
            compareByDescending<TrackedSeries> { it.hasNewSeason }
                .thenByDescending { it.hasNewEpisode }
                .thenByDescending { it.lastWatchedMs }
        )
    }

    fun searchSeriesBlocking(query: String): List<SeriesSearchHit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val url = "$SEARCH_BASE${Uri.encode(q)}.json"
        val raw = downloadBytes(url, 8000)?.toString(Charsets.UTF_8) ?: return emptyList()
        return try {
            val metas = JSONObject(raw).optJSONArray("metas") ?: return emptyList()
            val out = mutableListOf<SeriesSearchHit>()
            for (i in 0 until minOf(metas.length(), 7)) {
                val m = metas.optJSONObject(i) ?: continue
                val id = m.optString("id", "").trim()
                val name = m.optString("name", "").trim()
                val year = m.optString("releaseInfo", "").take(4).trim()
                var bg = m.optString("background", "").trim()
                if (bg.isEmpty() && id.startsWith("tt")) {
                    bg = "https://images.metahub.space/background/medium/$id/img"
                }
                if (bg.isEmpty()) bg = m.optString("poster", "").trim()
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    out.add(SeriesSearchHit(id, name, year, bg))
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** Returns Pair(latestReleasedSeason, latestReleasedEpisode) for episodes released up to today. */
    fun fetchLatestReleasedBlocking(imdbId: String): Pair<Int, Int>? {
        if (!imdbId.startsWith("tt")) return null
        val raw = downloadBytes("$META_BASE$imdbId.json", 9000)?.toString(Charsets.UTF_8) ?: return null
        return try {
            val meta = JSONObject(raw).optJSONObject("meta") ?: return null
            val videos = meta.optJSONArray("videos") ?: return null
            val nowMs = System.currentTimeMillis()
            val isoDay = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            var maxS = 0
            var maxE = 0
            for (i in 0 until videos.length()) {
                val v = videos.optJSONObject(i) ?: continue
                val season = v.optInt("season", 0)
                val episode = v.optInt("episode", 0)
                if (season <= 0 || episode <= 0) continue

                val relStr = v.optString("released", "").take(10)
                if (relStr.length == 10) {
                    val relMs = try { isoDay.parse(relStr)?.time ?: 0L } catch (_: Throwable) { 0L }
                    if (relMs > nowMs) continue // Future unaired episode
                }
                if (season > maxS || (season == maxS && episode > maxE)) {
                    maxS = season
                    maxE = episode
                }
            }
            if (maxS > 0) Pair(maxS, maxE) else null
        } catch (_: Throwable) {
            null
        }
    }

    fun syncAllUpdatesBlocking(force: Boolean = false): List<TrackedSeries> {
        val list = prefs.getTrackedSeries().toMutableList()
        if (list.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        var changed = false

        for (i in list.indices) {
            var s = list[i]
            val needsCheck = force || s.imdbId.isBlank() || (now - s.lastCheckedMs) >= SYNC_TTL_MS
            if (!needsCheck) continue

            if (s.imdbId.isBlank()) {
                val hit = searchSeriesBlocking(s.title).firstOrNull()
                if (hit != null) {
                    s = s.copy(
                        imdbId = hit.imdbId,
                        title = hit.title,
                        posterUrl = s.posterUrl.ifBlank { hit.posterUrl }
                    )
                    changed = true
                }
            }

            if (s.imdbId.isNotBlank()) {
                val latest = fetchLatestReleasedBlocking(s.imdbId)
                if (latest != null) {
                    s = s.copy(
                        latestReleasedSeason = latest.first,
                        latestReleasedEpisode = latest.second,
                        lastCheckedMs = now
                    )
                    changed = true
                } else {
                    s = s.copy(lastCheckedMs = now)
                    changed = true
                }
            }
            list[i] = s
        }

        if (changed) {
            prefs.saveTrackedSeries(list)
        }
        return getSortedSeries()
    }

    fun loadPosterBlocking(url: String, id: String): Bitmap? {
        if (url.isBlank()) return null
        val safeName = id.replace(Regex("[^a-zA-Z0-9_]"), "_") + ".jpg"
        val file = File(thumbDir, safeName)
        if (file.exists() && file.length() > 2048L) {
            try {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                if (bmp != null) return bmp
            } catch (_: Throwable) {
            }
        }
        val bytes = downloadBytes(url, 8000) ?: return null
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            var sample = 1
            while ((opts.outWidth / sample) > 640 || (opts.outHeight / sample) > 360) {
                sample *= 2
            }
            val dec = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }) ?: return null
            FileOutputStream(file).use { fos -> dec.compress(Bitmap.CompressFormat.JPEG, 82, fos) }
            dec
        } catch (_: Throwable) {
            null
        }
    }

    private fun downloadBytes(urlStr: String, timeoutMs: Int): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "CamTV/3.2 AndroidTV")
            }
            if (conn.responseCode != 200) return null
            BufferedInputStream(conn.inputStream).use { input ->
                val bos = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > 3 * 1024 * 1024) return null
                    bos.write(buf, 0, n)
                }
                bos.toByteArray()
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
