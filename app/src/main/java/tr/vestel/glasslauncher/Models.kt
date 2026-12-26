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
    val daily: List<DayForecast> = emptyList()
)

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
    // --- LIGHT FROSTED GLASS ---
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
        title = "Açık · Atakum Gökyüzü",
        isDark = false,
        baseColor = 0xFFEAF3FC.toInt(),
        blob1 = 0xFFAAD8FF.toInt(),
        blob2 = 0xFFBDEEE9.toInt(),
        blob3 = 0xFFD6E6FF.toInt(),
        blob4 = 0xFFE4F2FF.toInt()
    ),
    SUNSET_PEACH(
        id = "peach",
        title = "Açık · Şeftali Gün Batımı",
        isDark = false,
        baseColor = 0xFFF9F1F0.toInt(),
        blob1 = 0xFFFFD8C4.toInt(),
        blob2 = 0xFFFFE4D6.toInt(),
        blob3 = 0xFFE6D5FA.toInt(),
        blob4 = 0xFFD4E6FF.toInt()
    ),
    // --- DARK SMOKED LIQUID GLASS ---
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
        title = "Koyu · Atakum Gece Denizi",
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
    );

    companion object {
        fun fromId(id: String?): GlassPalette {
            return values().firstOrNull { it.id == id } ?: AUTO
        }
    }
}
