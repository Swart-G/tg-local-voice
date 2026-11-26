package dev.local.asr

import android.content.Context
import android.net.Uri
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import java.io.Closeable
import java.io.File
import java.util.Locale
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Gemini Nano via AICore. No cloud or MODE_BASIC fallback exists in this adapter.
 * Advanced is a model selection, not proof that every operation executes on NPU.
 * Hardware execution must be verified on the target device separately.
 */
class GoogleLocalTranscriber(private val context: Context) : Closeable {
    enum class Status { AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }
    // Serialize separate activity instances as well as calls on one adapter.
    companion object { private val mutex = Mutex() }
    private val client = SpeechRecognition.getClient(speechRecognizerOptions {
        locale = Locale.forLanguageTag("ru-RU")
        preferredMode = SpeechRecognizerOptions.Mode.MODE_ADVANCED
    })

    suspend fun status(): Status = mutex.withLock {
        when (withTimeout(30_000) { client.checkStatus() }) {
            FeatureStatus.AVAILABLE -> Status.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> Status.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> Status.DOWNLOADING
            else -> Status.UNAVAILABLE
        }
    }

    suspend fun download(progress: (Long?, Long?) -> Unit) = mutex.withLock {
        var total: Long? = null
        withTimeout(15 * 60_000L) {
            client.download().collect { event ->
                when (event) {
                    is DownloadStatus.DownloadStarted -> {
                        total = event.bytesToDownload
                        progress(0, total)
                    }
                    is DownloadStatus.DownloadProgress -> progress(event.totalBytesDownloaded, total)
                    is DownloadStatus.DownloadFailed -> throw event.e
                    is DownloadStatus.DownloadCompleted -> progress(total, total)
                }
            }
        }
    }

    suspend fun transcribe(uri: Uri, partial: (String) -> Unit = {}): String =
        recognize({ AudioSource.fromUri(context, uri) }, partial)

    suspend fun transcribe(file: File, partial: (String) -> Unit = {}): String =
        recognize({ AudioSource.fromFile(file) }, partial)

    private suspend fun recognize(source: () -> AudioSource, partial: (String) -> Unit): String =
        mutex.withLock {
            check(withTimeout(30_000) { client.checkStatus() } == FeatureStatus.AVAILABLE) {
                "Gemini Nano Advanced недоступен. Переход на другой движок отключён."
            }
            val audio = source()
            val finalText = mutableListOf<String>()
            var completed = false
            try {
                withTimeout(10 * 60_000L) {
                    client.startRecognition(speechRecognizerRequest { audioSource = audio })
                        .collect { event ->
                            when (event) {
                                is SpeechRecognizerResponse.PartialTextResponse ->
                                    partial((finalText + event.text).joinToString(" "))
                                is SpeechRecognizerResponse.FinalTextResponse -> {
                                    if (event.text.isNotBlank()) finalText += event.text
                                    partial(finalText.joinToString(" "))
                                }
                                is SpeechRecognizerResponse.ErrorResponse -> throw event.e
                                is SpeechRecognizerResponse.CompletedResponse -> completed = true
                                else -> Unit
                            }
                        }
                }
                check(completed) { "Поток распознавания прерван до завершения." }
                finalText.joinToString(" ").trim().also {
                    check(it.isNotEmpty()) { "Модель завершила обработку без распознанного текста." }
                }
            } finally {
                try {
                    if (!completed) withContext(NonCancellable) {
                        // Release the system session before another file may acquire the mutex.
                        runCatching { withTimeout(5_000) { client.stopRecognition() } }
                    }
                } finally { audio.close() }
            }
        }

    override fun close() { client.close() }
}

