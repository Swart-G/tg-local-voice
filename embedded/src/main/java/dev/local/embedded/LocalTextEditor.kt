package dev.local.embedded

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.*
import kotlinx.coroutines.withTimeout
import java.io.Closeable

/** No HTTP client, fallback model, history, tools, or automatic edit of the source transcript. */
class LocalTextEditor : Closeable {
    private val model = Generation.getClient()

    suspend fun edit(source: String, mode: String, notice: () -> Unit, partial: (String) -> Unit): String {
        require(mode == "normalize" || mode == "summarize") { "INVALID_TEXT_MODE" }
        require(source.isNotBlank() && source.length <= 12_000) { "TEXT_TOO_LONG" }
        when (withTimeout(30_000) { model.checkStatus() }) {
            FeatureStatus.AVAILABLE -> Unit
            FeatureStatus.DOWNLOADABLE -> {
                notice()
                withTimeout(10 * 60_000L) {
                    model.download().collect { if (it is DownloadStatus.DownloadFailed) throw it.e }
                }
            }
            else -> error("TEXT_MODEL_UNAVAILABLE")
        }
        check(withTimeout(30_000) { model.isSystemPromptAvailable() }) { "SYSTEM_PROMPT_UNAVAILABLE" }
        return process(source, mode, partial)
    }

    private suspend fun process(source: String, mode: String, partial: (String) -> Unit, depth: Int = 0): String {
        check(depth <= 4) { "SUMMARY_TOO_LONG" }
        val chunks = TextEditPolicy.chunks(source)
        val completed = mutableListOf<String>()
        for (chunk in chunks) {
            val request = generateContentRequest(SystemInstruction(TextEditPolicy.instruction(mode)), TextPart(chunk)) {
                temperature = 0.1f
                seed = 17
                topK = 8
                candidateCount = 1
                maxOutputTokens = if (mode == "summarize") 512 else 1800
            }
            val count = withTimeout(30_000) { model.countTokens(request).totalTokens }
            require(count <= 2200) { "TEXT_CONTEXT_TOO_LONG" }
            var generated = ""
            var finish: Int? = null
            withTimeout(120_000) {
                model.generateContentStream(request).collect { event ->
                    val candidate = event.candidates.firstOrNull() ?: return@collect
                    generated += candidate.text
                    require(generated.length <= 10_000) { "TEXT_OUTPUT_TOO_LONG" }
                    candidate.finishReason?.let { finish = it }
                    if (generated.isNotBlank()) partial((completed + generated).joinToString("\n\n"))
                }
            }
            check(finish == Candidate.FinishReason.STOP) { "TEXT_INCOMPLETE" }
            completed += TextEditPolicy.validate(chunk, generated, mode)
        }
        val merged = completed.joinToString("\n\n")
        if (mode == "summarize" && chunks.size > 1) {
            check(merged.length < source.length) { "SUMMARY_NOT_SHORTER" }
            // Merge chunk summaries so a long transcript still has one concise result.
            return TextEditPolicy.validate(source, process(merged, mode, partial, depth + 1), mode)
        }
        return merged
    }

    override fun close() = model.close()
}
