package org.tinyvoca.voicecreator.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.tinyvoca.voicecreator.BuildConfig
import org.tinyvoca.voicecreator.Cloner
import org.tinyvoca.voicecreator.Job
import org.tinyvoca.voicecreator.Kind
import org.tinyvoca.voicecreator.Quality
import org.tinyvoca.voicecreator.R
import org.tinyvoca.voicecreator.Recorder
import org.tinyvoca.voicecreator.Voice
import org.tinyvoca.voicecreator.Voices

private const val VOICES = "voices"
private const val KAGGLE = "kaggle"
private const val LOGS = "kaggle/logs/"
private const val SETTINGS = "settings"
private const val ABOUT = "settings/about"
private const val NEW = "voices/new/"
private const val VOICE = "voices/voice/"
private const val EDIT = "voices/edit/"  // from the list, and back to it
private const val FINISH = "/finish"

/** The app's screens. [screen] is one of the names above with, for a new voice, its kind, or "voices/voice/id", "…/id/quality", "…/id/quality/finish"; it outlives a rotation. */
@Composable
fun VoiceCreatorApp() {
    val activity = LocalActivity.current as ComponentActivity
    val voices: Voices = viewModel(activity)
    val recorder: Recorder = viewModel(activity)
    val cloner: Cloner = viewModel(activity)
    var screen by rememberSaveable { mutableStateOf(VOICES) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val back = {
        val parts = screen.split('/')
        screen = when {
            screen == ABOUT -> SETTINGS
            screen.startsWith(LOGS) -> KAGGLE
            screen.startsWith(VOICE) && parts.size > 3 -> parts.dropLast(1).joinToString("/")
            else -> VOICES
        }
    }
    val delete = { voice: Voice ->
        screen = VOICES
        recorder.forget(voice)
        cloner.forget(voice)
        voices.delete(voice)
    }
    val edit = @Composable { voice: Voice ->
        NewVoiceScreen(voice.kind, voice, remember(voice) { recorded(voice, recorder) > 0 || Job.entries.any { cloner.work(voice, it) != null } }, back) { name, language, description ->
            voices.change(voice.copy(name = name, language = language, description = description))
            back()
        }
    }
    BackHandler(enabled = screen != VOICES, onBack = back)
    val bar = @Composable { MainBar(screen, { screen = it }) { choosing = true } }
    when {
        screen == KAGGLE -> KaggleScreen(voices.all, cloner, bar) { voice, job -> screen = "$LOGS${job.name}/${voice.id}" }
        screen.startsWith(LOGS) && voices[screen.substringAfterLast('/')] != null -> LogScreen(voices[screen.substringAfterLast('/')]!!, Job.valueOf(screen.split('/')[2]), cloner, back)
        screen == SETTINGS -> SettingsScreen(bar) { screen = ABOUT }
        screen == ABOUT -> AboutScreen(back)
        screen.startsWith(NEW) -> NewVoiceScreen(Kind.valueOf(screen.removePrefix(NEW)), null, false, back) { name, language, description ->
            screen = VOICE + voices.add(name, Kind.valueOf(screen.removePrefix(NEW)), language, description).id
        }
        screen.startsWith(EDIT) && voices[screen.removePrefix(EDIT)] != null -> edit(voices[screen.removePrefix(EDIT)]!!)
        screen.startsWith(VOICE) && voices[screen.split('/')[2]] != null -> {
            val voice = voices[screen.split('/')[2]]!!
            val quality = Quality.entries.firstOrNull { it.id == screen.split('/').getOrNull(3) }
            when {
                screen.endsWith("/edit") -> edit(voice)
                quality == null -> VoiceScreen(voice, back, onQuality = { screen += "/${it.id}" }, onEdit = { screen += "/edit" }) { delete(voice) }
                screen.endsWith(FINISH) -> FinishScreen(voice, quality, back)
                else -> VoiceCreatorScreen(voice, quality, back) { screen += FINISH }
            }
        }
        else -> VoicesScreen(voices.all, recorder, bar, onCreate = { choosing = true }, onEdit = { screen = EDIT + it.id }, onDelete = delete) { screen = VOICE + it.id }
    }
    if (choosing) KindMenu({ choosing = false }) { choosing = false; screen = NEW + it.name }
}

/** A screen with its bar. The screen reader says [title] when the screen opens, and finds it as a heading. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Screen(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}, bottomBar: @Composable () -> Unit = {}, content: @Composable (Modifier) -> Unit) {
    Scaffold(
        modifier = Modifier.semantics { paneTitle = title },
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }) },
                navigationIcon = {
                    if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
                actions = { actions() },
            )
        },
        bottomBar = bottomBar,
    ) { bars -> content(Modifier.fillMaxSize().padding(bars)) }
}

/** The four buttons at the bottom, a picture above a name. "Create a voice" is no page: it opens the choice. */
@Composable
private fun MainBar(screen: String, onOpen: (String) -> Unit, onCreate: () -> Unit) = NavigationBar {
    val items = listOf(
        Triple(VOICES, R.string.voices, painterResource(R.drawable.ic_voices)),
        Triple(null, R.string.create_voice, rememberVectorPainter(Icons.Default.Add)),
        Triple(KAGGLE, R.string.kaggle, painterResource(R.drawable.ic_cloud)),
        Triple(SETTINGS, R.string.settings, rememberVectorPainter(Icons.Default.Settings)),
    )
    for ((page, name, icon) in items) NavigationBarItem(
        selected = page == screen,
        onClick = { if (page == null) onCreate() else onOpen(page) },
        icon = { Icon(icon, contentDescription = null) },
        label = { Text(stringResource(name), textAlign = TextAlign.Center) },
    )
}

@Composable
private fun AboutScreen(onBack: () -> Unit) {
    Screen(stringResource(R.string.about), onBack) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME))
            Text(stringResource(R.string.about_purpose))
            Text(stringResource(R.string.about_permission))
            Text(stringResource(R.string.about_beta))
            Text(stringResource(R.string.about_sentences))
            Text(stringResource(R.string.about_licenses) + " " + stringResource(R.string.about_licenses_list))
            Text(stringResource(R.string.about_base_models))
        }
    }
}
