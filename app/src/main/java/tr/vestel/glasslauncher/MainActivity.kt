package tr.vestel.glasslauncher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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

    private lateinit var prefs: PrefsStore
    private lateinit var appRepo: AppRepository
    private lateinit var inputRepo: TvInputRepository
    private lateinit var weatherRepo: WeatherRepository
    private lateinit var audioManager: AudioManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private lateinit var rootFrame: FrameLayout
    private lateinit var backdropView: LiquidBackdropView
    private lateinit var favoritesRow: LinearLayout
    private lateinit var inputsRow: LinearLayout
    private lateinit var othersRow: LinearLayout
    private lateinit var overlayHost: FrameLayout
    private lateinit var volumeHudView: VolumeHudView

    private lateinit var clockText: TextView
    private lateinit var dateText: TextView
    private lateinit var weatherTempText: TextView
    private lateinit var weatherDescText: TextView
    private lateinit var weatherIconView: WeatherIconView
    private lateinit var wifiDotView: View
    private lateinit var muteIconView: QuickIconView
    private lateinit var controlCaptionText: TextView
    private lateinit var focusAppTitleText: TextView

    private var activePalette: GlassPalette = GlassPalette.MORNING_PEARL
    private var isDark: Boolean = false

    private var pinnedApps: List<AppItem> = emptyList()
    private var otherApps: List<AppItem> = emptyList()
    private var tvInputs: List<TvInputItem> = emptyList()
    private var currentWeather: WeatherData? = null
    private var firstFavoriteView: View? = null
    private var lastFocusedBeforeModal: View? = null

    private var volumeBarFill: View? = null
    private var volumePercentText: TextView? = null
    private var volumeMuteLabel: TextView? = null

    private val clockFormat = SimpleDateFormat("HH:mm", Locale("tr", "TR"))
    private val dateFormat = SimpleDateFormat("d MMMM EEEE", Locale("tr", "TR"))

    private val clockTick = object : Runnable {
        override fun run() {
            updateClockAndStatus()
            // Re-check AUTO day/night switch every tick
            if (prefs.getPalette() == GlassPalette.AUTO) {
                val resolved = GlassTheme.resolveActivePalette(GlassPalette.AUTO)
                if (resolved.isDark != isDark) {
                    applyThemeAndRebuild()
                }
            }
            mainHandler.postDelayed(this, 15_000L)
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
        isDark = activePalette.isDark
    }

    private fun applyThemeAndRebuild() {
        syncActivePalette()
        applyImmersiveUi()
        buildRootLayout()
        updateClockAndStatus()
        applyWeatherToHeader(currentWeather)
        renderFavorites()
        renderInputs()
        renderOthers()
        backdropView.startAmbientAnimation()
        mainHandler.post { firstFavoriteView?.requestFocus() }
    }

    override fun onResume() {
        super.onResume()
        val prevDark = isDark
        val prevId = activePalette.id
        syncActivePalette()
        if (prevDark != isDark || prevId != activePalette.id) {
            applyThemeAndRebuild()
        } else {
            applyImmersiveUi()
            backdropView.setPalette(prefs.getPalette())
            backdropView.startAmbientAnimation()
        }
        updateClockAndStatus()
        updateVolumeOverlayUi()
        mainHandler.removeCallbacks(clockTick)
        mainHandler.post(clockTick)
        mainHandler.removeCallbacks(weatherRefreshTick)
        mainHandler.postDelayed(weatherRefreshTick, 60_000L)
    }

    override fun onPause() {
        backdropView.stopAmbientAnimation()
        mainHandler.removeCallbacks(clockTick)
        mainHandler.removeCallbacks(weatherRefreshTick)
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
        if (overlayHost.childCount > 0) {
            closeModal()
        }
        firstFavoriteView?.requestFocus()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (overlayHost.childCount > 0) {
            closeModal()
            return
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val recentlyIntercepted =
            android.os.SystemClock.uptimeMillis() - VolumeAccessibilityService.lastKeyInterceptMs < 120L
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (!recentlyIntercepted) {
                    adjustTvVolume(AudioManager.ADJUST_RAISE)
                }
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (!recentlyIntercepted) {
                    adjustTvVolume(AudioManager.ADJUST_LOWER)
                }
                return true
            }
            KeyEvent.KEYCODE_VOLUME_MUTE -> {
                if (!recentlyIntercepted) {
                    adjustTvVolume(AudioManager.ADJUST_TOGGLE_MUTE)
                }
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
            // flags = 0 suppresses Vestel/Android's heavy laggy stock volume overlay
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val muted = cur == 0 || audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
            volumeHudView.showVolume(cur, max, muted)
            updateVolumeOverlayUi()
            updateClockAndStatus()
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

    private fun buildRootLayout() {
        rootFrame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        // Layer 1: Living pastel (Light) or deep smoked aurora (Dark) backdrop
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

        // Layer 2: Tuned to fit effortlessly inside 1080p TV (960x540dp) with ~48dp breathing room
        val mainScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipChildren = false
            clipToPadding = false
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(36f), dp(20f), dp(36f), dp(18f))
        }

        // Header Bar (~72dp)
        content.addView(buildHeaderBar(), matchWrap(bottom = 14f))

        // Favorites section
        val favHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), dp(5f))
        }
        favHeader.addView(makeSectionTitle("Favori Uygulamalar"))

        focusAppTitleText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(GlassTheme.accentPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(10f), 0, 0, 0)
            text = ""
        }
        favHeader.addView(focusAppTitleText)
        favHeader.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val hintText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            text = "OK basılı tut: Düzenle"
        }
        favHeader.addView(hintText)
        content.addView(favHeader, matchWrap())

        val favScroll = makeHorizontalStrip()
        favoritesRow = makeStripLinear()
        favScroll.addView(favoritesRow)
        content.addView(favScroll, matchWrap(bottom = 12f))

        // TV Inputs & HDMI section
        val inputsTitle = makeSectionTitle("Canlı TV ve Girişler").apply {
            setPadding(dp(4f), 0, 0, dp(5f))
        }
        content.addView(inputsTitle, matchWrap())

        val inputsScroll = makeHorizontalStrip()
        inputsRow = makeStripLinear()
        inputsScroll.addView(inputsRow)
        content.addView(inputsScroll, matchWrap(bottom = 12f))

        // Other Installed Apps section
        val otherTitle = makeSectionTitle("Diğer Uygulamalar").apply {
            setPadding(dp(4f), 0, 0, dp(5f))
        }
        content.addView(otherTitle, matchWrap())

        val othersScroll = makeHorizontalStrip()
        othersRow = makeStripLinear()
        othersScroll.addView(othersRow)
        content.addView(othersScroll, matchWrap())

        mainScroll.addView(
            content,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        rootFrame.addView(
            mainScroll,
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

        // Layer 4: Zero-lag 60fps Floating Liquid Glass Volume HUD
        volumeHudView = VolumeHudView(this).apply {
            applyTheme(isDark)
        }
        rootFrame.addView(
            volumeHudView,
            FrameLayout.LayoutParams(
                dp(340f),
                dp(58f),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(20f)
            }
        )

        setContentView(rootFrame)
    }

    private fun buildHeaderBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val accent = GlassTheme.accentPrimary(isDark)
        val weatherGlass = LiquidGlassDrawable(
            cornerRadiusPx = dpF(24f),
            shadowPadPx = dpF(7f),
            accentColor = accent,
            strongGlass = true,
            darkMode = isDark
        )
        val infoPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = weatherGlass
            isFocusable = true
            isClickable = true
            setPadding(dp(20f), dp(10f), dp(22f), dp(10f))
        }

        val clockCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        clockText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            includeFontPadding = false
            letterSpacing = -0.02f
            text = "00:00"
        }
        dateText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            setPadding(0, dp(2f), 0, 0)
            text = "26 Aralık Cumartesi"
        }
        clockCol.addView(clockText)
        clockCol.addView(dateText)
        infoPill.addView(clockCol)

        val div = View(this).apply {
            setBackgroundColor(GlassTheme.dividerColor(isDark))
        }
        infoPill.addView(div, LinearLayout.LayoutParams(dp(1f), dp(36f)).apply {
            leftMargin = dp(18f)
            rightMargin = dp(16f)
        })

        weatherIconView = WeatherIconView(this)
        infoPill.addView(weatherIconView, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
            rightMargin = dp(10f)
        })

        val weatherCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        weatherTempText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            text = "--°"
        }
        weatherDescText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            includeFontPadding = false
            setPadding(0, dp(2f), 0, 0)
            text = "Samsun, Atakum"
        }
        weatherCol.addView(weatherTempText)
        weatherCol.addView(weatherDescText)
        infoPill.addView(weatherCol)

        infoPill.setOnFocusChangeListener { v, hasFocus ->
            weatherGlass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.04f, liftDp = 3f)
            if (hasFocus) {
                backdropView.setFocusAmbientColor(accent, if (isDark) 0.22f else 0.14f)
            }
        }
        infoPill.setOnClickListener {
            showWeatherModal()
        }

        bar.addView(infoPill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        // Right: Quick Control Center Capsule (includes 1-tap Light/Dark toggle!)
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            clipChildren = false
            clipToPadding = false
        }

        val controlsGlass = LiquidGlassDrawable(
            cornerRadiusPx = dpF(26f),
            shadowPadPx = dpF(7f),
            accentColor = accent,
            strongGlass = true,
            darkMode = isDark
        )
        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = controlsGlass
            clipChildren = false
            clipToPadding = false
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }

        val (modeBtn, _) = makeControlButton(
            if (isDark) QuickIconView.IconType.SUN else QuickIconView.IconType.MOON,
            if (isDark) "Açık Mod" else "Koyu Mod"
        ) {
            val next = if (isDark) GlassPalette.MORNING_PEARL else GlassPalette.MIDNIGHT_GLASS
            prefs.savePalette(next)
            applyThemeAndRebuild()
            toast(if (next.isDark) "Koyu cam modu etkin" else "Açık cam modu etkin")
        }
        capsule.addView(modeBtn)

        val (wifiBtn, wifiDot) = makeControlButton(QuickIconView.IconType.WIFI, "Wi-Fi", showDot = true) {
            openSystemIntent(Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_SETTINGS)
        }
        wifiDotView = wifiDot!!
        capsule.addView(wifiBtn)

        val (btBtn, _) = makeControlButton(QuickIconView.IconType.BLUETOOTH, "Bluetooth") {
            openSystemIntent(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SETTINGS)
        }
        capsule.addView(btBtn)

        val (volBtn, _) = makeControlButton(QuickIconView.IconType.VOLUME, "Ses Kontrol") {
            showVolumeModal()
        }
        muteIconView = volBtn.tag as QuickIconView
        capsule.addView(volBtn)

        val (appsBtn, _) = makeControlButton(QuickIconView.IconType.GRID, "Tüm Uygulamalar") {
            showAllAppsModal()
        }
        capsule.addView(appsBtn)

        val (setBtn, _) = makeControlButton(QuickIconView.IconType.SETTINGS, "Ayarlar") {
            showSettingsModal()
        }
        capsule.addView(setBtn)

        rightCol.addView(capsule)

        controlCaptionText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(1f), dp(12f), 0)
            text = " "
        }
        rightCol.addView(controlCaptionText)

        bar.addView(rightCol)
        return bar
    }

    private fun makeControlButton(
        iconType: QuickIconView.IconType,
        caption: String,
        showDot: Boolean = false,
        onClick: () -> Unit
    ): Pair<FrameLayout, View?> {
        val accent = GlassTheme.accentPrimary(isDark)
        val btnBg = LiquidGlassDrawable(
            cornerRadiusPx = dpF(17f),
            shadowPadPx = dpF(2f),
            accentColor = accent,
            darkMode = isDark
        )
        val btn = FrameLayout(this).apply {
            background = btnBg
            isFocusable = true
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(42f), dp(42f)).apply {
                leftMargin = dp(3f)
                rightMargin = dp(3f)
            }
        }
        val icon = QuickIconView(this, iconType).apply {
            setIconColor(GlassTheme.inkPrimary(isDark))
        }
        btn.addView(icon, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
        btn.tag = icon

        var dotView: View? = null
        if (showDot) {
            dotView = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(GlassTheme.ACCENT_GREEN)
                }
            }
            btn.addView(dotView, FrameLayout.LayoutParams(dp(7f), dp(7f), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6f)
                rightMargin = dp(6f)
            })
        }

        btn.setOnFocusChangeListener { v, hasFocus ->
            btnBg.setFocusedState(hasFocus)
            icon.setIconColor(if (hasFocus) accent else GlassTheme.inkPrimary(isDark))
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.12f, liftDp = 2f)
            controlCaptionText.text = if (hasFocus) caption else " "
            if (hasFocus) {
                backdropView.setFocusAmbientColor(accent, if (isDark) 0.22f else 0.14f)
            }
        }
        btn.setOnClickListener { onClick() }
        return Pair(btn, dotView)
    }

    private fun makeSectionTitle(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.01f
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

    private fun reloadAppsAndInputsAsync() {
        ioExecutor.execute {
            val (pinned, others) = appRepo.loadApps()
            val inputs = inputRepo.loadInputs()
            mainHandler.post {
                val hadFocus = currentFocus
                pinnedApps = pinned
                otherApps = others
                tvInputs = inputs
                renderFavorites()
                renderInputs()
                renderOthers()
                if (hadFocus == null || !hadFocus.isShown) {
                    firstFavoriteView?.requestFocus()
                }
            }
        }
    }

    private fun renderFavorites() {
        favoritesRow.removeAllViews()
        firstFavoriteView = null

        if (pinnedApps.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Henüz sabitlenmiş uygulama yok. Tüm Uygulamalar'dan ekleyebilirsin."
                setTextColor(GlassTheme.inkSecondary(isDark))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(16f), dp(24f), dp(16f), dp(24f))
            }
            favoritesRow.addView(empty)
            return
        }

        pinnedApps.forEachIndexed { idx, app ->
            val card = buildAppCard(app, large = true)
            if (idx == 0) firstFavoriteView = card
            favoritesRow.addView(card)
        }

        favoritesRow.addView(
            buildActionTile(
                title = "Uygulama Ekle",
                subtitle = "Tüm Liste",
                icon = QuickIconView.IconType.PLUS,
                widthDp = 112f,
                heightDp = 108f
            ) { showAllAppsModal() }
        )
    }

    private fun renderInputs() {
        inputsRow.removeAllViews()
        tvInputs.forEach { input ->
            inputsRow.addView(buildInputCard(input))
        }
    }

    private fun renderOthers() {
        othersRow.removeAllViews()
        val preview = otherApps.take(12)
        preview.forEach { app ->
            othersRow.addView(buildAppCard(app, large = false))
        }
        if (otherApps.size > preview.size || otherApps.isEmpty()) {
            othersRow.addView(
                buildActionTile(
                    title = "Tümü (${otherApps.size + pinnedApps.size})",
                    subtitle = "Aç",
                    icon = QuickIconView.IconType.GRID,
                    widthDp = 118f,
                    heightDp = 74f
                ) { showAllAppsModal() }
            )
        }
    }

    private fun buildAppCard(app: AppItem, large: Boolean): View {
        val cardW = if (large) dp(162f) else dp(132f)
        val cardH = if (large) dp(108f) else dp(74f)
        val radius = dpF(if (large) 20f else 16f)
        val pad = dpF(if (large) 6f else 4.5f)

        val glass = LiquidGlassDrawable(
            cornerRadiusPx = radius,
            shadowPadPx = pad,
            accentColor = app.accentColor,
            darkMode = isDark,
            cornerWash = true
        )

        val container = FrameLayout(this).apply {
            background = glass
            isFocusable = true
            isClickable = true
            isLongClickable = true
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(cardW, cardH).apply {
                rightMargin = dp(if (large) 11f else 9f)
            }
        }

        val innerPad = pad.toInt() + dp(if (large) 7f else 5f)
        if (app.banner != null && large) {
            val imgWrap = FrameLayout(this).apply {
                outlineProvider = roundedOutline(dpF(14f))
                clipToOutline = true
            }
            val bannerImg = ImageView(this).apply {
                setImageDrawable(app.banner)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            imgWrap.addView(bannerImg, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                setMargins(innerPad, innerPad, innerPad, innerPad + dp(13f))
            }
            container.addView(imgWrap, lp)

            val label = TextView(this).apply {
                text = app.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(GlassTheme.inkPrimary(isDark))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            container.addView(label, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply {
                setMargins(dp(10f), 0, dp(10f), pad.toInt() + dp(5f))
            })
        } else {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(innerPad, innerPad - dp(1f), innerPad, innerPad - dp(1f))
            }

            // Option C: clean frameless logo floating directly on the corner-washed frosted glass
            val iconSize = dp(if (large) 44f else 28f)
            val iconView = ImageView(this).apply {
                if (app.icon != null) setImageDrawable(app.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            col.addView(iconView, LinearLayout.LayoutParams(iconSize, iconSize).apply {
                bottomMargin = dp(if (large) 8f else 5f)
            })

            val label = TextView(this).apply {
                text = app.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (large) 12.5f else 11f)
                setTextColor(GlassTheme.inkPrimary(isDark))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            col.addView(label, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            container.addView(col, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        if (app.isPinned && large) {
            val pinBadge = QuickIconView(this, QuickIconView.IconType.STAR).apply {
                setIconColor(GlassTheme.withAlpha(app.accentColor, if (isDark) 0.95f else 0.85f))
            }
            container.addView(pinBadge, FrameLayout.LayoutParams(dp(11f), dp(11f), Gravity.TOP or Gravity.END).apply {
                topMargin = pad.toInt() + dp(5f)
                rightMargin = pad.toInt() + dp(7f)
            })
        }

        container.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = if (large) 1.07f else 1.06f, liftDp = if (large) 6f else 4f)
            if (hasFocus) {
                focusAppTitleText.text = if (app.isPinned) "• ${app.label}" else ""
                backdropView.setFocusAmbientColor(app.accentColor, if (isDark) 0.28f else 0.20f)
            }
        }

        container.setOnClickListener {
            if (!appRepo.launchApp(app)) toast("${app.label} açılamadı")
        }
        container.setOnLongClickListener {
            showAppOptionsModal(app)
            true
        }
        return container
    }

    private fun buildInputCard(input: TvInputItem): View {
        val accent = if (input.kind == TvInputKind.TUNER) GlassTheme.ACCENT_TEAL else GlassTheme.accentPrimary(isDark)
        val glass = LiquidGlassDrawable(
            cornerRadiusPx = dpF(16f),
            shadowPadPx = dpF(4.5f),
            accentColor = accent,
            darkMode = isDark
        )
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass
            isFocusable = true
            isClickable = true
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(dp(174f), dp(62f)).apply {
                rightMargin = dp(10f)
            }
        }

        val iconBg = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(GlassTheme.withAlpha(accent, if (isDark) 0.24f else 0.14f))
            }
        }
        val icon = QuickIconView(
            this,
            if (input.kind == TvInputKind.TUNER) QuickIconView.IconType.TV else QuickIconView.IconType.HDMI
        ).apply { setIconColor(accent) }
        iconBg.addView(icon, FrameLayout.LayoutParams(dp(19f), dp(19f), Gravity.CENTER))
        card.addView(iconBg, LinearLayout.LayoutParams(dp(34f), dp(34f)).apply {
            rightMargin = dp(11f)
        })

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = input.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, 0)
        }
        if (input.isConnected) {
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(GlassTheme.ACCENT_GREEN)
                }
            }
            subRow.addView(dot, LinearLayout.LayoutParams(dp(6f), dp(6f)).apply {
                rightMargin = dp(5f)
            })
        }
        val sub = TextView(this).apply {
            text = input.subLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(if (input.isConnected) GlassTheme.ACCENT_GREEN else GlassTheme.inkTertiary(isDark))
            includeFontPadding = false
            maxLines = 1
        }
        subRow.addView(sub)
        textCol.addView(title)
        textCol.addView(subRow)
        card.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        card.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.06f, liftDp = 4f)
            if (hasFocus) {
                backdropView.setFocusAmbientColor(accent, if (isDark) 0.24f else 0.16f)
            }
        }
        card.setOnClickListener {
            if (!inputRepo.launchInput(input)) {
                toast("${input.label} girişi TV tarafından açılamadı")
            }
        }
        return card
    }

    private fun buildActionTile(
        title: String,
        subtitle: String,
        icon: QuickIconView.IconType,
        widthDp: Float,
        heightDp: Float,
        onClick: () -> Unit
    ): View {
        val accent = GlassTheme.accentPrimary(isDark)
        val glass = LiquidGlassDrawable(
            cornerRadiusPx = dpF(18f),
            shadowPadPx = dpF(4.5f),
            accentColor = accent,
            darkMode = isDark
        )
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = glass
            isFocusable = true
            isClickable = true
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp)).apply {
                rightMargin = dp(9f)
            }
        }
        val ic = QuickIconView(this, icon).apply { setIconColor(accent) }
        col.addView(ic, LinearLayout.LayoutParams(dp(22f), dp(22f)).apply { bottomMargin = dp(5f) })
        col.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            gravity = Gravity.CENTER
            maxLines = 1
        })
        col.addView(TextView(this).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            includeFontPadding = false
            setPadding(0, dp(2f), 0, 0)
            gravity = Gravity.CENTER
        })
        col.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.07f, liftDp = 4f)
        }
        col.setOnClickListener { onClick() }
        return col
    }

    // -------------------------------------------------------------------------
    // Weather & Status
    // -------------------------------------------------------------------------

    private fun updateClockAndStatus() {
        val now = Date()
        clockText.text = clockFormat.format(now)
        dateText.text = dateFormat.format(now)
            .replaceFirstChar { it.uppercase(Locale("tr", "TR")) }

        val online = isNetworkConnected()
        (wifiDotView.background as? GradientDrawable)?.setColor(
            if (online) GlassTheme.ACCENT_GREEN else GlassTheme.ACCENT_RED
        )

        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val muted = curVol == 0 || audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
        muteIconView.setIcon(if (muted) QuickIconView.IconType.MUTE else QuickIconView.IconType.VOLUME)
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
            weatherTempText.text = "--°"
            weatherDescText.text = "Samsun, Atakum"
            return
        }
        weatherIconView.setCondition(data.weatherCode, data.isDay)
        weatherTempText.text = "${data.temperatureC}°"
        weatherDescText.text = "Atakum · ${WeatherRepository.describeCode(data.weatherCode)}"
    }

    // -------------------------------------------------------------------------
    // Liquid Glass Modals (Light & Dark aware, D-Pad safe)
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
        volumeBarFill = null
        volumePercentText = null
        volumeMuteLabel = null
        overlayHost.animate().alpha(0f).setDuration(150L).withEndAction {
            overlayHost.removeAllViews()
            overlayHost.visibility = View.GONE
            lastFocusedBeforeModal?.requestFocus()
            lastFocusedBeforeModal = null
        }.start()
    }

    private fun makeModalPanel(widthDp: Float): LinearLayout {
        val glass = LiquidGlassDrawable(
            cornerRadiusPx = dpF(26f),
            shadowPadPx = dpF(12f),
            accentColor = GlassTheme.accentPrimary(isDark),
            strongGlass = true,
            darkMode = isDark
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
        val bg = LiquidGlassDrawable(
            cornerRadiusPx = dpF(15f),
            shadowPadPx = dpF(3f),
            accentColor = accent,
            darkMode = isDark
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

    private fun showVolumeModal() {
        val accent = GlassTheme.accentPrimary(isDark)
        val panel = makeModalPanel(390f)
        panel.addView(TextView(this).apply {
            text = "Ses Kontrol"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12f) })

        val pct = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(accent)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            gravity = Gravity.CENTER
        }
        volumePercentText = pct
        panel.addView(pct, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10f) })

        val track = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpF(8f)
                setColor(GlassTheme.trackColor(isDark))
            }
        }
        val fill = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpF(8f)
                setColor(accent)
            }
        }
        volumeBarFill = fill
        track.addView(fill, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        panel.addView(track, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(13f)
        ).apply { bottomMargin = dp(16f) })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val minusBtn = makeSquareModalButton(QuickIconView.IconType.MINUS) {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            updateVolumeOverlayUi()
            updateClockAndStatus()
        }
        val plusBtn = makeSquareModalButton(QuickIconView.IconType.PLUS) {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            updateVolumeOverlayUi()
            updateClockAndStatus()
        }
        val muteBtn = makeModalButton("Sessiz", QuickIconView.IconType.MUTE) {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
            updateVolumeOverlayUi()
            updateClockAndStatus()
        }
        volumeMuteLabel = muteBtn.getChildAt(1) as? TextView
        muteBtn.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(10f)
            rightMargin = dp(10f)
        }

        btnRow.addView(minusBtn)
        btnRow.addView(muteBtn)
        btnRow.addView(plusBtn)
        panel.addView(btnRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        updateVolumeOverlayUi()
        openModal(panel, plusBtn)
    }

    private fun makeSquareModalButton(icon: QuickIconView.IconType, onClick: () -> Unit): FrameLayout {
        val accent = GlassTheme.accentPrimary(isDark)
        val bg = LiquidGlassDrawable(dpF(15f), dpF(3f), accent, darkMode = isDark)
        val btn = FrameLayout(this).apply {
            background = bg
            isFocusable = true
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(52f), dp(44f))
        }
        val ic = QuickIconView(this, icon).apply { setIconColor(accent) }
        btn.addView(ic, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
        btn.setOnFocusChangeListener { v, f ->
            bg.setFocusedState(f)
            GlassTheme.animateFocus(v, f, 1.08f, 2f)
        }
        btn.setOnClickListener { onClick() }
        return btn
    }

    private fun updateVolumeOverlayUi() {
        val fill = volumeBarFill ?: return
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val muted = cur == 0 || audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
        val pct = if (muted) 0 else ((cur * 100f) / max).toInt()
        volumePercentText?.text = if (muted) "Sessiz" else "%$pct"
        volumeMuteLabel?.text = if (muted) "Sesi Aç" else "Sessiz"

        val parent = fill.parent as? View ?: return
        parent.post {
            val lp = fill.layoutParams
            lp.width = ((parent.width * pct) / 100f).toInt()
            fill.layoutParams = lp
        }
    }

    private fun showWeatherModal() {
        val panel = makeModalPanel(520f)
        val w = currentWeather

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(WeatherIconView(this).apply {
            setCondition(w?.weatherCode ?: 2, w?.isDay ?: true)
        }, LinearLayout.LayoutParams(dp(60f), dp(60f)).apply { rightMargin = dp(14f) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "Samsun, Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        col.addView(TextView(this).apply {
            text = if (w != null) "${w.temperatureC}°C · ${WeatherRepository.describeCode(w.weatherCode)}" else "Canlı veri bekleniyor..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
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
        ).apply { bottomMargin = dp(16f) })

        if (w != null && w.daily.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            w.daily.forEach { d ->
                val dayCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = LiquidGlassDrawable(dpF(15f), dpF(2f), GlassTheme.accentPrimary(isDark), darkMode = isDark)
                    setPadding(dp(8f), dp(11f), dp(8f), dp(11f))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        leftMargin = dp(3f)
                        rightMargin = dp(3f)
                    }
                }
                dayCard.addView(TextView(this).apply {
                    text = d.dayName
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(GlassTheme.inkPrimary(isDark))
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                })
                dayCard.addView(WeatherIconView(this).apply { setCondition(d.weatherCode, true) },
                    LinearLayout.LayoutParams(dp(32f), dp(32f)).apply {
                        topMargin = dp(4f)
                        bottomMargin = dp(4f)
                    })
                dayCard.addView(TextView(this).apply {
                    text = "${d.tempMax}° / ${d.tempMin}°"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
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
            ).apply { bottomMargin = dp(16f) })
        }

        val refreshBtn = makeModalButton("Şimdi Yenile", QuickIconView.IconType.REFRESH) {
            closeModal()
            refreshWeatherAsync(silent = false)
        }
        panel.addView(refreshBtn)
        openModal(panel, refreshBtn)
    }

    private fun showAppOptionsModal(app: AppItem) {
        val panel = makeModalPanel(380f)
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
            text = "Açmak için OK, favorilere eklemek veya düzenlemek için OK basılı tut."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(GlassTheme.inkSecondary(isDark))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12f) })

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val cols = 4
        var firstFocus: View? = null
        all.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(9f) }
            }
            chunk.forEach { app ->
                val card = buildAppCard(app, large = false)
                card.layoutParams = LinearLayout.LayoutParams(0, dp(82f), 1f).apply {
                    leftMargin = dp(4f)
                    rightMargin = dp(4f)
                }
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
            dp(330f)
        ))

        openModal(panel, firstFocus)
    }

    private fun showSettingsModal() {
        val panel = makeModalPanel(490f)
        panel.addView(TextView(this).apply {
            text = "CamTV Ayarları"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(3f) })

        panel.addView(TextView(this).apply {
            text = "Açık ve Koyu Cam Temaları"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GlassTheme.inkSecondary(isDark))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8f) })

        val currentSel = prefs.getPalette()
        var firstFocus: View? = null

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        GlassPalette.values().forEach { pal ->
            val selected = pal == currentSel
            val iconType = when {
                pal == GlassPalette.AUTO -> null
                pal.isDark -> QuickIconView.IconType.MOON
                else -> QuickIconView.IconType.SUN
            }
            val btn = makeModalButton(
                if (selected) "✓  ${pal.title}" else pal.title,
                iconType,
                if (selected) GlassTheme.ACCENT_GREEN else GlassTheme.accentPrimary(isDark)
            ) {
                prefs.savePalette(pal)
                applyThemeAndRebuild()
                toast("Tema: ${pal.title}")
            }
            if (firstFocus == null) firstFocus = btn
            list.addView(btn)
        }

        list.addView(View(this).apply {
            setBackgroundColor(GlassTheme.dividerColor(isDark))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(8f)
            bottomMargin = dp(10f)
        })

        list.addView(TextView(this).apply {
            text = "Dinamik Logo Gradyeni"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GlassTheme.inkSecondary(isDark))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(7f) })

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

        list.addView(View(this).apply {
            setBackgroundColor(GlassTheme.dividerColor(isDark))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(8f)
            bottomMargin = dp(10f)
        })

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
            text = "CamTV v1.5.1 · Vestel Google TV (Android 11) · Samsun, Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            gravity = Gravity.CENTER
            setPadding(0, dp(10f), 0, 0)
        })

        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(350f)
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
