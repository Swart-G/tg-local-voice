package dev.local.embedded

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import android.media.MediaCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Remux the first audio track; never decode frames or re-encode the voice. */
object VideoAudio {
    suspend fun extract(input: File, output: File) = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(input.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("NO_AUDIO_TRACK")
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val writer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            val destination = writer.addTrack(format)
            writer.start()
            started = true
            val capacity = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE))
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(64 * 1024, 8 * 1024 * 1024)
                else 1024 * 1024
            val buffer = ByteBuffer.allocateDirect(capacity)
            val info = MediaCodec.BufferInfo()
            var samples = 0
            while (true) {
                coroutineContext.ensureActive()
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                require(size <= capacity) { "AUDIO_SAMPLE_TOO_LARGE" }
                info.set(0, size, extractor.sampleTime, if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                writer.writeSampleData(destination, buffer, info)
                samples++
                if (!extractor.advance()) break
            }
            require(samples > 0) { "NO_AUDIO_SAMPLES" }
            writer.stop()
            started = false
            Unit
        } catch (error: Throwable) {
            output.delete()
            throw error
        } finally {
            if (started) runCatching { muxer?.stop() }
            muxer?.release()
            extractor.release()
        }
    }
}
