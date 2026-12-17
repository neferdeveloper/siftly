package com.swipedelete.app.data.search

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.Build
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.swipedelete.app.data.model.MediaItem
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import java.io.Closeable
import java.nio.FloatBuffer

/** One scanner for one foreground batch. All calls run on a worker thread. */
internal class SceneScanner(private val context: Context) : Closeable {
    private val labels = context.assets.open("scenes.tsv").bufferedReader().useLines { rows ->
        rows.map { it.substringBefore('\t') }.toList()
    }
    private val environment = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(1)
        options.setInterOpNumThreads(1)
        context.assets.open("scenes.onnx").use { environment.createSession(it.readBytes(), options) }
    }
    private val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val pixels = IntArray(224 * 224)
    private val input = FloatBuffer.allocate(3 * pixels.size)

    suspend fun scan(item: MediaItem): SceneHints {
        val captions = linkedSetOf<String>()
        val scenes = linkedSetOf<String>()
        suspend fun analyze(bitmap: Bitmap) {
            currentCoroutineContext().ensureActive()
            val text = Tasks.await(reader.process(InputImage.fromBitmap(bitmap, 0))).text
            captions += text.take(320)
            yield()
            scenes += classify(bitmap)
        }
        if (item.isVideo && Build.VERSION.SDK_INT >= 27) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, item.uri)
                val scale = 640f / maxOf(item.width, item.height, 640)
                val width = (item.width * scale).toInt().takeIf { it > 0 } ?: 640
                val height = (item.height * scale).toInt().takeIf { it > 0 } ?: 640
                val positions = if (item.duration >= 2000) listOf(15, 55, 85) else listOf(50)
                for (percent in positions) {
                    currentCoroutineContext().ensureActive()
                    val option = if (percent == 55 && item.duration <= 60_000)
                        MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    val frame = retriever.getScaledFrameAtTime(
                        item.duration * 10L * percent, option,
                        width, height
                    ) ?: continue
                    try {
                        analyze(frame)
                    } finally {
                        frame.recycle()
                    }
                }
            } finally {
                retriever.release()
            }
        } else {
            // API 26 lacks scaled video extraction. Use the system thumbnail there.
            val glide = Glide.with(context)
            val future = glide.asBitmap().load(item.uri).disallowHardwareConfig().fitCenter()
                .skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE)
                .submit(if (item.isVideo) 480 else 640, if (item.isVideo) 360 else 640)
            try {
                analyze(future.get())
            } finally {
                glide.clear(future)
            }
        }
        check(captions.isNotEmpty()) { "No readable frame" }
        return SceneHints(normalize(captions.joinToString(" ")), normalize(scenes.joinToString(" ")))
    }

    private fun classify(frame: Bitmap): List<String> {
        val side = minOf(frame.width, frame.height)
        val crop = Bitmap.createBitmap(frame, (frame.width - side) / 2, (frame.height - side) / 2, side, side)
        val resized = Bitmap.createScaledBitmap(crop, 224, 224, true)
        resized.getPixels(pixels, 0, 224, 0, 0, 224, 224)
        if (resized !== crop) resized.recycle()
        if (crop !== frame) crop.recycle()
        input.clear()
        for (i in pixels.indices) {
            val rgb = pixels[i]
            input.put(i, (Color.red(rgb) / 255f - 0.48145466f) / 0.26862954f)
            input.put(i + pixels.size, (Color.green(rgb) / 255f - 0.4578275f) / 0.26130258f)
            input.put(i + 2 * pixels.size, (Color.blue(rgb) / 255f - 0.40821073f) / 0.27577711f)
        }
        OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, 224, 224)).use { tensor ->
            session.run(mapOf("pixel_values" to tensor)).use { output ->
                val scores = (output[0] as OnnxTensor).floatBuffer
                val values = FloatArray(scores.remaining()).also { scores.get(it) }
                // Keep only relatively distinctive predictions. These are leads, not verified tags.
                val floor = maxOf(values.average() + 0.06, values.max().toDouble() - 0.035)
                return values.indices.filter { values[it] >= floor }
                    .sortedByDescending { values[it] }.take(2).map(labels::get)
            }
        }
    }

    override fun close() {
        reader.close()
        session.close()
    }
}
