package com.djvdoedit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.djvdoedit.ui.nav.AppNav
import com.djvdoedit.ui.theme.DjTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as DjApp).container
        setContent {
            DjTheme { AppNav(container) }
        }
    }
}
