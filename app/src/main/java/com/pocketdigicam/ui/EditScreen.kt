package com.pocketdigicam.ui

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Pick a gallery photo or movie and save a CCD-look copy. Reuses the camera's look settings,
 * with the same preset and intensity controls.
 */
@Composable
fun EditScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val vm = remember { EditViewModel(context.applicationContext as Application) }
    DisposableEffect(vm) {
        onDispose { vm.close() }
    }
    val state by vm.state.collectAsState()

    BackHandler { onClose() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.onPicked(uri)
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF1E1E1E))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("EDIT GALLERY", color = Color(0xFFFF8A1F))
            Text(
                "Pick a photo or movie from your gallery. The result is saved in DCIM/PocketDigicam " +
                    "next to your other shots. Your original is not changed.",
            )
            Button(
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                enabled = !state.busy,
            ) {
                Text("Choose photo or movie")
            }
            Text(
                when (state.kind) {
                    null -> "Nothing chosen yet."
                    EditKind.PHOTO -> "Photo chosen."
                    EditKind.VIDEO -> "Movie chosen. Sound is processed through the same cheap-mic chain."
                },
            )
            if (state.busy) {
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            }
            state.message?.let { Text(it) }
        }

        Column(
            modifier = Modifier.width(220.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(onClick = { vm.selectPreset(-1) }, enabled = !state.busy) { Text("◀") }
                Text(state.preset.name, modifier = Modifier.weight(1f))
                Button(onClick = { vm.selectPreset(1) }, enabled = !state.busy) { Text("▶") }
            }
            Text(state.preset.blurb)

            Text("Intensity ${(state.intensity * 100).toInt()}%")
            Slider(
                value = state.intensity,
                onValueChange = { vm.setIntensity(it) },
                valueRange = 0f..1.5f,
                enabled = !state.busy,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = state.loRes,
                    onClick = { vm.toggleLoRes() },
                    enabled = !state.busy,
                    label = { Text("LO-RES") },
                )
                FilterChip(
                    selected = state.stampOn,
                    onClick = { vm.toggleStamp() },
                    enabled = !state.busy,
                    label = { Text("DATE") },
                )
            }

            Button(
                onClick = { vm.process() },
                enabled = state.kind != null && !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Make it CCD")
            }
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text("Back to camera")
            }
        }
    }
}
