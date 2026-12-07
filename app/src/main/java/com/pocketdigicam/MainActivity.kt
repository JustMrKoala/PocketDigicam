package com.pocketdigicam

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.pocketdigicam.ui.PocketDigicamApp
import com.pocketdigicam.ui.theme.PocketDigicamTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PocketDigicamTheme {
                PocketDigicamApp()
            }
        }
    }
}
