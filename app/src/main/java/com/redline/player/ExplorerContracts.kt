package com.redline.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts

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
) : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent {
        return super.createIntent(context, input).preferExplorer(context, packageName(), allowGetContent = false)
    }
}
