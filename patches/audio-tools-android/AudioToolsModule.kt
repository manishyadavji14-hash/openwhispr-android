package expo.modules.audiotools

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import expo.modules.kotlin.exception.CodedException
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Android counterpart of the iOS AudioTools.transcodeToWav: decodes any audio file
 * MediaCodec supports (the app records AAC .m4a on Android) into the 16 kHz mono
 * 16-bit PCM WAV that whisper.rn requires.
 */
class AudioToolsModule : Module() {
  override fun definition() = ModuleDefinition {
    Name("AudioTools")

    AsyncFunction("transcodeToWav") { inputUri: String ->
      val input = toFile(inputUri)
      if (!input.exists()) throw TranscodeException("Audio file not found: ${input.path}")
      val cacheDir = appContext.reactContext?.cacheDir ?: input.parentFile
      val output = File(cacheDir, "audiotools-${UUID.randomUUID()}.wav")
      try {
        val samples = Transcoder.decodeToWav(input, output)
        mapOf("uri" to Uri.fromFile(output).toString(), "durationMs" to samples * 1000.0 / TARGET_RATE)
      } catch (e: Throwable) {
        output.delete()
        throw if (e is CodedException) e else TranscodeException("Could not convert audio: ${e.message}", e)
      }
    }

    AsyncFunction("cleanup") { uris: List<String> ->
      uris.forEach { runCatching { toFile(it).delete() } }
    }
  }

  private fun toFile(uri: String): File =
    if (uri.startsWith("file:")) File(Uri.parse(uri).path ?: uri.removePrefix("file://")) else File(uri)
}

internal const val TARGET_RATE = 16000

internal class TranscodeException(message: String, cause: Throwable? = null) :
  CodedException("ERR_AUDIO_TRANSCODE", message, cause)

internal object Transcoder {
  /** Returns the number of 16 kHz samples written. */
  fun decodeToWav(input: File, output: File): Long {
    val extractor = MediaExtractor()
    extractor.setDataSource(input.path)
    val track = (0 until extractor.trackCount).firstOrNull {
      extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
    } ?: run { extractor.release(); throw TranscodeException("No audio track in file") }
    extractor.selectTrack(track)
    val inFormat = extractor.getTrackFormat(track)
    val mime = inFormat.getString(MediaFormat.KEY_MIME)!!

    val codec = MediaCodec.createDecoderByType(mime)
    codec.configure(inFormat, null, null, 0)
    codec.start()

    var channels = inFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)
    var sampleRate = inFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
    var pcmFloat = false

    val out = BufferedOutputStream(FileOutputStream(output), 1 shl 16)
    out.write(ByteArray(44)) // header placeholder, patched below
    val resampler = Resampler(out)
    resampler.setInputRate(sampleRate)

    val info = MediaCodec.BufferInfo()
    var inputDone = false
    var outputDone = false
    try {
      while (!outputDone) {
        if (!inputDone) {
          val inIndex = codec.dequeueInputBuffer(10_000)
          if (inIndex >= 0) {
            val buf = codec.getInputBuffer(inIndex)!!
            val size = extractor.readSampleData(buf, 0)
            if (size < 0) {
              codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
              inputDone = true
            } else {
              codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
              extractor.advance()
            }
          }
        }
        val outIndex = codec.dequeueOutputBuffer(info, 10_000)
        when {
          outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
            val f = codec.outputFormat
            channels = f.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels)
            sampleRate = f.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
            pcmFloat = f.getIntegerOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
              AudioFormat.ENCODING_PCM_FLOAT
            resampler.setInputRate(sampleRate)
          }
          outIndex >= 0 -> {
            if (info.size > 0) {
              val buf = codec.getOutputBuffer(outIndex)!!
              buf.position(info.offset)
              buf.limit(info.offset + info.size)
              feed(buf.slice().order(ByteOrder.LITTLE_ENDIAN), channels, pcmFloat, resampler)
            }
            codec.releaseOutputBuffer(outIndex, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
          }
        }
      }
    } finally {
      runCatching { codec.stop() }
      codec.release()
      extractor.release()
      out.flush()
      out.close()
    }

    val written = resampler.written
    if (written == 0L) throw TranscodeException("Recording contained no audio")
    writeHeader(output, written)
    return written
  }

  private fun feed(buf: ByteBuffer, channels: Int, pcmFloat: Boolean, r: Resampler) {
    val ch = channels.coerceAtLeast(1)
    if (pcmFloat) {
      val fb = buf.asFloatBuffer()
      while (fb.remaining() >= ch) {
        var sum = 0f
        repeat(ch) { sum += fb.get() }
        r.push(sum / ch)
      }
    } else {
      val sb = buf.asShortBuffer()
      while (sb.remaining() >= ch) {
        var sum = 0f
        repeat(ch) { sum += sb.get() / 32768f }
        r.push(sum / ch)
      }
    }
  }

  private fun writeHeader(file: File, samples: Long) {
    val dataSize = samples * 2
    val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    h.put("RIFF".toByteArray()); h.putInt((36 + dataSize).toInt())
    h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray())
    h.putInt(16); h.putShort(1); h.putShort(1)
    h.putInt(TARGET_RATE); h.putInt(TARGET_RATE * 2); h.putShort(2); h.putShort(16)
    h.put("data".toByteArray()); h.putInt(dataSize.toInt())
    RandomAccessFile(file, "rw").use { it.seek(0); it.write(h.array()) }
  }

  private fun MediaFormat.getIntegerOrDefault(key: String, def: Int) =
    if (containsKey(key)) getInteger(key) else def
}

/**
 * Streaming box-filter downsampler: each output sample averages the input
 * samples in its time window, which also low-passes before decimation.
 * Falls back to sample-and-hold when upsampling (input below 16 kHz).
 */
internal class Resampler(private val out: BufferedOutputStream) {
  private var step = 1.0 // input samples per output sample
  private var pos = 0.0 // input position within the current output window
  private var acc = 0.0
  private var count = 0
  private var last = 0f
  var written = 0L
    private set

  fun setInputRate(rate: Int) {
    step = rate.coerceAtLeast(1).toDouble() / TARGET_RATE
  }

  fun push(sample: Float) {
    last = sample
    acc += sample
    count++
    pos += 1.0
    while (pos >= step) {
      emit(if (count > 0) (acc / count).toFloat() else last)
      acc = 0.0
      count = 0
      pos -= step
    }
  }

  private fun emit(v: Float) {
    val s = (v.coerceIn(-1f, 1f) * 32767f).toInt()
    out.write(s and 0xff)
    out.write((s shr 8) and 0xff)
    written++
  }
}
