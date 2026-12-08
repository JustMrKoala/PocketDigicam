package com.pocketdigicam.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pocketdigicam.audio.AudioParams
import com.pocketdigicam.camera.AudioKnobs
import com.pocketdigicam.camera.TuningStore
import com.pocketdigicam.render.Look

/**
 * Live sliders for every look and mic value. Each change is saved at once and applied the next
 * time the camera or the edit screen refreshes. Reset clears every override.
 */
@Composable
fun DebugScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val tuning = remember { TuningStore.of(context) }
    // Bumped on every change so the sliders re-read their saved values.
    var version by remember { mutableIntStateOf(0) }
    val defaultAudio = remember { AudioParams() }

    BackHandler { onClose() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF1E1E1E))
            .padding(12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("DEBUG — live tuning", modifier = Modifier.weight(1f))
            Button(onClick = {
                tuning.resetAll()
                version++
            }) { Text("Reset all") }
            Button(onClick = onClose) { Text("Back") }
        }

        Text("LOOK — empty means the preset value (shown as the CCD default)")
        for (look in Look.entries) {
            key(look.key, version) {
                val override = tuning.lookOverride(look)
                SliderRow(
                    label = "${look.key} = ${format(override ?: look.default)}${if (override == null) " (preset)" else ""}",
                    value = override ?: look.default,
                    range = look.min..look.max,
                    onChange = {
                        tuning.setLookOverride(look, it)
                        version++
                    },
                    onClear = if (override != null) {
                        {
                            tuning.setLookOverride(look, null)
                            version++
                        }
                    } else {
                        null
                    },
                )
            }
        }

        Text("MIC — empty means the built-in default")
        for (knob in AudioKnobs) {
            key(knob.key, version) {
                val override = tuning.audioOverride(knob)
                val shown = override ?: knob.read(defaultAudio)
                SliderRow(
                    label = "${knob.key} = ${format(shown)}${if (override == null) " (default)" else ""}",
                    value = shown.toFloat(),
                    range = knob.min.toFloat()..knob.max.toFloat(),
                    onChange = {
                        tuning.setAudioOverride(knob, it.toDouble())
                        version++
                    },
                    onClear = if (override != null) {
                        {
                            tuning.setAudioOverride(knob, null)
                            version++
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onClear: (() -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            if (onClear != null) {
                Button(onClick = onClear) { Text("clear") }
            }
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

private fun format(v: Float): String = "%.3f".format(v)
private fun format(v: Double): String = "%.3f".format(v)
