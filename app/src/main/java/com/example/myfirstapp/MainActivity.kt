package com.example.myfirstapp

import android.annotation.SuppressLint
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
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
import java.io.ByteArrayOutputStream

class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView

    private val photoPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            val bmp = loadScaledBitmap(uri, 1400)
            if (bmp != null) {
                val b64 = bitmapToBase64(bmp, Bitmap.CompressFormat.JPEG, 92)
                val dataUrl = "data:image/jpeg;base64,$b64"
                webView.post {
                    webView.evaluateJavascript("window.onPhotoPicked('$dataUrl')", null)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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
            webViewClient = WebViewClient()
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
            runOnUiThread {
                photoPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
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
        fun runAiCutout(dataUrl: String) {
            val source = base64ToBitmap(dataUrl)
            if (source == null) {
                webView.post { webView.evaluateJavascript("window.onAiCutoutError()", null) }
                return
            }

            val options = SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
            val segmenter = Segmentation.getClient(options)

            segmenter.process(InputImage.fromBitmap(source, 0))
                .addOnSuccessListener { mask ->
                    val w = mask.width
                    val h = mask.height
                    val buf = mask.buffer
                    val pixels = IntArray(w * h)
                    source.getPixels(pixels, 0, w, 0, 0, w, h)

                    for (i in pixels.indices) {
                        if (buf.getFloat() < 0.5f) {
                            pixels[i] = Color.TRANSPARENT
                        }
                    }

                    val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    outBmp.setPixels(pixels, 0, w, 0, 0, w, h)
                    val b64 = bitmapToBase64(outBmp, Bitmap.CompressFormat.PNG, 100)
                    val resultUrl = "data:image/png;base64,$b64"
                    webView.post {
                        webView.evaluateJavascript("window.onAiCutoutDone('$resultUrl')", null)
                    }
                }
                .addOnFailureListener {
                    webView.post {
                        webView.evaluateJavascript("window.onAiCutoutError()", null)
                    }
                }
        }
    }

    private fun loadScaledBitmap(uri: Uri, maxDim: Int): Bitmap? = try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2
        val loadOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, loadOpts) }
    } catch (_: Exception) {
        null
    }

    private fun bitmapToBase64(bmp: Bitmap, format: Bitmap.CompressFormat, quality: Int): String {
        val out = ByteArrayOutputStream()
        bmp.compress(format, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun base64ToBitmap(dataUrl: String): Bitmap? = try {
        val clean = dataUrl.substringAfter("base64,", dataUrl)
        val bytes = Base64.decode(clean, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Exception) {
        null
    }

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
    } catch (_: Exception) {
        false
    }
}
