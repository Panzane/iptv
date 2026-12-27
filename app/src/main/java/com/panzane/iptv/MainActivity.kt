package com.panzane.iptv

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.panzane.iptv.ui.AppRoot
import com.panzane.iptv.ui.theme.IptvTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.sync
        app.castHub // initialise the Cast SDK on the main thread
        lifecycleScope.launch { app.repository.loadCached() }
        setContent {
            IptvTheme { AppRoot() }
        }
    }

    override fun onStart() {
        super.onStart()
        app.updater.checkIfDue()
        app.sync.start()
    }

    override fun onStop() {
        super.onStop()
        app.sync.stop()
    }

    /** Sees the keys (TV remote) before the screen does; returns true to keep them. */
    var onKey: ((KeyEvent) -> Boolean)? = null

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = onKey?.invoke(event) == true || super.dispatchKeyEvent(event)
}
