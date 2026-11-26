package dev.local.bridgetest

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import org.json.JSONObject

/** Separate UID exercises URI grants and activity-result transport, never private chat data. */
class BridgeTestActivity : Activity() {
    private lateinit var token: String
    private var started = 0L
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(TextView(this).apply { text = "Проверка передачи синтетического OGG" })
        token = state?.getString("token") ?: UUID.randomUUID().toString()
        started = state?.getLong("started") ?: SystemClock.elapsedRealtime()
        if (state != null) return
        File(filesDir, "result.json").delete()
        val folder = File(filesDir, "fixtures").apply { mkdirs() }
        val file = File(folder, "sample.ogg")
        if (intent.getBooleanExtra("invalid", false)) file.writeText("invalid audio")
        else assets.open(if (intent.getBooleanExtra("long_sample", false)) "long.ogg" else "sample.ogg")
            .use { input -> file.outputStream().use { input.copyTo(it) } }
        val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
        startActivityForResult(Intent("dev.local.voice.TRANSCRIBE_V1").apply {
            setClassName("dev.local.voice", "dev.local.voice.MainActivity")
            setDataAndType(uri, "audio/ogg")
            clipData = ClipData.newRawUri("fixture", uri)
            if (!intent.getBooleanExtra("no_grant", false)) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra("request_id", token)
        }, 29641)
    }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("token", token)
        out.putLong("started", started)
        super.onSaveInstanceState(out)
    }
    @Deprecated("Deliberately tests the plugin's activity-result contract")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 29641) return
        val result = JSONObject().put("result_code", resultCode)
            .put("token_matches", data?.getStringExtra("request_id") == token)
            .put("engine", data?.getStringExtra("engine"))
            .put("text", data?.getStringExtra("text"))
            .put("error", data?.getStringExtra("error"))
            .put("elapsed_ms", SystemClock.elapsedRealtime() - started)
        File(filesDir, "result.json").writeText(result.toString(2))
        setContentView(TextView(this).apply { text = result.toString(2) })
    }
}
