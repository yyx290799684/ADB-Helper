package com.yangyx.adbhelper.widget

import android.content.Context
import com.yangyx.adbhelper.R

/**
 * 小部件支持的快捷操作动作类型枚举定义
 */
enum class WidgetActionType(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconResId: Int,
    val description: String
) {
    LOCK("LOCK", "锁屏", "关屏休眠", R.drawable.ic_widget_power, "发送电源/锁屏键"),
    SCREENSHOT("SCREENSHOT", "截屏", "捕获画面", R.drawable.ic_widget_screenshot, "远端截屏并保存相册"),
    MIRROR("MIRROR", "投屏", "启动镜像", R.drawable.ic_widget_screen, "启动Scrcpy高清屏幕投屏"),
    HOME("HOME", "主页", "桌面直达", R.drawable.ic_widget_home, "发送返回桌面Home键"),
    MUTE("MUTE", "静音", "媒体静音", R.drawable.ic_widget_mute, "远端媒体音量一键静音切换"),
    BACK("BACK", "返回", "返回上级", R.drawable.ic_widget_back, "发送返回Back键"),
    RECENTS("RECENTS", "多任务", "后台切换", R.drawable.ic_widget_recents, "呼出多任务后台"),
    NOTIFICATIONS("NOTIFICATIONS", "通知", "下拉通知", R.drawable.ic_widget_notification, "展开下拉系统通知栏"),
    FILE_EXPLORER("FILE_EXPLORER", "文件", "浏览传输", R.drawable.ic_widget_folder, "进入App文件管理器"),
    TERMINAL("TERMINAL", "终端", "命令行", R.drawable.ic_widget_terminal, "进入App终端命令行"),
    VOLUME_DOWN("VOLUME_DOWN", "音量-", "减小音量", R.drawable.ic_widget_volume_down, "降低远端媒体音量"),
    VOLUME_UP("VOLUME_UP", "音量+", "增大音量", R.drawable.ic_widget_volume_up, "提高远端媒体音量"),
    SCREEN_OFF("SCREEN_OFF", "息屏", "关闭屏幕", R.drawable.ic_widget_power, "熄灭远端屏幕"),
    WAKEUP("WAKEUP", "唤醒", "点亮屏幕", R.drawable.ic_widget_bolt, "点亮唤醒远端屏幕"),
    PLAY_PAUSE("PLAY_PAUSE", "播放/暂停", "媒体播放", R.drawable.ic_widget_play, "智能切换媒体播放与暂停"),
    MEDIA_PREVIOUS("MEDIA_PREVIOUS", "上一首", "音乐切换", R.drawable.ic_widget_skip_previous, "切换上一首音乐"),
    MEDIA_NEXT("MEDIA_NEXT", "下一首", "音乐切换", R.drawable.ic_widget_skip_next, "切换下一首音乐"),
    TOGGLE_BLUETOOTH("TOGGLE_BLUETOOTH", "蓝牙", "开关蓝牙", R.drawable.ic_widget_bluetooth, "一键开启或关闭远端蓝牙"),
    SILENT_MODE("SILENT_MODE", "静音模式", "铃声静音", R.drawable.ic_widget_silent_mode, "一键开关远端手机静音模式(响铃/静音)"),
    DO_NOT_DISTURB("DO_NOT_DISTURB", "勿扰", "开关勿扰", R.drawable.ic_widget_dnd, "一键开启或关闭远端勿扰模式");

    companion object {
        fun fromId(id: String?, default: WidgetActionType = LOCK): WidgetActionType {
            if (id.isNullOrBlank()) return default
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: default
        }

        fun fromIdOrNull(id: String?): WidgetActionType? {
            if (id.isNullOrBlank()) return null
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
        }
    }
}

data class WidgetActionVisual(
    val iconResId: Int,
    val title: String,
    val subtitle: String
)

