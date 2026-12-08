package com.ketabkhan.app.data.tts.`native`

import android.util.Log

data class NativeLibraryStatus(
  val isAvailable: Boolean,
  val libraryName: String = "ptts_ffi",
  val pinnedTag: String = "v0.8.1",
  val pinnedCommitSha: String = "c59d579471b6fb5d90bff307ed109b55b6e2c294",
  val failureReason: String? = null,
)

/**
 * Handles safe loading of the native Phonon shared library (`libptts_ffi.so`).
 * Never crashes the application if the library is not found or fails to link.
 */
object PhononLibraryLocator {

  private const val TAG = "PhononLibraryLocator"
  const val PINNED_UPSTREAM_TAG = "v0.8.1"
  const val PINNED_UPSTREAM_COMMIT = "c59d579471b6fb5d90bff307ed109b55b6e2c294"

  @Volatile
  private var cachedStatus: NativeLibraryStatus? = null

  @Volatile
  private var loadedBinding: PhononNativeInterface? = null

  fun checkStatus(forceReload: Boolean = false): NativeLibraryStatus {
    if (!forceReload && cachedStatus != null) {
      return cachedStatus!!
    }

    synchronized(this) {
      if (!forceReload && cachedStatus != null) {
        return cachedStatus!!
      }

      if (loadedBinding != null) {
        val status = NativeLibraryStatus(
          isAvailable = true,
          pinnedTag = PINNED_UPSTREAM_TAG,
          pinnedCommitSha = PINNED_UPSTREAM_COMMIT,
          failureReason = null,
        )
        cachedStatus = status
        return status
      }

      val status = try {
        val binding = JnaPhononNativeBinding.load()
        loadedBinding = binding
        NativeLibraryStatus(
          isAvailable = true,
          pinnedTag = PINNED_UPSTREAM_TAG,
          pinnedCommitSha = PINNED_UPSTREAM_COMMIT,
          failureReason = null,
        )
      } catch (t: Throwable) {
        val errorMsg = t.message ?: t.javaClass.simpleName
        runCatching { Log.i(TAG, "Phonon native library (libptts_ffi.so) is unavailable: $errorMsg") }
        loadedBinding = null
        NativeLibraryStatus(
          isAvailable = false,
          pinnedTag = PINNED_UPSTREAM_TAG,
          pinnedCommitSha = PINNED_UPSTREAM_COMMIT,
          failureReason = "کتابخانهٔ نیتیو Phonon (libptts_ffi.so) بارگذاری نشد ($errorMsg). این وضعیت در بیلد دیباگ و پیش‌نمایش طبیعی است.",
        )
      }
      cachedStatus = status
      return status
    }
  }

  fun getBinding(): PhononNativeInterface? {
    if (cachedStatus?.isAvailable == false) return null
    if (loadedBinding != null) return loadedBinding
    val status = checkStatus()
    return if (status.isAvailable) loadedBinding else null
  }

  /**
   * For testing: injects a custom/fake binding to simulate native library presence.
   */
  fun setTestBinding(testBinding: PhononNativeInterface?) {
    synchronized(this) {
      loadedBinding = testBinding
      cachedStatus = if (testBinding != null) {
        NativeLibraryStatus(
          isAvailable = true,
          pinnedTag = PINNED_UPSTREAM_TAG,
          pinnedCommitSha = PINNED_UPSTREAM_COMMIT,
          failureReason = null,
        )
      } else {
        null
      }
    }
  }

  fun reset() {
    synchronized(this) {
      cachedStatus = null
      loadedBinding = null
    }
  }
}
