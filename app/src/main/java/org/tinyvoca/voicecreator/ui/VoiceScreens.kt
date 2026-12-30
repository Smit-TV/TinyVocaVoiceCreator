package org.tinyvoca.voicecreator.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.tinyvoca.voicecreator.Kind
import org.tinyvoca.voicecreator.Language
import org.tinyvoca.voicecreator.OldRecordings
import org.tinyvoca.voicecreator.Quality
import org.tinyvoca.voicecreator.R
import org.tinyvoca.voicecreator.Recorder
import org.tinyvoca.voicecreator.Voice
import org.tinyvoca.voicecreator.matches

private val wide = Modifier.fillMaxWidth().heightIn(min = 56.dp)

/** The list of voices, or the button to create the first one. A long press on a voice offers to edit or delete it. */
@Composable
internal fun VoicesScreen(voices: List<Voice>, recorder: Recorder, bar: @Composable () -> Unit, onCreate: () -> Unit, onEdit: (Voice) -> Unit, onDelete: (Voice) -> Unit, onOpen: (Voice) -> Unit) {
    var pressed by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    Screen(stringResource(R.string.app_name), bottomBar = bar) { modifier ->
        // In the middle of the screen, where a thumb reaches it
        if (voices.isEmpty()) Column(
            modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.no_voices))
            Button(onCreate, wide) { Text(stringResource(R.string.create_voice)) }
        } else LazyColumn(modifier) {
            items(voices, key = { it.id }) { voice ->
                ListItem(
                    headlineContent = { Text(voice.name) },
                    supportingContent = { Text(stringResource(R.string.voice_summary, stringResource(voice.kind.short), stringResource(voice.language.title), progress(voice, recorder))) },
                    modifier = Modifier.combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.edit_or_delete), onLongClick = { pressed = voice.id }) { onOpen(voice) },
                )
            }
        }
    }
    voices.firstOrNull { it.id == pressed }?.let { voice ->
        val item = ListItemDefaults.colors(containerColor = Color.Transparent)
        AlertDialog(
            onDismissRequest = { pressed = null },
            title = { Text(voice.name, Modifier.semantics { heading() }) },
            text = {
                Column {
                    ListItem(headlineContent = { Text(stringResource(R.string.edit)) }, colors = item, modifier = Modifier.clickable(role = Role.Button) { pressed = null; onEdit(voice) })
                    ListItem(headlineContent = { Text(stringResource(R.string.delete)) }, colors = item, modifier = Modifier.clickable(role = Role.Button) { pressed = null; deleting = voice.id })
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ pressed = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    voices.firstOrNull { it.id == deleting }?.let { voice -> DeleteDialog(voice, { deleting = null }) { deleting = null; onDelete(voice) } }
}

@Composable
private fun DeleteDialog(voice: Voice, onDismiss: () -> Unit, onDelete: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.delete_question, voice.name)) },
    text = { Text(stringResource(R.string.delete_about)) },
    confirmButton = { TextButton(onDelete) { Text(stringResource(R.string.delete)) } },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)

internal fun recorded(voice: Voice, recorder: Recorder) = recorder.file(voice, 0).parentFile!!.list()?.count { it.endsWith(".wav") } ?: 0

@Composable
private fun progress(voice: Voice, recorder: Recorder): String {
    val done = remember(voice, recorder.changes) { recorded(voice, recorder) }
    return when (voice.kind) {
        Kind.CLONE -> stringResource(R.string.voice_recorded_of, done, Quality.CLONE.sentences)
        Kind.RECORDINGS -> pluralStringResource(R.plurals.voice_recorded, done, done)
        Kind.DESCRIPTION -> stringResource(R.string.voice_described)
        Kind.OLD -> {
            val old: OldRecordings = viewModel(LocalActivity.current as ComponentActivity)
            val files = remember(voice, old.changes) { old.list(voice).size }
            pluralStringResource(R.plurals.old_files, files, files)
        }
    }
}

