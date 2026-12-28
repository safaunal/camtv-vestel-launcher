package tr.vestel.glasslauncher

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class PrefsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("camtv_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_PINNED_LIST = "pinned_packages_csv"
        private const val KEY_CUSTOMIZED = "pins_customized"
        private const val KEY_HIDDEN_LIST = "hidden_packages_csv"
        private const val KEY_COLOR_CACHE = "app_color_cache_json"
        private const val KEY_PALETTE = "glass_palette"
        private const val KEY_DYNAMIC_BG = "dynamic_bg_intensity"
        private const val KEY_GLASS_OPACITY = "glass_opacity_mode"
        private const val KEY_AMBIENT_TIMEOUT = "ambient_timeout_mode"
        private const val KEY_BACKDROP_MODE = "backdrop_mode"
        private const val KEY_BACKDROP_INTERVAL = "backdrop_interval"
        private const val KEY_BACKDROP_CAPTION = "backdrop_caption"
        private const val KEY_RECENT_LIST = "recent_packages_csv"
        private const val KEY_WEATHER_JSON = "weather_cache_json"
        private const val KEY_MEDIA_HISTORY_JSON = "media_session_history_json"
        private const val KEY_CARD_STYLE_MODE = "card_style_mode"
    }

    fun getCardStyleMode(): CardStyleMode {
        return CardStyleMode.fromId(prefs.getString(KEY_CARD_STYLE_MODE, CardStyleMode.MINIMAL_ANTHRACITE.id))
    }

    fun saveCardStyleMode(mode: CardStyleMode) {
        prefs.edit().putString(KEY_CARD_STYLE_MODE, mode.id).apply()
    }

    // --- Recent apps ---
    fun getRecentPackages(): List<String> {
        val raw = prefs.getString(KEY_RECENT_LIST, null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun recordAppLaunch(packageName: String) {
        val list = getRecentPackages().filter { it != packageName }.toMutableList()
        list.add(0, packageName)
        prefs.edit().putString(KEY_RECENT_LIST, list.take(6).joinToString("|")).apply()
    }

    // --- Hidden apps (#8) ---
    fun getHiddenPackages(): Set<String> {
        val raw = prefs.getString(KEY_HIDDEN_LIST, null) ?: return emptySet()
        if (raw.isBlank()) return emptySet()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun hidePackage(packageName: String) {
        val set = getHiddenPackages().toMutableSet()
        set.add(packageName)
        prefs.edit().putString(KEY_HIDDEN_LIST, set.joinToString("|")).apply()
    }

    fun unhideAllPackages() {
        prefs.edit().remove(KEY_HIDDEN_LIST).apply()
    }

    // --- Accent color cache (#1 instant cold start) ---
    fun loadColorCache(): MutableMap<String, Int> {
        val map = HashMap<String, Int>()
        try {
            val raw = prefs.getString(KEY_COLOR_CACHE, null) ?: return map
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.getInt(k)
            }
        } catch (_: Throwable) {
        }
        return map
    }

    fun saveColorCache(map: Map<String, Int>) {
        try {
            val obj = JSONObject()
            for ((k, v) in map) obj.put(k, v)
            prefs.edit().putString(KEY_COLOR_CACHE, obj.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    // --- Theme, dynamic gradient, glass opacity, ambient timeout, cinema backdrop ---
    fun getDynamicBgIntensity(): DynamicBgIntensity {
        return DynamicBgIntensity.fromId(
            prefs.getString(KEY_DYNAMIC_BG, DynamicBgIntensity.SUBTLE.id)
        )
    }

    fun saveDynamicBgIntensity(intensity: DynamicBgIntensity) {
        prefs.edit().putString(KEY_DYNAMIC_BG, intensity.id).apply()
    }

    fun getGlassOpacity(): GlassOpacityMode {
        return GlassOpacityMode.fromId(
            prefs.getString(KEY_GLASS_OPACITY, GlassOpacityMode.BALANCED.id)
        )
    }

    fun saveGlassOpacity(mode: GlassOpacityMode) {
        prefs.edit().putString(KEY_GLASS_OPACITY, mode.id).apply()
    }

    fun getAmbientTimeout(): AmbientTimeout {
        return AmbientTimeout.fromId(
            prefs.getString(KEY_AMBIENT_TIMEOUT, AmbientTimeout.MIN_3.id)
        )
    }

    fun saveAmbientTimeout(timeout: AmbientTimeout) {
        prefs.edit().putString(KEY_AMBIENT_TIMEOUT, timeout.id).apply()
    }

    fun getBackdropMode(): BackdropMode {
        return BackdropMode.fromId(prefs.getString(KEY_BACKDROP_MODE, BackdropMode.CINEMA.id))
    }

    fun saveBackdropMode(mode: BackdropMode) {
        prefs.edit().putString(KEY_BACKDROP_MODE, mode.id).apply()
    }

    fun getBackdropInterval(): BackdropInterval {
        return BackdropInterval.fromId(prefs.getString(KEY_BACKDROP_INTERVAL, BackdropInterval.MIN_15.id))
    }

    fun saveBackdropInterval(interval: BackdropInterval) {
        prefs.edit().putString(KEY_BACKDROP_INTERVAL, interval.id).apply()
    }

    fun getBackdropCaption(): String = prefs.getString(KEY_BACKDROP_CAPTION, "") ?: ""

    fun saveBackdropCaption(caption: String) {
        prefs.edit().putString(KEY_BACKDROP_CAPTION, caption).apply()
    }

    fun isUiSoundEnabled(): Boolean = prefs.getBoolean("ui_sound_enabled", true)

    fun saveUiSoundEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("ui_sound_enabled", enabled).apply()
    }

    fun isPinsCustomized(): Boolean = prefs.getBoolean(KEY_CUSTOMIZED, false)

    fun getPinnedPackages(): List<String> {
        val raw = prefs.getString(KEY_PINNED_LIST, null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun savePinnedPackages(packages: List<String>) {
        prefs.edit()
            .putString(KEY_PINNED_LIST, packages.distinct().joinToString("|"))
            .putBoolean(KEY_CUSTOMIZED, true)
            .apply()
    }

    fun resetPins() {
        prefs.edit()
            .remove(KEY_PINNED_LIST)
            .putBoolean(KEY_CUSTOMIZED, false)
            .apply()
    }

    fun getPalette(): GlassPalette {
        return GlassPalette.fromId(prefs.getString(KEY_PALETTE, GlassPalette.AUTO.id))
    }

    fun savePalette(palette: GlassPalette) {
        prefs.edit().putString(KEY_PALETTE, palette.id).apply()
    }

    // --- Weather cache (current + daily + 12h hourly) ---
    fun saveWeather(data: WeatherData) {
        try {
            val obj = JSONObject()
            obj.put("city", data.city)
            obj.put("temp", data.temperatureC)
            obj.put("feels", data.feelsLikeC)
            obj.put("humidity", data.humidity)
            obj.put("wind", data.windKmh)
            obj.put("code", data.weatherCode)
            obj.put("isDay", data.isDay)
            obj.put("updatedAt", data.updatedAtMillis)

            val dArr = JSONArray()
            for (d in data.daily) {
                dArr.put(JSONObject().apply {
                    put("day", d.dayName)
                    put("code", d.weatherCode)
                    put("max", d.tempMax)
                    put("min", d.tempMin)
                    put("precip", d.precipProb)
                })
            }
            obj.put("daily", dArr)

            val hArr = JSONArray()
            for (h in data.hourly) {
                hArr.put(JSONObject().apply {
                    put("hr", h.hourLabel)
                    put("temp", h.tempC)
                    put("code", h.weatherCode)
                    put("precip", h.precipProb)
                })
            }
            obj.put("hourly", hArr)
            prefs.edit().putString(KEY_WEATHER_JSON, obj.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun loadWeather(): WeatherData? {
        return try {
            val raw = prefs.getString(KEY_WEATHER_JSON, null) ?: return null
            val obj = JSONObject(raw)
            val daily = mutableListOf<DayForecast>()
            obj.optJSONArray("daily")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val d = arr.getJSONObject(i)
                    daily.add(
                        DayForecast(
                            dayName = d.optString("day", ""),
                            weatherCode = d.optInt("code", 2),
                            tempMax = d.optInt("max", 0),
                            tempMin = d.optInt("min", 0),
                            precipProb = d.optInt("precip", 0)
                        )
                    )
                }
            }
            val hourly = mutableListOf<HourlyForecast>()
            obj.optJSONArray("hourly")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.getJSONObject(i)
                    hourly.add(
                        HourlyForecast(
                            hourLabel = h.optString("hr", ""),
                            tempC = h.optInt("temp", 12),
                            weatherCode = h.optInt("code", 2),
                            precipProb = h.optInt("precip", 0)
                        )
                    )
                }
            }
            WeatherData(
                city = obj.optString("city", "Samsun, Atakum"),
                temperatureC = obj.optInt("temp", 12),
                feelsLikeC = obj.optInt("feels", 11),
                humidity = obj.optInt("humidity", 65),
                windKmh = obj.optInt("wind", 14),
                weatherCode = obj.optInt("code", 2),
                isDay = obj.optBoolean("isDay", true),
                updatedAtMillis = obj.optLong("updatedAt", 0L),
                daily = daily,
                hourly = hourly
            )
        } catch (_: Throwable) {
            null
        }
    }

    // --- Live MediaSession watch history (v2.5.0) ---
    @Synchronized
    fun saveMediaHistoryEntry(entry: MediaSessionHistoryEntry) {
        try {
            val current = getMediaHistory().toMutableList()
            val normTitle = entry.title.trim().lowercase()
            val existing = current.firstOrNull {
                it.packageName == entry.packageName && it.title.trim().lowercase() == normTitle
            }
            // Preserve previously captured artUri/position if the new event has empty art or 0 position
            val merged = MediaSessionHistoryEntry(
                packageName = entry.packageName,
                title = entry.title.trim(),
                subtitle = entry.subtitle.ifBlank { existing?.subtitle.orEmpty() },
                artUri = entry.artUri?.takeIf { it.isNotBlank() } ?: existing?.artUri,
                mediaUri = entry.mediaUri?.takeIf { it.isNotBlank() } ?: existing?.mediaUri,
                positionMs = if (entry.positionMs > 0L) entry.positionMs else (existing?.positionMs ?: 0L),
                durationMs = if (entry.durationMs > 0L) entry.durationMs else (existing?.durationMs ?: 0L),
                updatedAtMs = entry.updatedAtMs
            )

            current.removeAll {
                it.packageName == merged.packageName && it.title.trim().lowercase() == normTitle
            }
            current.add(0, merged)

            val arr = JSONArray()
            for (item in current.take(12)) {
                arr.put(JSONObject().apply {
                    put("pkg", item.packageName)
                    put("title", item.title)
                    put("sub", item.subtitle)
                    put("art", item.artUri ?: "")
                    put("uri", item.mediaUri ?: "")
                    put("pos", item.positionMs)
                    put("dur", item.durationMs)
                    put("ts", item.updatedAtMs)
                })
            }
            prefs.edit().putString(KEY_MEDIA_HISTORY_JSON, arr.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun getMediaHistory(): List<MediaSessionHistoryEntry> {
        return try {
            val raw = prefs.getString(KEY_MEDIA_HISTORY_JSON, null) ?: return emptyList()
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val list = ArrayList<MediaSessionHistoryEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val pkg = o.optString("pkg", "")
                val title = o.optString("title", "")
                if (pkg.isBlank() || title.isBlank()) continue
                list.add(
                    MediaSessionHistoryEntry(
                        packageName = pkg,
                        title = title,
                        subtitle = o.optString("sub", ""),
                        artUri = o.optString("art", "").takeIf { it.isNotBlank() },
                        mediaUri = o.optString("uri", "").takeIf { it.isNotBlank() },
                        positionMs = o.optLong("pos", 0L),
                        durationMs = o.optLong("dur", 0L),
                        updatedAtMs = o.optLong("ts", 0L)
                    )
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun removeMediaHistoryEntry(packageName: String, title: String) {
        try {
            val normTitle = title.trim().lowercase()
            val current = getMediaHistory().toMutableList()
            val removed = current.filter {
                it.packageName == packageName && it.title.trim().lowercase() == normTitle
            }
            removed.forEach { entry ->
                val uri = entry.artUri
                if (uri != null && uri.startsWith("file://")) {
                    try {
                        java.io.File(android.net.Uri.parse(uri).path ?: "").delete()
                    } catch (_: Throwable) {
                    }
                }
            }
            current.removeAll {
                it.packageName == packageName && it.title.trim().lowercase() == normTitle
            }
            val arr = JSONArray()
            for (item in current) {
                arr.put(JSONObject().apply {
                    put("pkg", item.packageName)
                    put("title", item.title)
                    put("sub", item.subtitle)
                    put("art", item.artUri ?: "")
                    put("uri", item.mediaUri ?: "")
                    put("pos", item.positionMs)
                    put("dur", item.durationMs)
                    put("ts", item.updatedAtMs)
                })
            }
            prefs.edit().putString(KEY_MEDIA_HISTORY_JSON, arr.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun getDismissedWatchNextIds(): Set<String> {
        val raw = prefs.getString("dismissed_watch_next_ids", null) ?: return emptySet()
        if (raw.isBlank()) return emptySet()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun dismissWatchNextId(id: String) {
        val set = getDismissedWatchNextIds().toMutableSet()
        set.add(id)
        prefs.edit().putString("dismissed_watch_next_ids", set.take(40).joinToString("|")).apply()
    }

    fun clearMediaHistory() {
        prefs.edit()
            .remove(KEY_MEDIA_HISTORY_JSON)
            .remove("dismissed_watch_next_ids")
            .apply()
    }

    // --- Custom HDMI input labels (v3.0.0: HDMI 1 defaults to "Digiturk") ---
    fun getCustomInputLabel(input: TvInputItem): String {
        val raw = prefs.getString("custom_input_labels_json", null)
        if (!raw.isNullOrBlank()) {
            try {
                val obj = JSONObject(raw)
                val saved = obj.optString(input.id, "").trim()
                if (saved.isNotEmpty()) return saved
                if (input.hdmiNumber > 0) {
                    val byNum = obj.optString("hdmi_${input.hdmiNumber}", "").trim()
                    if (byNum.isNotEmpty()) return byNum
                }
            } catch (_: Throwable) {
            }
        }
        if (input.kind == TvInputKind.HDMI && input.hdmiNumber == 1) {
            return "Digiturk"
        }
        return input.label
    }

    fun saveCustomInputLabel(input: TvInputItem, customName: String?) {
        try {
            val raw = prefs.getString("custom_input_labels_json", null)
            val obj = if (!raw.isNullOrBlank()) JSONObject(raw) else JSONObject()
            val cleaned = customName?.trim().orEmpty()
            if (cleaned.isEmpty()) {
                obj.remove(input.id)
                if (input.hdmiNumber > 0) obj.remove("hdmi_${input.hdmiNumber}")
            } else {
                obj.put(input.id, cleaned)
                if (input.hdmiNumber > 0) obj.put("hdmi_${input.hdmiNumber}", cleaned)
            }
            prefs.edit().putString("custom_input_labels_json", obj.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    // --- Universal Reorder Persistence (Inputs & Apps Grid) ---
    fun getInputOrder(): List<String> {
        val raw = prefs.getString("custom_input_order_csv", null) ?: return emptyList()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun saveInputOrder(ids: List<String>) {
        prefs.edit().putString("custom_input_order_csv", ids.distinct().joinToString("|")).apply()
    }

    fun getAppGridOrder(): List<String> {
        val raw = prefs.getString("custom_app_grid_order_csv", null) ?: return emptyList()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun saveAppGridOrder(pkgs: List<String>) {
        prefs.edit().putString("custom_app_grid_order_csv", pkgs.distinct().joinToString("|")).apply()
    }

    // --- Cinema Backdrop Rich Metadata (v3.1.0) ---
    fun saveBackdropMetaJson(json: String) {
        prefs.edit().putString("cinema_backdrop_meta_json", json).apply()
    }

    fun getBackdropMetaJson(): String? = prefs.getString("cinema_backdrop_meta_json", null)

    // --- Remote Color Key Shortcuts (v3.1.0: red / green / yellow / blue) ---
    fun getColorKeyAction(colorId: String): String? {
        return prefs.getString("color_key_$colorId", null)
    }

    fun saveColorKeyAction(colorId: String, target: String) {
        prefs.edit().putString("color_key_$colorId", target).apply()
    }

    // --- Tracked TV Series Persistence (v3.2.0: Dizilerim) ---
    @Synchronized
    fun getTrackedSeries(): List<TrackedSeries> {
        return try {
            val raw = prefs.getString("tracked_series_json", null) ?: return emptyList()
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val out = mutableListOf<TrackedSeries>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val title = o.optString("title", "").trim()
                if (id.isEmpty() || title.isEmpty()) continue
                out.add(
                    TrackedSeries(
                        id = id,
                        imdbId = o.optString("imdb", ""),
                        title = title,
                        posterUrl = o.optString("poster", ""),
                        watchedSeason = o.optInt("ws", 1).coerceAtLeast(1),
                        watchedEpisode = o.optInt("we", 1).coerceAtLeast(1),
                        latestReleasedSeason = o.optInt("ls", 0).coerceAtLeast(0),
                        latestReleasedEpisode = o.optInt("le", 0).coerceAtLeast(0),
                        sourcePackage = o.optString("pkg", ""),
                        lastWatchedMs = o.optLong("wm", 0L),
                        lastCheckedMs = o.optLong("cm", 0L)
                    )
                )
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun saveTrackedSeries(list: List<TrackedSeries>) {
        try {
            val arr = JSONArray()
            for (s in list.take(40)) {
                arr.put(JSONObject().apply {
                    put("id", s.id)
                    put("imdb", s.imdbId)
                    put("title", s.title)
                    put("poster", s.posterUrl)
                    put("ws", s.watchedSeason)
                    put("we", s.watchedEpisode)
                    put("ls", s.latestReleasedSeason)
                    put("le", s.latestReleasedEpisode)
                    put("pkg", s.sourcePackage)
                    put("wm", s.lastWatchedMs)
                    put("cm", s.lastCheckedMs)
                })
            }
            prefs.edit().putString("tracked_series_json", arr.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun upsertTrackedSeries(item: TrackedSeries) {
        val current = getTrackedSeries().toMutableList()
        val normTitle = item.title.trim().lowercase()
        val idx = current.indexOfFirst {
            (item.imdbId.isNotBlank() && it.imdbId == item.imdbId) ||
                it.id == item.id ||
                it.title.trim().lowercase() == normTitle
        }
        if (idx >= 0) {
            val ex = current[idx]
            val merged = ex.copy(
                imdbId = item.imdbId.ifBlank { ex.imdbId },
                title = item.title.ifBlank { ex.title },
                posterUrl = item.posterUrl.ifBlank { ex.posterUrl },
                watchedSeason = item.watchedSeason,
                watchedEpisode = item.watchedEpisode,
                latestReleasedSeason = maxOf(item.latestReleasedSeason, ex.latestReleasedSeason),
                latestReleasedEpisode = if (item.latestReleasedSeason > ex.latestReleasedSeason) {
                    item.latestReleasedEpisode
                } else if (item.latestReleasedSeason == ex.latestReleasedSeason) {
                    maxOf(item.latestReleasedEpisode, ex.latestReleasedEpisode)
                } else {
                    ex.latestReleasedEpisode
                },
                sourcePackage = item.sourcePackage.ifBlank { ex.sourcePackage },
                lastWatchedMs = maxOf(item.lastWatchedMs, ex.lastWatchedMs),
                lastCheckedMs = maxOf(item.lastCheckedMs, ex.lastCheckedMs)
            )
            current[idx] = merged
        } else {
            current.add(0, item)
        }
        saveTrackedSeries(current)
    }

    @Synchronized
    fun removeTrackedSeries(id: String) {
        val current = getTrackedSeries().filterNot { it.id == id }
        saveTrackedSeries(current)
    }
}
