package com.yangyx.adbhelper.scrcpy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import com.yangyx.adbhelper.adb.AdbConnection
import com.yangyx.adbhelper.adb.AdbStream
import com.yangyx.adbhelper.adb.AdbSyncClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogLevel { INFO, SUCCESS, WARN, ERROR }

data class ScrcpyLog(
    val timestamp: String,
    val level: LogLevel,
    val tag: String,
    val message: String
)

sealed class ScreenState {
    object Idle : ScreenState()
    object Connecting : ScreenState()
    data class Streaming(
        val width: Int,
        val height: Int,
        val fps: Float = 0f,
        val latencyMs: Long = 0L,
        val bitmap: Bitmap? = null
    ) : ScreenState()
    data class Error(val message: String) : ScreenState()
}

class ScrcpyController(
    private val connection: AdbConnection,
    private val scope: CoroutineScope,
    private val context: Context? = null
) {
    var activeSurface: Surface? = null
        private set
    private var currentDecoder: H264StreamDecoder? = null
    var controlStream: AdbStream? = null
        private set

    val multiTouchController: com.yangyx.adbhelper.touch.MultiTouchController = com.yangyx.adbhelper.touch.MultiTouchController(
        coroutineScope = scope,
        sendRawBytes = { bytes ->
            val stream = controlStream
            if (stream != null && !stream.isClosed) {
                try {
                    stream.write(bytes)
                    true
                } catch (_: Exception) {
                    false
                }
            } else {
                false
            }
        },
        executeShellFallback = { cmd ->
            try {
                connection.executeShell(cmd)
            } catch (_: Exception) {
                ""
            }
        }
    )

    fun setSurface(surface: Surface?) {
        if (activeSurface === surface && surface != null && surface.isValid) return
        activeSurface = surface
        if (surface != null && surface.isValid) {
            currentDecoder?.setSurface(surface)
            triggerRemoteScreenRefresh()
        } else if (surface == null) {
            currentDecoder?.setSurface(null)
        }
    }

    /**
     * 触发被控端屏幕刷新与帧合成，消除黑屏或静态画面等待问题
     */
    fun triggerRemoteScreenRefresh() {
        scope.launch(Dispatchers.IO) {
            try {
                if (connection.isConnected && _screenState.value is ScreenState.Streaming) {
                    // KEYCODE_WAKEUP (224): 确保远程屏幕激活并迫使 SurfaceFlinger 产生脏矩形，重新合成并编码最新帧
                    connection.executeShell("input keyevent 224")
                }
            } catch (_: Exception) {}
        }
    }
    val isFullscreen = MutableStateFlow(false)
    val isVirtualDisplayActive = MutableStateFlow(false)
    var activeVirtualWidth: Int = 1080
    var activeVirtualHeight: Int = 1920
    var activeVirtualDpi: Int = 400
    var activeVirtualPackage: String = ""
    var activeVirtualLocalIme: Boolean = true

    fun createVirtualDisplayAndLaunch(
        width: Int,
        height: Int,
        dpi: Int = 0,
        packageName: String,
        localIme: Boolean = _config.value.virtualDisplayLocalIme
    ) {
        scope.launch(Dispatchers.IO) {
            try {
                val effectiveDpi = if (dpi > 0) dpi else (if (nativeDpi > 0) nativeDpi else 400)
                addLog("用户主动创建独立虚拟副屏 (${width}x${height}/${effectiveDpi}DPI, 本地输入法=${if (localIme) "开启" else "关闭"})${if (packageName.isNotBlank()) "，启动应用: $packageName" else ""}...", LogLevel.INFO)
                
                // If virtual display is already running with matching dimensions, DPI and IME policy, directly launch app without tearing down
                if (isVirtualDisplayActive.value && virtualDisplayId > 0 && activeVirtualWidth == width && activeVirtualHeight == height && activeVirtualDpi == effectiveDpi && activeVirtualLocalIme == localIme && controlStream != null && streamingJob?.isActive == true) {
                    addLog("当前虚拟副屏 (${width}x${height}/${effectiveDpi}DPI, ID: $virtualDisplayId) 已就绪，直接启动应用: $packageName", LogLevel.INFO)
                    activeVirtualPackage = packageName
                    if (packageName.isNotBlank()) {
                        launchPackageOnDisplay(packageName, virtualDisplayId)
                    }
                    return@launch
                }

                activeVirtualWidth = width
                activeVirtualHeight = height
                activeVirtualDpi = effectiveDpi
                activeVirtualPackage = packageName
                activeVirtualLocalIme = localIme
                isVirtualDisplayActive.value = true
                virtualDisplayId = -1 // Reset to avoid stale IDs from previous runs

                stopMirroring()
                // Wait for cleanup
                kotlinx.coroutines.delay(500)
                startMirroring()
                
                // Dynamically poll and wait for scrcpy-server to start streaming, establish control socket, and assign display ID
                var waitedMs = 0L
                val maxWaitMs = 10000L
                val intervalMs = 250L
                
                while (waitedMs < maxWaitMs && streamingJob?.isActive == true) {
                    if (controlStream != null && !controlStream!!.isClosed) {
                        if (virtualDisplayId > 0 || waitedMs >= 3500L) {
                            break
                        }
                    }
                    kotlinx.coroutines.delay(intervalMs)
                    waitedMs += intervalMs
                }
                
                if (virtualDisplayId <= 0) {
                    val fallbackId = findLatestVirtualDisplayId()
                    if (fallbackId > 0) {
                        virtualDisplayId = fallbackId
                    }
                }
                
                if (packageName.isNotBlank()) {
                    launchPackageOnDisplay(packageName, virtualDisplayId)
                }

                if (virtualDisplayId > 0) {
                    addLog("已成功关联并激活系统虚拟屏 ID: $virtualDisplayId (${width}x${height}/${effectiveDpi}DPI)", LogLevel.SUCCESS)
                } else {
                    addLog("虚拟副屏通道已就绪 (${width}x${height}/${effectiveDpi}DPI)", LogLevel.SUCCESS)
                }
            } catch (e: Exception) {
                addLog("创建虚拟副屏发生异常: ${e.message}", LogLevel.ERROR)
            }
        }
    }

    fun switchToMainDisplay() {
        scope.launch(Dispatchers.IO) {
            try {
                addLog("正在切回被控端物理主屏...", LogLevel.INFO)
                isVirtualDisplayActive.value = false
                virtualDisplayId = -1
                activeVirtualPackage = ""
                stopMirroring()
                kotlinx.coroutines.delay(500)
                startMirroring()
            } catch (e: Exception) {
                addLog("切回物理主屏发生异常: ${e.message}", LogLevel.ERROR)
            }
        }
    }

    fun toggleFullscreen() {
        isFullscreen.value = !isFullscreen.value
    }

    fun setFullscreen(enabled: Boolean) {
        isFullscreen.value = enabled
    }

    private val PREFS_NAME = "scrcpy_settings_prefs"

    private fun loadConfig(): ScrcpyConfig {
        if (context == null) return ScrcpyConfig()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hostOrientationModeStr = prefs.getString("hostOrientationMode", HostOrientationMode.AUTO.name) ?: HostOrientationMode.AUTO.name
        val hostOrientationMode = try {
            HostOrientationMode.valueOf(hostOrientationModeStr)
        } catch (_: Exception) {
            HostOrientationMode.AUTO
        }
        return ScrcpyConfig(
            bitrate = prefs.getInt("bitrate", 4000000),
            maxResolution = prefs.getInt("maxResolution", 1080),
            maxFps = prefs.getInt("maxFps", 60),
            videoCodec = prefs.getString("videoCodec", "h264") ?: "h264",
            isScreenOff = prefs.getBoolean("isScreenOff", false),
            isKeepActive = prefs.getBoolean("isKeepActive", prefs.getBoolean("isStayAwake", true)),
            isPowerOn = prefs.getBoolean("isPowerOn", true),
            isPowerOffOnClose = prefs.getBoolean("isPowerOffOnClose", false),
            isAudioEnabled = prefs.getBoolean("isAudioEnabled", false),
            autoRotateHost = prefs.getBoolean("autoRotateHost", true),
            hostOrientationMode = hostOrientationMode,
            virtualDisplayWidth = prefs.getInt("virtualDisplayWidth", 0),
            virtualDisplayHeight = prefs.getInt("virtualDisplayHeight", 0),
            virtualDisplayDpi = prefs.getInt("virtualDisplayDpi", 0),
            launchPackageOnVirtualDisplay = prefs.getString("launchPackageOnVirtualDisplay", "") ?: "",
            virtualDisplayLocalIme = prefs.getBoolean("virtualDisplayLocalIme", true),
            videoSource = prefs.getString("videoSource", "display") ?: "display",
            cameraFacing = prefs.getString("cameraFacing", "back") ?: "back",
            cameraId = prefs.getString("cameraId", "") ?: "",
            cameraSize = prefs.getString("cameraSize", "") ?: "",
            cameraAspectRatio = prefs.getString("cameraAspectRatio", "") ?: "",
            cameraFps = prefs.getInt("cameraFps", 0),
            cameraHighSpeed = prefs.getBoolean("cameraHighSpeed", false),
            cameraTorch = prefs.getBoolean("cameraTorch", false),
            cameraZoom = prefs.getFloat("cameraZoom", 1.0f),
            videoEncoder = prefs.getString("videoEncoder", "") ?: "",
            isVideoBufferEnabled = prefs.getBoolean("isVideoBufferEnabled", false),
            videoBufferMs = prefs.getInt("videoBufferMs", 50),
            isTopBarExpanded = prefs.getBoolean("isTopBarExpanded", true),
            isToolbarExpanded = prefs.getBoolean("isToolbarExpanded", true),
            isToolbarDoubleRow = prefs.getBoolean("isToolbarDoubleRow", false),
            toolbarButtonOrder = prefs.getString("toolbarButtonOrder", "") ?: "",
            toolbarHiddenButtons = if (prefs.contains("toolbarHiddenButtonsStr")) {
                prefs.getString("toolbarHiddenButtonsStr", "")?.split(",")?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
            } else {
                prefs.getStringSet("toolbarHiddenButtons", emptySet())?.toSet() ?: emptySet()
            }
        )
    }

    private fun saveConfig(cfg: ScrcpyConfig) {
        if (context == null) return
        scope.launch(Dispatchers.IO) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putInt("bitrate", cfg.bitrate)
                .putInt("maxResolution", cfg.maxResolution)
                .putInt("maxFps", cfg.maxFps)
                .putString("videoCodec", cfg.videoCodec)
                .putBoolean("isScreenOff", cfg.isScreenOff)
                .putBoolean("isKeepActive", cfg.isKeepActive)
                .putBoolean("isStayAwake", cfg.isKeepActive)
                .putBoolean("isPowerOn", cfg.isPowerOn)
                .putBoolean("isPowerOffOnClose", cfg.isPowerOffOnClose)
                .putBoolean("isAudioEnabled", cfg.isAudioEnabled)
                .putBoolean("autoRotateHost", cfg.autoRotateHost)
                .putString("hostOrientationMode", cfg.hostOrientationMode.name)
                .putInt("virtualDisplayWidth", cfg.virtualDisplayWidth)
                .putInt("virtualDisplayHeight", cfg.virtualDisplayHeight)
                .putInt("virtualDisplayDpi", cfg.virtualDisplayDpi)
                .putString("launchPackageOnVirtualDisplay", cfg.launchPackageOnVirtualDisplay)
                .putBoolean("virtualDisplayLocalIme", cfg.virtualDisplayLocalIme)
                .putString("videoSource", cfg.videoSource)
                .putString("cameraFacing", cfg.cameraFacing)
                .putString("cameraId", cfg.cameraId)
                .putString("cameraSize", cfg.cameraSize)
                .putString("cameraAspectRatio", cfg.cameraAspectRatio)
                .putInt("cameraFps", cfg.cameraFps)
                .putBoolean("cameraHighSpeed", cfg.cameraHighSpeed)
                .putBoolean("cameraTorch", cfg.cameraTorch)
                .putFloat("cameraZoom", cfg.cameraZoom)
                .putString("videoEncoder", cfg.videoEncoder)
                .putBoolean("isVideoBufferEnabled", cfg.isVideoBufferEnabled)
                .putInt("videoBufferMs", cfg.videoBufferMs)
                .putBoolean("isTopBarExpanded", cfg.isTopBarExpanded)
                .putBoolean("isToolbarExpanded", cfg.isToolbarExpanded)
                .putBoolean("isToolbarDoubleRow", cfg.isToolbarDoubleRow)
                .putString("toolbarButtonOrder", cfg.toolbarButtonOrder)
                .putString("toolbarHiddenButtonsStr", cfg.toolbarHiddenButtons.joinToString(","))
                .putStringSet("toolbarHiddenButtons", HashSet(cfg.toolbarHiddenButtons))
                .apply()
        }
    }

    private val _screenState = MutableStateFlow<ScreenState>(ScreenState.Idle)
    val screenState: StateFlow<ScreenState> = _screenState.asStateFlow()

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<ScrcpyConfig> = _config.asStateFlow()

    private val _logs = MutableStateFlow<List<ScrcpyLog>>(emptyList())
    val logs: StateFlow<List<ScrcpyLog>> = _logs.asStateFlow()

    private var streamingJob: Job? = null
    private var isExplicitlyStopped = false
    private val dateFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    @Volatile
    var nativeWidth: Int = 1080
        private set
    @Volatile
    var nativeHeight: Int = 2400
        private set
    @Volatile
    var nativeDpi: Int = 400
        private set
    @Volatile
    var remoteSdkInt: Int = 0
        private set

    fun queryRemoteMetrics() {
        scope.launch(Dispatchers.IO) {
            fetchRemoteResolution()
        }
    }

    @Volatile
    var remoteWidth: Int = 1080
        private set
    @Volatile
    var remoteHeight: Int = 2400
        private set

    @Volatile
    var virtualDisplayId: Int = -1
        private set

    fun addLog(message: String, level: LogLevel = LogLevel.INFO, tag: String = "Scrcpy") {
        val timeStr = dateFormat.format(Date())
        val logItem = ScrcpyLog(timeStr, level, tag, message)
        Log.d("ScrcpyController", "[$timeStr][$level] $message")
        _logs.value = (_logs.value + logItem).takeLast(200)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun copyLogsToClipboard(context: Context) {
        val text = _logs.value.joinToString("\n") { "[${it.timestamp}][${it.level}] ${it.message}" }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("scrcpy_logs", text)
        clipboard?.setPrimaryClip(clip)
        addLog("已复制运行日志到剪贴板", LogLevel.SUCCESS)
    }

    fun updateConfig(newConfig: ScrcpyConfig) {
        val oldConfig = _config.value
        _config.value = newConfig
        saveConfig(newConfig)
        val sourceDesc = if (newConfig.videoSource == "camera") "摄像头(${newConfig.cameraFacing})" else "屏幕"
        val encoderDesc = if (newConfig.videoEncoder.isNotBlank()) ", 编码器=${newConfig.videoEncoder}" else ""
        val bufferDesc = if (newConfig.isVideoBufferEnabled) ", 缓冲=${newConfig.videoBufferMs}ms" else ""
        addLog("配置已更新: 源=$sourceDesc, 分辨率=${if(newConfig.maxResolution==0)"原生" else "${newConfig.maxResolution}p"}, 帧率=${newConfig.maxFps}FPS, 码率=${newConfig.bitrate/1000000}Mbps$encoderDesc$bufferDesc, 点亮屏幕=${newConfig.isPowerOn}, 退出息屏=${newConfig.isPowerOffOnClose}, 息屏=${newConfig.isScreenOff}, 保持活跃=${newConfig.isKeepActive}, 音频转发=${newConfig.isAudioEnabled}", LogLevel.INFO)
        if (_screenState.value is ScreenState.Streaming || _screenState.value is ScreenState.Connecting) {
            val streamRestartNeeded = oldConfig.isAudioEnabled != newConfig.isAudioEnabled ||
                    oldConfig.videoSource != newConfig.videoSource ||
                    oldConfig.cameraFacing != newConfig.cameraFacing ||
                    oldConfig.cameraId != newConfig.cameraId ||
                    oldConfig.cameraSize != newConfig.cameraSize ||
                    oldConfig.cameraAspectRatio != newConfig.cameraAspectRatio ||
                    oldConfig.cameraFps != newConfig.cameraFps ||
                    oldConfig.cameraHighSpeed != newConfig.cameraHighSpeed ||
                    oldConfig.cameraTorch != newConfig.cameraTorch ||
                    oldConfig.videoCodec != newConfig.videoCodec ||
                    oldConfig.videoEncoder != newConfig.videoEncoder

            if (streamRestartNeeded) {
                scope.launch(Dispatchers.IO) {
                    stopMirroring()
                    startMirroring()
                }
            } else {
                val liveBuffer = if (newConfig.isVideoBufferEnabled) newConfig.videoBufferMs.coerceIn(10, 200) else 0
                currentDecoder?.setVideoBufferMs(liveBuffer)
                applyRemoteSettings(newConfig, oldConfig)
            }
        }
    }

    fun wakeUpRemoteScreen() {
        scope.launch(Dispatchers.IO) {
            wakeUpScreenInternal()
        }
    }

    private suspend fun wakeUpScreenInternal() {
        addLog("正在唤醒被控端屏幕并尝试解锁...", LogLevel.INFO)
        try {
            // 1. KEYCODE_WAKEUP (224)
            connection.executeShell("input keyevent 224")
            addLog("已发送 KEYCODE_WAKEUP (224) 唤醒指令", LogLevel.SUCCESS)

            // 2. Dismiss keyguard
            connection.executeShell("wm dismiss-keyguard")
            addLog("已发送 wm dismiss-keyguard 移除锁屏保护", LogLevel.SUCCESS)
        } catch (e: Exception) {
            addLog("唤醒被控端屏幕时遇到警告: ${e.message}", LogLevel.WARN)
        }
    }

    fun listAvailableCameras(onResult: (String) -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                ensureScrcpyServerPushed()
                val serverVersion = ScrcpyServerManager.state.value.localVersion?.removePrefix("v")?.trim()?.ifEmpty { "3.1" } ?: "3.1"
                addLog("正在查询被控端所有摄像头信息 (list_cameras=true)...", LogLevel.INFO)
                val output = connection.executeShell("CLASSPATH=/data/local/tmp/scrcpy-server.jar app_process / com.genymobile.scrcpy.Server $serverVersion list_cameras=true")
                addLog("被控端摄像头列表:\n$output", LogLevel.SUCCESS)
                withContext(Dispatchers.Main) {
                    onResult(if (output.isNotBlank()) output.trim() else "未获取到摄像头信息或设备不支持")
                }
            } catch (e: Exception) {
                addLog("查询摄像头信息失败: ${e.message}", LogLevel.ERROR)
                withContext(Dispatchers.Main) {
                    onResult("查询失败: ${e.message}")
                }
            }
        }
    }

    fun listAvailableCameraSizes(cameraId: String = "", onResult: (String) -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                ensureScrcpyServerPushed()
                val serverVersion = ScrcpyServerManager.state.value.localVersion?.removePrefix("v")?.trim()?.ifEmpty { "3.1" } ?: "3.1"
                val camArg = if (cameraId.isNotBlank()) " camera_id=$cameraId" else ""
                addLog("正在查询被控端摄像头支持的分辨率尺寸 (list_camera_sizes=true$camArg)...", LogLevel.INFO)
                val output = connection.executeShell("CLASSPATH=/data/local/tmp/scrcpy-server.jar app_process / com.genymobile.scrcpy.Server $serverVersion list_camera_sizes=true$camArg")
                addLog("被控端摄像头分辨率列表:\n$output", LogLevel.SUCCESS)
                withContext(Dispatchers.Main) {
                    onResult(if (output.isNotBlank()) output.trim() else "未获取到相机尺寸信息或设备不支持")
                }
            } catch (e: Exception) {
                addLog("查询摄像头尺寸失败: ${e.message}", LogLevel.ERROR)
                withContext(Dispatchers.Main) {
                    onResult("查询失败: ${e.message}")
                }
            }
        }
    }

    data class ScrcpyEncoderInfo(
        val codec: String,         // "h264", "h265", "av1", etc.
        val name: String,          // e.g. "OMX.qcom.video.encoder.avc"
        val isHardware: Boolean = true,
        val isVideo: Boolean = true
    )

    fun listAvailableEncoders(onResult: (List<ScrcpyEncoderInfo>, String) -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                ensureScrcpyServerPushed()
                val serverVersion = ScrcpyServerManager.state.value.localVersion?.removePrefix("v")?.trim()?.ifEmpty { "3.1" } ?: "3.1"
                addLog("正在查询被控端所有编解码器 (list_encoders=true)...", LogLevel.INFO)
                val output = connection.executeShell("CLASSPATH=/data/local/tmp/scrcpy-server.jar app_process / com.genymobile.scrcpy.Server $serverVersion list_encoders=true")
                addLog("被控端编解码器列表:\n$output", LogLevel.SUCCESS)

                val parsed = parseEncoders(output)
                withContext(Dispatchers.Main) {
                    onResult(parsed, output.trim())
                }
            } catch (e: Exception) {
                addLog("查询编码器列表失败: ${e.message}", LogLevel.ERROR)
                withContext(Dispatchers.Main) {
                    onResult(emptyList(), "查询失败: ${e.message}")
                }
            }
        }
    }

    private fun parseEncoders(rawText: String): List<ScrcpyEncoderInfo> {
        val results = mutableListOf<ScrcpyEncoderInfo>()
        val lines = rawText.lines()
        var currentSectionIsVideo = true

        val videoRegex = Regex("""--video-codec=([a-zA-Z0-9_-]+)\s+--video-encoder=['"]?([^'"\s\n]+)['"]?""")
        val audioRegex = Regex("""--audio-codec=([a-zA-Z0-9_-]+)\s+--audio-encoder=['"]?([^'"\s\n]+)['"]?""")

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.contains("video encoders", ignoreCase = true)) {
                currentSectionIsVideo = true
                continue
            } else if (trimmed.contains("audio encoders", ignoreCase = true)) {
                currentSectionIsVideo = false
                continue
            }

            val videoMatch = videoRegex.find(trimmed)
            if (videoMatch != null) {
                val codec = videoMatch.groupValues[1]
                val encoder = videoMatch.groupValues[2]
                val isHw = !encoder.startsWith("c2.android.", ignoreCase = true) && !encoder.startsWith("OMX.google.", ignoreCase = true)
                results.add(ScrcpyEncoderInfo(codec = codec, name = encoder, isHardware = isHw, isVideo = true))
                continue
            }

            val audioMatch = audioRegex.find(trimmed)
            if (audioMatch != null) {
                val codec = audioMatch.groupValues[1]
                val encoder = audioMatch.groupValues[2]
                val isHw = !encoder.startsWith("c2.android.", ignoreCase = true) && !encoder.startsWith("OMX.google.", ignoreCase = true)
                results.add(ScrcpyEncoderInfo(codec = codec, name = encoder, isHardware = isHw, isVideo = false))
                continue
            }

            // Fallback for lines mentioning encoder names directly
            if (trimmed.startsWith("OMX.", ignoreCase = true) || trimmed.startsWith("c2.", ignoreCase = true) || trimmed.contains("encoder", ignoreCase = true)) {
                val tokens = trimmed.split(Regex("""[\s'"]+"""))
                val encoderToken = tokens.find { it.startsWith("OMX.", ignoreCase = true) || it.startsWith("c2.", ignoreCase = true) }
                if (encoderToken != null && results.none { it.name.equals(encoderToken, ignoreCase = true) }) {
                    val codec = when {
                        trimmed.contains("hevc", ignoreCase = true) || trimmed.contains("h265", ignoreCase = true) -> "h265"
                        trimmed.contains("av01", ignoreCase = true) || trimmed.contains("av1", ignoreCase = true) -> "av1"
                        trimmed.contains("avc", ignoreCase = true) || trimmed.contains("h264", ignoreCase = true) -> "h264"
                        else -> "h264"
                    }
                    val isHw = !encoderToken.startsWith("c2.android.", ignoreCase = true) && !encoderToken.startsWith("OMX.google.", ignoreCase = true)
                    results.add(ScrcpyEncoderInfo(codec = codec, name = encoderToken, isHardware = isHw, isVideo = currentSectionIsVideo))
                }
            }
        }
        return results
    }

    fun startMirroring() {
        if (streamingJob?.isActive == true) return
        isExplicitlyStopped = false
        _screenState.value = ScreenState.Connecting
        val cfg = _config.value
        val isCamera = cfg.videoSource.equals("camera", ignoreCase = true)
        addLog(if (isCamera) "开始启动摄像头捕获与画面串流流程..." else "开始启动屏幕投屏流程...", LogLevel.INFO)

        streamingJob = scope.launch(Dispatchers.IO) {
            try {
                if (!isCamera) {
                    // 1. Wake up remote device screen if locked
                    wakeUpScreenInternal()

                    // 2. Get remote native screen resolution
                    fetchRemoteResolution()
                }

                // 3. Push official Genymobile scrcpy-server.jar
                ensureScrcpyServerPushed()

                // 4. Apply initial settings
                applyRemoteSettingsInternal(_config.value, null)

                // Delete any residual overlay_display_devices to avoid floating windows on target device
                try {
                    connection.executeShell("settings delete global overlay_display_devices")
                } catch (_: Exception) {}

                // 5. Calculate stream dimensions
                val maxRes = if (cfg.maxResolution > 0) cfg.maxResolution else 0

                val (renderW, renderH) = if (isCamera) {
                    // 相机镜像模式：Android 手机 Camera2 摄像头传感器硬件输出永远是横向分辨率（Landscape，例如 1920x1080、1280x720 或 4:3 画幅的 1440x1080）。
                    // 绝不能套用手机屏幕的超长竖屏比例（如 1080x2400 或 2.2:1），否则会导致相机画面被极度压缩压扁。
                    if (cfg.cameraSize.isNotBlank()) {
                        val parts = cfg.cameraSize.trim().split("x", "X")
                        val cw = parts.getOrNull(0)?.toIntOrNull() ?: 1920
                        val ch = parts.getOrNull(1)?.toIntOrNull() ?: 1080
                        (cw and 0xFFFE) to (ch and 0xFFFE)
                    } else {
                        val is43 = cfg.cameraAspectRatio.trim().equals("4:3", ignoreCase = true)
                        val targetAspect = if (is43) (4f / 3f) else (16f / 9f)
                        if (maxRes > 0) {
                            val w = maxRes and 0xFFFE
                            val h = ((w / targetAspect).toInt()) and 0xFFFE
                            w to h
                        } else {
                            if (is43) (1440 to 1080) else (1920 to 1080)
                        }
                    }
                } else {
                    val isPortrait = nativeHeight >= nativeWidth
                    val aspect = if (nativeHeight > 0 && nativeWidth > 0) {
                        if (isPortrait) nativeHeight.toFloat() / nativeWidth.toFloat() else nativeWidth.toFloat() / nativeHeight.toFloat()
                    } else 2.2f

                    when {
                        maxRes == 0 -> {
                            val w = if (nativeWidth > 0) nativeWidth else 720
                            val h = if (nativeHeight > 0) nativeHeight else 1600
                            (w and 0xFFFE) to (h and 0xFFFE)
                        }
                        isPortrait -> {
                            val h = maxRes and 0xFFFE
                            val w = (h / aspect).toInt() and 0xFFFE
                            w to h
                        }
                        else -> {
                            val w = maxRes and 0xFFFE
                            val h = (w / aspect).toInt() and 0xFFFE
                            w to h
                        }
                    }
                }

                val cameraParams = if (isCamera) {
                    val sb = StringBuilder(" video_source=camera")
                    if (cfg.cameraId.isNotBlank()) {
                        sb.append(" camera_id=${cfg.cameraId.trim()}")
                    } else if (cfg.cameraFacing.isNotBlank() && cfg.cameraFacing != "any") {
                        sb.append(" camera_facing=${cfg.cameraFacing.lowercase()}")
                    }
                    if (cfg.cameraSize.isNotBlank()) {
                        sb.append(" camera_size=${cfg.cameraSize.trim()}")
                    } else if (cfg.cameraAspectRatio.isNotBlank()) {
                        sb.append(" camera_ar=${cfg.cameraAspectRatio.trim()}")
                    }
                    if (cfg.cameraFps > 0) {
                        sb.append(" camera_fps=${cfg.cameraFps}")
                    }
                    if (cfg.cameraHighSpeed) {
                        sb.append(" camera_high_speed=true")
                    }
                    if (cfg.cameraTorch) {
                        sb.append(" camera_torch=true")
                    }
                    if (cfg.cameraZoom > 1.0f) {
                        sb.append(" camera_zoom=${cfg.cameraZoom}")
                    }
                    sb.toString()
                } else {
                    " video_source=display"
                }

                val serverVersion = ScrcpyServerManager.state.value.localVersion?.removePrefix("v")?.trim()?.ifEmpty { "3.1" } ?: "3.1"
                val isVer4Plus = try {
                    val major = serverVersion.split(".").firstOrNull()?.toIntOrNull() ?: 3
                    major >= 4
                } catch (_: Exception) { false }
                val keepActiveParam = if (cfg.isKeepActive) {
                    if (isVer4Plus) " keep_active=true" else " stay_awake=true"
                } else ""
                val powerOnParam = if (!cfg.isPowerOn) " power_on=false" else ""
                val powerOffOnCloseParam = if (cfg.isPowerOffOnClose) " power_off_on_close=true" else ""

                val audioParam = if (cfg.isAudioEnabled) {
                    if (isCamera) " audio=true audio_codec=raw audio_source=mic" else " audio=true audio_codec=raw audio_source=output"
                } else {
                    " audio=false"
                }
                val codecParam = when (cfg.videoCodec.lowercase()) {
                    "h265", "hevc" -> " video_codec=h265"
                    "av1", "av01" -> " video_codec=av1"
                    else -> " video_codec=h264"
                }
                val encoderParam = if (cfg.videoEncoder.isNotBlank()) " video_encoder=${cfg.videoEncoder.trim()}" else ""

                for (imeFallbackAttempt in 0..1) {
                    if (streamingJob?.isActive != true || isExplicitlyStopped) break

                    val wantsLocalIme = isVirtualDisplayActive.value && !isCamera && cfg.virtualDisplayLocalIme
                    if (wantsLocalIme && imeFallbackAttempt == 0 && remoteSdkInt in 1..28) {
                        addLog("被控端系统版本为 Android SDK $remoteSdkInt（低于 Android 10），不支持 display_ime_policy=local，已自动跳过该参数", LogLevel.WARN)
                    }
                    val applyLocalImePolicy = wantsLocalIme && imeFallbackAttempt == 0 && (remoteSdkInt == 0 || remoteSdkInt >= 29)

                    val displayParam = if (!isCamera) {
                        if (isVirtualDisplayActive.value) {
                            val dpi = if (activeVirtualDpi > 0) activeVirtualDpi else (if (nativeDpi > 0) nativeDpi else 400)
                            val imeParam = if (applyLocalImePolicy) " display_ime_policy=local" else ""
                            " new_display=${activeVirtualWidth}x${activeVirtualHeight}/$dpi vd_system_decorations=false$imeParam"
                        } else " display_id=0"
                    } else ""

                    // scrcpy official parameters:
                    val serverCmd = "CLASSPATH=/data/local/tmp/scrcpy-server.jar app_process / com.genymobile.scrcpy.Server $serverVersion log_level=info max_size=$maxRes video_bit_rate=${cfg.bitrate} max_fps=${cfg.maxFps}$codecParam$encoderParam$cameraParams$keepActiveParam$powerOnParam$powerOffOnCloseParam video_codec_options=i-frame-interval=1 tunnel_forward=true control=true send_dummy_byte=true send_device_meta=true send_frame_meta=true$audioParam cleanup=false$displayParam"
                    addLog("启动官方 scrcpy-server (v$serverVersion, ${cfg.videoCodec}, ${if (isCamera) "Camera" else "Display"}) 进程: $serverCmd", LogLevel.INFO)

                    var serverProcessStream: AdbStream? = null
                    val activeVideoStreamRef = java.util.concurrent.atomic.AtomicReference<AdbStream?>(null)
                    val hasDecodedAnyFrame = java.util.concurrent.atomic.AtomicBoolean(false)
                    val sawEncoderError = java.util.concurrent.atomic.AtomicBoolean(false)
                    val sawImePolicyError = java.util.concurrent.atomic.AtomicBoolean(false)
                    val failedCodecName = java.util.concurrent.atomic.AtomicReference<String?>(null)
                    val sawKilled = java.util.concurrent.atomic.AtomicBoolean(false)
                    val firstServerErrorMsg = java.util.concurrent.atomic.AtomicReference<String?>(null)
                    val serverStdoutEnded = java.util.concurrent.atomic.AtomicBoolean(false)
                    val supportedCodecs = java.util.Collections.synchronizedSet(linkedSetOf<String>())

                    suspend fun awaitStdoutDiagnostics() {
                        for (i in 0 until 10) {
                            if (serverStdoutEnded.get() || (sawEncoderError.get() && sawKilled.get()) || sawImePolicyError.get()) break
                            kotlinx.coroutines.delay(35)
                        }
                    }

                    suspend fun shouldAutoFallbackIme(): Boolean {
                        awaitStdoutDiagnostics()
                        return applyLocalImePolicy &&
                            imeFallbackAttempt == 0 &&
                            !isExplicitlyStopped &&
                            !hasDecodedAnyFrame.get() &&
                            sawImePolicyError.get()
                    }

                    suspend fun resolveServerFailureMessage(defaultMessage: String): String {
                        awaitStdoutDiagnostics()
                        val rawCodec = (failedCodecName.get() ?: cfg.videoCodec).lowercase()
                        val requestedCodecLabel = when {
                            rawCodec.contains("265") || rawCodec.contains("hevc") -> "H.265 (HEVC)"
                            rawCodec.contains("av1") || rawCodec.contains("av01") -> "AV1"
                            rawCodec.contains("264") || rawCodec.contains("avc") -> "H.264"
                            else -> rawCodec.uppercase()
                        }
                        val supportedText = synchronized(supportedCodecs) { supportedCodecs.joinToString(" / ") }
                        val capturedErr = firstServerErrorMsg.get()

                        return when {
                            sawImePolicyError.get() ->
                                "被控端不支持或限制了虚拟屏本地输入法策略 (display_ime_policy=local)，请在虚拟副屏设置中关闭“在虚拟屏内显示输入法”后重试。"
                            sawEncoderError.get() -> {
                                when {
                                    cfg.videoEncoder.isNotBlank() ->
                                        "编码器不兼容：被控端不支持指定的编码器「${cfg.videoEncoder}」${if (supportedText.isNotBlank()) "（对端支持：$supportedText）" else ""}。请在投屏设置中清空自定义编码器或切换为 H.264。"
                                    !requestedCodecLabel.startsWith("H.264") ->
                                        "视频编码不受支持：被控端不支持 $requestedCodecLabel 编码${if (supportedText.isNotBlank()) "（对端支持：$supportedText）" else ""}，导致投屏进程被终止 (Killed)。请在投屏设置中切换为 H.264 后重试。"
                                    else ->
                                        "被控端视频编码器初始化失败（$requestedCodecLabel），可能不支持当前分辨率或帧率，建议在投屏设置中降低分辨率/帧率或切换编码器。"
                                }
                            }
                            capturedErr != null ->
                                "投屏服务端异常：$capturedErr"
                            sawKilled.get() -> {
                                if (!cfg.videoCodec.equals("h264", ignoreCase = true)) {
                                    "投屏进程异常终止 (Killed)：当前选择的 ${cfg.videoCodec.uppercase()} 视频编码可能不被对端设备支持，建议在投屏设置中切换为 H.264 后重试。"
                                } else {
                                    "投屏服务端被系统终止 (Killed)，请查看部署日志排查原因。"
                                }
                            }
                            else -> defaultMessage
                        }
                    }

                    try {
                        serverProcessStream = connection.openStream("shell:$serverCmd")
                        addLog("scrcpy-server 进程启动命令已发送", LogLevel.SUCCESS)

                        val procStream = serverProcessStream
                        scope.launch(Dispatchers.IO) {
                            try {
                                val reader = procStream.asInputStream().bufferedReader(Charsets.UTF_8)
                                while (streamingJob?.isActive == true && !procStream.isClosed) {
                                    val line = reader.readLine() ?: break
                                    if (line.isNotBlank()) {
                                        val trimmed = line.trim()
                                        val isErrorLine = trimmed.contains("ERROR:", ignoreCase = true) ||
                                            trimmed.contains("Exception", ignoreCase = true) ||
                                            trimmed.contains("Failed to initialize", ignoreCase = true) ||
                                            trimmed.equals("Killed", ignoreCase = true)
                                        addLog("[scrcpy-server] $line", if (isErrorLine) LogLevel.ERROR else LogLevel.INFO)

                                        Regex("""Could not create default video encoder for ([a-zA-Z0-9_]+)""", RegexOption.IGNORE_CASE)
                                            .find(trimmed)?.let { m ->
                                                sawEncoderError.set(true)
                                                failedCodecName.set(m.groupValues[1])
                                            }
                                        if (trimmed.contains("Could not create video encoder", ignoreCase = true) ||
                                            trimmed.contains("SurfaceEncoder", ignoreCase = true) ||
                                            (trimmed.contains("MediaCodec", ignoreCase = true) && trimmed.contains("Exception", ignoreCase = true))
                                        ) {
                                            sawEncoderError.set(true)
                                        }
                                        if (trimmed.contains("display_ime_policy", ignoreCase = true) ||
                                            trimmed.contains("Display IME policy", ignoreCase = true) ||
                                            trimmed.contains("setDisplayImePolicy", ignoreCase = true) ||
                                            trimmed.contains("IME policy", ignoreCase = true) ||
                                            trimmed.contains("untrusted virtual display", ignoreCase = true)
                                        ) {
                                            sawImePolicyError.set(true)
                                        }
                                        Regex("""Failed to initialize (video/[a-zA-Z0-9_.-]+)""", RegexOption.IGNORE_CASE)
                                            .find(trimmed)?.let { m ->
                                                sawEncoderError.set(true)
                                                failedCodecName.set(m.groupValues[1])
                                            }
                                        Regex("""--video-codec=([a-zA-Z0-9_]+)""").find(trimmed)?.let { m ->
                                            supportedCodecs.add(m.groupValues[1].uppercase())
                                        }
                                        if (trimmed.equals("Killed", ignoreCase = true)) {
                                            sawKilled.set(true)
                                        }
                                        if (trimmed.contains("[server] ERROR:", ignoreCase = true) && firstServerErrorMsg.get() == null) {
                                            firstServerErrorMsg.set(trimmed.substringAfter("[server] ERROR:").trim())
                                        }

                                        // Parse: "INFO: New display: 1220x2712/240 (id=21)" or "Display: ... (id=...)"
                                        if (line.contains("New display", ignoreCase = true) || line.contains("Display:", ignoreCase = true)) {
                                            val idMatch = Regex("""\(id=(\d+)\)""").find(line)
                                            if (idMatch != null) {
                                                val detectedId = idMatch.groupValues[1].toIntOrNull()
                                                if (detectedId != null && detectedId > 0) {
                                                    virtualDisplayId = detectedId
                                                    addLog("成功捕获并关联系统虚拟显示器 ID: $detectedId", LogLevel.SUCCESS)
                                                    if (isVirtualDisplayActive.value && activeVirtualPackage.isNotBlank()) {
                                                        scope.launch(Dispatchers.IO) {
                                                            launchPackageOnDisplay(activeVirtualPackage, detectedId)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                addLog("[scrcpy-server] 进程输出流关闭: ${e.message}", LogLevel.INFO)
                            } finally {
                                serverStdoutEnded.set(true)
                                if (!isExplicitlyStopped && !hasDecodedAnyFrame.get() &&
                                    (sawEncoderError.get() || sawKilled.get() || sawImePolicyError.get() || firstServerErrorMsg.get() != null)) {
                                    kotlinx.coroutines.delay(80)
                                    try { activeVideoStreamRef.get()?.close() } catch (_: Exception) {}
                                }
                            }
                        }
                    } catch (e: Exception) {
                        addLog("启动 scrcpy-server 命令失败: ${e.message}", LogLevel.ERROR)
                        _screenState.value = ScreenState.Error("启动 scrcpy-server 进程失败: ${e.message}")
                        break
                    }

                    addLog("正在初始化 GPU 硬件 ${cfg.videoCodec.uppercase()} 解码器 (${renderW}x${renderH})...", LogLevel.INFO)

                    var videoStream: AdbStream? = null
                    addLog("正在尝试连接 scrcpy 专属视频通道 (localabstract:scrcpy)...", LogLevel.INFO)
                    for (attempt in 1..20) {
                        if (streamingJob?.isActive != true) break
                        if (serverStdoutEnded.get() && (sawEncoderError.get() || sawKilled.get() || sawImePolicyError.get() || firstServerErrorMsg.get() != null)) break
                        try {
                            videoStream = connection.openStream("localabstract:scrcpy")
                            activeVideoStreamRef.set(videoStream)
                            addLog("成功连接 scrcpy-server 视频 Socket! (尝试第 $attempt 次)", LogLevel.SUCCESS)
                            break
                        } catch (e: Exception) {
                            addLog("等待 scrcpy Socket (尝试 $attempt/20: ${e.message})...", LogLevel.INFO)
                            kotlinx.coroutines.delay(250)
                        }
                    }

                    if (videoStream == null) {
                        if (shouldAutoFallbackIme()) {
                            addLog("被控端拒绝或不支持虚拟屏本地 IME 策略 (display_ime_policy=local)，正自动回退兼容模式启动虚拟副屏...", LogLevel.WARN)
                            try { serverProcessStream.close() } catch (_: Exception) {}
                            kotlinx.coroutines.delay(300)
                            continue
                        }
                        val errMsg = resolveServerFailureMessage("无法连接 scrcpy 视频通道，请点击【查看日志】排查")
                        addLog("投屏失败诊断: $errMsg", LogLevel.ERROR)
                        _screenState.value = ScreenState.Error(errMsg)
                        try { serverProcessStream.close() } catch (_: Exception) {}
                        break
                    }

                var audioStream: AdbStream? = null
                if (cfg.isAudioEnabled) {
                    addLog("音频转发已启用，正在尝试连接 scrcpy 专属音频通道 (localabstract:scrcpy)...", LogLevel.INFO)
                    try {
                        audioStream = connection.openStream("localabstract:scrcpy")
                        addLog("成功连接 scrcpy-server 音频 Socket!", LogLevel.SUCCESS)

                        val aStream = audioStream
                        scope.launch(Dispatchers.IO) {
                            var audioTrack: AudioTrack? = null
                            var audioDecoder: MediaCodec? = null
                            try {
                                val codecIdBuf = ByteArray(4)
                                if (aStream.readFully(codecIdBuf, 0, 4)) {
                                    val codecFourCC = String(codecIdBuf, 0, 4, Charsets.US_ASCII)
                                    val codecClean = codecFourCC.replace("\u0000", "").trim()
                                    
                                    if (codecClean.isEmpty()) {
                                        addLog("被控端未能成功捕获音频，音频流已被禁用", LogLevel.WARN)
                                        return@launch
                                    }

                                    val actualSampleRate = 48000
                                    val actualChannels = 2

                                    addLog("音频流元数据: Codec='$codecClean', 采样率=$actualSampleRate Hz, 声道数=$actualChannels", LogLevel.SUCCESS)
                                    val channelConfig = if (actualChannels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                                    val minBufSize = AudioTrack.getMinBufferSize(actualSampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT)

                                    audioTrack = AudioTrack.Builder()
                                        .setAudioAttributes(
                                            AudioAttributes.Builder()
                                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                                .build()
                                        )
                                        .setAudioFormat(
                                            AudioFormat.Builder()
                                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                                .setSampleRate(actualSampleRate)
                                                .setChannelMask(channelConfig)
                                                .build()
                                        )
                                        .setBufferSizeInBytes(minBufSize.coerceAtLeast(8192) * 4)
                                        .setTransferMode(AudioTrack.MODE_STREAM)
                                        .build()

                                    audioTrack.play()

                                    val isRawPcm = codecClean.equals("RAW", ignoreCase = true) || codecClean.equals("PCM", ignoreCase = true)

                                    if (isRawPcm) {
                                        addLog("AudioTrack 实时音频播放器已初始化 (PCM 16Bit Direct, ${actualSampleRate}Hz)", LogLevel.INFO)
                                        val packetHeaderBuf = ByteArray(12)
                                        while (streamingJob?.isActive == true && !aStream.isClosed) {
                                            if (!aStream.readFully(packetHeaderBuf, 0, 12)) break

                                            val isConfig = (packetHeaderBuf[0].toInt() and 0x80) != 0
                                            var packetSize = 0
                                            for (i in 8..11) {
                                                packetSize = (packetSize shl 8) or (packetHeaderBuf[i].toInt() and 0xFF)
                                            }

                                            if (packetSize in 1..512000) {
                                                val packetBuf = ByteArray(packetSize)
                                                if (!aStream.readFully(packetBuf, 0, packetSize)) break

                                                if (!isConfig) {
                                                    audioTrack.write(packetBuf, 0, packetSize)
                                                }
                                            }
                                        }
                                    } else {
                                        val mimeType = if (codecClean.contains("OPUS", ignoreCase = true)) "audio/opus" else "audio/mp4a-latm"
                                        addLog("初始化 MediaCodec 音频解码器 ($mimeType, ${actualSampleRate}Hz)...", LogLevel.INFO)

                                        val format = MediaFormat.createAudioFormat(mimeType, actualSampleRate, actualChannels)
                                        audioDecoder = MediaCodec.createDecoderByType(mimeType)
                                        audioDecoder.configure(format, null, null, 0)
                                        audioDecoder.start()

                                        val packetHeaderBuf = ByteArray(12)
                                        val bufferInfo = MediaCodec.BufferInfo()

                                        while (streamingJob?.isActive == true && !aStream.isClosed) {
                                            if (!aStream.readFully(packetHeaderBuf, 0, 12)) break

                                            val isConfig = (packetHeaderBuf[0].toInt() and 0x80) != 0
                                            var packetSize = 0
                                            for (i in 8..11) {
                                                packetSize = (packetSize shl 8) or (packetHeaderBuf[i].toInt() and 0xFF)
                                            }

                                            if (packetSize in 1..512000) {
                                                val packetBuf = ByteArray(packetSize)
                                                if (!aStream.readFully(packetBuf, 0, packetSize)) break

                                                val inIndex = audioDecoder.dequeueInputBuffer(10000)
                                                if (inIndex >= 0) {
                                                    val inBuffer = audioDecoder.getInputBuffer(inIndex)
                                                    if (inBuffer != null) {
                                                        inBuffer.clear()
                                                        inBuffer.put(packetBuf)
                                                        val flags = if (isConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
                                                        audioDecoder.queueInputBuffer(inIndex, 0, packetSize, 0, flags)
                                                    }
                                                }

                                                var outIndex = audioDecoder.dequeueOutputBuffer(bufferInfo, 0)
                                                while (outIndex >= 0) {
                                                    val outBuffer = audioDecoder.getOutputBuffer(outIndex)
                                                    if (outBuffer != null && bufferInfo.size > 0) {
                                                        outBuffer.position(bufferInfo.offset)
                                                        outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                                        val chunk = ByteArray(bufferInfo.size)
                                                        outBuffer.get(chunk)
                                                        audioTrack.write(chunk, 0, chunk.size)
                                                    }
                                                    audioDecoder.releaseOutputBuffer(outIndex, false)
                                                    outIndex = audioDecoder.dequeueOutputBuffer(bufferInfo, 0)
                                                }
                                            }
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                addLog("音频流播放发生错误: ${e.message}", LogLevel.WARN)
                            } finally {
                                try {
                                    audioDecoder?.stop()
                                    audioDecoder?.release()
                                } catch (_: Exception) {}
                                try {
                                    audioTrack?.stop()
                                    audioTrack?.release()
                                } catch (_: Exception) {}
                                try { aStream.close() } catch (_: Exception) {}
                            }
                        }
                    } catch (e: Exception) {
                        addLog("连接 scrcpy 音频 Socket 异常: ${e.message}", LogLevel.WARN)
                    }
                }

                addLog("正在尝试连接 scrcpy 控制通道 (localabstract:scrcpy)...", LogLevel.INFO)
                for (attempt in 1..25) {
                    if (streamingJob?.isActive != true) break
                    try {
                        val ctrl = connection.openStream("localabstract:scrcpy")
                        controlStream = ctrl
                        multiTouchController.ensureWorkerActive()
                        addLog("成功连接 scrcpy-server 控制 Socket! (尝试第 $attempt 次)", LogLevel.SUCCESS)
                        if (cfg.isScreenOff && !isCamera) {
                            try {
                                ctrl.write(byteArrayOf(10, 0)) // 10 = SET_SCREEN_POWER_MODE, 0 = POWER_MODE_OFF
                                addLog("已通过控制通道发送熄屏指令 (SET_SCREEN_POWER_MODE=0)", LogLevel.INFO)
                            } catch (_: Exception) {}
                        }
                        if (isVirtualDisplayActive.value && activeVirtualPackage.isNotBlank()) {
                            scope.launch(Dispatchers.IO) {
                                kotlinx.coroutines.delay(200)
                                launchPackageOnDisplay(activeVirtualPackage, virtualDisplayId)
                            }
                        }
                        break
                    } catch (e: Exception) {
                        if (attempt == 25) {
                            addLog("连接 scrcpy 控制 Socket 最终失败: ${e.message}", LogLevel.ERROR)
                        } else {
                            kotlinx.coroutines.delay(200)
                        }
                    }
                }

                val stream = videoStream
                addLog("开始对齐 scrcpy Socket 握手头...", LogLevel.INFO)

                // 1. Read 1 dummy connection byte sent by scrcpy server
                val dummyBuf = ByteArray(1)
                if (!stream.readFully(dummyBuf, 0, 1)) {
                    try { stream.close() } catch (_: Exception) {}
                    try { audioStream?.close() } catch (_: Exception) {}
                    try { controlStream?.close() } catch (_: Exception) {}
                    controlStream = null
                    try { serverProcessStream?.close() } catch (_: Exception) {}
                    if (shouldAutoFallbackIme()) {
                        addLog("被控端拒绝或不支持虚拟屏本地 IME 策略 (display_ime_policy=local)，正自动回退兼容模式启动虚拟副屏...", LogLevel.WARN)
                        kotlinx.coroutines.delay(300)
                        continue
                    }
                    val errMsg = resolveServerFailureMessage("连接 scrcpy 失败: 握手中断")
                    addLog("读取 scrcpy Dummy 握手字节失败 -> $errMsg", LogLevel.ERROR)
                    _screenState.value = ScreenState.Error(errMsg)
                    break
                }
                addLog("已成功对齐 Socket 握手字节: 0x${String.format("%02X", dummyBuf[0])}", LogLevel.INFO)

                // 2. Read 64 bytes device name
                addLog("开始读取 scrcpy 64 字节设备头...", LogLevel.INFO)
                val deviceHeaderBuf = ByteArray(64)
                if (!stream.readFully(deviceHeaderBuf, 0, 64)) {
                    try { stream.close() } catch (_: Exception) {}
                    try { audioStream?.close() } catch (_: Exception) {}
                    try { controlStream?.close() } catch (_: Exception) {}
                    controlStream = null
                    try { serverProcessStream?.close() } catch (_: Exception) {}
                    if (shouldAutoFallbackIme()) {
                        addLog("被控端拒绝或不支持虚拟屏本地 IME 策略 (display_ime_policy=local)，正自动回退兼容模式启动虚拟副屏...", LogLevel.WARN)
                        kotlinx.coroutines.delay(300)
                        continue
                    }
                    val errMsg = resolveServerFailureMessage("读取 scrcpy 设备头失败")
                    addLog("读取 scrcpy 设备头失败 (Socket 已关闭) -> $errMsg", LogLevel.ERROR)
                    _screenState.value = ScreenState.Error(errMsg)
                    break
                }

                val deviceName = String(deviceHeaderBuf, Charsets.UTF_8).trim { it <= ' ' || it == '\u0000' }
                addLog("读取设备头成功! 设备名称: $deviceName", LogLevel.SUCCESS)

                // 3. Read 4 bytes video codec FourCC (scrcpy v2.x / v3.x / v4.x sends 4-byte FourCC: "h264", "h265", "av01")
                addLog("开始读取 scrcpy 视频流 Codec 元数据 (4 字节 FourCC)...", LogLevel.INFO)
                val codecHeaderBuf = ByteArray(4)
                if (!stream.readFully(codecHeaderBuf, 0, 4)) {
                    try { stream.close() } catch (_: Exception) {}
                    try { audioStream?.close() } catch (_: Exception) {}
                    try { controlStream?.close() } catch (_: Exception) {}
                    controlStream = null
                    try { serverProcessStream?.close() } catch (_: Exception) {}
                    if (shouldAutoFallbackIme()) {
                        addLog("被控端拒绝或不支持虚拟屏本地 IME 策略 (display_ime_policy=local)，正自动回退兼容模式启动虚拟副屏...", LogLevel.WARN)
                        kotlinx.coroutines.delay(300)
                        continue
                    }
                    val errMsg = resolveServerFailureMessage("读取 scrcpy 视频元数据失败")
                    addLog("读取 scrcpy 视频元数据失败 -> $errMsg", LogLevel.ERROR)
                    _screenState.value = ScreenState.Error(errMsg)
                    break
                }

                val codecId = ((codecHeaderBuf[0].toInt() and 0xFF) shl 24) or
                              ((codecHeaderBuf[1].toInt() and 0xFF) shl 16) or
                              ((codecHeaderBuf[2].toInt() and 0xFF) shl 8) or
                              (codecHeaderBuf[3].toInt() and 0xFF)

                val codecFourCC = String(codecHeaderBuf, 0, 4, Charsets.US_ASCII)
                val codecClean = codecFourCC.replace("\u0000", "").trim()
                val codecHex = String.format("%08X", codecId)
                addLog("视频元数据解析成功: Codec='$codecClean' (0x$codecHex)", LogLevel.SUCCESS)

                val mimeType = when {
                    codecClean.contains("h265", ignoreCase = true) || codecClean.contains("hevc", ignoreCase = true) -> MediaFormat.MIMETYPE_VIDEO_HEVC
                    codecClean.contains("av01", ignoreCase = true) || codecClean.contains("av1", ignoreCase = true) -> "video/av01"
                    else -> MediaFormat.MIMETYPE_VIDEO_AVC
                }

                val actualW = renderW and 0xFFFE
                val actualH = renderH and 0xFFFE

                remoteWidth = actualW
                remoteHeight = actualH

                val displayW = if (cfg.maxResolution == 0 && nativeWidth > 0 && !isCamera) nativeWidth else actualW
                val displayH = if (cfg.maxResolution == 0 && nativeHeight > 0 && !isCamera) nativeHeight else actualH

                _screenState.value = ScreenState.Streaming(
                    width = displayW,
                    height = displayH,
                    fps = 0f,
                    latencyMs = 12L
                )

                addLog("视频解码器准备就绪 (${actualW}x${actualH}, $mimeType)，等待 UI 渲染 Surface...", LogLevel.INFO)

                var waitCount = 0
                while (activeSurface == null && streamingJob?.isActive == true && waitCount < 50) {
                    kotlinx.coroutines.delay(100)
                    waitCount++
                }

                val surface = activeSurface
                if (surface == null || !surface.isValid) {
                    addLog("未能获取到有效的 UI 渲染 Surface", LogLevel.ERROR)
                    _screenState.value = ScreenState.Error("UI 渲染 Surface 准备超时")
                    try { stream.close() } catch (_: Exception) {}
                    try { serverProcessStream?.close() } catch (_: Exception) {}
                    break
                }

                var frameCount = 0
                var lastFpsTime = System.currentTimeMillis()
                var currentFps = 30f

                val effectiveBufferMs = if (cfg.isVideoBufferEnabled) cfg.videoBufferMs.coerceIn(10, 200) else 0
                val decoder = H264StreamDecoder(
                    surface = surface,
                    width = actualW,
                    height = actualH,
                    mimeType = mimeType,
                    videoBufferMs = effectiveBufferMs,
                    onVideoSizeChanged = { newW, newH ->
                        val fixedW = newW and 0xFFFE
                        val fixedH = newH and 0xFFFE
                        if (fixedW > 0 && fixedH > 0 && (fixedW != remoteWidth || fixedH != remoteHeight)) {
                            addLog("检测到视频流动态分辨率/屏幕方向变更: ${fixedW}x${fixedH}", LogLevel.INFO)
                            remoteWidth = fixedW
                            remoteHeight = fixedH
                            if (!isCamera) {
                                nativeWidth = fixedW
                                nativeHeight = fixedH
                            }
                            _screenState.value = ScreenState.Streaming(
                                width = fixedW,
                                height = fixedH,
                                fps = currentFps,
                                latencyMs = 12L
                            )
                        }
                    },
                    onFrameRendered = {
                        frameCount++
                        val now = System.currentTimeMillis()
                        val timeDiff = now - lastFpsTime
                        if (timeDiff >= 1000) {
                            currentFps = (frameCount * 1000f) / timeDiff
                            frameCount = 0
                            lastFpsTime = now
                        }

                        val curDisplayW = if (remoteWidth > 0) remoteWidth else (if (isCamera) actualW else nativeWidth)
                        val curDisplayH = if (remoteHeight > 0) remoteHeight else (if (isCamera) actualH else nativeHeight)

                        _screenState.value = ScreenState.Streaming(
                            width = curDisplayW,
                            height = curDisplayH,
                            fps = currentFps,
                            latencyMs = 12L
                        )
                    },
                    logger = { msg, lvl ->
                        addLog(msg, lvl)
                    }
                )
                currentDecoder = decoder
                val isDecoderStarted = decoder.start()
                if (!isDecoderStarted) {
                    addLog("视频解码器启动失败，无法进行实时画面渲染", LogLevel.ERROR)
                    _screenState.value = ScreenState.Error("视频解码器启动失败，建议在设置中切换视频编码为 H.264 或调整分辨率")
                    try { stream.close() } catch (_: Exception) {}
                    try { audioStream?.close() } catch (_: Exception) {}
                    try { serverProcessStream?.close() } catch (_: Exception) {}
                    break
                }

                addLog("GPU 解码器已成功绑定 Surface (${actualW}x${actualH}, $mimeType)，开始画面实时渲染！", LogLevel.SUCCESS)

                val packetHeaderBuf = ByteArray(12)
                var packetCount = 0

                try {
                    while (connection.isConnected && streamingJob?.isActive == true && !stream.isClosed) {
                        if (!stream.readFully(packetHeaderBuf, 0, 12)) break

                        // Check if MSB (Bit 63) is 1 -> Session Packet (Dimensions change/announcement, NO payload data!)
                        val isSession = (packetHeaderBuf[0].toInt() and 0x80) != 0
                        if (isSession) {
                            var sWidth = 0
                            for (i in 4..7) {
                                sWidth = (sWidth shl 8) or (packetHeaderBuf[i].toInt() and 0xFF)
                            }
                            var sHeight = 0
                            for (i in 8..11) {
                                sHeight = (sHeight shl 8) or (packetHeaderBuf[i].toInt() and 0xFF)
                            }
                            if (sWidth > 0 && sHeight > 0) {
                                val adjW = sWidth and 0xFFFE
                                val adjH = sHeight and 0xFFFE
                                remoteWidth = adjW
                                remoteHeight = adjH
                                nativeWidth = adjW
                                nativeHeight = adjH
                                _screenState.value = ScreenState.Streaming(
                                    width = adjW,
                                    height = adjH,
                                    fps = currentFps,
                                    latencyMs = 12L
                                )
                                addLog("收到 scrcpy Session 配置帧: 远程视频流动态分辨率更新为 ${adjW}x${adjH}", LogLevel.SUCCESS)
                            }
                            // Session packet has NO payload data, continue to next 12-byte header!
                            continue
                        }

                        // Media packet:
                        // SC_PACKET_FLAG_CONFIG = (1ULL << 62)
                        // SC_PACKET_FLAG_KEY_FRAME = (1ULL << 61)
                        // SC_PACKET_PTS_MASK = low 61 bits
                        var ptsAndFlags = 0L
                        for (i in 0..7) {
                            ptsAndFlags = (ptsAndFlags shl 8) or (packetHeaderBuf[i].toLong() and 0xFFL)
                        }

                        var packetSize = 0
                        for (i in 8..11) {
                            packetSize = (packetSize shl 8) or (packetHeaderBuf[i].toInt() and 0xFF)
                        }

                        val isConfig = (ptsAndFlags and (1L shl 62)) != 0L
                        val isKeyFrame = (ptsAndFlags and (1L shl 61)) != 0L
                        val rawPts = ptsAndFlags and ((1L shl 61) - 1)

                        if (packetSize > 0 && packetSize < 10 * 1024 * 1024) {
                            val packetBuf = ByteArray(packetSize)
                            if (!stream.readFully(packetBuf, 0, packetSize)) break

                            packetCount++
                            hasDecodedAnyFrame.set(true)
                            if (packetCount <= 5 || packetCount % 60 == 0) {
                                val prefixHex = packetBuf.take(8).joinToString(" ") { String.format("%02X", it) }
                                val ptsHex = String.format("%016X", ptsAndFlags)
                                addLog("解包视频帧 #$packetCount: 长度=$packetSize, Config=$isConfig, KeyFrame=$isKeyFrame, PTS=$rawPts (0x$ptsHex), 前缀=[$prefixHex]", LogLevel.INFO)
                            }

                            decoder.decodeChunk(packetBuf, 0, packetSize, isConfig, isKeyFrame, rawPts)
                        }
                    }
                    if (!isExplicitlyStopped && packetCount == 0 &&
                        (sawEncoderError.get() || sawKilled.get() || sawImePolicyError.get() || firstServerErrorMsg.get() != null)) {
                        if (!shouldAutoFallbackIme()) {
                            val errMsg = resolveServerFailureMessage("视频流未收到有效帧即中断")
                            addLog("投屏未收到任何视频帧即断开 -> $errMsg", LogLevel.ERROR)
                            _screenState.value = ScreenState.Error(errMsg)
                        }
                    }
                } catch (e: Exception) {
                    if (!isExplicitlyStopped) {
                        addLog("视频传输中断: ${e.message}", LogLevel.WARN)
                        if (packetCount == 0 && (sawEncoderError.get() || sawKilled.get() || sawImePolicyError.get() || firstServerErrorMsg.get() != null)) {
                            if (!shouldAutoFallbackIme()) {
                                val errMsg = resolveServerFailureMessage("视频传输中断: ${e.message}")
                                addLog("投屏失败诊断: $errMsg", LogLevel.ERROR)
                                _screenState.value = ScreenState.Error(errMsg)
                            }
                        }
                    }
                } finally {
                    currentDecoder = null
                    try { decoder.stop() } catch (_: Exception) {}
                    try { videoStream.close() } catch (_: Exception) {}
                    try { audioStream?.close() } catch (_: Exception) {}
                    try { serverProcessStream?.close() } catch (_: Exception) {}
                }

                if (shouldAutoFallbackIme()) {
                    try { controlStream?.close() } catch (_: Exception) {}
                    controlStream = null
                    addLog("被控端拒绝或不支持虚拟屏本地 IME 策略 (display_ime_policy=local)，正自动回退兼容模式重新启动虚拟副屏...", LogLevel.WARN)
                    kotlinx.coroutines.delay(300)
                    continue
                }
                break
                }
            } catch (e: Throwable) {
                if (!isExplicitlyStopped && e !is kotlinx.coroutines.CancellationException) {
                    addLog("投屏启动出现严重错误: ${e.message}", LogLevel.ERROR)
                    _screenState.value = ScreenState.Error(e.message ?: "Screen mirroring failed")
                }
            } finally {
                if (isExplicitlyStopped || _screenState.value !is ScreenState.Error) {
                    _screenState.value = ScreenState.Idle
                }
            }
        }
    }

    private suspend fun ensureScrcpyServerPushed() {
        if (context == null) {
            addLog("未传递 Context，跳过 scrcpy-server.jar 部署检查", LogLevel.WARN)
            return
        }
        val localFile = ScrcpyServerManager.getServerFile(context)
        if (!localFile.exists() || localFile.length() <= 0) {
            addLog("未检测到本地 scrcpy-server.jar，请先在投屏设置面板中下载组件", LogLevel.ERROR)
            throw Exception("本地尚未下载 scrcpy-server 组件，请在下方点击【立即下载】")
        }

        val localSize = localFile.length()
        val localSizeStr = localSize.toString()
        val sizeFormatted = ScrcpyServerManager.formatSize(localSize)

        addLog("检查被控端 /data/local/tmp/scrcpy-server.jar 状态 (本地文件大小: $sizeFormatted, $localSize 字节)...", LogLevel.INFO)
        try {
            val check = connection.executeShell("ls -l /data/local/tmp/scrcpy-server.jar").trim()
            if (check.contains("scrcpy-server.jar") && check.contains(localSizeStr)) {
                addLog("被控端已存在 scrcpy-server.jar (校验通过: $sizeFormatted)", LogLevel.SUCCESS)
                return
            }
        } catch (_: Exception) {}

        try {
            addLog("开始使用 ADB SYNC 原生协议高速推送 scrcpy-server.jar ($sizeFormatted)...", LogLevel.INFO)
            val syncClient = AdbSyncClient(connection)
            localFile.inputStream().use { input ->
                syncClient.pushFile(input, "/data/local/tmp/scrcpy-server.jar") { sent ->
                    val pct = if (localSize > 0) ((sent.toFloat() / localSize) * 100).toInt().coerceIn(0, 100) else 0
                    if (pct % 25 == 0 || sent == localSize) {
                        addLog("AdbSync 推送进度: $pct% ($sent / $localSize 字节)", LogLevel.INFO)
                    }
                }
            }

            connection.executeShell("chmod 755 /data/local/tmp/scrcpy-server.jar")

            val checkResult = connection.executeShell("ls -l /data/local/tmp/scrcpy-server.jar").trim()
            if (checkResult.contains("scrcpy-server.jar") && checkResult.contains(localSizeStr)) {
                addLog("成功完成 scrcpy-server.jar 部署并校验通过 (大小: $sizeFormatted)！", LogLevel.SUCCESS)
            } else {
                addLog("部署完成，文件检查返回: $checkResult", LogLevel.WARN)
            }
        } catch (e: Exception) {
            addLog("推送 scrcpy-server.jar 发生异常: ${e.message}", LogLevel.ERROR)
            throw e
        }
    }

    suspend fun fetchRemoteResolution() {
        try {
            addLog("正在查询被控端原生物理屏幕分辨率与 DPI...", LogLevel.INFO)
            val output = connection.executeShell("wm size")
            val regex = Regex("(\\d+)[xX](\\d+)")
            val matches = regex.findAll(output).toList()
            if (matches.isNotEmpty()) {
                val (w, h) = matches.last().destructured
                nativeWidth = w.toInt()
                nativeHeight = h.toInt()
                remoteWidth = nativeWidth
                remoteHeight = nativeHeight
                addLog("成功识别被控端原生物理屏幕分辨率: ${nativeWidth}x${nativeHeight}", LogLevel.SUCCESS)
            }
            val densityOut = connection.executeShell("wm density")
            val densityMatch = Regex("""Override density:\s*(\d+)""").find(densityOut)
                ?: Regex("""Physical density:\s*(\d+)""").find(densityOut)
                ?: Regex("""density:\s*(\d+)""", RegexOption.IGNORE_CASE).find(densityOut)
            val d = densityMatch?.groupValues?.get(1)?.toIntOrNull()
            if (d != null && d > 0) {
                nativeDpi = d
                addLog("成功识别被控端物理屏幕 DPI: $nativeDpi", LogLevel.SUCCESS)
            }
            val sdkOut = connection.executeShell("getprop ro.build.version.sdk").trim()
            sdkOut.toIntOrNull()?.let { sdk ->
                if (sdk > 0) {
                    remoteSdkInt = sdk
                }
            }
        } catch (e: Exception) {
            nativeWidth = 1080
            nativeHeight = 2400
            remoteWidth = 1080
            remoteHeight = 2400
            nativeDpi = 400
            addLog("识别被控端分辨率与 DPI 失败，使用默认 1080x2400 (400 DPI)", LogLevel.WARN)
        }
    }

    private suspend fun findLatestVirtualDisplayId(): Int {
        try {
            val dumpsysOut = connection.executeShell("dumpsys display")
            val ids = Regex("""(?:Display id|displayId)=(\d+)""").findAll(dumpsysOut)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .filter { it > 0 }
                .toList()
            if (ids.isNotEmpty()) {
                val maxId = ids.maxOrNull() ?: -1
                if (maxId > 0) {
                    addLog("通过 dumpsys 查询到虚拟屏幕 ID: $maxId", LogLevel.INFO)
                    return maxId
                }
            }
        } catch (_: Exception) {}
        return -1
    }

    private var lastLaunchPkg: String = ""
    private var lastLaunchTime: Long = 0L

    suspend fun launchPackageOnDisplay(pkg: String, displayId: Int) {
        if (pkg.isBlank()) return

        // Debounce: prevent duplicate spam launches within 2000ms for the same package
        val now = System.currentTimeMillis()
        if (pkg == lastLaunchPkg && (now - lastLaunchTime < 2000L)) {
            return
        }
        lastLaunchPkg = pkg
        lastLaunchTime = now

        try {
            val targetDisplayStr = if (displayId > 0) "屏幕 $displayId" else "虚拟副屏"
            addLog("正在 $targetDisplayStr 启动目标应用: $pkg ...", LogLevel.INFO)

            var controlSuccess = false
            // 1. Wait up to 3 seconds for scrcpy control stream if it's currently connecting
            for (i in 1..15) {
                val stream = controlStream
                if (stream != null && !stream.isClosed && isVirtualDisplayActive.value) {
                    try {
                        val pkgBytes = pkg.toByteArray(Charsets.UTF_8)
                        if (pkgBytes.size <= 255) {
                            val packet = ByteArray(pkgBytes.size + 2)
                            packet[0] = 16 // TYPE_START_APP
                            packet[1] = pkgBytes.size.toByte()
                            System.arraycopy(pkgBytes, 0, packet, 2, pkgBytes.size)
                            stream.write(packet)
                            controlSuccess = true
                            addLog("已通过 scrcpy 专属控制通道成功发送启动指令: $pkg", LogLevel.SUCCESS)
                            break
                        }
                    } catch (e: Exception) {
                        addLog("通过 scrcpy 控制通道发送启动指令失败: ${e.message}", LogLevel.WARN)
                    }
                }
                if (streamingJob?.isActive != true) break
                kotlinx.coroutines.delay(200)
            }

            // 2. If a valid displayId is detected (displayId > 0), also perform ADB shell launch
            if (displayId > 0) {
                try {
                    val resolveOut = connection.executeShell("cmd package resolve-activity --brief $pkg")
                    val mainActivity = resolveOut.lineSequence()
                        .map { it.trim() }
                        .firstOrNull { it.contains("/") && !it.startsWith("No activity") }

                    if (mainActivity != null) {
                        // Launch with FLAG_ACTIVITY_NEW_TASK (0x10000000) and FLAG_ACTIVITY_MULTIPLE_TASK (0x08000000)
                        val startRes = connection.executeShell("am start --display $displayId -n $mainActivity -f 0x18000000").trim()
                        if (startRes.contains("SecurityException", ignoreCase = true) || startRes.contains("Error", ignoreCase = true)) {
                            // Virtual display permission restrictions on Android 10+ (Xiaomi/HyperOS)
                            val firstLine = startRes.lines().firstOrNull() ?: startRes
                            addLog("am start 提示安全限制 ($firstLine)，已由 scrcpy 宿主通道完成调起", LogLevel.INFO)
                            val cmdRes = connection.executeShell("cmd activity start-activity --display $displayId -n $mainActivity").trim()
                            if (!cmdRes.contains("SecurityException", ignoreCase = true) && !cmdRes.contains("Error", ignoreCase = true)) {
                                addLog("通过 cmd activity 成功启动 Activity: $mainActivity", LogLevel.SUCCESS)
                            }
                        } else {
                            addLog("在屏幕 $displayId 启动 Activity: $mainActivity 成功 ($startRes)", LogLevel.SUCCESS)
                        }
                    } else if (!controlSuccess) {
                        val monkeyRes = connection.executeShell("monkey -p $pkg -c android.intent.category.LAUNCHER 1").trim()
                        addLog("通过 monkey 启动应用: $pkg ($monkeyRes)", LogLevel.INFO)
                    }
                } catch (e: Exception) {
                    addLog("ADB shell 辅助启动发生异常: ${e.message}", LogLevel.WARN)
                }
            } else if (!controlSuccess) {
                addLog("scrcpy 控制通道尚未就绪，且未获取到明确的虚拟屏幕 ID", LogLevel.WARN)
            }
        } catch (e: Exception) {
            addLog("启动应用发生异常: ${e.message}", LogLevel.WARN)
        }
    }

    private var keepActiveJob: Job? = null

    private fun startKeepActiveLoop() {
        stopKeepActiveLoop()
        if (!_config.value.isKeepActive || _config.value.isScreenOff) return
        keepActiveJob = scope.launch(Dispatchers.IO) {
            while (isActive && streamingJob?.isActive == true && _config.value.isKeepActive && !_config.value.isScreenOff) {
                // 每隔 12 秒向被控端注入一次唤醒/用户活动信号 (KEYCODE_WAKEUP 224)，无需插电亦可重置休眠倒计时保持在线活跃
                try {
                    val stream = controlStream
                    if (stream != null && !stream.isClosed) {
                        val buf = ByteArray(14)
                        buf[0] = 0 // TYPE_INJECT_KEYCODE
                        buf[1] = 0 // DOWN
                        buf[2] = 0
                        buf[3] = 0
                        buf[4] = 0
                        buf[5] = 224.toByte() // KEYCODE_WAKEUP (224)
                        stream.write(buf)
                        buf[1] = 1 // UP
                        stream.write(buf)
                    } else {
                        connection.executeShell("input keyevent 224")
                    }
                } catch (_: Exception) {}
                kotlinx.coroutines.delay(12000L)
            }
        }
    }

    private fun stopKeepActiveLoop() {
        keepActiveJob?.cancel()
        keepActiveJob = null
    }

    private suspend fun applyRemoteSettingsInternal(config: ScrcpyConfig, oldConfig: ScrcpyConfig?) {
        try {
            if (oldConfig == null) {
                connection.executeShell("wm size reset")
            }

            // Handle Keep Active (保持活跃/阻止休眠 --keep-active)
            if (config.isKeepActive && (oldConfig == null || !oldConfig.isKeepActive)) {
                addLog("启用被控端保持活跃 (keep-active: 即使未插电亦阻止休眠)...", LogLevel.INFO)
                connection.executeShell("svc power stayon true")
                startKeepActiveLoop()
            } else if (!config.isKeepActive && oldConfig?.isKeepActive == true && !config.isScreenOff) {
                addLog("关闭被控端保持活跃...", LogLevel.INFO)
                stopKeepActiveLoop()
                connection.executeShell("svc power stayon false")
            }

            // Screen Off 与 Keep Active 的协调
            if (config.isScreenOff && oldConfig?.isScreenOff == false) {
                stopKeepActiveLoop()
            } else if (!config.isScreenOff && oldConfig?.isScreenOff == true && config.isKeepActive) {
                startKeepActiveLoop()
            }

            // Handle Screen Off (熄屏控制 --turn-screen-off)
            if (config.isScreenOff && (oldConfig == null || !oldConfig.isScreenOff)) {
                addLog("开启被控端熄屏控制 (关闭屏幕亮屏但保持投屏连接)...", LogLevel.INFO)
                // 1. Send scrcpy control message SET_SCREEN_POWER_MODE (0 = POWER_MODE_OFF)
                val stream = controlStream
                if (stream != null && !stream.isClosed) {
                    try {
                        stream.write(byteArrayOf(10, 0))
                    } catch (_: Exception) {}
                }
                addLog("已熄灭被控端屏幕", LogLevel.SUCCESS)
            } else if (!config.isScreenOff && oldConfig?.isScreenOff == true) {
                addLog("恢复被控端屏幕亮屏...", LogLevel.INFO)
                val stream = controlStream
                if (stream != null && !stream.isClosed) {
                    try {
                        stream.write(byteArrayOf(10, 2)) // 2 = POWER_MODE_NORMAL
                    } catch (_: Exception) {}
                }
                if (!config.isKeepActive) {
                    connection.executeShell("svc power stayon false")
                }
                addLog("已恢复被控端亮屏", LogLevel.SUCCESS)
            }
        } catch (e: Exception) {
            addLog("应用远端设置异常: ${e.message}", LogLevel.WARN)
        }
    }

    private fun applyRemoteSettings(config: ScrcpyConfig, oldConfig: ScrcpyConfig?) {
        scope.launch(Dispatchers.IO) {
            applyRemoteSettingsInternal(config, oldConfig)
        }
    }

    fun stopMirroring() {
        isExplicitlyStopped = true
        addLog("停止屏幕投屏...", LogLevel.INFO)
        stopKeepActiveLoop()
        val wasScreenOff = _config.value.isScreenOff
        val stream = controlStream
        if (wasScreenOff && stream != null && !stream.isClosed) {
            try {
                stream.write(byteArrayOf(10, 2)) // restore screen power
            } catch (_: Exception) {}
        }

        streamingJob?.cancel()
        streamingJob = null
        try { controlStream?.close() } catch (_: Exception) {}
        controlStream = null
        isFullscreen.value = false
        _screenState.value = ScreenState.Idle

        scope.launch(Dispatchers.IO) {
            try {
                connection.executeShell("wm size reset")
                if (virtualDisplayId > 0) {
                    virtualDisplayId = -1
                }
                if (_config.value.isKeepActive || wasScreenOff) {
                    connection.executeShell("svc power stayon false")
                }
                if (_config.value.isPowerOffOnClose) {
                    addLog("退出投屏，执行关闭屏幕 (--power-off-on-close)...", LogLevel.INFO)
                    connection.executeShell("input keyevent 26")
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun injectTouchEvent(
        action: Int,
        pointerId: Long,
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        pressure: Float = 1.0f,
        actionButton: Int = 0,
        buttons: Int = 0
    ) {
        val stream = controlStream
        if (stream != null && !stream.isClosed) {
            val buffer = ByteArray(32)
            buffer[0] = 2 // TYPE_INJECT_TOUCH_EVENT

            // 1. Action (1 byte)
            buffer[1] = (action and 0xFF).toByte()

            // 2. PointerId (8 bytes, uint64_t big-endian)
            for (i in 0..7) {
                buffer[2 + i] = ((pointerId ushr ((7 - i) * 8)) and 0xFFL).toByte()
            }

            // 3. Position.x (4 bytes, int32 big-endian)
            buffer[10] = ((x ushr 24) and 0xFF).toByte()
            buffer[11] = ((x ushr 16) and 0xFF).toByte()
            buffer[12] = ((x ushr 8) and 0xFF).toByte()
            buffer[13] = (x and 0xFF).toByte()

            // 4. Position.y (4 bytes, int32 big-endian)
            buffer[14] = ((y ushr 24) and 0xFF).toByte()
            buffer[15] = ((y ushr 16) and 0xFF).toByte()
            buffer[16] = ((y ushr 8) and 0xFF).toByte()
            buffer[17] = (y and 0xFF).toByte()

            // 5. Screen Width (2 bytes, uint16 big-endian)
            buffer[18] = ((screenWidth ushr 8) and 0xFF).toByte()
            buffer[19] = (screenWidth and 0xFF).toByte()

            // 6. Screen Height (2 bytes, uint16 big-endian)
            buffer[20] = ((screenHeight ushr 8) and 0xFF).toByte()
            buffer[21] = (screenHeight and 0xFF).toByte()

            // 7. Pressure (2 bytes, fixed-point u16fp)
            val pressureU16 = if (pressure <= 0f) 0 else if (pressure >= 1f) 0xFFFF else (pressure * 0xFFFF).toInt()
            buffer[22] = ((pressureU16 ushr 8) and 0xFF).toByte()
            buffer[23] = (pressureU16 and 0xFF).toByte()

            // 8. Action button (4 bytes, uint32 big-endian)
            buffer[24] = ((actionButton ushr 24) and 0xFF).toByte()
            buffer[25] = ((actionButton ushr 16) and 0xFF).toByte()
            buffer[26] = ((actionButton ushr 8) and 0xFF).toByte()
            buffer[27] = (actionButton and 0xFF).toByte()

            // 9. Buttons (4 bytes, uint32 big-endian)
            buffer[28] = ((buttons ushr 24) and 0xFF).toByte()
            buffer[29] = ((buttons ushr 16) and 0xFF).toByte()
            buffer[30] = ((buttons ushr 8) and 0xFF).toByte()
            buffer[31] = (buttons and 0xFF).toByte()

            try {
                stream.write(buffer)
            } catch (_: Exception) {
                // Fallback if writing failed
                sendFallbackTouchEvent(action, x, y)
            }
        } else {
            sendFallbackTouchEvent(action, x, y)
        }
    }

    private fun sendFallbackTouchEvent(action: Int, x: Int, y: Int) {
        scope.launch(Dispatchers.IO) {
            try {
                val actionStr = when (action) {
                    0 -> "DOWN"
                    1 -> "UP"
                    2 -> "MOVE"
                    5 -> "DOWN"
                    6 -> "UP"
                    else -> "MOVE"
                }
                val realX = if (remoteWidth > 0 && remoteHeight > 0 && nativeWidth > 0 && nativeHeight > 0) {
                    ((x.toFloat() / remoteWidth.toFloat()) * nativeWidth).toInt().coerceIn(0, nativeWidth - 1)
                } else x
                val realY = if (remoteHeight > 0 && nativeHeight > 0 && remoteWidth > 0 && nativeWidth > 0) {
                    ((y.toFloat() / remoteHeight.toFloat()) * nativeHeight).toInt().coerceIn(0, nativeHeight - 1)
                } else y

                val displayArg = if (virtualDisplayId > 0) " -d $virtualDisplayId" else ""
                connection.executeShell("input$displayArg motionevent $actionStr $realX $realY")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun sendTap(x: Int, y: Int) {
        val stream = controlStream
        val isAv1 = _config.value.videoCodec.equals("av1", ignoreCase = true) || _config.value.videoCodec.equals("av01", ignoreCase = true)
        val touchW = if (isAv1) remoteWidth else (if (nativeWidth > 0) nativeWidth else remoteWidth)
        val touchH = if (isAv1) remoteHeight else (if (nativeHeight > 0) nativeHeight else remoteHeight)
        if (stream != null && !stream.isClosed) {
            val rx = x.coerceIn(0, (touchW - 1).coerceAtLeast(0))
            val ry = y.coerceIn(0, (touchH - 1).coerceAtLeast(0))
            injectTouchEvent(0, 0L, rx, ry, touchW, touchH, 1.0f)
            scope.launch(Dispatchers.IO) {
                kotlinx.coroutines.delay(20)
                injectTouchEvent(1, 0L, rx, ry, touchW, touchH, 0.0f)
            }
        } else {
            scope.launch(Dispatchers.IO) {
                try {
                    val realX = if (remoteWidth > 0 && remoteHeight > 0 && nativeWidth > 0 && nativeHeight > 0) {
                        ((x.toFloat() / remoteWidth.toFloat()) * nativeWidth).toInt().coerceIn(0, nativeWidth - 1)
                    } else x
                    val realY = if (remoteHeight > 0 && nativeHeight > 0 && remoteWidth > 0 && nativeWidth > 0) {
                        ((y.toFloat() / remoteHeight.toFloat()) * nativeHeight).toInt().coerceIn(0, nativeHeight - 1)
                    } else y
                    val displayArg = if (virtualDisplayId > 0) " -d $virtualDisplayId" else ""
                    connection.executeShell("input$displayArg tap $realX $realY")
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    fun sendTouchEvent(action: String, x: Int, y: Int) {
        val actionInt = when (action.uppercase()) {
            "DOWN" -> 0
            "UP" -> 1
            "MOVE" -> 2
            else -> 2
        }
        injectTouchEvent(
            action = actionInt,
            pointerId = 0L,
            x = x,
            y = y,
            screenWidth = remoteWidth,
            screenHeight = remoteHeight,
            pressure = if (actionInt == 1) 0.0f else 1.0f
        )
    }

    fun sendTouchPath(path: List<Pair<Int, Int>>) {
        if (path.isEmpty()) return
        val stream = controlStream
        if (stream != null && !stream.isClosed) {
            val (firstX, firstY) = path.first()
            injectTouchEvent(0, 0L, firstX, firstY, remoteWidth, remoteHeight, 1.0f)
            for (i in 1 until path.size - 1) {
                val (px, py) = path[i]
                injectTouchEvent(2, 0L, px, py, remoteWidth, remoteHeight, 1.0f)
            }
            val (lastX, lastY) = path.last()
            injectTouchEvent(1, 0L, lastX, lastY, remoteWidth, remoteHeight, 0.0f)
            return
        }

        scope.launch(Dispatchers.IO) {
            try {
                val nativePath = path.map { (x, y) ->
                    val realX = if (remoteWidth > 0 && nativeWidth > 0 && remoteHeight > 0 && nativeHeight > 0) {
                        ((x.toFloat() / remoteWidth.toFloat()) * nativeWidth).toInt().coerceIn(0, nativeWidth - 1)
                    } else x
                    val realY = if (remoteHeight > 0 && nativeHeight > 0 && remoteWidth > 0 && nativeWidth > 0) {
                        ((y.toFloat() / remoteHeight.toFloat()) * nativeHeight).toInt().coerceIn(0, nativeHeight - 1)
                    } else y
                    Pair(realX, realY)
                }

                if (nativePath.size == 1) {
                    val (rx, ry) = nativePath[0]
                    val displayArg = if (virtualDisplayId > 0) " -d $virtualDisplayId" else ""
                    connection.executeShell("input$displayArg tap $rx $ry")
                    return@launch
                }

                val displayArg = if (virtualDisplayId > 0) " -d $virtualDisplayId" else ""
                val maxPoints = 50
                val sampled = if (nativePath.size > maxPoints) {
                    val step = nativePath.size.toFloat() / maxPoints.toFloat()
                    val list = mutableListOf<Pair<Int, Int>>()
                    for (i in 0 until maxPoints) {
                        val idx = (i * step).toInt().coerceIn(0, nativePath.size - 1)
                        list.add(nativePath[idx])
                    }
                    if (list.last() != nativePath.last()) {
                        list.add(nativePath.last())
                    }
                    list
                } else {
                    nativePath
                }

                val sb = StringBuilder()
                sb.append("input$displayArg motionevent DOWN ${sampled[0].first} ${sampled[0].second}; ")
                for (i in 1 until sampled.size - 1) {
                    sb.append("input$displayArg motionevent MOVE ${sampled[i].first} ${sampled[i].second}; ")
                }
                sb.append("input$displayArg motionevent UP ${sampled.last().first} ${sampled.last().second}")

                connection.executeShell(sb.toString())
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun sendSwipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Int = 200) {
        val stream = controlStream
        if (stream != null && !stream.isClosed) {
            scope.launch(Dispatchers.IO) {
                val steps = (durationMs / 10).coerceIn(5, 30)
                val interval = (durationMs / steps).toLong()
                injectTouchEvent(0, 0L, startX, startY, remoteWidth, remoteHeight, 1.0f)
                for (i in 1..steps) {
                    val curX = startX + ((endX - startX) * i / steps)
                    val curY = startY + ((endY - startY) * i / steps)
                    kotlinx.coroutines.delay(interval)
                    injectTouchEvent(2, 0L, curX, curY, remoteWidth, remoteHeight, 1.0f)
                }
                injectTouchEvent(1, 0L, endX, endY, remoteWidth, remoteHeight, 0.0f)
            }
            return
        }

        scope.launch(Dispatchers.IO) {
            try {
                val realStartX = if (remoteWidth > 0 && remoteHeight > 0 && nativeWidth > 0 && nativeHeight > 0) {
                    ((startX.toFloat() / remoteWidth.toFloat()) * nativeWidth).toInt().coerceIn(0, nativeWidth - 1)
                } else startX
                val realStartY = if (remoteHeight > 0 && nativeHeight > 0 && remoteWidth > 0 && nativeWidth > 0) {
                    ((startY.toFloat() / remoteHeight.toFloat()) * nativeHeight).toInt().coerceIn(0, nativeHeight - 1)
                } else startY
                val realEndX = if (remoteWidth > 0 && remoteHeight > 0 && nativeWidth > 0 && nativeHeight > 0) {
                    ((endX.toFloat() / remoteWidth.toFloat()) * nativeWidth).toInt().coerceIn(0, nativeWidth - 1)
                } else endX
                val realEndY = if (remoteHeight > 0 && nativeHeight > 0 && remoteWidth > 0 && nativeWidth > 0) {
                    ((endY.toFloat() / remoteHeight.toFloat()) * nativeHeight).toInt().coerceIn(0, nativeHeight - 1)
                } else endY
                val displayArg = if (virtualDisplayId > 0) " -d $virtualDisplayId" else ""
                connection.executeShell("input$displayArg swipe $realStartX $realStartY $realEndX $realEndY $durationMs")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun sendKeyEvent(keyCode: Int) {
        val stream = controlStream
        if (stream != null && !stream.isClosed) {
            try {
                fun writeKey(action: Int) {
                    val buf = ByteArray(14)
                    buf[0] = 0 // TYPE_INJECT_KEYCODE
                    buf[1] = (action and 0xFF).toByte() // 0=DOWN, 1=UP
                    buf[2] = ((keyCode ushr 24) and 0xFF).toByte()
                    buf[3] = ((keyCode ushr 16) and 0xFF).toByte()
                    buf[4] = ((keyCode ushr 8) and 0xFF).toByte()
                    buf[5] = (keyCode and 0xFF).toByte()
                    // repeat = 0 (bytes 6..9)
                    // metaState = 0 (bytes 10..13)
                    stream.write(buf)
                }
                writeKey(0) // DOWN
                writeKey(1) // UP
                return
            } catch (_: Exception) {}
        }
        scope.launch(Dispatchers.IO) {
            try {
                connection.executeShell("input keyevent $keyCode")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun sendText(text: String) {
        val stream = controlStream
        if (stream != null && !stream.isClosed) {
            try {
                val utf8 = text.toByteArray(Charsets.UTF_8)
                val buf = ByteArray(5 + utf8.size)
                buf[0] = 1 // TYPE_INJECT_TEXT
                buf[1] = ((utf8.size ushr 24) and 0xFF).toByte()
                buf[2] = ((utf8.size ushr 16) and 0xFF).toByte()
                buf[3] = ((utf8.size ushr 8) and 0xFF).toByte()
                buf[4] = (utf8.size and 0xFF).toByte()
                System.arraycopy(utf8, 0, buf, 5, utf8.size)
                stream.write(buf)
                addLog("已通过控制通道发送文字: '$text'", LogLevel.INFO)
                return
            } catch (_: Exception) {}
        }
        scope.launch(Dispatchers.IO) {
            try {
                val escaped = text.replace(" ", "%s").replace("'", "\\'")
                connection.executeShell("input text '$escaped'")
                addLog("发送远程按键文字: '$text'", LogLevel.INFO)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun sendHome() = sendKeyEvent(3)
    fun sendBack() = sendKeyEvent(4)
    fun sendRecents() = sendKeyEvent(187)
    fun sendPower() = sendKeyEvent(26)
    fun sendVolumeUp() {
        sendKeyEvent(24)
        addLog("发送远程设备系统音量+按键 (KEYCODE_VOLUME_UP)", LogLevel.INFO)
    }
    fun sendVolumeDown() {
        sendKeyEvent(25)
        addLog("发送远程设备系统音量-按键 (KEYCODE_VOLUME_DOWN)", LogLevel.INFO)
    }
    fun sendVolumeMute() {
        sendKeyEvent(164)
        addLog("发送远程设备系统静音切换按键 (KEYCODE_VOLUME_MUTE)", LogLevel.INFO)
    }

    fun setRemoteVolumeValue(stream: Int = 3, volumeIndex: Int) {
        scope.launch(Dispatchers.IO) {
            try {
                // Try cmd media_session first, then media volume, then service call audio
                val cmd = "cmd media_session volume --stream $stream --set $volumeIndex 2>/dev/null || media volume --stream $stream --set $volumeIndex 2>/dev/null || service call audio 3 i32 $stream i32 $volumeIndex i32 1"
                connection.executeShell(cmd)
                addLog("设置远程设备系统音量 (Stream: $stream, 目标等级: $volumeIndex)", LogLevel.INFO)
            } catch (e: Exception) {
                addLog("设置远程系统音量失败: ${e.message}", LogLevel.WARN)
            }
        }
    }

    fun fetchRemoteVolume(stream: Int = 3, onResult: (current: Int, max: Int) -> Unit) {
        scope.launch(Dispatchers.IO) {
            var current = -1
            var max = 15
            try {
                val out1 = connection.executeShell("cmd media_session volume --stream $stream --get 2>/dev/null")
                // Format: volume is 10 in range [0..15] or [0..25]
                val match1 = Regex("""volume is (\d+)(?: in range \[\d+\.\.(\d+)\])?""").find(out1)
                if (match1 != null) {
                    current = match1.groupValues[1].toIntOrNull() ?: -1
                    val maxVal = match1.groupValues.getOrNull(2)?.toIntOrNull()
                    if (maxVal != null && maxVal > 0) max = maxVal
                }

                if (current == -1) {
                    val out2 = connection.executeShell("media volume --stream $stream --get 2>/dev/null")
                    val match2 = Regex("""volume is (\d+)(?: in range \[\d+\.\.(\d+)\])?""").find(out2)
                    if (match2 != null) {
                        current = match2.groupValues[1].toIntOrNull() ?: -1
                        val maxVal = match2.groupValues.getOrNull(2)?.toIntOrNull()
                        if (maxVal != null && maxVal > 0) max = maxVal
                    }
                }

                if (current == -1) {
                    val dumpsys = connection.executeShell("dumpsys audio")
                    val streamName = when (stream) {
                        2 -> "STREAM_RING"
                        4 -> "STREAM_ALARM"
                        0 -> "STREAM_VOICE_CALL"
                        else -> "STREAM_MUSIC"
                    }
                    val streamSection = dumpsys.substringAfter("- $streamName:", "").substringBefore("\n- STREAM_")
                    if (streamSection.isNotEmpty()) {
                        val maxMatch = Regex("""Max:\s*(\d+)""").find(streamSection)
                        if (maxMatch != null) max = maxMatch.groupValues[1].toIntOrNull() ?: 15
                        val curMatch = Regex("""Current:\s*(?:\d+\s*\([^)]+\):\s*)?(\d+)""").find(streamSection)
                        if (curMatch != null) {
                            current = curMatch.groupValues[1].toIntOrNull() ?: -1
                        }
                    }
                }
            } catch (e: Exception) {
                addLog("查询远程音量失败: ${e.message}", LogLevel.WARN)
            }

            withContext(Dispatchers.Main) {
                onResult(if (current >= 0) current else 7, max)
            }
        }
    }

    /**
     * Request remote device screen rotation (scrcpy rotate or ADB user_rotation)
     */
    fun rotateRemoteDevice() {
        scope.launch(Dispatchers.IO) {
            try {
                val stream = controlStream
                if (stream != null && !stream.isClosed) {
                    stream.write(byteArrayOf(11)) // scrcpy TYPE_ROTATE_DEVICE
                    addLog("已通过 scrcpy 控制通道发送旋转屏幕指令 (TYPE_ROTATE_DEVICE)", LogLevel.SUCCESS)
                } else {
                    val curRotation = connection.executeShell("settings get system user_rotation").trim().toIntOrNull() ?: 0
                    val nextRotation = (curRotation + 1) % 4
                    connection.executeShell("settings put system accelerometer_rotation 0")
                    connection.executeShell("settings put system user_rotation $nextRotation")
                    addLog("通过 ADB shell 切换被控端屏幕方向为: $nextRotation", LogLevel.SUCCESS)
                }
            } catch (e: Exception) {
                addLog("旋转被控端屏幕失败: ${e.message}", LogLevel.WARN)
            }
        }
    }

    /**
     * Set explicit remote screen orientation (0=0°, 1=90°, 2=180°, 3=270°, -1=auto)
     */
    fun setRemoteOrientation(rotation: Int) {
        scope.launch(Dispatchers.IO) {
            try {
                if (rotation < 0) {
                    connection.executeShell("settings put system accelerometer_rotation 1")
                    addLog("已启用被控端自动重力感应旋转", LogLevel.SUCCESS)
                } else {
                    connection.executeShell("settings put system accelerometer_rotation 0")
                    connection.executeShell("settings put system user_rotation $rotation")
                    addLog("已设置被控端屏幕固定方向为: ${rotation * 90}°", LogLevel.SUCCESS)
                }
            } catch (e: Exception) {
                addLog("设置被控端屏幕方向失败: ${e.message}", LogLevel.WARN)
            }
        }
    }
}

