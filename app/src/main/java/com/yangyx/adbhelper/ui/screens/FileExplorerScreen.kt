package com.yangyx.adbhelper.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yangyx.adbhelper.adb.RemoteFileItem
import com.yangyx.adbhelper.ui.AdbViewModel
import com.yangyx.adbhelper.ui.components.ImageViewerDialog
import com.yangyx.adbhelper.ui.components.SqliteViewerDialog
import com.yangyx.adbhelper.ui.components.TextEditorDialog
import com.yangyx.adbhelper.ui.components.isDatabaseFile
import com.yangyx.adbhelper.ui.components.isImageFile
import com.yangyx.adbhelper.ui.components.isTextFile

private fun isHighRiskSystemDir(path: String): Boolean {
    val clean = path.trim().removeSuffix("/")
    return clean.isEmpty() || clean == "/" || clean == "/data" || clean.startsWith("/data/") ||
            clean == "/system" || clean.startsWith("/system/") ||
            clean == "/vendor" || clean.startsWith("/vendor/") ||
            clean == "/root" || clean.startsWith("/root/") ||
            clean == "/etc" || clean.startsWith("/etc/") ||
            clean == "/sbin" || clean.startsWith("/sbin/") ||
            clean == "/apex" || clean.startsWith("/apex/")
}

enum class FileSortField(val label: String) {
    NAME("文件名"),
    SIZE("大小"),
    TIME("创建/修改时间")
}

enum class FileSortOrder(val isAscending: Boolean, val label: String) {
    ASCENDING(true, "正向"),
    DESCENDING(false, "逆向")
}

