package com.yangyx.adbhelper.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleanHands
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yangyx.adbhelper.ui.AdbViewModel
import android.util.LruCache
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import com.yangyx.adbhelper.data.AppIconCacheManager
import com.yangyx.adbhelper.ui.models.LocalAppItem
import com.yangyx.adbhelper.ui.models.RemoteAppItem
import com.yangyx.adbhelper.ui.models.RemoteProcessItem

private val localAppIconCache = LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(120)

private sealed class ConfirmAction {
    data class ForceStop(val app: RemoteAppItem) : ConfirmAction()
    data class DisableApp(val app: RemoteAppItem) : ConfirmAction()
    data class ClearData(val app: RemoteAppItem) : ConfirmAction()
    data class Uninstall(val app: RemoteAppItem) : ConfirmAction()
    data class KillProcess(val proc: RemoteProcessItem) : ConfirmAction()
}

private data class AppDataDirEntry(
    val label: String,
    val path: String,
    val isRootPath: Boolean,
    val group: String
)

private fun buildAppDataDirEntries(app: RemoteAppItem): List<AppDataDirEntry> {
    val pkg = app.packageName
    val list = mutableListOf(
        AppDataDirEntry("内部数据根目录", "/data/data/$pkg", isRootPath = true, group = "内部存储 (/data)"),
        AppDataDirEntry("数据库 (databases)", "/data/data/$pkg/databases", isRootPath = true, group = "内部存储 (/data)"),
        AppDataDirEntry("首选项配置 (shared_prefs)", "/data/data/$pkg/shared_prefs", isRootPath = true, group = "内部存储 (/data)"),
        AppDataDirEntry("内部文件 (files)", "/data/data/$pkg/files", isRootPath = true, group = "内部存储 (/data)"),
        AppDataDirEntry("内部缓存 (cache)", "/data/data/$pkg/cache", isRootPath = true, group = "内部存储 (/data)"),
        AppDataDirEntry("多用户私有目录 (/data/user/0)", "/data/user/0/$pkg", isRootPath = true, group = "内部存储 (/data)")
    )
    if (app.isSystemApp) {
        list.add(
            AppDataDirEntry("设备加密存储 (/data/user_de/0)", "/data/user_de/0/$pkg", isRootPath = true, group = "内部存储 (/data)")
        )
    }
    list.addAll(
        listOf(
            AppDataDirEntry("外部数据 (Android/data)", "/storage/emulated/0/Android/data/$pkg", isRootPath = false, group = "外部存储 (Android)"),
            AppDataDirEntry("外部文件 (Android/data/files)", "/storage/emulated/0/Android/data/$pkg/files", isRootPath = false, group = "外部存储 (Android)"),
            AppDataDirEntry("外部缓存 (Android/data/cache)", "/storage/emulated/0/Android/data/$pkg/cache", isRootPath = false, group = "外部存储 (Android)"),
            AppDataDirEntry("数据包 (Android/obb)", "/storage/emulated/0/Android/obb/$pkg", isRootPath = false, group = "外部存储 (Android)"),
            AppDataDirEntry("媒体目录 (Android/media)", "/storage/emulated/0/Android/media/$pkg", isRootPath = false, group = "外部存储 (Android)")
        )
    )
    if (app.apkPath.isNotBlank()) {
        val apkDir = app.apkPath.substringBeforeLast('/').ifBlank { app.apkPath }
        val isApkRoot = apkDir.startsWith("/data") || apkDir.startsWith("/system") || apkDir.startsWith("/vendor")
        list.add(
            AppDataDirEntry("安装包所在目录 (APK)", apkDir, isRootPath = isApkRoot, group = "安装包目录")
        )
    }
    return list
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppAndProcessScreen(
    viewModel: AdbViewModel,
    modifier: Modifier = Modifier,
    isGlassMode: Boolean = false,
    onOpenAppDirectory: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val selectedTabIndex by viewModel.appProcessSelectedTabIndex.collectAsState()
    val tabs = listOf("应用管理 (APK/APKS)", "进程管理 (Processes)")

    val apps by viewModel.installedApps.collectAsState()
    val processes by viewModel.runningProcesses.collectAsState()
    val isAppLoading by viewModel.isAppLoading.collectAsState()
    val appLoadingStatus by viewModel.appLoadingStatus.collectAsState()
    val appLoadingProgress by viewModel.appLoadingProgress.collectAsState()

    val localApps by viewModel.localInstalledApps.collectAsState()
    val isLocalAppsLoading by viewModel.isLocalAppsLoading.collectAsState()

    val searchQuery by viewModel.appSearchQuery.collectAsState()
    val showSystemApps by viewModel.appShowSystemApps.collectAsState()
    val showDisabledOnly by viewModel.appShowDisabledOnly.collectAsState()
    val processFilterMode by viewModel.processFilterMode.collectAsState()
    val iconCacheSizeBytes by AppIconCacheManager.cacheSizeBytes.collectAsState()
    val currentSessionId by viewModel.currentSessionId.collectAsState()
    val deviceKey = remember(currentSessionId) { viewModel.currentDeviceId.ifBlank { "default" } }
    var pendingConfirmAction by remember { mutableStateOf<ConfirmAction?>(null) }
    var pendingRootTripleConfirmProc by remember { mutableStateOf<RemoteProcessItem?>(null) }
    var showDiagnosisDialog by remember { mutableStateOf(false) }
    var showInstallChoiceSheet by remember { mutableStateOf(false) }
    var showLocalAppsDialog by remember { mutableStateOf(false) }
    var showLocalAppAnalysisScreen by remember { mutableStateOf(false) }
    var appToExport by remember { mutableStateOf<RemoteAppItem?>(null) }

    // App APK Export Launcher (CreateDocument)
    val exportApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri: Uri? ->
        val targetApp = appToExport
        if (uri != null && targetApp != null) {
            val fileName = "${targetApp.appName.ifBlank { targetApp.packageName }}_${targetApp.packageName}.apk"
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            viewModel.exportAppApk(context, targetApp, uri, fileName)
        }
        appToExport = null
    }

    // Deduplicated initial loading
    LaunchedEffect(Unit) {
        AppIconCacheManager.refreshCacheSize(context)
        if (apps.isEmpty() && !isAppLoading) {
            viewModel.refreshApps(force = false)
        }
    }

    LaunchedEffect(selectedTabIndex) {
        if (selectedTabIndex == 1 && processes.isEmpty()) {
            viewModel.refreshProcesses(force = false)
        }
    }

    // APK / APKS Installer Launcher
    val apkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = uri.lastPathSegment?.substringAfterLast("/") ?: "install.apk"
            viewModel.installRemoteApk(context, uri, fileName)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTabIndex) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = { viewModel.setAppProcessSelectedTabIndex(index) },
                        text = { Text(title, fontWeight = FontWeight.Bold) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Search Bar & Refresh
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.setAppSearchQuery(it) },
                    placeholder = { Text(if (selectedTabIndex == 0) "搜索应用包名或名称..." else "搜索应用名称/包名/PID...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(onClick = { showDiagnosisDialog = true }) {
                    Icon(Icons.Default.BugReport, contentDescription = "分析日志")
                }
                Spacer(modifier = Modifier.width(4.dp))
                IconButton(onClick = {
                    if (selectedTabIndex == 0) viewModel.refreshApps(force = true) else viewModel.refreshProcesses(force = true)
                }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (selectedTabIndex == 0) {
                // Apps Tab
                val filteredApps by remember(apps, searchQuery, showSystemApps, showDisabledOnly) {
                    derivedStateOf {
                        apps.filter { app ->
                            (showSystemApps || !app.isSystemApp) &&
                                    (!showDisabledOnly || app.isDisabled) &&
                                    (searchQuery.isBlank() ||
                                            app.packageName.contains(searchQuery, ignoreCase = true) ||
                                            app.appName.contains(searchQuery, ignoreCase = true) ||
                                            app.versionName.contains(searchQuery, ignoreCase = true) ||
                                            (app.versionCode > 0 && app.versionCode.toString().contains(searchQuery)))
                        }
                    }
                }
                val disabledInScopeCount by remember(apps, showSystemApps) {
                    derivedStateOf {
                        apps.count { (showSystemApps || !it.isSystemApp) && it.isDisabled }
                    }
                }

                if (isAppLoading) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = appLoadingStatus.ifEmpty { "正在加载应用解析中..." },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "${(appLoadingProgress * 100).toInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { appLoadingProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (disabledInScopeCount > 0) {
                                "共 ${filteredApps.size} 个应用 · 已停用 $disabledInScopeCount"
                            } else {
                                "共 ${filteredApps.size} 个应用"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FilledTonalButton(
                            onClick = {
                                showLocalAppAnalysisScreen = true
                                viewModel.runLocalAppAnalysis(context, force = false)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                Icons.Default.Analytics,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "远端应用分析",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = showSystemApps,
                            onClick = { viewModel.setAppShowSystemApps(!showSystemApps) },
                            label = { Text("显示系统应用") },
                            leadingIcon = if (showSystemApps) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null
                        )
                        FilterChip(
                            selected = showDisabledOnly,
                            onClick = { viewModel.setAppShowDisabledOnly(!showDisabledOnly) },
                            label = {
                                Text(
                                    if (disabledInScopeCount > 0) "仅看已停用 ($disabledInScopeCount)" else "仅看已停用"
                                )
                            },
                            leadingIcon = if (showDisabledOnly) {
                                { Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else null
                        )
                        AssistChip(
                            onClick = { viewModel.clearAppIconCache(context) },
                            label = {
                                val sizeStr = when {
                                    iconCacheSizeBytes >= 1024 * 1024 -> String.format("清除图标缓存 (%.1fMB)", iconCacheSizeBytes / (1024.0 * 1024.0))
                                    iconCacheSizeBytes >= 1024 -> "清除图标缓存 (${iconCacheSizeBytes / 1024}KB)"
                                    iconCacheSizeBytes > 0 -> "清除图标缓存 (1KB)"
                                    else -> "清除图标缓存"
                                }
                                Text(sizeStr)
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.DeleteSweep,
                                    contentDescription = "清除图标缓存",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }

                    val appsListState by viewModel.appsListState.collectAsState()
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        state = appsListState,
                        contentPadding = PaddingValues(bottom = if (isGlassMode) 100.dp else 24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                    items(
                        items = filteredApps,
                        key = { "app_${it.packageName}" },
                        contentType = { "app_item" }
                    ) { app ->
                        AppItemCard(
                            app = app,
                            deviceKey = deviceKey,
                            onLoadIcon = { targetApp ->
                                viewModel.loadRemoteAppIcon(context, deviceKey, targetApp)
                            },
                            onExport = {
                                appToExport = app
                                val safeName = "${app.appName.ifBlank { app.packageName }}_${app.packageName}.apk"
                                    .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                                exportApkLauncher.launch(safeName)
                            },
                            onLaunch = { viewModel.launchApp(app.packageName) },
                            onToggleEnabled = {
                                if (app.isDisabled) {
                                    viewModel.setAppEnabled(app.packageName, true)
                                } else {
                                    pendingConfirmAction = ConfirmAction.DisableApp(app)
                                }
                            },
                            onForceStop = { pendingConfirmAction = ConfirmAction.ForceStop(app) },
                            onUninstall = { pendingConfirmAction = ConfirmAction.Uninstall(app) },
                            onClearData = { pendingConfirmAction = ConfirmAction.ClearData(app) },
                            onOpenDataDirectory = onOpenAppDirectory
                        )
                    }
                }
            } else {
                // Processes Tab - Focusing on Running Apps
                val filteredProcesses by remember(processes, searchQuery, processFilterMode) {
                    derivedStateOf {
                        processes.filter { proc ->
                            val matchesSearch = if (searchQuery.isBlank()) true else {
                                proc.name.contains(searchQuery, ignoreCase = true) ||
                                        proc.cmdline.contains(searchQuery, ignoreCase = true) ||
                                        proc.fullCommandLine.contains(searchQuery, ignoreCase = true) ||
                                        proc.appTitle.contains(searchQuery, ignoreCase = true) ||
                                        proc.packageName.contains(searchQuery, ignoreCase = true) ||
                                        proc.user.contains(searchQuery, ignoreCase = true) ||
                                        proc.pid.toString().contains(searchQuery)
                            }
                            val matchesFilter = when (processFilterMode) {
                                0 -> proc.isUserApp
                                1 -> proc.isUserApp || proc.isSystemApp || proc.packageName.isNotEmpty()
                                else -> true
                            }
                            matchesSearch && matchesFilter
                        }
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = processFilterMode == 0,
                            onClick = { viewModel.setProcessFilterMode(0) },
                            label = { Text("运行中应用", fontSize = 12.sp) },
                            leadingIcon = if (processFilterMode == 0) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                            } else null
                        )
                        FilterChip(
                            selected = processFilterMode == 1,
                            onClick = { viewModel.setProcessFilterMode(1) },
                            label = { Text("包含系统应用", fontSize = 12.sp) },
                            leadingIcon = if (processFilterMode == 1) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                            } else null
                        )
                        FilterChip(
                            selected = processFilterMode == 2,
                            onClick = { viewModel.setProcessFilterMode(2) },
                            label = { Text("全部进程", fontSize = 12.sp) },
                            leadingIcon = if (processFilterMode == 2) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                            } else null
                        )
                    }

                    Text(
                        text = "共 ${filteredProcesses.size} 个运行中${if (processFilterMode == 0) "应用" else "进程"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }

                if (filteredProcesses.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (processFilterMode == 0) "未发现运行中的第三方应用" else "无匹配进程",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    val processListState by viewModel.processListState.collectAsState()
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        state = processListState,
                        contentPadding = PaddingValues(bottom = if (isGlassMode) 100.dp else 24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = filteredProcesses,
                            key = { "proc_${it.pid}_${it.packageName}_${it.name}" },
                            contentType = { "proc_item" }
                        ) { proc ->
                            ProcessItemCard(
                                proc = proc,
                                onKill = { pendingConfirmAction = ConfirmAction.KillProcess(proc) }
                            )
                        }
                    }
                }
            }
        }

        // Install APK / APKS Floating Button
        if (selectedTabIndex == 0) {
            FloatingActionButton(
                onClick = { showInstallChoiceSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 24.dp, bottom = if (isGlassMode) 96.dp else 24.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Upload, contentDescription = "Install APK")
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("安装应用", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Install Choice Sheet (Choose between Local file or Host App)
        if (showInstallChoiceSheet) {
            val sheetState = rememberModalBottomSheetState()
            ModalBottomSheet(
                onDismissRequest = { showInstallChoiceSheet = false },
                sheetState = sheetState
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                ) {
                    Text(
                        text = "安装应用到对端设备",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    Card(
                        onClick = {
                            showInstallChoiceSheet = false
                            apkPickerLauncher.launch("*/*")
                        },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                shape = CircleShape,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.FileOpen,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "从本地文件选择安装包",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    text = "选择设备存储中的 .apk 或 .apks 文件进行安装",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Card(
                        onClick = {
                            showInstallChoiceSheet = false
                            showLocalAppsDialog = true
                            viewModel.loadLocalApps(context, force = false)
                        },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = CircleShape,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.PhoneAndroid,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "从本机提取已安装应用",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(4.dp)
                                    ) {
                                        Text(
                                            text = "推荐",
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "直接选择控制端本手机上的应用，一键提取并安装到被控端",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Card(
                        onClick = {
                            showInstallChoiceSheet = false
                            showLocalAppAnalysisScreen = true
                            viewModel.runLocalAppAnalysis(context, force = false)
                        },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondary,
                                shape = CircleShape,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.Analytics,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondary
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "远端第三方应用分析报告",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    text = "全面深度分析被控端手机 Target API、Min API 兼容性、64位架构及敏感权限画像",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }

        // Local Apps Selection Dialog
        if (showLocalAppsDialog) {
            LocalAppsInstallDialog(
                localApps = localApps,
                isLoading = isLocalAppsLoading,
                onRefresh = { viewModel.loadLocalApps(context, force = true) },
                onSelectApp = { app ->
                    showLocalAppsDialog = false
                    viewModel.installLocalAppToRemote(app)
                },
                onDismiss = { showLocalAppsDialog = false }
            )
        }

        // Local App In-Depth Analysis Full Screen Dialog
        if (showLocalAppAnalysisScreen) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { showLocalAppAnalysisScreen = false },
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
            ) {
                LocalAppAnalysisScreen(
                    viewModel = viewModel,
                    onDismiss = { showLocalAppAnalysisScreen = false }
                )
            }
        }

        // Confirmation Dialog
        pendingConfirmAction?.let { action ->
            val title: String
            val text: String
            val confirmLabel: String
            val onConfirm: () -> Unit

            when (action) {
                is ConfirmAction.ForceStop -> {
                    title = "确认强行停止应用"
                    text = "确定要强制停止应用「${action.app.appName}」(${action.app.packageName}) 吗？"
                    confirmLabel = "强行停止"
                    onConfirm = { viewModel.forceStopApp(action.app.packageName) }
                }
                is ConfirmAction.DisableApp -> {
                    title = "确认停用应用"
                    text = buildString {
                        append("确定要停用应用「${action.app.appName}」(${action.app.packageName}) 吗？\n\n停用后该应用将冻结并从桌面隐藏，无法在后台自启；您随时可以在应用列表中点击“启用应用”恢复。")
                        if (action.app.isSystemApp) {
                            append("\n\n⚠️ 注意：该应用为系统应用，停用核心系统组件可能导致部分系统功能异常。")
                        }
                    }
                    confirmLabel = "确认停用"
                    onConfirm = { viewModel.setAppEnabled(action.app.packageName, false) }
                }
                is ConfirmAction.ClearData -> {
                    title = "确认清除应用数据"
                    text = "确定要清除应用「${action.app.appName}」的所有数据与缓存吗？此操作无法撤销！"
                    confirmLabel = "清除数据"
                    onConfirm = { viewModel.clearAppData(action.app.packageName) }
                }
                is ConfirmAction.Uninstall -> {
                    title = "确认卸载应用"
                    text = "确定要从被控端设备卸载应用「${action.app.appName}」(${action.app.packageName}) 吗？"
                    confirmLabel = "卸载"
                    onConfirm = { viewModel.uninstallApp(action.app.packageName) }
                }
                is ConfirmAction.KillProcess -> {
                    val displayName = when {
                        action.proc.appTitle.isNotBlank() -> action.proc.appTitle
                        action.proc.fullCommandLine.isNotBlank() -> action.proc.fullCommandLine
                        else -> action.proc.name
                    }
                    if (action.proc.isRootUser) {
                        title = "二次确认：终止 ROOT 特权进程警告"
                        text = "⚠️ 检测到该进程以【ROOT (超级用户)】权限运行：\n\n" +
                                "• 进程指令: $displayName\n" +
                                "• 进程 PID: ${action.proc.pid}\n" +
                                "• 运行用户: ${action.proc.user} (UID: 0)\n\n" +
                                "该进程属于系统底层核心特权进程。随意杀死 ROOT 进程极易引起系统冻结、图形界面软重启 (Soft Reboot) 或整机异常崩溃！\n\n" +
                                "由于此操作极度危险，系统将开启「三次确认」安全流程。是否继续？"
                        confirmLabel = "下一步：进入三次确认"
                        onConfirm = {
                            pendingRootTripleConfirmProc = action.proc
                        }
                    } else {
                        title = if (action.proc.isUserApp || action.proc.packageName.isNotEmpty()) "确认停止运行中应用" else "确认结束系统进程"
                        text = if (action.proc.isUserApp || action.proc.packageName.isNotEmpty()) {
                            "确定要强行停止并杀死应用「$displayName」(${action.proc.packageName.ifEmpty { action.proc.name }}) 吗？\n\n该操作将终止被控端该应用的所有前后台活动与服务。"
                        } else {
                            "确定要结束底层系统进程「$displayName」(PID: ${action.proc.pid}) 吗？"
                        }
                        confirmLabel = if (action.proc.isUserApp || action.proc.packageName.isNotEmpty()) "停止应用" else "结束进程"
                        onConfirm = { viewModel.killProcess(action.proc) }
                    }
                }
            }

            AlertDialog(
                onDismissRequest = { pendingConfirmAction = null },
                title = { Text(title) },
                text = { Text(text) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onConfirm()
                            pendingConfirmAction = null
                        }
                    ) {
                        Text(confirmLabel, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingConfirmAction = null }) {
                        Text("取消")
                    }
                }
            )
        }

        // Root Process Triple Confirmation Dialog (三次确认高危终极授权)
        pendingRootTripleConfirmProc?.let { proc ->
            val displayName = when {
                proc.appTitle.isNotBlank() -> proc.appTitle
                proc.fullCommandLine.isNotBlank() -> proc.fullCommandLine
                else -> proc.name
            }
            AlertDialog(
                onDismissRequest = { pendingRootTripleConfirmProc = null },
                icon = {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(36.dp)
                    )
                },
                title = {
                    Text(
                        text = "三次确认：高危 ROOT 进程终止授权",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "终极危险警告：这是终止特权进程的最后一道确认！",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "• 目标进程: $displayName",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "• 进程 PID: ${proc.pid}",
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = "• 运行用户: ${proc.user} (UID: 0 / ROOT)",
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Text(
                                    text = "• 终止指令: su -c kill -9 ${proc.pid}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            text = "⚠️ 强行杀死 ROOT 权限进程可能导致被控端系统立即发生软重启、图形界面黑屏或核心功能失效。您确定要立即使用 ROOT 权限强制杀死该进程吗？",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 16.sp
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.killProcess(proc)
                            pendingRootTripleConfirmProc = null
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text("强制使用 ROOT 杀死", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { pendingRootTripleConfirmProc = null }
                    ) {
                        Text("取消操作 (推荐)")
                    }
                }
            )
        }

        // Diagnosis Logs Dialog
        if (showDiagnosisDialog) {
            val diagnosisLogs by viewModel.appDiagnosisLogs.collectAsState()
            val clipboardManager = LocalClipboardManager.current

            AlertDialog(
                onDismissRequest = { showDiagnosisDialog = false },
                title = { Text("应用解析与执行诊断日志", fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(320.dp)
                        ) {
                            val scrollState = rememberScrollState()
                            Text(
                                text = diagnosisLogs,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp)
                                    .verticalScroll(scrollState)
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        clipboardManager.setText(AnnotatedString(diagnosisLogs))
                    }) {
                        Text("复制日志")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDiagnosisDialog = false }) {
                        Text("关闭")
                    }
                }
            )
        }
    }
}

@Composable
fun LocalAppsInstallDialog(
    localApps: List<LocalAppItem>,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onSelectApp: (LocalAppItem) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableIntStateOf(0) } // 0: 全部, 1: 单 APK (推荐), 2: 组合包 (Split)
    var showSystemApps by remember { mutableStateOf(false) }
    var pendingSplitConfirmApp by remember { mutableStateOf<LocalAppItem?>(null) }

    val filteredList by remember(localApps, searchQuery, filterMode, showSystemApps) {
        derivedStateOf {
            localApps.filter { app ->
                (showSystemApps || !app.isSystemApp) &&
                        (when (filterMode) {
                            1 -> app.isSingleApk
                            2 -> !app.isSingleApk
                            else -> true
                        }) &&
                        (searchQuery.isBlank() ||
                                app.appName.contains(searchQuery, ignoreCase = true) ||
                                app.packageName.contains(searchQuery, ignoreCase = true))
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "选择本机已安装应用",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "提取控制端 APK 安装到被控端设备",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新本机应用")
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "关闭")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Search Bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索本机应用名称或包名...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "清空")
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Filter Tabs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = filterMode == 0,
                        onClick = { filterMode = 0 },
                        label = { Text("全部 (${localApps.size})") }
                    )
                    val singleCount = localApps.count { it.isSingleApk }
                    FilterChip(
                        selected = filterMode == 1,
                        onClick = { filterMode = 1 },
                        label = { Text("单 APK ($singleCount)") },
                        leadingIcon = if (filterMode == 1) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null
                    )
                    val splitCount = localApps.count { !it.isSingleApk }
                    FilterChip(
                        selected = filterMode == 2,
                        onClick = { filterMode = 2 },
                        label = { Text("组合包 ($splitCount)") },
                        leadingIcon = if (filterMode == 2) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("正在检索并解析本机应用列表...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else if (filteredList.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "未找到符合条件的应用",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = filteredList,
                            key = { "local_${it.packageName}" },
                            contentType = { if (it.isSingleApk) "single" else "split" }
                        ) { app ->
                            LocalAppItemCard(
                                app = app,
                                onInstall = {
                                    if (app.isSingleApk) {
                                        onSelectApp(app)
                                    } else {
                                        pendingSplitConfirmApp = app
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    // Split APK confirmation dialog
    pendingSplitConfirmApp?.let { app ->
        AlertDialog(
            onDismissRequest = { pendingSplitConfirmApp = null },
            icon = { Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("组合包 (Split APKs) 安装说明") },
            text = {
                Column {
                    Text(
                        text = "「${app.appName}」在控制端包含 ${app.splitSourceDirs.size + 1} 个分片 APK (App Bundle)。",
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "本工具将同时提取并向被控端推送所有分片进行组合安装。\n\n⚠️ 注意：分片安装包通常绑定了当前手机的 CPU 架构 (ABI) 及屏幕参数。若被控端硬件规格与控制端不同，安装可能会被对端系统拦截。建议优先使用『单 APK』或完整通用安装包。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val target = pendingSplitConfirmApp
                    pendingSplitConfirmApp = null
                    if (target != null) {
                        onSelectApp(target)
                    }
                }) {
                    Text("继续提取安装")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSplitConfirmApp = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
fun LocalAppItemCard(
    app: LocalAppItem,
    onInstall: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // App Icon with LRU Memory Cache
            val imageBitmap = remember(app.packageName) {
                localAppIconCache.get(app.packageName) ?: app.icon?.let { drawable ->
                    try {
                        val bmp = if (drawable is BitmapDrawable && drawable.bitmap != null) {
                            drawable.bitmap.asImageBitmap()
                        } else {
                            val w = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 96
                            val h = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 96
                            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            val c = Canvas(b)
                            drawable.setBounds(0, 0, c.width, c.height)
                            drawable.draw(c)
                            b.asImageBitmap()
                        }
                        if (bmp != null) localAppIconCache.put(app.packageName, bmp)
                        bmp
                    } catch (_: Exception) {
                        null
                    }
                }
            }

            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = app.appName,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Android, contentDescription = app.appName, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // App Details
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = app.appName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    if (app.isSingleApk) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "单 APK",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = "组合包 (${app.splitSourceDirs.size + 1}分片)",
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                val sizeMb = String.format("%.1f MB", app.totalSizeBytes / (1024.0 * 1024.0))
                val verStr = if (app.versionName.isNotEmpty()) "v${app.versionName}" else ""
                Text(
                    text = "${app.packageName} • $verStr $sizeMb",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            FilledTonalButton(
                onClick = onInstall,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("提取安装", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun AppItemCard(
    app: RemoteAppItem,
    deviceKey: String,
    onLoadIcon: suspend (RemoteAppItem) -> androidx.compose.ui.graphics.ImageBitmap?,
    onExport: () -> Unit,
    onLaunch: () -> Unit,
    onToggleEnabled: () -> Unit,
    onForceStop: () -> Unit,
    onUninstall: () -> Unit,
    onClearData: () -> Unit,
    onOpenDataDirectory: (String) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    var showDataDirSubmenu by remember { mutableStateOf(false) }
    val iconCacheVersion by AppIconCacheManager.cacheVersion.collectAsState()
    var remoteAppIcon by remember(deviceKey, app.packageName, iconCacheVersion) {
        mutableStateOf(AppIconCacheManager.getCachedMemory(deviceKey, app.packageName))
    }

    LaunchedEffect(deviceKey, app.packageName, app.hasIcon, iconCacheVersion) {
        if (remoteAppIcon == null) {
            remoteAppIcon = onLoadIcon(app)
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (app.isDisabled) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = if (app.isDisabled) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f))
        } else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val loadedIcon = remoteAppIcon
            if (loadedIcon != null) {
                Image(
                    bitmap = loadedIcon,
                    contentDescription = app.appName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .alpha(if (app.isDisabled) 0.55f else 1f)
                )
            } else {
                Surface(
                    color = when {
                        app.isDisabled -> MaterialTheme.colorScheme.surfaceVariant
                        app.isSystemApp -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f)
                        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .size(42.dp)
                        .alpha(if (app.isDisabled) 0.65f else 1f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (app.isSystemApp) Icons.Default.PhoneAndroid else Icons.Default.Android,
                            contentDescription = "App",
                            tint = when {
                                app.isDisabled -> MaterialTheme.colorScheme.onSurfaceVariant
                                app.isSystemApp -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = app.appName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = if (app.isDisabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.isDisabled) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Block,
                                    contentDescription = "已停用",
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(10.dp)
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = "已停用",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    if (app.isSystemApp) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = "系统",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = app.packageName,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (app.versionName.isNotBlank() || app.versionCode > 0L) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (app.versionName.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                            ) {
                                Text(
                                    text = "v${app.versionName}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    maxLines = 1
                                )
                            }
                        }
                        if (app.versionCode > 0L) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = "(${app.versionCode})",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box {
                IconButton(
                    onClick = {
                        showDataDirSubmenu = false
                        showMenu = true
                    },
                    modifier = Modifier.testTag("app_more_button_${app.packageName}")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "更多操作",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = {
                        showMenu = false
                        showDataDirSubmenu = false
                    },
                    modifier = if (showDataDirSubmenu) {
                        Modifier
                            .widthIn(min = 248.dp, max = 320.dp)
                            .heightIn(max = 440.dp)
                    } else {
                        Modifier
                    }
                ) {
                    if (!showDataDirSubmenu) {
                        DropdownMenuItem(
                            text = { Text("导出 APK (下载)") },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMenu = false
                                onExport()
                            }
                        )
                        if (!app.isDisabled) {
                            DropdownMenuItem(
                                text = { Text("启动应用") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    onLaunch()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("数据目录") },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = "进入子菜单",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showDataDirSubmenu = true
                            },
                            modifier = Modifier.testTag("app_menu_data_dir_${app.packageName}")
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (app.isDisabled) "启用应用" else "停用应用",
                                    color = if (app.isDisabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Medium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (app.isDisabled) Icons.Default.CheckCircle else Icons.Default.Block,
                                    contentDescription = null,
                                    tint = if (app.isDisabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMenu = false
                                onToggleEnabled()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("强制停止") },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Stop,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMenu = false
                                onForceStop()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("清除数据") },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.CleanHands,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMenu = false
                                onClearData()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "卸载应用",
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMenu = false
                                onUninstall()
                            }
                        )
                    } else {
                        val entries = remember(app.packageName, app.apkPath, app.isSystemApp) {
                            buildAppDataDirEntries(app)
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "返回上级菜单",
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "返回",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = { showDataDirSubmenu = false },
                            modifier = Modifier.testTag("app_menu_data_dir_back_${app.packageName}")
                        )
                        HorizontalDivider()

                        var lastGroup: String? = null
                        entries.forEach { entry ->
                            if (lastGroup != entry.group) {
                                if (lastGroup != null) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 2.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    )
                                }
                                Text(
                                    text = entry.group,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                                lastGroup = entry.group
                            }

                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = entry.label,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (entry.isRootPath) {
                                                Surface(
                                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                                    shape = RoundedCornerShape(4.dp)
                                                ) {
                                                    Text(
                                                        text = "Root",
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = entry.path,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                },
                                leadingIcon = {
                                    val dirIcon = when {
                                        entry.path.contains("/databases") -> Icons.Default.Storage
                                        entry.path.startsWith("/storage") -> Icons.Default.SdCard
                                        entry.group == "安装包目录" -> Icons.Default.Android
                                        else -> Icons.Default.Folder
                                    }
                                    Icon(
                                        imageVector = dirIcon,
                                        contentDescription = null,
                                        tint = if (entry.isRootPath) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    showDataDirSubmenu = false
                                    onOpenDataDirectory(entry.path)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ProcessItemCard(
    proc: RemoteProcessItem,
    onKill: () -> Unit
) {
    // For app processes, show user friendly app name if available; for binaries/scripts, show executable/full command
    val isApp = proc.isUserApp || proc.packageName.isNotEmpty()
    val displayName = when {
        proc.appTitle.isNotBlank() -> proc.appTitle
        proc.fullCommandLine.isNotBlank() -> proc.fullCommandLine
        else -> proc.name
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // Top Row: Icon + Title & Identifier Column + Action Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Icon
                Surface(
                    color = if (proc.isUserApp) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = CircleShape,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isApp) Icons.Default.Android else Icons.Default.Memory,
                            contentDescription = null,
                            tint = if (proc.isUserApp) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                // Title & Subtitle Info Column
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    // Row 1: App Title & Type Tag
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = displayName,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        if (proc.isRootUser) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "ROOT",
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        } else if (proc.isUserApp) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "用户应用",
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        } else if (proc.isSystemApp) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "系统应用",
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }

                    // Row 2: Secondary detail line:
                    // For apps: package name (+ command/proc name if different)
                    // For shell/binaries: if displayName is fullCommandLine, show executable binary / package; otherwise show full commandline
                    val subtitleText = when {
                        proc.packageName.isNotEmpty() && proc.packageName != displayName -> {
                            if (proc.name.isNotEmpty() && proc.name != displayName && proc.name != proc.packageName) {
                                "${proc.packageName} (${proc.name})"
                            } else {
                                proc.packageName
                            }
                        }
                        proc.fullCommandLine.isNotEmpty() && proc.fullCommandLine != displayName -> {
                            proc.fullCommandLine
                        }
                        proc.name.isNotEmpty() && proc.name != displayName -> {
                            proc.name
                        }
                        else -> ""
                    }

                    if (subtitleText.isNotEmpty()) {
                        Text(
                            text = subtitleText,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Action Button: Right aligned
                OutlinedButton(
                    onClick = onKill,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    border = BorderStroke(
                        if (proc.isRootUser) 1.5.dp else 1.dp,
                        if (proc.isRootUser) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Icon(
                        Icons.Default.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = if (proc.isRootUser) "ROOT终止" else if (isApp) "停止" else "结束",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1
                    )
                }
            }

            // Spacing between Header and Metrics Bar
            Spacer(modifier = Modifier.height(6.dp))

            // Bottom Row: Metrics Bar (PID, User, Memory, CPU)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 48.dp)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // PID Badge
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = "PID: ${proc.pid}",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }

                // User Badge
                if (proc.user.isNotEmpty()) {
                    Surface(
                        color = if (proc.isRootUser) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                        },
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = if (proc.isRootUser) "用户: root" else "用户: ${proc.user}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (proc.isRootUser) FontWeight.Bold else FontWeight.Medium,
                            color = if (proc.isRootUser) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }

                // Memory Badge
                if (proc.memUsage.isNotEmpty() && proc.memUsage != "0") {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "内存: ${proc.memUsage}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }

                // CPU Badge (if available)
                if (proc.cpuUsage.isNotEmpty() && proc.cpuUsage != "0%" && proc.cpuUsage != "0.0%") {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "CPU: ${proc.cpuUsage}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}
