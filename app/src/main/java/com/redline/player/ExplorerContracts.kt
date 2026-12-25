package com.redline.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File

class ExplorerOpenDocuments(
    private val packageName: () -> String?,
) : ActivityResultContract<Array<String>, List<Uri>>() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, input)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        return intent.forExplorer(context, packageName())
    }

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val uris = urisFrom(intent)
        if (uris.isNotEmpty()) return uris
        return if (resultCode == Activity.RESULT_OK) emptyList() else emptyList()
    }
}

class ExplorerOpenDocument(
    private val packageName: () -> String?,
) : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        return super.createIntent(context, input).preferExplorer(context, packageName(), allowGetContent = true)
    }
}

class ExplorerOpenTree(
    private val packageName: () -> String?,
) : ActivityResultContract<Uri?, Uri?>() {
    override fun createIntent(context: Context, input: Uri?): Intent {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && input != null) {
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, input)
        }
        return intent.forExplorer(context, packageName())
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        if (intent == null) return null
        return urisFrom(intent).firstOrNull()
    }
}

private fun Intent.forExplorer(context: Context, packageName: String?): Intent {
    if (packageName.isNullOrBlank()) return this
    val scoped = Intent(this).setPackage(packageName)
    val resolved = runCatching { scoped.resolveActivity(context.packageManager) }.getOrNull()
    return if (resolved != null) scoped else this
}

private fun urisFrom(intent: Intent): List<Uri> {
    val found = LinkedHashSet<Uri>()
    fun add(uri: Uri?) {
        if (uri != null) found += uri
    }
    fun addRaw(raw: String?) {
        if (raw.isNullOrBlank()) return
        when {
            raw.startsWith("content:") || raw.startsWith("file:") -> add(Uri.parse(raw))
            raw.startsWith("/") -> add(Uri.fromFile(File(raw)))
        }
    }
    runCatching { add(intent.data) }
    runCatching { addRaw(intent.dataString) }
    runCatching {
        val clip = intent.clipData ?: return@runCatching
        for (index in 0 until clip.itemCount) add(clip.getItemAt(index)?.uri)
    }
    runCatching {
        @Suppress("DEPRECATION")
        intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.forEach { add(it) }
    }
    runCatching {
        @Suppress("DEPRECATION")
        add(intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
    }
    for (key in listOf("uri", "path", "folder", "android.intent.extra.TEXT")) {
        runCatching { addRaw(intent.getStringExtra(key)) }
    }
    return found.toList()
}
