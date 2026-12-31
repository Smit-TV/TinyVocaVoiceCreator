package org.tinyvoca.voicecreator.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tinyvoca.voicecreator.Amounts
import org.tinyvoca.voicecreator.Cloner
import org.tinyvoca.voicecreator.Dataset
import org.tinyvoca.voicecreator.Job
import org.tinyvoca.voicecreator.Kaggle
import org.tinyvoca.voicecreator.KaggleKey
import org.tinyvoca.voicecreator.Kind
import org.tinyvoca.voicecreator.OldRecordings
import org.tinyvoca.voicecreator.Quality
import org.tinyvoca.voicecreator.R
import org.tinyvoca.voicecreator.Recorder
import org.tinyvoca.voicecreator.Voice

/** The part of a voice's page that is about Kaggle: the clone, or the voices made from a description, and the steps after it. */
@Composable
internal fun CloneSection(voice: Voice, recorder: Recorder) {
    val activity = LocalActivity.current as ComponentActivity
    val cloner: Cloner = viewModel(activity)
    val context = LocalContext.current
    val key = remember { KaggleKey(context) }
    val work = cloner.work(voice)
    var askedName by rememberSaveable { mutableStateOf<String?>(null) }  // the step the user is asked about
    val asked = askedName?.let { runCatching { Job.valueOf(it) }.getOrNull() }
    var tokenForName by rememberSaveable { mutableStateOf<String?>(null) }
    val tokenFor = tokenForName?.let { runCatching { Job.valueOf(it) }.getOrNull() }
    var tooFew by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var seen by remember { mutableStateOf(false) }
    val old = voice.kind == Kind.OLD
    val files: OldRecordings = viewModel(activity)
    val pieces = if (old) cloner.pieces(voice) else emptyList()
    val items = if (old) pieces.map { Dataset.Item(it.file, it.text) } else remember(voice, recorder.changes, recorder.choices) {
        recorder.sentences(voice.language).take(Quality.CLONE.sentences)
            .mapIndexed { i, text -> recorder.file(voice, i).let { Dataset.Item(it, text, recorder.chosen(it) == Recorder.Version.PROCESSED) } }.filter { it.file.exists() }
    }
    // Asks only while the page is seen; Kaggle works on without the app
    LifecycleResumeEffect(Unit) { seen = true; onPauseOrDispose { seen = false } }
    val steps = Job.entries.map { cloner.work(voice, it)?.step }
    LaunchedEffect(steps, seen, tries) {
        while (seen && Cloner.Step.WORKING in steps) {
            now = System.currentTimeMillis()
            key.get()?.let { token -> Job.entries.forEach { cloner.look(voice, token, it) } }
            delay(20_000)
        }
    }
    DisposableEffect(Unit) { onDispose { if (!activity.isChangingConfigurations) recorder.stop() } }

    val busy = work?.step in Cloner.BUSY
    val ask = { job: Job -> recorder.stop(); if (key.isSet) askedName = job.name else tokenForName = job.name }
    val cut = cloner.work(voice, Job.CUT)
    if (old) StepCard {
        Heading(R.string.cut)
        Status(cut, cloner.waiting(voice, Job.CUT), R.string.cut_about, R.string.clone_sending, R.string.cut_waiting, R.string.cut_working, R.string.cut_failed) { stringResource(R.string.cut_done) }
        if (cut?.step in Cloner.BUSY) LinearProgressIndicator(text.fillMaxWidth().clearAndSetSemantics {})
        if (cut?.step == Cloner.Step.WORKING) Waiting(cut, now, cloner.offline, key.isSet) { tries++ }
        if (cut?.step == Cloner.Step.DONE) Pieces(voice, remember(cut) { cloner.sentences(voice, Job.CUT) }, cloner, recorder)
        if (cut?.step !in Cloner.BUSY) {
            var none by remember { mutableStateOf(false) }
            val empty = remember(voice, files.changes) { files.list(voice).isEmpty() }
            if (none && empty) Text(stringResource(R.string.old_none), text.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            Next(cut, R.string.cut_start, R.string.cut_again) { if (empty) none = true else if (!files.adding) ask(Job.CUT) }
        }
    }
    if (!old || cut?.step == Cloner.Step.DONE || work != null) Column {
        StepCard {
            if (old) Heading(R.string.clone_heading)
            Text(
                describe(voice, work, cloner.waiting(voice)),
                text.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (work?.step == Cloner.Step.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (busy) LinearProgressIndicator(text.fillMaxWidth().clearAndSetSemantics {})
            if (work?.step == Cloner.Step.WORKING) Waiting(work, now, cloner.offline, key.isSet) { tries++ }
            val invented = voice.kind == Kind.DESCRIPTION
            if (work?.step == Cloner.Step.DONE) remember(work) { cloner.sentences(voice) }.let { if (invented) Choice(voice, it, cloner, recorder) else Sentences(it, recorder) }
            val few = if (old) pieces.sumOf { it.seconds } < Cloner.LEAST_SECONDS else !invented && items.size < Cloner.LEAST
            if (old && !few && pieces.sumOf { it.seconds } < 60.0) {
                Text(stringResource(R.string.pieces_short_warning), text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!busy) {
                if (tooFew && few) Text(if (old) stringResource(R.string.pieces_too_few, Cloner.LEAST_SECONDS) else stringResource(R.string.clone_too_few, Cloner.LEAST), text.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                val go = {
                    recorder.stop()
                    if (few) tooFew = true else if (!key.isSet) tokenForName = Job.CLONE.name else askedName = Job.CLONE.name
                }
                if (work == null) Button(go, wide) { Text(stringResource(if (invented) R.string.design_start else R.string.clone_start)) }
                else OutlinedButton(go, wide) { Text(stringResource(if (work.step != Cloner.Step.DONE) R.string.clone_retry else if (invented) R.string.design_again else R.string.clone_again)) }
            }
        }
        val speech = cloner.work(voice, Job.SPEECH)
        val training = cloner.work(voice, Job.TRAINING)
        val invented = voice.kind == Kind.DESCRIPTION
        val ready = work?.step == Cloner.Step.DONE && (!invented || cloner.chosen(voice) != null)
        if (ready || speech != null) StepCard {
            Heading(R.string.speech)
            if (voice.language in Cloner.UNREAD) Text(stringResource(R.string.speech_languages), text)
            else {
                Status(speech, cloner.waiting(voice, Job.SPEECH), R.string.speech_about, R.string.speech_sending, R.string.speech_waiting, R.string.speech_working, R.string.speech_failed) {
                    stringResource(R.string.speech_done, NumberFormat.getInstance().apply { maximumFractionDigits = 1 }.format(remember(speech) { cloner.hours(voice) }))
                }
                if (speech?.step in Cloner.BUSY) LinearProgressIndicator(text.fillMaxWidth().clearAndSetSemantics {})
                if (speech?.step == Cloner.Step.WORKING) Waiting(speech, now, cloner.offline, key.isSet) { tries++ }
                if (speech?.step == Cloner.Step.DONE) Sentences(remember(speech) { cloner.sentences(voice, Job.SPEECH) }, recorder)
                if (ready && speech?.step !in Cloner.BUSY) HoursChoice(voice, cloner)
                if (ready) Next(speech, R.string.speech_start, R.string.speech_again) { ask(Job.SPEECH) }
            }
        }
        if (speech?.step == Cloner.Step.DONE || training != null) StepCard {
            Heading(R.string.training)
            Status(training, cloner.waiting(voice, Job.TRAINING), R.string.training_about, R.string.speech_sending, R.string.training_waiting, R.string.training_working, R.string.training_failed) {
                stringResource(R.string.training_done)
            }
            if (training?.step in Cloner.BUSY) LinearProgressIndicator(text.fillMaxWidth().clearAndSetSemantics {})
            if (training?.step == Cloner.Step.WORKING) Waiting(training, now, cloner.offline, key.isSet) { tries++ }
            if (training?.step == Cloner.Step.DONE) {
                Sentences(remember(training) { cloner.sentences(voice, Job.TRAINING) }, recorder)
                SaveVoice(voice, cloner)
            }
            Tests(voice, cloner, recorder, training)
            if (speech?.step == Cloner.Step.DONE && training?.step !in Cloner.BUSY) StepsChoice(voice, cloner)
            if (speech?.step == Cloner.Step.DONE) Next(training, R.string.training_start, R.string.training_again) { ask(Job.TRAINING) }
        }
    }
    tokenFor?.let { job -> TokenDialog(false, { tokenForName = null }) { key.set(it); tokenForName = null; askedName = job.name.takeIf { key.isSet } } }
    val tokenNow = if (asked != null) key.get() else null
    val account = account(tokenNow)
    var quotaHint by remember(asked) { mutableStateOf<Kaggle.Hours?>(null) }
    LaunchedEffect(asked, tokenNow) {
        if (asked == Job.TRAINING && tokenNow != null) {
            quotaHint = Kaggle.hours(tokenNow) as? Kaggle.Hours
        } else {
            quotaHint = null
        }
    }
    asked?.let { job ->
        AlertDialog(
            onDismissRequest = { askedName = null },
            title = { Text(stringResource(when (job) { Job.CUT -> R.string.clone_question; Job.CLONE -> if (voice.kind == Kind.DESCRIPTION) R.string.design_question else if (old) R.string.pieces_question else R.string.clone_question; Job.SPEECH -> R.string.speech_question; Job.TRAINING -> R.string.training_question })) },
            text = {
                val hoursNote = quotaHint?.let { h ->
                    val nf = NumberFormat.getInstance().apply { maximumFractionDigits = 1; roundingMode = java.math.RoundingMode.DOWN }
                    "\n" + stringResource(R.string.training_hours_hint, nf.format(h.left), nf.format(h.total))
                }.orEmpty()
                Text((if (account != null) stringResource(R.string.signed_in, account) + "\n" else "") + when (job) {
                    Job.CUT -> files.list(voice).size.let { pluralStringResource(R.plurals.cut_question_about, it, it) } + if (cut?.step == Cloner.Step.DONE) " " + stringResource(R.string.cut_replaced) else ""
                    Job.CLONE -> if (old) pluralStringResource(R.plurals.pieces_question_about, items.size, items.size) else if (voice.kind != Kind.DESCRIPTION) stringResource(R.string.clone_question_about, items.size)
                        else stringResource(R.string.design_question_about) + if (work?.step == Cloner.Step.DONE) " " + stringResource(R.string.design_replaced) else ""
                    Job.SPEECH -> cloner.hoursWanted(voice).let { stringResource(R.string.speech_question_about, pluralStringResource(R.plurals.hours_of_speech, it, it), Amounts.speechMinutes(it)) }
                    Job.TRAINING -> cloner.stepsWanted(voice).let { stepsText(voice, cloner, it, if (voice.language in Cloner.BORROWED) R.string.training_question_borrowed else R.string.training_question_about) } + hoursNote
                })
            },
            confirmButton = {
                TextButton({
                    askedName = null
                    key.get()?.let { when (job) { Job.CUT -> cloner.startCut(voice, files.list(voice), it); Job.CLONE -> if (voice.kind == Kind.DESCRIPTION) cloner.startDesign(voice, recorder.sentences(voice.language), it) else cloner.start(voice, items, it, if (old) Cloner.testTexts(recorder.sentences(voice.language)) else emptyList()); Job.SPEECH -> cloner.startSpeech(voice, it); Job.TRAINING -> cloner.startTraining(voice, it) } }
                }) { Text(stringResource(if (job == Job.CUT || job == Job.CLONE && voice.kind != Kind.DESCRIPTION) R.string.clone_send else R.string.speech_go)) }
            },
            dismissButton = { TextButton({ askedName = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private val text = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
private val wide = text.fillMaxWidth().heightIn(min = 56.dp)

@Composable
private fun StepCard(content: @Composable () -> Unit) = OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Column(Modifier.padding(vertical = 12.dp)) { content() }
}

@Composable
private fun Heading(@StringRes title: Int) = Text(stringResource(title), text.semantics { heading() }, style = MaterialTheme.typography.titleLarge)

/** Where a later step is; TalkBack reads it when it changes. */
@Composable
private fun Status(work: Cloner.Work?, waiting: Boolean, @StringRes about: Int, @StringRes sending: Int, @StringRes queued: Int, @StringRes working: Int, @StringRes failed: Int, done: @Composable () -> String) = Text(
    when (work?.step) {
        null -> stringResource(about)
        Cloner.Step.PACKING, Cloner.Step.SENDING -> stringResource(sending)
        Cloner.Step.WORKING -> stringResource(if (waiting) queued else working)
        Cloner.Step.DONE -> done()
        Cloner.Step.FAILED -> failure(work, failed)
    },
    text.semantics { liveRegion = LiveRegionMode.Polite },
    color = if (work?.step == Cloner.Step.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
)

/** The button that starts a step, or does it again. */
@Composable
private fun Next(work: Cloner.Work?, @StringRes start: Int, @StringRes again: Int, onClick: () -> Unit) = when (work?.step) {
    null -> Button(onClick, wide) { Text(stringResource(start)) }
    Cloner.Step.DONE, Cloner.Step.FAILED -> OutlinedButton(onClick, wide) { Text(stringResource(if (work.step == Cloner.Step.DONE) again else R.string.clone_retry)) }
    else -> Unit
}

/** [text] with the steps and the hours they take, at least and at most. */
@Composable
private fun stepsText(voice: Voice, cloner: Cloner, steps: Int, @StringRes text: Int): String {
    val (least, most) = Amounts.training(voice.language, steps, cloner.hours(voice))
    val half = NumberFormat.getInstance().apply { maximumFractionDigits = 1 }
    fun round(hours: Double) = half.format((Math.round(hours * 2) / 2.0).coerceAtLeast(.5))
    return stringResource(text, NumberFormat.getInstance().format(steps), round(least), round(most))
}

@Composable
private fun HoursChoice(voice: Voice, cloner: Cloner) {
    val all = Amounts.hours(voice.language)
    if (all.size > 1) AmountChoice(R.string.hours_is, R.string.hours_title, R.string.hours_about, all, cloner.hoursWanted(voice), Amounts.usualHours(voice.language), { pluralStringResource(R.plurals.hours_of_speech, it, it) }) { cloner.setHours(voice, it) }
}

@Composable
private fun StepsChoice(voice: Voice, cloner: Cloner) =
    AmountChoice(R.string.steps_is, R.string.steps_title, R.string.steps_about, Amounts.steps(voice.language), cloner.stepsWanted(voice), Amounts.usualSteps(voice.language), { stepsText(voice, cloner, it, R.string.steps_option) }) { cloner.setSteps(voice, it) }

/** A button that says what is chosen, and opens a list to change it, like the one for the language. */
@Composable
private fun AmountChoice(@StringRes label: Int, @StringRes title: Int, @StringRes about: Int, all: List<Int>, chosen: Int, usual: Int, name: @Composable (Int) -> String, onChoose: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    OutlinedButton({ open = true }, wide) {
        Column(Modifier.fillMaxWidth()) {
            Text(stringResource(label))
            Text(name(chosen), style = MaterialTheme.typography.titleMedium)
        }
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(title), Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(stringResource(about), Modifier.padding(bottom = 8.dp))
                for (amount in all) ListItem(
                    headlineContent = { Text(if (amount == usual) stringResource(R.string.usual, name(amount)) else name(amount)) },
                    trailingContent = if (amount == chosen) ({ Icon(Icons.Default.Check, contentDescription = null) }) else null,
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.selectable(amount == chosen, role = Role.RadioButton) { onChoose(amount); open = false },
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton({ open = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** What the voice sounds like in the middle of its training, the newest first. */
@Composable
private fun Tests(voice: Voice, cloner: Cloner, recorder: Recorder, training: Cloner.Work?) {
    val tests = remember(voice, training, cloner.testsChanged) { cloner.tests(voice) }
    val running = training?.step == Cloner.Step.WORKING && !cloner.waiting(voice, Job.TRAINING)
    if (tests.isEmpty() && !running) return
    Text(stringResource(R.string.tests), text.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    val number = NumberFormat.getInstance()
    if (running) Text(tests.firstOrNull()?.let { stringResource(R.string.tests_newest, number.format(it.step)) } ?: stringResource(R.string.tests_none), text.semantics { liveRegion = LiveRegionMode.Polite })
    val kept = remember(voice, training, cloner.testsChanged) { cloner.keptSteps(voice) }
    if (kept.isNotEmpty()) Text(stringResource(R.string.kept_about), text)
    for ((step, those) in tests.groupBy { it.step }) key(step) {
        Sentences(those.mapIndexed { i, test -> Cloner.Sentence(stringResource(R.string.tests_play, number.format(step), i + 1, test.text), test.file) }, recorder)
        if (step in kept) SaveVoice(voice, cloner, step)
    }
}

/** Saves the trained voice as a zip file; Tiny Voca Fast calls an imported voice by the name of its file. With [step], the voice as it was after so many steps. */
@Composable
private fun SaveVoice(voice: Voice, cloner: Cloner, step: Int? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val said = cloner.savingMessage(voice, step)
    var loading by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { target ->
        if (target != null) cloner.saveVoice(voice, step, target)
    }
    val name = voice.name.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim()
    val go: () -> Unit = {
        cloner.clearSavingMessage(voice, step)
        if (step == null) save.launch("$name.zip")
        else if (!loading) scope.launch {
            loading = true
            cloner.setSavingMessage(voice, step, R.string.kept_loading)
            val err = try {
                val downloaded = cloner.trainedAt(voice, step, KaggleKey(context).get() ?: throw Kaggle.Failure(Kaggle.Problem.WRONG_TOKEN))
                cloner.setPendingExport(voice, step, downloaded)
                save.launch("$name $step.zip")
                null
            } catch (e: Kaggle.Failure) {
                when (e.problem) { Kaggle.Problem.WRONG_TOKEN -> R.string.kaggle_wrong_token; Kaggle.Problem.NO_CONNECTION -> R.string.kaggle_no_connection; else -> R.string.kept_failed }
            } finally {
                loading = false
            }
            cloner.setSavingMessage(voice, step, err)
        }
    }
    if (step == null) Button(go, wide) { Text(stringResource(R.string.training_save)) }
    else OutlinedButton(go, wide, enabled = !loading) {
        if (loading) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp).clearAndSetSemantics {}, strokeWidth = 2.dp)
        Text(stringResource(R.string.kept_save, NumberFormat.getInstance().format(step)))
    }
    if (said != null) Text(stringResource(said), text.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun Waiting(work: Cloner.Work, now: Long, offline: Boolean, token: Boolean, onRefresh: () -> Unit) {
    val minutes = ((now - work.started) / 60_000).toInt().coerceAtLeast(0)
    Text(if (offline) stringResource(R.string.kaggle_no_connection) else if (!token) stringResource(R.string.token_first) else pluralStringResource(R.plurals.clone_since, minutes, minutes), text)
    OutlinedButton(onRefresh, wide) { Text(stringResource(R.string.refresh)) }
}

/** Sentences to listen to, each one a button. */
@Composable
private fun Sentences(sentences: List<Cloner.Sentence>, recorder: Recorder) {
    var heard by remember { mutableStateOf<File?>(null) }
    val playingState = stringResource(R.string.playing)
    for (sentence in sentences) {
        val playing = heard == sentence.file && recorder.state == Recorder.State.PLAYING
        FilledTonalButton(
            { if (playing) recorder.stop() else { heard = sentence.file; recorder.play(sentence.file, Recorder.Version.ORIGINAL) } },
            wide.semantics { if (playing) stateDescription = playingState },
        ) {
            Icon(if (playing) painterResource(R.drawable.ic_stop) else rememberVectorPainter(Icons.Default.PlayArrow), contentDescription = null, Modifier.padding(end = 8.dp))
            Text(sentence.text, Modifier.weight(1f))
        }
    }
    if (recorder.failed) Text(stringResource(R.string.play_failed), text, color = MaterialTheme.colorScheme.error)
}

/** The voices made from a description: each can be heard and chosen. */
@Composable
private fun Choice(voice: Voice, voices: List<Cloner.Sentence>, cloner: Cloner, recorder: Recorder) {
    var heard by remember { mutableStateOf<File?>(null) }
    val chosen = cloner.chosen(voice)
    val playingState = stringResource(R.string.playing)
    voices.firstOrNull()?.let { Text(stringResource(R.string.design_text, it.text), text) }
    Column(Modifier.selectableGroup()) {
        voices.forEachIndexed { i, sentence ->
            val name = stringResource(R.string.design_voice, i + 1)
            val playing = heard == sentence.file && recorder.state == Recorder.State.PLAYING
            Row(text.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                FilledTonalButton(
                    { if (playing) recorder.stop() else { heard = sentence.file; recorder.play(sentence.file, Recorder.Version.ORIGINAL) } },
                    Modifier.weight(1f).heightIn(min = 56.dp).semantics { if (playing) stateDescription = playingState },
                ) {
                    Icon(if (playing) painterResource(R.drawable.ic_stop) else rememberVectorPainter(Icons.Default.PlayArrow), contentDescription = null, Modifier.padding(end = 8.dp))
                    Text(name)
                }
                val choose = stringResource(R.string.design_choose, i + 1)
                Row(
                    Modifier.selectable(chosen == sentence.file.name, role = Role.RadioButton) { cloner.choose(voice, sentence) }.heightIn(min = 56.dp).padding(horizontal = 8.dp).semantics { contentDescription = choose },
                    verticalAlignment = Alignment.CenterVertically,
                ) { RadioButton(chosen == sentence.file.name, onClick = null) }
            }
        }
    }
    if (recorder.failed) Text(stringResource(R.string.play_failed), text, color = MaterialTheme.colorScheme.error)
    val number = voices.indexOfFirst { it.file.name == chosen } + 1
    Text(if (number > 0) stringResource(R.string.design_chosen, number) else stringResource(R.string.design_none), text.semantics { liveRegion = LiveRegionMode.Polite })
}

/** Where a voice's work on Kaggle is. */
@Composable
private fun describe(voice: Voice, work: Cloner.Work?, waiting: Boolean): String = if (voice.kind == Kind.DESCRIPTION) when (work?.step) {
    null -> stringResource(R.string.design_about)
    Cloner.Step.PACKING, Cloner.Step.SENDING -> stringResource(R.string.speech_sending)
    Cloner.Step.WORKING -> stringResource(if (waiting) R.string.design_waiting else R.string.design_working)
    Cloner.Step.DONE -> stringResource(R.string.design_done)
    Cloner.Step.FAILED -> failure(work, R.string.design_failed)
} else when (work?.step) {
    null -> stringResource(if (voice.kind == Kind.OLD) R.string.pieces_clone_about else R.string.clone_about)
    Cloner.Step.PACKING, Cloner.Step.SENDING -> stringResource(R.string.clone_sending)
    Cloner.Step.WORKING -> stringResource(if (waiting) R.string.clone_waiting else R.string.clone_working)
    Cloner.Step.DONE -> stringResource(if (voice.kind == Kind.OLD) R.string.pieces_clone_done else R.string.clone_done)
    Cloner.Step.FAILED -> failure(work, R.string.clone_failed)
}

@Composable
private fun failure(work: Cloner.Work, @StringRes other: Int) = stringResource(
    when (work.problem) {
        Kaggle.Problem.WRONG_TOKEN -> R.string.kaggle_wrong_token
        Kaggle.Problem.NO_CONNECTION -> R.string.kaggle_no_connection
        else -> other
    },
) + work.said?.let { "\n" + stringResource(R.string.kaggle_said, it) }.orEmpty()
