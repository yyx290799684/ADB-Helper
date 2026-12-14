package com.yangyx.adbhelper.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import com.yangyx.adbhelper.MainActivity
import com.yangyx.adbhelper.R
import com.yangyx.adbhelper.data.AppDatabase
import com.yangyx.adbhelper.data.entity.DeviceEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object WidgetUpdateHelper {

    private val helperScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    const val ACTION_WIDGET_MIRROR = "com.yangyx.adbhelper.widget.ACTION_MIRROR"
    const val ACTION_WIDGET_FILE = "com.yangyx.adbhelper.widget.ACTION_FILE"
    const val ACTION_WIDGET_TERMINAL = "com.yangyx.adbhelper.widget.ACTION_TERMINAL"
    const val ACTION_WIDGET_OPEN_DEVICE = "com.yangyx.adbhelper.widget.ACTION_OPEN_DEVICE"
    const val ACTION_WIDGET_START_SCAN = "com.yangyx.adbhelper.widget.ACTION_START_SCAN"
    const val ACTION_WIDGET_HEALTH_CHECK = "com.yangyx.adbhelper.widget.ACTION_HEALTH_CHECK"
    const val ACTION_WIDGET_EXPIRE_SCAN = "com.yangyx.adbhelper.widget.ACTION_EXPIRE_SCAN"

    private const val PREFS_CACHE = "adb_widget_cached_devices"
    private const val KEY_CACHED_DEVICES_JSON = "cached_devices_json"
    private const val KEY_SCANNED_DEVICES_JSON = "scanned_devices_json"
    private const val KEY_LAST_SCAN_TIME = "last_scan_time"
    private const val KEY_WIDGET_IS_CONNECTED = "widget_is_connected"
    private const val KEY_WIDGET_CONN_NAME = "widget_conn_name"
    private const val KEY_WIDGET_CONN_IP = "widget_conn_ip"
    private const val KEY_WIDGET_CONN_PORT = "widget_conn_port"
    private const val KEY_WIDGET_CONN_SERIAL = "widget_conn_serial"
    private const val KEY_WIDGET_CONN_IS_USB = "widget_conn_is_usb"

    data class WidgetPersistedConnection(
        val name: String,
        val ip: String,
        val port: Int,
        val serialNo: String,
        val isUsb: Boolean
    )

    fun saveWidgetConnectedSnapshot(
        context: Context,
        name: String,
        ip: String,
        port: Int,
        serialNo: String,
        isUsb: Boolean = false
    ) {
        try {
            val cleanIp = ip.substringBefore(":").trim()
            val cleanPort = if (port > 0) port else (ip.substringAfter(":", "5555").toIntOrNull() ?: 5555)
            context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_WIDGET_IS_CONNECTED, true)
                .putString(KEY_WIDGET_CONN_NAME, name)
                .putString(KEY_WIDGET_CONN_IP, cleanIp)
                .putInt(KEY_WIDGET_CONN_PORT, cleanPort)
                .putString(KEY_WIDGET_CONN_SERIAL, serialNo)
                .putBoolean(KEY_WIDGET_CONN_IS_USB, isUsb)
                .apply()
        } catch (_: Exception) {}
    }

    fun loadWidgetConnectedSnapshot(context: Context): WidgetPersistedConnection? {
        return try {
            val sp = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            if (!sp.getBoolean(KEY_WIDGET_IS_CONNECTED, false)) return null
            val ip = sp.getString(KEY_WIDGET_CONN_IP, "") ?: ""
            val name = sp.getString(KEY_WIDGET_CONN_NAME, "") ?: ""
            val port = sp.getInt(KEY_WIDGET_CONN_PORT, 5555)
            val serial = sp.getString(KEY_WIDGET_CONN_SERIAL, "") ?: ""
            val isUsb = sp.getBoolean(KEY_WIDGET_CONN_IS_USB, false)
            if (ip.isBlank() && serial.isBlank() && !isUsb) return null
            WidgetPersistedConnection(
                name = name,
                ip = ip,
                port = port,
                serialNo = serial,
                isUsb = isUsb
            )
        } catch (_: Exception) {
            null
        }
    }

    fun clearWidgetConnectedSnapshot(context: Context) {
        try {
            context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_WIDGET_IS_CONNECTED, false)
                .remove(KEY_WIDGET_CONN_NAME)
                .remove(KEY_WIDGET_CONN_IP)
                .remove(KEY_WIDGET_CONN_PORT)
                .remove(KEY_WIDGET_CONN_SERIAL)
                .remove(KEY_WIDGET_CONN_IS_USB)
                .apply()
        } catch (_: Exception) {}
    }

    fun saveDevicesToCache(context: Context, list: List<WidgetDeviceInfo>) {
        try {
            val jsonArray = org.json.JSONArray()
            for (d in list) {
                val obj = org.json.JSONObject().apply {
                    put("name", d.name)
                    put("ip", d.ip)
                    put("port", d.port)
                    put("serialNo", d.serialNo)
                    put("lastConnectedTime", d.lastConnectedTime)
                    put("isFavorite", d.isFavorite)
                    put("ipCount", d.ipCount)
                }
                jsonArray.put(obj)
            }
            context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CACHED_DEVICES_JSON, jsonArray.toString())
                .apply()
        } catch (_: Exception) {}
    }

    fun loadDevicesFromCache(context: Context): List<WidgetDeviceInfo> {
        return try {
            val sp = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            val jsonStr = sp.getString(KEY_CACHED_DEVICES_JSON, null) ?: return emptyList()
            val jsonArray = org.json.JSONArray(jsonStr)
            val list = mutableListOf<WidgetDeviceInfo>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                list.add(
                    WidgetDeviceInfo(
                        name = obj.optString("name", "Android 设备"),
                        ip = obj.optString("ip", ""),
                        port = obj.optInt("port", 5555),
                        serialNo = obj.optString("serialNo", ""),
                        lastConnectedTime = obj.optLong("lastConnectedTime", 0L),
                        isFavorite = obj.optBoolean("isFavorite", false),
                        ipCount = obj.optInt("ipCount", 1)
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveScannedDevicesToCache(context: Context, list: List<WidgetDeviceInfo>, timestamp: Long = System.currentTimeMillis()) {
        try {
            val jsonArray = org.json.JSONArray()
            for (d in list) {
                val obj = org.json.JSONObject().apply {
                    put("name", d.name)
                    put("ip", d.ip)
                    put("port", d.port)
                    put("serialNo", d.serialNo)
                    put("lastConnectedTime", d.lastConnectedTime)
                    put("isFavorite", d.isFavorite)
                    put("ipCount", d.ipCount)
                }
                jsonArray.put(obj)
            }
            context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SCANNED_DEVICES_JSON, jsonArray.toString())
                .putLong(KEY_LAST_SCAN_TIME, timestamp)
                .apply()
        } catch (_: Exception) {}
    }

    fun loadScannedDevicesFromCache(context: Context): List<WidgetDeviceInfo> {
        return try {
            val sp = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            val lastScanTime = sp.getLong(KEY_LAST_SCAN_TIME, 0L)
            if (lastScanTime > 0L && System.currentTimeMillis() - lastScanTime >= WidgetStateHolder.SCAN_EXPIRATION_MILLIS) {
                // 扫描结果已超过 10 分钟有效期，清理缓存并返回空列表
                clearScannedDevicesCache(context)
                return emptyList()
            }
            val jsonStr = sp.getString(KEY_SCANNED_DEVICES_JSON, null) ?: return emptyList()
            val jsonArray = org.json.JSONArray(jsonStr)
            val list = mutableListOf<WidgetDeviceInfo>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                list.add(
                    WidgetDeviceInfo(
                        name = obj.optString("name", "ADB 设备"),
                        ip = obj.optString("ip", ""),
                        port = obj.optInt("port", 5555),
                        serialNo = obj.optString("serialNo", ""),
                        lastConnectedTime = obj.optLong("lastConnectedTime", 0L),
                        isFavorite = obj.optBoolean("isFavorite", false),
                        ipCount = obj.optInt("ipCount", 1)
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearScannedDevicesCache(context: Context) {
        try {
            context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_SCANNED_DEVICES_JSON)
                .remove(KEY_LAST_SCAN_TIME)
                .apply()
        } catch (_: Exception) {}
    }

    fun scheduleScanExpirationAlarm(context: Context, delayMillis: Long = WidgetStateHolder.SCAN_EXPIRATION_MILLIS) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return
            val intent = Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION_WIDGET_EXPIRE_SCAN
            }
            val pi = PendingIntent.getBroadcast(
                context,
                991,
                intent,
                getPendingIntentFlags()
            )
            val triggerAt = System.currentTimeMillis() + delayMillis
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                alarmManager.set(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (_: Exception) {}
    }

    fun scheduleConnectionHealthCheckAlarm(context: Context, delayMillis: Long = 10 * 60 * 1000L) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return
            val intent = Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION_WIDGET_HEALTH_CHECK
            }
            val pi = PendingIntent.getBroadcast(
                context,
                992,
                intent,
                getPendingIntentFlags()
            )
            val triggerAt = System.currentTimeMillis() + delayMillis
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                alarmManager.set(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (_: Exception) {}
    }

    fun cancelConnectionHealthCheckAlarm(context: Context) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return
            val intent = Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION_WIDGET_HEALTH_CHECK
            }
            val pi = PendingIntent.getBroadcast(
                context,
                992,
                intent,
                getPendingIntentFlags()
            )
            alarmManager.cancel(pi)
        } catch (_: Exception) {}
    }

    fun isPortReachable(ip: String, port: Int, timeoutMs: Int = 2500): Boolean {
        if (ip.isBlank() || port <= 0) return false
        return try {
            java.net.Socket().use { s ->
                s.connect(java.net.InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    @Volatile
    private var lastProcessRestartProbeTime: Long = 0L

    fun syncWithActiveAppConnection(context: Context? = null) {
        val vm = com.yangyx.adbhelper.ui.AdbViewModel.currentInstance
        if (vm != null) {
            val vmSession = vm.currentSession ?: vm.sessions.value.firstOrNull()
            if (vmSession != null && vmSession.connection.isConnected) {
                if (WidgetStateHolder.currentState != WidgetStateHolder.State.CONNECTED || WidgetStateHolder.activeSession !== vmSession) {
                    WidgetStateHolder.onConnected(
                        vmSession,
                        vmSession.deviceName,
                        "${vmSession.ip}:${vmSession.port}",
                        vm.sessions.value.size,
                        vmSession.serialNo
                    )
                    context?.let {
                        saveWidgetConnectedSnapshot(
                            it,
                            vmSession.deviceName,
                            vmSession.ip,
                            vmSession.port,
                            vmSession.serialNo,
                            vmSession.connection.isUsb
                        )
                    }
                }
            } else if (vmSession == null &&
                vm.connectionState.value is com.yangyx.adbhelper.ui.ConnectionState.Disconnected &&
                WidgetStateHolder.currentState == WidgetStateHolder.State.CONNECTED
            ) {
                WidgetStateHolder.onDisconnected()
                context?.let { clearWidgetConnectedSnapshot(it) }
            }
        } else if (context != null && WidgetStateHolder.currentState == WidgetStateHolder.State.DISCONNECTED) {
            val snapshot = loadWidgetConnectedSnapshot(context)
            if (snapshot != null) {
                WidgetStateHolder.restoreConnectedFromSnapshot(
                    name = snapshot.name.ifBlank { snapshot.ip },
                    ip = if (snapshot.isUsb) "USB" else "${snapshot.ip}:${snapshot.port}",
                    serial = snapshot.serialNo
                )
                val now = System.currentTimeMillis()
                if (now - lastProcessRestartProbeTime > 30_000L) {
                    lastProcessRestartProbeTime = now
                    val appCtx = context.applicationContext
                    helperScope.launch {
                        try {
                            val app = appCtx as? android.app.Application ?: return@launch
                            val adbVm = com.yangyx.adbhelper.ui.AdbViewModel.getOrCreate(app)
                            adbVm.performConnectionHealthCheck(appCtx, force = true)
                        } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    fun updateAllWidgets(context: Context) {
        helperScope.launch {
            ensureFallbackDeviceInfo(context)

            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return@launch

            // 1. 同步刷新 2x2 小部件 (通过 ids 与 ComponentName 全量更新，避免广播环路)
            val cn2x2 = ComponentName(context, QuickConnectWidgetProvider2x2::class.java)
            val views2x2 = build2x2Views(context)
            val ids2x2 = appWidgetManager.getAppWidgetIds(cn2x2)
            if (ids2x2 != null && ids2x2.isNotEmpty()) {
                try {
                    appWidgetManager.updateAppWidget(ids2x2, views2x2)
                    appWidgetManager.notifyAppWidgetViewDataChanged(ids2x2, R.id.lv_actions_2x2)
                } catch (_: Exception) {}
            }
            try {
                appWidgetManager.updateAppWidget(cn2x2, views2x2)
            } catch (_: Exception) {}

            // 2. 同步刷新 4x2 小部件
            val cn4x2 = ComponentName(context, ControlCenterWidgetProvider4x2::class.java)
            val views4x2 = build4x2Views(context)
            val ids4x2 = appWidgetManager.getAppWidgetIds(cn4x2)
            if (ids4x2 != null && ids4x2.isNotEmpty()) {
                try {
                    appWidgetManager.updateAppWidget(ids4x2, views4x2)
                    appWidgetManager.notifyAppWidgetViewDataChanged(ids4x2, R.id.lv_actions_4x2)
                } catch (_: Exception) {}
            }
            try {
                appWidgetManager.updateAppWidget(cn4x2, views4x2)
            } catch (_: Exception) {}
        }
    }

    fun removeDeletedDevice(context: Context, serialNo: String, ips: Set<String>) {
        WidgetStateHolder.removeDeletedDevice(serialNo, ips)
        saveDevicesToCache(context, WidgetStateHolder.recentDevices)
        updateAllWidgets(context)
    }

    private suspend fun ensureFallbackDeviceInfo(context: Context) {
        try {
            val db = AppDatabase.getDatabase(context)
            try {
                db.deviceDao().deletePlaceholderDevices()
            } catch (_: Exception) {}
            val allDevices = db.deviceDao().getAllDevicesDirect().filter {
                !it.name.startsWith("开放 ADB") && !it.name.startsWith("开放ADB")
            }
            if (allDevices.isEmpty()) {
                WidgetStateHolder.recentDevices = emptyList()
                saveDevicesToCache(context, emptyList())
                WidgetStateHolder.clearFallbackDeviceInfo()
                return
            }

            // 按物理设备（有序列号的按 serialNo 分组，无序列号的按设备名或 IP 分组）
            val withSerial = allDevices.filter { it.serialNo.isNotBlank() }
            val withoutSerial = allDevices.filter { it.serialNo.isBlank() }

            val deviceGroups = mutableListOf<WidgetDeviceInfo>()

            // 1. 有 serialNo 的物理设备分组
            withSerial.groupBy { it.serialNo }.forEach { (serial, ipRecords) ->
                val sortedIps = ipRecords.sortedWith(
                    compareByDescending<DeviceEntity> { it.lastConnectedTime }
                        .thenByDescending { it.isFavorite }
                        .thenBy { it.sortOrder }
                )
                val primary = sortedIps.first()
                val bestAlias = sortedIps.firstOrNull { it.aliasName.isNotBlank() }?.aliasName ?: ""
                val bestName = sortedIps.firstOrNull { it.name.isNotBlank() }?.name ?: ""
                val bestModel = sortedIps.firstOrNull { it.model.isNotBlank() }?.model ?: ""

                // 优先设备别名 > 真实设备名称 > 型号 > Android 设备
                val finalName = when {
                    bestAlias.isNotBlank() -> bestAlias
                    bestName.isNotBlank() -> bestName
                    bestModel.isNotBlank() -> bestModel
                    else -> "Android 设备"
                }

                deviceGroups.add(
                    WidgetDeviceInfo(
                        name = finalName,
                        ip = primary.ipAddress,
                        port = primary.port,
                        serialNo = serial,
                        lastConnectedTime = sortedIps.maxOfOrNull { it.lastConnectedTime } ?: primary.lastConnectedTime,
                        isFavorite = sortedIps.any { it.isFavorite },
                        ipCount = sortedIps.size
                    )
                )
            }

            // 2. 无 serialNo 的设备（按别名或名称分组）
            withoutSerial.groupBy {
                when {
                    it.aliasName.isNotBlank() -> "alias_${it.aliasName}"
                    it.name.isNotBlank() -> "name_${it.name}"
                    else -> "ip_${it.ipAddress}_${it.port}"
                }
            }.forEach { (_, ipRecords) ->
                val sortedIps = ipRecords.sortedWith(
                    compareByDescending<DeviceEntity> { it.lastConnectedTime }
                        .thenByDescending { it.isFavorite }
                )
                val primary = sortedIps.first()
                val bestAlias = sortedIps.firstOrNull { it.aliasName.isNotBlank() }?.aliasName ?: ""
                val bestName = sortedIps.firstOrNull { it.name.isNotBlank() }?.name ?: ""
                val bestModel = sortedIps.firstOrNull { it.model.isNotBlank() }?.model ?: ""

                val finalName = when {
                    bestAlias.isNotBlank() -> bestAlias
                    bestName.isNotBlank() -> bestName
                    bestModel.isNotBlank() -> bestModel
                    else -> "Android 设备 (${primary.ipAddress})"
                }

                deviceGroups.add(
                    WidgetDeviceInfo(
                        name = finalName,
                        ip = primary.ipAddress,
                        port = primary.port,
                        serialNo = "",
                        lastConnectedTime = sortedIps.maxOfOrNull { it.lastConnectedTime } ?: primary.lastConnectedTime,
                        isFavorite = sortedIps.any { it.isFavorite },
                        ipCount = sortedIps.size
                    )
                )
            }

            // 严格按最近连接时间倒序排序
            val top5 = deviceGroups.sortedWith(
                compareByDescending<WidgetDeviceInfo> { it.lastConnectedTime }
                    .thenByDescending { it.isFavorite }
            ).take(5)

            WidgetStateHolder.recentDevices = top5
            saveDevicesToCache(context, top5)

            if (WidgetStateHolder.currentState == WidgetStateHolder.State.DISCONNECTED) {
                val first = top5.firstOrNull()
                if (first != null) {
                    WidgetStateHolder.setFallbackDeviceInfo(first.name, "${first.ip}:${first.port}")
                } else {
                    WidgetStateHolder.clearFallbackDeviceInfo()
                }
            }

            // 同步应用前台与活跃 ADB 会话连接状态
            syncWithActiveAppConnection(context)

            // 检查扫描结果是否超过 10 分钟有效期
            if (WidgetStateHolder.checkAndExpireScan()) {
                clearScannedDevicesCache(context)
            } else if (WidgetStateHolder.scanState == WidgetStateHolder.ScanState.IDLE) {
                val cachedScanned = loadScannedDevicesFromCache(context)
                if (cachedScanned.isNotEmpty()) {
                    val sp = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                    val time = sp.getLong(KEY_LAST_SCAN_TIME, System.currentTimeMillis())
                    WidgetStateHolder.onScanFinished(cachedScanned, "发现 ${cachedScanned.size} 台设备", time)
                }
            }
        } catch (_: Exception) {}
    }

    fun build2x2Views(context: Context): RemoteViews {
        syncWithActiveAppConnection(context)
        checkAndRefreshMediaStateIfNeeded(context)
        checkAndRefreshQuickToggleStatesIfNeeded(context)
        val views = RemoteViews(context.packageName, R.layout.widget_quick_2x2)
        val state = WidgetStateHolder.currentState
        var recents = WidgetStateHolder.recentDevices
        if (recents.isEmpty()) {
            recents = loadDevicesFromCache(context)
            if (recents.isNotEmpty()) {
                WidgetStateHolder.recentDevices = recents
            }
        }
        val name = if (state == WidgetStateHolder.State.CONNECTED) {
            WidgetStateHolder.deviceName.ifBlank { "已连接设备" }
        } else {
            recents.firstOrNull()?.name ?: "点击连接设备"
        }
        val ip = if (state == WidgetStateHolder.State.CONNECTED) {
            WidgetStateHolder.deviceIp.ifBlank { "" }
        } else {
            recents.firstOrNull()?.let { "${it.ip}:${it.port}" } ?: "暂无保存设备"
        }

        // 1. Header 点击进入应用
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            context,
            100,
            openAppIntent,
            getPendingIntentFlags()
        )
        views.setOnClickPendingIntent(R.id.layout_header, openAppPendingIntent)

        // 2. 状态圆点与文字
        when (state) {
            WidgetStateHolder.State.CONNECTED -> {
                views.setImageViewResource(R.id.iv_status_dot, R.drawable.widget_status_dot_connected)
                val count = WidgetStateHolder.connectedDeviceCount
                val statusTitle = if (count > 1) "已连($count)" else "已连接"
                views.setTextViewText(R.id.tv_status_text, statusTitle)

                views.setViewVisibility(R.id.layout_disconnected_2x2, View.GONE)
                views.setViewVisibility(R.id.layout_connected_2x2, View.VISIBLE)

                views.setTextViewText(R.id.tv_device_name, name)
                views.setTextViewText(R.id.tv_device_ip, ip)

                // 点击设备名或卡片头部进入 App 该设备连接控制页面
                val openDeviceIntent = createOpenDevicePendingIntent(context, 105)
                views.setOnClickPendingIntent(R.id.layout_device_info_2x2, openDeviceIntent)
                views.setOnClickPendingIntent(R.id.tv_device_name, openDeviceIntent)
                views.setOnClickPendingIntent(R.id.tv_device_ip, openDeviceIntent)

                // 快捷操作区域：<= 4 个静态 2×2 网格填充，> 4 个显示 2 列一行可上下滚动的 ListView
                val actions = WidgetPreferences.get2x2Actions(context)
                if (actions.size <= WidgetPreferences.SINGLE_SCREEN_ACTION_LIMIT) {
                    views.setViewVisibility(R.id.layout_actions_single_2x2, View.VISIBLE)
                    views.setViewVisibility(R.id.lv_actions_2x2, View.GONE)
                    views.setViewVisibility(
                        R.id.row_actions_2_2x2,
                        if (actions.size > 2) View.VISIBLE else View.GONE
                    )
                    val slots = listOf(
                        Triple(R.id.btn_action_1_2x2, R.id.iv_action_1_2x2, R.id.tv_action_1_2x2),
                        Triple(R.id.btn_action_2_2x2, R.id.iv_action_2_2x2, R.id.tv_action_2_2x2),
                        Triple(R.id.btn_action_3_2x2, R.id.iv_action_3_2x2, R.id.tv_action_3_2x2),
                        Triple(R.id.btn_action_4_2x2, R.id.iv_action_4_2x2, R.id.tv_action_4_2x2)
                    )
                    for (i in 0 until WidgetPreferences.SINGLE_SCREEN_ACTION_LIMIT) {
                        val (btnId, ivId, tvId) = slots[i]
                        val action = actions.getOrNull(i)
                        if (action != null) {
                            views.setViewVisibility(btnId, View.VISIBLE)
                            bind2x2ActionSlot(context, views, btnId, ivId, tvId, action, 110 + i)
                        } else {
                            views.setViewVisibility(btnId, View.INVISIBLE)
                        }
                    }
                } else {
                    views.setViewVisibility(R.id.layout_actions_single_2x2, View.GONE)
                    views.setViewVisibility(R.id.lv_actions_2x2, View.VISIBLE)
                    val serviceIntent = Intent(context, WidgetActionsRemoteViewsService::class.java).apply {
                        putExtra(
                            WidgetActionsRemoteViewsService.EXTRA_WIDGET_TYPE,
                            WidgetActionsRemoteViewsService.WIDGET_TYPE_2X2
                        )
                        data = Uri.parse("adbhelper://widget/actions/2x2")
                    }
                    @Suppress("DEPRECATION")
                    views.setRemoteAdapter(R.id.lv_actions_2x2, serviceIntent)
                    views.setPendingIntentTemplate(
                        R.id.lv_actions_2x2,
                        createActionTemplatePendingIntent(context, 150)
                    )
                }

                // 断开连接按钮
                val disconnectIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                    action = WidgetActionReceiver.ACTION_WIDGET_DISCONNECT
                }
                views.setOnClickPendingIntent(
                    R.id.btn_disconnect_2x2,
                    PendingIntent.getBroadcast(context, 106, disconnectIntent, getPendingIntentFlags())
                )
            }
            WidgetStateHolder.State.CONNECTING -> {
                views.setImageViewResource(R.id.iv_status_dot, R.drawable.widget_status_dot_connecting)
                views.setTextViewText(R.id.tv_status_text, "连接中...")

                views.setViewVisibility(R.id.layout_disconnected_2x2, View.VISIBLE)
                views.setViewVisibility(R.id.layout_connected_2x2, View.GONE)
                bind2x2DeviceRows(context, views, recents)
            }
            WidgetStateHolder.State.DISCONNECTED -> {
                views.setImageViewResource(R.id.iv_status_dot, R.drawable.widget_status_dot_disconnected)
                views.setTextViewText(R.id.tv_status_text, "未连接")

                views.setViewVisibility(R.id.layout_disconnected_2x2, View.VISIBLE)
                views.setViewVisibility(R.id.layout_connected_2x2, View.GONE)
                bind2x2DeviceRows(context, views, recents)
            }
        }

        return views
    }

    private fun bind2x2DeviceRows(context: Context, views: RemoteViews, recents: List<WidgetDeviceInfo>) {
        val rowIds = listOf(
            Triple(R.id.item_dev_1_2x2, R.id.tv_dev_name_1_2x2, R.id.tv_dev_action_1_2x2),
            Triple(R.id.item_dev_2_2x2, R.id.tv_dev_name_2_2x2, R.id.tv_dev_action_2_2x2),
            Triple(R.id.item_dev_3_2x2, R.id.tv_dev_name_3_2x2, R.id.tv_dev_action_3_2x2),
            Triple(R.id.item_dev_4_2x2, R.id.tv_dev_name_4_2x2, R.id.tv_dev_action_4_2x2),
            Triple(R.id.item_dev_5_2x2, R.id.tv_dev_name_5_2x2, R.id.tv_dev_action_5_2x2)
        )

        for (i in 0 until 5) {
            val (itemId, nameId, actionId) = rowIds[i]
            if (i < recents.size) {
                val d = recents[i]
                views.setViewVisibility(itemId, View.VISIBLE)
                views.setTextViewText(nameId, d.name)
                views.setTextViewText(actionId, "连接")
                views.setOnClickPendingIntent(
                    itemId,
                    createConnectDevicePendingIntent(context, d.ip, d.port, d.name, 120 + i, d.serialNo)
                )
            } else if (recents.isEmpty() && i == 0) {
                views.setViewVisibility(itemId, View.VISIBLE)
                views.setTextViewText(nameId, "暂无保存设备")
                views.setTextViewText(actionId, "添加")
                views.setOnClickPendingIntent(itemId, createOpenAppPendingIntent(context, 120 + i))
            } else {
                views.setViewVisibility(itemId, View.GONE)
            }
        }
    }

    fun queryMediaPlayingState(connection: com.yangyx.adbhelper.adb.AdbConnection): Boolean {
        return try {
            // 1. 若 App 前台运行且 ViewModel 已解析过媒体信息，直接使用精准缓存
            com.yangyx.adbhelper.ui.AdbViewModel.currentInstance?.let { vm ->
                val info = vm.mediaPlaybackInfo.value
                if (info.hasActiveSession || info.title.isNotBlank()) {
                    return info.isPlaying
                }
            }

            // 2. 否则通过 MediaSessionParser 解析 dumpsys media_session 完整输出 (与设备控制页保持完全一致的解析器)
            val output = connection.executeShell("dumpsys media_session 2>/dev/null", timeoutMs = 3000)
            if (output.isNotBlank() && !output.contains("No media sessions", ignoreCase = true)) {
                val parsed = com.yangyx.adbhelper.ui.models.MediaSessionParser.parseMediaSessionOutput(output)
                if (parsed.hasActiveSession) {
                    return parsed.isPlaying
                }
            }

            // 3. 兜底检测 dumpsys audio 活跃播放流
            val audioOutput = connection.executeShell("dumpsys audio 2>/dev/null | grep -iE 'player.*state:started|state:started'", timeoutMs = 1500)
            audioOutput.contains("started", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    fun checkAndRefreshMediaStateIfNeeded(context: Context) {
        if (WidgetStateHolder.currentState != WidgetStateHolder.State.CONNECTED) return
        val actions4x2 = WidgetPreferences.get4x2Actions(context)
        val actions2x2 = WidgetPreferences.get2x2Actions(context)
        val hasPlayPause = actions4x2.contains(WidgetActionType.PLAY_PAUSE) || actions2x2.contains(WidgetActionType.PLAY_PAUSE)
        if (!hasPlayPause) return

        val now = System.currentTimeMillis()
        if (now - WidgetStateHolder.lastMediaStateCheckTimestamp < 3000L) return
        WidgetStateHolder.lastMediaStateCheckTimestamp = now

        val conn = WidgetStateHolder.activeConnection ?: return
        if (!conn.isConnected) return

        helperScope.launch {
            try {
                val isPlaying = queryMediaPlayingState(conn)
                if (WidgetStateHolder.isMediaPlaying != isPlaying) {
                    WidgetStateHolder.updateMediaPlaybackState(isPlaying)
                    updateAllWidgets(context)
                }
            } catch (_: Exception) {}
        }
    }

    fun queryQuickToggleStates(connection: com.yangyx.adbhelper.adb.AdbConnection): Triple<Boolean?, Boolean?, Boolean?> {
        return try {
            val batchCmd = "echo \"bt:\$(settings get global bluetooth_on 2>/dev/null)\"; " +
                "echo \"ringer:\$(settings get global mode_ringer 2>/dev/null)\"; " +
                "echo \"ringer_dump:\$(dumpsys audio 2>/dev/null | grep -iE 'mode \\\\(internal\\\\)|mode \\\\(external\\\\)|mRingerMode' | head -n 4 | tr '\\\\n' '|')\"; " +
                "echo \"zen:\$(settings get global zen_mode 2>/dev/null)\""
            val output = connection.executeShell(batchCmd, timeoutMs = 2500)
            var btOn: Boolean? = null
            var silentFromSetting: Boolean? = null
            var silentFromDump: Boolean? = null
            var zenOn: Boolean? = null
            output.lines().forEach { rawLine ->
                val line = rawLine.trim()
                when {
                    line.startsWith("bt:") -> {
                        val v = line.removePrefix("bt:").trim()
                        if (v == "0" || v == "1") btOn = (v == "1")
                    }
                    line.startsWith("ringer:") -> {
                        line.removePrefix("ringer:").trim().toIntOrNull()?.let { r ->
                            silentFromSetting = (r == 0 || r == 1)
                        }
                    }
                    line.startsWith("ringer_dump:") -> {
                        com.yangyx.adbhelper.data.RemoteAppServerManager.parseRingerModeFromDumpsys(
                            line.removePrefix("ringer_dump:")
                        )?.let { r ->
                            silentFromDump = (r == 0 || r == 1)
                        }
                    }
                    line.startsWith("zen:") -> {
                        line.removePrefix("zen:").trim().toIntOrNull()?.let { z ->
                            zenOn = (z > 0)
                        }
                    }
                }
            }
            Triple(btOn, silentFromDump ?: silentFromSetting, zenOn)
        } catch (_: Exception) {
            Triple(null, null, null)
        }
    }

    fun checkAndRefreshQuickToggleStatesIfNeeded(context: Context) {
        if (WidgetStateHolder.currentState != WidgetStateHolder.State.CONNECTED) return
        val allActions = WidgetPreferences.get4x2Actions(context) + WidgetPreferences.get2x2Actions(context)
        val needsToggleState = allActions.any {
            it == WidgetActionType.TOGGLE_BLUETOOTH ||
                it == WidgetActionType.SILENT_MODE ||
                it == WidgetActionType.DO_NOT_DISTURB
        }
        if (!needsToggleState) return

        val now = System.currentTimeMillis()
        if (now - WidgetStateHolder.lastQuickToggleCheckTimestamp < 3000L) return
        WidgetStateHolder.lastQuickToggleCheckTimestamp = now

        val conn = WidgetStateHolder.activeConnection ?: return
        if (!conn.isConnected) return

        helperScope.launch {
            try {
                val (btOn, silentOn, zenOn) = queryQuickToggleStates(conn)
                val changed = (btOn != null && btOn != WidgetStateHolder.isBluetoothOn) ||
                    (silentOn != null && silentOn != WidgetStateHolder.isSilentModeOn) ||
                    (zenOn != null && zenOn != WidgetStateHolder.isZenModeOn)
                WidgetStateHolder.updateQuickToggleStates(btOn, silentOn, zenOn)
                if (changed) {
                    updateAllWidgets(context)
                }
            } catch (_: Exception) {}
        }
    }

    private fun bind2x2ActionSlot(
        context: Context,
        views: RemoteViews,
        btnId: Int,
        ivId: Int,
        tvId: Int,
        action: WidgetActionType,
        requestCode: Int
    ) {
        val visual = resolveWidgetActionVisual(action, is2x2 = true)
        views.setImageViewResource(ivId, visual.iconResId)
        views.setTextViewText(tvId, visual.title)
        views.setOnClickPendingIntent(btnId, createActionPendingIntent(context, action, requestCode))
    }

    fun build4x2Views(context: Context): RemoteViews {
        syncWithActiveAppConnection(context)
        checkAndRefreshMediaStateIfNeeded(context)
        checkAndRefreshQuickToggleStatesIfNeeded(context)
        if (WidgetStateHolder.checkAndExpireScan()) {
            clearScannedDevicesCache(context)
        }
        val views = RemoteViews(context.packageName, R.layout.widget_control_4x2)
        val state = WidgetStateHolder.currentState
        var recents = WidgetStateHolder.recentDevices
        if (recents.isEmpty()) {
            recents = loadDevicesFromCache(context)
            if (recents.isNotEmpty()) {
                WidgetStateHolder.recentDevices = recents
            }
        }
        val name = if (state == WidgetStateHolder.State.CONNECTED) {
            WidgetStateHolder.deviceName.ifBlank { "已连接设备" }
        } else {
            recents.firstOrNull()?.name ?: "暂无保存设备"
        }
        val ip = if (state == WidgetStateHolder.State.CONNECTED) {
            WidgetStateHolder.deviceIp.ifBlank { "" }
        } else {
            recents.firstOrNull()?.let { "${it.ip}:${it.port}" } ?: "点击连接设备"
        }

        // 1. 状态判断与左右面板互斥显隐
        if (state == WidgetStateHolder.State.CONNECTED) {
            views.setViewVisibility(R.id.layout_disconnected_panel_4x2, View.GONE)
            views.setViewVisibility(R.id.layout_connected_panel_4x2, View.VISIBLE)
            views.setViewVisibility(R.id.layout_disconnected_scan_4x2, View.GONE)
            views.setViewVisibility(R.id.layout_connected_actions_4x2, View.VISIBLE)

            views.setImageViewResource(R.id.iv_status_dot_4x2, R.drawable.widget_status_dot_connected)
            val count = WidgetStateHolder.connectedDeviceCount
            val statusTitle = if (count > 1) "已连接 ($count)" else "已连接"
            views.setTextViewText(R.id.tv_status_text_4x2, statusTitle)

            views.setTextViewText(R.id.tv_device_name_4x2, name)
            views.setTextViewText(R.id.tv_device_ip_4x2, ip)

            // 点击设备名或设备区域进入 App 该设备连接控制页面
            val openDeviceIntent = createOpenDevicePendingIntent(context, 205)
            views.setOnClickPendingIntent(R.id.layout_device_info_4x2, openDeviceIntent)
            views.setOnClickPendingIntent(R.id.tv_device_name_4x2, openDeviceIntent)
            views.setOnClickPendingIntent(R.id.tv_device_ip_4x2, openDeviceIntent)

            // 断开连接按钮
            val disconnectIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                action = WidgetActionReceiver.ACTION_WIDGET_DISCONNECT
            }
            views.setOnClickPendingIntent(
                R.id.btn_disconnect_4x2,
                PendingIntent.getBroadcast(context, 201, disconnectIntent, getPendingIntentFlags())
            )

            // 2. 右侧动态可配置的快捷操作区：<= 4 个静态磁贴，> 4 个显示 2 列一行可上下滚动的 ListView
            val actions = WidgetPreferences.get4x2Actions(context)
            if (actions.size <= WidgetPreferences.SINGLE_SCREEN_ACTION_LIMIT) {
                views.setViewVisibility(R.id.layout_actions_single_4x2, View.VISIBLE)
                views.setViewVisibility(R.id.lv_actions_4x2, View.GONE)
                views.setViewVisibility(
                    R.id.row_tiles_2_4x2,
                    if (actions.size > 2) View.VISIBLE else View.GONE
                )
                val slots = listOf(
                    listOf(R.id.btn_tile_1, R.id.iv_tile_1, R.id.tv_tile_title_1, R.id.tv_tile_subtitle_1),
                    listOf(R.id.btn_tile_2, R.id.iv_tile_2, R.id.tv_tile_title_2, R.id.tv_tile_subtitle_2),
                    listOf(R.id.btn_tile_3, R.id.iv_tile_3, R.id.tv_tile_title_3, R.id.tv_tile_subtitle_3),
                    listOf(R.id.btn_tile_4, R.id.iv_tile_4, R.id.tv_tile_title_4, R.id.tv_tile_subtitle_4)
                )
                for (i in 0 until WidgetPreferences.SINGLE_SCREEN_ACTION_LIMIT) {
                    val ids = slots[i]
                    val action = actions.getOrNull(i)
                    if (action != null) {
                        views.setViewVisibility(ids[0], View.VISIBLE)
                        bind4x2TileSlot(context, views, ids[0], ids[1], ids[2], ids[3], action, 220 + i)
                    } else {
                        views.setViewVisibility(ids[0], View.INVISIBLE)
                    }
                }
            } else {
                views.setViewVisibility(R.id.layout_actions_single_4x2, View.GONE)
                views.setViewVisibility(R.id.lv_actions_4x2, View.VISIBLE)
                val serviceIntent = Intent(context, WidgetActionsRemoteViewsService::class.java).apply {
                    putExtra(
                        WidgetActionsRemoteViewsService.EXTRA_WIDGET_TYPE,
                        WidgetActionsRemoteViewsService.WIDGET_TYPE_4X2
                    )
                    data = Uri.parse("adbhelper://widget/actions/4x2")
                }
                @Suppress("DEPRECATION")
                views.setRemoteAdapter(R.id.lv_actions_4x2, serviceIntent)
                views.setPendingIntentTemplate(
                    R.id.lv_actions_4x2,
                    createActionTemplatePendingIntent(context, 250)
                )
            }
        } else {
            // 未连接或连接中：左边保留快捷连接，右边显示扫描局域网段功能
            views.setViewVisibility(R.id.layout_disconnected_panel_4x2, View.VISIBLE)
            views.setViewVisibility(R.id.layout_connected_panel_4x2, View.GONE)
            views.setViewVisibility(R.id.layout_disconnected_scan_4x2, View.VISIBLE)
            views.setViewVisibility(R.id.layout_connected_actions_4x2, View.GONE)

            // 连接中状态 vs 未连接状态
            if (state == WidgetStateHolder.State.CONNECTING) {
                views.setImageViewResource(R.id.iv_status_dot_disconnected_4x2, R.drawable.widget_status_dot_connecting)
                views.setTextViewText(R.id.tv_status_text_disconnected_4x2, "连接中...")
            } else {
                views.setImageViewResource(R.id.iv_status_dot_disconnected_4x2, R.drawable.widget_status_dot_disconnected)
                views.setTextViewText(R.id.tv_status_text_disconnected_4x2, "未连接")
            }

            // 绑定最多 5 台快速连接设备
            bind4x2DeviceRows(context, views, recents)

            // 绑定右侧局域网扫描区域与扫描结果
            bind4x2ScanPanel(context, views)
        }

        return views
    }

    private fun bind4x2DeviceRows(context: Context, views: RemoteViews, recents: List<WidgetDeviceInfo>) {
        val rowIds = listOf(
            Triple(R.id.item_dev_1_4x2, R.id.tv_dev_name_1_4x2, R.id.tv_dev_ip_1_4x2),
            Triple(R.id.item_dev_2_4x2, R.id.tv_dev_name_2_4x2, R.id.tv_dev_ip_2_4x2),
            Triple(R.id.item_dev_3_4x2, R.id.tv_dev_name_3_4x2, R.id.tv_dev_ip_3_4x2),
            Triple(R.id.item_dev_4_4x2, R.id.tv_dev_name_4_4x2, R.id.tv_dev_ip_4_4x2),
            Triple(R.id.item_dev_5_4x2, R.id.tv_dev_name_5_4x2, R.id.tv_dev_ip_5_4x2)
        )

        for (i in 0 until 5) {
            val (itemId, nameId, actionId) = rowIds[i]
            if (i < recents.size) {
                val d = recents[i]
                views.setViewVisibility(itemId, View.VISIBLE)
                views.setTextViewText(nameId, d.name)
                views.setTextViewText(actionId, "连接")
                views.setOnClickPendingIntent(
                    itemId,
                    createConnectDevicePendingIntent(context, d.ip, d.port, d.name, 210 + i, d.serialNo)
                )
            } else if (recents.isEmpty() && i == 0) {
                views.setViewVisibility(itemId, View.VISIBLE)
                views.setTextViewText(nameId, "暂无保存设备")
                views.setTextViewText(actionId, "点击添加")
                views.setOnClickPendingIntent(itemId, createOpenAppPendingIntent(context, 210 + i))
            } else {
                views.setViewVisibility(itemId, View.GONE)
            }
        }
    }

    private fun bind4x2TileSlot(
        context: Context,
        views: RemoteViews,
        btnId: Int,
        ivId: Int,
        titleId: Int,
        subTitleId: Int,
        action: WidgetActionType,
        requestCode: Int
    ) {
        val visual = resolveWidgetActionVisual(action, is2x2 = false)
        views.setImageViewResource(ivId, visual.iconResId)
        views.setTextViewText(titleId, visual.title)
        views.setTextViewText(subTitleId, visual.subtitle)
        views.setOnClickPendingIntent(btnId, createActionPendingIntent(context, action, requestCode))
    }

    private fun createActionPendingIntent(context: Context, action: WidgetActionType, requestCode: Int): PendingIntent {
        return when (action) {
            WidgetActionType.MIRROR -> {
                val intent = Intent(context, MainActivity::class.java).apply {
                    this.action = ACTION_WIDGET_MIRROR
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                PendingIntent.getActivity(context, requestCode, intent, getPendingIntentFlags())
            }
            WidgetActionType.FILE_EXPLORER -> {
                val intent = Intent(context, MainActivity::class.java).apply {
                    this.action = ACTION_WIDGET_FILE
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                PendingIntent.getActivity(context, requestCode, intent, getPendingIntentFlags())
            }
            WidgetActionType.TERMINAL -> {
                val intent = Intent(context, MainActivity::class.java).apply {
                    this.action = ACTION_WIDGET_TERMINAL
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                PendingIntent.getActivity(context, requestCode, intent, getPendingIntentFlags())
            }
            else -> {
                val intent = Intent(context, WidgetActionReceiver::class.java).apply {
                    this.action = WidgetActionReceiver.ACTION_WIDGET_EXECUTE_ACTION
                    putExtra(WidgetActionReceiver.EXTRA_ACTION_ID, action.id)
                }
                PendingIntent.getBroadcast(context, requestCode, intent, getPendingIntentFlags())
            }
        }
    }

    private fun createConnectDevicePendingIntent(
        context: Context,
        ip: String,
        port: Int,
        name: String,
        requestCode: Int,
        serialNo: String = ""
    ): PendingIntent {
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            action = WidgetActionReceiver.ACTION_WIDGET_CONNECT_DEVICE
            putExtra(WidgetActionReceiver.EXTRA_DEVICE_IP, ip)
            putExtra(WidgetActionReceiver.EXTRA_DEVICE_PORT, port)
            putExtra(WidgetActionReceiver.EXTRA_DEVICE_NAME, name)
            putExtra(WidgetActionReceiver.EXTRA_DEVICE_SERIAL, serialNo)
        }
        return PendingIntent.getBroadcast(context, requestCode, intent, getPendingIntentFlags())
    }

    private fun createOpenAppPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(context, requestCode, intent, getPendingIntentFlags())
    }

    private fun createOpenDevicePendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_WIDGET_OPEN_DEVICE
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, requestCode, intent, getPendingIntentFlags())
    }

    private fun createStartScanPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            action = WidgetActionReceiver.ACTION_WIDGET_START_SCAN
        }
        return PendingIntent.getBroadcast(context, requestCode, intent, getPendingIntentFlags())
    }

    private fun bind4x2ScanPanel(context: Context, views: RemoteViews) {
        if (WidgetStateHolder.checkAndExpireScan()) {
            clearScannedDevicesCache(context)
        }
        val scanState = WidgetStateHolder.scanState
        var scanned = WidgetStateHolder.scannedDevices
        if (scanned.isEmpty() && scanState == WidgetStateHolder.ScanState.FINISHED) {
            scanned = loadScannedDevicesFromCache(context)
            if (scanned.isNotEmpty()) {
                WidgetStateHolder.scannedDevices = scanned
            }
        } else if (scanned.isEmpty() && scanState == WidgetStateHolder.ScanState.IDLE) {
            val cached = loadScannedDevicesFromCache(context)
            if (cached.isNotEmpty()) {
                scanned = cached
                val sp = context.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
                val time = sp.getLong(KEY_LAST_SCAN_TIME, System.currentTimeMillis())
                WidgetStateHolder.onScanFinished(cached, "发现 ${cached.size} 台设备", time)
            }
        }

        val scanIntent = createStartScanPendingIntent(context, 230)
        val pairIntent = createOpenAppPendingIntent(context, 231)

        when (WidgetStateHolder.scanState) {
            WidgetStateHolder.ScanState.IDLE -> {
                views.setTextViewText(R.id.tv_scan_header_title, "局域网扫描")
                views.setTextViewText(R.id.tv_scan_header_badge, "5555端口")
                views.setTextViewText(R.id.tv_scan_header_desc, "探测当前 Wi-Fi 网段内开启无线调试的设备")
                views.setViewVisibility(R.id.layout_scan_idle_4x2, View.VISIBLE)
                views.setViewVisibility(R.id.layout_scan_results_4x2, View.GONE)
                views.setTextViewText(R.id.tv_scan_btn_text, "开始扫描")
                views.setOnClickPendingIntent(R.id.btn_scan_lan_4x2, scanIntent)
                views.setOnClickPendingIntent(R.id.btn_pair_device_4x2, pairIntent)
            }
            WidgetStateHolder.ScanState.SCANNING -> {
                views.setTextViewText(R.id.tv_scan_header_title, "局域网扫描中")
                views.setTextViewText(R.id.tv_scan_header_badge, "扫描中")
                views.setTextViewText(R.id.tv_scan_header_desc, "正在探测当前网段 1~254 主机开放端口...")
                views.setViewVisibility(R.id.layout_scan_idle_4x2, View.VISIBLE)
                views.setViewVisibility(R.id.layout_scan_results_4x2, View.GONE)
                views.setTextViewText(R.id.tv_scan_btn_text, "正在扫描...")
                views.setOnClickPendingIntent(R.id.btn_scan_lan_4x2, null)
                views.setOnClickPendingIntent(R.id.btn_pair_device_4x2, pairIntent)
            }
            WidgetStateHolder.ScanState.FINISHED -> {
                val count = scanned.size
                views.setTextViewText(R.id.tv_scan_header_title, "扫描结果")
                views.setTextViewText(R.id.tv_scan_header_badge, if (count > 0) "${count}台在线" else "无设备")
                views.setViewVisibility(R.id.layout_scan_idle_4x2, View.GONE)
                views.setViewVisibility(R.id.layout_scan_results_4x2, View.VISIBLE)

                if (count > 0) {
                    views.setTextViewText(R.id.tv_scan_header_desc, "发现以下局域网设备，点击快速连接：")
                    views.setViewVisibility(R.id.tv_scanned_empty_hint, View.GONE)
                } else {
                    views.setTextViewText(R.id.tv_scan_header_desc, "当前网段未发现开放 5555 端口的设备")
                    views.setViewVisibility(R.id.tv_scanned_empty_hint, View.VISIBLE)
                }

                val scannedRowIds = listOf(
                    Triple(R.id.item_scanned_1_4x2, R.id.tv_scanned_name_1_4x2, R.id.tv_scanned_action_1_4x2),
                    Triple(R.id.item_scanned_2_4x2, R.id.tv_scanned_name_2_4x2, R.id.tv_scanned_action_2_4x2),
                    Triple(R.id.item_scanned_3_4x2, R.id.tv_scanned_name_3_4x2, R.id.tv_scanned_action_3_4x2)
                )

                for (i in 0 until 3) {
                    val (itemId, nameId, actionId) = scannedRowIds[i]
                    if (i < scanned.size) {
                        val d = scanned[i]
                        views.setViewVisibility(itemId, View.VISIBLE)
                        val addressDisplay = "${d.ip}:${d.port}"
                        views.setTextViewText(nameId, addressDisplay)
                        views.setTextViewText(actionId, "连接")
                        val connectIntent = createConnectDevicePendingIntent(
                            context = context,
                            ip = d.ip,
                            port = d.port,
                            name = addressDisplay,
                            requestCode = 250 + i,
                            serialNo = ""
                        )
                        views.setOnClickPendingIntent(itemId, connectIntent)
                    } else {
                        views.setViewVisibility(itemId, View.GONE)
                    }
                }

                views.setOnClickPendingIntent(R.id.btn_rescan_4x2, scanIntent)
                views.setOnClickPendingIntent(R.id.btn_pair_rescan_4x2, pairIntent)
            }
        }
    }

    private fun createActionTemplatePendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            action = WidgetActionReceiver.ACTION_WIDGET_EXECUTE_ACTION
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }

    private fun getPendingIntentFlags(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
    }

    fun isPinWidgetSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return false
            return appWidgetManager.isRequestPinAppWidgetSupported
        }
        return false
    }

    fun requestPinWidget(context: Context, is2x2: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return false
            if (appWidgetManager.isRequestPinAppWidgetSupported) {
                val provider = if (is2x2) {
                    ComponentName(context, QuickConnectWidgetProvider2x2::class.java)
                } else {
                    ComponentName(context, ControlCenterWidgetProvider4x2::class.java)
                }
                return try {
                    appWidgetManager.requestPinAppWidget(provider, null, null)
                } catch (_: Exception) {
                    false
                }
            }
        }
        return false
    }
}
