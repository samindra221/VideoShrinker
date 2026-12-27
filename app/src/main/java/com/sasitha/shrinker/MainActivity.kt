package com.sasitha.shrinker

import android.content.ContentValues
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.io.IOException
import kotlin.math.max

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {

    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var pickButton: Button
    private lateinit var qualityGroup: RadioGroup
    private val radioButtons = mutableListOf<RadioButton>()
    private var idSmall = 0
    private var idBalanced = 0
    private var idHigh = 0

    private val handler = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null

    private var queue: List<Uri> = emptyList()
    private var index = 0
    private var factor = 0.5
    private var totalIn = 0L
    private var totalOut = 0L
    private var failed = 0
    private var currentName = ""
    private var currentInSize = 0L
    private var currentTemp: File? = null

    private val picker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) startBatch(uris)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = resources.displayMetrics.density
        val pad = (20 * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        root.addView(TextView(this).apply {
            text = "Video Shrinker"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Re-encodes videos to H.265 to save storage. Your originals are never changed or deleted. " +
                "Results are saved in Movies/Compressed."
            setPadding(0, pad / 2, 0, pad)
        })

        qualityGroup = RadioGroup(this)
        fun addOption(label: String): Int {
            val rb = RadioButton(this)
            rb.id = View.generateViewId()
            rb.text = label
            qualityGroup.addView(rb)
            radioButtons.add(rb)
            return rb.id
        }
        idSmall = addOption("Smallest (about 35% of original bitrate)")
        idBalanced = addOption("Balanced (about 50% of original bitrate)")
        idHigh = addOption("High quality (about 70% of original bitrate)")
        qualityGroup.check(idBalanced)
        root.addView(qualityGroup)

        pickButton = Button(this).apply {
            text = "Choose videos"
            setOnClickListener { picker.launch(arrayOf("video/*")) }
        }
        root.addView(pickButton)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            setPadding(0, pad, 0, pad)
        }
        root.addView(progressBar)

        statusText = TextView(this).apply {
            text = "Pick one or more videos to start. Keep the screen on while it works."
        }
        root.addView(statusText)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        transformer?.cancel()
        transformer = null
    }

    private fun startBatch(uris: List<Uri>) {
        factor = when (qualityGroup.checkedRadioButtonId) {
            idSmall -> 0.35
            idHigh -> 0.7
            else -> 0.5
        }
        queue = uris
        index = 0
        totalIn = 0
        totalOut = 0
        failed = 0
        pickButton.isEnabled = false
        radioButtons.forEach { it.isEnabled = false }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        processNext()
    }

    private fun processNext() {
        if (index >= queue.size) {
            finishBatch()
            return
        }
        val uri = queue[index]
        currentName = displayName(uri) ?: "video_${index + 1}.mp4"
        currentInSize = sizeOf(uri)
        val target = max(500_000, (sourceBitrate(uri) * factor).toInt())
        val temp = File(cacheDir, "out_${System.currentTimeMillis()}.mp4")
        currentTemp = temp

        statusText.text = "Compressing ${index + 1} of ${queue.size}:\n$currentName"
        progressBar.progress = 0

        val encoderFactory = DefaultEncoderFactory.Builder(this)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(target).build()
            )
            .build()

        val t = Transformer.Builder(this)
            .setVideoMimeType(MimeTypes.VIDEO_H265)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    onItemDone(true)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    onItemDone(false)
                }
            })
            .build()

        transformer = t
        try {
            t.start(MediaItem.fromUri(uri), temp.absolutePath)
            pollProgress(t)
        } catch (e: Exception) {
            onItemDone(false)
        }
    }

    private fun pollProgress(t: Transformer) {
        handler.postDelayed({
            if (transformer !== t) return@postDelayed
            val holder = ProgressHolder()
            if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                progressBar.progress = holder.progress
            }
            pollProgress(t)
        }, 500)
    }

    private fun onItemDone(ok: Boolean) {
        transformer = null
        val temp = currentTemp
        val inSize = currentInSize
        val name = currentName
        Thread {
            var saved = false
            if (ok && temp != null && temp.exists()) {
                try {
                    saveToMovies(temp, name)
                    totalOut += temp.length()
                    totalIn += inSize
                    saved = true
                } catch (e: Exception) {
                    saved = false
                }
            }
            temp?.delete()
            runOnUiThread {
                if (!saved) failed++
                index++
                processNext()
            }
        }.start()
    }

    private fun finishBatch() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pickButton.isEnabled = true
        radioButtons.forEach { it.isEnabled = true }
        progressBar.progress = 100
        val okCount = queue.size - failed
        val savedMb = (totalIn - totalOut) / (1024 * 1024)
        val pct = if (totalIn > 0) ((totalIn - totalOut) * 100 / totalIn) else 0
        statusText.text = "Done. $okCount compressed, $failed failed.\n" +
            "Saved about $savedMb MB ($pct% smaller).\n" +
            "Find the new files in Movies/Compressed.\n" +
            "Check a few before deleting any originals."
    }

    private fun saveToMovies(src: File, originalName: String) {
        val base = originalName.substringBeforeLast('.')
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "${base}_small.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Compressed")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val dest = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create output file")
        contentResolver.openOutputStream(dest)?.use { out ->
            src.inputStream().use { it.copyTo(out) }
        } ?: throw IOException("Could not open output file")
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        contentResolver.update(dest, values, null, null)
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }

    private fun sizeOf(uri: Uri): Long =
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { if (it.moveToFirst()) it.getLong(0) else 0L } ?: 0L

    private fun sourceBitrate(uri: Uri): Int {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(this, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()
                ?: 6_000_000
        } catch (e: Exception) {
            6_000_000
        } finally {
            r.release()
        }
    }
}
