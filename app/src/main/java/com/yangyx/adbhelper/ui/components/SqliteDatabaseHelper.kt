package com.yangyx.adbhelper.ui.components

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.UUID

fun isDatabaseFile(
    fileName: String,
    isDirectory: Boolean = false,
    remotePath: String = ""
): Boolean {
    if (isDirectory) return false
    val lower = fileName.lowercase()
    if (lower.endsWith("-wal") || lower.endsWith("-shm") || lower.endsWith("-journal")) {
        return false
    }
    val ext = lower.substringAfterLast('.', "")
    if (ext in setOf("db", "sqlite", "sqlite3", "db3", "s3db")) {
        return true
    }
    if (lower == "db" || lower.endsWith("_db") || lower.endsWith("-db") ||
        lower.contains("_db.") || lower.contains("-db.")
    ) {
        return true
    }
    val lowerPath = remotePath.lowercase()
    if (lowerPath.contains("/databases/") || lowerPath.contains("/database/")) {
        val nonDbExts = setOf(
            "txt", "log", "json", "xml", "prop", "properties", "sh", "rc", "conf",
            "cfg", "ini", "yaml", "yml", "md", "csv", "tsv", "html", "htm", "js",
            "css", "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "zip", "apk",
            "so", "dex", "tmp", "bak", "lock"
        )
        if (!fileName.contains('.') || ext !in nonDbExts) {
            return true
        }
    }
    return false
}

enum class SqliteFieldType(val label: String) {
    NULL("NULL"),
    INTEGER("INT"),
    FLOAT("REAL"),
    TEXT("TEXT"),
    BLOB("BLOB")
}

data class SqliteCellValue(
    val displayText: String,
    val rawText: String,
    val fieldType: SqliteFieldType,
    val blobSize: Int = 0,
    val blobHexPreview: String = ""
) {
    val isNull: Boolean get() = fieldType == SqliteFieldType.NULL
    val isBlob: Boolean get() = fieldType == SqliteFieldType.BLOB
}

data class SqliteTableInfo(
    val name: String,
    val type: String, // "table" or "view"
    val sql: String,
    val rowCount: Long
) {
    val isView: Boolean get() = type.equals("view", ignoreCase = true)
    val isSystemTable: Boolean
        get() = name.startsWith("sqlite_", ignoreCase = true) ||
            name.equals("android_metadata", ignoreCase = true) ||
            name.equals("room_master_table", ignoreCase = true)
}

data class SqliteColumnInfo(
    val cid: Int,
    val name: String,
    val type: String,
    val notNull: Boolean,
    val defaultValue: String?,
    val primaryKeyOrder: Int
) {
    val isPrimaryKey: Boolean get() = primaryKeyOrder > 0
}

data class SqliteRow(
    val rowId: Long?,
    val cells: List<SqliteCellValue>
)

data class SqliteQueryPage(
    val tableName: String,
    val isView: Boolean,
    val hasRowId: Boolean,
    val columns: List<SqliteColumnInfo>,
    val rows: List<SqliteRow>,
    val totalMatchedRows: Long,
    val page: Int,
    val pageSize: Int
) {
    val totalPages: Int
        get() = if (totalMatchedRows <= 0L) 1 else ((totalMatchedRows + pageSize - 1L) / pageSize).toInt()
}

sealed class SqlExecutionResult {
    data class QueryResult(
        val columns: List<String>,
        val rows: List<List<SqliteCellValue>>,
        val truncated: Boolean
    ) : SqlExecutionResult()

    data class MutationResult(
        val affectedRows: Int?,
        val message: String
    ) : SqlExecutionResult()
}

