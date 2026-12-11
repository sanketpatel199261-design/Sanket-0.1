package com.example.myfirstapp

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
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
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private var pickMode = "image"

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        when (pickMode) {
            "image" -> sendImageToJs(uri, "onImagePicked")
            "brush" -> sendImageToJs(uri, "onBrushTipPicked")
            "font" -> handleFontUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            addJavascriptInterface(WebBridge(), "Android")
            loadUrl("file:///android_asset/index.html")
        }
        root.addView(webView)
        setContentView(root)
    }

    private fun sendImageToJs(uri: Uri, jsCallback: String) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            val mime = contentResolver.getType(uri) ?: "image/png"
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val dataUrl = "data:$mime;base64,$b64"
            runOnUiThread {
                webView.evaluateJavascript("window.$jsCallback('$dataUrl')", null)
            }
        } catch (e: Exception) {
            toast("Import error: ${e.message}")
        }
    }
        private fun handleFontUri(uri: Uri) {
        try {
            val dir = File(filesDir, "custom_fonts").apply { mkdirs() }
            val name = queryFileName(uri)
            if (name.endsWith(".zip", true)) {
                contentResolver.openInputStream(uri)?.use { input ->
                    ZipInputStream(input).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val en = entry.name.substringAfterLast('/')
                            if (!entry.isDirectory && isFontFile(en)) {
                                val out = File(dir, en)
                                FileOutputStream(out).use { zis.copyTo(it) }
                                emitFontToJs(en.substringBeforeLast('.'), out.readBytes(), en)
                            }
                            entry = zis.nextEntry
                        }
                    }
                }
            } else {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
                val out = File(dir, name)
                FileOutputStream(out).use { it.write(bytes) }
                emitFontToJs(name.substringBeforeLast('.'), bytes, name)
            }
        } catch (e: Exception) {
            toast("Font error: ${e.message}")
        }
    }

    private fun isFontFile(n: String) =
        n.endsWith(".ttf", true) || n.endsWith(".otf", true) || n.endsWith(".woff", true) || n.endsWith(".woff2", true)

    private fun emitFontToJs(fontName: String, bytes: ByteArray, fileName: String) {
        val mime = if (fileName.endsWith(".otf", true)) "font/otf" else "font/ttf"
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val safeName = fontName.replace("'", "").replace("\"", "")
        runOnUiThread {
            webView.evaluateJavascript("window.onFontPicked('$safeName', 'data:$mime;base64,$b64')", null)
        }
    }

    private fun queryFileName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && idx >= 0) return c.getString(idx)
        }
        return "CustomFont.ttf"
    }

    private fun toast(msg: String) {
        runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }

    inner class WebBridge {
        @JavascriptInterface
        fun pickImage() {
            pickMode = "image"
            runOnUiThread { filePicker.launch(arrayOf("image/*")) }
        }

        @JavascriptInterface
        fun pickBrushTip() {
            pickMode = "brush"
            runOnUiThread { filePicker.launch(arrayOf("image/*")) }
        }

        @JavascriptInterface
        fun pickFont() {
            pickMode = "font"
            runOnUiThread { filePicker.launch(arrayOf("*/*")) }
        }

        @JavascriptInterface
        fun savePng(dataUrl: String) {
            try {
                val b64 = dataUrl.substringAfter("base64,")
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val fileName = "PhotoCraft_${System.currentTimeMillis()}.png"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PhotoCraft")
                    }
                    val u = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                    u?.let { contentResolver.openOutputStream(it)?.use { os -> os.write(bytes) } }
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "PhotoCraft").apply { mkdirs() }
                    FileOutputStream(File(dir, fileName)).use { it.write(bytes) }
                }
                toast("Saved to Pictures/PhotoCraft")
            } catch (e: Exception) {
                toast("Save failed: ${e.message}")
            }
        }

        @JavascriptInterface
        fun printA4(dataUrl: String) {
            try {
                val b64 = dataUrl.substringAfter("base64,")
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
                runOnUiThread {
                    val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
                    val attrs = PrintAttributes.Builder()
                        .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                        .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                        .build()
                    pm.print("PhotoCraft_A4", object : PrintDocumentAdapter() {
                        override fun onLayout(
                            oldAttributes: PrintAttributes?, newAttributes: PrintAttributes,
                            cs: CancellationSignal?, cb: LayoutResultCallback, extras: Bundle?
                        ) {
                            if (cs?.isCanceled == true) { cb.onLayoutCancelled(); return }
                            val info = PrintDocumentInfo.Builder("PhotoCraft_A4.pdf")
                                .setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO)
                                .setPageCount(1).build()
                            cb.onLayoutFinished(info, true)
                        }

                        override fun onWrite(
                            pages: Array<out PageRange>?, dest: ParcelFileDescriptor,
                            cs: CancellationSignal?, cb: WriteResultCallback
                        ) {
                            val pdf = PrintedPdfDocument(this@MainActivity, attrs)
                            val page = pdf.startPage(0)
                            val c = page.canvas
                            c.drawBitmap(bmp, null, Rect(0, 0, c.width, c.height), null)
                            pdf.finishPage(page)
                            FileOutputStream(dest.fileDescriptor).use { pdf.writeTo(it) }
                            pdf.close()
                            cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                        }
                    }, attrs)
                }
            } catch (e: Exception) {
                toast("Print error: ${e.message}")
            }
        }

        @JavascriptInterface
        fun removeBg(dataUrl: String) {
            try {
                val b64 = dataUrl.substringAfter("base64,")
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
                val opts = SelfieSegmenterOptions.Builder()
                    .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()
                val segmenter = Segmentation.getClient(opts)
                segmenter.process(InputImage.fromBitmap(src, 0)).addOnSuccessListener { mask ->
                    val mw = mask.width; val mh = mask.height
                    val buf = mask.buffer; buf.rewind()
                    val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                    val pixels = IntArray(src.width * src.height)
                    src.getPixels(pixels, 0, src.width, 0, 0, src.width, src.height)
                    val alphaMask = FloatArray(mw * mh)
                    for (i in alphaMask.indices) alphaMask[i] = buf.getFloat()
                    for (y in 0 until src.height) {
                        val my = (y * mh) / src.height
                        for (x in 0 until src.width) {
                            val mx = (x * mw) / src.width
                            val conf = alphaMask[my * mw + mx]
                            val idx = y * src.width + x
                            val p = pixels[idx]
                            val a = (Color.alpha(p) * conf).toInt().coerceIn(0, 255)
                            pixels[idx] = Color.argb(a, Color.red(p), Color.green(p), Color.blue(p))
                        }
                    }
                    out.setPixels(pixels, 0, src.width, 0, 0, src.width, src.height)
                    val baos = ByteArrayOutputStream()
                    out.compress(Bitmap.CompressFormat.PNG, 100, baos)
                    val outUrl = "data:image/png;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    runOnUiThread { webView.evaluateJavascript("window.onBgRemoved('$outUrl')", null) }
                }.addOnFailureListener { e -> toast("BG Cutout failed: ${e.message}") }
            } catch (e: Exception) {
                toast("BG error: ${e.message}")
            }
        }
    }
}
