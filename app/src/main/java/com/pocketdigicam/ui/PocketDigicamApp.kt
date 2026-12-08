package com.pocketdigicam.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/** The screens reachable from the camera. Each returns to [CAMERA] when closed. */
enum class Screen { CAMERA, EDIT, GALLERY, DEBUG }

/** Storage for DCIM writes exists only before scoped storage (Android 9 and older). */
private fun needsLegacyStorage(): Boolean = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P

/** Permissions the camera screen needs before it can run. The microphone is optional. */
private fun cameraPermissions(): Array<String> = buildList {
    add(Manifest.permission.CAMERA)
    if (needsLegacyStorage()) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
}.toTypedArray()

private fun granted(context: android.content.Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@Composable
fun PocketDigicamApp() {
    val context = LocalContext.current
    val activity = context as? Activity

    var cameraOk by remember { mutableStateOf(cameraPermissions().all { granted(context, it) }) }
    var micOk by remember { mutableStateOf(granted(context, Manifest.permission.RECORD_AUDIO)) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    var screen by rememberSaveable { mutableStateOf(Screen.CAMERA) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        micOk = result[Manifest.permission.RECORD_AUDIO] == true
        cameraOk = cameraPermissions().all { result[it] == true }
        // After a refusal Android stops offering the prompt; then the user has to use Settings.
        permanentlyDenied = !cameraOk &&
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
    }

    if (cameraOk) {
        when (screen) {
            Screen.CAMERA -> CameraScreen(onOpen = { screen = it })
            Screen.EDIT -> EditScreen(onClose = { screen = Screen.CAMERA })
            Screen.GALLERY -> GalleryScreen(onClose = { screen = Screen.CAMERA })
            Screen.DEBUG -> DebugScreen(onClose = { screen = Screen.CAMERA })
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "PocketDigicam needs the camera to take pictures and video." +
                if (micOk) "" else " The microphone is optional and only used for video sound.",
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (permanentlyDenied) {
            Text(
                text = "Camera access was refused. Turn it on in the app's settings.",
                color = MaterialTheme.colorScheme.onBackground,
            )
            Button(onClick = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", context.packageName, null))
                context.startActivity(intent)
            }) {
                Text("Open settings")
            }
        } else {
            Button(onClick = { launcher.launch(cameraPermissions() + Manifest.permission.RECORD_AUDIO) }) {
                Text("Grant permissions")
            }
        }
    }
}
