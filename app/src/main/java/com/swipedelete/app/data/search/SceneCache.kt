package com.swipedelete.app.data.search

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.swipedelete.app.data.model.MediaItem
import java.io.File

internal data class SceneHints(val caption: String, val scene: String)

internal fun MediaItem.cacheKey() = "$uri|$dateModified|$size"

/** Disposable, app-private metadata. No frames, originals or user tags in this database. */
internal class SceneCache(context: Context) : SQLiteOpenHelper(
    context, File(context.cacheDir, "scene_hints.db").absolutePath, null, 1
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE hints (uri TEXT PRIMARY KEY, stamp TEXT, caption TEXT, scene TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE hints")
        onCreate(db)
    }

    fun load(items: List<MediaItem>): Map<String, SceneHints> {
        val available = items.mapTo(hashSetOf()) { it.cacheKey() }
        val rows = mutableMapOf<String, SceneHints>()
        val stale = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT stamp, caption, scene FROM hints", null).use { cursor ->
            while (cursor.moveToNext()) {
                val stamp = cursor.getString(0)
                if (stamp in available) rows[stamp] = SceneHints(cursor.getString(1), cursor.getString(2))
                else stale += stamp
            }
        }
        stale.chunked(400).forEach { batch ->
            val params = batch.joinToString(",") { "?" }
            writableDatabase.delete("hints", "stamp IN ($params)", batch.toTypedArray())
        }
        return rows
    }

    fun save(item: MediaItem, hints: SceneHints) {
        writableDatabase.replaceOrThrow("hints", null, ContentValues().apply {
            put("uri", item.uri.toString())
            put("stamp", item.cacheKey())
            put("caption", hints.caption)
            put("scene", hints.scene)
        })
    }

    fun clear() = writableDatabase.delete("hints", null, null)
}
