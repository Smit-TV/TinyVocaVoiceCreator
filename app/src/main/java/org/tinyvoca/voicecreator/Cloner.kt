package org.tinyvoca.voicecreator

import android.app.Application
import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What Kaggle does for a voice: for old recordings it first finds the speech in them; then the clone with its test sentences, or for a description some voices to choose from, then hours of speech in the cloned voice, then the training of a Tiny Voca model. */
enum class Job(val suffix: String) { CUT("-cut"), CLONE(""), SPEECH("-speech"), TRAINING("-training") }

/** How much is made and learned; the user chooses it. Times are estimates, in minutes. */
object Amounts {
    /** Hours; Kaggle ends every script after 12, and then nothing of it would be left. */
    private const val LONGEST = 11.0

    /** A language has only so many free sentences. */
    private fun most(language: Language) = when (language) {
        Language.RUSSIAN -> 10
        Language.HEBREW -> 1
        Language.GREEK, Language.INDONESIAN, Language.VIETNAMESE -> 4
        else -> 5
    }
    fun hours(language: Language): List<Int> = listOf(1, 2, 3, 4, 5, 6, 8, 10).filter { it <= most(language) }
    fun usualHours(language: Language) = minOf(5, most(language))

    fun steps(language: Language): List<Int> = when (language) {
        Language.RUSSIAN -> listOf(3_000, 6_000, 10_000, 15_000, 20_000)
        in Cloner.BORROWED -> listOf(9_000, 15_000, 20_000, 30_000, 40_000, 50_000)
        else -> listOf(3_000, 6_000, 10_000, 15_000, 20_000, 30_000)
    }
    fun usualSteps(language: Language) = if (language in Cloner.BORROWED) 30_000 else 10_000

    fun speechMinutes(hours: Int) = 15 + 9 * hours

    /** Hours the training takes, at least and at most: every hour of [speech] is made ready, and then come the steps. */
    fun training(language: Language, steps: Int, speech: Double): Pair<Double, Double> = (steps / 1000.0).let {
        if (language == Language.RUSSIAN) .16 * speech + .22 * it to .2 * speech + .4 * it else .08 * speech + .06 * it to .16 * speech + .12 * it
    }

    /** The training stops then with what it has: later than it should need, so that a slow day costs no steps. */
    fun limit(language: Language, steps: Int, speech: Double) = (training(language, steps, speech).second * 1.25 + .5).coerceIn(2.0, LONGEST)
}

/** Has the jobs of a voice done on the user's Kaggle account: sends what is needed, starts the script, and brings the sentences to listen to back. */
class Cloner(app: Application) : AndroidViewModel(app) {
    enum class Step { PACKING, SENDING, WORKING, DONE, FAILED }

    /** [started]: when Kaggle got the work. [problem] and [said] tell why it failed. */
    data class Work(val step: Step, val user: String = "", val slug: String = "", val started: Long = 0, val problem: Kaggle.Problem? = null, val said: String? = null)

    /** A sentence in the cloned voice, or a piece of an old recording; only for that, [noise] is 0 for clear, 1 for some noise and 2 for much. */
    class Sentence(val text: String, val file: File, val seconds: Double = 0.0, val noise: Int = 0)

    private val prefs = app.getSharedPreferences("clones", Context.MODE_PRIVATE)
    private val works = mutableStateMapOf<String, Work>()

    /** Kaggle could not be asked just now; the work there goes on. */
    var offline by mutableStateOf(false); private set

    /** Voices whose work Kaggle has begun; before that it waits there for a free GPU. */
    private val begun = mutableStateMapOf<String, Boolean>()
    fun waiting(voice: Voice, job: Job = Job.CLONE) = begun[voice.id + job.suffix] != true

    fun work(voice: Voice, job: Job = Job.CLONE): Work? = (voice.id + job.suffix).let { works[it] ?: load(it) }

    private fun folder(id: String) = File(getApplication<Application>().filesDir, "clones/$id")

    private fun result(key: String) = JSONObject(File(folder(key), "result.json").readText())

