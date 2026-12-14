package com.yangyx.adbhelper.adb

import androidx.compose.runtime.Immutable
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

@Immutable
data class RemoteFileItem(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val mode: Int,
    val lastModified: Long
)

class AdbSyncClient(private val connection: AdbConnection) {

    fun listDirectory(remotePath: String): List<RemoteFileItem> {
        val path = if (remotePath.endsWith("/")) remotePath else "$remotePath/"
        val isRootOrSystem = isSystemOrRestrictedPath(path)

        // If it's a known system/root path, we can directly try su or fallback seamlessly
        var output = connection.executeShell("ls -la '$path'")
        if (output.contains("Permission denied") || output.contains("opendir failed") || 
            (isRootOrSystem && (output.trim().isEmpty() || output.contains("ls: ")))
        ) {
            val rootOutput = connection.executeShell("su -c \"ls -la '$path'\"")
            if (rootOutput.isNotEmpty() && !rootOutput.contains("Permission denied") && !rootOutput.contains("not found")) {
                output = rootOutput
            } else {
                val su0Output = connection.executeShell("su 0 ls -la '$path'")
                if (su0Output.isNotEmpty() && !su0Output.contains("Permission denied")) {
                    output = su0Output
                }
            }
        }

        val items = mutableListOf<RemoteFileItem>()
        val lines = output.split("\n")
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("total") || trimmed.startsWith("ls: ")) continue

