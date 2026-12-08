package com.pocketdigicam.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One file in DCIM/PocketDigicam. */
data class GalleryItem(
    val uri: Uri,
    val name: String,
    val isVideo: Boolean,
    val dateAdded: Long,
)

/** Reading the gallery needs the media read permissions; the names changed in Android 13. */
private fun readPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

internal fun readGranted(context: Context): Boolean =
    readPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

/** Photos and movies saved by this app, newest first. */
internal fun queryGallery(context: Context): List<GalleryItem> {
    val resolver = context.contentResolver
    val useRelativePath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val pathColumn = if (useRelativePath) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
    val pattern = if (useRelativePath) "DCIM/PocketDigicam%" else "%/DCIM/PocketDigicam/%"
    val items = mutableListOf<GalleryItem>()
    val sources = listOf(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI to false,
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true,
    )
    for ((collection, isVideo) in sources) {
        resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED),
            "$pathColumn LIKE ?",
            arrayOf(pattern),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                items += GalleryItem(
                    uri = ContentUris.withAppendedId(collection, cursor.getLong(0)),
                    name = cursor.getString(1) ?: "",
                    isVideo = isVideo,
                    dateAdded = cursor.getLong(2),
                )
            }
        }
    }
    return items.sortedByDescending { it.dateAdded }
}

/** A small preview: system thumbnail on Android 10+, a decoded frame or sample otherwise. */
internal fun loadThumbnail(context: Context, item: GalleryItem): ImageBitmap? = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.contentResolver.loadThumbnail(item.uri, Size(320, 240), null).asImageBitmap()
    } else if (item.isVideo) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, item.uri)
            retriever.getFrameAtTime(0)?.asImageBitmap()
        } finally {
            retriever.release()
        }
    } else {
        val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
        context.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?.asImageBitmap()
    }
} catch (e: Exception) {
    null
}

private fun openItem(context: Context, item: GalleryItem) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(item.uri, if (item.isVideo) "video/mp4" else "image/jpeg")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show()
    }
}

/** Grid of everything this app has saved, with a permission prompt when access is missing. */
@Composable
fun GalleryScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(readGranted(context)) }
    var items by remember { mutableStateOf<List<GalleryItem>?>(null) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted = readGranted(context) }

    LaunchedEffect(granted) {
        if (granted) items = withContext(Dispatchers.IO) { queryGallery(context) }
    }

    BackHandler { onClose() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF1E1E1E))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("PICS — DCIM/PocketDigicam", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Button(onClick = onClose) { Text("Back") }
        }

        val current = items
        when {
            !granted -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("To list your photos and movies, PocketDigicam needs access to media files.")
                Button(onClick = { launcher.launch(readPermissions()) }) { Text("Allow access") }
            }
            current == null -> Text("Loading…")
            current.isEmpty() -> Text("No photos or movies yet.")
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(current, key = { it.uri.toString() }) { item ->
                    GalleryTile(context, item)
                }
            }
        }
    }
}

@Composable
private fun GalleryTile(context: Context, item: GalleryItem) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, item.uri) {
        value = withContext(Dispatchers.IO) { loadThumbnail(context, item) }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { openItem(context, item) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let {
                Image(
                    bitmap = it,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (item.isVideo) Text("▶", color = Color.White)
        }
        Text(item.name, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
    }
}
