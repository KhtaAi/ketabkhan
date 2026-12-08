package com.ketabkhan.app.data.tts.`native`

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhononLibraryLocatorTest {

  @Test
  fun `checkStatus handles missing native library gracefully without throwing UnsatisfiedLinkError`() {
    val status = PhononLibraryLocator.checkStatus()

    assertNotNull(status)
    assertEquals("v0.8.1", status.pinnedTag)
    assertEquals("c59d579471b6fb5d90bff307ed109b55b6e2c294", status.pinnedCommitSha)

    if (!status.isAvailable) {
      assertFalse(status.isAvailable)
      assertTrue(status.failureReason.orEmpty().contains("libptts_ffi.so"))
    }
  }

  @Test
  fun `getBinding returns null when library is not available`() {
    val binding = PhononLibraryLocator.getBinding()
    if (!PhononLibraryLocator.checkStatus().isAvailable) {
      assertNull(binding)
    }
  }
}
