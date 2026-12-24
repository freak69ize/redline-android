package com.redline.player

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

data class FileExplorerOption(val packageName: String, val label: String)

fun listFileExplorers(context: Context): List<FileExplorerOption> {
    val manager = context.packageManager
    val found = LinkedHashMap<String, String>()
    val probes = mutableListOf(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
        Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
    )
    if (Build.VERSION.SDK_INT >= 29) {
        probes.add(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_FILES))
    }
    for (probe in probes) {
        val matches = if (Build.VERSION.SDK_INT >= 33) {
            manager.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            manager.queryIntentActivities(probe, 0)
        }
        val launcher = probe.hasCategory(Intent.CATEGORY_LAUNCHER)
        for (info in matches) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            val label = info.loadLabel(manager).toString().ifBlank { pkg }
            if (launcher && !looksLikeExplorer(pkg, label)) continue
            found.putIfAbsent(pkg, label)
        }
    }
    return found.map { FileExplorerOption(it.key, it.value) }.sortedBy { it.label.lowercase() }
}

fun Intent.preferExplorer(context: Context, packageName: String?, allowGetContent: Boolean): Intent {
    if (packageName.isNullOrBlank()) return this
    val targeted = Intent(this).setPackage(packageName)
    if (targeted.resolveActivity(context.packageManager) != null) return targeted
    if (!allowGetContent) return this
    val alt = Intent(Intent.ACTION_GET_CONTENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType(type ?: "*/*")
        .setPackage(packageName)
    getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.let { alt.putExtra(Intent.EXTRA_MIME_TYPES, it) }
    if (getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)) {
        alt.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    }
    return if (alt.resolveActivity(context.packageManager) != null) alt else this
}

private fun looksLikeExplorer(packageName: String, label: String): Boolean {
    val haystack = "$packageName $label".lowercase()
    return listOf(
        "file", "explorer", "document", "folder", "storage",
        "xplore", "x-plore", "mixplorer", "solid",
    ).any { haystack.contains(it) }
}
