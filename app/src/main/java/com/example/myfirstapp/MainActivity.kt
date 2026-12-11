package com.example.myfirstapp

import android.annotation.SuppressLint
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.provider.OpenableColumns
import android.provider.MediaStore
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var fontDir: File
    private var pickMode = "photo" // "photo" or "brush"

    private val photoPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            val maxDim = if (pickMode == "brush") 256 else 1600
            val bmp = loadScaledBitmap(uri, maxDim)
            if (bmp != null) {
                val fmt = if (pickMode == "brush") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val b64 = bitmapToBase64(bmp, fmt, 94)
                val mime = if (pickMode == "brush") "image/png" else "image/jpeg"
                val dataUrl = "data:$mime;base64,$b64"
                val fn = if (pickMode == "brush") "window.onBrushImported" else "window.onPhotoPicked"
                webView.post { webView.evaluateJavascript("$fn('$dataUrl')", null) }
            }
        }
    }

    private val fontPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val added = importFontOrZip(uri)
            runOnUiThread {
                if (added > 0) {
                    Toast.makeText(this, "$added font(s) imported!", Toast.LENGTH_SHORT).show()
                    sendSavedFontsToJs()
                } else {
                    Toast.makeText(this, "No valid font (.ttf/.otf/.woff/.zip) found", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fontDir = File(filesDir, "custom_fonts").apply { mkdirs() }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0E0F12"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#0E0F12"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    sendSavedFontsToJs()
                }
            }
            addJavascriptInterface(PhotoBridge(), "AndroidBridge")
            loadUrl("file:///android_asset/index.html")
        }

        root.addView(webView)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        setContentView(root)
    }

    inner class PhotoBridge {
        @JavascriptInterface
        fun pickPhoto() {
            pickMode = "photo"
            runOnUiThread {
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }

        @JavascriptInterface
        fun pickBrushTip() {
            pickMode = "brush"
            runOnUiThread {
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }

        @JavascriptInterface
        fun pickFont() {
            runOnUiThread {
                fontPicker.launch(arrayOf("*/*"))
            }
        }

        @JavascriptInterface
        fun saveImage(dataUrl: String) {
            val bmp = base64ToBitmap(dataUrl)
            val saved = if (bmp != null) saveBitmapToGallery(bmp) else false
            runOnUiThread {
                Toast.makeText(
                    this@MainActivity,
                    if (saved) "Saved to Gallery (Pictures/PhotoCraft)!" else "Save failed",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        @JavascriptInterface
        fun printA4(dataUrl: String) {
            val bmp = base64ToBitmap(dataUrl) ?: return
            runOnUiThread {
                val pm = getSystemService(PRINT_SERVICE) as PrintManager
                val adapter = object : PrintDocumentAdapter() {
                    private var pdfDoc: PrintedPdfDocument? = null

                    override fun onLayout(
                        oldAttributes: PrintAttributes?,
                        newAttributes: PrintAttributes,
                        cancellationSignal: CancellationSignal?,
                        callback: LayoutResultCallback?,
                        extras: Bundle?
                    ) {
                        pdfDoc = PrintedPdfDocument(this@MainActivity, newAttributes)
                        if (cancellationSignal?.isCanceled == true) {
                            callback?.onLayoutCancelled()
                            return
                        }
                        val info = PrintDocumentInfo.Builder("PhotoCraft_A4.pdf")
                            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                            .setPageCount(1)
                            .build()
                        callback?.onLayoutFinished(info, true)
                    }

                    override fun onWrite(
                        pages: Array<out PageRange>?,
                        destination: ParcelFileDescriptor?,
                        cancellationSignal: CancellationSignal?,
                        callback: WriteResultCallback?
                    ) {
                        val page = pdfDoc?.startPage(0)
                        if (page != null) {
                            val c = page.canvas
                            c.drawBitmap(bmp, null, Rect(0, 0, c.width, c.height), null)
                            pdfDoc?.finishPage(page)
                        }
                        try {
                            destination?.fileDescriptor?.let { fd ->
                                pdfDoc?.writeTo(FileOutputStream(fd))
                            }
                            callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                        } catch (e: Exception) {
                            callback?.onWriteFailed(e.message)
                        } finally {
                            pdfDoc?.close()
                            pdfDoc = null
                        }
                    }
                }
                val attr = PrintAttributes.Builder()
                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build()
                pm.print("PhotoCraft_A4", adapter, attr)
            }
        }

        @JavascriptInterface
        fun runAiCutout(dataUrl: String) {
            val source = base64ToBitmap(dataUrl)
            if (source == null) {
                webView.post { webView.evaluateJavascript("window.onAiCutoutError()", null) }
                return
            }
            val options = SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
            Segmentation.getClient(options).process(InputImage.fromBitmap(source, 0))
                .addOnSuccessListener { mask ->
                    val w = mask.width
                    val h = mask.height
                    val buf = mask.buffer
                    val pixels = IntArray(w * h)
                    source.getPixels(pixels, 0, w, 0, 0, w, h)
                    for (i in pixels.indices) {
                        if (buf.getFloat() < 0.5f) pixels[i] = Color.TRANSPARENT
                    }
                    val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    outBmp.setPixels(pixels, 0, w, 0, 0, w, h)
                    val resultUrl = "data:image/png;base64,${bitmapToBase64(outBmp, Bitmap.CompressFormat.PNG, 100)}"
                    webView.post { webView.evaluateJavascript("window.onAiCutoutDone('$resultUrl')", null) }
                }
                .addOnFailureListener {
                    webView.post { webView.evaluateJavascript("window.onAiCutoutError()", null) }
                }
        }
    }

    private fun importFontOrZip(uri: Uri): Int {
        var count = 0
        val name = getFileName(uri).lowercase()
        val allowed = listOf(".ttf", ".otf", ".woff", ".woff2")
        try {
            if (name.endsWith(".zip")) {
                contentResolver.openInputStream(uri)?.use { raw ->
                    ZipInputStream(raw).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val eName = File(entry.name).name
                            if (!entry.isDirectory && allowed.any { eName.lowercase().endsWith(it) }) {
                                FileOutputStream(File(fontDir, eName)).use { out -> zis.copyTo(out) }
                                count++
                            }
                            entry = zis.nextEntry
                        }
                    }
                }
            } else if (allowed.any { name.endsWith(it) }) {
                val safeName = File(name).name
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(File(fontDir, safeName)).use { out -> input.copyTo(out) }
                }
                count++
            }
        } catch (_: Exception) { }
        return count
    }

    private fun sendSavedFontsToJs() {
        val arr = JSONArray()
        fontDir.listFiles()?.forEach { f ->
            try {
                val b64 = Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                val obj = JSONObject().apply {
                    put("name", f.nameWithoutExtension)
                    put("dataUrl", "data:font/ttf;base64,$b64")
                }
                arr.put(obj)
            } catch (_: Exception) { }
        }
        val json = JSONObject.quote(arr.toString())
        webView.post {
            webView.evaluateJavascript("window.onFontsLoaded && window.onFontsLoaded($json)", null)
        }
    }

    private fun getFileName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && idx >= 0) return c.getString(idx)
        }
        return uri.lastPathSegment ?: "font.ttf"
    }

    private fun loadScaledBitmap(uri: Uri, maxDim: Int): Bitmap? = try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2
        val loadOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, loadOpts) }
    } catch (_: Exception) { null }

    private fun bitmapToBase64(bmp: Bitmap, format: Bitmap.CompressFormat, quality: Int): String {
        val out = ByteArrayOutputStream()
        bmp.compress(format, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun base64ToBitmap(dataUrl: String): Bitmap? = try {
        val clean = dataUrl.substringAfter("base64,", dataUrl)
        val bytes = Base64.decode(clean, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Exception) { null }

    private fun saveBitmapToGallery(bmp: Bitmap): Boolean = try {
        val vals = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "PhotoCraft_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PhotoCraft")
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, vals) ?: return false
        contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        true
    } catch (_: Exception) { false }
}
