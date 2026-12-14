package com.yangyx.adbhelper.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun SqliteSchemaTab(
    table: SqliteTableInfo?,
    columns: List<SqliteColumnInfo>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    if (table == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "当前数据库没有可查看的表或视图",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = table.name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${if (table.isView) "视图 (VIEW)" else "数据表 (TABLE)"} · ${columns.size} 列 · ${if (table.rowCount >= 0) "${table.rowCount} 行" else "行数未知"}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "字段定义",
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        itemsIndexed(columns, key = { _, col -> "${col.cid}_${col.name}" }) { index, col ->
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${index + 1}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(26.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = col.name,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (col.isPrimaryKey) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Key,
                                            contentDescription = "Primary Key",
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Text(
                                            text = "PK",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                            if (col.notNull) {
                                Surface(
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "NOT NULL",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        val metaLine = buildString {
                            append(col.type.ifBlank { "ANY / 未指定类型" })
                            if (col.defaultValue != null) {
                                append(" · DEFAULT ${col.defaultValue}")
                            }
                        }
                        Text(
                            text = metaLine,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (table.sql.isNotBlank()) {
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "DDL 建表语句",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(table.sql))
                            Toast.makeText(context, "已复制建表 SQL", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy DDL SQL",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("复制 SQL", fontSize = 12.sp)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = table.sql,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SqliteSqlConsoleTab(
    activeTableName: String?,
    isReadOnly: Boolean,
    sqlText: String,
    onSqlChange: (String) -> Unit,
    isRunning: Boolean,
    sqlError: String?,
    sqlResult: SqlExecutionResult?,
    onExecuteSql: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Quick SQL snippet chips
        val safeTable = activeTableName?.let { "\"${it.replace("\"", "\"\"")}\"" } ?: "\"table_name\""
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "SELECT 前50行" to "SELECT * FROM $safeTable LIMIT 50;",
                "表结构 PRAGMA" to "PRAGMA table_info($safeTable);",
                "全部表清单" to "SELECT name, type FROM sqlite_master WHERE type IN ('table','view') ORDER BY name;",
                "统计行数" to "SELECT COUNT(*) AS total FROM $safeTable;"
            ).forEach { (label, snippet) ->
                FilterChip(
                    selected = false,
                    onClick = { onSqlChange(snippet) },
                    label = { Text(label, fontSize = 12.sp) }
                )
            }
        }

        OutlinedTextField(
            value = sqlText,
            onValueChange = onSqlChange,
            label = {
                Text(
                    if (isReadOnly) "输入查询 SQL (只读模式仅支持 SELECT / PRAGMA)"
                    else "输入 SQL 语句 (支持 SELECT / INSERT / UPDATE / DELETE / DDL)"
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp
            ),
            minLines = 3,
            maxLines = 6,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sqlite_sql_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onExecuteSql,
                enabled = !isRunning && sqlText.isNotBlank(),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sqlite_run_sql_button")
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Execute SQL",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isRunning) "执行中..." else "执行 SQL")
            }
        }

        if (sqlError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    SelectionContainer {
                        Text(
                            text = sqlError,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }

        when (sqlResult) {
            is SqlExecutionResult.MutationResult -> {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "${sqlResult.message}（别忘了点击右上角“保存”同步回设备）",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
            is SqlExecutionResult.QueryResult -> {
                Text(
                    text = "查询结果：${sqlResult.rows.size} 行" + if (sqlResult.truncated) " (仅预览前 200 行)" else "",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (sqlResult.columns.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("查询返回 0 列", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    }
                } else {
                    val hScroll = rememberScrollState()
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(hScroll)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(vertical = 8.dp)
                            ) {
                                sqlResult.columns.forEach { col ->
                                    Text(
                                        text = col,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .width(136.dp)
                                            .padding(horizontal = 10.dp)
                                    )
                                }
                            }
                            HorizontalDivider()
                            LazyColumn(modifier = Modifier.fillMaxSize()) {
                                itemsIndexed(sqlResult.rows) { rowIdx, rowCells ->
                                    val rowBg = if (rowIdx % 2 == 1) {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(hScroll)
                                            .background(rowBg)
                                            .padding(vertical = 8.dp)
                                    ) {
                                        rowCells.forEach { cell ->
                                            SelectionContainer {
                                                Text(
                                                    text = cell.displayText,
                                                    fontSize = 12.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontStyle = if (cell.isNull) FontStyle.Italic else FontStyle.Normal,
                                                    color = if (cell.isNull) {
                                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    },
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier
                                                        .width(136.dp)
                                                        .padding(horizontal = 10.dp)
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                }
                            }
                        }
                    }
                }
            }
            null -> Unit
        }
    }
}

private fun defaultFieldTypeForColumn(col: SqliteColumnInfo, existingCell: SqliteCellValue?): SqliteFieldType {
    if (existingCell != null && existingCell.fieldType != SqliteFieldType.NULL) {
        return existingCell.fieldType
    }
    val upper = col.type.uppercase()
    return when {
        upper.contains("INT") -> SqliteFieldType.INTEGER
        upper.contains("REAL") || upper.contains("FLOA") || upper.contains("DOUB") -> SqliteFieldType.FLOAT
        else -> SqliteFieldType.TEXT
    }
}

@Composable
fun SqliteRowEditorDialog(
    tableName: String,
    columns: List<SqliteColumnInfo>,
    existingRow: SqliteRow?, // null means inserting a new row
    canEdit: Boolean,
    focusedColumnIndex: Int = -1,
    onDismiss: () -> Unit,
    onSaveRow: (Map<String, Triple<String, Boolean, SqliteFieldType>>) -> Unit,
    onDeleteRow: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val isInsertMode = existingRow == null
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val fieldValues = remember(existingRow, columns) {
        mutableStateMapOf<String, String>().apply {
            columns.forEachIndexed { idx, col ->
                val cell = existingRow?.cells?.getOrNull(idx)
                put(col.name, if (cell == null || cell.isNull) "" else cell.rawText)
            }
        }
    }
    val nullFlags = remember(existingRow, columns) {
        mutableStateMapOf<String, Boolean>().apply {
            columns.forEachIndexed { idx, col ->
                val cell = existingRow?.cells?.getOrNull(idx)
                val initialNull = if (isInsertMode) {
                    !col.notNull && !col.isPrimaryKey && col.defaultValue == null
                } else {
                    cell?.isNull == true
                }
                put(col.name, initialNull)
            }
        }
    }
    val fieldTypes = remember(existingRow, columns) {
        mutableStateMapOf<String, SqliteFieldType>().apply {
            columns.forEachIndexed { idx, col ->
                val cell = existingRow?.cells?.getOrNull(idx)
                val detected = defaultFieldTypeForColumn(col, cell)
                put(col.name, if (detected == SqliteFieldType.BLOB) SqliteFieldType.BLOB else detected)
            }
        }
    }

    val listState = rememberLazyListState()
    var hasAppliedInitialFocus by remember(existingRow, focusedColumnIndex) { mutableStateOf(false) }

    LaunchedEffect(focusedColumnIndex, columns.size) {
        if (focusedColumnIndex in columns.indices) {
            listState.scrollToItem(focusedColumnIndex)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .heightIn(max = 680.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                isInsertMode -> "新增行 · $tableName"
                                canEdit -> "查看/编辑行 · $tableName"
                                else -> "查看行详情 · $tableName"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val focusedColName = columns.getOrNull(focusedColumnIndex)?.name
                        val subtitle = buildString {
                            if (existingRow?.rowId != null) {
                                append("rowid = ${existingRow.rowId}")
                            }
                            if (focusedColName != null) {
                                if (isNotEmpty()) append(" · ")
                                append("已定位到: $focusedColName")
                            }
                        }
                        if (subtitle.isNotEmpty()) {
                            Text(
                                text = subtitle,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (!isInsertMode && canEdit && onDeleteRow != null) {
                        IconButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.testTag("sqlite_delete_row_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete Row",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
                HorizontalDivider()

                // Scrollable Fields (auto-positioned to focusedColumnIndex)
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(columns, key = { _, col -> "${col.cid}_${col.name}" }) { idx, col ->
                        val cell = existingRow?.cells?.getOrNull(idx)
                        val isBlob = cell?.isBlob == true
                        val currentText = fieldValues[col.name] ?: ""
                        val isNull = nullFlags[col.name] == true
                        val currentType = fieldTypes[col.name] ?: SqliteFieldType.TEXT
                        val isHighlighted = idx == focusedColumnIndex
                        val focusRequester = remember { FocusRequester() }

                        LaunchedEffect(isHighlighted, canEdit, isNull, isBlob) {
                            if (isHighlighted && canEdit && !isNull && !isBlob && !hasAppliedInitialFocus) {
                                hasAppliedInitialFocus = true
                                try {
                                    focusRequester.requestFocus()
                                } catch (_: Exception) {
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isHighlighted) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                            },
                            border = if (isHighlighted) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                            } else {
                                null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = col.name,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (isHighlighted) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    text = "当前列",
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        if (col.isPrimaryKey) {
                                            Text(
                                                text = "PK",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (col.type.isNotBlank()) {
                                            Text(
                                                text = col.type,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            val toCopy = if (isNull) "NULL" else currentText
                                            clipboard.setText(AnnotatedString(toCopy))
                                            Toast.makeText(context, "已复制 ${col.name}", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "Copy cell value",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                if (isBlob) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "二进制 BLOB (${cell?.blobSize ?: 0} B，不支持文本编辑)：\n${cell?.blobHexPreview ?: ""}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    if (canEdit) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            listOf(
                                                SqliteFieldType.TEXT to "TEXT",
                                                SqliteFieldType.INTEGER to "INT",
                                                SqliteFieldType.FLOAT to "REAL"
                                            ).forEach { (typeOption, label) ->
                                                FilterChip(
                                                    selected = !isNull && currentType == typeOption,
                                                    onClick = {
                                                        nullFlags[col.name] = false
                                                        fieldTypes[col.name] = typeOption
                                                    },
                                                    label = { Text(label, fontSize = 11.sp) }
                                                )
                                            }
                                            if (!col.notNull) {
                                                FilterChip(
                                                    selected = isNull,
                                                    onClick = {
                                                        nullFlags[col.name] = !isNull
                                                    },
                                                    label = { Text("NULL", fontSize = 11.sp) }
                                                )
                                            }
                                        }
                                    }

                                    OutlinedTextField(
                                        value = if (isNull) "" else currentText,
                                        onValueChange = { newVal ->
                                            nullFlags[col.name] = false
                                            fieldValues[col.name] = newVal
                                        },
                                        enabled = canEdit && !isNull,
                                        readOnly = !canEdit,
                                        placeholder = {
                                            Text(
                                                text = when {
                                                    isNull -> "NULL"
                                                    isInsertMode && (col.isPrimaryKey || col.defaultValue != null) ->
                                                        "留空将由 SQLite 自动填充"
                                                    else -> "空字符串"
                                                },
                                                fontSize = 12.sp
                                            )
                                        },
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 13.sp
                                        ),
                                        maxLines = 5,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(
                                                if (isHighlighted) Modifier.focusRequester(focusRequester) else Modifier
                                            )
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(if (canEdit) "取消" else "关闭")
                    }
                    if (canEdit) {
                        Spacer(modifier = Modifier.width(10.dp))
                        Button(
                            onClick = {
                                val payload = linkedMapOf<String, Triple<String, Boolean, SqliteFieldType>>()
                                columns.forEachIndexed { idx, col ->
                                    val origCell = existingRow?.cells?.getOrNull(idx)
                                    if (origCell?.isBlob == true) return@forEachIndexed
                                    val newRaw = fieldValues[col.name] ?: ""
                                    val newNull = nullFlags[col.name] == true
                                    val newType = fieldTypes[col.name] ?: SqliteFieldType.TEXT
                                    if (isInsertMode) {
                                        payload[col.name] = Triple(newRaw, newNull, newType)
                                    } else {
                                        val changed = origCell == null ||
                                            origCell.isNull != newNull ||
                                            (!newNull && (origCell.rawText != newRaw || origCell.fieldType != newType))
                                        if (changed) {
                                            payload[col.name] = Triple(newRaw, newNull, newType)
                                        }
                                    }
                                }
                                onSaveRow(payload)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("sqlite_save_row_button")
                        ) {
                            Text(if (isInsertMode) "插入此行" else "应用修改")
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除行确认") },
            text = { Text("确定要从表 $tableName 中删除此条记录吗？（在点击右上角“保存”同步到设备前，本地暂存可随时重新加载恢复）") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteRow?.invoke()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("确定删除")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}