            val parts = trimmed.split(Regex("\\s+"))
            if (parts.size >= 8) {
                val permissions = parts[0]
                val isDir = permissions.startsWith("d")
                val isLink = permissions.startsWith("l")
                val size = parts[4].toLongOrNull() ?: 0L
                val name = parts.subList(7, parts.size).joinToString(" ")

                if (name == "." || name == "..") continue

                // Clean link name if symlink (e.g. name -> target)
                val cleanName = if (isLink && name.contains(" -> ")) name.substringBefore(" -> ") else name
                val fullPath = if (path.endsWith("/")) "$path$cleanName" else "$path/$cleanName"

                // Parse timestamp from date & time parts (e.g. "2023-08-15 14:32" or "Aug 15 14:32" or "Aug 15 2023")
                val datePart1 = parts[5]
                val datePart2 = parts[6]
                val lastModifiedTime = parseFileTimestamp(datePart1, datePart2)

                items.add(
                    RemoteFileItem(
                        name = cleanName,
                        path = fullPath,
                        isDirectory = isDir,
                        size = size,
                        mode = 0,
                        lastModified = lastModifiedTime
                    )
                )
            } else if (parts.size in 4..7 && (parts[0].startsWith("-") || parts[0].startsWith("d") || parts[0].startsWith("l"))) {
                // Short ls output format fallback
                val permissions = parts[0]
                val isDir = permissions.startsWith("d")
                val name = parts.last()
                if (name == "." || name == "..") continue
                val fullPath = if (path.endsWith("/")) "$path$name" else "$path/$name"
                items.add(
                    RemoteFileItem(
                        name = name,
                        path = fullPath,
                        isDirectory = isDir,
                        size = 0L,
                        mode = 0,
                        lastModified = System.currentTimeMillis()
                    )
                )
            }
        }
        return items.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }

    private fun parseFileTimestamp(part1: String, part2: String): Long {
        return try {
            if (part1.contains("-")) {
                // Format: YYYY-MM-DD HH:MM
                val dtStr = "$part1 $part2"
                val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                sdf.timeZone = java.util.TimeZone.getDefault()
                sdf.parse(dtStr)?.time ?: System.currentTimeMillis()
            } else {
                // Traditional format: "Aug 15 14:32" or "Aug 15 2023"
                val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                val dtStr = "$part1 $part2"
                if (part2.contains(":")) {
                    val sdf = java.text.SimpleDateFormat("MMM dd HH:mm yyyy", java.util.Locale.US)
                    sdf.parse("$dtStr $currentYear")?.time ?: System.currentTimeMillis()
                } else {
                    val sdf = java.text.SimpleDateFormat("MMM dd yyyy", java.util.Locale.US)
                    sdf.parse(dtStr)?.time ?: System.currentTimeMillis()
                }
            }
        } catch (_: Exception) {
            System.currentTimeMillis()
        }
    }

    private fun isSystemOrRestrictedPath(path: String): Boolean {
        val clean = path.trim().removeSuffix("/")
        return clean.isEmpty() || clean == "/" || clean == "/data" || clean.startsWith("/data/") ||
                clean == "/system" || clean.startsWith("/system/") ||
                clean == "/vendor" || clean.startsWith("/vendor/") ||
                clean == "/root" || clean.startsWith("/root/") ||
                clean == "/etc" || clean.startsWith("/etc/") ||
                clean == "/sbin" || clean.startsWith("/sbin/") ||
                clean == "/apex" || clean.startsWith("/apex/")
    }

    fun pushFile(
        localStream: InputStream,
        remotePath: String,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {}
    ) {
        val stream = connection.openStream("sync:")
        try {
            if (isCancelled()) throw java.util.concurrent.CancellationException("Push cancelled before start")

            // Write SEND request: "SEND" (4 bytes), path len (4 bytes), "path,33206"
            val pathBytes = "$remotePath,33206".toByteArray(Charsets.UTF_8)
            val sendHeader = ByteBuffer.allocate(8 + pathBytes.size).order(ByteOrder.LITTLE_ENDIAN)
            sendHeader.put("SEND".toByteArray(Charsets.UTF_8))
            sendHeader.putInt(pathBytes.size)
            sendHeader.put(pathBytes)
            stream.write(sendHeader.array())

            // High-throughput DATA batching: standard 64KB sub-chunks batched into max payload sizes
            val syncDataMax = 64 * 1024
            val maxBatchSize = connection.maxPayloadSize.coerceIn(65536, 1048576)
            val batchBuffer = java.io.ByteArrayOutputStream(maxBatchSize + syncDataMax + 8)
            val buffer = ByteArray(syncDataMax)
            var totalSent = 0L
            var read: Int

            val headerBuf = ByteArray(8)
            val bbHeader = ByteBuffer.wrap(headerBuf).order(ByteOrder.LITTLE_ENDIAN)
            val dataTag = "DATA".toByteArray(Charsets.UTF_8)
            val bufferedInput = if (localStream is java.io.BufferedInputStream) localStream else java.io.BufferedInputStream(localStream, 524288)

            while (bufferedInput.read(buffer).also { read = it } != -1) {
                if (isCancelled()) {
                    throw java.util.concurrent.CancellationException("Push cancelled during read")
                }
                if (read > 0) {
                    bbHeader.position(0)
                    bbHeader.put(dataTag)
                    bbHeader.putInt(read)
                    batchBuffer.write(headerBuf, 0, 8)
                    batchBuffer.write(buffer, 0, read)

                    if (batchBuffer.size() >= maxBatchSize) {
                        if (isCancelled()) throw java.util.concurrent.CancellationException("Push cancelled before batch write")
                        stream.write(batchBuffer.toByteArray())
                        batchBuffer.reset()
                    }

                    totalSent += read
                    if (!isCancelled()) {
                        onProgress(totalSent)
                    }
                }
            }

            if (isCancelled()) throw java.util.concurrent.CancellationException("Push cancelled before finish")

            if (batchBuffer.size() > 0) {
                stream.write(batchBuffer.toByteArray())
                batchBuffer.reset()
            }

            // Write DONE request
            val doneHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            doneHeader.put("DONE".toByteArray(Charsets.UTF_8))
            doneHeader.putInt((System.currentTimeMillis() / 1000).toInt())
            stream.write(doneHeader.array())

            // Read OKAY or FAIL response from adbd before closing stream
            val respHeader = ByteArray(8)
            if (stream.readFully(respHeader, 0, 8)) {
                val respBb = ByteBuffer.wrap(respHeader).order(ByteOrder.LITTLE_ENDIAN)
                val idBytes = ByteArray(4)
                respBb.get(idBytes)
                val id = String(idBytes, Charsets.UTF_8)
                val lenOrStatus = respBb.int

                if (id == "FAIL") {
                    val errBytes = ByteArray(lenOrStatus)
                    if (lenOrStatus > 0) {
                        stream.readFully(errBytes, 0, lenOrStatus)
                    }
                    val errMsg = String(errBytes, Charsets.UTF_8)
                    throw Exception("传输失败: $errMsg")
                } else if (id != "OKAY") {
                    throw Exception("未知的 Sync 响应: $id")
                }
            } else {
                throw Exception("未收到 Sync 设备确认响应")
            }

        } finally {
            try { stream.close() } catch (_: Exception) {}
        }
    }

    fun pullFile(
        remotePath: String,
        outputStream: OutputStream,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {}
    ) {
        try {
            pullFileStandardSync(remotePath, outputStream, isCancelled, onProgress)
        } catch (e: Exception) {
            val msg = e.message ?: ""
            if (msg.contains("FAIL") || msg.contains("Permission denied") || isSystemOrRestrictedPath(remotePath)) {
                // Attempt Root Cat stream fallback
                pullFileWithRootCat(remotePath, outputStream, isCancelled, onProgress)
            } else {
                throw e
            }
        }
    }

    private fun pullFileStandardSync(
        remotePath: String,
        outputStream: OutputStream,
        isCancelled: () -> Boolean,
        onProgress: (Long) -> Unit
    ) {
        val stream = connection.openStream("sync:")
        try {
            if (isCancelled()) throw java.util.concurrent.CancellationException("Pull cancelled before start")

            val bufferedOutput = if (outputStream is java.io.BufferedOutputStream) outputStream else java.io.BufferedOutputStream(outputStream, 524288)
            // Write RECV request
            val pathBytes = remotePath.toByteArray(Charsets.UTF_8)
            val recvHeader = ByteBuffer.allocate(8 + pathBytes.size).order(ByteOrder.LITTLE_ENDIAN)
            recvHeader.put("RECV".toByteArray(Charsets.UTF_8))
            recvHeader.putInt(pathBytes.size)
            recvHeader.put(pathBytes)
            stream.write(recvHeader.array())

            var totalReceived = 0L
            var done = false

            val headerBytes = ByteArray(8)
            val chunkBuffer = ByteArray(256 * 1024)

            while (!done) {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Pull cancelled during receive")

                if (!stream.readFully(headerBytes, 0, 8)) break

                val bb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
                val idBytes = ByteArray(4)
                bb.get(idBytes)
                val id = String(idBytes, Charsets.UTF_8)
                val len = bb.int

                if (id == "DATA") {
                    var remaining = len
                    while (remaining > 0) {
                        if (isCancelled()) throw java.util.concurrent.CancellationException("Pull cancelled during data chunk")
                        val toRead = minOf(remaining, chunkBuffer.size)
                        if (stream.readFully(chunkBuffer, 0, toRead)) {
                            bufferedOutput.write(chunkBuffer, 0, toRead)
                            remaining -= toRead
                            totalReceived += toRead
                            if (!isCancelled()) {
                                onProgress(totalReceived)
                            }
                        } else {
                            throw Exception("拉取文件数据块不完整")
                        }
                    }
                } else if (id == "DONE") {
                    done = true
                } else if (id == "FAIL") {
                    val errBytes = ByteArray(len)
                    if (len > 0) stream.readFully(errBytes, 0, len)
                    val errMsg = String(errBytes, Charsets.UTF_8)
                    throw Exception("拉取文件失败: $errMsg")
                }
            }
            if (isCancelled()) throw java.util.concurrent.CancellationException("Pull cancelled before flush")
            bufferedOutput.flush()
        } finally {
            try { stream.close() } catch (_: Exception) {}
        }
    }

    private fun pullFileWithRootCat(
        remotePath: String,
        outputStream: OutputStream,
        isCancelled: () -> Boolean,
        onProgress: (Long) -> Unit
    ) {
        val stream = connection.openStream("exec:su -c 'cat \"$remotePath\"'")
        try {
            if (isCancelled()) throw java.util.concurrent.CancellationException("Pull cancelled before root start")
            val bufferedOutput = if (outputStream is java.io.BufferedOutputStream) outputStream else java.io.BufferedOutputStream(outputStream, 524288)
            var totalReceived = 0L

            while (true) {
                if (isCancelled()) throw java.util.concurrent.CancellationException("Pull cancelled during root receive")
                val packet = stream.read(5000) ?: break
                bufferedOutput.write(packet)
                totalReceived += packet.size
                if (!isCancelled()) {
                    onProgress(totalReceived)
                }
            }
            bufferedOutput.flush()
        } finally {
            try { stream.close() } catch (_: Exception) {}
        }
    }

    fun deletePath(remotePath: String): Boolean {
        var res = connection.executeShell("rm -rf '$remotePath'")
        if (res.contains("Permission denied") || res.contains("failed")) {
            res = connection.executeShell("su -c \"rm -rf '$remotePath'\"")
        }
        return !res.contains("Permission denied") && !res.contains("No such file")
    }

    fun createFolder(remotePath: String): Boolean {
        var res = connection.executeShell("mkdir -p '$remotePath'")
        if (res.contains("Permission denied") || res.contains("failed")) {
            res = connection.executeShell("su -c \"mkdir -p '$remotePath'\"")
        }
        return !res.contains("Permission denied")
    }

    fun renamePath(oldPath: String, newPath: String): Boolean {
        var res = connection.executeShell("mv '$oldPath' '$newPath'")
        if (res.contains("Permission denied") || res.contains("failed")) {
            res = connection.executeShell("su -c \"mv '$oldPath' '$newPath'\"")
        }
        return !res.contains("Permission denied") && !res.contains("failed") && !res.contains("No such file")
    }

    fun copyPath(sourcePath: String, destPath: String): Boolean {
        var res = connection.executeShell("cp -r '$sourcePath' '$destPath'")
        if (res.contains("Permission denied") || res.contains("failed")) {
            res = connection.executeShell("su -c \"cp -r '$sourcePath' '$destPath'\"")
        }
        return !res.contains("Permission denied") && !res.contains("failed")
    }

    fun movePath(sourcePath: String, destPath: String): Boolean {
        var res = connection.executeShell("mv '$sourcePath' '$destPath'")
        if (res.contains("Permission denied") || res.contains("failed")) {
            res = connection.executeShell("su -c \"mv '$sourcePath' '$destPath'\"")
        }
        return !res.contains("Permission denied") && !res.contains("failed")
    }

    fun readTextFile(remotePath: String, maxBytes: Int = 2 * 1024 * 1024): String {
        val baos = java.io.ByteArrayOutputStream()
        pullFile(remotePath, baos)
        val bytes = baos.toByteArray()
        if (bytes.size > maxBytes) {
            throw Exception("文件过大 (${String.format(java.util.Locale.US, "%.1f", bytes.size / (1024.0 * 1024.0))} MB)，暂不支持在线预览编辑，建议下载后查看")
        }
        return String(bytes, Charsets.UTF_8)
    }

    fun readBinaryFile(
        remotePath: String,
        maxBytes: Int = 25 * 1024 * 1024,
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {}
    ): ByteArray {
        val baos = java.io.ByteArrayOutputStream()
        pullFile(remotePath, baos, isCancelled, onProgress)
        val bytes = baos.toByteArray()
        if (bytes.size > maxBytes) {
            throw Exception("文件过大 (${String.format(java.util.Locale.US, "%.1f", bytes.size / (1024.0 * 1024.0))} MB)，超过在线查看限制 (${maxBytes / (1024 * 1024)}MB)")
        }
        return bytes
    }

    private fun quoteSh(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun escapeDoubleQuotes(cmd: String): String =
        cmd.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "\\$")
            .replace("`", "\\`")

    fun remoteFileExists(remotePath: String): Boolean {
        val qPath = quoteSh(remotePath)
        val checkCmd = "if [ -f $qPath ]; then echo EXISTS; fi"
        val res = connection.executeShell(checkCmd)
        if (res.contains("EXISTS")) return true
        if (res.contains("Permission denied") || isSystemOrRestrictedPath(remotePath)) {
            val escaped = escapeDoubleQuotes(checkCmd)
            val rootRes = connection.executeShell("su -c \"$escaped\"")
            if (rootRes.contains("EXISTS")) return true
            val su0Res = connection.executeShell("su 0 sh -c \"$escaped\"")
            if (su0Res.contains("EXISTS")) return true
        }
        return false
    }

    enum class RemoteDirStatus {
        EXISTS,
        PERMISSION_DENIED,
        NOT_FOUND
    }

    fun checkRemoteDirStatus(remotePath: String): RemoteDirStatus {
        val qPath = quoteSh(remotePath)
        val checkCmd = "if [ -d $qPath ]; then echo DIR_EXISTS; elif [ -e $qPath ]; then echo NOT_DIR; else echo NOT_FOUND; fi"
        val res = connection.executeShell(checkCmd)
        if (res.contains("DIR_EXISTS")) return RemoteDirStatus.EXISTS

        val denied = res.contains("Permission denied")
        if (denied || isSystemOrRestrictedPath(remotePath) || res.contains("NOT_FOUND")) {
            val escaped = escapeDoubleQuotes(checkCmd)
            val rootRes = connection.executeShell("su -c \"$escaped\"")
            if (rootRes.contains("DIR_EXISTS")) return RemoteDirStatus.EXISTS
            if (rootRes.contains("NOT_FOUND")) return RemoteDirStatus.NOT_FOUND

            val su0Res = connection.executeShell("su 0 sh -c \"$escaped\"")
            if (su0Res.contains("DIR_EXISTS")) return RemoteDirStatus.EXISTS
            if (su0Res.contains("NOT_FOUND")) return RemoteDirStatus.NOT_FOUND

            if (denied || rootRes.contains("Permission denied") || rootRes.contains("not found") || isSystemOrRestrictedPath(remotePath)) {
                return RemoteDirStatus.PERMISSION_DENIED
            }
        }
        return if (denied) RemoteDirStatus.PERMISSION_DENIED else RemoteDirStatus.NOT_FOUND
    }

    fun tryReadBinaryFileIfExists(remotePath: String, maxBytes: Int = 50 * 1024 * 1024): ByteArray? {
        return try {
            if (!remoteFileExists(remotePath)) return null
            readBinaryFile(remotePath, maxBytes = maxBytes)
        } catch (_: Exception) {
            null
        }
    }

    fun writeBinaryFile(
        remotePath: String,
        bytes: ByteArray,
        cleanSqliteSidecars: Boolean = false
    ) {
        val qPath = quoteSh(remotePath)
        val bais = java.io.ByteArrayInputStream(bytes)
        var pushedDirectly = false
        var directError: Exception? = null

        if (!isSystemOrRestrictedPath(remotePath)) {
            try {
                pushFile(bais, remotePath)
                pushedDirectly = true
            } catch (e: Exception) {
                directError = e
            }
        }

        if (!pushedDirectly) {
            val msg = directError?.message ?: ""
            if (directError == null || msg.contains("Permission denied") || msg.contains("FAIL") || isSystemOrRestrictedPath(remotePath)) {
                val tmpPath = "/data/local/tmp/.adbhelper_write_${System.currentTimeMillis()}"
                val qTmp = quoteSh(tmpPath)
                try {
                    pushFile(java.io.ByteArrayInputStream(bytes), tmpPath)
                    // Use cat redirection into existing file so uid/gid/mode/SELinux context are preserved
                    val writeCmd = "if [ -e $qPath ]; then cat $qTmp > $qPath; else cp $qTmp $qPath; fi && rm -f $qTmp"
                    val escaped = escapeDoubleQuotes(writeCmd)
                    var res = connection.executeShell("su -c \"$escaped\"")
                    if (res.contains("Permission denied") || res.contains("not found") || res.contains("Read-only")) {
                        val su0Res = connection.executeShell("su 0 sh -c \"$escaped\"")
                        if (su0Res.isNotBlank()) res = su0Res
                    }
                    if (res.contains("Permission denied") || res.contains("No such file") || res.contains("Read-only file system")) {
                        throw Exception(res.trim().ifEmpty { directError?.message ?: "Root 写入失败" })
                    }
                } finally {
                    try {
                        connection.executeShell("rm -f $qTmp")
                    } catch (_: Exception) {}
                }
            } else {
                throw directError
            }
        }

        if (cleanSqliteSidecars) {
            val qWal = quoteSh("${remotePath}-wal")
            val qShm = quoteSh("${remotePath}-shm")
            val qJournal = quoteSh("${remotePath}-journal")
            val rmCmd = "rm -f $qWal $qShm $qJournal"
            val rmRes = connection.executeShell(rmCmd)
            if (rmRes.contains("Permission denied") || isSystemOrRestrictedPath(remotePath)) {
                val escapedRm = escapeDoubleQuotes(rmCmd)
                connection.executeShell("su -c \"$escapedRm\"")
            }
        }
    }

    fun writeTextFile(remotePath: String, content: String) {
        val bytes = content.toByteArray(Charsets.UTF_8)
        val bais = java.io.ByteArrayInputStream(bytes)
        try {
            pushFile(bais, remotePath)
        } catch (e: Exception) {
            val errMsg = e.message ?: ""
            if (errMsg.contains("Permission denied") || errMsg.contains("FAIL") || isSystemOrRestrictedPath(remotePath)) {
                connection.executeShell("su -c 'mount -o remount,rw / 2>/dev/null; mount -o remount,rw /system 2>/dev/null'")
                val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                val cmd = "su -c 'echo -n \"$base64\" | base64 -d > \"$remotePath\"'"
                val res = connection.executeShell(cmd)
                if (res.contains("Permission denied") || res.contains("failed") || res.contains("not found")) {
                    throw e
                }
            } else {
                throw e
            }
        }
    }
}

