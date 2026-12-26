package tr.vestel.glasslauncher

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import java.util.Locale

class TvInputRepository(private val context: Context) {

    fun loadInputs(): List<TvInputItem> {
        val result = mutableListOf<TvInputItem>()
        val tim = try {
            context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        } catch (_: Throwable) {
            null
        }

        if (tim != null) {
            val infos = try {
                tim.tvInputList ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }

            // Tuner / Live TV input
            val tuner = infos.firstOrNull {
                !it.isHidden(context) && it.type == TvInputInfo.TYPE_TUNER
            } ?: infos.firstOrNull { it.type == TvInputInfo.TYPE_TUNER }

            if (tuner != null) {
                result.add(
                    TvInputItem(
                        id = tuner.id,
                        label = "Canlı TV / Uydu",
                        subLabel = "Yayın Kanalları",
                        kind = TvInputKind.TUNER,
                        isConnected = true,
                        isPassthrough = false
                    )
                )
            }

            // HDMI inputs sorted naturally
            val hdmiInputs = infos
                .filter { !it.isHidden(context) && it.type == TvInputInfo.TYPE_HDMI }
                .sortedBy { it.id }

            hdmiInputs.forEachIndexed { idx, info ->
                val rawLabel = try {
                    info.loadCustomLabel(context)?.toString()?.takeIf { it.isNotBlank() }
                        ?: info.loadLabel(context)?.toString()?.takeIf { it.isNotBlank() }
                        ?: "HDMI ${idx + 1}"
                } catch (_: Throwable) {
                    "HDMI ${idx + 1}"
                }
                val num = extractHdmiNumber(rawLabel, idx + 1)
                val state = try {
                    tim.getInputState(info.id)
                } catch (_: Throwable) {
                    TvInputManager.INPUT_STATE_DISCONNECTED
                }
                val connected = state == TvInputManager.INPUT_STATE_CONNECTED
                result.add(
                    TvInputItem(
                        id = info.id,
                        label = if (rawLabel.uppercase(Locale.ROOT).contains("HDMI")) rawLabel else "HDMI $num",
                        subLabel = if (connected) "Bağlı" else "Giriş",
                        kind = TvInputKind.HDMI,
                        isConnected = connected,
                        isPassthrough = info.isPassthroughInput,
                        hdmiNumber = num
                    )
                )
            }
        }

        // Clean fallback tiles if hardware query returns empty (e.g. emulator or restricted OEM firmware)
        if (result.none { it.kind == TvInputKind.TUNER }) {
            result.add(
                0,
                TvInputItem(
                    id = "fallback_tuner",
                    label = "Canlı TV / Uydu",
                    subLabel = "Yayın Kanalları",
                    kind = TvInputKind.TUNER,
                    isConnected = true,
                    isPassthrough = false
                )
            )
        }
        if (result.none { it.kind == TvInputKind.HDMI }) {
            for (n in 1..3) {
                result.add(
                    TvInputItem(
                        id = "fallback_hdmi_$n",
                        label = "HDMI $n",
                        subLabel = "Giriş",
                        kind = TvInputKind.HDMI,
                        isConnected = false,
                        isPassthrough = true,
                        hdmiNumber = n
                    )
                )
            }
        }
        return result.take(6)
    }

    private fun extractHdmiNumber(label: String, fallback: Int): Int {
        val m = Regex("(\\d+)").find(label)
        return m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: fallback
    }

    fun launchInput(item: TvInputItem): Boolean {
        val candidates = mutableListOf<Intent>()

        if (item.kind == TvInputKind.TUNER) {
            if (!item.id.startsWith("fallback_")) {
                candidates.add(Intent(Intent.ACTION_VIEW, TvContract.buildChannelsUriForInput(item.id)))
            }
            candidates.add(Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI))
            // Common Vestel / Google TV Live TV package launch intents
            val tvPackages = listOf(
                "com.google.android.tv",
                "com.mediatek.wwtv.tvcenter",
                "com.vestel.tv",
                "com.vestel.livetv",
                "com.android.tv"
            )
            for (pkg in tvPackages) {
                val i = context.packageManager.getLeanbackLaunchIntentForPackage(pkg)
                    ?: context.packageManager.getLaunchIntentForPackage(pkg)
                if (i != null) candidates.add(i)
            }
        } else {
            if (!item.id.startsWith("fallback_")) {
                val uri: Uri = if (item.isPassthrough) {
                    TvContract.buildChannelUriForPassthroughInput(item.id)
                } else {
                    TvContract.buildChannelsUriForInput(item.id)
                }
                candidates.add(Intent(Intent.ACTION_VIEW, uri))
            }
            // Fallback to TV input switcher if firmware blocks direct passthrough URI
            candidates.add(Intent("com.android.tv.action.VIEW_INPUTS"))
            candidates.add(Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI))
        }

        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
            }
        }
        return false
    }
}
