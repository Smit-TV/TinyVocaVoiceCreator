package org.tinyvoca.voicecreator.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.tinyvoca.voicecreator.Cloner
import org.tinyvoca.voicecreator.Job
import org.tinyvoca.voicecreator.Kaggle
import org.tinyvoca.voicecreator.KaggleKey
import org.tinyvoca.voicecreator.R
import org.tinyvoca.voicecreator.Kind
import org.tinyvoca.voicecreator.Voice

/** The name of the account a token belongs to; null while it is not known. */
@Composable
internal fun account(token: String?, tries: Int = 0): String? {
    var name by remember(token) { mutableStateOf<String?>(null) }
    LaunchedEffect(token, tries) {
        if (token != null && name == null) name = try { Kaggle.user(token) } catch (_: Kaggle.Failure) { null }
    }
    return name
}

/** How many hours are left, or the way to add a token. */
@Composable
internal fun KaggleScreen(voices: List<Voice>, cloner: Cloner, bar: @Composable () -> Unit, onLogs: (Voice, Job) -> Unit) {
    val context = LocalContext.current
    val key = remember { KaggleKey(context) }
    var token by remember { mutableStateOf(key.get()) }
    var asking by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<Kaggle.Answer?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(token, tries) {
        answer = null
        token?.let { answer = Kaggle.hours(it) }
    }
    val account = account(token, tries)
    val sent = voices.flatMap { voice -> Job.entries.mapNotNull { job -> cloner.work(voice, job)?.let { Triple(voice, job, it) } } }
    var seen by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { seen = true; onPauseOrDispose { seen = false } }
    LaunchedEffect(token, tries, seen) {
        while (seen) {
            token?.let { token ->
                // look() itself leaves out what is not running; what is sent can change while this goes on
                for (voice in voices) for (job in Job.entries) cloner.look(voice, token, job)
            }
            delay(20_000)
        }
    }
    Screen(stringResource(R.string.kaggle), bottomBar = bar) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            val wide = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
                        if (account != null) Text(stringResource(R.string.signed_in, account), style = MaterialTheme.typography.titleMedium)
                        Text(if (token == null) stringResource(R.string.token_first) else describe(answer), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    if (token != null && answer == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().clearAndSetSemantics {})
                    } else if (answer is Kaggle.Hours) {
                        val h = answer as Kaggle.Hours
                        val fraction = if (h.total > 0.0) (h.left / h.total).toFloat().coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth().clearAndSetSemantics {})
                    }
                    if (token == null) Button({ asking = true }, wide) { Text(stringResource(R.string.add_token)) }
                    else OutlinedButton({ tries++ }, wide) { Text(stringResource(R.string.refresh)) }
                }
            }
            Text(stringResource(R.string.kaggle_status), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (sent.isEmpty()) Text(stringResource(R.string.kaggle_nothing_sent), color = MaterialTheme.colorScheme.onSurfaceVariant)
            for ((voice, job, work) in sent) {
                val name = name(voice, job)
                val busy = work.step in Cloner.BUSY
                val statusText = stringResource(
                    when (work.step) {
                        Cloner.Step.PACKING, Cloner.Step.SENDING -> R.string.status_sending
                        Cloner.Step.WORKING -> if (cloner.waiting(voice, job)) R.string.status_waiting else R.string.status_working
                        Cloner.Step.DONE -> when (job) { Job.CLONE -> if (voice.kind == Kind.DESCRIPTION) R.string.status_design_done else R.string.status_done; Job.CUT -> R.string.status_cut_done; Job.SPEECH -> R.string.status_speech_done; Job.TRAINING -> R.string.status_training_done }
                        Cloner.Step.FAILED -> R.string.status_failed
                    },
                )
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                statusText,
                                color = when (work.step) {
                                    Cloner.Step.FAILED -> MaterialTheme.colorScheme.error
                                    Cloner.Step.DONE -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().clearAndSetSemantics {})
                        if (work.slug.isNotEmpty() && token != null) OutlinedButton({ onLogs(voice, job) }, wide) { Text(stringResource(R.string.kaggle_logs_of, name)) }
                    }
                }
            }
        }
    }
    if (asking) TokenDialog(false, { asking = false }) { key.set(it); token = key.get(); asking = false }
}

