package org.tinyvoca.voicecreator

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Saves the recordings where the user wants them. Outlives a rotation. */
class Exporter(app: Application) : AndroidViewModel(app) {
    enum class State { IDLE, SAVING, SAVED, FAILED }

    var state by mutableStateOf(State.IDLE); private set
    var saved by mutableIntStateOf(0); private set

    fun save(target: Uri, items: List<Dataset.Item>, info: Map<String, String>) {
        if (state == State.SAVING) return
        state = State.SAVING
        saved = 0
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val ok = withContext(Dispatchers.IO) {
                runCatching { Dataset.write(resolver.openOutputStream(target, "wt")!!, items, info) { saved = it } }
                    .onFailure { Logs.add("saving failed", it); runCatching { DocumentsContract.deleteDocument(resolver, target) } }.isSuccess  // no half a file
            }
            state = if (ok) State.SAVED else State.FAILED
        }
    }

    fun reset() { if (state != State.SAVING) state = State.IDLE }
}
