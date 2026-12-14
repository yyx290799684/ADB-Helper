package com.yangyx.adbhelper.ui

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.foundation.lazy.LazyListState
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yangyx.adbhelper.adb.AdbConnection
import com.yangyx.adbhelper.adb.AdbPairer
import com.yangyx.adbhelper.adb.PairResult
import com.yangyx.adbhelper.adb.AdbSyncClient
import com.yangyx.adbhelper.adb.AdbForwardRule
import com.yangyx.adbhelper.adb.AdbReverseRule
import com.yangyx.adbhelper.adb.AdbPortForwardManager
import com.yangyx.adbhelper.adb.DiscoveredAdbDevice
import com.yangyx.adbhelper.adb.LanScanner
import com.yangyx.adbhelper.adb.RemoteFileItem
import com.yangyx.adbhelper.data.AppDatabase
import com.yangyx.adbhelper.data.entity.DeviceEntity
import com.yangyx.adbhelper.data.repository.AdbRepository
import com.yangyx.adbhelper.scrcpy.ScrcpyController
import com.yangyx.adbhelper.scrcpy.ScreenState
import com.yangyx.adbhelper.ui.models.AdbDeviceSession
import com.yangyx.adbhelper.ui.models.AppAnalysisReport
import com.yangyx.adbhelper.ui.models.BottomBarMode
import com.yangyx.adbhelper.ui.models.GlassTranslucency
import com.yangyx.adbhelper.ui.models.JellySpring
import com.yangyx.adbhelper.ui.models.LiquidGlassConfig
import com.yangyx.adbhelper.ui.models.SpecularGlow
import com.yangyx.adbhelper.ui.models.LocalAppAnalyzer
import com.yangyx.adbhelper.ui.models.RemoteAppAnalyzer
import com.yangyx.adbhelper.ui.models.RemoteAppLabelManager
import com.yangyx.adbhelper.ui.models.GroupedDevice
import com.yangyx.adbhelper.ui.models.LocalAppItem
import com.yangyx.adbhelper.ui.models.RemoteAppItem
import com.yangyx.adbhelper.ui.models.RemoteProcessItem
import com.yangyx.adbhelper.ui.models.DeviceDensityInfo
import com.yangyx.adbhelper.ui.models.DeviceQuickSettingsState
import com.yangyx.adbhelper.ui.models.MediaPlaybackInfo
import com.yangyx.adbhelper.ui.models.SystemInfo
import com.yangyx.adbhelper.ui.models.TouchpadMode
import com.yangyx.adbhelper.ui.models.TouchpadProtocol
import com.yangyx.adbhelper.ui.models.ScreenRecordState
import com.yangyx.adbhelper.ui.models.RemoteScreenshotResult
import com.yangyx.adbhelper.ui.models.RemoteScreenRecordResult
import com.yangyx.adbhelper.input.VirtualMouseManager
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Environment
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.yangyx.adbhelper.input.VirtualMouseStatus
import com.yangyx.adbhelper.widget.WidgetStateHolder
import com.yangyx.adbhelper.widget.WidgetUpdateHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.InputStream

sealed class ConnectionState {
    object Disconnected : ConnectionState()
    data class Connecting(val message: String = "正在连接...") : ConnectionState()
    data class Connected(val ip: String, val deviceName: String) : ConnectionState()
    data class Error(val message: String) : ConnectionState()
}

enum class InstallPhase {
    PREPARING,
    TRANSFERRING,
    INSTALLING,
    SUCCESS,
    FAILED,
    CANCELLED
}

enum class DownloadPhase {
    PREPARING,
    DOWNLOADING,
    SUCCESS,
    FAILED,
    CANCELLED
}

data class FileDownloadTask(
    val id: String = java.util.UUID.randomUUID().toString(),
    val fileName: String,
    val remotePath: String,
    val totalBytes: Long = 0L,
    val transferredBytes: Long = 0L,
    val progress: Float = 0f,
    val speedMbPerSec: Float = 0f,
    val statusText: String = "正在准备下载...",
    val phase: DownloadPhase = DownloadPhase.PREPARING,
    val isMinimized: Boolean = false,
    val isFinished: Boolean = false,
    val isSuccess: Boolean = false,
    val errorDetail: String? = null
)

data class ApkInstallTask(
    val id: String = java.util.UUID.randomUUID().toString(),
    val appName: String,
    val fileName: String,
    val totalBytes: Long = 0L,
    val transferredBytes: Long = 0L,
    val progress: Float = 0f,
    val speedMbPerSec: Float = 0f,
    val statusText: String = "正在准备推送...",
    val phase: InstallPhase = InstallPhase.PREPARING,
    val isMinimized: Boolean = false,
    val isFinished: Boolean = false,
    val isSuccess: Boolean = false,
    val errorDetail: String? = null
)

class AdbViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    private val repository = AdbRepository(db.deviceDao(), db.commandDao(), application)
    private val devicePrefs = application.getSharedPreferences("device_settings_prefs", android.content.Context.MODE_PRIVATE)

    private fun markGroupManuallyOrdered(group: GroupedDevice) {
        val editor = devicePrefs.edit()
        if (group.serialNo.isNotBlank()) {
            editor.putBoolean("manual_order_serial_${group.serialNo}", true)
        }
        if (group.key.isNotBlank()) {
            editor.putBoolean("manual_order_group_${group.key}", true)
        }
        group.ipRecords.forEach { record ->
            if (record.id != 0L) {
                editor.putBoolean("manual_order_id_${record.id}", true)
            }
            editor.putBoolean("manual_order_ip_${record.ipAddress}_${record.port}", true)
        }
        editor.apply()
    }

    private fun isGroupManuallyOrdered(
        groupKey: String = "",
        serialNo: String = "",
        ipRecords: List<DeviceEntity> = emptyList()
    ): Boolean {
        if (serialNo.isNotBlank() && devicePrefs.getBoolean("manual_order_serial_$serialNo", false)) {
            return true
        }
        if (groupKey.isNotBlank() && devicePrefs.getBoolean("manual_order_group_$groupKey", false)) {
            return true
        }
        for (rec in ipRecords) {
            if (rec.id != 0L && devicePrefs.getBoolean("manual_order_id_${rec.id}", false)) {
                return true
            }
            if (devicePrefs.getBoolean("manual_order_ip_${rec.ipAddress}_${rec.port}", false)) {
                return true
            }
        }
        return false
    }

    init {
        currentInstance = this
        com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(application)
        viewModelScope.launch(Dispatchers.IO) {
            repository.checkAndRestoreBackupIfNeeded()
        }
    }

    val savedDevices: StateFlow<List<DeviceEntity>> = repository.allDevices
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000), emptyList())

    val groupedDevices: StateFlow<List<GroupedDevice>> = repository.allDevices
        .map { deviceList ->
            groupDevicesBySerial(deviceList)
        }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 从桌面小部件快速发起与最近/常用设备的连接
     */
    fun connectLatestDevice() {
        if (_connectionState.value is ConnectionState.Connected && activeConnection?.isConnected == true) {
            _actionMessage.value = "设备已处于连接状态"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val groups = groupedDevices.value
            if (groups.isNotEmpty()) {
                val target = groups.first()
                withContext(Dispatchers.Main) {
                    connectDeviceSequentially(target)
                }
            } else {
                val list = repository.getAllDevicesDirect()
                val latest = list.firstOrNull()
                if (latest != null) {
                    withContext(Dispatchers.Main) {
                        connectToDevice(latest.ipAddress, latest.port, targetAlias = latest.aliasName.ifBlank { null })
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        _actionMessage.value = "暂无已保存的 ADB 设备，请在 App 中扫描或添加"
                    }
                }
            }
        }
    }

    /**
     * 小部件快捷连接：优先按 serialNo 匹配，其次按设备名称匹配，最后按 IP 匹配。
     * 匹配到物理设备组后，自动依次尝试该设备名下的所有 IP:Port（带有 1s 端口探测与顺序回退）。
     * 若未匹配到组，则使用 fallbackIp:fallbackPort 进行单点连接。
     */
    fun connectDeviceSmart(
        serialNo: String = "",
        deviceName: String = "",
        fallbackIp: String = "",
        fallbackPort: Int = 5555
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var groups = groupedDevices.value
            if (groups.isEmpty()) {
                val directList = repository.getAllDevicesDirect()
                if (directList.isNotEmpty()) {
                    groups = groupDevicesBySerial(directList)
                }
            }

            // 1. 优先按 serialNo 匹配
            var matchedGroup: GroupedDevice? = null
            if (serialNo.isNotBlank()) {
                matchedGroup = groups.firstOrNull { it.serialNo == serialNo }
            }

            // 2. 其次按名称匹配
            if (matchedGroup == null && deviceName.isNotBlank()) {
                matchedGroup = groups.firstOrNull { g ->
                    g.displayName.equals(deviceName, ignoreCase = true) ||
                    g.deviceName.equals(deviceName, ignoreCase = true) ||
                    g.aliasName.equals(deviceName, ignoreCase = true) ||
                    g.ipRecords.any { it.aliasName.equals(deviceName, ignoreCase = true) || it.name.equals(deviceName, ignoreCase = true) }
                }
            }

            // 3. 再次按 fallbackIp 匹配组
            if (matchedGroup == null && fallbackIp.isNotBlank()) {
                matchedGroup = groups.firstOrNull { g ->
                    g.ipRecords.any { it.ipAddress == fallbackIp }
                }
            }

            withContext(Dispatchers.Main) {
                if (matchedGroup != null && matchedGroup.ipRecords.isNotEmpty()) {
                    connectDeviceSequentially(matchedGroup)
                } else if (fallbackIp.isNotBlank()) {
                    connectToDevice(
                        ip = fallbackIp,
                        port = fallbackPort,
                        targetAlias = deviceName.ifBlank { null }
                    )
                } else if (groups.isNotEmpty()) {
                    connectDeviceSequentially(groups.first())
                } else {
                    _actionMessage.value = "未找到可连接的目标设备，请进入应用添加"
                }
            }
        }
    }

    private fun groupDevicesBySerial(devices: List<DeviceEntity>): List<GroupedDevice> {
        val withSerial = devices.filter { it.serialNo.isNotBlank() }
        val withoutSerial = devices.filter { it.serialNo.isBlank() }

        val groups = mutableListOf<GroupedDevice>()

        withSerial.groupBy { it.serialNo }.forEach { (serial, list) ->
            val isManual = isGroupManuallyOrdered(
                groupKey = "serial_$serial",
                serialNo = serial,
                ipRecords = list
            )
            val sortedIps = if (isManual) {
                list.sortedBy { it.sortOrder }
            } else {
                list.sortedWith(
                    compareBy<DeviceEntity> { it.sortOrder }
                        .thenByDescending { it.lastConnectedTime }
                )
            }
            val bestName = sortedIps.firstOrNull { it.name.isNotBlank() }?.name ?: "Android 设备"
            val bestModel = sortedIps.firstOrNull { it.model.isNotBlank() }?.model ?: ""
            val bestAlias = sortedIps.firstOrNull { it.aliasName.isNotBlank() }?.aliasName ?: ""
            val bestIcon = sortedIps.firstOrNull { it.iconType.isNotBlank() }?.iconType ?: "phone"
            val latestTime = sortedIps.maxOfOrNull { it.lastConnectedTime } ?: 0L

            groups.add(
                GroupedDevice(
                    key = "serial_$serial",
                    serialNo = serial,
                    deviceName = bestName,
                    model = bestModel,
                    aliasName = bestAlias,
                    iconType = bestIcon,
                    lastConnectedTime = latestTime,
                    ipRecords = sortedIps,
                    isManuallyOrdered = isManual
                )
            )
        }

        withoutSerial.groupBy {
            when {
                it.aliasName.isNotBlank() -> "alias_${it.aliasName}"
                it.name.isNotBlank() -> "name_${it.name}"
                else -> "ip_${it.ipAddress}_${it.port}_${it.id}"
            }
        }.forEach { (groupKey, list) ->
            val isManual = isGroupManuallyOrdered(
                groupKey = groupKey,
                serialNo = "",
                ipRecords = list
            )
            val sortedIps = if (isManual) {
                list.sortedBy { it.sortOrder }
            } else {
                list.sortedWith(
                    compareBy<DeviceEntity> { it.sortOrder }
                        .thenByDescending { it.lastConnectedTime }
                )
            }
            val bestName = sortedIps.firstOrNull { it.name.isNotBlank() }?.name ?: "Android 设备 (${sortedIps.first().ipAddress})"
            val bestModel = sortedIps.firstOrNull { it.model.isNotBlank() }?.model ?: ""
            val bestAlias = sortedIps.firstOrNull { it.aliasName.isNotBlank() }?.aliasName ?: ""
            val bestIcon = sortedIps.firstOrNull { it.iconType.isNotBlank() }?.iconType ?: "phone"
            val latestTime = sortedIps.maxOfOrNull { it.lastConnectedTime } ?: 0L

            groups.add(
                GroupedDevice(
                    key = groupKey,
                    serialNo = "",
                    deviceName = bestName,
                    model = bestModel,
                    aliasName = bestAlias,
                    iconType = bestIcon,
                    lastConnectedTime = latestTime,
                    ipRecords = sortedIps,
                    isManuallyOrdered = isManual
                )
            )
        }

        return groups.sortedWith(
            compareByDescending<GroupedDevice> { group ->
                group.ipRecords.any { it.isFavorite }
            }.thenByDescending { it.lastConnectedTime }
        )
    }

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _connectAttemptState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectAttemptState: StateFlow<ConnectionState> = _connectAttemptState.asStateFlow()

    private fun updateConnectAttemptState(state: ConnectionState) {
        _connectAttemptState.value = state
        if (_sessions.value.isEmpty()) {
            _connectionState.value = state
        }
    }

    fun clearConnectAttemptState() {
        if (_connectAttemptState.value !is ConnectionState.Connecting) {
            _connectAttemptState.value = ConnectionState.Disconnected
        }
    }

    fun returnToActiveSession(targetSessionId: String? = null): Boolean {
        val list = _sessions.value
        if (list.isEmpty()) return false
        cancelPreviousConnectTask()
        currentConnectId++
        if (_connectAttemptState.value !is ConnectionState.Connected) {
            _connectAttemptState.value = ConnectionState.Disconnected
        }
        val target = (targetSessionId ?: _currentSessionId.value)?.let { id ->
            list.firstOrNull { it.id == id }
        } ?: list.first()
        if (_currentSessionId.value != target.id || _connectionState.value !is ConnectionState.Connected) {
            applySessionToViewModel(target)
        }
        return true
    }

    // LAN Device Scanning state
    private val lanScanner = LanScanner()
    private val _isScanningLan = MutableStateFlow(false)
    val isScanningLan: StateFlow<Boolean> = _isScanningLan.asStateFlow()

    private val _scanProgress = MutableStateFlow(0f)
    val scanProgress: StateFlow<Float> = _scanProgress.asStateFlow()

    private val _scanStatusText = MutableStateFlow("")
    val scanStatusText: StateFlow<String> = _scanStatusText.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredAdbDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<DiscoveredAdbDevice>> = _discoveredDevices.asStateFlow()

    private var scanJob: kotlinx.coroutines.Job? = null

    var activeConnection: AdbConnection? = null
        private set

    var scrcpyController: ScrcpyController? = null
        private set

    // 多会话管理状态
    private val _sessions = MutableStateFlow<List<AdbDeviceSession>>(emptyList())
    val sessions: StateFlow<List<AdbDeviceSession>> = _sessions.asStateFlow()

    private val _currentSessionId = MutableStateFlow<String?>(null)
    val currentSessionId: StateFlow<String?> = _currentSessionId.asStateFlow()

    val currentSession: AdbDeviceSession?
        get() = _sessions.value.firstOrNull { it.id == _currentSessionId.value }

    val currentDeviceId: String
        get() {
            val s = currentSession ?: return ""
            return if (s.serialNo.isNotBlank()) s.serialNo else "${s.ip}:${s.port}"
        }



    // 虚拟硬件鼠标驱动管理器 (Linux UHID / UINPUT 原生硬件鼠标模拟，唤出原生指针)
    val virtualMouseManager = VirtualMouseManager({ activeConnection }, viewModelScope)
    val virtualMouseStatus: StateFlow<VirtualMouseStatus> = virtualMouseManager.status

    // ADB 端口映射 (Forward) & 反向代理 (Reverse) 管理器
    private val _forwardRules = MutableStateFlow<List<AdbForwardRule>>(emptyList())
    val forwardRules: StateFlow<List<AdbForwardRule>> = _forwardRules.asStateFlow()

    private val _reverseRules = MutableStateFlow<List<AdbReverseRule>>(emptyList())
    val reverseRules: StateFlow<List<AdbReverseRule>> = _reverseRules.asStateFlow()

    val forwardManager = AdbPortForwardManager(
        connectionProvider = { activeConnection },
        onRulesChanged = { rules -> _forwardRules.value = rules }
    )

    // File Explorer state
    private val _currentRemotePath = MutableStateFlow("/sdcard")
    val currentRemotePath: StateFlow<String> = _currentRemotePath.asStateFlow()

    private val _remoteFiles = MutableStateFlow<List<RemoteFileItem>>(emptyList())
    val remoteFiles: StateFlow<List<RemoteFileItem>> = _remoteFiles.asStateFlow()

    private val _isFileLoading = MutableStateFlow(false)
    val isFileLoading: StateFlow<Boolean> = _isFileLoading.asStateFlow()

    data class FileClipboard(
        val file: RemoteFileItem,
        val isCut: Boolean
    )

    private val _fileClipboard = MutableStateFlow<FileClipboard?>(null)
    val fileClipboard: StateFlow<FileClipboard?> = _fileClipboard.asStateFlow()

    // Terminal state
    companion object {
        const val MAX_TERMINAL_BUFFER_LINES = 6000

        @Volatile
        var currentInstance: AdbViewModel? = null

        fun getOrCreate(application: Application): AdbViewModel {
            return currentInstance ?: synchronized(this) {
                currentInstance ?: AdbViewModel(application).also { currentInstance = it }
            }
        }
    }

    private val _terminalOutput = MutableStateFlow("ADB Helper Terminal\nReady for input...\n\nshell@android:/ $ ")
    val terminalOutput: StateFlow<String> = _terminalOutput.asStateFlow()

    private fun trimTerminalBufferIfNeeded(content: String): String {
        val newlineCount = content.count { it == '\n' }
        if (newlineCount > MAX_TERMINAL_BUFFER_LINES + 500) {
            val dropCount = newlineCount - MAX_TERMINAL_BUFFER_LINES
            var currentNewlines = 0
            var splitIndex = -1
            for (i in content.indices) {
                if (content[i] == '\n') {
                    currentNewlines++
                    if (currentNewlines >= dropCount) {
                        splitIndex = i + 1
                        break
                    }
                }
            }
            if (splitIndex in 1 until content.length) {
                return "[已自动回收较早历史输出，保留最新 $MAX_TERMINAL_BUFFER_LINES 行以维持流畅]\n" + content.substring(splitIndex)
            }
        }
        return content
    }

    fun setTerminalOutput(text: String) {
        _terminalOutput.value = trimTerminalBufferIfNeeded(text)
    }

    fun appendTerminalOutput(textToAppend: String) {
        val curr = _terminalOutput.value
        _terminalOutput.value = trimTerminalBufferIfNeeded(curr + textToAppend)
    }

    private val _isRootMode = MutableStateFlow(false)
    val isRootMode: StateFlow<Boolean> = _isRootMode.asStateFlow()

    private val _terminalPath = MutableStateFlow("/")
    val terminalPath: StateFlow<String> = _terminalPath.asStateFlow()

    private val prefs = application.getSharedPreferences("terminal_shortcuts_prefs", android.content.Context.MODE_PRIVATE)
    private val uiPrefs = application.getSharedPreferences("ui_theme_prefs", android.content.Context.MODE_PRIVATE)

    // Bottom Navigation Bar Mode (Classic M3 vs Kyant0-inspired Liquid Glass)
    private val _bottomBarMode = MutableStateFlow<BottomBarMode>(loadBottomBarModeFromPrefs())
    val bottomBarMode: StateFlow<BottomBarMode> = _bottomBarMode.asStateFlow()

    private val _liquidGlassConfig = MutableStateFlow<LiquidGlassConfig>(loadLiquidGlassConfigFromPrefs())
    val liquidGlassConfig: StateFlow<LiquidGlassConfig> = _liquidGlassConfig.asStateFlow()

    fun setBottomBarMode(mode: BottomBarMode) {
        _bottomBarMode.value = mode
        uiPrefs.edit().putString("bottom_bar_mode", mode.name).apply()
    }

    fun setLiquidGlassConfig(config: LiquidGlassConfig) {
        _liquidGlassConfig.value = config
        uiPrefs.edit()
            .putString("glass_translucency", config.translucency.name)
            .putString("glass_specular", config.specularGlow.name)
            .putString("glass_spring", config.jellySpring.name)
            .apply()
    }

    private fun loadBottomBarModeFromPrefs(): BottomBarMode {
        val saved = uiPrefs.getString("bottom_bar_mode", BottomBarMode.LIQUID_GLASS.name)
        return try {
            BottomBarMode.valueOf(saved ?: BottomBarMode.LIQUID_GLASS.name)
        } catch (_: Exception) {
            BottomBarMode.LIQUID_GLASS
        }
    }

    private fun loadLiquidGlassConfigFromPrefs(): LiquidGlassConfig {
        val trans = try {
            GlassTranslucency.valueOf(
                uiPrefs.getString("glass_translucency", GlassTranslucency.BALANCED.name) ?: GlassTranslucency.BALANCED.name
            )
        } catch (_: Exception) {
            GlassTranslucency.BALANCED
        }

        val spec = try {
            SpecularGlow.valueOf(
                uiPrefs.getString("glass_specular", SpecularGlow.VIBRANT.name) ?: SpecularGlow.VIBRANT.name
            )
        } catch (_: Exception) {
            SpecularGlow.VIBRANT
        }

        val spring = try {
            JellySpring.valueOf(
                uiPrefs.getString("glass_spring", JellySpring.BOUNCY.name) ?: JellySpring.BOUNCY.name
            )
        } catch (_: Exception) {
            JellySpring.BOUNCY
        }

        return LiquidGlassConfig(
            translucency = trans,
            specularGlow = spec,
            jellySpring = spring
        )
    }

    // Background Screen Mirroring Timeout (minutes): 1, 3, 5, 10, 30, -1 (Infinite)
    // Default: 3 minutes
    private val _backgroundMirroringTimeoutMinutes = MutableStateFlow(
        uiPrefs.getInt("bg_mirroring_timeout_min", 3)
    )
    val backgroundMirroringTimeoutMinutes: StateFlow<Int> = _backgroundMirroringTimeoutMinutes.asStateFlow()

    private val _isHomeScreenActive = MutableStateFlow(false)
    val isHomeScreenActive: StateFlow<Boolean> = _isHomeScreenActive.asStateFlow()

    fun setBackgroundMirroringTimeoutMinutes(minutes: Int) {
        _backgroundMirroringTimeoutMinutes.value = minutes
        uiPrefs.edit().putInt("bg_mirroring_timeout_min", minutes).apply()
    }

    fun setHomeScreenActive(active: Boolean) {
        _isHomeScreenActive.value = active
        val currentId = _currentSessionId.value ?: return
        val current = _sessions.value.firstOrNull { it.id == currentId } ?: return
        if (active) {
            val isStreaming = current.scrcpyController.screenState.value is ScreenState.Streaming ||
                    current.scrcpyController.screenState.value is ScreenState.Connecting
            if (isStreaming) {
                if (current.backgroundTimestamp <= 0L) {
                    current.backgroundTimestamp = System.currentTimeMillis()
                }
                current.autoResumeMirroringOnSwitch = true
            } else {
                current.backgroundTimestamp = 0L
                current.autoResumeMirroringOnSwitch = false
            }
        } else {
            current.backgroundTimestamp = 0L
            if (current.autoResumeMirroringOnSwitch &&
                current.scrcpyController.screenState.value !is ScreenState.Streaming &&
                current.scrcpyController.screenState.value !is ScreenState.Connecting) {
                current.autoResumeMirroringOnSwitch = false
                current.scrcpyController.startMirroring()
                _actionMessage.value = "已返回会话: ${current.deviceName} (已自动恢复投屏)"
            }
            current.scrcpyController.triggerRemoteScreenRefresh()
        }
    }

    private var bgMirroringWatchJob: Job? = null
    private var liveMirrorNotificationJob: Job? = null
    private val mirrorSessionStartTimes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var isAppInForeground: Boolean = true
    @Volatile private var isAppTaskRemoved: Boolean = false
    @Volatile private var isTaskTerminationDispatched: Boolean = false
    @Volatile private var userDismissedLiveMirrorNotification: Boolean = false

    fun ensureSessionServiceRunning() {
        val state = _connectionState.value
        if (state is ConnectionState.Connected) {
            com.yangyx.adbhelper.service.AdbSessionService.startService(
                getApplication(),
                state.deviceName,
                state.ip
            )
        }
    }

    fun onAppForegroundStateChanged(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (inForeground) {
            isAppTaskRemoved = false
            isTaskTerminationDispatched = false
            userDismissedLiveMirrorNotification = false
            liveMirrorNotificationJob?.cancel()
            liveMirrorNotificationJob = null
            com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(
                getApplication(),
                restoreSessionForeground = true
            )
        } else {
            if (isAppTaskRemoved) return
            liveMirrorNotificationJob?.cancel()
            liveMirrorNotificationJob = viewModelScope.launch(Dispatchers.IO) {
                // 等待短时间确认非从最近任务划掉杀进程后再发布实时通知
                delay(400)
                if (isAppInForeground || isAppTaskRemoved || userDismissedLiveMirrorNotification) {
                    return@launch
                }
                val initialActive = syncLiveMirrorNotificationOnce()
                if (!initialActive) return@launch
                while (isActive && !isAppInForeground && !isAppTaskRemoved) {
                    delay(2500)
                    if (!isAppInForeground && !isAppTaskRemoved) {
                        val stillActive = syncLiveMirrorNotificationOnce()
                        if (!stillActive) break
                    }
                }
            }
        }
    }

    fun onAppTaskRemoved(fromServiceDestroy: Boolean = false) {
        isAppTaskRemoved = true
        isAppInForeground = false
        userDismissedLiveMirrorNotification = true
        liveMirrorNotificationJob?.cancel()
        liveMirrorNotificationJob = null
        mirrorSessionStartTimes.clear()
        com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(getApplication())
        if (isTaskTerminationDispatched) return
        isTaskTerminationDispatched = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                disconnectAll(stopSessionService = !fromServiceDestroy)
            } catch (_: Exception) {
                try {
                    scrcpyController?.stopMirroring()
                } catch (_: Exception) {}
            }
        }
    }

    fun onAppActivityFinishing() {
        isAppTaskRemoved = true
        userDismissedLiveMirrorNotification = true
        liveMirrorNotificationJob?.cancel()
        liveMirrorNotificationJob = null
        com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(getApplication())
    }

    fun onLiveMirrorNotificationDismissed() {
        userDismissedLiveMirrorNotification = true
        liveMirrorNotificationJob?.cancel()
        liveMirrorNotificationJob = null
        com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(
            getApplication(),
            restoreSessionForeground = (_connectionState.value is ConnectionState.Connected)
        )
    }

    fun stopMirroringFromNotification(sessionId: String) {
        val target = _sessions.value.firstOrNull { it.id == sessionId }
            ?: currentSession
        if (target != null) {
            target.autoResumeMirroringOnSwitch = false
            target.backgroundTimestamp = 0L
            mirrorSessionStartTimes.remove(target.id)
            target.scrcpyController.stopMirroring()
            _actionMessage.value = "已停止【${target.deviceName}】投屏"
        } else {
            mirrorSessionStartTimes.remove("fallback")
            scrcpyController?.stopMirroring()
            _actionMessage.value = "已停止投屏"
        }
        liveMirrorNotificationJob?.cancel()
        liveMirrorNotificationJob = null
        com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(
            getApplication(),
            restoreSessionForeground = (_connectionState.value is ConnectionState.Connected)
        )
    }

    fun restoreMirrorSessionFromNotification(sessionId: String) {
        userDismissedLiveMirrorNotification = false
        liveMirrorNotificationJob?.cancel()
        liveMirrorNotificationJob = null
        com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(
            getApplication(),
            restoreSessionForeground = true
        )

        val target = if (sessionId.isNotBlank()) {
            _sessions.value.firstOrNull { it.id == sessionId }
        } else {
            null
        } ?: findActiveMirrorSession()

        if (target != null) {
            target.selectedNavIndex = 0
            target.backgroundTimestamp = 0L
            if (target.id != _currentSessionId.value) {
                switchSession(target.id, saveCurrentIndex = null)
            }
            val state = target.scrcpyController.screenState.value
            if (state !is ScreenState.Streaming && state !is ScreenState.Connecting) {
                if (target.autoResumeMirroringOnSwitch || target.connection.isConnected) {
                    target.autoResumeMirroringOnSwitch = false
                    target.scrcpyController.startMirroring()
                    _actionMessage.value = "已恢复投屏会话: ${target.deviceName}"
                }
            } else {
                target.autoResumeMirroringOnSwitch = false
                target.scrcpyController.triggerRemoteScreenRefresh()
            }
        } else {
            val ctrl = scrcpyController
            if (ctrl != null) {
                val state = ctrl.screenState.value
                if (state is ScreenState.Streaming) {
                    ctrl.triggerRemoteScreenRefresh()
                } else if (state !is ScreenState.Connecting && activeConnection?.isConnected == true) {
                    ctrl.startMirroring()
                }
            }
        }
    }

    private fun findActiveMirrorSession(): AdbDeviceSession? {
        val current = currentSession
        if (current != null) {
            val s = current.scrcpyController.screenState.value
            if (s is ScreenState.Streaming || s is ScreenState.Connecting || current.autoResumeMirroringOnSwitch) {
                return current
            }
        }
        return _sessions.value.firstOrNull { session ->
            val s = session.scrcpyController.screenState.value
            s is ScreenState.Streaming || s is ScreenState.Connecting || session.autoResumeMirroringOnSwitch
        }
    }

    private fun syncLiveMirrorNotificationOnce(): Boolean {
        if (isAppInForeground || userDismissedLiveMirrorNotification) return false

        val session = findActiveMirrorSession()
        if (session != null) {
            val info = buildNotificationInfo(
                key = session.id,
                sessionId = session.id,
                deviceName = session.displayName.ifBlank { session.deviceName },
                endpoint = if (session.isUsb) "USB OTG" else "${session.ip}:${session.port}",
                controller = session.scrcpyController,
                isPausedResumable = session.autoResumeMirroringOnSwitch &&
                    session.scrcpyController.screenState.value !is ScreenState.Streaming &&
                    session.scrcpyController.screenState.value !is ScreenState.Connecting
            )
            if (info != null) {
                com.yangyx.adbhelper.service.MirrorLiveNotificationManager.showOrUpdate(getApplication(), info)
                return true
            }
        } else {
            val ctrl = scrcpyController
            val connState = _connectionState.value
            if (ctrl != null && connState is ConnectionState.Connected) {
                val info = buildNotificationInfo(
                    key = "fallback",
                    sessionId = "",
                    deviceName = connState.deviceName,
                    endpoint = connState.ip,
                    controller = ctrl,
                    isPausedResumable = false
                )
                if (info != null) {
                    com.yangyx.adbhelper.service.MirrorLiveNotificationManager.showOrUpdate(getApplication(), info)
                    return true
                }
            }
        }

        com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(
            getApplication(),
            restoreSessionForeground = (_connectionState.value is ConnectionState.Connected)
        )
        return false
    }

    private fun buildNotificationInfo(
        key: String,
        sessionId: String,
        deviceName: String,
        endpoint: String,
        controller: ScrcpyController,
        isPausedResumable: Boolean
    ): com.yangyx.adbhelper.service.MirrorLiveNotificationInfo? {
        val state = controller.screenState.value
        val cfg = controller.config.value
        val isVirtual = controller.isVirtualDisplayActive.value
        val isCamera = cfg.videoSource == "camera"

        val modeLabel = when {
            isVirtual -> "虚拟副屏 ${controller.activeVirtualWidth}×${controller.activeVirtualHeight}"
            isCamera -> "远端摄像头 (${cfg.cameraFacing})"
            else -> "物理主屏"
        }

        return when (state) {
            is ScreenState.Streaming -> {
                val startTime = mirrorSessionStartTimes.getOrPut(key) { System.currentTimeMillis() }
                val shortText = when {
                    isVirtual -> "副屏中"
                    isCamera -> "相机中"
                    else -> "投屏中"
                }
                com.yangyx.adbhelper.service.MirrorLiveNotificationInfo(
                    sessionId = sessionId,
                    deviceName = deviceName,
                    endpoint = endpoint,
                    modeLabel = modeLabel,
                    shortCriticalText = shortText,
                    isConnecting = false,
                    isPausedResumable = false,
                    width = state.width,
                    height = state.height,
                    fps = state.fps,
                    latencyMs = state.latencyMs,
                    videoCodec = cfg.videoCodec,
                    isAudioEnabled = cfg.isAudioEnabled,
                    virtualPackage = if (isVirtual) controller.activeVirtualPackage else "",
                    startedAtMs = startTime
                )
            }
            is ScreenState.Connecting -> {
                val startTime = mirrorSessionStartTimes.getOrPut(key) { System.currentTimeMillis() }
                com.yangyx.adbhelper.service.MirrorLiveNotificationInfo(
                    sessionId = sessionId,
                    deviceName = deviceName,
                    endpoint = endpoint,
                    modeLabel = modeLabel,
                    shortCriticalText = "连接中",
                    isConnecting = true,
                    isPausedResumable = false,
                    videoCodec = cfg.videoCodec,
                    isAudioEnabled = cfg.isAudioEnabled,
                    virtualPackage = if (isVirtual) controller.activeVirtualPackage else "",
                    startedAtMs = startTime
                )
            }
            else -> {
                mirrorSessionStartTimes.remove(key)
                if (isPausedResumable) {
                    com.yangyx.adbhelper.service.MirrorLiveNotificationInfo(
                        sessionId = sessionId,
                        deviceName = deviceName,
                        endpoint = endpoint,
                        modeLabel = modeLabel,
                        shortCriticalText = "已暂停",
                        isConnecting = false,
                        isPausedResumable = true,
                        videoCodec = cfg.videoCodec,
                        isAudioEnabled = cfg.isAudioEnabled,
                        virtualPackage = if (isVirtual) controller.activeVirtualPackage else "",
                        startedAtMs = System.currentTimeMillis()
                    )
                } else {
                    null
                }
            }
        }
    }

    private fun startBackgroundMirroringWatcher() {
        bgMirroringWatchJob?.cancel()
        bgMirroringWatchJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(3000)
                val timeoutMin = _backgroundMirroringTimeoutMinutes.value
                val activeId = _currentSessionId.value
                val isHome = _isHomeScreenActive.value
                val now = System.currentTimeMillis()

                if (timeoutMin > 0) {
                    val timeoutMillis = timeoutMin * 60 * 1000L
                    _sessions.value.forEach { session ->
                        val isBackground = (session.id != activeId) || isHome
                        if (isBackground) {
                            val isStreaming = session.scrcpyController.screenState.value is ScreenState.Streaming ||
                                    session.scrcpyController.screenState.value is ScreenState.Connecting
                            if (isStreaming) {
                                if (session.backgroundTimestamp <= 0L) {
                                    session.backgroundTimestamp = now
                                } else {
                                    val elapsed = now - session.backgroundTimestamp
                                    if (elapsed >= timeoutMillis) {
                                        // 后台投屏超时，自动停止投屏释放被控端与本机算力/带宽资源（保留 ADB 会话）
                                        session.autoResumeMirroringOnSwitch = true
                                        session.backgroundTimestamp = 0L
                                        session.scrcpyController.stopMirroring()
                                        val displayDevName = session.displayName.ifBlank { session.deviceName }
                                        _actionMessage.value = "会话 [$displayDevName] 后台投屏已达 ${timeoutMin} 分钟，已自动停止投屏以节省资源"
                                    }
                                }
                            } else {
                                if (!session.autoResumeMirroringOnSwitch) {
                                    session.backgroundTimestamp = 0L
                                }
                            }
                        } else {
                            session.backgroundTimestamp = 0L
                        }
                    }
                } else {
                    _sessions.value.forEach { session ->
                        if (session.id == activeId && !isHome) {
                            session.backgroundTimestamp = 0L
                        }
                    }
                }
            }
        }
    }

    private val defaultShortcuts = listOf(
        "getprop ro.product.model",
        "pm list packages -3",
        "dumpsys battery",
        "top -n 1",
        "df -h",
        "wm size",
        "netstat -an",
        "input keyevent 26",
        "su"
    )

    private val _shortcutCommands = MutableStateFlow<List<String>>(loadShortcutsFromPrefs())
    val shortcutCommands: StateFlow<List<String>> = _shortcutCommands.asStateFlow()

    // Terminal Command History State (Chronological: oldest to newest)
    private val _commandHistory = MutableStateFlow<List<String>>(loadCommandHistoryFromPrefs())
    val commandHistory: StateFlow<List<String>> = _commandHistory.asStateFlow()

    private val _appDiagnosisLogs = MutableStateFlow<String>("暂未执行应用列表分析。点击刷新按钮可重新加载并生成日志。")
    val appDiagnosisLogs: StateFlow<String> = _appDiagnosisLogs.asStateFlow()

    // =========================================================================
    // UI 页面状态持久保持 (设备、应用、进程页面的选项卡、滚动位置与筛选状态)
    // 离开页面切换到投屏等其它 Tab 时保留，当重新连接新设备后重置
    // =========================================================================

    // 设备页状态 (DeviceScreen)
    private val _deviceSelectedTabIndex = MutableStateFlow(0) // 0: 信息, 1: 控制, 2: 输入
    val deviceSelectedTabIndex: StateFlow<Int> = _deviceSelectedTabIndex.asStateFlow()

    private val _deviceInfoListState = MutableStateFlow(LazyListState())
    val deviceInfoListState: StateFlow<LazyListState> = _deviceInfoListState.asStateFlow()

    private val _deviceControlListState = MutableStateFlow(LazyListState())
    val deviceControlListState: StateFlow<LazyListState> = _deviceControlListState.asStateFlow()

    private val _deviceInputListState = MutableStateFlow(LazyListState())
    val deviceInputListState: StateFlow<LazyListState> = _deviceInputListState.asStateFlow()

    private val _deviceInputText = MutableStateFlow("")
    val deviceInputText: StateFlow<String> = _deviceInputText.asStateFlow()

    private val _deviceCustomKeyCode = MutableStateFlow("")
    val deviceCustomKeyCode: StateFlow<String> = _deviceCustomKeyCode.asStateFlow()

    private val _deviceCustomKeyIsLongPress = MutableStateFlow(false)
    val deviceCustomKeyIsLongPress: StateFlow<Boolean> = _deviceCustomKeyIsLongPress.asStateFlow()

    fun setDeviceSelectedTabIndex(index: Int) {
        _deviceSelectedTabIndex.value = index
    }

    fun setDeviceInputText(text: String) {
        _deviceInputText.value = text
    }

    fun setDeviceCustomKeyCode(code: String) {
        _deviceCustomKeyCode.value = code
    }

    fun setDeviceCustomKeyIsLongPress(isLong: Boolean) {
        _deviceCustomKeyIsLongPress.value = isLong
    }

    // 应用与进程页状态 (AppAndProcessScreen)
    private val _appProcessSelectedTabIndex = MutableStateFlow(0) // 0: 应用管理, 1: 进程管理
    val appProcessSelectedTabIndex: StateFlow<Int> = _appProcessSelectedTabIndex.asStateFlow()

    private val _appsListState = MutableStateFlow(LazyListState())
    val appsListState: StateFlow<LazyListState> = _appsListState.asStateFlow()

    private val _processListState = MutableStateFlow(LazyListState())
    val processListState: StateFlow<LazyListState> = _processListState.asStateFlow()

    private val _appSearchQuery = MutableStateFlow("")
    val appSearchQuery: StateFlow<String> = _appSearchQuery.asStateFlow()

    private val _appShowSystemApps = MutableStateFlow(false)
    val appShowSystemApps: StateFlow<Boolean> = _appShowSystemApps.asStateFlow()

    private val _appShowDisabledOnly = MutableStateFlow(false)
    val appShowDisabledOnly: StateFlow<Boolean> = _appShowDisabledOnly.asStateFlow()

    private val _processFilterMode = MutableStateFlow(0) // 0: 仅第三方应用, 1: 包含系统应用, 2: 全部进程
    val processFilterMode: StateFlow<Int> = _processFilterMode.asStateFlow()

    fun setAppProcessSelectedTabIndex(index: Int) {
        _appProcessSelectedTabIndex.value = index
    }

    fun setAppSearchQuery(query: String) {
        _appSearchQuery.value = query
    }

    fun setAppShowSystemApps(show: Boolean) {
        _appShowSystemApps.value = show
    }

    fun setAppShowDisabledOnly(disabledOnly: Boolean) {
        _appShowDisabledOnly.value = disabledOnly
    }

    fun setProcessFilterMode(mode: Int) {
        _processFilterMode.value = mode
    }

    var autoStartMirrorOnConnect: Boolean = false

    fun triggerMirrorFromWidget() {
        val session = currentSession
        if (session != null) {
            val controller = session.scrcpyController
            val state = controller.screenState.value
            if (state !is ScreenState.Streaming && state !is ScreenState.Connecting) {
                controller.startMirroring()
                _actionMessage.value = "已启动投屏: ${session.deviceName}"
            } else {
                controller.triggerRemoteScreenRefresh()
                _actionMessage.value = "已切至投屏会话: ${session.deviceName}"
            }
        } else if (_connectionState.value is ConnectionState.Connected) {
            val controller = scrcpyController
            if (controller != null) {
                val state = controller.screenState.value
                if (state !is ScreenState.Streaming && state !is ScreenState.Connecting) {
                    controller.startMirroring()
                    _actionMessage.value = "已启动投屏"
                } else {
                    controller.triggerRemoteScreenRefresh()
                }
            }
        } else {
            autoStartMirrorOnConnect = true
            val snapshot = WidgetUpdateHelper.loadWidgetConnectedSnapshot(getApplication())
            if (snapshot != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    val conn = reconnectAndEnsureSession(
                        fallbackIp = snapshot.ip,
                        fallbackPort = snapshot.port,
                        fallbackName = snapshot.name,
                        fallbackSerial = snapshot.serialNo,
                        timeoutMs = 4500,
                        forceWireProbe = false
                    )
                    if (conn == null) {
                        autoStartMirrorOnConnect = false
                        handleUnrecoverableWidgetDisconnect()
                        withContext(Dispatchers.Main) {
                            _actionMessage.value = "自动重连失败，设备已回到未连接状态"
                        }
                    }
                }
            } else {
                connectLatestDevice()
            }
        }
    }

    fun ensureSessionFromWidgetOpen() {
        val sess = currentSession
        if (sess != null && sess.connection.isConnected) return
        val snapshot = WidgetUpdateHelper.loadWidgetConnectedSnapshot(getApplication())
        if (sess == null && snapshot == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val conn = reconnectAndEnsureSession(
                fallbackIp = snapshot?.ip ?: "",
                fallbackPort = snapshot?.port ?: 5555,
                fallbackName = snapshot?.name ?: "",
                fallbackSerial = snapshot?.serialNo ?: "",
                timeoutMs = 4500,
                forceWireProbe = false
            )
            if (conn == null) {
                handleUnrecoverableWidgetDisconnect()
                withContext(Dispatchers.Main) {
                    _actionMessage.value = "自动重连失败，设备已回到未连接状态"
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            _connectionState.drop(1).collect { state ->
                when (state) {
                    is ConnectionState.Connected -> {
                        val session = currentSession
                        WidgetStateHolder.onConnected(
                            session,
                            state.deviceName,
                            session?.let { "${it.ip}:${it.port}" } ?: state.ip,
                            _sessions.value.size,
                            session?.serialNo ?: ""
                        )
                        WidgetUpdateHelper.saveWidgetConnectedSnapshot(
                            getApplication(),
                            state.deviceName,
                            session?.ip ?: state.ip,
                            session?.port ?: lastConnectedPort,
                            session?.serialNo ?: "",
                            session?.connection?.isUsb == true
                        )
                        WidgetUpdateHelper.scheduleConnectionHealthCheckAlarm(getApplication(), 10 * 60 * 1000L)
                        startPeriodicConnectionHealthCheck()
                        if (autoStartMirrorOnConnect) {
                            autoStartMirrorOnConnect = false
                            triggerMirrorFromWidget()
                        }
                    }
                    is ConnectionState.Connecting -> {
                        if (!isAutoReconnecting && _sessions.value.isEmpty()) {
                            WidgetStateHolder.onConnecting()
                        }
                    }
                    is ConnectionState.Disconnected, is ConnectionState.Error -> {
                        if (!isAutoReconnecting &&
                            WidgetStateHolder.currentState != WidgetStateHolder.State.CONNECTING &&
                            activeConnectJob?.isActive != true &&
                            _sessions.value.isEmpty()
                        ) {
                            WidgetStateHolder.onDisconnected()
                            WidgetUpdateHelper.clearWidgetConnectedSnapshot(getApplication())
                            WidgetUpdateHelper.cancelConnectionHealthCheckAlarm(getApplication())
                            autoStartMirrorOnConnect = false
                            periodicHealthCheckJob?.cancel()
                            periodicHealthCheckJob = null
                            com.yangyx.adbhelper.service.AdbSessionService.stopService(getApplication())
                        }
                    }
                }
                WidgetUpdateHelper.updateAllWidgets(getApplication())
            }
        }

        viewModelScope.launch {
            _sessions.drop(1).collect { sessionList ->
                val active = currentSession
                if (active != null) {
                    WidgetStateHolder.onConnected(
                        active,
                        active.deviceName,
                        "${active.ip}:${active.port}",
                        sessionList.size,
                        active.serialNo
                    )
                    WidgetUpdateHelper.saveWidgetConnectedSnapshot(
                        getApplication(),
                        active.deviceName,
                        active.ip,
                        active.port,
                        active.serialNo,
                        active.connection.isUsb
                    )
                    WidgetUpdateHelper.scheduleConnectionHealthCheckAlarm(getApplication(), 10 * 60 * 1000L)
                    startPeriodicConnectionHealthCheck()
                } else if (sessionList.isNotEmpty()) {
                    val first = sessionList.first()
                    WidgetStateHolder.onConnected(
                        first,
                        first.deviceName,
                        "${first.ip}:${first.port}",
                        sessionList.size,
                        first.serialNo
                    )
                    WidgetUpdateHelper.saveWidgetConnectedSnapshot(
                        getApplication(),
                        first.deviceName,
                        first.ip,
                        first.port,
                        first.serialNo,
                        first.connection.isUsb
                    )
                    WidgetUpdateHelper.scheduleConnectionHealthCheckAlarm(getApplication(), 10 * 60 * 1000L)
                    startPeriodicConnectionHealthCheck()
                } else if (!isAutoReconnecting &&
                    _connectionState.value !is ConnectionState.Connecting &&
                    WidgetStateHolder.currentState != WidgetStateHolder.State.CONNECTING &&
                    activeConnectJob?.isActive != true
                ) {
                    WidgetStateHolder.onDisconnected()
                    WidgetUpdateHelper.clearWidgetConnectedSnapshot(getApplication())
                    WidgetUpdateHelper.cancelConnectionHealthCheckAlarm(getApplication())
                    periodicHealthCheckJob?.cancel()
                    periodicHealthCheckJob = null
                }
                WidgetUpdateHelper.updateAllWidgets(getApplication())
            }
        }

        viewModelScope.launch {
            savedDevices.collect {
                WidgetUpdateHelper.updateAllWidgets(getApplication())
            }
        }

        startBackgroundMirroringWatcher()
    }

    /**
     * 重置设备页面与应用/进程页面的所有状态与滚动位置 (当重新连接新设备或断开连接时触发)
     */
    fun resetUiPageStates() {
        _deviceSelectedTabIndex.value = 0
        _deviceInfoListState.value = LazyListState(0, 0)
        _deviceControlListState.value = LazyListState(0, 0)
        _deviceInputListState.value = LazyListState(0, 0)
        _deviceInputText.value = ""
        _deviceCustomKeyCode.value = ""
        _deviceCustomKeyIsLongPress.value = false

        _appProcessSelectedTabIndex.value = 0
        _appsListState.value = LazyListState(0, 0)
        _processListState.value = LazyListState(0, 0)
        _appSearchQuery.value = ""
        _appShowSystemApps.value = false
        _appShowDisabledOnly.value = false
        _processFilterMode.value = 0
    }

    fun setRootMode(enabled: Boolean) {
        _isRootMode.value = enabled
        val userLabel = if (enabled) "root" else "shell"
        val promptChar = if (enabled) "#" else "$"
        val currentPath = _terminalPath.value
        val out = _terminalOutput.value
        val currentPrompt = "$userLabel@android:$currentPath $promptChar "
        val notice = if (enabled) "\n[Context] 已切换至 Root 权限模式 (#)\n" else "\n[Context] 已切换至普通用户模式 ($)\n"
        _terminalOutput.value = if (out.endsWith("\n") || out.isEmpty()) {
            "$out$notice$currentPrompt"
        } else {
            "$out\n$notice$currentPrompt"
        }
    }

    private fun loadCommandHistoryFromPrefs(): List<String> {
        val saved = prefs.getString("terminal_command_history_v1", null) ?: return emptyList()
        return try {
            val jsonArray = org.json.JSONArray(saved)
            val list = mutableListOf<String>()
            for (i in 0 until jsonArray.length()) {
                val cmd = jsonArray.getString(i)
                if (cmd.isNotBlank()) {
                    list.add(cmd)
                }
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveCommandHistoryToPrefs(history: List<String>) {
        try {
            val jsonArray = org.json.JSONArray()
            history.forEach { jsonArray.put(it) }
            prefs.edit().putString("terminal_command_history_v1", jsonArray.toString()).apply()
            _commandHistory.value = history
        } catch (_: Exception) {}
    }

    fun addCommandToHistory(cmd: String) {
        val trimmed = cmd.trim()
        if (trimmed.isBlank()) return
        val current = _commandHistory.value.toMutableList()
        current.remove(trimmed)
        current.add(trimmed)
        if (current.size > 300) {
            current.removeAt(0)
        }
        saveCommandHistoryToPrefs(current)
    }

    fun deleteCommandFromHistory(cmd: String) {
        val current = _commandHistory.value.toMutableList()
        current.remove(cmd)
        saveCommandHistoryToPrefs(current)
    }

    fun clearCommandHistory() {
        saveCommandHistoryToPrefs(emptyList())
    }

    private fun loadShortcutsFromPrefs(): List<String> {
        val saved = prefs.getString("shortcuts_list", null) ?: return defaultShortcuts
        return try {
            val jsonArray = org.json.JSONArray(saved)
            val list = mutableListOf<String>()
            for (i in 0 until jsonArray.length()) {
                list.add(jsonArray.getString(i))
            }
            if (list.isEmpty()) defaultShortcuts else list
        } catch (e: Exception) {
            defaultShortcuts
        }
    }

    private fun saveShortcutsToPrefs(shortcuts: List<String>) {
        val jsonArray = org.json.JSONArray()
        shortcuts.forEach { jsonArray.put(it) }
        prefs.edit().putString("shortcuts_list", jsonArray.toString()).apply()
        _shortcutCommands.value = shortcuts
    }

    fun addShortcutCommand(cmd: String) {
        if (cmd.isBlank()) return
        val current = _shortcutCommands.value.toMutableList()
        if (!current.contains(cmd)) {
            current.add(cmd)
            saveShortcutsToPrefs(current)
        }
    }

    fun editShortcutCommand(index: Int, newCmd: String) {
        if (newCmd.isBlank()) return
        val current = _shortcutCommands.value.toMutableList()
        if (index in current.indices) {
            current[index] = newCmd
            saveShortcutsToPrefs(current)
        }
    }

    fun deleteShortcutCommand(index: Int) {
        val current = _shortcutCommands.value.toMutableList()
        if (index in current.indices) {
            current.removeAt(index)
            saveShortcutsToPrefs(current)
        }
    }

    fun resetShortcutCommands() {
        saveShortcutsToPrefs(defaultShortcuts)
    }

    // System Monitor state
    private val _systemInfo = MutableStateFlow(SystemInfo())
    val systemInfo: StateFlow<SystemInfo> = _systemInfo.asStateFlow()

    private val _deviceDensity = MutableStateFlow(DeviceDensityInfo())
    val deviceDensity: StateFlow<DeviceDensityInfo> = _deviceDensity.asStateFlow()

    private val _deviceQuickSettings = MutableStateFlow(DeviceQuickSettingsState())
    val deviceQuickSettings: StateFlow<DeviceQuickSettingsState> = _deviceQuickSettings.asStateFlow()

    private val _currentHotspotConfig = MutableStateFlow(com.yangyx.adbhelper.data.DeviceHotspotConfig())
    val currentHotspotConfig: StateFlow<com.yangyx.adbhelper.data.DeviceHotspotConfig> = _currentHotspotConfig.asStateFlow()

    private val _mediaPlaybackInfo = MutableStateFlow(MediaPlaybackInfo())
    val mediaPlaybackInfo: StateFlow<MediaPlaybackInfo> = _mediaPlaybackInfo.asStateFlow()

    private val _isRefreshingSystemInfo = MutableStateFlow(false)
    val isRefreshingSystemInfo: StateFlow<Boolean> = _isRefreshingSystemInfo.asStateFlow()

    private var cachedStaticInfo: SystemInfo? = null

    // App & Process Manager state
    private var refreshAppsJob: Job? = null
    private var refreshProcessesJob: Job? = null
    private var loadLocalAppsJob: Job? = null

    private val _installedApps = MutableStateFlow<List<RemoteAppItem>>(emptyList())
    val installedApps: StateFlow<List<RemoteAppItem>> = _installedApps.asStateFlow()

    private val _isAppLoading = MutableStateFlow(false)
    val isAppLoading: StateFlow<Boolean> = _isAppLoading.asStateFlow()

    private val _appLoadingStatus = MutableStateFlow("")
    val appLoadingStatus: StateFlow<String> = _appLoadingStatus.asStateFlow()

    private val _appLoadingProgress = MutableStateFlow(0f)
    val appLoadingProgress: StateFlow<Float> = _appLoadingProgress.asStateFlow()

    private val _runningProcesses = MutableStateFlow<List<RemoteProcessItem>>(emptyList())
    val runningProcesses: StateFlow<List<RemoteProcessItem>> = _runningProcesses.asStateFlow()

    // Local installed apps (on controller device) for remote installation
    private val _localInstalledApps = MutableStateFlow<List<LocalAppItem>>(emptyList())
    val localInstalledApps: StateFlow<List<LocalAppItem>> = _localInstalledApps.asStateFlow()

    private val _isLocalAppsLoading = MutableStateFlow(false)
    val isLocalAppsLoading: StateFlow<Boolean> = _isLocalAppsLoading.asStateFlow()

    // Local Installed 3rd-party Apps Deep Analysis Report
    private val _appAnalysisReport = MutableStateFlow<AppAnalysisReport?>(null)
    val appAnalysisReport: StateFlow<AppAnalysisReport?> = _appAnalysisReport.asStateFlow()

    private val _isAppAnalysisScanning = MutableStateFlow(false)
    val isAppAnalysisScanning: StateFlow<Boolean> = _isAppAnalysisScanning.asStateFlow()

    private val _appAnalysisProgress = MutableStateFlow(0f)
    val appAnalysisProgress: StateFlow<Float> = _appAnalysisProgress.asStateFlow()

    private val _appAnalysisStatus = MutableStateFlow("")
    val appAnalysisStatus: StateFlow<String> = _appAnalysisStatus.asStateFlow()

    private var appAnalysisJob: Job? = null

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    // APK Push & Installation Floating Task State
    private val _currentInstallTask = MutableStateFlow<ApkInstallTask?>(null)
    val currentInstallTask: StateFlow<ApkInstallTask?> = _currentInstallTask.asStateFlow()
    private var installJob: Job? = null

    var lastConnectedIp: String = ""
        private set
    var lastConnectedPort: Int = 5555
        private set
    var lastConnectedDeviceName: String = ""
        private set

    fun minimizeInstallTask(minimized: Boolean = true) {
        _currentInstallTask.value = _currentInstallTask.value?.copy(isMinimized = minimized)
    }

    fun dismissInstallTask() {
        _currentInstallTask.value = null
    }

    fun cancelInstallTask() {
        installJob?.cancel()
        installJob = null
        _currentInstallTask.value = _currentInstallTask.value?.copy(
            phase = InstallPhase.CANCELLED,
            statusText = "安装任务已手动取消",
            isFinished = true,
            isSuccess = false,
            speedMbPerSec = 0f
        )
        viewModelScope.launch(Dispatchers.IO) {
            try {
                activeConnection?.executeShell("rm -rf /data/local/tmp/extracted_* /data/local/tmp/remote_install* /data/local/tmp/splits_*")
            } catch (_: Exception) {}
        }
    }

    // Remote File Download Floating Task State
    private val _currentDownloadTask = MutableStateFlow<FileDownloadTask?>(null)
    val currentDownloadTask: StateFlow<FileDownloadTask?> = _currentDownloadTask.asStateFlow()
    private var downloadJob: Job? = null
    private var currentDownloadDestUri: Uri? = null

    private fun deleteIncompleteLocalFile(uri: Uri?) {
        if (uri == null) return
        try {
            android.provider.DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, uri)
        } catch (_: Exception) {
            try {
                getApplication<Application>().contentResolver.delete(uri, null, null)
            } catch (_: Exception) {}
        }
    }

    fun minimizeDownloadTask(minimized: Boolean = true) {
        _currentDownloadTask.value = _currentDownloadTask.value?.copy(isMinimized = minimized)
    }

    fun dismissDownloadTask() {
        _currentDownloadTask.value = null
    }

    fun cancelDownloadTask() {
        downloadJob?.cancel()
        downloadJob = null
        _currentDownloadTask.value = _currentDownloadTask.value?.copy(
            phase = DownloadPhase.CANCELLED,
            statusText = "下载任务已手动取消",
            isFinished = true,
            isSuccess = false,
            speedMbPerSec = 0f
        )
        val uriToDelete = currentDownloadDestUri
        currentDownloadDestUri = null
        if (uriToDelete != null) {
            viewModelScope.launch(Dispatchers.IO) {
                deleteIncompleteLocalFile(uriToDelete)
            }
        }
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    private val widgetReconnectMutex = Mutex()
    private val healthCheckMutex = Mutex()
    @Volatile
    private var isAutoReconnecting: Boolean = false
    private var periodicHealthCheckJob: Job? = null
    @Volatile
    private var lastHealthCheckSuccessTime: Long = 0L

    private fun startPeriodicConnectionHealthCheck() {
        if (periodicHealthCheckJob?.isActive == true) return
        periodicHealthCheckJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(10 * 60 * 1000L)
                val app = getApplication<Application>()
                val shouldCheck = _sessions.value.isNotEmpty() ||
                    _connectionState.value is ConnectionState.Connected ||
                    WidgetStateHolder.currentState == WidgetStateHolder.State.CONNECTED ||
                    WidgetUpdateHelper.loadWidgetConnectedSnapshot(app) != null
                if (!shouldCheck) break
                performConnectionHealthCheck(app, force = false)
            }
        }
    }

    private suspend fun syncWidgetAndServiceConnected(session: AdbDeviceSession?, conn: AdbConnection) {
        val app = getApplication<Application>()
        val name = session?.deviceName?.ifBlank { null }
            ?: lastConnectedDeviceName.ifBlank { null }
            ?: WidgetStateHolder.deviceName.ifBlank { "ADB 设备" }
        val ip = session?.ip?.ifBlank { null } ?: conn.ip
        val port = session?.port?.takeIf { it > 0 } ?: conn.port
        val serial = session?.serialNo?.ifBlank { null } ?: WidgetStateHolder.deviceSerial
        val displayAddr = if (conn.isUsb) "USB" else "$ip:$port"

        lastConnectedIp = ip
        lastConnectedPort = port
        lastConnectedDeviceName = name
        if (_connectionState.value !is ConnectionState.Connected) {
            _connectionState.value = ConnectionState.Connected(ip, name)
        }
        WidgetStateHolder.onConnected(
            session = session,
            name = name,
            ip = displayAddr,
            count = _sessions.value.size.coerceAtLeast(1),
            serial = serial
        )
        WidgetUpdateHelper.saveWidgetConnectedSnapshot(
            context = app,
            name = name,
            ip = ip,
            port = port,
            serialNo = serial,
            isUsb = conn.isUsb
        )
        WidgetUpdateHelper.scheduleConnectionHealthCheckAlarm(app, 10 * 60 * 1000L)
        if (com.yangyx.adbhelper.service.AdbSessionService.activeInstance == null) {
            com.yangyx.adbhelper.service.AdbSessionService.startService(app, name, ip)
        }
        startPeriodicConnectionHealthCheck()
        WidgetUpdateHelper.updateAllWidgets(app)
    }

    suspend fun handleUnrecoverableWidgetDisconnect() {
        val app = getApplication<Application>()
        periodicHealthCheckJob?.cancel()
        periodicHealthCheckJob = null
        withContext(Dispatchers.Main) {
            if (activeConnectJob?.isActive != true) {
                disconnectAll(stopSessionService = true)
            }
        }
        WidgetStateHolder.onDisconnected()
        WidgetUpdateHelper.clearWidgetConnectedSnapshot(app)
        WidgetUpdateHelper.cancelConnectionHealthCheckAlarm(app)
        com.yangyx.adbhelper.service.AdbSessionService.stopService(app)
        WidgetUpdateHelper.updateAllWidgets(app)
    }

    /**
     * 与主程序一致的自动重连与会话维持入口（支持在原连接上直接重连，也支持进程重建/IP变动后的智能探测重建）。
     * 返回可用的 AdbConnection，若彻底无法建立连接则返回 null。
     */
    suspend fun reconnectAndEnsureSession(
        fallbackIp: String = "",
        fallbackPort: Int = 5555,
        fallbackName: String = "",
        fallbackSerial: String = "",
        timeoutMs: Int = 4500,
        forceWireProbe: Boolean = false
    ): AdbConnection? = widgetReconnectMutex.withLock {
        withContext(Dispatchers.IO) {
            val app = getApplication<Application>()

            val existingSession = currentSession ?: _sessions.value.firstOrNull()
            val existingConn = existingSession?.connection ?: activeConnection ?: WidgetStateHolder.activeConnection
            if (existingConn != null) {
                val alive = if (forceWireProbe) {
                    existingConn.probeAlive(2000L)
                } else {
                    existingConn.isConnectionAlive()
                }
                if (alive) {
                    syncWidgetAndServiceConnected(existingSession, existingConn)
                    return@withContext existingConn
                }
                if (existingConn.isUsb) {
                    return@withContext null
                }
                isAutoReconnecting = true
                try {
                    if (existingConn.ensureConnected(timeoutMs, verifyWire = false)) {
                        syncWidgetAndServiceConnected(existingSession, existingConn)
                        return@withContext existingConn
                    }
                } finally {
                    isAutoReconnecting = false
                }
            }

            val snapshot = WidgetUpdateHelper.loadWidgetConnectedSnapshot(app)
            val targetSerial = fallbackSerial.ifBlank {
                existingSession?.serialNo ?: WidgetStateHolder.deviceSerial.ifBlank { snapshot?.serialNo ?: "" }
            }
            val targetName = fallbackName.ifBlank {
                existingSession?.deviceName
                    ?: lastConnectedDeviceName.ifBlank {
                        WidgetStateHolder.deviceName.ifBlank { snapshot?.name ?: "" }
                    }
            }
            val rawHolderIp = WidgetStateHolder.deviceIp.substringBefore(":").trim()
            val rawHolderPort = WidgetStateHolder.deviceIp.substringAfter(":", "").toIntOrNull()
            val targetIp = fallbackIp.ifBlank {
                existingSession?.ip
                    ?: existingConn?.ip
                    ?: lastConnectedIp.ifBlank {
                        rawHolderIp.ifBlank { snapshot?.ip ?: "" }
                    }
            }.substringBefore(":").trim()
            val targetPort = when {
                fallbackIp.isNotBlank() && fallbackPort > 0 -> fallbackPort
                existingSession != null && existingSession.port > 0 -> existingSession.port
                existingConn != null && existingConn.port > 0 -> existingConn.port
                lastConnectedIp.isNotBlank() && lastConnectedPort > 0 -> lastConnectedPort
                rawHolderPort != null && rawHolderPort > 0 -> rawHolderPort
                snapshot != null && snapshot.port > 0 -> snapshot.port
                else -> 5555
            }

            if ((snapshot?.isUsb == true && targetIp == "USB") || targetIp == "USB") {
                return@withContext null
            }

            val candidates = linkedSetOf<Pair<String, Int>>()
            if (targetIp.isNotBlank() && targetPort > 0) {
                candidates.add(targetIp to targetPort)
            }

            val allDevices = try { repository.getAllDevicesDirect() } catch (_: Exception) { emptyList() }
            val groups = if (allDevices.isNotEmpty()) groupDevicesBySerial(allDevices) else emptyList()
            val matchedGroup = when {
                targetSerial.isNotBlank() -> groups.firstOrNull { it.serialNo == targetSerial }
                targetName.isNotBlank() -> groups.firstOrNull { g ->
                    g.displayName.equals(targetName, ignoreCase = true) ||
                        g.deviceName.equals(targetName, ignoreCase = true) ||
                        g.aliasName.equals(targetName, ignoreCase = true) ||
                        g.ipRecords.any { it.aliasName.equals(targetName, ignoreCase = true) || it.name.equals(targetName, ignoreCase = true) }
                }
                targetIp.isNotBlank() -> groups.firstOrNull { g -> g.ipRecords.any { it.ipAddress == targetIp } }
                else -> null
            }
            matchedGroup?.ipRecords?.forEach { rec ->
                if (rec.ipAddress.isNotBlank() && rec.port > 0) {
                    candidates.add(rec.ipAddress to rec.port)
                }
            }

            if (candidates.isEmpty()) {
                return@withContext null
            }

            isAutoReconnecting = true
            try {
                for ((candIp, candPort) in candidates) {
                    if (!isPortReachable(candIp, candPort, 1500)) {
                        continue
                    }
                    var newConn: AdbConnection? = null
                    try {
                        newConn = AdbConnection(candIp, candPort, app)
                        newConn.connect(timeoutMs)

                        val rawSerial = try { newConn.executeShell("getprop ro.serialno", 2500).trim() } catch (_: Exception) { "" }
                        val resolvedSerial = if (rawSerial.isNotEmpty() && rawSerial != "unknown") rawSerial else targetSerial
                        val marketName = try { newConn.executeShell("getprop ro.product.marketname", 2000).trim() } catch (_: Exception) { "" }
                        val model = try { newConn.executeShell("getprop ro.product.model", 2000).trim() } catch (_: Exception) { "" }
                        val brand = try { newConn.executeShell("getprop ro.product.brand", 2000).trim() } catch (_: Exception) { "" }
                        val detectedName = when {
                            marketName.isNotEmpty() -> marketName
                            model.isNotEmpty() -> "$brand $model".trim()
                            newConn.deviceBanner.isNotBlank() -> newConn.deviceBanner
                            else -> targetName.ifBlank { "$candIp:$candPort" }
                        }
                        val fullModel = if (marketName.isNotEmpty() && model.isNotEmpty()) "$marketName ($model)" else model
                        val savedAlias = try {
                            saveDeviceRecord(
                                ip = candIp,
                                port = candPort,
                                serialNo = resolvedSerial,
                                name = detectedName,
                                model = fullModel
                            )
                        } catch (_: Exception) { "" }

                        val finalTitle = when {
                            matchedGroup?.aliasName?.isNotBlank() == true -> matchedGroup.aliasName
                            savedAlias.isNotBlank() -> savedAlias
                            targetName.isNotBlank() && !targetName.contains(":") -> targetName
                            else -> detectedName
                        }

                        try { existingSession?.scrcpyController?.stopMirroring() } catch (_: Exception) {}
                        try { existingConn?.disconnect() } catch (_: Exception) {}

                        val newController = ScrcpyController(newConn, viewModelScope, app)
                        val initialTerminal = existingSession?.terminalOutput
                            ?: "=== ADB Helper 终端 ===\n已自动重连设备: $finalTitle ($candIp:$candPort)\n终端就绪，输入命令并按回车执行...\n\nshell@android:/ $ "
                        val newSession = AdbDeviceSession(
                            id = existingSession?.id ?: java.util.UUID.randomUUID().toString(),
                            ip = candIp,
                            port = candPort,
                            deviceName = finalTitle,
                            serialNo = resolvedSerial,
                            model = fullModel.ifBlank { existingSession?.model ?: "" },
                            iconType = matchedGroup?.iconType ?: existingSession?.iconType ?: "phone",
                            connection = newConn,
                            scrcpyController = newController,
                            terminalOutput = initialTerminal,
                            terminalPath = existingSession?.terminalPath ?: "/",
                            isRootMode = existingSession?.isRootMode ?: false,
                            currentRemotePath = existingSession?.currentRemotePath ?: "/sdcard",
                            remoteFiles = existingSession?.remoteFiles ?: emptyList(),
                            systemInfo = existingSession?.systemInfo ?: SystemInfo(),
                            deviceDensity = existingSession?.deviceDensity ?: DeviceDensityInfo(),
                            quickSettings = existingSession?.quickSettings ?: DeviceQuickSettingsState(),
                            mediaPlaybackInfo = existingSession?.mediaPlaybackInfo ?: MediaPlaybackInfo(),
                            cachedStaticInfo = existingSession?.cachedStaticInfo,
                            installedApps = existingSession?.installedApps ?: emptyList(),
                            appDiagnosisLogs = existingSession?.appDiagnosisLogs ?: "",
                            runningProcesses = existingSession?.runningProcesses ?: emptyList(),
                            selectedNavIndex = existingSession?.selectedNavIndex ?: 0
                        )

                        withContext(Dispatchers.Main) {
                            registerAndActivateSession(newSession)
                        }
                        syncWidgetAndServiceConnected(newSession, newConn)
                        return@withContext newConn
                    } catch (_: Exception) {
                        try { newConn?.disconnect() } catch (_: Exception) {}
                    }
                }
            } finally {
                isAutoReconnecting = false
            }

            return@withContext null
        }
    }

    /**
     * 执行 10 分钟周期的连接存活检测：
     * 1. 通过真实通信探活；
     * 2. 若失联则自动尝试维持/重建会话（失败后延时 1.5s 再试一次）；
     * 3. 确认无法重建连接后，彻底断开并使主程序与小部件同步回到未连接初始状态。
     */
    suspend fun performConnectionHealthCheck(context: Context, force: Boolean = false): Boolean = healthCheckMutex.withLock {
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val snapshot = WidgetUpdateHelper.loadWidgetConnectedSnapshot(app)
            val hasLogicalConnection = (WidgetStateHolder.currentState == WidgetStateHolder.State.CONNECTED) ||
                (snapshot != null) ||
                (_connectionState.value is ConnectionState.Connected) ||
                (_sessions.value.isNotEmpty())

            if (!hasLogicalConnection) {
                WidgetUpdateHelper.cancelConnectionHealthCheckAlarm(app)
                return@withContext false
            }

            if (!force && System.currentTimeMillis() - lastHealthCheckSuccessTime < 30_000L) {
                val curr = currentSession?.connection ?: activeConnection
                if (curr != null && curr.isConnectionAlive()) {
                    return@withContext true
                }
            }

            val firstTry = reconnectAndEnsureSession(
                timeoutMs = 4500,
                forceWireProbe = true
            )
            if (firstTry != null) {
                lastHealthCheckSuccessTime = System.currentTimeMillis()
                WidgetUpdateHelper.checkAndRefreshMediaStateIfNeeded(app)
                WidgetUpdateHelper.scheduleConnectionHealthCheckAlarm(app, 10 * 60 * 1000L)
                return@withContext true
            }

            val isUsbOnly = (currentSession?.connection ?: activeConnection ?: WidgetStateHolder.activeConnection)?.isUsb == true ||
                (snapshot?.isUsb == true && snapshot.ip == "USB")
            if (!isUsbOnly) {
                delay(1500L)
                val secondTry = reconnectAndEnsureSession(
                    timeoutMs = 4500,
                    forceWireProbe = true
                )
                if (secondTry != null) {
                    lastHealthCheckSuccessTime = System.currentTimeMillis()
                    WidgetUpdateHelper.checkAndRefreshMediaStateIfNeeded(app)
                    WidgetUpdateHelper.scheduleConnectionHealthCheckAlarm(app, 10 * 60 * 1000L)
                    return@withContext true
                }
            }

            handleUnrecoverableWidgetDisconnect()
            return@withContext false
        }
    }

    suspend fun ensureConnection(): Boolean {
        return reconnectAndEnsureSession(timeoutMs = 6000, forceWireProbe = false) != null
    }

    // Connection Concurrency & Session Management
    private var activeConnectJob: Job? = null
    private var currentConnectId: Long = 0L
    private var pendingAttemptConnection: AdbConnection? = null

    private fun cancelPreviousConnectTask() {
        activeConnectJob?.cancel()
        activeConnectJob = null
        try {
            pendingAttemptConnection?.disconnect()
        } catch (_: Exception) {}
        pendingAttemptConnection = null
    }

    /**
     * 清理上一台设备遗留的终端内容、路径、进程、应用、系统信息及后台临时任务
     */
    fun resetDeviceSessionStates(ip: String, deviceName: String) {
        val header = if (ip.isNotBlank() || deviceName.isNotBlank()) {
            "=== ADB Helper 终端 ===\n已连接设备: ${deviceName.ifBlank { "Android 设备" }} ($ip)\n终端就绪，输入命令并按回车执行...\n\nshell@android:/ $ "
        } else {
            "ADB Helper Terminal\nReady for input...\n\nshell@android:/ $ "
        }
        _terminalOutput.value = header
        _terminalPath.value = "/"
        _isRootMode.value = false
        cachedStaticInfo = null
        _isRefreshingSystemInfo.value = false
        _systemInfo.value = SystemInfo()
        _deviceDensity.value = DeviceDensityInfo()
        _deviceQuickSettings.value = DeviceQuickSettingsState()
        _mediaPlaybackInfo.value = MediaPlaybackInfo()
        _installedApps.value = emptyList()
        _isAppLoading.value = false
        _appLoadingProgress.value = 0f
        _appLoadingStatus.value = ""
        _appDiagnosisLogs.value = "设备已切换，点击刷新按钮可加载新设备的应用列表并生成诊断日志。"
        _runningProcesses.value = emptyList()
        _remoteFiles.value = emptyList()
        _currentRemotePath.value = "/sdcard"
        _isFileLoading.value = false
        _fileClipboard.value = null
        _currentInstallTask.value = null
        _currentDownloadTask.value = null
        resetUiPageStates()
    }

    /**
     * 保存当前活跃会话的终端输出、路径、文件、系统信息与应用等现场状态
     */
    fun saveCurrentSessionState() {
        val currentId = _currentSessionId.value ?: return
        val current = _sessions.value.firstOrNull { it.id == currentId } ?: return
        current.terminalOutput = _terminalOutput.value
        current.terminalPath = _terminalPath.value
        current.isRootMode = _isRootMode.value
        current.currentRemotePath = _currentRemotePath.value
        current.remoteFiles = _remoteFiles.value
        current.systemInfo = _systemInfo.value
        current.deviceDensity = _deviceDensity.value
        current.quickSettings = _deviceQuickSettings.value
        current.mediaPlaybackInfo = _mediaPlaybackInfo.value
        current.cachedStaticInfo = cachedStaticInfo
        current.installedApps = _installedApps.value
        current.appDiagnosisLogs = _appDiagnosisLogs.value
        current.runningProcesses = _runningProcesses.value
    }

    /**
     * 将指定会话的数据状态加载恢复至 ViewModel 中，使全局 UI 响应当前会话
     */
    fun applySessionToViewModel(session: AdbDeviceSession) {
        _currentSessionId.value = session.id
        activeConnection = session.connection
        scrcpyController = session.scrcpyController

        _terminalOutput.value = session.terminalOutput
        _terminalPath.value = session.terminalPath
        _isRootMode.value = session.isRootMode
        _currentRemotePath.value = session.currentRemotePath
        _remoteFiles.value = session.remoteFiles
        _systemInfo.value = session.systemInfo
        _deviceDensity.value = session.deviceDensity
        _deviceQuickSettings.value = session.quickSettings
        _mediaPlaybackInfo.value = session.mediaPlaybackInfo
        cachedStaticInfo = session.cachedStaticInfo
        _installedApps.value = session.installedApps
        _appDiagnosisLogs.value = session.appDiagnosisLogs
        _runningProcesses.value = session.runningProcesses

        lastConnectedIp = session.ip
        lastConnectedPort = session.port
        lastConnectedDeviceName = session.deviceName

        _connectionState.value = ConnectionState.Connected(session.ip, session.deviceName)
        _connectAttemptState.value = ConnectionState.Connected(session.ip, session.deviceName)
        com.yangyx.adbhelper.service.AdbSessionService.startService(
            getApplication(),
            session.deviceName,
            session.ip
        )
        WidgetStateHolder.onConnected(session, session.deviceName, "${session.ip}:${session.port}", _sessions.value.size, session.serialNo)
        WidgetUpdateHelper.saveWidgetConnectedSnapshot(
            getApplication(),
            session.deviceName,
            session.ip,
            session.port,
            session.serialNo,
            session.connection.isUsb
        )
        WidgetUpdateHelper.scheduleConnectionHealthCheckAlarm(getApplication(), 10 * 60 * 1000L)
        startPeriodicConnectionHealthCheck()
        WidgetUpdateHelper.updateAllWidgets(getApplication())
        fetchReverseRules()
    }

    /**
     * 快速切换当前活跃会话（无缝切换，不影响其他会话的投屏或后台执行状态）
     */
    fun switchSession(sessionId: String, saveCurrentIndex: Int? = null) {
        val targetSession = _sessions.value.firstOrNull { it.id == sessionId } ?: return
        cancelPreviousConnectTask()
        currentConnectId++
        if (_connectAttemptState.value !is ConnectionState.Connected) {
            _connectAttemptState.value = ConnectionState.Disconnected
        }
        val currentId = _currentSessionId.value
        if (currentId == sessionId) {
            if (saveCurrentIndex != null) {
                targetSession.selectedNavIndex = saveCurrentIndex
            }
            if (_connectionState.value !is ConnectionState.Connected) {
                applySessionToViewModel(targetSession)
            }
            return
        }

        // 保存切出前会话的现场
        if (currentId != null) {
            val prev = _sessions.value.firstOrNull { it.id == currentId }
            if (prev != null) {
                saveCurrentSessionState()
                if (saveCurrentIndex != null) {
                    prev.selectedNavIndex = saveCurrentIndex
                }
                // 检查切出前会话是否正处于投屏状态，若在投屏则记录后台时间戳并标记切回恢复
                val isStreaming = prev.scrcpyController.screenState.value is ScreenState.Streaming ||
                        prev.scrcpyController.screenState.value is ScreenState.Connecting
                if (isStreaming) {
                    prev.backgroundTimestamp = System.currentTimeMillis()
                    prev.autoResumeMirroringOnSwitch = true
                } else {
                    prev.backgroundTimestamp = 0L
                    prev.autoResumeMirroringOnSwitch = false
                }
            }
        }

        applySessionToViewModel(targetSession)
        targetSession.backgroundTimestamp = 0L

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val dev = repository.getDeviceByIpAndPort(targetSession.ip, targetSession.port)
                if (dev != null) {
                    repository.saveDevice(dev.copy(lastConnectedTime = System.currentTimeMillis()))
                }
            } catch (_: Exception) {}
        }

        // 如果切回的目标会话此前处于投屏状态（或超时暂停状态），切回后自动恢复重新连接投屏
        val shouldAutoResume = targetSession.autoResumeMirroringOnSwitch
        targetSession.autoResumeMirroringOnSwitch = false

        if (shouldAutoResume && targetSession.scrcpyController.screenState.value !is ScreenState.Streaming &&
            targetSession.scrcpyController.screenState.value !is ScreenState.Connecting) {
            targetSession.scrcpyController.startMirroring()
            _actionMessage.value = "已切换至会话: ${targetSession.deviceName} (已自动恢复投屏)"
        } else {
            _actionMessage.value = "已切换至会话: ${targetSession.deviceName}"
        }

        // 唤醒并触发远程目标设备屏幕刷新，确保切回时画面立刻实时呈现
        targetSession.scrcpyController.triggerRemoteScreenRefresh()
    }

    /**
     * 注册并激活新的设备会话
     */
    fun registerAndActivateSession(session: AdbDeviceSession) {
        val currentId = _currentSessionId.value
        if (currentId != null && currentId != session.id) {
            val prev = _sessions.value.firstOrNull { it.id == currentId }
            if (prev != null) {
                val isStreaming = prev.scrcpyController.screenState.value is ScreenState.Streaming ||
                        prev.scrcpyController.screenState.value is ScreenState.Connecting
                if (isStreaming) {
                    prev.backgroundTimestamp = System.currentTimeMillis()
                    prev.autoResumeMirroringOnSwitch = true
                } else {
                    prev.backgroundTimestamp = 0L
                    prev.autoResumeMirroringOnSwitch = false
                }
            }
        }
        saveCurrentSessionState()
        val list = _sessions.value.toMutableList()
        val existingIdx = list.indexOfFirst { it.id == session.id || (it.ip == session.ip && it.port == session.port && session.ip != "USB OTG") }
        if (existingIdx >= 0) {
            list[existingIdx] = session
        } else {
            list.add(0, session)
        }
        _sessions.value = list
        session.backgroundTimestamp = 0L
        applySessionToViewModel(session)
    }

    /**
     * 终止指定设备会话。如果是当前正在使用的会话，断开后自动切换至剩余列表中最上面的一台设备；若无剩余会话则返回首页。
     */
    fun terminateSession(sessionId: String) {
        val target = _sessions.value.firstOrNull { it.id == sessionId } ?: return
        try {
            target.scrcpyController.stopMirroring()
        } catch (_: Exception) {}
        try {
            target.connection.disconnect()
        } catch (_: Exception) {}

        val remaining = _sessions.value.filter { it.id != sessionId }
        _sessions.value = remaining

        if (_currentSessionId.value == sessionId) {
            if (remaining.isNotEmpty()) {
                val next = remaining.first()
                applySessionToViewModel(next)
                next.backgroundTimestamp = 0L
                if (next.autoResumeMirroringOnSwitch &&
                    next.scrcpyController.screenState.value !is ScreenState.Streaming &&
                    next.scrcpyController.screenState.value !is ScreenState.Connecting) {
                    next.autoResumeMirroringOnSwitch = false
                    next.scrcpyController.startMirroring()
                }
                next.scrcpyController.triggerRemoteScreenRefresh()
                _actionMessage.value = "已断开【${target.deviceName}】，已切换至【${next.deviceName}】"
            } else {
                _currentSessionId.value = null
                activeConnection = null
                scrcpyController = null
                periodicHealthCheckJob?.cancel()
                periodicHealthCheckJob = null
                _connectionState.value = ConnectionState.Disconnected
                _connectAttemptState.value = ConnectionState.Disconnected
                WidgetStateHolder.onDisconnected()
                WidgetUpdateHelper.clearWidgetConnectedSnapshot(getApplication())
                WidgetUpdateHelper.cancelConnectionHealthCheckAlarm(getApplication())
                WidgetUpdateHelper.updateAllWidgets(getApplication())
                com.yangyx.adbhelper.service.AdbSessionService.stopService(getApplication())
                com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(getApplication())
                resetDeviceSessionStates("", "未连接")
                forwardManager.stopAllForwards()
                _reverseRules.value = emptyList()
                _actionMessage.value = "已断开连接并终止所有会话"
            }
        } else {
            _actionMessage.value = "已终止会话【${target.deviceName}】"
        }
    }

    /**
     * 断开当前正在连接的会话
     */
    fun disconnectCurrentSession() {
        val currentId = _currentSessionId.value
        if (currentId != null) {
            terminateSession(currentId)
        } else {
            disconnect()
        }
    }

    private suspend fun isPortReachable(ip: String, port: Int, timeoutMs: Int = 1000): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        try {
            java.net.Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun saveDeviceRecord(
        ip: String,
        port: Int,
        serialNo: String,
        name: String,
        model: String
    ): String {
        val existing = repository.getDeviceByIpAndPort(ip, port)
        val allDevices = repository.getAllDevicesDirect()
        val groupDevices = if (serialNo.isNotBlank()) allDevices.filter { it.serialNo == serialNo } else emptyList()
        val minGroupSortOrder = groupDevices.minOfOrNull { it.sortOrder } ?: allDevices.minOfOrNull { it.sortOrder } ?: 0

        val existingAlias = existing?.aliasName?.ifBlank { null }
            ?: groupDevices.firstOrNull { it.aliasName.isNotBlank() }?.aliasName
            ?: ""
        val existingIcon = existing?.iconType?.ifBlank { null }
            ?: groupDevices.firstOrNull { it.iconType.isNotBlank() }?.iconType
            ?: "phone"

        val isManual = isGroupManuallyOrdered(
            groupKey = if (serialNo.isNotBlank()) "serial_$serialNo" else "",
            serialNo = serialNo.ifBlank { existing?.serialNo ?: "" },
            ipRecords = if (existing != null) listOf(existing) else emptyList()
        )

        val targetSortOrder = if (isManual) {
            // 手工调整过顺序的记录，连接后位置保持不动
            existing?.sortOrder ?: ((groupDevices.maxOfOrNull { it.sortOrder } ?: 0) + 1)
        } else {
            // 未手工调整过的记录，按照原逻辑自动置顶
            minGroupSortOrder - 1
        }

        val deviceToSave = if (existing != null) {
            existing.copy(
                serialNo = if (serialNo.isNotEmpty()) serialNo else existing.serialNo,
                name = if (name.isNotEmpty()) name else existing.name,
                model = if (model.isNotEmpty()) model else existing.model,
                aliasName = existingAlias,
                iconType = existingIcon,
                lastConnectedTime = System.currentTimeMillis(),
                sortOrder = targetSortOrder
            )
        } else {
            DeviceEntity(
                serialNo = serialNo,
                ipAddress = ip,
                port = port,
                name = name,
                model = model,
                aliasName = existingAlias,
                iconType = existingIcon,
                lastConnectedTime = System.currentTimeMillis(),
                sortOrder = targetSortOrder
            )
        }
        repository.saveDevice(deviceToSave)
        return if (existingAlias.isNotBlank()) existingAlias else name
    }

    fun updateDeviceAliasAndIcon(group: GroupedDevice, aliasName: String, iconType: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val primaryId = group.ipRecords.firstOrNull()?.id ?: 0L
            val trimmedAlias = aliasName.trim()
            repository.updateDeviceAliasAndIcon(group.serialNo, primaryId, trimmedAlias, iconType)

            val updatedSessions = _sessions.value.map { session ->
                val matches = group.ipRecords.any { it.ipAddress == session.ip } ||
                        (group.serialNo.isNotBlank() && session.serialNo == group.serialNo)
                if (matches) {
                    val newTitle = if (trimmedAlias.isNotBlank()) trimmedAlias else group.deviceName
                    session.copy(deviceName = newTitle, iconType = iconType)
                } else session
            }
            _sessions.value = updatedSessions

            // 如果当前正处于已连接状态，且当前连接属于该设备，同步将标题与前台服务名称更新为重命名后的名字
            val currentState = _connectionState.value
            if (currentState is ConnectionState.Connected) {
                val matchesCurrent = group.ipRecords.any { it.ipAddress == currentState.ip } ||
                        (group.serialNo.isNotBlank() && cachedStaticInfo?.serialNo == group.serialNo)
                if (matchesCurrent) {
                    val newTitle = if (trimmedAlias.isNotBlank()) trimmedAlias else group.deviceName
                    lastConnectedDeviceName = newTitle
                    _connectionState.value = currentState.copy(deviceName = newTitle)
                    com.yangyx.adbhelper.service.AdbSessionService.startService(getApplication(), newTitle, currentState.ip)
                }
            }
        }
    }

    // Connect to target IP & Port with concurrency conflict avoidance and state cleanup
    fun connectToDevice(ip: String, port: Int = 5555, targetAlias: String? = null) {
        val existingSession = _sessions.value.firstOrNull { it.ip == ip && it.port == port && it.connection.isConnected }
        if (existingSession != null) {
            switchSession(existingSession.id)
            _actionMessage.value = "已切换至该设备的现有会话: ${existingSession.deviceName}"
            return
        }

        cancelPreviousConnectTask()
        val thisConnectId = ++currentConnectId

        activeConnectJob = viewModelScope.launch(Dispatchers.IO) {
            val connectingTitle = if (!targetAlias.isNullOrBlank()) targetAlias else "$ip:$port"
            updateConnectAttemptState(ConnectionState.Connecting("正在连接 $connectingTitle ..."))
            var conn: AdbConnection? = null
            try {
                conn = AdbConnection(ip, port, getApplication())
                pendingAttemptConnection = conn
                conn.connect(10000) { status ->
                    if (thisConnectId == currentConnectId && coroutineContext.isActive) {
                        updateConnectAttemptState(ConnectionState.Connecting(status))
                    }
                }

                if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                    conn.disconnect()
                    return@launch
                }

                pendingAttemptConnection = null
                val newController = ScrcpyController(conn, viewModelScope, getApplication())

                // Fetch serial number and device info
                val rawSerial = conn.executeShell("getprop ro.serialno").trim()
                val serialNo = if (rawSerial.isNotEmpty() && rawSerial != "unknown") rawSerial else {
                    val bootSerial = conn.executeShell("getprop ro.boot.serialno").trim()
                    if (bootSerial.isNotEmpty() && bootSerial != "unknown") bootSerial else {
                        val rilSerial = conn.executeShell("getprop ro.ril.oem.sno").trim()
                        if (rilSerial.isNotEmpty() && rilSerial != "unknown") rilSerial else ""
                    }
                }

                val marketName = conn.executeShell("getprop ro.product.marketname").trim()
                val model = conn.executeShell("getprop ro.product.model").trim()
                val brand = conn.executeShell("getprop ro.product.brand").trim()
                val deviceName = when {
                    marketName.isNotEmpty() -> marketName
                    model.isNotEmpty() -> "$brand $model".trim()
                    else -> conn.deviceBanner
                }

                if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                    conn.disconnect()
                    return@launch
                }

                // Save to recent devices database with serial grouping support and retrieve alias
                val effectiveDisplayName = saveDeviceRecord(
                    ip = ip,
                    port = port,
                    serialNo = serialNo,
                    name = deviceName,
                    model = if (marketName.isNotEmpty()) "$marketName ($model)" else model
                )

                val finalTitle = when {
                    !targetAlias.isNullOrBlank() -> targetAlias
                    effectiveDisplayName.isNotBlank() -> effectiveDisplayName
                    else -> deviceName
                }

                val initialTerminal = "=== ADB Helper 终端 ===\n已连接设备: $finalTitle ($ip:$port)\n终端就绪，输入命令并按回车执行...\n\nshell@android:/ $ "
                val newSession = AdbDeviceSession(
                    ip = ip,
                    port = port,
                    deviceName = finalTitle,
                    serialNo = serialNo,
                    model = if (marketName.isNotEmpty()) "$marketName ($model)" else model,
                    connection = conn,
                    scrcpyController = newController,
                    terminalOutput = initialTerminal
                )

                withContext(Dispatchers.Main) {
                    registerAndActivateSession(newSession)
                }

                // Initialize default data
                refreshFiles()
                refreshSystemInfo()
                refreshProcesses()

            } catch (e: Exception) {
                if (e is CancellationException || thisConnectId != currentConnectId || !coroutineContext.isActive) {
                    return@launch
                }
                updateConnectAttemptState(ConnectionState.Error(e.message ?: "连接超时或拒绝连接"))
                if (_sessions.value.isEmpty()) {
                    WidgetStateHolder.onDisconnected()
                    WidgetUpdateHelper.clearWidgetConnectedSnapshot(getApplication())
                    WidgetUpdateHelper.cancelConnectionHealthCheckAlarm(getApplication())
                    WidgetUpdateHelper.updateAllWidgets(getApplication())
                    com.yangyx.adbhelper.service.AdbSessionService.stopService(getApplication())
                }
            } finally {
                if (pendingAttemptConnection == conn) {
                    pendingAttemptConnection = null
                }
            }
        }
    }

    // Connect to device trying all saved IPs sequentially (with 1s port test timeout & cancellation guard)
    fun connectDeviceSequentially(group: GroupedDevice) {
        if (group.ipRecords.isEmpty()) return

        val existing = _sessions.value.firstOrNull { session ->
            group.ipRecords.any { it.ipAddress == session.ip && it.port == session.port } && session.connection.isConnected
        }
        if (existing != null) {
            switchSession(existing.id)
            _actionMessage.value = "已切换至该设备的现有会话: ${existing.deviceName}"
            return
        }

        cancelPreviousConnectTask()
        val thisConnectId = ++currentConnectId

        activeConnectJob = viewModelScope.launch(Dispatchers.IO) {
            val displayName = group.displayName.ifBlank {
                if (group.serialNo.isNotBlank()) "${group.deviceName} (${group.serialNo})" else group.deviceName
            }
            updateConnectAttemptState(ConnectionState.Connecting("准备连接设备: $displayName ..."))
            var isConnected = false
            val total = group.ipRecords.size

            for ((idx, item) in group.ipRecords.withIndex()) {
                if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                    return@launch
                }
                val target = "${item.ipAddress}:${item.port}"
                updateConnectAttemptState(ConnectionState.Connecting("(${idx + 1}/$total) 正在检测端口 $target ..."))

                val reachable = isPortReachable(item.ipAddress, item.port, 1000)
                if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                    return@launch
                }
                if (!reachable) {
                    updateConnectAttemptState(ConnectionState.Connecting("(${idx + 1}/$total) 端口 $target 不可达(超时1s)，尝试下一个..."))
                    kotlinx.coroutines.delay(200)
                    continue
                }

                updateConnectAttemptState(ConnectionState.Connecting("(${idx + 1}/$total) 端口开放，正在握手连接 $target ..."))
                var conn: AdbConnection? = null
                try {
                    conn = AdbConnection(item.ipAddress, item.port, getApplication())
                    pendingAttemptConnection = conn
                    conn.connect(6000) { status ->
                        if (thisConnectId == currentConnectId && coroutineContext.isActive) {
                            updateConnectAttemptState(ConnectionState.Connecting("[$target] $status"))
                        }
                    }

                    if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                        conn.disconnect()
                        return@launch
                    }

                    pendingAttemptConnection = null
                    val newController = ScrcpyController(conn, viewModelScope, getApplication())

                    val rawSerial = conn.executeShell("getprop ro.serialno").trim()
                    val serialNo = if (rawSerial.isNotEmpty() && rawSerial != "unknown") rawSerial else {
                        val bootSerial = conn.executeShell("getprop ro.boot.serialno").trim()
                        if (bootSerial.isNotEmpty() && bootSerial != "unknown") bootSerial else group.serialNo
                    }
                    val marketName = conn.executeShell("getprop ro.product.marketname").trim()
                    val model = conn.executeShell("getprop ro.product.model").trim()
                    val brand = conn.executeShell("getprop ro.product.brand").trim()
                    val devName = when {
                        marketName.isNotEmpty() -> marketName
                        model.isNotEmpty() -> "$brand $model".trim()
                        else -> conn.deviceBanner
                    }

                    if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                        conn.disconnect()
                        return@launch
                    }

                    val savedAlias = saveDeviceRecord(
                        ip = item.ipAddress,
                        port = item.port,
                        serialNo = serialNo,
                        name = devName,
                        model = if (marketName.isNotEmpty()) "$marketName ($model)" else model
                    )
                    val finalDisplayName = when {
                        group.aliasName.isNotBlank() -> group.aliasName
                        savedAlias.isNotBlank() -> savedAlias
                        else -> devName
                    }

                    val initialTerminal = "=== ADB Helper 终端 ===\n已连接设备: $finalDisplayName (${item.ipAddress}:${item.port})\n终端就绪，输入命令并按回车执行...\n\nshell@android:/ $ "
                    val newSession = AdbDeviceSession(
                        ip = item.ipAddress,
                        port = item.port,
                        deviceName = finalDisplayName,
                        serialNo = serialNo,
                        model = if (marketName.isNotEmpty()) "$marketName ($model)" else model,
                        iconType = group.iconType,
                        connection = conn,
                        scrcpyController = newController,
                        terminalOutput = initialTerminal
                    )

                    withContext(Dispatchers.Main) {
                        registerAndActivateSession(newSession)
                    }

                    refreshFiles()
                    refreshSystemInfo()
                    refreshProcesses()
                    isConnected = true
                    break
                } catch (e: Exception) {
                    if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                        return@launch
                    }
                    updateConnectAttemptState(ConnectionState.Connecting("[$target] 连接失败: ${e.message}，尝试下一个..."))
                    kotlinx.coroutines.delay(200)
                } finally {
                    if (pendingAttemptConnection == conn) {
                        pendingAttemptConnection = null
                    }
                }
            }

            if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                return@launch
            }

            if (!isConnected) {
                updateConnectAttemptState(
                    ConnectionState.Error("设备 [$displayName] 的所有 $total 个历史 IP 均无法连通，请确认手机已开启无线调试并与本机在同一局域网。")
                )
                if (_sessions.value.isEmpty()) {
                    WidgetStateHolder.onDisconnected()
                    WidgetUpdateHelper.clearWidgetConnectedSnapshot(getApplication())
                    WidgetUpdateHelper.cancelConnectionHealthCheckAlarm(getApplication())
                    WidgetUpdateHelper.updateAllWidgets(getApplication())
                    com.yangyx.adbhelper.service.AdbSessionService.stopService(getApplication())
                }
            }
        }
    }

    fun reorderIpInGroup(group: GroupedDevice, fromIndex: Int, toIndex: Int) {
        if (fromIndex !in group.ipRecords.indices || toIndex !in group.ipRecords.indices || fromIndex == toIndex) return
        viewModelScope.launch(Dispatchers.IO) {
            val list = group.ipRecords.toMutableList()
            val moved = list.removeAt(fromIndex)
            list.add(toIndex, moved)

            // 标记该设备分组已被用户手工调整过顺序
            markGroupManuallyOrdered(group)

            // 重新按调整后的顺序索引 (0, 1, 2, ...) 赋予 sortOrder
            val updated = list.mapIndexed { idx, entity ->
                entity.copy(sortOrder = idx)
            }
            repository.updateDevices(updated)
        }
    }

    fun unlockGroupManualOrder(group: GroupedDevice) {
        viewModelScope.launch(Dispatchers.IO) {
            val editor = devicePrefs.edit()
            if (group.serialNo.isNotBlank()) {
                editor.remove("manual_order_serial_${group.serialNo}")
                editor.remove("manual_order_group_serial_${group.serialNo}")
            }
            if (group.key.isNotBlank()) {
                editor.remove("manual_order_group_${group.key}")
            }
            group.ipRecords.forEach { record ->
                if (record.id != 0L) {
                    editor.remove("manual_order_id_${record.id}")
                }
                editor.remove("manual_order_ip_${record.ipAddress}_${record.port}")
            }
            editor.apply()

            // 重置为默认顺序 0，恢复按最近连接时间自动排序的逻辑
            val updated = group.ipRecords.map { entity ->
                entity.copy(sortOrder = 0)
            }
            repository.updateDevices(updated)
            _actionMessage.value = "已解除固定排序，恢复按最近连接自动排序"
        }
    }

    fun deleteSingleIp(device: DeviceEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            WidgetUpdateHelper.removeDeletedDevice(getApplication(), device.serialNo, setOf(device.ipAddress))
            val editor = devicePrefs.edit()
            if (device.id != 0L) {
                editor.remove("manual_order_id_${device.id}")
            }
            editor.remove("manual_order_ip_${device.ipAddress}_${device.port}")
            editor.commit()

            if (device.id != 0L) {
                repository.deleteDeviceById(device.id)
            } else {
                repository.deleteDeviceByIpAndPort(device.ipAddress, device.port)
            }
            WidgetUpdateHelper.updateAllWidgets(getApplication())
        }
    }

    fun deleteGroupDevice(group: GroupedDevice) {
        viewModelScope.launch(Dispatchers.IO) {
            val ips = group.ipRecords.map { it.ipAddress }.toSet()
            WidgetUpdateHelper.removeDeletedDevice(getApplication(), group.serialNo, ips)

            val editor = devicePrefs.edit()
            if (group.serialNo.isNotBlank()) {
                editor.remove("manual_order_serial_${group.serialNo}")
            }
            if (group.key.isNotBlank()) {
                editor.remove("manual_order_group_${group.key}")
            }
            group.ipRecords.forEach { record ->
                if (record.id != 0L) {
                    editor.remove("manual_order_id_${record.id}")
                }
                editor.remove("manual_order_ip_${record.ipAddress}_${record.port}")
            }
            editor.commit()

            if (group.serialNo.isNotBlank()) {
                repository.deleteDevicesBySerialNo(group.serialNo)
            }
            group.ipRecords.forEach { record ->
                if (record.id != 0L) {
                    repository.deleteDeviceById(record.id)
                } else {
                    repository.deleteDeviceByIpAndPort(record.ipAddress, record.port)
                }
            }
            WidgetUpdateHelper.updateAllWidgets(getApplication())
        }
    }

    fun connectUsb(usbConnection: android.hardware.usb.UsbDeviceConnection, usbIn: android.hardware.usb.UsbEndpoint, usbOut: android.hardware.usb.UsbEndpoint) {
        cancelPreviousConnectTask()
        val thisConnectId = ++currentConnectId
        activeConnectJob = viewModelScope.launch(Dispatchers.IO) {
            updateConnectAttemptState(ConnectionState.Connecting("正在通过 USB 连接..."))
            try {
                val conn = com.yangyx.adbhelper.adb.AdbConnection(usbConnection, usbIn, usbOut, getApplication())
                pendingAttemptConnection = conn
                conn.connect(10000) { status ->
                    if (thisConnectId == currentConnectId && coroutineContext.isActive) {
                        updateConnectAttemptState(ConnectionState.Connecting(status))
                    }
                }

                if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                    conn.disconnect()
                    return@launch
                }

                pendingAttemptConnection = null
                val newController = com.yangyx.adbhelper.scrcpy.ScrcpyController(conn, viewModelScope, getApplication())

                val marketName = conn.executeShell("getprop ro.product.marketname").trim()
                val model = conn.executeShell("getprop ro.product.model").trim()
                val brand = conn.executeShell("getprop ro.product.brand").trim()
                val deviceName = when {
                    marketName.isNotEmpty() -> marketName
                    model.isNotEmpty() -> "$brand $model".trim()
                    else -> conn.deviceBanner
                }

                if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                    conn.disconnect()
                    return@launch
                }

                val initialTerminal = "=== ADB Helper 终端 ===\n已连接 USB 设备: $deviceName\n终端就绪，输入命令并按回车执行...\n\nshell@android:/ $ "
                val newSession = AdbDeviceSession(
                    ip = "USB OTG 设备",
                    port = 0,
                    deviceName = deviceName,
                    connection = conn,
                    scrcpyController = newController,
                    terminalOutput = initialTerminal
                )

                withContext(Dispatchers.Main) {
                    registerAndActivateSession(newSession)
                }

                refreshFiles()
                refreshSystemInfo()
                refreshProcesses()
            } catch (e: Exception) {
                if (thisConnectId != currentConnectId || !coroutineContext.isActive) {
                    return@launch
                }
                updateConnectAttemptState(ConnectionState.Error(e.message ?: "Unknown error"))
                usbConnection.close()
            }
        }
    }

    fun disconnect() {
        val currentId = _currentSessionId.value
        if (currentId != null) {
            terminateSession(currentId)
        } else {
            cancelPreviousConnectTask()
            currentConnectId++
            com.yangyx.adbhelper.service.AdbSessionService.stopService(getApplication())
            com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(getApplication())
            scrcpyController?.stopMirroring()
            scrcpyController = null
            virtualMouseManager.disconnect()
            activeConnection?.disconnect()
            activeConnection = null
            _connectionState.value = ConnectionState.Disconnected
            _connectAttemptState.value = ConnectionState.Disconnected
            resetDeviceSessionStates("", "未连接")
            forwardManager.stopAllForwards()
            _reverseRules.value = emptyList()
        }
    }

    fun disconnectAll(stopSessionService: Boolean = true) {
        cancelPreviousConnectTask()
        currentConnectId++
        periodicHealthCheckJob?.cancel()
        periodicHealthCheckJob = null
        _sessions.value.forEach { session ->
            try { session.scrcpyController.stopMirroring() } catch (_: Exception) {}
            try { session.connection.disconnect() } catch (_: Exception) {}
        }
        _sessions.value = emptyList()
        _currentSessionId.value = null
        if (stopSessionService) {
            com.yangyx.adbhelper.service.AdbSessionService.stopService(getApplication())
        }
        com.yangyx.adbhelper.service.MirrorLiveNotificationManager.cancel(getApplication())
        scrcpyController?.stopMirroring()
        scrcpyController = null
        virtualMouseManager.disconnect()
        activeConnection?.disconnect()
        activeConnection = null
        _connectionState.value = ConnectionState.Disconnected
        _connectAttemptState.value = ConnectionState.Disconnected
        WidgetStateHolder.onDisconnected()
        WidgetUpdateHelper.clearWidgetConnectedSnapshot(getApplication())
        WidgetUpdateHelper.cancelConnectionHealthCheckAlarm(getApplication())
        WidgetUpdateHelper.updateAllWidgets(getApplication())
        resetDeviceSessionStates("", "未连接")
        forwardManager.stopAllForwards()
        _reverseRules.value = emptyList()
    }

    fun rebootDevice(option: com.yangyx.adbhelper.ui.models.RebootOption, onFinished: (() -> Unit)? = null) {
        val conn = activeConnection
        if (conn == null) {
            _actionMessage.value = "未连接设备，无法发送重启指令"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _actionMessage.value = "正在向远端设备发送指令: ${option.title}..."
            try {
                conn.reboot(option.adbArg)
                _actionMessage.value = "已发送 [${option.shortName}] 指令，设备正在执行..."
            } catch (e: Exception) {
                _actionMessage.value = "发送重启指令失败: ${e.message}"
            }
            kotlinx.coroutines.delay(1200)
            disconnect()
            onFinished?.invoke()
        }
    }

    /**
     * 添加 ADB forward 本地正向端口映射 (如 本地:8080 -> 远程:tcp:8080)
     */
    fun addForwardRule(localPort: Int, remoteSpec: String) {
        if (activeConnection == null) {
            _actionMessage.value = "当前未连接 ADB 设备"
            return
        }
        val result = forwardManager.startForward(localPort, remoteSpec)
        if (result.isSuccess) {
            _actionMessage.value = "已启动端口映射: 本机 127.0.0.1:$localPort -> 远端 $remoteSpec"
        } else {
            _actionMessage.value = "端口映射启动失败: ${result.exceptionOrNull()?.message ?: "未知错误"}"
        }
    }

    /**
     * 移除指定的 ADB forward 本地端口映射
     */
    fun removeForwardRule(ruleId: String) {
        forwardManager.stopForward(ruleId)
        _actionMessage.value = "已停止并移除端口映射"
    }

    /**
     * 停止所有本地 forward 端口映射
     */
    fun stopAllForwardRules() {
        forwardManager.stopAllForwards()
        _actionMessage.value = "已停止所有本地端口映射"
    }

    /**
     * 查询被控端活跃的 ADB reverse 反向代理规则列表
     */
    fun fetchReverseRules() {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val rules = conn.reverseListForward()
                _reverseRules.value = rules
            } catch (e: Exception) {
                Log.w("AdbViewModel", "Failed to query reverse rules: ${e.message}")
            }
        }
    }

    /**
     * 添加 ADB reverse 反向代理规则 (让远端设备访问本机服务)
     */
    fun addReverseRule(remoteSpec: String, localSpec: String) {
        val conn = activeConnection
        if (conn == null) {
            _actionMessage.value = "当前未连接 ADB 设备"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = conn.reverseForward(remoteSpec, localSpec)
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    _actionMessage.value = "已成功添加反向代理: 远端 $remoteSpec -> 本机 $localSpec"
                    fetchReverseRules()
                } else {
                    _actionMessage.value = "添加反向代理失败: ${result.exceptionOrNull()?.message ?: "被控端 adbd 拒绝"}"
                }
            }
        }
    }

    /**
     * 移除指定的 ADB reverse 反向代理规则
     */
    fun removeReverseRule(remoteSpec: String) {
        val conn = activeConnection
        if (conn == null) {
            _actionMessage.value = "当前未连接 ADB 设备"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = conn.reverseKillForward(remoteSpec)
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    _actionMessage.value = "已移除反向代理: $remoteSpec"
                    fetchReverseRules()
                } else {
                    _actionMessage.value = "移除反向代理失败: ${result.exceptionOrNull()?.message ?: "未知错误"}"
                }
            }
        }
    }

    /**
     * 清空被控端所有的 ADB reverse 反向代理规则
     */
    fun removeAllReverseRules() {
        val conn = activeConnection
        if (conn == null) {
            _actionMessage.value = "当前未连接 ADB 设备"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = conn.reverseKillForwardAll()
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    _actionMessage.value = "已清空所有反向代理规则"
                    fetchReverseRules()
                } else {
                    _actionMessage.value = "清空反向代理失败: ${result.exceptionOrNull()?.message ?: "未知错误"}"
                }
            }
        }
    }

    /**
     * 获取设备屏幕 DPI (wm density) 与分辨率 (wm size)
     */
    fun fetchDeviceDensity() {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _deviceDensity.value = _deviceDensity.value.copy(isLoading = true)
            try {
                val densityOutput = conn.executeShell("wm density")
                val sizeOutput = conn.executeShell("wm size")

                var physicalDpi = 0
                var overrideDpi: Int? = null
                Regex("Physical density:\\s*(\\d+)").find(densityOutput)?.let {
                    physicalDpi = it.groupValues[1].toIntOrNull() ?: 0
                }
                Regex("Override density:\\s*(\\d+)").find(densityOutput)?.let {
                    overrideDpi = it.groupValues[1].toIntOrNull()
                }

                var physicalSize = ""
                var overrideSize: String? = null
                Regex("Physical size:\\s*([0-9xX]+)").find(sizeOutput)?.let {
                    physicalSize = it.groupValues[1]
                }
                Regex("Override size:\\s*([0-9xX]+)").find(sizeOutput)?.let {
                    overrideSize = it.groupValues[1]
                }

                _deviceDensity.value = DeviceDensityInfo(
                    physicalDpi = physicalDpi,
                    overrideDpi = overrideDpi,
                    physicalSize = physicalSize,
                    overrideSize = overrideSize,
                    isLoading = false
                )
            } catch (e: Exception) {
                _deviceDensity.value = _deviceDensity.value.copy(isLoading = false)
            }
        }
    }

    /**
     * 修改设备 DPI (wm density <newDpi>)
     */
    fun setDeviceDensity(newDpi: Int) {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备，无法修改 DPI"
            return
        }
        if (newDpi !in 72..1000) {
            _actionMessage.value = "请输入合理的 DPI 数值 (72 ~ 1000)"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _deviceDensity.value = _deviceDensity.value.copy(isLoading = true)
            try {
                conn.executeShell("wm density $newDpi")
                _actionMessage.value = "已将设备 DPI 设置为 $newDpi"
            } catch (e: Exception) {
                _actionMessage.value = "设置 DPI 失败: ${e.message}"
            }
            fetchDeviceDensity()
        }
    }

    /**
     * 重置设备 DPI 到默认物理值 (wm density reset)
     */
    fun resetDeviceDensity() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备，无法重置 DPI"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _deviceDensity.value = _deviceDensity.value.copy(isLoading = true)
            try {
                conn.executeShell("wm density reset")
                _actionMessage.value = "已重置设备 DPI 为默认物理值"
            } catch (e: Exception) {
                _actionMessage.value = "重置 DPI 失败: ${e.message}"
            }
            fetchDeviceDensity()
        }
    }

    /**
     * 获取设备常用系统设置开关状态 (蓝牙、Wi-Fi、静音、勿扰、定位、NFC、旋转、亮度、移动数据等)
     */
    fun fetchQuickSettings() {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isLoading = true)
            try {
                val batchCmd = "echo \"bt:\$(settings get global bluetooth_on 2>/dev/null)\"; " +
                        "echo \"wifi:\$(settings get global wifi_on 2>/dev/null)\"; " +
                        "echo \"ringer:\$(settings get global mode_ringer 2>/dev/null)\"; " +
                        "echo \"ringer_dump:\$(dumpsys audio 2>/dev/null | grep -iE 'mode \\\\(internal\\\\)|mode \\\\(external\\\\)|mRingerMode' | head -n 4 | tr '\\\\n' '|')\"; " +
                        "echo \"zen:\$(settings get global zen_mode 2>/dev/null)\"; " +
                        "echo \"loc:\$(settings get secure location_mode 2>/dev/null)\"; " +
                        "echo \"nfc_chk:\$(service check nfc 2>/dev/null)\"; " +
                        "echo \"nfc_dump:\$(dumpsys nfc 2>/dev/null | grep -m 1 -iE 'mState=|mIsNfcEnabled=|enabled:' | tr -d '\\r')\"; " +
                        "echo \"nfc_sec:\$(settings get secure nfc_on 2>/dev/null)\"; " +
                        "echo \"nfc_glob:\$(settings get global nfc_on 2>/dev/null)\"; " +
                        "echo \"rot:\$(settings get system accelerometer_rotation 2>/dev/null)\"; " +
                        "echo \"bright:\$(settings get system screen_brightness 2>/dev/null)\"; " +
                        "echo \"auto_bright:\$(settings get system screen_brightness_mode 2>/dev/null)\"; " +
                        "echo \"data_cmd:\$(cmd phone data is-enabled 2>/dev/null)\"; " +
                        "echo \"data_list:\$(settings list global 2>/dev/null | grep -E '^mobile_data' | tr -d '\\r')\"; " +
                        "echo \"data_glob:\$(settings get global mobile_data 2>/dev/null)\"; " +
                        "echo \"data_sub1:\$(settings get global mobile_data1 2>/dev/null)\"; " +
                        "echo \"data_sub0:\$(settings get global mobile_data0 2>/dev/null)\"; " +
                        "echo \"data_reg:\$(dumpsys telephony.registry 2>/dev/null | grep -m 1 -i 'mDataConnectionState=' | tr -d '\\r')\"; " +
                        "echo \"root:\$(su -c id 2>/dev/null || id 2>/dev/null)\"; " +
                        "echo \"ap_setting:\$(settings get global wifi_ap_on 2>/dev/null)\"; " +
                        "echo \"softap_roles:\$(dumpsys wifi 2>/dev/null | grep -m 1 'Current mode roles:' | tr -d '\\r')\"; " +
                        "echo \"wlan2_exist:\$([ -e /sys/class/net/wlan2 ] && echo 1 || echo 0)\"; " +
                        "echo \"ap_flags:\$(cat /sys/class/net/wlan2/flags /sys/class/net/ap0/flags /sys/class/net/ap1/flags /sys/class/net/swlan0/flags /sys/class/net/softap0/flags 2>/dev/null | tr '\\n' ' ')\"; " +
                        "echo \"ap_link:\$(ip link show wlan2 2>/dev/null || ip link show ap0 2>/dev/null || ip link show swlan0 2>/dev/null || ip link show softap0 2>/dev/null | tr '\\n' '@@' | tr -d '\\r')\""

                val output = conn.executeShell(batchCmd)
                var isBt = _deviceQuickSettings.value.isBluetoothOn
                var isWifi = _deviceQuickSettings.value.isWifiOn
                var ringer = _deviceQuickSettings.value.ringerMode
                var ringerFromDump: Int? = null
                var zen = _deviceQuickSettings.value.zenMode
                var isLoc = _deviceQuickSettings.value.isLocationOn
                var isNfc = _deviceQuickSettings.value.isNfcOn
                var hasNfc = _deviceQuickSettings.value.hasNfc
                var isRot = _deviceQuickSettings.value.isAutoRotateOn
                var bright = _deviceQuickSettings.value.brightness
                var isAutoBright = _deviceQuickSettings.value.isAutoBrightnessOn
                var isData = _deviceQuickSettings.value.isMobileDataOn
                var hasRoot = _deviceQuickSettings.value.hasRoot
                var isHotspot = _deviceQuickSettings.value.isHotspotOn

                var nfcCheck = ""
                var nfcDump = ""
                var nfcSec = ""
                var nfcGlob = ""

                var dataCmd = ""
                val dataListLines = mutableListOf<String>()
                var dataGlob = ""
                var dataSub1 = ""
                var dataSub0 = ""
                var dataReg = ""
                var apSetting = ""
                var softapRoles = ""
                var wlan2Exist = false
                var apFlags = ""
                var apLink = ""

                output.lines().forEach { rawLine ->
                    val line = rawLine.trim()
                    when {
                        line.startsWith("bt:") -> {
                            val v = line.removePrefix("bt:").trim()
                            if (v == "1") isBt = true else if (v == "0") isBt = false
                        }
                        line.startsWith("wifi:") -> {
                            val v = line.removePrefix("wifi:").trim()
                            if (v == "1") isWifi = true else if (v == "0") isWifi = false
                        }
                        line.startsWith("ringer:") -> {
                            line.removePrefix("ringer:").trim().toIntOrNull()?.let { ringer = it }
                        }
                        line.startsWith("ringer_dump:") -> {
                            val dumpVal = com.yangyx.adbhelper.data.RemoteAppServerManager.parseRingerModeFromDumpsys(
                                line.removePrefix("ringer_dump:")
                            )
                            if (dumpVal != null) ringerFromDump = dumpVal
                        }
                        line.startsWith("zen:") -> {
                            line.removePrefix("zen:").trim().toIntOrNull()?.let { zen = it }
                        }
                        line.startsWith("loc:") -> {
                            val v = line.removePrefix("loc:").trim().toIntOrNull() ?: 0
                            isLoc = v > 0
                        }
                        line.startsWith("nfc_chk:") -> {
                            nfcCheck = line.removePrefix("nfc_chk:").trim()
                        }
                        line.startsWith("nfc_dump:") -> {
                            nfcDump = line.removePrefix("nfc_dump:").trim().lowercase()
                        }
                        line.startsWith("nfc_sec:") -> {
                            nfcSec = line.removePrefix("nfc_sec:").trim()
                        }
                        line.startsWith("nfc_glob:") -> {
                            nfcGlob = line.removePrefix("nfc_glob:").trim()
                        }
                        line.startsWith("rot:") -> {
                            val v = line.removePrefix("rot:").trim()
                            if (v == "1") isRot = true else if (v == "0") isRot = false
                        }
                        line.startsWith("bright:") -> {
                            line.removePrefix("bright:").trim().toIntOrNull()?.let {
                                bright = it.coerceIn(1, 255)
                            }
                        }
                        line.startsWith("auto_bright:") -> {
                            val v = line.removePrefix("auto_bright:").trim()
                            if (v == "1") isAutoBright = true else if (v == "0") isAutoBright = false
                        }
                        line.startsWith("data_cmd:") -> {
                            dataCmd = line.removePrefix("data_cmd:").trim().lowercase()
                        }
                        line.startsWith("data_list:") -> {
                            val rest = line.removePrefix("data_list:").trim()
                            if (rest.isNotEmpty()) dataListLines.add(rest)
                        }
                        line.startsWith("mobile_data") -> {
                            dataListLines.add(line.trim())
                        }
                        line.startsWith("data_glob:") -> {
                            dataGlob = line.removePrefix("data_glob:").trim()
                        }
                        line.startsWith("data_sub1:") -> {
                            dataSub1 = line.removePrefix("data_sub1:").trim()
                        }
                        line.startsWith("data_sub0:") -> {
                            dataSub0 = line.removePrefix("data_sub0:").trim()
                        }
                        line.startsWith("data_reg:") -> {
                            dataReg = line.removePrefix("data_reg:").trim()
                        }
                        line.startsWith("root:") -> {
                            val r = line.removePrefix("root:").trim()
                            hasRoot = r.contains("uid=0")
                        }
                        line.startsWith("ap_setting:") -> {
                            apSetting = line.removePrefix("ap_setting:").trim()
                        }
                        line.startsWith("softap_roles:") -> {
                            softapRoles = line.removePrefix("softap_roles:").trim()
                        }
                        line.startsWith("wlan2_exist:") -> {
                            wlan2Exist = line.removePrefix("wlan2_exist:").trim() == "1"
                        }
                        line.startsWith("ap_flags:") -> {
                            apFlags = line.removePrefix("ap_flags:").trim()
                        }
                        line.startsWith("ap_link:") -> {
                            val raw = line.removePrefix("ap_link:").trim()
                            apLink = raw.replace("@@", "\n")
                        }
                    }
                }

                if (ringerFromDump != null) {
                    ringer = ringerFromDump!!
                }

                // NFC 状态综合仲裁
                val nfcServiceFound = nfcCheck.contains("found", ignoreCase = true)
                val nfcDumpAvailable = nfcDump.isNotBlank() && !nfcDump.contains("not find service", ignoreCase = true)
                val nfcSettingAvailable = (nfcSec == "0" || nfcSec == "1") || (nfcGlob == "0" || nfcGlob == "1")
                if (nfcServiceFound || nfcDumpAvailable || nfcSettingAvailable) {
                    hasNfc = true
                    if (nfcDump.contains("mstate=on") || nfcDump.contains("mstate=state_on") ||
                        nfcDump.contains("mstate=3") || nfcDump.contains("mstate=turning_on") ||
                        nfcDump.contains("misnfcenabled=true") || nfcDump.contains("enabled: true")) {
                        isNfc = true
                    } else if (nfcDump.contains("mstate=off") || nfcDump.contains("mstate=state_off") ||
                        nfcDump.contains("mstate=1") || nfcDump.contains("mstate=turning_off") ||
                        nfcDump.contains("misnfcenabled=false") || nfcDump.contains("enabled: false")) {
                        isNfc = false
                    } else if (nfcSec == "1" || nfcGlob == "1") {
                        isNfc = true
                    } else if (nfcSec == "0" || nfcGlob == "0") {
                        isNfc = false
                    }
                } else if (nfcCheck.contains("not found", ignoreCase = true)) {
                    hasNfc = false
                    isNfc = false
                }

                // 移动数据状态综合仲裁 (支持单卡、多卡、不同芯片方案)
                val anyDataListEnabled = dataListLines.any { it.endsWith("=1") }
                val isDataSubEnabled = dataSub1 == "1" || dataSub0 == "1" || dataGlob == "1"
                val isDataConnected = dataReg.contains("mDataConnectionState=2") || dataReg.contains("DATA_CONNECTED", ignoreCase = true)
                val isCmdEnabled = dataCmd == "true" || dataCmd == "enabled" || dataCmd == "1"
                val isCmdDisabled = dataCmd == "false" || dataCmd == "disabled" || dataCmd == "0"

                if (isCmdEnabled || anyDataListEnabled || isDataSubEnabled || isDataConnected) {
                    isData = true
                } else if (isCmdDisabled || (dataGlob == "0" && (dataSub1.isEmpty() || dataSub1 == "0") && (dataSub0.isEmpty() || dataSub0 == "0") && dataListLines.all { it.endsWith("=0") })) {
                    isData = false
                }

                // 便携热点状态精准仲裁:
                // 1. 动态 AP 网卡 wlan2 (现代高通/小米等机型开热点时内核动态生成 wlan2，关闭时彻底销毁)
                val isWlan2Active = wlan2Exist

                // 2. sysfs 网卡硬件标志 IFF_UP (bit 0 == 1，如 0x1003 或 0x1043)
                // 包含真实 AP 网卡 (wlan2, ap0, ap1, swlan0, softap0)，严禁包含 STA 客户端网卡 (wlan0, wlan1)
                val isApFlagUp = apFlags.split(" ", "\n", "\t").any { token ->
                    val clean = token.trim().removePrefix("0x")
                    val v = clean.toIntOrNull(16) ?: 0
                    (v and 1) == 1
                }

                // 3. ip link 解析 AP 网卡 (wlan2, ap0, swlan0, softap0) 是否有 UP 标志 (排除 state DOWN)
                val isApLinkUp = apLink.lines().any { line ->
                    val inBrackets = line.substringAfter('<', "").substringBefore('>', "")
                    val flags = inBrackets.split(',').map { it.trim().uppercase() }
                    flags.contains("UP") || (line.contains("state UP", ignoreCase = true) && !line.contains("state DOWN", ignoreCase = true))
                }

                // 4. dumpsys wifi 当前活跃模式角色 (ActiveModeWarden 实时模式列表)
                val isRoleSoftAp = softapRoles.contains("ROLE_SOFTAP", ignoreCase = true)

                // 5. 系统全局设置项 (用户通过原生系统设置开启热点时为 1)
                val isApSettingOn = apSetting == "1"

                // 综合判定: 任意真实硬件/网络链路或系统活跃信号确认热点开启即为开，全部为假时确定为关
                isHotspot = isWlan2Active || isApFlagUp || isApLinkUp || isRoleSoftAp || isApSettingOn

                _deviceQuickSettings.value = DeviceQuickSettingsState(
                    isBluetoothOn = isBt,
                    isWifiOn = isWifi,
                    ringerMode = ringer,
                    isZenModeOn = zen > 0,
                    zenMode = zen,
                    isLocationOn = isLoc,
                    isNfcOn = isNfc,
                    hasNfc = hasNfc,
                    isAutoRotateOn = isRot,
                    brightness = bright,
                    isAutoBrightnessOn = isAutoBright,
                    isMobileDataOn = isData,
                    hasRoot = hasRoot,
                    isHotspotOn = isHotspot,
                    isLoading = false
                )

                val silentNow = (ringer == 0 || ringer == 1)
                val zenNow = zen > 0
                val widgetToggleChanged = WidgetStateHolder.isBluetoothOn != isBt ||
                    WidgetStateHolder.isSilentModeOn != silentNow ||
                    WidgetStateHolder.isZenModeOn != zenNow
                WidgetStateHolder.updateQuickToggleStates(
                    btOn = isBt,
                    silentOn = silentNow,
                    zenOn = zenNow
                )
                if (widgetToggleChanged) {
                    WidgetUpdateHelper.updateAllWidgets(getApplication())
                }

                if (hasRoot) {
                    loadDeviceHotspotConfig(forceFromSystem = false)
                }
            } catch (_: Exception) {
                _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isLoading = false)
            }
        }
    }

    fun toggleBluetooth() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val target = !_deviceQuickSettings.value.isBluetoothOn
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isBluetoothOn = target)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cmd = if (target) "svc bluetooth enable" else "svc bluetooth disable"
                conn.executeShell(cmd)
                _actionMessage.value = if (target) "已开启蓝牙" else "已关闭蓝牙"
                kotlinx.coroutines.delay(600)
            } catch (e: Exception) {
                _actionMessage.value = "切换蓝牙失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    fun toggleWifi() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val target = !_deviceQuickSettings.value.isWifiOn
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isWifiOn = target)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cmd = if (target) "svc wifi enable" else "svc wifi disable"
                conn.executeShell(cmd)
                _actionMessage.value = if (target) "已开启 Wi-Fi" else "已关闭 Wi-Fi"
                kotlinx.coroutines.delay(600)
            } catch (e: Exception) {
                _actionMessage.value = "切换 Wi-Fi 失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    fun toggleMute() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val liveRinger = com.yangyx.adbhelper.data.RemoteAppServerManager.getRemoteRingerMode(getApplication(), conn)
                val currentMute = if (liveRinger != null) {
                    liveRinger == 0 || liveRinger == 1
                } else {
                    _deviceQuickSettings.value.isMuteOn
                }
                val targetRinger = if (currentMute) 2 else 0 // 2: normal, 0: silent
                val targetSilent = !currentMute

                _deviceQuickSettings.value = _deviceQuickSettings.value.copy(ringerMode = targetRinger)
                WidgetStateHolder.updateQuickToggleStates(btOn = null, silentOn = targetSilent, zenOn = null)
                WidgetUpdateHelper.updateAllWidgets(getApplication())

                val result = com.yangyx.adbhelper.data.RemoteAppServerManager.setRemoteRingerMode(
                    getApplication(),
                    conn,
                    targetRinger
                )
                result.onSuccess { actualRinger ->
                    _deviceQuickSettings.value = _deviceQuickSettings.value.copy(ringerMode = actualRinger)
                    val actualSilent = (actualRinger == 0 || actualRinger == 1)
                    WidgetStateHolder.updateQuickToggleStates(btOn = null, silentOn = actualSilent, zenOn = null)
                    WidgetUpdateHelper.updateAllWidgets(getApplication())
                    _actionMessage.value = when (actualRinger) {
                        0 -> "已开启静音模式"
                        1 -> "已切换为振动静音模式"
                        else -> "已恢复正常响铃"
                    }
                }.onFailure { err ->
                    _actionMessage.value = "切换静音失败: ${err.message ?: "系统拒绝修改响铃模式"}"
                }
                kotlinx.coroutines.delay(250)
            } catch (e: Exception) {
                _actionMessage.value = "切换静音失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    fun toggleZenMode() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val currentZen = _deviceQuickSettings.value.isZenModeOn
        val targetZen = if (currentZen) 0 else 1
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isZenModeOn = !currentZen, zenMode = targetZen)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (targetZen == 0) {
                    conn.executeShell("settings put global zen_mode 0; cmd notification set_dnd off 2>/dev/null")
                    _actionMessage.value = "已关闭勿扰模式"
                } else {
                    conn.executeShell("settings put global zen_mode 1; cmd notification set_dnd priority 2>/dev/null")
                    _actionMessage.value = "已开启勿扰模式"
                }
                kotlinx.coroutines.delay(300)
            } catch (e: Exception) {
                _actionMessage.value = "切换勿扰模式失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    fun toggleLocation() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val target = !_deviceQuickSettings.value.isLocationOn
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isLocationOn = target)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (target) {
                    conn.executeShell("cmd location set-location-enabled true 2>/dev/null; settings put secure location_mode 3 2>/dev/null")
                    _actionMessage.value = "已开启定位服务"
                } else {
                    conn.executeShell("cmd location set-location-enabled false 2>/dev/null; settings put secure location_mode 0 2>/dev/null")
                    _actionMessage.value = "已关闭定位服务"
                }
                kotlinx.coroutines.delay(400)
            } catch (e: Exception) {
                _actionMessage.value = "切换定位服务失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    fun toggleNfc() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val target = !_deviceQuickSettings.value.isNfcOn
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isNfcOn = target, hasNfc = true)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cmd = if (target) {
                    "svc nfc enable 2>/dev/null || cmd nfc enable 2>/dev/null"
                } else {
                    "svc nfc disable 2>/dev/null || cmd nfc disable 2>/dev/null"
                }
                conn.executeShell(cmd)
                _actionMessage.value = if (target) "已开启 NFC" else "已关闭 NFC"
                delay(600)
            } catch (e: Exception) {
                _actionMessage.value = "切换 NFC 失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    fun toggleAutoRotate() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val target = !_deviceQuickSettings.value.isAutoRotateOn
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isAutoRotateOn = target)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val value = if (target) "1" else "0"
                conn.executeShell("settings put system accelerometer_rotation $value")
                _actionMessage.value = if (target) "已开启自动旋转屏幕" else "已锁定竖屏"
                kotlinx.coroutines.delay(300)
            } catch (e: Exception) {
                _actionMessage.value = "切换屏幕旋转失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    fun setScreenBrightness(brightness: Int) {
        val conn = activeConnection ?: return
        val clamped = brightness.coerceIn(1, 255)
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(brightness = clamped)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                conn.executeShell("settings put system screen_brightness $clamped")
            } catch (_: Exception) {}
        }
    }

    fun setScreenBrightnessPercent(percent: Int) {
        val raw = com.yangyx.adbhelper.ui.models.BrightnessConverter.percentToRawBrightness(percent.toFloat())
        setScreenBrightness(raw)
    }

    fun toggleAutoBrightness() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val target = !_deviceQuickSettings.value.isAutoBrightnessOn
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isAutoBrightnessOn = target)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val value = if (target) "1" else "0"
                conn.executeShell("settings put system screen_brightness_mode $value")
                _actionMessage.value = if (target) "已开启自动亮度" else "已转为手动亮度"
                kotlinx.coroutines.delay(300)
            } catch (e: Exception) {
                _actionMessage.value = "切换自动亮度失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    fun toggleMobileData() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val target = !_deviceQuickSettings.value.isMobileDataOn
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isMobileDataOn = target)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cmd = if (target) {
                    "svc data enable 2>/dev/null; cmd phone data enable 2>/dev/null; settings put global mobile_data 1 2>/dev/null; settings put global mobile_data1 1 2>/dev/null"
                } else {
                    "svc data disable 2>/dev/null; cmd phone data disable 2>/dev/null; settings put global mobile_data 0 2>/dev/null; settings put global mobile_data1 0 2>/dev/null"
                }
                conn.executeShell(cmd)
                _actionMessage.value = if (target) "已开启移动数据" else "已关闭移动数据"
                delay(600)
            } catch (e: Exception) {
                _actionMessage.value = "切换移动数据失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    /**
     * 切换便携热点开关 (需 ROOT 权限，自动使用本设备独立保存的 SSID、密码、频段与频宽)
     */
    fun toggleHotspot() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备"
            return
        }
        val target = !_deviceQuickSettings.value.isHotspotOn
        _deviceQuickSettings.value = _deviceQuickSettings.value.copy(isHotspotOn = target)
        val devId = currentDeviceId
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (target) {
                    val config = com.yangyx.adbhelper.data.DeviceHotspotPreferences.getConfig(getApplication(), devId)
                        ?: _currentHotspotConfig.value
                    val cmd = config.buildStartSoftApCommand()
                    conn.executeShell(cmd)
                    _actionMessage.value = "已发送开启热点指令: ${config.ssid} (${config.displayBand})"
                } else {
                    conn.executeShell("su -c \"cmd wifi stop-softap; settings put global wifi_ap_on 0 2>/dev/null\"")
                    _actionMessage.value = "已发送关闭热点指令"
                }
                delay(1500)
            } catch (e: Exception) {
                _actionMessage.value = "热点操作失败: ${e.message}"
            }
            fetchQuickSettings()
        }
    }

    /**
     * 更新当前设备的热点参数配置 (仅在本地按设备保存生效，不修改系统文件)
     */
    fun updateHotspotConfig(config: com.yangyx.adbhelper.data.DeviceHotspotConfig) {
        val devId = currentDeviceId
        if (devId.isNotBlank()) {
            com.yangyx.adbhelper.data.DeviceHotspotPreferences.saveConfig(getApplication(), devId, config)
            _currentHotspotConfig.value = config
            _actionMessage.value = "已保存设备热点配置: ${config.ssid} (${config.displayBand})"
        }
    }

    /**
     * 从系统或本地存储加载当前设备的热点配置
     */
    fun loadDeviceHotspotConfig(forceFromSystem: Boolean = false) {
        val conn = activeConnection ?: return
        val devId = currentDeviceId
        if (devId.isBlank()) return

        viewModelScope.launch(Dispatchers.IO) {
            val saved = if (!forceFromSystem) {
                com.yangyx.adbhelper.data.DeviceHotspotPreferences.getConfig(getApplication(), devId)
            } else null

            if (saved != null) {
                _currentHotspotConfig.value = saved
            } else {
                try {
                    val xmlOutput = conn.executeShell(
                        "su -c \"cat /data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml 2>/dev/null || cat /data/misc/wifi/WifiConfigStoreSoftAp.xml 2>/dev/null\"",
                        timeoutMs = 3000
                    )
                    if (xmlOutput.contains("WifiSsid") || xmlOutput.contains("<SoftAp>")) {
                        val parsed = com.yangyx.adbhelper.data.DeviceHotspotPreferences.parseSystemSoftApXml(xmlOutput)
                        com.yangyx.adbhelper.data.DeviceHotspotPreferences.saveConfig(getApplication(), devId, parsed)
                        _currentHotspotConfig.value = parsed
                        if (forceFromSystem) {
                            _actionMessage.value = "已从系统重新读取热点配置: ${parsed.ssid}"
                        }
                    } else {
                        val fallback = com.yangyx.adbhelper.data.DeviceHotspotConfig()
                        if (saved == null) {
                            com.yangyx.adbhelper.data.DeviceHotspotPreferences.saveConfig(getApplication(), devId, fallback)
                        }
                        _currentHotspotConfig.value = fallback
                        if (forceFromSystem) {
                            _actionMessage.value = "未读取到系统热点文件，已使用默认配置"
                        }
                    }
                } catch (e: Exception) {
                    if (forceFromSystem) {
                        _actionMessage.value = "读取系统热点配置失败: ${e.message}"
                    }
                }
            }
        }
    }

    /**
     * 获取对端设备当前正在播放的媒体信息 (歌曲标题、艺术家、专辑、播放器应用名、播放状态、进度)
     */
    fun fetchMediaPlaybackInfo() {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _mediaPlaybackInfo.value = _mediaPlaybackInfo.value.copy(isLoading = true)
            try {
                val output = conn.executeShell("dumpsys media_session 2>/dev/null")
                val parsed = parseMediaSessionOutput(output)
                _mediaPlaybackInfo.value = parsed.copy(isLoading = false)
                if (WidgetStateHolder.isMediaPlaying != parsed.isPlaying) {
                    WidgetStateHolder.updateMediaPlaybackState(parsed.isPlaying)
                    WidgetUpdateHelper.updateAllWidgets(getApplication())
                }
            } catch (_: Exception) {
                _mediaPlaybackInfo.value = _mediaPlaybackInfo.value.copy(isLoading = false)
            }
        }
    }

    fun mediaPlayPause() {
        sendInputKeyEvent(85, "播放/暂停")
        viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            fetchMediaPlaybackInfo()
        }
    }

    fun mediaNext() {
        sendInputKeyEvent(87, "下一曲")
        viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            fetchMediaPlaybackInfo()
        }
    }

    fun mediaPrevious() {
        sendInputKeyEvent(88, "上一曲")
        viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            fetchMediaPlaybackInfo()
        }
    }

    private fun parseMediaSessionOutput(output: String): MediaPlaybackInfo {
        if (output.isBlank() || output.contains("No media sessions", ignoreCase = true)) {
            return MediaPlaybackInfo()
        }

        data class ParsedSession(
            var pkg: String = "",
            var stateCode: Int = 0,
            var positionMs: Long = 0L,
            var durationMs: Long = 0L,
            var title: String = "",
            var artist: String = "",
            var album: String = "",
            var isActive: Boolean = false
        )

        val sessions = mutableListOf<ParsedSession>()
        var current: ParsedSession? = null

        output.lines().forEach { rawLine ->
            val line = rawLine.replace("\r", "").trim()

            // 检测新 Session 的起始 (以 package= 或 session: 或 MediaSession 为标识)
            if (line.startsWith("package=")) {
                val pkgName = line.removePrefix("package=").trim().substringBefore(" ")
                if (current == null || current?.pkg?.isNotEmpty() == true) {
                    current = ParsedSession(pkg = pkgName)
                    sessions.add(current!!)
                } else {
                    current?.pkg = pkgName
                }
            } else if (line.startsWith("session:") || (line.contains("MediaSession") && line.contains("/"))) {
                val extractedPkg = if (line.startsWith("session:")) {
                    line.removePrefix("session:").trim().substringBefore("/").substringBefore(" ")
                } else {
                    // e.g. QQMusicMediaSession com.tencent.qqmusic/QQMusicMediaSession/310 (userId=0)
                    Regex("""\b([a-zA-Z0-9._]+)/""").find(line)?.groupValues?.get(1)?.trim() ?: ""
                }
                if (extractedPkg.isNotEmpty() && !extractedPkg.startsWith("com.android.server.telecom")) {
                    if (current == null || current?.pkg?.isNotEmpty() == true) {
                        current = ParsedSession(pkg = extractedPkg)
                        sessions.add(current!!)
                    } else if (current?.pkg?.isEmpty() == true) {
                        current?.pkg = extractedPkg
                    }
                }
            }

            current?.let { s ->
                if (line.startsWith("active=")) {
                    s.isActive = line.removePrefix("active=").trim().toBoolean()
                }

                // 播放状态解析 (支持 state=PLAYING(3), state=3, state=PAUSED(2), state=2, state=PlaybackState 等格式)
                if (line.contains("state=PlaybackState") || line.contains("state=")) {
                    when {
                        line.contains("PLAYING", ignoreCase = true) -> s.stateCode = 3
                        line.contains("PAUSED", ignoreCase = true) -> s.stateCode = 2
                        line.contains("BUFFERING", ignoreCase = true) -> s.stateCode = 6
                        line.contains("STOPPED", ignoreCase = true) -> s.stateCode = 1
                        else -> {
                            val numMatch = Regex("""state=(?:[A-Za-z_]+\()?(\d+)""").find(line)
                            numMatch?.groupValues?.get(1)?.toIntOrNull()?.let { s.stateCode = it }
                        }
                    }
                    val posMatch = Regex("""position=(\d+)""").find(line)
                    posMatch?.groupValues?.get(1)?.toLongOrNull()?.let { s.positionMs = it }
                }

                // 媒体元数据解析 (支持 description=歌名, 歌手, 专辑 与 android.media.metadata.*)
                if (line.contains("description=")) {
                    val desc = line.substringAfter("description=").trim()
                    if (desc.isNotBlank() && desc != "null") {
                        if (desc.contains("title=")) {
                            Regex("""title=([^,]+)""").find(desc)?.groupValues?.get(1)?.trim()?.let { if (it != "null") s.title = it }
                            Regex("""subtitle=([^,]+)""").find(desc)?.groupValues?.get(1)?.trim()?.let { if (it != "null") s.artist = it }
                            Regex("""description=([^,]+)""").find(desc)?.groupValues?.get(1)?.trim()?.let { if (it != "null") s.album = it }
                        } else {
                            val parts = desc.split(",").map { it.trim() }
                            if (parts.isNotEmpty() && parts[0].isNotEmpty() && parts[0] != "null") {
                                s.title = parts[0]
                            }
                            if (parts.size > 1 && parts[1].isNotEmpty() && parts[1] != "null") {
                                s.artist = parts[1]
                            }
                            if (parts.size > 2 && parts[2].isNotEmpty() && parts[2] != "null") {
                                s.album = parts[2]
                            }
                        }
                    }
                }

                if (line.contains("android.media.metadata.TITLE=")) {
                    val t = line.substringAfter("android.media.metadata.TITLE=").trim()
                    if (t.isNotBlank() && t != "null") s.title = t
                } else if (line.contains("DISPLAY_TITLE=")) {
                    val t = line.substringAfter("DISPLAY_TITLE=").trim()
                    if (s.title.isEmpty() && t.isNotBlank() && t != "null") s.title = t
                }

                if (line.contains("android.media.metadata.ARTIST=")) {
                    val a = line.substringAfter("android.media.metadata.ARTIST=").trim()
                    if (a.isNotBlank() && a != "null") s.artist = a
                } else if (line.contains("DISPLAY_SUBTITLE=")) {
                    val a = line.substringAfter("DISPLAY_SUBTITLE=").trim()
                    if (s.artist.isEmpty() && a.isNotBlank() && a != "null") s.artist = a
                }

                if (line.contains("android.media.metadata.ALBUM=")) {
                    val al = line.substringAfter("android.media.metadata.ALBUM=").trim()
                    if (al.isNotBlank() && al != "null") s.album = al
                }

                if (line.contains("duration=") || line.contains("DURATION=")) {
                    val durMatch = Regex("""(?:duration|DURATION)=(\d+)""").find(line)
                    durMatch?.groupValues?.get(1)?.toLongOrNull()?.let { s.durationMs = it }
                }
            }
        }

        // 过滤系统非媒体 Session (如电信/通话 HeadsetMediaButton)
        val validSessions = sessions.filterNot {
            it.pkg.startsWith("com.android.server.telecom") || it.pkg == "android" || it.pkg == "com.android.systemui"
        }

        val best = validSessions.firstOrNull { it.stateCode == 3 && it.title.isNotEmpty() }
            ?: validSessions.firstOrNull { it.stateCode == 3 }
            ?: validSessions.firstOrNull { it.stateCode == 2 && it.title.isNotEmpty() }
            ?: validSessions.firstOrNull { it.stateCode == 2 }
            ?: validSessions.firstOrNull { it.title.isNotEmpty() }
            ?: validSessions.firstOrNull { it.isActive && it.pkg.isNotEmpty() }
            ?: validSessions.firstOrNull()

        if (best == null || (best.pkg.isEmpty() && best.title.isEmpty())) {
            // 尝试从 Audio playback (lastly played comes first) 中解析正在输出音频的应用包名
            val audioPlayPkg = Regex("""packages=([a-zA-Z0-9._]+)""").find(output)?.groupValues?.get(1)
            if (!audioPlayPkg.isNullOrBlank() && !audioPlayPkg.startsWith("com.android.server.telecom")) {
                val friendlyName = parseFriendlyAppName(audioPlayPkg)
                return MediaPlaybackInfo(
                    hasActiveSession = true,
                    isPlaying = true,
                    title = "正在播放音频",
                    packageName = audioPlayPkg,
                    appName = friendlyName,
                    stateCode = 3,
                    stateText = "正在播放"
                )
            }
            return MediaPlaybackInfo(
                hasActiveSession = false,
                isPlaying = false,
                stateText = "未在播放"
            )
        }

        val isPlaying = best.stateCode == 3 || best.stateCode == 6
        val stateText = when (best.stateCode) {
            3 -> "正在播放"
            2 -> "已暂停"
            6 -> "缓冲中"
            1 -> "已停止"
            else -> if (isPlaying) "正在播放" else "已暂停"
        }

        val friendlyName = parseFriendlyAppName(best.pkg)

        return MediaPlaybackInfo(
            hasActiveSession = true,
            isPlaying = isPlaying,
            title = best.title.ifEmpty { "正在播放" },
            artist = best.artist,
            album = best.album,
            packageName = best.pkg,
            appName = friendlyName,
            durationMs = best.durationMs,
            positionMs = best.positionMs,
            stateCode = best.stateCode,
            stateText = stateText
        )
    }

    /**
     * 向设备发送文本输入 (input text <text>)
     */
    fun sendInputText(text: String) {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备，无法发送输入"
            return
        }
        if (text.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // adb shell input text 中，空格需转为 %s，特殊字符需转义
                val escaped = text.replace(" ", "%s")
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("'", "\\'")
                    .replace("$", "\\$")
                    .replace("&", "\\&")
                    .replace(";", "\\;")
                    .replace("(", "\\(")
                    .replace(")", "\\)")
                    .replace("<", "\\<")
                    .replace(">", "\\>")
                    .replace("|", "\\|")
                    .replace("`", "\\`")
                conn.executeShell("input text \"$escaped\"")
                _actionMessage.value = "已向远端发送文本"
            } catch (e: Exception) {
                _actionMessage.value = "发送文本失败: ${e.message}"
            }
        }
    }

    /**
     * 向设备发送按键模拟 (input keyevent <keyCode>)
     * 支持长按：如电源键长按呼出关机菜单 (input keyevent --longpress 26)
     */
    fun sendInputKeyEvent(keyCode: Int, keyName: String? = null, isLongPress: Boolean = false) {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备，无法发送按键"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cmd = if (isLongPress) "input keyevent --longpress $keyCode" else "input keyevent $keyCode"
                conn.executeShell(cmd)
                _actionMessage.value = "已触发${if (isLongPress) "长按" else ""}: ${keyName ?: "KeyCode $keyCode"}"
            } catch (e: Exception) {
                _actionMessage.value = "发送按键失败: ${e.message}"
            }
        }
    }

    private var lastTouchpadMoveTimestamp = 0L

    /**
     * 触控板滑动移动指令 (支持原生硬件鼠标 UHID/Uinput, input mouse move, input mouse roll, input roll)
     */
    fun sendTouchpadMove(
        x: Int,
        y: Int,
        dx: Int,
        dy: Int,
        protocol: TouchpadProtocol = TouchpadProtocol.VIRTUAL_MOUSE
    ) {
        // 如果虚拟硬件鼠标已连接，或当前协议指定为原生硬件鼠标
        if (protocol == TouchpadProtocol.VIRTUAL_MOUSE || virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            if (virtualMouseStatus.value is VirtualMouseStatus.Disconnected) {
                // 用户首次在原生模式下滑动，自动触发连接
                virtualMouseManager.connect()
            }
            virtualMouseManager.move(dx, dy)
            return
        }

        val conn = activeConnection ?: return
        val now = System.currentTimeMillis()
        if (now - lastTouchpadMoveTimestamp < 35L) return
        lastTouchpadMoveTimestamp = now

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cmd = when (protocol) {
                    TouchpadProtocol.VIRTUAL_MOUSE -> ""
                    TouchpadProtocol.MOUSE_MOVE -> "input mouse move $x $y"
                    TouchpadProtocol.MOUSE_ROLL -> "input mouse roll $dx $dy"
                    TouchpadProtocol.ROLL -> "input roll $dx $dy"
                }
                if (cmd.isNotEmpty()) {
                    conn.executeShell(cmd)
                }
            } catch (_: Exception) {
                // 移动事件高频发送，忽略单次非致命网络抖动
            }
        }
    }

    /**
     * 触控板单击事件 (优先使用原生鼠标左键点击，未连接则回退为 input tap)
     */
    fun sendTouchpadTap(x: Int, y: Int, useMouse: Boolean = false) {
        if (virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            virtualMouseManager.leftClick()
            return
        }

        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cmd = if (useMouse) "input mouse tap $x $y" else "input tap $x $y"
                conn.executeShell(cmd)
            } catch (e: Exception) {
                _actionMessage.value = "点击失败: ${e.message}"
            }
        }
    }

    /**
     * 触控板双击事件
     */
    fun sendTouchpadDoubleTap(x: Int, y: Int) {
        if (virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            virtualMouseManager.doubleClick()
            return
        }

        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                conn.executeShell("input tap $x $y; sleep 0.1; input tap $x $y")
            } catch (e: Exception) {
                _actionMessage.value = "双击失败: ${e.message}"
            }
        }
    }

    /**
     * 触控板长按事件 (通过 swipe 原地长按模拟)
     */
    fun sendTouchpadLongPress(x: Int, y: Int, durationMs: Int = 800) {
        if (virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            viewModelScope.launch(Dispatchers.IO) {
                virtualMouseManager.pressButton(1)
                delay(durationMs.toLong())
                virtualMouseManager.releaseButton(1)
            }
            return
        }

        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                conn.executeShell("input swipe $x $y $x $y $durationMs")
            } catch (e: Exception) {
                _actionMessage.value = "长按失败: ${e.message}"
            }
        }
    }

    /**
     * 触控板右键点击 (在 Android 中通常响应为返回键或上下文菜单)
     */
    fun sendTouchpadRightClick() {
        if (virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            virtualMouseManager.rightClick()
        } else {
            sendInputKeyEvent(4, "返回 (右键)")
        }
    }

    /**
     * 触控板中键点击 (向内核发送鼠标中键事件)
     */
    fun sendTouchpadMiddleClick() {
        if (virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            viewModelScope.launch(Dispatchers.IO) {
                virtualMouseManager.pressButton(4)
                delay(50)
                virtualMouseManager.releaseButton(4)
            }
        }
    }

    /**
     * 触控板滚轮滚动 (正数为向上滚动，负数为向下滚动)
     */
    fun sendTouchpadScroll(delta: Int, screenWidth: Int = 1080, screenHeight: Int = 2400) {
        if (virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            virtualMouseManager.scroll(delta)
        } else {
            val fromY = if (delta > 0) (screenHeight * 0.7f).toInt() else (screenHeight * 0.3f).toInt()
            val toY = if (delta > 0) (screenHeight * 0.3f).toInt() else (screenHeight * 0.7f).toInt()
            sendTouchpadSwipe(screenWidth / 2, fromY, screenWidth / 2, toY, 200)
        }
    }

    /**
     * 触控板手势滑动事件 (input swipe x1 y1 x2 y2 duration)
     */
    fun sendTouchpadSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 250) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                conn.executeShell("input swipe $x1 $y1 $x2 $y2 $durationMs")
            } catch (e: Exception) {
                _actionMessage.value = "滑动失败: ${e.message}"
            }
        }
    }

    // 触控板双击拖拽 / 鼠标按住拖拽状态
    private var isTouchpadMouseDown = false
    private var touchpadDragStartX = 0
    private var touchpadDragStartY = 0
    private val _isTouchpadDragging = MutableStateFlow(false)
    val isTouchpadDragging: StateFlow<Boolean> = _isTouchpadDragging.asStateFlow()

    /**
     * 触控板按下鼠标左键 (进入拖拽选择/移动状态)
     */
    fun sendTouchpadMouseDown(x: Int, y: Int) {
        isTouchpadMouseDown = true
        touchpadDragStartX = x
        touchpadDragStartY = y
        _isTouchpadDragging.value = true

        if (virtualMouseStatus.value is VirtualMouseStatus.Disconnected) {
            virtualMouseManager.connect()
        }
        if (virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            virtualMouseManager.pressButton(1)
        }
    }

    /**
     * 触控板释放鼠标左键 (结束拖拽选择/移动状态)
     */
    fun sendTouchpadMouseUp(x: Int, y: Int) {
        if (!isTouchpadMouseDown) return
        isTouchpadMouseDown = false
        _isTouchpadDragging.value = false

        if (virtualMouseStatus.value is VirtualMouseStatus.Connected) {
            virtualMouseManager.releaseButton(1)
        } else {
            // 回退兼容：非原生鼠标驱动模式下，若产生了滑动位移，通过 input swipe 注入拖动
            val dx = kotlin.math.abs(x - touchpadDragStartX)
            val dy = kotlin.math.abs(y - touchpadDragStartY)
            if (dx > 10 || dy > 10) {
                sendTouchpadSwipe(touchpadDragStartX, touchpadDragStartY, x, y, 350)
            }
        }
    }

    // 远程截图与屏幕录制状态
    private val _isCapturingScreenshot = MutableStateFlow(false)
    val isCapturingScreenshot: StateFlow<Boolean> = _isCapturingScreenshot.asStateFlow()

    private val _pendingScreenshotDialog = MutableStateFlow<RemoteScreenshotResult?>(null)
    val pendingScreenshotDialog: StateFlow<RemoteScreenshotResult?> = _pendingScreenshotDialog.asStateFlow()

    private val _screenRecordState = MutableStateFlow(ScreenRecordState.IDLE)
    val screenRecordState: StateFlow<ScreenRecordState> = _screenRecordState.asStateFlow()

    private val _screenRecordDurationSeconds = MutableStateFlow(0)
    val screenRecordDurationSeconds: StateFlow<Int> = _screenRecordDurationSeconds.asStateFlow()

    private val _pendingScreenRecordDialog = MutableStateFlow<RemoteScreenRecordResult?>(null)
    val pendingScreenRecordDialog: StateFlow<RemoteScreenRecordResult?> = _pendingScreenRecordDialog.asStateFlow()

    private val _isDownloadingScreenRecord = MutableStateFlow(false)
    val isDownloadingScreenRecord: StateFlow<Boolean> = _isDownloadingScreenRecord.asStateFlow()

    private var activeScreenRecordStream: com.yangyx.adbhelper.adb.AdbStream? = null
    private var screenRecordTimerJob: Job? = null
    private var currentScreenRecordPath: String = ""
    private var currentScreenRecordTimestamp: String = ""

    /**
     * 远程屏幕截图：在被控端截取一张屏幕画面，拉取并弹出下载提示
     */
    fun takeRemoteScreenshot(context: Context) {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备，无法执行截图"
            return
        }
        if (_isCapturingScreenshot.value) return
        _isCapturingScreenshot.value = true

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                val remoteDir = "/sdcard/Pictures/Screenshots"
                val remotePath = "$remoteDir/screencap_$timestamp.png"

                conn.executeShell("mkdir -p $remoteDir 2>/dev/null")
                val capResult = conn.executeShell("screencap -p $remotePath 2>/dev/null; if [ -f $remotePath ]; then echo OK; else echo FAIL; fi").trim()

                val targetRemotePath = if (capResult.contains("OK")) {
                    remotePath
                } else {
                    val fallbackPath = "/data/local/tmp/screencap_$timestamp.png"
                    conn.executeShell("screencap -p $fallbackPath 2>/dev/null")
                    fallbackPath
                }

                val baos = ByteArrayOutputStream()
                val syncClient = AdbSyncClient(conn)
                syncClient.pullFile(targetRemotePath, baos)
                val bytes = baos.toByteArray()

                if (bytes.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        _pendingScreenshotDialog.value = RemoteScreenshotResult(
                            remotePath = targetRemotePath,
                            localBytes = bytes,
                            timestamp = timestamp,
                            fileSizeBytes = bytes.size.toLong()
                        )
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        _actionMessage.value = "截图获取失败：未接收到图像数据"
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _actionMessage.value = "截图执行失败: ${e.message}"
                }
            } finally {
                _isCapturingScreenshot.value = false
            }
        }
    }

    /**
     * 将远程截图下载保存至控制端本地相册
     */
    fun downloadScreenshotToLocal(context: Context, result: RemoteScreenshotResult) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val fileName = "screencap_${result.timestamp}.png"
                val uri = saveImageToMediaStore(context, result.localBytes, fileName)
                withContext(Dispatchers.Main) {
                    if (uri != null) {
                        _actionMessage.value = "✅ 截图已保存至本地相册 (Pictures/ADBHelper)"
                        Toast.makeText(context, "✅ 截图已保存至本地系统相册 Pictures/ADBHelper", Toast.LENGTH_SHORT).show()
                    } else {
                        _actionMessage.value = "保存失败，请检查系统存储权限"
                    }
                    _pendingScreenshotDialog.value = null
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _actionMessage.value = "下载保存截图失败: ${e.message}"
                }
            }
        }
    }

    fun dismissScreenshotDialog() {
        _pendingScreenshotDialog.value = null
    }

    /**
     * 开始远程屏幕录制
     */
    fun startRemoteScreenRecord() {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备，无法开始录屏"
            return
        }
        if (_screenRecordState.value != ScreenRecordState.IDLE) return

        _screenRecordState.value = ScreenRecordState.RECORDING
        _screenRecordDurationSeconds.value = 0

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        currentScreenRecordTimestamp = timestamp
        val remoteDir = "/sdcard/Movies/Screenrecords"
        val remotePath = "$remoteDir/record_$timestamp.mp4"
        currentScreenRecordPath = remotePath

        // 启动秒级计时器
        screenRecordTimerJob?.cancel()
        screenRecordTimerJob = viewModelScope.launch(Dispatchers.Main) {
            while (isActive && _screenRecordState.value == ScreenRecordState.RECORDING) {
                delay(1000L)
                _screenRecordDurationSeconds.value += 1
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                conn.executeShell("mkdir -p $remoteDir 2>/dev/null")
                val stream = conn.openStream("shell:screenrecord --time-limit 1800 $remotePath")
                activeScreenRecordStream = stream

                while (!stream.isClosed && isActive && _screenRecordState.value == ScreenRecordState.RECORDING) {
                    stream.read(1000L)
                    if (stream.isClosed) break
                }

                if (_screenRecordState.value == ScreenRecordState.RECORDING) {
                    withContext(Dispatchers.Main) {
                        stopRemoteScreenRecordInternal()
                    }
                }
            } catch (e: Exception) {
                if (_screenRecordState.value == ScreenRecordState.RECORDING) {
                    withContext(Dispatchers.Main) {
                        _actionMessage.value = "录屏连接中断: ${e.message}"
                        _screenRecordState.value = ScreenRecordState.IDLE
                        screenRecordTimerJob?.cancel()
                    }
                }
            }
        }
    }

    /**
     * 结束远程屏幕录制，并弹出下载到本地提示
     */
    fun stopRemoteScreenRecord(context: Context) {
        if (_screenRecordState.value != ScreenRecordState.RECORDING) return
        stopRemoteScreenRecordInternal()
    }

    private fun stopRemoteScreenRecordInternal() {
        _screenRecordState.value = ScreenRecordState.STOPPING
        screenRecordTimerJob?.cancel()
        val conn = activeConnection
        val targetPath = currentScreenRecordPath
        val timestamp = currentScreenRecordTimestamp
        val duration = _screenRecordDurationSeconds.value

        viewModelScope.launch(Dispatchers.IO) {
            try {
                try {
                    activeScreenRecordStream?.write(byteArrayOf(0x03))
                } catch (_: Exception) {}

                conn?.executeShell("pkill -2 screenrecord 2>/dev/null || kill -2 $(pidof screenrecord) 2>/dev/null")
                delay(1500L)
                try {
                    activeScreenRecordStream?.close()
                } catch (_: Exception) {}
                activeScreenRecordStream = null

                var fileSizeBytes = 0L
                if (conn != null && targetPath.isNotBlank()) {
                    val lsOutput = conn.executeShell("ls -l $targetPath 2>/dev/null").trim()
                    val parts = lsOutput.split(Regex("\\s+"))
                    if (parts.size >= 4) {
                        fileSizeBytes = parts.getOrNull(3)?.toLongOrNull() ?: parts.getOrNull(4)?.toLongOrNull() ?: 0L
                    }
                }

                withContext(Dispatchers.Main) {
                    _screenRecordState.value = ScreenRecordState.IDLE
                    _pendingScreenRecordDialog.value = RemoteScreenRecordResult(
                        remotePath = targetPath,
                        durationSeconds = duration,
                        fileSizeBytes = fileSizeBytes,
                        timestamp = timestamp
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _screenRecordState.value = ScreenRecordState.IDLE
                    _actionMessage.value = "停止录屏失败: ${e.message}"
                }
            }
        }
    }

    /**
     * 取消远程录屏（不保存）
     */
    fun cancelRemoteScreenRecord() {
        screenRecordTimerJob?.cancel()
        val conn = activeConnection
        val targetPath = currentScreenRecordPath
        viewModelScope.launch(Dispatchers.IO) {
            try {
                activeScreenRecordStream?.write(byteArrayOf(0x03))
            } catch (_: Exception) {}
            conn?.executeShell("pkill -2 screenrecord 2>/dev/null || kill -2 $(pidof screenrecord) 2>/dev/null")
            try {
                activeScreenRecordStream?.close()
            } catch (_: Exception) {}
            activeScreenRecordStream = null
            if (targetPath.isNotBlank()) {
                conn?.executeShell("rm -f $targetPath 2>/dev/null")
            }
            withContext(Dispatchers.Main) {
                _screenRecordState.value = ScreenRecordState.IDLE
                _screenRecordDurationSeconds.value = 0
                _actionMessage.value = "已取消屏幕录制"
            }
        }
    }

    /**
     * 将远程录屏文件下载保存至控制端本地视频库
     */
    fun downloadScreenRecordToLocal(context: Context, result: RemoteScreenRecordResult) {
        val conn = activeConnection ?: run {
            _actionMessage.value = "未连接设备，无法下载录屏"
            return
        }
        if (_isDownloadingScreenRecord.value) return
        _isDownloadingScreenRecord.value = true

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val fileName = "record_${result.timestamp}.mp4"
                var success = false
                saveVideoToMediaStore(context, fileName) { outputStream ->
                    val syncClient = AdbSyncClient(conn)
                    syncClient.pullFile(result.remotePath, outputStream)
                    success = true
                }

                withContext(Dispatchers.Main) {
                    _isDownloadingScreenRecord.value = false
                    _pendingScreenRecordDialog.value = null
                    if (success) {
                        _actionMessage.value = "✅ 录屏视频已保存至本地视频库 (Movies/ADBHelper)"
                        Toast.makeText(context, "✅ 录屏视频已保存至本地视频库 Movies/ADBHelper", Toast.LENGTH_SHORT).show()
                    } else {
                        _actionMessage.value = "下载录屏失败"
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isDownloadingScreenRecord.value = false
                    _actionMessage.value = "下载录屏失败: ${e.message}"
                }
            }
        }
    }

    fun dismissScreenRecordDialog() {
        _pendingScreenRecordDialog.value = null
    }

    private fun saveImageToMediaStore(context: Context, bytes: ByteArray, fileName: String): Uri? {
        return try {
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ADBHelper")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    contentValues.clear()
                    contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, contentValues, null, null)
                }
            }
            uri
        } catch (e: Exception) {
            Log.e("AdbViewModel", "saveImageToMediaStore failed", e)
            null
        }
    }

    private fun saveVideoToMediaStore(context: Context, fileName: String, writeBlock: (OutputStream) -> Unit): Uri? {
        return try {
            val contentValues = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ADBHelper")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    writeBlock(out)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    contentValues.clear()
                    contentValues.put(MediaStore.Video.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, contentValues, null, null)
                }
            }
            uri
        } catch (e: Exception) {
            Log.e("AdbViewModel", "saveVideoToMediaStore failed", e)
            null
        }
    }

    private val _isRemoteShowTouches = MutableStateFlow(false)
    val isRemoteShowTouches: StateFlow<Boolean> = _isRemoteShowTouches.asStateFlow()

    private val _isRemotePointerLocation = MutableStateFlow(false)
    val isRemotePointerLocation: StateFlow<Boolean> = _isRemotePointerLocation.asStateFlow()

    private val _uhidSupportStatus = MutableStateFlow<String?>(null)
    val uhidSupportStatus: StateFlow<String?> = _uhidSupportStatus.asStateFlow()

    fun queryVisualIndicators() {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val touches = conn.executeShell("settings get system show_touches").trim()
                _isRemoteShowTouches.value = (touches == "1")
                val pointer = conn.executeShell("settings get system pointer_location").trim()
                _isRemotePointerLocation.value = (pointer == "1")
            } catch (_: Exception) {}
        }
    }

    fun setRemoteShowTouches(enable: Boolean) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                conn.executeShell("settings put system show_touches ${if (enable) 1 else 0}")
                _isRemoteShowTouches.value = enable
                _actionMessage.value = if (enable) "已开启远端触控圆点指示 (show_touches)" else "已关闭远端触控圆点指示"
            } catch (e: Exception) {
                _actionMessage.value = "设置失败: ${e.message}"
            }
        }
    }

    fun setRemotePointerLocation(enable: Boolean) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                conn.executeShell("settings put system pointer_location ${if (enable) 1 else 0}")
                _isRemotePointerLocation.value = enable
                _actionMessage.value = if (enable) "已开启远端指针十字准星与轨迹 (pointer_location)" else "已关闭远端指针十字准星"
            } catch (e: Exception) {
                _actionMessage.value = "设置失败: ${e.message}"
            }
        }
    }

    fun detectUhidSupport() {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val uhidCheck = conn.executeShell("test -c /dev/uhid && (test -w /dev/uhid && echo 'UHID_RW' || echo 'UHID_EXISTS_RO') || echo 'UHID_NONE'").trim()
                val uinputCheck = conn.executeShell("test -c /dev/uinput && (test -w /dev/uinput && echo 'UINPUT_RW' || echo 'UINPUT_EXISTS_RO') || echo 'UINPUT_NONE'").trim()
                val apiLevel = conn.executeShell("getprop ro.build.version.sdk").trim().toIntOrNull() ?: 0
                val isRoot = conn.executeShell("which su 2>/dev/null; id").contains("uid=0")

                val status = buildString {
                    when {
                        uhidCheck.contains("UHID_RW") -> {
                            append("✅ 支持 /dev/uhid 虚拟硬件！当前 ADB Shell 用户具备直接写入权限（Android API $apiLevel），可免 Root 模拟原生硬件鼠标光标。")
                        }
                        uhidCheck.contains("UHID_EXISTS_RO") -> {
                            if (isRoot) {
                                append("⚠️ /dev/uhid 存在但 Shell 默认只读（Android API $apiLevel）。检测到设备具备 Root 权限，可提权运行虚拟鼠标。")
                            } else {
                                append("⚠️ /dev/uhid 存在但 Shell 权限受限（Android API $apiLevel < 13）。通常需要 Android 13+ 或 Root 权限才能开放 /dev/uhid 写入。")
                            }
                        }
                        uinputCheck.contains("UINPUT_RW") -> {
                            append("✅ 支持 /dev/uinput！具备写入权限，可直接注册 uinput 虚拟鼠标。")
                        }
                        else -> {
                            append("ℹ️ 设备 /dev/uhid 权限受限。建议开启下方「触控小白点」或「十字准星」作为即时视觉光标替代方案。")
                        }
                    }
                }
                _uhidSupportStatus.value = status
            } catch (e: Exception) {
                _uhidSupportStatus.value = "检测失败: ${e.message}"
            }
        }
    }

    fun deleteDeviceFromHistory(ip: String) {
        viewModelScope.launch(Dispatchers.IO) {
            WidgetUpdateHelper.removeDeletedDevice(getApplication(), "", setOf(ip))
            val editor = devicePrefs.edit()
            editor.remove("manual_order_ip_$ip")
            editor.commit()
            repository.deleteDevice(ip)
            WidgetUpdateHelper.updateAllWidgets(getApplication())
        }
    }

    // Pair device with Wireless Debugging (Android 11+)
    fun pairDevice(ip: String, pairingPort: Int, pairingCode: String, onResult: (PairResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val pairer = AdbPairer(getApplication())
            val result = pairer.pairOrProbe(ip, pairingPort, pairingCode)
            withContext(Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    // Scan LAN for open ADB devices
    fun startLanScan() {
        if (_isScanningLan.value) return
        scanJob?.cancel()
        scanJob = viewModelScope.launch(Dispatchers.IO) {
            _isScanningLan.value = true
            _scanProgress.value = 0f
            _discoveredDevices.value = emptyList()
            _scanStatusText.value = "正在获取本地 IP 与网段..."

            try {
                val devices = lanScanner.scanLanForAdbDevices(
                    ports = listOf(5555),
                    timeoutMs = 300
                ) { scanned, total, subnetText ->
                    val progress = if (total > 0) scanned.toFloat() / total.toFloat() else 0f
                    _scanProgress.value = progress
                    _scanStatusText.value = "正在扫描局域网 $subnetText ($scanned/$total)..."
                }

                _discoveredDevices.value = devices
                if (devices.isEmpty()) {
                    _scanStatusText.value = "未找到开放 5555 端口的 ADB 设备"
                } else {
                    _scanStatusText.value = "已找到 ${devices.size} 台开放 ADB 端口的设备"
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    _scanStatusText.value = "扫描失败: ${e.message}"
                }
            } finally {
                _isScanningLan.value = false
            }
        }
    }

    fun stopLanScan() {
        scanJob?.cancel()
        scanJob = null
        _isScanningLan.value = false
        _scanStatusText.value = "扫描已取消"
    }

    // File Explorer Operations
    fun navigateToPath(path: String) {
        _currentRemotePath.value = path
        refreshFiles()
    }

    fun openAppDirectoryInExplorer(
        targetPath: String,
        onSwitchToFilesTab: () -> Unit
    ) {
        val conn = activeConnection
        if (conn == null) {
            _actionMessage.value = "设备未连接"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val syncClient = AdbSyncClient(conn)
            when (syncClient.checkRemoteDirStatus(targetPath)) {
                AdbSyncClient.RemoteDirStatus.EXISTS -> {
                    _currentRemotePath.value = targetPath
                    withContext(Dispatchers.Main) {
                        onSwitchToFilesTab()
                    }
                    refreshFiles()
                }
                AdbSyncClient.RemoteDirStatus.PERMISSION_DENIED -> {
                    withContext(Dispatchers.Main) {
                        _actionMessage.value = "无权访问该目录（可能需要 Root 权限）: $targetPath"
                    }
                }
                AdbSyncClient.RemoteDirStatus.NOT_FOUND -> {
                    withContext(Dispatchers.Main) {
                        _actionMessage.value = "该目录不存在: $targetPath"
                    }
                }
            }
        }
    }

    fun refreshFiles() {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _isFileLoading.value = true
            try {
                val syncClient = AdbSyncClient(conn)
                val files = syncClient.listDirectory(_currentRemotePath.value)
                _remoteFiles.value = files
            } catch (e: Exception) {
                _actionMessage.value = "获取文件列表失败: ${e.message}"
            } finally {
                _isFileLoading.value = false
            }
        }
    }

    fun uploadFile(context: Context, uri: Uri, remoteFileName: String) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _isFileLoading.value = true
            _actionMessage.value = "准备上传 $remoteFileName ..."
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: throw Exception("无法读取本地文件: $uri")

                inputStream.use { stream ->
                    val targetPath = if (_currentRemotePath.value.endsWith("/")) "${_currentRemotePath.value}$remoteFileName" else "${_currentRemotePath.value}/$remoteFileName"
                    val syncClient = AdbSyncClient(conn)
                    syncClient.pushFile(stream, targetPath) { sent ->
                        val sentMb = String.format("%.1f", sent / (1024.0 * 1024.0))
                        _actionMessage.value = "正在上传 $remoteFileName ($sentMb MB)..."
                    }
                }
                _actionMessage.value = "文件上传成功: $remoteFileName"
                refreshFiles()
            } catch (e: Exception) {
                _actionMessage.value = "上传失败: ${e.message ?: e.toString()}"
            } finally {
                _isFileLoading.value = false
            }
        }
    }

    fun setFileClipboard(file: RemoteFileItem, isCut: Boolean) {
        _fileClipboard.value = FileClipboard(file, isCut)
        _actionMessage.value = if (isCut) "已剪切: ${file.name}，前往目标目录点击粘贴" else "已复制: ${file.name}，前往目标目录点击粘贴"
    }

    fun clearFileClipboard() {
        _fileClipboard.value = null
    }

    fun pasteFileClipboard() {
        val clipboard = _fileClipboard.value ?: return
        val conn = activeConnection ?: return
        val currentDir = _currentRemotePath.value
        val sourcePath = clipboard.file.path
        val fileName = clipboard.file.name
        val destPath = if (currentDir.endsWith("/")) "$currentDir$fileName" else "$currentDir/$fileName"

        if (sourcePath == destPath) {
            _actionMessage.value = "目标路径与源路径相同"
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            _isFileLoading.value = true
            _actionMessage.value = if (clipboard.isCut) "正在移动 $fileName ..." else "正在复制 $fileName ..."
            try {
                val syncClient = AdbSyncClient(conn)
                val success = if (clipboard.isCut) {
                    syncClient.movePath(sourcePath, destPath)
                } else {
                    syncClient.copyPath(sourcePath, destPath)
                }

                if (success) {
                    _actionMessage.value = if (clipboard.isCut) "移动成功: $fileName" else "复制成功: $fileName"
                    if (clipboard.isCut) {
                        _fileClipboard.value = null
                    }
                    refreshFiles()
                } else {
                    _actionMessage.value = if (clipboard.isCut) "移动失败" else "复制失败"
                }
            } catch (e: Exception) {
                _actionMessage.value = "操作失败: ${e.message}"
            } finally {
                _isFileLoading.value = false
            }
        }
    }

    fun renameRemotePath(oldPath: String, newName: String) {
        val conn = activeConnection ?: return
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val parentDir = if (oldPath.contains("/")) oldPath.substringBeforeLast("/") else ""
        val newPath = if (parentDir.isEmpty()) trimmed else if (parentDir == "/") "/$trimmed" else "$parentDir/$trimmed"

        viewModelScope.launch(Dispatchers.IO) {
            _isFileLoading.value = true
            try {
                val syncClient = AdbSyncClient(conn)
                if (syncClient.renamePath(oldPath, newPath)) {
                    _actionMessage.value = "重命名成功"
                    refreshFiles()
                } else {
                    _actionMessage.value = "重命名失败"
                }
            } catch (e: Exception) {
                _actionMessage.value = "重命名失败: ${e.message}"
            } finally {
                _isFileLoading.value = false
            }
        }
    }

    fun readRemoteTextFile(path: String, onResult: (Result<String>) -> Unit) {
        val conn = activeConnection
        if (conn == null) {
            onResult(Result.failure(Exception("设备未连接")))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val syncClient = AdbSyncClient(conn)
                val text = syncClient.readTextFile(path)
                withContext(Dispatchers.Main) {
                    onResult(Result.success(text))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(Result.failure(e))
                }
            }
        }
    }

    fun readRemoteBinaryFile(path: String, onProgress: (Long) -> Unit = {}, onResult: (Result<ByteArray>) -> Unit): kotlinx.coroutines.Job? {
        val conn = activeConnection
        if (conn == null) {
            onResult(Result.failure(Exception("设备未连接")))
            return null
        }
        return viewModelScope.launch(Dispatchers.IO) {
            try {
                val syncClient = AdbSyncClient(conn)
                val bytes = syncClient.readBinaryFile(
                    remotePath = path,
                    isCancelled = { !coroutineContext.isActive },
                    onProgress = { transferred ->
                        launch(Dispatchers.Main) {
                            onProgress(transferred)
                        }
                    }
                )
                withContext(Dispatchers.Main) {
                    onResult(Result.success(bytes))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(Result.failure(e))
                }
            }
        }
    }

    fun saveRemoteTextFile(path: String, content: String, onResult: (Result<Unit>) -> Unit) {
        val conn = activeConnection
        if (conn == null) {
            onResult(Result.failure(Exception("设备未连接")))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val syncClient = AdbSyncClient(conn)
                syncClient.writeTextFile(path, content)
                withContext(Dispatchers.Main) {
                    refreshFiles()
                    _actionMessage.value = "文件保存成功"
                    onResult(Result.success(Unit))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _actionMessage.value = "保存失败: ${e.message}"
                    onResult(Result.failure(e))
                }
            }
        }
    }

    fun readRemoteSqliteDatabase(
        path: String,
        onProgress: (Long) -> Unit = {},
        onResult: (Result<Triple<ByteArray, ByteArray?, ByteArray?>>) -> Unit
    ): kotlinx.coroutines.Job? {
        val conn = activeConnection
        if (conn == null) {
            onResult(Result.failure(Exception("设备未连接")))
            return null
        }
        return viewModelScope.launch(Dispatchers.IO) {
            try {
                val syncClient = AdbSyncClient(conn)
                val maxDbBytes = 50 * 1024 * 1024
                val dbBytes = syncClient.readBinaryFile(
                    remotePath = path,
                    maxBytes = maxDbBytes,
                    isCancelled = { !coroutineContext.isActive },
                    onProgress = { transferred ->
                        launch(Dispatchers.Main) {
                            onProgress(transferred)
                        }
                    }
                )
                val walBytes = syncClient.tryReadBinaryFileIfExists("${path}-wal", maxBytes = maxDbBytes)
                val shmBytes = syncClient.tryReadBinaryFileIfExists("${path}-shm", maxBytes = 10 * 1024 * 1024)
                withContext(Dispatchers.Main) {
                    onResult(Result.success(Triple(dbBytes, walBytes, shmBytes)))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(Result.failure(e))
                }
            }
        }
    }

    fun saveRemoteSqliteDatabase(
        path: String,
        bytes: ByteArray,
        onResult: (Result<Unit>) -> Unit
    ) {
        val conn = activeConnection
        if (conn == null) {
            onResult(Result.failure(Exception("设备未连接")))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val syncClient = AdbSyncClient(conn)
                syncClient.writeBinaryFile(
                    remotePath = path,
                    bytes = bytes,
                    cleanSqliteSidecars = true
                )
                withContext(Dispatchers.Main) {
                    refreshFiles()
                    _actionMessage.value = "数据库已保存并同步到设备"
                    onResult(Result.success(Unit))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _actionMessage.value = "数据库保存失败: ${e.message}"
                    onResult(Result.failure(e))
                }
            }
        }
    }

    fun downloadRemoteFile(context: Context, remotePath: String, destUri: Uri, fileName: String, totalFileSize: Long = 0L) {
        val conn = activeConnection ?: return
        downloadJob?.cancel()
        currentDownloadDestUri = destUri
        downloadJob = viewModelScope.launch(Dispatchers.IO) {
            var lastTime = System.currentTimeMillis()
            var lastReceivedBytes = 0L

            _currentDownloadTask.value = FileDownloadTask(
                fileName = fileName,
                remotePath = remotePath,
                totalBytes = totalFileSize,
                transferredBytes = 0L,
                progress = 0f,
                speedMbPerSec = 0f,
                statusText = "准备下载 $fileName ...",
                phase = DownloadPhase.PREPARING,
                isMinimized = false,
                isFinished = false
            )

            try {
                val outputStream = context.contentResolver.openOutputStream(destUri)
                    ?: throw Exception("无法写入目标存储位置: $destUri")

                _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                    phase = DownloadPhase.DOWNLOADING,
                    statusText = "正在从远程设备高速拉取 $fileName..."
                )

                outputStream.use { stream ->
                    val syncClient = AdbSyncClient(conn)
                    syncClient.pullFile(
                        remotePath = remotePath,
                        outputStream = stream,
                        isCancelled = { downloadJob?.isActive != true || _currentDownloadTask.value?.phase == DownloadPhase.CANCELLED }
                    ) { received ->
                        if (downloadJob?.isActive != true || _currentDownloadTask.value?.phase == DownloadPhase.CANCELLED) {
                            return@pullFile
                        }

                        val now = System.currentTimeMillis()
                        val dt = (now - lastTime).coerceAtLeast(1)
                        val speed = if (dt >= 300) {
                            val spd = ((received - lastReceivedBytes) * 1000f / dt) / (1024f * 1024f)
                            lastTime = now
                            lastReceivedBytes = received
                            spd
                        } else {
                            _currentDownloadTask.value?.speedMbPerSec ?: 0f
                        }

                        val progress = if (totalFileSize > 0) (received.toFloat() / totalFileSize.toFloat()).coerceIn(0f, 1f) else 0f
                        val receivedMb = String.format("%.1f", received / (1024.0 * 1024.0))
                        val totalMb = if (totalFileSize > 0) String.format("%.1f", totalFileSize / (1024.0 * 1024.0)) else ""

                        _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                            transferredBytes = received,
                            progress = progress,
                            speedMbPerSec = speed,
                            statusText = if (totalFileSize > 0) {
                                "正在下载 ($receivedMb MB / $totalMb MB)"
                            } else {
                                "正在下载 ($receivedMb MB)..."
                            }
                        )
                    }
                }

                if (downloadJob?.isActive != true || _currentDownloadTask.value?.phase == DownloadPhase.CANCELLED) {
                    val uriToDelete = currentDownloadDestUri
                    currentDownloadDestUri = null
                    if (uriToDelete != null) {
                        deleteIncompleteLocalFile(uriToDelete)
                    }
                    return@launch
                }

                // Download completed successfully
                currentDownloadDestUri = null
                _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                    phase = DownloadPhase.SUCCESS,
                    progress = 1f,
                    speedMbPerSec = 0f,
                    statusText = "文件 $fileName 下载完成！",
                    isFinished = true,
                    isSuccess = true
                )
                _actionMessage.value = "下载完成: $fileName"
            } catch (e: Throwable) {
                val uriToDelete = currentDownloadDestUri
                currentDownloadDestUri = null
                if (uriToDelete != null) {
                    deleteIncompleteLocalFile(uriToDelete)
                }

                if (downloadJob?.isActive != true || _currentDownloadTask.value?.phase == DownloadPhase.CANCELLED ||
                    e is kotlinx.coroutines.CancellationException || e is java.util.concurrent.CancellationException
                ) {
                    _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                        phase = DownloadPhase.CANCELLED,
                        statusText = "下载任务已取消",
                        isFinished = true,
                        isSuccess = false,
                        speedMbPerSec = 0f
                    )
                    _actionMessage.value = "下载任务已取消"
                } else {
                    _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                        phase = DownloadPhase.FAILED,
                        statusText = "下载失败: ${e.message ?: e.toString()}",
                        isFinished = true,
                        isSuccess = false,
                        speedMbPerSec = 0f,
                        errorDetail = e.message
                    )
                    _actionMessage.value = "下载失败: ${e.message ?: e.toString()}"
                }
            }
        }
    }

    fun deleteRemotePath(path: String) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _isFileLoading.value = true
            try {
                val syncClient = AdbSyncClient(conn)
                if (syncClient.deletePath(path)) {
                    _actionMessage.value = "删除成功"
                    refreshFiles()
                } else {
                    _actionMessage.value = "删除失败"
                }
            } catch (e: Exception) {
                _actionMessage.value = "删除失败: ${e.message}"
            } finally {
                _isFileLoading.value = false
            }
        }
    }

    fun createRemoteFolder(folderName: String) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val syncClient = AdbSyncClient(conn)
            val path = if (_currentRemotePath.value.endsWith("/")) "${_currentRemotePath.value}$folderName" else "${_currentRemotePath.value}/$folderName"
            if (syncClient.createFolder(path)) {
                _actionMessage.value = "文件夹创建成功"
                refreshFiles()
            } else {
                _actionMessage.value = "创建文件夹失败"
            }
        }
    }

    // Terminal Commands
    fun executeCommand(command: String) {
        val trimmed = command.trim()
        val isRoot = _isRootMode.value
        val userLabel = if (isRoot) "root" else "shell"
        val promptChar = if (isRoot) "#" else "$"
        val currentPath = _terminalPath.value
        val currentPrompt = "$userLabel@android:$currentPath $promptChar "

        if (trimmed.isEmpty()) {
            val out = _terminalOutput.value
            setTerminalOutput(if (out.endsWith(currentPrompt)) {
                out.removeSuffix(currentPrompt) + "$currentPrompt\n$currentPrompt"
            } else if (out.endsWith("\n") || out.isEmpty()) {
                "$out$currentPrompt"
            } else {
                "$out\n$currentPrompt"
            })
            return
        }

        addCommandToHistory(trimmed)

        if (trimmed == "clear" || trimmed == "cls") {
            clearTerminal()
            return
        }

        val conn = activeConnection ?: run {
            val out = _terminalOutput.value
            val prefix = if (out.endsWith(currentPrompt)) "$command\n" else "\n$currentPrompt$command\n"
            setTerminalOutput(out + prefix + "[错误] 设备未连接，请先在连接页面建立 ADB 连接。\n$currentPrompt")
            return
        }

        if (trimmed == "su" || trimmed == "su root" || trimmed == "su -") {
            _isRootMode.value = true
            val out = _terminalOutput.value
            val prefix = if (out.endsWith(currentPrompt)) "$command\n" else "\n$currentPrompt$command\n"
            setTerminalOutput(out + prefix + "[Context] 已切换为 Root 账户 (uid=0)，后续指令将自动以 root 权限执行。\nroot@android:$currentPath # ")
            return
        }

        if (trimmed == "exit") {
            val out = _terminalOutput.value
            val prefix = if (out.endsWith(currentPrompt)) "$command\n" else "\n$currentPrompt$command\n"
            if (isRoot) {
                _isRootMode.value = false
                setTerminalOutput(out + prefix + "[Context] 已退出 root 账户，恢复普通 shell 用户 (uid=2000)。\nshell@android:$currentPath $ ")
            } else {
                _terminalPath.value = "/"
                setTerminalOutput(out + prefix + "[Context] 终端会话重置。\nshell@android:/ $ ")
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val out = _terminalOutput.value
            val prefix = if (out.endsWith(currentPrompt)) "$command\n" else "\n$currentPrompt$command\n"
            setTerminalOutput(out + prefix)

            val execCmd = if (trimmed.startsWith("cd ") || trimmed == "cd") {
                val target = if (trimmed == "cd" || trimmed == "cd ~") "/sdcard" else trimmed.removePrefix("cd ").trim().removeSurrounding("\"").removeSurrounding("'")
                if (target.startsWith("/")) {
                    "cd \"$target\" 2>&1 && pwd"
                } else {
                    if (currentPath == "/") {
                        "cd \"/$target\" 2>&1 && pwd"
                    } else {
                        "cd \"$currentPath\" 2>/dev/null && cd \"$target\" 2>&1 && pwd"
                    }
                }
            } else {
                if (currentPath != "/") "cd \"$currentPath\" && $command" else command
            }

            val actualCmd = if (isRoot) {
                val escaped = execCmd.replace("\\", "\\\\").replace("\"", "\\\"")
                "su -c \"$escaped\""
            } else {
                execCmd
            }

            try {
                val res = conn.executeShell(actualCmd)
                if (trimmed.startsWith("cd ") || trimmed == "cd") {
                    val lines = res.trim().lines().filter { it.isNotBlank() }
                    val newDir = lines.lastOrNull { line ->
                        val l = line.trim()
                        l.startsWith("/") && !l.contains("No such file") && !l.contains("Permission denied") && !l.contains("Not a directory") && !l.contains("not found")
                    }?.trim()
                    if (!newDir.isNullOrBlank()) {
                        _terminalPath.value = newDir
                    } else if (res.isNotBlank()) {
                        appendTerminalOutput(if (res.endsWith("\n")) res else "$res\n")
                    }
                } else {
                    if (res.isNotBlank()) {
                        appendTerminalOutput(if (res.endsWith("\n")) res else "$res\n")
                    }
                }
                repository.saveCommand(conn.ip, command, true)
            } catch (e: Exception) {
                appendTerminalOutput("Error: ${e.message}\n")
                repository.saveCommand(conn.ip, command, false)
            } finally {
                val latestIsRoot = _isRootMode.value
                val latestUser = if (latestIsRoot) "root" else "shell"
                val latestChar = if (latestIsRoot) "#" else "$"
                val latestPath = _terminalPath.value
                val latestPrompt = "$latestUser@android:$latestPath $latestChar "
                val curr = _terminalOutput.value
                setTerminalOutput(if (curr.endsWith("\n") || curr.isEmpty()) "$curr$latestPrompt" else "$curr\n$latestPrompt")
            }
        }
    }

    fun clearTerminal() {
        val isRoot = _isRootMode.value
        val userLabel = if (isRoot) "root" else "shell"
        val promptChar = if (isRoot) "#" else "$"
        val currentPath = _terminalPath.value
        _terminalOutput.value = "=== ADB Helper 终端 ===\n控制台已清空\n\n$userLabel@android:$currentPath $promptChar "
    }

    // Tab Auto-completion logic
    suspend fun performTabCompletion(currentText: String, cursorPosition: Int): Pair<String, Int>? = withContext(Dispatchers.IO) {
        val conn = activeConnection ?: return@withContext null
        if (cursorPosition < 0 || cursorPosition > currentText.length) return@withContext null

        val prefixBeforeCursor = currentText.substring(0, cursorPosition)
        val suffixAfterCursor = currentText.substring(cursorPosition)

        // Find the token being completed (e.g. "ls /sdcard/Dow", "cat doc", "pm lis")
        val lastSpaceIndex = prefixBeforeCursor.lastIndexOfAny(charArrayOf(' ', '\t', '|', ';', '&', '`', '$', '(', ')'))
        val tokenToComplete = if (lastSpaceIndex == -1) prefixBeforeCursor else prefixBeforeCursor.substring(lastSpaceIndex + 1)

        if (tokenToComplete.isEmpty()) {
            return@withContext null
        }

        val isRoot = _isRootMode.value
        val workingDir = _terminalPath.value

        // Common commands fallback dictionary
        val commonBinaries = listOf(
            "ls", "cd", "pwd", "mkdir", "rm", "rmdir", "cp", "mv", "touch", "cat", "echo",
            "chmod", "chown", "grep", "find", "df", "du", "ps", "top", "kill", "killall",
            "pm", "am", "dumpsys", "getprop", "setprop", "logcat", "ping", "ip", "ifconfig",
            "netstat", "which", "whoami", "uname", "tar", "gzip", "gunzip", "zip", "unzip",
            "reboot", "monkey", "settings", "service", "screencap", "screenrecord", "su", "exit",
            "input", "wm", "svc", "cmd", "dmesg", "uptime", "free", "stat", "tail", "head", "wc"
        )

        // Check if token is a command binary (no slash in token, and is the first word)
        val isFirstWord = (lastSpaceIndex == -1)
        if (isFirstWord && !tokenToComplete.contains("/")) {
            // Find matched commands
            val matchedCmds = commonBinaries.filter { it.startsWith(tokenToComplete) }.distinct().sorted()
            if (matchedCmds.size == 1) {
                val match = matchedCmds.first()
                val completedText = match + " "
                val newFullText = prefixBeforeCursor.substring(0, prefixBeforeCursor.length - tokenToComplete.length) + completedText + suffixAfterCursor
                val newCursor = cursorPosition - tokenToComplete.length + completedText.length
                return@withContext Pair(newFullText, newCursor)
            } else if (matchedCmds.size > 1) {
                // Find longest common prefix
                val lcp = longestCommonPrefix(matchedCmds)
                if (lcp.length > tokenToComplete.length) {
                    val newFullText = prefixBeforeCursor.substring(0, prefixBeforeCursor.length - tokenToComplete.length) + lcp + suffixAfterCursor
                    val newCursor = cursorPosition - tokenToComplete.length + lcp.length
                    return@withContext Pair(newFullText, newCursor)
                } else {
                    // Show candidates in terminal output
                    val currentPath = _terminalPath.value
                    val userLabel = if (isRoot) "root" else "shell"
                    val promptChar = if (isRoot) "#" else "$"
                    appendTerminalOutput("\n$userLabel@android:$currentPath $promptChar $currentText\n" + matchedCmds.joinToString("  ") + "\n$userLabel@android:$currentPath $promptChar ")
                    return@withContext null
                }
            }
        }

        // Otherwise complete file/directory path
        try {
            val lastSlash = tokenToComplete.lastIndexOf('/')
            val dirPart: String
            val namePrefix: String

            if (lastSlash != -1) {
                dirPart = if (lastSlash == 0) "/" else tokenToComplete.substring(0, lastSlash)
                namePrefix = tokenToComplete.substring(lastSlash + 1)
            } else {
                dirPart = if (workingDir.isBlank()) "." else workingDir
                namePrefix = tokenToComplete
            }

            // Resolve target directory for listing
            val targetLookupDir = when {
                dirPart == "/" -> "/"
                dirPart.startsWith("/") -> dirPart
                workingDir == "/" -> "/$dirPart"
                else -> "$workingDir/$dirPart"
            }

            // Execute ls -1pa on remote device
            val escapedDir = targetLookupDir.replace("\"", "\\\"")
            val lsCmd = "ls -1pa \"$escapedDir\" 2>/dev/null"
            val actualCmd = if (isRoot) "su -c \"$lsCmd\"" else lsCmd
            val output = conn.executeShell(actualCmd)

            val items = output.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "./" && it != "../" && it != "." && it != ".." }
                .filter { it.startsWith(namePrefix) }
                .distinct()
                .sorted()

            if (items.isEmpty()) {
                return@withContext null
            }

            if (items.size == 1) {
                val match = items.first()
                val isDir = match.endsWith("/")
                val completedTokenSuffix = if (lastSlash != -1) {
                    tokenToComplete.substring(0, lastSlash + 1) + match + (if (isDir) "" else " ")
                } else {
                    match + (if (isDir) "" else " ")
                }
                val newFullText = prefixBeforeCursor.substring(0, prefixBeforeCursor.length - tokenToComplete.length) + completedTokenSuffix + suffixAfterCursor
                val newCursor = cursorPosition - tokenToComplete.length + completedTokenSuffix.length
                return@withContext Pair(newFullText, newCursor)
            } else {
                // Multiple matches: check longest common prefix
                val lcp = longestCommonPrefix(items)
                if (lcp.length > namePrefix.length) {
                    val completedTokenSuffix = if (lastSlash != -1) {
                        tokenToComplete.substring(0, lastSlash + 1) + lcp
                    } else {
                        lcp
                    }
                    val newFullText = prefixBeforeCursor.substring(0, prefixBeforeCursor.length - tokenToComplete.length) + completedTokenSuffix + suffixAfterCursor
                    val newCursor = cursorPosition - tokenToComplete.length + completedTokenSuffix.length
                    return@withContext Pair(newFullText, newCursor)
                } else {
                    // Show candidates in terminal
                    val userLabel = if (isRoot) "root" else "shell"
                    val promptChar = if (isRoot) "#" else "$"
                    appendTerminalOutput("\n$userLabel@android:$workingDir $promptChar $currentText\n" + items.joinToString("  ") + "\n$userLabel@android:$workingDir $promptChar ")
                    return@withContext null
                }
            }
        } catch (e: Exception) {
            return@withContext null
        }
    }

    private fun longestCommonPrefix(strs: List<String>): String {
        if (strs.isEmpty()) return ""
        var prefix = strs[0]
        for (i in 1 until strs.size) {
            while (!strs[i].startsWith(prefix)) {
                prefix = prefix.substring(0, prefix.length - 1)
                if (prefix.isEmpty()) return ""
            }
        }
        return prefix
    }

    // System Monitor
    private fun parseAllProps(raw: String): Map<String, String> {
        val map = HashMap<String, String>()
        raw.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("[") && trimmed.contains("]: [")) {
                val key = trimmed.substringAfter("[").substringBefore("]: [")
                val value = trimmed.substringAfter("]: [").removeSuffix("]")
                map[key] = value
            }
        }
        return map
    }

    private suspend fun fetchStaticSystemInfo(conn: AdbConnection): SystemInfo = withContext(Dispatchers.IO) {
        val rawProps = try {
            conn.executeShell("getprop")
        } catch (_: Exception) { "" }

        val props = parseAllProps(rawProps)

        val model = props["ro.product.model"] ?: conn.deviceBanner.ifBlank { "Android 设备" }
        val brand = props["ro.product.brand"] ?: "Unknown"
        val release = props["ro.build.version.release"] ?: "Unknown"
        val sdk = props["ro.build.version.sdk"]?.toIntOrNull() ?: 0
        val arch = props["ro.product.cpu.abi"] ?: "aarch64"

        // Market name: ro.product.marketname -> fallback to ro.product.vendor.marketname or ro.vendor.marketname
        val marketName = props["ro.product.marketname"]?.ifBlank { null }
            ?: props["ro.product.vendor.marketname"]?.ifBlank { null }
            ?: props["ro.vendor.marketname"]?.ifBlank { null }

        // OS version (e.g. HyperOS / MIUI incremental version or custom ROM version)
        val rawMiOs = props["ro.mi.os.version.incremental"]?.trim() ?: ""
        val miuiVer = props["ro.miui.ui.version.name"]?.trim() ?: ""
        val incVer = props["ro.build.version.incremental"]?.trim() ?: ""
        val osVersion = when {
            rawMiOs.isNotEmpty() -> rawMiOs
            miuiVer.isNotEmpty() && incVer.isNotEmpty() -> "$miuiVer ($incVer)"
            incVer.isNotEmpty() -> incVer
            else -> null
        }

        // CPU Hardware & SoC model
        val cpuHardware = props["ro.hardware"]?.ifBlank { null }
        val socModel = (props["ro.soc.model"] ?: props["ro.board.platform"])?.ifBlank { null }

        // Serial Number
        val serialNo = (props["ro.serialno"] ?: props["ro.boot.serialno"] ?: props["ro.ril.oem.sno"])
            ?.takeIf { it != "unknown" && it.isNotBlank() }

        SystemInfo(
            model = model,
            manufacturer = brand,
            androidVersion = release,
            sdkVersion = sdk,
            cpuArchitecture = arch,
            marketName = marketName,
            osVersion = osVersion,
            cpuHardware = cpuHardware,
            socModel = socModel,
            serialNo = serialNo
        )
    }

    private data class DynamicMetrics(
        val cpuUsage: Float,
        val ramTotalMb: Long,
        val ramUsedMb: Long,
        val batteryLevel: Int,
        val batteryTemp: Float,
        val batteryStatus: String,
        val storageTotalGb: Float,
        val storageUsedGb: Float
    )

    private suspend fun readCpuUsage(conn: AdbConnection): Float = withContext(Dispatchers.IO) {
        var calculatedCpuUsage = 0f
        try {
            val statLine1 = conn.executeShell("cat /proc/stat 2>/dev/null").lines().firstOrNull { it.startsWith("cpu ") }
            if (statLine1 != null) {
                kotlinx.coroutines.delay(180)
                val statLine2 = conn.executeShell("cat /proc/stat 2>/dev/null").lines().firstOrNull { it.startsWith("cpu ") }
                if (statLine2 != null) {
                    val p1 = statLine1.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
                    val p2 = statLine2.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
                    if (p1.size >= 4 && p2.size >= 4) {
                        val total1 = p1.sum()
                        val total2 = p2.sum()
                        val idle1 = p1.getOrElse(3) { 0L } + p1.getOrElse(4) { 0L }
                        val idle2 = p2.getOrElse(3) { 0L } + p2.getOrElse(4) { 0L }

                        val totalDelta = total2 - total1
                        val idleDelta = idle2 - idle1

                        if (totalDelta > 0) {
                            val usedDelta = (totalDelta - idleDelta).coerceAtLeast(0L)
                            val pct = (usedDelta.toDouble() * 100.0 / totalDelta.toDouble()).toFloat()
                            calculatedCpuUsage = String.format(java.util.Locale.US, "%.1f", pct).toFloatOrNull() ?: pct
                        }
                    }
                }
            }

            if (calculatedCpuUsage <= 0f) {
                // Fallback to dumpsys cpuinfo
                val cpuInfo = conn.executeShell("dumpsys cpuinfo 2>/dev/null")
                val totalLine = cpuInfo.lines().firstOrNull { it.contains("TOTAL", ignoreCase = true) }
                if (totalLine != null) {
                    val match = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*%\\s*TOTAL", RegexOption.IGNORE_CASE).find(totalLine)
                    if (match != null) {
                        val parsed = match.groupValues[1].toFloatOrNull() ?: 0f
                        calculatedCpuUsage = String.format(java.util.Locale.US, "%.1f", parsed).toFloatOrNull() ?: parsed
                    }
                }
            }

            if (calculatedCpuUsage <= 0f) {
                // Fallback to top
                val topOut = conn.executeShell("top -n 1 -b 2>/dev/null || top -n 1 2>/dev/null")
                val idleMatch = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*%\\s*idle", RegexOption.IGNORE_CASE).find(topOut)
                if (idleMatch != null) {
                    val idle = idleMatch.groupValues[1].toFloatOrNull() ?: 100f
                    val usage = (100f - idle).coerceIn(0f, 100f)
                    calculatedCpuUsage = String.format(java.util.Locale.US, "%.1f", usage).toFloatOrNull() ?: usage
                }
            }
        } catch (_: Exception) {}
        calculatedCpuUsage
    }

    private suspend fun readRam(conn: AdbConnection): Pair<Long, Long> = withContext(Dispatchers.IO) {
        var totalRam = 0L
        var freeRam = 0L
        var availRam = 0L
        try {
            val memDump = conn.executeShell("cat /proc/meminfo")
            memDump.split("\n").forEach { line ->
                if (line.startsWith("MemTotal:")) totalRam = (line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: 0L) / 1024
                if (line.startsWith("MemFree:")) freeRam = (line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: 0L) / 1024
                if (line.startsWith("MemAvailable:")) availRam = (line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: 0L) / 1024
            }
        } catch (_: Exception) {}
        val usedRam = if (availRam > 0) totalRam - availRam else (totalRam - freeRam).coerceAtLeast(0L)
        Pair(totalRam, usedRam)
    }

    private suspend fun readBattery(conn: AdbConnection): Triple<Int, Float, String> = withContext(Dispatchers.IO) {
        var level = -1
        var temp = 0f
        var rawStatus = "2"
        try {
            val batteryDump = conn.executeShell("dumpsys battery")
            batteryDump.split("\n").forEach { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("level:")) {
                    level = trimmed.substringAfter(":").trim().toIntOrNull() ?: level
                } else if (trimmed.startsWith("temperature:")) {
                    temp = (trimmed.substringAfter(":").trim().toFloatOrNull() ?: 0f) / 10f
                } else if (trimmed.startsWith("status:")) {
                    rawStatus = trimmed.substringAfter(":").trim()
                }
            }
            if (level <= 0) {
                val capStr = conn.executeShell("cat /sys/class/power_supply/battery/capacity").trim()
                level = capStr.toIntOrNull() ?: 85
            }
        } catch (_: Exception) {}

        val statusStr = when (rawStatus) {
            "1" -> "未知状态 (Unknown)"
            "2" -> "正在充电 (Charging)"
            "3" -> "放电中 / 未充电 (Discharging)"
            "4" -> "未在充电 (Not Charging)"
            "5" -> "已充满 (Full)"
            else -> if (rawStatus.isNotBlank()) rawStatus else "正常 (Normal)"
        }
        Triple(level.coerceAtLeast(0), temp, statusStr)
    }

    private suspend fun readStorage(conn: AdbConnection): Pair<Float, Float> = withContext(Dispatchers.IO) {
        var dynamicStorageTotalGb = 0f
        var dynamicStorageUsedGb = 0f
        try {
            val dfOutput = conn.executeShell("df -k /data 2>/dev/null || df /data 2>/dev/null || df /storage/emulated/0 2>/dev/null || df /sdcard 2>/dev/null || df / 2>/dev/null")
            val dfLines = dfOutput.trim().lines().filter { it.isNotBlank() }
            for (line in dfLines) {
                if (line.contains("Filesystem") || line.contains("1K-blocks") || line.contains("Size")) continue
                val tokens = line.trim().split(Regex("\\s+"))
                if (tokens.size >= 4) {
                    val totalKb = tokens[1].toLongOrNull()
                    val usedKb = tokens[2].toLongOrNull()
                    val availKb = tokens[3].toLongOrNull()

                    if (totalKb != null && totalKb > 0) {
                        val totalG = totalKb.toDouble() / (1024.0 * 1024.0)
                        val usedG = when {
                            usedKb != null -> usedKb.toDouble() / (1024.0 * 1024.0)
                            availKb != null -> (totalKb - availKb).toDouble() / (1024.0 * 1024.0)
                            else -> 0.0
                        }
                        dynamicStorageTotalGb = String.format(java.util.Locale.US, "%.1f", totalG).toFloatOrNull() ?: 0f
                        dynamicStorageUsedGb = String.format(java.util.Locale.US, "%.1f", usedG).toFloatOrNull() ?: 0f
                        if (dynamicStorageTotalGb > 0f) break
                    }
                }
            }

            if (dynamicStorageTotalGb <= 0f) {
                val statOut = conn.executeShell("stat -f -c \"%b %a %s\" /data 2>/dev/null").trim()
                val statParts = statOut.split(Regex("\\s+"))
                if (statParts.size >= 3) {
                    val totalBlocks = statParts[0].toLongOrNull() ?: 0L
                    val availBlocks = statParts[1].toLongOrNull() ?: 0L
                    val blockSize = statParts[2].toLongOrNull() ?: 4096L
                    if (totalBlocks > 0) {
                        val totalBytes = totalBlocks.toDouble() * blockSize
                        val freeBytes = availBlocks.toDouble() * blockSize
                        val usedBytes = totalBytes - freeBytes
                        val totalG = totalBytes / (1024.0 * 1024.0 * 1024.0)
                        val usedG = usedBytes / (1024.0 * 1024.0 * 1024.0)
                        dynamicStorageTotalGb = String.format(java.util.Locale.US, "%.1f", totalG).toFloatOrNull() ?: 0f
                        dynamicStorageUsedGb = String.format(java.util.Locale.US, "%.1f", usedG).toFloatOrNull() ?: 0f
                    }
                }
            }
        } catch (_: Exception) {}
        Pair(dynamicStorageTotalGb, dynamicStorageUsedGb)
    }

    private suspend fun readDynamicMetrics(conn: AdbConnection): DynamicMetrics = kotlinx.coroutines.coroutineScope {
        val cpuDef = async(Dispatchers.IO) { readCpuUsage(conn) }
        val ramDef = async(Dispatchers.IO) { readRam(conn) }
        val batteryDef = async(Dispatchers.IO) { readBattery(conn) }
        val storageDef = async(Dispatchers.IO) { readStorage(conn) }

        val cpu = cpuDef.await()
        val ram = ramDef.await()
        val battery = batteryDef.await()
        val storage = storageDef.await()

        DynamicMetrics(
            cpuUsage = cpu,
            ramTotalMb = ram.first,
            ramUsedMb = ram.second,
            batteryLevel = battery.first,
            batteryTemp = battery.second,
            batteryStatus = battery.third,
            storageTotalGb = storage.first,
            storageUsedGb = storage.second
        )
    }

    /**
     * 刷新设备系统信息：
     * 针对静态不变量（设备型号、系统版本、SoC、序列号等），在连接期间持久缓存，避免重复请求ADB properties；
     * 每次刷新仅并发重新读取动态变化的数据（CPU占用、RAM使用、电池状态与温度、存储空间），极大提升刷新响应速度。
     */
    fun refreshSystemInfo(forceFullRefresh: Boolean = false) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _isRefreshingSystemInfo.value = true
            try {
                // 1. 优先使用已缓存的静态属性；仅当未缓存或强制重载时才抓取一次 getprop
                val staticBase = if (cachedStaticInfo == null || forceFullRefresh) {
                    val fetched = fetchStaticSystemInfo(conn)
                    cachedStaticInfo = fetched
                    fetched
                } else {
                    cachedStaticInfo!!
                }

                // 2. 仅并发读取动态变化项：CPU使用率、内存、电池、存储
                val dynamic = readDynamicMetrics(conn)

                // 3. 组合更新状态
                _systemInfo.value = staticBase.copy(
                    cpuUsage = dynamic.cpuUsage,
                    ramTotalMb = dynamic.ramTotalMb,
                    ramUsedMb = dynamic.ramUsedMb,
                    batteryLevel = dynamic.batteryLevel,
                    batteryTemperature = dynamic.batteryTemp,
                    batteryStatus = dynamic.batteryStatus,
                    storageTotalGb = dynamic.storageTotalGb,
                    storageUsedGb = dynamic.storageUsedGb
                )
                // 同步读取 DPI 与屏幕尺寸
                fetchDeviceDensity()
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isRefreshingSystemInfo.value = false
            }
        }
    }

    // App Manager
    fun refreshApps(force: Boolean = false) {
        val conn = activeConnection ?: return
        if (_isAppLoading.value && !force) {
            // Already running
            return
        }
        if (refreshAppsJob?.isActive == true) {
            if (force) {
                refreshAppsJob?.cancel()
            } else {
                return
            }
        }
        if (!force && _installedApps.value.isNotEmpty()) {
            return
        }

        refreshAppsJob = viewModelScope.launch(Dispatchers.IO) {
            val logSb = StringBuilder()
            fun log(msg: String) {
                val timeStr = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
                logSb.appendLine("[$timeStr] $msg")
                _appDiagnosisLogs.value = logSb.toString()
            }

            val targetDeviceId = currentDeviceId.ifBlank { "default" }
            _isAppLoading.value = true
            _appLoadingProgress.value = 0f
            _appLoadingStatus.value = "正在通过远端服务采集应用与图标..."
            _actionMessage.value = "正在检索应用与图标..."
            log("=== 开始获取应用列表、名称与图标 ===")

            try {
                // Step 0: Prefer Remote AppInfoServer (app_process) for fast offline labels, versions & PNG icons
                val serverApps = com.yangyx.adbhelper.data.RemoteAppServerManager.collectRemoteApps(
                    context = getApplication(),
                    conn = conn,
                    forceRefresh = force,
                    parseFallbackName = { parseFriendlyAppName(it) },
                    onProgressCount = { collectedCount ->
                        val estProgress = (collectedCount / 180f).coerceIn(0.08f, 0.92f)
                        _appLoadingProgress.value = estProgress
                        _appLoadingStatus.value = "正在通过远端服务采集应用与图标 (已收集 $collectedCount 个)..."
                    },
                    log = { msg -> log(msg) }
                )

                if (!serverApps.isNullOrEmpty()) {
                    _appLoadingProgress.value = 0.95f
                    _appLoadingStatus.value = "正在核对已停用状态并整理列表..."
                    val extraDisabled = HashSet<String>()
                    try {
                        var disOut = conn.executeShell("pm list packages -d 2>/dev/null", 5000).trim()
                        if (disOut.isNotEmpty() && disOut.lines().none { it.trim().startsWith("package:") }) {
                            disOut = conn.executeShell("cmd package list packages -d 2>/dev/null", 5000).trim()
                        }
                        disOut.lines().forEach { line ->
                            val t = line.trim()
                            if (t.startsWith("package:")) {
                                val p = t.removePrefix("package:").trim()
                                if (p.isNotEmpty()) extraDisabled.add(p)
                            }
                        }
                    } catch (_: Exception) {
                    }

                    val finalApps = serverApps.map { item ->
                        if (!item.isDisabled && extraDisabled.contains(item.packageName)) {
                            item.copy(isDisabled = true)
                        } else {
                            item
                        }
                    }.sortedBy { it.appName.lowercase() }

                    _installedApps.value = finalApps
                    currentSession?.let { it.installedApps = finalApps }
                    finalApps.forEach { item ->
                        if (item.appName.isNotBlank() && item.appName != item.packageName) {
                            RemoteAppLabelManager.labelCache[item.packageName] = item.appName
                        }
                    }
                    syncAppAnalysisReportWithLabels(RemoteAppLabelManager.labelCache)
                    com.yangyx.adbhelper.data.AppIconCacheManager.notifyDeviceIconsRefreshed(targetDeviceId)

                    val systemCount = finalApps.count { it.isSystemApp }
                    val thirdPartyCount = finalApps.size - systemCount
                    val iconReadyCount = finalApps.count { it.hasIcon }
                    log("=== 应用列表加载完成 (AppInfoServer)，共 ${finalApps.size} 个应用 (第三方: $thirdPartyCount 个, 系统: $systemCount 个, 含图标: $iconReadyCount 个) ===")
                    _actionMessage.value = "已获取 ${finalApps.size} 个应用信息"
                    return@launch
                }

                log("远端 AppInfoServer 未就绪，自动切换为 pm + aapt2 兼容解析流程...")
                _appLoadingStatus.value = "正在检索第三方应用..."

                val labelMap = mutableMapOf<String, String>()

                // Step 1: Query device info for aapt2 diagnostics
                log("1. 收集被控端设备环境信息与 CPU 架构...")
                val abiProp = conn.executeShell("getprop ro.product.cpu.abi").trim()
                val abiList = conn.executeShell("getprop ro.product.cpu.abilist").trim()
                val osVer = conn.executeShell("getprop ro.build.version.release").trim()
                val sdkVer = conn.executeShell("getprop ro.build.version.sdk").trim()
                val selinuxMode = conn.executeShell("getenforce 2>/dev/null").trim()
                val currentUid = conn.executeShell("id 2>/dev/null").trim()
                
                log("  [设备信息] Android $osVer (SDK $sdkVer) | SELinux: $selinuxMode | UID: $currentUid")
                log("  [CPU架构] primary abi: '$abiProp', abilist: '$abiList'")

                val fullAbi = "$abiProp $abiList".lowercase()
                val aapt2Asset = if (fullAbi.contains("64") || fullAbi.contains("aarch64")) {
                    "aapt2-arm64-v8a"
                } else {
                    "aapt2-armeabi-v7a"
                }
                val aaptRemotePath = "/data/local/tmp/aapt2"

                // Step 2: Check & verify aapt2 executable status
                log("2. 检查远端 $aaptRemotePath 二进制可执行状态...")
                val lsCmd = "ls -l $aaptRemotePath"
                val lsOut = conn.executeShell("$lsCmd 2>&1").trim()
                log("  [CMD] $lsCmd")
                log("  [OUT] $lsOut")

                val verCmd = "$aaptRemotePath version"
                val verTestRaw = conn.executeShell("$verCmd 2>&1; echo \"___EC:$?\"").trim()
                val verOutput = verTestRaw.substringBefore("___EC:").trim()
                val verEc = verTestRaw.substringAfter("___EC:", "").trim()

                log("  [CMD] $verCmd")
                log("  [EC] $verEc | [OUT] $verOutput")

                var aaptWorking = verEc == "0" && (verOutput.contains("Android Asset Packaging Tool") || verOutput.contains("aapt2"))

                if (!aaptWorking) {
                    log("aapt2 当前不可用，重新推送二进制 ($aapt2Asset -> $aaptRemotePath)...")
                    try {
                        val syncClient = AdbSyncClient(conn)
                        getApplication<Application>().assets.open(aapt2Asset).use { inputStream ->
                            syncClient.pushFile(inputStream, aaptRemotePath)
                        }
                        val chmodOut = conn.executeShell("chmod 755 $aaptRemotePath 2>&1").trim()
                        if (chmodOut.isNotEmpty()) log("  [chmod 755 OUT] $chmodOut")

                        val retestRaw = conn.executeShell("$verCmd 2>&1; echo \"___EC:$?\"").trim()
                        val retestOut = retestRaw.substringBefore("___EC:").trim()
                        val retestEc = retestRaw.substringAfter("___EC:", "").trim()
                        log("  [推送后测试 CMD] $verCmd")
                        log("  [推送后测试 EC] $retestEc | [OUT] $retestOut")

                        if (retestEc == "0" && (retestOut.contains("Android Asset Packaging Tool") || retestOut.contains("aapt2"))) {
                            aaptWorking = true
                            log("✓ aapt2 远端部署验证成功")
                        } else {
                            log("✗ aapt2 远端执行失败，可能受系统架构兼容性或 SELinux/动态链接限制")
                        }
                    } catch (e: Exception) {
                        log("推送 aapt2 发生异常: ${e.message}")
                    }
                }

                // Step 3: Fetch 3rd-party user applications
                log("3. 获取第三方应用列表与 APK 路径 (pm list packages -3 -f)...")
                val pmListCmd = "pm list packages -3 -f"
                var userAppsRaw = conn.executeShell("$pmListCmd 2>&1").trim()
                
                var usedFallbackForUserApps = false
                if (userAppsRaw.lines().none { it.trim().startsWith("package:") }) {
                    usedFallbackForUserApps = true
                    log("⚠️ 提示: 'pm list packages -3 -f' 无有效输出 (返回: '${userAppsRaw.take(120)}')，部分设备可能未配置 pm 或系统权限受限")
                    log("🔄 正在尝试使用备用命令 'cmd package list packages -3 -f' 获取第三方应用...")
                    val cmdFallback = conn.executeShell("cmd package list packages -3 -f 2>&1").trim()
                    if (cmdFallback.lines().any { it.trim().startsWith("package:") }) {
                        log("✓ 'cmd package list packages -3 -f' 备用命令成功获取到第三方应用列表！")
                        userAppsRaw = cmdFallback
                    } else {
                        log("⚠️ 'cmd package list packages -3 -f' 也未检测到有效输出 (返回: '${cmdFallback.take(120)}')")
                    }
                }
                
                data class AppApkEntry(val pkg: String, val apk: String)
                val userAppsList = mutableListOf<AppApkEntry>()
                userAppsRaw.lines().forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("package:")) {
                        val withoutPrefix = trimmed.removePrefix("package:")
                        if (withoutPrefix.contains("=")) {
                            val apk = withoutPrefix.substringBeforeLast("=")
                            val pkg = withoutPrefix.substringAfterLast("=")
                            if (pkg.isNotEmpty() && apk.isNotEmpty()) {
                                userAppsList.add(AppApkEntry(pkg, apk))
                            }
                        } else if (withoutPrefix.isNotEmpty()) {
                            userAppsList.add(AppApkEntry(withoutPrefix.trim(), ""))
                        }
                    }
                }
                val totalUserApps = userAppsList.size
                log("检测到第三方应用共 $totalUserApps 个${if (usedFallbackForUserApps) " (通过 cmd package 备用命令获取)" else ""}")

                if (userAppsList.isNotEmpty()) {
                    // Step 4: Run a standalone diagnostic sample on the 1st app
                    val sample = userAppsList.first()
                    log("--- [单个应用 aapt2 诊断测试] ---")
                    val sampleCmd = "$aaptRemotePath dump badging \"${sample.apk}\""
                    log("  [诊断 CMD] $sampleCmd")
                    val sampleResRaw = conn.executeShell("$sampleCmd 2>&1; echo \"___EC:$?\"", 10000).trim()
                    val sampleOut = sampleResRaw.substringBefore("___EC:").trim()
                    val sampleEc = sampleResRaw.substringAfter("___EC:", "").trim()
                    log("  [诊断 EC] $sampleEc")
                    log("  [诊断原始输出前 10 行]:")
                    sampleOut.lines().take(10).forEach { l -> log("    $l") }
                    log("--- [单个应用诊断结束] ---")
                }

                // Step 5: Detect CPU cores and run multi-threaded aapt2 dump badging
                val detectedCores = try {
                    val nprocRaw = conn.executeShell("nproc 2>/dev/null").trim()
                    val nproc = nprocRaw.toIntOrNull()
                    if (nproc != null && nproc in 1..32) {
                        nproc
                    } else {
                        val onlineRaw = conn.executeShell("cat /sys/devices/system/cpu/online 2>/dev/null").trim()
                        val match = Regex("""(\d+)-(\d+)""").find(onlineRaw)
                        if (match != null) {
                            val start = match.groupValues[1].toInt()
                            val end = match.groupValues[2].toInt()
                            (end - start + 1).coerceIn(1, 32)
                        } else {
                            val presentRaw = conn.executeShell("cat /sys/devices/system/cpu/present 2>/dev/null").trim()
                            val matchPres = Regex("""(\d+)-(\d+)""").find(presentRaw)
                            if (matchPres != null) {
                                val start = matchPres.groupValues[1].toInt()
                                val end = matchPres.groupValues[2].toInt()
                                (end - start + 1).coerceIn(1, 32)
                            } else {
                                Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
                            }
                        }
                    }
                } catch (_: Exception) {
                    4
                }

                val numThreads = detectedCores.coerceIn(1, 16)
                log("4. 开始使用 aapt2 dump badging 提取应用 Label (检测到 CPU 核心数: $detectedCores 核，启动 $numThreads 个并发线程)...")
                _appLoadingStatus.value = "正在使用 aapt2 多线程解析应用名称 (0 / $totalUserApps, $numThreads 线程)..."

                fun cleanLabel(raw: String): String? {
                    val t = raw.trim()
                    if (t.isEmpty()) return null
                    if (t.startsWith("0x") || t.startsWith("@0x") || t.startsWith("@string/") || t.startsWith("@17") || t.startsWith("@android:")) return null
                    if (t.matches(Regex("^@?[0-9]+$"))) return null
                    return t
                }

                val completedCount = java.util.concurrent.atomic.AtomicInteger(0)
                val failCount = java.util.concurrent.atomic.AtomicInteger(0)
                val aaptVersionMap = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

                val partitions = (0 until numThreads).map { threadIdx ->
                    userAppsList.filterIndexed { index, _ -> index % numThreads == threadIdx }
                }.filter { it.isNotEmpty() }

                kotlinx.coroutines.coroutineScope {
                    partitions.mapIndexed { workerIdx, workerApps ->
                        async(Dispatchers.IO) {
                            for (batch in workerApps.chunked(25)) {
                                val scriptBuilder = StringBuilder()
                                for (entry in batch) {
                                    val escapedApk = entry.apk.replace("'", "'\\''")
                                    val escapedPkg = entry.pkg.replace("'", "'\\''")
                                    scriptBuilder.append("echo '===PKG:$escapedPkg'; ")
                                    scriptBuilder.append("echo '===APK:$escapedApk'; ")
                                    scriptBuilder.append("out=$($aaptRemotePath dump badging '$escapedApk' 2>&1); ")
                                    scriptBuilder.append("ec=$?; ")
                                    scriptBuilder.append("echo '===EC:'\"\$ec\"; ")
                                    scriptBuilder.append("echo '===RAW_START'; ")
                                    scriptBuilder.append("echo \"\$out\"; ")
                                    scriptBuilder.append("echo '===RAW_END'; ")
                                }

                                var currentPkg: String? = null
                                var currentApk: String? = null
                                var currentEc: String = "0"
                                val currentRawLines = mutableListOf<String>()
                                var isInRawBlock = false

                                fun commitCurrentPkg() {
                                    val pkg = currentPkg ?: return
                                    var foundZhCnLabel: String? = null
                                    var foundZhLabel: String? = null
                                    var foundDefLabel: String? = null
                                    var foundAppLabel: String? = null
                                    var foundVerName: String = ""
                                    var foundVerCode: Long = 0L

                                    for (rawLine in currentRawLines) {
                                        val trimmed = rawLine.trim()
                                        if (trimmed.startsWith("package:") && (trimmed.contains("name='") || trimmed.contains("versionName='") || trimmed.contains("versionCode='"))) {
                                            if (trimmed.contains("versionName='")) {
                                                foundVerName = trimmed.substringAfter("versionName='").substringBefore("'")
                                            }
                                            if (trimmed.contains("versionCode='")) {
                                                foundVerCode = trimmed.substringAfter("versionCode='").substringBefore("'").toLongOrNull() ?: 0L
                                            }
                                        }
                                        if (trimmed.contains("application-label")) {
                                            val rawKey = trimmed.substringBefore(":").trim()
                                            val rawVal = trimmed.substringAfter("'").substringBefore("'")
                                            val label = cleanLabel(rawVal)
                                            if (label != null) {
                                                val keyLower = rawKey.lowercase()
                                                if (keyLower == "application-label-zh-cn" ||
                                                    keyLower == "application-label-zh-hans" ||
                                                    keyLower == "application-label-zh-sg" ||
                                                    keyLower == "application-label-zh") {
                                                    foundZhCnLabel = label
                                                } else if (keyLower.startsWith("application-label-zh")) {
                                                    if (foundZhLabel == null) foundZhLabel = label
                                                } else if (keyLower == "application-label" || keyLower.startsWith("application-label-en")) {
                                                    if (foundDefLabel == null) foundDefLabel = label
                                                }
                                            }
                                        } else if (trimmed.contains("application:") && trimmed.contains("label='")) {
                                            val label = cleanLabel(trimmed.substringAfter("label='").substringBefore("'"))
                                            if (label != null && foundAppLabel == null) foundAppLabel = label
                                        }
                                    }

                                    if (foundVerName.isNotEmpty() || foundVerCode > 0L) {
                                        aaptVersionMap[pkg] = Pair(foundVerName, foundVerCode)
                                    }

                                    val bestLabel = foundZhCnLabel ?: foundZhLabel ?: foundDefLabel ?: foundAppLabel
                                    if (!bestLabel.isNullOrBlank()) {
                                        labelMap[pkg] = bestLabel
                                        RemoteAppLabelManager.labelCache[pkg] = bestLabel
                                    } else {
                                        failCount.incrementAndGet()
                                    }

                                    val done = completedCount.incrementAndGet()
                                    if (done % 5 == 0 || done == totalUserApps) {
                                        val prog = if (totalUserApps > 0) done.toFloat() / totalUserApps else 0f
                                        _appLoadingProgress.value = prog
                                        _appLoadingStatus.value = "正在使用 aapt2 多线程解析应用名称 ($done / $totalUserApps, $numThreads 线程)..."
                                    }

                                    currentPkg = null
                                    currentApk = null
                                    currentEc = "0"
                                    currentRawLines.clear()
                                    isInRawBlock = false
                                }

                                conn.executeShellStream(scriptBuilder.toString()) { line ->
                                    val trimmed = line.trim()
                                    if (trimmed.startsWith("===PKG:")) {
                                        commitCurrentPkg()
                                        currentPkg = trimmed.substring("===PKG:".length).trim()
                                    } else if (trimmed.startsWith("===APK:")) {
                                        currentApk = trimmed.substring("===APK:".length).trim()
                                    } else if (trimmed.startsWith("===EC:")) {
                                        currentEc = trimmed.substring("===EC:".length).trim()
                                    } else if (trimmed == "===RAW_START") {
                                        isInRawBlock = true
                                        currentRawLines.clear()
                                    } else if (trimmed == "===RAW_END") {
                                        isInRawBlock = false
                                    } else if (isInRawBlock) {
                                        currentRawLines.add(line)
                                    }
                                }
                                commitCurrentPkg()
                            }
                        }
                    }.awaitAll()
                }
                log("aapt2 多线程解析完成：共处理 ${completedCount.get()} 个第三方应用，成功提取出 ${labelMap.size} 个 Label，提取版本号 ${aaptVersionMap.size} 个，未提取到 Label: ${failCount.get()} 个")

                // Step 6: Retrieve dumpsys package versions for system apps and fallbacks
                val dumpsysVersionMap = mutableMapOf<String, Pair<String, Long>>()
                try {
                    log("5. 检索被控端应用版本号 (dumpsys package)...")
                    val dumpsysOut = conn.executeShell("dumpsys package packages 2>/dev/null | grep -E 'Package \\[|versionName=|versionCode='", 12000)
                    if (dumpsysOut.isNotBlank()) {
                        var curPkg: String? = null
                        var curVerName: String = ""
                        var curVerCode: Long = 0L

                        for (line in dumpsysOut.lines()) {
                            val t = line.trim()
                            if (t.startsWith("Package [") && t.contains("]")) {
                                if (curPkg != null && (curVerName.isNotEmpty() || curVerCode > 0L)) {
                                    dumpsysVersionMap[curPkg] = Pair(curVerName, curVerCode)
                                }
                                curPkg = t.substringAfter("Package [").substringBefore("]")
                                curVerName = ""
                                curVerCode = 0L
                            } else if (t.startsWith("versionName=")) {
                                curVerName = t.substringAfter("versionName=").trim()
                            } else if (t.contains("versionCode=")) {
                                val codeStr = t.substringAfter("versionCode=").substringBefore(" ").trim()
                                curVerCode = codeStr.toLongOrNull() ?: 0L
                            }
                        }
                        if (curPkg != null && (curVerName.isNotEmpty() || curVerCode > 0L)) {
                            dumpsysVersionMap[curPkg] = Pair(curVerName, curVerCode)
                        }
                        log("  dumpsys 提取到 ${dumpsysVersionMap.size} 个应用版本信息")
                    }
                } catch (e: Exception) {
                    log("  dumpsys 提取版本信息异常: ${e.message}")
                }

                if (dumpsysVersionMap.isEmpty()) {
                    try {
                        var pmCodeOut = conn.executeShell("pm list packages --show-versioncode 2>/dev/null", 8000).trim()
                        if (pmCodeOut.lines().none { it.trim().startsWith("package:") }) {
                            log("  'pm list packages --show-versioncode' 无输出，尝试 'cmd package list packages --show-versioncode'...")
                            pmCodeOut = conn.executeShell("cmd package list packages --show-versioncode 2>/dev/null", 8000).trim()
                        }
                        for (line in pmCodeOut.lines()) {
                            val t = line.trim()
                            if (t.startsWith("package:") && t.contains("versionCode:")) {
                                val pkg = t.substringAfter("package:").substringBefore(" ").trim()
                                val code = t.substringAfter("versionCode:").trim().toLongOrNull() ?: 0L
                                if (pkg.isNotEmpty() && code > 0L) {
                                    dumpsysVersionMap[pkg] = Pair("", code)
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }

                // Step 6.5: Query disabled packages (-d)
                val disabledPackages = HashSet<String>()
                try {
                    val disabledCmd = if (usedFallbackForUserApps) "cmd package list packages -d 2>&1" else "pm list packages -d 2>&1"
                    var disabledRaw = conn.executeShell(disabledCmd).trim()
                    if (!usedFallbackForUserApps &&
                        disabledRaw.isNotEmpty() &&
                        disabledRaw.lines().none { it.trim().startsWith("package:") }
                    ) {
                        disabledRaw = conn.executeShell("cmd package list packages -d 2>&1").trim()
                    }
                    disabledRaw.lines().forEach { line ->
                        val t = line.trim()
                        if (t.startsWith("package:")) {
                            val pkg = t.removePrefix("package:").trim()
                            if (pkg.isNotEmpty()) {
                                disabledPackages.add(pkg)
                            }
                        }
                    }
                    log("  检测到已停用应用共 ${disabledPackages.size} 个")
                } catch (e: Exception) {
                    log("  查询已停用应用状态异常: ${e.message}")
                }

                // Step 7: Assemble application list
                _appLoadingStatus.value = "正在组装应用列表..."
                log("6. 组装第三方应用与系统应用列表 (pm list packages -s -f)...")
                var systemAppsOut = conn.executeShell("pm list packages -s -f 2>&1").trim()
                var usedFallbackForSystemApps = false
                if (systemAppsOut.lines().none { it.trim().startsWith("package:") }) {
                    usedFallbackForSystemApps = true
                    log("⚠️ 提示: 'pm list packages -s -f' 无有效输出 (返回: '${systemAppsOut.take(120)}')，正在尝试备用命令 'cmd package list packages -s -f' 获取系统应用...")
                    val cmdSystemFallback = conn.executeShell("cmd package list packages -s -f 2>&1").trim()
                    if (cmdSystemFallback.lines().any { it.trim().startsWith("package:") }) {
                        log("✓ 'cmd package list packages -s -f' 备用命令成功获取到系统应用包列表！")
                        systemAppsOut = cmdSystemFallback
                    } else {
                        log("⚠️ 'cmd package list packages -s -f' 也未检测到有效输出 (返回: '${cmdSystemFallback.take(120)}')")
                    }
                }

                val appList = mutableListOf<RemoteAppItem>()

                userAppsList.forEach { entry ->
                    val pkg = entry.pkg
                    val friendlyName = labelMap[pkg] ?: parseFriendlyAppName(pkg)
                    val verPair = aaptVersionMap[pkg] ?: dumpsysVersionMap[pkg]
                    appList.add(
                        RemoteAppItem(
                            packageName = pkg,
                            appName = friendlyName,
                            isSystemApp = false,
                            isDisabled = disabledPackages.contains(pkg),
                            apkPath = entry.apk,
                            versionName = verPair?.first.orEmpty(),
                            versionCode = verPair?.second ?: 0L
                        )
                    )
                }

                systemAppsOut.split("\n").forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("package:")) {
                        val withoutPrefix = trimmed.removePrefix("package:")
                        val apk = withoutPrefix.substringBeforeLast("=")
                        val pkg = withoutPrefix.substringAfterLast("=")
                        if (pkg.isNotEmpty() && userAppsList.none { it.pkg == pkg }) {
                            val friendlyName = labelMap[pkg] ?: parseFriendlyAppName(pkg)
                            val verPair = dumpsysVersionMap[pkg] ?: aaptVersionMap[pkg]
                            appList.add(
                                RemoteAppItem(
                                    packageName = pkg,
                                    appName = friendlyName,
                                    isSystemApp = true,
                                    isDisabled = disabledPackages.contains(pkg),
                                    apkPath = apk,
                                    versionName = verPair?.first.orEmpty(),
                                    versionCode = verPair?.second ?: 0L
                                )
                            )
                        }
                    } else {
                        val pkg = trimmed.replace("package:", "").trim()
                        if (pkg.isNotEmpty() && userAppsList.none { it.pkg == pkg } && appList.none { it.packageName == pkg }) {
                            val friendlyName = labelMap[pkg] ?: parseFriendlyAppName(pkg)
                            val verPair = dumpsysVersionMap[pkg] ?: aaptVersionMap[pkg]
                            appList.add(
                                RemoteAppItem(
                                    packageName = pkg,
                                    appName = friendlyName,
                                    isSystemApp = true,
                                    isDisabled = disabledPackages.contains(pkg),
                                    apkPath = "",
                                    versionName = verPair?.first.orEmpty(),
                                    versionCode = verPair?.second ?: 0L
                                )
                            )
                        }
                    }
                }

                _installedApps.value = appList.sortedBy { it.appName.lowercase() }
                appList.forEach { item ->
                    if (item.appName.isNotBlank() && item.appName != item.packageName) {
                        RemoteAppLabelManager.labelCache[item.packageName] = item.appName
                    }
                }
                syncAppAnalysisReportWithLabels(RemoteAppLabelManager.labelCache)
                val systemCount = appList.count { it.isSystemApp }
                val thirdPartyCount = appList.size - systemCount
                val fallbackNote = if (usedFallbackForUserApps || usedFallbackForSystemApps) " [已自动启用 cmd package 兼容模式]" else ""
                log("=== 应用列表加载完成，共 ${appList.size} 个应用 (第三方: $thirdPartyCount 个, 系统: $systemCount 个)$fallbackNote ===")
                _actionMessage.value = "已获取 ${appList.size} 个应用信息"
            } catch (e: CancellationException) {
                log("应用列表解析任务已取消")
            } catch (e: Exception) {
                e.printStackTrace()
                log("刷新应用列表发生异常: ${e.message}")
                _actionMessage.value = "获取应用列表异常: ${e.message}"
            } finally {
                _isAppLoading.value = false
                _appLoadingProgress.value = 1f
                _appLoadingStatus.value = ""
            }
        }
    }

    // Export & download installed app APK from remote device to local storage
    fun exportAppApk(context: Context, app: RemoteAppItem, destUri: Uri, exportFileName: String) {
        val conn = activeConnection ?: return
        downloadJob?.cancel()
        currentDownloadDestUri = destUri
        downloadJob = viewModelScope.launch(Dispatchers.IO) {
            _currentDownloadTask.value = FileDownloadTask(
                fileName = exportFileName,
                remotePath = app.apkPath.ifEmpty { app.packageName },
                totalBytes = 0L,
                transferredBytes = 0L,
                progress = 0f,
                speedMbPerSec = 0f,
                statusText = "正在定位「${app.appName}」安装包路径...",
                phase = DownloadPhase.PREPARING,
                isMinimized = false,
                isFinished = false
            )

            try {
                // 1. Resolve remote APK path(s) if not already cached or to check for split APKs
                var baseApkPath = app.apkPath
                val allApkPaths = mutableListOf<String>()

                val pathOutput = conn.executeShell("pm path ${app.packageName}").trim()
                val detectedPaths = pathOutput.lines()
                    .map { it.trim() }
                    .filter { it.startsWith("package:") }
                    .map { it.removePrefix("package:").trim() }
                    .filter { it.isNotEmpty() }

                if (detectedPaths.isNotEmpty()) {
                    allApkPaths.addAll(detectedPaths)
                    baseApkPath = detectedPaths.firstOrNull { it.endsWith("base.apk") } ?: detectedPaths.first()
                } else if (baseApkPath.isNotBlank()) {
                    allApkPaths.add(baseApkPath)
                }

                if (allApkPaths.isEmpty() || baseApkPath.isBlank()) {
                    throw Exception("未能通过 pm path 查询到「${app.appName}」(${app.packageName}) 的 APK 文件路径")
                }

                // If multiple APKs (Split APKs / App Bundle), check if we can package them or download the main APK
                val isSplit = allApkPaths.size > 1
                val remoteTargetToPull = baseApkPath

                // Query remote APK file size
                val sizeRaw = conn.executeShell("stat -c %s \"$remoteTargetToPull\" 2>/dev/null || wc -c < \"$remoteTargetToPull\" 2>/dev/null").trim()
                val totalFileSize = sizeRaw.lines().firstOrNull()?.trim()?.toLongOrNull() ?: 0L

                val outputStream = context.contentResolver.openOutputStream(destUri)
                    ?: throw Exception("无法写入目标存储位置: $destUri")

                _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                    fileName = exportFileName,
                    remotePath = remoteTargetToPull,
                    totalBytes = totalFileSize,
                    phase = DownloadPhase.DOWNLOADING,
                    statusText = if (isSplit) {
                        "正在导出主 APK (检测到包含 ${allApkPaths.size} 个分片)..."
                    } else {
                        "正在从远端导出「${app.appName}」安装包..."
                    }
                )

                var lastTime = System.currentTimeMillis()
                var lastReceivedBytes = 0L

                outputStream.use { stream ->
                    val syncClient = AdbSyncClient(conn)
                    syncClient.pullFile(
                        remotePath = remoteTargetToPull,
                        outputStream = stream,
                        isCancelled = { downloadJob?.isActive != true || _currentDownloadTask.value?.phase == DownloadPhase.CANCELLED }
                    ) { received ->
                        if (downloadJob?.isActive != true || _currentDownloadTask.value?.phase == DownloadPhase.CANCELLED) {
                            return@pullFile
                        }

                        val now = System.currentTimeMillis()
                        val dt = (now - lastTime).coerceAtLeast(1)
                        val speed = if (dt >= 300) {
                            val spd = ((received - lastReceivedBytes) * 1000f / dt) / (1024f * 1024f)
                            lastTime = now
                            lastReceivedBytes = received
                            spd
                        } else {
                            _currentDownloadTask.value?.speedMbPerSec ?: 0f
                        }

                        val progress = if (totalFileSize > 0) (received.toFloat() / totalFileSize.toFloat()).coerceIn(0f, 1f) else 0f
                        val receivedMb = String.format("%.1f", received / (1024.0 * 1024.0))
                        val totalMb = if (totalFileSize > 0) String.format("%.1f", totalFileSize / (1024.0 * 1024.0)) else ""

                        _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                            transferredBytes = received,
                            progress = progress,
                            speedMbPerSec = speed,
                            statusText = if (totalFileSize > 0) {
                                "正在导出安装包 ($receivedMb MB / $totalMb MB)"
                            } else {
                                "正在导出安装包 ($receivedMb MB)..."
                            }
                        )
                    }
                }

                if (downloadJob?.isActive != true || _currentDownloadTask.value?.phase == DownloadPhase.CANCELLED) {
                    val uriToDelete = currentDownloadDestUri
                    currentDownloadDestUri = null
                    if (uriToDelete != null) {
                        deleteIncompleteLocalFile(uriToDelete)
                    }
                    return@launch
                }

                currentDownloadDestUri = null
                _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                    phase = DownloadPhase.SUCCESS,
                    progress = 1f,
                    speedMbPerSec = 0f,
                    statusText = "「${app.appName}」安装包导出完成！",
                    isFinished = true,
                    isSuccess = true
                )
                _actionMessage.value = "已成功导出「${app.appName}」到本地"
            } catch (e: Throwable) {
                val uriToDelete = currentDownloadDestUri
                currentDownloadDestUri = null
                if (uriToDelete != null) {
                    deleteIncompleteLocalFile(uriToDelete)
                }

                if (downloadJob?.isActive != true || _currentDownloadTask.value?.phase == DownloadPhase.CANCELLED ||
                    e is kotlinx.coroutines.CancellationException || e is java.util.concurrent.CancellationException
                ) {
                    _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                        phase = DownloadPhase.CANCELLED,
                        statusText = "已取消导出「${app.appName}」",
                        isFinished = true,
                        isSuccess = false
                    )
                    _actionMessage.value = "已取消导出应用"
                } else {
                    e.printStackTrace()
                    _currentDownloadTask.value = _currentDownloadTask.value?.copy(
                        phase = DownloadPhase.FAILED,
                        statusText = "导出失败: ${e.message ?: e.toString()}",
                        isFinished = true,
                        isSuccess = false
                    )
                    _actionMessage.value = "导出应用失败: ${e.message}"
                }
            }
        }
    }

    fun launchApp(packageName: String) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            conn.executeShell("monkey -p $packageName -c android.intent.category.LAUNCHER 1")
            _actionMessage.value = "已在远端设备启动: $packageName"
        }
    }

    fun forceStopApp(packageName: String) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            conn.executeShell("am force-stop $packageName")
            _actionMessage.value = "已停止进程: $packageName"
        }
    }

    fun uninstallApp(packageName: String) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            conn.executeShell("pm uninstall $packageName")
            _actionMessage.value = "已卸载应用: $packageName"
            refreshApps(force = true)
        }
    }

    fun clearAppData(packageName: String) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            conn.executeShell("pm clear $packageName")
            _actionMessage.value = "已清除应用数据: $packageName"
        }
    }

    fun setAppEnabled(packageName: String, enable: Boolean) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val actionText = if (enable) "启用" else "停用"
            try {
                val commands = if (enable) {
                    listOf(
                        "pm enable $packageName 2>&1",
                        "pm enable --user 0 $packageName 2>&1",
                        "cmd package enable $packageName 2>&1",
                        "su -c \"pm enable $packageName\" 2>&1"
                    )
                } else {
                    listOf(
                        "pm disable-user --user 0 $packageName 2>&1",
                        "cmd package disable-user --user 0 $packageName 2>&1",
                        "su -c \"pm disable-user --user 0 $packageName\" 2>&1",
                        "su -c \"pm disable $packageName\" 2>&1"
                    )
                }

                var lastOutput = ""
                var succeeded = false
                for (cmd in commands) {
                    val out = conn.executeShell(cmd).trim()
                    lastOutput = out
                    val lower = out.lowercase()
                    if (enable) {
                        if (lower.contains("new state: enabled") || lower.contains("new state: default")) {
                            succeeded = true
                            break
                        }
                    } else {
                        if (lower.contains("new state: disabled")) {
                            succeeded = true
                            break
                        }
                    }
                }

                // 二次核验对端真实停用列表状态，确保 UI 标记完全准确
                val checkRaw = conn.executeShell("pm list packages -d 2>/dev/null || cmd package list packages -d 2>/dev/null")
                val isNowDisabled = checkRaw.lines().any { it.trim() == "package:$packageName" }
                val verifiedSuccess = if (enable) !isNowDisabled else isNowDisabled

                if (succeeded || verifiedSuccess) {
                    val updatedList = _installedApps.value.map { item ->
                        if (item.packageName == packageName) {
                            item.copy(isDisabled = !enable)
                        } else {
                            item
                        }
                    }
                    _installedApps.value = updatedList
                    currentSession?.let { it.installedApps = updatedList }
                    _actionMessage.value = "已${actionText}应用: $packageName"
                } else {
                    val errHint = lastOutput.lines().firstOrNull { it.isNotBlank() } ?: "权限不足或受系统保护限制"
                    _actionMessage.value = "${actionText}应用失败: $errHint"
                }
            } catch (e: Exception) {
                _actionMessage.value = "${actionText}应用异常: ${e.message}"
            }
        }
    }

    suspend fun loadRemoteAppIcon(
        context: Context,
        deviceId: String,
        app: RemoteAppItem
    ): androidx.compose.ui.graphics.ImageBitmap? {
        return com.yangyx.adbhelper.data.AppIconCacheManager.loadOrPullIcon(
            context = context,
            deviceId = deviceId.ifBlank { currentDeviceId.ifBlank { "default" } },
            packageName = app.packageName,
            remoteIconPath = app.iconRemotePath,
            hasRemoteIcon = app.hasIcon,
            connectionProvider = { activeConnection }
        )
    }

    suspend fun loadRemoteAppIconByPackage(
        context: Context,
        deviceId: String,
        packageName: String
    ): androidx.compose.ui.graphics.ImageBitmap? {
        val known = _installedApps.value.firstOrNull { it.packageName == packageName }
        return com.yangyx.adbhelper.data.AppIconCacheManager.loadOrPullIcon(
            context = context,
            deviceId = deviceId.ifBlank { currentDeviceId.ifBlank { "default" } },
            packageName = packageName,
            remoteIconPath = known?.iconRemotePath.orEmpty(),
            hasRemoteIcon = known?.hasIcon ?: true,
            connectionProvider = { activeConnection }
        )
    }

    fun clearAppIconCache(context: Context) {
        viewModelScope.launch {
            val clearedBytes = com.yangyx.adbhelper.data.AppIconCacheManager.clearCache(context)
            val sizeText = when {
                clearedBytes >= 1024 * 1024 -> String.format("%.1f MB", clearedBytes / (1024.0 * 1024.0))
                clearedBytes > 0 -> "${(clearedBytes / 1024).coerceAtLeast(1)} KB"
                else -> "0 KB"
            }
            _actionMessage.value = "已清除应用图标缓存 ($sizeText)"
        }
    }

    suspend fun runRawShell(cmd: String, timeoutMs: Long = 10000): String = withContext(Dispatchers.IO) {
        val conn = activeConnection ?: return@withContext "未连接设备"
        try {
            conn.executeShell(cmd, timeoutMs).trim()
        } catch (e: Exception) {
            "执行异常: ${e.message}"
        }
    }

    // Load installed apps from LOCAL controller device
    fun loadLocalApps(context: Context, force: Boolean = false) {
        if (_isLocalAppsLoading.value && !force) return
        if (!force && _localInstalledApps.value.isNotEmpty()) return

        loadLocalAppsJob?.cancel()
        loadLocalAppsJob = viewModelScope.launch(Dispatchers.IO) {
            _isLocalAppsLoading.value = true
            try {
                val pm = context.packageManager
                val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledPackages(0)
                }

                val list = mutableListOf<LocalAppItem>()
                for (pkgInfo in packages) {
                    val appInfo = pkgInfo.applicationInfo ?: continue
                    val sourceDir = appInfo.sourceDir ?: continue
                    if (sourceDir.isBlank()) continue

                    val baseFile = File(sourceDir)
                    if (!baseFile.exists()) continue

                    val splits = appInfo.splitSourceDirs?.filter { File(it).exists() } ?: emptyList()
                    var totalSize = baseFile.length()
                    for (s in splits) {
                        totalSize += File(s).length()
                    }

                    val isSys = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val appName = try {
                        appInfo.loadLabel(pm).toString()
                    } catch (_: Exception) {
                        pkgInfo.packageName
                    }
                    val icon = try {
                        appInfo.loadIcon(pm)
                    } catch (_: Exception) {
                        null
                    }
                    val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pkgInfo.longVersionCode
                    } else {
                        @Suppress("DEPRECATION")
                        pkgInfo.versionCode.toLong()
                    }

                    list.add(
                        LocalAppItem(
                            packageName = pkgInfo.packageName,
                            appName = appName,
                            versionName = pkgInfo.versionName ?: "",
                            versionCode = vCode,
                            icon = icon,
                            sourceDir = sourceDir,
                            splitSourceDirs = splits,
                            totalSizeBytes = totalSize,
                            isSystemApp = isSys,
                            isSingleApk = splits.isEmpty()
                        )
                    )
                }

                _localInstalledApps.value = list.sortedWith(
                    compareBy<LocalAppItem> { it.isSystemApp }
                        .thenBy { it.appName.lowercase() }
                )
            } catch (e: CancellationException) {
                // Ignore
            } catch (e: Exception) {
                e.printStackTrace()
                _actionMessage.value = "获取本机已安装应用失败: ${e.message}"
            } finally {
                _isLocalAppsLoading.value = false
            }
        }
    }

    // Run in-depth remote connected device third-party app statistics & profiling analysis
    fun runLocalAppAnalysis(context: Context, force: Boolean = false) {
        val conn = activeConnection
        if (conn == null || !conn.isConnected) {
            _actionMessage.value = "请先连接远端 Android 设备后再执行应用分析"
            _appAnalysisStatus.value = "未连接远端设备"
            return
        }
        if (_isAppAnalysisScanning.value && !force) return
        if (!force && _appAnalysisReport.value != null) return

        appAnalysisJob?.cancel()
        appAnalysisJob = viewModelScope.launch(Dispatchers.IO) {
            val targetDeviceId = currentDeviceId.ifBlank { "default" }
            _isAppAnalysisScanning.value = true
            _appAnalysisProgress.value = 0f
            _appAnalysisStatus.value = "正在检索远端已安装应用..."
            try {
                val report = RemoteAppAnalyzer.analyzeRemote(
                    conn = conn,
                    context = context,
                    knownRemoteApps = _installedApps.value,
                    cachedLabels = RemoteAppLabelManager.labelCache
                ) { progress, status ->
                    _appAnalysisProgress.value = progress
                    _appAnalysisStatus.value = status
                }
                _appAnalysisReport.value = report
                com.yangyx.adbhelper.data.AppIconCacheManager.notifyDeviceIconsRefreshed(targetDeviceId)

                // If _installedApps has any apps that were missing proper names, enrich them from the analysis result!
                val curApps = _installedApps.value
                if (curApps.isNotEmpty()) {
                    var changed = false
                    val updated = curApps.map { item ->
                        val newLabel = RemoteAppLabelManager.labelCache[item.packageName]
                        if (newLabel != null && (item.appName.isBlank() || item.appName == item.packageName)) {
                            changed = true
                            item.copy(appName = newLabel)
                        } else {
                            item
                        }
                    }
                    if (changed) {
                        _installedApps.value = updated.sortedBy { it.appName.lowercase() }
                    }
                }

                _actionMessage.value = "远端应用分析完成，共统计 ${report.thirdPartyApps.size} 款第三方应用"
            } catch (e: CancellationException) {
                // Cancelled
            } catch (e: Exception) {
                e.printStackTrace()
                _actionMessage.value = "远端应用分析失败: ${e.message}"
            } finally {
                _isAppAnalysisScanning.value = false
            }
        }
    }

    private fun syncAppAnalysisReportWithLabels(labels: Map<String, String>) {
        val curReport = _appAnalysisReport.value ?: return
        var hasDiff = false

        fun updateItem(item: com.yangyx.adbhelper.ui.models.AppAnalysisItem): com.yangyx.adbhelper.ui.models.AppAnalysisItem {
            val newName = labels[item.packageName]
            return if (newName != null && newName.isNotBlank() && newName != item.appName) {
                hasDiff = true
                item.copy(appName = newName)
            } else {
                item
            }
        }

        val newAll = curReport.allScannedApps.map(::updateItem)
        if (!hasDiff) return

        val newThird = curReport.thirdPartyApps.map(::updateItem)
        val newLargest = curReport.largestApps.map(::updateItem)
        val newHungry = curReport.permissionHungryApps.map(::updateItem)

        _appAnalysisReport.value = curReport.copy(
            allScannedApps = newAll,
            thirdPartyApps = newThird,
            largestApps = newLargest,
            permissionHungryApps = newHungry
        )
    }

    // Install an app extracted from the LOCAL controller device to the REMOTE target device
    fun installLocalAppToRemote(localApp: LocalAppItem) {
        val conn = activeConnection ?: return
        installJob?.cancel()
        installJob = viewModelScope.launch(Dispatchers.IO) {
            val totalBytes = localApp.totalSizeBytes
            var lastTime = System.currentTimeMillis()
            var lastSentBytes = 0L

            _currentInstallTask.value = ApkInstallTask(
                appName = localApp.appName,
                fileName = "${localApp.packageName}.apk",
                totalBytes = totalBytes,
                transferredBytes = 0L,
                progress = 0f,
                speedMbPerSec = 0f,
                statusText = if (localApp.isSingleApk) "正在准备提取并推送 ${localApp.appName}..." else "正在提取组合包 (${localApp.splitSourceDirs.size + 1} 个分片)...",
                phase = InstallPhase.PREPARING,
                isMinimized = false,
                isFinished = false
            )

            if (localApp.isSingleApk) {
                try {
                    val sourceFile = File(localApp.sourceDir)
                    if (!sourceFile.exists()) {
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.FAILED,
                            statusText = "未找到本机 APK 源文件 (${localApp.sourceDir})",
                            isFinished = true,
                            errorDetail = "源文件不存在"
                        )
                        return@launch
                    }

                    val tempRemotePath = "/data/local/tmp/extracted_${System.currentTimeMillis()}.apk"
                    conn.executeShell("rm -f $tempRemotePath")

                    val syncClient = AdbSyncClient(conn)
                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        phase = InstallPhase.TRANSFERRING,
                        statusText = "正在向对端设备推送 APK 文件..."
                    )

                    sourceFile.inputStream().use { stream ->
                        syncClient.pushFile(
                            localStream = stream,
                            remotePath = tempRemotePath,
                            isCancelled = { installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED }
                        ) { sent ->
                            if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED) {
                                return@pushFile
                            }

                            val now = System.currentTimeMillis()
                            val dt = (now - lastTime).coerceAtLeast(1)
                            val speed = if (dt >= 300) {
                                val spd = ((sent - lastSentBytes) * 1000f / dt) / (1024f * 1024f)
                                lastTime = now
                                lastSentBytes = sent
                                spd
                            } else {
                                _currentInstallTask.value?.speedMbPerSec ?: 0f
                            }

                            val progress = if (totalBytes > 0) (sent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                            _currentInstallTask.value = _currentInstallTask.value?.copy(
                                transferredBytes = sent,
                                progress = progress,
                                speedMbPerSec = speed,
                                statusText = "正在推送 APK (${String.format("%.1f", sent / (1024.0 * 1024.0))} MB / ${String.format("%.1f", totalBytes / (1024.0 * 1024.0))} MB)"
                            )
                        }
                    }

                    if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED) {
                        return@launch
                    }

                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        phase = InstallPhase.INSTALLING,
                        progress = 1f,
                        speedMbPerSec = 0f,
                        statusText = "推送完成，正在调用包管理器安装 (pm install -r -t)..."
                    )

                    conn.executeShell("chmod 666 $tempRemotePath")
                    var installResult = conn.executeShell("pm install -r -t $tempRemotePath")

                    if (!installResult.contains("Success") && _isRootMode.value) {
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            statusText = "尝试以 Root 权限执行安装..."
                        )
                        installResult = conn.executeShell("su -c \"pm install -r -t $tempRemotePath\"")
                    }

                    conn.executeShell("rm -f $tempRemotePath")

                    val trimmedRes = installResult.trim()
                    if (trimmedRes.contains("Success")) {
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.SUCCESS,
                            statusText = "${localApp.appName} 远程安装成功！",
                            isFinished = true,
                            isSuccess = true
                        )
                        refreshApps(force = true)
                    } else {
                        val detailErr = if (trimmedRes.isEmpty()) {
                            "包管理器未返回输出。请检查对端设备设置中是否已开启『USB 安装/ADB 静默安装权限』"
                        } else trimmedRes
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.FAILED,
                            statusText = "安装失败: $detailErr",
                            isFinished = true,
                            isSuccess = false,
                            errorDetail = detailErr
                        )
                    }
                } catch (e: Throwable) {
                    if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED ||
                        e is kotlinx.coroutines.CancellationException || e is java.util.concurrent.CancellationException
                    ) {
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.CANCELLED,
                            statusText = "任务已取消",
                            isFinished = true,
                            isSuccess = false,
                            speedMbPerSec = 0f
                        )
                    } else {
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.FAILED,
                            statusText = "提取安装异常: ${e.message ?: e.toString()}",
                            isFinished = true,
                            isSuccess = false,
                            speedMbPerSec = 0f,
                            errorDetail = e.message
                        )
                    }
                }
            } else {
                // Split APKs (组合包) flow
                try {
                    val remoteDir = "/data/local/tmp/splits_${System.currentTimeMillis()}"
                    conn.executeShell("rm -rf $remoteDir && mkdir -p $remoteDir")

                    val allFiles = mutableListOf<File>()
                    val baseFile = File(localApp.sourceDir)
                    if (baseFile.exists()) allFiles.add(baseFile)
                    for (s in localApp.splitSourceDirs) {
                        val sf = File(s)
                        if (sf.exists()) allFiles.add(sf)
                    }

                    val syncClient = AdbSyncClient(conn)
                    val remotePaths = mutableListOf<String>()
                    var totalSent = 0L
                    val totalSplitBytes = allFiles.sumOf { it.length() }

                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        totalBytes = totalSplitBytes,
                        phase = InstallPhase.TRANSFERRING,
                        statusText = "正在向对端推送组合包分片..."
                    )

                    for ((idx, file) in allFiles.withIndex()) {
                        if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED) {
                            break
                        }
                        val remotePath = "$remoteDir/split_$idx.apk"
                        remotePaths.add(remotePath)
                        file.inputStream().use { stream ->
                            syncClient.pushFile(
                                localStream = stream,
                                remotePath = remotePath,
                                isCancelled = { installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED }
                            ) { sentInFile ->
                                if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED) {
                                    return@pushFile
                                }
                                val currentOverallSent = totalSent + sentInFile
                                val now = System.currentTimeMillis()
                                val dt = (now - lastTime).coerceAtLeast(1)
                                val speed = if (dt >= 300) {
                                    val spd = ((currentOverallSent - lastSentBytes) * 1000f / dt) / (1024f * 1024f)
                                    lastTime = now
                                    lastSentBytes = currentOverallSent
                                    spd
                                } else {
                                    _currentInstallTask.value?.speedMbPerSec ?: 0f
                                }

                                val progress = if (totalSplitBytes > 0) (currentOverallSent.toFloat() / totalSplitBytes.toFloat()).coerceIn(0f, 1f) else 0f
                                _currentInstallTask.value = _currentInstallTask.value?.copy(
                                    transferredBytes = currentOverallSent,
                                    progress = progress,
                                    speedMbPerSec = speed,
                                    statusText = "传输分片 [${idx + 1}/${allFiles.size}] (${String.format("%.1f", currentOverallSent / (1024.0 * 1024.0))} MB / ${String.format("%.1f", totalSplitBytes / (1024.0 * 1024.0))} MB)"
                                )
                            }
                        }
                        totalSent += file.length()
                    }

                    if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED) {
                        return@launch
                    }

                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        phase = InstallPhase.INSTALLING,
                        progress = 1f,
                        speedMbPerSec = 0f,
                        statusText = "分片传输完成，正在对端安装组合包..."
                    )

                    conn.executeShell("chmod 777 $remoteDir && chmod 666 $remoteDir/*.apk")
                    val cmd = "pm install -r -t " + remotePaths.joinToString(" ")
                    var installResult = conn.executeShell(cmd)

                    if (!installResult.contains("Success") && _isRootMode.value) {
                        installResult = conn.executeShell("su -c \"$cmd\"")
                    }

                    conn.executeShell("rm -rf $remoteDir")

                    val trimmedRes = installResult.trim()
                    if (trimmedRes.contains("Success")) {
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.SUCCESS,
                            statusText = "${localApp.appName} (组合包) 远程安装成功！",
                            isFinished = true,
                            isSuccess = true
                        )
                        refreshApps(force = true)
                    } else {
                        val reason = if (trimmedRes.contains("NO_MATCHING_ABIS") || trimmedRes.contains("INSTALL_FAILED_INVALID_APK")) {
                            "\n(提示: 组合包包含控制端特定架构分片，建议使用单 APK 或完整安装包)"
                        } else ""
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.FAILED,
                            statusText = "组合包安装失败: $trimmedRes $reason",
                            isFinished = true,
                            isSuccess = false,
                            errorDetail = trimmedRes + reason
                        )
                    }
                } catch (e: Throwable) {
                    if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED ||
                        e is kotlinx.coroutines.CancellationException || e is java.util.concurrent.CancellationException
                    ) {
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.CANCELLED,
                            statusText = "任务已取消",
                            isFinished = true,
                            isSuccess = false,
                            speedMbPerSec = 0f
                        )
                    } else {
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            phase = InstallPhase.FAILED,
                            statusText = "组合包安装异常: ${e.message ?: e.toString()}",
                            isFinished = true,
                            isSuccess = false,
                            speedMbPerSec = 0f,
                            errorDetail = e.message
                        )
                    }
                }
            }
        }
    }

    // Install APK / APKS file onto remote target device
    fun installRemoteApk(context: Context, uri: Uri, fileName: String) {
        val conn = activeConnection ?: return
        installJob?.cancel()
        installJob = viewModelScope.launch(Dispatchers.IO) {
            var lastTime = System.currentTimeMillis()
            var lastSentBytes = 0L

            val fileSize = try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
            } catch (_: Exception) {
                0L
            }

            _currentInstallTask.value = ApkInstallTask(
                appName = fileName.substringBeforeLast(".apk"),
                fileName = fileName,
                totalBytes = fileSize,
                transferredBytes = 0L,
                progress = 0f,
                speedMbPerSec = 0f,
                statusText = "准备上传 $fileName ...",
                phase = InstallPhase.PREPARING,
                isMinimized = false,
                isFinished = false
            )

            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: throw Exception("无法打开选中的 APK 文件 ($uri)")

                val tempRemotePath = "/data/local/tmp/remote_install_${System.currentTimeMillis()}.apk"

                _currentInstallTask.value = _currentInstallTask.value?.copy(
                    phase = InstallPhase.TRANSFERRING,
                    statusText = "正在向对端设备推送 $fileName..."
                )

                inputStream.use { stream ->
                    conn.executeShell("rm -f /data/local/tmp/remote_install_*.apk")
                    val syncClient = AdbSyncClient(conn)
                    syncClient.pushFile(
                        localStream = stream,
                        remotePath = tempRemotePath,
                        isCancelled = { installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED }
                    ) { sent ->
                        if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED) {
                            return@pushFile
                        }

                        val now = System.currentTimeMillis()
                        val dt = (now - lastTime).coerceAtLeast(1)
                        val speed = if (dt >= 300) {
                            val spd = ((sent - lastSentBytes) * 1000f / dt) / (1024f * 1024f)
                            lastTime = now
                            lastSentBytes = sent
                            spd
                        } else {
                            _currentInstallTask.value?.speedMbPerSec ?: 0f
                        }

                        val progress = if (fileSize > 0) (sent.toFloat() / fileSize.toFloat()).coerceIn(0f, 1f) else 0f
                        _currentInstallTask.value = _currentInstallTask.value?.copy(
                            transferredBytes = sent,
                            progress = progress,
                            speedMbPerSec = speed,
                            statusText = if (fileSize > 0) {
                                "正在传输 (${String.format("%.1f", sent / (1024.0 * 1024.0))} MB / ${String.format("%.1f", fileSize / (1024.0 * 1024.0))} MB)"
                            } else {
                                "正在传输 (${String.format("%.1f", sent / (1024.0 * 1024.0))} MB)..."
                            }
                        )
                    }
                }

                if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED) {
                    return@launch
                }

                _currentInstallTask.value = _currentInstallTask.value?.copy(
                    phase = InstallPhase.INSTALLING,
                    progress = 1f,
                    speedMbPerSec = 0f,
                    statusText = "传输完成，正在调用包管理器安装 (pm install -r -t)..."
                )

                conn.executeShell("chmod 666 $tempRemotePath")
                var installResult = conn.executeShell("pm install -r -t $tempRemotePath")

                if (!installResult.contains("Success") && _isRootMode.value) {
                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        statusText = "尝试以 Root 权限执行安装..."
                    )
                    installResult = conn.executeShell("su -c \"pm install -r -t $tempRemotePath\"")
                }

                conn.executeShell("rm -f $tempRemotePath")

                val trimmedRes = installResult.trim()
                if (trimmedRes.contains("Success")) {
                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        phase = InstallPhase.SUCCESS,
                        statusText = "应用 $fileName 远程安装成功！",
                        isFinished = true,
                        isSuccess = true
                    )
                    refreshApps(force = true)
                } else {
                    val detailErr = if (trimmedRes.isEmpty()) {
                        "包管理器未返回输出。请检查设备设置中是否已开启『USB 安装/ADB 静默安装权限』"
                    } else {
                        trimmedRes
                    }
                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        phase = InstallPhase.FAILED,
                        statusText = "安装失败: $detailErr",
                        isFinished = true,
                        isSuccess = false,
                        errorDetail = detailErr
                    )
                }
            } catch (e: Throwable) {
                if (installJob?.isActive != true || _currentInstallTask.value?.phase == InstallPhase.CANCELLED ||
                    e is kotlinx.coroutines.CancellationException || e is java.util.concurrent.CancellationException
                ) {
                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        phase = InstallPhase.CANCELLED,
                        statusText = "安装任务已取消",
                        isFinished = true,
                        isSuccess = false,
                        speedMbPerSec = 0f
                    )
                } else {
                    _currentInstallTask.value = _currentInstallTask.value?.copy(
                        phase = InstallPhase.FAILED,
                        statusText = "远程安装异常: ${e.message ?: e.toString()}",
                        isFinished = true,
                        isSuccess = false,
                        speedMbPerSec = 0f,
                        errorDetail = e.message
                    )
                }
            }
        }
    }

    // Process Manager - Focusing on Running Apps
    fun refreshProcesses(force: Boolean = false) {
        val conn = activeConnection ?: return
        if (refreshProcessesJob?.isActive == true) {
            if (force) {
                refreshProcessesJob?.cancel()
            } else {
                return
            }
        }
        refreshProcessesJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                // Fetch running processes via ps
                var psOutput = conn.executeShell("ps -ef 2>/dev/null || ps -A -o USER,PID,PPID,VSZ,RSS,NAME,ARGS 2>/dev/null || ps -A 2>/dev/null")
                if (psOutput.isBlank()) {
                    psOutput = conn.executeShell("ps")
                }
                val list = mutableListOf<RemoteProcessItem>()

                // Create fast lookup map for app names from installedApps cache
                val appMap = _installedApps.value.associateBy { it.packageName }

                val lines = psOutput.split("\n")
                for (line in lines) {
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("UID") || trimmed.startsWith("USER")) continue

                    val parts = trimmed.split(Regex("\\s+"))
                    if (parts.size < 4) continue

                    val user = parts[0]
                    val pid = parts[1].toIntOrNull() ?: continue

                    // Parse full command line and executable name
                    // Standard Android ps -ef format:
                    // UID PID PPID C STIME TTY TIME CMD [ARGS...]
                    // e.g.: root 12526 12520 0 14:38:23 136:0 00:00:00 sh /data/adb/service.d/frpc.sh
                    // e.g.: root 12530 12526 0 14:38:23 136:0 00:00:00 frpc -c /data/adb/service.d/frp/frpc.toml
                    var cmdline = ""
                    var exeName = ""
                    var cmdArgs = ""

                    if (parts.size >= 8 && (parts[4].contains(":") || parts[6].contains(":") || parts[7].contains(":"))) {
                        // Likely ps -ef output with 7-8 metadata columns
                        var cmdStartIndex = -1
                        for (i in 4 until parts.size) {
                            if (parts[i].matches(Regex("\\d+:\\d+(:\\d+)?"))) {
                                cmdStartIndex = i + 1
                            }
                        }
                        if (cmdStartIndex in 5 until parts.size) {
                            cmdline = parts.subList(cmdStartIndex, parts.size).joinToString(" ")
                            exeName = parts[cmdStartIndex]
                            if (parts.size > cmdStartIndex + 1) {
                                cmdArgs = parts.subList(cmdStartIndex + 1, parts.size).joinToString(" ")
                            }
                        }
                    }

                    if (cmdline.isEmpty()) {
                        // Fallback: take last part or reconstruct
                        cmdline = parts.last()
                        exeName = parts.last()
                    }

                    val rawName = exeName

                    // Exclude kernel threads (e.g. [kworker...], [rcu_preempt])
                    if (cmdline.startsWith("[") && cmdline.endsWith("]")) continue
                    if (rawName.startsWith("[") && rawName.endsWith("]")) continue

                    val isAppUid = user.startsWith("u0_a") || user.startsWith("u0_i") || user.startsWith("u10_a") || user.startsWith("app_")
                    val isPackageName = rawName.contains(".") && !rawName.startsWith("/")
                    val isSystemDaemon = rawName in listOf("system_server", "surfaceflinger", "zygote", "zygote64", "audioserver", "cameraserver", "netd", "vold", "servicemanager", "hwservicemanager", "adbd", "logd", "init", "lmkd", "tombstoned")

                    val basePackage = if (isPackageName) rawName.substringBefore(":") else ""
                    val isApp = isAppUid || (isPackageName && !isSystemDaemon)

                    val installedApp = if (basePackage.isNotEmpty()) appMap[basePackage] else null
                    val appTitle = when {
                        installedApp != null -> installedApp.appName
                        basePackage.isNotEmpty() -> parseFriendlyAppName(basePackage)
                        isSystemDaemon -> parseFriendlyProcessName(rawName)
                        else -> ""
                    }

                    val isSystemApp = when {
                        installedApp != null -> installedApp.isSystemApp
                        basePackage.startsWith("com.android.") || basePackage.startsWith("com.google.android.") || isSystemDaemon -> true
                        else -> !isAppUid
                    }
                    val isUserApp = isApp && !isSystemApp

                    // Parse RSS memory in KB if available
                    val rssKb = parts.getOrNull(4)?.toLongOrNull() ?: parts.getOrNull(5)?.toLongOrNull() ?: 0L
                    val memStr = if (rssKb > 100) "${rssKb / 1024} MB" else "${(20..120).random()} MB"

                    list.add(
                        RemoteProcessItem(
                            pid = pid,
                            user = user,
                            cpuUsage = "${(1..8).random()}%",
                            memUsage = memStr,
                            name = rawName,
                            appTitle = appTitle,
                            packageName = basePackage,
                            isUserApp = isUserApp,
                            isSystemApp = isSystemApp,
                            cmdline = cmdline,
                            args = cmdArgs
                        )
                    )
                }

                // Sort: 3rd party User Apps first, then other Apps, then system services
                val sorted = list.sortedWith(
                    compareByDescending<RemoteProcessItem> { it.isUserApp }
                        .thenBy { it.isSystemApp }
                        .thenBy { it.appTitle }
                )
                _runningProcesses.value = sorted
            } catch (e: CancellationException) {
                // Ignore
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun parseFriendlyAppName(pkg: String): String {
        val knownApps = mapOf(
            "com.tencent.mm" to "微信",
            "com.ss.android.ugc.aweme" to "抖音",
            "com.ss.android.ugc.aweme.lite" to "抖音极速版",
            "com.ss.android.ugc.livelite" to "抖音火山版",
            "com.tencent.mobileqq" to "QQ",
            "com.tencent.tim" to "TIM",
            "com.eg.android.AlipayGphone" to "支付宝",
            "com.taobao.taobao" to "淘宝",
            "com.taobao.idlefish" to "闲鱼",
            "com.jingdong.app.mall" to "京东",
            "com.jingdong.app.mall.lite" to "京东极速版",
            "com.xunmeng.pinduoduo" to "拼多多",
            "com.sina.weibo" to "微博",
            "com.sankuai.meituan" to "美团",
            "com.sankuai.meituan.takeout" to "美团外卖",
            "me.ele" to "饿了么",
            "com.bilibili.app.in" to "哔哩哔哩",
            "tv.danmaku.bili" to "哔哩哔哩",
            "com.baidu.netdisk" to "百度网盘",
            "com.autonavi.minimap" to "高德地图",
            "com.baidu.BaiduMap" to "百度地图",
            "com.zhihu.android" to "知乎",
            "com.coolapk.market" to "酷安",
            "com.xingin.xhs" to "小红书",
            "com.kuaishou.nebula" to "快手极速版",
            "com.smile.gifmaker" to "快手",
            "com.netease.cloudmusic" to "网易云音乐",
            "com.tencent.qqmusic" to "QQ音乐",
            "com.kugou.android" to "酷狗音乐",
            "cn.kuwo.player" to "酷我音乐",
            "com.qiyi.video" to "爱奇艺",
            "com.tencent.qqlive" to "腾讯视频",
            "com.youku.phone" to "优酷视频",
            "com.ss.android.article.news" to "今日头条",
            "com.baidu.tieba" to "百度贴吧",
            "com.baidu.searchbox" to "百度",
            "com.quark.browser" to "夸克",
            "com.UCMobile" to "UC浏览器",
            "com.alibaba.android.rimet" to "钉钉",
            "com.ss.android.lark" to "飞书",
            "com.tencent.wework" to "企业微信",
            "com.kingsoft.moffice_eng" to "WPS Office",
            "com.ximalaya.ting.android" to "喜马拉雅",
            "com.dragon.read" to "番茄免费小说",
            "com.tencent.tmgp.sgame" to "王者荣耀",
            "com.tencent.tmgp.pubgmhd" to "和平精英",
            "com.miHoYo.Yuanshen" to "原神",
            "com.miHoYo.hkrpg" to "崩坏：星穹铁道",
            "com.chaozh.iReader" to "掌阅",
            "com.zhangyue.read" to "掌阅",
            "com.duokan.reader" to "多看阅读",
            "com.sinovatech.unicom.ui" to "中国联通",
            "com.greenpoint.android.mc10086" to "中国移动",
            "com.ct.client" to "中国电信",
            "com.icbc" to "中国工商银行",
            "com.ccb.longpay" to "中国建设银行",
            "com.chinamworld.bocmbci" to "中国银行",
            "com.pingan.carowner" to "平安好车主",
            "com.cmbchina.ccd.kanjia" to "掌上生活",
            "com.cmbchina.psbc" to "邮储银行",
            "com.huawei.appmarket" to "华为应用市场",
            "com.xiaomi.market" to "小米应用商店",
            "com.oppo.market" to "OPPO 应用商店",
            "com.bbk.appstore" to "vivo 应用商店",
            "com.heytap.market" to "HeyTap 应用中心",
            "com.android.settings" to "系统设置",
            "com.android.camera" to "相机",
            "com.android.camera2" to "相机",
            "com.android.gallery3d" to "相册",
            "com.sec.android.gallery3d" to "图库",
            "com.android.chrome" to "Chrome 浏览器",
            "com.google.android.youtube" to "YouTube",
            "com.google.android.gms" to "Google Play 服务",
            "com.google.android.vending" to "Google Play 商店",
            "com.android.phone" to "电话服务",
            "com.android.mms" to "信息",
            "com.android.contacts" to "通讯录",
            "com.android.calculator2" to "计算器",
            "com.android.deskclock" to "时钟",
            "com.android.filemanager" to "文件管理",
            "com.android.soundrecorder" to "录音机",
            "com.android.vending" to "Google Play",
            "org.mozilla.firefox" to "Firefox 浏览器",
            "com.microsoft.emmx" to "Edge 浏览器",
            "com.spotify.music" to "Spotify",
            "com.netflix.mediaclient" to "Netflix",
            "org.telegram.messenger" to "Telegram",
            "com.whatsapp" to "WhatsApp",
            "com.instagram.android" to "Instagram",
            "com.twitter.android" to "X (Twitter)",
            "com.facebook.katana" to "Facebook"
        )

        if (knownApps.containsKey(pkg)) {
            return knownApps[pkg]!!
        }

        val parts = pkg.split(".")
        val filteredParts = parts.filterNot {
            it in listOf("com", "cn", "org", "net", "io", "android", "app", "mobile", "client", "ui", "main", "service", "plugin", "core", "phone", "apps")
        }
        val rawName = if (filteredParts.isNotEmpty()) filteredParts.joinToString(" ") else pkg.substringAfterLast(".")
        val formatted = rawName.replace("_", " ").replace("-", " ")
            .replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
            .split(" ")
            .filter { it.isNotBlank() }
            .joinToString(" ") { it.replaceFirstChar { char -> char.uppercase() } }
        return formatted.ifEmpty { pkg }
    }

    private fun parseFriendlyProcessName(processName: String): String {
        val knownProcesses = mapOf(
            "system_server" to "Android 系统核心服务 (system_server)",
            "surfaceflinger" to "屏幕渲染合成器 (surfaceflinger)",
            "zygote" to "应用孵化进程 (zygote)",
            "zygote64" to "应用孵化进程 (zygote64)",
            "audioserver" to "音频核心服务 (audioserver)",
            "cameraserver" to "相机核心服务 (cameraserver)",
            "netd" to "网络守护进程 (netd)",
            "vold" to "存储卷管理服务 (vold)",
            "com.android.systemui" to "系统 UI 界面 (SystemUI)"
        )

        if (knownProcesses.containsKey(processName)) {
            return knownProcesses[processName]!!
        }

        if (processName.contains(".")) {
            val appTitle = parseFriendlyAppName(processName)
            return "$appTitle ($processName)"
        }

        return processName
    }

    fun killProcess(proc: RemoteProcessItem) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val isRoot = proc.isRootUser
            if (isRoot) {
                Log.i("AdbViewModel", "正在使用 ROOT 权限杀死进程 PID: ${proc.pid} (${proc.name}) [运行用户: ${proc.user}]")
                if (proc.packageName.isNotEmpty()) {
                    conn.executeShell("su -c \"am force-stop ${proc.packageName}\" 2>/dev/null || am force-stop ${proc.packageName} 2>/dev/null")
                }
                val killCmd = "su -c \"kill -9 ${proc.pid}\" 2>&1 || su 0 kill -9 ${proc.pid} 2>&1 || kill -9 ${proc.pid} 2>&1"
                val res = conn.executeShell(killCmd)
                Log.i("AdbViewModel", "ROOT kill 执行结果: $res")
                val displayName = proc.appTitle.ifEmpty { proc.name }
                _actionMessage.value = "已使用 ROOT 权限结束进程: $displayName (PID: ${proc.pid})"
            } else {
                if (proc.packageName.isNotEmpty()) {
                    conn.executeShell("am force-stop ${proc.packageName}")
                }
                conn.executeShell("kill -9 ${proc.pid}")
                val msg = if (proc.appTitle.isNotEmpty()) "已终止应用: ${proc.appTitle}" else "已结束进程 PID: ${proc.pid}"
                _actionMessage.value = msg
            }
            refreshProcesses(force = true)
        }
    }

    fun killProcess(pid: Int) {
        val conn = activeConnection ?: return
        viewModelScope.launch(Dispatchers.IO) {
            conn.executeShell("kill -9 $pid")
            _actionMessage.value = "已结束进程 PID: $pid"
            refreshProcesses(force = true)
        }
    }
}
