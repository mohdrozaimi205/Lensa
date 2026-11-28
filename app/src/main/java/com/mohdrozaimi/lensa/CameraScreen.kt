package com.mohdrozaimi.lensa

import android.view.OrientationEventListener
import android.view.Surface
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Timer10
import androidx.compose.material.icons.filled.Timer3
import androidx.compose.material.icons.filled.TimerOff
import androidx.compose.material.icons.filled.Tonality
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private fun zoomLabel(z: Float): String {
    val r = (z * 10f).roundToInt() / 10f
    return if (r == r.toInt().toFloat()) "${r.toInt()}x" else String.format(Locale.US, "%.1fx", r)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(activity: MainActivity) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val settings = remember { AppSettings(context) }
    val cam = remember { CameraController(context, settings) }

    var showSettings by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusKey by remember { mutableIntStateOf(0) }
    var zoomHintKey by remember { mutableIntStateOf(0) }
    var showZoomHint by remember { mutableStateOf(false) }
    var rotationTarget by remember { mutableFloatStateOf(0f) }
    val iconRotation by animateFloatAsState(rotationTarget, tween(300), label = "rot")

    LaunchedEffect(Unit) { cam.start(lifecycleOwner) }

    DisposableEffect(settings.volumeShutter) {
        activity.volumeAction = if (settings.volumeShutter) ({ cam.shutter(scope) }) else null
        onDispose { activity.volumeAction = null }
    }

    DisposableEffect(Unit) {
        cam.deviceRotationListener = { r ->
            rotationTarget = when (r) {
                Surface.ROTATION_90 -> 90f
                Surface.ROTATION_270 -> -90f
                else -> 0f
            }
        }
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val r = when (orientation) {
                    in 45..134 -> Surface.ROTATION_270
                    in 135..224 -> Surface.ROTATION_180
                    in 225..314 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                cam.updateRotation(r)
            }
        }
        listener.enable()
        onDispose {
            listener.disable()
            cam.release()
        }
    }

    // Screen flash for the front camera: max brightness while the white overlay shows
    LaunchedEffect(cam.screenFlash) {
        val lp = activity.window.attributes
        lp.screenBrightness = if (cam.screenFlash) 1f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        activity.window.attributes = lp
    }

    LaunchedEffect(focusKey) {
        if (focusKey > 0) { delay(1200); focusPoint = null }
    }
    LaunchedEffect(zoomHintKey) {
        if (zoomHintKey > 0) { showZoomHint = true; delay(1200); showZoomHint = false }
    }

    val topInset = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val mode = cam.mode
    val previewModifier = when {
        mode.isVideo || cam.ratio == RatioSetting.R16_9 ->
            Modifier.padding(top = topInset).fillMaxWidth().aspectRatio(9f / 16f)
        cam.ratio == RatioSetting.FULL -> Modifier.fillMaxSize()
        else -> Modifier.padding(top = topInset + 56.dp).fillMaxWidth()
            .aspectRatio(cam.ratio.short / cam.ratio.long)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {

        // ------------------------------------------------------------ preview
        Box(
            previewModifier
                .clipToBounds()
                .onSizeChanged { if (it.width > 0) cam.viewRatio = it.height.toFloat() / it.width }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { pos ->
                            val s = cam.cropFactor
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            cam.focusAt(cx + (pos.x - cx) / s, cy + (pos.y - cy) / s)
                            focusPoint = pos
                            focusKey++
                        },
                        onDoubleTap = { cam.switchCamera() }
                    )
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var totalPan = 0f
                        var zoomed = false
                        var switched = false
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.size > 1) {
                                val z = event.calculateZoom()
                                if (z != 1f) {
                                    zoomed = true
                                    cam.pinch(z)
                                    zoomHintKey++
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (!zoomed && !switched) {
                                totalPan += event.calculatePan().x
                                if (abs(totalPan) > 24f) event.changes.forEach { it.consume() }
                                if (abs(totalPan) > 160f && !cam.isRecording) {
                                    switched = true
                                    val tabs = MAIN_TABS
                                    val idx = tabs.indexOf(cam.mode).let { if (it < 0) tabs.indexOf(CamMode.PHOTO) else it }
                                    val next = if (totalPan < 0) idx + 1 else idx - 1
                                    if (next in tabs.indices) cam.selectMode(tabs[next])
                                    else if (next < 0) showMore = true
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            val crop = cam.cropFactor
            AndroidView(
                factory = { cam.previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { scaleX = crop; scaleY = crop }
            )
            if (settings.grid) GridOverlay()
            focusPoint?.let { p -> FocusRing(p) }
            if (mode == CamMode.PORTRAIT) {
                Text(
                    "Potret • latar dikaburkan semasa simpan",
                    color = Color.White, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
                        .background(Color(0x88000000), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            if (mode == CamMode.NIGHT) {
                Text(
                    if (cam.nightUsesExtension) "Malam • mod peranti" else "Malam • pegang telefon stabil",
                    color = Color.White, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp)
                        .background(Color(0x88000000), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            AnimatedVisibility(showZoomHint, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
                Text(
                    zoomLabel(cam.zoom), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(Color(0x88000000), RoundedCornerShape(50))
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }

        // ------------------------------------------------------------ top bar
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = topInset).fillMaxWidth().height(56.dp)
                .background(if (cam.ratio == RatioSetting.FULL || mode.isVideo) Color(0x55000000) else Color.Black)
        ) {
            if (cam.isRecording) {
                RecordingBadge(cam.recordSeconds, cam.isPaused, Modifier.align(Alignment.Center))
            } else {
                TopBar(cam, settings, iconRotation,
                    onSettings = { showSettings = true },
                    onFilters = { showFilters = !showFilters })
            }
        }

        // ------------------------------------------------------------ bottom controls
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000), Color.Black)))
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(24.dp))
            if (mode.isPro) ProPanel(cam)
            if (mode == CamMode.PORTRAIT) BlurPanel(cam)
            if (showFilters && !mode.isVideo) FilterStrip(cam)
            ZoomRow(cam)
            Spacer(Modifier.height(10.dp))
            ModeTabs(cam, onMore = { showMore = true })
            Spacer(Modifier.height(16.dp))
            ShutterRow(cam, iconRotation, onShutter = { cam.shutter(scope) },
                onSnapshot = { cam.capturePhoto(scope, snapshot = true) })
        }

        // ------------------------------------------------------------ overlays
        if (cam.countdown > 0) {
            Text(
                "${cam.countdown}", color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Light,
                modifier = Modifier.align(Alignment.Center)
            )
        }
        if (cam.busy && !cam.screenFlash) {
            Row(
                Modifier.align(Alignment.Center).background(Color(0xAA000000), RoundedCornerShape(16.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Amber, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Memproses…", color = Color.White)
            }
        }
        if (cam.screenFlash) Box(Modifier.fillMaxSize().background(Color(0xFFFFF8E8)))
    }

    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }, containerColor = Color(0xFF16181D)) {
            SettingsSheet(settings, onVideoQuality = { settings.updateVideoQuality(it); cam.refreshVideoQuality() })
        }
    }
    if (showMore) {
        ModalBottomSheet(onDismissRequest = { showMore = false }, containerColor = Color(0xFF16181D)) {
            MoreSheet(onPick = { cam.selectMode(it); showMore = false })
        }
    }
}

// ====================================================================== pieces

@Composable
private fun TopBar(
    cam: CameraController,
    settings: AppSettings,
    rotation: Float,
    onSettings: () -> Unit,
    onFilters: () -> Unit
) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TopIcon(Icons.Outlined.Settings, "Tetapan", rotation, onClick = onSettings)
        TopIcon(
            when (cam.flash) {
                FlashSetting.OFF -> Icons.Filled.FlashOff
                FlashSetting.AUTO -> Icons.Filled.FlashAuto
                FlashSetting.ON -> Icons.Filled.FlashOn
            }, "Flash", rotation,
            tint = if (cam.flash == FlashSetting.ON) Amber else Color.White,
            onClick = { cam.cycleFlash() }
        )
        TopIcon(
            when (cam.timer) {
                TimerSetting.OFF -> Icons.Filled.TimerOff
                TimerSetting.S3 -> Icons.Filled.Timer3
                TimerSetting.S10 -> Icons.Filled.Timer10
            }, "Pemasa", rotation,
            tint = if (cam.timer != TimerSetting.OFF) Amber else Color.White,
            onClick = { cam.cycleTimer() }
        )
        if (cam.mode.isVideo) {
            TextChip(settings.videoQuality.label, rotation) { cam.cycleVideoQuality() }
        } else {
            TextChip(cam.ratio.label, rotation) { cam.cycleRatio() }
            TopIcon(
                Icons.Filled.AutoAwesome, "Penapis", rotation,
                tint = if (cam.filter != FilterType.NONE) Amber else Color.White,
                onClick = onFilters
            )
        }
    }
}

