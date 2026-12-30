package org.tinyvoca.voicecreator

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import org.tinyvoca.voicecreator.ui.VoiceCreatorApp
import org.tinyvoca.voicecreator.ui.VoiceCreatorTheme

class MainActivity : ComponentActivity() {
    private val recorder: Recorder by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { VoiceCreatorTheme { VoiceCreatorApp() } }
    }

    /** Android gives an app that isn't seen only silence from the microphone. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) recorder.stop()
    }
}
