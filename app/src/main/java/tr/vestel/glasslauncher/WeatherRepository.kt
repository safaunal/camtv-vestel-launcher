package tr.vestel.glasslauncher

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Fetches live current, 12-hour hourly (with rain probability alert), and 4-day daily weather
 * for Samsun, Atakum (41.3315°N, 36.2712°E) via Open-Meteo (free, no API key).
 */
class WeatherRepository(private val prefs: PrefsStore) {

    companion object {
        const val CITY_LABEL = "Samsun, Atakum"
        private const val API_URL =
            "https://api.open-meteo.com/v1/forecast" +
                "?latitude=41.3315&longitude=36.2712" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,weather_code,wind_speed_10m" +
                "&hourly=temperature_2m,precipitation_probability,weather_code" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=Europe%2FIstanbul&forecast_days=4&forecast_hours=12"

        fun describeCode(code: Int): String {
            return when (code) {
                0 -> "Açık"
                1 -> "Az Bulutlu"
                2 -> "Parçalı Bulutlu"
                3 -> "Çok Bulutlu"
                45, 48 -> "Sisli"
                51, 53, 55 -> "Çiseleme"
                56, 57 -> "Dondurucu Çise"
                61 -> "Hafif Yağmur"
                63 -> "Yağmurlu"
                65 -> "Kuvvetli Yağmur"
                66, 67 -> "Dondurucu Yağmur"
                71 -> "Hafif Kar"
                73 -> "Kar Yağışlı"
                75 -> "Yoğun Kar"
                77 -> "Kar Tanesi"
                80, 81 -> "Sağanak Yağış"
                82 -> "Şiddetli Sağanak"
                85, 86 -> "Kar Sağanağı"
                95 -> "Gök Gürültülü"
                96, 99 -> "Fırtına ve Dolu"
                else -> "Değişken"
            }
        }
    }

    fun getCached(): WeatherData? = prefs.loadWeather()

    fun fetchFreshBlocking(): WeatherData? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(API_URL)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val json = JSONObject(body)
            val current = json.getJSONObject("current")
            val temp = current.optDouble("temperature_2m", 12.0).roundToInt()
            val feels = current.optDouble("apparent_temperature", temp.toDouble()).roundToInt()
            val humidity = current.optInt("relative_humidity_2m", 65)
            val wind = current.optDouble("wind_speed_10m", 10.0).roundToInt()
            val code = current.optInt("weather_code", 2)
            val isDay = current.optInt("is_day", 1) == 1

            // Parse 12-hour hourly forecast
            val hourlyList = mutableListOf<HourlyForecast>()
            val hourlyObj = json.optJSONObject("hourly")
            if (hourlyObj != null) {
                val times = hourlyObj.optJSONArray("time")
                val temps = hourlyObj.optJSONArray("temperature_2m")
                val precips = hourlyObj.optJSONArray("precipitation_probability")
                val codes = hourlyObj.optJSONArray("weather_code")
                val count = times?.length() ?: 0
                for (i in 0 until minOf(count, 12)) {
                    val rawTime = times?.optString(i, "") ?: ""
                    val hourPart = rawTime.substringAfter("T", rawTime).take(5)
                    hourlyList.add(
                        HourlyForecast(
                            hourLabel = if (i == 0) "Şimdi" else hourPart,
                            tempC = (temps?.optDouble(i, temp.toDouble()) ?: temp.toDouble()).roundToInt(),
                            weatherCode = codes?.optInt(i, code) ?: code,
                            precipProb = precips?.optInt(i, 0) ?: 0
                        )
                    )
                }
            }

            // Parse 4-day daily forecast
            val dailyList = mutableListOf<DayForecast>()
            val dailyObj = json.optJSONObject("daily")
            if (dailyObj != null) {
                val dates = dailyObj.optJSONArray("time")
                val codes = dailyObj.optJSONArray("weather_code")
                val maxs = dailyObj.optJSONArray("temperature_2m_max")
                val mins = dailyObj.optJSONArray("temperature_2m_min")
                val precips = dailyObj.optJSONArray("precipitation_probability_max")
                val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val outFmt = SimpleDateFormat("EEE", Locale("tr", "TR"))
                val count = dates?.length() ?: 0
                for (i in 0 until minOf(count, 4)) {
                    val label = when (i) {
                        0 -> "Bugün"
                        1 -> "Yarın"
                        else -> try {
                            val d = inFmt.parse(dates!!.getString(i))
                            if (d != null) outFmt.format(d).replaceFirstChar { it.uppercase(Locale("tr", "TR")) } else ""
                        } catch (_: Throwable) {
                            ""
                        }
                    }
                    dailyList.add(
                        DayForecast(
                            dayName = label,
                            weatherCode = codes?.optInt(i, 2) ?: 2,
                            tempMax = (maxs?.optDouble(i, 0.0) ?: 0.0).roundToInt(),
                            tempMin = (mins?.optDouble(i, 0.0) ?: 0.0).roundToInt(),
                            precipProb = precips?.optInt(i, 0) ?: 0
                        )
                    )
                }
            }

            val data = WeatherData(
                city = CITY_LABEL,
                temperatureC = temp,
                feelsLikeC = feels,
                humidity = humidity,
                windKmh = wind,
                weatherCode = code,
                isDay = isDay,
                updatedAtMillis = System.currentTimeMillis(),
                daily = dailyList,
                hourly = hourlyList
            )
            prefs.saveWeather(data)
            data
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