@Composable
private fun describe(answer: Kaggle.Answer?): String = when (answer) {
    null -> stringResource(R.string.kaggle_loading)
    is Kaggle.Hours -> {
        val number = remember { NumberFormat.getInstance().apply { maximumFractionDigits = 1; roundingMode = java.math.RoundingMode.DOWN } }
        val left = stringResource(R.string.hours_left, number.format(answer.left), number.format(answer.total))
        answer.renews?.let { left + "\n" + stringResource(R.string.hours_renew, DateTimeFormatter.ofLocalizedDateTime(FormatStyle.LONG, FormatStyle.SHORT).format(it.atZone(ZoneId.systemDefault()))) } ?: left
    }
    Kaggle.Problem.WRONG_TOKEN -> stringResource(R.string.kaggle_wrong_token)
    Kaggle.Problem.NO_CONNECTION -> stringResource(R.string.kaggle_no_connection)
    Kaggle.Problem.FAILED -> stringResource(R.string.kaggle_failed)
}

@Composable
private fun name(voice: Voice, job: Job) = when (job) {
    Job.CUT -> stringResource(R.string.cut_of, voice.name)
    Job.CLONE -> voice.name
    Job.SPEECH -> stringResource(R.string.speech_of, voice.name)
    Job.TRAINING -> stringResource(R.string.training_of, voice.name)
}

/** What Kaggle's script has written for a voice, the newest line first: nobody has to go through all of it to hear how far it is. */
@Composable
internal fun LogScreen(voice: Voice, job: Job, cloner: Cloner, onBack: () -> Unit) {
    val context = LocalContext.current
    var lines by remember { mutableStateOf<List<Kaggle.Line>?>(null) }
    var problem by remember { mutableStateOf<Kaggle.Problem?>(null) }
    var all by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(tries) {
        val token = KaggleKey(context).get()
        val work = cloner.work(voice, job)
        problem = null
        lines = null
        copied = false
        if (token == null || work == null) { problem = Kaggle.Problem.WRONG_TOKEN; return@LaunchedEffect }
        cloner.look(voice, token, job)
        try {
            // Before the script starts there is no log
            if (cloner.offline) problem = Kaggle.Problem.NO_CONNECTION
            else lines = if (work.step == Cloner.Step.WORKING && cloner.waiting(voice, job)) emptyList() else cloner.log(work, token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Kaggle.Failure) {
            problem = e.problem
        }
    }
    val shown = lines?.filter { all || !it.warning }?.asReversed()
    Screen(stringResource(R.string.kaggle_logs_of, name(voice, job)), onBack) { modifier ->
        Column(modifier) {
            val side = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            Text(
                when {
                    problem != null -> describe(problem)
                    shown == null -> stringResource(R.string.kaggle_loading)
                    shown.isEmpty() -> stringResource(R.string.log_empty)
                    else -> stringResource(R.string.log_newest)
                },
                side.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (problem == null && shown == null) LinearProgressIndicator(side.clearAndSetSemantics {})
            OutlinedButton({ tries++ }, side.heightIn(min = 56.dp)) { Text(stringResource(R.string.refresh)) }
            val currentWork = cloner.work(voice, job)
            if (currentWork != null && currentWork.user.isNotEmpty() && currentWork.slug.isNotEmpty()) {
                OutlinedButton({ openExternal(context, "https://www.kaggle.com/code/${currentWork.user}/${currentWork.slug}") }, side.heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.open_kaggle_script))
                }
            }
            // All lines from the first to the last, whatever is shown: that is what a developer needs
            val whole = lines?.takeIf { it.isNotEmpty() }?.joinToString("\n") { "%d:%02d %s".format(java.util.Locale.ROOT, it.seconds / 60, it.seconds % 60, it.text) }
            if (whole != null) {
                Surface(side, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Text(stringResource(R.string.kaggle_log_privacy), Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
                Row(side, Arrangement.spacedBy(8.dp)) {
                    val half = Modifier.weight(1f).heightIn(min = 56.dp)
                    OutlinedButton({ copied = copyText(context, whole) }, half) { Text(stringResource(R.string.copy_logs)) }
                    OutlinedButton({ shareText(context, "kaggle-log.txt", whole) }, half) { Text(stringResource(R.string.share_kaggle_logs)) }
                }
                Text(if (copied) stringResource(R.string.logs_copied) else "", Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
            Row(Modifier.toggleable(all, role = Role.Switch) { all = it }.then(side).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.log_all), Modifier.weight(1f))
                Switch(all, onCheckedChange = null)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(shown.orEmpty()) { Text(stringResource(R.string.log_line, it.seconds / 60, it.seconds % 60, it.text.take(1000)), side) }
            }
        }
    }
}
