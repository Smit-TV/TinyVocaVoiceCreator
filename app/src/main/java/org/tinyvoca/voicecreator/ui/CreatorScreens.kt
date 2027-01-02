package org.tinyvoca.voicecreator.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tinyvoca.voicecreator.Prompter
import org.tinyvoca.voicecreator.Quality
import org.tinyvoca.voicecreator.R
import org.tinyvoca.voicecreator.Recorder
import org.tinyvoca.voicecreator.SoundCheck
import org.tinyvoca.voicecreator.Voice
import org.tinyvoca.voicecreator.Wav

/** One sentence at a time: record it, listen to it, go on. The buttons stay at the bottom of the screen. */
@Composable
internal fun VoiceCreatorScreen(voice: Voice, quality: Quality, onBack: () -> Unit, onFinish: () -> Unit) {
    val language = voice.language
    val context = LocalContext.current
    val activity = LocalActivity.current
    val recorder: Recorder = viewModel(activity as ComponentActivity)
    val sentences = remember(language, quality) { recorder.sentences(language).take(quality.sentences) }
    val done = remember(recorder.changes, sentences) { sentences.indices.filterTo(HashSet()) { recorder.file(voice, it).exists() } }
    val skipped = remember(recorder.changes, voice) { recorder.skipped(voice) }
    // Opens where the work goes on: the first sentence that is neither recorded nor skipped
    var at by rememberSaveable { mutableIntStateOf(sentences.indices.firstOrNull { it !in done && it !in skipped } ?: 0) }
    var refused by remember { mutableStateOf(false) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    var pickingSentence by rememberSaveable { mutableStateOf(false) }
    val finished = done.isNotEmpty() && sentences.indices.all { it in done || it in skipped }
    val file = recorder.file(voice, at)
    val state = recorder.state
    val go = { to: Int -> recorder.stop(); at = to.coerceIn(sentences.indices) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        refused = !allowed
        if (allowed) recorder.record(file)
    }
    val record = {
        when {
            state == Recorder.State.RECORDING -> recorder.finish()
            state == Recorder.State.GET_READY -> recorder.stop()
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> {
                refused = false
                recorder.record(file)
            }
            else -> ask.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val busy = state == Recorder.State.RECORDING || state == Recorder.State.GET_READY
    val check by produceState<SoundCheck.Result?>(null, at, recorder.changes) {
        value = null
        if (file.exists()) value = withContext(Dispatchers.IO) { runCatching { SoundCheck.check(file, sentences[at]) }.getOrNull() }
    }
    LaunchedEffect(Unit) { recorder.prepareVoice() }
    DisposableEffect(Unit) { onDispose { if (!activity.isChangingConfigurations) recorder.stop() } }

    if (comparing && at in done) CompareDialog(recorder, file, onDelete = {
        recorder.deleteRecording(file)
        comparing = false
    }) { recorder.stop(); comparing = false }
    if (pickingSentence) SentencePickerDialog(sentences, done, skipped, at, { pickingSentence = false }) { chosen ->
        pickingSentence = false
        go(chosen)
    }
    recorder.unread?.let { UnreadDialog(it, stringResource(language.title)) { recorder.unread = null } }
    Screen(stringResource(R.string.voice_creator), onBack, bottomBar = {
        val last = at == sentences.lastIndex
        BottomButtons(above = {
            // Always in the same place and always with the same name, right after the sentence itself for a screen reader
            val speaking = state == Recorder.State.SPEAKING
            val readingState = stringResource(R.string.reading)
            FilledTonalButton(
                { if (speaking) recorder.stop() else recorder.say(sentences[at], language) },
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp).heightIn(min = 64.dp).semantics {
                    if (speaking) stateDescription = readingState
                },
                enabled = !busy,
            ) {
                Icon(if (speaking) painterResource(R.drawable.ic_stop) else rememberVectorPainter(Icons.Default.PlayArrow), contentDescription = null, Modifier.padding(end = 8.dp))
                Text(stringResource(R.string.listen_sentence), style = MaterialTheme.typography.titleMedium)
            }
            if (finished) Button(onFinish, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp).heightIn(min = 56.dp), enabled = !busy) {
                Text(stringResource(R.string.finish))
            }
        }) {
            BottomButton(R.string.back, rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack), at > 0, R.string.back_to_sentence) { go(at - 1) }
            BottomButton(
                if (busy) R.string.stop else R.string.record,
                painterResource(if (busy) R.drawable.ic_stop else R.drawable.ic_mic),
                spoken = if (busy) R.string.stop else if (at in done) R.string.record_again else R.string.record,
                highlighted = true,
                onClick = record,
            )
            if (state == Recorder.State.PLAYING) BottomButton(R.string.stop, painterResource(R.drawable.ic_stop)) { recorder.stop() }
            else BottomButton(R.string.listen, rememberVectorPainter(Icons.Default.PlayArrow), at in done && !busy) { recorder.play(file) }
            BottomButton(R.string.next, rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowForward), !last && (at in done || at in skipped)) { go(at + 1) }
            BottomButton(R.string.skip, painterResource(R.drawable.ic_skip), at !in done && at !in skipped, R.string.skip_sentence) {
                recorder.skip(voice, at)
                go(at + 1)
            }
        }
    }) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.name_language, voice.name, stringResource(language.title)), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator({ done.size / sentences.size.toFloat() }, Modifier.fillMaxWidth().clearAndSetSemantics {})
            }
            // In many languages both do not fit beside each other
            FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.recorded_of, done.size, sentences.size))
                TextButton({ recorder.stop(); pickingSentence = true }, enabled = !busy) {
                    Text(stringResource(R.string.choose_sentence))
                }
            }
            // Said when the last sentence is done, never during a recording
            Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { if (finished) Text(stringResource(R.string.all_done), color = MaterialTheme.colorScheme.primary) }
            // Prominent sentence card so the reader sees what to say immediately without scrolling
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                    // A screen reader says it when another sentence comes, while its focus stays on the button
                    Text(
                        // Tells a screen reader which language to speak; Arabic and Hebrew start at the right
                        buildAnnotatedString { withStyle(SpanStyle(localeList = LocaleList(language.tag))) { append(sentences[at]) } },
                        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Content),
                    )
                    // Not a live region: a screen reader must not talk into the recording
                    Text(
                        when (state) {
                            Recorder.State.GET_READY -> stringResource(R.string.get_ready)
                            Recorder.State.RECORDING -> stringResource(R.string.recording)
                            Recorder.State.PLAYING -> stringResource(R.string.playing)
                            Recorder.State.SPEAKING -> stringResource(R.string.reading)
                            Recorder.State.IDLE -> when (at) {
                                in done -> stringResource(R.string.recorded_seconds, remember(at, recorder.changes) { Wav.seconds(file) })
                                in skipped -> stringResource(R.string.skipped)
                                else -> stringResource(R.string.not_recorded)
                            }
                        },
                        color = if (busy) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            // Said as soon as it is known; the microphone is off by then
            val currentCheck = check?.takeIf { !busy }
            val checkText = currentCheck?.let { describe(it) }.orEmpty()
            val checkColor = when {
                currentCheck == null -> MaterialTheme.colorScheme.surfaceContainerLow
                currentCheck.problems.isEmpty() -> MaterialTheme.colorScheme.primaryContainer
                currentCheck.problems.none { it.again } -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.errorContainer
            }
            if (checkText.isNotEmpty()) Surface(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                shape = MaterialTheme.shapes.medium,
                color = checkColor,
            ) {
                Text(checkText, Modifier.padding(14.dp).semantics(mergeDescendants = true) {})
            }
            if (at in done) OutlinedButton({ recorder.stop(); comparing = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
                Text(stringResource(R.string.compare))
            }
            if (refused || recorder.failed) Surface(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Text(
                    stringResource(if (refused) R.string.microphone_needed else R.string.recorder_failed),
                    Modifier.padding(14.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(stringResource(R.string.how_to_record), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Why Tiny Voca Fast did not read the sentence, and the way to change that. */
@Composable
private fun UnreadDialog(problem: Prompter.Problem, language: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val app = remember(problem) { context.packageManager.getLaunchIntentForPackage(Prompter.PACKAGE) }
    val go = if (problem == Prompter.Problem.NOT_INSTALLED) Intent(Intent.ACTION_VIEW, Prompter.DOWNLOAD.toUri()) else app
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.unread)) },
        text = {
            Text(
                when (problem) {
                    Prompter.Problem.NOT_INSTALLED -> stringResource(R.string.unread_not_installed)
                    Prompter.Problem.NO_VOICE -> stringResource(R.string.unread_no_voice, language)
                    Prompter.Problem.FAILED -> stringResource(R.string.unread_failed)
                },
            )
        },
        confirmButton = {
            if (go != null) TextButton({ onDone(); runCatching { context.startActivity(go) } }) {
                Text(stringResource(if (problem == Prompter.Problem.NOT_INSTALLED) R.string.download_app else R.string.open_app))
            }
        },
        dismissButton = { TextButton(onDone) { Text(stringResource(R.string.close)) } },
    )
}

/** Both versions of a recording: to be heard, and one to be chosen for the training. */
@Composable
private fun CompareDialog(recorder: Recorder, file: File, onDelete: () -> Unit, onDone: () -> Unit) {
    val chosen = remember(file, recorder.choices) { recorder.chosen(file) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_recording)) },
        text = { Text(stringResource(R.string.delete_recording_about)) },
        confirmButton = { TextButton({ confirmDelete = false; onDelete() }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.compare)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.compare_about))
                for (version in Recorder.Version.entries) {
                    val playing = recorder.playing == version
                    FilledTonalButton({ if (playing) recorder.stop() else recorder.play(file, version) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(if (playing) R.string.stop else if (version == Recorder.Version.PROCESSED) R.string.listen_processed else R.string.listen_original))
                    }
                }
                if (recorder.failed) Text(stringResource(R.string.play_failed), color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.choose_version), Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Column(Modifier.selectableGroup()) {
                    for (version in Recorder.Version.entries) {
                        Row(
                            Modifier.fillMaxWidth().selectable(version == chosen, role = Role.RadioButton) { recorder.choose(file, version) }.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(version == chosen, onClick = null)
                            Text(stringResource(if (version == Recorder.Version.PROCESSED) R.string.processed else R.string.original), Modifier.padding(start = 12.dp))
                        }
                    }
                }
                OutlinedButton({ recorder.stop(); confirmDelete = true }, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.delete_recording))
                }
            }
        },
        confirmButton = { TextButton(onDone) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
private fun SentencePickerDialog(sentences: List<String>, done: Set<Int>, skipped: Set<Int>, current: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.choose_sentence), Modifier.semantics { heading() }) },
    text = {
        LazyColumn(Modifier.fillMaxWidth().selectableGroup().semantics { collectionInfo = CollectionInfo(rowCount = sentences.size, columnCount = 1) }) {
            itemsIndexed(sentences) { index, sentence ->
                val status = when (index) {
                    in done -> stringResource(R.string.done)
                    in skipped -> stringResource(R.string.skipped)
                    else -> stringResource(R.string.not_recorded)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(index == current, role = Role.RadioButton) { onPick(index) }
                        .semantics { collectionItemInfo = CollectionItemInfo(rowIndex = index, rowSpan = 1, columnIndex = 0, columnSpan = 1) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(index == current, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text("${stringResource(R.string.sentence_number, index + 1)} · $status", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(sentence, maxLines = 2)
                    }
                }
            }
        }
    },
    confirmButton = {},
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)

/** The result of the sound check in words: the verdict, then what to do better. */
@Composable
private fun describe(result: SoundCheck.Result): String {
    val verdict = when {
        result.problems.isEmpty() -> R.string.check_good
        result.problems.none { it.again } -> R.string.check_fair
        else -> R.string.check_bad
    }
    val advice = result.problems.map {
        stringResource(
            when (it) {
                SoundCheck.Problem.NO_SPEECH -> R.string.check_no_speech
                SoundCheck.Problem.TOO_QUIET -> R.string.check_too_quiet
                SoundCheck.Problem.TOO_LOUD -> R.string.check_too_loud
                SoundCheck.Problem.NOISY -> R.string.check_noisy
                SoundCheck.Problem.SOME_NOISE -> R.string.check_some_noise
                SoundCheck.Problem.START_CUT -> R.string.check_start_cut
                SoundCheck.Problem.END_CUT -> R.string.check_end_cut
                SoundCheck.Problem.TOO_SHORT -> R.string.check_too_short
                SoundCheck.Problem.TOO_LONG -> R.string.check_too_long
            },
        )
    }
    return (listOf(stringResource(verdict)) + advice).joinToString("\n")
}

@Composable
private fun BottomButtons(above: @Composable () -> Unit, buttons: @Composable RowScope.() -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.navigationBarsPadding()) {
        above()
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), content = buttons)
    }
}

/** A picture above a short word; [spoken] is what a screen reader says for it. */
@Composable
private fun RowScope.BottomButton(@StringRes label: Int, icon: Painter, enabled: Boolean = true, @StringRes spoken: Int = label, highlighted: Boolean = false, onClick: () -> Unit) {
    val name = stringResource(spoken)
    val base = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val color = base.copy(alpha = if (enabled) 1f else .38f)
    Column(
        Modifier.weight(1f).fillMaxHeight().heightIn(min = 72.dp).clickable(enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = name }.padding(horizontal = 2.dp, vertical = 8.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(stringResource(label), Modifier.clearAndSetSemantics {}, color, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}
