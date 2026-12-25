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
) : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        return super.createIntent(context, input).preferExplorer(context, packageName(), allowGetContent = true)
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
        val pkg = packageName()
        if (!pkg.isNullOrBlank()) {
            val targeted = Intent(intent).setPackage(pkg)
            val component = runCatching { targeted.resolveActivity(context.packageManager) }.getOrNull()
            if (component != null) intent.component = component
        }
        return intent
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        val raw = runCatching { intent.dataString }.getOrNull()
        if (!raw.isNullOrBlank()) return Uri.parse(raw)
        val clip = runCatching { intent.clipData?.getItemAt(0)?.uri }.getOrNull()
        if (clip != null) return clip
        val extra = runCatching {
            intent.getStringExtra("uri")
                ?: intent.getStringExtra("path")
                ?: intent.getStringExtra("folder")
                ?: intent.getStringExtra("android.intent.extra.TEXT")
        }.getOrNull()
        if (extra.isNullOrBlank()) return null
        return when {
            extra.startsWith("content:") || extra.startsWith("file:") -> Uri.parse(extra)
            extra.startsWith("/") -> Uri.fromFile(File(extra))
            else -> null
        }
    }
}
