package com.pocketdigicam.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/** Permissions the camera screen needs before it can run. */
val RequiredPermissions: Array<String> = arrayOf(
    Manifest.permission.CAMERA,
    Manifest.permission.RECORD_AUDIO,
)

@Composable
fun PocketDigicamApp() {
    val context = LocalContext.current
    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    var cameraOk by remember { mutableStateOf(granted(Manifest.permission.CAMERA)) }
    var micOk by remember { mutableStateOf(granted(Manifest.permission.RECORD_AUDIO)) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        cameraOk = result[Manifest.permission.CAMERA] == true
        micOk = result[Manifest.permission.RECORD_AUDIO] == true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (cameraOk) {
            Text(
                text = if (micOk) "Camera and microphone ready." else "Camera ready. Video will be silent without the microphone.",
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(text = "Viewfinder arrives in milestone 1.", color = MaterialTheme.colorScheme.onBackground)
        } else {
            Text(
                text = "PocketDigicam needs the camera to take pictures and video.",
                color = MaterialTheme.colorScheme.onBackground,
            )
            Button(onClick = { launcher.launch(RequiredPermissions) }) {
                Text("Grant permissions")
            }
        }
    }
}
