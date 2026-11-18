package app.ember.tv.crash

import android.content.Context
import android.os.Build
import android.util.Log
import app.ember.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.TimeUnit

/**
 * Crash reports, to our own server (server/crashes.gleam; read at
 * /admin/crashes). When Ember crashes, [install]'s handler writes what
 * happened to a file, then lets Android's handler carry on as usual (the
 * "Ember has stopped" behaviour is unchanged). The next time Ember opens,
 * [sendPending] posts those files to /api/app/crash and deletes them.
 *
 * A report: the stack trace, the app's version and build, the box's model
 * and Android version, and when. Nothing about the person or their account.
 */
object CrashReporter {
    private const val TAG = "Ember"
    private const val DIR = "crashes"
    /** A box that crashes on every start doesn't pile up files. */
    private const val MAX_FILES = 5

    private val build = if (BuildConfig.SELF_UPDATE) "sideload" else "play"

    fun install(context: Context) {
        val dir = File(context.filesDir, DIR)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { save(dir, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun save(dir: File, thread: Thread, error: Throwable) {
        dir.mkdirs()
        val files = dir.listFiles()?.sortedBy { it.name }.orEmpty()
        if (files.size >= MAX_FILES) return
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val report = buildJsonObject {
            put("at", System.currentTimeMillis())
            put("version_code", BuildConfig.VERSION_CODE)
            put("version_name", BuildConfig.VERSION_NAME)
            put("build", build)
            put("model", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            put("sdk", Build.VERSION.SDK_INT)
            put("thread", thread.name)
            put("trace", trace.take(30_000))
        }
        File(dir, "crash-${System.currentTimeMillis()}.json").writeText(report.toString())
    }

    /** Sends reports saved by earlier crashes. Failures keep them for next time. */
    suspend fun sendPending(context: Context) = withContext(Dispatchers.IO) {
        val files = File(context.filesDir, DIR).listFiles()?.sortedBy { it.name }.orEmpty()
        if (files.isEmpty()) return@withContext
        val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val url = BuildConfig.API_BASE.trimEnd('/') + "/api/app/crash"
        for (f in files) {
            val sent = runCatching {
                http.newCall(
                    Request.Builder().url(url)
                        .post(f.readText().toRequestBody("application/json".toMediaType()))
                        .build(),
                ).execute().use { res ->
                    // Taken (2xx), or never will be (a bad report: 4xx), so
                    // it's done; kept for a server without the endpoint yet
                    // (404) or too busy (429).
                    res.isSuccessful || res.code in 400..499 && res.code != 404 && res.code != 429
                }
            }.getOrElse { Log.d(TAG, "crash report: ${it.message}"); false }
            if (sent) f.delete() else return@withContext
        }
    }
}
