package dev.local.voice

import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import android.widget.*
import dev.local.asr.GoogleLocalTranscriber
import java.io.File
import kotlinx.coroutines.*

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var engine: GoogleLocalTranscriber
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var detail: TextView
    private lateinit var run: Button
    private lateinit var download: Button
    private lateinit var pick: Button
    private lateinit var stop: Button
    private var source: Uri? = null
    private var task: Job? = null
    private var modelReady = false
    private var latestStatus = "unknown"
    private val diagnostics = StringBuilder()
    private var bridgeRequest: String? = null
    private var bridgeAutoStart = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        engine = GoogleLocalTranscriber(applicationContext)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(padding + bars.left, padding + bars.top,
                    padding + bars.right, padding + bars.bottom)
                insets
            }
        }
        fun label(text: String, size: Float = 16f) = TextView(this).apply {
            this.text = text; textSize = size; setPadding(0, 12, 0, 12)
            layout.addView(this)
        }
        label("Голосовое → текст", 26f).setTypeface(null, Typeface.BOLD)
        label("Google Gemini Nano · локально · русский")
        status = label("Проверка доступности модели…")
        detail = label("Только Advanced, без облачного fallback. На тестовом S26 Ultra подтверждён QNN/Hexagon HTP; API не сообщает backend для каждого запуска.", 13f)
        fun button(text: String, action: () -> Unit) = Button(this).apply {
            this.text = text; setOnClickListener { action() }; layout.addView(this)
        }
        button("Проверить модель") { checkModel() }
        download = button("Загрузить модель") { downloadModel() }.apply { isEnabled = false }
        pick = button("Выбрать аудиофайл") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "audio/*"; addCategory(Intent.CATEGORY_OPENABLE)
            }, 1)
        }
        run = button("Расшифровать") { transcribe() }.apply { isEnabled = false }
        stop = button("Остановить") {
            cancelOperation()
        }.apply { isEnabled = false }
        transcript = label("Поделитесь голосовым из Telegram с этим приложением или выберите файл.")
        transcript.setTextIsSelectable(true)
        button("Копировать текст") {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("Расшифровка", transcript.text))
            Toast.makeText(this, "Текст скопирован", Toast.LENGTH_SHORT).show()
        }
        setContentView(ScrollView(this).apply { addView(layout) })
        source = if (intent.action == Intent.ACTION_SEND)
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else null
        if (intent.action == "dev.local.voice.TRANSCRIBE_V1") {
            val id = intent.getStringExtra("request_id")
            val uri = intent.data
            if (callingActivity == null || id == null ||
                !id.matches(Regex("[a-zA-Z0-9-]{16,80}")) || uri?.scheme != "content") {
                setResult(RESULT_CANCELED)
                finish()
                return
            }
            bridgeRequest = id
            bridgeAutoStart = true
            source = uri
        }
        if (source != null) transcript.text = "Аудиофайл получен. Нажмите «Расшифровать»."
        record("engine=Google ML Kit Advanced; language=ru-RU; npu=unverified")
        record("debug_sample_requested=${intent.getBooleanExtra("run_sample", false)}")
        if (BuildConfig.DEBUG && intent.getBooleanExtra("synthesize_sample", false)) {
            intent.removeExtra("synthesize_sample")
            task = scope.launch {
                busy(true)
                try {
                    val voice = withTimeout(30_000) { LocalTestSpeech.create(applicationContext, File(filesDir, "sample.wav")) }
                    record("synthetic_fixture_created; voice=$voice; network_required=false")
                    intent.putExtra("run_sample", true)
                    intent.putExtra("sample_file", "sample.wav")
                } catch (e: Exception) { fail(e) }
                finally { busy(false) }
                task = null
                checkModel()
            }
        } else checkModel()
    }

    private fun checkModel() {
        if (task?.isActive == true) return
        task = scope.launch {
            busy(true)
            modelReady = false
            latestStatus = "unknown"
            try {
                val value = engine.status()
                latestStatus = value.name
                modelReady = value == GoogleLocalTranscriber.Status.AVAILABLE
                status.text = when (value) {
                    GoogleLocalTranscriber.Status.AVAILABLE -> "Модель готова"
                    GoogleLocalTranscriber.Status.DOWNLOADABLE -> "Нужно загрузить модель"
                    GoogleLocalTranscriber.Status.DOWNLOADING -> "AICore загружает модель. Проверьте позже."
                    GoogleLocalTranscriber.Status.UNAVAILABLE -> "Gemini Nano Advanced недоступен на этой конфигурации"
                }
                record("feature_status=$value")
            } catch (e: TimeoutCancellationException) { fail(e) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e) }
            finally { busy(false) }
            if (modelReady && bridgeAutoStart) {
                bridgeAutoStart = false
                task = null
                transcribe()
                return@launch
            }
            // Debug-only reproducible test, using app-owned files, never arbitrary paths.
            if (BuildConfig.DEBUG && modelReady && intent.getBooleanExtra("run_sample", false)) {
                intent.removeExtra("run_sample")
                val name = intent.getStringExtra("sample_file")
                    ?.takeIf { it in setOf("sample.ogg", "sample.wav", "sample.pcm") } ?: "sample.ogg"
                val sample = File(filesDir, name)
                record("debug_sample_file=$name; exists=${sample.exists()}")
                if (sample.exists()) { source = Uri.fromFile(sample); task = null; transcribe() }
            }
        }
    }

    private fun downloadModel() {
        if (task?.isActive == true) return
        task = scope.launch {
            busy(true)
            try {
                engine.download { done, total ->
                    status.text = "Загрузка модели: ${(done ?: 0) / 1024 / 1024} МБ" +
                        (total?.let { " / ${it / 1024 / 1024} МБ" } ?: "")
                }
                record("model_download_completed")
            } catch (e: TimeoutCancellationException) { fail(e) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e) }
            finally { busy(false) }
            task = null; checkModel()
        }
    }

    private fun transcribe() {
        val uri = source ?: return
        if (task?.isActive == true || !modelReady) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Google требует разрешение «Микрофон» даже для обработки файла. Приложение не записывает звук."
            record("waiting_for_record_audio_permission")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
            return
        }
        task = scope.launch {
            busy(true)
            transcript.text = ""
            status.text = "Распознавание…"
            val started = SystemClock.elapsedRealtime()
            record("inference_start; mode=ADVANCED")
            try {
                val text = if (uri.scheme == "file") {
                    engine.transcribe(File(requireNotNull(uri.path))) { transcript.text = it }
                } else engine.transcribe(uri) { transcript.text = it }
                transcript.text = text
                val elapsed = SystemClock.elapsedRealtime() - started
                status.text = "Готово за ${elapsed / 1000.0} с"
                record("inference_success; elapsed_ms=$elapsed; text_characters=${text.length}")
                if (BuildConfig.DEBUG && uri.scheme == "file")
                    File(filesDir, "sample-result.txt").writeText(text)
                if (bridgeRequest != null) {
                    check(text.length <= 100_000) { "Результат слишком длинный для возврата в клиент." }
                    setResult(RESULT_OK, Intent().putExtra("request_id", bridgeRequest)
                        .putExtra("text", text).putExtra("engine", "google_advanced"))
                    finish()
                }
            } catch (e: TimeoutCancellationException) { fail(e) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail(e) }
            finally { busy(false) }
        }
    }

    private fun busy(value: Boolean) {
        pick.isEnabled = !value
        run.isEnabled = !value && modelReady && source != null
        download.isEnabled = !value && latestStatus == "DOWNLOADABLE"
        stop.isEnabled = value
    }
    private fun cancelOperation() {
        val current = task ?: return
        stop.isEnabled = false
        current.cancel()
        scope.launch {
            current.join()
            busy(false)
            status.text = "Остановлено"
            record("operation_cancelled")
            if (bridgeRequest != null) finish()
        }
    }
    private fun fail(e: Exception) {
        status.text = "Ошибка: ${e.message}"
        record("error=${e.javaClass.name}: ${e.message}")
        Log.e("LocalAsr", "Local ASR operation failed", e)
        if (bridgeRequest != null) {
            setResult(RESULT_CANCELED, Intent().putExtra("request_id", bridgeRequest)
                .putExtra("error", "Распознавание не выполнено: ${e.javaClass.simpleName}"))
            finish()
        }
    }
    private fun record(line: String) {
        if (!BuildConfig.DEBUG) return
        val message = "${System.currentTimeMillis()} $line"
        Log.i("LocalAsr", message)
        diagnostics.appendLine(message)
        File(filesDir, "diagnostics.txt").writeText(diagnostics.toString())
    }
    @Deprecated("Activity result bridge for the minimal diagnostic UI")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && resultCode == RESULT_OK) {
            source = data?.data
            transcript.text = "Аудиофайл выбран. Нажмите «Расшифровать»."
            busy(false)
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) transcribe()
            else {
                status.text = "Разрешение не выдано. Google не запустил распознавание."
                record("record_audio_permission_denied")
            }
        }
    }
    override fun onDestroy() {
        val current = task
        current?.cancel()
        scope.launch {
            current?.join()
            engine.close()
            scope.cancel()
        }
        super.onDestroy()
    }
}
