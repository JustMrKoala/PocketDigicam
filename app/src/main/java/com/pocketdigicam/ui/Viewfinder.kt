package com.pocketdigicam.ui

import android.content.Context
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Hosts a SurfaceView that the GL renderer draws into. [onSurface] receives the live Surface
 * (or null when it goes away) so the renderer can create and destroy its EGL window surface.
 */
@Composable
fun Viewfinder(
    modifier: Modifier,
    onSurface: (Surface?, width: Int, height: Int) -> Unit,
) {
    Box(modifier) {
        AndroidView(
            modifier = Modifier,
            factory = { context: Context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = Unit

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            onSurface(holder.surface, width, height)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            onSurface(null, 0, 0)
                        }
                    })
                }
            },
        )
    }
}
