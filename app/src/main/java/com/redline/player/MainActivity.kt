package com.redline.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModelProvider
import com.redline.player.data.Screen
import com.redline.player.ui.RedlineApp
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream

class MainActivity : ComponentActivity() {
    private lateinit var vm: LibraryViewModel
    private var folderExcluded = false
    private var pendingRowName = ""
    private var selectDown = false
    private var eatSelectUp = false

    private fun explorerPackage(): String? {
        return if (::vm.isInitialized) vm.state.value.settings.fileExplorerPackage else null
    }

    private val videoPicker = registerForActivityResult(ExplorerOpenDocuments(::explorerPackage)) { uris ->
        val row = pendingRowName
        pendingRowName = ""
        vm.addVideos(uris, row)
    }

    private val gifPicker = registerForActivityResult(ExplorerOpenDocument(::explorerPackage)) { uri ->
        if (uri != null) vm.addGif(uri)
    }

    private val logoPicker = registerForActivityResult(ExplorerOpenDocument(::explorerPackage)) { uri ->
        if (uri != null) vm.setLogo(uri)
    }

    private val splashPicker = registerForActivityResult(ExplorerOpenDocument(::explorerPackage)) { uri ->
        if (uri != null) vm.setSplash(uri)
    }

    private val unknownSourcesLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (::vm.isInitialized) vm.onUnknownSourcesReturned()
    }

    private val folderPicker = registerForActivityResult(ExplorerOpenTree(::explorerPackage)) { uri ->
        if (uri == null) return@registerForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        try {
            contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // The grant still lasts for this session.
        }
        if (folderExcluded) vm.excludeFolder(uri) else vm.includeFolder(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(this)[LibraryViewModel::class.java]
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!vm.handleBack()) finish()
                }
            },
        )
        setContent {
            LaunchedEffect(vm) {
                launch {
                    vm.askSources.collect { openUnknownSources() }
                }
                launch {
                    vm.installApk.collect { file -> installDownloadedApk(file) }
                }
            }
            RedlineApp(
                vm = vm,
                onAddVideos = {
                    pendingRowName = ""
                    videoPicker.launch(arrayOf("video/*"))
                },
                onAddGif = { gifPicker.launch(arrayOf("image/gif", "image/png", "image/jpeg")) },
                onPickLogo = { logoPicker.launch(arrayOf("image/jpeg", "image/png")) },
                onPickSplash = {
                    splashPicker.launch(arrayOf("image/png", "image/jpeg", "image/gif", "video/*"))
                },
                onAddFolder = {
                    folderExcluded = false
                    folderPicker.launch(null)
                },
                onExcludeFolder = {
                    folderExcluded = true
                    folderPicker.launch(null)
                },
                onAddRow = { name ->
                    pendingRowName = name.trim()
                    videoPicker.launch(arrayOf("video/*"))
                },
                onPip = { enterPip() },
            )
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (vm.state.value.screen == Screen.Player) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (::vm.isInitialized) vm.setPip(isInPictureInPictureMode)
    }

    private fun enterPip() {
        if (!::vm.isInitialized || vm.state.value.screen != Screen.Player) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isInPictureInPictureMode) return
        val params = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
        enterPictureInPictureMode(params)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::vm.isInitialized) return super.dispatchKeyEvent(event)
        val screen = vm.state.value.screen
        if (screen == Screen.Shelf && isSelectKey(event.keyCode)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (!selectDown) {
                    selectDown = true
                    eatSelectUp = false
                }
                val menuOpen = vm.state.value.menuUri != null
                val held = event.eventTime - event.downTime
                val longPress = event.isLongPress ||
                    (event.repeatCount > 0 && held >= ViewConfiguration.getLongPressTimeout())
                if (!menuOpen && longPress) {
                    eatSelectUp = true
                    vm.openMenu()
                    return true
                }
                if (selectDown && menuOpen && !vm.state.value.menuArmed) {
                    eatSelectUp = true
                    return true
                }
                if (eatSelectUp) return true
            } else if (event.action == KeyEvent.ACTION_UP && selectDown) {
                val eat = eatSelectUp || (vm.state.value.menuUri != null && !vm.state.value.menuArmed)
                selectDown = false
                eatSelectUp = false
                if (eat) {
                    vm.armMenu()
                    return true
                }
            }
        }
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        if (screen == Screen.Player) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    vm.seek(false)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    vm.seek(true)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    vm.volume(0.1f)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    vm.volume(-0.1f)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                -> {
                    if (!vm.playerChrome) {
                        vm.revealPlayer()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE,
                -> {
                    vm.confirm()
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                -> {
                    if (!vm.playerChrome) {
                        vm.confirm()
                        vm.revealPlayer()
                        return true
                    }
                }
            }
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_X -> {
                vm.toggleFavoriteFocused()
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                vm.askRemoveFocused()
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (screen == Screen.Shelf) {
                    vm.openMenu()
                    return true
                }
            }
            KeyEvent.KEYCODE_BUTTON_B -> {
                if (vm.handleBack()) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isSelectKey(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
            keyCode == KeyEvent.KEYCODE_BUTTON_A
    }

    private fun openUnknownSources() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:$packageName"),
        )
        runCatching { unknownSourcesLauncher.launch(intent) }
    }

    private fun installDownloadedApk(file: File) {
        val installer = packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        session.openWrite("redline.apk", 0, file.length()).use { output ->
            FileInputStream(file).use { input -> input.copyTo(output) }
            session.fsync(output)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(
            this,
            sessionId,
            Intent(this, InstallResultReceiver::class.java),
            flags,
        )
        session.commit(pending.intentSender)
        session.close()
    }
}
