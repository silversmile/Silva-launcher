@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class
)

package com.silversmile.silvalauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

sealed class ContextMenuTarget {
    data class AppTarget(val app: AppEntry, val fromShelf: Boolean = false) : ContextMenuTarget()
    object DesktopEmptyTarget : ContextMenuTarget()
}

private data class LauncherScaleSpec(
    val isLargeDisplay: Boolean,
    val shelfHeight: Dp,
    val drawerWidth: Dp,
    val drawerHeight: Dp,
    val quickSettingsWidth: Dp,
    val desktopColumnWidth: Dp,
    val iconSize: Dp,
    val shelfIconSize: Dp
)

private fun computeScaleSpec(screenWidth: Dp, screenHeight: Dp): LauncherScaleSpec {
    val isLarge = screenWidth >= 960.dp
    val drawerW = when {
        screenWidth < 600.dp -> (screenWidth - 24.dp).coerceAtLeast(300.dp)
        screenWidth < 1100.dp -> (screenWidth * 0.72f).coerceIn(520.dp, 760.dp)
        else -> (screenWidth * 0.62f).coerceIn(720.dp, 980.dp)
    }
    val drawerH = (screenHeight * 0.68f).coerceIn(320.dp, 720.dp)
    val quickW = when {
        screenWidth < 420.dp -> (screenWidth - 24.dp).coerceAtLeast(280.dp)
        isLarge -> 400.dp
        else -> 340.dp
    }
    return LauncherScaleSpec(
        isLargeDisplay = isLarge,
        shelfHeight = if (isLarge) 62.dp else 56.dp,
        drawerWidth = drawerW,
        drawerHeight = drawerH,
        quickSettingsWidth = quickW,
        desktopColumnWidth = if (isLarge) 124.dp else 108.dp,
        iconSize = if (isLarge) 54.dp else 46.dp,
        shelfIconSize = if (isLarge) 46.dp else 42.dp
    )
}

class MainActivity : ComponentActivity() {
    private var resumeCount by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeCount++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                SilvaLauncherDesktopScreen(resumeCount)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                    or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            )
        }
    }
}

