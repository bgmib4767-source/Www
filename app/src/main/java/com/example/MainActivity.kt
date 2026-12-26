package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jarvis.assistant.service.JarvisForegroundService
import com.jarvis.assistant.ui.JarvisApp

class MainActivity : ComponentActivity() {

    private var wakePhraseExtra by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        handleIntentExtras(intent)
        setContent {
            JarvisApp(
                wakePhraseFromIntent = wakePhraseExtra,
                onConsumeWakeIntent = { wakePhraseExtra = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentExtras(intent)
    }

    private fun handleIntentExtras(intent: Intent?) {
        val phrase = intent?.getStringExtra(JarvisForegroundService.EXTRA_WAKE_PHRASE)
        if (!phrase.isNullOrBlank()) {
            wakePhraseExtra = phrase
            intent.removeExtra(JarvisForegroundService.EXTRA_WAKE_PHRASE)
        }
    }
}
