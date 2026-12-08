package com.pocketdigicam.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pocketdigicam.camera.FlashMode
import com.pocketdigicam.camera.Presets
import com.pocketdigicam.diag.DiagLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Camera-app palette: near-black body, white controls, one warm accent like a camera's OSD. */
private val Body = Color(0xFF0B0B0C)
private val Rail = Color(0xFF1A1A1C)
private val Accent = Color(0xFFFFC53D)
private val RecRed = Color(0xFFFF3B30)
private val Dim = Color(0xFF8E8E93)
private val Glass = Color(0x66000000)
private val Mono = FontFamily.Monospace

/**
 * Camera screen laid out like a phone camera held sideways: quick settings on the left,
 * the 4:3 viewfinder with an on-screen display in the middle, and the shutter, mode switch
 * and last-shot thumbnail on the right.
 */
@Composable
fun CameraScreen(viewModel: CameraViewModel = viewModel(), onOpen: (Screen) -> Unit = {}) {
    val owner = LocalLifecycleOwner.current
    val state by viewModel.state.collectAsState()
    var bindError by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) { viewModel.reloadTuning() }

    LaunchedEffect(owner) {
        try {
            viewModel.bind(owner)
        } catch (e: Exception) {
            bindError = e.message ?: "Camera unavailable"
            DiagLog.e("Camera", "bind failed", e)
        }
    }

    LaunchedEffect(state.recording) {
        while (state.recording) {
            now = System.currentTimeMillis()
            delay(250)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onAppBackgrounded() }

    CameraContent(
        state = state,
        controls = viewModel,
        bindError = bindError,
        now = now,
        onShutter = viewModel::shutter,
        onOpen = onOpen,
    ) {
        Viewfinder(
            modifier = Modifier.fillMaxSize(),
            onSurface = { surface, w, h -> viewModel.renderer.setViewfinder(surface, w, h) },
        )
    }
}

/** Everything on the camera screen except the live camera; [viewfinder] fills the 4:3 frame. */
@Composable
fun CameraContent(
    state: CameraUiState,
    controls: CameraControls,
    bindError: String?,
    now: Long,
    onShutter: () -> Unit,
    onOpen: (Screen) -> Unit,
    initialAdjustOpen: Boolean = false,
    viewfinder: @Composable () -> Unit,
) {
    var showAdjust by remember { mutableStateOf(initialAdjustOpen) }
    val flash = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val shutter = {
        if (state.mode == CaptureMode.PHOTO && !state.busy) {
            scope.launch {
                flash.snapTo(0.85f)
                flash.animateTo(0f, tween(260))
            }
        }
        onShutter()
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Body)
            .windowInsetsPadding(WindowInsets.displayCutout),
    ) {
        QuickRail(
            state = state,
            adjustOpen = showAdjust,
            onAdjust = { showAdjust = !showAdjust },
            viewModel = controls,
            onOpen = onOpen,
        )

        // Viewfinder: exactly 4:3 so the picture fills it, centred in the remaining space.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(4f / 3f, matchHeightConstraintsFirst = true)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black),
            ) {
                viewfinder()
                FrameGuides()
                Osd(state, bindError, now)
                AdjustDrawer(showAdjust, state, controls)
                // Shutter blink for stills.
                Box(
                    Modifier
                        .fillMaxSize()
                        .alpha(flash.value)
                        .background(Color.White),
                )
            }
        }

        ShutterRail(state = state, onShutter = shutter, viewModel = controls, onOpen = onOpen)
    }
}

/* ---------------------------------------------------------------- left: quick settings */