    /** How many hours of good speech there are. */
    fun hours(voice: Voice): Double = runCatching { result(voice.id + Job.SPEECH.suffix).getDouble("hours") }.getOrDefault(0.0)

    fun sentences(voice: Voice, job: Job = Job.CLONE): List<Sentence> = runCatching {
        val folder = folder(voice.id + job.suffix)
        val list = result(voice.id + job.suffix).getJSONArray("sentences")
        List(list.length()) { list.getJSONObject(it) }.map { Sentence(it.getString("text"), File(folder, it.getString("file")), it.optDouble("seconds", 0.0), it.optInt("noise")) }.filter { it.file.exists() }
    }.getOrDefault(emptyList())

    /** Pieces of old recordings that the user does not want in the clone. */
    private val leftOut = mutableStateMapOf<String, Set<String>>()
    private fun unused(voice: Voice): Set<String> = leftOut[voice.id] ?: prefs.getStringSet(voice.id + UNUSED, emptySet())!!
    fun used(voice: Voice, piece: Sentence) = piece.file.name !in unused(voice)
    fun use(voice: Voice, piece: Sentence, yes: Boolean) = (if (yes) unused(voice) - piece.file.name else unused(voice) + piece.file.name).let {
        leftOut[voice.id] = it
        prefs.edit().putStringSet(voice.id + UNUSED, HashSet(it)).apply()
    }
    private fun useAll(voice: Voice) {
        leftOut.remove(voice.id)
        prefs.edit().remove(voice.id + UNUSED).apply()
    }

    /** The pieces the voice is cloned from, the best one first. */
    fun pieces(voice: Voice): List<Sentence> = sentences(voice, Job.CUT).filter { used(voice, it) }

    /** What the user has chosen for the next long recordings and the next training. */
    private val amounts = mutableStateMapOf<String, Int>()
    private fun amount(key: String, all: List<Int>, usual: Int) = (amounts[key] ?: prefs.getInt(key, usual)).takeIf { it in all } ?: usual
    private fun set(key: String, value: Int) { amounts[key] = value; prefs.edit().putInt(key, value).apply() }
    fun hoursWanted(voice: Voice) = amount(voice.id + HOURS, Amounts.hours(voice.language), Amounts.usualHours(voice.language))
    fun setHours(voice: Voice, hours: Int) = set(voice.id + HOURS, hours)
    fun stepsWanted(voice: Voice) = amount(voice.id + STEPS, Amounts.steps(voice.language), Amounts.usualSteps(voice.language))
    fun setSteps(voice: Voice, steps: Int) = set(voice.id + STEPS, steps)

    /** Test sentences from the middle of a training, after [step] steps. */
    class Test(val step: Int, val text: String, val file: File)

    /** Counts up when new ones have come. */
    var testsChanged by mutableIntStateOf(0); private set
    private fun live(key: String) = File(getApplication<Application>().filesDir, "clones/$key.live")

    /** The newest first. While Kaggle trains they come from its log, afterwards from its files. */
    fun tests(voice: Voice): List<Test> {
        val key = voice.id + Job.TRAINING.suffix
        val folder = if (work(voice, Job.TRAINING)?.step == Step.DONE) folder(key) else live(key)
        return runCatching {
            val list = JSONObject(File(folder, if (folder == folder(key)) "result.json" else "tests.json").readText()).getJSONArray("tests")
            List(list.length()) { list.getJSONObject(it) }.map { Test(it.getInt("step"), it.getString("text"), File(folder, it.getString("file"))) }
                .filter { TEST.matches(it.file.name) && it.file.exists() }.sortedWith(compareBy({ -it.step }, { it.file.name }))
        }.getOrDefault(emptyList())
    }

