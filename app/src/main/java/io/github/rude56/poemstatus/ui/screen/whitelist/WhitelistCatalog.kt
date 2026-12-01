package io.github.rude56.poemstatus.ui.screen.whitelist

import io.github.rude56.poemstatus.packageKey
import io.github.rude56.poemstatus.effectivePackages
import java.util.Locale

data class WhitelistApp(val packageName: String, val label: String) {
    val key: String = packageKey(packageName)
}

internal data class WhitelistCatalog(
    val apps: List<WhitelistApp>? = null,
    val failed: Boolean = false,
) {
    fun loaded(result: List<WhitelistApp>?): WhitelistCatalog =
        if (result == null) copy(failed = true)
        else WhitelistCatalog(result.distinctBy { it.key }.sortedWith(
            compareBy<WhitelistApp> { it.label.lowercase(Locale.ROOT) }.thenBy { it.key }
        ))

    fun selectedPackages(configured: List<String>): Set<String> {
        return effectivePackages(configured, apps.orEmpty().mapTo(hashSetOf()) { it.key })
    }

    fun filtered(query: String, selected: Set<String>): List<WhitelistApp> {
        val term = query.trim()
        val (checked, unchecked) = apps.orEmpty()
            .filter { it.label.contains(term, ignoreCase = true) || it.packageName.contains(term, ignoreCase = true) }
            .partition { it.key in selected }
        return checked + unchecked
    }
}

internal fun updatedWhitelist(old: List<String>, pkg: String, on: Boolean): List<String>? {
    val key = packageKey(pkg)
    if (key.isEmpty() || old.any { packageKey(it) == key } == on) return null
    return if (on) old + pkg else old.filterNot { packageKey(it) == key }
}
