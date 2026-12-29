package com.tara.assistant

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class MemoryEntry(
    val id: Long,
    val note: String,
    val category: String,
    val updatedAt: Long
)

/**
 * On-device SQLite long-term memory with lightweight keyword/semantic relevance
 * scoring so Tara remembers preferences, routines, and important past facts.
 */
class SmartMemoryStore(context: Context) :
    SQLiteOpenHelper(context, "tara_memory.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                note TEXT NOT NULL,
                category TEXT NOT NULL DEFAULT 'general',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS memories")
        onCreate(db)
    }

    fun addOrUpdate(note: String, category: String = inferCategory(note)) {
        val clean = note.trim()
        if (clean.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        // Avoid exact duplicates
        val cursor = db.rawQuery(
            "SELECT id FROM memories WHERE LOWER(note) = LOWER(?) LIMIT 1",
            arrayOf(clean)
        )
        val existsId = if (cursor.moveToFirst()) cursor.getLong(0) else -1L
        cursor.close()

        val values = ContentValues().apply {
            put("note", clean)
            put("category", category)
            put("updated_at", now)
        }
        if (existsId > 0) {
            db.update("memories", values, "id = ?", arrayOf(existsId.toString()))
        } else {
            db.insert("memories", null, values)
        }
    }

    fun delete(id: Long) {
        writableDatabase.delete("memories", "id = ?", arrayOf(id.toString()))
    }

    fun getAll(): List<MemoryEntry> {
        val out = mutableListOf<MemoryEntry>()
        val c = readableDatabase.rawQuery(
            "SELECT id, note, category, updated_at FROM memories ORDER BY updated_at DESC",
            null
        )
        while (c.moveToNext()) {
            out.add(MemoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
        }
        c.close()
        return out
    }

    /**
     * Returns top relevant memories scored by token overlap + recency boost.
     */
    fun getRelevant(query: String, limit: Int = 8): List<MemoryEntry> {
        val all = getAll()
        if (all.size <= limit) return all
        val queryTokens = tokenize(query)
        val now = System.currentTimeMillis()
        return all.sortedByDescending { entry ->
            val memTokens = tokenize(entry.note + " " + entry.category)
            val overlap = queryTokens.count { q -> memTokens.any { m -> m == q || m.startsWith(q) || q.startsWith(m) } }
            val ageHours = ((now - entry.updatedAt).coerceAtLeast(0L)) / 3_600_000.0
            val recency = 1.0 / (1.0 + ageHours / 24.0)
            overlap * 3.0 + recency
        }.take(limit)
    }

    /**
     * Lightly migrates any older memories saved in SharedPreferences.
     */
    fun migrateLegacy(prefs: Prefs) {
        val legacy = prefs.getMemories()
        if (legacy.isNotEmpty() && getAll().isEmpty()) {
            legacy.forEach { addOrUpdate(it) }
        }
    }

    private fun tokenize(text: String): Set<String> {
        val stop = setOf("hai", "ka", "ki", "ke", "ko", "mein", "se", "aur", "the", "is", "are", "to", "a", "an", "mera", "meri", "mujhe")
        return text.lowercase()
            .split(Regex("[^a-z0-9\\u0900-\\u097f]+"))
            .filter { it.length >= 2 && it !in stop }
            .toSet()
    }

    private fun inferCategory(note: String): String {
        val t = note.lowercase()
        return when {
            t.contains("pasand") || t.contains("love") || t.contains("favorite") || t.contains("chai") || t.contains("coffee") -> "preference"
            t.contains("subah") || t.contains("raat") || t.contains("daily") || t.contains("routine") || t.contains("alarm") -> "routine"
            t.contains("exam") || t.contains("goal") || t.contains("study") || t.contains("job") || t.contains("project") -> "goal"
            t.contains("naam") || t.contains("friend") || t.contains("mummy") || t.contains("papa") || t.contains("bhai") -> "person"
            else -> "general"
        }
    }
}
