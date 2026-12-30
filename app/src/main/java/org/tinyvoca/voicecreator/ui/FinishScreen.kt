package org.tinyvoca.voicecreator.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.tinyvoca.voicecreator.BuildConfig
import org.tinyvoca.voicecreator.Dataset
import org.tinyvoca.voicecreator.Exporter
import org.tinyvoca.voicecreator.Quality
import org.tinyvoca.voicecreator.R
import org.tinyvoca.voicecreator.Recorder
import org.tinyvoca.voicecreator.Voice
import org.tinyvoca.voicecreator.Wav

/** After the last sentence: how much there is, and saving it as one file. */
@Composable
internal fun FinishScreen(voice: Voice, quality: Quality, onBack: () -> Unit) {
    val language = voice.language
    val activity = LocalActivity.current as ComponentActivity
    val recorder: Recorder = viewModel(activity)
    val exporter: Exporter = viewModel(activity)
    val items = remember(voice, quality) {
        recorder.sentences(language).take(quality.sentences).mapIndexed { i, text -> recorder.file(voice, i).let { Dataset.Item(it, text, recorder.chosen(it) == Recorder.Version.PROCESSED) } }.filter { it.file.exists() }
    }
    val seconds = remember(items) { items.sumOf { Wav.seconds(it.file).toDouble() }.toInt() }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { target ->
        if (target != null) exporter.save(target, items, mapOf(
            "language" to language.tag, "quality" to quality.id, "sentences" to "${items.size}", "seconds_before_processing" to "$seconds",
            "processed" to "${items.count { it.processed }}", "not_processed" to items.filter { !it.processed }.joinToString(" ") { it.file.nameWithoutExtension },
            "sample_rate" to "${Wav.RATE}", "app_version" to BuildConfig.VERSION_NAME,
        ))
    }
    LaunchedEffect(voice.id, quality) { exporter.reset() }
    val saving = exporter.state == Exporter.State.SAVING
    Screen(stringResource(R.string.finish), onBack) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.name_language, voice.name, stringResource(language.title)), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.finished, items.size, seconds / 60, seconds % 60))
            val left = quality.sentences - items.size
            if (left > 0) Text(stringResource(R.string.finished_skipped, left))
            Text(stringResource(R.string.zip_about))
            Button({ exporter.reset(); choose.launch("voice-${language.tag}-${quality.id}.zip") }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = !saving && items.isNotEmpty()) {
                Text(stringResource(R.string.save_zip))
            }
            if (saving) Text(stringResource(R.string.zip_progress, exporter.saved, items.size))
            Text(
                when (exporter.state) {
                    Exporter.State.SAVED -> stringResource(R.string.zip_saved)
                    Exporter.State.FAILED -> stringResource(R.string.zip_failed)
                    else -> ""
                },
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
