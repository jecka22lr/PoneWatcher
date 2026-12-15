package com.jecka22lr.PoneWatcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.Toast
import java.io.File
import java.net.URL
import kotlin.concurrent.thread

class ComicReaderActivity : Activity() {
    private lateinit var vScroll: ScrollView
    private lateinit var hScroll: HorizontalScrollView
    private lateinit var pageView: ImageView

    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var pageCount: Int = 0
    private var currentIndex: Int = 0
    private var currentBitmap: Bitmap? = null

    private var zoomIndex: Int = 0
    private val zoomLevels = floatArrayOf(1.0f, 1.5f, 2.0f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        pageView = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_START
            isFocusable = false
        }

        hScroll = HorizontalScrollView(this).apply {
            isFocusable = false
            addView(
                pageView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        vScroll = ScrollView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = false
            addView(
                hScroll,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            requestFocus()
        }

        setContentView(vScroll)

        val pdfUrl = intent.getStringExtra("COMIC_URL") ?: return
        downloadAndOpenPdf(pdfUrl)
    }

    private fun downloadAndOpenPdf(url: String) {
        Toast.makeText(this, "Downloading comic PDF...", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val pdfFile = File(cacheDir, "current_comic.pdf")
                URL(url).openStream().use { input ->
                    pdfFile.outputStream().use { output -> input.copyTo(output) }
                }

                val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)

                runOnUiThread {
                    closePdf()
                    fileDescriptor = pfd
                    pdfRenderer = renderer
                    pageCount = renderer.pageCount
                    currentIndex = 0
                    renderCurrentPage(resetPosition = true)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "PDF error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun renderCurrentPage(resetPosition: Boolean) {
        val renderer = pdfRenderer ?: return
        if (currentIndex !in 0 until pageCount) return

        val scale = zoomLevels[zoomIndex]
        val screenWidth = resources.displayMetrics.widthPixels.coerceAtLeast(320)
        val targetWidth = (screenWidth * scale).toInt()

        thread {
            try {
                val page = renderer.openPage(currentIndex)
                val aspectRatio = page.height.toFloat() / page.width.toFloat().coerceAtLeast(1f)
                val targetHeight = (targetWidth * aspectRatio).toInt().coerceAtLeast(1)

                val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()

                runOnUiThread {
                    currentBitmap?.recycle()
                    currentBitmap = bitmap
                    pageView.layoutParams = ViewGroup.LayoutParams(targetWidth, targetHeight)
                    pageView.setImageBitmap(bitmap)
                    Toast.makeText(
                        this,
                        "Page ${currentIndex + 1}/$pageCount (${scale}x)",
                        Toast.LENGTH_SHORT
                    ).show()
                    if (resetPosition) {
                        vScroll.scrollTo(0, 0)
                        hScroll.scrollTo(0, 0)
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Failed to render page", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val vStep = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        val hStep = (resources.displayMetrics.widthPixels * 0.5f).toInt()

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                vScroll.smoothScrollBy(0, vStep)
                true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                vScroll.smoothScrollBy(0, -vStep)
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                hScroll.smoothScrollBy(hStep, 0)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                hScroll.smoothScrollBy(-hStep, 0)
                true
            }
            KeyEvent.KEYCODE_1 -> {
                if (currentIndex > 0) {
                    currentIndex--
                    renderCurrentPage(resetPosition = true)
                } else {
                    Toast.makeText(this, "First page", Toast.LENGTH_SHORT).show()
                }
                true
            }
            KeyEvent.KEYCODE_3 -> {
                if (currentIndex + 1 < pageCount) {
                    currentIndex++
                    renderCurrentPage(resetPosition = true)
                } else {
                    Toast.makeText(this, "Last page", Toast.LENGTH_SHORT).show()
                }
                true
            }
            KeyEvent.KEYCODE_4 -> {
                if (zoomIndex > 0) {
                    zoomIndex--
                    renderCurrentPage(resetPosition = false)
                }
                true
            }
            KeyEvent.KEYCODE_6 -> {
                if (zoomIndex + 1 < zoomLevels.size) {
                    zoomIndex++
                    renderCurrentPage(resetPosition = false)
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                zoomIndex = (zoomIndex + 1) % zoomLevels.size
                renderCurrentPage(resetPosition = false)
                true
            }
            KeyEvent.KEYCODE_0 -> {
                vScroll.smoothScrollTo(0, 0)
                hScroll.smoothScrollTo(0, 0)
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun closePdf() {
        try {
            pdfRenderer?.close()
            fileDescriptor?.close()
        } catch (_: Exception) {
        }
        pdfRenderer = null
        fileDescriptor = null
    }

    override fun onDestroy() {
        currentBitmap?.recycle()
        currentBitmap = null
        closePdf()
        super.onDestroy()
    }
}
