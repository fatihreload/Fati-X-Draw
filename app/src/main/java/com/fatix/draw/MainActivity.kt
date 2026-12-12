package com.fatix.draw

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.fatix.draw.ui.DrawScreen
import com.fatix.draw.ui.FatiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { FatiTheme { DrawScreen() } }
    }
}