@Composable
fun SilvaLauncherDesktopScreen(refresh: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefsStore = remember { LauncherPrefsStore(context) }
    val layoutState by prefsStore.layoutState.collectAsState(initial = LauncherLayoutState())
    val allApps by produceState(emptyList<AppEntry>(), refresh) {
        value = withContext(Dispatchers.IO) { AppRepository.loadApps(context) }
    }
    val appByPackage = remember(allApps) { allApps.associateBy { it.packageName } }

    LaunchedEffect(allApps) {
        if (allApps.isNotEmpty()) {
            prefsStore.initializeDefaultsIfEmpty(
                defaultShelf = allApps.take(6).map { it.packageName },
                defaultDesktop = allApps.take(8).map { it.packageName }
            )
        }
    }

    val pinnedShelfApps = remember(layoutState.pinnedShelfPackages, appByPackage) {
        layoutState.pinnedShelfPackages.mapNotNull { appByPackage[it] }
    }
    val desktopShortcutApps = remember(layoutState.desktopShortcutPackages, appByPackage) {
        layoutState.desktopShortcutPackages.mapNotNull { appByPackage[it] }
    }

    val customWallpaperBitmap: ImageBitmap? = remember(layoutState.customWallpaperUri) {
        layoutState.customWallpaperUri?.let { uriStr ->
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    val pickWallpaperLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    it,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch { prefsStore.setCustomWallpaperUri(it.toString()) }
        }
    }

    var showAppDrawer by remember { mutableStateOf(false) }
    var showQuickSettings by remember { mutableStateOf(false) }
    var showApiKeyDialog by remember { mutableStateOf(false) }

    var activeMenuTarget by remember { mutableStateOf<ContextMenuTarget?>(null) }
    var menuPositionPx by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed &&
                            event.changes.none { it.isConsumed }
                        ) {
                            val pos = event.changes.firstOrNull()?.position ?: Offset.Zero
                            showAppDrawer = false
                            showQuickSettings = false
                            menuPositionPx = pos
                            activeMenuTarget = ContextMenuTarget.DesktopEmptyTarget
                        }
                    }
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                showAppDrawer = false
                showQuickSettings = false
                activeMenuTarget = null
            }
    ) {
        val spec = remember(maxWidth, maxHeight) { computeScaleSpec(maxWidth, maxHeight) }
        val bottomClearance = spec.shelfHeight + 24.dp

        customWallpaperBitmap?.let { bmp ->
            Image(
                bitmap = bmp,
                contentDescription = "Desktop Wallpaper",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(1),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 24.dp, top = 24.dp, bottom = bottomClearance)
                .width(spec.desktopColumnWidth),
            verticalArrangement = Arrangement.spacedBy(if (spec.isLargeDisplay) 16.dp else 12.dp)
        ) {
            items(desktopShortcutApps, key = { it.packageName }) { app ->
                DesktopIconItem(
                    app = app,
                    iconSize = spec.iconSize,
                    onClick = {
                        activeMenuTarget = null
                        AppRepository.launchApp(context, app)
                    },
                    onContextMenu = { pressOffset ->
                        showAppDrawer = false
                        showQuickSettings = false
                        menuPositionPx = pressOffset
                        activeMenuTarget = ContextMenuTarget.AppTarget(app, fromShelf = false)
                    }
                )
            }
        }

        val target = activeMenuTarget
        if (target != null) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(menuPositionPx.x.roundToInt(), menuPositionPx.y.roundToInt()) }
                    .size(1.dp)
            ) {
                DropdownMenu(
                    expanded = true,
                    onDismissRequest = { activeMenuTarget = null },
                    modifier = Modifier.background(Color(0xFF1D212B))
                ) {
                    when (target) {
                        is ContextMenuTarget.AppTarget -> {
                            val pkg = target.app.packageName
                            val isPinnedShelf = layoutState.pinnedShelfPackages.contains(pkg)
                            val isOnDesktop = layoutState.desktopShortcutPackages.contains(pkg)

                            DropdownMenuItem(
                                text = { Text("Open", color = Color.White) },
                                onClick = {
                                    activeMenuTarget = null
                                    AppRepository.launchApp(context, target.app)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (isPinnedShelf) "Unpin from shelf" else "Pin to shelf",
                                        color = Color.White
                                    )
                                },
                                onClick = {
                                    activeMenuTarget = null
                                    scope.launch { prefsStore.toggleShelfPin(pkg) }
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (isOnDesktop) "Remove from desktop" else "Add to desktop",
                                        color = Color.White
                                    )
                                },
                                onClick = {
                                    activeMenuTarget = null
                                    scope.launch { prefsStore.toggleDesktopShortcut(pkg) }
                                }
                            )
                            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                            DropdownMenuItem(
                                text = { Text("App info", color = Color.White.copy(alpha = 0.85f)) },
                                onClick = {
                                    activeMenuTarget = null
                                    AppRepository.openAppInfo(context, pkg)
                                }
                            )
                        }

                        ContextMenuTarget.DesktopEmptyTarget -> {
                            DropdownMenuItem(
                                text = { Text("App launcher", color = Color.White) },
                                onClick = {
                                    activeMenuTarget = null
                                    showAppDrawer = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Change wallpaper", color = Color.White) },
                                onClick = {
                                    activeMenuTarget = null
                                    pickWallpaperLauncher.launch(arrayOf("image/*"))
                                }
                            )
                            if (layoutState.customWallpaperUri != null) {
                                DropdownMenuItem(
                                    text = { Text("Reset to system wallpaper", color = Color.White) },
                                    onClick = {
                                        activeMenuTarget = null
                                        scope.launch { prefsStore.setCustomWallpaperUri(null) }
                                    }
                                )
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                DropdownMenuItem(
                                    text = { Text("Allow file search", color = Color.White) },
                                    onClick = {
                                        activeMenuTarget = null
                                        runCatching {
                                            context.startActivity(
                                                Intent(
                                                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                                    Uri.fromParts("package", context.packageName, null)
                                                )
                                            )
                                        }
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Notification access", color = Color.White) },
                                onClick = {
                                    activeMenuTarget = null
                                    AppRepository.openNotificationListenerSettings(context)
                                }
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showAppDrawer,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut() + slideOutVertically { it / 6 },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, bottom = bottomClearance)
        ) {
            UniversalAppDrawer(
                allApps = allApps,
                geminiApiKey = layoutState.geminiApiKey,
                drawerWidth = spec.drawerWidth,
                drawerHeight = spec.drawerHeight,
                iconSize = spec.iconSize,
                onLaunchApp = { app -> AppRepository.launchApp(context, app) },
                onAppContextMenu = { app, pressOffset ->
                    showAppDrawer = false
                    menuPositionPx = pressOffset
                    activeMenuTarget = ContextMenuTarget.AppTarget(app)
                },
                onCloseDrawer = { showAppDrawer = false }
            )
        }

        AnimatedVisibility(
            visible = showQuickSettings,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut() + slideOutVertically { it / 6 },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = bottomClearance)
        ) {
            QuickSettingsCard(
                hasGeminiKey = layoutState.geminiApiKey.isNotBlank(),
                cardWidth = spec.quickSettingsWidth,
                onOpenApiKeyDialog = {
                    showQuickSettings = false
                    showApiKeyDialog = true
                },
                onOpenSystemSettings = {
                    showQuickSettings = false
                    context.startActivity(
                        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                onOpenWifiSettings = {
                    showQuickSettings = false
                    context.startActivity(
                        Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                onOpenBluetoothSettings = {
                    showQuickSettings = false
                    context.startActivity(
                        Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                onOpenNotificationAccess = {
                    showQuickSettings = false
                    AppRepository.openNotificationListenerSettings(context)
                }
            )
        }

        if (showApiKeyDialog) {
            var draftKey by remember(layoutState.geminiApiKey) {
                mutableStateOf(layoutState.geminiApiKey)
            }
            AlertDialog(
                onDismissRequest = { showApiKeyDialog = false },
                title = { Text("Gemini API Key") },
                text = {
                    OutlinedTextField(
                        value = draftKey,
                        onValueChange = { draftKey = it },
                        placeholder = { Text("Paste AI Studio API key") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showApiKeyDialog = false
                            scope.launch { prefsStore.setGeminiApiKey(draftKey) }
                        }
                    ) {
                        Text("Save")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showApiKeyDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        SilvaShelf(
            pinnedApps = pinnedShelfApps,
            shelfHeight = spec.shelfHeight,
            shelfIconSize = spec.shelfIconSize,
            isAppDrawerOpen = showAppDrawer,
            isQuickSettingsOpen = showQuickSettings,
            onToggleAppDrawer = {
                activeMenuTarget = null
                showQuickSettings = false
                showAppDrawer = !showAppDrawer
            },
            onToggleQuickSettings = {
                activeMenuTarget = null
                showAppDrawer = false
                showQuickSettings = !showQuickSettings
            },
            onLaunchApp = {
                activeMenuTarget = null
                AppRepository.launchApp(context, it)
            },
            onAppContextMenu = { app, pressOffset ->
                showAppDrawer = false
                showQuickSettings = false
                menuPositionPx = pressOffset
                activeMenuTarget = ContextMenuTarget.AppTarget(app, fromShelf = true)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_META_LEFT,
                            KeyEvent.KEYCODE_META_RIGHT -> {
                                showQuickSettings = false
                                showAppDrawer = !showAppDrawer
                                true
                            }
                            KeyEvent.KEYCODE_ESCAPE -> {
                                showAppDrawer = false
                                showQuickSettings = false
                                activeMenuTarget = null
                                true
                            }
                            else -> false
                        }
                    } else false
                }
        )
    }
}

@Composable
fun UniversalAppDrawer(
    allApps: List<AppEntry>,
    geminiApiKey: String,
    drawerWidth: Dp,
    drawerHeight: Dp,
    iconSize: Dp,
    onLaunchApp: (AppEntry) -> Unit,
    onAppContextMenu: (AppEntry, Offset) -> Unit,
    onCloseDrawer: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var fileResults by remember { mutableStateOf<List<FileSearchResult>>(emptyList()) }
    var aiAnswer by remember { mutableStateOf<String?>(null) }
    var isAskingAi by remember { mutableStateOf(false) }

    val filteredApps = remember(searchQuery, allApps) {
        if (searchQuery.isBlank()) allApps
        else allApps.filter { it.label.contains(searchQuery, ignoreCase = true) }
    }

    val matchingSettings = remember(searchQuery) {
        UniversalSearchEngine.searchSettings(searchQuery)
    }

    LaunchedEffect(searchQuery) {
        aiAnswer = null
        if (searchQuery.trim().length < 2) {
            fileResults = emptyList()
            return@LaunchedEffect
        }
        delay(220L)
        fileResults = UniversalSearchEngine.searchFilesAndFolders(context, searchQuery)
    }

    fun triggerAiAnswer() {
        val q = searchQuery.trim()
        if (q.isEmpty()) return
        scope.launch {
            isAskingAi = true
            aiAnswer = UniversalSearchEngine.askGeminiInline(geminiApiKey, q)
            isAskingAi = false
        }
    }

    Surface(
        modifier = Modifier
            .width(drawerWidth)
            .height(drawerHeight)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {},
        shape = RoundedCornerShape(24.dp),
        color = Color(0xEB1A1D24),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        shadowElevation = 14.dp
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        "Search apps, settings, files, or ask Gemini...",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 14.sp
                    )
                },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER
                        ) {
                            triggerAiAnswer()
                            true
                        } else false
                    },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        TextButton(onClick = { triggerAiAnswer() }) {
                            Text("Ask AI", color = Color(0xFF8AB4F8), fontSize = 12.sp)
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White.copy(alpha = 0.08f),
                    unfocusedContainerColor = Color.White.copy(alpha = 0.06f),
                    focusedBorderColor = Color(0xFF8AB4F8),
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (searchQuery.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = { triggerAiAnswer() },
                        label = {
                            Text(
                                if (isAskingAi) "Thinking..." else "Instant Answer: \"$searchQuery\"",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    AssistChip(
                        onClick = {
                            val q = searchQuery
                            onCloseDrawer()
                            UniversalSearchEngine.handoffToAssistantOrGemini(context, q)
                        },
                        label = { Text("Open in Gemini / Assistant") }
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            if (isAskingAi || aiAnswer != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF8AB4F8).copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Color(0xFF8AB4F8).copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Gemini Quick Answer",
                            color = Color(0xFF8AB4F8),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (isAskingAi) "Generating answer..." else aiAnswer.orEmpty(),
                            color = Color.White,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            if (matchingSettings.isNotEmpty() || fileResults.isNotEmpty()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    matchingSettings.take(3).forEach { setting ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .clickable {
                                    onCloseDrawer()
                                    UniversalSearchEngine.openSetting(context, setting)
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(setting.title, color = Color.White, fontSize = 13.sp)
                            Text("Setting", color = Color(0xFF8AB4F8), fontSize = 11.sp)
                        }
                    }

                    fileResults.take(4).forEach { fileItem ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .clickable {
                                    onCloseDrawer()
                                    UniversalSearchEngine.openFileOrFolder(context, fileItem)
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = fileItem.name,
                                color = Color.White,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (fileItem.isDirectory) "Folder" else "File",
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = iconSize + 54.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filteredApps, key = { it.packageName + "/" + it.activityName }) { app ->
                    AppDrawerItem(
                        app = app,
                        iconSize = iconSize,
                        onClick = {
                            onCloseDrawer()
                            onLaunchApp(app)
                        },
                        onContextMenu = { pressOffset ->
                            onAppContextMenu(app, pressOffset)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun SilvaShelf(
    pinnedApps: List<AppEntry>,
    shelfHeight: Dp,
    shelfIconSize: Dp,
    isAppDrawerOpen: Boolean,
    isQuickSettingsOpen: Boolean,
    onToggleAppDrawer: () -> Unit,
    onToggleQuickSettings: () -> Unit,
    onLaunchApp: (AppEntry) -> Unit,
    onAppContextMenu: (AppEntry, Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(shelfHeight),
        shape = RoundedCornerShape(shelfHeight / 2),
        color = Color(0xCC14171D),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
        shadowElevation = 8.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(shelfHeight - 14.dp)
                    .clip(CircleShape)
                    .background(
                        if (isAppDrawerOpen) Color(0xFF8AB4F8).copy(alpha = 0.3f)
                        else Color.White.copy(alpha = 0.10f)
                    )
                    .clickable { onToggleAppDrawer() },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }

            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                pinnedApps.forEach { app ->
                    ShelfAppIcon(
                        app = app,
                        iconSize = shelfIconSize,
                        onClick = { onLaunchApp(app) },
                        onContextMenu = { offset -> onAppContextMenu(app, offset) }
                    )
                }
            }

            StatusTrayPill(
                isSelected = isQuickSettingsOpen,
                pillHeight = shelfHeight - 14.dp,
                onClick = onToggleQuickSettings,
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
    }
}

@Composable
fun StatusTrayPill(
    isSelected: Boolean,
    pillHeight: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val notifCount by NotificationTracker.activeCount.collectAsState()
    var currentTime by remember { mutableStateOf("") }
    var batteryPct by remember { mutableIntStateOf(100) }
    var isWifiConnected by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val formatter = SimpleDateFormat("h:mm a", Locale.getDefault())
        while (true) {
            currentTime = formatter.format(Date())
            isWifiConnected = checkWifiConnected(context)
            delay(10_000L)
        }
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) {
                    batteryPct = (level * 100) / scale
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }

    Row(
        modifier = modifier
            .height(pillHeight)
            .clip(CircleShape)
            .background(
                if (isSelected) Color(0xFF8AB4F8).copy(alpha = 0.28f)
                else Color.White.copy(alpha = 0.10f)
            )
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (notifCount > 0) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xFF8AB4F8).copy(alpha = 0.25f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = notifCount.toString(),
                    color = Color(0xFF8AB4F8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            text = if (isWifiConnected) "Wi-Fi" else "Offline",
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "$batteryPct%",
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = currentTime,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
fun QuickSettingsCard(
    hasGeminiKey: Boolean,
    cardWidth: Dp,
    onOpenApiKeyDialog: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onOpenWifiSettings: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenNotificationAccess: () -> Unit
) {
    val context = LocalContext.current
    val notifCount by NotificationTracker.activeCount.collectAsState()
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val maxVol = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var currentVol by remember {
        mutableFloatStateOf(
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol.coerceAtLeast(1)
        )
    }

    val dateString = remember {
        SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date())
    }

    Surface(
        modifier = Modifier
            .width(cardWidth)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {},
        shape = RoundedCornerShape(24.dp),
        color = Color(0xE61A1D24),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
        shadowElevation = 12.dp
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = dateString,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
                FilledTonalButton(
                    onClick = onOpenSystemSettings,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text("Settings", fontSize = 12.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickTileButton(
                    label = "Wi-Fi",
                    onClick = onOpenWifiSettings,
                    modifier = Modifier.weight(1f)
                )
                QuickTileButton(
                    label = "Bluetooth",
                    onClick = onOpenBluetoothSettings,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onOpenApiKeyDialog,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text(
                        text = if (hasGeminiKey) "Gemini Key Saved" else "Set Gemini Key",
                        fontSize = 12.sp,
                        color = Color(0xFF8AB4F8)
                    )
                }
                TextButton(
                    onClick = onOpenNotificationAccess,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("Badge Access ($notifCount)", fontSize = 12.sp, color = Color(0xFF8AB4F8))
                }
            }

            Column {
                Text(
                    text = "Media Volume",
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp
                )
                Slider(
                    value = currentVol,
                    onValueChange = { fraction ->
                        currentVol = fraction
                        val target = (fraction * maxVol).toInt().coerceIn(0, maxVol)
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                    }
                )
            }
        }
    }
}

@Composable
fun QuickTileButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .height(48.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        color = Color.White.copy(alpha = 0.10f)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun ShelfAppIcon(
    app: AppEntry,
    iconSize: Dp,
    onClick: () -> Unit,
    onContextMenu: (Offset) -> Unit
) {
    val bitmap = remember(app.packageName) { drawableToImageBitmap(app.icon, 112) }
    var lastPointerPos by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .size(iconSize)
            .clip(CircleShape)
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(app.packageName) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pos = event.changes.firstOrNull()?.position ?: lastPointerPos
                        lastPointerPos = pos
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            event.changes.forEach { it.consume() }
                            onContextMenu(origin + pos)
                        }
                    }
                }
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = { onContextMenu(origin + lastPointerPos) }
            )
            .padding(3.dp),
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = app.label,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
        )
    }
}

@Composable
fun AppDrawerItem(
    app: AppEntry,
    iconSize: Dp,
    onClick: () -> Unit,
    onContextMenu: (Offset) -> Unit
) {
    val bitmap = remember(app.packageName) { drawableToImageBitmap(app.icon, 128) }
    var lastPointerPos by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(app.packageName) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pos = event.changes.firstOrNull()?.position ?: lastPointerPos
                        lastPointerPos = pos
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            event.changes.forEach { it.consume() }
                            onContextMenu(origin + pos)
                        }
                    }
                }
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = { onContextMenu(origin + lastPointerPos) }
            )
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = app.label,
            modifier = Modifier
                .size(iconSize)
                .clip(CircleShape)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = app.label,
            color = Color.White,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun DesktopIconItem(
    app: AppEntry,
    iconSize: Dp,
    onClick: () -> Unit,
    onContextMenu: (Offset) -> Unit
) {
    val bitmap = remember(app.packageName) { drawableToImageBitmap(app.icon, 128) }
    var lastPointerPos by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(app.packageName) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pos = event.changes.firstOrNull()?.position ?: lastPointerPos
                        lastPointerPos = pos
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            event.changes.forEach { it.consume() }
                            onContextMenu(origin + pos)
                        }
                    }
                }
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = { onContextMenu(origin + lastPointerPos) }
            )
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = app.label,
            modifier = Modifier
                .size(iconSize)
                .clip(CircleShape)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = app.label,
            color = Color.White,
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

private fun drawableToImageBitmap(drawable: Drawable, sizePx: Int) =
    Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
    }.asImageBitmap()

private fun checkWifiConnected(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    } else {
        @Suppress("DEPRECATION")
        cm.activeNetworkInfo?.type == ConnectivityManager.TYPE_WIFI &&
            cm.activeNetworkInfo?.isConnected == true
    }
}
