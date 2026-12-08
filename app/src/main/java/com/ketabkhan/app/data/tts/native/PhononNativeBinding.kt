package com.ketabkhan.app.data.tts.`native`

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

/**
 * High-level timings returned by ptts_speak.
 */
data class PhononSynthesisResult(
  val frames: Int,
  val samples: Long,
  val ttfaMs: Double,
  val totalMs: Double,
) {
  val audioDurationMs: Double
    get() = if (samples > 0) (samples.toDouble() / 24_000.0) * 1000.0 else 0.0

  val realTimeFactor: Double
    get() = if (audioDurationMs > 0.0) totalMs / audioDurationMs else 0.0

  val speedMultiplier: Double
    get() = if (totalMs > 0.0 && audioDurationMs > 0.0) audioDurationMs / totalMs else 0.0
}

/**
 * Abstraction over Phonon C API functions defined in upstream include/ptts.h at tag v0.8.1.
 * Allows pure unit testing without requiring libptts_ffi.so present on the dev machine.
 */
interface PhononNativeInterface {
  fun pttsNew(dir: String, unit: Int, lang: String): Pointer?
  fun pttsSpeak(
    handle: Pointer,
    text: String,
    onAudio: (FloatArray) -> Boolean,
  ): PhononSynthesisResult
  fun pttsVoices(handle: Pointer): List<String>
  fun pttsSetVoice(handle: Pointer, name: String): Boolean
  fun pttsSetLanguage(handle: Pointer, lang: String): Boolean
  fun pttsLanguages(handle: Pointer): List<String>
  fun pttsSetTemperature(handle: Pointer, temperature: Float): Boolean
  fun pttsSetSeed(handle: Pointer, seed: Long)
  fun pttsLastError(handle: Pointer?): String?
  fun pttsFree(handle: Pointer)
}

/**
 * Direct JNA binding to libptts_ffi.so conforming to upstream ptts.h.
 */
class JnaPhononNativeBinding internal constructor(
  private val lib: RawPhononLib,
) : PhononNativeInterface {

  /**
   * Structure matching C PttsResult in ptts.h.
   * size_t is 64-bit (Long) on arm64-v8a and x86_64.
   */
  @Structure.FieldOrder("frames", "samples", "ttfaMs", "totalMs")
  open class PttsResultStruct : Structure() {
    @JvmField var frames: Int = 0
    @JvmField var samples: Long = 0
    @JvmField var ttfaMs: Double = 0.0
    @JvmField var totalMs: Double = 0.0
  }

  /**
   * C bool is 1 byte, represented as Byte in JNA to prevent 4-byte misalignment.
   */
  @Suppress("FunctionName")
  interface RawPhononLib : Library {
    fun ptts_new(dir: String, unit: Int, lang: String): Pointer?
    fun ptts_speak(h: Pointer, text: String, cb: RawFrameCallback, user: Pointer?, out: PttsResultStruct): Byte
    fun ptts_voices(h: Pointer): Pointer?
    fun ptts_set_voice(h: Pointer, name: String): Byte
    fun ptts_set_language(h: Pointer, lang: String): Byte
    fun ptts_languages(h: Pointer): Pointer?
    fun ptts_set_temperature(h: Pointer, temperature: Float): Byte
    fun ptts_set_seed(h: Pointer, seed: Long)
    fun ptts_last_error(h: Pointer?): String?
    fun ptts_free(h: Pointer)

    fun interface RawFrameCallback : Callback {
      fun invoke(pcm: Pointer?, n: Long, user: Pointer?): Byte
    }
  }

  override fun pttsNew(dir: String, unit: Int, lang: String): Pointer? {
    return lib.ptts_new(dir, unit, lang)
  }

  override fun pttsSpeak(
    handle: Pointer,
    text: String,
    onAudio: (FloatArray) -> Boolean,
  ): PhononSynthesisResult {
    var callbackError: Throwable? = null
    val frameCallback = RawPhononLib.RawFrameCallback { pcm, n, _ ->
      try {
        val count = n.toInt()
        val keepGoing = if (pcm != null && count > 0) {
          val floats = pcm.getFloatArray(0, count)
          onAudio(floats)
        } else {
          true
        }
        if (keepGoing) 1.toByte() else 0.toByte()
      } catch (t: Throwable) {
        callbackError = t
        0.toByte()
      }
    }

    val resultStruct = PttsResultStruct()
    val ok = lib.ptts_speak(handle, text, frameCallback, null, resultStruct)

    callbackError?.let { throw it }
    if (ok.toInt() == 0) {
      val err = lib.ptts_last_error(handle) ?: "خطای ناشناخته در سنتز صوتی Phonon"
      throw IllegalStateException(err)
    }

    return PhononSynthesisResult(
      frames = resultStruct.frames,
      samples = resultStruct.samples,
      ttfaMs = resultStruct.ttfaMs,
      totalMs = resultStruct.totalMs,
    )
  }

  override fun pttsVoices(handle: Pointer): List<String> {
    val block = lib.ptts_voices(handle) ?: return emptyList()
    return parseNulSeparatedStrings(block)
  }

  override fun pttsSetVoice(handle: Pointer, name: String): Boolean {
    return lib.ptts_set_voice(handle, name).toInt() != 0
  }

  override fun pttsSetLanguage(handle: Pointer, lang: String): Boolean {
    return lib.ptts_set_language(handle, lang).toInt() != 0
  }

  override fun pttsLanguages(handle: Pointer): List<String> {
    val block = lib.ptts_languages(handle) ?: return emptyList()
    return parseNulSeparatedStrings(block)
  }

  override fun pttsSetTemperature(handle: Pointer, temperature: Float): Boolean {
    return lib.ptts_set_temperature(handle, temperature).toInt() != 0
  }

  override fun pttsSetSeed(handle: Pointer, seed: Long) {
    lib.ptts_set_seed(handle, seed)
  }

  override fun pttsLastError(handle: Pointer?): String? {
    return lib.ptts_last_error(handle)
  }

  override fun pttsFree(handle: Pointer) {
    lib.ptts_free(handle)
  }

  private fun parseNulSeparatedStrings(block: Pointer): List<String> {
    val names = mutableListOf<String>()
    var offset = 0L
    while (true) {
      val name = block.getString(offset, "UTF-8")
      if (name.isNullOrEmpty()) break
      names += name
      offset += name.toByteArray(Charsets.UTF_8).size + 1L
    }
    return names
  }

  companion object {
    fun load(): JnaPhononNativeBinding {
      val options = mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")
      val raw = Native.load("ptts_ffi", RawPhononLib::class.java, options)
      return JnaPhononNativeBinding(raw)
    }
  }
}
