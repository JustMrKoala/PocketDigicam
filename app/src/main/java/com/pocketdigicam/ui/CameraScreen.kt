package com.pocketdigicam.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pocketdigicam.camera.FlashMode
import com.pocketdigicam.diag.DiagLog
import kotlinx.coroutines.delay

private val Orange = Color(0xFFFF8A1F)
private val Body = Color(0xFF1E1E1E)
private val Alarm = Color(0xFFFF5A4E)
private val Mono = FontFamily.Monospace

/** Camera screen: live GL viewfinder with the retro control column beside it. */
@Composable
fun CameraScreen(viewModel: CameraViewModel = viewModel(), onOpen: (Screen) -> Unit = {}) {
    val owner = LocalLifecycleOwner.current
    val state by viewModel.state.collectAsState()
    var bindError by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Debug screen values may have changed while this screen was away.
    LaunchedEffect(Unit) {
        viewModel.reloadTuning()
    }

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

    // Movies can't keep recording in the background; finish the file when the app stops.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.onAppBackgrounded()
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Body)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(Color.Black),
        ) {
            Viewfinder(
                modifier = Modifier.fillMaxSize(),
                onSurface = { surface, w, h -> viewModel.renderer.setViewfinder(surface, w, h) },
            )
        }

        Column(
            modifier = Modifier
                .width(176.dp)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            ModeSwitch(
                mode = state.mode,
                enabled = !state.recording,
                onSelect = { viewModel.setMode(it) },
            )

            // Preset switcher
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Arrow("◀") { viewModel.selectPreset(-1) }
                    Text(
                        text = state.preset.name,
                        color = Orange,
                        fontFamily = Mono,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    Arrow("▶") { viewModel.selectPreset(1) }
                }
                Text(
                    text = state.preset.blurb,
                    color = Orange.copy(alpha = 0.6f),
                    fontFamily = Mono,
                    fontSize = 9.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Intensity: one slider scales the whole look
            Column {
                Text(
                    text = "INTENSITY ${(state.intensity * 100).toInt()}%",
                    color = Orange,
                    fontFamily = Mono,
                    fontSize = 10.sp,
                )
                Slider(
                    value = state.intensity,
                    onValueChange = { viewModel.setIntensity(it) },
                    valueRange = 0f..1.5f,
                    colors = SliderDefaults.colors(
                        thumbColor = Orange,
                        activeTrackColor = Orange,
                    ),
                )
            }

            // Toggles
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Chip(
                        label = "LO-RES ${if (state.loRes) "ON" else "OFF"}",
                        active = state.loRes,
                        modifier = Modifier.weight(1f),
                    ) { viewModel.toggleLoRes() }
                    Chip(
                        label = "ZOOM ${state.zoom}x",
                        active = state.zoom > 1,
                        modifier = Modifier.weight(1f),
                    ) { viewModel.cycleZoom() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (state.mode == CaptureMode.PHOTO) {
                        if (state.hasFlash) {
                            Chip(
                                label = "FLASH ${state.flash.name}",
                                active = state.flash != FlashMode.OFF,
                                modifier = Modifier.weight(1f),
                            ) { viewModel.cycleFlash() }
                        }
                    } else {
                        Chip(
                            label = if (state.videoQvga) "320x240" else "640x480",
                            active = false,
                            modifier = Modifier.weight(1f),
                        ) { viewModel.toggleVideoSize() }
                        Chip(
                            label = "${if (state.videoFps15) 15 else 30} FPS",
                            active = false,
                            modifier = Modifier.weight(1f),
                        ) { viewModel.toggleVideoFps() }
                    }
                    Chip(
                        label = "DATE ${if (state.stampOn) "ON" else "OFF"}",
                        active = state.stampOn,
                        modifier = Modifier.weight(1f),
                    ) { viewModel.toggleStamp() }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Chip(label = "EDIT", active = false, modifier = Modifier.weight(1f)) { onOpen(Screen.EDIT) }
                Chip(label = "PICS", active = false, modifier = Modifier.weight(1f)) { onOpen(Screen.GALLERY) }
                Chip(label = "DEBUG", active = false, modifier = Modifier.weight(1f)) { onOpen(Screen.DEBUG) }
            }

            // Status and shutter
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = statusText(state, bindError, now),
                    color = if (state.recording || bindError != null || state.message != null) Alarm else Orange,
                    fontFamily = Mono,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                )
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(3.dp, if (state.mode == CaptureMode.VIDEO) Alarm else Orange, CircleShape)
                        .background(shutterFill(state))
                        .clickable(enabled = !state.busy) { viewModel.shutter() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = shutterGlyph(state),
                        color = Color.White,
                        fontSize = 20.sp,
                    )
                }
            }
        }
    }
}

private fun statusText(state: CameraUiState, bindError: String?, now: Long): String = when {
    bindError != null -> bindError
    state.recording -> "● REC ${formatElapsed(now - state.recordStartMs)}"
    state.message != null -> state.message
    state.lastSaved != null -> state.lastSaved
    else -> if (state.mode == CaptureMode.VIDEO) "VIDEO READY" else "PHOTO READY"
}

private fun formatElapsed(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(total / 60, total % 60)
}

private fun shutterFill(state: CameraUiState): Color = when {
    state.recording -> Color(0xFF7A1F1A)
    state.mode == CaptureMode.VIDEO -> Color(0xFF5A1A16)
    state.busy -> Color(0xFF552A10)
    else -> Color(0xFF8A3A12)
}

private fun shutterGlyph(state: CameraUiState): String = when {
    state.recording -> "■"
    state.busy -> "…"
    state.mode == CaptureMode.VIDEO -> "●"
    else -> "●"
}

@Composable
private fun ModeSwitch(mode: CaptureMode, enabled: Boolean, onSelect: (CaptureMode) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Chip(
            label = "PHOTO",
            active = mode == CaptureMode.PHOTO,
            modifier = Modifier.weight(1f),
            enabled = enabled,
        ) { onSelect(CaptureMode.PHOTO) }
        Chip(
            label = "VIDEO",
            active = mode == CaptureMode.VIDEO,
            modifier = Modifier.weight(1f),
            enabled = enabled,
        ) { onSelect(CaptureMode.VIDEO) }
    }
}

@Composable
private fun Arrow(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = Orange, fontSize = 14.sp)
    }
}

@Composable
private fun Chip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .border(1.dp, Orange.copy(alpha = if (active) 1f else 0.4f))
            .background(if (active) Orange.copy(alpha = 0.15f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = Orange.copy(alpha = if (enabled) 1f else 0.4f), fontFamily = Mono, fontSize = 9.sp)
    }
}
