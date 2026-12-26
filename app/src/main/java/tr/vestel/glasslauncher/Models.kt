package tr.vestel.glasslauncher

import android.graphics.drawable.Drawable

data class AppItem(
    val packageName: String,
    val activityName: String,
    val label: String,
    val icon: Drawable?,
    val banner: Drawable?,
    val isLeanback: Boolean,
    val accentColor: Int,
    val isPinned: Boolean = false
)

enum class TvInputKind {
    TUNER,
    HDMI,
    OTHER
}

data class TvInputItem(
    val id: String,
    val label: String,
    val subLabel: String,
    val kind: TvInputKind,
    val isConnected: Boolean,
    val isPassthrough: Boolean,
    val hdmiNumber: Int = 0
)

data class HourlyForecast(
    val hourLabel: String,
    val tempC: Int,
    val weatherCode: Int,
    val precipProb: Int
)

data class DayForecast(
    val dayName: String,
    val weatherCode: Int,
    val tempMax: Int,
    val tempMin: Int,
    val precipProb: Int
)

data class WeatherData(
    val city: String,
    val temperatureC: Int,
    val feelsLikeC: Int,
    val humidity: Int,
    val windKmh: Int,
    val weatherCode: Int,
    val isDay: Boolean,
    val updatedAtMillis: Long,
    val daily: List<DayForecast> = emptyList(),
    val hourly: List<HourlyForecast> = emptyList()
) {
    /** Returns a short Turkish rain alert if rain >= 55% is expected within the next 6 hours. */
    fun upcomingRainAlert(): String? {
        val next = hourly.take(6)
        val rainy = next.firstOrNull { it.precipProb >= 55 } ?: return null
        return "${rainy.hourLabel} Yağmur %${rainy.precipProb}"
    }
}

enum class DynamicBgIntensity(
    val id: String,
    val title: String,
    val blendFactor: Float
) {
    OFF("off", "Kapalı (Sabit Tema)", 0.0f),
    SUBTLE("subtle", "Hafif (İnce Işık)", 0.35f),
    BALANCED("balanced", "Dengeli (Önerilen)", 0.75f),
    VIVID("vivid", "Canlı (Tam Gradyen)", 1.0f);

    companion object {
        fun fromId(id: String?): DynamicBgIntensity {
            return values().firstOrNull { it.id == id } ?: BALANCED
        }
    }
}

enum class GlassOpacityMode(
    val id: String,
    val title: String,
    val alphaScale: Float
) {
    TRANSPARENT("transparent", "Şeffaf (Daha Saydam)", 0.76f),
    BALANCED("balanced", "Dengeli (Önerilen)", 1.00f),
    FROSTED("frosted", "Mat (Daha Opak)", 1.22f);

    companion object {
        fun fromId(id: String?): GlassOpacityMode {
            return values().firstOrNull { it.id == id } ?: BALANCED
        }
    }
}

enum class AmbientTimeout(
    val id: String,
    val title: String,
    val delayMs: Long
) {
    OFF("off", "Kapalı", 0L),
    MIN_1("1m", "1 Dakika", 60_000L),
    MIN_3("3m", "3 Dakika (Önerilen)", 180_000L),
    MIN_5("5m", "5 Dakika", 300_000L);

    companion object {
        fun fromId(id: String?): AmbientTimeout {
            return values().firstOrNull { it.id == id } ?: MIN_3
        }
    }
}

enum class GlassPalette(
    val id: String,
    val title: String,
    val isDark: Boolean,
    val baseColor: Int,
    val blob1: Int,
    val blob2: Int,
    val blob3: Int,
    val blob4: Int
) {
    AUTO(
        id = "auto",
        title = "Otomatik (Gündüz Açık / Gece Koyu)",
        isDark = false,
        baseColor = 0xFFEDF3FA.toInt(),
        blob1 = 0xFFC5E3FF.toInt(),
        blob2 = 0xFFCCF2EA.toInt(),
        blob3 = 0xFFFFE2D4.toInt(),
        blob4 = 0xFFDFD9FF.toInt()
    ),
    MORNING_PEARL(
        id = "pearl",
        title = "Açık · Sabah İncisi",
        isDark = false,
        baseColor = 0xFFF1F5FB.toInt(),
        blob1 = 0xFFCDE7FF.toInt(),
        blob2 = 0xFFD2F5EE.toInt(),
        blob3 = 0xFFFFECE2.toInt(),
        blob4 = 0xFFE6E4FF.toInt()
    ),
    SKY_BREEZE(
        id = "sky",
        title = "Açık · Atakum Sahil",
        isDark = false,
        baseColor = 0xFFEAF3FC.toInt(),
        blob1 = 0xFFAAD8FF.toInt(),
        blob2 = 0xFFBDEEE9.toInt(),
        blob3 = 0xFFFFDFC9.toInt(),
        blob4 = 0xFFD6E6FF.toInt()
    ),
    SUNSET_PEACH(
        id = "peach",
        title = "Açık · Gün Batımı",
        isDark = false,
        baseColor = 0xFFF9F1F0.toInt(),
        blob1 = 0xFFFFCEB3.toInt(),
        blob2 = 0xFFFFE0D0.toInt(),
        blob3 = 0xFFE6D0FA.toInt(),
        blob4 = 0xFFD0E3FF.toInt()
    ),
    MIDNIGHT_GLASS(
        id = "midnight",
        title = "Koyu · Gece Füme",
        isDark = true,
        baseColor = 0xFF0B111E.toInt(),
        blob1 = 0xFF1E4C8A.toInt(),
        blob2 = 0xFF115E63.toInt(),
        blob3 = 0xFF3E2B6E.toInt(),
        blob4 = 0xFF183658.toInt()
    ),
    BLACK_SEA_NIGHT(
        id = "blacksea",
        title = "Koyu · Karadeniz Gece",
        isDark = true,
        baseColor = 0xFF07131E.toInt(),
        blob1 = 0xFF0D4E7A.toInt(),
        blob2 = 0xFF0C5F5C.toInt(),
        blob3 = 0xFF1C3566.toInt(),
        blob4 = 0xFF0E2A40.toInt()
    ),
    DARK_AURORA(
        id = "aurora",
        title = "Koyu · Karbon Aurora",
        isDark = true,
        baseColor = 0xFF0E0E17.toInt(),
        blob1 = 0xFF4F2B8A.toInt(),
        blob2 = 0xFF105958.toInt(),
        blob3 = 0xFF6B2A4D.toInt(),
        blob4 = 0xFF1B3A75.toInt()
    ),
    GLACIER_NIGHT(
        id = "glacier",
        title = "Koyu · Kristal Buzul",
        isDark = true,
        baseColor = 0xFF07101C.toInt(),
        blob1 = 0xFF12649E.toInt(),
        blob2 = 0xFF1C87A8.toInt(),
        blob3 = 0xFF173D78.toInt(),
        blob4 = 0xFF0D4F6E.toInt()
    );

    companion object {
        fun fromId(id: String?): GlassPalette {
            return values().firstOrNull { it.id == id } ?: AUTO
        }
    }
}
