package com.example.myfirstapp

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlin.math.roundToInt

enum class AppFontStyle(val label: String) {
    SANS("Clean"),
    BOLD("Bold"),
    ITALIC("Italic"),
    SERIF("Classic"),
    MONO("Mono"),
    CURSIVE("Script")
}

data class TextOverlay(
    val id: Int,
    val text: String = "Double Tap or Edit",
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
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF0F1115)
                ) {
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
    var activeTab by remember { mutableIntStateOf(0) } // 0=Text, 1=Font, 2=Color, 3=AI
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val selectedOverlay = overlays.find { it.id == selectedId }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            val bmp = loadScaledBitmap(context, uri, 1600)
            if (bmp != null) {
                originalBitmap = bmp
                displayBitmap = bmp
                if (overlays.isEmpty()) {
                    val first = TextOverlay(id = nextId++, text = "PhotoCraft")
                    overlays = listOf(first)
                    selectedId = first.id
                }
            }
        }
    }

    fun updateSelected(transform: (TextOverlay) -> TextOverlay) {
        val id = selectedId ?: return
        overlays = overlays.map { if (it.id == id) transform(it) else it }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top Studio Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF171A21))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "PhotoCraft",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Pick Photo", fontSize = 13.sp)
                }
                Button(
                    enabled = displayBitmap != null,
                    onClick = {
                        val bmp = displayBitmap ?: return@Button
                        val exported = renderFinalBitmap(bmp, overlays, canvasSize, density.density)
                        val saved = saveBitmapToGallery(context, exported)
                        Toast.makeText(
                            context,
                            if (saved) "Saved to Gallery (Pictures/PhotoCraft)" else "Save failed",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("Save", fontSize = 13.sp)
                }
            }
        }

        // Canvas Preview Area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1B1F27)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = displayBitmap
            if (bmp == null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No Photo Selected", color = Color(0xFF9CA3AF), fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }) {
                        Text("Choose From Gallery")
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .wrapContentSize()
                        .onSizeChanged { canvasSize = it }
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Edited photo",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )

                    overlays.forEach { item ->
                        val isSelected = item.id == selectedId
                        val composeFamily = when (item.fontStyle) {
                            AppFontStyle.SERIF -> FontFamily.Serif
                            AppFontStyle.MONO -> FontFamily.Monospace
                            AppFontStyle.CURSIVE -> FontFamily.Cursive
                            else -> FontFamily.SansSerif
                        }
                        val composeWeight = if (item.fontStyle == AppFontStyle.BOLD) FontWeight.Bold else FontWeight.Normal
                        val composeStyle = if (item.fontStyle == AppFontStyle.ITALIC) FontStyle.Italic else FontStyle.Normal

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(item.offsetX.roundToInt(), item.offsetY.roundToInt()) }
                                .graphicsLayer {
                                    rotationZ = item.rotation
                                    alpha = item.opacity
                                }
                                .then(
                                    if (isSelected) {
                                        Modifier.border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(6.dp))
                                    } else {
                                        Modifier
                                    }
                                )
                                .then(
                                    if (item.hasPillBg) {
                                        Modifier
                                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    } else {
                                        Modifier.padding(4.dp)
                                    }
                                )
                                .pointerInput(item.id) {
                                    detectDragGestures(
                                        onDragStart = { selectedId = item.id },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            overlays = overlays.map {
                                                if (it.id == item.id) {
                                                    it.copy(
                                                        offsetX = it.offsetX + dragAmount.x,
                                                        offsetY = it.offsetY + dragAmount.y
                                                    )
                                                } else it
                                            }
                                        }
                                    )
                                }
                                .clickable { selectedId = item.id }
                        ) {
                            Text(
                                text = item.text,
                                style = TextStyle(
                                    color = item.color,
                                    fontSize = item.fontSizeSp.sp,
                                    fontFamily = composeFamily,
                                    fontWeight = composeWeight,
                                    fontStyle = composeStyle,
                                    letterSpacing = item.letterSpacing.sp,
                                    shadow = if (item.hasShadow) {
                                        Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(2f, 2f), blurRadius = 6f)
                                    } else null
                                )
                            )
                        }
                    }
                }
            }

            if (isAiProcessing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Running Offline AI...", color = Color.White)
                    }
                }
            }
        }

        // Bottom Editor Controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF171A21))
                .padding(12.dp)
        ) {
            TabRow(
                selectedTabIndex = activeTab,
                containerColor = Color(0xFF171A21),
                contentColor = Color(0xFF38BDF8)
            ) {
                Tab(selected = activeTab == 0, onClick = { activeTab = 0 }, text = { Text("Text") })
                Tab(selected = activeTab == 1, onClick = { activeTab = 1 }, text = { Text("Font") })
                Tab(selected = activeTab == 2, onClick = { activeTab = 2 }, text = { Text("Style") })
                Tab(selected = activeTab == 3, onClick = { activeTab = 3 }, text = { Text("AI Tools") })
            }

            Spacer(modifier = Modifier.height(10.dp))

            when (activeTab) {
                0 -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val item = TextOverlay(id = nextId++, text = "New Text")
                                overlays = overlays + item
                                selectedId = item.id
                            }
                        ) {
                            Text("+ Add Text")
                        }
                        if (selectedOverlay != null) {
                            OutlinedButton(
                                onClick = {
                                    overlays = overlays.filterNot { it.id == selectedOverlay.id }
                                    selectedId = overlays.lastOrNull()?.id
                                }
                            ) {
                                Text("Delete", color = Color(0xFFF87171))
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    if (selectedOverlay != null) {
                        OutlinedTextField(
                            value = selectedOverlay.text,
                            onValueChange = { newText -> updateSelected { it.copy(text = newText) } },
                            label = { Text("Edit Selected Text") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text("Tap + Add Text or tap a text on photo", color = Color(0xFF9CA3AF), fontSize = 13.sp)
                    }
                }

                1 -> {
                    if (selectedOverlay == null) {
                        Text("Select or add a text layer first", color = Color(0xFF9CA3AF), fontSize = 13.sp)
                    } else {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppFontStyle.entries.forEach { style ->
                                FilterChip(
                                    selected = selectedOverlay.fontStyle == style,
                                    onClick = { updateSelected { it.copy(fontStyle = style) } },
                                    label = { Text(style.label) }
                                )
                            }
                        }
                        Text("Size: ${selectedOverlay.fontSizeSp.roundToInt()}", color = Color.White, fontSize = 12.sp)
                        Slider(
                            value = selectedOverlay.fontSizeSp,
                            onValueChange = { v -> updateSelected { it.copy(fontSizeSp = v) } },
                            valueRange = 12f..72f
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Spacing: ${selectedOverlay.letterSpacing.roundToInt()}", color = Color.White, fontSize = 12.sp)
                                Slider(
                                    value = selectedOverlay.letterSpacing,
                                    onValueChange = { v -> updateSelected { it.copy(letterSpacing = v) } },
                                    valueRange = -2f..12f
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Rotate: ${selectedOverlay.rotation.roundToInt()}°", color = Color.White, fontSize = 12.sp)
                                Slider(
                                    value = selectedOverlay.rotation,
                                    onValueChange = { v -> updateSelected { it.copy(rotation = v) } },
                                    valueRange = -45f..45f
                                )
                            }
                        }
                    }
                }

                2 -> {
                    if (selectedOverlay == null) {
                        Text("Select or add a text layer first", color = Color(0xFF9CA3AF), fontSize = 13.sp)
                    } else {
                        val palette = listOf(
                            Color.White, Color.Black, Color(0xFFFACC15), Color(0xFFEF4444),
                            Color(0xFF38BDF8), Color(0xFF10B981), Color(0xFFA855F7), Color(0xFFFB7185)
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            palette.forEach { c ->
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(c)
                                        .border(
                                            width = if (selectedOverlay.color == c) 3.dp else 1.dp,
                                            color = if (selectedOverlay.color == c) Color(0xFF38BDF8) else Color.Gray,
                                            shape = CircleShape
                                        )
                                        .clickable { updateSelected { it.copy(color = c) } }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                          
