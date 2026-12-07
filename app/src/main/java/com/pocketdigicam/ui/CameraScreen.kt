package com.pocketdigicam.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel

/** Milestone-1 camera screen: live GL viewfinder only. Controls arrive in later milestones. */
@Composable
fun CameraScreen(viewModel: CameraViewModel = viewModel()) {
    val owner = LocalLifecycleOwner.current
    var bindError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(owner) {
        try {
            viewModel.cameraController.bind(owner)
        } catch (e: Exception) {
            bindError = e.message ?: "Camera unavailable"
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Viewfinder(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            onSurface = { surface -> viewModel.renderer.setViewfinder(surface) },
        )
        Column(
            modifier = Modifier.width(120.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = bindError ?: "Live",
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}
