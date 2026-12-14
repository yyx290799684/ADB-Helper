package com.yangyx.adbhelper.data

import android.content.Context
import com.yangyx.adbhelper.adb.AdbConnection
import com.yangyx.adbhelper.adb.AdbSyncClient
import com.yangyx.adbhelper.ui.models.RemoteAppItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * 负责将内置的 adbhelper_app_server.jar 推送到对端 /data/local/tmp/
 * 并通过 app_process 免安装运行，一次性采集全部应用元数据与 PNG 图标。
 */
object RemoteAppServerManager {

    const val ASSET_SERVER_JAR = "adbhelper_app_server.jar"
    const val REMOTE_SERVER_JAR_PATH = "/data/local/tmp/adbhelper_app_server.jar"
    const val REMOTE_ICONS_DIR = "/data/local/tmp/adbhelper_icons"
    private const val SERVER_MAIN_CLASS = "com.yangyx.adbhelper.server.AppInfoServer"
    private const val DEVICE_CONTROL_MAIN_CLASS = "com.yangyx.adbhelper.server.DeviceControlHelper"

    suspend fun ensureServerDeployed(
        context: Context,
        conn: AdbConnection,
        log: (String) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val jarBytes = context.assets.open(ASSET_SERVER_JAR).use { it.readBytes() }
            if (jarBytes.isEmpty()) {
                log("✗ 内置 $ASSET_SERVER_JAR 为空，无法部署")
                return@withContext false
            }

            val expectedSize = jarBytes.size.toString()
            val lsOut = conn.executeShell("ls -l $REMOTE_SERVER_JAR_PATH 2>/dev/null", 5000).trim()
            val sizeMatches = lsOut.contains("adbhelper_app_server.jar") &&
                Regex("""\b${Regex.escape(expectedSize)}\b""").containsMatchIn(lsOut)

            if (sizeMatches) {
                log("✓ 远端 $REMOTE_SERVER_JAR_PATH 已就绪 ($expectedSize 字节)")
                return@withContext true
            }

            log("正在向对端推送 $ASSET_SERVER_JAR ($expectedSize 字节) -> $REMOTE_SERVER_JAR_PATH...")
            val syncClient = AdbSyncClient(conn)
            ByteArrayInputStream(jarBytes).use { input ->
                syncClient.pushFile(input, REMOTE_SERVER_JAR_PATH)
            }
            conn.executeShell("chmod 644 $REMOTE_SERVER_JAR_PATH 2>/dev/null || chmod 755 $REMOTE_SERVER_JAR_PATH 2>/dev/null", 5000)

            val verifyOut = conn.executeShell("ls -l $REMOTE_SERVER_JAR_PATH 2>/dev/null", 5000).trim()
            val verified = verifyOut.contains("adbhelper_app_server.jar") &&
                Regex("""\b${Regex.escape(expectedSize)}\b""").containsMatchIn(verifyOut)

            if (verified) {
                log("✓ $ASSET_SERVER_JAR 推送并校验成功")
                true
            } else {
                log("✗ $ASSET_SERVER_JAR 推送后校验失败: $verifyOut")
                false
            }
        } catch (e: Exception) {
            log("✗ 部署 $ASSET_SERVER_JAR 异常: ${e.message}")
            false
        }
    }

    /**
     * 通过 app_process 运行远端 AppInfoServer，返回全量应用列表（并在对端导出 PNG 图标）；
     * 若远端运行失败则返回 null，交由上层回退到 pm + aapt2 兼容流程。
     */
    suspend fun collectRemoteApps(
        context: Context,
        conn: AdbConnection,
        forceRefresh: Boolean,
        parseFallbackName: (String) -> String,
        onProgressCount: (Int) -> Unit = {},
        log: (String) -> Unit = {}
    ): List<RemoteAppItem>? = withContext(Dispatchers.IO) {
        if (!ensureServerDeployed(context, conn, log)) {
            return@withContext null
        }

        val refreshFlag = if (forceRefresh) " --refresh" else ""
        val cmd = "CLASSPATH=$REMOTE_SERVER_JAR_PATH app_process / $SERVER_MAIN_CLASS $REMOTE_ICONS_DIR$refreshFlag 2>&1"
        log("启动远端 AppInfoServer: $cmd")

        val collected = mutableListOf<RemoteAppItem>()
        val errorLines = mutableListOf<String>()
        var doneCount = -1

        try {
            conn.executeShellStream(cmd) { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty()) return@executeShellStream

                when {
                    line.startsWith("APP_JSON:") -> {
                        val jsonStr = line.removePrefix("APP_JSON:")
                        try {
                            val obj = JSONObject(jsonStr)
                            val pkg = obj.optString("pkg", "").trim()
                            if (pkg.isNotEmpty()) {
                                val rawLabel = obj.optString("label", "").trim()
                                val displayName = if (rawLabel.isNotEmpty() && rawLabel != pkg) {
                                    rawLabel
                                } else {
                                    parseFallbackName(pkg)
                                }
                                val verName = obj.optString("verName", "")
                                val verCode = obj.optLong("verCode", 0L)
                                val isSystem = obj.optBoolean("sys", false)
                                val isDisabled = obj.optBoolean("disabled", false)
                                val apkPath = obj.optString("apk", "")
                                val hasIcon = obj.optBoolean("icon", false)
                                val iconPath = obj.optString("iconPath", "")

                                collected.add(
                                    RemoteAppItem(
                                        packageName = pkg,
                                        appName = displayName,
                                        isSystemApp = isSystem,
                                        isDisabled = isDisabled,
                                        apkPath = apkPath,
                                        versionName = verName,
                                        versionCode = verCode,
                                        hasIcon = hasIcon,
                                        iconRemotePath = iconPath
                                    )
                                )
                                if (collected.size % 10 == 0) {
                                    onProgressCount(collected.size)
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                    line.startsWith("APP_DONE:") -> {
                        doneCount = line.removePrefix("APP_DONE:").trim().toIntOrNull() ?: collected.size
                    }
                    else -> {
                        if (errorLines.size < 15) {
                            errorLines.add(line)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            log("✗ 执行 AppInfoServer 异常: ${e.message}")
            return@withContext null
        }

        if (collected.isEmpty() || (doneCount < 0 && errorLines.any { it.contains("APP_ERROR:") })) {
            log("⚠️ AppInfoServer 未返回有效应用列表 (done=$doneCount, 错误摘要: ${errorLines.joinToString(" | ")})，将回退至 pm + aapt2 兼容流程")
            return@withContext null
        }

        onProgressCount(collected.size)
        val iconCount = collected.count { it.hasIcon }
        log("✓ AppInfoServer 采集完成: 共 ${collected.size} 个应用，已准备 $iconCount 个远端图标 PNG")
        collected
    }

    fun parseRingerModeFromDumpsys(dumpsysOutput: String): Int? {
        if (dumpsysOutput.isBlank()) return null
        val normalized = dumpsysOutput.replace('|', '\n')
        for (rawLine in normalized.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val lower = line.lowercase()
            if (lower.contains("mode (internal)") || lower.contains("mode (external)") || lower.contains("mringermode")) {
                when {
                    lower.contains("silent") -> return 0
                    lower.contains("vibrate") -> return 1
                    lower.contains("normal") -> return 2
                }
                Regex("""(?:mRingerMode(?:External|Internal)?\s*[:=]\s*)([012])\b""", RegexOption.IGNORE_CASE)
                    .find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    suspend fun getRemoteRingerMode(
        context: Context,
        conn: AdbConnection
    ): Int? = withContext(Dispatchers.IO) {
        try {
            val dumpOut = conn.executeShell(
                "dumpsys audio 2>/dev/null | grep -iE 'mode \\(internal\\)|mode \\(external\\)|mRingerMode' | head -n 4",
                timeoutMs = 2500
            )
            parseRingerModeFromDumpsys(dumpOut)?.let { return@withContext it }

            if (ensureServerDeployed(context, conn)) {
                val out = conn.executeShell(
                    "CLASSPATH=$REMOTE_SERVER_JAR_PATH app_process / $DEVICE_CONTROL_MAIN_CLASS get-ringer-mode 2>&1",
                    timeoutMs = 5000
                )
                Regex("""RINGER_MODE=([012])""").find(out)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                    return@withContext it
                }
            }

            conn.executeShell("settings get global mode_ringer 2>/dev/null", timeoutMs = 2000)
                .trim()
                .toIntOrNull()
                ?.takeIf { it in 0..2 }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun setRemoteRingerMode(
        context: Context,
        conn: AdbConnection,
        targetRinger: Int
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            if (ensureServerDeployed(context, conn)) {
                val cmd = "cmd notification allow_dnd com.android.shell >/dev/null 2>&1; " +
                    "CLASSPATH=$REMOTE_SERVER_JAR_PATH app_process / $DEVICE_CONTROL_MAIN_CLASS set-ringer-mode $targetRinger 2>&1"
                val output = conn.executeShell(cmd, timeoutMs = 6000)
                val actualMode = Regex("""RINGER_MODE=([012])""").find(output)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val okMatch = Regex("""OK=(true|false)""").find(output)?.groupValues?.getOrNull(1)
                val errMsg = Regex("""ERR=(.+)""").find(output)?.groupValues?.getOrNull(1)?.trim()

                if (okMatch == "true" && actualMode != null) {
                    return@withContext Result.success(actualMode)
                }
                if (okMatch == "false") {
                    return@withContext Result.failure(
                        IllegalStateException(errMsg?.ifBlank { null } ?: "系统拒绝修改响铃模式 (当前=${actualMode ?: "未知"})")
                    )
                }
            }

            // 仅当 app_process 无法部署或异常时，尝试通用 shell 命令并做真实状态校验（不再伪写 settings）
            conn.executeShell(
                "cmd notification allow_dnd com.android.shell >/dev/null 2>&1; cmd audio set-ringer-mode $targetRinger 2>/dev/null",
                timeoutMs = 3000
            )
            val verifyDump = conn.executeShell(
                "dumpsys audio 2>/dev/null | grep -iE 'mode \\(internal\\)|mode \\(external\\)|mRingerMode' | head -n 4",
                timeoutMs = 2500
            )
            val verified = parseRingerModeFromDumpsys(verifyDump)
            val succeeded = verified != null && (
                (targetRinger == 2 && verified == 2) ||
                    (targetRinger != 2 && (verified == 0 || verified == 1))
                )
            if (succeeded) {
                Result.success(verified!!)
            } else {
                Result.failure(IllegalStateException("设备不支持通过纯 Shell 修改响铃模式"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
