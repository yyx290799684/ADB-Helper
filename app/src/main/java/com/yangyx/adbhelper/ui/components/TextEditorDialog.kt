package com.yangyx.adbhelper.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yangyx.adbhelper.adb.RemoteFileItem
import com.yangyx.adbhelper.ui.AdbViewModel
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

fun isTextFile(fileName: String, fileSize: Long = 0L, isDirectory: Boolean = false): Boolean {
    if (isDirectory) return false
    val lower = fileName.lowercase()
    val ext = lower.substringAfterLast('.', "")
    val textExtensions = setOf(
        "txt", "log", "json", "xml", "prop", "properties", "sh", "rc", "conf", "cfg", "ini",
        "yaml", "yml", "md", "csv", "tsv", "html", "htm", "css", "js", "ts", "kt", "java",
        "py", "c", "cpp", "h", "sql", "gradle", "bat", "cmd", "env", "toml", "lock", "svg"
    )
    if (ext in textExtensions) return true
    val textNames = setOf(
        "build.prop", "default.prop", "hosts", "resolv.conf", "fstab", "init.rc", "ueventd.rc",
        "license", "readme", "notice", "authors", "manifest", "version"
    )
    if (lower in textNames) return true
    // If size is under 512KB and has no extension, assume it can be opened as text (only for non-directory files)
    return ext.isEmpty() && fileSize in 1..524_288
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextEditorDialog(
    file: RemoteFileItem,
    viewModel: AdbViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val density = LocalDensity.current

    var content by remember { mutableStateOf("") }
    var originalContent by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var isEditMode by remember { mutableStateOf(false) }
    var isWordWrap by remember { mutableStateOf(false) }
    var isFormattedPreview by remember(file.path) { mutableStateOf(true) }
    var fontSizeSp by remember { mutableFloatStateOf(13f) }
    var isPinching by remember { mutableStateOf(false) }
    var showZoomOverlay by remember { mutableStateOf(false) }

    var showUnsavedChangesDialog by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var currentMatchIndex by remember { mutableIntStateOf(0) }

    val hasUnsavedChanges by remember(content, originalContent) {
        derivedStateOf { content != originalContent }
    }

    val detectedLanguage by remember(file.name, content) {
        derivedStateOf { detectCodeLanguage(file.name, content) }
    }

    val isStructuredCode = detectedLanguage == CodeLanguage.JSON || detectedLanguage == CodeLanguage.XML

    val formattedContent by remember(content, detectedLanguage) {
        derivedStateOf {
            if (detectedLanguage != CodeLanguage.PLAIN) {
                formatCodeContent(content, detectedLanguage)
            } else {
                content
            }
        }
    }

    val displayContent by remember(content, formattedContent, isEditMode, isFormattedPreview, detectedLanguage) {
        derivedStateOf {
            if (!isEditMode && detectedLanguage != CodeLanguage.PLAIN && isFormattedPreview) {
                formattedContent
            } else {
                content
            }
        }
    }

    val logicalLineStartOffsets by remember(displayContent) {
        derivedStateOf {
            if (displayContent.isEmpty()) {
                intArrayOf(0)
            } else {
                val offsets = ArrayList<Int>(64)
                offsets.add(0)
                var i = 0
                while (i < displayContent.length) {
                    val ch = displayContent[i]
                    if (ch == '\r') {
                        if (i + 1 < displayContent.length && displayContent[i + 1] == '\n') {
                            offsets.add(i + 2)
                            i++
                        } else {
                            offsets.add(i + 1)
                        }
                    } else if (ch == '\n') {
                        offsets.add(i + 1)
                    }
                    i++
                }
                offsets.toIntArray()
            }
        }
    }

    val lineCount by remember(logicalLineStartOffsets) {
        derivedStateOf { logicalLineStartOffsets.size.coerceAtLeast(1) }
    }

    LaunchedEffect(fontSizeSp, isPinching, showZoomOverlay) {
        if (showZoomOverlay && !isPinching) {
            delay(1200)
            showZoomOverlay = false
        }
    }

    val matches by remember(displayContent, searchQuery) {
        derivedStateOf {
            if (searchQuery.isBlank()) emptyList()
            else {
                val list = mutableListOf<Int>()
                var idx = displayContent.indexOf(searchQuery, ignoreCase = true)
                while (idx != -1) {
                    list.add(idx)
                    idx = displayContent.indexOf(searchQuery, idx + searchQuery.length, ignoreCase = true)
                }
                list
            }
        }
    }

    fun loadFile() {
        isLoading = true
        errorMessage = null
        viewModel.readRemoteTextFile(file.path) { result ->
            isLoading = false
            result.onSuccess { text ->
                content = text
                originalContent = text
            }.onFailure { err ->
                errorMessage = err.message ?: "读取文件失败"
            }
        }
    }

    LaunchedEffect(file.path) {
        loadFile()
    }

    fun attemptDismiss() {
        if (hasUnsavedChanges) {
            showUnsavedChangesDialog = true
        } else {
            onDismiss()
        }
    }

    fun saveContent() {
        if (isSaving) return
        isSaving = true
        viewModel.saveRemoteTextFile(file.path, content) { result ->
            isSaving = false
            result.onSuccess {
                originalContent = content
                Toast.makeText(context, "保存成功", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "保存失败: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Dialog(
        onDismissRequest = { attemptDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { attemptDismiss() },
                                modifier = Modifier.testTag("editor_back_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = CircleShape,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = file.name,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (hasUnsavedChanges) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            color = MaterialTheme.colorScheme.errorContainer,
                                            shape = RoundedCornerShape(4.dp)
                                        ) {
                                            Text(
                                                text = "未保存",
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                val langBadgePrefix = if (isStructuredCode) "${detectedLanguage.label} · " else ""
                                Text(
                                    text = "$langBadgePrefix${file.path} · $lineCount 行 · ${formatBytes(content.toByteArray(Charsets.UTF_8).size.toLong())}",
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            // Search Toggle
                            IconButton(
                                onClick = {
                                    showSearchBar = !showSearchBar
                                    if (!showSearchBar) searchQuery = ""
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = "Search",
                                    tint = if (showSearchBar) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            // Copy All Button
                            IconButton(
                                onClick = {
                                    clipboardManager.setText(AnnotatedString(displayContent))
                                    val copyTip = if (!isEditMode && isStructuredCode && isFormattedPreview) {
                                        "已复制格式化文本到剪贴板"
                                    } else {
                                        "已复制全部文本到剪贴板"
                                    }
                                    Toast.makeText(context, copyTip, Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy All",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            // Save Button
                            Button(
                                onClick = { saveContent() },
                                enabled = !isLoading && (hasUnsavedChanges || isEditMode) && !isSaving,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.height(36.dp)
                            ) {
                                if (isSaving) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("保存中", fontSize = 13.sp)
                                } else {
                                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("保存", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // Mode Selector & View Option Chips
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilterChip(
                                    selected = !isEditMode,
                                    onClick = { isEditMode = false },
                                    leadingIcon = {
                                        Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(14.dp))
                                    },
                                    label = { Text("只读预览", fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    ),
                                    modifier = Modifier.testTag("mode_preview_chip")
                                )

                                FilterChip(
                                    selected = isEditMode,
                                    onClick = { isEditMode = true },
                                    leadingIcon = {
                                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                                    },
                                    label = { Text("编辑模式", fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    modifier = Modifier.testTag("mode_edit_chip")
                                )

                                if (!isEditMode && isStructuredCode) {
                                    FilterChip(
                                        selected = isFormattedPreview,
                                        onClick = { isFormattedPreview = !isFormattedPreview },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Code,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        },
                                        label = { Text("${detectedLanguage.label}格式化", fontSize = 12.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        modifier = Modifier.testTag("format_code_chip")
                                    )
                                }

                                FilterChip(
                                    selected = isWordWrap,
                                    onClick = { isWordWrap = !isWordWrap },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.WrapText,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    },
                                    label = { Text("自动换行", fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer
                                    ),
                                    modifier = Modifier.testTag("word_wrap_chip")
                                )

                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (fontSizeSp.roundToInt() != 13) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    modifier = Modifier
                                        .height(32.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            if (fontSizeSp != 13f) {
                                                fontSizeSp = 13f
                                                showZoomOverlay = true
                                                Toast.makeText(context, "已重置字体大小为 13sp", Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, "双指缩放文本区域可调节字体大小", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                        .semantics {
                                            contentDescription = "当前字号 ${fontSizeSp.roundToInt()}sp，点击重置"
                                        }
                                        .testTag("font_size_chip")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.FormatSize,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "${fontSizeSp.roundToInt()}sp",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(4.dp))

                            IconButton(
                                onClick = { loadFile() },
                                enabled = !isLoading,
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("editor_reload_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "重新加载", modifier = Modifier.size(18.dp))
                            }
                        }

                        // Search Bar (if expanded)
                        AnimatedVisibility(visible = showSearchBar) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = {
                                        searchQuery = it
                                        currentMatchIndex = 0
                                    },
                                    placeholder = { Text("在文件中查找...", fontSize = 13.sp) },
                                    singleLine = true,
                                    textStyle = TextStyle(fontSize = 13.sp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surface
                                    )
                                )

                                Spacer(modifier = Modifier.width(8.dp))

                                if (searchQuery.isNotBlank()) {
                                    Text(
                                        text = if (matches.isNotEmpty()) "${currentMatchIndex + 1}/${matches.size}" else "0/0",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    IconButton(
                                        onClick = {
                                            if (matches.isNotEmpty()) {
                                                currentMatchIndex = (currentMatchIndex - 1 + matches.size) % matches.size
                                            }
                                        },
                                        enabled = matches.isNotEmpty(),
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Prev")
                                    }

                                    IconButton(
                                        onClick = {
                                            if (matches.isNotEmpty()) {
                                                currentMatchIndex = (currentMatchIndex + 1) % matches.size
                                            }
                                        },
                                        enabled = matches.isNotEmpty(),
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next")
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        showSearchBar = false
                                        searchQuery = ""
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Close Search", modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        HorizontalDivider()
                    }
                }

                // Editor Content Area
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                ) {
                    val viewportHeightPx = constraints.maxHeight
                    val viewportWidthPx = constraints.maxWidth

                    if (isLoading) {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "正在读取远端文件内容...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (errorMessage != null) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "读取文件失败",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = errorMessage ?: "",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = { loadFile() }) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("重试加载")
                            }
                        }
                    } else {
                        val verticalScrollState = rememberScrollState()
                        val horizontalScrollState = rememberScrollState()
                        val textMeasurer = rememberTextMeasurer(cacheSize = 128)
                        var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

                        val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                        val onSurfaceColor = MaterialTheme.colorScheme.onSurface
                        val syntaxPalette = remember(isDarkTheme, onSurfaceColor) {
                            if (isDarkTheme) {
                                SyntaxHighlightPalette.dark(onSurfaceColor)
                            } else {
                                SyntaxHighlightPalette.light(onSurfaceColor)
                            }
                        }
                        val previewAnnotatedText = remember(
                            displayContent,
                            detectedLanguage,
                            isEditMode,
                            syntaxPalette,
                            matches,
                            searchQuery,
                            currentMatchIndex
                        ) {
                            if (isEditMode || displayContent.isEmpty()) {
                                null
                            } else {
                                buildHighlightedCodeText(
                                    text = displayContent,
                                    language = detectedLanguage,
                                    palette = syntaxPalette,
                                    searchMatches = matches,
                                    searchQueryLength = searchQuery.length,
                                    activeMatchIndex = currentMatchIndex
                                )
                            }
                        }

                        val scaledLineHeightSp = (fontSizeSp * 1.54f)
                        val lineNumberFontSizeSp = (fontSizeSp * 0.92f).coerceIn(7.5f, 28f)
                        val lineNumberColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        val lineNumberStyle = remember(lineNumberFontSizeSp, lineNumberColor) {
                            TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = lineNumberFontSizeSp.sp,
                                color = lineNumberColor
                            )
                        }
                        val gutterWidthDp = remember(lineCount, lineNumberStyle, density) {
                            val sampleDigits = "9".repeat(lineCount.toString().length.coerceAtLeast(2))
                            val measuredSample = textMeasurer.measure(
                                text = sampleDigits,
                                style = lineNumberStyle
                            )
                            val measuredDp = with(density) { measuredSample.size.width.toDp() }
                            (measuredDp + 16.dp).coerceAtLeast(40.dp)
                        }

                        val verticalPadPx = with(density) { 12.dp.toPx() }
                        val textHeightPx = textLayoutResult?.size?.height ?: 0
                        val contentTotalHeightPx = maxOf(
                            viewportHeightPx,
                            textHeightPx + (verticalPadPx * 2f).roundToInt()
                        )
                        val contentTotalHeightDp = with(density) { contentTotalHeightPx.toDp() }
                        val editorMinHeightDp = with(density) {
                            (viewportHeightPx - (verticalPadPx * 2f).roundToInt())
                                .coerceAtLeast(120)
                                .toDp()
                        }

                        LaunchedEffect(showSearchBar, matches, currentMatchIndex, displayContent) {
                            if (showSearchBar && matches.isNotEmpty()) {
                                val layout = textLayoutResult ?: return@LaunchedEffect
                                val matchOffset = matches.getOrNull(currentMatchIndex) ?: return@LaunchedEffect
                                val safeOffset = matchOffset.coerceIn(0, layout.layoutInput.text.length)
                                val visualLine = layout.getLineForOffset(safeOffset)
                                    .coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))
                                val targetY = (verticalPadPx + layout.getLineTop(visualLine) - viewportHeightPx / 3f)
                                    .roundToInt()
                                    .coerceAtLeast(0)
                                verticalScrollState.animateScrollTo(targetY)
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        var wasMultiTouch = false
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val pressedCount = event.changes.count { it.pressed }
                                            if (pressedCount >= 2) {
                                                wasMultiTouch = true
                                                isPinching = true
                                                showZoomOverlay = true
                                                val zoom = event.calculateZoom()
                                                if (zoom.isFinite() && zoom > 0f && abs(zoom - 1f) > 0.002f) {
                                                    fontSizeSp = (fontSizeSp * zoom).coerceIn(8f, 32f)
                                                }
                                                event.changes.forEach { it.consume() }
                                            } else if (wasMultiTouch) {
                                                event.changes.forEach { it.consume() }
                                                if (pressedCount == 0) {
                                                    isPinching = false
                                                    break
                                                }
                                            } else if (pressedCount == 0) {
                                                break
                                            }
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(verticalScrollState)
                            ) {
                                // Line Number Column (aligned dynamically to wrapped/unwrapped text lines)
                                Canvas(
                                    modifier = Modifier
                                        .width(gutterWidthDp)
                                        .height(contentTotalHeightDp)
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                ) {
                                    val layout = textLayoutResult
                                    if (layout != null && layout.lineCount > 0) {
                                        val textLen = layout.layoutInput.text.length
                                        val visibleTop = verticalScrollState.value.toFloat() - 120f
                                        val visibleBottom = verticalScrollState.value.toFloat() + viewportHeightPx + 120f
                                        val rightPadPx = 8.dp.toPx()
                                        val minLeftPadPx = 2.dp.toPx()

                                        for (idx in logicalLineStartOffsets.indices) {
                                            val startOffset = logicalLineStartOffsets[idx].coerceIn(0, textLen)
                                            val visualLine = layout.getLineForOffset(startOffset)
                                                .coerceIn(0, layout.lineCount - 1)
                                            val lineTop = verticalPadPx + layout.getLineTop(visualLine)
                                            val lineBottom = verticalPadPx + layout.getLineBottom(visualLine)
                                            if (lineBottom < visibleTop) continue
                                            if (lineTop > visibleBottom) break

                                            val measured = textMeasurer.measure(
                                                text = "${idx + 1}",
                                                style = lineNumberStyle
                                            )
                                            val y = lineTop + ((lineBottom - lineTop) - measured.size.height) / 2f
                                            val x = (size.width - rightPadPx - measured.size.width)
                                                .coerceAtLeast(minLeftPadPx)
                                            drawText(
                                                textLayoutResult = measured,
                                                topLeft = Offset(x, y)
                                            )
                                        }
                                    }
                                }

                                // Subtle Divider between line numbers and code
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(contentTotalHeightDp)
                                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                )

                                // Main Text Editor / Viewer
                                val textContainerModifier = if (isWordWrap) {
                                    Modifier.weight(1f)
                                } else {
                                    Modifier
                                        .weight(1f)
                                        .horizontalScroll(horizontalScrollState)
                                }

                                val minUnwrappedWidthDp = with(density) {
                                    (viewportWidthPx - gutterWidthDp.toPx() - 1.dp.toPx() - 24.dp.toPx())
                                        .coerceAtLeast(0f)
                                        .toDp()
                                }

                                Box(
                                    modifier = textContainerModifier.padding(12.dp)
                                ) {
                                    if (isEditMode) {
                                        BasicTextField(
                                            value = content,
                                            onValueChange = { content = it },
                                            textStyle = TextStyle(
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = fontSizeSp.sp,
                                                lineHeight = scaledLineHeightSp.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            onTextLayout = { textLayoutResult = it },
                                            modifier = if (isWordWrap) {
                                                Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = editorMinHeightDp)
                                            } else {
                                                Modifier
                                                    .defaultMinSize(
                                                        minWidth = minUnwrappedWidthDp,
                                                        minHeight = editorMinHeightDp
                                                    )
                                            }
                                        )
                                    } else {
                                        SelectionContainer {
                                            if (previewAnnotatedText != null) {
                                                Text(
                                                    text = previewAnnotatedText,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = fontSizeSp.sp,
                                                    lineHeight = scaledLineHeightSp.sp,
                                                    softWrap = isWordWrap,
                                                    onTextLayout = { textLayoutResult = it },
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    modifier = if (isWordWrap) {
                                                        Modifier.fillMaxWidth()
                                                    } else {
                                                        Modifier.defaultMinSize(minWidth = minUnwrappedWidthDp)
                                                    }
                                                )
                                            } else {
                                                Text(
                                                    text = "(文件内容为空)",
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = fontSizeSp.sp,
                                                    lineHeight = scaledLineHeightSp.sp,
                                                    softWrap = isWordWrap,
                                                    onTextLayout = { textLayoutResult = it },
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                                    modifier = if (isWordWrap) {
                                                        Modifier.fillMaxWidth()
                                                    } else {
                                                        Modifier.defaultMinSize(minWidth = minUnwrappedWidthDp)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Floating font size feedback indicator during pinch-to-zoom
                            androidx.compose.animation.AnimatedVisibility(
                                visible = showZoomOverlay,
                                enter = fadeIn(),
                                exit = fadeOut(),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 16.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f),
                                    tonalElevation = 4.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.FormatSize,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = MaterialTheme.colorScheme.inverseOnSurface
                                        )
                                        Text(
                                            text = "字号 ${fontSizeSp.roundToInt()}sp",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.inverseOnSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Unsaved Changes Confirmation Dialog
    if (showUnsavedChangesDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedChangesDialog = false },
            icon = {
                Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            title = { Text("未保存的更改", fontWeight = FontWeight.Bold) },
            text = {
                Text("您对【${file.name}】进行了一些修改，退出后这些更改将会丢失。确定要放弃修改吗？", fontSize = 14.sp)
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUnsavedChangesDialog = false
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("放弃修改并退出")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        showUnsavedChangesDialog = false
                        saveContent()
                    }
                ) {
                    Text("保存并退出")
                }
            }
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    return when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