@Composable
private fun QuickRail(
    state: CameraUiState,
    adjustOpen: Boolean,
    onAdjust: () -> Unit,
    viewModel: CameraControls,
    onOpen: (Screen) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(88.dp)
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        if (state.mode == CaptureMode.PHOTO && state.hasFlash) {
            RoundToggle(
                caption = when (state.flash) {
                    FlashMode.OFF -> "OFF"
                    FlashMode.FLASH -> "ON"
                    FlashMode.TORCH -> "TORCH"
                },
                active = state.flash != FlashMode.OFF,
                onClick = viewModel::cycleFlash,
            ) { tint -> FlashIcon(tint, crossed = state.flash == FlashMode.OFF) }
        }
        if (state.mode == CaptureMode.VIDEO) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RoundToggle(
                    caption = "SIZE",
                    active = !state.videoQvga,
                    enabled = !state.recording,
                    onClick = viewModel::toggleVideoSize,
                ) { tint -> Label(if (state.videoQvga) "240" else "480", tint) }
                RoundToggle(
                    caption = "FPS",
                    active = !state.videoFps15,
                    enabled = !state.recording,
                    onClick = viewModel::toggleVideoFps,
                ) { tint -> Label(if (state.videoFps15) "15" else "30", tint) }
            }
        }
        RoundToggle(caption = "ZOOM", active = state.zoom > 1, onClick = viewModel::cycleZoom) { tint ->
            Label("${state.zoom}×", tint)
        }
        RoundToggle(caption = "LO-RES", active = state.loRes, onClick = viewModel::toggleLoRes) { tint ->
            Label("LO", tint)
        }
        RoundToggle(caption = "DATE", active = state.stampOn, onClick = viewModel::toggleStamp) { tint ->
            Label("'98", tint)
        }
        RoundToggle(caption = "LOOK", active = adjustOpen, onClick = onAdjust) { tint -> SlidersIcon(tint) }
    }
}