fun resolveWidgetActionVisual(
    action: WidgetActionType,
    is2x2: Boolean
): WidgetActionVisual {
    return when (action) {
        WidgetActionType.PLAY_PAUSE -> {
            val isPlaying = WidgetStateHolder.isMediaPlaying
            WidgetActionVisual(
                iconResId = if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                title = if (isPlaying) "暂停" else "播放",
                subtitle = if (isPlaying) "暂停播放" else "继续播放"
            )
        }
        WidgetActionType.TOGGLE_BLUETOOTH -> {
            val isOn = WidgetStateHolder.isBluetoothOn
            WidgetActionVisual(
                iconResId = if (isOn == true) R.drawable.ic_widget_bluetooth_on else R.drawable.ic_widget_bluetooth,
                title = if (is2x2) {
                    when (isOn) {
                        true -> "蓝牙·开"
                        false -> "蓝牙·关"
                        null -> action.title
                    }
                } else {
                    action.title
                },
                subtitle = when (isOn) {
                    true -> "已开启"
                    false -> "已关闭"
                    null -> action.subtitle
                }
            )
        }
        WidgetActionType.SILENT_MODE -> {
            val isOn = WidgetStateHolder.isSilentModeOn
            WidgetActionVisual(
                iconResId = if (isOn == true) R.drawable.ic_widget_silent_mode_on else R.drawable.ic_widget_silent_mode,
                title = if (is2x2) {
                    when (isOn) {
                        true -> "静音·开"
                        false -> "静音·关"
                        null -> action.title
                    }
                } else {
                    action.title
                },
                subtitle = when (isOn) {
                    true -> "已静音"
                    false -> "正常响铃"
                    null -> action.subtitle
                }
            )
        }
        WidgetActionType.DO_NOT_DISTURB -> {
            val isOn = WidgetStateHolder.isZenModeOn
            WidgetActionVisual(
                iconResId = if (isOn == true) R.drawable.ic_widget_dnd_on else R.drawable.ic_widget_dnd,
                title = if (is2x2) {
                    when (isOn) {
                        true -> "勿扰·开"
                        false -> "勿扰·关"
                        null -> action.title
                    }
                } else {
                    action.title
                },
                subtitle = when (isOn) {
                    true -> "已开启"
                    false -> "已关闭"
                    null -> action.subtitle
                }
            )
        }
        else -> WidgetActionVisual(
            iconResId = action.iconResId,
            title = action.title,
            subtitle = action.subtitle
        )
    }
}

/**
 * 小部件快捷按键配置持久化管理类
 * 快捷操作按每行 2 列排布，超过 4 个时在小部件快捷区域上下滚动显示更多操作。
 */
object WidgetPreferences {
    private const val PREFS_NAME = "adb_widget_action_preferences"

    const val MAX_WIDGET_ACTIONS = 16
    const val COLUMNS_PER_ROW = 2
    const val SINGLE_SCREEN_ACTION_LIMIT = 4

    private const val KEY_4X2_ACTIONS_LIST = "widget_4x2_actions_list"
    private const val KEY_2X2_ACTIONS_LIST = "widget_2x2_actions_list"

    // 旧版槽位存储键，用于平滑迁移用户已配置的快捷按键
    private const val KEY_4X2_SLOT_1 = "widget_4x2_slot_1"
    private const val KEY_4X2_SLOT_2 = "widget_4x2_slot_2"
    private const val KEY_4X2_SLOT_3 = "widget_4x2_slot_3"
    private const val KEY_4X2_SLOT_4 = "widget_4x2_slot_4"

    private const val KEY_2X2_SLOT_1 = "widget_2x2_slot_1"
    private const val KEY_2X2_SLOT_2 = "widget_2x2_slot_2"

    val DEFAULT_ACTIONS = listOf(
        WidgetActionType.LOCK,
        WidgetActionType.SCREENSHOT,
        WidgetActionType.MIRROR,
        WidgetActionType.HOME
    )

    fun get4x2Actions(context: Context): List<WidgetActionType> {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawList = sp.getString(KEY_4X2_ACTIONS_LIST, null)
        if (!rawList.isNullOrBlank()) {
            val parsed = parseActionList(rawList)
            if (parsed.isNotEmpty()) return parsed
        }

        // 平滑迁移旧版 4 个固定槽位配置
        val hasLegacy = sp.contains(KEY_4X2_SLOT_1) ||
            sp.contains(KEY_4X2_SLOT_2) ||
            sp.contains(KEY_4X2_SLOT_3) ||
            sp.contains(KEY_4X2_SLOT_4)

        val initial = if (hasLegacy) {
            listOf(
                WidgetActionType.fromId(sp.getString(KEY_4X2_SLOT_1, WidgetActionType.LOCK.id), WidgetActionType.LOCK),
                WidgetActionType.fromId(sp.getString(KEY_4X2_SLOT_2, WidgetActionType.SCREENSHOT.id), WidgetActionType.SCREENSHOT),
                WidgetActionType.fromId(sp.getString(KEY_4X2_SLOT_3, WidgetActionType.MIRROR.id), WidgetActionType.MIRROR),
                WidgetActionType.fromId(sp.getString(KEY_4X2_SLOT_4, WidgetActionType.HOME.id), WidgetActionType.HOME)
            )
        } else {
            DEFAULT_ACTIONS
        }

        if (hasLegacy) {
            set4x2Actions(context, initial)
        }
        return initial
    }

