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
        private const val KEY_PALETTE = "glass_palette"
        private const val KEY_DYNAMIC_BG = "dynamic_bg_intensity"
        private const val KEY_RECENT_LIST = "recent_packages_csv"
        private const val KEY_WEATHER_JSON = "weather_cache_json"
    }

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

    fun getDynamicBgIntensity(): DynamicBgIntensity {
        return DynamicBgIntensity.fromId(
            prefs.getString(KEY_DYNAMIC_BG, DynamicBgIntensity.BALANCED.id)
        )
    }

    fun saveDynamicBgIntensity(intensity: DynamicBgIntensity) {
        prefs.edit().putString(KEY_DYNAMIC_BG, intensity.id).apply()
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
            val arr = JSONArray()
            for (d in data.daily) {
                val dObj = JSONObject()
                dObj.put("day", d.dayName)
                dObj.put("code", d.weatherCode)
                dObj.put("max", d.tempMax)
                dObj.put("min", d.tempMin)
                dObj.put("precip", d.precipProb)
                arr.put(dObj)
            }
            obj.put("daily", arr)
            prefs.edit().putString(KEY_WEATHER_JSON, obj.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun loadWeather(): WeatherData? {
        return try {
            val raw = prefs.getString(KEY_WEATHER_JSON, null) ?: return null
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("daily")
            val daily = mutableListOf<DayForecast>()
            if (arr != null) {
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
            WeatherData(
                city = obj.optString("city", "Samsun, Atakum"),
                temperatureC = obj.optInt("temp", 12),
                feelsLikeC = obj.optInt("feels", 11),
                humidity = obj.optInt("humidity", 65),
                windKmh = obj.optInt("wind", 14),
                weatherCode = obj.optInt("code", 2),
                isDay = obj.optBoolean("isDay", true),
                updatedAtMillis = obj.optLong("updatedAt", 0L),
                daily = daily
            )
        } catch (_: Throwable) {
            null
        }
    }
}