    /** Takes new test sentences out of the log of a running training. */
    internal fun keepTests(voice: Voice, lines: List<String>) {
        val key = voice.id + Job.TRAINING.suffix
        val old = tests(voice)
        val found = LiveTests.read(lines).filter { new -> old.none { it.file.name == new.file } }
        if (found.isEmpty()) return
        val folder = live(key).apply { mkdirs() }
        for (test in found) File(folder, test.file).writeBytes(test.sound)
        val list = org.json.JSONArray()
        old.forEach { list.put(JSONObject().put("step", it.step).put("text", it.text).put("file", it.file.name)) }
        found.forEach { list.put(JSONObject().put("step", it.step).put("text", it.text).put("file", it.file)) }
        File(folder, "tests.json").writeText(JSONObject().put("tests", list).toString())
        testsChanged++
    }

    private val lastLog = HashMap<String, Long>()

    /** How the saving of a voice goes; kept here because the phone may be turned meanwhile. */
    private val savingMessages = mutableStateMapOf<String, Int>()
    private val fetching = mutableStateMapOf<String, Boolean>()
    /** Voices of earlier steps the user waits for; true when the file is there and the place for it can be asked. */
    private val wanted = mutableStateMapOf<String, Boolean>()
    private fun exportKey(voice: Voice, step: Int?) = "${voice.id}:${step ?: "final"}"
    fun savingMessage(voice: Voice, step: Int?): Int? = savingMessages[exportKey(voice, step)]
    fun clearSavingMessage(voice: Voice, step: Int?) { savingMessages.remove(exportKey(voice, step)) }
    fun fetching(voice: Voice, step: Int?) = exportKey(voice, step) in fetching
    fun fetched(voice: Voice, step: Int?) = wanted[exportKey(voice, step)] == true
    /** The place was asked, or the user went away. */
    fun notWanted(voice: Voice, step: Int?) { wanted.remove(exportKey(voice, step)) }

    fun fetch(voice: Voice, step: Int, token: String?) {
        val key = exportKey(voice, step)
        wanted[key] = false
        savingMessages[key] = R.string.kept_loading
        if (key in fetching) return
        fetching[key] = true
        viewModelScope.launch {
            val problem = try {
                trainedAt(voice, step, token ?: throw Kaggle.Failure(Kaggle.Problem.WRONG_TOKEN))
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logs.add("no voice of $step steps", e)
                when ((e as? Kaggle.Failure)?.problem) { Kaggle.Problem.WRONG_TOKEN -> R.string.kaggle_wrong_token; Kaggle.Problem.NO_CONNECTION -> R.string.kaggle_no_connection; else -> R.string.kept_failed }
            } finally {
                fetching.remove(key)
            }
            if (problem != null) { savingMessages[key] = problem; wanted.remove(key) }
            else { savingMessages.remove(key); if (key in wanted) wanted[key] = true }
        }
    }