@Composable
private fun RoundToggle(
    caption: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    val tint = when {
        !enabled -> Dim.copy(alpha = 0.5f)
        active -> Accent
        else -> Color.White
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (active) Accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.07f))
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { icon(tint) }
        Text(
            text = caption,
            color = tint.copy(alpha = 0.8f),
            fontSize = 8.sp,
            letterSpacing = 0.8.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun Label(text: String, tint: Color) {
    Text(text = text, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun FlashIcon(tint: Color, crossed: Boolean) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val bolt = Path().apply {
            moveTo(w * 0.58f, 0f)
            lineTo(w * 0.18f, h * 0.56f)
            lineTo(w * 0.48f, h * 0.56f)
            lineTo(w * 0.38f, h)
            lineTo(w * 0.82f, h * 0.40f)
            lineTo(w * 0.52f, h * 0.40f)
            close()
        }
        drawPath(bolt, tint)
        if (crossed) {
            drawLine(Rail, Offset(0f, 0f), Offset(w, h), strokeWidth = 5.dp.toPx())
            drawLine(tint, Offset(0f, 0f), Offset(w, h), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun SlidersIcon(tint: Color) {
    Canvas(Modifier.size(20.dp)) {
        val stroke = 1.6.dp.toPx()
        val knob = 2.6.dp.toPx()
        val xs = floatArrayOf(0.2f, 0.5f, 0.8f)
        val ks = floatArrayOf(0.65f, 0.3f, 0.55f)
        for (i in 0..2) {
            val x = size.width * xs[i]
            drawLine(tint, Offset(x, 0f), Offset(x, size.height), stroke, cap = StrokeCap.Round)
            drawCircle(tint, knob, Offset(x, size.height * ks[i]))
        }
    }
}

/* -------------------------------------------------------------- viewfinder overlays */

/** Thin corner brackets and a centre mark, like an old digicam's LCD. */
@Composable
private fun FrameGuides() {
    Canvas(Modifier.fillMaxSize().padding(14.dp)) {
        val len = 18.dp.toPx()
        val sw = 1.5.dp.toPx()
        val c = Color.White.copy(alpha = 0.55f)
        val w = size.width
        val h = size.height
        // corners
        drawLine(c, Offset(0f, 0f), Offset(len, 0f), sw); drawLine(c, Offset(0f, 0f), Offset(0f, len), sw)
        drawLine(c, Offset(w, 0f), Offset(w - len, 0f), sw); drawLine(c, Offset(w, 0f), Offset(w, len), sw)
        drawLine(c, Offset(0f, h), Offset(len, h), sw); drawLine(c, Offset(0f, h), Offset(0f, h - len), sw)
        drawLine(c, Offset(w, h), Offset(w - len, h), sw); drawLine(c, Offset(w, h), Offset(w, h - len), sw)
        // centre focus mark
        val r = 22.dp.toPx()
        val cx = w / 2
        val cy = h / 2
        val k = 7.dp.toPx()
        val f = Color.White.copy(alpha = 0.4f)
        drawLine(f, Offset(cx - r, cy - r), Offset(cx - r + k, cy - r), sw); drawLine(f, Offset(cx - r, cy - r), Offset(cx - r, cy - r + k), sw)
        drawLine(f, Offset(cx + r, cy - r), Offset(cx + r - k, cy - r), sw); drawLine(f, Offset(cx + r, cy - r), Offset(cx + r, cy - r + k), sw)
        drawLine(f, Offset(cx - r, cy + r), Offset(cx - r + k, cy + r), sw); drawLine(f, Offset(cx - r, cy + r), Offset(cx - r, cy + r - k), sw)
        drawLine(f, Offset(cx + r, cy + r), Offset(cx + r - k, cy + r), sw); drawLine(f, Offset(cx + r, cy + r), Offset(cx + r, cy + r - k), sw)
    }
}

/** On-screen display: preset and settings on top, recording timer or status messages. */
@Composable
private fun BoxScope.Osd(state: CameraUiState, bindError: String?, now: Long) {
    // Top-left: camera model and the main settings, in the camera's own LCD font.
    Column(
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(start = 30.dp, top = 26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Glass)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        OsdText(state.preset.name.uppercase(), Accent)
        val detail = buildString {
            append(if (state.mode == CaptureMode.PHOTO) "${state.preset.photoWidth}×${state.preset.photoHeight}" else state.videoSpec.let { "${it.width}×${it.height} ${it.fps}P" })
            if (state.zoom > 1) append("  ${state.zoom}×")
            if (state.loRes) append("  LO")
        }
        OsdText(detail, Color.White.copy(alpha = 0.85f))
    }

    // Top-right: mode badge
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(end = 30.dp, top = 26.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Glass)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        OsdText(if (state.mode == CaptureMode.PHOTO) "▣ STILL" else "▶ MOVIE", Color.White.copy(alpha = 0.85f))
    }

    // Top-centre: REC timer
    if (state.recording) {
        val blink by rememberInfiniteTransition(label = "rec").animateFloat(
            initialValue = 1f,
            targetValue = 0.2f,
            animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
            label = "recBlink",
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 24.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Glass)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(9.dp)
                    .alpha(blink)
                    .clip(CircleShape)
                    .background(RecRed),
            )
            Spacer(Modifier.width(6.dp))
            Text(formatElapsed(now - state.recordStartMs), color = Color.White, fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }

    // Bottom-centre: transient status (saved, errors)
    val status = when {
        bindError != null -> bindError
        state.message != null -> state.message
        state.busy && !state.recording -> "SAVING…"
        state.lastSaved != null && !state.recording -> "SAVED ${state.lastSaved}"
        else -> null
    }
    if (status != null) {
        Text(
            text = status,
            color = if (bindError != null || state.message != null) RecRed else Color.White,
            fontFamily = Mono,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Glass)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun OsdText(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontFamily = Mono,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun BoxScope.AdjustDrawer(visible: Boolean, state: CameraUiState, viewModel: CameraControls) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        AdjustPanel(state, viewModel)
    }
}

/** The look drawer: pick a camera preset and how strong its character is. */
@Composable
private fun AdjustPanel(state: CameraUiState, viewModel: CameraControls) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xCC000000))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        val listState = rememberLazyListState()
        LaunchedEffect(state.presetIndex) { listState.animateScrollToItem(state.presetIndex) }
        LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(Presets.all) { index, preset ->
                val selected = index == state.presetIndex
                Text(
                    text = preset.name,
                    color = if (selected) Color.Black else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) Accent else Color.White.copy(alpha = 0.12f))
                        .clickable { viewModel.selectPreset(index - state.presetIndex) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        Text(
            text = state.preset.blurb,
            color = Dim,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 6.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("INTENSITY", color = Color.White, fontSize = 10.sp, letterSpacing = 1.sp)
            Slider(
                value = state.intensity,
                onValueChange = { viewModel.setIntensity(it) },
                valueRange = 0f..1.5f,
                colors = SliderDefaults.colors(
                    thumbColor = Accent,
                    activeTrackColor = Accent,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp)
                    .height(28.dp),
            )
            Text("${(state.intensity * 100).toInt()}%", color = Accent, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.width(44.dp), textAlign = TextAlign.End)
        }
    }
}

/* ------------------------------------------------------------------ right: shutter */

@Composable
private fun ShutterRail(
    state: CameraUiState,
    onShutter: () -> Unit,
    viewModel: CameraControls,
    onOpen: (Screen) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(120.dp)
            .fillMaxHeight()
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Edit (import from gallery) and settings (tuning/debug)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val tint = if (state.recording) Dim else Color.White
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.07f))
                    .clickable(enabled = !state.recording) { onOpen(Screen.EDIT) },
                contentAlignment = Alignment.Center,
            ) { Text("✎", color = tint, fontSize = 16.sp) }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.07f))
                    .clickable(enabled = !state.recording) { onOpen(Screen.DEBUG) },
                contentAlignment = Alignment.Center,
            ) { GearIcon(tint) }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ModeSwitch(state.mode, enabled = !state.recording, onSelect = viewModel::setMode)
            Spacer(Modifier.height(14.dp))
            ShutterButton(state, onShutter)
        }

        LastShotThumb(state, enabled = !state.recording) { onOpen(Screen.GALLERY) }
    }
}

