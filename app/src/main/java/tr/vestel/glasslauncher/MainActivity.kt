package tr.vestel.glasslauncher

import android.app.Activity
import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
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
    private lateinit var cinemaRepo: CinemaBackdropRepository
    private lateinit var watchNextRepo: WatchNextRepository
    private lateinit var soundEngine: UiSoundEngine
    private lateinit var audioManager: AudioManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private lateinit var rootFrame: FrameLayout
    private lateinit var backdropView: LiquidBackdropView
    private lateinit var elasticFocusOverlay: ElasticFocusOverlay
    private lateinit var tabContentHost: FrameLayout
    private lateinit var topBarTooltip: TextView
    private lateinit var overlayHost: FrameLayout
    private lateinit var ambientOverlay: FrameLayout
    private lateinit var volumeHudView: VolumeHudView

    // Top bar views
    private lateinit var wifiDotView: View
    private val navTabViews = mutableMapOf<HomeTab, Pair<TextView, GradientDrawable>>()

    // Editorial Stage views (FOR_YOU tab)
    private var forYouScrollView: ScrollView? = null
    private var stageClockText: TextView? = null
    private var stageDateText: TextView? = null
    private var stageWeatherIcon: WeatherIconView? = null
    private var stageTempText: TextView? = null
    private var stageCityText: TextView? = null
    private var stageRainText: TextView? = null
    private var cinemaCaptionText: TextView? = null
    private var tilesScrollView: HorizontalScrollView? = null
    private var tilesRow: LinearLayout? = null
    private var watchNextScrollView: HorizontalScrollView? = null
    private var watchNextRow: LinearLayout? = null
    private var watchNextItems: List<WatchNextItem> = emptyList()

    // Urbanist embedded font family (assets/fonts/Urbanist-*.ttf)
    private val fontLight: Typeface by lazy { loadFont("fonts/Urbanist-Light.ttf", "sans-serif-light") }
    private val fontRegular: Typeface by lazy { loadFont("fonts/Urbanist-Regular.ttf", "sans-serif") }
    private val fontMedium: Typeface by lazy { loadFont("fonts/Urbanist-Medium.ttf", "sans-serif-medium") }
    private val fontSemiBold: Typeface by lazy { loadFont("fonts/Urbanist-SemiBold.ttf", "sans-serif-medium") }

    private fun loadFont(assetPath: String, fallbackFamily: String): Typeface {
        return try {
            Typeface.createFromAsset(assets, assetPath)
        } catch (_: Throwable) {
            Typeface.create(fallbackFamily, Typeface.NORMAL)
        }
    }

    private fun applyUrbanistRecursive(view: View) {
        if (view is TextView) {
            val tf = view.typeface
            if (tf !== fontLight && tf !== fontMedium && tf !== fontSemiBold && tf !== fontRegular) {
                view.typeface = fontRegular
            }
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                applyUrbanistRecursive(view.getChildAt(i))
            }
        }
    }

    // Ambient overlay views (v2.6.0 Living-Room Cinema Frame)
    private lateinit var ambientPhotoView: ImageView
    private lateinit var ambientClockText: TextView
    private lateinit var ambientDateText: TextView
    private lateinit var ambientWeatherIcon: WeatherIconView
    private lateinit var ambientWeatherText: TextView
    private lateinit var ambientCaptionText: TextView
    private var ambientKenBurnsAnim: android.animation.ValueAnimator? = null

    // Top-bar Dynamic Island Now Playing capsule (v2.6.0)
    private var nowPlayingPill: LinearLayout? = null
    private var nowPlayingEq: MiniEqBarsView? = null
    private var nowPlayingTitle: TextView? = null
    private var nowPlayingPkg: String? = null
    private var savedCinemaBmpBeforeSpotlight: android.graphics.Bitmap? = null
    private var savedCinemaCaptionBeforeSpotlight: String? = null

    // Live Reorder Mode for Favorites dock (v2.7.0)
    private var reorderingPkg: String? = null
    private var reorderBanner: TextView? = null

    private var activePalette: GlassPalette = GlassPalette.MIDNIGHT_GLASS
    private var glassOpacity: GlassOpacityMode = GlassOpacityMode.BALANCED
    private var isDark: Boolean = true
    private var activeTab: HomeTab = HomeTab.FOR_YOU
    private var activeAppFilter: AppCategory = AppCategory.ALL

    private var pinnedApps: List<AppItem> = emptyList()
    private var otherApps: List<AppItem> = emptyList()
    private var tvInputs: List<TvInputItem> = emptyList()
    private var currentWeather: WeatherData? = null
    private var currentCinemaCaption: String = ""

    private var firstTileView: View? = null
    private var firstTabContentView: View? = null
    private var lastFocusedBeforeModal: View? = null
    private var lastFocusedBeforeAmbient: View? = null

    private val clockFormat = SimpleDateFormat("HH:mm", Locale("tr", "TR"))
    private val fullDateFormat = SimpleDateFormat("EEEE, d MMMM", Locale("tr", "TR"))
    private val fullDateYearFormat = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("tr", "TR"))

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

    private val backdropRotateTick = object : Runnable {
        override fun run() {
            if (prefs.getBackdropMode() == BackdropMode.CINEMA) {
                fetchNextCinemaBackdropAsync(silent = true)
                mainHandler.postDelayed(this, prefs.getBackdropInterval().intervalMs)
            }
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
        cinemaRepo = CinemaBackdropRepository(this, prefs)
        watchNextRepo = WatchNextRepository(this, prefs)
        soundEngine = UiSoundEngine(this).apply { enabled = prefs.isUiSoundEnabled() }
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        syncActivePalette()
        applyImmersiveUi()

        currentWeather = weatherRepo.getCached()
        currentCinemaCaption = prefs.getBackdropCaption()

        buildRootLayout()
        updateClockAndStatus()
        applyWeatherToUi(currentWeather)

        reloadAppsAndInputsAsync()
        refreshWeatherAsync(silent = true)
        initCinemaBackdropAsync()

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
        applyWeatherToUi(currentWeather)
        renderActiveTab(focusContent = true)
        initCinemaBackdropAsync()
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
            MediaSessionTrackerService.snapshotActiveSessions(this)
            refreshWatchNextAsync()
        }
        updateClockAndStatus()
        updateNowPlayingPill()
        MediaSessionTrackerService.onActivePlaybackChanged = {
            mainHandler.post { updateNowPlayingPill() }
        }
        mainHandler.removeCallbacks(clockTick)
        mainHandler.post(clockTick)
        mainHandler.removeCallbacks(weatherRefreshTick)
        mainHandler.postDelayed(weatherRefreshTick, 60_000L)
        scheduleBackdropRotation()
        resetAmbientTimer()
    }

    override fun onPause() {
        MediaSessionTrackerService.onActivePlaybackChanged = null
        nowPlayingEq?.setState(false, GlassTheme.ACCENT_GREEN)
        ambientKenBurnsAnim?.cancel()
        backdropView.stopAmbientAnimation()
        mainHandler.removeCallbacks(clockTick)
        mainHandler.removeCallbacks(weatherRefreshTick)
        mainHandler.removeCallbacks(backdropRotateTick)
        mainHandler.removeCallbacks(ambientTimerRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(packageReceiver)
        } catch (_: Throwable) {
        }
        soundEngine.release()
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
            firstTileView?.requestFocus()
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
            if (reorderingPkg != null && !isVolKey) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        soundEngine.playFocusTick()
                        stepReorder(-1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        soundEngine.playFocusTick()
                        stepReorder(1)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN -> return true
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_BACK -> {
                        soundEngine.playSelectClick()
                        exitReorderMode()
                        return true
                    }
                }
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN -> soundEngine.playFocusTick()
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER -> if (event.repeatCount == 0) soundEngine.playSelectClick()
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (reorderingPkg != null) {
            exitReorderMode()
            return
        }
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

    private fun enterReorderMode(packageName: String) {
        reorderingPkg = packageName
        showReorderBanner(true)
        renderObsidianTiles()
        focusTileByPackage(packageName)
    }

    private fun stepReorder(delta: Int) {
        val pkg = reorderingPkg ?: return
        val mutable = pinnedApps.toMutableList()
        val idx = mutable.indexOfFirst { it.packageName == pkg }
        if (idx < 0) return
        val targetIdx = (idx + delta).coerceIn(0, mutable.size - 1)
        if (targetIdx == idx) return
        val item = mutable.removeAt(idx)
        mutable.add(targetIdx, item)
        pinnedApps = mutable
        prefs.savePinnedPackages(mutable.map { it.packageName })
        renderObsidianTiles()
        focusTileByPackage(pkg)
    }

    private fun exitReorderMode() {
        val pkg = reorderingPkg ?: return
        reorderingPkg = null
        showReorderBanner(false)
        renderObsidianTiles()
        focusTileByPackage(pkg)
        toast("Sıralama kaydedildi")
    }

    private fun focusTileByPackage(packageName: String) {
        val row = tilesRow ?: return
        val idx = pinnedApps.indexOfFirst { it.packageName == packageName }
        if (idx in 0 until row.childCount) {
            val v = row.getChildAt(idx)
            mainHandler.post {
                v.requestFocus()
                val sv = tilesScrollView
                if (sv != null) {
                    val targetX = (v.left - dp(40f)).coerceAtLeast(0)
                    sv.smoothScrollTo(targetX, 0)
                }
            }
        }
    }

    private fun showReorderBanner(show: Boolean) {
        if (!show) {
            reorderBanner?.visibility = View.GONE
            return
        }
        if (reorderBanner == null) {
            val tv = TextView(this).apply {
                text = "‹  Taşıma Modu:  ◀ ▶ ile kaydır  ·  OK veya Geri: Bırak  ›"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.WHITE)
                typeface = fontSemiBold
                setPadding(dp(20f), dp(9f), dp(20f), dp(9f))
                background = GradientDrawable().apply {
                    cornerRadius = dpF(20f)
                    setColor(0xEA181C26.toInt())
                    setStroke(dp(1.5f), 0xE6FFFFFF.toInt())
                }
                elevation = dpF(20f)
            }
            rootFrame.addView(
                tv,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                ).apply { topMargin = dp(68f) }
            )
            reorderBanner = tv
        }
        reorderBanner?.visibility = View.VISIBLE
    }

    /** Prevents D-pad Left on the first item or Right on the last item of a horizontal row from jumping to another row/top bar. */
    private fun lockHorizontalEdges(row: ViewGroup) {
        val count = row.childCount
        for (i in 0 until count) {
            val child = row.getChildAt(i)
            child.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (i == 0 && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return@setOnKeyListener true
                    if (i == count - 1 && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener true
                }
                false
            }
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
    // Cinema Backdrop Management (Keyless Cinemeta 16:9 Movie & Series Art)
    // -------------------------------------------------------------------------

    private fun initCinemaBackdropAsync() {
        if (prefs.getBackdropMode() != BackdropMode.CINEMA) {
            backdropView.setCinemaBitmap(null)
            currentCinemaCaption = ""
            cinemaCaptionText?.visibility = View.GONE
            mainHandler.removeCallbacks(backdropRotateTick)
            return
        }
        ioExecutor.execute {
            val cached = cinemaRepo.loadCachedBackdrop()
            if (cached != null) {
                mainHandler.post {
                    if (prefs.getBackdropMode() == BackdropMode.CINEMA) {
                        backdropView.setCinemaBitmap(cached.first)
                        currentCinemaCaption = cached.second
                        updateCinemaCaptionUi()
                    }
                }
            } else {
                val fresh = cinemaRepo.fetchNextBackdropBlocking()
                if (fresh != null) {
                    mainHandler.post {
                        if (prefs.getBackdropMode() == BackdropMode.CINEMA) {
                            backdropView.setCinemaBitmap(fresh.first)
                            currentCinemaCaption = fresh.second
                            updateCinemaCaptionUi()
                        }
                    }
                }
            }
        }
        scheduleBackdropRotation()
    }

    private fun fetchNextCinemaBackdropAsync(silent: Boolean) {
        ioExecutor.execute {
            val fresh = cinemaRepo.fetchNextBackdropBlocking()
            mainHandler.post {
                if (fresh != null && prefs.getBackdropMode() == BackdropMode.CINEMA) {
                    backdropView.setCinemaBitmap(fresh.first)
                    currentCinemaCaption = fresh.second
                    updateCinemaCaptionUi()
                    if (!silent) toast("Yeni afiş: ${fresh.second}")
                } else if (!silent) {
                    toast("Yeni film/dizi afişi alınamadı")
                }
            }
        }
    }

    private fun scheduleBackdropRotation() {
        mainHandler.removeCallbacks(backdropRotateTick)
        if (prefs.getBackdropMode() == BackdropMode.CINEMA) {
            mainHandler.postDelayed(backdropRotateTick, prefs.getBackdropInterval().intervalMs)
        }
    }

    private fun updateCinemaCaptionUi() {
        val tv = cinemaCaptionText ?: return
        if (prefs.getBackdropMode() == BackdropMode.CINEMA && currentCinemaCaption.isNotBlank()) {
            tv.text = currentCinemaCaption
            tv.visibility = View.VISIBLE
        } else {
            tv.visibility = View.GONE
        }
    }

    // -------------------------------------------------------------------------
    // CamTV v2.3 Root Layout (Apple tvOS 26 Obsidian Liquid Glass)
    // -------------------------------------------------------------------------

    private fun makeGlass(
        cornerRadiusPx: Float,
        shadowPadPx: Float = 0f,
        accentColor: Int = GlassTheme.accentPrimary(isDark),
        focused: Boolean = false,
        strongGlass: Boolean = false,
        cornerWash: Boolean = false,
        drawFocusRing: Boolean = true
    ): LiquidGlassDrawable {
        return LiquidGlassDrawable(
            cornerRadiusPx = cornerRadiusPx,
            shadowPadPx = shadowPadPx,
            accentColor = accentColor,
            focused = focused,
            strongGlass = strongGlass,
            darkMode = isDark,
            cornerWash = cornerWash,
            opacityScale = glassOpacity.alphaScale,
            drawFocusRing = drawFocusRing
        )
    }

    private fun makeHairlineCapsule(radiusDp: Float = 24f): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = dpF(radiusDp)
            setColor(if (isDark) 0x16FFFFFF else 0x88FFFFFF.toInt())
            setStroke(dp(1f), if (isDark) 0x24FFFFFF else 0x55FFFFFF)
        }
    }

    private fun buildRootLayout() {
        rootFrame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        // Layer 1: Obsidian Liquid Glass / Rotating Cinema Backdrop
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

        // Layer 2: Edge-to-edge Obsidian TV Content
        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(42f), dp(22f), dp(42f), dp(20f))
        }

        rootCol.addView(buildTopBar(), matchWrap(bottom = 12f))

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

        // Layer 2.5: 60fps Elastic Liquid Focus Glide Overlay ("sünme efekti")
        elasticFocusOverlay = ElasticFocusOverlay(this)
        rootFrame.addView(
            elasticFocusOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Layer 2.6: Floating Per-Icon Top Bar Tooltip (always directly underneath the focused icon!)
        topBarTooltip = TextView(this).apply {
            visibility = View.INVISIBLE
            alpha = 0f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(if (isDark) 0xF5FFFFFF.toInt() else GlassTheme.inkPrimary(false))
            typeface = fontMedium
            includeFontPadding = false
            setPadding(dp(11f), dp(4f), dp(11f), dp(4f))
            background = GradientDrawable().apply {
                cornerRadius = dpF(10f)
                setColor(if (isDark) 0xE60B0E16.toInt() else 0xF2FFFFFF.toInt())
                setStroke(dp(1f), if (isDark) 0x33FFFFFF else 0x22000000)
            }
        }
        rootFrame.addView(
            topBarTooltip,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        )

        // Layer 3: Modal Overlay Host (strict D-pad focus trap)
        overlayHost = object : FrameLayout(this) {
            override fun focusSearch(focused: View?, direction: Int): View? {
                val next = android.view.FocusFinder.getInstance().findNextFocus(this, focused, direction)
                return next ?: focused
            }
        }.apply {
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

        // Layer 4: Right-Edge Vertical 60fps Anthracite Grain Volume HUD (78x376dp Tall Slim)
        volumeHudView = VolumeHudView(this).apply {
            applyTheme(isDark)
        }
        rootFrame.addView(
            volumeHudView,
            FrameLayout.LayoutParams(
                dp(78f),
                dp(376f),
                Gravity.END or Gravity.CENTER_VERTICAL
            ).apply {
                rightMargin = dp(8f)
            }
        )

        setContentView(rootFrame)
    }

    private fun showTopBarTooltip(anchor: View, label: String) {
        topBarTooltip.text = label
        topBarTooltip.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val tipW = topBarTooltip.measuredWidth
        val anchorLoc = IntArray(2)
        val rootLoc = IntArray(2)
        anchor.getLocationInWindow(anchorLoc)
        rootFrame.getLocationInWindow(rootLoc)

        val anchorCenterX = (anchorLoc[0] - rootLoc[0]) + anchor.width * 0.5f
        val anchorBottomY = (anchorLoc[1] - rootLoc[1]) + anchor.height + dp(8f)

        val minX = dpF(16f)
        val maxX = (rootFrame.width - tipW - dpF(16f)).coerceAtLeast(minX)
        val targetX = (anchorCenterX - tipW * 0.5f).coerceIn(minX, maxX)

        topBarTooltip.translationX = targetX
        topBarTooltip.translationY = anchorBottomY.toFloat()
        topBarTooltip.visibility = View.VISIBLE
        topBarTooltip.animate().cancel()
        topBarTooltip.animate().alpha(1f).setDuration(130L).start()
    }

    private fun hideTopBarTooltip(expectedLabel: String) {
        if (topBarTooltip.text.toString() == expectedLabel) {
            topBarTooltip.animate().cancel()
            topBarTooltip.animate().alpha(0f).setDuration(110L).withEndAction {
                if (topBarTooltip.alpha < 0.05f) topBarTooltip.visibility = View.INVISIBLE
            }.start()
        }
    }

    // -------------------------------------------------------------------------
    // Top Bar (tvOS 26 Hairline Capsules — Zero Double Borders!)
    // -------------------------------------------------------------------------

    private fun buildTopBar(): FrameLayout {
        val bar = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            minimumHeight = dp(44f)
        }

        // LEFT: Dynamic Island style "Now Playing" Obsidian Capsule (v2.6.0)
        val npBg = makeHairlineCapsule(20f)
        val npPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = npBg
            isFocusable = true
            isClickable = true
            visibility = View.GONE
            setPadding(dp(12f), dp(7f), dp(14f), dp(7f))
        }
        val eq = MiniEqBarsView(this)
        nowPlayingEq = eq
        npPill.addView(eq, LinearLayout.LayoutParams(dp(13f), dp(12f)).apply { rightMargin = dp(8f) })
        val npTxt = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontMedium
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(156f)
        }
        nowPlayingTitle = npTxt
        npPill.addView(npTxt)
        npPill.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                npBg.setColor(if (isDark) 0x30FFFFFF else 0xE6FFFFFF.toInt())
                npBg.setStroke(dp(1.8f), if (isDark) 0xF0FFFFFF.toInt() else GlassTheme.ACCENT_AZURE)
                elasticFocusOverlay.hide()
            } else {
                npBg.setColor(if (isDark) 0x1A0C1018 else 0x85FFFFFF.toInt())
                npBg.setStroke(dp(1f), if (isDark) 0x24FFFFFF else 0x33101D2E)
            }
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.05f, liftDp = 1.5f)
        }
        npPill.setOnClickListener {
            val pkg = nowPlayingPkg ?: return@setOnClickListener
            val targetApp = (pinnedApps + otherApps).firstOrNull { it.packageName == pkg }
            if (targetApp != null) {
                launchAndRecordApp(targetApp)
            }
        }
        nowPlayingPill = npPill
        bar.addView(
            npPill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            )
        )

        // CENTER: Single Hairline Capsule with Clean Text Tabs
        val navPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeHairlineCapsule(22f)
            clipChildren = false
            clipToPadding = false
            setPadding(dp(5f), dp(4f), dp(5f), dp(4f))
        }
        navTabViews.clear()
        HomeTab.values().forEach { tab ->
            navPill.addView(makeTextNavTab(tab))
        }
        bar.addView(
            navPill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        // RIGHT: Single Hairline Capsule with Borderless Quick Icons + Per-Icon Tooltips
        val rightCapsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeHairlineCapsule(22f)
            clipChildren = false
            clipToPadding = false
            setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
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
            toast(if (next.isDark) "Obsidian koyu mod etkin" else "Açık cam modu etkin")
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

        bar.addView(
            rightCapsule,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.CENTER_VERTICAL
            )
        )
        return bar
    }

    private fun makeTextNavTab(tab: HomeTab): TextView {
        val isActive = tab == activeTab
        val pillBg = GradientDrawable().apply {
            cornerRadius = dpF(18f)
            setColor(if (isActive) (if (isDark) 0xF0FFFFFF.toInt() else 0xFFFFFFFF.toInt()) else Color.TRANSPARENT)
        }
        val tv = TextView(this).apply {
            text = tab.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(
                if (isActive) {
                    if (isDark) 0xFF0A0C12.toInt() else GlassTheme.ACCENT_AZURE
                } else {
                    GlassTheme.inkSecondary(isDark)
                }
            )
            typeface = fontMedium
            includeFontPadding = false
            background = pillBg
            isFocusable = true
            isClickable = true
            setPadding(dp(15f), dp(7f), dp(15f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(1.5f)
                rightMargin = dp(1.5f)
            }
        }
        navTabViews[tab] = Pair(tv, pillBg)

        tv.setOnFocusChangeListener { v, hasFocus ->
            val selected = tab == activeTab
            if (hasFocus) {
                pillBg.setColor(if (isDark) 0xFFFFFFFF.toInt() else GlassTheme.ACCENT_AZURE)
                tv.setTextColor(if (isDark) 0xFF0A0C12.toInt() else Color.WHITE)
                elasticFocusOverlay.hide()
            } else {
                pillBg.setColor(if (selected) (if (isDark) 0xE6FFFFFF.toInt() else 0xFFFFFFFF.toInt()) else Color.TRANSPARENT)
                tv.setTextColor(
                    if (selected) {
                        if (isDark) 0xFF0A0C12.toInt() else GlassTheme.ACCENT_AZURE
                    } else {
                        GlassTheme.inkSecondary(isDark)
                    }
                )
            }
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.06f, liftDp = 1f)
        }
        tv.setOnClickListener { switchTab(tab, focusContent = true) }
        return tv
    }

    private fun updateNavTabVisuals() {
        navTabViews.forEach { (tab, pair) ->
            val (tv, pillBg) = pair
            val selected = tab == activeTab
            if (!tv.hasFocus()) {
                pillBg.setColor(if (selected) (if (isDark) 0xE6FFFFFF.toInt() else 0xFFFFFFFF.toInt()) else Color.TRANSPARENT)
                tv.setTextColor(
                    if (selected) {
                        if (isDark) 0xFF0A0C12.toInt() else GlassTheme.ACCENT_AZURE
                    } else {
                        GlassTheme.inkSecondary(isDark)
                    }
                )
            }
        }
    }

    private fun makeControlButton(
        iconType: QuickIconView.IconType,
        caption: String,
        showDot: Boolean = false,
        onClick: () -> Unit
    ): Pair<FrameLayout, View?> {
        val circleBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
        }
        val btn = FrameLayout(this).apply {
            background = circleBg
            isFocusable = true
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply {
                leftMargin = dp(2f)
                rightMargin = dp(2f)
            }
        }
        val icon = QuickIconView(this, iconType).apply {
            setIconColor(GlassTheme.inkSecondary(isDark))
        }
        btn.addView(icon, FrameLayout.LayoutParams(dp(17f), dp(17f), Gravity.CENTER))

        var dotView: View? = null
        if (showDot) {
            dotView = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(GlassTheme.ACCENT_GREEN)
                }
            }
            btn.addView(dotView, FrameLayout.LayoutParams(dp(6f), dp(6f), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(5f)
                rightMargin = dp(5f)
            })
        }

        btn.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                circleBg.setColor(if (isDark) 0xFFFFFFFF.toInt() else GlassTheme.ACCENT_AZURE)
                icon.setIconColor(if (isDark) 0xFF0A0C12.toInt() else Color.WHITE)
                elasticFocusOverlay.hide()
                showTopBarTooltip(v, caption)
            } else {
                circleBg.setColor(Color.TRANSPARENT)
                icon.setIconColor(GlassTheme.inkSecondary(isDark))
                hideTopBarTooltip(caption)
            }
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.12f, liftDp = 1f)
        }
        btn.setOnClickListener { onClick() }
        return Pair(btn, dotView)
    }

    // -------------------------------------------------------------------------
    // Fixed Android TV 11 Voice Search (Google Assistant / Katniss / Global Search)
    // -------------------------------------------------------------------------

    private fun launchVoiceSearch() {
        val pm = packageManager
        val intents = mutableListOf<Intent>()

        // 1. Android TV native Google Assistant (Katniss)
        intents.add(Intent(Intent.ACTION_ASSIST).setPackage("com.google.android.katniss"))
        intents.add(Intent(SearchManager.INTENT_ACTION_GLOBAL_SEARCH).setPackage("com.google.android.katniss"))
        pm.getLeanbackLaunchIntentForPackage("com.google.android.katniss")?.let { intents.add(it) }

        // 2. Generic Android TV Global Search & Assist
        intents.add(Intent(SearchManager.INTENT_ACTION_GLOBAL_SEARCH))
        intents.add(Intent(Intent.ACTION_ASSIST))
        intents.add(Intent(Intent.ACTION_VOICE_COMMAND))

        // 3. Speech recognizer fallback
        intents.add(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
        })

        for (intent in intents) {
            try {
                if (intent.resolveActivity(pm) != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    return
                }
            } catch (_: Throwable) {
            }
        }

        // 4. Last-resort Android TV framework global search
        try {
            if (onSearchRequested()) return
        } catch (_: Throwable) {
        }
        toast("Bu TV'de Google Asistan veya sesli arama paketi bulunamadı")
    }

    // -------------------------------------------------------------------------
    // 4 Real Tabs: Senin İçin (#1 Obsidian), Canlı TV, Girişler, Uygulamalar
    // -------------------------------------------------------------------------

    private fun switchTab(tab: HomeTab, focusContent: Boolean) {
        if (activeTab == tab && tabContentHost.childCount > 0) {
            if (focusContent) (firstTileView ?: firstTabContentView)?.requestFocus()
            return
        }
        activeTab = tab
        updateNavTabVisuals()
        renderActiveTab(focusContent)
    }

    private fun renderActiveTab(focusContent: Boolean) {
        elasticFocusOverlay.hide()
        tabContentHost.removeAllViews()
        tilesRow = null
        firstTileView = null
        firstTabContentView = null
        stageClockText = null
        stageDateText = null
        stageWeatherIcon = null
        stageTempText = null
        stageCityText = null
        stageRainText = null
        cinemaCaptionText = null

        val contentView: View = when (activeTab) {
            HomeTab.FOR_YOU -> buildForYouTab()
            HomeTab.LIVE_TV -> buildLiveTvTab()
            HomeTab.INPUTS -> buildInputsTab()
            HomeTab.APPS -> buildAppsTab()
        }
        applyUrbanistRecursive(contentView)
        contentView.alpha = 0f
        tabContentHost.addView(
            contentView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        contentView.animate().alpha(1f).setDuration(170L).start()
        updateClockAndStatus()
        applyWeatherToUi(currentWeather)
        updateCinemaCaptionUi()

        if (focusContent) {
            mainHandler.post {
                val target = if (activeTab == HomeTab.FOR_YOU) firstTileView else firstTabContentView
                target?.requestFocus()
            }
        }
    }

    /**
     * #1 Apple tvOS 26 Obsidian Liquid Glass Home Tab:
     * - Editorial borderless Clock + Date (left) & Samsun, Atakum Weather (right)
     * - Single clean row of full-bleed dark Obsidian Favorite App Tiles with Elastic Liquid Glide
     * - Floating bottom tvOS Dock for Live TV / HDMI Inputs / All Apps + subtle cinema caption
     */
    private fun buildForYouTab(): View {
        val vScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setOnScrollChangeListener { _, _, _, _, _ ->
                if (::elasticFocusOverlay.isInitialized) {
                    elasticFocusOverlay.syncToLiveTargetIfSettled()
                }
            }
        }
        forYouScrollView = vScroll

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(24f))
        }

        // Upper Editorial Stage (Option A — Pure typography, zero heavy boxes!)
        val stageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            clipChildren = false
            clipToPadding = false
            setPadding(dp(4f), dp(26f), dp(4f), dp(32f))
        }

        val clockCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stageClockText = TextView(this).apply {
            text = clockFormat.format(Date())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 82f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontLight
            includeFontPadding = false
            letterSpacing = -0.02f
        }
        clockCol.addView(stageClockText)

        stageDateText = TextView(this).apply {
            text = fullDateFormat.format(Date()).replaceFirstChar { it.uppercase(Locale("tr", "TR")) }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            typeface = fontRegular
            setPadding(dp(3f), dp(4f), 0, 0)
        }
        clockCol.addView(stageDateText)
        stageRow.addView(clockCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Clickable Samsun, Atakum Weather Summary (opens W2 Split Editorial modal)
        val weatherTouchBg = GradientDrawable().apply {
            cornerRadius = dpF(18f)
            setColor(Color.TRANSPARENT)
        }
        val weatherBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            background = weatherTouchBg
            isFocusable = true
            isClickable = true
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
        }
        val tempRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stageWeatherIcon = WeatherIconView(this)
        tempRow.addView(stageWeatherIcon, LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { rightMargin = dp(8f) })
        stageTempText = TextView(this).apply {
            text = "--°"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontLight
            includeFontPadding = false
        }
        tempRow.addView(stageTempText)
        weatherBox.addView(tempRow)

        stageCityText = TextView(this).apply {
            text = "Samsun, Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            setPadding(0, dp(3f), 0, 0)
        }
        weatherBox.addView(stageCityText)

        stageRainText = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(GlassTheme.ACCENT_TEAL)
            typeface = fontMedium
            setPadding(0, dp(2f), 0, 0)
        }
        weatherBox.addView(stageRainText)

        weatherBox.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                forYouScrollView?.smoothScrollTo(0, 0)
                weatherTouchBg.setColor(if (isDark) 0x1AFFFFFF else 0x55FFFFFF)
                elasticFocusOverlay.glideTo(v, rootFrame, dpF(18f), GlassTheme.ACCENT_TEAL, isDark)
            } else {
                weatherTouchBg.setColor(Color.TRANSPARENT)
            }
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.04f, liftDp = 2f)
        }
        weatherBox.setOnClickListener { showWeatherModal() }
        stageRow.addView(weatherBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        col.addView(stageRow, matchWrap())

        // Section Label: FAVORİ UYGULAMALAR
        val rowHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), dp(10f))
        }
        rowHead.addView(TextView(this).apply {
            text = "FAVORİ UYGULAMALAR"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            typeface = fontMedium
            letterSpacing = 0.12f
        })
        rowHead.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        cinemaCaptionText = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
        }
        rowHead.addView(cinemaCaptionText)
        col.addView(rowHead, matchWrap())

        // Single Clean Row of Obsidian Cinematic App Tiles (zero white banner boxes!)
        val tilesScroll = makeHorizontalStrip()
        tilesScrollView = tilesScroll
        val tRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2f), dp(8f), dp(24f), dp(12f))
        }
        tilesRow = tRow
        tilesScroll.addView(tRow)
        col.addView(tilesScroll, matchWrap())

        // Bottom Floating tvOS Obsidian Dock (sits cleanly at bottom of first screenfold)
        col.addView(buildBottomObsidianDock(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(24f)
            bottomMargin = dp(28f)
        })

        // --- 2ND LAYER (Scrolls smoothly into view on D-pad Down; zero clutter on opening screen!) ---
        col.addView(TextView(this).apply {
            text = "İZLEMEYE DEVAM ET"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            typeface = fontMedium
            letterSpacing = 0.12f
            setPadding(dp(4f), dp(4f), dp(4f), dp(10f))
        }, matchWrap())

        val wnScroll = makeHorizontalStrip()
        watchNextScrollView = wnScroll
        val wnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2f), dp(6f), dp(24f), dp(14f))
        }
        watchNextRow = wnRow
        wnScroll.addView(wnRow)
        col.addView(wnScroll, matchWrap())

        vScroll.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        renderObsidianTiles()
        renderWatchNextRow()
        return vScroll
    }

    private fun renderWatchNextRow() {
        val row = watchNextRow ?: return
        row.removeAllViews()
        val allApps = (pinnedApps + otherApps).distinctBy { it.packageName }
        watchNextItems.forEachIndexed { idx, item ->
            row.addView(buildWatchNextCard(item, idx, allApps))
        }
        lockHorizontalEdges(row)
    }

    private fun buildWatchNextCard(item: WatchNextItem, index: Int, allApps: List<AppItem>): View {
        val glass = makeGlass(
            cornerRadiusPx = dpF(18f),
            shadowPadPx = dpF(4f),
            accentColor = item.accentColor,
            strongGlass = true,
            cornerWash = true,
            drawFocusRing = false
        )
        val card = FrameLayout(this).apply {
            background = glass
            isFocusable = true
            isClickable = true
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(dp(236f), dp(134f)).apply {
                rightMargin = dp(14f)
            }
        }

        // Optional 16:9 Watch Next / MediaSession poster artwork (async loaded) + dark cinema scrim
        if (!item.posterUri.isNullOrBlank()) {
            val posterWrap = FrameLayout(this).apply {
                outlineProvider = roundedOutline(dpF(15f))
                clipToOutline = true
            }
            val posterImg = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            posterWrap.addView(posterImg, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            posterWrap.addView(View(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x30080A10, 0xEE080A10.toInt())
                )
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            val m = dp(4f)
            card.addView(posterWrap, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply { setMargins(m, m, m, m) })

            ioExecutor.execute {
                val bmp = watchNextRepo.loadPosterBlocking(item.posterUri)
                if (bmp != null) {
                    mainHandler.post { posterImg.setImageBitmap(bmp) }
                }
            }
        }

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15f), dp(13f), dp(15f), dp(13f))
        }

        // Top badge row: app pill on left + exact timestamp pill (e.g. 42:15 / 1:54:00) on right
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val matchedApp = allApps.firstOrNull { it.packageName == item.packageName }
        if (!item.isRealWatchNext && matchedApp?.icon != null) {
            topRow.addView(ImageView(this).apply {
                setImageDrawable(matchedApp.icon)
                scaleType = ImageView.ScaleType.CENTER_CROP
                outlineProvider = roundedOutline(dpF(8f))
                clipToOutline = true
            }, LinearLayout.LayoutParams(dp(26f), dp(26f)).apply { rightMargin = dp(8f) })
        }
        topRow.addView(TextView(this).apply {
            text = item.appLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(0xEBFFFFFF.toInt())
            typeface = fontSemiBold
            includeFontPadding = false
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            background = GradientDrawable().apply {
                cornerRadius = dpF(10f)
                setColor(0xB80A0D14.toInt())
                setStroke(dp(1f), 0x2EFFFFFF)
            }
        })
        topRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (!item.timeBadge.isNullOrBlank()) {
            topRow.addView(TextView(this).apply {
                text = item.timeBadge
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(0xF5F2F5FA.toInt())
                typeface = fontSemiBold
                includeFontPadding = false
                setPadding(dp(7f), dp(3f), dp(7f), dp(3f))
                background = GradientDrawable().apply {
                    cornerRadius = dpF(10f)
                    setColor(0xC814171F.toInt())
                    setStroke(dp(1f), 0x38FFFFFF)
                }
            })
        }
        inner.addView(topRow)

        inner.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        inner.addView(TextView(this).apply {
            text = item.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontSemiBold
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        inner.addView(TextView(this).apply {
            text = item.subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            typeface = fontRegular
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2f), 0, 0)
        })

        // Thin luminous platinum progress bar when playback progress is known
        if (item.progressPct > 0) {
            val pct = item.progressPct.coerceIn(4, 100) / 100f
            val track = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = GradientDrawable().apply {
                    cornerRadius = dpF(2f)
                    setColor(0x3DFFFFFF)
                }
            }
            track.addView(View(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFFB4BDCB.toInt(), 0xFFFFFFFF.toInt())
                ).apply { cornerRadius = dpF(2f) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, pct))
            if (pct < 1f) {
                track.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - pct))
            }
            inner.addView(track, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(3.5f)
            ).apply { topMargin = dp(7f) })
        }

        card.addView(inner, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        card.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.035f, liftDp = 2f)
            if (hasFocus) {
                if (index == 0) watchNextScrollView?.smoothScrollTo(0, 0)
                backdropView.setFocusAmbientColor(item.accentColor, 0.75f)
                elasticFocusOverlay.glideTo(
                    target = v,
                    rootContainer = rootFrame,
                    cornerRadiusPx = dpF(18f),
                    accent = item.accentColor,
                    isDark = isDark,
                    insetPx = dpF(4f),
                    scrollHost = watchNextScrollView
                )
            }
        }
        card.isLongClickable = true
        card.setOnClickListener {
            if (!watchNextRepo.launchItem(item, appRepo, allApps)) {
                toast("${item.title} açılamadı")
            }
        }
        card.setOnLongClickListener {
            showWatchNextOptionsModal(item)
            true
        }
        return card
    }

    private fun refreshWatchNextAsync() {
        ioExecutor.execute {
            val allApps = (pinnedApps + otherApps).distinctBy { it.packageName }
            val items = watchNextRepo.loadItems(allApps)
            mainHandler.post {
                watchNextItems = items
                if (activeTab == HomeTab.FOR_YOU) {
                    renderWatchNextRow()
                }
            }
        }
    }

    private fun renderObsidianTiles() {
        val row = tilesRow ?: return
        row.removeAllViews()
        firstTileView = null

        val apps = (pinnedApps + otherApps).distinctBy { it.packageName }.take(12)
        apps.forEachIndexed { idx, app ->
            val tile = buildObsidianAppTile(app, idx)
            if (idx == 0) firstTileView = tile
            row.addView(tile)
        }
        lockHorizontalEdges(row)
    }

    private fun updateNowPlayingPill() {
        val pill = nowPlayingPill ?: return
        val eq = nowPlayingEq ?: return
        val titleTv = nowPlayingTitle ?: return

        val live = MediaSessionTrackerService.activePlayback
        val fallback = if (live == null) prefs.getMediaHistory().firstOrNull() else null

        val pkg = live?.packageName ?: fallback?.packageName
        val title = live?.title ?: fallback?.title
        val isPlaying = live?.isPlaying == true

        if (pkg.isNullOrBlank() || title.isNullOrBlank()) {
            pill.visibility = View.GONE
            eq.setState(false, GlassTheme.ACCENT_GREEN)
            nowPlayingPkg = null
            return
        }

        nowPlayingPkg = pkg
        titleTv.text = title
        pill.visibility = View.VISIBLE
        eq.setState(
            isPlaying = isPlaying,
            color = if (isPlaying) GlassTheme.ACCENT_GREEN else GlassTheme.inkSecondary(isDark)
        )
    }

    /** Upgrade #1: Apple tvOS Depth-of-Field — gently dims unfocused sibling cards so the focused card pops. */
    private fun applyRowDepthDimming(row: LinearLayout?, focusedChild: View?) {
        if (row == null) return
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            val targetAlpha = when {
                focusedChild == null -> 1f
                child === focusedChild -> 1f
                else -> 0.72f
            }
            if (child.alpha != targetAlpha) {
                child.animate().alpha(targetAlpha).setDuration(150L).start()
            }
        }
    }

    /** Upgrade #4: Dynamic Spotlight — shows last watched title & timestamp caption without replacing high-res cinema backdrop. */
    private fun applyAppSpotlight(app: AppItem?) {
        val cap = cinemaCaptionText ?: return
        if (app == null) {
            if (savedCinemaCaptionBeforeSpotlight != null) {
                cap.text = savedCinemaCaptionBeforeSpotlight
                cap.visibility = if (savedCinemaCaptionBeforeSpotlight!!.isNotBlank()) View.VISIBLE else View.GONE
                savedCinemaCaptionBeforeSpotlight = null
            }
            return
        }

        val entry = prefs.getMediaHistory().firstOrNull { it.packageName == app.packageName }
        if (entry == null) {
            if (savedCinemaCaptionBeforeSpotlight != null) {
                cap.text = savedCinemaCaptionBeforeSpotlight
                cap.visibility = if (savedCinemaCaptionBeforeSpotlight!!.isNotBlank()) View.VISIBLE else View.GONE
                savedCinemaCaptionBeforeSpotlight = null
            }
            return
        }

        if (savedCinemaCaptionBeforeSpotlight == null) {
            savedCinemaCaptionBeforeSpotlight = cap.text?.toString() ?: ""
        }
        val tb = WatchNextRepository.formatTimeBadge(entry.positionMs, entry.durationMs)
        val spotLabel = if (tb != null) "▶ ${entry.title}  ·  $tb" else "▶ ${entry.title}"
        cap.text = spotLabel
        cap.visibility = View.VISIBLE
    }

    private fun buildObsidianAppTile(app: AppItem, index: Int): View {
        val minimalMode = prefs.getCardStyleMode() == CardStyleMode.MINIMAL_ANTHRACITE
        val radius = dpF(19f)

        val glass = makeGlass(
            cornerRadiusPx = radius,
            shadowPadPx = dpF(4f),
            accentColor = app.accentColor,
            strongGlass = true,
            cornerWash = !minimalMode,
            drawFocusRing = false // Delegated to 60fps Bold Liquid-Mercury ElasticFocusOverlay!
        )

        val card = FrameLayout(this).apply {
            background = if (minimalMode) {
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (isDark) {
                        intArrayOf(0xEB222630.toInt(), 0xEE161922.toInt(), 0xF2101218.toInt())
                    } else {
                        intArrayOf(0xEBFFFFFF.toInt(), 0xE6EFF3FA.toInt(), 0xE2E5ECF6.toInt())
                    }
                ).apply {
                    cornerRadius = radius
                    setStroke(dp(1.1f), if (isDark) 0x26FFFFFF else 0x2E101D2E)
                }
            } else {
                glass
            }
            isFocusable = true
            isClickable = true
            isLongClickable = true
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(dp(170f), dp(124f)).apply {
                rightMargin = dp(14f)
            }
        }

        if (minimalMode) {
            // Subtle monochromatic film grain + bottom accent color glow wash (Upgrade #2)
            card.addView(object : View(this@MainActivity) {
                private val gPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    shader = GrainTexturePool.getShader()
                    alpha = if (isDark) 24 else 14
                }
                private val washPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                private val cPath = android.graphics.Path()
                private val rF = android.graphics.RectF()
                override fun onDraw(canvas: android.graphics.Canvas) {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    if (w <= 0f || h <= 0f) return
                    rF.set(0f, 0f, w, h)
                    val s = canvas.save()
                    cPath.reset()
                    cPath.addRoundRect(rF, radius, radius, android.graphics.Path.Direction.CW)
                    canvas.clipPath(cPath)
                    canvas.drawRect(rF, gPaint)
                    washPaint.shader = android.graphics.RadialGradient(
                        w * 0.5f, h * 1.05f, w * 0.72f,
                        GlassTheme.withAlpha(app.accentColor, if (isDark) 0.34f else 0.18f),
                        0x00000000,
                        android.graphics.Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(rF, washPaint)
                    canvas.restoreToCount(s)
                }
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (minimalMode) Gravity.CENTER else Gravity.TOP
            setPadding(dp(16f), dp(15f), dp(16f), dp(14f))
        }

        val iconImg = ImageView(this).apply {
            if (app.icon != null) setImageDrawable(app.icon)
            else if (app.banner != null) setImageDrawable(app.banner)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = roundedOutline(dpF(if (minimalMode) 13f else 11f))
            clipToOutline = true
        }
        val iconSize = if (minimalMode) dp(46f) else dp(38f)
        content.addView(iconImg, LinearLayout.LayoutParams(iconSize, iconSize).apply {
            if (minimalMode) bottomMargin = dp(10f)
        })

        if (!minimalMode) {
            content.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        }

        content.addView(TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (minimalMode) 13.5f else 14.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontSemiBold
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            if (minimalMode) gravity = Gravity.CENTER_HORIZONTAL
        })

        if (!minimalMode) {
            content.addView(TextView(this).apply {
                text = shortTagForApp(app)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(GlassTheme.inkTertiary(isDark))
                typeface = fontRegular
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3f), 0, 0)
            })
        }

        card.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Upgrade #1: One-shot Apple tvOS diagonal specular glass glint overlay
        val glintView = SpecularGlintView(this, radius)
        card.addView(glintView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        card.setOnFocusChangeListener { v, hasFocus ->
            if (!minimalMode) glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.04f, liftDp = 2.5f)
            if (hasFocus) {
                if (index == 0) {
                    tilesScrollView?.smoothScrollTo(0, 0)
                }
                applyRowDepthDimming(tilesRow, v)
                glintView.triggerGlint()
                backdropView.setFocusAmbientColor(app.accentColor, 0.75f)
                applyAppSpotlight(app)
                elasticFocusOverlay.glideTo(
                    target = v,
                    rootContainer = rootFrame,
                    cornerRadiusPx = radius,
                    accent = app.accentColor,
                    isDark = isDark,
                    insetPx = dpF(if (minimalMode) 0f else 4f),
                    scrollHost = tilesScrollView
                )
            } else {
                mainHandler.post {
                    val cur = currentFocus
                    if (cur == null || cur.parent !== tilesRow) {
                        applyRowDepthDimming(tilesRow, null)
                        applyAppSpotlight(null)
                    }
                }
            }
        }
        card.setOnClickListener { launchAndRecordApp(app) }
        card.setOnLongClickListener {
            showAppOptionsModal(app)
            true
        }
        return card
    }

    private fun buildBottomObsidianDock(): LinearLayout {
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeHairlineCapsule(24f)
            clipChildren = false
            clipToPadding = false
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        }

        val items = mutableListOf<Pair<String, () -> Unit>>()
        val tuner = tvInputs.firstOrNull { it.kind == TvInputKind.TUNER }
        if (tuner != null) {
            items.add(Pair("Canlı TV / Uydu") {
                if (!inputRepo.launchInput(tuner)) toast("Canlı TV açılamadı")
            })
        }
        tvInputs.filter { it.kind != TvInputKind.TUNER }.take(3).forEach { input ->
            items.add(Pair(input.label) {
                if (!inputRepo.launchInput(input)) toast("${input.label} açılamadı")
            })
        }
        items.add(Pair("Tüm Uygulamalar →") {
            switchTab(HomeTab.APPS, focusContent = true)
        })

        items.forEachIndexed { idx, (label, action) ->
            val isLiveTv = idx == 0 && tuner != null
            val chipBg = GradientDrawable().apply {
                cornerRadius = dpF(16f)
                setColor(Color.TRANSPARENT)
            }
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = chipBg
                isFocusable = true
                isClickable = true
                setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
            }
            if (isLiveTv) {
                chip.addView(View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(GlassTheme.ACCENT_GREEN)
                    }
                }, LinearLayout.LayoutParams(dp(6.5f), dp(6.5f)).apply { rightMargin = dp(7f) })
            }
            val tv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(GlassTheme.inkSecondary(isDark))
                typeface = fontMedium
                includeFontPadding = false
            }
            chip.addView(tv)

            chip.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    chipBg.setColor(if (isDark) 0x22FFFFFF else 0x88FFFFFF.toInt())
                    tv.setTextColor(GlassTheme.inkPrimary(isDark))
                    v.post {
                        if (v.hasFocus()) {
                            elasticFocusOverlay.glideTo(
                                target = v,
                                rootContainer = rootFrame,
                                cornerRadiusPx = dpF(16f),
                                accent = if (isLiveTv) GlassTheme.ACCENT_TEAL else GlassTheme.accentPrimary(isDark),
                                isDark = isDark
                            )
                        }
                    }
                } else {
                    chipBg.setColor(Color.TRANSPARENT)
                    tv.setTextColor(GlassTheme.inkSecondary(isDark))
                }
                GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.04f, liftDp = 1f)
            }
            chip.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (idx == 0 && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return@setOnKeyListener true
                    if (idx == items.size - 1 && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener true
                }
                false
            }
            chip.setOnClickListener { action() }
            dock.addView(chip)

            if (idx < items.size - 1) {
                dock.addView(View(this).apply {
                    setBackgroundColor(if (isDark) 0x22FFFFFF else 0x22000000)
                }, LinearLayout.LayoutParams(dp(1f), dp(14f)).apply {
                    leftMargin = dp(2f)
                    rightMargin = dp(2f)
                })
            }
        }
        return dock
    }

    private fun shortTagForApp(app: AppItem): String {
        val k = (app.packageName + " " + app.label).lowercase(Locale.ROOT)
        return when {
            k.contains("youtube") -> "Videolar & Canlı"
            k.contains("nuvio") -> "Film & Dizi"
            k.contains("bein") || k.contains("digiturk") -> "Canlı Spor"
            k.contains("netflix") -> "Diziler & Filmler"
            k.contains("prime") -> "Prime Video"
            k.contains("disney") -> "Disney+"
            k.contains("spotify") -> "Müzik"
            k.contains("vending") -> "Uygulama Mağazası"
            else -> if (app.isPinned) "Favori" else "Uygulama"
        }
    }

    // -------------------------------------------------------------------------
    // Live TV, Inputs & Apps Tabs
    // -------------------------------------------------------------------------

    private fun buildLiveTvTab(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(10f), 0, 0)
        }
        val tuner = tvInputs.firstOrNull { it.kind == TvInputKind.TUNER }
        val accent = GlassTheme.ACCENT_TEAL

        val heroBg = makeGlass(dpF(24f), dpF(6f), accent, strongGlass = true, cornerWash = true)
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = heroBg
            setPadding(dp(34f), dp(28f), dp(34f), dp(28f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(210f)
            ).apply { bottomMargin = dp(20f) }
        }

        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(TextView(this).apply {
            text = tuner?.label ?: "Canlı TV · Uydu Yayını"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontMedium
        })
        left.addView(TextView(this).apply {
            text = "Vestel dahili uydu ve karasal TV kanallarına anında geç"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(GlassTheme.inkSecondary(isDark))
            setPadding(0, dp(6f), 0, dp(18f))
        })

        val ctaBg = makeGlass(dpF(18f), dpF(3f), accent, strongGlass = true, drawFocusRing = false)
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
            typeface = fontMedium
        })
        launchBtn.setOnFocusChangeListener { v, hasFocus ->
            ctaBg.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.05f, liftDp = 2f)
            if (hasFocus) {
                backdropView.setFocusAmbientColor(accent, 0.75f)
                v.post { if (v.hasFocus()) elasticFocusOverlay.glideTo(v, rootFrame, dpF(18f), accent, isDark, dpF(2f)) }
            }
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
                setColor(GlassTheme.withAlpha(accent, if (isDark) 0.20f else 0.14f))
            }
        }
        emblem.addView(QuickIconView(this, QuickIconView.IconType.TV).apply {
            setIconColor(accent)
        }, FrameLayout.LayoutParams(dp(52f), dp(52f), Gravity.CENTER))
        hero.addView(emblem, LinearLayout.LayoutParams(dp(104f), dp(104f)).apply { leftMargin = dp(24f) })

        col.addView(hero)
        col.addView(TextView(this).apply {
            text = "DİĞER GİRİŞ KAYNAKLARI"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            letterSpacing = 0.12f
        }, matchWrap(bottom = 10f))

        val strip = makeHorizontalStrip()
        val row = makeStripLinear()
        tvInputs.forEach { input -> row.addView(buildInputCard(input, wide = true)) }
        strip.addView(row)
        col.addView(strip, matchWrap())
        return col
    }

    private fun buildInputsTab(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(10f), 0, 0)
        }
        col.addView(TextView(this).apply {
            text = "TV VE HDMI GİRİŞLERİ (${tvInputs.size})"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            letterSpacing = 0.12f
        }, matchWrap(bottom = 14f))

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
                    dp(146f)
                ).apply { bottomMargin = dp(14f) }
            }
            chunk.forEach { input ->
                val card = buildInputCard(input, wide = false)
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

    private fun buildInputCard(input: TvInputItem, wide: Boolean): View {
        val accent = if (input.kind == TvInputKind.TUNER) GlassTheme.ACCENT_TEAL else GlassTheme.accentPrimary(isDark)
        val glass = makeGlass(dpF(20f), dpF(4f), accent, strongGlass = true, cornerWash = true, drawFocusRing = false)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass
            isFocusable = true
            isClickable = true
            setPadding(dp(22f), dp(16f), dp(22f), dp(16f))
            layoutParams = if (wide) {
                LinearLayout.LayoutParams(dp(216f), dp(96f)).apply { rightMargin = dp(12f) }
            } else {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    leftMargin = dp(6f)
                    rightMargin = dp(6f)
                }
            }
        }
        val iconWrap = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(GlassTheme.withAlpha(accent, if (isDark) 0.20f else 0.14f))
            }
        }
        iconWrap.addView(QuickIconView(
            this,
            if (input.kind == TvInputKind.TUNER) QuickIconView.IconType.TV else QuickIconView.IconType.HDMI
        ).apply { setIconColor(accent) }, FrameLayout.LayoutParams(dp(if (wide) 22f else 28f), dp(if (wide) 22f else 28f), Gravity.CENTER))
        card.addView(iconWrap, LinearLayout.LayoutParams(dp(if (wide) 44f else 54f), dp(if (wide) 44f else 54f)).apply {
            rightMargin = dp(16f)
        })

        val tCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tCol.addView(TextView(this).apply {
            text = input.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 14.5f else 18f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontMedium
        })
        tCol.addView(TextView(this).apply {
            text = if (input.isConnected) "●  ${input.subLabel}" else input.subLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 11.5f else 12.5f)
            setTextColor(if (input.isConnected) GlassTheme.ACCENT_GREEN else GlassTheme.inkTertiary(isDark))
            setPadding(0, dp(3f), 0, 0)
        })
        card.addView(tCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        card.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.04f, liftDp = 3f)
            if (hasFocus) {
                backdropView.setFocusAmbientColor(accent, 0.75f)
                v.post { if (v.hasFocus()) elasticFocusOverlay.glideTo(v, rootFrame, dpF(20f), accent, isDark, dpF(3f)) }
            }
        }
        card.setOnClickListener {
            if (!inputRepo.launchInput(input)) toast("${input.label} açılamadı")
        }
        return card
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
            setPadding(0, dp(4f), 0, 0)
        }

        val allApps = (pinnedApps + otherApps).distinctBy { it.packageName }
        val filtered = when (activeAppFilter) {
            AppCategory.ALL -> allApps
            AppCategory.VIDEO -> allApps.filter { categorizeApp(it) == AppCategory.VIDEO }
            AppCategory.TOOLS -> allApps.filter { categorizeApp(it) == AppCategory.TOOLS }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2f), 0, dp(2f), dp(12f))
        }
        AppCategory.values().forEach { cat ->
            val sel = cat == activeAppFilter
            val pillBg = GradientDrawable().apply {
                cornerRadius = dpF(15f)
                setColor(if (sel) (if (isDark) 0x26FFFFFF else 0xAAFFFFFF.toInt()) else Color.TRANSPARENT)
                setStroke(dp(1f), if (sel) 0x44FFFFFF else 0x1AFFFFFF)
            }
            val pill = TextView(this).apply {
                text = cat.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(if (sel) GlassTheme.inkPrimary(isDark) else GlassTheme.inkSecondary(isDark))
                typeface = fontMedium
                background = pillBg
                isFocusable = true
                isClickable = true
                setPadding(dp(15f), dp(7f), dp(15f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8f) }
            }
            pill.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.post { if (v.hasFocus()) elasticFocusOverlay.glideTo(v, rootFrame, dpF(15f), GlassTheme.accentPrimary(isDark), isDark) }
                }
                GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.05f, liftDp = 1f)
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
            setPadding(dp(4f), dp(6f), dp(4f), dp(16f))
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
                ).apply { bottomMargin = dp(12f) }
            }
            chunk.forEach { app ->
                val card = buildGridAppCard(app)
                if (firstTabContentView == null) firstTabContentView = card
                row.addView(card)
            }
            repeat(cols - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(104f), 1f).apply {
                    leftMargin = dp(6f)
                    rightMargin = dp(6f)
                })
            }
            grid.addView(row)
        }
        scroll.addView(grid)
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return col
    }

    private fun buildGridAppCard(app: AppItem): View {
        val glass = makeGlass(
            cornerRadiusPx = dpF(18f),
            shadowPadPx = dpF(4f),
            accentColor = app.accentColor,
            cornerWash = true,
            drawFocusRing = false
        )
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = glass
            isFocusable = true
            isClickable = true
            isLongClickable = true
            setPadding(dp(10f), dp(12f), dp(10f), dp(12f))
            layoutParams = LinearLayout.LayoutParams(0, dp(104f), 1f).apply {
                leftMargin = dp(6f)
                rightMargin = dp(6f)
            }
        }
        col.addView(ImageView(this).apply {
            if (app.icon != null) setImageDrawable(app.icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = roundedOutline(dpF(11f))
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { bottomMargin = dp(8f) })
        col.addView(TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontMedium
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(hasFocus)
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.05f, liftDp = 3f)
            if (hasFocus) {
                backdropView.setFocusAmbientColor(app.accentColor, 0.75f)
                v.post { if (v.hasFocus()) elasticFocusOverlay.glideTo(v, rootFrame, dpF(18f), app.accentColor, isDark, dpF(3f)) }
            }
        }
        col.setOnClickListener { launchAndRecordApp(app) }
        col.setOnLongClickListener { showAppOptionsModal(app); true }
        return col
    }

    // -------------------------------------------------------------------------
    // Ambient / Bekleme Modu Overlay
    // -------------------------------------------------------------------------

    private fun buildAmbientOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            visibility = View.GONE
            alpha = 0f
            isClickable = true
            isFocusable = true
            setBackgroundColor(0xFF06080D.toInt())
            setOnClickListener { exitAmbientMode() }
        }

        // Layer 1: Fullscreen Ken Burns Cinema Frame
        ambientPhotoView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.88f
        }
        overlay.addView(ambientPhotoView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Layer 2: Monochromatic film grain + editorial bottom vignette
        overlay.addView(AmbientGrainOverlayView(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // Layer 3: Bottom-left Living-Room Urbanist Light Clock + Date + Atakum Weather
        val bottomLeft = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(dp(44f), 0, 0, dp(36f))
        }

        ambientClockText = TextView(this).apply {
            text = clockFormat.format(Date())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 74f)
            setTextColor(0xF5FFFFFF.toInt())
            typeface = fontLight
            includeFontPadding = false
            letterSpacing = -0.03f
        }
        bottomLeft.addView(ambientClockText)

        ambientDateText = TextView(this).apply {
            text = fullDateYearFormat.format(Date()).replaceFirstChar { it.uppercase(Locale("tr", "TR")) }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(0xB8FFFFFF.toInt())
            typeface = fontMedium
            setPadding(dp(3f), dp(2f), 0, dp(10f))
        }
        bottomLeft.addView(ambientDateText)

        val weatherRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), 0, 0, 0)
        }
        ambientWeatherIcon = WeatherIconView(this)
        weatherRow.addView(ambientWeatherIcon, LinearLayout.LayoutParams(dp(26f), dp(26f)).apply { rightMargin = dp(8f) })
        ambientWeatherText = TextView(this).apply {
            text = "Samsun, Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(0xD6FFFFFF.toInt())
            typeface = fontMedium
        }
        weatherRow.addView(ambientWeatherText)
        bottomLeft.addView(weatherRow)

        overlay.addView(bottomLeft, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ))

        // Layer 4: Bottom-right subtle artwork title + wake hint
        val bottomRight = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(0, 0, dp(42f), dp(38f))
        }
        ambientCaptionText = TextView(this).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(0xB3FFFFFF.toInt())
            typeface = fontMedium
        }
        bottomRight.addView(ambientCaptionText)
        bottomRight.addView(TextView(this).apply {
            text = "Devam etmek için herhangi bir tuşa bas"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(0x66FFFFFF)
            typeface = fontRegular
            setPadding(0, dp(3f), 0, 0)
        })
        overlay.addView(bottomRight, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ))

        return overlay
    }

    private fun resetAmbientTimer() {
        mainHandler.removeCallbacks(ambientTimerRunnable)
        val delay = prefs.getAmbientTimeout().delayMs
        if (delay > 0L) mainHandler.postDelayed(ambientTimerRunnable, delay)
    }

    private fun enterAmbientMode() {
        if (ambientOverlay.visibility == View.VISIBLE) return
        lastFocusedBeforeAmbient = currentFocus
        elasticFocusOverlay.hide()
        updateClockAndStatus()
        applyWeatherToUi(currentWeather)

        val bmp = backdropView.getCurrentCinemaBitmap()
        if (bmp != null) {
            ambientPhotoView.setImageBitmap(bmp)
            ambientPhotoView.visibility = View.VISIBLE
        } else {
            ambientPhotoView.visibility = View.GONE
        }
        ambientCaptionText.text = cinemaCaptionText?.text?.toString()?.takeIf { it.isNotBlank() } ?: "CamTV · Obsidian Galeri"

        ambientOverlay.visibility = View.VISIBLE
        ambientOverlay.alpha = 0f
        ambientOverlay.animate().alpha(1f).setDuration(420L).start()
        backdropView.setAmbientMode(true)
        ambientOverlay.requestFocus()

        // Gentle 24s Ken Burns slow zoom & pan animation
        ambientKenBurnsAnim?.cancel()
        val panPx = dpF(16f)
        ambientKenBurnsAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 24_000L
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val p = it.animatedValue as Float
                val s = 1.0f + 0.085f * p
                ambientPhotoView.scaleX = s
                ambientPhotoView.scaleY = s
                ambientPhotoView.translationX = (p - 0.5f) * panPx
            }
            start()
        }
    }

    private fun exitAmbientMode() {
        if (ambientOverlay.visibility != View.VISIBLE) return
        ambientKenBurnsAnim?.cancel()
        ambientKenBurnsAnim = null
        backdropView.setAmbientMode(false)
        ambientOverlay.animate().alpha(0f).setDuration(200L).withEndAction {
            ambientOverlay.visibility = View.GONE
            (lastFocusedBeforeAmbient ?: firstTileView ?: firstTabContentView)?.requestFocus()
            lastFocusedBeforeAmbient = null
        }.start()
        resetAmbientTimer()
    }

    // -------------------------------------------------------------------------
    // Data Reload, Clock & Weather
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
            val wn = watchNextRepo.loadItems((pinned + others).distinctBy { it.packageName })
            mainHandler.post {
                val hadFocus = currentFocus
                pinnedApps = pinned
                otherApps = others
                tvInputs = inputs
                watchNextItems = wn
                renderActiveTab(focusContent = hadFocus == null || !hadFocus.isShown)
            }
        }
    }

    private fun updateClockAndStatus() {
        val now = Date()
        val timeStr = clockFormat.format(now)
        stageClockText?.text = timeStr
        stageDateText?.text = fullDateFormat.format(now).replaceFirstChar { it.uppercase(Locale("tr", "TR")) }
        if (::ambientClockText.isInitialized) {
            ambientClockText.text = timeStr
            ambientDateText.text = fullDateYearFormat.format(now).replaceFirstChar { it.uppercase(Locale("tr", "TR")) }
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
                    applyWeatherToUi(fresh)
                    if (!silent) toast("Atakum hava durumu güncellendi")
                } else if (!silent) {
                    toast("Hava durumu alınamadı, internet bağlantısını kontrol et")
                }
            }
        }
    }

    private fun applyWeatherToUi(data: WeatherData?) {
        if (data == null) {
            stageWeatherIcon?.setCondition(2, true)
            stageTempText?.text = "--°"
            stageCityText?.text = "Samsun, Atakum"
            stageRainText?.visibility = View.GONE
            if (::ambientWeatherIcon.isInitialized) {
                ambientWeatherIcon.setCondition(2, true)
                ambientWeatherText.text = "Samsun, Atakum"
            }
            return
        }
        backdropView.setWeatherAtmosphere(data.weatherCode, data.isDay)
        val desc = WeatherRepository.describeCode(data.weatherCode)
        val rainAlert = data.upcomingRainAlert()

        stageWeatherIcon?.setCondition(data.weatherCode, data.isDay)
        stageTempText?.text = "${data.temperatureC}°"
        stageCityText?.text = "Samsun, Atakum · $desc"
        if (rainAlert != null) {
            stageRainText?.text = rainAlert
            stageRainText?.visibility = View.VISIBLE
        } else {
            stageRainText?.visibility = View.GONE
        }

        if (::ambientWeatherIcon.isInitialized) {
            ambientWeatherIcon.setCondition(data.weatherCode, data.isDay)
            ambientWeatherText.text = if (rainAlert != null) {
                "Samsun, Atakum  ·  ${data.temperatureC}°C  ·  $desc  ·  $rainAlert"
            } else {
                "Samsun, Atakum  ·  ${data.temperatureC}°C  ·  $desc"
            }
        }
    }

    // -------------------------------------------------------------------------
    // Liquid Glass Modals (Weather, App Options, Settings)
    // -------------------------------------------------------------------------

    private fun setBackgroundFocusBlocked(blocked: Boolean) {
        val mode = if (blocked) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_AFTER_DESCENDANTS
        for (i in 0 until rootFrame.childCount) {
            val child = rootFrame.getChildAt(i)
            if (child === overlayHost) continue
            if (child is ViewGroup) {
                child.descendantFocusability = mode
            }
        }
    }

    private fun openModal(cardView: View, initialFocus: View?) {
        applyUrbanistRecursive(cardView)
        lastFocusedBeforeModal = currentFocus
        elasticFocusOverlay.hide()
        setBackgroundFocusBlocked(true)

        overlayHost.removeAllViews()
        overlayHost.visibility = View.VISIBLE
        overlayHost.alpha = 0f

        val scrim = View(this).apply {
            setBackgroundColor(if (isDark) 0x7404060B else 0x3D0E1624)
            isClickable = true
            isFocusable = false
            setOnClickListener { closeModal() }
        }
        overlayHost.addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val lpW = cardView.layoutParams?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT
        overlayHost.addView(cardView, FrameLayout.LayoutParams(
            lpW,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))

        cardView.scaleX = 0.94f
        cardView.scaleY = 0.94f
        overlayHost.animate().alpha(1f).setDuration(170L).start()
        cardView.animate().scaleX(1f).scaleY(1f).setDuration(210L).start()

        mainHandler.post {
            val target = initialFocus ?: cardView
            target.requestFocus()
        }
    }

    private fun openRightDrawerModal(drawerView: View, widthDp: Float, initialFocus: View?) {
        applyUrbanistRecursive(drawerView)
        lastFocusedBeforeModal = currentFocus
        elasticFocusOverlay.hide()
        setBackgroundFocusBlocked(true)

        overlayHost.removeAllViews()
        overlayHost.visibility = View.VISIBLE
        overlayHost.alpha = 0f

        // Soft left-to-right gradient scrim so the live home screen stays clearly visible on the left!
        val scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (isDark) {
                    intArrayOf(0x1E04060B, 0x5C04060B, 0xA804060B.toInt())
                } else {
                    intArrayOf(0x100B1220, 0x3A0B1220, 0x6E0B1220)
                }
            )
            isClickable = true
            isFocusable = false
            setOnClickListener { closeModal() }
        }
        overlayHost.addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val margin = dp(16f)
        overlayHost.addView(drawerView, FrameLayout.LayoutParams(
            dp(widthDp),
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.END or Gravity.CENTER_VERTICAL
        ).apply {
            topMargin = margin
            bottomMargin = margin
            rightMargin = margin
        })

        drawerView.translationX = dpF(36f)
        overlayHost.animate().alpha(1f).setDuration(170L).start()
        drawerView.animate().translationX(0f).setDuration(220L).start()

        mainHandler.post {
            val target = initialFocus ?: drawerView
            target.requestFocus()
        }
    }

    private fun closeModal() {
        overlayHost.animate().alpha(0f).setDuration(140L).withEndAction {
            overlayHost.removeAllViews()
            overlayHost.visibility = View.GONE
            setBackgroundFocusBlocked(false)
            lastFocusedBeforeModal?.requestFocus()
            lastFocusedBeforeModal = null
        }.start()
    }

    private fun makeModalPanel(widthDp: Float, padH: Float = 22f, padV: Float = 20f): LinearLayout {
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (isDark) {
                intArrayOf(0xE8202532.toInt(), 0xF2121620.toInt(), 0xF70A0D14.toInt())
            } else {
                intArrayOf(0xEEFFFFFF.toInt(), 0xEAEFF4FB.toInt(), 0xE6E5EDF8.toInt())
            }
        ).apply {
            cornerRadius = dpF(24f)
            setStroke(dp(1.25f), if (isDark) 0x3DFFFFFF else 0x42101D2E)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            elevation = dpF(20f)
            setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
            minimumWidth = dp(widthDp)
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun makeSubTileDrawable(radiusDp: Float = 13f): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = dpF(radiusDp)
            setColor(if (isDark) 0x13FFFFFF else 0x5AFFFFFF)
            setStroke(dp(1f), if (isDark) 0x1EFFFFFF else 0x22101D2E)
        }
    }

    private fun makeCompactPillButton(
        label: String,
        icon: QuickIconView.IconType? = null,
        accent: Int = GlassTheme.accentPrimary(isDark),
        onClick: () -> Unit
    ): LinearLayout {
        val pillBg = GradientDrawable().apply {
            cornerRadius = dpF(20f)
            setColor(if (isDark) 0x1CFFFFFF else 0x99FFFFFF.toInt())
            setStroke(dp(1.3f), if (isDark) 0x40FFFFFF else 0x33101D2E)
        }
        val btn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg
            isFocusable = true
            isClickable = true
            setPadding(dp(14f), dp(8f), dp(16f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        var icView: QuickIconView? = null
        if (icon != null) {
            icView = QuickIconView(this, icon).apply { setIconColor(GlassTheme.inkPrimary(isDark)) }
            btn.addView(icView, LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { rightMargin = dp(7f) })
        }
        val txt = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontSemiBold
            includeFontPadding = false
        }
        btn.addView(txt)

        btn.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                pillBg.setColor(if (isDark) 0x30FFFFFF else GlassTheme.ACCENT_AZURE)
                pillBg.setStroke(dp(2.2f), if (isDark) 0xF5FFFFFF.toInt() else GlassTheme.ACCENT_AZURE)
                txt.setTextColor(Color.WHITE)
                icView?.setIconColor(Color.WHITE)
            } else {
                pillBg.setColor(if (isDark) 0x1CFFFFFF else 0x99FFFFFF.toInt())
                pillBg.setStroke(dp(1.3f), if (isDark) 0x40FFFFFF else 0x33101D2E)
                txt.setTextColor(GlassTheme.inkPrimary(isDark))
                icView?.setIconColor(GlassTheme.inkPrimary(isDark))
            }
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.05f, liftDp = 2f)
        }
        btn.setOnClickListener { onClick() }
        return btn
    }

    private fun makeModalButton(
        label: String,
        icon: QuickIconView.IconType? = null,
        accent: Int = GlassTheme.accentPrimary(isDark),
        onClick: () -> Unit
    ): LinearLayout {
        val rowBg = GradientDrawable().apply {
            cornerRadius = dpF(14f)
            setColor(if (isDark) 0x11FFFFFF else 0x62FFFFFF)
            setStroke(dp(1f), if (isDark) 0x1CFFFFFF else 0x20101D2E)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rowBg
            isFocusable = true
            isClickable = true
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6f) }
        }
        var icView: QuickIconView? = null
        if (icon != null) {
            icView = QuickIconView(this, icon).apply { setIconColor(accent) }
            row.addView(icView, LinearLayout.LayoutParams(dp(17f), dp(17f)).apply { rightMargin = dp(11f) })
        }
        val txt = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontMedium
            includeFontPadding = false
        }
        row.addView(txt)
        row.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                rowBg.setColor(if (isDark) 0x2AFFFFFF else 0xF0FFFFFF.toInt())
                rowBg.setStroke(dp(1.9f), if (isDark) 0xF5FFFFFF.toInt() else GlassTheme.ACCENT_AZURE)
                txt.setTextColor(if (isDark) Color.WHITE else GlassTheme.inkPrimary(false))
                icView?.setIconColor(if (isDark) Color.WHITE else GlassTheme.ACCENT_AZURE)
            } else {
                rowBg.setColor(if (isDark) 0x11FFFFFF else 0x66FFFFFF)
                rowBg.setStroke(dp(1f), if (isDark) 0x1CFFFFFF else 0x20101D2E)
                txt.setTextColor(GlassTheme.inkPrimary(isDark))
                icView?.setIconColor(accent)
            }
        }
        row.setOnClickListener { onClick() }
        return row
    }

    /**
     * W2 — Apple Weather TV Split Editorial Modal:
     * Left: Samsun, Atakum + huge temp + 3 metric chips + compact "Yenile" pill button
     * Right: 12-hour horizontal strip + 4-day forecast rows with temperature range bars
     */
    private fun showWeatherModal() {
        val panel = makeModalPanel(600f, padH = 18f, padV = 16f)
        val w = currentWeather

        val splitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }

        // --- LEFT COLUMN (Compact Summary + Metrics + Compact "Yenile" Pill) ---
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, 0, dp(16f), 0)
        }

        leftCol.addView(TextView(this).apply {
            text = "Samsun, Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontSemiBold
        })
        val rainAlert = w?.upcomingRainAlert()
        leftCol.addView(TextView(this).apply {
            text = if (w != null) WeatherRepository.describeCode(w.weatherCode) else "Canlı veri bekleniyor..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(GlassTheme.ACCENT_TEAL)
            typeface = fontMedium
            setPadding(0, dp(1f), 0, 0)
        })
        if (rainAlert != null) {
            leftCol.addView(TextView(this).apply {
                text = rainAlert
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(GlassTheme.accentPrimary(isDark))
                typeface = fontMedium
                setPadding(0, dp(1f), 0, 0)
            })
        }

        val heroTempRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(10f))
        }
        heroTempRow.addView(TextView(this).apply {
            text = if (w != null) "${w.temperatureC}°" else "--°"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontLight
            includeFontPadding = false
            letterSpacing = -0.03f
        })
        heroTempRow.addView(WeatherIconView(this).apply {
            setCondition(w?.weatherCode ?: 2, w?.isDay ?: true)
        }, LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { leftMargin = dp(10f) })
        leftCol.addView(heroTempRow)

        fun addMetricChip(label: String, value: String) {
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeSubTileDrawable(10f)
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5f) }
            }
            chip.addView(TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(GlassTheme.inkSecondary(isDark))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            chip.addView(TextView(this).apply {
                text = value
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(GlassTheme.inkPrimary(isDark))
                typeface = fontSemiBold
            })
            leftCol.addView(chip)
        }

        addMetricChip("Hissedilen", if (w != null) "${w.feelsLikeC}°" else "--")
        addMetricChip("Nem", if (w != null) "%${w.humidity}" else "--")
        addMetricChip("Rüzgar", if (w != null) "${w.windKmh} km/s" else "--")

        leftCol.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        // Compact "Yenile" Pill Button (hugs the text, never full-width!)
        val refreshBtn = makeCompactPillButton("Yenile", QuickIconView.IconType.REFRESH) {
            closeModal()
            refreshWeatherAsync(silent = false)
        }
        (refreshBtn.layoutParams as LinearLayout.LayoutParams).topMargin = dp(8f)
        leftCol.addView(refreshBtn)

        splitRow.addView(leftCol, LinearLayout.LayoutParams(dp(184f), ViewGroup.LayoutParams.MATCH_PARENT))

        // Vertical Hairline Divider
        splitRow.addView(View(this).apply {
            setBackgroundColor(if (isDark) 0x1EFFFFFF else 0x22101D2E)
        }, LinearLayout.LayoutParams(dp(1f), ViewGroup.LayoutParams.MATCH_PARENT).apply {
            rightMargin = dp(16f)
        })

        // --- RIGHT COLUMN (Compact 12-Hour Strip + 4-Day Rows) ---
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (w != null && w.hourly.isNotEmpty()) {
            rightCol.addView(TextView(this).apply {
                text = "ÖNÜMÜZDEKİ SAATLER"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(GlassTheme.inkTertiary(isDark))
                typeface = fontMedium
                letterSpacing = 0.10f
            }, matchWrap(bottom = 6f))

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
                    background = makeSubTileDrawable(11f)
                    setPadding(dp(6f), dp(7f), dp(6f), dp(7f))
                    layoutParams = LinearLayout.LayoutParams(dp(54f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = dp(6f)
                    }
                }
                hCard.addView(TextView(this).apply {
                    text = h.hourLabel
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    setTextColor(GlassTheme.inkSecondary(isDark))
                })
                hCard.addView(WeatherIconView(this).apply {
                    val hr = h.hourLabel.substringBefore(":").toIntOrNull() ?: 12
                    setCondition(h.weatherCode, hr in 7..19)
                }, LinearLayout.LayoutParams(dp(18f), dp(18f)).apply {
                    topMargin = dp(3f)
                    bottomMargin = dp(3f)
                })
                hCard.addView(TextView(this).apply {
                    text = "${h.tempC}°"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(GlassTheme.inkPrimary(isDark))
                    typeface = fontSemiBold
                })
                hCard.addView(TextView(this).apply {
                    text = "%${h.precipProb}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.8f)
                    setTextColor(if (rainy) GlassTheme.ACCENT_TEAL else GlassTheme.inkTertiary(isDark))
                })
                hRow.addView(hCard)
            }
            hScroll.addView(hRow)
            rightCol.addView(hScroll, matchWrap(bottom = 12f))
        }

        if (w != null && w.daily.isNotEmpty()) {
            rightCol.addView(TextView(this).apply {
                text = "4 GÜNLÜK TAHMİN"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                setTextColor(GlassTheme.inkTertiary(isDark))
                typeface = fontMedium
                letterSpacing = 0.10f
            }, matchWrap(bottom = 6f))

            val minAll = w.daily.minOf { it.tempMin }
            val maxAll = w.daily.maxOf { it.tempMax }
            val span = (maxAll - minAll).coerceAtLeast(1).toFloat()

            w.daily.forEach { d ->
                val dayRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = makeSubTileDrawable(11f)
                    setPadding(dp(11f), dp(7f), dp(11f), dp(7f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(5f) }
                }
                dayRow.addView(TextView(this).apply {
                    text = d.dayName
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                    setTextColor(GlassTheme.inkPrimary(isDark))
                    typeface = fontSemiBold
                }, LinearLayout.LayoutParams(dp(46f), ViewGroup.LayoutParams.WRAP_CONTENT))

                dayRow.addView(WeatherIconView(this).apply {
                    setCondition(d.weatherCode, true)
                }, LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { rightMargin = dp(7f) })

                dayRow.addView(TextView(this).apply {
                    text = "%${d.precipProb}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(if (d.precipProb >= 50) GlassTheme.ACCENT_TEAL else GlassTheme.inkTertiary(isDark))
                }, LinearLayout.LayoutParams(dp(32f), ViewGroup.LayoutParams.WRAP_CONTENT))

                dayRow.addView(TextView(this).apply {
                    text = "${d.tempMin}°"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(GlassTheme.inkTertiary(isDark))
                    gravity = Gravity.END
                }, LinearLayout.LayoutParams(dp(24f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(8f)
                })

                // Proportional Apple-Weather style temperature range bar
                val startFrac = ((d.tempMin - minAll) / span).coerceIn(0f, 0.85f)
                val widthFrac = ((d.tempMax - d.tempMin) / span).coerceIn(0.15f, 1f - startFrac)
                val barWrap = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = GradientDrawable().apply {
                        cornerRadius = dpF(3f)
                        setColor(if (isDark) 0x1EFFFFFF else 0x22101D2E)
                    }
                }
                if (startFrac > 0.01f) {
                    barWrap.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, startFrac))
                }
                barWrap.addView(View(this).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(0xFF5AC8FA.toInt(), 0xFFFFD60A.toInt())
                    ).apply { cornerRadius = dpF(3f) }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, widthFrac))
                val remFrac = (1f - startFrac - widthFrac).coerceAtLeast(0f)
                if (remFrac > 0.01f) {
                    barWrap.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, remFrac))
                }
                dayRow.addView(barWrap, LinearLayout.LayoutParams(0, dp(4.5f), 1f))

                dayRow.addView(TextView(this).apply {
                    text = "${d.tempMax}°"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                    setTextColor(GlassTheme.inkPrimary(isDark))
                    typeface = fontSemiBold
                    gravity = Gravity.END
                }, LinearLayout.LayoutParams(dp(26f), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(10f)
                })

                rightCol.addView(dayRow)
            }
        }

        splitRow.addView(rightCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(splitRow, matchWrap())
        openModal(panel, refreshBtn)
    }

    private fun showWatchNextOptionsModal(item: WatchNextItem) {
        val monoIcon = if (isDark) 0xDCE8EEF8.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(390f)
        panel.addView(TextView(this).apply {
            text = item.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontSemiBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, matchWrap(bottom = 3f))
        panel.addView(TextView(this).apply {
            text = "${item.appLabel} · İzlemeye Devam Et"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            typeface = fontRegular
        }, matchWrap(bottom = 14f))

        val removeBtn = makeModalButton("İzlemeye Devam Et'ten Kaldır", QuickIconView.IconType.TRASH, monoIcon) {
            prefs.removeMediaHistoryEntry(item.packageName, item.title)
            prefs.dismissWatchNextId(item.id)
            closeModal()
            refreshWatchNextAsync()
            toast("${item.title} kaldırıldı")
        }
        panel.addView(removeBtn)

        panel.addView(makeModalButton("Vazgeç", QuickIconView.IconType.LEFT, monoIcon) {
            closeModal()
        })

        openModal(panel, removeBtn)
    }

    private fun showAppOptionsModal(app: AppItem) {
        val monoIcon = if (isDark) 0xDCE8EEF8.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(390f)
        panel.addView(TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontSemiBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, matchWrap(bottom = 12f))

        val currentPins = pinnedApps.map { it.packageName }.toMutableList()
        val pinIndex = currentPins.indexOf(app.packageName)

        val firstBtn: View
        if (pinIndex >= 0 && currentPins.size > 1) {
            val moveBtn = makeModalButton("Taşı (Sıralamayı Değiştir)", QuickIconView.IconType.RIGHT, monoIcon) {
                closeModal()
                mainHandler.postDelayed({ enterReorderMode(app.packageName) }, 160L)
            }
            panel.addView(moveBtn)
            firstBtn = moveBtn
        } else {
            firstBtn = makeModalButton(
                if (pinIndex >= 0) "Favorilerden Çıkar" else "Favorilere Sabitle",
                QuickIconView.IconType.STAR,
                monoIcon
            ) {
                if (pinIndex >= 0) currentPins.removeAt(pinIndex) else currentPins.add(app.packageName)
                prefs.savePinnedPackages(currentPins)
                closeModal()
                reloadAppsAndInputsAsync()
            }
            panel.addView(firstBtn)
        }

        if (pinIndex >= 0 && currentPins.size > 1) {
            panel.addView(makeModalButton("Favorilerden Çıkar", QuickIconView.IconType.STAR, monoIcon) {
                currentPins.removeAt(pinIndex)
                prefs.savePinnedPackages(currentPins)
                closeModal()
                reloadAppsAndInputsAsync()
            })
        }

        panel.addView(makeModalButton("Uygulamayı Gizle", QuickIconView.IconType.EYE_OFF, monoIcon) {
            prefs.hidePackage(app.packageName)
            closeModal()
            reloadAppsAndInputsAsync()
            toast("${app.label} gizlendi (Kontrol Merkezi'nden geri açılabilir)")
        })

        panel.addView(makeModalButton("Uygulama Bilgisi", QuickIconView.IconType.INFO, monoIcon) {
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

        panel.addView(makeModalButton("Uygulamayı Kaldır", QuickIconView.IconType.TRASH, monoIcon) {
            closeModal()
            try {
                startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Throwable) {
                toast("Kaldırma ekranı açılamadı")
            }
        })

        openModal(panel, firstBtn)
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

    private fun showSettingsModal(initialFocusIndex: Int = 0) {
        val radius = dpF(24f)
        val drawer = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isDark) {
                    intArrayOf(0xEB232731.toInt(), 0xF2151820.toInt(), 0xF70D0F15.toInt())
                } else {
                    intArrayOf(0xF2FAFCFF.toInt(), 0xEEEDF2FA.toInt(), 0xEAE3EBF6.toInt())
                }
            ).apply {
                cornerRadius = radius
                setStroke(dp(1.25f), if (isDark) 0x38FFFFFF else 0x3A101D2E)
            }
            elevation = dpF(22f)
            clipChildren = true
            clipToPadding = true
        }

        // Subtle monochromatic film grain clipped strictly to drawer pill
        drawer.addView(object : View(this@MainActivity) {
            private val gPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                shader = GrainTexturePool.getShader()
                alpha = if (isDark) 24 else 14
            }
            private val cPath = android.graphics.Path()
            private val rF = android.graphics.RectF()
            override fun onDraw(canvas: android.graphics.Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) return
                rF.set(0f, 0f, w, h)
                val s = canvas.save()
                cPath.reset()
                cPath.addRoundRect(rF, radius, radius, android.graphics.Path.Direction.CW)
                canvas.clipPath(cPath)
                canvas.drawRect(rF, gPaint)
                canvas.restoreToCount(s)
            }
        }, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(18f), dp(16f), dp(14f))
        }

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), dp(12f))
        }
        header.addView(TextView(this).apply {
            text = "Kontrol Merkezi"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            setTextColor(GlassTheme.inkPrimary(isDark))
            typeface = fontSemiBold
            letterSpacing = -0.01f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "v2.7.0 · Canlı"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            typeface = fontMedium
        })
        shell.addView(header)

        // Subtle header divider
        shell.addView(View(this).apply {
            setBackgroundColor(if (isDark) 0x1AFFFFFF else 0x1E101D2E)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            bottomMargin = dp(10f)
        })

        // Strictly clipped ScrollView — zero overflow above header or below footer!
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
            isFocusable = false
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4f), dp(2f), dp(4f), dp(4f))
        }

        val rows = mutableListOf<View>()

        fun addControlRow(
            label: String,
            initialValue: String,
            valueColor: Int = if (isDark) 0xFFD0D9E8.toInt() else GlassTheme.ACCENT_AZURE,
            onStep: ((delta: Int, valueTv: TextView) -> Unit)? = null,
            onAction: (() -> Unit)? = null
        ): LinearLayout {
            val rowBg = GradientDrawable().apply {
                cornerRadius = dpF(13f)
                setColor(if (isDark) 0x10FFFFFF else 0x6EFFFFFF)
                setStroke(dp(1f), if (isDark) 0x18FFFFFF else 0x20101D2E)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg
                isFocusable = true
                isClickable = true
                setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7f) }
            }
            val kTv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setTextColor(GlassTheme.inkPrimary(isDark))
                typeface = fontMedium
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val vTv = TextView(this).apply {
                text = initialValue
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(valueColor)
                typeface = fontSemiBold
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.END
            }
            row.addView(kTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8f)
            })
            row.addView(vTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            // Crisp focus state with ZERO scaleX overflow so left/right borders never clip!
            row.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    rowBg.setColor(if (isDark) 0x28FFFFFF else 0xF2FFFFFF.toInt())
                    rowBg.setStroke(dp(1.9f), if (isDark) 0xF5FFFFFF.toInt() else GlassTheme.ACCENT_AZURE)
                    kTv.setTextColor(if (isDark) Color.WHITE else GlassTheme.inkPrimary(false))
                    if (onStep != null) vTv.setTextColor(if (isDark) Color.WHITE else GlassTheme.ACCENT_AZURE)
                } else {
                    rowBg.setColor(if (isDark) 0x10FFFFFF else 0x6EFFFFFF)
                    rowBg.setStroke(dp(1f), if (isDark) 0x18FFFFFF else 0x20101D2E)
                    kTv.setTextColor(GlassTheme.inkPrimary(isDark))
                    vTv.setTextColor(valueColor)
                }
            }

            if (onStep != null) {
                row.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                soundEngine.playSelectClick()
                                onStep(-1, vTv)
                                return@setOnKeyListener true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                soundEngine.playSelectClick()
                                onStep(1, vTv)
                                return@setOnKeyListener true
                            }
                        }
                    }
                    false
                }
                row.setOnClickListener {
                    soundEngine.playSelectClick()
                    onStep(1, vTv)
                }
            } else if (onAction != null) {
                row.setOnClickListener { onAction() }
            }

            rows.add(row)
            list.addView(row)
            return row
        }

        fun shortPaletteName(p: GlassPalette): String = when (p) {
            GlassPalette.AUTO -> "Otomatik"
            GlassPalette.MIDNIGHT_GLASS -> "Obsidian Cam"
            GlassPalette.BLACK_SEA_NIGHT -> "Karadeniz Gece"
            GlassPalette.GLACIER_NIGHT -> "Kristal Buzul"
            GlassPalette.DARK_AURORA -> "Karbon Aurora"
            GlassPalette.MORNING_PEARL -> "Sabah İncisi"
            GlassPalette.SKY_BREEZE -> "Atakum Sahil"
            GlassPalette.SUNSET_PEACH -> "Gün Batımı"
        }

        fun shortCardName(m: CardStyleMode): String = when (m) {
            CardStyleMode.MINIMAL_ANTHRACITE -> "Antrasit Grenli"
            CardStyleMode.CLASSIC_GLASS -> "Klasik Cam"
        }

        fun shortBgName(m: BackdropMode): String = when (m) {
            BackdropMode.CINEMA -> "Film & Dizi"
            BackdropMode.OBSIDIAN -> "Saf Obsidian"
        }

        fun shortIntervalName(iv: BackdropInterval): String = when (iv) {
            BackdropInterval.MIN_5 -> "5 dk"
            BackdropInterval.MIN_15 -> "15 dk"
            BackdropInterval.MIN_30 -> "30 dk"
        }

        fun shortOpacityName(op: GlassOpacityMode): String = when (op) {
            GlassOpacityMode.TRANSPARENT -> "Şeffaf"
            GlassOpacityMode.BALANCED -> "Dengeli"
            GlassOpacityMode.FROSTED -> "Mat"
        }

        fun shortAmbientName(am: AmbientTimeout): String = when (am) {
            AmbientTimeout.OFF -> "Kapalı"
            AmbientTimeout.MIN_1 -> "1 dk"
            AmbientTimeout.MIN_3 -> "3 dk"
            AmbientTimeout.MIN_5 -> "5 dk"
        }

        // 1. Live Theme Stepper
        val palettes = GlassPalette.values()
        addControlRow(
            label = "Tema",
            initialValue = "‹ ${shortPaletteName(prefs.getPalette())} ›",
            onStep = { delta, tv ->
                val curIdx = palettes.indexOf(prefs.getPalette()).coerceAtLeast(0)
                val next = palettes[(curIdx + delta + palettes.size) % palettes.size]
                val prevDark = isDark
                prefs.savePalette(next)
                tv.text = "‹ ${shortPaletteName(next)} ›"
                val nextDark = GlassTheme.resolveActivePalette(next).isDark
                if (prevDark != nextDark) {
                    applyThemeAndRebuild()
                    mainHandler.post { showSettingsModal(initialFocusIndex = 0) }
                } else {
                    syncActivePalette()
                    backdropView.setPalette(next)
                }
            }
        )

        // 2. Live Card Style Stepper
        val cardStyles = CardStyleMode.values()
        addControlRow(
            label = "Kart Tasarımı",
            initialValue = "‹ ${shortCardName(prefs.getCardStyleMode())} ›",
            onStep = { delta, tv ->
                val curIdx = cardStyles.indexOf(prefs.getCardStyleMode()).coerceAtLeast(0)
                val next = cardStyles[(curIdx + delta + cardStyles.size) % cardStyles.size]
                prefs.saveCardStyleMode(next)
                tv.text = "‹ ${shortCardName(next)} ›"
                renderObsidianTiles()
            }
        )

        // 3. Live Backdrop Mode Stepper
        val bgModes = BackdropMode.values()
        addControlRow(
            label = "Arka Plan",
            initialValue = "‹ ${shortBgName(prefs.getBackdropMode())} ›",
            onStep = { delta, tv ->
                val curIdx = bgModes.indexOf(prefs.getBackdropMode()).coerceAtLeast(0)
                val next = bgModes[(curIdx + delta + bgModes.size) % bgModes.size]
                prefs.saveBackdropMode(next)
                tv.text = "‹ ${shortBgName(next)} ›"
                initCinemaBackdropAsync()
            }
        )

        // 4. Live Backdrop Interval Stepper
        val intervals = BackdropInterval.values()
        addControlRow(
            label = "Afiş Süresi",
            initialValue = "‹ ${shortIntervalName(prefs.getBackdropInterval())} ›",
            onStep = { delta, tv ->
                val curIdx = intervals.indexOf(prefs.getBackdropInterval()).coerceAtLeast(0)
                val next = intervals[(curIdx + delta + intervals.size) % intervals.size]
                prefs.saveBackdropInterval(next)
                tv.text = "‹ ${shortIntervalName(next)} ›"
                scheduleBackdropRotation()
            }
        )

        // 5. Live Glass Opacity Stepper
        val opacities = GlassOpacityMode.values()
        addControlRow(
            label = "Cam Yoğunluğu",
            initialValue = "‹ ${shortOpacityName(prefs.getGlassOpacity())} ›",
            onStep = { delta, tv ->
                val curIdx = opacities.indexOf(prefs.getGlassOpacity()).coerceAtLeast(0)
                val next = opacities[(curIdx + delta + opacities.size) % opacities.size]
                prefs.saveGlassOpacity(next)
                glassOpacity = next
                tv.text = "‹ ${shortOpacityName(next)} ›"
                renderObsidianTiles()
            }
        )

        // 6. Live Focus Sound Toggle
        val soundInitial = prefs.isUiSoundEnabled()
        addControlRow(
            label = "Odak Sesi",
            initialValue = if (soundInitial) "Açık" else "Kapalı",
            valueColor = if (soundInitial) GlassTheme.ACCENT_GREEN else GlassTheme.inkTertiary(isDark),
            onStep = { _, tv ->
                val next = !prefs.isUiSoundEnabled()
                prefs.saveUiSoundEnabled(next)
                soundEngine.enabled = next
                tv.text = if (next) "Açık" else "Kapalı"
                tv.setTextColor(if (next) GlassTheme.ACCENT_GREEN else GlassTheme.inkTertiary(isDark))
            }
        )

        // 7. Live Ambient Timeout Stepper
        val ambients = AmbientTimeout.values()
        addControlRow(
            label = "Bekleme Süresi",
            initialValue = "‹ ${shortAmbientName(prefs.getAmbientTimeout())} ›",
            onStep = { delta, tv ->
                val curIdx = ambients.indexOf(prefs.getAmbientTimeout()).coerceAtLeast(0)
                val next = ambients[(curIdx + delta + ambients.size) % ambients.size]
                prefs.saveAmbientTimeout(next)
                tv.text = "‹ ${shortAmbientName(next)} ›"
                resetAmbientTimer()
            }
        )

        // 8. Quick Actions
        addControlRow("Bekleme Modu", "Başlat ›") {
            closeModal()
            mainHandler.postDelayed({ enterAmbientMode() }, 180L)
        }

        if (prefs.getBackdropMode() == BackdropMode.CINEMA) {
            addControlRow("Yeni Film/Dizi Afişi", "Getir ›") {
                fetchNextCinemaBackdropAsync(silent = false)
            }
        }

        // 9. Services & System
        val globalVolActive = VolumeAccessibilityService.isRunning
        addControlRow(
            label = "Global Ses Barı",
            initialValue = if (globalVolActive) "✓ Aktif" else "Aç ›",
            valueColor = if (globalVolActive) GlassTheme.ACCENT_GREEN else GlassTheme.ACCENT_AMBER
        ) {
            closeModal()
            openSystemIntent(Settings.ACTION_ACCESSIBILITY_SETTINGS, Settings.ACTION_SETTINGS)
        }

        val mediaTrackerActive = MediaSessionTrackerService.isRunning || MediaSessionTrackerService.isListenerEnabled(this)
        addControlRow(
            label = "İzleme İzleyici",
            initialValue = if (mediaTrackerActive) "✓ Aktif" else "İzin ›",
            valueColor = if (mediaTrackerActive) GlassTheme.ACCENT_GREEN else GlassTheme.ACCENT_AMBER
        ) {
            if (mediaTrackerActive) {
                MediaSessionTrackerService.snapshotActiveSessions(this)
                refreshWatchNextAsync()
                toast("İzleme geçmişi güncellendi")
            } else {
                closeModal()
                openSystemIntent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", Settings.ACTION_SETTINGS)
            }
        }

        val hiddenCount = prefs.getHiddenPackages().size
        if (hiddenCount > 0) {
            addControlRow("Gizli Uygulamalar", "Göster ($hiddenCount)", GlassTheme.ACCENT_TEAL) {
                prefs.unhideAllPackages()
                closeModal()
                reloadAppsAndInputsAsync()
                toast("Gizlenen tüm uygulamalar geri getirildi")
            }
        }

        addControlRow("Android TV Ayarları", "Aç ›") {
            closeModal()
            openSystemIntent(Settings.ACTION_SETTINGS, Settings.ACTION_SETTINGS)
        }

        addControlRow("Varsayılan Ana Ekran", "Seç ›") {
            closeModal()
            openSystemIntent(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_SETTINGS)
        }

        if (prefs.getMediaHistory().isNotEmpty()) {
            addControlRow("İzleme Geçmişi", "Temizle", GlassTheme.ACCENT_AMBER) {
                prefs.clearMediaHistory()
                refreshWatchNextAsync()
                toast("İzleme geçmişi temizlendi")
                showSettingsModal(initialFocusIndex = 0)
            }
        }

        addControlRow("Favori Sıralaması", "Sıfırla", GlassTheme.ACCENT_AMBER) {
            prefs.resetPins()
            closeModal()
            reloadAppsAndInputsAsync()
            toast("Favoriler varsayılana döndürüldü")
        }

        scroll.addView(list)
        shell.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        // Bottom crisp hint bar
        shell.addView(TextView(this).apply {
            text = "▲▼ Gezin  ·  ◀▶ Canlı Değiştir  ·  Geri: Kapat"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(GlassTheme.inkTertiary(isDark))
            gravity = Gravity.CENTER
            setPadding(0, dp(8f), 0, 0)
        })

        drawer.addView(shell, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val targetFocus = rows.getOrNull(initialFocusIndex.coerceIn(0, (rows.size - 1).coerceAtLeast(0)))
        openRightDrawerModal(drawer, widthDp = 384f, initialFocus = targetFocus)
    }

    // -------------------------------------------------------------------------
    // Utility Helpers
    // -------------------------------------------------------------------------

    private fun makeHorizontalStrip(): HorizontalScrollView {
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setOnScrollChangeListener { _, _, _, _, _ ->
                if (::elasticFocusOverlay.isInitialized) {
                    elasticFocusOverlay.syncToLiveTargetIfSettled()
                }
            }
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