@Composable
private fun TopIcon(
    icon: ImageVector,
    desc: String,
    rotation: Float,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, desc, tint = tint, modifier = Modifier.size(24.dp).graphicsLayer { rotationZ = rotation })
    }
}

@Composable
private fun TextChip(text: String, rotation: Float, onClick: () -> Unit) {
    Box(
        Modifier.height(32.dp).clip(RoundedCornerShape(8.dp))
            .border(1.5.dp, Color.White, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(horizontal = 8.dp)
            .graphicsLayer { rotationZ = rotation },
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RecordingBadge(seconds: Long, paused: Boolean, modifier: Modifier) {
    Row(
        modifier.background(Color(0x88000000), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(10.dp).background(if (paused) Color.Gray else Color(0xFFFF3B30), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(
            String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60) + if (paused) "  (jeda)" else "",
            color = Color.White, fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun BoxScope.GridOverlay() {
    Canvas(Modifier.matchParentSize()) {
        val c = Color(0x66FFFFFF)
        for (i in 1..2) {
            val x = size.width * i / 3f
            val y = size.height * i / 3f
            drawLine(c, Offset(x, 0f), Offset(x, size.height), 1.5f)
            drawLine(c, Offset(0f, y), Offset(size.width, y), 1.5f)
        }
    }
}

@Composable
private fun FocusRing(p: Offset) {
    val anim by animateFloatAsState(1f, tween(250), label = "focus")
    Canvas(
        Modifier.offset {
            val half = 30.dp.roundToPx()
            IntOffset(p.x.roundToInt() - half, p.y.roundToInt() - half)
        }.size(60.dp)
    ) {
        drawCircle(Amber, radius = size.minDimension / 2f * (1.3f - 0.3f * anim), style = Stroke(width = 4f))
        drawCircle(Amber, radius = 6f)
    }
}

@Composable
private fun ZoomRow(cam: CameraController) {
    Row(
        Modifier.background(Color(0x55000000), RoundedCornerShape(50)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val presets = cam.zoomPresets
        // highlight the preset closest to (but not above) the current zoom
        val active = presets.lastOrNull { cam.zoom >= it - 0.05f } ?: presets.first()
        presets.forEach { z ->
            val sel = z == active
            Box(
                Modifier.size(if (sel) 44.dp else 36.dp).clip(CircleShape)
                    .background(if (sel) Color(0xCC000000) else Color(0x44000000))
                    .clickable { cam.setZoom(z) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (sel) zoomLabel(cam.zoom) else (if (z < 1f) ".${(z * 10).roundToInt()}" else "${z.roundToInt()}"),
                    color = if (sel) Amber else Color.White,
                    fontSize = if (sel) 13.sp else 12.sp, fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun ModeTabs(cam: CameraController, onMore: () -> Unit) {
    val scroll = rememberScrollState()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val moreSelected = cam.mode in MORE_MODES
        ModeTab(if (moreSelected) cam.mode.label else "LAGI", moreSelected) { if (!cam.isRecording) onMore() }
        MAIN_TABS.forEach { m -> ModeTab(m.label, cam.mode == m) { cam.selectMode(m) } }
    }
}

@Composable
private fun ModeTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) Color(0x33FFB547) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            color = if (selected) Amber else Color(0xFFDDDDDD),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun ShutterRow(
    cam: CameraController,
    rotation: Float,
    onShutter: () -> Unit,
    onSnapshot: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 36.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // left: gallery thumbnail, or snapshot while recording
        Box(
            Modifier.size(54.dp).clip(CircleShape).background(Color(0xFF2A2D34))
                .border(2.dp, Color.White, CircleShape)
                .clickable { if (cam.isRecording) onSnapshot() else cam.openGallery() },
            contentAlignment = Alignment.Center
        ) {
            val thumb = cam.thumbnail
            if (cam.isRecording) {
                if (cam.canSnapshot) Icon(Icons.Filled.PhotoCamera, "Ambil gambar", tint = Color.White)
            } else if (thumb != null) {
                Image(
                    thumb.asImageBitmap(), "Galeri", contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { rotationZ = rotation }
                )
            }
        }

        // center: shutter
        val video = cam.mode.isVideo
        Box(
            Modifier.size(78.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape)
                .clickable(onClick = onShutter),
            contentAlignment = Alignment.Center
        ) {
            when {
                cam.isRecording -> Box(Modifier.size(28.dp).background(Color(0xFFFF3B30), RoundedCornerShape(6.dp)))
                video -> Box(Modifier.size(60.dp).background(Color(0xFFFF3B30), CircleShape))
                else -> Box(
                    Modifier.size(62.dp).background(if (cam.busy) Color.Gray else Color.White, CircleShape)
                )
            }
        }

        // right: switch camera, or pause/resume while recording
        Box(
            Modifier.size(54.dp).clip(CircleShape).background(Color(0x55FFFFFF))
                .clickable { if (cam.isRecording) cam.togglePause() else cam.switchCamera() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                when {
                    cam.isRecording && cam.isPaused -> Icons.Filled.PlayArrow
                    cam.isRecording -> Icons.Filled.Pause
                    else -> Icons.Filled.FlipCameraAndroid
                },
                "Tukar kamera", tint = Color.White,
                modifier = Modifier.size(28.dp).graphicsLayer { rotationZ = rotation }
            )
        }
    }
}

@Composable
private fun FilterStrip(cam: CameraController) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(bottom = 12.dp)
    ) {
        items(FilterType.entries.filter { it != FilterType.FOOD }, key = { it.name }) { f ->
            val sel = cam.filter == f
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { cam.selectFilter(f) }
            ) {
                Box(
                    Modifier.size(46.dp).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(f.swatch), Color(0xFF202020))))
                        .border(2.dp, if (sel) Amber else Color.Transparent, CircleShape)
                )
                Text(f.label, color = if (sel) Amber else Color.White, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun BlurPanel(cam: CameraController) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Kabur", color = Color.White, fontSize = 12.sp)
        Slider(
            value = cam.blurStrength,
            onValueChange = { cam.blurStrength = it },
            valueRange = 1f..10f,
            steps = 8,
            colors = SliderDefaults.colors(thumbColor = Amber, activeTrackColor = Amber),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
        )
        Text("${cam.blurStrength.roundToInt()}", color = Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

private enum class ProParam(val label: String) { ISO("ISO"), SPEED("Kelajuan"), EV("EV"), WB("WB"), FOCUS("Fokus") }

@Composable
private fun ProPanel(cam: CameraController) {
    var sel by remember { mutableStateOf(ProParam.ISO) }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        // option area
        Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.Center) {
            when (sel) {
                ProParam.ISO -> if (cam.manualSensor) OptionRow(
                    listOf("Auto") + cam.isoChoices.map { "$it" },
                    selected = cam.proIso?.let { "$it" } ?: "Auto"
                ) { label -> cam.setIso(label.toIntOrNull()) } else Unsupported()

                ProParam.SPEED -> if (cam.manualSensor) OptionRow(
                    listOf("Auto") + cam.shutterChoices.map { shutterLabel(it) },
                    selected = cam.proShutter?.let { shutterLabel(it) } ?: "Auto"
                ) { label -> cam.setShutter(cam.shutterChoices.firstOrNull { shutterLabel(it) == label }) }
                else Unsupported()

                ProParam.EV -> if (cam.evMax > cam.evMin) Slider(
                    value = cam.proEv.toFloat(),
                    onValueChange = { cam.setEv(it.roundToInt()) },
                    valueRange = cam.evMin.toFloat()..cam.evMax.toFloat(),
                    steps = (cam.evMax - cam.evMin - 1).coerceAtLeast(0),
                    colors = SliderDefaults.colors(thumbColor = Amber, activeTrackColor = Amber),
                    modifier = Modifier.padding(horizontal = 28.dp)
                ) else Unsupported()

                ProParam.WB -> OptionRow(
                    WbOption.entries.map { it.label }, selected = cam.proWb.label
                ) { label -> cam.setWb(WbOption.entries.first { it.label == label }) }

                ProParam.FOCUS -> if (cam.minFocusDist > 0f) Row(
                    Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    ProChip("AF", cam.proFocus == null) { cam.setFocus(null) }
                    Text("∞", color = Color.White, modifier = Modifier.padding(start = 8.dp))
                    Slider(
                        value = cam.proFocus ?: 0f,
                        onValueChange = { cam.setFocus(it) },
                        valueRange = 0f..cam.minFocusDist,
                        colors = SliderDefaults.colors(thumbColor = Amber, activeTrackColor = Amber),
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
                    )
                    Text("Dekat", color = Color.White, fontSize = 11.sp)
                } else Unsupported()
            }
        }
        // parameter chips
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProParam.entries.forEach { p ->
                val value = when (p) {
                    ProParam.ISO -> cam.proIso?.toString() ?: "Auto"
                    ProParam.SPEED -> cam.proShutter?.let { shutterLabel(it) } ?: "Auto"
                    ProParam.EV -> String.format(Locale.US, "%+.1f", cam.proEv * cam.evStep)
                    ProParam.WB -> cam.proWb.label
                    ProParam.FOCUS -> if (cam.proFocus == null) "AF" else "MF"
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { sel = p }
                        .background(if (sel == p) Color(0x33FFB547) else Color.Transparent)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(p.label, color = if (sel == p) Amber else Color(0xFFBBBBBB), fontSize = 10.sp)
                    Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(
                "Set semula", color = Teal, fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { cam.resetPro() }.padding(6.dp)
            )
        }
    }
}

@Composable
private fun Unsupported() {
    Text("Peranti ini tidak benarkan kawalan ini", color = Color(0xFFBBBBBB), fontSize = 12.sp)
}

@Composable
private fun OptionRow(options: List<String>, selected: String, onPick: (String) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(options, key = { it }) { o -> ProChip(o, o == selected) { onPick(o) } }
    }
}

@Composable
private fun ProChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) Amber else Color(0x44FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(label, color = if (selected) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsSheet(settings: AppSettings, onVideoQuality: (VideoQ) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
        Text("Tetapan Kamera", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        SettingSwitch("Garisan grid", "Bantu susun gambar (petua 1/3)", settings.grid, settings::updateGrid)
        SettingSwitch("Bunyi pengatup", "Bunyi semasa ambil gambar & rakam", settings.shutterSound, settings::updateShutterSound)
        SettingSwitch("Butang kelantangan", "Tekan butang volume untuk ambil gambar / rakam", settings.volumeShutter, settings::updateVolumeShutter)
        SettingSwitch("Simpan swafoto seperti pratonton", "Gambar kamera depan dicerminkan", settings.mirrorFront, settings::updateMirrorFront)
        SettingSwitch("Kualiti foto tinggi", "JPEG 95% (tutup = fail lebih kecil)", settings.highQuality, settings::updateHighQuality)
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Color(0x22FFFFFF))
        Text("Kualiti video", color = Color.White, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VideoQ.entries.forEach { q -> ProChip(q.label, settings.videoQuality == q) { onVideoQuality(q) } }
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Color(0x22FFFFFF))
        Text("Lensa v1.0", color = Amber, fontWeight = FontWeight.Bold)
        Text(
            "Foto disimpan di Pictures/Lensa, video di Movies/Lensa. Ketik skrin untuk fokus, cubit untuk zum, " +
                "leret kiri/kanan untuk tukar mod, ketik dua kali untuk tukar kamera.",
            color = Color(0xFFBBBBBB), fontSize = 12.sp
        )
    }
}

@Composable
private fun SettingSwitch(title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 15.sp)
            Text(sub, color = Color(0xFF9A9A9A), fontSize = 12.sp)
        }
        Switch(
            checked = value, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = Amber)
        )
    }
}

@Composable
private fun MoreSheet(onPick: (CamMode) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
        Text("Lagi mod", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MoreItem(Icons.Filled.Restaurant, "Makanan") { onPick(CamMode.FOOD) }
            MoreItem(Icons.Filled.Videocam, "Pro Video") { onPick(CamMode.PRO_VIDEO) }
            MoreItem(Icons.Filled.Tonality, "Hitam Putih") { onPick(CamMode.MONO) }
        }
    }
}

@Composable
private fun MoreItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(10.dp)
    ) {
        Box(
            Modifier.size(64.dp).background(Color(0xFF262A31), RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, label, tint = Amber, modifier = Modifier.size(30.dp)) }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White, fontSize = 13.sp)
    }
}
