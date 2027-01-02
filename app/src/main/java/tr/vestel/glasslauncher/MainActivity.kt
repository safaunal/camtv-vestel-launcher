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
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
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
        SERIES("Dizilerim"),
        INPUTS("Girişler"),
        APPS("Uygulamalar")
    }

    private enum class ReorderKind {
        PINNED_APP,
        INPUT,
        GRID_APP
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
    private lateinit var seriesRepo: SeriesTrackerRepository
    private lateinit var updateManager: UpdateManager
    private lateinit var soundEngine: UiSoundEngine
    private lateinit var audioManager: AudioManager
    private var trackedSeries: List<TrackedSeries> = emptyList()
    private var seriesBadgeDot: View? = null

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
    private var wifiDotView: View? = null
    private val navTabViews = mutableMapOf<HomeTab, Pair<TextView, GradientDrawable>>()
    private data class RailItemHolder(
        val tab: HomeTab?,
        val row: FrameLayout,
        val pillar: View,
        val sqBg: GradientDrawable,
        val icon: QuickIconView
    )
    private val railTabViews = mutableMapOf<HomeTab, Triple<FrameLayout, View, GradientDrawable>>()
    private val railIconViews = mutableMapOf<HomeTab, QuickIconView>()
    private val railAllItems = mutableListOf<RailItemHolder>()

    // Editorial Stage views (BeoCinema v3.0 FOR_YOU tab)
    private var forYouScrollView: ScrollView? = null
    private var stageClockText: TextView? = null
    private var stageDateText: TextView? = null
    private var stageWeatherIcon: WeatherIconView? = null
    private var stageTempText: TextView? = null
    private var stageCityText: TextView? = null
    private var stageRainText: TextView? = null
    private var cinemaCaptionText: TextView? = null
    private var heroKickerText: TextView? = null
    private var heroTitleText: TextView? = null
    private var heroSubText: TextView? = null
    private var tilesScrollView: HorizontalScrollView? = null
    private var tilesRow: LinearLayout? = null
    private var watchNextScrollView: HorizontalScrollView? = null
    private var watchNextRow: LinearLayout? = null
    private var appsScrollView: ScrollView? = null
    private var appsGridLayout: LinearLayout? = null
    private var watchNextItems: List<WatchNextItem> = emptyList()
    private var lastDpadKeyCode: Int = 0

    // Urbanist + Editorial Serif font family (assets/fonts/Urbanist-*.ttf)
    private val fontLight: Typeface by lazy { loadFont("fonts/Urbanist-Light.ttf", "sans-serif-light") }
    private val fontRegular: Typeface by lazy { loadFont("fonts/Urbanist-Regular.ttf", "sans-serif") }
    private val fontMedium: Typeface by lazy { loadFont("fonts/Urbanist-Medium.ttf", "sans-serif-medium") }
    private val fontSemiBold: Typeface by lazy { loadFont("fonts/Urbanist-SemiBold.ttf", "sans-serif-medium") }
    private val fontSerif: Typeface = Typeface.SERIF

    private fun bonePrimary(): Int = if (isDark) 0xFFF4F1EA.toInt() else GlassTheme.inkPrimary(false)
    private fun boneSecondary(): Int = if (isDark) 0xA8F4F1EA.toInt() else GlassTheme.inkSecondary(false)
    private fun boneTertiary(): Int = if (isDark) 0x72F4F1EA.toInt() else GlassTheme.inkTertiary(false)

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
            if (tf !== fontLight && tf !== fontMedium && tf !== fontSemiBold && tf !== fontRegular && tf !== fontSerif) {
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

    // Top-bar Dynamic Island Now Playing capsule
    private var nowPlayingPill: LinearLayout? = null
    private var nowPlayingEq: MiniEqBarsView? = null
    private var nowPlayingTitle: TextView? = null
    private var nowPlayingPkg: String? = null
    private var savedCinemaBmpBeforeSpotlight: android.graphics.Bitmap? = null
    private var savedCinemaCaptionBeforeSpotlight: String? = null

    // Universal Live Reorder Mode (v3.0.0: Favorites, Inputs, and Apps Grid)
    private var reorderingKind: ReorderKind? = null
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
        seriesRepo = SeriesTrackerRepository(this, prefs)
        updateManager = UpdateManager(this)
        soundEngine = UiSoundEngine(this).apply { enabled = prefs.isUiSoundEnabled() }
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        syncActivePalette()
        applyImmersiveUi()

        currentWeather = weatherRepo.getCached()
        currentCinemaCaption = prefs.getBackdropCaption()
        trackedSeries = seriesRepo.getSortedSeries()

        buildRootLayout()
        updateClockAndStatus()
        applyWeatherToUi(currentWeather)

        reloadAppsAndInputsAsync()
        refreshWeatherAsync(silent = true)
        initCinemaBackdropAsync()
        syncSeriesUpdatesAsync(force = false)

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
        VolumeAccessibilityService.isHomeInForeground = true
        val pendingColor = VolumeAccessibilityService.consumePendingColorShortcut()
        if (pendingColor != null) {
            mainHandler.post { triggerColorKeyShortcut(pendingColor) }
            return
        }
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
        if (updateManager.isPendingInstall() && updateManager.canInstallPackages() && updateManager.hasPendingDownloadedApk()) {
            updateManager.setPendingInstall(false)
            mainHandler.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    updateManager.launchInstaller(this)
                }
            }, 350L)
        }
        mainHandler.removeCallbacks(clockTick)
        mainHandler.post(clockTick)
        mainHandler.removeCallbacks(weatherRefreshTick)
        mainHandler.postDelayed(weatherRefreshTick, 60_000L)
        scheduleBackdropRotation()
        resetAmbientTimer()
    }

    override fun onPause() {
        VolumeAccessibilityService.isHomeInForeground = false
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
        val pendingColor = VolumeAccessibilityService.consumePendingColorShortcut()
        if (pendingColor != null) {
            mainHandler.post { triggerColorKeyShortcut(pendingColor) }
            return
        }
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
                val isRepeating = event.repeatCount > 0
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        val moved = stepReorder(-1)
                        if (moved) {
                            soundEngine.playFocusTick(event.keyCode, isRepeating)
                        } else {
                            soundEngine.playEdgeBump()
                            currentFocus?.let { triggerEdgeElasticRebound(it, event.keyCode) }
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val moved = stepReorder(1)
                        if (moved) {
                            soundEngine.playFocusTick(event.keyCode, isRepeating)
                        } else {
                            soundEngine.playEdgeBump()
                            currentFocus?.let { triggerEdgeElasticRebound(it, event.keyCode) }
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        val cols = when (reorderingKind) {
                            ReorderKind.INPUT -> 3
                            ReorderKind.GRID_APP -> 5
                            else -> 0
                        }
                        if (cols > 0) {
                            val moved = stepReorder(-cols)
                            if (moved) {
                                soundEngine.playFocusTick(event.keyCode, isRepeating)
                            } else {
                                soundEngine.playEdgeBump()
                                currentFocus?.let { triggerEdgeElasticRebound(it, event.keyCode) }
                            }
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val cols = when (reorderingKind) {
                            ReorderKind.INPUT -> 3
                            ReorderKind.GRID_APP -> 5
                            else -> 0
                        }
                        if (cols > 0) {
                            val moved = stepReorder(cols)
                            if (moved) {
                                soundEngine.playFocusTick(event.keyCode, isRepeating)
                            } else {
                                soundEngine.playEdgeBump()
                                currentFocus?.let { triggerEdgeElasticRebound(it, event.keyCode) }
                            }
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_BACK -> {
                        soundEngine.playSelectClick()
                        exitReorderMode()
                        return true
                    }
                }
            }
            if (overlayHost.childCount == 0 && reorderingPkg == null && event.repeatCount == 0) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_PROG_RED -> {
                        soundEngine.playSelectClick()
                        triggerColorKeyShortcut("red")
                        return true
                    }
                    KeyEvent.KEYCODE_PROG_GREEN -> {
                        soundEngine.playSelectClick()
                        triggerColorKeyShortcut("green")
                        return true
                    }
                    KeyEvent.KEYCODE_PROG_YELLOW -> {
                        soundEngine.playSelectClick()
                        triggerColorKeyShortcut("yellow")
                        return true
                    }
                    KeyEvent.KEYCODE_PROG_BLUE -> {
                        soundEngine.playSelectClick()
                        triggerColorKeyShortcut("blue")
                        return true
                    }
                    KeyEvent.KEYCODE_INFO,
                    KeyEvent.KEYCODE_GUIDE -> {
                        if (activeTab == HomeTab.FOR_YOU && prefs.getBackdropMode() == BackdropMode.CINEMA) {
                            soundEngine.playSelectClick()
                            showCinemaDetailModal()
                            return true
                        }
                    }
                }
            }
            val isDpadDirection = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN -> true
                else -> false
            }
            if (isDpadDirection) {
                lastDpadKeyCode = event.keyCode
                val isRepeating = event.repeatCount > 0
                val prevFocus = currentFocus
                var handled = super.dispatchKeyEvent(event)
                var newFocus = currentFocus

                // Fallback directional focus search if unhandled by focused view hierarchy
                // (simulating ViewRootImpl focus navigation that is normally skipped when dispatchKeyEvent returns true)
                if (prevFocus != null && (newFocus === prevFocus || !handled)) {
                    val direction = when (event.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                        KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                        KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
                        KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
                        else -> 0
                    }
                    if (direction != 0) {
                        val next = prevFocus.focusSearch(direction)
                        if (next != null && next !== prevFocus && next.isFocusable) {
                            if (next.requestFocus(direction)) {
                                handled = true
                                newFocus = currentFocus
                            }
                        }
                    }
                }

                if (prevFocus != null) {
                    if (handled && newFocus !== prevFocus && newFocus != null) {
                        soundEngine.playFocusTick(event.keyCode, isRepeating)
                    } else if (prevFocus !is android.widget.EditText) {
                        soundEngine.playEdgeBump()
                        triggerEdgeElasticRebound(prevFocus, event.keyCode)
                    }
                } else if (newFocus != null) {
                    soundEngine.playFocusTick(event.keyCode, isRepeating)
                }
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
                if (event.repeatCount == 0) {
                    soundEngine.playSelectClick()
                    currentFocus?.let { GlassTheme.animatePressCompression(it) }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private var lastReboundTime: Long = 0L

    /**
     * Apple tvOS / PS5 tactile boundary micro-rebound:
     * When reaching a screen or shelf limit, physically compresses into the boundary
     * with axial squish (0.965x) and directional tilt (3.8°), then recoils with
     * mass-damped spring physics (95ms, zero GC allocation), preserving 35mm camera distance.
     */
    private fun triggerEdgeElasticRebound(view: View, keyCode: Int) {
        if (!view.isAttachedToWindow) return
        val now = SystemClock.uptimeMillis()
        if (now - lastReboundTime < 160L) return
        lastReboundTime = now

        val density = view.resources.displayMetrics.density
        if (view.cameraDistance != 2200f * density) {
            view.cameraDistance = 2200f * density
        }
        val nudgePx = dpF(3.8f)
        val curY = view.translationY
        val focusSettled = kotlin.math.abs(view.rotationY) < 0.5f && kotlin.math.abs(view.rotationX) < 0.5f
        val origScaleX = view.scaleX
        val origScaleY = view.scaleY

        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val anim = view.animate()
                    .translationX(-nudgePx)
                    .rotationY(-3.8f)
                    .setDuration(45L)
                    .setInterpolator(LinearInterpolator())
                    .withLayer()
                if (focusSettled) anim.scaleX(origScaleX * 0.965f)
                anim.withEndAction {
                    val back = view.animate()
                        .translationX(0f)
                        .rotationY(0f)
                        .setDuration(95L)
                        .setInterpolator(OvershootInterpolator(1.22f))
                        .withLayer()
                    if (focusSettled) back.scaleX(origScaleX)
                    back.start()
                }.start()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val anim = view.animate()
                    .translationX(nudgePx)
                    .rotationY(3.8f)
                    .setDuration(45L)
                    .setInterpolator(LinearInterpolator())
                    .withLayer()
                if (focusSettled) anim.scaleX(origScaleX * 0.965f)
                anim.withEndAction {
                    val back = view.animate()
                        .translationX(0f)
                        .rotationY(0f)
                        .setDuration(95L)
                        .setInterpolator(OvershootInterpolator(1.22f))
                        .withLayer()
                    if (focusSettled) back.scaleX(origScaleX)
                    back.start()
                }.start()
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                val anim = view.animate()
                    .translationY(curY - nudgePx)
                    .rotationX(-3.0f)
                    .setDuration(45L)
                    .setInterpolator(LinearInterpolator())
                    .withLayer()
                if (focusSettled) anim.scaleY(origScaleY * 0.965f)
                anim.withEndAction {
                    val back = view.animate()
                        .translationY(curY)
                        .rotationX(0f)
                        .setDuration(95L)
                        .setInterpolator(OvershootInterpolator(1.22f))
                        .withLayer()
                    if (focusSettled) back.scaleY(origScaleY)
                    back.start()
                }.start()
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                val anim = view.animate()
                    .translationY(curY + nudgePx)
                    .rotationX(3.0f)
                    .setDuration(45L)
                    .setInterpolator(LinearInterpolator())
                    .withLayer()
                if (focusSettled) anim.scaleY(origScaleY * 0.965f)
                anim.withEndAction {
                    val back = view.animate()
                        .translationY(curY)
                        .rotationX(0f)
                        .setDuration(95L)
                        .setInterpolator(OvershootInterpolator(1.22f))
                        .withLayer()
                    if (focusSettled) back.scaleY(origScaleY)
                    back.start()
                }.start()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (reorderingPkg != null) {
            soundEngine.playDismiss()
            exitReorderMode()
            return
        }
        if (ambientOverlay.visibility == View.VISIBLE) {
            soundEngine.playDismiss()
            exitAmbientMode()
            return
        }
        if (overlayHost.childCount > 0) {
            closeModal()
            return
        }
        if (activeTab != HomeTab.FOR_YOU) {
            soundEngine.playDismiss()
            switchTab(HomeTab.FOR_YOU, focusContent = true)
            return
        }
    }

    private fun collectTaggedCards(root: View, prefix: String, out: MutableList<View>) {
        val t = root.tag as? String
        if (t != null && t.startsWith(prefix)) {
            out.add(root)
            return
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                collectTaggedCards(root.getChildAt(i), prefix, out)
            }
        }
    }

    private fun getLayoutOffsetInRoot(view: View, root: View): Pair<Int, Int> {
        var x = 0
        var y = 0
        var cur: View? = view
        while (cur != null && cur !== root) {
            x += cur.left
            y += cur.top
            cur = cur.parent as? View
        }
        return Pair(x, y)
    }

    private fun captureCardPositions(root: View, prefix: String): Map<String, Pair<Int, Int>> {
        val cards = mutableListOf<View>()
        collectTaggedCards(root, prefix, cards)
        val map = HashMap<String, Pair<Int, Int>>(cards.size)
        for (c in cards) {
            val t = c.tag as? String ?: continue
            map[t] = getLayoutOffsetInRoot(c, root)
        }
        return map
    }

    private fun animateReorderFlip(
        root: View,
        prefix: String,
        movingTag: String?,
        before: Map<String, Pair<Int, Int>>,
        floatDp: Float = 10f,
        movingScale: Float = 1.07f
    ) {
        if (before.isEmpty()) return
        val listener = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View,
                left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
            ) {
                v.removeOnLayoutChangeListener(this)
                val cards = mutableListOf<View>()
                collectTaggedCards(root, prefix, cards)
                val interp = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
                val floatY = -dpF(floatDp)
                for (c in cards) {
                    val t = c.tag as? String ?: continue
                    val prev = before[t] ?: continue
                    val curr = getLayoutOffsetInRoot(c, root)
                    val dx = (prev.first - curr.first).toFloat()
                    val dy = (prev.second - curr.second).toFloat()
                    val isMoving = movingTag != null && t == movingTag
                    if (isMoving) {
                        // Never call bringToFront() inside LinearLayout — it moves the view to the last child index!
                        // Use elevation + translationZ to float above siblings without scrambling row order.
                        c.elevation = dpF(20f)
                        c.translationZ = dpF(14f)
                        c.animate().cancel()
                        c.translationX = dx
                        c.translationY = dy + floatY
                        c.scaleX = movingScale
                        c.scaleY = movingScale
                        c.animate()
                            .translationX(0f)
                            .translationY(floatY)
                            .scaleX(movingScale)
                            .scaleY(movingScale)
                            .setDuration(240L)
                            .setInterpolator(interp)
                            .start()
                    } else if (kotlin.math.abs(dx) > 1f || kotlin.math.abs(dy) > 1f) {
                        c.animate().cancel()
                        c.translationX = dx
                        c.translationY = dy
                        c.animate()
                            .translationX(0f)
                            .translationY(0f)
                            .setDuration(240L)
                            .setInterpolator(interp)
                            .start()
                    }
                }
            }
        }
        root.addOnLayoutChangeListener(listener)
        root.requestLayout()
    }

    private fun enterReorderMode(key: String, kind: ReorderKind = ReorderKind.PINNED_APP) {
        soundEngine.playLongPressLock()
        reorderingKind = kind
        reorderingPkg = key
        showReorderBanner(true)
        when (kind) {
            ReorderKind.PINNED_APP -> {
                renderObsidianTiles()
                focusTileByPackage(key)
            }
            ReorderKind.INPUT -> {
                renderActiveTab(focusContent = false)
                focusViewByTag(tabContentHost, "input_$key")
            }
            ReorderKind.GRID_APP -> {
                val savedScrollY = appsScrollView?.scrollY ?: 0
                renderActiveTab(focusContent = false)
                appsScrollView?.post { appsScrollView?.scrollTo(0, savedScrollY) }
                focusViewByTag(tabContentHost, "grid_$key")
            }
        }
    }

    private fun stepReorder(delta: Int): Boolean {
        val key = reorderingPkg ?: return false
        val kind = reorderingKind ?: ReorderKind.PINNED_APP
        return when (kind) {
            ReorderKind.PINNED_APP -> {
                val mutable = pinnedApps.toMutableList()
                val idx = mutable.indexOfFirst { it.packageName == key }
                if (idx < 0) return false
                val targetIdx = (idx + delta).coerceIn(0, mutable.size - 1)
                if (targetIdx == idx) return false
                val row = tilesRow
                val before = if (row != null) captureCardPositions(row, "pin_") else emptyMap()
                val item = mutable.removeAt(idx)
                mutable.add(targetIdx, item)
                pinnedApps = mutable
                prefs.savePinnedPackages(mutable.map { it.packageName })
                renderObsidianTiles()
                if (row != null) animateReorderFlip(row, "pin_", "pin_$key", before, floatDp = 10f, movingScale = 1.07f)
                focusTileByPackage(key)
                true
            }
            ReorderKind.INPUT -> {
                val mutable = tvInputs.toMutableList()
                val idx = mutable.indexOfFirst { it.id == key }
                if (idx < 0) return false
                val targetIdx = (idx + delta).coerceIn(0, mutable.size - 1)
                if (targetIdx == idx) return false
                val oldContent = tabContentHost.getChildAt(0) ?: tabContentHost
                val before = captureCardPositions(oldContent, "input_")
                val item = mutable.removeAt(idx)
                mutable.add(targetIdx, item)
                tvInputs = mutable
                prefs.saveInputOrder(mutable.map { it.id })
                renderActiveTab(focusContent = false)
                val newContent = tabContentHost.getChildAt(0) ?: tabContentHost
                animateReorderFlip(newContent, "input_", "input_$key", before, floatDp = 3f, movingScale = 1.04f)
                focusViewByTag(tabContentHost, "input_$key")
                true
            }
            ReorderKind.GRID_APP -> {
                val all = getOrderedAllApps().toMutableList()
                val idx = all.indexOfFirst { it.packageName == key }
                if (idx < 0) return false
                val targetIdx = (idx + delta).coerceIn(0, all.size - 1)
                if (targetIdx == idx) return false
                val savedScrollY = appsScrollView?.scrollY ?: 0
                val oldGrid: View = appsGridLayout ?: tabContentHost.getChildAt(0) ?: tabContentHost
                val before = captureCardPositions(oldGrid, "grid_")
                val item = all.removeAt(idx)
                all.add(targetIdx, item)
                prefs.saveAppGridOrder(all.map { it.packageName })
                renderActiveTab(focusContent = false)
                val newGrid: View = appsGridLayout ?: tabContentHost.getChildAt(0) ?: tabContentHost
                appsScrollView?.scrollTo(0, savedScrollY)
                animateReorderFlip(newGrid, "grid_", "grid_$key", before, floatDp = 3f, movingScale = 1.04f)
                focusViewByTag(tabContentHost, "grid_$key")
                appsScrollView?.post { appsScrollView?.scrollTo(0, savedScrollY) }
                true
            }
        }
    }

    private fun exitReorderMode() {
        val key = reorderingPkg ?: return
        val kind = reorderingKind ?: ReorderKind.PINNED_APP
        reorderingPkg = null
        reorderingKind = null
        showReorderBanner(false)
        when (kind) {
            ReorderKind.PINNED_APP -> {
                renderObsidianTiles()
                focusTileByPackage(key)
            }
            ReorderKind.INPUT -> {
                renderActiveTab(focusContent = false)
                focusViewByTag(tabContentHost, "input_$key")
            }
            ReorderKind.GRID_APP -> {
                val savedScrollY = appsScrollView?.scrollY ?: 0
                renderActiveTab(focusContent = false)
                appsScrollView?.post { appsScrollView?.scrollTo(0, savedScrollY) }
                focusViewByTag(tabContentHost, "grid_$key")
            }
        }
        toast("Sıralama kaydedildi")
    }

    private fun focusViewByTag(root: View, tagVal: String) {
        mainHandler.post {
            root.findViewWithTag<View>(tagVal)?.requestFocus()
        }
    }

    private fun getOrderedAllApps(): List<AppItem> {
        val all = (pinnedApps + otherApps).distinctBy { it.packageName }
        val order = prefs.getAppGridOrder()
        if (order.isEmpty()) return all
        val orderIdx = order.withIndex().associate { it.value to it.index }
        return all.sortedWith(compareBy<AppItem> { orderIdx[it.packageName] ?: Int.MAX_VALUE })
    }

    private fun applySavedInputOrderAndLabels(raw: List<TvInputItem>): List<TvInputItem> {
        val relabeled = raw.map { inp ->
            val custom = prefs.getCustomInputLabel(inp)
            if (custom != inp.label) inp.copy(label = custom) else inp
        }
        val order = prefs.getInputOrder()
        if (order.isEmpty()) return relabeled
        val orderIdx = order.withIndex().associate { it.value to it.index }
        return relabeled.sortedWith(compareBy<TvInputItem> { orderIdx[it.id] ?: Int.MAX_VALUE })
    }

    private fun focusActiveRailTab(): Boolean {
        val triple = railTabViews[activeTab] ?: return false
        triple.first.requestFocus()
        return true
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
                text = "Taşıma Modu  ·  ◀ ▶ ile kaydır  ·  OK veya Geri: Bırak"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(0xFFF4F1EA.toInt())
                typeface = fontSemiBold
                setPadding(dp(20f), dp(9f), dp(20f), dp(9f))
                background = GradientDrawable().apply {
                    cornerRadius = dpF(20f)
                    setColor(0xEC14161D.toInt())
                    setStroke(dp(1.25f), 0xB8F4F1EA.toInt())
                }
                elevation = dpF(20f)
            }
            rootFrame.addView(
                tv,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                ).apply { topMargin = dp(24f) }
            )
            reorderBanner = tv
        }
        reorderBanner?.visibility = View.VISIBLE
    }

    /** Leftmost card pressing Left smoothly moves to the R2 Left Rail; rightmost card pressing Right stays locked. */
    private fun lockHorizontalEdges(row: ViewGroup, allowLeftToRail: Boolean = true) {
        val count = row.childCount
        for (i in 0 until count) {
            val child = row.getChildAt(i)
            child.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (i == 0 && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        if (allowLeftToRail) focusActiveRailTab()
                        return@setOnKeyListener true
                    }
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

    private fun parseCinemaTitleAndSub(): Pair<String, String> {
        val raw = currentCinemaCaption.trim()
        if (raw.isEmpty()) return Pair("CamTV", "")
        val m = Regex("^(.+?)\\s*\\((\\d{4})\\)$").find(raw)
        return if (m != null) {
            Pair(m.groupValues[1].trim(), "Film & Dizi · ${m.groupValues[2]}")
        } else {
            Pair(raw, "Film & Dizi")
        }
    }

    private fun updateCinemaCaptionUi() {
        val titleTv = heroTitleText
        val subTv = heroSubText ?: cinemaCaptionText
        if (prefs.getBackdropMode() == BackdropMode.CINEMA && currentCinemaCaption.isNotBlank()) {
            val (t, sub) = parseCinemaTitleAndSub()
            val curFocus = currentFocus
            val focusingAppTile = curFocus != null && curFocus.parent === tilesRow
            if (!focusingAppTile) {
                heroKickerText?.text = "SİNEMA ARKA PLANI"
                titleTv?.text = t
                subTv?.text = sub
                subTv?.visibility = if (sub.isNotBlank()) View.VISIBLE else View.GONE
            }
        } else {
            subTv?.visibility = View.GONE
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

        // Layer 2: BeoCinema v3.0 — Left R2 Architectural Rail + Full-Bleed Pure Cinema Stage
        val rootRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }

        val leftRail = buildLeftRail().apply {
            elevation = dpF(20f)
            translationZ = dpF(18f)
        }
        rootRow.addView(
            leftRail,
            LinearLayout.LayoutParams(
                dp(58f),
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                leftMargin = dp(14f)
                topMargin = dp(18f)
                bottomMargin = dp(18f)
            }
        )

        tabContentHost = FrameLayout(this).apply {
            clipChildren = true
            clipToPadding = false
            setPadding(dp(26f), dp(24f), dp(36f), dp(20f))
        }
        rootRow.addView(
            tabContentHost,
            LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f
            )
        )

        rootFrame.addView(
            rootRow,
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

        // Layer 2.6: Floating Smoked-Glass Tooltip (Top Bar icons + Left Architectural Rail labels)
        topBarTooltip = TextView(this).apply {
            visibility = View.INVISIBLE
            alpha = 0f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(if (isDark) 0xF5F4F1EA.toInt() else GlassTheme.inkPrimary(false))
            typeface = fontMedium
            letterSpacing = 0.03f
            includeFontPadding = false
            elevation = dpF(12f)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isDark) intArrayOf(0xF020242E.toInt(), 0xF511141B.toInt())
                else intArrayOf(0xF5FFFFFF.toInt(), 0xF0EDF2FA.toInt())
            ).apply {
                cornerRadius = dpF(10f)
                setStroke(dp(1f), if (isDark) 0x3AF4F1EA else 0x26101D2E)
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
        topBarTooltip.animate()
            .alpha(1f)
            .setDuration(140L)
            .setInterpolator(GlassTheme.drawerInterpolator)
            .start()
    }

    private fun showRailTooltip(anchor: View, label: String) {
        if (anchor.width <= 0 || anchor.height <= 0) return
        topBarTooltip.text = label
        topBarTooltip.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val tipH = topBarTooltip.measuredHeight
        val anchorLoc = IntArray(2)
        val rootLoc = IntArray(2)
        anchor.getLocationInWindow(anchorLoc)
        rootFrame.getLocationInWindow(rootLoc)

        val targetX = (anchorLoc[0] - rootLoc[0]) + anchor.width + dpF(10f)
        val targetY = (anchorLoc[1] - rootLoc[1]) + (anchor.height - tipH) * 0.5f

        topBarTooltip.animate().cancel()
        topBarTooltip.translationX = targetX - dpF(6f)
        topBarTooltip.translationY = targetY
        topBarTooltip.visibility = View.VISIBLE
        topBarTooltip.animate()
            .alpha(1f)
            .translationX(targetX)
            .setDuration(155L)
            .setInterpolator(GlassTheme.drawerInterpolator)
            .start()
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

    /** OHALOS v3.4 — L1 Floating Obsidian Pill Left Rail (Smoked-Glass Capsule + Inverted Ivory Focus Pill + Floating Label). */
    private fun buildLeftRail(): FrameLayout {
        val capsuleBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (isDark) {
                intArrayOf(0xEB1B1E28.toInt(), 0xEE12141C.toInt(), 0xF20C0E14.toInt())
            } else {
                intArrayOf(0xF5FFFFFF.toInt(), 0xF0F1F5FB.toInt(), 0xECE7EEF8.toInt())
            }
        ).apply {
            cornerRadius = dpF(29f)
            setStroke(dp(1f), if (isDark) 0x26F4F1EA else 0x28101D2E)
        }

        val railOuter = FrameLayout(this).apply {
            background = capsuleBg
            clipChildren = false
            clipToPadding = false
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(16f), 0, dp(16f))
        }

        railTabViews.clear()
        railIconViews.clear()
        railAllItems.clear()

        fun makeRailItem(
            iconType: QuickIconView.IconType,
            tooltip: String,
            tab: HomeTab? = null,
            onClick: () -> Unit
        ): FrameLayout {
            val row = FrameLayout(this).apply {
                isFocusable = true
                isClickable = true
                clipChildren = false
                clipToPadding = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(46f)
                ).apply { bottomMargin = dp(6f) }
            }

            // Placeholder pillar (unused in L1 inverted-pill design, kept hidden for struct compatibility)
            val pillar = View(this).apply {
                visibility = View.GONE
                isFocusable = false
            }
            row.addView(pillar, FrameLayout.LayoutParams(1, 1))

            // Centered pill behind icon (solid warm-ivory when focused, frosted glass when active tab)
            val sqBg = GradientDrawable().apply {
                cornerRadius = dpF(15f)
                setColor(Color.TRANSPARENT)
            }
            val sq = FrameLayout(this).apply {
                background = sqBg
                isFocusable = false
            }
            val ic = QuickIconView(this, iconType).apply {
                setIconColor(if (isDark) 0x66F4F1EA else 0x78101D2E)
                isFocusable = false
            }
            sq.addView(ic, FrameLayout.LayoutParams(dp(19f), dp(19f), Gravity.CENTER))
            row.addView(sq, FrameLayout.LayoutParams(dp(42f), dp(40f), Gravity.CENTER))

            railAllItems.add(RailItemHolder(tab, row, pillar, sqBg, ic))
            if (tab != null) {
                railTabViews[tab] = Triple(row, pillar, sqBg)
                railIconViews[tab] = ic
            }

            row.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    elasticFocusOverlay.hide()
                    v.animate().scaleX(1.07f).scaleY(1.07f).setDuration(155L)
                        .setInterpolator(GlassTheme.drawerInterpolator).start()
                    updateNavTabVisuals()
                    showRailTooltip(v, tooltip)
                } else {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                    hideTopBarTooltip(tooltip)
                    mainHandler.post { updateNavTabVisuals() }
                }
            }

            row.setOnClickListener { onClick() }
            return row
        }

        // Top flexible spacer so 4 core tabs sit gracefully centered vertically
        col.addView(View(this).apply {
            isFocusable = false
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(1, 0, 1f))

        // 1. Senin İçin (Home)
        col.addView(makeRailItem(QuickIconView.IconType.HOME, "Senin İçin", HomeTab.FOR_YOU) {
            switchTab(HomeTab.FOR_YOU, focusContent = true)
        })
        // 2. Girişler (directly under Home)
        col.addView(makeRailItem(QuickIconView.IconType.HDMI, "Girişler", HomeTab.INPUTS) {
            switchTab(HomeTab.INPUTS, focusContent = true)
        })
        // 3. Dizilerim (with unwatched update badge dot)
        val seriesRow = makeRailItem(QuickIconView.IconType.SERIES, "Dizilerim", HomeTab.SERIES) {
            switchTab(HomeTab.SERIES, focusContent = true)
        }
        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFF4F1EA.toInt())
            }
            visibility = if (trackedSeries.any { it.hasUnwatchedUpdate }) View.VISIBLE else View.GONE
            isFocusable = false
        }
        seriesBadgeDot = dot
        seriesRow.addView(
            dot,
            FrameLayout.LayoutParams(dp(5.5f), dp(5.5f), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(7f)
                rightMargin = dp(10f)
            }
        )
        col.addView(seriesRow)
        // 4. Uygulamalar
        col.addView(makeRailItem(QuickIconView.IconType.GRID, "Uygulamalar", HomeTab.APPS) {
            switchTab(HomeTab.APPS, focusContent = true)
        })

        // Bottom flexible spacer separating utilities
        col.addView(View(this).apply {
            isFocusable = false
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(1, 0, 1f))

        col.addView(makeRailItem(QuickIconView.IconType.MIC, "Sesli Arama") {
            launchVoiceSearch()
        })
        col.addView(makeRailItem(QuickIconView.IconType.SETTINGS, "Kontrol Merkezi") {
            showSettingsModal()
        })

        // Deterministic D-pad Navigation for Left Rail:
        // Guaranteed seamless vertical navigation between:
        // Home (0) <-> Inputs (1) <-> Series (2) <-> Apps (3) <-> Mic (4) <-> Settings (5)
        railAllItems.forEach { item ->
            item.row.id = View.generateViewId()
        }
        railAllItems.forEachIndexed { idx, item ->
            val prevItem = railAllItems.getOrNull(idx - 1)
            val nextItem = railAllItems.getOrNull(idx + 1)

            if (prevItem != null) {
                item.row.nextFocusUpId = prevItem.row.id
            }
            if (nextItem != null) {
                item.row.nextFocusDownId = nextItem.row.id
            }
            item.row.nextFocusLeftId = item.row.id

            item.row.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (nextItem != null) {
                                nextItem.row.requestFocus()
                            }
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (prevItem != null) {
                                prevItem.row.requestFocus()
                            }
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (item.tab != null) {
                                if (activeTab != item.tab) {
                                    switchTab(item.tab, focusContent = true)
                                } else {
                                    val target = if (activeTab == HomeTab.FOR_YOU) firstTileView else firstTabContentView
                                    (target ?: firstTileView ?: firstTabContentView)?.requestFocus()
                                }
                            } else {
                                val target = if (activeTab == HomeTab.FOR_YOU) firstTileView else firstTabContentView
                                (target ?: firstTileView ?: firstTabContentView)?.requestFocus()
                            }
                            return@setOnKeyListener true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER -> {
                            item.row.performClick()
                            return@setOnKeyListener true
                        }
                    }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                        return@setOnKeyListener true
                    }
                }
                false
            }
        }

        railOuter.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        updateNavTabVisuals()
        return railOuter
    }

    private fun updateNavTabVisuals() {
        val anyRailFocused = railAllItems.any { it.row.hasFocus() }
        for (item in railAllItems) {
            val focused = item.row.hasFocus()
            val isSelected = item.tab != null && item.tab == activeTab
            item.pillar.visibility = View.GONE
            when {
                focused -> {
                    // L1 Inverted Warm-Ivory Pill — unmistakable focus from 3 meters away
                    item.sqBg.setColor(if (isDark) 0xFFF4F1EA.toInt() else GlassTheme.ACCENT_AZURE)
                    item.sqBg.setStroke(dp(1f), Color.TRANSPARENT)
                    item.icon.setIconColor(if (isDark) 0xFF101218.toInt() else Color.WHITE)
                }
                !anyRailFocused && isSelected -> {
                    // Active tab marker while browsing cards: frosted ivory glass pill + crisp rim
                    item.sqBg.setColor(if (isDark) 0x26F4F1EA else 0x200A84FF)
                    item.sqBg.setStroke(dp(1.2f), if (isDark) 0x52F4F1EA else 0x440A84FF)
                    item.icon.setIconColor(if (isDark) 0xFFF4F1EA.toInt() else GlassTheme.ACCENT_AZURE)
                }
                anyRailFocused && isSelected -> {
                    // While browsing other rail items, keep subtle marker so focused pill dominates
                    item.sqBg.setColor(if (isDark) 0x16F4F1EA else 0x120A84FF)
                    item.sqBg.setStroke(dp(1f), Color.TRANSPARENT)
                    item.icon.setIconColor(if (isDark) 0x99F4F1EA.toInt() else 0x99101D2E.toInt())
                }
                else -> {
                    item.sqBg.setColor(Color.TRANSPARENT)
                    item.sqBg.setStroke(dp(1f), Color.TRANSPARENT)
                    item.icon.setIconColor(if (isDark) 0x62F4F1EA else 0x74101D2E)
                }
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
        showQuickSearchModal()
    }

    private fun triggerSystemVoiceIntent(): Boolean {
        val pm = packageManager
        val intents = listOf(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            },
            Intent(SearchManager.INTENT_ACTION_GLOBAL_SEARCH),
            Intent(Intent.ACTION_ASSIST),
            Intent(Intent.ACTION_VOICE_COMMAND)
        )
        for (intent in intents) {
            try {
                if (intent.resolveActivity(pm) != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    return true
                }
            } catch (_: Throwable) {
            }
        }
        return try {
            onSearchRequested()
        } catch (_: Throwable) {
            false
        }
    }

    private fun showQuickSearchModal() {
        val monoIcon = if (isDark) 0xDCF4F1EA.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(460f, padH = 22f, padV = 20f)

        panel.addView(TextView(this).apply {
            text = "ARAMA & SESLİ KOMUT"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(boneTertiary())
            typeface = fontSemiBold
            letterSpacing = 0.16f
        }, matchWrap(bottom = 3f))

        panel.addView(TextView(this).apply {
            text = "Uygulama veya İçerik Ara"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 12f))

        val inputBg = GradientDrawable().apply {
            cornerRadius = dpF(12f)
            setColor(if (isDark) 0x1EFFFFFF else 0x80FFFFFF.toInt())
            setStroke(dp(1.2f), if (isDark) 0x44F4F1EA else 0x3A101D2E)
        }
        val queryField = android.widget.EditText(this).apply {
            hint = "Örn: YouTube, Netflix, film adı..."
            setHintTextColor(boneTertiary())
            setTextColor(bonePrimary())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = fontMedium
            background = inputBg
            isSingleLine = true
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            isFocusable = true
            isFocusableInTouchMode = true
        }
        panel.addView(queryField, matchWrap(bottom = 10f))

        val resultsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        panel.addView(resultsBox, matchWrap(bottom = 10f))

        fun refreshMatches(raw: String) {
            resultsBox.removeAllViews()
            val q = raw.trim().lowercase(Locale("tr", "TR"))
            if (q.isEmpty()) return
            val all = (pinnedApps + otherApps).distinctBy { it.packageName }
            val hits = all.filter {
                it.label.lowercase(Locale("tr", "TR")).contains(q) ||
                    it.packageName.lowercase(Locale.ROOT).contains(q)
            }.take(4)
            for (app in hits) {
                resultsBox.addView(makeModalButton("${app.label} aç", QuickIconView.IconType.RIGHT, monoIcon) {
                    closeModal()
                    launchAndRecordApp(app)
                })
            }
        }

        queryField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshMatches(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        val ytBtn = makeModalButton("YouTube'da Ara", QuickIconView.IconType.RIGHT, monoIcon) {
            val q = queryField.text?.toString()?.trim().orEmpty()
            closeModal()
            try {
                val uri = if (q.isNotEmpty()) {
                    Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(q)}")
                } else {
                    Uri.parse("https://www.youtube.com")
                }
                startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {
                toast("YouTube açılamadı")
            }
        }
        panel.addView(ytBtn)

        val micBtn = makeModalButton("Sistem Sesli Arama / Mikrofonu Dene", QuickIconView.IconType.MIC, monoIcon) {
            closeModal()
            if (!triggerSystemVoiceIntent()) {
                toast("TV mikrofon / sesli asistan servisi yanıt vermedi")
            }
        }
        panel.addView(micBtn)

        val micSettingsBtn = makeModalButton("TV Sesli Komut & Mikrofon Ayarları", QuickIconView.IconType.SETTINGS, monoIcon) {
            closeModal()
            openSystemIntent(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_SETTINGS)
        }
        panel.addView(micSettingsBtn)

        panel.addView(makeModalButton("Kapat", QuickIconView.IconType.LEFT, monoIcon) { closeModal() })
        openModal(panel, queryField)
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
        soundEngine.playTabSwitch()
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
        heroKickerText = null
        heroTitleText = null
        heroSubText = null

        val contentView: View = when (activeTab) {
            HomeTab.FOR_YOU -> buildForYouTab()
            HomeTab.SERIES -> buildSeriesTab()
            HomeTab.INPUTS -> buildInputsTab()
            HomeTab.APPS -> buildAppsTab()
        }
        applyUrbanistRecursive(contentView)
        val skipFade = reorderingPkg != null
        if (!skipFade) {
            contentView.alpha = 0f
            contentView.translationX = dpF(10f)
        }
        tabContentHost.addView(
            contentView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        if (!skipFade) {
            contentView.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(210L)
                .setInterpolator(GlassTheme.drawerInterpolator)
                .withLayer()
                .start()
        }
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
     * CamTV v3.0 — BeoCinema Pure Cinema Home Stage:
     * - Zero pills, zero white box borders, single left architectural axis
     * - Top row: crisp tabular Urbanist clock/date (left) + pure-typography Atakum weather (right)
     * - Middle: Editorial Serif hero title + kicker (zero dot!) + subtitle
     * - Bottom: frameless pure-lift favorite app cards
     * - 2nd Layer (D-pad Down): Editorial Serif "İzlemeye Devam Et" frameless poster strip
     */
    private fun buildForYouTab(): View {
        val vScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        forYouScrollView = vScroll

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(24f))
        }

        // Top Architectural Row: Compact Clock/Date (left) + Pure Typography Weather (right)
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4f), 0, dp(72f))
        }

        val shadowCol = if (isDark) 0x88000000.toInt() else 0x00000000
        val clockCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stageClockText = TextView(this).apply {
            text = clockFormat.format(Date())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(bonePrimary())
            typeface = fontRegular
            includeFontPadding = false
            letterSpacing = -0.02f
            if (isDark) setShadowLayer(dpF(6f), 0f, dpF(2f), shadowCol)
        }
        clockCol.addView(stageClockText)

        stageDateText = TextView(this).apply {
            text = fullDateFormat.format(Date()).uppercase(Locale("tr", "TR"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(boneTertiary())
            typeface = fontMedium
            letterSpacing = 0.08f
            setPadding(0, dp(3f), 0, 0)
            if (isDark) setShadowLayer(dpF(4f), 0f, dpF(1f), shadowCol)
        }
        clockCol.addView(stageDateText)
        topRow.addView(clockCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Pure-typography clickable Atakum Weather (zero pill border at rest, refined glass border on focus)
        val weatherTouchBg = GradientDrawable().apply {
            cornerRadius = dpF(12f)
            setColor(Color.TRANSPARENT)
        }
        val weatherBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            background = weatherTouchBg
            isFocusable = true
            isClickable = true
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        }
        val tempRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stageWeatherIcon = WeatherIconView(this)
        tempRow.addView(stageWeatherIcon, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { rightMargin = dp(7f) })
        stageCityText = TextView(this).apply {
            text = "Atakum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(boneSecondary())
            typeface = fontRegular
            setPadding(0, 0, dp(6f), 0)
            if (isDark) setShadowLayer(dpF(4f), 0f, dpF(1f), shadowCol)
        }
        tempRow.addView(stageCityText)
        stageTempText = TextView(this).apply {
            text = "--°"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(bonePrimary())
            typeface = fontSemiBold
            includeFontPadding = false
            if (isDark) setShadowLayer(dpF(5f), 0f, dpF(1.5f), shadowCol)
        }
        tempRow.addView(stageTempText)
        weatherBox.addView(tempRow)

        stageRainText = TextView(this).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(boneSecondary())
            typeface = fontMedium
            setPadding(0, dp(2f), 0, 0)
        }
        weatherBox.addView(stageRainText)

        weatherBox.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                forYouScrollView?.smoothScrollTo(0, 0)
                weatherTouchBg.setColor(if (isDark) 0x22F4F1EA else 0x2A101D2E)
                weatherTouchBg.setStroke(dp(1f), if (isDark) 0x52F4F1EA else 0x440A84FF)
                elasticFocusOverlay.hide()
            } else {
                weatherTouchBg.setColor(Color.TRANSPARENT)
                weatherTouchBg.setStroke(0, Color.TRANSPARENT)
            }
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.04f, liftDp = 1f)
        }
        weatherBox.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener true
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    focusActiveRailTab()
                    return@setOnKeyListener true
                }
            }
            false
        }
        weatherBox.setOnClickListener { showWeatherModal() }
        topRow.addView(weatherBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        col.addView(topRow, matchWrap())

        // Editorial Serif Hero Block (aligned strictly on left axis, ZERO dot! Clickable -> Film/Dizi Detay & Fragman)
        val heroFocusBg = GradientDrawable().apply {
            cornerRadius = dpF(14f)
            setColor(Color.TRANSPARENT)
        }
        val heroBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = heroFocusBg
            outlineProvider = roundedOutline(dpF(14f))
            clipToOutline = true
            isFocusable = true
            isClickable = true
            setPadding(dp(14f), dp(10f), dp(16f), dp(12f))
        }
        heroKickerText = TextView(this).apply {
            text = "SİNEMA ARKA PLANI"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(boneTertiary())
            typeface = fontSemiBold
            letterSpacing = 0.16f
            if (isDark) setShadowLayer(dpF(8f), 0f, dpF(2f), 0xB0000000.toInt())
        }
        heroBlock.addView(heroKickerText)

        heroTitleText = TextView(this).apply {
            text = "CamTV"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
            setTextColor(bonePrimary())
            typeface = fontSerif
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4f), 0, 0)
            if (isDark) setShadowLayer(dpF(16f), 0f, dpF(4f), 0xCC000000.toInt())
        }
        heroBlock.addView(heroTitleText)

        heroSubText = TextView(this).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(boneSecondary())
            typeface = fontRegular
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(5f), 0, 0)
            if (isDark) setShadowLayer(dpF(10f), 0f, dpF(2f), 0xB8000000.toInt())
        }
        heroBlock.addView(heroSubText)
        val heroDetailHint = TextView(this).apply {
            text = "OK · Detay & Fragman ›"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(bonePrimary())
            typeface = fontSemiBold
            letterSpacing = 0.04f
            alpha = 0f
            setPadding(0, dp(6f), 0, 0)
        }
        heroBlock.addView(heroDetailHint)

        heroBlock.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                elasticFocusOverlay.hide()
                forYouScrollView?.smoothScrollTo(0, 0)
                heroFocusBg.setColor(if (isDark) 0x1AF4F1EA else 0x24101D2E)
                heroFocusBg.setStroke(dp(1f), if (isDark) 0x48F4F1EA else 0x440A84FF)
                heroDetailHint.animate().alpha(0.90f).setDuration(160L).start()
            } else {
                heroFocusBg.setColor(Color.TRANSPARENT)
                heroFocusBg.setStroke(0, Color.TRANSPARENT)
                heroDetailHint.animate().alpha(0f).setDuration(140L).start()
            }
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.015f, liftDp = 1f)
        }
        heroBlock.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    focusActiveRailTab()
                    return@setOnKeyListener true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener true
            }
            false
        }
        heroBlock.setOnClickListener { showCinemaDetailModal() }
        cinemaCaptionText = heroSubText
        col.addView(heroBlock, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = dp(2f)
            bottomMargin = dp(10f)
        })

        // Bottom Frameless Pure-Lift Favorite Apps Row
        val tilesScroll = makeHorizontalStrip()
        tilesScrollView = tilesScroll
        val tRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(14f), dp(22f), dp(28f), dp(36f))
        }
        tilesRow = tRow
        tilesScroll.addView(tRow)
        col.addView(tilesScroll, matchWrap())

        // --- 2ND LAYER (Scrolls smoothly into view on D-pad Down) ---
        col.addView(TextView(this).apply {
            text = "İzlemeye Devam Et"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(bonePrimary())
            typeface = fontSerif
            setPadding(dp(2f), dp(12f), dp(4f), dp(2f))
        }, matchWrap())

        val wnScroll = makeHorizontalStrip()
        watchNextScrollView = wnScroll
        val wnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(14f), dp(18f), dp(28f), dp(24f))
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
        val curFocus = currentFocus
        var focusedIdx = -1
        if (curFocus != null) {
            for (i in 0 until row.childCount) {
                if (row.getChildAt(i) === curFocus || isViewInside(curFocus, row.getChildAt(i))) {
                    focusedIdx = i
                    break
                }
            }
        }
        row.removeAllViews()
        val allApps = (pinnedApps + otherApps).distinctBy { it.packageName }
        watchNextItems.forEachIndexed { idx, item ->
            row.addView(buildWatchNextCard(item, idx, allApps))
        }
        lockHorizontalEdges(row)
        if (focusedIdx >= 0 && row.childCount > 0) {
            val restoreIdx = focusedIdx.coerceAtMost(row.childCount - 1)
            row.getChildAt(restoreIdx)?.requestFocus()
        }
    }

    private fun buildWatchNextCard(item: WatchNextItem, index: Int, allApps: List<AppItem>): View {
        val cardRadius = dpF(18f)
        val glass = makeGlass(
            cornerRadiusPx = cardRadius,
            shadowPadPx = 0f,
            accentColor = item.accentColor,
            strongGlass = true,
            cornerWash = true,
            drawFocusRing = false
        )
        val card = FrameLayout(this).apply {
            background = glass
            outlineProvider = roundedOutline(cardRadius)
            clipToOutline = true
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
                outlineProvider = roundedOutline(cardRadius)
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
            card.addView(posterWrap, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))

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

        val cardSurface = BeoCardSurfaceView(
            context = this,
            cornerRadiusPx = dpF(18f),
            accentColor = item.accentColor,
            isDark = isDark,
            drawGrain = false,
            drawAccentBloom = false
        )
        card.addView(cardSurface, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val kineticLight = addKineticLightOverlay(card, dpF(18f), item.accentColor)
        val glintView = SpecularGlintView(this, dpF(18f))
        card.addView(glintView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        card.setOnFocusChangeListener { v, hasFocus ->
            glass.setFocusedState(false)
            cardSurface.setCardFocused(hasFocus)
            kineticLight.animate().alpha(if (hasFocus) 1f else 0f).setDuration(160L).start()
            GlassTheme.animateFocus(
                v, hasFocus,
                scaleUp = 1.10f,
                liftDp = 8f,
                keyCode = lastDpadKeyCode,
                parallaxChild = inner
            )
            if (hasFocus) {
                elasticFocusOverlay.hide()
                glintView.triggerGlint()
                if (index == 0) watchNextScrollView?.smoothScrollTo(0, 0)
                applyRowDepthDimming(watchNextRow, v)
                backdropView.setFocusAmbientColor(item.accentColor, 0.75f)
            } else {
                mainHandler.post {
                    val cur = currentFocus
                    if (cur == null || cur.parent !== watchNextRow) {
                        applyRowDepthDimming(watchNextRow, null)
                    }
                }
            }
        }
        card.isLongClickable = true
        card.setOnClickListener {
            if (!watchNextRepo.launchItem(item, appRepo, allApps)) {
                toast("${item.title} açılamadı")
            }
        }
        card.setOnLongClickListener {
            soundEngine.playLongPressLock()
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
                val changed = items.map { "${it.id}|${it.progressPct}|${it.subtitle}" } !=
                    watchNextItems.map { "${it.id}|${it.progressPct}|${it.subtitle}" }
                watchNextItems = items
                if (activeTab == HomeTab.FOR_YOU && (changed || (watchNextRow?.childCount ?: 0) == 0)) {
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

    /** OHALOS v3.5.0 — Apple Liquid Glass studio light overlay: vivid brand bloom + sapphire overhead specular + luminous prismatic glass rim. */
    private fun addKineticLightOverlay(card: FrameLayout, radiusPx: Float, accentColor: Int): View {
        val overlay = object : View(this@MainActivity) {
            private val bloomPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            private val sheenPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            private val rimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dpF(2.2f)
            }
            private val filamentPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            private val rectF = android.graphics.RectF()
            private val rimRectF = android.graphics.RectF()
            private var lastW = 0f
            private var lastH = 0f

            override fun onDraw(canvas: android.graphics.Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) return
                rectF.set(0f, 0f, w, h)
                val halfStroke = rimPaint.strokeWidth * 0.5f
                rimRectF.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
                if (w != lastW || h != lastH) {
                    lastW = w
                    lastH = h
                    // Vivid radial brand atmospheric bloom inside the glass
                    bloomPaint.shader = android.graphics.RadialGradient(
                        w * 0.78f, h * 0.20f, kotlin.math.max(w, h) * 0.96f,
                        GlassTheme.withAlpha(accentColor, if (isDark) 0.52f else 0.30f),
                        0x00000000,
                        android.graphics.Shader.TileMode.CLAMP
                    )
                    // Polished sapphire glass overhead studio reflection
                    sheenPaint.shader = android.graphics.LinearGradient(
                        0f, 0f, 0f, h * 0.70f,
                        intArrayOf(
                            if (isDark) 0x48FFFFFF else 0x52FFFFFF,
                            if (isDark) 0x16FFFFFF else 0x1CFFFFFF,
                            0x00000000
                        ),
                        floatArrayOf(0f, 0.36f, 1f),
                        android.graphics.Shader.TileMode.CLAMP
                    )
                    // Prismatic Liquid Glass rim: bright ivory top-left -> soft platinum -> brand accent bottom-right
                    rimPaint.shader = android.graphics.LinearGradient(
                        0f, 0f, w, h,
                        intArrayOf(
                            if (isDark) 0xF5FFFFFF.toInt() else 0xFFFFFFFF.toInt(),
                            if (isDark) 0x80F4F1EA.toInt() else 0xAAFFFFFF.toInt(),
                            GlassTheme.withAlpha(accentColor, if (isDark) 0.92f else 0.78f)
                        ),
                        floatArrayOf(0f, 0.45f, 1f),
                        android.graphics.Shader.TileMode.CLAMP
                    )
                    // Top-edge luminous specular filament
                    val inset = dpF(18f).coerceAtMost(w * 0.20f)
                    filamentPaint.shader = android.graphics.LinearGradient(
                        inset, 0f, w - inset, 0f,
                        intArrayOf(
                            0x00FFFFFF,
                            0xF5FFFFFF.toInt(),
                            0x00FFFFFF
                        ),
                        floatArrayOf(0f, 0.5f, 1f),
                        android.graphics.Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rectF, radiusPx, radiusPx, bloomPaint)
                canvas.drawRoundRect(rectF, radiusPx, radiusPx, sheenPaint)
                val rimR = (radiusPx - halfStroke).coerceAtLeast(1f)
                canvas.drawRoundRect(rimRectF, rimR, rimR, rimPaint)
                val inset = dpF(18f).coerceAtMost(w * 0.20f)
                canvas.drawRect(inset, 0f, w - inset, dpF(2.5f), filamentPaint)
            }
        }.apply {
            alpha = 0f
            isClickable = false
            isFocusable = false
        }
        card.addView(
            overlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return overlay
    }

    /** BeoCinema v3.0 Depth-of-Field — unfocused sibling cards dim to 50% so focused card commands the stage. */
    private fun applyRowDepthDimming(row: LinearLayout?, focusedChild: View?) {
        if (row == null) return
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            val targetAlpha = when {
                focusedChild == null -> 1f
                child === focusedChild -> 1f
                else -> 0.50f
            }
            if (child.alpha != targetAlpha) {
                child.animate().alpha(targetAlpha).setDuration(160L).start()
            }
        }
    }

    private fun setHeroContentSmooth(kickerText: String, titleText: String, subText: String, showSub: Boolean) {
        val kicker = heroKickerText ?: return
        val titleTv = heroTitleText ?: return
        val subTv = heroSubText ?: return
        val changed = titleTv.text.toString() != titleText || kicker.text.toString() != kickerText

        kicker.text = kickerText
        titleTv.text = titleText
        subTv.text = subText
        subTv.visibility = if (showSub) View.VISIBLE else View.GONE

        if (changed) {
            val glidePx = dpF(5f)
            titleTv.animate().cancel()
            titleTv.alpha = 0.25f
            titleTv.translationY = glidePx
            titleTv.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(190L)
                .setInterpolator(GlassTheme.drawerInterpolator)
                .start()

            kicker.animate().cancel()
            kicker.alpha = 0.45f
            kicker.animate().alpha(1f).setDuration(165L).start()

            if (showSub) {
                subTv.animate().cancel()
                subTv.alpha = 0.35f
                subTv.translationY = dpF(3f)
                subTv.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(190L)
                    .setInterpolator(GlassTheme.drawerInterpolator)
                    .start()
            }
        }
    }

    /** BeoCinema v3.0 Editorial Serif Hero Spotlight — updates kicker/title/subtitle smoothly without touching high-res cinema backdrop. */
    private fun applyAppSpotlight(app: AppItem?) {
        val (cinemaTitle, cinemaSub) = parseCinemaTitleAndSub()
        if (app == null) {
            setHeroContentSmooth(
                kickerText = "SİNEMA ARKA PLANI",
                titleText = cinemaTitle,
                subText = cinemaSub,
                showSub = cinemaSub.isNotBlank()
            )
            return
        }

        val entry = prefs.getMediaHistory().firstOrNull { it.packageName == app.packageName }
        if (entry != null) {
            val tb = WatchNextRepository.formatTimeBadge(entry.positionMs, entry.durationMs)
            val rem = WatchNextRepository.formatRemaining(entry.positionMs, entry.durationMs)
            val parts = listOfNotNull(tb, rem, entry.subtitle.takeIf { it.isNotBlank() && it != entry.title })
            setHeroContentSmooth(
                kickerText = "${app.label.uppercase(Locale("tr", "TR"))} · KALDIĞIN YERDEN",
                titleText = entry.title,
                subText = parts.joinToString("  ·  "),
                showSub = true
            )
        } else {
            setHeroContentSmooth(
                kickerText = "${app.label.uppercase(Locale("tr", "TR"))} · FAVORİ",
                titleText = if (currentCinemaCaption.isNotBlank()) cinemaTitle else app.label,
                subText = shortTagForApp(app),
                showSub = true
            )
        }
    }

    private fun addMoveChevrons(container: FrameLayout, showLeft: Boolean, showRight: Boolean) {
        if (showLeft) {
            container.addView(TextView(this).apply {
                text = "‹"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTextColor(0xF5F4F1EA.toInt())
                typeface = fontSemiBold
                includeFontPadding = false
                setPadding(dp(7f), 0, 0, 0)
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            ))
        }
        if (showRight) {
            container.addView(TextView(this).apply {
                text = "›"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTextColor(0xF5F4F1EA.toInt())
                typeface = fontSemiBold
                includeFontPadding = false
                setPadding(0, 0, dp(7f), 0)
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.CENTER_VERTICAL
            ))
        }
    }

    private fun buildObsidianAppTile(app: AppItem, index: Int): View {
        val minimalMode = prefs.getCardStyleMode() == CardStyleMode.MINIMAL_ANTHRACITE
        val radius = dpF(16f)
        val isReorderActive = reorderingKind == ReorderKind.PINNED_APP && reorderingPkg != null
        val isMovingThis = isReorderActive && reorderingPkg == app.packageName
        val totalPins = pinnedApps.size

        val tileW = dp(164f)

        val glass = makeGlass(
            cornerRadiusPx = radius,
            shadowPadPx = 0f,
            accentColor = app.accentColor,
            strongGlass = true,
            cornerWash = !minimalMode,
            drawFocusRing = false
        )

        val minimalBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (isDark) {
                intArrayOf(0xAA242A3A.toInt(), 0xBE131722.toInt(), 0xCC0A0D14.toInt())
            } else {
                intArrayOf(0xCCFFFFFF.toInt(), 0xC4EFF3FA.toInt(), 0xBCE2EAF6.toInt())
            }
        ).apply {
            cornerRadius = radius
            setStroke(
                dp(if (isMovingThis) 1.8f else 1.2f),
                if (isMovingThis) 0xD8F4F1EA.toInt() else (if (isDark) 0x32FFFFFF else 0x38101D2E)
            )
        }

        val card = FrameLayout(this).apply {
            tag = "pin_${app.packageName}"
            background = if (minimalMode || isMovingThis) minimalBg else glass
            outlineProvider = roundedOutline(radius)
            clipToOutline = true
            isFocusable = true
            isClickable = true
            isLongClickable = true
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(tileW, dp(104f)).apply {
                rightMargin = dp(14f)
            }
            if (isMovingThis) {
                translationY = -dpF(10f)
                scaleX = 1.07f
                scaleY = 1.07f
                elevation = dpF(20f)
                translationZ = dpF(14f)
                alpha = 1f
            } else if (isReorderActive) {
                scaleX = 0.96f
                scaleY = 0.96f
                alpha = 0.58f
            } else {
                scaleX = 0.96f
                scaleY = 0.96f
            }
        }

        var cardSurface: BeoCardSurfaceView? = null
        if (minimalMode) {
            cardSurface = BeoCardSurfaceView(
                context = this,
                cornerRadiusPx = radius,
                accentColor = app.accentColor,
                isDark = isDark
            )
            card.addView(cardSurface, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        val kineticLight = addKineticLightOverlay(card, radius, app.accentColor)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), 0, dp(14f), 0)
        }

        val iconImg = ImageView(this).apply {
            if (app.icon != null) setImageDrawable(app.icon)
            else if (app.banner != null) setImageDrawable(app.banner)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = roundedOutline(dpF(12f))
            clipToOutline = true
        }
        val iconSize = dp(46f)
        content.addView(iconImg, LinearLayout.LayoutParams(iconSize, iconSize))

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            alpha = 1f
            translationX = 0f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(12f)
            }
        }
        textCol.addView(TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(bonePrimary())
            typeface = fontSemiBold
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        textCol.addView(TextView(this).apply {
            text = shortTagForApp(app)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(boneTertiary())
            typeface = fontRegular
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3f), 0, 0)
        })
        content.addView(textCol)

        card.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val glintView = SpecularGlintView(this, radius)
        card.addView(glintView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        if (isMovingThis) {
            addMoveChevrons(card, showLeft = index > 0, showRight = index < totalPins - 1)
        }

        card.setOnFocusChangeListener { v, hasFocus ->
            if (isReorderActive) return@setOnFocusChangeListener
            cardSurface?.setCardFocused(hasFocus)
            glass.setFocusedState(false)

            kineticLight.animate().cancel()
            kineticLight.animate()
                .alpha(if (hasFocus) 1f else 0f)
                .setDuration(180L)
                .start()

            GlassTheme.animateFocus(
                v, hasFocus,
                scaleUp = 1.12f,
                liftDp = 9f,
                keyCode = lastDpadKeyCode,
                parallaxChild = content
            )
            if (hasFocus) {
                elasticFocusOverlay.hide()
                if (index == 0) {
                    tilesScrollView?.smoothScrollTo(0, 0)
                }
                applyRowDepthDimming(tilesRow, v)
                glintView.triggerGlint()
                backdropView.setFocusAmbientColor(app.accentColor, 0.75f)
                applyAppSpotlight(app)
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
        card.setOnClickListener {
            if (reorderingPkg != null) exitReorderMode() else launchAndRecordApp(app)
        }
        card.setOnLongClickListener {
            soundEngine.playLongPressLock()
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
            setPadding(0, dp(12f), 0, 0)
        }
        col.addView(TextView(this).apply {
            text = "HARİCİ & DAHİLİ KAYNAKLAR"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(boneTertiary())
            typeface = fontSemiBold
            letterSpacing = 0.16f
        }, matchWrap(bottom = 3f))

        col.addView(TextView(this).apply {
            text = "Girişler"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 4f))

        col.addView(TextView(this).apply {
            text = "Basılı tutarak sırayı veya HDMI adını değiştirebilirsin"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(boneSecondary())
        }, matchWrap(bottom = 22f))

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(12f), dp(8f), dp(12f), dp(20f))
        }

        val cols = 3
        tvInputs.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(92f)
                ).apply { bottomMargin = dp(14f) }
            }
            chunk.forEachIndexed { colIdx, input ->
                val card = buildInputCard(input, wide = false, isLeftEdge = colIdx == 0)
                if (firstTabContentView == null) firstTabContentView = card
                row.addView(card)
            }
            repeat(cols - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    leftMargin = dp(7f)
                    rightMargin = dp(7f)
                })
            }
            grid.addView(row)
        }
        col.addView(grid, matchWrap())
        return col
    }

    private fun buildInputCard(input: TvInputItem, wide: Boolean, isLeftEdge: Boolean = false): View {
        val monoInk = bonePrimary()
        val radius = dpF(14f)
        val isReorderActive = reorderingKind == ReorderKind.INPUT && reorderingPkg != null
        val isMovingThis = isReorderActive && reorderingPkg == input.id
        val inputIdx = tvInputs.indexOfFirst { it.id == input.id }
        val accentTint = when {
            input.isConnected -> 0xFF2EC27E.toInt()
            input.kind == TvInputKind.TUNER -> 0xFF8CA6C8.toInt()
            else -> 0xFFB8B3A8.toInt()
        }

        val cardBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (isDark) {
                intArrayOf(0xEB222631.toInt(), 0xEE141720.toInt(), 0xF50C0E15.toInt())
            } else {
                intArrayOf(0xF0FFFFFF.toInt(), 0xEAEFF3FA.toInt(), 0xE6E4ECF6.toInt())
            }
        ).apply {
            cornerRadius = radius
            setStroke(
                dp(if (isMovingThis) 1.6f else 1f),
                if (isMovingThis) 0xB8F4F1EA.toInt() else (if (isDark) 0x18F4F1EA else 0x24101D2E)
            )
        }

        val card = FrameLayout(this).apply {
            tag = "input_${input.id}"
            background = cardBg
            outlineProvider = roundedOutline(radius)
            clipToOutline = true
            isFocusable = true
            isClickable = true
            isLongClickable = true
            clipChildren = true
            layoutParams = if (wide) {
                LinearLayout.LayoutParams(dp(208f), dp(86f)).apply { rightMargin = dp(12f) }
            } else {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    leftMargin = dp(7f)
                    rightMargin = dp(7f)
                }
            }
            if (isMovingThis) {
                translationY = -dpF(3f)
                scaleX = 1.04f
                scaleY = 1.04f
                elevation = dpF(16f)
                translationZ = dpF(10f)
                alpha = 1f
            } else if (isReorderActive) {
                alpha = 0.55f
            }
        }

        val cardSurface = BeoCardSurfaceView(
            context = this,
            cornerRadiusPx = radius,
            accentColor = accentTint,
            isDark = isDark
        )
        card.addView(cardSurface, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val rowInner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        val iconWrap = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpF(11f)
                setColor(if (isDark) 0x18F4F1EA else 0x16101D2E)
                setStroke(dp(1f), if (isDark) 0x1FF4F1EA else 0x18101D2E)
            }
        }
        iconWrap.addView(QuickIconView(
            this,
            if (input.kind == TvInputKind.TUNER) QuickIconView.IconType.TV else QuickIconView.IconType.HDMI
        ).apply { setIconColor(monoInk) }, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
        rowInner.addView(iconWrap, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply {
            rightMargin = dp(13f)
        })

        val tCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val statusLabel = when {
            input.kind == TvInputKind.TUNER -> "DAHİLİ TUNER"
            input.isConnected -> "BAĞLI · HDMI ${input.hdmiNumber}"
            input.hdmiNumber > 0 -> "HAZIR · HDMI ${input.hdmiNumber}"
            else -> "GİRİŞ"
        }
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (input.isConnected) {
            statusRow.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFF34D399.toInt())
                }
            }, LinearLayout.LayoutParams(dp(6f), dp(6f)).apply { rightMargin = dp(6f) })
        }
        statusRow.addView(TextView(this).apply {
            text = statusLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(if (input.isConnected && isDark) 0xCCA7F3D0.toInt() else boneTertiary())
            typeface = fontSemiBold
            letterSpacing = 0.12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        tCol.addView(statusRow)
        tCol.addView(TextView(this).apply {
            text = input.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(bonePrimary())
            typeface = fontSemiBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2f), 0, 0)
        })
        tCol.addView(TextView(this).apply {
            text = input.subLabel
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(boneSecondary())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2f), 0, 0)
        })
        rowInner.addView(tCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(rowInner, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val kineticLight = addKineticLightOverlay(card, radius, 0xFFF4F1EA.toInt())
        val glintView = SpecularGlintView(this, radius)
        card.addView(glintView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        if (isMovingThis) {
            addMoveChevrons(card, showLeft = inputIdx > 0, showRight = inputIdx in 0 until tvInputs.size - 1)
        }

        card.setOnFocusChangeListener { v, hasFocus ->
            if (isReorderActive) return@setOnFocusChangeListener
            cardSurface.setCardFocused(hasFocus)
            kineticLight.animate().alpha(if (hasFocus) 1f else 0f).setDuration(160L).start()
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.06f, liftDp = 4f, keyCode = lastDpadKeyCode)
            if (hasFocus) {
                elasticFocusOverlay.hide()
                glintView.triggerGlint()
            }
        }
        if (isLeftEdge) {
            card.setOnKeyListener { _, keyCode, event ->
                if (reorderingPkg == null && event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    focusActiveRailTab()
                    return@setOnKeyListener true
                }
                false
            }
        }
        card.setOnClickListener {
            if (reorderingPkg != null) {
                exitReorderMode()
            } else if (!inputRepo.launchInput(input)) {
                toast("${input.label} açılamadı")
            }
        }
        card.setOnLongClickListener {
            soundEngine.playLongPressLock()
            showInputOptionsModal(input)
            true
        }
        return card
    }

    private fun showInputOptionsModal(input: TvInputItem) {
        val monoIcon = if (isDark) 0xDCE8EEF8.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(390f)
        panel.addView(TextView(this).apply {
            text = input.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 12f))

        val moveBtn = makeModalButton("Taşı (Sıralamayı Değiştir)", QuickIconView.IconType.RIGHT, monoIcon) {
            closeModal()
            mainHandler.postDelayed({ enterReorderMode(input.id, ReorderKind.INPUT) }, 160L)
        }
        panel.addView(moveBtn)

        panel.addView(makeModalButton("İsmi Değiştir", QuickIconView.IconType.INFO, monoIcon) {
            closeModal()
            mainHandler.postDelayed({ showRenameInputModal(input) }, 160L)
        })

        openModal(panel, moveBtn)
    }

    private fun showRenameInputModal(input: TvInputItem) {
        val monoIcon = if (isDark) 0xDCE8EEF8.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(400f)
        panel.addView(TextView(this).apply {
            text = "${input.label} — İsim Değiştir"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 10f))

        val edit = android.widget.EditText(this).apply {
            setText(input.label)
            hint = "Özel isim yaz (ör. Digiturk, PS5)"
            setTextColor(bonePrimary())
            setHintTextColor(boneTertiary())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setSingleLine(true)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dpF(12f)
                setColor(if (isDark) 0x18F4F1EA else 0x80FFFFFF.toInt())
                setStroke(dp(1.2f), if (isDark) 0x44F4F1EA else 0x33101D2E)
            }
        }
        panel.addView(edit, matchWrap(bottom = 10f))

        val saveBtn = makeModalButton("Kaydet", QuickIconView.IconType.RIGHT, monoIcon) {
            val txt = edit.text?.toString()?.trim().orEmpty()
            prefs.saveCustomInputLabel(input, txt)
            closeModal()
            reloadAppsAndInputsAsync()
            toast("Giriş adı güncellendi")
        }
        panel.addView(saveBtn)

        val presets = listOf("Digiturk", "PlayStation 5", "Apple TV", "Soundbar", "Bilgisayar")
        presets.forEach { preset ->
            panel.addView(makeModalButton(preset, QuickIconView.IconType.HDMI, monoIcon) {
                prefs.saveCustomInputLabel(input, preset)
                closeModal()
                reloadAppsAndInputsAsync()
                toast("Giriş adı: $preset")
            })
        }

        panel.addView(makeModalButton("Varsayılana Döndür", QuickIconView.IconType.REFRESH, monoIcon) {
            prefs.saveCustomInputLabel(input, "")
            closeModal()
            reloadAppsAndInputsAsync()
            toast("Varsayılan giriş adına dönüldü")
        })

        openModal(panel, saveBtn)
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

        val allApps = getOrderedAllApps()
        val filtered = when (activeAppFilter) {
            AppCategory.ALL -> allApps
            AppCategory.VIDEO -> allApps.filter { categorizeApp(it) == AppCategory.VIDEO }
            AppCategory.TOOLS -> allApps.filter { categorizeApp(it) == AppCategory.TOOLS }
        }

        col.addView(TextView(this).apply {
            text = "Uygulamalar"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(bonePrimary())
            typeface = fontSerif
            includeFontPadding = false
            setPadding(dp(2f), 0, 0, dp(10f))
        }, matchWrap())

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2f), 0, dp(2f), dp(14f))
        }
        AppCategory.values().forEachIndexed { catIdx, cat ->
            val sel = cat == activeAppFilter
            val pillBg = GradientDrawable().apply {
                cornerRadius = dpF(8f)
                setColor(if (sel) (if (isDark) 0x1CF4F1EA else 0x88FFFFFF.toInt()) else Color.TRANSPARENT)
            }
            val pill = TextView(this).apply {
                text = cat.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(if (sel) bonePrimary() else boneTertiary())
                typeface = if (sel) fontSemiBold else fontMedium
                background = pillBg
                isFocusable = true
                isClickable = true
                setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6f) }
            }
            pill.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    elasticFocusOverlay.hide()
                    pillBg.setColor(if (isDark) 0x2AF4F1EA else 0xCCFFFFFF.toInt())
                    (v as TextView).setTextColor(bonePrimary())
                } else {
                    pillBg.setColor(if (sel) (if (isDark) 0x1CF4F1EA else 0x88FFFFFF.toInt()) else Color.TRANSPARENT)
                    (v as TextView).setTextColor(if (sel) bonePrimary() else boneTertiary())
                }
                GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.04f, liftDp = 1f)
            }
            if (catIdx == 0) {
                pill.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        focusActiveRailTab()
                        return@setOnKeyListener true
                    }
                    false
                }
            }
            pill.setOnClickListener {
                activeAppFilter = cat
                renderActiveTab(focusContent = true)
            }
            headerRow.addView(pill)
        }
        headerRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        headerRow.addView(TextView(this).apply {
            text = "${filtered.size} uygulama · Sıralamak için OK basılı tut"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(boneTertiary())
            typeface = fontRegular
        })
        col.addView(headerRow, matchWrap())

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
        }
        appsScrollView = scroll
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(8f), dp(14f), dp(8f), dp(26f))
        }
        appsGridLayout = grid

        val orderedIndexMap = HashMap<String, Int>(allApps.size)
        allApps.forEachIndexed { idx, item -> orderedIndexMap[item.packageName] = idx }
        val totalOrdered = allApps.size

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
            chunk.forEachIndexed { colIdx, app ->
                val gridIdx = orderedIndexMap[app.packageName] ?: -1
                val card = buildGridAppCard(app, isFirstCol = colIdx == 0, gridIdx = gridIdx, totalOrdered = totalOrdered)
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

    private fun buildGridAppCard(
        app: AppItem,
        isFirstCol: Boolean,
        gridIdx: Int,
        totalOrdered: Int
    ): View {
        val radius = dpF(13f)
        val isReorderActive = reorderingKind == ReorderKind.GRID_APP && reorderingPkg != null
        val isMoving = isReorderActive && reorderingPkg == app.packageName

        val bg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (isDark) {
                intArrayOf(0xEB222631.toInt(), 0xEE141720.toInt(), 0xF50C0E15.toInt())
            } else {
                intArrayOf(0xF0FFFFFF.toInt(), 0xEAEFF3FA.toInt(), 0xE6E4ECF6.toInt())
            }
        ).apply {
            cornerRadius = radius
            setStroke(
                dp(if (isMoving) 1.9f else 1f),
                if (isMoving) 0xFFF4F1EA.toInt() else (if (isDark) 0x1CF4F1EA else 0x26101D2E)
            )
        }
        val card = FrameLayout(this).apply {
            tag = "grid_${app.packageName}"
            background = bg
            outlineProvider = roundedOutline(radius)
            clipToOutline = true
            isFocusable = true
            isClickable = true
            isLongClickable = true
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(0, dp(104f), 1f).apply {
                leftMargin = dp(6f)
                rightMargin = dp(6f)
            }
            if (isMoving) {
                translationY = -dpF(3f)
                scaleX = 1.04f
                scaleY = 1.04f
                elevation = dpF(16f)
                translationZ = dpF(10f)
                alpha = 1f
            } else if (isReorderActive) {
                alpha = 0.55f
            }
        }
        val cardSurface = BeoCardSurfaceView(
            context = this,
            cornerRadiusPx = radius,
            accentColor = app.accentColor,
            isDark = isDark
        )
        card.addView(cardSurface, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(12f), dp(10f), dp(12f))
        }
        col.addView(ImageView(this).apply {
            if (app.icon != null) setImageDrawable(app.icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = roundedOutline(dpF(10f))
            clipToOutline = true
        }, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { bottomMargin = dp(8f) })
        col.addView(TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(bonePrimary())
            typeface = fontSemiBold
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val kineticLight = addKineticLightOverlay(card, radius, app.accentColor)
        val glintView = SpecularGlintView(this, radius)
        card.addView(glintView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        if (isMoving) {
            addMoveChevrons(card, showLeft = gridIdx > 0, showRight = gridIdx in 0 until totalOrdered - 1)
        }

        card.setOnFocusChangeListener { v, hasFocus ->
            if (isReorderActive) return@setOnFocusChangeListener
            cardSurface.setCardFocused(hasFocus)
            kineticLight.animate().alpha(if (hasFocus) 1f else 0f).setDuration(160L).start()
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.11f, liftDp = 6f, keyCode = lastDpadKeyCode)
            if (hasFocus) {
                elasticFocusOverlay.hide()
                glintView.triggerGlint()
                backdropView.setFocusAmbientColor(app.accentColor, 0.75f)
            }
        }
        if (isFirstCol) {
            card.setOnKeyListener { _, keyCode, event ->
                if (reorderingPkg == null && event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    focusActiveRailTab()
                    return@setOnKeyListener true
                }
                false
            }
        }
        card.setOnClickListener {
            if (reorderingPkg != null) exitReorderMode() else launchAndRecordApp(app)
        }
        card.setOnLongClickListener {
            soundEngine.playLongPressLock()
            showAppOptionsModal(app, fromGrid = true)
            true
        }
        return card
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

    private fun isViewInside(child: View?, ancestor: View): Boolean {
        var cur: Any? = child
        while (cur is View) {
            if (cur === ancestor) return true
            cur = cur.parent
        }
        return false
    }

    private fun reloadAppsAndInputsAsync() {
        ioExecutor.execute {
            val (pinned, others) = appRepo.loadApps()
            val inputs = applySavedInputOrderAndLabels(inputRepo.loadInputs())
            val wn = watchNextRepo.loadItems((pinned + others).distinctBy { it.packageName })
            mainHandler.post {
                if (reorderingPkg != null) return@post
                val appsUnchanged = pinned.map { it.packageName } == pinnedApps.map { it.packageName } &&
                    others.map { it.packageName } == otherApps.map { it.packageName }
                val inputsUnchanged = inputs.map { "${it.id}|${it.label}|${it.isConnected}" } ==
                    tvInputs.map { "${it.id}|${it.label}|${it.isConnected}" }
                val wnUnchanged = wn.map { "${it.id}|${it.progressPct}|${it.subtitle}" } ==
                    watchNextItems.map { "${it.id}|${it.progressPct}|${it.subtitle}" }

                pinnedApps = pinned
                otherApps = others
                tvInputs = inputs
                watchNextItems = wn

                if (appsUnchanged && inputsUnchanged && wnUnchanged && tabContentHost.childCount > 0) {
                    return@post
                }

                // If only Watch Next changed while on Home tab, update ONLY the Watch Next strip (never rebuild whole tab!)
                if (appsUnchanged && inputsUnchanged && activeTab == HomeTab.FOR_YOU && tabContentHost.childCount > 0) {
                    renderWatchNextRow()
                    return@post
                }

                val hadFocus = currentFocus
                val wasInContent = isViewInside(hadFocus, tabContentHost)
                val savedTag = hadFocus?.tag as? String
                val shouldFocusContent = wasInContent || hadFocus == null || !hadFocus.isShown
                renderActiveTab(focusContent = shouldFocusContent && savedTag == null)
                if (shouldFocusContent && savedTag != null) {
                    mainHandler.post {
                        val match = tabContentHost.findViewWithTag<View>(savedTag)
                        (match ?: if (activeTab == HomeTab.FOR_YOU) firstTileView else firstTabContentView)?.requestFocus()
                    }
                }
            }
        }
    }

    private fun updateClockAndStatus() {
        val now = Date()
        val timeStr = clockFormat.format(now)
        stageClockText?.text = timeStr
        stageDateText?.text = fullDateFormat.format(now).uppercase(Locale("tr", "TR"))
        if (::ambientClockText.isInitialized) {
            ambientClockText.text = timeStr
            ambientDateText.text = fullDateYearFormat.format(now).replaceFirstChar { it.uppercase(Locale("tr", "TR")) }
        }
        val online = isNetworkConnected()
        (wifiDotView?.background as? GradientDrawable)?.setColor(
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
            stageCityText?.text = "Atakum"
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
        stageCityText?.text = "Atakum"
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
        soundEngine.playModalReveal()
        applyUrbanistRecursive(cardView)
        lastFocusedBeforeModal = currentFocus
        elasticFocusOverlay.hide()
        if (::topBarTooltip.isInitialized) {
            topBarTooltip.animate().cancel()
            topBarTooltip.alpha = 0f
            topBarTooltip.visibility = View.INVISIBLE
        }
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

        cardView.scaleX = 0.95f
        cardView.scaleY = 0.95f
        overlayHost.animate().alpha(1f).setDuration(170L).start()
        cardView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220L)
            .setInterpolator(GlassTheme.drawerInterpolator)
            .withLayer()
            .start()

        mainHandler.post {
            val target = initialFocus ?: cardView
            target.requestFocus()
        }
    }

    private fun openRightDrawerModal(drawerView: View, widthDp: Float, initialFocus: View?) {
        soundEngine.playModalReveal()
        applyUrbanistRecursive(drawerView)
        lastFocusedBeforeModal = currentFocus
        elasticFocusOverlay.hide()
        if (::topBarTooltip.isInitialized) {
            topBarTooltip.animate().cancel()
            topBarTooltip.alpha = 0f
            topBarTooltip.visibility = View.INVISIBLE
        }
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

        drawerView.translationX = dpF(42f)
        overlayHost.animate().alpha(1f).setDuration(180L).start()
        drawerView.animate()
            .translationX(0f)
            .setDuration(240L)
            .setInterpolator(GlassTheme.drawerInterpolator)
            .withLayer()
            .start()

        mainHandler.post {
            val target = initialFocus ?: drawerView
            target.requestFocus()
        }
    }

    private fun closeModal() {
        soundEngine.playDismiss()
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
            outlineProvider = roundedOutline(dpF(24f), shadowAlpha = 0.28f)
            clipToOutline = true
            elevation = dpF(12f)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(bonePrimary())
            typeface = fontSerif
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

    private fun showAppOptionsModal(app: AppItem, fromGrid: Boolean = false) {
        val monoIcon = if (isDark) 0xDCF4F1EA.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(390f)
        panel.addView(TextView(this).apply {
            text = app.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(bonePrimary())
            typeface = fontSerif
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, matchWrap(bottom = 12f))

        val currentPins = pinnedApps.map { it.packageName }.toMutableList()
        val pinIndex = currentPins.indexOf(app.packageName)
        val canMoveGrid = fromGrid && getOrderedAllApps().size > 1
        val canMovePin = !fromGrid && pinIndex >= 0 && currentPins.size > 1

        val firstBtn: View
        if (canMoveGrid || canMovePin) {
            val moveKind = if (canMoveGrid) ReorderKind.GRID_APP else ReorderKind.PINNED_APP
            val moveBtn = makeModalButton("Taşı (Sıralamayı Değiştir)", QuickIconView.IconType.RIGHT, monoIcon) {
                closeModal()
                mainHandler.postDelayed({ enterReorderMode(app.packageName, moveKind) }, 160L)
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

        if (canMoveGrid || canMovePin) {
            panel.addView(makeModalButton(
                if (pinIndex >= 0) "Favorilerden Çıkar" else "Favorilere Sabitle",
                QuickIconView.IconType.STAR,
                monoIcon
            ) {
                if (pinIndex >= 0) currentPins.removeAt(pinIndex) else currentPins.add(app.packageName)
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
        val radius = dpF(20f)
        val drawer = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isDark) {
                    intArrayOf(0xF01C1F27.toInt(), 0xF512141B.toInt(), 0xFA0C0D12.toInt())
                } else {
                    intArrayOf(0xF2FAFCFF.toInt(), 0xEEEDF2FA.toInt(), 0xEAE3EBF6.toInt())
                }
            ).apply {
                cornerRadius = radius
                setStroke(dp(1.25f), if (isDark) 0x2BF4F1EA else 0x3A101D2E)
            }
            outlineProvider = roundedOutline(radius, shadowAlpha = 0.28f)
            clipToOutline = true
            elevation = dpF(12f)
            clipChildren = true
            clipToPadding = true
        }

        // Machined glass panel overlay: fine film grain + subtle upper sheen + top metallic catch-light bevel
        drawer.addView(
            BeoPanelOverlayView(
                context = this,
                cornerRadiusPx = radius,
                isDark = isDark,
                drawGrain = true
            ),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(18f), dp(16f), dp(14f))
        }

        // Header — Editorial Serif + v3.2 BeoCinema
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), 0, dp(4f), dp(12f))
        }
        header.addView(TextView(this).apply {
            text = "Kontrol Merkezi"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19.5f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "v3.3 · OHALOS"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f)
            setTextColor(boneTertiary())
            typeface = fontMedium
            letterSpacing = 0.04f
        })
        shell.addView(header)

        // Subtle feathered header divider
        shell.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (isDark) intArrayOf(0x00F4F1EA, 0x24F4F1EA, 0x24F4F1EA, 0x00F4F1EA)
                else intArrayOf(0x00101D2E, 0x22101D2E, 0x22101D2E, 0x00101D2E)
            )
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
        val monoValue = boneSecondary()

        fun addControlRow(
            label: String,
            initialValue: String,
            valueColor: Int = monoValue,
            onStep: ((delta: Int, valueTv: TextView) -> Unit)? = null,
            onAction: (() -> Unit)? = null
        ): LinearLayout {
            val rowBg = GradientDrawable().apply {
                cornerRadius = dpF(11f)
                setColor(if (isDark) 0x0DF4F1EA else 0x6EFFFFFF)
                setStroke(dp(1f), if (isDark) 0x18F4F1EA else 0x20101D2E)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg
                isFocusable = true
                isClickable = true
                setPadding(dp(10f), dp(11f), dp(13f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7f) }
            }
            // Signature R2 Platinum Left Focus Pill (echoes the Left Architectural Rail)
            val focusBar = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dpF(2f)
                    setColor(if (isDark) 0xFFF4F1EA.toInt() else GlassTheme.ACCENT_AZURE)
                }
                alpha = 0f
                scaleY = 0.35f
            }
            row.addView(focusBar, LinearLayout.LayoutParams(dp(2.5f), dp(18f)).apply {
                rightMargin = dp(9f)
            })
            val kTv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setTextColor(boneSecondary())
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
                focusBar.animate().cancel()
                if (hasFocus) {
                    rowBg.setColor(if (isDark) 0x26F4F1EA else 0xF5FFFFFF.toInt())
                    rowBg.setStroke(dp(1.5f), if (isDark) 0xD2F4F1EA.toInt() else GlassTheme.ACCENT_AZURE)
                    kTv.setTextColor(bonePrimary())
                    vTv.setTextColor(bonePrimary())
                    focusBar.animate().alpha(1f).scaleY(1f).setDuration(165L)
                        .setInterpolator(GlassTheme.drawerInterpolator).start()
                } else {
                    rowBg.setColor(if (isDark) 0x0DF4F1EA else 0x6EFFFFFF)
                    rowBg.setStroke(dp(1f), if (isDark) 0x18F4F1EA else 0x20101D2E)
                    kTv.setTextColor(boneSecondary())
                    vTv.setTextColor(valueColor)
                    focusBar.animate().alpha(0f).scaleY(0.35f).setDuration(120L).start()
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

        // 6. Live Focus Sound Toggle (Strict Monochrome)
        val soundInitial = prefs.isUiSoundEnabled()
        addControlRow(
            label = "Odak Sesi",
            initialValue = if (soundInitial) "Açık" else "Kapalı",
            valueColor = monoValue,
            onStep = { _, tv ->
                val next = !prefs.isUiSoundEnabled()
                prefs.saveUiSoundEnabled(next)
                soundEngine.enabled = next
                tv.text = if (next) "Açık" else "Kapalı"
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

        // 8. Custom HDMI 1 Name (Defaults to "Digiturk", editable anytime!)
        val hdmi1 = tvInputs.firstOrNull {
            it.kind == TvInputKind.HDMI && (it.id.contains("1") || it.label.equals("Digiturk", ignoreCase = true) || it.label.contains("HDMI 1", ignoreCase = true))
        } ?: tvInputs.firstOrNull { it.kind == TvInputKind.HDMI }
        if (hdmi1 != null) {
            addControlRow("HDMI 1 Adı", "${hdmi1.label} ›") {
                showRenameInputModal(hdmi1)
            }
        }

        // 8.5 Remote Color Key Shortcuts (v3.1.0: Red / Green / Yellow / Blue)
        addControlRow("Renkli Tuş Kısayolları", "4 Tuş ›") {
            showColorKeysModal()
        }

        // 8.6 One-Tap TV RAM & Background Booster (v3.1.0)
        val ramRow = addControlRow("TV'yi Hızlandır", "${formatFreeRamLabel()} ›")
        ramRow.setOnClickListener {
            val vTv = (ramRow.getChildAt(1) as? TextView)
            boostTvRamAsync(vTv)
        }

        // 9. Quick Actions
        addControlRow("Bekleme Modu", "Başlat ›") {
            closeModal()
            mainHandler.postDelayed({ enterAmbientMode() }, 180L)
        }

        if (prefs.getBackdropMode() == BackdropMode.CINEMA) {
            addControlRow("Afiş Detayı & Fragman", "İncele ›") {
                showCinemaDetailModal()
            }
            addControlRow("Yeni Film/Dizi Afişi", "Getir ›") {
                fetchNextCinemaBackdropAsync(silent = false)
            }
        }

        // 9.5 In-App GitHub Updater (v3.1.0: No phone / Bugjaeger needed!)
        addControlRow("Güncelleme Kontrol Et", "v${updateManager.getInstalledVersionName()} ›") {
            checkForUpdateAndShowModal()
        }

        // 10. Services & System (Strict Monochrome — NO green checkmarks or colored status!)
        val globalVolActive = VolumeAccessibilityService.isRunning
        addControlRow(
            label = "Global Ses Barı",
            initialValue = if (globalVolActive) "Aktif" else "Aç ›",
            valueColor = monoValue
        ) {
            closeModal()
            openSystemIntent(Settings.ACTION_ACCESSIBILITY_SETTINGS, Settings.ACTION_SETTINGS)
        }

        val mediaTrackerActive = MediaSessionTrackerService.isRunning || MediaSessionTrackerService.isListenerEnabled(this)
        addControlRow(
            label = "İzleme İzleyici",
            initialValue = if (mediaTrackerActive) "Aktif" else "İzin ›",
            valueColor = monoValue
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
            addControlRow("Gizli Uygulamalar", "Göster ($hiddenCount)", monoValue) {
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
            addControlRow("İzleme Geçmişi", "Temizle", monoValue) {
                prefs.clearMediaHistory()
                refreshWatchNextAsync()
                toast("İzleme geçmişi temizlendi")
                showSettingsModal(initialFocusIndex = 0)
            }
        }

        addControlRow("Favori Sıralaması", "Sıfırla", monoValue) {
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
            setTextColor(boneTertiary())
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
    // CamTV v3.1.0 — In-App Updater, Color Key Shortcuts, Cinema Detail & RAM Booster
    // -------------------------------------------------------------------------

    private fun checkForUpdateAndShowModal() {
        toast("GitHub güncellemeleri kontrol ediliyor...")
        ioExecutor.execute {
            val (info, isNewer) = updateManager.checkLatestReleaseBlocking()
            mainHandler.post {
                if (info == null) {
                    toast("Güncelleme kontrolü başarısız (interneti kontrol et)")
                } else if (!isNewer) {
                    toast("OHALOS güncel (v${updateManager.getInstalledVersionName()})")
                } else {
                    showUpdateAvailableModal(info)
                }
            }
        }
    }

    private fun showUpdateAvailableModal(info: ReleaseInfo) {
        val monoIcon = if (isDark) 0xDCF4F1EA.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(450f, padH = 24f, padV = 22f)

        panel.addView(TextView(this).apply {
            text = "YENİ SÜRÜM HAZIR"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(boneTertiary())
            typeface = fontSemiBold
            letterSpacing = 0.16f
        }, matchWrap(bottom = 3f))

        panel.addView(TextView(this).apply {
            text = info.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 8f))

        if (info.notes.isNotBlank()) {
            panel.addView(TextView(this).apply {
                text = info.notes
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(boneSecondary())
                typeface = fontRegular
                setLineSpacing(dpF(3f), 1f)
            }, matchWrap(bottom = 14f))
        }

        val permStatus = if (updateManager.canInstallPackages()) "Yükleme İzni: AÇIK ✔" else "Yükleme İzni: KAPALI"
        val statusTv = TextView(this).apply {
            text = "Mevcut: v${updateManager.getInstalledVersionName()}  →  Yeni: ${info.tagName}  ·  $permStatus"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(boneTertiary())
            typeface = fontMedium
        }
        panel.addView(statusTv, matchWrap(bottom = 12f))

        var downloading = false
        val installBtn = makeModalButton("İndir ve TV'ye Kur", QuickIconView.IconType.REFRESH, monoIcon) {
            if (downloading) return@makeModalButton
            downloading = true
            statusTv.text = "İndiriliyor... %0"
            ioExecutor.execute {
                val file = updateManager.downloadApkBlocking(info.apkUrl) { pct ->
                    mainHandler.post { statusTv.text = "İndiriliyor... %$pct" }
                }
                mainHandler.post {
                    downloading = false
                    if (file == null) {
                        statusTv.text = "İndirme başarısız, tekrar dene"
                        toast("APK indirilemedi")
                        return@post
                    }
                    if (!updateManager.canInstallPackages()) {
                        updateManager.setPendingInstall(true)
                        statusTv.text = "İzin bekleniyor — OHALOS iznini açıp geri dön"
                        toast("OHALOS için 'Bilinmeyen uygulamalara izin ver' ayarını açın; geri dönünce kurulum otomatik başlar")
                        updateManager.openInstallPermissionSettings(this)
                        return@post
                    }
                    updateManager.setPendingInstall(false)
                    statusTv.text = "Kurulum açılıyor..."
                    closeModal()
                    val launched = updateManager.launchInstaller(this)
                    if (!launched) {
                        toast("Kurulum başlatılamadı; Yükleme İzni Ayarları'nı kontrol et")
                    }
                }
            }
        }
        panel.addView(installBtn)
        panel.addView(makeModalButton("Yükleme İzni Ayarları", QuickIconView.IconType.SETTINGS, monoIcon) {
            updateManager.openInstallPermissionSettings(this)
        })
        panel.addView(makeModalButton("Daha Sonra", QuickIconView.IconType.LEFT, monoIcon) { closeModal() })
        openModal(panel, installBtn)
    }

    private fun defaultColorKeyTarget(colorId: String): String {
        val all = (pinnedApps + otherApps).distinctBy { it.packageName }
        fun findApp(vararg keys: String): String {
            val m = all.firstOrNull { a ->
                val s = (a.packageName + " " + a.label).lowercase(Locale.ROOT)
                keys.any { s.contains(it) }
            }
            return if (m != null) "app:${m.packageName}" else ""
        }
        return when (colorId) {
            "red" -> findApp("youtube")
            "green" -> findApp("nuvio")
            "yellow" -> {
                val hdmi1 = tvInputs.firstOrNull { it.kind == TvInputKind.HDMI && it.hdmiNumber == 1 }
                    ?: tvInputs.firstOrNull { it.kind == TvInputKind.HDMI }
                if (hdmi1 != null) "input:${hdmi1.id}" else ""
            }
            "blue" -> findApp("bein", "digiturk", "netflix")
            else -> ""
        }
    }

    private fun resolveColorKeyTarget(colorId: String): String {
        val saved = prefs.getColorKeyAction(colorId)
        return saved ?: defaultColorKeyTarget(colorId)
    }

    private fun describeColorKeyTarget(target: String): String {
        if (target.isBlank()) return "Kapalı"
        if (target.startsWith("app:")) {
            val pkg = target.removePrefix("app:")
            val app = (pinnedApps + otherApps).firstOrNull { it.packageName == pkg }
            return app?.label ?: "Uygulama"
        }
        if (target.startsWith("input:")) {
            val id = target.removePrefix("input:")
            val inp = tvInputs.firstOrNull { it.id == id }
            return inp?.label ?: "Giriş"
        }
        return "Kapalı"
    }

    private fun triggerColorKeyShortcut(colorId: String) {
        val target = resolveColorKeyTarget(colorId)
        val colorName = when (colorId) {
            "red" -> "Kırmızı"
            "green" -> "Yeşil"
            "yellow" -> "Sarı"
            else -> "Mavi"
        }
        if (target.isBlank()) {
            toast("$colorName tuşu atanmadı (Kontrol Merkezi'nden ayarlanabilir)")
            return
        }
        if (target.startsWith("app:")) {
            val pkg = target.removePrefix("app:")
            val app = (pinnedApps + otherApps).firstOrNull { it.packageName == pkg }
            if (app != null) {
                toast("$colorName Kısayol · ${app.label}")
                launchAndRecordApp(app)
            } else {
                toast("Atanan uygulama bulunamadı")
            }
        } else if (target.startsWith("input:")) {
            val id = target.removePrefix("input:")
            val inp = tvInputs.firstOrNull { it.id == id }
            if (inp != null) {
                toast("$colorName Kısayol · ${inp.label}")
                if (!inputRepo.launchInput(inp)) toast("${inp.label} açılamadı")
            } else {
                toast("Atanan giriş bulunamadı")
            }
        }
    }

    private fun showColorKeysModal() {
        val panel = makeModalPanel(430f, padH = 22f, padV = 20f)
        panel.addView(TextView(this).apply {
            text = "Renkli Tuş Kısayolları"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 4f))
        panel.addView(TextView(this).apply {
            text = "Kumandadaki renkli tuşlara tek tıkla uygulama veya giriş ata"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(boneSecondary())
        }, matchWrap(bottom = 14f))

        val defs = listOf(
            Triple("red", "Kırmızı Tuş", 0xFFD94A4A.toInt()),
            Triple("green", "Yeşil Tuş", 0xFF42A86B.toInt()),
            Triple("yellow", "Sarı Tuş", 0xFFD9B23B.toInt()),
            Triple("blue", "Mavi Tuş", 0xFF4A86D9.toInt())
        )
        var firstRow: View? = null
        defs.forEach { (id, label, dotColor) ->
            val currentDesc = describeColorKeyTarget(resolveColorKeyTarget(id))
            val rowBg = GradientDrawable().apply {
                cornerRadius = dpF(13f)
                setColor(if (isDark) 0x11F4F1EA else 0x62FFFFFF)
                setStroke(dp(1f), if (isDark) 0x1CF4F1EA else 0x20101D2E)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg
                isFocusable = true
                isClickable = true
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7f) }
            }
            row.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotColor)
                }
            }, LinearLayout.LayoutParams(dp(10f), dp(10f)).apply { rightMargin = dp(11f) })
            row.addView(TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(bonePrimary())
                typeface = fontMedium
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = "$currentDesc ›"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(boneSecondary())
                typeface = fontSemiBold
            })
            row.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    rowBg.setColor(if (isDark) 0x26F4F1EA else 0xF0FFFFFF.toInt())
                    rowBg.setStroke(dp(1.7f), if (isDark) 0xDCF4F1EA.toInt() else GlassTheme.ACCENT_AZURE)
                } else {
                    rowBg.setColor(if (isDark) 0x11F4F1EA else 0x62FFFFFF)
                    rowBg.setStroke(dp(1f), if (isDark) 0x1CF4F1EA else 0x20101D2E)
                }
            }
            row.setOnClickListener { showColorKeyPickerModal(id, label) }
            if (firstRow == null) firstRow = row
            panel.addView(row)
        }
        panel.addView(makeModalButton("Geri", QuickIconView.IconType.LEFT, bonePrimary()) {
            showSettingsModal()
        })
        openModal(panel, firstRow)
    }

    private fun showColorKeyPickerModal(colorId: String, colorLabel: String) {
        val monoIcon = if (isDark) 0xDCF4F1EA.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(420f, padH = 22f, padV = 18f)
        panel.addView(TextView(this).apply {
            text = "$colorLabel · Hedef Seç"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 10f))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var firstBtn: View? = null

        fun addPick(title: String, target: String) {
            val b = makeModalButton(title, null, monoIcon) {
                prefs.saveColorKeyAction(colorId, target)
                toast("$colorLabel → $title")
                showColorKeysModal()
            }
            if (firstBtn == null) firstBtn = b
            list.addView(b)
        }

        addPick("Kapalı (Atama Yok)", "")
        tvInputs.forEach { inp ->
            addPick("Giriş · ${inp.label}", "input:${inp.id}")
        }
        getOrderedAllApps().forEach { app ->
            addPick(app.label, "app:${app.packageName}")
        }

        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(290f)))
        openModal(panel, firstBtn)
    }

    private fun showCinemaDetailModal() {
        val monoIcon = if (isDark) 0xDCF4F1EA.toInt() else 0xCC1A2230.toInt()
        val item = cinemaRepo.getCurrentCinemaItem()
        val (fallbackTitle, _) = parseCinemaTitleAndSub()
        val title = item?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle

        val panel = makeModalPanel(490f, padH = 24f, padV = 22f)
        val kickerParts = listOfNotNull(
            item?.kindLabel?.uppercase(Locale("tr", "TR")),
            item?.year?.takeIf { it.isNotBlank() },
            item?.imdbRating?.takeIf { it.isNotBlank() }?.let { "IMDb ★ $it" },
            item?.runtime?.takeIf { it.isNotBlank() }
        )
        panel.addView(TextView(this).apply {
            text = if (kickerParts.isNotEmpty()) kickerParts.joinToString("  ·  ") else "SİNEMA ARKA PLANI"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(boneTertiary())
            typeface = fontSemiBold
            letterSpacing = 0.14f
        }, matchWrap(bottom = 4f))

        panel.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 4f))

        if (!item?.genres.isNullOrBlank()) {
            panel.addView(TextView(this).apply {
                text = item!!.genres
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(boneSecondary())
                typeface = fontMedium
            }, matchWrap(bottom = 10f))
        }

        val descText = item?.description?.takeIf { it.isNotBlank() }
            ?: "Bu yapım hakkında özet bilgisi henüz önbellekte yok. Yeni bir afiş getirerek güncel IMDb detaylarını görebilirsin."
        panel.addView(TextView(this).apply {
            text = descText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setTextColor(boneSecondary())
            typeface = fontRegular
            maxLines = 5
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dpF(3.5f), 1f)
        }, matchWrap(bottom = 16f))

        val trailerBtn = makeModalButton("YouTube'da Fragman Ara", QuickIconView.IconType.MIC, monoIcon) {
            closeModal()
            openTrailerSearch(title)
        }
        panel.addView(trailerBtn)

        panel.addView(makeModalButton("Sonraki Film / Dizi Afişi", QuickIconView.IconType.REFRESH, monoIcon) {
            closeModal()
            fetchNextCinemaBackdropAsync(silent = false)
        })

        openModal(panel, trailerBtn)
    }

    private fun openTrailerSearch(title: String) {
        val query = Uri.encode("$title official trailer")
        val ytUrl = Uri.parse("https://www.youtube.com/results?search_query=$query")
        val ytPkgs = listOf("com.google.android.youtube.tv", "com.liskovsoft.smarttubetv.beta", "com.liskovsoft.smarttubetv")
        for (pkg in ytPkgs) {
            try {
                val i = Intent(Intent.ACTION_VIEW, ytUrl).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(i)
                return
            } catch (_: Throwable) {
            }
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, ytUrl).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            toast("Fragman araması açılamadı")
        }
    }

    private fun getAvailableRamMb(): Long {
        return try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            mi.availMem / (1024L * 1024L)
        } catch (_: Throwable) {
            0L
        }
    }

    private fun formatFreeRamLabel(): String {
        val mb = getAvailableRamMb()
        if (mb <= 0L) return "Temizle"
        return if (mb >= 1024L) {
            String.format(Locale("tr", "TR"), "%.1f GB Boş", mb / 1024f)
        } else {
            "$mb MB Boş"
        }
    }

    private fun boostTvRamAsync(valueTv: TextView?) {
        valueTv?.text = "Temizleniyor..."
        ioExecutor.execute {
            val beforeMb = getAvailableRamMb()
            var killedCount = 0
            try {
                val am = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                val selfPkg = packageName
                val targets = (pinnedApps + otherApps).map { it.packageName }.distinct()
                for (pkg in targets) {
                    if (pkg == selfPkg || pkg.startsWith("com.android.systemui")) continue
                    try {
                        am.killBackgroundProcesses(pkg)
                        killedCount++
                    } catch (_: Throwable) {
                    }
                }
                System.gc()
                Thread.sleep(320L)
            } catch (_: Throwable) {
            }
            val afterMb = getAvailableRamMb()
            val gained = (afterMb - beforeMb).coerceAtLeast(0L)
            mainHandler.post {
                valueTv?.text = "${formatFreeRamLabel()} ›"
                val msg = if (gained >= 8L) {
                    "TV hızlandırıldı · +$gained MB RAM açıldı (${formatFreeRamLabel()})"
                } else {
                    "Arka plan temizlendi ($killedCount uygulama · ${formatFreeRamLabel()})"
                }
                toast(msg)
            }
        }
    }

    // -------------------------------------------------------------------------
    // CamTV v3.2.0 — Dizilerim (Series Tracker & New Season / Episode Detector)
    // -------------------------------------------------------------------------

    private fun syncSeriesUpdatesAsync(force: Boolean) {
        ioExecutor.execute {
            val updated = seriesRepo.syncAllUpdatesBlocking(force = force)
            mainHandler.post {
                val changed = updated != trackedSeries
                trackedSeries = updated
                seriesBadgeDot?.visibility = if (updated.any { it.hasUnwatchedUpdate }) View.VISIBLE else View.GONE
                if (activeTab == HomeTab.SERIES && (changed || force)) {
                    val hadFocus = currentFocus
                    val wasInContent = isViewInside(hadFocus, tabContentHost)
                    renderActiveTab(focusContent = wasInContent || hadFocus == null || !hadFocus.isShown)
                }
                if (force) {
                    val newCount = updated.count { it.hasUnwatchedUpdate }
                    toast(
                        if (newCount > 0) "$newCount dizide yeni sezon / bölüm bulundu"
                        else "Tüm diziler kontrol edildi"
                    )
                }
            }
        }
    }

    private fun buildSeriesTab(): View {
        trackedSeries = seriesRepo.getSortedSeries()
        seriesBadgeDot?.visibility = if (trackedSeries.any { it.hasUnwatchedUpdate }) View.VISIBLE else View.GONE

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4f), 0, 0)
        }

        // Top Header Row: Editorial Serif "Dizilerim" + "+ Dizi Ekle" & "Güncelle" buttons
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2f), 0, dp(2f), dp(10f))
        }
        val titleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(TextView(this).apply {
            text = "Dizilerim"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setTextColor(bonePrimary())
            typeface = fontSerif
            includeFontPadding = false
        })
        val newUpdates = trackedSeries.count { it.hasUnwatchedUpdate }
        val subLine = when {
            trackedSeries.isEmpty() -> "İzlediğin diziler otomatik kaydedilir · Yeni sezon çıkınca uyarır"
            newUpdates > 0 -> "${trackedSeries.size} dizi takipte · $newUpdates dizide yeni sezon / bölüm hazır"
            else -> "${trackedSeries.size} dizi takipte · Güncellemek veya bölüm ilerletmek için tıkla"
        }
        titleBlock.addView(TextView(this).apply {
            text = subLine
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(boneSecondary())
            typeface = fontRegular
            setPadding(0, dp(3f), 0, 0)
        })
        headerRow.addView(titleBlock, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val addBtn = makeCompactPillButton("+ Dizi Ekle", null, bonePrimary()) {
            showAddSeriesModal()
        }
        addBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                focusActiveRailTab()
                return@setOnKeyListener true
            }
            false
        }
        (addBtn.layoutParams as LinearLayout.LayoutParams).rightMargin = dp(8f)
        headerRow.addView(addBtn)

        val syncBtn = makeCompactPillButton("Kontrol Et", QuickIconView.IconType.REFRESH, bonePrimary()) {
            toast("Yeni sezon ve bölümler kontrol ediliyor...")
            syncSeriesUpdatesAsync(force = true)
        }
        headerRow.addView(syncBtn)
        col.addView(headerRow, matchWrap(bottom = 10f))

        if (trackedSeries.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (isDark) intArrayOf(0xCC1A1D26.toInt(), 0xD811131A.toInt())
                    else intArrayOf(0xD8FFFFFF.toInt(), 0xD0EDF2FA.toInt())
                ).apply {
                    cornerRadius = dpF(16f)
                    setStroke(dp(1f), if (isDark) 0x22F4F1EA else 0x22101D2E)
                }
                setPadding(dp(32f), dp(36f), dp(32f), dp(36f))
            }
            emptyBox.addView(TextView(this).apply {
                text = "Henüz kayıtlı dizi yok"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTextColor(bonePrimary())
                typeface = fontSerif
            })
            emptyBox.addView(TextView(this).apply {
                text = "Nuvio, Netflix veya diğer uygulamalarda dizi izledikçe sezon ve bölüm otomatik buraya düşer.\nEskiden izlediğin dizileri de '+ Dizi Ekle' ile ekleyip yeni sezonlarını takip edebilirsin."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(boneSecondary())
                gravity = Gravity.CENTER
                setPadding(0, dp(8f), 0, dp(18f))
            })
            val bigAdd = makeCompactPillButton("+ İlk Dizini Ekle", null, bonePrimary()) {
                showAddSeriesModal()
            }
            bigAdd.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    focusActiveRailTab()
                    return@setOnKeyListener true
                }
                false
            }
            emptyBox.addView(bigAdd)
            firstTabContentView = bigAdd
            col.addView(emptyBox, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18f) })
            return col
        }

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = true
        }
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(4f), dp(8f), dp(4f), dp(22f))
        }

        val cols = 3
        trackedSeries.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(146f)
                ).apply { bottomMargin = dp(14f) }
            }
            chunk.forEachIndexed { colIdx, series ->
                val card = buildSeriesCard(series, isLeftEdge = colIdx == 0)
                if (firstTabContentView == null) firstTabContentView = card
                row.addView(card)
            }
            repeat(cols - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    leftMargin = dp(7f)
                    rightMargin = dp(7f)
                })
            }
            grid.addView(row)
        }
        scroll.addView(grid)
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return col
    }

    private fun buildSeriesCard(series: TrackedSeries, isLeftEdge: Boolean): View {
        val radius = dpF(13f)
        val hasAlert = series.hasUnwatchedUpdate
        val cardBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (isDark) intArrayOf(0xEB22252E.toInt(), 0xEE14171F.toInt(), 0xF50D0F15.toInt())
            else intArrayOf(0xEEFFFFFF.toInt(), 0xE8EEF3FA.toInt(), 0xE4E2EAF6.toInt())
        ).apply {
            cornerRadius = radius
            setStroke(
                dp(if (hasAlert) 1.35f else 1f),
                if (hasAlert) (if (isDark) 0x8AF4F1EA.toInt() else GlassTheme.ACCENT_AZURE)
                else (if (isDark) 0x1CF4F1EA else 0x26101D2E)
            )
        }

        val card = FrameLayout(this).apply {
            background = cardBg
            outlineProvider = roundedOutline(radius)
            clipToOutline = true
            isFocusable = true
            isClickable = true
            isLongClickable = true
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                leftMargin = dp(7f)
                rightMargin = dp(7f)
            }
        }

        if (series.posterUrl.isNotBlank()) {
            val artWrap = FrameLayout(this).apply {
                outlineProvider = roundedOutline(radius)
                clipToOutline = true
            }
            val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            artWrap.addView(img, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            artWrap.addView(View(this).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x38080A10, 0xCC080A10.toInt(), 0xF2080A10.toInt())
                )
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            card.addView(artWrap, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            ioExecutor.execute {
                val bmp = seriesRepo.loadPosterBlocking(series.posterUrl, series.id)
                if (bmp != null) {
                    mainHandler.post { img.setImageBitmap(bmp) }
                }
            }
        }

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }

        // Top Status Badge (e.g. "YENİ SEZON · S3" or "S2B5 İZLENDİ")
        val badgeTv = TextView(this).apply {
            text = series.statusBadge()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.2f)
            setTextColor(if (hasAlert) 0xFF0B0C0F.toInt() else 0xDCF4F1EA.toInt())
            typeface = fontSemiBold
            letterSpacing = 0.08f
            includeFontPadding = false
            setPadding(dp(8f), dp(3.5f), dp(8f), dp(3.5f))
            background = GradientDrawable().apply {
                cornerRadius = dpF(8f)
                setColor(if (hasAlert) 0xFFF4F1EA.toInt() else 0xB80B0C10.toInt())
                if (!hasAlert) setStroke(dp(1f), 0x2BF4F1EA)
            }
        }
        inner.addView(badgeTv, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        inner.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        inner.addView(TextView(this).apply {
            text = series.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(0xFFF4F1EA.toInt())
            typeface = fontSemiBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        val subMeta = if (series.latestReleasedSeason > 0) {
            "Kaldığın: S${series.watchedSeason} · B${series.watchedEpisode}   ·   Güncel: S${series.latestReleasedSeason} · B${series.latestReleasedEpisode}"
        } else {
            "Kaldığın: ${series.watchedSeason}. Sezon ${series.watchedEpisode}. Bölüm"
        }
        inner.addView(TextView(this).apply {
            text = subMeta
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
            setTextColor(0xB8F4F1EA.toInt())
            typeface = fontRegular
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3f), 0, 0)
        })

        card.addView(inner, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val cardSurface = BeoCardSurfaceView(
            context = this,
            cornerRadiusPx = radius,
            accentColor = 0xFFF4F1EA.toInt(),
            isDark = true,
            drawGrain = series.posterUrl.isBlank(),
            drawAccentBloom = false
        )
        card.addView(cardSurface, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val kineticLight = addKineticLightOverlay(card, radius, 0xFFF4F1EA.toInt())
        val glintView = SpecularGlintView(this, radius)
        card.addView(glintView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))

        card.setOnFocusChangeListener { v, hasFocus ->
            cardSurface.setCardFocused(hasFocus)
            kineticLight.animate().alpha(if (hasFocus) 1f else 0f).setDuration(160L).start()
            GlassTheme.animateFocus(v, hasFocus, scaleUp = 1.09f, liftDp = 6f, keyCode = lastDpadKeyCode)
            if (hasFocus) {
                elasticFocusOverlay.hide()
                glintView.triggerGlint()
            }
        }
        if (isLeftEdge) {
            card.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    focusActiveRailTab()
                    return@setOnKeyListener true
                }
                false
            }
        }
        card.setOnClickListener { showSeriesOptionsModal(series) }
        card.setOnLongClickListener {
            soundEngine.playLongPressLock()
            showSeriesOptionsModal(series)
            true
        }
        return card
    }

    private fun showSeriesOptionsModal(series: TrackedSeries) {
        val monoIcon = if (isDark) 0xDCF4F1EA.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(420f, padH = 22f, padV = 20f)

        panel.addView(TextView(this).apply {
            text = series.statusBadge()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(boneTertiary())
            typeface = fontSemiBold
            letterSpacing = 0.14f
        }, matchWrap(bottom = 3f))

        panel.addView(TextView(this).apply {
            text = series.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 12f))

        val nextEpBtn = makeModalButton(
            "Sonraki Bölümü İşaretle (S${series.watchedSeason} · B${series.watchedEpisode + 1})",
            QuickIconView.IconType.PLUS,
            monoIcon
        ) {
            prefs.upsertTrackedSeries(
                series.copy(
                    watchedEpisode = series.watchedEpisode + 1,
                    lastWatchedMs = System.currentTimeMillis()
                )
            )
            closeModal()
            renderActiveTab(focusContent = true)
            toast("${series.title} · S${series.watchedSeason}B${series.watchedEpisode + 1} işaretlendi")
        }
        panel.addView(nextEpBtn)

        panel.addView(makeModalButton("Sezon / Bölüm Düzenle", QuickIconView.IconType.SETTINGS, monoIcon) {
            showSeriesEpisodeEditorModal(series)
        })

        val srcApp = if (series.sourcePackage.isNotBlank()) {
            (pinnedApps + otherApps).firstOrNull { it.packageName == series.sourcePackage }
        } else {
            (pinnedApps + otherApps).firstOrNull {
                val s = (it.packageName + " " + it.label).lowercase(Locale.ROOT)
                s.contains("nuvio") || s.contains("netflix")
            }
        }
        if (srcApp != null) {
            panel.addView(makeModalButton("${srcApp.label} Uygulamasını Aç", QuickIconView.IconType.RIGHT, monoIcon) {
                closeModal()
                launchAndRecordApp(srcApp)
            })
        }

        panel.addView(makeModalButton("YouTube'da Fragman Ara", QuickIconView.IconType.MIC, monoIcon) {
            closeModal()
            openTrailerSearch(series.title)
        })

        panel.addView(makeModalButton("Takip Listesinden Kaldır", QuickIconView.IconType.TRASH, monoIcon) {
            prefs.removeTrackedSeries(series.id)
            closeModal()
            renderActiveTab(focusContent = true)
            toast("${series.title} kaldırıldı")
        })

        openModal(panel, nextEpBtn)
    }

    private fun showSeriesEpisodeEditorModal(series: TrackedSeries) {
        val monoIcon = if (isDark) 0xDCF4F1EA.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(400f, padH = 22f, padV = 20f)
        var sNum = series.watchedSeason
        var eNum = series.watchedEpisode

        panel.addView(TextView(this).apply {
            text = "${series.title} · Kaldığın Yer"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 12f))

        fun makeStepper(label: String, initial: Int, minVal: Int, maxVal: Int, onChange: (Int) -> Unit): View {
            var cur = initial
            val rowBg = GradientDrawable().apply {
                cornerRadius = dpF(13f)
                setColor(if (isDark) 0x11F4F1EA else 0x62FFFFFF)
                setStroke(dp(1f), if (isDark) 0x1CF4F1EA else 0x20101D2E)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg
                isFocusable = true
                isClickable = true
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8f) }
            }
            val kTv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(bonePrimary())
                typeface = fontMedium
            }
            val vTv = TextView(this).apply {
                text = "‹ $cur ›"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(bonePrimary())
                typeface = fontSemiBold
            }
            row.addView(kTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(vTv)
            row.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    rowBg.setColor(if (isDark) 0x28F4F1EA else 0xF0FFFFFF.toInt())
                    rowBg.setStroke(dp(1.8f), if (isDark) 0xF0F4F1EA.toInt() else GlassTheme.ACCENT_AZURE)
                } else {
                    rowBg.setColor(if (isDark) 0x11F4F1EA else 0x62FFFFFF)
                    rowBg.setStroke(dp(1f), if (isDark) 0x1CF4F1EA else 0x20101D2E)
                }
            }
            fun stepVal(d: Int) {
                cur = (cur + d).coerceIn(minVal, maxVal)
                vTv.text = "‹ $cur ›"
                onChange(cur)
            }
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> { soundEngine.playSelectClick(); stepVal(-1); return@setOnKeyListener true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { soundEngine.playSelectClick(); stepVal(1); return@setOnKeyListener true }
                    }
                }
                false
            }
            row.setOnClickListener { soundEngine.playSelectClick(); stepVal(1) }
            return row
        }

        val seasonRow = makeStepper("Sezon (◀ ▶)", sNum, 1, 40) { sNum = it }
        val episodeRow = makeStepper("Bölüm (◀ ▶)", eNum, 1, 200) { eNum = it }
        panel.addView(seasonRow)
        panel.addView(episodeRow)

        panel.addView(makeModalButton("Kaydet", QuickIconView.IconType.STAR, monoIcon) {
            prefs.upsertTrackedSeries(
                series.copy(
                    watchedSeason = sNum,
                    watchedEpisode = eNum,
                    lastWatchedMs = System.currentTimeMillis()
                )
            )
            closeModal()
            renderActiveTab(focusContent = true)
            toast("${series.title} · S${sNum}B${eNum} kaydedildi")
            syncSeriesUpdatesAsync(force = false)
        })

        openModal(panel, seasonRow)
    }

    private fun showAddSeriesModal() {
        val monoIcon = if (isDark) 0xDCF4F1EA.toInt() else 0xCC1A2230.toInt()
        val panel = makeModalPanel(450f, padH = 22f, padV = 20f)
        panel.addView(TextView(this).apply {
            text = "Dizi Ekle"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            setTextColor(bonePrimary())
            typeface = fontSerif
        }, matchWrap(bottom = 4f))
        panel.addView(TextView(this).apply {
            text = "Dizi adını yaz ve ara — yeni sezon çıkınca otomatik haber verir"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(boneSecondary())
        }, matchWrap(bottom = 12f))

        val inputField = android.widget.EditText(this).apply {
            hint = "Örn: Severance, The Last of Us, Breaking Bad..."
            setHintTextColor(boneTertiary())
            setTextColor(bonePrimary())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = fontMedium
            isSingleLine = true
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dpF(12f)
                setColor(if (isDark) 0x18F4F1EA else 0x80FFFFFF.toInt())
                setStroke(dp(1.2f), if (isDark) 0x44F4F1EA else 0x33101D2E)
            }
        }
        panel.addView(inputField, matchWrap(bottom = 10f))

        val resultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val searchBtn = makeModalButton("Cinemeta'da Ara", QuickIconView.IconType.REFRESH, monoIcon) {
            val q = inputField.text?.toString()?.trim().orEmpty()
            if (q.length < 2) {
                toast("En az 2 harf yazmalısın")
                return@makeModalButton
            }
            resultsBox.removeAllViews()
            resultsBox.addView(TextView(this).apply {
                text = "Aranıyor..."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(boneSecondary())
                setPadding(dp(4f), dp(6f), 0, dp(6f))
            })
            ioExecutor.execute {
                val hits = seriesRepo.searchSeriesBlocking(q)
                mainHandler.post {
                    resultsBox.removeAllViews()
                    if (hits.isEmpty()) {
                        resultsBox.addView(makeModalButton("\"$q\" olarak doğrudan ekle", QuickIconView.IconType.PLUS, monoIcon) {
                            val item = TrackedSeries(
                                id = SeriesTrackerRepository.makeSlugId(q),
                                title = q,
                                watchedSeason = 1,
                                watchedEpisode = 1,
                                lastWatchedMs = System.currentTimeMillis()
                            )
                            prefs.upsertTrackedSeries(item)
                            showSeriesEpisodeEditorModal(item)
                        })
                    } else {
                        var firstHitBtn: View? = null
                        hits.take(5).forEach { hit ->
                            val label = if (hit.year.isNotBlank()) "${hit.title} (${hit.year})" else hit.title
                            val b = makeModalButton(label, QuickIconView.IconType.PLUS, monoIcon) {
                                val item = TrackedSeries(
                                    id = hit.imdbId,
                                    imdbId = hit.imdbId,
                                    title = hit.title,
                                    posterUrl = hit.posterUrl,
                                    watchedSeason = 1,
                                    watchedEpisode = 1,
                                    lastWatchedMs = System.currentTimeMillis()
                                )
                                prefs.upsertTrackedSeries(item)
                                showSeriesEpisodeEditorModal(item)
                                syncSeriesUpdatesAsync(force = true)
                            }
                            if (firstHitBtn == null) firstHitBtn = b
                            resultsBox.addView(b)
                        }
                        firstHitBtn?.requestFocus()
                    }
                }
            }
        }
        panel.addView(searchBtn)
        panel.addView(resultsBox, matchWrap(bottom = 4f))
        openModal(panel, inputField)
    }

    // -------------------------------------------------------------------------
    // Utility Helpers
    // -------------------------------------------------------------------------

    private fun makeHorizontalStrip(): HorizontalScrollView {
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = true
            clipToPadding = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(20f))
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

    private fun roundedOutline(radiusPx: Float, shadowAlpha: Float = 0f): ViewOutlineProvider {
        return object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                outline.alpha = shadowAlpha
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
