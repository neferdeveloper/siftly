package com.swipedelete.app.ui.duplicates

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import com.swipedelete.app.data.model.MediaItem
import java.io.File
import java.nio.ByteBuffer

internal data class Signature(val digest: String?, val frames: List<DuplicateRules.Sample> = emptyList(), val duration: Long = 0)

// Device-local index, retained on upgrade but never restored on another device. Swipes, tags and trash live in a separate Room database.
internal class DuplicateCache(private val ctx: Context) : SQLiteOpenHelper(
    ctx, File(ctx.noBackupFilesDir, NAME).absolutePath, null, 2
) {
    companion object {
        fun exists(ctx: Context) = File(ctx.noBackupFilesDir, NAME).isFile || File(ctx.cacheDir, NAME).isFile
        private const val NAME = "siftly-duplicates.db"
    }
    private var migrated = false
    private val pending = ArrayList<ContentValues>(48)
    private var enabled = true

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE signature(id INTEGER PRIMARY KEY, stamp TEXT NOT NULL, digest TEXT, frames BLOB, duration INTEGER, cluster INTEGER)")
        val legacy = File(ctx.cacheDir, NAME)
        if (!legacy.isFile || legacy.absolutePath == db.path) return
        try {
            SQLiteDatabase.openDatabase(legacy.path, null, SQLiteDatabase.OPEN_READONLY).use { old ->
                old.rawQuery("SELECT id,stamp,digest,frames,duration FROM signature", null).use { rows ->
                    while (rows.moveToNext()) {
                        db.execSQL("INSERT OR REPLACE INTO signature(id,stamp,digest,frames,duration) VALUES (?,?,?,?,?)",
                            arrayOf(rows.getLong(0), rows.getString(1), rows.getString(2), rows.getBlob(3), rows.getLong(4)))
                    }
                }
            }
            migrated = true
        } catch (_: SQLiteException) {
            // A damaged legacy cache must not prevent fresh scans.
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        // The creation transaction has committed.
        if (migrated) SQLiteDatabase.deleteDatabase(File(ctx.cacheDir, NAME))
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE signature ADD COLUMN cluster INTEGER")
    }

    private fun stamp(item: MediaItem) =
        "${item.uri}|${item.dateModified}|${item.generation}|${item.size}|${item.duration}|${item.width}x${item.height}" +
            if (item.isVideo) "|edge-probes-v2" else ""

    // Only the lightweight columns are needed to reopen a completed analysis.
    // A null cluster means a signature was committed before the scan finished.
    data class Snapshot(val groups: Map<Long, DuplicateGroup>, val known: Int, val indexed: Int)

    fun snapshot(items: List<MediaItem>, favorites: Set<Long>): Snapshot {
        val available = items.associateBy { it.id }
        val members = linkedMapOf<Long, MutableList<MediaItem>>()
        val firstDigest = hashMapOf<Long, String?>()
        var known = 0
        var indexed = 0
        try {
            readableDatabase.rawQuery("SELECT id,stamp,cluster,digest FROM signature", null).use { c ->
                while (c.moveToNext()) {
                    val item = available[c.getLong(0)] ?: continue
                    if (stamp(item) != c.getString(1)) continue
                    known++
                    if (c.isNull(2)) continue
                    val key = c.getLong(2)
                    val group = members.getOrPut(key) { mutableListOf() }
                    if (group.isEmpty()) firstDigest[key] = c.getString(3)
                    else if (firstDigest[key] != c.getString(3)) firstDigest[key] = null
                    group.add(item)
                    indexed++
                }
            }
        } catch (_: SQLiteException) { return Snapshot(emptyMap(), 0, 0) }
        val groups = linkedMapOf<Long, DuplicateGroup>()
        for ((key, group) in members) if (group.size > 1) {
            groups[key] = duplicateGroup(group, firstDigest[key] != null, favorites)
        }
        return Snapshot(groups, known, indexed)
    }

    val previous = hashMapOf<Long, Long>()
    // A signature replacement clears its cluster. Commit memberships as a unit
    // so interruption cannot join unrelated content through a recycled media ID.
    fun checkpoint(memberships: Map<Long, Long>) {
        commit()
        if (!enabled) return
        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                db.compileStatement("UPDATE signature SET cluster=? WHERE id=?").use { stmt ->
                    for ((id, key) in memberships) {
                        if (previous[id] == key) continue
                        stmt.bindLong(1, key)
                        stmt.bindLong(2, id)
                        stmt.executeUpdateDelete()
                    }
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            previous.putAll(memberships)
        } catch (_: SQLiteException) { enabled = false }
    }

    fun load(items: List<MediaItem>): Map<Long, Signature> {
        val available = items.associateBy { it.id }
        previous.clear()
        val signatures = hashMapOf<Long, Signature>()
        val obsolete = mutableListOf<Long>()
        try {
            readableDatabase.rawQuery("SELECT id,stamp,digest,frames,duration,cluster FROM signature", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val item = available[id]
                    if (item == null || stamp(item) != c.getString(1)) {
                        obsolete.add(id)
                        continue
                    }
                    val data = ByteBuffer.wrap(c.getBlob(3))
                    val n = if (item.isVideo) 4 else 1
                    if (data.remaining() != 0 && data.remaining() != n * 208 &&
                        !(item.isVideo && data.remaining() == 2 * 208)) continue
                    val frames = List(data.remaining() / 208) {
                        DuplicateRules.Sample(data.long, data.long, IntArray(64) {
                            ((data.get().toInt() and 255) shl 16) or ((data.get().toInt() and 255) shl 8) or
                                (data.get().toInt() and 255)
                        })
                    }
                    if (!c.isNull(5)) previous[id] = c.getLong(5)
                    signatures[id] = Signature(c.getString(2), frames, c.getLong(4))
                }
            }
            for (batch in obsolete.chunked(400)) {
                writableDatabase.delete("signature", "id IN (${batch.joinToString(",")})", null)
            }
        } catch (_: SQLiteException) { enabled = false }
        return signatures
    }

    fun stage(item: MediaItem, signature: Signature) {
        if (!enabled || item.size <= 0 || (item.dateModified <= 0 && item.generation <= 0)) return
        val bytes = ByteBuffer.allocate(signature.frames.size * 208)
        for (frame in signature.frames) {
            bytes.putLong(frame.edges).putLong(frame.tone)
            for (color in frame.pixels) {
                bytes.put((color ushr 16).toByte()).put((color ushr 8).toByte()).put(color.toByte())
            }
        }
        previous.remove(item.id)
        pending.add(ContentValues().apply {
            put("id", item.id)
            put("stamp", stamp(item))
            put("digest", signature.digest)
            put("frames", bytes.array())
            put("duration", signature.duration)
        })
        if (pending.size >= 48) commit()
    }

    fun commit() {
        if (!enabled || pending.isEmpty()) return
        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                pending.forEach { db.replaceOrThrow("signature", null, it) }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        } catch (_: SQLiteException) { enabled = false }
        finally { pending.clear() }
    }
}