@Composable
fun FileExplorerScreen(
    viewModel: AdbViewModel,
    modifier: Modifier = Modifier,
    isGlassMode: Boolean = false
) {
    val context = LocalContext.current
    val currentPath by viewModel.currentRemotePath.collectAsState()
    val remoteFiles by viewModel.remoteFiles.collectAsState()
    val isLoading by viewModel.isFileLoading.collectAsState()
    val clipboard by viewModel.fileClipboard.collectAsState()

    var sortField by remember { mutableStateOf(FileSortField.NAME) }
    var sortOrder by remember { mutableStateOf(FileSortOrder.ASCENDING) }
    var showSortMenu by remember { mutableStateOf(false) }

    val sortedFiles by remember(remoteFiles, sortField, sortOrder) {
        derivedStateOf {
            remoteFiles.sortedWith { a, b ->
                if (a.isDirectory != b.isDirectory) {
                    if (a.isDirectory) -1 else 1
                } else {
                    val comp = when (sortField) {
                        FileSortField.NAME -> a.name.compareTo(b.name, ignoreCase = true)
                        FileSortField.SIZE -> a.size.compareTo(b.size)
                        FileSortField.TIME -> a.lastModified.compareTo(b.lastModified)
                    }
                    if (sortOrder.isAscending) comp else -comp
                }
            }
        }
    }

    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    var fileToDelete by remember { mutableStateOf<RemoteFileItem?>(null) }
    var fileToRename by remember { mutableStateOf<RemoteFileItem?>(null) }
    var renameNewName by remember { mutableStateOf("") }
    var fileToDownload by remember { mutableStateOf<RemoteFileItem?>(null) }
    var fileToEdit by remember { mutableStateOf<RemoteFileItem?>(null) }
    var fileToViewImage by remember { mutableStateOf<RemoteFileItem?>(null) }
    var fileToViewDatabase by remember { mutableStateOf<RemoteFileItem?>(null) }
    var fileToPromptOpen by remember { mutableStateOf<RemoteFileItem?>(null) }

    var pendingRiskPath by remember { mutableStateOf<String?>(null) }
    var hasConfirmedRootRiskNotice by remember { mutableStateOf(false) }

    fun requestNavigate(targetPath: String) {
        if (isHighRiskSystemDir(targetPath) && !hasConfirmedRootRiskNotice) {
            pendingRiskPath = targetPath
        } else {
            viewModel.navigateToPath(targetPath)
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = uri.lastPathSegment?.substringAfterLast("/") ?: "uploaded_file.bin"
            viewModel.uploadFile(context, uri, fileName)
        }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val targetFile = fileToDownload
        if (uri != null && targetFile != null) {
            viewModel.downloadRemoteFile(context, targetFile.path, uri, targetFile.name, targetFile.size)
        }
        fileToDownload = null
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Path Breadcrumb Navigation Header
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (currentPath != "/" && currentPath.contains("/")) {
                                val parent = currentPath.substringBeforeLast("/").ifEmpty { "/" }
                                requestNavigate(parent)
                            }
                        }
                    ) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Parent Directory")
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isHighRiskSystemDir(currentPath)) {
                                Surface(
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier.padding(end = 6.dp)
                                ) {
                                    Text(
                                        text = "Root目录",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = currentPath,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(onClick = { viewModel.refreshFiles() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Quick Path Shortcuts
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = currentPath == "/sdcard",
                    onClick = { requestNavigate("/sdcard") },
                    leadingIcon = { Icon(Icons.Default.SdCard, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("内部存储", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = currentPath == "/sdcard/Download",
                    onClick = { requestNavigate("/sdcard/Download") },
                    leadingIcon = { Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("下载目录", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = currentPath == "/sdcard/DCIM/Camera",
                    onClick = { requestNavigate("/sdcard/DCIM/Camera") },
                    leadingIcon = { Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("相机相册", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = currentPath == "/data" || currentPath.startsWith("/data/"),
                    onClick = { requestNavigate("/data") },
                    leadingIcon = { Icon(Icons.Default.FolderSpecial, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp)) },
                    label = { Text("应用数据 (Root)", fontSize = 12.sp, color = if (currentPath.startsWith("/data")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
                )
                FilterChip(
                    selected = currentPath == "/",
                    onClick = { requestNavigate("/") },
                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp)) },
                    label = { Text("根目录 / (Root)", fontSize = 12.sp, color = if (currentPath == "/") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
                )
                FilterChip(
                    selected = currentPath == "/system" || currentPath.startsWith("/system/"),
                    onClick = { requestNavigate("/system") },
                    leadingIcon = { Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("系统核心", fontSize = 12.sp) }
                )
            }

            // Status Bar, Sort Selector & File Actions (New Folder / Upload)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "共 ${sortedFiles.size} 项",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    Box {
                        Surface(
                            onClick = { showSortMenu = true },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.testTag("file_sort_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Sort,
                                    contentDescription = "排序方式",
                                    modifier = Modifier.size(13.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                val sortText = when (sortField) {
                                    FileSortField.NAME -> if (sortOrder == FileSortOrder.ASCENDING) "名称 A→Z" else "名称 Z→A"
                                    FileSortField.SIZE -> if (sortOrder == FileSortOrder.ASCENDING) "大小 ↑" else "大小 ↓"
                                    FileSortField.TIME -> if (sortOrder == FileSortOrder.ASCENDING) "时间 ↑" else "时间 ↓"
                                }
                                Text(
                                    text = sortText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "按文件名: A → Z (正向)",
                                    fontWeight = if (sortField == FileSortField.NAME && sortOrder == FileSortOrder.ASCENDING) FontWeight.Bold else FontWeight.Normal,
                                    color = if (sortField == FileSortField.NAME && sortOrder == FileSortOrder.ASCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.ArrowUpward,
                                    contentDescription = null,
                                    tint = if (sortField == FileSortField.NAME && sortOrder == FileSortOrder.ASCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                sortField = FileSortField.NAME
                                sortOrder = FileSortOrder.ASCENDING
                                showSortMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "按文件名: Z → A (逆向)",
                                    fontWeight = if (sortField == FileSortField.NAME && sortOrder == FileSortOrder.DESCENDING) FontWeight.Bold else FontWeight.Normal,
                                    color = if (sortField == FileSortField.NAME && sortOrder == FileSortOrder.DESCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.ArrowDownward,
                                    contentDescription = null,
                                    tint = if (sortField == FileSortField.NAME && sortOrder == FileSortOrder.DESCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                sortField = FileSortField.NAME
                                sortOrder = FileSortOrder.DESCENDING
                                showSortMenu = false
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "按文件大小: 从小到大 (正向)",
                                    fontWeight = if (sortField == FileSortField.SIZE && sortOrder == FileSortOrder.ASCENDING) FontWeight.Bold else FontWeight.Normal,
                                    color = if (sortField == FileSortField.SIZE && sortOrder == FileSortOrder.ASCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.ArrowUpward,
                                    contentDescription = null,
                                    tint = if (sortField == FileSortField.SIZE && sortOrder == FileSortOrder.ASCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                sortField = FileSortField.SIZE
                                sortOrder = FileSortOrder.ASCENDING
                                showSortMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "按文件大小: 从大到小 (逆向)",
                                    fontWeight = if (sortField == FileSortField.SIZE && sortOrder == FileSortOrder.DESCENDING) FontWeight.Bold else FontWeight.Normal,
                                    color = if (sortField == FileSortField.SIZE && sortOrder == FileSortOrder.DESCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.ArrowDownward,
                                    contentDescription = null,
                                    tint = if (sortField == FileSortField.SIZE && sortOrder == FileSortOrder.DESCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                sortField = FileSortField.SIZE
                                sortOrder = FileSortOrder.DESCENDING
                                showSortMenu = false
                            }
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "按创建/修改时间: 从早到晚 (正向)",
                                    fontWeight = if (sortField == FileSortField.TIME && sortOrder == FileSortOrder.ASCENDING) FontWeight.Bold else FontWeight.Normal,
                                    color = if (sortField == FileSortField.TIME && sortOrder == FileSortOrder.ASCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = if (sortField == FileSortField.TIME && sortOrder == FileSortOrder.ASCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                sortField = FileSortField.TIME
                                sortOrder = FileSortOrder.ASCENDING
                                showSortMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "按创建/修改时间: 最新在前 (逆向)",
                                    fontWeight = if (sortField == FileSortField.TIME && sortOrder == FileSortOrder.DESCENDING) FontWeight.Bold else FontWeight.Normal,
                                    color = if (sortField == FileSortField.TIME && sortOrder == FileSortOrder.DESCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = if (sortField == FileSortField.TIME && sortOrder == FileSortOrder.DESCENDING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            onClick = {
                                sortField = FileSortField.TIME
                                sortOrder = FileSortOrder.DESCENDING
                                showSortMenu = false
                            }
                        )
                    }
                }
                }

                Spacer(modifier = Modifier.width(6.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = { showCreateFolderDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .testTag("file_new_folder_button")
                    ) {
                        Icon(
                            Icons.Default.CreateNewFolder,
                            contentDescription = "新建文件夹",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("新建", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }

                    Button(
                        onClick = { filePickerLauncher.launch("*/*") },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .testTag("file_upload_button")
                    ) {
                        Icon(
                            Icons.Default.UploadFile,
                            contentDescription = "上传文件",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("上传", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Clipboard Action Banner (if active)
            if (clipboard != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (clipboard?.isCut == true) Icons.Default.ContentCut else Icons.Default.ContentCopy,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${if (clipboard?.isCut == true) "剪切" else "复制"}: ${clipboard?.file?.name}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { viewModel.pasteFileClipboard() },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("粘贴到此处", fontSize = 12.sp)
                        }
                        IconButton(
                            onClick = { viewModel.clearFileClipboard() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", modifier = Modifier.size(18.dp))
                        }
                    }
                }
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
                        Text("正在以特权模式扫描/加载文件...", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    }
                }
            } else if (remoteFiles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = if (isHighRiskSystemDir(currentPath)) Icons.Default.Lock else Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (isHighRiskSystemDir(currentPath)) "当前系统目录为空或需要被控端授予 Root (su) 权限" else "当前目录为空",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = if (isGlassMode) 104.dp else 24.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        items = sortedFiles,
                        key = { "${if (it.isDirectory) "d" else "f"}_${it.path}" },
                        contentType = { if (it.isDirectory) "dir" else "file" }
                    ) { file ->
                        FileItemRow(
                            file = file,
                            onClick = {
                                if (file.isDirectory) {
                                    requestNavigate(file.path)
                                } else if (isImageFile(file.name, file.isDirectory)) {
                                    fileToViewImage = file
                                } else if (isDatabaseFile(file.name, file.isDirectory, file.path)) {
                                    fileToViewDatabase = file
                                } else if (isTextFile(file.name, file.size, file.isDirectory)) {
                                    fileToEdit = file
                                } else {
                                    fileToPromptOpen = file
                                }
                            },
                            onOpenImageViewer = {
                                fileToViewImage = file
                            },
                            onOpenDatabaseViewer = {
                                fileToViewDatabase = file
                            },
                            onOpenTextEditor = {
                                fileToEdit = file
                            },
                            onDownload = {
                                fileToDownload = file
                                saveFileLauncher.launch(file.name)
                            },
                            onRename = {
                                fileToRename = file
                                renameNewName = file.name
                            },
                            onCopy = {
                                viewModel.setFileClipboard(file, isCut = false)
                            },
                            onCut = {
                                viewModel.setFileClipboard(file, isCut = true)
                            },
                            onDelete = {
                                fileToDelete = file
                            }
                        )
                    }
                }
            }
        }

        // High Risk Root System Directory Warning Dialog
        pendingRiskPath?.let { targetPath ->
            AlertDialog(
                onDismissRequest = { pendingRiskPath = null },
                icon = {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(36.dp)
                    )
                },
                title = {
                    Text("高危系统受限目录访问提示", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                },
                text = {
                    Column {
                        Text(
                            text = "您正在尝试切换到系统核心受限目录：",
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = targetPath,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "• 权限说明：此类目录（如 /、/data、/system 等）属于 Android 底层核心与应用私有数据区，需要被控端已获得 Root 权限 (su) 并通过授权。\n• 高危警告：系统目录中的文件对系统正常运转至关重要，重命名、覆盖或误删可能导致应用闪退、无法使用甚至设备变砖，请务必谨慎操作！",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            hasConfirmedRootRiskNotice = true
                            val path = pendingRiskPath
                            pendingRiskPath = null
                            if (path != null) {
                                viewModel.navigateToPath(path)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("以 Root 权限读取", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { pendingRiskPath = null }) {
                        Text("取消返回")
                    }
                }
            )
        }

        // Create Folder Dialog
        if (showCreateFolderDialog) {
            AlertDialog(
                onDismissRequest = { showCreateFolderDialog = false },
                title = { Text("新建文件夹") },
                text = {
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text("文件夹名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (newFolderName.isNotBlank()) {
                            viewModel.createRemoteFolder(newFolderName)
                            newFolderName = ""
                        }
                        showCreateFolderDialog = false
                    }) {
                        Text("创建")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showCreateFolderDialog = false }) {
                        Text("取消")
                    }
                }
            )
        }

        // Delete Confirmation Dialog
        fileToDelete?.let { target ->
            AlertDialog(
                onDismissRequest = { fileToDelete = null },
                title = { Text("确认删除") },
                text = {
                    Text(
                        text = "确定要删除 ${if (target.isDirectory) "文件夹" else "文件"}【${target.name}】吗？\n\n此操作不可撤销，请谨慎操作。",
                        fontSize = 14.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.deleteRemotePath(target.path)
                            fileToDelete = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("确定删除")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { fileToDelete = null }) {
                        Text("取消")
                    }
                }
            )
        }

        // Rename Dialog
        fileToRename?.let { target ->
            AlertDialog(
                onDismissRequest = { fileToRename = null },
                title = { Text("重命名") },
                text = {
                    OutlinedTextField(
                        value = renameNewName,
                        onValueChange = { renameNewName = it },
                        label = { Text("新名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (renameNewName.isNotBlank() && renameNewName != target.name) {
                            viewModel.renameRemotePath(target.path, renameNewName)
                        }
                        fileToRename = null
                    }) {
                        Text("确认")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { fileToRename = null }) {
                        Text("取消")
                    }
                }
            )
        }

        // Text Editor Dialog (Preview & Edit text files directly)
        fileToEdit?.let { target ->
            TextEditorDialog(
                file = target,
                viewModel = viewModel,
                onDismiss = { fileToEdit = null }
            )
        }

        // Image Viewer Dialog (Direct Preview of remote photos & graphics)
        fileToViewImage?.let { target ->
            val allImagesInDir = remember(sortedFiles) {
                sortedFiles.filter { !it.isDirectory && isImageFile(it.name) }
            }
            ImageViewerDialog(
                initialFile = target,
                imageList = allImagesInDir,
                viewModel = viewModel,
                onDismiss = { fileToViewImage = null },
                onDownload = {
                    fileToDownload = target
                    saveFileLauncher.launch(target.name)
                }
            )
        }

        // SQLite Database Viewer & Editor Dialog
        fileToViewDatabase?.let { target ->
            SqliteViewerDialog(
                file = target,
                viewModel = viewModel,
                onDismiss = { fileToViewDatabase = null },
                onOpenAsText = {
                    val file = target
                    fileToViewDatabase = null
                    fileToEdit = file
                }
            )
        }

        // Binary / Large File Open Confirmation Dialog
        fileToPromptOpen?.let { target ->
            AlertDialog(
                onDismissRequest = { fileToPromptOpen = null },
                icon = {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                },
                title = { Text("打开文件", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "【${target.name}】(${formatFileSize(target.size)}) 可能包含二进制或非文本格式数据。您可以尝试以文本、数据库方式打开预览，或下载到本地查看。",
                            fontSize = 14.sp
                        )
                        TextButton(
                            onClick = {
                                val file = target
                                fileToPromptOpen = null
                                fileToViewDatabase = file
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Storage,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("作为 SQLite 数据库打开预览/编辑")
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val file = target
                        fileToPromptOpen = null
                        fileToEdit = file
                    }) {
                        Text("以纯文本预览")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = {
                        val file = target
                        fileToPromptOpen = null
                        fileToDownload = file
                        saveFileLauncher.launch(file.name)
                    }) {
                        Text("下载到本地")
                    }
                }
            )
        }
    }
}

@Composable
fun FileItemRow(
    file: RemoteFileItem,
    onClick: () -> Unit,
    onOpenImageViewer: () -> Unit,
    onOpenDatabaseViewer: () -> Unit,
    onOpenTextEditor: () -> Unit,
    onDownload: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    val isImage = remember(file.name, file.isDirectory) { isImageFile(file.name, file.isDirectory) }
    val isDatabase = remember(file.name, file.isDirectory, file.path) {
        isDatabaseFile(file.name, file.isDirectory, file.path)
    }
    val isText = remember(file.name, file.size, file.isDirectory, isDatabase) {
        !isDatabase && isTextFile(file.name, file.size, file.isDirectory)
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (file.isDirectory) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                else if (isImage) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                else if (isDatabase) MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                else if (isText) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f)
                else MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f),
                shape = CircleShape,
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (file.isDirectory) Icons.Default.Folder
                        else if (isImage) Icons.Default.Image
                        else if (isDatabase) Icons.Default.Storage
                        else if (isText) Icons.Default.Description
                        else Icons.Default.InsertDriveFile,
                        contentDescription = "File Icon",
                        tint = if (file.isDirectory) MaterialTheme.colorScheme.primary
                        else if (isImage) MaterialTheme.colorScheme.primary
                        else if (isDatabase) MaterialTheme.colorScheme.secondary
                        else if (isText) MaterialTheme.colorScheme.tertiary
                        else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val timeFormatted = remember(file.lastModified) { formatFileTime(file.lastModified) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!file.isDirectory) {
                        val sizeFormatted = formatFileSize(file.size)
                        Text(
                            text = sizeFormatted,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (timeFormatted.isNotEmpty()) {
                            Text(
                                text = " · ",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            )
                        }
                    }
                    if (timeFormatted.isNotEmpty()) {
                        Text(
                            text = timeFormatted,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        )
                    }
                    if (!file.isDirectory) {
                        if (isImage) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "图片",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        } else if (isDatabase) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "数据库",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        } else if (isText) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "纯文本",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }

            // More Options Dropdown Menu
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "More actions",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (showMenu) {
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        if (!file.isDirectory) {
                            if (isImage) {
                                DropdownMenuItem(
                                    text = { Text("查看图片") },
                                    leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        onOpenImageViewer()
                                    }
                                )
                            }
                            if (isDatabase) {
                                DropdownMenuItem(
                                    text = { Text("预览/编辑数据库") },
                                    leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        onOpenDatabaseViewer()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("查看/编辑文本") },
                                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    onOpenTextEditor()
                                }
                            )

                            DropdownMenuItem(
                                text = { Text("下载到本地") },
                                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    onDownload()
                                }
                            )
                        }

                        DropdownMenuItem(
                            text = { Text("重命名") },
                            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onRename()
                            }
                        )

                        DropdownMenuItem(
                            text = { Text("复制") },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onCopy()
                            }
                        )

                        DropdownMenuItem(
                            text = { Text("剪切 (移动)") },
                            leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onCut()
                            }
                        )

                        DropdownMenuItem(
                            text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                            onClick = {
                                showMenu = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    return when {
        bytes >= 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

private fun formatFileTime(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    return try {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        sdf.format(java.util.Date(timestamp))
    } catch (_: Exception) {
        ""
    }
}

