package dev.local.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** Synthetic fixture generator. Called only by the debug test entry point. */
internal object LocalTestSpeech {
    const val PHRASE = "Привет. Это проверка локальной расшифровки голосового сообщения. Встречаемся завтра в десять утра возле метро."

    suspend fun create(context: Context, output: File): String = suspendCancellableCoroutine { cont ->
        var engine: TextToSpeech? = null
        fun fail(message: String) {
            engine?.shutdown()
            if (cont.isActive) cont.resumeWithException(IllegalStateException(message))
        }
        engine = TextToSpeech(context, { status ->
            val tts = engine
            if (status != TextToSpeech.SUCCESS || tts == null) {
                fail("Тестовый синтез речи недоступен")
            } else {
                val voice = tts.voices?.filter {
                    it.locale.language == "ru" && !it.isNetworkConnectionRequired &&
                        "notInstalled" !in it.features.orEmpty()
                }?.maxByOrNull { it.quality }
                if (voice == null) fail("Не найден установленный локальный русский голос Google")
                else {
                    tts.voice = voice
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) = Unit
                        override fun onDone(id: String?) {
                            tts.shutdown()
                            if (cont.isActive) cont.resume(voice.name)
                        }
                        @Deprecated("Required by Android")
                        override fun onError(id: String?) { fail("Ошибка тестового синтеза речи") }
                        override fun onError(id: String?, code: Int) { fail("Ошибка синтеза речи: $code") }
                    })
                    if (tts.synthesizeToFile(PHRASE, Bundle(), output, "local-asr-fixture") != TextToSpeech.SUCCESS)
                        fail("Google TTS отклонил тестовый синтез")
                }
            }
        }, "com.google.android.tts")
        cont.invokeOnCancellation { engine?.shutdown() }
    }
}
