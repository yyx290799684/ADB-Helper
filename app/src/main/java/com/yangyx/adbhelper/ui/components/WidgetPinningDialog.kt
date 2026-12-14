package com.yangyx.adbhelper.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yangyx.adbhelper.widget.WidgetActionType
import com.yangyx.adbhelper.widget.WidgetPreferences
import com.yangyx.adbhelper.widget.WidgetUpdateHelper

@Composable
fun WidgetPinningDialog(
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val isPinSupported = WidgetUpdateHelper.isPinWidgetSupported(context)

    var selectedTab by remember { mutableIntStateOf(0) } // 0: 快捷操作配置, 1: 一键添加与使用指南

    // 状态配置
    var actions4x2 by remember { mutableStateOf(WidgetPreferences.get4x2Actions(context)) }
    var actions2x2 by remember { mutableStateOf(WidgetPreferences.get2x2Actions(context)) }

    // 选择动作弹窗: editingSlotIndex >= 0 表示修改指定槽位；-1 表示新增一个按键
    var editingSlotType by remember { mutableStateOf<String?>(null) } // "4x2" or "2x2"
    var editingSlotIndex by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = {
            Icon(
                imageVector = Icons.Default.Widgets,
                contentDescription = "桌面小部件图标",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
        },
        title = {
            Text(
                text = "桌面小部件与快捷操作",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                TabRow(
                    selectedTabIndex = selectedTab,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        modifier = Modifier.testTag("widget_tab_config"),
                        text = { Text("按键配置", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.testTag("widget_tab_guide"),
                        text = { Text("添加小部件", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (selectedTab == 0) {
                    Text(
                        text = "快捷操作按每行 2 列排列，超过 4 个时可在小部件快捷区域直接上下滚动；点击任意位置即可指定对应按钮。",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // 4x2 配置区
                    WidgetActionConfigSection(
                        title = "4×2 控制中心",
                        widgetType = "4x2",
                        actions = actions4x2,
                        onSlotClick = { index ->
                            editingSlotType = "4x2"
                            editingSlotIndex = index
                        },
                        onRemoveSlot = { index ->
                            if (WidgetPreferences.remove4x2Action(context, index)) {
                                actions4x2 = WidgetPreferences.get4x2Actions(context)
                                WidgetUpdateHelper.updateAllWidgets(context)
                            }
                        },
                        onAddClick = {
                            editingSlotType = "4x2"
                            editingSlotIndex = -1
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // 2x2 配置区
                    WidgetActionConfigSection(
                        title = "2×2 快捷卡片",
                        widgetType = "2x2",
                        actions = actions2x2,
                        onSlotClick = { index ->
                            editingSlotType = "2x2"
                            editingSlotIndex = index
                        },
                        onRemoveSlot = { index ->
                            if (WidgetPreferences.remove2x2Action(context, index)) {
                                actions2x2 = WidgetPreferences.get2x2Actions(context)
                                WidgetUpdateHelper.updateAllWidgets(context)
                            }
                        },
                        onAddClick = {
                            editingSlotType = "2x2"
                            editingSlotIndex = -1
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = {
                            WidgetPreferences.resetToDefaults(context)
                            actions4x2 = WidgetPreferences.get4x2Actions(context)
                            actions2x2 = WidgetPreferences.get2x2Actions(context)
                            WidgetUpdateHelper.updateAllWidgets(context)
                            Toast.makeText(context, "已恢复默认快捷按键配置", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("reset_widget_actions_button"),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "恢复默认",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("恢复默认按键配置", fontSize = 12.sp)
                    }
                } else {
                    // TAB 1: 一键添加与使用指南
                    Text(
                        text = "支持 2×2 与 4×2 两种尺寸。未连接时展示最近设备一键连通；连接后快捷操作区按每行 2 列显示，超过 4 个支持上下滚动查看更多。",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // 2x2
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "2×2 紧凑型快捷卡片",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "显示最近设备快速连接；连通后顶部保留设备信息与断开按钮，下方快捷操作按 2 列一行排列（超过 4 个支持上下滚动）。",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
                            )
                            if (isPinSupported) {
                                FilledTonalButton(
                                    onClick = {
                                        val success = WidgetUpdateHelper.requestPinWidget(context, true)
                                        if (success) {
                                            Toast.makeText(context, "已发起添加 2×2 小部件，请在桌面弹窗中允许", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "启动器未响应，请使用下方桌面手动添加方式", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("pin_widget_2x2_button"),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.AddCircle,
                                        contentDescription = "添加2x2小部件",
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("一键添加 2×2 小部件到桌面", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // 4x2
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "4×2 全功能控制中心",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "双栏仪表盘：左侧设备快连/状态监控，右侧快捷操作磁贴按 2 列一行排列（超过 4 个支持上下滚动）。",
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
                            )
                            if (isPinSupported) {
                                FilledTonalButton(
                                    onClick = {
                                        val success = WidgetUpdateHelper.requestPinWidget(context, false)
                                        if (success) {
                                            Toast.makeText(context, "已发起添加 4×2 小部件，请在桌面弹窗中允许", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "启动器未响应，请使用下方桌面手动添加方式", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("pin_widget_4x2_button"),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.AddCircle,
                                        contentDescription = "添加4x2小部件",
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("一键添加 4×2 小部件到桌面", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // 查找指南
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Info,
                                    contentDescription = "提示",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "HyperOS / Android 桌面查找路径",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "• 小米澎湃OS (HyperOS) / MIUI：\n桌面双指捏合 ➔ 点击「添加小部件」➔ 滑到最下方「支持小部件应用」➔ 点击「安卓小部件」➔ 找到「ADB Helper」选择 2×2 或 4×2 拖出。\n\n• 原生 Android 及其他手机：\n长按桌面空白处 ➔ 点击「微件 / 小部件」➔ 找到「ADB Helper」长按拖放到桌面。",
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismissRequest,
                modifier = Modifier.testTag("widget_dialog_done_button")
            ) {
                Text("完成")
            }
        }
    )

    // 选择按键动作的二级弹窗（支持修改指定位置 或 新增按键）
    val activeType = editingSlotType
    if (activeType != null) {
        val currentList = if (activeType == "4x2") actions4x2 else actions2x2
        val isAdding = editingSlotIndex < 0
        val targetIndex = if (isAdding) currentList.size else editingSlotIndex
        val posNum = targetIndex + 1
        val widgetLabel = if (activeType == "4x2") "4×2" else "2×2"
        val currentSelected = if (!isAdding) currentList.getOrNull(editingSlotIndex) else null

        AlertDialog(
            onDismissRequest = { editingSlotType = null },
            title = {
                Text(
                    text = if (isAdding) {
                        "添加 $widgetLabel 按键 (位置 $posNum)"
                    } else {
                        "修改 $widgetLabel 位置 $posNum"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    WidgetActionType.entries.forEach { action ->
                        val isSelected = action == currentSelected
                        Surface(
                            onClick = {
                                if (isAdding) {
                                    val added = if (activeType == "4x2") {
                                        WidgetPreferences.add4x2Action(context, action)
                                    } else {
                                        WidgetPreferences.add2x2Action(context, action)
                                    }
                                    if (added) {
                                        if (activeType == "4x2") {
                                            actions4x2 = WidgetPreferences.get4x2Actions(context)
                                        } else {
                                            actions2x2 = WidgetPreferences.get2x2Actions(context)
                                        }
                                        WidgetUpdateHelper.updateAllWidgets(context)
                                        Toast.makeText(
                                            context,
                                            "已添加【${action.title}】到位置 $posNum",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                } else {
                                    if (activeType == "4x2") {
                                        WidgetPreferences.set4x2Action(context, editingSlotIndex, action)
                                        actions4x2 = WidgetPreferences.get4x2Actions(context)
                                    } else {
                                        WidgetPreferences.set2x2Action(context, editingSlotIndex, action)
                                        actions2x2 = WidgetPreferences.get2x2Actions(context)
                                    }
                                    WidgetUpdateHelper.updateAllWidgets(context)
                                    Toast.makeText(
                                        context,
                                        "已将位置 $posNum 设为【${action.title}】",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                editingSlotType = null
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .testTag("widget_picker_action_${action.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(id = action.iconResId),
                                        contentDescription = action.title,
                                        tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = action.title,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = action.description,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "已选中",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { editingSlotType = null },
                    modifier = Modifier.testTag("widget_picker_cancel_button")
                ) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun WidgetActionConfigSection(
    title: String,
    widgetType: String,
    actions: List<WidgetActionType>,
    onSlotClick: (Int) -> Unit,
    onRemoveSlot: (Int) -> Unit,
    onAddClick: () -> Unit
) {
    val rows = actions.chunked(WidgetPreferences.COLUMNS_PER_ROW)
    val isScrollable = actions.size > WidgetPreferences.SINGLE_SCREEN_ACTION_LIMIT

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("widget_config_card_$widgetType"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isScrollable) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                ) {
                    Text(
                        text = if (isScrollable) {
                            "${actions.size}个 · 可上下滚动"
                        } else {
                            "${actions.size}个"
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isScrollable) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondary
                        },
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            rows.forEachIndexed { rowIndex, rowActions ->
                val rowOffset = rowIndex * WidgetPreferences.COLUMNS_PER_ROW
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (rowIndex < rows.lastIndex) 6.dp else 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowActions.getOrNull(0)?.let { action0 ->
                        val globalIdx = rowOffset
                        ActionSlotItem(
                            title = action0.title,
                            iconResId = action0.iconResId,
                            slotLabel = "位置${globalIdx + 1}",
                            canRemove = actions.size > 1,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("widget_slot_${widgetType}_$globalIdx"),
                            onClick = { onSlotClick(globalIdx) },
                            onRemove = { onRemoveSlot(globalIdx) }
                        )
                    }
                    val action1 = rowActions.getOrNull(1)
                    if (action1 != null) {
                        val globalIdx = rowOffset + 1
                        ActionSlotItem(
                            title = action1.title,
                            iconResId = action1.iconResId,
                            slotLabel = "位置${globalIdx + 1}",
                            canRemove = actions.size > 1,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("widget_slot_${widgetType}_$globalIdx"),
                            onClick = { onSlotClick(globalIdx) },
                            onRemove = { onRemoveSlot(globalIdx) }
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (actions.size < WidgetPreferences.MAX_WIDGET_ACTIONS) {
                val nextPos = actions.size + 1
                FilledTonalButton(
                    onClick = onAddClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 42.dp)
                        .testTag("add_action_${widgetType}_button"),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "添加按键",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "添加按键 (位置 $nextPos)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                Text(
                    text = "已达最大数量 (${WidgetPreferences.MAX_WIDGET_ACTIONS} 个)",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }
}

@Composable
private fun ActionSlotItem(
    title: String,
    iconResId: Int,
    slotLabel: String,
    canRemove: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .heightIn(min = 52.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 7.dp, horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = slotLabel,
                    fontSize = 9.sp,
                    color = MaterialTheme.colorScheme.outline
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        painter = painterResource(id = iconResId),
                        contentDescription = title,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = title,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (canRemove) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "删除$slotLabel",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }
    }
}
