package tr.vestel.glasslauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches live trending Movie & Series 16:9 widescreen cinema backdrops from Stremio's
 * public, keyless Cinemeta catalog (v3-cinemeta.strem.io) and caches the current frame
 * locally so TV cold-start displays it in 0ms.
 */
class CinemaBackdropRepository(
    private val context: Context,
    private val prefs: PrefsStore
) {
    private val cacheFile = File(context.filesDir, "cinema_backdrop.jpg")
    private var catalogPool: MutableList<CinemaBackdropItem> = mutableListOf()
    private var cursor: Int = 0

    companion object {
        private const val MOVIES_URL = "https://v3-cinemeta.strem.io/catalog/movie/top.json"
        private const val SERIES_URL = "https://v3-cinemeta.strem.io/catalog/series/top.json"
    }

    fun loadCachedBackdrop(): Pair<Bitmap, String>? {
        return try {
            if (!cacheFile.exists() || cacheFile.length() < 4096L) return null
            val bmp = decodeScaledBitmap(cacheFile.readBytes(), 1280, 720) ?: return null
            Pair(bmp, prefs.getBackdropCaption())
        } catch (_: Throwable) {
            null
        }
    }

    fun getCurrentCinemaItem(): CinemaBackdropItem? {
        val raw = prefs.getBackdropMetaJson() ?: return null
        return try {
            val o = JSONObject(raw)
            val title = o.optString("title", "").trim()
            if (title.isEmpty()) return null
            CinemaBackdropItem(
                id = o.optString("id", ""),
                title = title,
                year = o.optString("year", ""),
                imageUrl = o.optString("img", ""),
                imdbRating = o.optString("rating", ""),
                runtime = o.optString("runtime", ""),
                genres = o.optString("genres", ""),
                description = o.optString("desc", ""),
                kindLabel = o.optString("kind", "Film")
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun fetchNextBackdropBlocking(): Pair<Bitmap, String>? {
        if (catalogPool.isEmpty()) {
            refreshCatalogPoolBlocking()
        }
        if (catalogPool.isEmpty()) return null

        // Try up to 4 candidates in case a single backdrop image is missing
        repeat(4) {
            if (cursor >= catalogPool.size) {
                catalogPool.shuffle()
                cursor = 0
            }
            val item = catalogPool[cursor++]
            val bytes = downloadBytes(item.imageUrl, 9000)
            if (bytes != null && bytes.size > 8192) {
                val bmp = decodeScaledBitmap(bytes, 1280, 720)
                if (bmp != null && bmp.width >= 600 && bmp.height >= 320) {
                    val caption = if (item.year.isNotBlank()) "${item.title} (${item.year})" else item.title
                    saveToCache(bmp, caption, item)
                    return Pair(bmp, caption)
                }
            }
        }
        return null
    }

    private fun refreshCatalogPoolBlocking() {
        val merged = mutableListOf<CinemaBackdropItem>()
        fetchCatalogEndpoint(MOVIES_URL, "Film", merged)
        fetchCatalogEndpoint(SERIES_URL, "Dizi", merged)
        if (merged.isNotEmpty()) {
            merged.shuffle()
            catalogPool = merged
            cursor = 0
        }
    }

    private fun fetchCatalogEndpoint(endpoint: String, kindLabel: String, out: MutableList<CinemaBackdropItem>) {
        try {
            val raw = downloadBytes(endpoint, 7000)?.toString(Charsets.UTF_8) ?: return
            val root = JSONObject(raw)
            val metas = root.optJSONArray("metas") ?: return
            val limit = minOf(metas.length(), 22)
            for (i in 0 until limit) {
                val m = metas.optJSONObject(i) ?: continue
                val id = m.optString("id", "").trim()
                val title = m.optString("name", "").trim()
                val year = m.optString("releaseInfo", "").take(4).trim()
                val rating = m.optString("imdbRating", "").trim()
                val runtime = m.optString("runtime", "").trim()
                val desc = m.optString("description", "").trim()
                val genresList = mutableListOf<String>()
                m.optJSONArray("genres")?.let { gArr ->
                    for (gi in 0 until minOf(gArr.length(), 3)) {
                        val g = gArr.optString(gi, "").trim()
                        if (g.isNotEmpty()) genresList.add(g)
                    }
                }
                var bg = m.optString("background", "").trim()
                if (bg.isEmpty() && id.startsWith("tt")) {
                    bg = "https://images.metahub.space/background/medium/$id/img"
                }
                if (title.isNotEmpty() && bg.startsWith("http")) {
                    out.add(
                        CinemaBackdropItem(
                            id = id,
                            title = title,
                            year = year,
                            imageUrl = bg,
                            imdbRating = rating,
                            runtime = runtime,
                            genres = genresList.joinToString(" · "),
                            description = desc,
                            kindLabel = kindLabel
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun downloadBytes(urlStr: String, timeoutMs: Int): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "CamTV/3.1 AndroidTV")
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
                    if (total > 4 * 1024 * 1024) return null // 4MB safety cap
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

    private fun decodeScaledBitmap(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            var sample = 1
            while ((opts.outWidth / sample) > reqW * 2 || (opts.outHeight / sample) > reqH * 2) {
                sample *= 2
            }
            val decOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565 // Half the RAM on Android TV!
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decOpts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun saveToCache(bmp: Bitmap, caption: String, item: CinemaBackdropItem) {
        try {
            FileOutputStream(cacheFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 84, fos)
            }
            prefs.saveBackdropCaption(caption)
            val meta = JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("year", item.year)
                put("img", item.imageUrl)
                put("rating", item.imdbRating)
                put("runtime", item.runtime)
                put("genres", item.genres)
                put("desc", item.description)
                put("kind", item.kindLabel)
            }
            prefs.saveBackdropMetaJson(meta.toString())
        } catch (_: Throwable) {
        }
    }
}
