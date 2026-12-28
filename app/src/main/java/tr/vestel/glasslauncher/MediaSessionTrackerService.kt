package tr.vestel.glasslauncher

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * CamTV v2.5.0 — Zero-CPU Event-Driven MediaSession Tracker:
 * Captures real-time title, channel/episode subtitle, artwork/banner bitmap or URI,
 * and exact playback timestamp (positionMs / durationMs) from YouTube, Nuvio, Netflix,
 * Prime Video, Disney+, beIN Connect, Stremio, VLC, Plex, etc.
 *
 * Requires zero root — just one-time Notification Listener access via ADB:
 *   cmd notification allow_listener tr.vestel.glasslauncher/tr.vestel.glasslauncher.MediaSessionTrackerService
 */
class MediaSessionTrackerService : NotificationListenerService() {

    data class ActivePlaybackInfo(
        val packageName: String,
        val title: String,
        val isPlaying: Boolean,
        val positionMs: Long,
        val durationMs: Long
    )

    companion object {
        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var activePlayback: ActivePlaybackInfo? = null

        @Volatile
        var onActivePlaybackChanged: (() -> Unit)? = null

        @Volatile
        private var instance: MediaSessionTrackerService? = null

        fun isListenerEnabled(context: Context): Boolean {
            return try {
                val flat = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ) ?: return false
                val target = "${context.packageName}/${MediaSessionTrackerService::class.java.name}"
                val shortTarget = "${context.packageName}/.MediaSessionTrackerService"
                flat.contains(target) || flat.contains(shortTarget)
            } catch (_: Throwable) {
                false
            }
        }

