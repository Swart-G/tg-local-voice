package dev.local.embedded

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.*
import android.util.Log
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.common.internal.CommonComponentRegistrar
import com.google.mlkit.genai.common.GenAiException
import dev.local.asr.GoogleLocalTranscriber
import java.io.File
import kotlinx.coroutines.*

/** Only framework types cross the DEX/Chaquopy boundary. No Android service is started. */
class EmbeddedEngine(context: Context) : java.io.Closeable {
    companion object {
        @JvmStatic fun connect(context: Context): Messenger {
            check(Looper.myLooper() == Looper.getMainLooper())
            val engine = EmbeddedEngine(context)
            return Messenger(Handler(Looper.getMainLooper()) { message ->
                val data = message.data
                val id = data.getString("request_id") ?: ""
                val reply = message.replyTo
                when (message.what) {
                    1 -> if (reply != null) engine.start(id, data.getString("path") ?: "", reply, data.getBoolean("video"))
                    2 -> engine.cancel(id)
                    3 -> engine.close()
                    4 -> if (reply != null) engine.edit(id, data.getString("text") ?: "", data.getString("mode") ?: "", reply)
                }
                true
            })
        }
    }
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val transcriber: GoogleLocalTranscriber
    private var job: Job? = null
    private var token: String? = null
    private var closed = false
    init {
        MlKitContext.initializeIfNeeded(this.context, listOf(CommonComponentRegistrar()))
        transcriber = GoogleLocalTranscriber(this.context)
    }

    private class Events(val id: String, val engine: String, val reply: Messenger) {
        var sequence = 0
        fun emit(kind: Int, text: String? = null, error: String? = null) {
            reply.send(Message.obtain().apply {
                what = kind
                data = Bundle().apply {
                    putString("request_id", id); putString("engine", engine); putInt("sequence", ++sequence)
                    text?.let { putString("text", it) }; error?.let { putString("error", it) }
                }
            })
        }
    }

    private fun launch(id: String, engine: String, reply: Messenger, task: suspend (Events) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        val events = Events(id, engine, reply)
        if (closed || job?.isCompleted == false) { events.emit(104, error = "BUSY"); return }
        token = id
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                events.emit(101)
                task(events)
            } catch (e: CancellationException) {
                runCatching { events.emit(105, error = "CANCELLED") }
                Log.i("LocalAsrEmbedded", "cancelled engine=$engine")
            } catch (e: Exception) {
                val code = if (e is GenAiException) "GENAI_${e.errorCode}_${e.aiCoreErrorType}_${e.aiCoreErrorCode}"
                    else e.message?.takeIf { it.matches(Regex("[A-Z_]{3,60}")) } ?: e.javaClass.simpleName
                Log.e("LocalAsrEmbedded", "failed engine=$engine code=$code")
                runCatching { events.emit(104, error = code) }
            } finally { if (token == id) token = null }
        }
        job!!.start()
    }

    fun start(id: String, path: String, reply: Messenger, video: Boolean = false) = launch(id, "google_advanced", reply) { events ->
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { "MIC_PERMISSION_REQUIRED" }
        val input = File(path)
        check(input.isFile && input.length() > 0) { "FILE_UNAVAILABLE" }
        val began = SystemClock.elapsedRealtime()
        var audio: File? = null
        var partials = 0
        var lastTime = 0L
        var lastText = ""
        try {
            if (video) {
                events.emit(107, error = "EXTRACTING_AUDIO")
                audio = File.createTempFile("local-voice-", ".m4a", context.cacheDir)
                VideoAudio.extract(input, audio!!)
            }
            when (transcriber.status()) {
                GoogleLocalTranscriber.Status.DOWNLOADABLE -> {
                    events.emit(106, error = "MODEL_DOWNLOAD")
                    transcriber.download { _, _ -> }
                }
                GoogleLocalTranscriber.Status.AVAILABLE -> Unit
                else -> error("MODEL_UNAVAILABLE")
            }
            val final = transcriber.transcribe(audio ?: input) { text ->
                val now = SystemClock.elapsedRealtime()
                require(text.length <= 100_000) { "OUTPUT_TOO_LONG" }
                if (text.isNotBlank() && text != lastText && now - lastTime >= 150) {
                    events.emit(102, text); lastText = text; lastTime = now; partials++
                }
            }
            require(final.length <= 100_000) { "OUTPUT_TOO_LONG" }
            events.emit(103, final)
            Log.i("LocalAsrEmbedded", "complete video=$video partials=$partials elapsedMs=${SystemClock.elapsedRealtime()-began}")
        } finally { audio?.delete() }
    }

    fun edit(id: String, source: String, mode: String, reply: Messenger) = launch(id, "google_nano_text", reply) { events ->
        val began = SystemClock.elapsedRealtime()
        val editor = LocalTextEditor()
        var lastTime = 0L
        try {
            val final = withTimeout(10 * 60_000L) {
                editor.edit(source, mode, { events.emit(106, error = "TEXT_MODEL_DOWNLOAD") }) { text ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastTime >= 150) { events.emit(102, text); lastTime = now }
                }
            }
            events.emit(103, final)
            Log.i("LocalAsrEmbedded", "text complete mode=$mode elapsedMs=${SystemClock.elapsedRealtime()-began}")
        } finally { editor.close() }
    }

    fun cancel(id: String) { if (token == id) job?.cancel() }
    override fun close() {
        closed = true
        val previous = job
        previous?.cancel()
        scope.launch { previous?.join(); transcriber.close(); scope.cancel() }
    }
}
