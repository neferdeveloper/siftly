package com.swipedelete.app.ui.edit

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.util.Locale

/** Encodes completely before opening the original file for replacement. All calls run on IO. */
class EditedImageWriter(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val cacheDir = context.applicationContext.cacheDir

    data class Prepared(val file: File, val mimeType: String, val replacementName: String?)

    fun requiresJpegConversion(uri: Uri): Boolean = normalizedMime(uri) !in setOf("image/jpeg", "image/png", "image/webp")

    private fun normalizedMime(uri: Uri): String = resolver.getType(uri).orEmpty()
        .substringBefore(';').lowercase(Locale.ROOT).let { if (it == "image/jpg") "image/jpeg" else it }

    fun prepare(uri: Uri, bitmap: Bitmap): Prepared {
        val originalMime = normalizedMime(uri)
        val mime = when (originalMime) {
            "image/png", "image/webp" -> originalMime
            else -> "image/jpeg"
        }
        val format = when (mime) {
            "image/png" -> Bitmap.CompressFormat.PNG
            "image/webp" -> Bitmap.CompressFormat.WEBP
            else -> Bitmap.CompressFormat.JPEG
        }
        val name = if (mime != originalMime) {
            val originalName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "siftly"
            originalName.substringBeforeLast('.', originalName) + ".jpg"
        } else null
        val file = File.createTempFile("siftly-edit-", ".image", cacheDir)
        try {
            file.outputStream().use { check(bitmap.compress(format, 95, it)) { "Görsel kodlanamadı" } }
            check(file.length() > 0) { "Görsel boş" }
            return Prepared(file, mime, name)
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
    }

    fun write(uri: Uri, prepared: Prepared) {
        val output = resolver.openOutputStream(uri, "wt") ?: error("Dosya yazmak için açılamadı")
        output.use { to -> prepared.file.inputStream().use { from -> from.copyTo(to) } }
        if (uri.authority == MediaStore.AUTHORITY) {
            check(resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.DATE_MODIFIED, System.currentTimeMillis() / 1000)
                put(MediaStore.MediaColumns.MIME_TYPE, prepared.mimeType)
                prepared.replacementName?.let { put(MediaStore.MediaColumns.DISPLAY_NAME, it) }
            }, null, null) > 0) { "Dosya bilgileri güncellenemedi" }
        }
    }
}