    fun set4x2Actions(context: Context, actions: List<WidgetActionType>) {
        val sanitized = actions.take(MAX_WIDGET_ACTIONS).ifEmpty { DEFAULT_ACTIONS }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_4X2_ACTIONS_LIST, sanitized.joinToString(",") { it.id })
            .apply()
    }

    fun set4x2Action(context: Context, slotIndex: Int, action: WidgetActionType) {
        val current = get4x2Actions(context).toMutableList()
        if (slotIndex in current.indices) {
            current[slotIndex] = action
            set4x2Actions(context, current)
        } else if (current.size < MAX_WIDGET_ACTIONS) {
            current.add(action)
            set4x2Actions(context, current)
        }
    }

    fun add4x2Action(context: Context, action: WidgetActionType): Boolean {
        val current = get4x2Actions(context).toMutableList()
        if (current.size >= MAX_WIDGET_ACTIONS) return false
        current.add(action)
        set4x2Actions(context, current)
        return true
    }

    fun remove4x2Action(context: Context, slotIndex: Int): Boolean {
        val current = get4x2Actions(context).toMutableList()
        if (current.size <= 1 || slotIndex !in current.indices) return false
        current.removeAt(slotIndex)
        set4x2Actions(context, current)
        return true
    }

    fun get2x2Actions(context: Context): List<WidgetActionType> {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawList = sp.getString(KEY_2X2_ACTIONS_LIST, null)
        if (!rawList.isNullOrBlank()) {
            val parsed = parseActionList(rawList)
            if (parsed.isNotEmpty()) return parsed
        }

        // 平滑迁移旧版 2 个槽位到每页 4 个按钮
        val hasLegacy = sp.contains(KEY_2X2_SLOT_1) || sp.contains(KEY_2X2_SLOT_2)
        val initial = if (hasLegacy) {
            val slot1 = WidgetActionType.fromId(sp.getString(KEY_2X2_SLOT_1, WidgetActionType.LOCK.id), WidgetActionType.LOCK)
            val slot2 = WidgetActionType.fromId(sp.getString(KEY_2X2_SLOT_2, WidgetActionType.SCREENSHOT.id), WidgetActionType.SCREENSHOT)
            listOf(slot1, slot2, WidgetActionType.MIRROR, WidgetActionType.HOME)
        } else {
            DEFAULT_ACTIONS
        }

        if (hasLegacy) {
            set2x2Actions(context, initial)
        }
        return initial
    }

    fun set2x2Actions(context: Context, actions: List<WidgetActionType>) {
        val sanitized = actions.take(MAX_WIDGET_ACTIONS).ifEmpty { DEFAULT_ACTIONS }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_2X2_ACTIONS_LIST, sanitized.joinToString(",") { it.id })
            .apply()
    }

    fun set2x2Action(context: Context, slotIndex: Int, action: WidgetActionType) {
        val current = get2x2Actions(context).toMutableList()
        if (slotIndex in current.indices) {
            current[slotIndex] = action
            set2x2Actions(context, current)
        } else if (current.size < MAX_WIDGET_ACTIONS) {
            current.add(action)
            set2x2Actions(context, current)
        }
    }

    fun add2x2Action(context: Context, action: WidgetActionType): Boolean {
        val current = get2x2Actions(context).toMutableList()
        if (current.size >= MAX_WIDGET_ACTIONS) return false
        current.add(action)
        set2x2Actions(context, current)
        return true
    }

    fun remove2x2Action(context: Context, slotIndex: Int): Boolean {
        val current = get2x2Actions(context).toMutableList()
        if (current.size <= 1 || slotIndex !in current.indices) return false
        current.removeAt(slotIndex)
        set2x2Actions(context, current)
        return true
    }

    fun resetToDefaults(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    private fun parseActionList(raw: String): List<WidgetActionType> {
        return raw.split(",")
            .mapNotNull { WidgetActionType.fromIdOrNull(it.trim()) }
            .take(MAX_WIDGET_ACTIONS)
    }
}
