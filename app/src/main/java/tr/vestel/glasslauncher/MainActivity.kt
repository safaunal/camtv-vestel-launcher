package tr.vestel.glasslauncher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private enum class HomeTab(val title: String) {
        FOR_YOU("Senin İçin"),
        LIVE_TV("Canlı TV"),
        INPUTS("Girişler"),
        APPS("Uygulamalar")
    }

    private enum class AppCategory(val title: String) {
        ALL("Tümü"),
        VIDEO("Video & Medya"),
        TOOLS("Araçlar")
    }

    private lateinit var prefs: PrefsStore
    private lateinit var appRepo: AppRepository
    private lateinit var inputRepo: TvInputRepository
    private lateinit var weatherRepo: WeatherRepository
    private lateinit var audioManager: AudioManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private lateinit var rootFrame: FrameLayout
    private lateinit var backdropView: LiquidBackdropView
    private lateinit var tabContentHost: FrameLayout
    private lateinit var overlayHost: FrameLayout
    private lateinit var ambientOverlay: FrameLayout
    private lateinit var volumeHudView: VolumeHudView

    // Dynamic tab views (FOR_YOU tab)
    private var wideCardsRow: LinearLayout? = null
    private var dockRow: LinearLayout? = null
    private var heroGlass: LiquidGlassDrawable? = null
    private var heroLogoImage: ImageView? = null
    private var heroTitleText: TextView? = null
    private var heroSubText: TextView? = null
    private var heroActionBtn: LinearLayout? = null
    private var heroBannerImage: ImageView? = null
    private var heroBannerWrap: FrameLayout? = null
    private var heroIndicatorsRow: LinearLayout? = null

    // Top bar views
    private lateinit var clockText: TextView
    private lateinit var weatherSummaryText: TextView
    private lateinit var weatherIconView: WeatherIconView
    private lateinit var wifiDotView: View
    private lateinit var navTabCaption: TextView
    private val navTabViews = mutableMapOf<HomeTab, Triple<FrameLayout, GradientDrawable, QuickIconView>>()

    // Ambient overlay views
    private lateinit var ambientClockText: TextView
    private lateinit var ambientDateText: TextView
    private lateinit var ambientWeatherIcon: WeatherIconView
    private lateinit var ambientWeatherText: TextView

    private var activePalette: GlassPalette = GlassPalette.MORNING_PEARL
    private var glassOpacity: GlassOpacityMode = GlassOpacityMode.BALANCED
    private var isDark: Boolean = false
    private var activeTab: HomeTab = HomeTab.FOR_YOU
    private var activeAppFilter: AppCategory = AppCategory.ALL

    private var pinnedApps: List<AppItem> = emptyList()
    private var otherApps: List<AppItem> = emptyList()
    private var tvInputs: List<TvInputItem> = emptyList()
    private var currentWeather: WeatherData? = null

    private var firstDockView: View? = null
    private var firstWideCardView: View? = null
    private var firstTabContentView: View? = null
    private var lastFocusedBeforeModal: View? = null
    private var lastFocusedBeforeAmbient: View? = null

    // Currently spotlighted item for Hero "Şimdi Aç" button
    private var spotlightApp: AppItem? = null
    private var spotlightInput: TvInputItem? = null

    private val clockFormat = SimpleDateFormat("HH:mm", Locale("tr", "TR"))
    private val dateFormat = SimpleDateFormat("d MMM EEE", Locale("tr", "TR"))
    private val fullDateFormat = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("tr", "TR"))

    private val clockTick = object : Runnable {
        override fun run() {
            updateClockAndStatus()
            if (prefs.getPalette() == GlassPalette.AUTO) {
                val resolved = GlassTheme.resolveActivePalette(GlassPalette.AUTO)
                if (resolved.isDark != isDark) {
                    applyThemeAndRebuild()
                }
            }
            mainHandler.postDelayed(this, 15_000L)
        }
    }

    private val ambientTimerRunnable = Runnable {
        if (!isFinishing && overlayHost.childCount == 0 && ambientOverlay.visibility != View.VISIBLE) {
            enterAmbientMode()
        }
    }

    private val weatherRefreshTick = object : Runnable {
        override fun run() {
            refreshWeatherAsync(silent = true)
            mainHandler.postDelayed(this, 30 * 60_000L)
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            reloadAppsAndInputsAsync()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = PrefsStore(this)
        appRepo = AppRepository(this, prefs)
        inputRepo = TvInputRepository(this)
        weatherRepo = WeatherRepository(prefs)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        syncActivePalette()
        applyImmersiveUi()

        currentWeather = weatherRepo.getCached()

        buildRootLayout()
        updateClockAndStatus()
        applyWeatherToHeader(currentWeather)

        reloadAppsAndInputsAsync()
        refreshWeatherAsync(silent = true)

        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        try {
            registerReceiver(packageReceiver, pkgFilter)
        } catch (_: Throwable) {
        }
    }

    private fun syncActivePalette() {
        activePalette = GlassTheme.resolveActivePalette(prefs.getPalette())
        glassOpacity = prefs.getGlassOpacity()
        isDark = activePalette.isDark
    }

    private fun applyThemeAndRebuild() {
        syncActivePalette()
        applyImmersiveUi()
        buildRootLayout()
        updateClockAndStatus()
        applyWeatherToHeader(currentWeather)
        renderActiveTab(focusContent = true)
        backdropView.startAmbientAnimation()
    }

    override fun onResume() {
        super.onResume()
        val prevDark = isDark
        val prevId = activePalette.id
        val prevOp = glassOpacity
        syncActivePalette()
        if (prevDark != isDark || prevId != activePalette.id || prevOp != glassOpacity) {
            applyThemeAndRebuild()
        } else {
            applyImmersiveUi()
            backdropView.setPalette(prefs.getPalette())
            backdropView.startAmbientAnimation()
            if (activeTab == HomeTab.FOR_YOU) renderWideCards()
        }
        updateClockAndStatus()
        mainHandler.removeCallbacks(clockTick)
        mainHandler.post(clockTick)
        mainHandler.removeCallbacks(weatherRefreshTick)
        mainHandler.postDelayed(weatherRefreshTick, 60_000L)
        resetAmbientTimer()
    }

    override fun onPause() {
        backdropView.stopAmbientAnimation()
        mainHandler.removeCallbacks(clockTick)
        mainHandler.removeCallbacks(weatherRefreshTick)
        mainHandler.removeCallbacks(ambientTimerRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(packageReceiver)
        } catch (_: Throwable) {
        }
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (ambientOverlay.visibility == View.VISIBLE) {
            exitAmbientMode()
        }
        if (overlayHost.childCount > 0) {
            closeModal()
        }
        if (activeTab != HomeTab.FOR_YOU) {
            switchTab(HomeTab.FOR_YOU, focusContent = true)
        } else {
            firstDockView?.requestFocus()
        }
        resetAmbientTimer()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        resetAmbientTimer()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            resetAmbientTimer()
            val isVolKey = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
            if (ambientOverlay.visibility == View.VISIBLE && !isVolKey) {
                exitAmbientMode()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (ambientOverlay.visibility == View.VISIBLE) {
            exitAmbientMode()
            return
        }
        if (overlayHost.childCount > 0) {
            closeModal()
            return
        }
        if (activeTab != HomeTab.FOR_YOU) {
            switchTab(HomeTab.FOR_YOU, focusContent = true)
            return
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val recentlyIntercepted =
            SystemClock.uptimeMillis() - VolumeAccessibilityService.lastKeyInterceptMs < 120L
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (!recentlyIntercepted) adjustTvVolume(AudioManager.ADJUST_RAISE)
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (!recentlyIntercepted) adjustTvVolume(AudioManager.ADJUST_LOWER)
                return true
            }
            KeyEvent.KEYCODE_VOLUME_MUTE -> {
                if (!recentlyIntercepted) adjustTvVolume(AudioManager.ADJUST_TOGGLE_MUTE)
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (overlayHost.childCount == 0) {
                    showSettingsModal()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun adjustTvVolume(direction: Int) {
        try {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val muted = cur == 0 || audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
            volumeHudView.showVolume(cur, max, muted)
        } catch (_: Throwable) {
        }
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveUi() {
        val lightBar = if (isDark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or lightBar
            )
    }

    // -------------------------------------------------------------------------
    // CamTV v2.2 Root Layout (One UI / Tizen inspired + Liquid Glass + 4 Real Tabs + Ambient Mode)
    // -------------------------------------------------------------------------

    private fun makeGlass(
        cornerRadiusPx: Float,
        shadowPadPx: Float = 0f,
        accentColor: Int = GlassTheme.accentPrimary(isDark),
        focused: Boolean = false,
        strongGlass: Boolean = false,
        cornerWash: Boolean = false
    ): LiquidGlassDrawable {
        return LiquidGlassDrawable(
            cornerRadiusPx = cornerRadiusPx,
            shadowPadPx = shadowPadPx,
            accentColor = accentColor,
            focused = focused,
            strongGlass = strongGlass,
            darkMode = isDark,
            cornerWash = cornerWash,
            opacityScale = glassOpacity.alphaScale
        )
    }

    private fun buildRootLayout() {
        rootFrame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        // Layer 1: Living Analogous Liquid Glass Backdrop (auto-sleeps at 0% CPU when idle!)
        backdropView = LiquidBackdropView(this).apply {
            setDynamicIntensity(prefs.getDynamicBgIntensity())
            setPalette(prefs.getPalette())
        }
        rootFrame.addView(
            backdropView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Layer 2: Edge-to-edge 1080p (960x540dp) layout: Top Bar + Dynamic Tab Content Host
        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(34f), dp(16f), dp(34f), dp(12f))
        }

        // Band 1: 3-zone Top Bar (Left: Clock+Atakum | Center: Nav Pill | Right: Quick Controls + Mic)
        rootCol.addView(buildTopBar(), matchWrap(bottom = 10f))

        // Dynamic Tab Content Host (Senin İçin / Canlı TV / Girişler / Uygulamalar)
        tabContentHost = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        rootCol.addView(
            tabContentHost,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        rootFrame.addView(
            rootCol,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Layer 3: Modal Overlay Host
        overlayHost = FrameLayout(this).apply {
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
        }
        rootFrame.addView(
            overlayHost,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Layer 3.5: Fullscreen Ambient / Bekleme Modu Overlay
        ambientOverlay = buildAmbientOverlay()
        rootFrame.addView(
            ambientOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Layer 4: Right-Edge Vertical 60fps Liquid Glass Volume HUD (78x316dp V1 Slim)
        volumeHudView = VolumeHudView(this).apply {
            applyTheme(isDark)
        }
        rootFrame.addView(
            volumeHudView,
            FrameLayout.LayoutParams(
                dp(78f),
                dp(316f),
                Gravity.END or Gravity.CENTER_VERTICAL
            ).apply {
                rightMargin = dp(8f)
            }
        )

        setContentView(rootFrame)
    }

    private fun buildAmbientOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            visibility = View.GONE
            alpha = 0f
            isClickable = true
            isFocusable = true
            setBackgroundColor(if (isDark) 0x88040812.toInt() else 0x44EDF4FC)
            setOnClickListener { exitAmbientMode() }
        }

        val centerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = makeGlass(
                cornerRadiusPx = dpF(34f),
                shadowPadPx = dpF(10f),
                strongGlass = true,
                cornerWash = true
            )
            setPadding(dp(56f), dp(38f), dp(56f), dp(34f))
        }

        ambientClockText = TextView(this).apply {
            text = clockFormat.format(Date())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 86f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            includeFontPadding = false
            letterSpacing = 0.04f
        }
        centerCol.addView(ambientClockText)

        ambientDateText = TextView(this).apply {
            text = fullDateFormat.format(Date()).replaceFirstChar { it.uppercase(Locale("tr", "TR")) }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(2f), 0, dp(22f))
        }
        centerCol.addView(ambientDateText)

        val weatherRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ambientWeatherIcon = WeatherIconView(this)
        weatherRow.addView(ambientWeatherIcon, LinearLayout.LayoutParams(dp(42f), dp(42f)).apply {
            rightMargin = dp(12f)
        })
        ambientWeatherText = TextView(this).apply {
            text = "Samsun, Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        weatherRow.addView(ambientWeatherText)
        centerCol.addView(weatherRow)

        overlay.addView(
            centerCol,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val hint = TextView(this).apply {
            text = "Devam etmek için kumandadan herhangi bir tuşa bas"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            setPadding(0, 0, 0, dp(26f))
        }
        overlay.addView(
            hint,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
        )
        return overlay
    }

    private fun resetAmbientTimer() {
        mainHandler.removeCallbacks(ambientTimerRunnable)
        val delay = prefs.getAmbientTimeout().delayMs
        if (delay > 0L) {
            mainHandler.postDelayed(ambientTimerRunnable, delay)
        }
    }

    private fun enterAmbientMode() {
        if (ambientOverlay.visibility == View.VISIBLE) return
        lastFocusedBeforeAmbient = currentFocus
        updateClockAndStatus()
        applyWeatherToHeader(currentWeather)
        ambientOverlay.visibility = View.VISIBLE
        ambientOverlay.alpha = 0f
        ambientOverlay.animate().alpha(1f).setDuration(380L).start()
        backdropView.setAmbientMode(true)
        ambientOverlay.requestFocus()
    }

    private fun exitAmbientMode() {
        if (ambientOverlay.visibility != View.VISIBLE) return
        backdropView.setAmbientMode(false)
        ambientOverlay.animate().alpha(0f).setDuration(200L).withEndAction {
            ambientOverlay.visibility = View.GONE
            (lastFocusedBeforeAmbient ?: firstDockView ?: firstTabContentView)?.requestFocus()
            lastFocusedBeforeAmbient = null
        }.start()
        resetAmbientTimer()
    }

    private fun buildTopBar(): FrameLayout {
        val bar = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        val accent = GlassTheme.accentPrimary(isDark)

        // LEFT: Compact Clock + Samsun, Atakum Weather Pill (with upcoming rain alert)
        val weatherGlass = makeGlass(
            cornerRadiusPx = dpF(22f),
            shadowPadPx = dpF(5f),
            accentColor = accent,
            strongGlass = true
        )
        val leftPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = weatherGlass
            isFocusable = true
            isClickable = true
            setPadding(dp(20f), dp(11f), dp(22f), dp(11f))
        }
        clockText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            text = "00:00"
        }
        leftPill.addView(clockText)

        leftPill.addView(View(this).apply {
            setBackgroundColor(GlassTheme.dividerColor(isDark))
        }, LinearLayout.LayoutParams(dp(1f), dp(18f)).apply {
            leftMargin = dp(11f)
            rightMargin = dp(9f)
        })

        weatherIconView = WeatherIconView(this)
        leftPill.addView(weatherIconView, LinearLayout.LayoutParams(dp(21f), dp(21f)).apply {
            rightMargin = dp(6f)
        })

        weatherSummaryText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "--° Atakum"
        }
        leftPill.addView(weatherSummaryText)

        leftPill.setOnFocusChangeListener { v, hasFocus ->
            weatherGlass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.05f, liftDp = 2f)
        }
        leftPill.setOnClickListener { showWeatherModal() }

        bar.addView(leftPill, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.START or Gravity.CENTER_VERTICAL
        ))

        // CENTER: Floating One-UI Style Navigation Tab Capsule (4 Real Switchable Tabs)
        val centerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        val navGlass = makeGlass(
            cornerRadiusPx = dpF(26f),
            shadowPadPx = dpF(5f),
            accentColor = accent,
            strongGlass = true
        )
        val navPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = navGlass
            clipChildren = false
            clipToPadding = false
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
        }

        navTabViews.clear()
        navPill.addView(makeNavTabButton(HomeTab.FOR_YOU, QuickIconView.IconType.HOME))
        navPill.addView(makeNavTabButton(HomeTab.LIVE_TV, QuickIconView.IconType.TV))
        navPill.addView(makeNavTabButton(HomeTab.INPUTS, QuickIconView.IconType.HDMI))
        navPill.addView(makeNavTabButton(HomeTab.APPS, QuickIconView.IconType.GRID))

        centerCol.addView(navPill)
        navTabCaption = TextView(this).apply {
            text = activeTab.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            setPadding(0, dp(2f), 0, 0)
        }
        centerCol.addView(navTabCaption)

        bar.addView(centerCol, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))

        // RIGHT: Minimal Quick Controls Capsule (Voice Search, Theme, Wi-Fi, Bluetooth, Settings)
        val rightGlass = makeGlass(
            cornerRadiusPx = dpF(28f),
            shadowPadPx = dpF(5f),
            accentColor = accent,
            strongGlass = true
        )
        val rightCapsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rightGlass
            clipChildren = false
            clipToPadding = false
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }

        val (micBtn, _) = makeControlButton(QuickIconView.IconType.MIC, "Sesli Arama") {
            launchVoiceSearch()
        }
        rightCapsule.addView(micBtn)

        val (modeBtn, _) = makeControlButton(
            if (isDark) QuickIconView.IconType.SUN else QuickIconView.IconType.MOON,
            if (isDark) "Açık Mod" else "Koyu Mod"
        ) {
            val next = if (isDark) GlassPalette.MORNING_PEARL else GlassPalette.MIDNIGHT_GLASS
            prefs.savePalette(next)
            applyThemeAndRebuild()
            toast(if (next.isDark) "Koyu cam modu etkin" else "Açık cam modu etkin")
        }
        rightCapsule.addView(modeBtn)

        val (wifiBtn, wifiDot) = makeControlButton(QuickIconView.IconType.WIFI, "Wi-Fi", showDot = true) {
            openSystemIntent(Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_SETTINGS)
        }
        wifiDotView = wifiDot!!
        rightCapsule.addView(wifiBtn)

        val (btBtn, _) = makeControlButton(QuickIconView.IconType.BLUETOOTH, "Bluetooth") {
            openSystemIntent(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SETTINGS)
        }
        rightCapsule.addView(btBtn)

        val (setBtn, _) = makeControlButton(QuickIconView.IconType.SETTINGS, "Ayarlar") {
            showSettingsModal()
        }
        rightCapsule.addView(setBtn)

        bar.addView(rightCapsule, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.END or Gravity.CENTER_VERTICAL
        ))

        return bar
    }

    private fun launchVoiceSearch() {
        val candidates = listOf(
            Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE),
            Intent(Intent.ACTION_ASSIST),
            Intent(RecognizerIntent.ACTION_WEB_SEARCH),
            Intent(Intent.ACTION_SEARCH)
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
        toast("Sesli arama veya Google Asistan bulunamadı")
    }

    private fun makeNavTabButton(
        tab: HomeTab,
        iconType: QuickIconView.IconType
    ): FrameLayout {
        val isActive = tab == activeTab
        val pillBg = GradientDrawable().apply {
            cornerRadius = dpF(18f)
            setColor(
                if (isActive) {
                    if (isDark) 0xEEFFFFFF.toInt() else 0xFFFFFFFF.toInt()
                } else {
                    Color.TRANSPARENT
                }
            )
        }
        val btn = FrameLayout(this).apply {
            background = pillBg
            isFocusable = true
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(if (isActive) 50f else 42f), dp(34f)).apply {
                leftMargin = dp(2f)
                rightMargin = dp(2f)
            }
        }
        val icon = QuickIconView(this, iconType).apply {
            setIconColor(if (isActive) GlassTheme.ACCENT_AZURE else GlassTheme.inkPrimary(isDark))
        }
        btn.addView(icon, FrameLayout.LayoutParams(dp(19f), dp(19f), Gravity.CENTER))
        navTabViews[tab] = Triple(btn, pillBg, icon)

        btn.setOnFocusChangeListener { v, hasFocus ->
            val selected = tab == activeTab
            if (hasFocus) {
                pillBg.setColor(0xFFFFFFFF.toInt())
                pillBg.setStroke(dp(2.5f), GlassTheme.ACCENT_AZURE)
                icon.setIconColor(GlassTheme.ACCENT_AZURE)
                navTabCaption.text = tab.title
            } else {
                pillBg.setColor(
                    if (selected) {
                        if (isDark) 0xEEFFFFFF.toInt() else 0xFFFFFFFF.toInt()
                    } else Color.TRANSPARENT
                )
                pillBg.setStroke(0, Color.TRANSPARENT)
                icon.setIconColor(if (selected) GlassTheme.ACCENT_AZURE else GlassTheme.inkPrimary(isDark))
                if (navTabCaption.text == tab.title) navTabCaption.text = activeTab.title
            }
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.12f, liftDp = 2f)
        }
        btn.setOnClickListener { switchTab(tab, focusContent = true) }
        return btn
    }

    private fun updateNavTabVisuals() {
        navTabViews.forEach { (tab, triple) ->
            val (btn, pillBg, icon) = triple
            val selected = tab == activeTab
            val lp = btn.layoutParams as? LinearLayout.LayoutParams
            if (lp != null) {
                lp.width = dp(if (selected) 50f else 42f)
                btn.layoutParams = lp
            }
            if (!btn.hasFocus()) {
                pillBg.setColor(
                    if (selected) {
                        if (isDark) 0xEEFFFFFF.toInt() else 0xFFFFFFFF.toInt()
                    } else Color.TRANSPARENT
                )
                pillBg.setStroke(0, Color.TRANSPARENT)
                icon.setIconColor(if (selected) GlassTheme.ACCENT_AZURE else GlassTheme.inkPrimary(isDark))
            }
        }
        navTabCaption.text = activeTab.title
    }

    private fun switchTab(tab: HomeTab, focusContent: Boolean) {
        if (activeTab == tab && tabContentHost.childCount > 0) {
            if (focusContent) (firstDockView ?: firstTabContentView)?.requestFocus()
            return
        }
        activeTab = tab
        updateNavTabVisuals()
        renderActiveTab(focusContent)
    }

    private fun renderActiveTab(focusContent: Boolean) {
        tabContentHost.removeAllViews()
        wideCardsRow = null
        dockRow = null
        firstDockView = null
        firstWideCardView = null
        firstTabContentView = null

        val contentView: View = when (activeTab) {
            HomeTab.FOR_YOU -> buildForYouTab()
            HomeTab.LIVE_TV -> buildLiveTvTab()
            HomeTab.INPUTS -> buildInputsTab()
            HomeTab.APPS -> buildAppsTab()
        }
        contentView.alpha = 0f
        tabContentHost.addView(
            contentView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        contentView.animate().alpha(1f).setDuration(170L).start()

        if (focusContent) {
            mainHandler.post {
                val target = if (activeTab == HomeTab.FOR_YOU) {
                    firstDockView ?: firstWideCardView ?: heroActionBtn
                } else {
                    firstTabContentView
                }
                target?.requestFocus()
            }
        }
    }

    private fun buildForYouTab(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Band 2: Cinematic Hero Spotlight Stage (~176dp)
        col.addView(buildHeroStage(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(176f)
        ).apply { bottomMargin = dp(12f) })

        // Band 3: Wide 16:9 Cards Strip ("Hızlı Erişim ve Girişler")
        val midHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), dp(5f))
        }
        midHeader.addView(makeSectionTitle("Hızlı Erişim ve Girişler"))
        midHeader.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        midHeader.addView(TextView(this).apply {
            text = "Canlı TV · HDMI · Son Açılanlar"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
        })
        col.addView(midHeader, matchWrap())

        val wideScroll = makeHorizontalStrip()
        val wideRow = makeStripLinear()
        wideCardsRow = wideRow
        wideScroll.addView(wideRow)
        col.addView(wideScroll, matchWrap(bottom = 8f))

        // Flexible breathing space pushing the Squircle Dock cleanly to bottom
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        // Band 4: Bottom Circular/Squircle App Dock (focus-only floating labels!)
        val dockScroll = makeHorizontalStrip()
        val dRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(4f), dp(10f), dp(24f), dp(2f))
        }
        dockRow = dRow
        dockScroll.addView(dRow)
        col.addView(dockScroll, matchWrap())

        renderWideCards()
        renderDock()
        restoreOrInitSpotlight()
        return col
    }

    private fun buildLiveTvTab(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(6f), 0, 0)
        }
        val tuner = tvInputs.firstOrNull { it.kind == TvInputKind.TUNER }
        val accent = GlassTheme.ACCENT_TEAL

        // Hero Live TV Launch Card
        val heroBg = makeGlass(
            cornerRadiusPx = dpF(26f),
            shadowPadPx = dpF(6f),
            accentColor = accent,
            strongGlass = true,
            cornerWash = true
        )
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = heroBg
            setPadding(dp(34f), dp(28f), dp(34f), dp(28f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(210f)
            ).apply { bottomMargin = dp(18f) }
        }

        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        left.addView(TextView(this).apply {
            text = tuner?.label ?: "Canlı TV · Uydu Yayını"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        left.addView(TextView(this).apply {
            text = "Vestel dahili uydu ve karasal TV kanallarına anında geç"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            setPadding(0, dp(6f), 0, dp(18f))
        })

        val ctaBg = makeGlass(dpF(20f), dpF(3f), accent, strongGlass = true)
        val launchBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = ctaBg
            isFocusable = true
            isClickable = true
            setPadding(dp(26f), dp(11f), dp(26f), dp(11f))
        }
        launchBtn.addView(TextView(this).apply {
            text = "▶   Canlı TV'yi Başlat"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        launchBtn.setOnFocusChangeListener { v, hasFocus ->
            ctaBg.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.07f, liftDp = 2f)
            if (hasFocus) backdropView.setFocusAmbientColor(accent, 0.75f)
        }
        launchBtn.setOnClickListener {
            if (tuner != null && inputRepo.launchInput(tuner)) return@setOnClickListener
            toast("Canlı TV girişi bulunamadı")
        }
        firstTabContentView = launchBtn
        left.addView(launchBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        hero.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val emblem = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(GlassTheme.withAlpha(accent, if (isDark) 0.24f else 0.16f))
            }
        }
        emblem.addView(QuickIconView(this, QuickIconView.IconType.TV).apply {
            setIconColor(accent)
        }, FrameLayout.LayoutParams(dp(56f), dp(56f), Gravity.CENTER))
        hero.addView(emblem, LinearLayout.LayoutParams(dp(110f), dp(110f)).apply {
            leftMargin = dp(24f)
        })

        col.addView(hero)
        col.addView(makeSectionTitle("Diğer Yayın ve HDMI Kaynakları"), matchWrap(bottom = 8f))

        val strip = makeHorizontalStrip()
        val row = makeStripLinear()
        tvInputs.forEach { input ->
            row.addView(buildWideInputCard(input))
        }
        strip.addView(row)
        col.addView(strip, matchWrap())
        return col
    }

    private fun buildInputsTab(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(6f), 0, 0)
        }
        col.addView(makeSectionTitle("TV ve HDMI Girişleri (${tvInputs.size})"), matchWrap(bottom = 12f))

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val cols = 2
        tvInputs.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(144f)
                ).apply { bottomMargin = dp(14f) }
            }
            chunk.forEach { input ->
                val accent = if (input.kind == TvInputKind.TUNER) GlassTheme.ACCENT_TEAL else GlassTheme.accentPrimary(isDark)
                val glass = makeGlass(dpF(22f), dpF(5f), accent, strongGlass = true, cornerWash = true)
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = glass
                    isFocusable = true
                    isClickable = true
                    setPadding(dp(26f), dp(18f), dp(26f), dp(18f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        leftMargin = dp(6f)
                        rightMargin = dp(6f)
                    }
                }
                val iconWrap = FrameLayout(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(GlassTheme.withAlpha(accent, if (isDark) 0.24f else 0.16f))
                    }
                }
                iconWrap.addView(QuickIconView(
                    this,
                    if (input.kind == TvInputKind.TUNER) QuickIconView.IconType.TV else QuickIconView.IconType.HDMI
                ).apply { setIconColor(accent) }, FrameLayout.LayoutParams(dp(30f), dp(30f), Gravity.CENTER))
                card.addView(iconWrap, LinearLayout.LayoutParams(dp(58f), dp(58f)).apply { rightMargin = dp(18f) })

                val tCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                tCol.addView(TextView(this).apply {
                    text = input.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                    setTextColor(GlassTheme.inkPrimary(isDark))
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                tCol.addView(TextView(this).apply {
                    text = if (input.isConnected) "●  ${input.subLabel} · Hazır" else input.subLabel
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(if (input.isConnected) GlassTheme.ACCENT_GREEN else GlassTheme.inkSecondary(isDark))
                    setPadding(0, dp(4f), 0, 0)
                })
                card.addView(tCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                card.setOnFocusChangeListener { v, hasFocus ->
                    glass.setFocusedState(hasFocus)
                    GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.04f, liftDp = 4f)
                    if (hasFocus) backdropView.setFocusAmbientColor(accent, 0.75f)
                }
                card.setOnClickListener {
                    if (!inputRepo.launchInput(input)) toast("${input.label} açılamadı")
                }
                if (firstTabContentView == null) firstTabContentView = card
                row.addView(card)
            }
            repeat(cols - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    leftMargin = dp(6f)
                    rightMargin = dp(6f)
                })
            }
            grid.addView(row)
        }
        col.addView(grid, matchWrap())
        return col
    }

    private fun categorizeApp(app: AppItem): AppCategory {
        val k = (app.packageName + " " + app.label).lowercase(Locale.ROOT)
        val isVideo = listOf(
            "youtube", "nuvio", "bein", "digiturk", "netflix", "prime", "amazon",
            "disney", "exxen", "blutv", "gain", "tod", "spotify", "plex", "kodi",
            "vlc", "nova", "mxtech", "stremio", "twitch", "tv", "video", "media",
            "player", "iptv", "mubi", "tabii", "trt", "puhu", "max", "hbo"
        ).any { k.contains(it) }
        return if (isVideo) AppCategory.VIDEO else AppCategory.TOOLS
    }

    private fun buildAppsTab(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(2f), 0, 0)
        }

        val allApps = (pinnedApps + otherApps).distinctBy { it.packageName }
        val filtered = when (activeAppFilter) {
            AppCategory.ALL -> allApps
            AppCategory.VIDEO -> allApps.filter { categorizeApp(it) == AppCategory.VIDEO }
            AppCategory.TOOLS -> allApps.filter { categorizeApp(it) == AppCategory.TOOLS }
        }

        // Top Filter Bar (Tümü · Video & Medya · Araçlar)
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2f), 0, dp(2f), dp(10f))
        }
        AppCategory.values().forEach { cat ->
            val sel = cat == activeAppFilter
            val pillGlass = makeGlass(
                cornerRadiusPx = dpF(16f),
                shadowPadPx = dpF(3f),
                accentColor = if (sel) GlassTheme.ACCENT_GREEN else GlassTheme.accentPrimary(isDark),
                strongGlass = sel
            )
            val pill = TextView(this).apply {
                text = if (sel) "● ${cat.title}" else cat.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(GlassTheme.inkPrimary(isDark))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = pillGlass
                isFocusable = true
                isClickable = true
                setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8f) }
            }
            pill.setOnFocusChangeListener { v, hasFocus ->
                pillGlass.setFocusedState(hasFocus)
                GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.07f, liftDp = 2f)
            }
            pill.setOnClickListener {
                activeAppFilter = cat
                renderActiveTab(focusContent = true)
            }
            headerRow.addView(pill)
        }
        headerRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        headerRow.addView(TextView(this).apply {
            text = "${filtered.size} uygulama · Düzenlemek veya gizlemek için OK basılı tut"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
        })
        col.addView(headerRow, matchWrap())

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(4f), dp(6f), dp(4f), dp(14f))
        }

        val cols = 5
        filtered.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10f) }
            }
            chunk.forEach { app ->
                val card = buildDrawerAppCard(app, inModal = false)
                if (firstTabContentView == null) firstTabContentView = card
                row.addView(card)
            }
            repeat(cols - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(96f), 1f).apply {
                    leftMargin = dp(5f)
                    rightMargin = dp(5f)
                })
            }
            grid.addView(row)
        }
        scroll.addView(grid)
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return col
    }

    private fun buildHeroStage(): FrameLayout {
        val accent = GlassTheme.accentPrimary(isDark)
        val hg = makeGlass(
            cornerRadiusPx = dpF(26f),
            shadowPadPx = dpF(6f),
            accentColor = accent,
            strongGlass = true,
            cornerWash = true
        )
        heroGlass = hg
        val stage = FrameLayout(this).apply {
            background = hg
            clipChildren = true
            clipToPadding = false
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(30f), dp(18f), dp(28f), dp(18f))
        }

        // Left: Brand Emblem + Big Title + Subtitle + "Şimdi Aç" Pill + Indicator Dashes
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logoImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = roundedOutline(dpF(11f))
            clipToOutline = true
        }
        heroLogoImage = logoImg
        titleRow.addView(logoImg, LinearLayout.LayoutParams(dp(42f), dp(42f)).apply {
            rightMargin = dp(12f)
        })

        val titleTxt = TextView(this).apply {
            text = "CamTV"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 27f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        heroTitleText = titleTxt
        titleRow.addView(titleTxt)
        leftCol.addView(titleRow)

        val subTxt = TextView(this).apply {
            text = "Favori uygulamaların ve canlı yayınların tek ekranda"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(5f), 0, dp(14f))
        }
        heroSubText = subTxt
        leftCol.addView(subTxt)

        // "Şimdi Aç" (Watch Now) Glass Pill Button
        val ctaBg = makeGlass(
            cornerRadiusPx = dpF(20f),
            shadowPadPx = dpF(3f),
            accentColor = accent,
            strongGlass = true
        )
        val actBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = ctaBg
            isFocusable = true
            isClickable = true
            setPadding(dp(24f), dp(9f), dp(24f), dp(9f))
        }
        actBtn.addView(TextView(this).apply {
            text = "▶   Şimdi Aç"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
        })
        actBtn.setOnFocusChangeListener { v, hasFocus ->
            ctaBg.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.07f, liftDp = 2f)
        }
        actBtn.setOnClickListener {
            val app = spotlightApp
            val input = spotlightInput
            if (app != null) {
                launchAndRecordApp(app)
            } else if (input != null) {
                if (!inputRepo.launchInput(input)) toast("${input.label} açılamadı")
            }
        }
        heroActionBtn = actBtn
        leftCol.addView(actBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // Carousel Indicator Dashes (like reference "— — — —")
        val indRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(12f), 0, 0)
        }
        heroIndicatorsRow = indRow
        leftCol.addView(indRow)

        row.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f))

        // Right: Framed Cinematic Banner / Visual Artwork
        val bWrap = FrameLayout(this).apply {
            outlineProvider = roundedOutline(dpF(20f))
            clipToOutline = true
            background = GradientDrawable().apply {
                cornerRadius = dpF(20f)
                setColor(if (isDark) 0x22FFFFFF else 0x44FFFFFF)
            }
        }
        val bImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        bWrap.addView(bImg, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        heroBannerWrap = bWrap
        heroBannerImage = bImg
        row.addView(bWrap, LinearLayout.LayoutParams(dp(260f), dp(134f)).apply {
            leftMargin = dp(20f)
        })

        stage.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        return stage
    }

    private fun updateHeroSpotlightApp(app: AppItem, dockIndex: Int = -1) {
        spotlightApp = app
        spotlightInput = null

        heroGlass?.setAccentColor(app.accentColor)
        backdropView.setFocusAmbientColor(app.accentColor, 0.75f)
        heroTitleText?.text = app.label
        heroSubText?.text = subtitleForApp(app)

        if (app.icon != null) {
            heroLogoImage?.visibility = View.VISIBLE
            heroLogoImage?.setImageDrawable(app.icon)
        } else {
            heroLogoImage?.visibility = View.GONE
        }

        if (app.banner != null) {
            heroBannerWrap?.visibility = View.VISIBLE
            heroBannerImage?.scaleType = ImageView.ScaleType.CENTER_CROP
            heroBannerImage?.setPadding(0, 0, 0, 0)
            heroBannerImage?.setImageDrawable(app.banner)
        } else if (app.icon != null) {
            heroBannerWrap?.visibility = View.VISIBLE
            heroBannerImage?.scaleType = ImageView.ScaleType.FIT_CENTER
            val p = dp(24f)
            heroBannerImage?.setPadding(p, p, p, p)
            heroBannerImage?.setImageDrawable(app.icon)
        } else {
            heroBannerWrap?.visibility = View.INVISIBLE
        }

        updateHeroIndicators(dockIndex)
    }

    private fun updateHeroSpotlightInput(input: TvInputItem) {
        spotlightApp = null
        spotlightInput = input

        val accent = if (input.kind == TvInputKind.TUNER) GlassTheme.ACCENT_TEAL else GlassTheme.accentPrimary(isDark)
        heroGlass?.setAccentColor(accent)
        backdropView.setFocusAmbientColor(accent, 0.75f)
        heroLogoImage?.visibility = View.GONE
        heroTitleText?.text = input.label
        heroSubText?.text = if (input.kind == TvInputKind.TUNER) {
            "Uydu ve karasal canlı televizyon kanalları"
        } else if (input.isConnected) {
            "${input.label} bağlı — doğrudan geçiş yapmak için OK bas"
        } else {
            "${input.label} harici görüntü girişi"
        }
        heroBannerWrap?.visibility = View.INVISIBLE
        updateHeroIndicators(-1)
    }

    private fun updateHeroIndicators(activeIdx: Int) {
        val row = heroIndicatorsRow ?: return
        row.removeAllViews()
        val count = pinnedApps.size.coerceIn(1, 5)
        for (i in 0 until count) {
            val active = (i == activeIdx) || (activeIdx < 0 && i == 0)
            val dash = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dpF(3f)
                    setColor(
                        if (active) {
                            if (isDark) Color.WHITE else GlassTheme.ACCENT_AZURE
                        } else {
                            if (isDark) 0x44FFFFFF else 0x3318304D
                        }
                    )
                }
            }
            row.addView(dash, LinearLayout.LayoutParams(
                dp(if (active) 34f else 18f),
                dp(4f)
            ).apply { rightMargin = dp(6f) })
        }
    }

    private fun subtitleForApp(app: AppItem): String {
        val k = (app.packageName + " " + app.label).lowercase(Locale.ROOT)
        return when {
            k.contains("youtube") -> "Videolar, canlı yayınlar, müzik ve aboneliklerin"
            k.contains("nuvio") -> "Film, dizi ve kişisel izleme arşivin"
            k.contains("bein") || k.contains("digiturk") -> "Süper Lig, canlı spor ve film kanalları"
            k.contains("netflix") -> "Diziler, filmler ve özel yapımlar"
            k.contains("prime") -> "Prime Video filmleri ve orijinal diziler"
            k.contains("disney") -> "Disney, Pixar, Marvel ve Star Wars"
            k.contains("spotify") -> "Müzik, podcast ve çalma listelerin"
            k.contains("vending") -> "Yeni TV uygulamaları ve güncellemeler"
            else -> "Başlatmak için OK bas · Düzenlemek için basılı tut"
        }
    }

    // -------------------------------------------------------------------------
    // Wide 16:9 Cards Strip (Inputs + Recently Opened Apps)
    // -------------------------------------------------------------------------

    private fun renderWideCards() {
        val row = wideCardsRow ?: return
        row.removeAllViews()
        firstWideCardView = null

        val allApps = (pinnedApps + otherApps).distinctBy { it.packageName }
        val recentPkgs = prefs.getRecentPackages()
        val recentApps = recentPkgs.mapNotNull { pkg -> allApps.firstOrNull { it.packageName == pkg } }.take(3)

        // 1. Live TV / Tuner first
        val tuner = tvInputs.firstOrNull { it.kind == TvInputKind.TUNER }
        if (tuner != null) {
            val v = buildWideInputCard(tuner)
            if (firstWideCardView == null) firstWideCardView = v
            row.addView(v)
        }

        // 2. Recently launched apps as rich 16:9 cards
        recentApps.forEach { app ->
            val v = buildWideAppCard(app)
            if (firstWideCardView == null) firstWideCardView = v
            row.addView(v)
        }

        // 3. HDMI 1-3 inputs
        tvInputs.filter { it.kind != TvInputKind.TUNER }.forEach { input ->
            val v = buildWideInputCard(input)
            if (firstWideCardView == null) firstWideCardView = v
            row.addView(v)
        }
    }

    private fun buildWideInputCard(input: TvInputItem): View {
        val accent = if (input.kind == TvInputKind.TUNER) GlassTheme.ACCENT_TEAL else GlassTheme.accentPrimary(isDark)
        val glass = makeGlass(
            cornerRadiusPx = dpF(20f),
            shadowPadPx = dpF(5f),
            accentColor = accent,
            cornerWash = true
        )
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass
            isFocusable = true
            isClickable = true
            setPadding(dp(20f), dp(14f), dp(20f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(dp(212f), dp(104f)).apply {
                rightMargin = dp(12f)
            }
        }

        val iconWrap = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(GlassTheme.withAlpha(accent, if (isDark) 0.24f else 0.16f))
            }
        }
        val icon = QuickIconView(
            this,
            if (input.kind == TvInputKind.TUNER) QuickIconView.IconType.TV else QuickIconView.IconType.HDMI
        ).apply { setIconColor(accent) }
        iconWrap.addView(icon, FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
        card.addView(iconWrap, LinearLayout.LayoutParams(dp(44f), dp(44f)).apply {
            rightMargin = dp(14f)
        })

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        col.addView(TextView(this).apply {
            text = input.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4f), 0, 0)
        }
        if (input.isConnected) {
            subRow.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(GlassTheme.ACCENT_GREEN)
                }
            }, LinearLayout.LayoutParams(dp(7f), dp(7f)).apply { rightMargin = dp(6f) })
        }
        subRow.addView(TextView(this).apply {
            text = input.subLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(if (input.isConnected) GlassTheme.ACCENT_GREEN else GlassTheme.inkTertiary(isDark))
            includeFontPadding = false
        })
        col.addView(subRow)
        card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        card.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.06f, liftDp = 4f)
            if (hasFocus) updateHeroSpotlightInput(input)
        }
        card.setOnClickListener {
            if (!inputRepo.launchInput(input)) toast("${input.label} açılamadı")
        }
        return card
    }

    private fun buildWideAppCard(app: AppItem): View {
        val glass = makeGlass(
            cornerRadiusPx = dpF(20f),
            shadowPadPx = dpF(5f),
            accentColor = app.accentColor,
            cornerWash = true
        )
        val container = FrameLayout(this).apply {
            background = glass
            isFocusable = true
            isClickable = true
            isLongClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(212f), dp(104f)).apply {
                rightMargin = dp(12f)
            }
        }
        val innerPad = dp(11f)
        if (app.banner != null) {
            val imgWrap = FrameLayout(this).apply {
                outlineProvider = roundedOutline(dpF(14f))
                clipToOutline = true
            }
            imgWrap.addView(ImageView(this).apply {
                setImageDrawable(app.banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            container.addView(imgWrap, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply { setMargins(innerPad, innerPad, innerPad, innerPad) })
        } else {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20f), dp(14f), dp(20f), dp(14f))
            }
            row.addView(ImageView(this).apply {
                if (app.icon != null) setImageDrawable(app.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(dp(42f), dp(42f)).apply { rightMargin = dp(14f) })

            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this).apply {
                text = app.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(GlassTheme.inkPrimary(isDark))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = "Son Açılan"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(GlassTheme.inkTertiary(isDark))
            })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            container.addView(row, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        container.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.06f, liftDp = 4f)
            if (hasFocus) updateHeroSpotlightApp(app)
        }
        container.setOnClickListener { launchAndRecordApp(app) }
        container.setOnLongClickListener { showAppOptionsModal(app); true }
        return container
    }

    // -------------------------------------------------------------------------
    // Bottom Row: Circular / Squircle App Dock (Focus-only Floating Label!)
    // -------------------------------------------------------------------------

    private fun renderDock() {
        val row = dockRow ?: return
        row.removeAllViews()
        firstDockView = null

        val dockApps = (pinnedApps + otherApps).distinctBy { it.packageName }.take(14)
        dockApps.forEachIndexed { idx, app ->
            val item = buildSquircleDockItem(app, idx)
            if (idx == 0) firstDockView = item
            row.addView(item)
        }

        // "+" All Apps Squircle Tile
        row.addView(buildDockMoreItem())
    }

    private fun buildSquircleDockItem(app: AppItem, index: Int): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            isClickable = true
            isLongClickable = true
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(78f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(8f)
            }
        }

        val glass = makeGlass(
            cornerRadiusPx = dpF(24f),
            shadowPadPx = dpF(4f),
            accentColor = app.accentColor,
            cornerWash = true
        )
        val squircle = FrameLayout(this).apply {
            background = glass
            clipChildren = true
        }
        val iconImg = ImageView(this).apply {
            if (app.icon != null) setImageDrawable(app.icon)
            else if (app.banner != null) setImageDrawable(app.banner)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = roundedOutline(dpF(15f))
            clipToOutline = true
        }
        squircle.addView(iconImg, FrameLayout.LayoutParams(dp(42f), dp(42f), Gravity.CENTER))
        wrapper.addView(squircle, LinearLayout.LayoutParams(dp(68f), dp(68f)))

        // Focus-only floating label underneath (invisible until focused!)
        val label = TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            alpha = 0f
            setPadding(0, dp(4f), 0, 0)
        }
        wrapper.addView(label, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(18f)
        ))

        wrapper.setOnFocusChangeListener { _, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(squircle, hasFocus, scaleUp = 1.16f, liftDp = 6f)
            label.animate().cancel()
            label.animate().alpha(if (hasFocus) 1f else 0f).setDuration(150L).start()
            if (hasFocus) {
                updateHeroSpotlightApp(app, index)
            }
        }
        wrapper.setOnClickListener { launchAndRecordApp(app) }
        wrapper.setOnLongClickListener {
            showAppOptionsModal(app)
            true
        }
        return wrapper
    }

    private fun buildDockMoreItem(): View {
        val accent = GlassTheme.accentPrimary(isDark)
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            isClickable = true
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(78f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(8f)
            }
        }
        val glass = makeGlass(
            cornerRadiusPx = dpF(24f),
            shadowPadPx = dpF(4f),
            accentColor = accent
        )
        val squircle = FrameLayout(this).apply { background = glass }
        val ic = QuickIconView(this, QuickIconView.IconType.GRID).apply { setIconColor(accent) }
        squircle.addView(ic, FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
        wrapper.addView(squircle, LinearLayout.LayoutParams(dp(68f), dp(68f)))

        val label = TextView(this).apply {
            text = "Tümü"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            alpha = 0f
            setPadding(0, dp(4f), 0, 0)
        }
        wrapper.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(18f)))

        wrapper.setOnFocusChangeListener { _, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(squircle, hasFocus, scaleUp = 1.16f, liftDp = 6f)
            label.animate().cancel()
            label.animate().alpha(if (hasFocus) 1f else 0f).setDuration(150L).start()
        }
        wrapper.setOnClickListener { switchTab(HomeTab.APPS, focusContent = true) }
        return wrapper
    }

    // -------------------------------------------------------------------------
    // Shared Helpers, Data Reload & Controls
    // -------------------------------------------------------------------------

    private fun launchAndRecordApp(app: AppItem) {
        if (appRepo.launchApp(app)) {
            prefs.recordAppLaunch(app.packageName)
        } else {
            toast("${app.label} açılamadı")
        }
    }

    private fun reloadAppsAndInputsAsync() {
        ioExecutor.execute {
            val (pinned, others) = appRepo.loadApps()
            val inputs = inputRepo.loadInputs()
            mainHandler.post {
                val hadFocus = currentFocus
                pinnedApps = pinned
                otherApps = others
                tvInputs = inputs
                renderActiveTab(focusContent = hadFocus == null || !hadFocus.isShown)
            }
        }
    }

    private fun restoreOrInitSpotlight() {
        val first = pinnedApps.firstOrNull() ?: otherApps.firstOrNull()
        if (first != null) {
            updateHeroSpotlightApp(first, 0)
        } else {
            tvInputs.firstOrNull()?.let { updateHeroSpotlightInput(it) }
        }
    }

    private fun makeControlButton(
        iconType: QuickIconView.IconType,
        caption: String,
        showDot: Boolean = false,
        onClick: () -> Unit
    ): Pair<FrameLayout, View?> {
        val accent = GlassTheme.accentPrimary(isDark)
        val btnBg = makeGlass(
            cornerRadiusPx = dpF(18f),
            shadowPadPx = 0f,
            accentColor = accent
        )
        val btn = FrameLayout(this).apply {
            background = btnBg
            isFocusable = true
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
                leftMargin = dp(3f)
                rightMargin = dp(3f)
            }
        }
        val icon = QuickIconView(this, iconType).apply {
            setIconColor(GlassTheme.inkPrimary(isDark))
        }
        btn.addView(icon, FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER))
        btn.tag = icon

        var dotView: View? = null
        if (showDot) {
            dotView = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(GlassTheme.ACCENT_GREEN)
                }
            }
            btn.addView(dotView, FrameLayout.LayoutParams(dp(6.5f), dp(6.5f), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(5f)
                rightMargin = dp(5f)
            })
        }

        btn.setOnFocusChangeListener { v, hasFocus ->
            btnBg.setFocusedState(hasFocus)
            icon.setIconColor(if (hasFocus) accent else GlassTheme.inkPrimary(isDark))
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.12f, liftDp = 2f)
            if (hasFocus) navTabCaption.text = caption
            else if (navTabCaption.text == caption) navTabCaption.text = activeTab.title
        }
        btn.setOnClickListener { onClick() }
        return Pair(btn, dotView)
    }

    private fun makeSectionTitle(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }

    private fun makeHorizontalStrip(): HorizontalScrollView {
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
    }

    private fun makeStripLinear(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2f), dp(4f), dp(22f), dp(6f))
        }
    }

    // -------------------------------------------------------------------------
    // Weather & Status
    // -------------------------------------------------------------------------

    private fun updateClockAndStatus() {
        val now = Date()
        val timeStr = clockFormat.format(now)
        clockText.text = timeStr
        if (::ambientClockText.isInitialized) {
            ambientClockText.text = timeStr
            ambientDateText.text = fullDateFormat.format(now).replaceFirstChar { it.uppercase(Locale("tr", "TR")) }
        }
        val online = isNetworkConnected()
        (wifiDotView.background as? GradientDrawable)?.setColor(
            if (online) GlassTheme.ACCENT_GREEN else GlassTheme.ACCENT_RED
        )
    }

    private fun isNetworkConnected(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            false
        }
    }

    private fun refreshWeatherAsync(silent: Boolean) {
        ioExecutor.execute {
            val fresh = weatherRepo.fetchFreshBlocking()
            mainHandler.post {
                if (fresh != null) {
                    currentWeather = fresh
                    applyWeatherToHeader(fresh)
                    if (!silent) toast("Atakum hava durumu güncellendi")
                } else if (!silent) {
                    toast("Hava durumu alınamadı, internet bağlantısını kontrol et")
                }
            }
        }
    }

    private fun applyWeatherToHeader(data: WeatherData?) {
        if (data == null) {
            weatherIconView.setCondition(2, true)
            weatherSummaryText.text = "${dateFormat.format(Date())} · Atakum"
            if (::ambientWeatherIcon.isInitialized) {
                ambientWeatherIcon.setCondition(2, true)
                ambientWeatherText.text = "Samsun, Atakum"
            }
            return
        }
        weatherIconView.setCondition(data.weatherCode, data.isDay)
        val rainAlert = data.upcomingRainAlert()
        weatherSummaryText.text = if (rainAlert != null) {
            "${data.temperatureC}° Atakum · $rainAlert"
        } else {
            "${data.temperatureC}° Atakum"
        }
        if (::ambientWeatherIcon.isInitialized) {
            ambientWeatherIcon.setCondition(data.weatherCode, data.isDay)
            val desc = WeatherRepository.describeCode(data.weatherCode)
            ambientWeatherText.text = if (rainAlert != null) {
                "Samsun, Atakum  ·  ${data.temperatureC}°C  ·  $desc  ·  $rainAlert"
            } else {
                "Samsun, Atakum  ·  ${data.temperatureC}°C  ·  $desc"
            }
        }
    }

    // -------------------------------------------------------------------------
    // Liquid Glass Modals (Weather, App Options, All Apps, Settings)
    // -------------------------------------------------------------------------

    private fun openModal(cardView: View, initialFocus: View?) {
        lastFocusedBeforeModal = currentFocus
        overlayHost.removeAllViews()
        overlayHost.visibility = View.VISIBLE
        overlayHost.alpha = 0f

        val scrim = View(this).apply {
            setBackgroundColor(GlassTheme.modalScrim(isDark))
            isClickable = true
            setOnClickListener { closeModal() }
        }
        overlayHost.addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        overlayHost.addView(cardView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))

        cardView.scaleX = 0.94f
        cardView.scaleY = 0.94f
        overlayHost.animate().alpha(1f).setDuration(180L).start()
        cardView.animate().scaleX(1f).scaleY(1f).setDuration(220L).start()

        mainHandler.post { initialFocus?.requestFocus() }
    }

    private fun closeModal() {
        overlayHost.animate().alpha(0f).setDuration(150L).withEndAction {
            overlayHost.removeAllViews()
            overlayHost.visibility = View.GONE
            lastFocusedBeforeModal?.requestFocus()
            lastFocusedBeforeModal = null
        }.start()
    }

    private fun makeModalPanel(widthDp: Float): LinearLayout {
        val glass = makeGlass(
            cornerRadiusPx = dpF(26f),
            shadowPadPx = dpF(12f),
            accentColor = GlassTheme.accentPrimary(isDark),
            strongGlass = true
        )
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass
            setPadding(dp(26f), dp(22f), dp(26f), dp(22f))
            minimumWidth = dp(widthDp)
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun makeModalButton(
        label: String,
        icon: QuickIconView.IconType? = null,
        accent: Int = GlassTheme.accentPrimary(isDark),
        onClick: () -> Unit
    ): LinearLayout {
        val bg = makeGlass(
            cornerRadiusPx = dpF(15f),
            shadowPadPx = dpF(3f),
            accentColor = accent
        )
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            isFocusable = true
            isClickable = true
            setPadding(dp(15f), dp(11f), dp(15f), dp(11f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7f) }
        }
        if (icon != null) {
            val ic = QuickIconView(this, icon).apply { setIconColor(accent) }
            row.addView(ic, LinearLayout.LayoutParams(dp(19f), dp(19f)).apply { rightMargin = dp(11f) })
        }
        row.addView(TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        row.setOnFocusChangeListener { v, hasFocus ->
            bg.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.03f, liftDp = 2f)
        }
        row.setOnClickListener { onClick() }
        return row
    }

    private fun showWeatherModal() {
        val panel = makeModalPanel(600f)
        val w = currentWeather

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(WeatherIconView(this).apply {
            setCondition(w?.weatherCode ?: 2, w?.isDay ?: true)
        }, LinearLayout.LayoutParams(dp(58f), dp(58f)).apply { rightMargin = dp(14f) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "Samsun, Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        val rainAlert = w?.upcomingRainAlert()
        col.addView(TextView(this).apply {
            text = if (w != null) {
                val base = "${w.temperatureC}°C · ${WeatherRepository.describeCode(w.weatherCode)}"
                if (rainAlert != null) "$base  ·  $rainAlert" else base
            } else "Canlı veri bekleniyor..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(GlassTheme.accentPrimary(isDark))
        })
        col.addView(TextView(this).apply {
            text = if (w != null) "Hissedilen: ${w.feelsLikeC}°  ·  Nem: %${w.humidity}  ·  Rüzgar: ${w.windKmh} km/s" else "İnternet bağlantısı kurulduğunda güncellenir"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GlassTheme.inkSecondary(isDark))
        })
        header.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(header, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14f) })

        // 12-Hour Hourly Forecast Strip (Samsun, Atakum)
        if (w != null && w.hourly.isNotEmpty()) {
            panel.addView(TextView(this).apply {
                text = "Önümüzdeki 12 Saat"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(GlassTheme.inkSecondary(isDark))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6f) })

            val hScroll = makeHorizontalStrip()
            val hRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            w.hourly.forEach { h ->
                val rainy = h.precipProb >= 55
                val hCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = makeGlass(
                        cornerRadiusPx = dpF(13f),
                        shadowPadPx = dpF(2f),
                        accentColor = if (rainy) GlassTheme.ACCENT_TEAL else GlassTheme.accentPrimary(isDark)
                    )
                    setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                    layoutParams = LinearLayout.LayoutParams(dp(64f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = dp(6f)
                    }
                }
                hCard.addView(TextView(this).apply {
                    text = h.hourLabel
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTextColor(GlassTheme.inkSecondary(isDark))
                })
                hCard.addView(WeatherIconView(this).apply {
                    val hr = h.hourLabel.substringBefore(":").toIntOrNull() ?: 12
                    setCondition(h.weatherCode, hr in 7..19)
                }, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply {
                    topMargin = dp(3f)
                    bottomMargin = dp(3f)
                })
                hCard.addView(TextView(this).apply {
                    text = "${h.tempC}°"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(GlassTheme.inkPrimary(isDark))
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                hCard.addView(TextView(this).apply {
                    text = "%${h.precipProb}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    setTextColor(if (rainy) GlassTheme.ACCENT_TEAL else GlassTheme.inkTertiary(isDark))
                })
                hRow.addView(hCard)
            }
            hScroll.addView(hRow)
            panel.addView(hScroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12f) })
        }

        // 4-Day Daily Forecast
        if (w != null && w.daily.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            w.daily.forEach { d ->
                val dayCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = makeGlass(dpF(15f), dpF(2f), GlassTheme.accentPrimary(isDark))
                    setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        leftMargin = dp(3f)
                        rightMargin = dp(3f)
                    }
                }
                dayCard.addView(TextView(this).apply {
                    text = d.dayName
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(GlassTheme.inkPrimary(isDark))
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                dayCard.addView(WeatherIconView(this).apply { setCondition(d.weatherCode, true) },
                    LinearLayout.LayoutParams(dp(28f), dp(28f)).apply {
                        topMargin = dp(3f)
                        bottomMargin = dp(3f)
                    })
                dayCard.addView(TextView(this).apply {
                    text = "${d.tempMax}° / ${d.tempMin}°"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(GlassTheme.inkPrimary(isDark))
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                dayCard.addView(TextView(this).apply {
                    text = "Yağış %${d.precipProb}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(GlassTheme.inkTertiary(isDark))
                })
                row.addView(dayCard)
            }
            panel.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12f) })
        }

        val refreshBtn = makeModalButton("Şimdi Yenile", QuickIconView.IconType.REFRESH) {
            closeModal()
            refreshWeatherAsync(silent = false)
        }
        panel.addView(refreshBtn)
        openModal(panel, refreshBtn)
    }

    private fun showAppOptionsModal(app: AppItem) {
        val panel = makeModalPanel(390f)
        panel.addView(TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12f) })

        val currentPins = pinnedApps.map { it.packageName }.toMutableList()
        val pinIndex = currentPins.indexOf(app.packageName)

        val pinBtn = makeModalButton(
            if (pinIndex >= 0) "Favorilerden Çıkar" else "Favorilere Sabitle",
            QuickIconView.IconType.STAR,
            if (pinIndex >= 0) GlassTheme.ACCENT_AMBER else GlassTheme.accentPrimary(isDark)
        ) {
            if (pinIndex >= 0) currentPins.removeAt(pinIndex) else currentPins.add(app.packageName)
            prefs.savePinnedPackages(currentPins)
            closeModal()
            reloadAppsAndInputsAsync()
        }
        panel.addView(pinBtn)

        if (pinIndex > 0) {
            panel.addView(makeModalButton("Sola Taşı", QuickIconView.IconType.LEFT) {
                currentPins.removeAt(pinIndex)
                currentPins.add(pinIndex - 1, app.packageName)
                prefs.savePinnedPackages(currentPins)
                closeModal()
                reloadAppsAndInputsAsync()
            })
        }
        if (pinIndex >= 0 && pinIndex < currentPins.size - 1) {
            panel.addView(makeModalButton("Sağa Taşı", QuickIconView.IconType.RIGHT) {
                currentPins.removeAt(pinIndex)
                currentPins.add(pinIndex + 1, app.packageName)
                prefs.savePinnedPackages(currentPins)
                closeModal()
                reloadAppsAndInputsAsync()
            })
        }

        panel.addView(makeModalButton("Uygulamayı Gizle", QuickIconView.IconType.EYE_OFF, GlassTheme.ACCENT_AMBER) {
            prefs.hidePackage(app.packageName)
            closeModal()
            reloadAppsAndInputsAsync()
            toast("${app.label} gizlendi (Ayarlar'dan geri açılabilir)")
        })

        panel.addView(makeModalButton("Uygulama Bilgisi", QuickIconView.IconType.INFO) {
            closeModal()
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${app.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Throwable) {
                toast("Uygulama bilgisi açılamadı")
            }
        })

        panel.addView(makeModalButton("Uygulamayı Kaldır", QuickIconView.IconType.TRASH, GlassTheme.ACCENT_RED) {
            closeModal()
            try {
                startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Throwable) {
                toast("Kaldırma ekranı açılamadı")
            }
        })

        openModal(panel, pinBtn)
    }

    private fun showAllAppsModal() {
        val all = (pinnedApps + otherApps).distinctBy { it.packageName }
        val panel = makeModalPanel(740f)
        panel.addView(TextView(this).apply {
            text = "Tüm Uygulamalar (${all.size})"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4f) })

        panel.addView(TextView(this).apply {
            text = "Açmak için OK, favorilere eklemek veya gizlemek için OK basılı tut."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(GlassTheme.inkSecondary(isDark))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12f) })

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(6f), dp(8f), dp(6f), dp(8f))
        }

        val cols = 4
        var firstFocus: View? = null
        all.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10f) }
            }
            chunk.forEach { app ->
                val card = buildDrawerAppCard(app, inModal = true)
                if (firstFocus == null) firstFocus = card
                row.addView(card)
            }
            repeat(cols - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(82f), 1f).apply {
                    leftMargin = dp(4f)
                    rightMargin = dp(4f)
                })
            }
            grid.addView(row)
        }
        scroll.addView(grid)
        panel.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(336f)
        ))

        openModal(panel, firstFocus)
    }

    private fun buildDrawerAppCard(app: AppItem, inModal: Boolean = true): View {
        val glass = makeGlass(
            cornerRadiusPx = dpF(if (inModal) 16f else 20f),
            shadowPadPx = dpF(4f),
            accentColor = app.accentColor,
            cornerWash = true
        )
        val cardH = if (inModal) 82f else 96f
        val iconSize = if (inModal) 32f else 40f
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = glass
            isFocusable = true
            isClickable = true
            isLongClickable = true
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(0, dp(cardH), 1f).apply {
                leftMargin = dp(if (inModal) 4f else 5f)
                rightMargin = dp(if (inModal) 4f else 5f)
            }
        }
        col.addView(ImageView(this).apply {
            if (app.icon != null) setImageDrawable(app.icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = roundedOutline(dpF(if (inModal) 9f else 12f))
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(iconSize), dp(iconSize)).apply { bottomMargin = dp(6f) })
        col.addView(TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (inModal) 11f else 11.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.06f, liftDp = 3f)
            if (hasFocus && !inModal) {
                backdropView.setFocusAmbientColor(app.accentColor, 0.75f)
            }
        }
        col.setOnClickListener {
            if (inModal) closeModal()
            launchAndRecordApp(app)
        }
        col.setOnLongClickListener { showAppOptionsModal(app); true }
        return col
    }

    private fun makeSettingsDivider(): View {
        return View(this).apply {
            setBackgroundColor(GlassTheme.dividerColor(isDark))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                topMargin = dp(8f)
                bottomMargin = dp(10f)
            }
        }
    }

    private fun makeSettingsSubheader(title: String): TextView {
        return TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7f) }
        }
    }

    private fun showSettingsModal() {
        val panel = makeModalPanel(510f)
        panel.addView(TextView(this).apply {
            text = "CamTV Ayarları"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(3f) })

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        var firstFocus: View? = null

        // Quick Ambient Mode launch button
        val ambientNowBtn = makeModalButton("Bekleme Modunu Şimdi Başlat", QuickIconView.IconType.CLOCK) {
            closeModal()
            mainHandler.postDelayed({ enterAmbientMode() }, 180L)
        }
        firstFocus = ambientNowBtn
        list.addView(ambientNowBtn)

        list.addView(makeSettingsDivider())
        list.addView(makeSettingsSubheader("Açık ve Koyu Cam Temaları"))

        val currentSel = prefs.getPalette()
        GlassPalette.values().forEach { pal ->
            val selected = pal == currentSel
            val iconType = when {
                pal == GlassPalette.AUTO -> null
                pal.isDark -> QuickIconView.IconType.MOON
                else -> QuickIconView.IconType.SUN
            }
            list.addView(makeModalButton(
                if (selected) "✓  ${pal.title}" else pal.title,
                iconType,
                if (selected) GlassTheme.ACCENT_GREEN else GlassTheme.accentPrimary(isDark)
            ) {
                prefs.savePalette(pal)
                applyThemeAndRebuild()
                toast("Tema: ${pal.title}")
            })
        }

        list.addView(makeSettingsDivider())
        list.addView(makeSettingsSubheader("Cam Saydamlığı"))

        val curOpacity = prefs.getGlassOpacity()
        GlassOpacityMode.values().forEach { op ->
            val sel = op == curOpacity
            list.addView(makeModalButton(
                if (sel) "✓  ${op.title}" else op.title,
                null,
                if (sel) GlassTheme.ACCENT_GREEN else GlassTheme.accentPrimary(isDark)
            ) {
                prefs.saveGlassOpacity(op)
                applyThemeAndRebuild()
                toast("Cam saydamlığı: ${op.title}")
            })
        }

        list.addView(makeSettingsDivider())
        list.addView(makeSettingsSubheader("Dinamik Logo Gradyeni"))

        val curDyn = prefs.getDynamicBgIntensity()
        DynamicBgIntensity.values().forEach { lvl ->
            val sel = lvl == curDyn
            list.addView(makeModalButton(
                if (sel) "✓  ${lvl.title}" else lvl.title,
                null,
                if (sel) GlassTheme.ACCENT_GREEN else GlassTheme.accentPrimary(isDark)
            ) {
                prefs.saveDynamicBgIntensity(lvl)
                backdropView.setDynamicIntensity(lvl)
                toast("Dinamik arka plan: ${lvl.title}")
                closeModal()
            })
        }

        list.addView(makeSettingsDivider())
        list.addView(makeSettingsSubheader("Bekleme Modu (Otomatik Saat & Hava Durumu)"))

        val curAmbient = prefs.getAmbientTimeout()
        AmbientTimeout.values().forEach { mode ->
            val sel = mode == curAmbient
            list.addView(makeModalButton(
                if (sel) "✓  ${mode.title}" else mode.title,
                QuickIconView.IconType.CLOCK,
                if (sel) GlassTheme.ACCENT_GREEN else GlassTheme.accentPrimary(isDark)
            ) {
                prefs.saveAmbientTimeout(mode)
                resetAmbientTimer()
                toast("Bekleme modu: ${mode.title}")
                closeModal()
            })
        }

        list.addView(makeSettingsDivider())

        val hiddenCount = prefs.getHiddenPackages().size
        if (hiddenCount > 0) {
            list.addView(makeModalButton(
                "Gizlenen Uygulamaları Göster ($hiddenCount)",
                QuickIconView.IconType.EYE_OFF,
                GlassTheme.ACCENT_AMBER
            ) {
                prefs.unhideAllPackages()
                closeModal()
                reloadAppsAndInputsAsync()
                toast("Gizlenen tüm uygulamalar geri getirildi")
            })
        }

        val globalVolActive = VolumeAccessibilityService.isRunning
        list.addView(makeModalButton(
            if (globalVolActive) "✓  Global Ses Çubuğu (Tüm Uygulamalarda Aktif)"
            else "Global Ses Çubuğu (Tüm Uygulamalar · Aç)",
            QuickIconView.IconType.VOLUME,
            if (globalVolActive) GlassTheme.ACCENT_GREEN else GlassTheme.accentPrimary(isDark)
        ) {
            closeModal()
            openSystemIntent(Settings.ACTION_ACCESSIBILITY_SETTINGS, Settings.ACTION_SETTINGS)
        })

        list.addView(makeModalButton("Android TV Sistem Ayarları", QuickIconView.IconType.SETTINGS) {
            closeModal()
            openSystemIntent(Settings.ACTION_SETTINGS, Settings.ACTION_SETTINGS)
        })

        list.addView(makeModalButton("Varsayılan Ana Ekran Seçimi", QuickIconView.IconType.TV) {
            closeModal()
            openSystemIntent(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_SETTINGS)
        })

        list.addView(makeModalButton("Atakum Hava Durumunu Yenile", QuickIconView.IconType.REFRESH) {
            closeModal()
            refreshWeatherAsync(silent = false)
        })

        list.addView(makeModalButton("Favori Sıralamasını Sıfırla", QuickIconView.IconType.STAR, GlassTheme.ACCENT_AMBER) {
            prefs.resetPins()
            closeModal()
            reloadAppsAndInputsAsync()
            toast("Favoriler varsayılana döndürüldü")
        })

        list.addView(TextView(this).apply {
            text = "CamTV v2.2.0 · Vestel Google TV (Android 11) · Samsun, Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            gravity = Gravity.CENTER
            setPadding(0, dp(10f), 0, 0)
        })

        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(360f)
        ))

        openModal(panel, firstFocus)
    }

    private fun openSystemIntent(primaryAction: String, fallbackAction: String) {
        try {
            startActivity(Intent(primaryAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            try {
                startActivity(Intent(fallbackAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {
                toast("Bu ayar ekranı TV tarafından desteklenmiyor")
            }
        }
    }

    private fun roundedOutline(radiusPx: Float): ViewOutlineProvider {
        return object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
    }

    private fun matchWrap(bottom: Float = 0f): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            if (bottom > 0f) bottomMargin = dp(bottom)
        }
    }

    private fun dp(value: Float): Int = GlassTheme.dpInt(this, value)
    private fun dpF(value: Float): Float = GlassTheme.dp(this, value)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
