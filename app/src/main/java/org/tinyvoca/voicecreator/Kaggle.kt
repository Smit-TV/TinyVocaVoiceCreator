package org.tinyvoca.voicecreator

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What the app asks Kaggle. The token goes nowhere else. */
object Kaggle {
    const val TOKEN_PAGE = "https://www.kaggle.com/settings"

    sealed interface Answer
    /** GPU hours of this week, and when the next week starts. */
    data class Hours(val left: Double, val total: Double, val renews: Instant?) : Answer
    enum class Problem : Answer { WRONG_TOKEN, NO_CONNECTION, FAILED }

    /** [said]: Kaggle's own words, when there are any. */
    class Failure(val problem: Problem, val said: String? = null) : Exception("$problem ${said.orEmpty()}")

    suspend fun hours(token: String): Answer = try {
        parseHours(ask(token, "kernels.KernelsApiService/GetAcceleratorQuotaStatistics"))
    } catch (e: Failure) {
        e.problem
    } catch (e: Exception) {
        Logs.add("kaggle hours", e)
        Problem.FAILED
    }

    internal fun parseHours(answer: JSONObject): Answer = try {
        val gpu = answer.getJSONObject("gpuQuota")
        val total = toHours(gpu.getString("totalTimeAllowed"))
        Hours((total - toHours(gpu.optString("timeUsed", "0s"))).coerceAtLeast(0.0), total, runCatching { Instant.parse(answer.getString("quotaRefreshTime")) }.getOrNull())
    } catch (e: org.json.JSONException) {
        Logs.add("kaggle hours", e)
        Problem.FAILED
    } catch (e: NumberFormatException) {
        Logs.add("kaggle hours", e)
        Problem.FAILED
    }

    /** "5400.5s" is 1.5 hours and a bit. */
    internal fun toHours(seconds: String): Double {
        val value = seconds.removeSuffix("s").toDouble()
        if (!value.isFinite() || value < 0.0) throw NumberFormatException("invalid quota: $seconds")
        return value / 3600
    }

    suspend fun user(token: String): String =
        ask(token, "security.OAuthService/IntrospectToken", JSONObject().put("token", token)).optString("username").ifEmpty { throw Failure(Problem.WRONG_TOKEN) }

    /** Makes a private dataset of one ZIP file, which Kaggle unpacks, and waits until it can be used. */
    suspend fun upload(token: String, user: String, slug: String, title: String, zip: File) {
        val start = ask(token, "blobs.BlobApiService/StartBlobUpload", JSONObject()
            .put("type", "DATASET").put("name", "recordings.zip").put("contentLength", zip.length()).put("lastModifiedEpochSeconds", System.currentTimeMillis() / 1000))
        send(start.getString("createUrl"), zip)
        val made = ask(token, "datasets.DatasetApiService/CreateDataset", JSONObject()
            .put("ownerSlug", user).put("slug", slug).put("title", title).put("licenseName", "unknown").put("isPrivate", true)
            .put("files", JSONArray().put(JSONObject().put("token", start.getString("token")))))
        made.optString("error").takeIf { it.isNotEmpty() }?.let { throw Failure(Problem.FAILED, it) }
        repeat(60) {
            delay(5000)
            // Right after its creation Kaggle may not know the dataset yet
            val status = try {
                ask(token, "datasets.DatasetApiService/GetDatasetStatus", JSONObject().put("ownerSlug", user).put("datasetSlug", slug)).optString("status")
            } catch (e: Failure) {
                if (e.problem == Problem.NO_CONNECTION) throw e
                ""
            }
            if (status == "READY") return
            if (status == "FAILED" || status == "DELETED") throw Failure(Problem.FAILED, "dataset: $status")
        }
        throw Failure(Problem.FAILED, "dataset: too slow")
    }

    /** Starts a private script on a GPU. */
    suspend fun start(token: String, user: String, slug: String, title: String, script: String, dataset: String? = null, output: String? = null) {
        val answer = ask(token, "kernels.KernelsApiService/SaveKernel", JSONObject()
            .put("slug", "$user/$slug").put("newTitle", title).put("text", script).put("language", "python").put("kernelType", "script")
            .put("isPrivate", true).put("enableGpu", true).put("enableInternet", true).put("machineShape", "NvidiaTeslaT4")
            .apply {
                if (dataset != null) put("datasetDataSources", JSONArray().put("$user/$dataset"))
                if (output != null) put("kernelDataSources", JSONArray().put("$user/$output"))  // what another script has made
            })
        answer.optString("error").takeIf { it.isNotEmpty() }?.let { throw Failure(Problem.FAILED, it) }
        if ((answer.optJSONArray("invalidDatasetSources")?.length() ?: 0) > 0) throw Failure(Problem.FAILED, "dataset not found")
        if ((answer.optJSONArray("invalidKernelSources")?.length() ?: 0) > 0) throw Failure(Problem.FAILED, "the long recordings were not found")
    }

    /** QUEUED, RUNNING, COMPLETE, ERROR and a few more. */
    suspend fun status(token: String, user: String, slug: String): Pair<String, String> =
        ask(token, "kernels.KernelsApiService/GetKernelSessionStatus", kernel(user, slug)).let { it.optString("status") to it.optString("failureMessage") }