@Composable
private fun ModeSwitch(mode: CaptureMode, enabled: Boolean, onSelect: (CaptureMode) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (m in CaptureMode.entries) {
            val selected = m == mode
            Text(
                text = if (m == CaptureMode.PHOTO) "PHOTO" else "VIDEO",
                color = when {
                    selected -> Accent
                    enabled -> Color.White.copy(alpha = 0.75f)
                    else -> Dim.copy(alpha = 0.5f)
                },
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                letterSpacing = 1.2.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                    .clickable(enabled = enabled && !selected) { onSelect(m) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun ShutterButton(state: CameraUiState, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val video = state.mode == CaptureMode.VIDEO
    val innerColor by animateColorAsState(
        when {
            state.busy && !state.recording -> Color.White.copy(alpha = 0.5f)
            video -> RecRed
            else -> Color.White
        },
        label = "shutterColor",
    )
    // Recording turns the red disc into a rounded square, like a phone camera.
    val innerSize by animateDpAsState(if (state.recording) 28.dp else 60.dp, label = "shutterSize")
    val corner by animateDpAsState(if (state.recording) 6.dp else 30.dp, label = "shutterCorner")

    Box(
        modifier = Modifier
            .size(76.dp)
            .scale(if (pressed) 0.92f else 1f)
            .border(4.dp, Color.White, CircleShape)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = !state.busy || state.recording,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(corner))
                .background(innerColor),
        )
    }
}

/** The newest saved photo or movie; tapping opens the gallery. */
@Composable
private fun LastShotThumb(state: CameraUiState, enabled: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(initialValue = null, state.lastSaved) {
        value = withContext(Dispatchers.IO) {
            if (!readGranted(context)) return@withContext null
            runCatching { queryGallery(context).firstOrNull()?.let { loadThumbnail(context, it) } }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(2.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
            .background(Color(0xFF222225))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val t = thumb
        if (t != null) {
            Image(bitmap = t, contentDescription = "Gallery", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            GalleryIcon(Color.White.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun GalleryIcon(tint: Color) {
    Canvas(Modifier.size(24.dp)) {
        val sw = 1.6.dp.toPx()
        drawRoundRect(tint, style = Stroke(sw), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        val p = Path().apply {
            moveTo(size.width * 0.1f, size.height * 0.85f)
            lineTo(size.width * 0.4f, size.height * 0.45f)
            lineTo(size.width * 0.6f, size.height * 0.7f)
            lineTo(size.width * 0.72f, size.height * 0.55f)
            lineTo(size.width * 0.9f, size.height * 0.85f)
            close()
        }
        drawPath(p, tint)
        drawCircle(tint, 2.dp.toPx(), Offset(size.width * 0.7f, size.height * 0.28f))
    }
}

@Composable
private fun GearIcon(tint: Color) {
    Canvas(Modifier.size(20.dp)) {
        val c = Offset(size.width / 2, size.height / 2)
        val rOuter = size.minDimension * 0.36f
        val sw = 1.8.dp.toPx()
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val dx = kotlin.math.cos(a).toFloat()
            val dy = kotlin.math.sin(a).toFloat()
            drawLine(
                tint,
                Offset(c.x + dx * rOuter, c.y + dy * rOuter),
                Offset(c.x + dx * (rOuter + 3.5.dp.toPx()), c.y + dy * (rOuter + 3.5.dp.toPx())),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        drawCircle(tint, rOuter, c, style = Stroke(sw))
        drawCircle(tint, rOuter * 0.4f, c, style = Stroke(sw))
    }
}

private fun formatElapsed(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(total / 60, total % 60)
}
