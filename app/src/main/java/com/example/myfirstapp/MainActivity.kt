package com.example.myfirstapp

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlin.math.roundToInt

enum class AppFontStyle(val label: String) {
    SANS("Clean"), BOLD("Bold"), ITALIC("Italic"), SERIF("Classic"), MONO("Mono"), CURSIVE("Script")
}

data class TextOverlay(
    val id: Int,
    val text: String = "PhotoCraft",
    val offsetX: Float = 80f,
    val offsetY: Float = 120f,
    val fontSizeSp: Float = 28f,
    val letterSpacing: Float = 0f,
    val rotation: Float = 0f,
    val color: Color = Color.White,
    val fontStyle: AppFontStyle = AppFontStyle.BOLD,
    val hasShadow: Boolean = true,
    val hasPillBg: Boolean = false,
    val opacity: Float = 1f
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0F1115)) {
                    PhotoCraftEditor()
                }
            }
        }
    }
}

@Composable
fun PhotoCraftEditor() {
    val context = LocalContext.current
    val density = LocalDensity.current
    var originalBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var displayBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isAiProcessing by remember { mutableStateOf(false) }
    var overlays by remember { mutableStateOf<List<TextOverlay>>(emptyList()) }
    var selectedId by remember { mutableStateOf<Int?>(null) }
    var nextId by remember { mutableIntStateOf(1) }
    var activeTab by remember { mutableIntStateOf(0) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val selected = overlays.find { it.id == selectedId }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let {
            loadScaledBitmap(context, it, 1600)?.let { bmp ->
                originalBitmap = bmp
                displayBitmap = bmp
                if (overlays.isEmpty()) {
                    val first = TextOverlay(id = nextId++)
                    overlays = listOf(first)
                    selectedId = first.id
                }
            }
        }
    }

    fun updateSel(fn: (TextOverlay) -> TextOverlay) {
        val id = selectedId ?: return
        overlays = overlays.map { if (it.id == id) fn(it) else it }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Color(0xFF171A21)).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("PhotoCraft", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text("Pick Photo", fontSize = 13.sp)
                }
                Button(enabled = displayBitmap != null, onClick = {
                    val bmp = displayBitmap ?: return@Button
                    val ok = saveBitmapToGallery(context, renderFinalBitmap(bmp, overlays, canvasSize, density.density))
                    Toast.makeText(context, if (ok) "Saved to Gallery!" else "Save failed", Toast.LENGTH_SHORT).show()
                }) { Text("Save", fontSize = 13.sp) }
            }
        }

        Box(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1B1F27)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = displayBitmap
            if (bmp == null) {
                Button(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text("Choose Photo From Gallery")
                }
            } else {
                Box(modifier = Modifier.wrapContentSize().onSizeChanged { canvasSize = it }) {
                    Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    overlays.forEach { item ->
                        val fam = when (item.fontStyle) {
                            AppFontStyle.SERIF -> FontFamily.Serif
                            AppFontStyle.MONO -> FontFamily.Monospace
                            AppFontStyle.CURSIVE -> FontFamily.Cursive
                            else -> FontFamily.SansSerif
                        }
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(item.offsetX.roundToInt(), item.offsetY.roundToInt()) }
                                .graphicsLayer { rotationZ = item.rotation; alpha = item.opacity }
                                .then(if (item.id == selectedId) Modifier.border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(6.dp)) else Modifier)
                                .then(if (item.hasPillBg) Modifier.background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp)).padding(8.dp, 4.dp) else Modifier.padding(4.dp))
                                .pointerInput(item.id) {
                                    detectDragGestures(
                                        onDragStart = { selectedId = item.id },
                                        onDrag = { ch, d -> ch.consume(); overlays = overlays.map { if (it.id == item.id) it.copy(offsetX = it.offsetX + d.x, offsetY = it.offsetY + d.y) else it } }
                                    )
                                }.clickable { selectedId = item.id }
                        ) {
                            Text(
                                text = item.text,
                                style = TextStyle(
                                    color = item.color,
                                    fontSize = item.fontSizeSp.sp,
                                    fontFamily = fam,
                                    fontWeight = if (item.fontStyle == AppFontStyle.BOLD) FontWeight.Bold else FontWeight.Normal,
                                    fontStyle = if (item.fontStyle == AppFontStyle.ITALIC) FontStyle.Italic else FontStyle.Normal,
                                    letterSpacing = item.letterSpacing.sp,
                                    shadow = if (item.hasShadow) Shadow(Color.Black.copy(alpha = 0.85f), Offset(2f, 2f), 6f) else null
                                )
                            )
                        }
                    }
                }
            }
            if (isAiProcessing) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF171A21)).padding(12.dp)) {
            TabRow(selectedTabIndex = activeTab, containerColor = Color(0xFF171A21), contentColor = Color(0xFF38BDF8)) {
                listOf("Text", "Font", "Style", "AI").forEachIndexed { idx, title ->
                    Tab(selected = activeTab == idx, onClick = { activeTab = idx }, text = { Text(title) })
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            when (activeTab) {
                0 -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { val it = TextOverlay(id = nextId++, text = "New Text"); overlays = overlays + it; selectedId = it.id }) { Text("+ Add Text") }
                        if (selected != null) OutlinedButton(onClick = { overlays = overlays.filterNot { it.id == selected.id }; selectedId = overlays.lastOrNull()?.id }) { Text("Delete", color = Color(0xFFF87171)) }
                    }
                    selected?.let { sel ->
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(value = sel.text, onValueChange = { t -> updateSel { it.copy(text = t) } }, label = { Text("Edit Text") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                }
                1 -> selected?.let { sel ->
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppFontStyle.entries.forEach { st -> FilterChip(selected = sel.fontStyle == st, onClick = { updateSel { it.copy(fontStyle = st) } }, label = { Text(st.label) }) }
                    }
                    Text("Size: ${sel.fontSizeSp.roundToInt()}", color = Color.White, fontSize = 12.sp)
                    Slider(value = sel.fontSizeSp, onValueChange = { v -> updateSel { it.copy(fontSizeSp = v) } }, valueRange = 12f..72f)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Space: ${sel.letterSpacing.roundToInt()}", color = Color.White, fontSize = 12.sp)
                            Slider(value = sel.letterSpacing, onValueChange = { v -> updateSel { it.copy(letterSpacing = v) } }, valueRange = -2f..12f)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Rotate: ${sel.rotation.roundToInt()}°", color = Color.White, fontSize = 12.sp)
                            Slider(value = sel.rotation, onValueChange = { v -> updateSel { it.copy(rotation = v) } }, valueRange = -45f..45f)
                        }
                    }
                }
                2 -> selected?.let { sel ->
                    val cols = listOf(Color.White, Color.Black, Color(0xFFFACC15), Color(0xFFEF4444), Color(0xFF38BDF8), Color(0xFF10B981), Color(0xFFA855F7), Color(0xFFFB7185))
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        cols.forEach { c ->
                            Box(modifier = Modifier.size(32.dp).clip(CircleShape).background(c).border(if (sel.color == c) 3.dp else 1.dp, if (sel.color == c) Color(0xFF38BDF8) else Color.Gray, CircleShape).clickable { updateSel { it.copy(color = c) } })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = sel.hasShadow, onClick = { updateSel { it.copy(hasShadow = !it.hasShadow) } }, label = { Text("Shadow") })
                        FilterChip(selected = sel.hasPillBg, onClick = { updateSel { it.copy(hasPillBg = !it.hasPillBg) } }, label = { Text("Pill Box") })
                    }
                    Text("Opacity: ${(sel.opacity * 100).roundToInt()}%", color = Color.White, fontSize = 12.sp)
                    Slider(value = sel.opacity, onValueChange = { v -> updateSel { it.copy(opacity = v) } }, valueRange = 0.2f..1f)
                }
                3 -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = originalBitmap != null && !isAiProcessing, onClick = {
                        val src = originalBitmap ?: return@Button; isAiProcessing = true
                        runOfflineAiCutout(src, true) { displayBitmap = it; isAiProcessing = false }
                    }) { Text("AI Dark BG") }
                    OutlinedButton(enabled = originalBitmap != null && !isAiProcessing, onClick = {
                        val src = originalBitmap ?: return@OutlinedButton; isAiProcessing = true
                        runOfflineAiCutout(src, false) { displayBitmap = it; isAiProcessing = false }
                    }) { Text("AI White BG") }
                    OutlinedButton(enabled = originalBitmap != null, onClick = { displayBitmap = originalBitmap }) { Text("Reset") }
                }
            }
        }
    }
}

