package com.ketabkhan.app.data.tts.`native`

import android.content.ComponentCallbacks2
import android.content.Context
import com.ketabkhan.app.data.model.TtsModelRepository
import com.ketabkhan.app.domain.tts.TtsEngine
import com.ketabkhan.app.domain.tts.UnavailableTtsEngine

/**
 * Application-level provider and holder for the active TtsEngine.
 * Chooses between [PhononTtsEngine] (when the native library is available)
 * and [UnavailableTtsEngine] (when the native library is missing).
 * Releases native memory when the OS signals low memory (onTrimMemory).
 */
object TtsEngineProvider {

  @Volatile
  private var activeEngine: TtsEngine? = null

  @Volatile
  private var isPhononEngineActive: Boolean = false

  fun getOrCreate(
    context: Context,
    modelRepository: TtsModelRepository,
  ): TtsEngine {
    val existing = activeEngine
    if (existing != null) {
      val status = PhononLibraryLocator.checkStatus()
      // If native library status matches what we created, keep it
      if (status.isAvailable == isPhononEngineActive) {
        return existing
      }
      // Otherwise release and recreate
      existing.release()
      activeEngine = null
    }

    synchronized(this) {
      activeEngine?.let { return it }

      val status = PhononLibraryLocator.checkStatus()
      val engine: TtsEngine = if (status.isAvailable) {
        isPhononEngineActive = true
        PhononTtsEngine(
          context = context.applicationContext,
          modelRepository = modelRepository,
        )
      } else {
        isPhononEngineActive = false
        UnavailableTtsEngine(modelRepository = modelRepository)
      }

      activeEngine = engine
      return engine
    }
  }

  fun onTrimMemory(level: Int) {
    if (
      level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
      level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
    ) {
      synchronized(this) {
        activeEngine?.release()
      }
    }
  }

  fun currentPhononEngine(): PhononTtsEngine? = activeEngine as? PhononTtsEngine

  fun resetForTesting() {
    synchronized(this) {
      activeEngine?.release()
      activeEngine = null
      isPhononEngineActive = false
    }
  }
}