    fun saveVoice(voice: Voice, step: Int?, target: android.net.Uri) {
        val key = exportKey(voice, step)
        val from = if (step == null) trained(voice) else File(folder(voice.id + Job.TRAINING.suffix), kept(step)).takeIf { it.exists() }
        if (from == null) {
            savingMessages[key] = R.string.training_not_saved
            return
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(target, "wt")!!.use { out ->
                        from.inputStream().use { it.copyTo(out) }
                    }
                }.onFailure { Logs.add("saving voice failed", it) }.isSuccess
            }
            savingMessages[key] = if (ok) R.string.training_saved else R.string.training_not_saved
        }
    }

    /** The log grows, so it is not read each time the status is. */
    private suspend fun listen(voice: Voice, token: String, work: Work) {
        val now = System.currentTimeMillis()
        if (now - (lastLog[work.slug] ?: 0) < 120_000) return
        lastLog[work.slug] = now
        try {
            val lines = Kaggle.log(token, work.user, work.slug, all = true).map { it.text }
            withContext(Dispatchers.IO) { keepTests(voice, lines) }
        } catch (e: Kaggle.Failure) {
            Logs.add("no test sentences: ${e.problem}")  // the status tells what matters
        }
    }

    /** For a voice from a description: the file of the test voice the user has chosen. */
    private val choices = mutableStateMapOf<String, String>()
    fun chosen(voice: Voice): String? = choices[voice.id] ?: prefs.getString(voice.id + CHOSEN, null)
    fun choose(voice: Voice, sentence: Sentence) {
        choices[voice.id] = sentence.file.name
        prefs.edit().putString(voice.id + CHOSEN, sentence.file.name).apply()
    }
    private fun unchoose(voice: Voice) {
        choices.remove(voice.id)
        prefs.edit().remove(voice.id + CHOSEN).apply()
    }

    /** Has several voices made from the description; [sentences] are of the voice's language. */
    fun startDesign(voice: Voice, sentences: List<String>, token: String) = launch(voice, token, Job.CLONE, null) { user, slug, title, _ ->
        val script = "LANGUAGE = '${language(voice)}'\nVOICES = $VOICES\nSEED = ${System.currentTimeMillis() % 1_000_000_000}\nDESCRIPTION = ${code(voice.description)}\nTEXT = ${code(testText(voice.language, sentences))}\n"
        Kaggle.start(token, user, slug, title, script + asset("design.py"))
        unchoose(voice)  // the choice was among the voices from before
    }

    private fun code(text: String) = "'" + Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP) + "'"

    /** Clones the voice of [items]. From old recordings nobody has read the test sentences, so [texts] says what they are. */
    fun start(voice: Voice, items: List<Dataset.Item>, token: String, texts: List<String> = emptyList()) = upload(
        voice, token, Job.CLONE, "clone.py", "TAKES = $TAKES\n" + if (texts.isEmpty()) "" else "TEXTS = ${code(texts.joinToString("\n"))}\n",
    ) { Dataset.write(it.outputStream(), items, mapOf("language" to voice.language.tag, "sentences" to "${items.size}", "app_version" to BuildConfig.VERSION_NAME)) }

    /** Has the speech in old recordings found, cut into pieces and written down. */
    fun startCut(voice: Voice, items: List<OldRecordings.Item>, token: String) = upload(voice, token, Job.CUT, "cut.py", "") { OldRecordings.write(it, items) }

    /** Sends files as a private dataset, and starts a script that works with them. */
    private fun upload(voice: Voice, token: String, job: Job, name: String, first: String, pack: (File) -> Unit) {
        val key = voice.id + job.suffix
        if (work(voice, job)?.step in BUSY) return
        works[key] = Work(Step.PACKING)
        viewModelScope.launch {
            val app = getApplication<Application>()
            val zip = File(app.cacheDir, "$key.zip")
            try {
                withContext(Dispatchers.IO) { pack(zip) }
                works[key] = Work(Step.SENDING)
                val user = Kaggle.user(token)
                // A new name for every try; the title has to turn into the same name
                val slug = "voice-creator-" + System.currentTimeMillis().toString(36)
                val title = slug.replace('-', ' ')
                Kaggle.upload(token, user, "$slug-data", "$title data", zip)
                Kaggle.start(token, user, slug, title, "LANGUAGE = '${language(voice)}'\n$first" + asset(name), "$slug-data")
                begun.remove(key)
                store(key, Work(Step.WORKING, user, slug, System.currentTimeMillis()))
                Logs.add("$job started")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(key, Work(Step.FAILED), e)
            } finally {
                zip.delete()
            }
        }
    }

    /** Needs a finished clone: the script takes the same recordings from the dataset that is on Kaggle already. */
    fun startSpeech(voice: Voice, token: String) = launch(voice, token, Job.SPEECH, Job.CLONE) { user, slug, title, before ->
        val clone = before!!
        val sample = if (voice.kind == Kind.DESCRIPTION) "'${chosen(voice)!!.also { check(it.matches(Regex("\\d+\\.flac"))) }}'"
        else result(voice.id).getJSONArray("sample").let { list -> List(list.length()) { list.getString(it) } }
            .also { names -> check(names.isNotEmpty() && names.all { name -> name.all { it.isDigit() } }) }.joinToString(prefix = "[", postfix = "]") { "'$it'" }
        val texts = "language.xz".to(pack(voice.language)).takeIf { voice.language != Language.RUSSIAN } ?: ("choose.py" to "kaggle/choose.py")  // the Russian list is chosen on Kaggle
        Kaggle.start(token, user, slug, title, "LANGUAGE = '${language(voice)}'\nSAMPLE = $sample\nHOURS = ${hours ?: (hoursWanted(voice) * 1.1)}\n" + files("gen.py" to "kaggle/gen.py", "good.py" to "kaggle/good.py", texts) + asset("long.py"),
            dataset = "${clone.slug}-data".takeIf { voice.kind != Kind.DESCRIPTION }, output = clone.slug.takeIf { voice.kind == Kind.DESCRIPTION })
    }

    /** Needs the long recordings, which the script takes from the output of the script that made them. */
    fun startTraining(voice: Voice, token: String) = launch(voice, token, Job.TRAINING, Job.SPEECH) { user, slug, title, speech ->
        Kaggle.start(token, user, slug, title, "STEPS = ${steps ?: stepsWanted(voice)}\nHOURS = ${Amounts.limit(voice.language, stepsWanted(voice), hours(voice))}\n" +
            if (voice.language == Language.RUSSIAN) files("pitch.py" to "kaggle/pitch.py", "tests.py" to "kaggle/tests.py") + asset("train.py")
            else files("anyvoice.py" to "kaggle/anyvoice.py", "pitch.py" to "kaggle/pitch.py", "tests.py" to "kaggle/tests.py", "language.xz" to pack(voice.language)) + asset("teach.py"), output = speech!!.slug)
        withContext(Dispatchers.IO) { live(voice.id + Job.TRAINING.suffix).deleteRecursively() }  // they were of the training before
        testsChanged++
    }

    /** Files the script takes along, in its first lines. */
    private fun files(vararg files: Pair<String, String>) = files.joinToString(prefix = "FILES = {", postfix = "}\n") { (name, asset) ->
        "'$name': '${Base64.encodeToString(getApplication<Application>().assets.open(asset).use { it.readBytes() }, Base64.NO_WRAP)}'"
    }

    private fun asset(name: String) = getApplication<Application>().assets.open("kaggle/$name").bufferedReader().use { it.readText() }

    /** Starts the script of `job`, which goes on from what `before` has made. */
    private fun launch(voice: Voice, token: String, job: Job, before: Job?, start: suspend (user: String, slug: String, title: String, done: Work?) -> Unit) {
        val key = voice.id + job.suffix
        val done = before?.let { work(voice, it) }?.takeIf { it.step == Step.DONE }
        if (before != null && done == null) return
        if (work(voice, job)?.step in BUSY) return
        works[key] = Work(Step.SENDING)
        viewModelScope.launch {
            try {
                val user = Kaggle.user(token)
                if (done != null && user != done.user) throw Kaggle.Failure(Kaggle.Problem.FAILED, getApplication<Application>().getString(R.string.speech_other_account, done.user))
                val slug = "voice-creator-" + System.currentTimeMillis().toString(36)
                start(user, slug, slug.replace('-', ' '), done)
                begun.remove(key)
                store(key, Work(Step.WORKING, user, slug, System.currentTimeMillis()))
                Logs.add("$job started")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(key, Work(Step.FAILED), e)
            }
        }
    }

    /** The trained voice, as Tiny Voca Fast imports it. */
    fun trained(voice: Voice): File? = File(folder(voice.id + Job.TRAINING.suffix), VOICE).takeIf { it.exists() }

    /** The steps in the middle of the finished training whose voice Kaggle has kept. */
    fun keptSteps(voice: Voice): Set<Int> = if (work(voice, Job.TRAINING)?.step != Step.DONE) emptySet() else
        runCatching { result(voice.id + Job.TRAINING.suffix).getJSONObject("voices").let { all -> all.keys().asSequence().map { it.toInt() }.filter { all.getString("$it") == kept(it) }.toSet() } }.getOrDefault(emptySet())
    private fun kept(step: Int) = "voice-$step.zip"

    /** The voice as it was after [step] steps. It is large, so it comes from Kaggle only when it is wanted. */
    suspend fun trainedAt(voice: Voice, step: Int, token: String): File {
        val key = voice.id + Job.TRAINING.suffix
        val file = File(folder(key), kept(step))
        if (file.exists()) return file
        val work = work(voice, Job.TRAINING)!!
        Kaggle.download(token, work.user, work.slug, folder(key), Regex(Regex.escape(file.name)))
        return file.also { if (!it.exists()) throw Kaggle.Failure(Kaggle.Problem.FAILED, "no voice") }
    }

    /** Asks Kaggle how far it is, and fetches the sentences when they are ready. */
    suspend fun look(voice: Voice, token: String, job: Job = Job.CLONE) {
        val key = voice.id + job.suffix
        val work = work(voice, job)?.takeIf { it.step == Step.WORKING } ?: return
        try {
            val (status, message) = Kaggle.status(token, work.user, work.slug)
            begun[key] = status.isNotEmpty() && status != "QUEUED"  // Kaggle leaves out what is zero, and QUEUED is
            when (status) {
                "COMPLETE" -> {
                    val target = folder(key)
                    val new = File(target.path + ".new").apply { deleteRecursively(); mkdirs() }
                    val backup = File(target.path + ".old")
                    Kaggle.download(token, work.user, work.slug, new, Regex("result\\.json|\\d+\\.flac" + when (job) { Job.TRAINING -> "|" + Regex.escape(VOICE) + "|" + TEST.pattern; Job.CUT -> "|\\d+\\.wav"; else -> "" }))
                    withContext(Dispatchers.IO) {
                        val validSentences = runCatching {
                            val list = JSONObject(File(new, "result.json").readText()).getJSONArray("sentences")
                            (0 until list.length()).any { File(new, list.getJSONObject(it).getString("file")).exists() }
                        }.getOrDefault(false)
                        if (!validSentences) {
                            new.deleteRecursively()
                            throw Kaggle.Failure(Kaggle.Problem.FAILED, "no sentences")
                        }
                        if (job == Job.TRAINING && !File(new, VOICE).exists()) {
                            new.deleteRecursively()
                            throw Kaggle.Failure(Kaggle.Problem.FAILED, "no voice")
                        }
                        backup.deleteRecursively()
                        val hadOld = target.exists() && target.renameTo(backup)
                        if (!new.renameTo(target)) {
                            if (hadOld) backup.renameTo(target)
                            new.deleteRecursively()
                            throw Kaggle.Failure(Kaggle.Problem.FAILED, "could not save results")
                        }
                        backup.deleteRecursively()
                    }
                    if (job == Job.TRAINING) withContext(Dispatchers.IO) { live(key).deleteRecursively() }
                    if (job == Job.CUT) useAll(voice)  // what was left out were other pieces
                    store(key, work.copy(step = Step.DONE))
                    testsChanged++
                    Logs.add("$job done")
                }
                "ERROR", "CANCEL_REQUESTED", "CANCEL_ACKNOWLEDGED" -> throw Kaggle.Failure(Kaggle.Problem.FAILED, message.ifEmpty { why(token, work) ?: status })
                "RUNNING" -> if (job == Job.TRAINING) listen(voice, token, work)
            }
            offline = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Kaggle.Failure) {
            if (e.problem == Kaggle.Problem.NO_CONNECTION) offline = true else fail(key, work, e)
        } catch (e: Exception) {
            fail(key, work, e)
        }
    }

    /** What the script has written so far. */
    suspend fun log(work: Work, token: String): List<Kaggle.Line> = Kaggle.log(token, work.user, work.slug)

    /** The script's own words about what went wrong. */
    private suspend fun why(token: String, work: Work): String? = runCatching {
        val folder = File(getApplication<Application>().cacheDir, "why")
        Kaggle.download(token, work.user, work.slug, folder, Regex("result\\.json"))
        JSONObject(File(folder, "result.json").readText()).getString("error").also { folder.deleteRecursively() }
    }.getOrNull()

    private fun fail(id: String, work: Work, e: Exception) {
        Logs.add("work on Kaggle failed", e)
        val failure = e as? Kaggle.Failure
        store(id, work.copy(step = Step.FAILED, problem = failure?.problem ?: Kaggle.Problem.FAILED, said = failure?.said))
    }

    /** After its voice was deleted. What is on Kaggle stays there. */
    fun forget(voice: Voice) {
        unchoose(voice)
        useAll(voice)
        for (job in Job.entries) {
            val key = voice.id + job.suffix
            works.remove(key)
            begun.remove(key)
            prefs.edit().remove(key).apply()
            folder(key).deleteRecursively()
            live(key).deleteRecursively()
        }
        for (key in listOf(voice.id + HOURS, voice.id + STEPS)) { amounts.remove(key); prefs.edit().remove(key).apply() }
        wanted.keys.removeAll { it.startsWith("${voice.id}:") }
        savingMessages.keys.removeAll { it.startsWith("${voice.id}:") }
    }

    private fun store(id: String, work: Work) {
        works[id] = work
        prefs.edit().putString(id, JSONObject().put("step", work.step.name).put("user", work.user).put("slug", work.slug).put("started", work.started)
            .putOpt("problem", work.problem?.name).putOpt("said", work.said).toString()).apply()
    }

    private fun load(id: String): Work? = runCatching {
        JSONObject(prefs.getString(id, null)!!).run {
            Work(Step.valueOf(getString("step")), getString("user"), getString("slug"), getLong("started"), optString("problem").ifEmpty { null }?.let(Kaggle.Problem::valueOf), optString("said").ifEmpty { null })
        }
    }.getOrNull()

    private fun language(voice: Voice) = Locale.forLanguageTag(voice.language.tag).toLanguageTag().substringBefore('-')

    companion object {
        /** Only a test sets these, in place of what the user chooses. */
        var hours: Double? = null
        var steps: Int? = null
        private const val HOURS = "-hours"
        private const val STEPS = "-steps"
        private val TEST = Regex("test-\\d+-\\d+\\.ogg")
        const val VOICE = "voice.zip"
        val BUSY = listOf(Step.PACKING, Step.SENDING, Step.WORKING)
        /** Tiny Voca Fast cannot read these, or Thai only with files of another voice; so there would be nothing to use a trained voice with. */
        val UNREAD = setOf(Language.BURMESE, Language.KHMER, Language.LAO, Language.MALAY, Language.NORWEGIAN, Language.SWEDISH, Language.TAGALOG, Language.THAI)
        /** These have no model of their own to begin from: the training usually takes three times the steps, and is less sure to go well. */
        val BORROWED = setOf(Language.HINDI, Language.KOREAN, Language.VIETNAMESE)
        /** The language's sentences and sounds, for the long recordings and the training. */
        fun pack(language: Language) = "languages/${if (language == Language.ENGLISH_US) "en" else language.tag}.xz"
        private const val CHOSEN = "-chosen"
        private const val UNUSED = "-unused"
        const val VOICES = 5
        /** Letters of Chinese, Japanese and Korean say more than others. */
        private fun long(text: String) = text.sumOf { (if (it.code in 0x2E80..0x9FFF || it.code in 0xAC00..0xD7AF) 5 else 2).toInt() } / 2
        /** What a voice from old recordings says first. */
        fun testTexts(sentences: List<String>) = sentences.filter { long(it) in 30..110 }.take(TAKES)
        /** What the test voices say, about ten seconds: too short a sample makes a worse voice later. */
        fun testText(language: Language, sentences: List<String>): String = when (language) {
            Language.ENGLISH_US -> "Good morning! The train leaves at half past nine, so we still have time for a quiet cup of coffee. Would you like to sit by the window?"
            Language.RUSSIAN -> "Доброе утро! Поезд отходит в половине десятого, поэтому мы ещё успеем спокойно выпить кофе. Хотите сесть у окна?"
            else -> {
                var length = 0
                sentences.filter { long(it) in 25..110 }.takeWhile { text -> (length < 90).also { length += long(text) } }.joinToString(" ")
            }
        }
        const val TAKES = 5
        /** Fewer recordings give too little choice for a good sample. */
        const val LEAST = 10
        /** Seconds of old recordings. */
        const val LEAST_SECONDS = 5
    }
}
