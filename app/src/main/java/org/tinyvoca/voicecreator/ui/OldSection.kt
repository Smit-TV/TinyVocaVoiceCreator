package org.tinyvoca.voicecreator.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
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
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import kotlin.math.roundToInt
import org.tinyvoca.voicecreator.Cloner
import org.tinyvoca.voicecreator.Job
import org.tinyvoca.voicecreator.OldRecordings
import org.tinyvoca.voicecreator.R
import org.tinyvoca.voicecreator.Recorder
import org.tinyvoca.voicecreator.Voice

private val text = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
private val wide = text.fillMaxWidth().heightIn(min = 56.dp)

/** The user's files for a voice from old recordings: chosen, heard and taken away again. */
@Composable
internal fun OldFiles(voice: Voice, recorder: Recorder) {
    val activity = LocalActivity.current as ComponentActivity
    val old: OldRecordings = viewModel(activity)
    val cloner: Cloner = viewModel(activity)
    val files = remember(voice, old.changes) { old.list(voice) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { old.add(voice, it) }
    var heard by remember { mutableStateOf<File?>(null) }
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Text(stringResource(R.string.old_title), text.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(stringResource(R.string.old_intro), text)
                stringArrayResource(R.array.old_tips).forEachIndexed { i, tip -> Text("${i + 1}. $tip", text, style = MaterialTheme.typography.bodyMedium) }
                Text(stringResource(R.string.old_video), text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for (item in files) Row(text.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Play(item.file, stringResource(R.string.old_file, item.name, item.seconds / 60, item.seconds % 60), heard, recorder) { heard = item.file }
                // While they are being sent, the files have to stay
                if (!old.adding && cloner.work(voice, Job.CUT)?.step !in listOf(Cloner.Step.PACKING, Cloner.Step.SENDING))
                    IconButton({ recorder.stop(); old.remove(voice, item) }) { Icon(Icons.Default.Delete, stringResource(R.string.old_remove, item.name)) }
            }
            if (recorder.failed && files.any { it.file == heard }) Text(stringResource(R.string.play_failed), text, color = MaterialTheme.colorScheme.error)
            if (old.adding) LinearProgressIndicator(text.fillMaxWidth().clearAndSetSemantics {})
            val total = files.sumOf { it.seconds }
            val summary = if (old.adding) stringResource(R.string.old_adding)
                else if (files.isEmpty()) "" else stringResource(R.string.old_total, pluralStringResource(R.plurals.old_files, files.size, files.size), total / 60, total % 60)
            if (summary.isNotEmpty()) Text(summary, text.semantics { liveRegion = LiveRegionMode.Polite })
            val refused = old.refused.map { stringResource(R.string.old_refused, it.names.joinToString(), stringResource(it.why)) }
            if (refused.isNotEmpty()) Text(refused.joinToString("\n"), text.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            val open = { recorder.stop(); choose.launch(arrayOf("audio/*", "video/*", "application/ogg")) }
            if (files.isEmpty()) Button(open, wide, enabled = !old.adding) { Text(stringResource(R.string.old_choose)) }
            else OutlinedButton(open, wide, enabled = !old.adding) { Text(stringResource(R.string.old_more)) }
        }
    }
}

/** The pieces Kaggle has cut from the files: each can be heard, and left out. */
@Composable
internal fun Pieces(voice: Voice, pieces: List<Cloner.Sentence>, cloner: Cloner, recorder: Recorder) {
    var heard by remember { mutableStateOf<File?>(null) }
    pieces.forEachIndexed { i, piece ->
        Row(text.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Play(piece.file, stringResource(R.string.piece, i + 1, piece.seconds.roundToInt(), stringResource(clearness(piece.noise)), piece.text), heard, recorder) { heard = piece.file }
            val use = stringResource(R.string.piece_use, i + 1)
            val used = cloner.used(voice, piece)
            Row(
                Modifier.toggleable(used, role = Role.Checkbox) { cloner.use(voice, piece, it) }.heightIn(min = 56.dp).padding(horizontal = 8.dp).semantics { contentDescription = use },
                verticalAlignment = Alignment.CenterVertically,
            ) { Checkbox(used, onCheckedChange = null) }
        }
    }
    if (recorder.failed && pieces.any { it.file == heard }) Text(stringResource(R.string.play_failed), text, color = MaterialTheme.colorScheme.error)
    val used = pieces.filter { cloner.used(voice, it) }
    Text(stringResource(R.string.pieces_used, used.size, pieces.size, used.sumOf { it.seconds }.roundToInt()), text.semantics { liveRegion = LiveRegionMode.Polite })
}

@StringRes
private fun clearness(noise: Int) = when (noise) { 0 -> R.string.piece_clear; 1 -> R.string.piece_some_noise; else -> R.string.piece_noisy }

/** A button that plays a file, or stops it. */
@Composable
private fun RowScope.Play(file: File, name: String, heard: File?, recorder: Recorder, onPlay: () -> Unit) {
    val playing = heard == file && recorder.state == Recorder.State.PLAYING
    val playingState = stringResource(R.string.playing)
    FilledTonalButton(
        { if (playing) recorder.stop() else { onPlay(); recorder.play(file, Recorder.Version.ORIGINAL) } },
        Modifier.weight(1f).heightIn(min = 56.dp).semantics { if (playing) stateDescription = playingState },
    ) {
        Icon(if (playing) painterResource(R.drawable.ic_stop) else rememberVectorPainter(Icons.Default.PlayArrow), contentDescription = null, Modifier.padding(end = 8.dp))
        Text(name, Modifier.weight(1f))
    }
}
