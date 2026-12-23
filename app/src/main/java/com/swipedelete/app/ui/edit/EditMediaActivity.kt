package com.swipedelete.app.ui.edit

import android.graphics.drawable.GradientDrawable
import androidx.core.view.isVisible
import kotlin.math.roundToInt
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Matrix
import android.view.LayoutInflater
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.swipedelete.app.databinding.BottomSheetSaveChoiceBinding
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.swipedelete.app.R
import com.swipedelete.app.databinding.ActivityEditMediaBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class EditMediaActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEditMediaBinding

    private var mediaUri: Uri? = null
    private var mediaId: Long = -1L
    private var rotationSteps = 0
    private var isDrawMode = false

    private var currentBitmap: Bitmap? = null
    private var downsampled = false

    private val imageWriter by lazy { EditedImageWriter(this) }
    private val editOperations = mutableListOf<ImageEditOperation>()
    private var pendingWrite: EditedImageWriter.Prepared? = null
    private var saving = false

    companion object {
        const val EXTRA_MEDIA_URI = "extra_media_uri"
        const val EXTRA_MEDIA_ID = "extra_media_id"
        const val RESULT_UPDATED_URI = "result_updated_uri"

        fun newIntent(context: Context, uri: Uri, mediaId: Long): Intent {
            return Intent(context, EditMediaActivity::class.java).apply {
                putExtra(EXTRA_MEDIA_URI, uri.toString())
                putExtra(EXTRA_MEDIA_ID, mediaId)
            }
        }
    }

    private val writeRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && pendingWrite != null) {
            lifecycleScope.launch {
                try { writePendingOverwrite(canRequestPermission = false) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { showSaveError() }
            }
        } else {
            pendingWrite?.file?.delete()
            pendingWrite = null
            setSaving(false)
            Toast.makeText(this, "İzin verilmedi; orijinal değiştirilmedi", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditMediaBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.swipedelete.app.utils.LiquidGlass.clipCircleButtons(binding.root)

        mediaUri = intent.getStringExtra(EXTRA_MEDIA_URI)?.let { Uri.parse(it) }
        mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, -1L)

        if (mediaUri == null) { finish(); return }
        savedInstanceState?.getString("pending_write_file")?.let { path ->
            val file = File(path)
            if (file.isFile && file.canonicalFile.parentFile == cacheDir.canonicalFile) {
                pendingWrite = EditedImageWriter.Prepared(file,
                    savedInstanceState.getString("pending_write_mime") ?: "image/jpeg",
                    savedInstanceState.getString("pending_write_name"))
                setSaving(true)
            }
        }

        setupTools()
        setupSwatches()
        switchMode(false)
        binding.cropView.drawAnnotations = binding.drawingCanvas::render
        binding.cropView.onSelectionChanged = ::updateUndo
        binding.drawingCanvas.onDrawingChanged = ::updateUndo
        binding.btnCloseEdit.setOnClickListener { finish() }
        setSaving(saving)
        loadBitmapAsync(mediaUri!!)
    }

    private fun loadBitmapAsync(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                        val longest = maxOf(info.size.width, info.size.height)
                        downsampled = longest > 4096
                        if (downsampled) {
                            val scale = 4096f / longest
                            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                        }
                    }
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    val options = BitmapFactory.Options()
                    downsampled = maxOf(bounds.outWidth, bounds.outHeight) > 4096
                    while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 4096) options.inSampleSize *= 2
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                }
                withContext(Dispatchers.Main) {
                    currentBitmap = bmp
                    binding.cropView.setImageBitmap(bmp)
                    if (bmp != null) binding.drawingCanvas.setImageSize(bmp.width, bmp.height)
                    setSaving(saving)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) {
                withContext(Dispatchers.Main) { Toast.makeText(this@EditMediaActivity, R.string.operation_failed, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun setupTools() {
        binding.toolCrop.root.setOnClickListener { switchMode(false) }
        binding.toolDraw.root.setOnClickListener {
            if (!isDrawMode) applyCropToWorkingBitmap()
            switchMode(true)
        }
        binding.toolCrop.toolIcon.setImageResource(R.drawable.ic_crop)
        binding.toolCrop.toolLabel.setText(R.string.edit_crop)
        binding.toolDraw.toolIcon.setImageResource(R.drawable.ic_pencil)
        binding.toolDraw.toolLabel.setText(R.string.edit_draw)
        binding.toolUndo.toolIcon.setImageResource(R.drawable.ic_undo)
        binding.toolUndo.toolLabel.setText(R.string.edit_undo)
        binding.toolRotate.toolIcon.setImageResource(R.drawable.ic_rotate)
        binding.toolRotate.toolLabel.setText(R.string.edit_rotate)

        binding.toolUndo.root.setOnClickListener {
            if (isDrawMode) binding.drawingCanvas.undo()
            else binding.cropView.setImageBitmap(currentBitmap)
            updateUndo()
        }
        binding.toolRotate.root.setOnClickListener {
            if (!isDrawMode) applyCropToWorkingBitmap()
            val source = currentBitmap ?: return@setOnClickListener
            val rotated = ImageEditOperation.RotateClockwise.applyTo(source)
            binding.drawingCanvas.transformStrokes(Matrix().apply {
                setRotate(90f)
                postTranslate(source.height.toFloat(), 0f)
            })
            rotationSteps = (rotationSteps + 1) % 4
            editOperations += ImageEditOperation.RotateClockwise
            showBitmap(rotated)
        }
        binding.btnSaveBar.setOnClickListener { showSaveDialog() }
    }

    private fun showBitmap(bitmap: Bitmap) {
        currentBitmap = bitmap
        binding.cropView.setImageBitmap(bitmap)
        binding.ivCropPreview.setImageBitmap(bitmap)
        binding.drawingCanvas.setImageSize(bitmap.width, bitmap.height)
        updateUndo()
    }

    private fun applyCropToWorkingBitmap() {
        val source = currentBitmap ?: return
        val selection = binding.cropView.normalizedSelection()
        val operation = ImageEditOperation.Crop(selection)
        val cropped = operation.applyTo(source)
        if (cropped !== source) {
            editOperations += operation
            binding.drawingCanvas.transformStrokes(Matrix().apply {
                setTranslate(-(selection.left * source.width).roundToInt().toFloat(),
                    -(selection.top * source.height).roundToInt().toFloat())
            })
        }
        showBitmap(cropped)
    }

    private fun updateUndo() {
        val rect = binding.cropView.normalizedSelection()
        val canUndo = if (isDrawMode) binding.drawingCanvas.hasDrawing()
            else rect.left > 0f || rect.top > 0f || rect.right < 1f || rect.bottom < 1f
        binding.toolUndo.root.apply {
            isEnabled = canUndo && !saving
            alpha = if (isEnabled) 1f else 0.42f
            contentDescription = getString(if (isDrawMode) R.string.edit_undo else R.string.editor_reset)
        }
    }

    private fun switchMode(drawMode: Boolean) {
        isDrawMode = drawMode
        listOf(binding.toolCrop, binding.toolDraw).forEach { tool ->
            val active = (tool == binding.toolDraw) == drawMode
            val color = getColor(if (active) R.color.editor_ink else R.color.text_primary)
            tool.root.isSelected = active
            tool.toolIcon.setColorFilter(color)
            tool.toolLabel.setTextColor(color)
        }
        binding.cropView.isVisible = !drawMode
        binding.ivCropPreview.isVisible = drawMode
        binding.drawingCanvas.isVisible = drawMode
        binding.drawColors.isVisible = drawMode
        updateUndo()
    }

    private fun setupSwatches() {
        val swatches = listOf(
            binding.colorRed to 0xFFFF4444.toInt(), binding.colorWhite to Color.WHITE,
            binding.colorBlack to 0xFF222222.toInt(), binding.colorYellow to 0xFFFFCC00.toInt(),
            binding.colorBlue to 0xFF4488FF.toInt()
        )
        swatches.forEach { (button, color) ->
            button.setImageDrawable(GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(resources.displayMetrics.density.roundToInt(), 0x55FFFFFF)
            })
            button.setOnClickListener {
                binding.drawingCanvas.strokeColor = color
                swatches.forEach { (view, _) -> view.isSelected = view == button }
            }
        }
        binding.colorRed.isSelected = true
        binding.drawingCanvas.strokeColor = swatches.first().second
    }

    private fun showSaveDialog() {
        val hasEdits = currentBitmap != null || binding.drawingCanvas.hasDrawing() || rotationSteps != 0
        if (saving) return
        if (!hasEdits) {
            Toast.makeText(this, "Henüz bir düzenleme yapılmadı", Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = BottomSheetDialog(this)
        val sheet = BottomSheetSaveChoiceBinding.inflate(LayoutInflater.from(this))
        dialog.setContentView(sheet.root)
        if (imageWriter.requiresJpegConversion(mediaUri ?: return)) {
            sheet.overwriteHint.setText(R.string.edit_overwrite_jpeg_hint)
        }
        sheet.optionOverwrite.setOnClickListener {
            dialog.dismiss()
            saveResult(overwrite = true)
        }
        sheet.optionCopy.setOnClickListener {
            dialog.dismiss()
            saveResult(overwrite = false)
        }
        dialog.show()
    }

    private fun setSaving(value: Boolean) {
        saving = value
        val ready = !value && currentBitmap != null
        binding.btnSaveBar.setText(if (value) R.string.editor_saving else R.string.editor_save)
        binding.btnSaveBar.isEnabled = ready
        binding.toolCrop.root.isEnabled = ready
        binding.toolDraw.root.isEnabled = ready
        binding.toolRotate.root.isEnabled = ready
        binding.drawingCanvas.isEnabled = ready
        binding.cropView.isEnabled = ready
        updateUndo()
    }

    private fun showSaveError(message: String = getString(R.string.operation_failed)) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun finishSave(uri: Uri, overwrite: Boolean) {
        setResult(RESULT_OK, Intent().apply {
            putExtra(RESULT_UPDATED_URI, uri.toString())
            putExtra(EXTRA_MEDIA_ID, mediaId)
            putExtra("overwrite", overwrite)
        })
        finish()
    }

    private fun saveResult(overwrite: Boolean) {
        if (saving) return
        if (!isDrawMode) applyCropToWorkingBitmap()
        setSaving(true)
        lifecycleScope.launch {
            try {
                val bitmap = buildFinalBitmap() ?: error("Görsel oluşturulamadı")
                if (overwrite) {
                    val uri = mediaUri ?: error("Görsel bulunamadı")
                    pendingWrite = withContext(Dispatchers.IO) { imageWriter.prepare(uri, bitmap) }
                    writePendingOverwrite(canRequestPermission = true)
                } else {
                    val uri = withContext(Dispatchers.IO) { saveNewCopy(bitmap) } ?: error("Kaydedilemedi")
                    finishSave(uri, overwrite = false)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: OutOfMemoryError) { showSaveError(getString(R.string.edit_memory_error)) }
            catch (_: Exception) { showSaveError() }
            finally { if (pendingWrite == null) setSaving(false) }
        }
    }

    /** Only a permission denial triggers the system dialog; owned files save directly. */
    private suspend fun writePendingOverwrite(canRequestPermission: Boolean) {
        val prepared = pendingWrite ?: return
        val uri = mediaUri ?: return
        var awaitingPermission = false
        try {
            withContext(Dispatchers.IO) { imageWriter.write(uri, prepared) }
            finishSave(uri, overwrite = true)
        } catch (security: SecurityException) {
            if (!canRequestPermission) throw security
            val sender = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    MediaStore.createWriteRequest(contentResolver, listOf(uri)).intentSender
                Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && security is android.app.RecoverableSecurityException ->
                    security.userAction.actionIntent.intentSender
                else -> throw security
            }
            writeRequestLauncher.launch(IntentSenderRequest.Builder(sender).build())
            awaitingPermission = true
        } finally {
            if (!awaitingPermission) {
                prepared.file.delete()
                pendingWrite = null
                setSaving(false)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingWrite?.let {
            outState.putString("pending_write_file", it.file.absolutePath)
            outState.putString("pending_write_mime", it.mimeType)
            outState.putString("pending_write_name", it.replacementName)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (isFinishing) pendingWrite?.file?.delete()
        super.onDestroy()
    }

    private suspend fun buildFinalBitmap(): Bitmap? {
        val preview = currentBitmap ?: return null
        val operations = editOperations.toList()
        return withContext(Dispatchers.Default) {
            // The 4096px limit is for interactive preview only, never for saved pixels.
            val base = if (downsampled) {
                withContext(Dispatchers.IO) decode@ {
                    val uri = mediaUri ?: return@decode null
                    var bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, uri)) { decoder, _, _ ->
                            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                        }
                    } else contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                        ?: return@decode null
                    for (operation in operations) {
                        val next = operation.applyTo(bitmap)
                        if (next !== bitmap) bitmap.recycle()
                        bitmap = next
                    }
                    bitmap
                } ?: return@withContext null
            } else preview

            withContext(Dispatchers.Main) {
                if (binding.drawingCanvas.hasDrawing()) {
                    val mutable = base.copy(Bitmap.Config.ARGB_8888, true)
                    val transform = Matrix().apply {
                        setScale(base.width.toFloat() / preview.width, base.height.toFloat() / preview.height)
                    }
                    binding.drawingCanvas.render(Canvas(mutable), transform)
                    mutable
                } else base
            }
        }
    }

    private fun writeBitmap(uri: Uri, bitmap: Bitmap) {
        val prepared = imageWriter.prepare(uri, bitmap)
        try { imageWriter.write(uri, prepared) } finally { prepared.file.delete() }
    }

    private fun saveNewCopy(bitmap: Bitmap): Uri? {
        return try {
            val filename = "siftly_${System.currentTimeMillis()}.jpg"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val col = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Siftly")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val itemUri = contentResolver.insert(col, values) ?: return null
                try {
                    writeBitmap(itemUri, bitmap)
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    check(contentResolver.update(itemUri, values, null, null) > 0)
                    itemUri
                } catch (error: Exception) {
                    contentResolver.delete(itemUri, null, null)
                    throw error
                }
            } else {
                val dir = File(
                    android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DCIM
                    ), "Siftly"
                )
                dir.mkdirs()
                val file = File(dir, filename)
                FileOutputStream(file).use { out ->
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out))
                }
                @Suppress("DEPRECATION")
                sendBroadcast(Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(file)))
                Uri.fromFile(file)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

}