    /** A line of a script's log; [seconds] since its start. [warning]: from the programs it uses, not from the script itself. */
    data class Line(val seconds: Int, val text: String, val warning: Boolean)

    /** What the script has written so far. While it runs Kaggle keeps the answer open, so reading ends when nothing new comes for a moment. [all]: also the lines that carry sound. */
    suspend fun log(token: String, user: String, slug: String, all: Boolean = false): List<Line> = online("log") {
        val connection = open("https://api.kaggle.com/v1/kernels.KernelsApiService/GetKernelSessionLogsStream", "POST", token)
        try {
            connection.readTimeout = 20_000
            connection.outputStream.use { it.write(kernel(user, slug).put("waitForLogsUrlSeconds", 10).toString().toByteArray()) }
            val code = connection.responseCode
            Logs.add("kaggle log: $code")
            if (code == 401) throw Failure(Problem.WRONG_TOKEN)
            if (code != 200) throw Failure(Problem.FAILED, "$code")
            connection.readTimeout = 3_000
            val lines = ArrayList<Line>()
            // Allow longer streaming reads when fetching live test audio from large training logs
            val maxSeconds = if (all) 60L else 20L
            val end = System.nanoTime() + maxSeconds * 1_000_000_000L
            try {
                connection.inputStream.bufferedReader().useLines { every ->
                    for (line in every) { parse(line)?.takeIf { all || !LiveTests.isSound(it.text) }?.let { lines += it }; if (System.nanoTime() > end) break }
                }
            } catch (_: java.net.SocketTimeoutException) {
                // all there is for now
            }
            lines
        } finally {
            connection.disconnect()
        }
    }

    /** `data: {…}` while the script runs, `[{…}` and `,{…}` afterwards. */
    internal fun parse(line: String): Line? {
        val from = line.indexOf('{')
        if (from < 0) return null
        return runCatching {
            JSONObject(line.substring(from)).run { Line(getDouble("time").toInt(), getString("data").replace(Regex("\u001B\\[[0-9;]*[A-Za-z]"), "").trim(), optString("stream_name") != "stdout" || getString("data").startsWith("[transformers]")) }
        }.getOrNull()?.takeIf { it.text.isNotEmpty() }
    }

    /** Loads the files the script wrote; only names that are [wanted]. */
    suspend fun download(token: String, user: String, slug: String, folder: File, wanted: Regex) {
        var page = ""
        do {
            val answer = ask(token, "kernels.KernelsApiService/ListKernelSessionOutput", kernel(user, slug).put("pageSize", 100).apply { if (page.isNotEmpty()) put("pageToken", page) })
            val files = answer.optJSONArray("files") ?: JSONArray()
            for (i in 0 until files.length()) files.getJSONObject(i).let { if (wanted.matches(it.getString("fileName"))) load(it.getString("url"), File(folder, it.getString("fileName"))) }
            page = answer.optString("nextPageToken")
        } while (page.isNotEmpty())
    }

    private fun kernel(user: String, slug: String) = JSONObject().put("userName", user).put("kernelSlug", slug)

    private suspend fun ask(token: String, what: String, body: JSONObject = JSONObject()): JSONObject = online(what.substringAfter('/')) {
        val connection = open("https://api.kaggle.com/v1/$what", "POST", token)
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = connection.responseCode
            Logs.add("kaggle ${what.substringAfter('/')}: $code")
            val text = (if (code < 400) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 401) throw Failure(Problem.WRONG_TOKEN)
            if (code != 200) throw Failure(Problem.FAILED, runCatching { JSONObject(text).run { optJSONObject("error")?.optString("message") ?: optString("message") } }.getOrNull()?.ifEmpty { null } ?: "$code")
            JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    /** To the address Kaggle gave for it; the address is the permission, so no token goes there. */
    private suspend fun send(address: String, file: File) = online("sending") {
        val connection = open(address, "PUT")
        try {
            connection.setFixedLengthStreamingMode(file.length())
            connection.outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
            val code = connection.responseCode
            Logs.add("kaggle sending: $code")
            if (code !in 200..299) throw Failure(Problem.FAILED, "$code")
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun load(address: String, target: File) = online("loading") {
        val connection = open(address, "GET")
        try {
            val code = connection.responseCode
            if (code != 200) throw Failure(Problem.FAILED, "$code")
            target.parentFile!!.mkdirs()
            val part = File(target.path + ".part")
            connection.inputStream.use { from -> part.outputStream().use { from.copyTo(it) } }
            if (!part.renameTo(target)) throw IOException("rename")
        } finally {
            connection.disconnect()
        }
    }

    /** [token]: only for Kaggle's own address. */
    private fun open(address: String, method: String, token: String? = null): HttpURLConnection {
        val url = URL(address)
        if (url.protocol != "https") throw Failure(Problem.FAILED, "not https")
        return (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            requestMethod = method
            doOutput = method != "GET"
            if (token != null) {
                instanceFollowRedirects = false  // the token must not follow to another place
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
            setRequestProperty("User-Agent", "TinyVocaVoiceCreator")  // the usual one names the phone
        }
    }

    private suspend fun <T> online(what: String, work: () -> T): T = withContext(Dispatchers.IO) {
        try {
            work()
        } catch (e: IOException) {
            Logs.add("kaggle $what: ${e.javaClass.simpleName}")
            throw Failure(Problem.NO_CONNECTION)
        }
    }
}
