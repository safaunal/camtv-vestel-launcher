package tr.vestel.glasslauncher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import java.text.Collator
import java.util.Locale

class AppRepository(private val context: Context, private val prefs: PrefsStore) {

    private val trCollator = Collator.getInstance(Locale("tr", "TR")).apply {
        strength = Collator.PRIMARY
    }

    /**
     * Loads all launchable TV (Leanback) and regular/sideloaded apps, prioritizing
     * the user's saved pinned order or auto-pinning YouTube, Nuvio, and beIN Connect first.
     */
    fun loadApps(): Pair<List<AppItem>, List<AppItem>> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val hiddenSet = prefs.getHiddenPackages()
        val colorCache = prefs.loadColorCache()
        var cacheDirty = false
        val map = LinkedHashMap<String, Pair<ResolveInfo, Boolean>>()

        // 1. Prefer Leanback TV entries
        val leanbackIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val leanbackList = queryActivitiesCompat(pm, leanbackIntent)
        for (ri in leanbackList) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || pkg in hiddenSet) continue
            if (!map.containsKey(pkg)) {
                map[pkg] = Pair(ri, true)
            }
        }

        // 2. Include sideloaded / mobile launcher apps (e.g., Nuvio or APKs without leanback flag)
        val stdIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val stdList = queryActivitiesCompat(pm, stdIntent)
        for (ri in stdList) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || pkg in hiddenSet) continue
            if (!map.containsKey(pkg)) {
                map[pkg] = Pair(ri, false)
            }
        }

        val allItems = map.values.mapNotNull { (ri, isLeanback) ->
            val ai = ri.activityInfo ?: return@mapNotNull null
            val pkg = ai.packageName
            val act = ai.name
            val label = try {
                ri.loadLabel(pm).toString().trim().ifEmpty { pkg }
            } catch (_: Throwable) {
                pkg
            }
            val banner = try {
                ai.loadBanner(pm) ?: ai.applicationInfo?.loadBanner(pm)
            } catch (_: Throwable) {
                null
            }
            val icon = try {
                ri.loadIcon(pm)
            } catch (_: Throwable) {
                null
            }
            val accent = colorCache[pkg] ?: run {
                val fallbackColor = defaultAccentFor(pkg, label)
                val extracted = ColorExtractor.extractAccent(banner ?: icon, fallbackColor)
                colorCache[pkg] = extracted
                cacheDirty = true
                extracted
            }
            AppItem(
                packageName = pkg,
                activityName = act,
                label = label,
                icon = icon,
                banner = banner,
                isLeanback = isLeanback,
                accentColor = accent,
                isPinned = false
            )
        }
        if (cacheDirty) prefs.saveColorCache(colorCache)

        val pinnedPackages: List<String> = if (prefs.isPinsCustomized()) {
            prefs.getPinnedPackages().filter { p -> allItems.any { it.packageName == p } }
        } else {
            buildDefaultPins(allItems)
        }

        val pinnedSet = pinnedPackages.toSet()
        val pinnedItems = pinnedPackages.mapNotNull { pkg ->
            allItems.firstOrNull { it.packageName == pkg }?.copy(isPinned = true)
        }
        val otherItems = allItems
            .filter { it.packageName !in pinnedSet }
            .sortedWith { a, b ->
                // Leanback TV apps first, then Turkish alphabetical
                if (a.isLeanback != b.isLeanback) {
                    if (a.isLeanback) -1 else 1
                } else {
                    trCollator.compare(a.label, b.label)
                }
            }

        return Pair(pinnedItems, otherItems)
    }

    private fun buildDefaultPins(items: List<AppItem>): List<String> {
        val result = mutableListOf<String>()

        // 1. YouTube (official TV, SmartTube, standard)
        val yt = items.firstOrNull {
            it.packageName == "com.google.android.youtube.tv"
        } ?: items.firstOrNull {
            val l = it.label.lowercase(Locale.ROOT)
            val p = it.packageName.lowercase(Locale.ROOT)
            p.contains("youtube.tv") || (l == "youtube") || p.contains("smarttube") || l.contains("youtube")
        }
        if (yt != null) result.add(yt.packageName)

        // 2. Nuvio
        val nuvio = items.firstOrNull {
            val l = it.label.lowercase(Locale.ROOT)
            val p = it.packageName.lowercase(Locale.ROOT)
            l.contains("nuvio") || p.contains("nuvio")
        }
        if (nuvio != null && nuvio.packageName !in result) result.add(nuvio.packageName)

        // 3. beIN Connect
        val bein = items.firstOrNull {
            val l = it.label.lowercase(Locale.ROOT)
            val p = it.packageName.lowercase(Locale.ROOT)
            l.contains("bein") || p.contains("bein") || p.contains("digiturk") || l.contains("tod")
        }
        if (bein != null && bein.packageName !in result) result.add(bein.packageName)

        // Fill remaining dock spots nicely up to 6 popular TV apps if installed
        val preferredOrder = listOf(
            "com.netflix.ninja",
            "com.amazon.amazonvideo.livingroom",
            "com.disney.disneyplus",
            "com.spotify.tv.android",
            "com.google.android.play.games",
            "com.android.vending"
        )
        for (pkg in preferredOrder) {
            if (result.size >= 6) break
            if (items.any { it.packageName == pkg } && pkg !in result) {
                result.add(pkg)
            }
        }
        if (result.size < 5) {
            for (item in items) {
                if (result.size >= 5) break
                if (item.isLeanback && item.packageName !in result) {
                    result.add(item.packageName)
                }
            }
        }
        return result
    }

    private fun defaultAccentFor(pkg: String, label: String): Int {
        val k = (pkg + " " + label).lowercase(Locale.ROOT)
        return when {
            k.contains("youtube") -> 0xFFFF2D2D.toInt()
            k.contains("nuvio") -> 0xFF6E56CF.toInt()
            k.contains("bein") || k.contains("digiturk") -> 0xFF7B2CBF.toInt()
            k.contains("netflix") -> 0xFFE50914.toInt()
            k.contains("prime") || k.contains("amazon") -> 0xFF00A8E1.toInt()
            k.contains("disney") -> 0xFF113CCF.toInt()
            k.contains("spotify") -> 0xFF1DB954.toInt()
            else -> GlassTheme.ACCENT_AZURE
        }
    }

    @Suppress("DEPRECATION")
    private fun queryActivitiesCompat(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        return try {
            pm.queryIntentActivities(intent, 0)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun launchApp(item: AppItem): Boolean {
        return try {
            val pm = context.packageManager
            val intent = pm.getLeanbackLaunchIntentForPackage(item.packageName)
                ?: pm.getLaunchIntentForPackage(item.packageName)
                ?: Intent(Intent.ACTION_MAIN).apply {
                    setClassName(item.packageName, item.activityName)
                }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
