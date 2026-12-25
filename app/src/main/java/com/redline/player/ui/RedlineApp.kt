package com.redline.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import android.os.Build
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalConfiguration
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest
import java.io.File
import com.redline.player.LibraryViewModel
import com.redline.player.data.Screen
import com.redline.player.data.backdropModel
import com.redline.player.data.shelfTitle
import kotlinx.coroutines.delay

@Composable
fun RedlineApp(
    vm: LibraryViewModel,
    onAddVideos: () -> Unit,
    onAddGif: () -> Unit,
    onPickLogo: () -> Unit,
    onPickSplash: () -> Unit,
    onAddFolder: () -> Unit,
    onExcludeFolder: () -> Unit,
    onAddRow: (String) -> Unit,
    onPip: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val settingsFocus = remember { FocusRequester() }
    val logoFocus = remember { FocusRequester() }
    val shelfFocus = remember { FocusRequester() }
    val scrimClicks = remember { MutableInteractionSource() }
    val tv = isTelevision()
    val bg = colorFromHex(state.settings.backgroundColor)
    val title = state.settings.shelfTitle()
    var showSplash by remember { mutableStateOf(true) }
    LaunchedEffect(state.screen, state.ready, showSplash) {
        if (!state.ready) return@LaunchedEffect
        if (showSplash) return@LaunchedEffect
        if (state.screen == Screen.Settings) {
            delay(60)
            runCatching { settingsFocus.requestFocus() }
        } else if (state.screen == Screen.Shelf && state.ready) {
            delay(120)
            val target = if (state.videos.isEmpty()) logoFocus else shelfFocus
            runCatching { target.requestFocus() }
        }
    }
    RedlineTheme {
        CompositionLocalProvider(LocalSelectorColor provides colorFromHex(state.settings.selectorColor)) {
        if (!state.ready) {
            Box(Modifier.fillMaxSize().background(Color.Black))
        } else if (showSplash) {
            SplashScreen(state.settings.splashUri, onFinished = { showSplash = false })
        } else Box(Modifier.fillMaxSize().background(bg)) {
            val model = backdropModel(state.settings, state.gifs)
            if (model != null && state.screen != Screen.Player) {
                val gif = (model as? File)?.extension.equals("gif", true) ||
                    model.toString().endsWith(".gif", true)
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(model)
                        .allowHardware(!gif)
                        .crossfade(false)
                        .size(1280, 720)
                        .apply {
                            if (gif) {
                                decoderFactory(
                                    if (Build.VERSION.SDK_INT >= 28) {
                                        ImageDecoderDecoder.Factory()
                                    } else {
                                        GifDecoder.Factory()
                                    },
                                )
                            }
                        }
                        .build(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Box(Modifier.fillMaxSize().background(bg.copy(alpha = state.settings.scrim)))
            }
            if (state.screen == Screen.Shelf) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(
                            start = if (tv) 48.dp else 16.dp,
                            end = if (tv) 48.dp else 16.dp,
                            top = if (tv) 24.dp else 12.dp,
                            bottom = 8.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ShelfMark(
                            title = title,
                            logoUri = state.settings.logoUri,
                            size = if (tv) 56.dp else 44.dp,
                            focusRequester = logoFocus,
                            onClick = vm::openSettings,
                        )
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(
                                title,
                                color = Ink,
                                fontSize = if (tv) 32.sp else 26.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!state.ready) {
                        Text("Opening your shelf…", color = Muted, modifier = Modifier.padding(24.dp))
                    } else {
                        ShelfScreen(
                            videos = state.videos,
                            rows = state.settings.rows,
                            busy = state.busy,
                            isTv = tv,
                            firstFocus = shelfFocus,
                            onAdd = onAddVideos,
                            onOpen = { video, rowId -> vm.play(video.uri, rowId) },
                            onFocus = vm::onFocus,
                            onMenu = { video ->
                                vm.onFocus(video.uri)
                                vm.openMenu()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (state.screen == Screen.Settings) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Black.copy(alpha = 0.28f))
                        .clickable(interactionSource = scrimClicks, indication = null, onClick = { vm.handleBack() })
                        .focusProperties { canFocus = false },
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(LocalConfiguration.current.screenWidthDp.dp / 2),
                ) {
                    SettingsScreen(
                        settings = state.settings,
                        gifs = state.gifs,
                        folders = state.folders,
                        onChange = vm::updateSettings,
                        onAddGif = onAddGif,
                        onRemoveGif = vm::removeGif,
                        onPickLogo = onPickLogo,
                        onClearLogo = vm::clearLogo,
                        onPickSplash = onPickSplash,
                        onClearSplash = vm::clearSplash,
                        onAddFolder = onAddFolder,
                        onExcludeFolder = onExcludeFolder,
                        onRemoveFolder = vm::removeFolder,
                        onAddRow = onAddRow,
                        onRenameRow = vm::renameRow,
                        onMoveRow = vm::moveRow,
                        onDeleteRow = vm::deleteRow,
                        onClose = { vm.handleBack() },
                        upgradeDetail = state.upgradeMessage ?: "Look on GitHub for a newer Redline.",
                        onCheckUpgrade = vm::checkForUpgrade,
                        closeRequester = settingsFocus,
                        panelMax = LocalConfiguration.current.screenWidthDp.dp / 2,
                    )
                }
            }
            val offer = state.upgrade
            if (offer != null) {
                UpgradeDialog(
                    offer = offer,
                    onUpdate = vm::confirmUpdate,
                    onLater = vm::laterUpgrade,
                )
            }
            if (state.screen != Screen.Player && !tv) {
                OnScreenDpad(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                    onLeft = { focus.moveFocus(FocusDirection.Left) },
                    onRight = { focus.moveFocus(FocusDirection.Right) },
                    onUp = { focus.moveFocus(FocusDirection.Up) },
                    onDown = { focus.moveFocus(FocusDirection.Down) },
                )
            }
            if (state.screen == Screen.Player) {
                val playing = state.videos.firstOrNull { it.uri == state.playingUri }
                if (playing != null) {
                    PlayerScreen(
                        uri = playing.uri,
                        title = playing.title,
                        startMs = playing.positionMs,
                        resume = state.settings.resumePlayback,
                        speed = state.settings.playbackSpeed,
                        aspect = state.settings.aspect,
                        repeatMode = state.settings.repeatMode,
                        showRemaining = state.settings.showRemaining,
                        subtitleScale = state.settings.subtitleScale,
                        sleepMinutes = state.settings.sleepMinutes,
                        favorite = playing.favorite,
                        commands = vm.commands,
                        onEnded = vm::onVideoEnded,
                        onSleep = vm::closePlayer,
                        onProgress = { vm.savePosition(playing.uri, it) },
                        onFavorite = { vm.toggleFavorite(playing.uri) },
                        onPip = onPip,
                        pip = state.pip,
                        onChrome = vm::noteChrome,
                    )
                }
            }
            val menuVideo = state.videos.firstOrNull { it.uri == state.menuUri }
            if (menuVideo != null) {
                var renaming by remember(menuVideo.uri) { mutableStateOf(false) }
                var draft by remember(menuVideo.uri) { mutableStateOf(menuVideo.title) }
                val firstMenuButton = remember { FocusRequester() }
                val moveRows = state.settings.rows.filter { it.kind == "custom" || it.kind == "library" }.sortedBy { it.order }
                LaunchedEffect(state.menuArmed) {
                    if (state.menuArmed) runCatching { firstMenuButton.requestFocus() }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.25f))
                        .focusProperties { canFocus = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier
                            .width(340.dp)
                            .heightIn(max = 460.dp)
                            .verticalScroll(rememberScrollState())
                            .background(Surface.copy(alpha = state.settings.panelOpacity.coerceIn(0.15f, 1f)), RoundedCornerShape(12.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(menuVideo.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        DialogButton("Play", firstMenuButton, state.menuArmed) {
                            vm.play(menuVideo.uri, state.playingRowId ?: "library")
                        }
                        DialogButton(
                            if (menuVideo.favorite) "Remove from favorites" else "Add to favorites",
                            enabled = state.menuArmed,
                        ) { vm.toggleFavorite(menuVideo.uri) }
                        Text("Move to a row", color = LocalSelectorColor.current, fontSize = 12.sp)
                        moveRows.forEach { row ->
                            DialogButton("Move to ${row.name}", enabled = state.menuArmed) {
                                vm.moveVideoToRow(menuVideo.uri, row.id)
                            }
                        }
                        if (renaming) {
                            RedlineTextField(value = draft, onValueChange = { draft = it.take(80) }, label = "Name")
                            DialogButton("Save name", enabled = state.menuArmed) { vm.renameVideo(menuVideo.uri, draft) }
                        } else {
                            DialogButton("Rename video", enabled = state.menuArmed) { renaming = true }
                        }
                        DialogButton("Delete from player", enabled = state.menuArmed) { vm.askRemove(menuVideo.uri) }
                        DialogButton("Close", enabled = state.menuArmed) { vm.closeMenu() }
                    }
                }
            }
            val confirmVideo = state.videos.firstOrNull { it.uri == state.confirmUri }
            if (confirmVideo != null) {
                Dialog(onDismissRequest = { vm.handleBack() }) {
                    Column(
                        Modifier
                            .width(320.dp)
                            .background(Surface, RoundedCornerShape(12.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Delete ${confirmVideo.title} from the player?", color = Color.White, fontSize = 16.sp)
                        Text("The file stays on the device.", color = LocalSelectorColor.current, fontSize = 13.sp)
                        DialogButton("Delete") { vm.remove(confirmVideo.uri) }
                        DialogButton("Cancel") { vm.handleBack() }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun DialogButton(
    label: String,
    focusRequester: FocusRequester? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .tvFocus(ButtonShape),
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(containerColor = Surface2, contentColor = Color.White),
    ) {
        Text(label)
    }
}

@Composable
private fun ShelfMark(
    title: String,
    logoUri: String?,
    size: androidx.compose.ui.unit.Dp,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    val mark = Modifier
        .size(size)
        .focusRequester(focusRequester)
        .tvFocus(CircleShape)
        .clip(CircleShape)
        .clickable(onClick = onClick)
    if (logoUri != null) {
        AsyncImage(
            model = logoUri,
            contentDescription = "Settings. $title",
            modifier = mark,
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(mark.background(Red), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, contentDescription = "Settings", tint = Black)
        }
    }
}

@Composable
private fun OnScreenDpad(
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PadButton(onLeft) { Icon(Icons.Filled.KeyboardArrowLeft, contentDescription = "Left", tint = Ink) }
            Column {
                PadButton(onUp) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Up", tint = Ink) }
                Spacer(Modifier.size(8.dp))
                PadButton(onDown) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Down", tint = Ink) }
            }
            PadButton(onRight) { Icon(Icons.Filled.KeyboardArrowRight, contentDescription = "Right", tint = Ink) }
        }
    }
}

@Composable
private fun PadButton(onClick: () -> Unit, icon: @Composable () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(52.dp).background(Surface, RoundedCornerShape(12.dp)).tvFocus(),
    ) {
        icon()
    }
}
