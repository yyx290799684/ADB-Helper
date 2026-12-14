package com.yangyx.adbhelper.ui.components

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yangyx.adbhelper.adb.RemoteFileItem
import com.yangyx.adbhelper.ui.AdbViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SqliteTab(val label: String) {
    DATA("数据"),
    SCHEMA("结构"),
    SQL("SQL")
}

@Composable
fun SqliteViewerDialog(
    file: RemoteFileItem,
    viewModel: AdbViewModel,
    onDismiss: () -> Unit,
    onOpenAsText: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLoadingDb by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var downloadBytesProgress by remember { mutableStateOf(0L) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var session by remember { mutableStateOf<SqliteSession?>(null) }
    var hasWalMerged by remember { mutableStateOf(false) }
    var isReadOnly by remember { mutableStateOf(false) }

    var tables by remember { mutableStateOf<List<SqliteTableInfo>>(emptyList()) }
    var selectedTable by remember { mutableStateOf<SqliteTableInfo?>(null) }
    var showTableMenu by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(SqliteTab.DATA) }

    var searchQuery by remember { mutableStateOf("") }
    var debouncedSearch by remember { mutableStateOf("") }
    var sortColumn by remember { mutableStateOf<String?>(null) }
    var sortAscending by remember { mutableStateOf(true) }
    var currentPage by remember { mutableIntStateOf(0) }
    var queryPage by remember { mutableStateOf<SqliteQueryPage?>(null) }
    var isQueryingPage by remember { mutableStateOf(false) }
    var pageQueryError by remember { mutableStateOf<String?>(null) }
    var dataRefreshNonce by remember { mutableIntStateOf(0) }

    var hasUnsavedChanges by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var showReloadConfirm by remember { mutableStateOf(false) }

    // Row editor dialog state: Pair(row or null for insert, focusedColIdx)
    var rowEditorTarget by remember { mutableStateOf<Pair<SqliteRow?, Int>?>(null) }

    // SQL Console state
    var sqlInput by remember { mutableStateOf("") }
    var isRunningSql by remember { mutableStateOf(false) }
    var sqlError by remember { mutableStateOf<String?>(null) }
    var sqlResult by remember { mutableStateOf<SqlExecutionResult?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            session?.closeAndCleanup()
            session = null
        }
    }

    // Load remote SQLite database + optional WAL/SHM sidecars
    LaunchedEffect(file.path, reloadNonce) {
        isLoadingDb = true
        loadError = null
        downloadBytesProgress = 0L
        session?.closeAndCleanup()
        session = null
        tables = emptyList()
        selectedTable = null
        queryPage = null
        sqlResult = null
        sqlError = null
        hasUnsavedChanges = false

        viewModel.readRemoteSqliteDatabase(
            path = file.path,
            onProgress = { transferred -> downloadBytesProgress = transferred }
        ) { result ->
            result.onSuccess { (dbBytes, walBytes, shmBytes) ->
                scope.launch {
                    try {
                        val openedSession = withContext(Dispatchers.IO) {
                            SqliteSession.openFromBytes(context, dbBytes, walBytes, shmBytes)
                        }
                        val tableList = withContext(Dispatchers.IO) {
                            openedSession.listTables()
                        }
                        session = openedSession
                        hasWalMerged = walBytes != null && walBytes.isNotEmpty()
                        isReadOnly = openedSession.isReadOnly
                        tables = tableList
                        val initialTable = tableList.firstOrNull { !it.isSystemTable } ?: tableList.firstOrNull()
                        selectedTable = initialTable
                        sortColumn = null
                        sortAscending = true
                        currentPage = 0
                        searchQuery = ""
                        debouncedSearch = ""
                        sqlInput = initialTable?.let {
                            "SELECT * FROM \"${it.name.replace("\"", "\"\"")}\" LIMIT 50;"
                        } ?: "SELECT name, type FROM sqlite_master WHERE type IN ('table','view');"
                        isLoadingDb = false
                    } catch (e: Exception) {
                        loadError = e.message ?: "无法解析 SQLite 数据库文件"
                        isLoadingDb = false
                    }
                }
            }.onFailure { err ->
                loadError = err.message ?: "读取远程数据库失败"
                isLoadingDb = false
            }
        }
    }

    // Debounce table search input
    LaunchedEffect(searchQuery) {
        delay(220)
        if (debouncedSearch != searchQuery) {
            debouncedSearch = searchQuery
            currentPage = 0
        }
    }

    // Query active table page whenever table / search / sort / page / dataRefreshNonce changes
    LaunchedEffect(session, selectedTable?.name, debouncedSearch, sortColumn, sortAscending, currentPage, dataRefreshNonce) {
        val activeSession = session ?: return@LaunchedEffect
        val table = selectedTable
        if (table == null) {
            queryPage = null
            return@LaunchedEffect
        }
        isQueryingPage = true
        pageQueryError = null
        try {
            val loadedPage = withContext(Dispatchers.IO) {
                activeSession.queryTablePage(
                    tableInfo = table,
                    searchQuery = debouncedSearch,
                    sortColumn = sortColumn,
                    sortAscending = sortAscending,
                    page = currentPage,
                    pageSize = 50
                )
            }
            queryPage = loadedPage
            if (loadedPage.page != currentPage) {
                currentPage = loadedPage.page
            }
        } catch (e: Exception) {
            pageQueryError = e.message ?: "查询表数据失败"
        } finally {
            isQueryingPage = false
        }
    }

    fun requestClose() {
        if (hasUnsavedChanges) {
            showDiscardConfirm = true
        } else {
            onDismiss()
        }
    }

    fun saveToDevice() {
        val activeSession = session ?: return
        if (isSaving || isReadOnly) return
        isSaving = true
        scope.launch {
            try {
                val cleanBytes = withContext(Dispatchers.IO) {
                    activeSession.exportCleanBytes()
                }
                viewModel.saveRemoteSqliteDatabase(file.path, cleanBytes) { res ->
                    isSaving = false
                    res.onSuccess {
                        hasUnsavedChanges = false
                        Toast.makeText(context, "数据库已保存到设备", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, "保存失败: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                isSaving = false
                Toast.makeText(context, "导出数据库失败: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun refreshTablesAndData(markDirty: Boolean = false) {
        val activeSession = session ?: return
        if (markDirty) hasUnsavedChanges = true
        scope.launch {
            val updatedTables = withContext(Dispatchers.IO) {
                activeSession.listTables()
            }
            tables = updatedTables
            val currentName = selectedTable?.name
            selectedTable = updatedTables.firstOrNull { it.name == currentName }
                ?: updatedTables.firstOrNull { !it.isSystemTable }
                ?: updatedTables.firstOrNull()
            dataRefreshNonce++
        }
    }

    Dialog(
        onDismissRequest = { requestClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false
        )
    ) {
        BackHandler {
            requestClose()
        }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { requestClose() },
                            modifier = Modifier.testTag("sqlite_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Close database viewer"
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Storage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = file.name,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (hasUnsavedChanges) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "未保存",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (isReadOnly) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "只读",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                } else if (hasWalMerged) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "WAL已合并",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = file.path,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(
                            onClick = {
                                if (hasUnsavedChanges) {
                                    showReloadConfirm = true
                                } else {
                                    reloadNonce++
                                }
                            },
                            enabled = !isLoadingDb && !isSaving,
                            modifier = Modifier.testTag("sqlite_reload_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reload database from device"
                            )
                        }

                        FilledTonalButton(
                            onClick = { saveToDevice() },
                            enabled = hasUnsavedChanges && !isSaving && !isReadOnly && session != null,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .padding(end = 4.dp)
                                .testTag("sqlite_save_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Save,
                                contentDescription = "Save database to device",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (isSaving) "保存中" else "保存", fontSize = 13.sp)
                        }
                    }
                }
                HorizontalDivider()

                // Body
                when {
                    isLoadingDb -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = if (downloadBytesProgress > 0L) {
                                        "正在拉取并解析数据库 (${downloadBytesProgress / 1024} KB)..."
                                    } else {
                                        "正在拉取数据库文件..."
                                    },
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    loadError != null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    text = loadError ?: "打开失败",
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 14.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(
                                        onClick = { reloadNonce++ },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text("重试")
                                    }
                                    if (onOpenAsText != null) {
                                        FilledTonalButton(
                                            onClick = onOpenAsText,
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                        ) {
                                            Text("改用纯文本预览")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        // Table Picker + Mode Tabs
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Table Dropdown Selector
                                    Box(modifier = Modifier.weight(1f)) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            tonalElevation = 1.dp,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .clickable { showTableMenu = true }
                                                .testTag("sqlite_table_selector")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.TableChart,
                                                    contentDescription = "Select Table",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = selectedTable?.name ?: "无可用数据表",
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 14.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    selectedTable?.let { tbl ->
                                                        Text(
                                                            text = "${if (tbl.isView) "视图" else "数据表"} · ${if (tbl.rowCount >= 0) "${tbl.rowCount} 行" else "行数未知"} · 共 ${tables.size} 张表",
                                                            fontSize = 11.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                                Icon(
                                                    imageVector = Icons.Default.ArrowDropDown,
                                                    contentDescription = null
                                                )
                                            }
                                        }

                                        DropdownMenu(
                                            expanded = showTableMenu,
                                            onDismissRequest = { showTableMenu = false },
                                            modifier = Modifier
                                                .width(300.dp)
                                                .heightIn(max = 380.dp)
                                        ) {
                                            tables.forEach { tbl ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Text(
                                                                    text = tbl.name,
                                                                    fontWeight = if (tbl.name == selectedTable?.name) FontWeight.Bold else FontWeight.Normal,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                Text(
                                                                    text = buildString {
                                                                        append(if (tbl.isView) "VIEW" else "TABLE")
                                                                        if (tbl.isSystemTable) append(" · 系统表")
                                                                    },
                                                                    fontSize = 10.sp,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }
                                                            Spacer(modifier = Modifier.width(8.dp))
                                                            Text(
                                                                text = if (tbl.rowCount >= 0) "${tbl.rowCount}" else "-",
                                                                fontSize = 12.sp,
                                                                fontFamily = FontFamily.Monospace,
                                                                color = MaterialTheme.colorScheme.primary
                                                            )
                                                        }
                                                    },
                                                    onClick = {
                                                        showTableMenu = false
                                                        if (selectedTable?.name != tbl.name) {
                                                            selectedTable = tbl
                                                            sortColumn = null
                                                            sortAscending = true
                                                            currentPage = 0
                                                            sqlInput = "SELECT * FROM \"${tbl.name.replace("\"", "\"\"")}\" LIMIT 50;"
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                // Mode Chips
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SqliteTab.entries.forEach { tab ->
                                        val icon = when (tab) {
                                            SqliteTab.DATA -> Icons.Default.TableChart
                                            SqliteTab.SCHEMA -> Icons.Default.ViewColumn
                                            SqliteTab.SQL -> Icons.Default.Code
                                        }
                                        FilterChip(
                                            selected = activeTab == tab,
                                            onClick = { activeTab = tab },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = icon,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            label = { Text(tab.label, fontSize = 13.sp) },
                                            modifier = Modifier.testTag("sqlite_tab_${tab.name.lowercase()}")
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider()

                        // Active Tab Content
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            when (activeTab) {
                                SqliteTab.DATA -> {
                                    SqliteDataBrowserContent(
                                        selectedTable = selectedTable,
                                        queryPage = queryPage,
                                        isQuerying = isQueryingPage,
                                        queryError = pageQueryError,
                                        searchQuery = searchQuery,
                                        onSearchChange = { searchQuery = it },
                                        sortColumn = sortColumn,
                                        sortAscending = sortAscending,
                                        onToggleSort = { colName ->
                                            if (sortColumn != colName) {
                                                sortColumn = colName
                                                sortAscending = true
                                            } else if (sortAscending) {
                                                sortAscending = false
                                            } else {
                                                sortColumn = null
                                                sortAscending = true
                                            }
                                            currentPage = 0
                                        },
                                        canEdit = !isReadOnly && selectedTable?.isView == false,
                                        onAddRow = {
                                            rowEditorTarget = null to -1
                                        },
                                        onClickRowCell = { row, colIdx ->
                                            rowEditorTarget = row to colIdx
                                        },
                                        onPrevPage = {
                                            if (currentPage > 0) currentPage--
                                        },
                                        onNextPage = {
                                            val total = queryPage?.totalPages ?: 1
                                            if (currentPage + 1 < total) currentPage++
                                        }
                                    )
                                }
                                SqliteTab.SCHEMA -> {
                                    val cols = remember(selectedTable?.name, queryPage?.columns) {
                                        val qp = queryPage
                                        if (qp != null && qp.tableName == selectedTable?.name) {
                                            qp.columns
                                        } else {
                                            emptyList()
                                        }
                                    }
                                    SqliteSchemaTab(
                                        table = selectedTable,
                                        columns = cols
                                    )
                                }
                                SqliteTab.SQL -> {
                                    SqliteSqlConsoleTab(
                                        activeTableName = selectedTable?.name,
                                        isReadOnly = isReadOnly,
                                        sqlText = sqlInput,
                                        onSqlChange = { sqlInput = it },
                                        isRunning = isRunningSql,
                                        sqlError = sqlError,
                                        sqlResult = sqlResult,
                                        onExecuteSql = {
                                            val activeSession = session ?: return@SqliteSqlConsoleTab
                                            isRunningSql = true
                                            sqlError = null
                                            scope.launch {
                                                try {
                                                    val res = withContext(Dispatchers.IO) {
                                                        activeSession.executeCustomSql(sqlInput)
                                                    }
                                                    sqlResult = res
                                                    if (res is SqlExecutionResult.MutationResult) {
                                                        refreshTablesAndData(markDirty = true)
                                                    }
                                                } catch (e: Exception) {
                                                    sqlError = e.message ?: "SQL 执行失败"
                                                } finally {
                                                    isRunningSql = false
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Row Inspect / Edit / Insert Dialog
    rowEditorTarget?.let { (targetRow, focusedColIdx) ->
        val currentPageData = queryPage
        val activeTable = selectedTable
        val activeSession = session
        if (currentPageData != null && activeTable != null && activeSession != null) {
            val editable = !isReadOnly && !activeTable.isView && currentPageData.columns.isNotEmpty()
            SqliteRowEditorDialog(
                tableName = activeTable.name,
                columns = currentPageData.columns,
                existingRow = targetRow,
                canEdit = editable,
                focusedColumnIndex = focusedColIdx,
                onDismiss = { rowEditorTarget = null },
                onSaveRow = { fieldMap ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                if (targetRow == null) {
                                    activeSession.insertRow(activeTable.name, currentPageData.columns, fieldMap)
                                } else {
                                    activeSession.updateRowCells(
                                        tableName = activeTable.name,
                                        hasRowId = currentPageData.hasRowId,
                                        columns = currentPageData.columns,
                                        originalRow = targetRow,
                                        updatedFields = fieldMap
                                    )
                                }
                            }
                            rowEditorTarget = null
                            if (targetRow == null || fieldMap.isNotEmpty()) {
                                refreshTablesAndData(markDirty = true)
                            }
                        } catch (e: Exception) {
                            Toast.makeText(context, "操作失败: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onDeleteRow = if (targetRow != null && editable) {
                    {
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    activeSession.deleteRow(
                                        tableName = activeTable.name,
                                        hasRowId = currentPageData.hasRowId,
                                        columns = currentPageData.columns,
                                        row = targetRow
                                    )
                                }
                                rowEditorTarget = null
                                refreshTablesAndData(markDirty = true)
                            } catch (e: Exception) {
                                Toast.makeText(context, "删除失败: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                } else null
            )
        }
    }

    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text("有未保存的数据库修改") },
            text = { Text("您对数据库所做的修改尚未同步回被控设备。如果现在退出，这些修改将会丢失。") },
            confirmButton = {
                Button(
                    onClick = {
                        showDiscardConfirm = false
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("放弃修改并退出")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showDiscardConfirm = false }) {
                    Text("继续编辑")
                }
            }
        )
    }

    if (showReloadConfirm) {
        AlertDialog(
            onDismissRequest = { showReloadConfirm = false },
            title = { Text("重新加载数据库？") },
            text = { Text("重新从设备拉取数据库将会放弃当前未保存的所有修改。") },
            confirmButton = {
                Button(
                    onClick = {
                        showReloadConfirm = false
                        reloadNonce++
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("重新加载")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showReloadConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun SqliteDataBrowserContent(
    selectedTable: SqliteTableInfo?,
    queryPage: SqliteQueryPage?,
    isQuerying: Boolean,
    queryError: String?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    sortColumn: String?,
    sortAscending: Boolean,
    onToggleSort: (String) -> Unit,
    canEdit: Boolean,
    onAddRow: () -> Unit,
    onClickRowCell: (SqliteRow, Int) -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Search + Add Row Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("搜索当前表任意字段...", fontSize = 13.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear search",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("sqlite_search_input")
            )

            if (canEdit && queryPage?.columns?.isNotEmpty() == true) {
                FilledTonalButton(
                    onClick = onAddRow,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sqlite_add_row_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add Row",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("新增行", fontSize = 13.sp)
                }
            }
        }

        // Data Table Region
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when {
                selectedTable == null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("数据库中没有数据表", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    }
                }
                queryError != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = queryError, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                }
                queryPage == null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                queryPage.columns.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("此表未包含字段", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    }
                }
                else -> {
                    val hScroll = rememberScrollState()
                    val rowOffset = queryPage.page * queryPage.pageSize
                    val colWidths = remember(queryPage) {
                        queryPage.columns.mapIndexed { colIdx, col ->
                            val headerLen = col.name.length
                            val maxSampleLen = queryPage.rows.take(25).maxOfOrNull { row ->
                                row.cells.getOrNull(colIdx)?.displayText?.length ?: 0
                            } ?: 0
                            val targetDp = (maxOf(headerLen, minOf(maxSampleLen, 28)) * 9 + 34).coerceIn(104, 230)
                            targetDp.dp
                        }
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        // Sticky Column Headers
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(hScroll)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(52.dp)
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "#",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            queryPage.columns.forEachIndexed { idx, col ->
                                val isSorted = sortColumn == col.name
                                Column(
                                    modifier = Modifier
                                        .width(colWidths[idx])
                                        .clickable { onToggleSort(col.name) }
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (col.isPrimaryKey) {
                                            Icon(
                                                imageVector = Icons.Default.Key,
                                                contentDescription = "Primary Key",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                        Text(
                                            text = col.name,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isSorted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isSorted) {
                                            Icon(
                                                imageVector = if (sortAscending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                                contentDescription = if (sortAscending) "Sorted Ascending" else "Sorted Descending",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                    if (col.type.isNotBlank()) {
                                        Text(
                                            text = col.type,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                        )
                                    }
                                }
                            }
                        }

                        if (queryPage.rows.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (searchQuery.isNotBlank()) "没有匹配搜索条件的记录" else "当前表暂无数据行",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                itemsIndexed(queryPage.rows) { idx, row ->
                                    val rowBg = if (idx % 2 == 1) {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(hScroll)
                                            .background(rowBg),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(52.dp)
                                                .clickable { onClickRowCell(row, 0) }
                                                .padding(horizontal = 6.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "${row.rowId ?: (rowOffset + idx + 1)}",
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        queryPage.columns.forEachIndexed { colIdx, _ ->
                                            val cell = row.cells.getOrNull(colIdx)
                                            Box(
                                                modifier = Modifier
                                                    .width(colWidths[colIdx])
                                                    .clickable { onClickRowCell(row, colIdx) }
                                                    .padding(horizontal = 10.dp, vertical = 10.dp)
                                            ) {
                                                if (cell == null || cell.isNull) {
                                                    Text(
                                                        text = "NULL",
                                                        fontSize = 12.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontStyle = FontStyle.Italic,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                                        maxLines = 1
                                                    )
                                                } else if (cell.isBlob) {
                                                    Surface(
                                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                                        shape = RoundedCornerShape(6.dp)
                                                    ) {
                                                        Text(
                                                            text = cell.displayText,
                                                            fontSize = 11.sp,
                                                            fontFamily = FontFamily.Monospace,
                                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                } else {
                                                    Text(
                                                        text = cell.displayText,
                                                        fontSize = 12.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                }
                            }
                        }
                    }

                    if (isQuerying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.4f)),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                        }
                    }
                }
            }
        }

        // Pagination Bar
        queryPage?.let { pageData ->
            HorizontalDivider()
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = onPrevPage,
                        enabled = pageData.page > 0,
                        modifier = Modifier.testTag("sqlite_prev_page_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronLeft,
                            contentDescription = "Previous page"
                        )
                    }

                    Text(
                        text = "第 ${pageData.page + 1} / ${pageData.totalPages} 页 · 共 ${pageData.totalMatchedRows} 条（点击行可查看/编辑）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )

                    IconButton(
                        onClick = onNextPage,
                        enabled = pageData.page + 1 < pageData.totalPages,
                        modifier = Modifier.testTag("sqlite_next_page_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Next page"
                        )
                    }
                }
            }
        }
    }
}