        /** Called from MainActivity.onResume() to immediately capture the freshest second-accurate position. */
        fun snapshotActiveSessions(context: Context) {
            instance?.captureAllActiveSessions()
        }
    }

    private lateinit var prefs: PrefsStore
    private var sessionManager: MediaSessionManager? = null
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val trackedControllers = HashMap<String, Pair<MediaController, MediaController.Callback>>()

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        syncControllers(controllers.orEmpty())
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        prefs = PrefsStore(applicationContext)
        instance = this
        isRunning = true

        try {
            val mgr = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            sessionManager = mgr
            val cn = ComponentName(this, MediaSessionTrackerService::class.java)
            mgr.addOnActiveSessionsChangedListener(sessionsListener, cn)
            syncControllers(mgr.getActiveSessions(cn))
        } catch (_: Throwable) {
        }
    }

    override fun onListenerDisconnected() {
        cleanup()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        isRunning = false
        if (instance === this) instance = null
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (_: Throwable) {
        }
        synchronized(trackedControllers) {
            trackedControllers.values.forEach { (controller, cb) ->
                try {
                    controller.unregisterCallback(cb)
                } catch (_: Throwable) {
                }
            }
            trackedControllers.clear()
        }
    }

    fun captureAllActiveSessions() {
        try {
            val mgr = sessionManager ?: (getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager)
                ?: return
            val cn = ComponentName(this, MediaSessionTrackerService::class.java)
            val list = mgr.getActiveSessions(cn)
            syncControllers(list)
            list.forEach { captureController(it) }
        } catch (_: Throwable) {
        }
    }

    private fun syncControllers(controllers: List<MediaController>) {
        synchronized(trackedControllers) {
            val activeKeys = HashSet<String>()
            for (c in controllers) {
                val key = "${c.packageName}#${c.sessionToken.hashCode()}"
                activeKeys.add(key)
                if (!trackedControllers.containsKey(key)) {
                    val cb = object : MediaController.Callback() {
                        override fun onMetadataChanged(metadata: MediaMetadata?) {
                            captureController(c)
                        }

                        override fun onPlaybackStateChanged(state: PlaybackState?) {
                            captureController(c)
                        }
                    }
                    try {
                        c.registerCallback(cb)
                        trackedControllers[key] = Pair(c, cb)
                    } catch (_: Throwable) {
                    }
                }
                captureController(c)
            }

            val stale = trackedControllers.keys.filter { !activeKeys.contains(it) }
            for (k in stale) {
                trackedControllers.remove(k)?.let { (controller, cb) ->
                    try {
                        controller.unregisterCallback(cb)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun captureController(controller: MediaController) {
        try {
            val pkg = controller.packageName ?: return
            if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return

            val meta = controller.metadata ?: return
            val state = controller.playbackState

            val rawTitle = meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: meta.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: ""
            val title = rawTitle.trim()
            if (title.isEmpty() || title.length < 2) return

            val rawSubtitle = meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM)
                ?: ""
            val subtitle = rawSubtitle.trim()

            val durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
            val positionMs = computeAccuratePositionMs(state, durationMs)
            val isPlayingNow = state?.state == PlaybackState.STATE_PLAYING

            activePlayback = ActivePlaybackInfo(
                packageName = pkg,
                title = title,
                isPlaying = isPlayingNow,
                positionMs = positionMs,
                durationMs = durationMs
            )
            onActivePlaybackChanged?.invoke()

            // Capture artwork bitmap or URI
            val artBitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val artUriStr = meta.getString(MediaMetadata.METADATA_KEY_ART_URI)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            val mediaUri = meta.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)

            val capturedAt = System.currentTimeMillis()
            ioExecutor.execute {
                val resolvedArtUri = if (artBitmap != null && !artBitmap.isRecycled) {
                    saveArtBitmapToDisk(pkg, title, artBitmap) ?: artUriStr
                } else {
                    artUriStr
                }

                prefs.saveMediaHistoryEntry(
                    MediaSessionHistoryEntry(
                        packageName = pkg,
                        title = title,
                        subtitle = subtitle,
                        artUri = resolvedArtUri,
                        mediaUri = mediaUri,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        updatedAtMs = capturedAt
                    )
                )
                SeriesTrackerRepository.recordPlaybackIfSeries(prefs, pkg, title, subtitle)
            }
        } catch (_: Throwable) {
        }
    }

    private fun computeAccuratePositionMs(state: PlaybackState?, durationMs: Long): Long {
        if (state == null) return 0L
        var pos = state.position
        if (pos < 0L) return 0L

        if (state.state == PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime).coerceAtLeast(0L)
            val speed = if (state.playbackSpeed > 0f) state.playbackSpeed else 1f
            pos += (elapsed * speed).toLong()
        }
        if (durationMs > 0L) {
            pos = pos.coerceIn(0L, durationMs)
        }
        return pos
    }

    private fun saveArtBitmapToDisk(pkg: String, title: String, src: Bitmap): String? {
        return try {
            val dir = File(applicationContext.filesDir, "media_art")
            if (!dir.exists()) dir.mkdirs()

            val keyHash = "${pkg}_${title.lowercase()}".hashCode().toUInt().toString(16)
            val file = File(dir, "art_$keyHash.jpg")

            // Scale down cleanly to max 480px wide so cards stay razor sharp & lightweight (~25KB)
            val maxW = 480
            val outBmp = if (src.width > maxW) {
                val ratio = maxW.toFloat() / src.width.toFloat()
                val targetH = (src.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(src, maxW, targetH, true)
            } else {
                src
            }

            FileOutputStream(file).use { fos ->
                outBmp.compress(Bitmap.CompressFormat.JPEG, 84, fos)
            }
            if (outBmp !== src) {
                outBmp.recycle()
            }

            // Keep cache tidy (max 20 art files)
            pruneOldArtFiles(dir, 20)
            "file://${file.absolutePath}"
        } catch (_: Throwable) {
            null
        }
    }

    private fun pruneOldArtFiles(dir: File, maxKeep: Int) {
        try {
            val files = dir.listFiles() ?: return
            if (files.size <= maxKeep) return
            files.sortedByDescending { it.lastModified() }
                .drop(maxKeep)
                .forEach { it.delete() }
        } catch (_: Throwable) {
        }
    }
}
