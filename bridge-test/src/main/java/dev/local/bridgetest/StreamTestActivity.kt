package dev.local.bridgetest

import android.app.Activity
import android.content.*
import android.os.*
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import org.json.JSONObject

/** Synthetic cross-UID stream check. Does not start the companion Activity. */
class StreamTestActivity : Activity() {
    private val token = UUID.randomUUID().toString()
    private val handler = Handler(Looper.getMainLooper())
    private var remote: Messenger? = null
    private var bound = false
    private var partials = 0
    private var lastSequence = 0
    private var firstPartial = 0L
    private var started = 0L
    private var paused = false
    private var done = false
    private lateinit var uri: android.net.Uri
    private val reply = Messenger(Handler(Looper.getMainLooper()) { m ->
        val data = m.data
        check(data.getString("request_id") == token)
        check(data.getString("engine") == "google_advanced")
        check(data.getInt("sequence") > lastSequence)
        lastSequence = data.getInt("sequence")
        if (m.what == 102) {
            partials++
            if (firstPartial == 0L) firstPartial = SystemClock.elapsedRealtime() - started
            if (intent.getBooleanExtra("cancel", false)) send(2)
        }
        if (m.what in 103..105) {
            done = true
            val result = JSONObject().put("type", m.what).put("partials", partials)
                .put("first_partial_ms", firstPartial).put("elapsed_ms", SystemClock.elapsedRealtime()-started)
                .put("activity_paused", paused).put("error", data.getString("error"))
                .put("text", data.getString("text"))
            File(filesDir, "stream-result.json").writeText(result.toString(2))
            setContentView(TextView(this).apply { text = result.toString(2) })
            cleanup()
        }
        true
    })
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            remote = Messenger(binder); send(1)
        }
        override fun onServiceDisconnected(name: ComponentName) { remote = null }
    }
    private fun send(type: Int) {
        remote?.send(Message.obtain().apply {
            what = type; replyTo = reply
            data = Bundle().apply { putString("request_id", token); putString("uri", uri.toString()) }
        })
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(TextView(this).apply { text = "Потоковая проверка без открытия companion" })
        File(filesDir, "stream-result.json").delete()
        val folder = File(filesDir, "fixtures").apply { mkdirs() }
        val file = File(folder, "stream.ogg")
        if (intent.getBooleanExtra("invalid", false)) file.writeText("invalid audio")
        else assets.open(if (intent.getBooleanExtra("cancel", false)) "long.ogg" else "sample.ogg")
            .use { input -> file.outputStream().use { input.copyTo(it) } }
        uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
        // Explicit grants live until the terminal response or Activity destruction.
        revokeUriPermission("dev.local.voice", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (!intent.getBooleanExtra("no_grant", false))
            grantUriPermission("dev.local.voice", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        started = SystemClock.elapsedRealtime()
        bound = bindService(Intent("dev.local.voice.STREAM_V2").apply {
            setClassName("dev.local.voice", "dev.local.voice.TranscriptionService")
        }, connection, BIND_AUTO_CREATE or BIND_INCLUDE_CAPABILITIES)
        check(bound)
    }
    override fun onPause() { if (!done) paused = true; super.onPause() }
    private fun cleanup() {
        if (bound) { unbindService(connection); bound = false }
        if (::uri.isInitialized) revokeUriPermission("dev.local.voice", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    override fun onDestroy() { if (!done) send(2); cleanup(); super.onDestroy() }
}
