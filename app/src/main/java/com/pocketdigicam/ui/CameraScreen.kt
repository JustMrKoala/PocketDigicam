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
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pocketdigicam.camera.FlashMode

private val Orange = Color(0xFFFF8A1F)
private val Body = Color(0xFF1E1E1E)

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
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                .width(132.dp)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = bindError ?: state.message ?: when (state.flash) {
                        FlashMode.OFF -> "PHOTO"
                        FlashMode.FLASH -> "FLASH"
                        FlashMode.TORCH -> "TORCH"
                    },
                    color = Orange,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                )
                Text(
                    text = state.lastSaved ?: "",
                    color = Orange.copy(alpha = 0.7f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.hasFlash) {
                    ChipButton(
                        label = "FLASH ${state.flash.name}",
                        onClick = { viewModel.cycleFlash() },
                    )
                }
                ChipButton(
                    label = if (state.stampOn) "DATE ON" else "DATE OFF",
                    onClick = { viewModel.toggleStamp() },
                )
            }

            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .border(3.dp, Orange, CircleShape)
                    .background(if (state.busy) Color(0xFF552A10) else Color(0xFF8A3A12))
                    .clickable(enabled = !state.busy) { viewModel.takePhoto() },
                contentAlignment = Alignment.Center,
            ) {
                Text(text = if (state.busy) "…" else "●", color = Color.White, fontSize = 22.sp)
            }
        }
    }
}

@Composable
private fun ChipButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Orange.copy(alpha = 0.6f))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Orange,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
    }
}
