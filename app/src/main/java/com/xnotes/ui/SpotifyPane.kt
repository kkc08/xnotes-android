package com.xnotes.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xnotes.R
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/**
 * Observes Activity lifecycle for [session] (flushing cookies, starting/updating the background
 * playback service, pausing only on `ON_STOP` when background playback is disabled) and keeps the
 * live [WebView] attached offscreen while [parked] so music continues playing when the pane is
 * hidden or swapped for ExamSIDE.
 */
@Composable
internal fun SpotifyKeepAliveHost(
    session: SpotifySession,
    parked: Boolean,
    onExternalStop: () -> Unit,
) {
    SideEffect {
        session.onExternalStop = onExternalStop
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> session.onActivityResume()
                Lifecycle.Event.ON_PAUSE -> session.onActivityPause()
                Lifecycle.Event.ON_STOP -> session.onActivityStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (parked && session.started && session.webViewAlive) {
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
            val fallbackW = constraints.maxWidth.coerceAtLeast(1)
            val fallbackH = constraints.maxHeight.coerceAtLeast(1)
            val maxDim = maxOf(fallbackW, fallbackH)
            key(session.viewGeneration) {
                val tokenHolder = remember { intArrayOf(0) }
                AndroidView(
                    factory = { ctx ->
                        val (token, wv) = session.acquire(ctx, interactive = false)
                        tokenHolder[0] = token
                        wv
                    },
                    onRelease = { session.release(tokenHolder[0]) },
                    modifier = Modifier
                        .layout { measurable, _ ->
                            val w = (session.lastWidthPx.takeIf { it > 0 } ?: fallbackW).coerceAtMost(maxDim)
                            val h = (session.lastHeightPx.takeIf { it > 0 } ?: fallbackH).coerceAtMost(maxDim)
                            val placeable = measurable.measure(Constraints.fixed(w, h))
                            layout(0, 0) { placeable.place(-w - 64, -h - 64) }
                        },
                )
            }
        }
    }
}

/**
 * Built-in YouTube Music pane (`music.youtube.com`).
 * Used full-screen from the Home sidebar ([compactPane] = false) and docked beside an open note
 * ([compactPane] = true) while studying.
 */
