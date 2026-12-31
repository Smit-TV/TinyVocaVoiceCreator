package org.tinyvoca.voicecreator.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File
import org.tinyvoca.voicecreator.Kaggle
import org.tinyvoca.voicecreator.KaggleKey
import org.tinyvoca.voicecreator.Logs
import org.tinyvoca.voicecreator.R

@Composable
internal fun SettingsScreen(bar: @Composable () -> Unit, onAbout: () -> Unit) {
    val context = LocalContext.current
    val key = remember { KaggleKey(context) }
    var token by remember { mutableStateOf(key.get()) }
    val saved = token != null
    val account = account(token)
    var asking by remember { mutableStateOf(false) }
    var exported by remember { mutableStateOf<Boolean?>(null) }
    var copied by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { target ->
        if (target != null) exported = runCatching { context.contentResolver.openOutputStream(target, "wt")!!.use { it.write(Logs.text().toByteArray()) } }.isSuccess
    }
    Screen(stringResource(R.string.settings), bottomBar = bar) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SectionTitle(R.string.section_kaggle)
            Item(R.string.token, stringResource(R.string.token_about) + "\n" + if (account != null) stringResource(R.string.signed_in, account) else stringResource(if (saved) R.string.token_set else R.string.token_not_set)) { asking = true }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(R.string.section_logs)
            Item(R.string.export_logs, stringResource(R.string.export_logs_about)) { exported = null; export.launch(LOG_NAME) }
            val exportStatus = exported?.let { stringResource(if (it) R.string.logs_saved else R.string.logs_failed) }.orEmpty()
            if (exportStatus.isNotEmpty()) Text(
                exportStatus,
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = if (exported == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Item(R.string.copy_logs, stringResource(R.string.copy_logs_about)) { copied = copyText(context, Logs.text()) }
            if (copied) Text(
                stringResource(R.string.logs_copied),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.primary,
            )
            Item(R.string.share_logs, stringResource(R.string.share_logs_about)) { shareText(context, LOG_NAME, Logs.text()) }
            Item(R.string.clear_logs, stringResource(R.string.clear_logs_about)) { Logs.clear(); cleared = true; copied = false; exported = null }
            if (cleared) Text(
                stringResource(R.string.logs_cleared),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.primary,
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle(R.string.section_info)
            Item(R.string.telegram, null) { open(context, TELEGRAM) }
            Item(R.string.github, null) { open(context, GITHUB) }
            Item(R.string.about, null, onAbout)
        }
    }
    if (asking) TokenDialog(saved, onDismiss = { asking = false }) { key.set(it); token = key.get(); asking = false }
}

private const val LOG_NAME = "voice-creator-log.txt"
private const val TELEGRAM = "https://t.me/smit_tv_official"
private const val GITHUB = "https://github.com/Smit-TV/TinyVocaVoiceCreator"

@Composable
private fun SectionTitle(@StringRes title: Int) = Text(
    stringResource(title),
    Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun Item(@StringRes name: Int, about: String?, onClick: () -> Unit) = ListItem(
    headlineContent = { Text(stringResource(name)) },
    supportingContent = about?.let { { Text(it) } },
    modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
)

internal fun openExternal(context: Context, page: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, page.toUri())) }.onFailure { Logs.add("no app for a page", it) }
}

private fun open(context: Context, page: String) = openExternal(context, page)

/** The clipboard takes no more than about a megabyte: of a longer text the end, which tells what went wrong. */
internal fun copyText(context: Context, text: String): Boolean = runCatching {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", text.takeLast(200_000)))
}.onFailure { Logs.add("copying failed", it) }.isSuccess

/** The user chooses the app and the person; nothing is sent by itself. */
internal fun shareText(context: Context, name: String, text: String) {
    runCatching {
        val file = File(context.cacheDir, "share/$name").apply { parentFile!!.mkdirs(); writeText(text) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null))
    }.onFailure { Logs.add("sharing failed", it) }
}

/** Asks for the token. The saved one is never shown: only replaced or removed. */
@Composable
internal fun TokenDialog(saved: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.token)) },
        text = {
            Column {
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.token)) },
                    singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                )
                val trimmed = text.trim()
                if (trimmed.isNotEmpty() && !trimmed.startsWith("KGAT_")) Text(
                    stringResource(R.string.token_format_warning),
                    Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                )
                Row(Modifier.fillMaxWidth().toggleable(show, role = Role.Checkbox) { show = it }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(show, onCheckedChange = null)
                    Text(stringResource(R.string.show_token), Modifier.padding(start = 12.dp))
                }
                TextButton({ open(context, Kaggle.TOKEN_PAGE) }) { Text(stringResource(R.string.get_token)) }
            }
        },
        confirmButton = { TextButton({ onSave(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            if (saved) TextButton({ onSave("") }) { Text(stringResource(R.string.remove)) }
            TextButton(onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
