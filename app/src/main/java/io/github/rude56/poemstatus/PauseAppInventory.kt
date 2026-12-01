package io.github.rude56.poemstatus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

internal fun packageKey(name: String): String = name.trim().lowercase(Locale.ROOT)
internal fun effectivePackages(saved: List<String>, available: Set<String>): Set<String> =
    saved.mapNotNullTo(linkedSetOf()) { packageKey(it).takeIf(available::contains) }

/** Lives in the app/provider process. No launcher scan on SystemUI's main or frame thread. */
internal object PauseAppInventory {
    private val generation = MutableStateFlow(0L)
    val changes = generation.asStateFlow()
    private val names = MutableStateFlow(emptySet<String>())
    val visibleNames = names.asStateFlow()
    @Volatile private var selected: Set<String> = emptySet()
    private var loadedGeneration = -1L

    fun observe(context: Context) {
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                generation.update { it + 1 }
                if (intent.data?.schemeSpecificPart?.let(::packageKey) in selected) ConfigStore.notifyConfigChanged(context)
            }
        }, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }, Context.RECEIVER_NOT_EXPORTED)
    }

    @Synchronized
    fun preload(context: Context) {
        if (generation.value != loadedGeneration) refreshList(context)
    }

    @Synchronized
    fun refreshList(context: Context): List<ApplicationInfo>? {
        val revision = generation.value
        val infos = query(context) ?: return null // Keep last good names and allow retry.
        val keys = infos.mapTo(hashSetOf()) { packageKey(it.packageName) }
        val previously = names.value
        val notify = revision == loadedGeneration && selected.any { (it in keys) != (it in previously) }
        names.value = keys
        loadedGeneration = revision
        if (notify) ConfigStore.notifyConfigChanged(context)
        return infos // Retain only names between scans, not every ApplicationInfo.
    }

    @JvmStatic fun effective(context: Context, saved: List<String>): List<String> {
        selected = saved.mapTo(hashSetOf(), ::packageKey)
        if (saved.isEmpty()) return emptyList()
        preload(context)
        return effectivePackages(saved, names.value).toList()
    }

    private fun query(context: Context): List<ApplicationInfo>? {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = try {
            pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
                .mapNotNull { it.activityInfo?.applicationInfo }
        } catch (_: RuntimeException) {
            null
        }
        val apps = if (!launchable.isNullOrEmpty()) launchable else try {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
                .filterNot { it.packageName == context.packageName }
        } catch (_: RuntimeException) {
            return null
        }
        return apps.distinctBy { it.packageName }
    }
}