@Composable
internal fun SpotifyPane(
    session: SpotifySession,
    compactPane: Boolean,
    sidebarOpen: Boolean = true,
    onShowSidebar: () -> Unit = {},
    onListenWithNote: (() -> Unit)? = null,
    onSwapSides: (() -> Unit)? = null,
    onExpand: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onStopAndClose: () -> Unit,
    onMessage: (String) -> Unit,
    mounted: Boolean = true,
    handleBack: Boolean = !compactPane,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val accent = spotifyAccent(palette.isDark)

    // Ask once on Android 13+ so the ongoing playback controls notification can be shown.
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(mounted, session.backgroundPlayback) {
        if (mounted && session.backgroundPlayback && !session.notificationPrompted &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            session.notificationPrompted = true
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun openExternal(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            onMessage(context.getString(R.string.examside_open_failed))
        }
    }

    fun copyCurrentLink() {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runCatching
            cm.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.spotify), session.currentUrl))
            onMessage(context.getString(R.string.examside_link_copied))
        }
    }

    var importOpen by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importStatus by remember { mutableStateOf<String?>(null) }

    fun signInWithBrowser() {
        // Google refuses embedded browsers, but it signs in happily in the real one — hand the flow
        // over and offer the cookie import when the user comes back.
        session.startExternalLogin()
        openExternal(SpotifyUrl.LOGIN_URL)
    }

    SideEffect {
        if (mounted) {
            session.onOpenExternal = ::openExternal
        }
    }

    BackHandler(enabled = mounted && handleBack && session.canHandleBack) { session.goBack() }

    val frameShape = MaterialTheme.shapes.large
    val surfaceColor = Color(SPOTIFY_SURFACE_ARGB)
    val containerModifier = if (compactPane) {
        modifier.fillMaxSize().clipToBounds().background(surfaceColor)
    } else {
        modifier
            .fillMaxSize()
            .imePadding()
            .clip(frameShape)
            .background(surfaceColor)
            .border(1.dp, palette.border.toComposeColor(), frameShape)
    }
    val headerBg = (if (compactPane) palette.panel else palette.menuBg).toComposeColor()
    val headerHeight = if (compactPane) 44.dp else 54.dp

    Column(containerModifier) {
        BoxWithConstraints(Modifier.fillMaxWidth().background(headerBg)) {
            val width = maxWidth
            val showHome = !compactPane && width >= 540.dp
            val showLoginPill = !session.signedIn && !session.isOnAuthPage && width >= (if (compactPane) 380.dp else 340.dp)
            val showForward = if (compactPane) (if (showLoginPill) width >= 460.dp else width >= 360.dp) else width >= 480.dp
            val showListenLabel = width >= 430.dp
            val showTitle = !compactPane || width >= 260.dp
            val showSwap = compactPane && onSwapSides != null && width >= 330.dp
            val showExpand = compactPane && onExpand != null && width >= 390.dp
            var menuOpen by remember { mutableStateOf(false) }

            Row(
                Modifier
                    .fillMaxWidth()
                    .height(headerHeight)
                    .padding(horizontal = if (compactPane) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!compactPane && !sidebarOpen) {
                    Tooltip(stringResource(R.string.show_sidebar)) {
                        IconButton(onClick = onShowSidebar, modifier = Modifier.size(40.dp)) {
                            Icon(
                                XnotesIcons.menu,
                                stringResource(R.string.show_sidebar),
                                tint = palette.text.toComposeColor(),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                if (compactPane) {
                    ExplorerIcon(XnotesIcons.prev, stringResource(R.string.back), enabled = session.canHandleBack) { session.goBack() }
                    if (showForward) {
                        ExplorerIcon(XnotesIcons.next, stringResource(R.string.examside_forward), enabled = session.canGoForward) { session.goForward() }
                    }
                    ExplorerIcon(
                        if (session.loading) XnotesIcons.close else XnotesIcons.rotateRight,
                        stringResource(if (session.loading) R.string.examside_stop else R.string.examside_reload),
                    ) { session.reloadOrStop() }
                } else {
                    Spacer(Modifier.width(if (!sidebarOpen) 2.dp else 8.dp))
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            XnotesIcons.youtubeMusic,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                }

                if (showTitle) {
                    Column(
                        Modifier.weight(1f).padding(horizontal = if (compactPane) 4.dp else 0.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = session.title.ifBlank { stringResource(R.string.spotify) },
                            color = palette.text.toComposeColor(),
                            fontSize = if (compactPane) 13.5.sp else 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!compactPane) {
                            Text(
                                text = SpotifyUrl.displayLocation(session.currentUrl),
                                color = palette.textDim.toComposeColor(),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }

                if (!compactPane) {
                    ExplorerIcon(XnotesIcons.prev, stringResource(R.string.back), enabled = session.canHandleBack) { session.goBack() }
                    if (showForward) {
                        ExplorerIcon(XnotesIcons.next, stringResource(R.string.examside_forward), enabled = session.canGoForward) { session.goForward() }
                    }
                    ExplorerIcon(
                        if (session.loading) XnotesIcons.close else XnotesIcons.rotateRight,
                        stringResource(if (session.loading) R.string.examside_stop else R.string.examside_reload),
                    ) { session.reloadOrStop() }
                    if (showHome) {
                        ExplorerIcon(XnotesIcons.home, stringResource(R.string.spotify_home)) { session.goHome() }
                    }
                    if (showLoginPill) {
                        Spacer(Modifier.width(4.dp))
                        Row(
                            Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.14f))
                                .border(1.dp, accent.copy(alpha = 0.34f), CircleShape)
                                .clickable(role = Role.Button, onClick = { signInWithBrowser() })
                                .padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.spotify_login),
                                color = accent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    onListenWithNote?.let { listen ->
                        Spacer(Modifier.width(4.dp))
                        val listenDesc = stringResource(R.string.spotify_listen_with_note)
                        Tooltip(listenDesc) {
                            Row(
                                Modifier
                                    .height(34.dp)
                                    .clip(CircleShape)
                                    .background(palette.selectionBackground.toComposeColor())
                                    .clickable(role = Role.Button, onClick = listen)
                                    .padding(horizontal = if (showListenLabel) 12.dp else 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    XnotesIcons.split,
                                    contentDescription = if (showListenLabel) null else listenDesc,
                                    tint = palette.selectionForeground.toComposeColor(),
                                    modifier = Modifier.size(16.dp),
                                )
                                if (showListenLabel) {
                                    Text(
                                        stringResource(R.string.spotify_listen),
                                        color = palette.selectionForeground.toComposeColor(),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (showLoginPill) {
                        Spacer(Modifier.width(4.dp))
                        Row(
                            Modifier
                                .height(30.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.14f))
                                .border(1.dp, accent.copy(alpha = 0.34f), CircleShape)
                                .clickable(role = Role.Button, onClick = { signInWithBrowser() })
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.spotify_login),
                                color = accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    if (showSwap) {
                        ExplorerIcon(XnotesIcons.swapSides, stringResource(R.string.examside_swap_sides)) { onSwapSides?.invoke() }
                    }
                    if (showExpand) {
                        ExplorerIcon(XnotesIcons.fullscreen, stringResource(R.string.examside_expand)) { onExpand?.invoke() }
                    }
                }

                Box {
                    ExplorerIcon(XnotesIcons.more, stringResource(R.string.more)) { menuOpen = true }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (!showForward) {
                            MenuItem(stringResource(R.string.examside_forward), XnotesIcons.next, enabled = session.canGoForward) {
                                menuOpen = false; session.goForward()
                            }
                        }
                        if (!showHome) {
                            MenuItem(stringResource(R.string.spotify_home), XnotesIcons.home) {
                                menuOpen = false; session.goHome()
                            }
                        }
                        MenuItem(stringResource(R.string.spotify_web_home), XnotesIcons.youtubeMusic) {
                            menuOpen = false; session.openWebPlayerRoot()
                        }
                        if (session.signedIn) {
                            MenuItem(stringResource(R.string.spotify_account), XnotesIcons.lock) {
                                menuOpen = false; session.openAccount()
                            }
                        } else {
                            MenuItem(stringResource(R.string.spotify_login_here), XnotesIcons.lock) {
                                menuOpen = false; session.openLogin()
                            }
                            MenuItem(stringResource(R.string.spotify_import_session), XnotesIcons.copy) {
                                menuOpen = false; importOpen = true
                            }
                        }
                        MenuDivider()
                        MenuItem(
                            stringResource(if (session.backgroundPlayback) R.string.spotify_bg_on else R.string.spotify_bg_off),
                            if (session.backgroundPlayback) XnotesIcons.check else XnotesIcons.pause,
                        ) {
                            menuOpen = false; session.toggleBackgroundPlayback()
                        }
                        if (compactPane && onSwapSides != null && !showSwap) {
                            MenuItem(stringResource(R.string.examside_swap_sides), XnotesIcons.swapSides) {
                                menuOpen = false; onSwapSides()
                            }
                        }
                        if (compactPane && onExpand != null && !showExpand) {
                            MenuItem(stringResource(R.string.examside_expand), XnotesIcons.fullscreen) {
                                menuOpen = false; onExpand()
                            }
                        }
                        MenuDivider()
                        MenuItem(stringResource(R.string.examside_open_browser), XnotesIcons.externalLink) {
                            menuOpen = false; openExternal(session.currentUrl)
                        }
                        MenuItem(stringResource(R.string.examside_copy_link), XnotesIcons.copy) {
                            menuOpen = false; copyCurrentLink()
                        }
                        if (session.signedIn) {
                            MenuItem(stringResource(R.string.spotify_sign_out), XnotesIcons.unlock) {
                                menuOpen = false; session.signOut()
                            }
                        }
                        MenuDivider()
                        MenuItem(stringResource(R.string.spotify_stop_close), XnotesIcons.stop) {
                            menuOpen = false; onStopAndClose()
                        }
                    }
                }

                if (compactPane && onClose != null) {
                    ExplorerIcon(XnotesIcons.close, stringResource(R.string.spotify_hide)) { onClose() }
                }
            }
        }

        // Hairline separator with slim loading progress bar overlaid along its edge.
        // Isolated into its own composable + drawBehind so progress ticks never recompose or
        // relayout the rest of the pane or its WebView.
        SpotifyProgressBar(
            loading = { session.loading },
            progress = { session.progress },
            trackColor = palette.border.toComposeColor().copy(alpha = 0.65f),
            barColor = accent,
        )

        if (session.isOnAuthPage) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(accent.copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(XnotesIcons.lock, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                Text(
                    stringResource(
                        if (session.authBlocked) R.string.spotify_auth_blocked else R.string.spotify_auth_tip,
                    ),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 11.5.sp,
                    maxLines = if (session.authBlocked) 3 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (mounted && !session.signedIn && session.pendingExternalLogin) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(accent.copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.spotify_browser_login_title),
                    color = accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.spotify_browser_login_body),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 11.5.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        stringResource(R.string.spotify_import_session),
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(role = Role.Button) { importOpen = true },
                    )
                    Text(
                        stringResource(R.string.spotify_login_here),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 12.sp,
                        modifier = Modifier.clickable(role = Role.Button) { session.openLogin() },
                    )
                    Text(
                        stringResource(R.string.spotify_import_cancel),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 12.sp,
                        modifier = Modifier.clickable(role = Role.Button) { session.dismissExternalLogin() },
                    )
                }
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(surfaceColor)) {
            if (mounted && (session.webViewAlive || session.errorText == null)) {
                key(session.viewGeneration) {
                    val tokenHolder = remember { intArrayOf(0) }
                    AndroidView(
                        factory = { ctx ->
                            val (token, wv) = session.acquire(ctx, interactive = true)
                            tokenHolder[0] = token
                            wv
                        },
                        onRelease = { session.release(tokenHolder[0]) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            val err = session.errorText
            if (err != null) {
                SpotifyErrorOverlay(
                    detail = err,
                    accent = accent,
                    onRetry = session::reloadOrStop,
                    onOpenBrowser = { openExternal(session.currentUrl) },
                )
            }
            val popup = session.popupWebView
            if (mounted && popup != null) {
                SpotifyPopupOverlay(
                    popup = popup,
                    title = session.popupTitle,
                    url = session.popupUrl,
                    onClose = session::closePopup,
                )
            }
            if (importOpen) {
                SpotifyImportOverlay(
                    text = importText,
                    onTextChange = { importText = it },
                    status = importStatus,
                    accent = accent,
                    onCancel = { importOpen = false; importStatus = null },
                    onImport = {
                        val planted = session.importSessionCookies(importText)
                        if (planted <= 0) {
                            importStatus = context.getString(R.string.spotify_import_empty)
                        } else {
                            importStatus = null
                            importText = ""
                            importOpen = false
                            onMessage(context.getString(R.string.spotify_import_done, planted))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SpotifyProgressBar(
    loading: () -> Boolean,
    progress: () -> Int,
    trackColor: Color,
    barColor: Color,
) {
    val active = loading()
    val fractionState = if (active) {
        animateFloatAsState((progress() / 100f).coerceIn(0.08f, 1f), tween(160), label = "spotifyProgress")
    } else {
        null
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(2.dp)
            .drawBehind {
                drawRect(trackColor)
                val f = fractionState?.value ?: return@drawBehind
                drawRect(barColor, size = Size(size.width * f, size.height))
            },
    )
}

@Composable
private fun SpotifyPopupOverlay(
    popup: WebView,
    title: String,
    url: String,
    onClose: () -> Unit,
) {
    val palette = LocalPalette.current
    val shape = MaterialTheme.shapes.medium
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(12.dp),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .background(palette.desk.toComposeColor())
                .border(1.dp, palette.border.toComposeColor(), shape),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(palette.menuBg.toComposeColor())
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    XnotesIcons.lock,
                    contentDescription = null,
                    tint = palette.textDim.toComposeColor(),
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = title.ifBlank { SpotifyUrl.displayLocation(url).ifBlank { stringResource(R.string.spotify_login) } },
                    color = palette.text.toComposeColor(),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ExplorerIcon(XnotesIcons.close, stringResource(R.string.cancel)) { onClose() }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(palette.border.toComposeColor()))
            key(popup) {
                AndroidView(
                    factory = {
                        (popup.parent as? ViewGroup)?.removeView(popup)
                        popup.layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        popup
                    },
                    onRelease = { (popup.parent as? ViewGroup)?.removeView(popup) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun SpotifyErrorOverlay(
    detail: String,
    accent: Color,
    onRetry: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        Modifier
            .fillMaxSize()
            .background(palette.desk.toComposeColor())
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                XnotesIcons.youtubeMusic,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.spotify_error_title),
            color = palette.text.toComposeColor(),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.spotify_error_body),
            color = palette.textDim.toComposeColor(),
            fontSize = 13.5.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                detail,
                color = palette.textDim.toComposeColor().copy(alpha = 0.75f),
                fontSize = 11.5.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 320.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(palette.selectionBackground.toComposeColor())
                    .clickable(role = Role.Button, onClick = onRetry)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.examside_retry),
                    color = palette.selectionForeground.toComposeColor(),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Box(
                Modifier
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(Color.Transparent)
                    .border(1.dp, palette.border.toComposeColor(), CircleShape)
                    .clickable(role = Role.Button, onClick = onOpenBrowser)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.examside_open_browser),
                    color = palette.text.toComposeColor(),
                    fontSize = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun SpotifyImportOverlay(
    text: String,
    onTextChange: (String) -> Unit,
    status: String?,
    accent: Color,
    onCancel: () -> Unit,
    onImport: () -> Unit,
) {
    val palette = LocalPalette.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC000000))
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surface)
                .padding(16.dp)
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.spotify_import_session),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(R.string.spotify_import_hint),
                color = palette.textDim.toComposeColor(),
                fontSize = 11.5.sp,
            )
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxWidth().height(112.dp),
                maxLines = 6,
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp),
                label = { Text(stringResource(R.string.spotify_import_field), fontSize = 12.sp) },
            )
            if (status != null) {
                Text(status, color = accent, fontSize = 11.5.sp)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    stringResource(R.string.spotify_import_cancel),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onCancel)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
                Text(
                    stringResource(R.string.spotify_import_apply),
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onImport)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}
