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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pocketdigicam.camera.FlashMode

private val Orange = Color(0xFFFF8A1F)
private val Body = Color(0xFF1E1E1E)
private val Mono = FontFamily.Monospace

/** Camera screen: live GL viewfinder with the retro control column beside it. */
@Composable
fun CameraScreen(viewModel: CameraViewModel = viewModel()) {
    val owner = LocalLifecycleOwner.current
    val state by viewModel.state.collectAsState()
    var bindError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(owner) {
        try {
            viewModel.bind(owner)
        } catch (e: Exception) {
            bindError = e.message ?: "Camera unavailable"
        }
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
                onSurface = { surface -> viewModel.renderer.setViewfinder(surface) },
            )
        }

        Column(
            modifier = Modifier
                .width(176.dp)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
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
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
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
                    if (state.hasFlash) {
                        Chip(
                            label = "FLASH ${state.flash.name}",
                            active = state.flash != FlashMode.OFF,
                            modifier = Modifier.weight(1f),
                        ) { viewModel.cycleFlash() }
                    }
                    Chip(
                        label = "DATE ${if (state.stampOn) "ON" else "OFF"}",
                        active = state.stampOn,
                        modifier = Modifier.weight(1f),
                    ) { viewModel.toggleStamp() }
                }
            }

            // Status and shutter
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = bindError ?: state.message ?: (state.lastSaved ?: "READY"),
                    color = if (bindError != null || state.message != null) Color(0xFFFF5A4E) else Orange,
                    fontFamily = Mono,
                    fontSize = 11.sp,
                )
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(3.dp, Orange, CircleShape)
                        .background(if (state.busy) Color(0xFF552A10) else Color(0xFF8A3A12))
                        .clickable(enabled = !state.busy) { viewModel.takePhoto() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = if (state.busy) "…" else "●", color = Color.White, fontSize = 20.sp)
                }
            }
        }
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
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .border(1.dp, Orange.copy(alpha = if (active) 1f else 0.4f))
            .background(if (active) Orange.copy(alpha = 0.15f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = Orange, fontFamily = Mono, fontSize = 9.sp)
    }
}
