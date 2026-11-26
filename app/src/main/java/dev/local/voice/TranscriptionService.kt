package dev.local.voice

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.util.Log
import dev.local.asr.GoogleLocalTranscriber
import kotlinx.coroutines.*

/** Bound-only, file-only IPC. No Activity, microphone recording or network fallback. */
class TranscriptionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var engine: GoogleLocalTranscriber
    private val handler = Handler(Looper.getMainLooper()) { handle(it); true }
    private val messenger = Messenger(handler)
    private var active: Session? = null
    private class Session(val id: String, val uid: Int, val reply: Messenger) {
        var job: Job? = null
        var sequence = 0
        var death: IBinder.DeathRecipient? = null
    }
    override fun onCreate() { super.onCreate(); engine = GoogleLocalTranscriber(this) }
    override fun onBind(intent: Intent): IBinder? =
        if (intent.action == "dev.local.voice.STREAM_V2") messenger.binder else null

    private fun allowed(uid: Int): Boolean = packageManager.getPackagesForUid(uid)?.any {
        it == "com.radolyn.ayugram" || (BuildConfig.DEBUG && it == "dev.local.bridgetest")
    } == true

    private fun handle(message: Message) {
        val reply = message.replyTo ?: return
        val uid = message.sendingUid
        if (!allowed(uid)) return
        val id = message.data.getString("request_id") ?: return
        if (!id.matches(Regex("[a-zA-Z0-9-]{16,80}"))) return
        if (message.what == 2) {
            active?.takeIf { it.id == id && it.uid == uid && it.reply.binder == reply.binder }
                ?.job?.cancel()
            return
        }
        if (message.what != 1) return
        val session = Session(id, uid, reply)
        if (active != null) { send(session, 104, error = "BUSY"); return }
        val uri = message.data.getString("uri")?.let(Uri::parse)
        val authorities = packageManager.getPackagesForUid(uid)?.map { "$it.provider" }.orEmpty()
        if (uri?.scheme != "content" || uri.authority !in authorities) {
            send(session, 104, error = "INVALID_URI"); return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            send(session, 104, error = "MIC_PERMISSION_REQUIRED"); return
        }
        // Require an explicit URI grant from the provider owner; fail before model work.
        if (checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            != PackageManager.PERMISSION_GRANTED) {
            send(session, 104, error = "URI_PERMISSION_REQUIRED"); return
        }
        active = session
        session.death = IBinder.DeathRecipient { handler.post { session.job?.cancel() } }
        try { reply.binder.linkToDeath(session.death!!, 0) }
        catch (_: RemoteException) { active = null; return }
        session.job = scope.launch(start = CoroutineStart.LAZY) {
            val started = SystemClock.elapsedRealtime()
            var previous = ""
            var sentAt = 0L
            var chunks = 0
            try {
                send(session, 101)
                Log.i("LocalAsrStream", "started; mode=ADVANCED")
                val text = engine.transcribe(uri) { partial ->
                    require(partial.length <= 100_000) { "RESULT_TOO_LONG" }
                    val now = SystemClock.elapsedRealtime()
                    if (partial.isNotBlank() && partial != previous && now - sentAt >= 150) {
                        send(session, 102, text = partial)
                        previous = partial; sentAt = now; chunks++
                    }
                }
                require(text.length <= 100_000) { "RESULT_TOO_LONG" }
                send(session, 103, text = text)
                Log.i("LocalAsrStream", "completed; partials=$chunks; elapsed_ms=${SystemClock.elapsedRealtime()-started}")
            } catch (e: TimeoutCancellationException) {
                sendQuietly(session, 104, "TIMEOUT")
            } catch (e: CancellationException) {
                sendQuietly(session, 105, "CANCELLED")
                throw e
            } catch (e: Exception) {
                sendQuietly(session, 104, e.javaClass.simpleName)
                Log.w("LocalAsrStream", "failed; type=${e.javaClass.simpleName}")
            } finally {
                runCatching { reply.binder.unlinkToDeath(session.death!!, 0) }
                if (active === session) active = null
            }
        }
        session.job!!.start()
    }
    private fun send(s: Session, type: Int, text: String? = null, error: String? = null) {
        s.reply.send(Message.obtain().apply {
            what = type
            data = Bundle().apply {
                putString("request_id", s.id); putString("engine", "google_advanced")
                putInt("sequence", ++s.sequence)
                if (text != null) putString("text", text)
                if (error != null) putString("error", error)
            }
        })
    }
    private fun sendQuietly(s: Session, type: Int, error: String) {
        runCatching { send(s, type, error = error) }
    }
    override fun onUnbind(intent: Intent?): Boolean { active?.job?.cancel(); return false }
    override fun onDestroy() {
        val job = active?.job
        scope.cancel()
        // Release the ML Kit client only after cancellation has closed the audio session.
        CoroutineScope(Dispatchers.Main).launch { job?.join(); engine.close() }
        super.onDestroy()
    }
}