class SqliteSession(
    private val sessionDir: File,
    private val dbFile: File
) {
    private var db: SQLiteDatabase? = null
    var isReadOnly: Boolean = false
        private set

    companion object {
        private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        fun isValidSqliteHeader(bytes: ByteArray): Boolean {
            if (bytes.size < SQLITE_MAGIC.size) return false
            for (i in SQLITE_MAGIC.indices) {
                if (bytes[i] != SQLITE_MAGIC[i]) return false
            }
            return true
        }

        private fun isValidWalHeader(bytes: ByteArray): Boolean {
            if (bytes.size < 32) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            return b0 == 0x37 && b1 == 0x7F && b2 == 0x06 && (b3 == 0x82 || b3 == 0x83)
        }

        fun openFromBytes(
            context: Context,
            dbBytes: ByteArray,
            walBytes: ByteArray? = null,
            shmBytes: ByteArray? = null
        ): SqliteSession {
            if (dbBytes.isEmpty()) {
                throw IllegalArgumentException("数据库文件为空 (0 B)")
            }
            if (!isValidSqliteHeader(dbBytes)) {
                throw IllegalArgumentException("文件头不是有效的 SQLite 3 数据库格式")
            }

            val rootCache = File(context.cacheDir, "sqlite_viewer_sessions")
            if (!rootCache.exists()) rootCache.mkdirs()
            // Best-effort cleanup of stale orphaned sessions older than 2 hours
            val cutoff = System.currentTimeMillis() - 2 * 60 * 60 * 1000L
            rootCache.listFiles()?.forEach { old ->
                if (old.isDirectory && old.lastModified() < cutoff) {
                    old.deleteRecursively()
                }
            }

            val sessionDir = File(rootCache, UUID.randomUUID().toString())
            sessionDir.mkdirs()
            val dbFile = File(sessionDir, "work.db")
            dbFile.writeBytes(dbBytes)

            if (walBytes != null && walBytes.isNotEmpty() && isValidWalHeader(walBytes)) {
                File(sessionDir, "work.db-wal").writeBytes(walBytes)
                if (shmBytes != null && shmBytes.isNotEmpty()) {
                    File(sessionDir, "work.db-shm").writeBytes(shmBytes)
                }
            }

            val session = SqliteSession(sessionDir, dbFile)
            session.openDatabaseInternal()
            return session
        }
    }

    private fun openDatabaseInternal() {
        closeDatabaseOnly()
        try {
            val opened = SQLiteDatabase.openDatabase(
                dbFile.path,
                null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            )
            db = opened
            isReadOnly = false
            // Merge WAL entries if any into single main db file cleanly
            try {
                opened.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)?.use { it.moveToFirst() }
                opened.rawQuery("PRAGMA journal_mode=DELETE", null)?.use { it.moveToFirst() }
            } catch (_: Exception) {
            }
        } catch (_: Exception) {
            val roOpened = SQLiteDatabase.openDatabase(
                dbFile.path,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            )
            db = roOpened
            isReadOnly = true
        }
    }

    private fun requireDb(): SQLiteDatabase {
        return db ?: throw IllegalStateException("数据库会话已关闭")
    }

    private fun quoteIdent(identifier: String): String {
        return "\"" + identifier.replace("\"", "\"\"") + "\""
    }

    fun getDatabaseMeta(): Pair<Int, Long> {
        val database = requireDb()
        val pageSize = try {
            database.rawQuery("PRAGMA page_size", null)?.use {
                if (it.moveToFirst()) it.getInt(0) else 0
            } ?: 0
        } catch (_: Exception) {
            0
        }
        val userVersion = try {
            database.rawQuery("PRAGMA user_version", null)?.use {
                if (it.moveToFirst()) it.getLong(0) else 0L
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
        return pageSize to userVersion
    }

    fun listTables(): List<SqliteTableInfo> {
        val database = requireDb()
        val rawList = mutableListOf<Triple<String, String, String>>()
        database.rawQuery(
            "SELECT name, type, COALESCE(sql, '') FROM sqlite_master WHERE type IN ('table', 'view') ORDER BY name COLLATE NOCASE",
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0) ?: continue
                val type = cursor.getString(1) ?: "table"
                val sql = cursor.getString(2) ?: ""
                rawList.add(Triple(name, type, sql))
            }
        }

        return rawList.map { (name, type, sql) ->
            val count = try {
                database.rawQuery("SELECT COUNT(*) FROM ${quoteIdent(name)}", null)?.use { c ->
                    if (c.moveToFirst()) c.getLong(0) else 0L
                } ?: 0L
            } catch (_: Exception) {
                -1L
            }
            SqliteTableInfo(name = name, type = type, sql = sql, rowCount = count)
        }.sortedWith(
            compareBy<SqliteTableInfo>(
                { it.isSystemTable },
                { it.isView },
                { it.name.lowercase() }
            )
        )
    }

    fun getTableColumns(tableName: String): List<SqliteColumnInfo> {
        val database = requireDb()
        val cols = mutableListOf<SqliteColumnInfo>()
        database.rawQuery("PRAGMA table_info(${quoteIdent(tableName)})", null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val cid = cursor.getInt(0)
                val name = cursor.getString(1) ?: ""
                val type = cursor.getString(2) ?: ""
                val notNull = cursor.getInt(3) != 0
                val dflt = if (cursor.isNull(4)) null else cursor.getString(4)
                val pk = cursor.getInt(5)
                cols.add(
                    SqliteColumnInfo(
                        cid = cid,
                        name = name,
                        type = type,
                        notNull = notNull,
                        defaultValue = dflt,
                        primaryKeyOrder = pk
                    )
                )
            }
        }
        return cols
    }

    fun tableSupportsRowId(tableName: String, isView: Boolean): Boolean {
        if (isView) return false
        val database = requireDb()
        return try {
            database.rawQuery("SELECT _rowid_ FROM ${quoteIdent(tableName)} LIMIT 0", null)?.use { }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun queryTablePage(
        tableInfo: SqliteTableInfo,
        searchQuery: String = "",
        sortColumn: String? = null,
        sortAscending: Boolean = true,
        page: Int = 0,
        pageSize: Int = 50
    ): SqliteQueryPage {
        val database = requireDb()
        val columns = getTableColumns(tableInfo.name)
        val hasRowId = tableSupportsRowId(tableInfo.name, tableInfo.isView)
        val qTable = quoteIdent(tableInfo.name)

        val trimmedSearch = searchQuery.trim()
        val whereClause: String
        val bindArgs: Array<String>
        if (trimmedSearch.isNotEmpty() && columns.isNotEmpty()) {
            val predicates = columns.joinToString(" OR ") { col ->
                "CAST(${quoteIdent(col.name)} AS TEXT) LIKE ?"
            }
            whereClause = " WHERE $predicates"
            val pattern = "%$trimmedSearch%"
            bindArgs = Array(columns.size) { pattern }
        } else {
            whereClause = ""
            bindArgs = emptyArray()
        }

        val totalMatched = database.rawQuery(
            "SELECT COUNT(*) FROM $qTable$whereClause",
            bindArgs
        )?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        } ?: 0L

        val validSortCol = columns.firstOrNull { it.name == sortColumn }?.name
        val orderByClause = if (validSortCol != null) {
            " ORDER BY ${quoteIdent(validSortCol)} ${if (sortAscending) "ASC" else "DESC"}"
        } else if (hasRowId) {
            " ORDER BY _rowid_ ASC"
        } else {
            ""
        }

        val totalPages = if (totalMatched <= 0L) 1 else ((totalMatched + pageSize - 1L) / pageSize).toInt()
        val safePage = page.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        val offset = safePage * pageSize

        val selectPrefix = if (hasRowId) "SELECT _rowid_ AS __adb_internal_rowid__, *" else "SELECT *"
        val sql = "$selectPrefix FROM $qTable$whereClause$orderByClause LIMIT $pageSize OFFSET $offset"

        val rows = mutableListOf<SqliteRow>()
        database.rawQuery(sql, bindArgs)?.use { cursor ->
            while (cursor.moveToNext()) {
                val rowId = if (hasRowId && !cursor.isNull(0)) cursor.getLong(0) else null
                val startColIdx = if (hasRowId) 1 else 0
                val cellCount = (cursor.columnCount - startColIdx).coerceAtLeast(0)
                val cells = ArrayList<SqliteCellValue>(cellCount)
                for (i in 0 until cellCount) {
                    cells.add(readCursorCell(cursor, startColIdx + i))
                }
                rows.add(SqliteRow(rowId = rowId, cells = cells))
            }
        }

        return SqliteQueryPage(
            tableName = tableInfo.name,
            isView = tableInfo.isView,
            hasRowId = hasRowId,
            columns = columns,
            rows = rows,
            totalMatchedRows = totalMatched,
            page = safePage,
            pageSize = pageSize
        )
    }

    private fun readCursorCell(cursor: Cursor, index: Int): SqliteCellValue {
        return try {
            when (cursor.getType(index)) {
                Cursor.FIELD_TYPE_NULL -> SqliteCellValue(
                    displayText = "NULL",
                    rawText = "",
                    fieldType = SqliteFieldType.NULL
                )
                Cursor.FIELD_TYPE_INTEGER -> {
                    val v = cursor.getLong(index).toString()
                    SqliteCellValue(displayText = v, rawText = v, fieldType = SqliteFieldType.INTEGER)
                }
                Cursor.FIELD_TYPE_FLOAT -> {
                    val d = cursor.getDouble(index)
                    val v = d.toString()
                    SqliteCellValue(displayText = v, rawText = v, fieldType = SqliteFieldType.FLOAT)
                }
                Cursor.FIELD_TYPE_STRING -> {
                    val s = cursor.getString(index) ?: ""
                    SqliteCellValue(displayText = s, rawText = s, fieldType = SqliteFieldType.TEXT)
                }
                Cursor.FIELD_TYPE_BLOB -> {
                    val blob = cursor.getBlob(index) ?: ByteArray(0)
                    val hex = blob.take(64).joinToString(" ") { b ->
                        val v = b.toInt() and 0xFF
                        v.toString(16).uppercase().padStart(2, '0')
                    } + if (blob.size > 64) " ..." else ""
                    SqliteCellValue(
                        displayText = "[BLOB ${blob.size} B]",
                        rawText = hex,
                        fieldType = SqliteFieldType.BLOB,
                        blobSize = blob.size,
                        blobHexPreview = hex
                    )
                }
                else -> {
                    val s = cursor.getString(index) ?: ""
                    SqliteCellValue(displayText = s, rawText = s, fieldType = SqliteFieldType.TEXT)
                }
            }
        } catch (_: Exception) {
            SqliteCellValue(
                displayText = "[数据过大/无法预览]",
                rawText = "",
                fieldType = SqliteFieldType.BLOB
            )
        }
    }

    private fun buildWhereClauseAndArgs(
        hasRowId: Boolean,
        columns: List<SqliteColumnInfo>,
        row: SqliteRow
    ): Pair<String, List<Any?>> {
        if (hasRowId && row.rowId != null) {
            return "_rowid_ = ?" to listOf(row.rowId)
        }
        val pkCols = columns.mapIndexedNotNull { idx, col ->
            if (col.isPrimaryKey) idx to col else null
        }
        val targetCols = if (pkCols.isNotEmpty()) {
            pkCols
        } else {
            columns.mapIndexedNotNull { idx, col ->
                val cell = row.cells.getOrNull(idx)
                if (cell != null && !cell.isBlob) idx to col else null
            }
        }
        if (targetCols.isEmpty()) {
            throw IllegalStateException("该表缺少 ROWID 或主键，无法精确定位行记录")
        }
        val parts = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        for ((idx, col) in targetCols) {
            val cell = row.cells.getOrNull(idx)
            val qCol = quoteIdent(col.name)
            if (cell == null || cell.isNull) {
                parts.add("$qCol IS NULL")
            } else {
                parts.add("$qCol = ?")
                args.add(cellToBindArg(cell))
            }
        }
        return parts.joinToString(" AND ") to args
    }

    private fun cellToBindArg(cell: SqliteCellValue): Any? {
        return when (cell.fieldType) {
            SqliteFieldType.NULL -> null
            SqliteFieldType.INTEGER -> cell.rawText.toLongOrNull() ?: cell.rawText
            SqliteFieldType.FLOAT -> cell.rawText.toDoubleOrNull() ?: cell.rawText
            SqliteFieldType.TEXT -> cell.rawText
            SqliteFieldType.BLOB -> cell.rawText
        }
    }

    private fun parseTypedInput(
        rawValue: String,
        isNull: Boolean,
        targetType: SqliteFieldType
    ): Any? {
        if (isNull) return null
        return when (targetType) {
            SqliteFieldType.NULL -> null
            SqliteFieldType.INTEGER -> rawValue.trim().toLongOrNull()
                ?: throw IllegalArgumentException("无法将 \"$rawValue\" 解析为整数 (INTEGER)")
            SqliteFieldType.FLOAT -> rawValue.trim().toDoubleOrNull()
                ?: throw IllegalArgumentException("无法将 \"$rawValue\" 解析为浮点数 (REAL)")
            SqliteFieldType.TEXT -> rawValue
            SqliteFieldType.BLOB -> throw IllegalArgumentException("暂不支持直接文本编辑 BLOB 二进制字段")
        }
    }

    fun updateRowCells(
        tableName: String,
        hasRowId: Boolean,
        columns: List<SqliteColumnInfo>,
        originalRow: SqliteRow,
        updatedFields: Map<String, Triple<String, Boolean, SqliteFieldType>>
    ) {
        if (isReadOnly) throw IllegalStateException("数据库以只读模式打开，无法修改")
        if (updatedFields.isEmpty()) return
        val database = requireDb()
        val (whereSql, whereArgs) = buildWhereClauseAndArgs(hasRowId, columns, originalRow)

        val setClauses = mutableListOf<String>()
        val bindArgs = mutableListOf<Any?>()
        for ((colName, valueTriple) in updatedFields) {
            setClauses.add("${quoteIdent(colName)} = ?")
            bindArgs.add(parseTypedInput(valueTriple.first, valueTriple.second, valueTriple.third))
        }
        bindArgs.addAll(whereArgs)

        val sql = "UPDATE ${quoteIdent(tableName)} SET ${setClauses.joinToString(", ")} WHERE $whereSql"
        database.execSQL(sql, bindArgs.toTypedArray())
    }

    fun insertRow(
        tableName: String,
        columns: List<SqliteColumnInfo>,
        valuesByColumn: Map<String, Triple<String, Boolean, SqliteFieldType>>
    ) {
        if (isReadOnly) throw IllegalStateException("数据库以只读模式打开，无法新增行")
        val database = requireDb()
        val insertCols = mutableListOf<String>()
        val bindArgs = mutableListOf<Any?>()

        for (col in columns) {
            val entry = valuesByColumn[col.name] ?: continue
            val (raw, isNull, type) = entry
            // If user leaves a primary key / default column empty and didn't explicitly mark NULL, let SQLite auto-fill
            if (!isNull && raw.isEmpty() && (col.isPrimaryKey || col.defaultValue != null)) {
                continue
            }
            insertCols.add(quoteIdent(col.name))
            bindArgs.add(parseTypedInput(raw, isNull, type))
        }

        val sql = if (insertCols.isEmpty()) {
            "INSERT INTO ${quoteIdent(tableName)} DEFAULT VALUES"
        } else {
            val placeholders = insertCols.joinToString(", ") { "?" }
            "INSERT INTO ${quoteIdent(tableName)} (${insertCols.joinToString(", ")}) VALUES ($placeholders)"
        }
        database.execSQL(sql, bindArgs.toTypedArray())
    }

    fun deleteRow(
        tableName: String,
        hasRowId: Boolean,
        columns: List<SqliteColumnInfo>,
        row: SqliteRow
    ) {
        if (isReadOnly) throw IllegalStateException("数据库以只读模式打开，无法删除行")
        val database = requireDb()
        val (whereSql, whereArgs) = buildWhereClauseAndArgs(hasRowId, columns, row)
        val sql = "DELETE FROM ${quoteIdent(tableName)} WHERE $whereSql"
        database.execSQL(sql, whereArgs.toTypedArray())
    }

    fun executeCustomSql(rawSql: String, maxPreviewRows: Int = 200): SqlExecutionResult {
        val database = requireDb()
        val cleaned = rawSql.trim().removeSuffix(";").trim()
        if (cleaned.isEmpty()) {
            throw IllegalArgumentException("请输入 SQL 语句")
        }
        val firstToken = cleaned
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("--") }
            ?.substringBefore(' ')
            ?.substringBefore('\t')
            ?.uppercase() ?: ""

        val isQuery = firstToken in setOf("SELECT", "PRAGMA", "EXPLAIN", "WITH")
        if (isQuery) {
            database.rawQuery(cleaned, null)?.use { cursor ->
                val cols = cursor.columnNames.toList()
                val resultRows = mutableListOf<List<SqliteCellValue>>()
                var truncated = false
                while (cursor.moveToNext()) {
                    if (resultRows.size >= maxPreviewRows) {
                        truncated = true
                        break
                    }
                    val row = ArrayList<SqliteCellValue>(cols.size)
                    for (i in cols.indices) {
                        row.add(readCursorCell(cursor, i))
                    }
                    resultRows.add(row)
                }
                return SqlExecutionResult.QueryResult(cols, resultRows, truncated)
            }
            return SqlExecutionResult.QueryResult(emptyList(), emptyList(), false)
        } else {
            if (isReadOnly) {
                throw IllegalStateException("当前数据库为只读模式，无法执行修改语句")
            }
            return when (firstToken) {
                "INSERT", "UPDATE", "DELETE" -> {
                    val stmt = database.compileStatement(cleaned)
                    val affected = try {
                        stmt.executeUpdateDelete()
                    } finally {
                        stmt.close()
                    }
                    SqlExecutionResult.MutationResult(
                        affectedRows = affected,
                        message = "执行成功，影响 $affected 行"
                    )
                }
                else -> {
                    database.execSQL(cleaned)
                    SqlExecutionResult.MutationResult(
                        affectedRows = null,
                        message = "SQL 语句执行成功"
                    )
                }
            }
        }
    }

    fun exportCleanBytes(): ByteArray {
        val database = db
        if (database != null && !isReadOnly) {
            try {
                database.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)?.use { it.moveToFirst() }
                database.rawQuery("PRAGMA journal_mode=DELETE", null)?.use { it.moveToFirst() }
            } catch (_: Exception) {
            }
        }
        closeDatabaseOnly()
        val bytes = dbFile.readBytes()
        openDatabaseInternal()
        return bytes
    }

    private fun closeDatabaseOnly() {
        try {
            db?.close()
        } catch (_: Exception) {
        } finally {
            db = null
        }
    }

    fun closeAndCleanup() {
        closeDatabaseOnly()
        try {
            sessionDir.deleteRecursively()
        } catch (_: Exception) {
        }
    }
}