private fun runOfflineAiCutout(source: Bitmap, darkBg: Boolean, onDone: (Bitmap) -> Unit) {
    val seg = Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build())
    seg.process(InputImage.fromBitmap(source, 0)).addOnSuccessListener { mask ->
        val w = mask.width; val h = mask.height; val buf = mask.buffer
        val px = IntArray(w * h); source.getPixels(px, 0, w, 0, 0, w, h)
        val bg = if (darkBg) 0xFF14171F.toInt() else 0xFFF8FAFC.toInt()
        for (i in px.indices) { if (buf.getFloat() < 0.5f) px[i] = bg }
        onDone(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) })
    }.addOnFailureListener { onDone(source) }
}

private fun loadScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? = try {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    var s = 1; while (opts.outWidth / s > maxDim || opts.outHeight / s > maxDim) s *= 2
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
} catch (_: Exception) { null }

private fun renderFinalBitmap(base: Bitmap, overlays: List<TextOverlay>, canvasSize: IntSize, density: Float): Bitmap {
    val res = base.copy(Bitmap.Config.ARGB_8888, true)
    if (canvasSize.width <= 0 || canvasSize.height <= 0) return res
    val canvas = android.graphics.Canvas(res)
    val scale = minOf(canvasSize.width.toFloat() / base.width, canvasSize.height.toFloat() / base.height)
    val left = (canvasSize.width - base.width * scale) / 2f
    val top = (canvasSize.height - base.height * scale) / 2f
    overlays.forEach { item ->
        val tf = when (item.fontStyle) {
            AppFontStyle.BOLD -> android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD)
            AppFontStyle.ITALIC -> android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.ITALIC)
            AppFontStyle.SERIF -> android.graphics.Typeface.SERIF
            AppFontStyle.MONO -> android.graphics.Typeface.MONOSPACE
            AppFontStyle.CURSIVE -> android.graphics.Typeface.create("cursive", android.graphics.Typeface.NORMAL)
            else -> android.graphics.Typeface.SANS_SERIF
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = item.color.toArgb(); alpha = (item.opacity * 255).roundToInt()
            textSize = (item.fontSizeSp * density) / scale; typeface = tf; letterSpacing = item.letterSpacing / 20f
            if (item.hasShadow) setShadowLayer(8f / scale, 3f / scale, 3f / scale, android.graphics.Color.BLACK)
        }
        val x = (item.offsetX - left) / scale; val y = (item.offsetY - top) / scale + p.textSize
        canvas.save(); canvas.rotate(item.rotation, x, y)
        if (item.hasPillBg) {
            val pad = 12f * density / scale
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(165, 0, 0, 0) }
            canvas.drawRoundRect(RectF(x - pad, y - p.textSize, x + p.measureText(item.text) + pad, y + pad * 0.6f), 12f / scale, 12f / scale, bg)
        }
        canvas.drawText(item.text, x, y, p); canvas.restore()
    }
    return res
}

private fun saveBitmapToGallery(context: Context, bmp: Bitmap): Boolean = try {
    val vals = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "PhotoCraft_${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PhotoCraft")
    }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, vals) ?: return false
    context.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    true
} catch (_: Exception) { false }