/** The ways to create a voice: a menu at the bottom, over the full width of a phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KindMenu(onDismiss: () -> Unit, onKind: (Kind) -> Unit) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    dragHandle = null,  // one stop less for a screen reader; there is a Cancel button
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
        Text(stringResource(R.string.choose_kind), Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        for (kind in Kind.offered) ListItem(
            headlineContent = { Text(stringResource(kind.title)) },
            supportingContent = { Text(stringResource(kind.about)) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable(role = Role.Button) { onKind(kind) },
        )
        TextButton(onDismiss, Modifier.padding(horizontal = 16.dp).then(wide)) { Text(stringResource(R.string.cancel)) }
    }
}

/** All languages with a search. Choosing one closes it. */
@Composable
private fun LanguageDialog(chosen: Language, onDismiss: () -> Unit, onLanguage: (Language) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val field = remember { FocusRequester() }
    val found = Language.entries.map { it to stringResource(it.title) }.filter { (language, name) -> matches(search, name, language.otherNames) }.sortedBy { it.second }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.voice_language), Modifier.semantics { heading() }) },
        text = {
            Column {
                TextField(
                    search, { search = it }, Modifier.fillMaxWidth().focusRequester(field),
                    label = { Text(stringResource(R.string.search_languages)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (search.isNotEmpty()) IconButton({ search = ""; field.requestFocus() }) { Icon(Icons.Default.Clear, stringResource(R.string.clear_search)) }
                    },
                    singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
                Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    if (found.isEmpty()) Text(stringResource(R.string.nothing_found), Modifier.padding(16.dp))
                }
                LazyColumn(Modifier.weight(1f, fill = false).selectableGroup()) {
                    items(found, key = { it.first.tag }) { (language, name) ->
                        ListItem(
                            headlineContent = { Text(name) },
                            trailingContent = if (language == chosen) ({ Icon(Icons.Default.Check, contentDescription = null) }) else null,
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.selectable(language == chosen, role = Role.Button) { onLanguage(language) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Name, language and what else the [kind] needs; with [voice], its present values to be changed. The language is [fixed] once sentences in it are recorded. */
@Composable
internal fun NewVoiceScreen(kind: Kind, voice: Voice?, fixed: Boolean, onBack: () -> Unit, onDone: (String, Language, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(voice?.name.orEmpty()) }
    var language by rememberSaveable { mutableStateOf(voice?.language ?: Language.ofPhone()) }
    var description by rememberSaveable { mutableStateOf(voice?.description.orEmpty()) }
    var allowed by rememberSaveable { mutableStateOf(voice != null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var missing by remember { mutableStateOf<Int?>(null) }
    if (choosing) LanguageDialog(language, { choosing = false }) { language = it; choosing = false }
    Screen(if (voice == null) stringResource(kind.title) else stringResource(R.string.edit_voice, voice.name), onBack) { modifier ->
        Column(modifier.imePadding().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(
                name, { name = it; missing = null }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.voice_name)) },
                singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
            if (fixed) Text(stringResource(R.string.language_is) + " " + stringResource(language.title) + "\n" + stringResource(R.string.language_fixed))
            else OutlinedButton({ choosing = true }, wide) {
                Column(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.language_is))
                    Text(stringResource(language.title), style = MaterialTheme.typography.titleMedium)
                }
            }
            if (kind == Kind.DESCRIPTION) OutlinedTextField(
                description, { description = it; missing = null }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.voice_description)) },
                supportingText = { Text(stringResource(R.string.voice_description_example)) },
                minLines = 3, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            if (kind in listOf(Kind.CLONE, Kind.OLD) && voice == null) Row(
                Modifier.fillMaxWidth().toggleable(allowed, role = Role.Checkbox) { allowed = it; missing = null }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(allowed, onCheckedChange = null)
                Text(stringResource(R.string.consent), Modifier.padding(start = 12.dp))
            }
            // The button always works and says what is missing: a grey one would not tell a screen reader user why
            Text(missing?.let { stringResource(it) }.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            Button({
                missing = when {
                    name.isBlank() -> R.string.missing_name
                    kind == Kind.DESCRIPTION && description.isBlank() -> R.string.missing_description
                    kind in listOf(Kind.CLONE, Kind.OLD) && !allowed -> R.string.missing_consent
                    else -> null
                }
                if (missing == null) onDone(name.trim(), language, description.trim())
            }, wide) { Text(stringResource(if (kind == Kind.DESCRIPTION || voice != null) R.string.save else R.string.continue_button)) }
        }
    }
}

/** One voice: how far it is, and what to do next. */
@Composable
internal fun VoiceScreen(voice: Voice, onBack: () -> Unit, onQuality: (Quality) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val recorder: Recorder = viewModel(LocalActivity.current as ComponentActivity)
    var deleting by rememberSaveable { mutableStateOf(false) }
    Screen(voice.name, onBack, actions = { MoreOptions { deleting = true } }) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            val text = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            if (voice.kind == Kind.CLONE || voice.kind == Kind.RECORDINGS) {
                Heading(stringResource(R.string.how_to_read))
                Text(stringResource(R.string.instructions_intro), text)
                stringArrayResource(R.array.instructions).forEachIndexed { i, line -> Text("${i + 1}. $line", text) }
            }
            Text(stringResource(R.string.voice_summary, stringResource(voice.kind.short), stringResource(voice.language.title), progress(voice, recorder)), text)
            when (voice.kind) {
                Kind.DESCRIPTION -> {
                    Heading(stringResource(R.string.voice_description))
                    Text(voice.description, text)
                    Button(onEdit, text.then(wide)) { Text(stringResource(R.string.edit_description)) }
                }
                Kind.CLONE -> {
                    val started = remember(recorder.changes) { recorded(voice, recorder) > 0 }
                    Button({ onQuality(Quality.CLONE) }, text.then(wide)) { Text(stringResource(if (started) R.string.continue_recording else R.string.start_recording)) }
                }
                Kind.OLD -> OldFiles(voice, recorder)
                Kind.RECORDINGS -> {
                    Heading(stringResource(R.string.choose_quality))
                    Text(stringResource(R.string.quality_about), text)
                    for (quality in Quality.entries - Quality.CLONE) ListItem(
                        headlineContent = { Text(stringResource(quality.title)) },
                        supportingContent = { Text(stringResource(if (quality == Quality.TEST) R.string.quality_test_amount else R.string.quality_amount, quality.sentences, quality.minutes)) },
                        modifier = Modifier.clickable(role = Role.Button) { onQuality(quality) },
                    )
                }
            }
            if (voice.kind != Kind.RECORDINGS) CloneSection(voice, recorder)
            else Text(stringResource(R.string.not_built), text)
        }
    }
    if (deleting) DeleteDialog(voice, { deleting = false }, onDelete)
}

@Composable
private fun MoreOptions(onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more_options)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.delete_voice)) }, onClick = { open = false; onDelete() })
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
