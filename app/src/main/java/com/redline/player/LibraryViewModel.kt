package com.redline.player

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.redline.player.data.FolderEntry
import com.redline.player.data.LibraryStore
import com.redline.player.data.PlayerCommand
import com.redline.player.data.Screen
import com.redline.player.data.Settings
import com.redline.player.data.ShelfRow
import com.redline.player.data.UiState
import com.redline.player.data.UpgradeOffer
import com.redline.player.data.UserGif
import com.redline.player.data.VideoItem
import com.redline.player.data.videosFor
import com.redline.player.update.UpgradeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val store = LibraryStore(app)
    private val mutex = Mutex()

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    private val _commands = MutableSharedFlow<PlayerCommand>(extraBufferCapacity = 8)
    val commands = _commands.asSharedFlow()

    private val _installApk = MutableSharedFlow<File>(extraBufferCapacity = 1)
    val installApk = _installApk.asSharedFlow()

    private val _askSources = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val askSources = _askSources.asSharedFlow()

    private var downloadJob: Job? = null
    private var pendingInstall: File? = null

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { store.load() }
            val ready = withContext(Dispatchers.IO) { localizeBackdrop(loaded) }
            _state.value = ready.copy(ready = true, screen = Screen.Shelf)
            refreshThumbs(ready.videos)
        }
    }

    fun setPip(active: Boolean) {
        _state.value = _state.value.copy(pip = active)
    }

    private fun refreshThumbs(videos: List<VideoItem>) {
        viewModelScope.launch {
            for (video in videos) {
                val id = video.uri.hashCode().toUInt().toString(16)
                val path = withContext(Dispatchers.IO) {
                    store.writeThumb(Uri.parse(video.uri), id, video.durationMs)
                }
                if (path.isBlank()) continue
                mutate { current ->
                    current.copy(
                        videos = current.videos.map { item ->
                            if (item.uri == video.uri) item.copy(thumbPath = path) else item
                        },
                    )
                }
            }
        }
    }

    fun onFocus(uri: String) {
        _state.value = _state.value.copy(focusedUri = uri)
    }

    fun openSettings() {
        if (_state.value.screen == Screen.Player) return
        _state.value = _state.value.copy(screen = Screen.Settings, menuUri = null, confirmUri = null)
    }

    fun play(uri: String, rowId: String) {
        val current = _state.value
        if (current.menuUri != null && !current.menuArmed) return
        _state.value = current.copy(
            screen = Screen.Player,
            playingUri = uri,
            playingRowId = rowId,
            focusedUri = uri,
            menuUri = null,
            confirmUri = null,
            menuArmed = true,
        )
    }

    fun closePlayer() {
        _state.value = _state.value.copy(screen = Screen.Shelf, playingUri = null)
    }

    fun handleBack(): Boolean {
        val current = _state.value
        if (current.upgrade != null) {
            laterUpgrade()
            return true
        }
        if (current.confirmUri != null) {
            _state.value = current.copy(confirmUri = null)
            return true
        }
        if (current.menuUri != null) {
            _state.value = current.copy(menuUri = null)
            return true
        }
        if (current.screen == Screen.Player) {
            closePlayer()
            return true
        }
        if (current.screen == Screen.Settings) {
            _state.value = current.copy(screen = Screen.Shelf)
            return true
        }
        return false
    }

    fun checkForUpgrade() {
        if (_state.value.upgrade?.downloading == true) return
        viewModelScope.launch {
            _state.update { it.copy(upgradeMessage = "Checking for an upgrade…", upgrade = null) }
            val result = runCatching { withContext(Dispatchers.IO) { UpgradeClient.fetchLatest() } }
            val remote = result.getOrNull()
            val local = BuildConfig.VERSION_NAME
            when {
                result.isFailure -> _state.update {
                    it.copy(upgradeMessage = "Couldn't reach GitHub. Try again.")
                }
                remote == null || !UpgradeClient.isNewer(remote.versionName, local) -> _state.update {
                    it.copy(upgradeMessage = "Redline $local is the latest.")
                }
                else -> _state.update {
                    it.copy(
                        upgradeMessage = null,
                        upgrade = UpgradeOffer(
                            versionName = remote.versionName,
                            notes = remote.notes.ifBlank { "A newer Redline is ready to install." },
                            apkUrl = remote.apkUrl,
                        ),
                    )
                }
            }
        }
    }

    fun laterUpgrade() {
        downloadJob?.cancel()
        pendingInstall = null
        _state.update { it.copy(upgrade = null) }
    }

    fun confirmUpdate() {
        val offer = _state.value.upgrade ?: return
        if (offer.downloading) return
        val app = getApplication<Application>()
        if (!app.packageManager.canRequestPackageInstalls()) {
            _askSources.tryEmit(Unit)
        }
        downloadJob = viewModelScope.launch {
            val file = File(app.cacheDir, "redline-update.apk")
            _state.update { state ->
                val current = state.upgrade ?: return@update state
                state.copy(upgrade = current.copy(downloading = true, percent = 0))
            }
            val downloaded = runCatching {
                withContext(Dispatchers.IO) {
                    UpgradeClient.download(offer.apkUrl, file) { percent ->
                        _state.update { state ->
                            val current = state.upgrade ?: return@update state
                            state.copy(upgrade = current.copy(downloading = true, percent = percent))
                        }
                    }
                }
            }
            if (downloaded.isFailure || !file.exists() || file.length() <= 0L) {
                _state.update { state ->
                    state.copy(
                        upgrade = state.upgrade?.copy(downloading = false),
                        upgradeMessage = "Download failed. Try again.",
                    )
                }
                return@launch
            }
            if (app.packageManager.canRequestPackageInstalls()) {
                _installApk.tryEmit(file)
            } else {
                pendingInstall = file
            }
        }
    }

    fun onUnknownSourcesReturned() {
        val file = pendingInstall ?: return
        val app = getApplication<Application>()
        if (file.exists() && app.packageManager.canRequestPackageInstalls()) {
            pendingInstall = null
            _installApk.tryEmit(file)
        }
    }

    fun seek(forward: Boolean) {
        if (_state.value.screen != Screen.Player) return
        val step = _state.value.settings.seekStepMs
        send(PlayerCommand.SeekBy(if (forward) step else -step))
    }

    fun volume(delta: Float) {
        if (_state.value.screen != Screen.Player) return
        send(PlayerCommand.VolumeBy(delta))
    }

    @Volatile
    var playerChrome: Boolean = false

    fun noteChrome(visible: Boolean) {
        playerChrome = visible
    }

    fun revealPlayer() {
        if (_state.value.screen == Screen.Player) send(PlayerCommand.Reveal)
    }

    fun confirm() {
        if (_state.value.screen == Screen.Player) send(PlayerCommand.TogglePlay)
    }

    fun renameVideo(uri: String, name: String) {
        val clean = name.trim().take(80)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            mutate { current ->
                current.copy(
                    videos = current.videos.map { video ->
                        if (video.uri == uri) video.copy(title = clean) else video
                    },
                    menuUri = null,
                )
            }
        }
    }

    fun moveVideoToRow(uri: String, rowId: String) {
        viewModelScope.launch {
            mutate { current ->
                val row = current.settings.rows.firstOrNull { it.id == rowId } ?: return@mutate current
                current.copy(
                    videos = current.videos.map { video ->
                        if (video.uri != uri) video
                        else when (row.kind) {
                            "favorites" -> video.copy(favorite = true, favoredAt = System.currentTimeMillis())
                            "library" -> video.copy(rowIds = emptyList())
                            else -> video.copy(rowIds = listOf(row.id))
                        }
                    },
                    menuUri = null,
                )
            }
        }
    }

    fun openMenu() {
        if (_state.value.screen != Screen.Shelf) return
        val uri = _state.value.focusedUri ?: return
        _state.value = _state.value.copy(menuUri = uri, confirmUri = null, menuArmed = false)
    }

    fun armMenu() {
        val current = _state.value
        if (current.menuUri == null || current.menuArmed) return
        _state.value = current.copy(menuArmed = true)
    }

    fun closeMenu() {
        val current = _state.value
        if (!current.menuArmed) return
        _state.value = current.copy(menuUri = null)
    }

    fun onVideoEnded() {
        val current = _state.value
        if (current.settings.repeatMode == "one") return
        val row = current.settings.rows.firstOrNull { it.id == current.playingRowId }
            ?: current.settings.rows.firstOrNull { it.kind == "library" }
            ?: return
        val list = videosFor(row, current.videos)
        val index = list.indexOfFirst { it.uri == current.playingUri }
        if (index < 0) return
        val next = when {
            index < list.lastIndex -> list[index + 1]
            current.settings.repeatMode == "all" && list.isNotEmpty() -> list.first()
            else -> null
        } ?: return
        if (current.settings.autoplayNext || current.settings.repeatMode == "all") {
            play(next.uri, row.id)
        }
    }

    fun toggleFavoriteFocused() {
        val uri = when (_state.value.screen) {
            Screen.Player -> _state.value.playingUri
            else -> _state.value.menuUri ?: _state.value.focusedUri
        } ?: return
        toggleFavorite(uri)
    }

    fun toggleFavorite(uri: String) {
        viewModelScope.launch {
            mutate { current ->
                current.copy(
                    videos = current.videos.map { item ->
                        if (item.uri != uri) item
                        else item.copy(
                            favorite = !item.favorite,
                            favoredAt = if (!item.favorite) System.currentTimeMillis() else 0L,
                        )
                    },
                )
            }
        }
    }

    fun askRemoveFocused() {
        val uri = _state.value.menuUri ?: _state.value.focusedUri ?: return
        askRemove(uri)
    }

    fun askRemove(uri: String) {
        if (_state.value.settings.confirmRemove) {
            _state.value = _state.value.copy(confirmUri = uri, menuUri = null)
        } else {
            remove(uri)
        }
    }

    fun remove(uri: String) {
        viewModelScope.launch {
            val thumb = _state.value.videos.firstOrNull { it.uri == uri }?.thumbPath
            releaseGrant(uri)
            if (!thumb.isNullOrBlank()) {
                withContext(Dispatchers.IO) { File(thumb).delete() }
            }
            mutate { current ->
                val nextScreen = if (current.playingUri == uri) Screen.Shelf else current.screen
                current.copy(
                    videos = current.videos.filterNot { it.uri == uri },
                    playingUri = if (current.playingUri == uri) null else current.playingUri,
                    screen = nextScreen,
                    menuUri = null,
                    confirmUri = null,
                    focusedUri = if (current.focusedUri == uri) null else current.focusedUri,
                )
            }
        }
    }

    fun updateSettings(settings: Settings) {
        viewModelScope.launch {
            mutate { it.copy(settings = settings) }
        }
    }

    fun savePosition(uri: String, positionMs: Long) {
        viewModelScope.launch {
            mutate { current ->
                current.copy(
                    videos = current.videos.map { item ->
                        if (item.uri == uri) item.copy(positionMs = positionMs) else item
                    },
                )
            }
        }
    }

    fun addVideos(uris: List<Uri>, rowName: String = "") {
        if (uris.isEmpty() && rowName.isBlank()) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            val added = mutableListOf<VideoItem>()
            try {
                val existing = _state.value.videos.map { it.uri }.toMutableSet()
                val picked = mutableListOf<Uri>()
                for (uri in uris) {
                    takeGrant(uri)
                    val inside = runCatching {
                        withContext(Dispatchers.IO) { store.findVideos(uri, emptyList()) }
                    }.getOrDefault(emptyList())
                    if (inside.isEmpty()) picked += uri else inside.forEach { picked += it.uri }
                }
                for (uri in picked) {
                    val key = uri.toString()
                    if (!existing.add(key)) continue
                    val item = runCatching {
                        takeGrant(uri)
                        val mime = getApplication<Application>().contentResolver.getType(uri).orEmpty()
                        val name = withContext(Dispatchers.IO) { store.readDisplayName(uri) }
                        val video = mime.startsWith("video/") || mime.isBlank() ||
                            mime == "application/octet-stream" || isVideoName(name)
                        if (!video) {
                            null
                        } else {
                            withContext(Dispatchers.IO) {
                                val id = key.hashCode().toUInt().toString(16)
                                VideoItem(
                                    uri = key,
                                    title = name.substringBeforeLast('.').replace('_', ' ').ifBlank { name },
                                    durationMs = 0L,
                                    sizeBytes = store.readSize(uri),
                                    addedAt = System.currentTimeMillis(),
                                    favorite = false,
                                    favoredAt = 0L,
                                    positionMs = 0L,
                                    thumbPath = "",
                                )
                            }
                        }
                    }.getOrNull() ?: continue
                    added += item
                }
                val clean = rowName.trim().take(32)
                if (added.isNotEmpty() || clean.isNotEmpty()) {
                    mutate { current ->
                        var rows = current.settings.rows
                        var rowId: String? = null
                        if (clean.isNotEmpty()) {
                            val existingRow = rows.lastOrNull { it.kind == "custom" && it.name == clean }
                            if (existingRow != null) {
                                rowId = existingRow.id
                            } else {
                                val order = (rows.maxOfOrNull { it.order } ?: 0) + 1
                                rowId = "row-$order-${clean.hashCode().toUInt().toString(16)}"
                                rows = rows + ShelfRow(rowId, clean, order, "custom")
                            }
                        }
                        val tagged = if (rowId == null) added else added.map { it.copy(rowIds = listOf(rowId)) }
                        current.copy(
                            videos = (tagged + current.videos).distinctBy { it.uri },
                            settings = if (rowId == null) current.settings else current.settings.copy(rows = rows),
                        )
                    }
                }
                if (added.isNotEmpty()) refreshThumbs(added)
            } catch (_: Exception) {
            } finally {
                _state.value = _state.value.copy(
                    busy = false,
                    focusedUri = added.firstOrNull()?.uri ?: _state.value.focusedUri,
                )
            }
        }
    }

    fun includeFolder(uri: Uri) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
        try {
                takeGrant(uri)
                val name = runCatching { withContext(Dispatchers.IO) { store.treeName(uri) } }.getOrDefault("Folder")
                val excluded = _state.value.folders.filter { it.excluded }.map { it.uri }
                val found = runCatching { withContext(Dispatchers.IO) { store.findVideos(uri, excluded) } }.getOrDefault(emptyList())
                val existing = _state.value.videos.map { it.uri }.toMutableSet()
                val added = mutableListOf<VideoItem>()
                for (hit in found) {
                    if (!existing.add(hit.uri.toString())) continue
                    runCatching { takeGrant(hit.uri) }
                    val item = runCatching {
                        withContext(Dispatchers.IO) { store.makeItem(hit, uri.toString(), readMetadata = false) }
                    }.getOrNull() ?: continue
                    added += item
                }
                mutate { current ->
                    val folders = listOf(FolderEntry(uri.toString(), name, false)) +
                        current.folders.filterNot { it.uri == uri.toString() }
                    current.copy(
                        videos = (added + current.videos).distinctBy { it.uri },
                        folders = folders,
                        focusedUri = added.firstOrNull()?.uri ?: current.focusedUri,
                    )
                }
                if (added.isNotEmpty()) refreshThumbs(added)
            } catch (_: Exception) {
                // A file explorer can return a folder the system picker would not.
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }

    fun excludeFolder(uri: Uri) {
        viewModelScope.launch {
            try {
                val name = withContext(Dispatchers.IO) { store.treeName(uri) }
                val prefix = withContext(Dispatchers.IO) { store.decodeId(uri) }
                mutate { current ->
                    val videos = current.videos.filterNot { video ->
                        val id = store.decodeId(Uri.parse(video.uri))
                        video.sourceTree == uri.toString() || (prefix.isNotEmpty() && id.startsWith(prefix))
                    }
                    val folders = listOf(FolderEntry(uri.toString(), name, true)) +
                        current.folders.filterNot { it.uri == uri.toString() }
                    current.copy(videos = videos, folders = folders)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun removeFolder(uri: String) {
        viewModelScope.launch {
            releaseGrant(uri)
            mutate { current -> current.copy(folders = current.folders.filterNot { it.uri == uri }) }
        }
    }

    fun addFolderAsRow(uri: Uri, requestedName: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            try {
                takeGrant(uri)
                val folderName = runCatching { withContext(Dispatchers.IO) { store.treeName(uri) } }.getOrDefault("Folder")
                val clean = requestedName.trim().take(32).ifBlank { folderName }.take(32).ifBlank { "Folder" }
                val excluded = _state.value.folders.filter { it.excluded }.map { it.uri }
                val found = runCatching { withContext(Dispatchers.IO) { store.findVideos(uri, excluded) } }.getOrDefault(emptyList())
                val rowId = "row-${System.currentTimeMillis()}"
                val added = mutableListOf<VideoItem>()
                for (hit in found) {
                    runCatching { takeGrant(hit.uri) }
                    val item = runCatching {
                        withContext(Dispatchers.IO) {
                            store.makeItem(hit, uri.toString(), readMetadata = false).copy(rowIds = listOf(rowId))
                        }
                    }.getOrNull() ?: continue
                    added += item
                }
                mutate { current ->
                    val order = (current.settings.rows.minOfOrNull { it.order } ?: 0) - 1
                    val row = ShelfRow(rowId, clean, order, "custom")
                    val merged = current.videos.map { video ->
                        val match = added.firstOrNull { it.uri == video.uri } ?: return@map video
                        video.copy(rowIds = (video.rowIds + rowId).distinct(), sourceTree = video.sourceTree?.takeIf { it.isNotBlank() } ?: match.sourceTree)
                    }
                    val fresh = added.filter { item -> current.videos.none { it.uri == item.uri } }
                    current.copy(
                        videos = fresh + merged,
                        settings = current.settings.copy(rows = current.settings.rows + row),
                        focusedUri = fresh.firstOrNull()?.uri ?: current.focusedUri,
                    )
                }
                if (added.isNotEmpty()) refreshThumbs(added)
            } catch (_: Exception) {
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }

    fun addRow(name: String) {
        viewModelScope.launch { addRowNow(name) }
    }

    suspend fun addRowNow(name: String) {
        val clean = name.trim().take(32)
        if (clean.isEmpty()) return
        mutate { current ->
            if (current.settings.rows.any { it.kind == "custom" && it.name == clean }) return@mutate current
            val order = (current.settings.rows.maxOfOrNull { it.order } ?: 0) + 1
            val row = ShelfRow("row-$order-${clean.hashCode().toUInt().toString(16)}", clean, order, "custom")
            current.copy(settings = current.settings.copy(rows = current.settings.rows + row))
        }
    }

    fun renameRow(id: String, name: String) {
        val clean = name.take(32)
        viewModelScope.launch {
            mutate { current ->
                current.copy(
                    settings = current.settings.copy(
                        rows = current.settings.rows.map { row ->
                            if (row.id == id) row.copy(name = clean.ifBlank { row.name }) else row
                        },
                    ),
                )
            }
        }
    }

    fun moveRow(id: String, direction: Int) {
        viewModelScope.launch {
            mutate { current ->
                val sorted = current.settings.rows.sortedBy { it.order }.toMutableList()
                val index = sorted.indexOfFirst { it.id == id }
                val target = index + direction
                if (index < 0 || target !in sorted.indices) return@mutate current
                val moving = sorted[index]
                sorted[index] = sorted[target]
                sorted[target] = moving
                current.copy(
                    settings = current.settings.copy(
                        rows = sorted.mapIndexed { order, row -> row.copy(order = order) },
                    ),
                )
            }
        }
    }

    fun deleteRow(id: String) {
        viewModelScope.launch {
            mutate { current ->
                val row = current.settings.rows.firstOrNull { it.id == id } ?: return@mutate current
                if (row.kind != "custom") return@mutate current
                current.copy(
                    settings = current.settings.copy(rows = current.settings.rows.filterNot { it.id == id }),
                    videos = current.videos.map { video ->
                        if (id !in video.rowIds) video else video.copy(rowIds = video.rowIds.filterNot { it == id })
                    },
                )
            }
        }
    }

    fun toggleVideoRow(uri: String, rowId: String) {
        viewModelScope.launch {
            mutate { current ->
                current.copy(
                    videos = current.videos.map { video ->
                        if (video.uri != uri) video
                        else if (rowId in video.rowIds) video.copy(rowIds = video.rowIds.filterNot { it == rowId })
                        else video.copy(rowIds = video.rowIds + rowId)
                    },
                )
            }
        }
    }

    fun setLogo(uri: Uri) {
        viewModelScope.launch {
            val mime = getApplication<Application>().contentResolver.getType(uri).orEmpty()
            val name = withContext(Dispatchers.IO) { store.readDisplayName(uri) }
            if (!isLogo(mime, name)) return@launch
            val previous = _state.value.settings.logoUri
            takeGrant(uri)
            if (previous != null && previous != uri.toString()) releaseGrant(previous)
            mutate { current ->
                current.copy(settings = current.settings.copy(logoUri = uri.toString()))
            }
        }
    }

    fun clearLogo() {
        viewModelScope.launch {
            val previous = _state.value.settings.logoUri ?: return@launch
            releaseGrant(previous)
            mutate { current -> current.copy(settings = current.settings.copy(logoUri = null)) }
        }
    }

    fun setSplash(uri: Uri) {
        viewModelScope.launch {
            val mime = getApplication<Application>().contentResolver.getType(uri).orEmpty()
            val ok = withContext(Dispatchers.IO) {
                val name = store.readDisplayName(uri)
                isSplash(mime, name, uri)
            }
            if (!ok) return@launch
            val previous = _state.value.settings.splashUri
            takeGrant(uri)
            if (previous != null && previous != uri.toString()) releaseGrant(previous)
            mutate { current ->
                current.copy(settings = current.settings.copy(splashUri = uri.toString()))
            }
        }
    }

    fun clearSplash() {
        viewModelScope.launch {
            val previous = _state.value.settings.splashUri ?: return@launch
            releaseGrant(previous)
            mutate { current -> current.copy(settings = current.settings.copy(splashUri = null)) }
        }
    }

    fun addGif(uri: Uri) {
        viewModelScope.launch {
            val mime = getApplication<Application>().contentResolver.getType(uri).orEmpty()
            val name = withContext(Dispatchers.IO) { store.readDisplayName(uri) }
            if (!isBackdrop(mime, name)) return@launch
            val previous = _state.value.gifs.firstOrNull()?.uri
            takeGrant(uri)
            val stored = withContext(Dispatchers.IO) { copyBackdrop(uri, name, mime) }
            val saved = if (stored.length() > 0L) stored.absolutePath else uri.toString()
            if (saved != uri.toString()) releaseGrant(uri.toString())
            if (previous != null && previous != saved) {
                releaseGrant(previous)
                withContext(Dispatchers.IO) { deleteBackdropFile(previous) }
            }
            val gif = UserGif(saved, name.substringBeforeLast('.').ifBlank { name })
            mutate { current ->
                current.copy(
                    gifs = listOf(gif),
                    settings = current.settings.copy(backdrop = "gif", gifId = gif.uri),
                )
            }
        }
    }

    fun removeGif(uri: String) {
        viewModelScope.launch {
            releaseGrant(uri)
            withContext(Dispatchers.IO) { deleteBackdropFile(uri) }
            mutate { current ->
                current.copy(
                    gifs = current.gifs.filterNot { it.uri == uri },
                    settings = if (current.settings.gifId == uri) {
                        current.settings.copy(gifId = null, backdrop = "solid")
                    } else {
                        current.settings
                    },
                )
            }
        }
    }

    private fun localizeBackdrop(state: UiState): UiState {
        val gif = state.gifs.firstOrNull() ?: return state
        if (!gif.uri.startsWith("content:")) return state
        val file = copyBackdrop(Uri.parse(gif.uri), gif.name, "")
        if (file.length() <= 0L) return state
        val updated = gif.copy(uri = file.absolutePath)
        val next = state.copy(
            gifs = listOf(updated),
            settings = state.settings.copy(gifId = updated.uri, backdrop = "gif"),
        )
        store.save(next)
        return next
    }

    private fun copyBackdrop(uri: Uri, name: String, mime: String): File {
        val app = getApplication<Application>()
        val header = ByteArray(8)
        val read = app.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: 0
        val ext = when {
            mime.contains("png", true) || name.endsWith(".png", true) ||
                (read >= 4 && header[0] == 0x89.toByte()) -> "png"
            mime.contains("jpeg", true) || mime.contains("jpg", true) ||
                name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) ||
                (read >= 2 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte()) -> "jpg"
            else -> "gif"
        }
        val dir = File(app.filesDir, "backdrop")
        dir.mkdirs()
        val out = File(dir, "backdrop.$ext")
        dir.listFiles()?.forEach { if (it.absolutePath != out.absolutePath) it.delete() }
        app.contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { input.copyTo(it) }
        }
        return out
    }

    private fun deleteBackdropFile(uri: String) {
        if (uri.startsWith("content:")) return
        val file = File(uri)
        if (file.isFile && file.parentFile?.name == "backdrop") file.delete()
    }

    private fun isBackdrop(mime: String, name: String): Boolean {
        val kind = mime.lowercase()
        if (kind == "image/gif" || kind == "image/png" || kind == "image/jpeg" || kind == "image/jpg") return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("gif", "png", "jpg", "jpeg")
    }

    private fun send(command: PlayerCommand) {
        _commands.tryEmit(command)
    }

    private suspend fun mutate(block: (UiState) -> UiState) {
        mutex.withLock {
            val next = block(_state.value)
            withContext(Dispatchers.IO) { store.save(next) }
            _state.value = next
        }
    }

    private fun takeGrant(uri: Uri) {
        try {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: Exception) {
            // Some explorers do not hand out a persistable grant for every file.
        }
    }

    private fun releaseGrant(uriString: String) {
        if (!uriString.startsWith("content:")) return
        try {
            getApplication<Application>().contentResolver.releasePersistableUriPermission(
                Uri.parse(uriString),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // Already released.
        }
    }

    private fun isVideoName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in VIDEO_EXT
    }

    private fun isLogo(mime: String, name: String): Boolean {
        if (mime == "image/jpeg" || mime == "image/png" || mime == "image/jpg") return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext == "jpg" || ext == "jpeg" || ext == "png"
    }

    private fun isSplash(mime: String, name: String, uri: Uri): Boolean {
        val kind = mime.lowercase()
        if (kind.startsWith("video/") || kind.startsWith("image/")) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in setOf("gif", "jpg", "jpeg", "png", "webp", "mp4", "mkv", "webm", "mov", "m4v", "avi", "3gp")) return true
        val header = ByteArray(6)
        val read = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.read(header) } ?: return false
        if (read >= 3 && header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte()) return true
        if (read >= 2 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte()) return true
        if (read >= 4 && header[0] == 0x89.toByte() && header[1] == 'P'.code.toByte()) return true
        return false
    }

    companion object {
        private val VIDEO_EXT = setOf("mp4", "m4v", "webm", "mov", "mkv", "avi", "3gp", "ts", "m2ts", "ogv")
    }
}
