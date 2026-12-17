package com.swipedelete.app.ui.edit

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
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
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Matrix
import android.view.LayoutInflater
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.swipedelete.app.databinding.BottomSheetSaveChoiceBinding
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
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
        // Full screen, no status bar
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        )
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

        loadIntoViews(mediaUri!!)
        loadBitmapAsync(mediaUri!!)
        setupTabs()
        setupTools()
        setupButtons()
        // Start in crop mode
        switchMode(drawMode = false, animate = false)
    }

    // ── Image loading ──────────────────────────────────────────────────────────

    private fun loadIntoViews(uri: Uri) {
        Glide.with(this).load(uri).skipMemoryCache(true).into(binding.ivDrawBase)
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
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) {
                withContext(Dispatchers.Main) { Toast.makeText(this@EditMediaActivity, R.string.operation_failed, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    // ── Tabs ───────────────────────────────────────────────────────────────────

    private fun setupTabs() {
        binding.toolCrop.root.setOnClickListener {
            pulse(it)
            switchMode(false)
        }
        binding.toolDraw.root.setOnClickListener {
            pulse(it)
            if (!isDrawMode) applyCropToWorkingBitmap()
            switchMode(true)
        }
    }

    private fun setupTools() {
        binding.toolCrop.toolIcon.setImageResource(R.drawable.ic_crop)
        binding.toolCrop.toolLabel.setText(R.string.edit_crop)
        binding.toolDraw.toolIcon.setImageResource(R.drawable.ic_pencil)
        binding.toolDraw.toolLabel.setText(R.string.edit_draw)
        binding.toolUndo.toolIcon.setImageResource(R.drawable.ic_undo)
        binding.toolUndo.toolLabel.setText(R.string.edit_undo)
        binding.toolRotate.toolIcon.setImageResource(R.drawable.ic_rotate)
        binding.toolRotate.toolLabel.setText(R.string.edit_rotate)

        binding.toolUndo.root.setOnClickListener {
            pulse(it)
            binding.drawingCanvas.undo()
        }
        binding.toolRotate.root.setOnClickListener {
            pulse(it)
            rotatePreview()
        }
        binding.btnSaveBar.setOnClickListener {
            pulse(it)
            showSaveDialog()
        }
    }

    private fun rotatePreview() {
        if (!isDrawMode) {
            binding.cropView.rotateClockwise()
            currentBitmap = binding.cropView.exportCropped() ?: currentBitmap
            editOperations += ImageEditOperation.RotateClockwise
            rotationSteps = (rotationSteps + 1) % 4
            return
        }
        rotationSteps = (rotationSteps + 1) % 4
        val src = currentBitmap ?: return
        currentBitmap = rotateBitmap(src, 90f)
        editOperations += ImageEditOperation.RotateClockwise
        binding.cropView.setImageBitmap(currentBitmap)
        binding.ivCropPreview.setImageBitmap(currentBitmap)
    }

    private fun applyCropToWorkingBitmap() {
        val selection = binding.cropView.normalizedSelection()
        val cropped = binding.cropView.exportCropped() ?: return
        if (selection.left > 0f || selection.top > 0f || selection.right < 1f || selection.bottom < 1f) {
            editOperations += ImageEditOperation.Crop(selection)
        }
        currentBitmap = cropped
        binding.cropView.setImageBitmap(cropped)
        binding.ivCropPreview.setImageBitmap(cropped)
    }

    private fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun switchMode(drawMode: Boolean, animate: Boolean = true) {
        isDrawMode = drawMode

        // Tab pill highlight
        if (drawMode) {
            binding.toolDraw.toolIcon.setColorFilter(getColor(R.color.primary))
            binding.toolDraw.toolLabel.setTextColor(getColor(R.color.primary))
            binding.toolCrop.toolIcon.setColorFilter(Color.WHITE)
            binding.toolCrop.toolLabel.setTextColor(Color.WHITE)
        } else {
            binding.toolCrop.toolIcon.setColorFilter(getColor(R.color.primary))
            binding.toolCrop.toolLabel.setTextColor(getColor(R.color.primary))
            binding.toolDraw.toolIcon.setColorFilter(Color.WHITE)
            binding.toolDraw.toolLabel.setTextColor(Color.WHITE)
        }

        if (animate) {
            if (drawMode) {
                binding.cropView.visibility = View.GONE
                binding.ivCropPreview.visibility = View.VISIBLE
                binding.drawingCanvas.alpha = 0f
                binding.drawingCanvas.visibility = View.VISIBLE
                binding.drawingCanvas.animate().alpha(1f).setDuration(220).start()
                binding.drawColors.alpha = 0f
                binding.drawColors.visibility = View.VISIBLE
                binding.drawColors.animate().alpha(1f).setDuration(220).start()
                binding.cropHint.animate().alpha(0f).setDuration(180)
                    .setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: Animator) {
                            binding.cropHint.visibility = View.GONE
                        }
                    }).start()
            } else {
                binding.cropView.visibility = View.VISIBLE
                binding.ivCropPreview.visibility = View.GONE
                binding.drawingCanvas.animate().alpha(0f).setDuration(180)
                    .setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: Animator) {
                            binding.drawingCanvas.visibility = View.GONE
                        }
                    }).start()
                binding.drawColors.animate().alpha(0f).setDuration(180)
                    .setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: Animator) {
                            binding.drawColors.visibility = View.GONE
                        }
                    }).start()
                binding.cropHint.visibility = View.GONE
            }
        } else {
            binding.drawingCanvas.visibility = if (drawMode) View.VISIBLE else View.GONE
            binding.drawColors.visibility = if (drawMode) View.VISIBLE else View.GONE
            binding.cropHint.visibility = View.GONE
            binding.cropView.visibility = if (drawMode) View.GONE else View.VISIBLE
            binding.ivCropPreview.visibility = if (drawMode) View.VISIBLE else View.GONE
        }
    }

    // ── Buttons ────────────────────────────────────────────────────────────────

    private fun setupButtons() {
        binding.btnCloseEdit.setOnClickListener {
            it.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                it.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            finish()
        }

        // Tap hint is informational; crop happens on the overlay itself.
        binding.ivCropPreview.setOnClickListener { }
        binding.cropHint.setOnClickListener { }

        // Draw toolbar
        binding.btnUndoDraw.setOnClickListener {
            pulse(it); binding.drawingCanvas.undo()
        }
        binding.btnClearDraw.setOnClickListener {
            pulse(it); binding.drawingCanvas.clear()
        }

        // Color swatches
        fun pickColor(colorInt: Int, swatch: View) {
            binding.drawingCanvas.strokeColor = colorInt
            listOf(
                binding.colorRed, binding.colorWhite, binding.colorBlack,
                binding.colorYellow, binding.colorBlue
            ).forEach {
                it.animate().scaleX(if (it == swatch) 1.45f else 1f)
                    .scaleY(if (it == swatch) 1.45f else 1f)
                    .setDuration(150).setInterpolator(OvershootInterpolator(2f)).start()
            }
        }
        binding.colorRed.setOnClickListener    { pickColor(Color.parseColor("#FF4444"), it) }
        binding.colorWhite.setOnClickListener  { pickColor(Color.WHITE, it) }
        binding.colorBlack.setOnClickListener  { pickColor(Color.parseColor("#222222"), it) }
        binding.colorYellow.setOnClickListener { pickColor(Color.parseColor("#FFCC00"), it) }
        binding.colorBlue.setOnClickListener   { pickColor(Color.parseColor("#4488FF"), it) }

        binding.btnSaveEdit.setOnClickListener {
            it.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).withEndAction {
                it.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            showSaveDialog()
        }
    }

    private fun pulse(v: View) {
        v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                .setInterpolator(OvershootInterpolator()).start()
        }.start()
    }

    // ── Save ───────────────────────────────────────────────────────────────────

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
        binding.btnSaveEdit.isEnabled = !value
        binding.btnSaveBar.isEnabled = !value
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
            val canvas = Canvas(mutable)
            val ivW = binding.ivDrawBase.width.toFloat()
            val ivH = binding.ivDrawBase.height.toFloat()
            if (ivW > 0 && ivH > 0) {
                val bmpAspect = mutable.width.toFloat() / mutable.height.toFloat()
                val viewAspect = ivW / ivH
                val scale: Float
                val dx: Float; val dy: Float
                if (bmpAspect > viewAspect) {
                    scale = mutable.width.toFloat() / ivW
                    dx = 0f; dy = (ivH - mutable.height / scale) / 2f * scale
                } else {
                    scale = mutable.height.toFloat() / ivH
                    dy = 0f; dx = (ivW - mutable.width / scale) / 2f * scale
                }
                canvas.save()
                canvas.translate(-dx, -dy)
                canvas.scale(scale, scale)
                withContext(Dispatchers.Main) { binding.drawingCanvas.draw(canvas) }
                canvas.restore()
            }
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
