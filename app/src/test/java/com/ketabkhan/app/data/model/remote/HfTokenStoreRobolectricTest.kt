package com.ketabkhan.app.data.model.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HfTokenStoreRobolectricTest {

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  private lateinit var store: HfTokenStore

  @Before
  fun setUp() {
    store = HfTokenStore(context)
    store.clearSavedToken()
  }

  @Test
  fun `remember defaults to false and saveTokenIfRemembered persists only when remember is true`() {
    assertFalse(store.isRememberEnabled())
    assertNull(store.loadSavedToken())

    store.saveTokenIfRemembered("hf_ephemeral_session_token", remember = false)
    assertFalse(store.isRememberEnabled())
    assertNull(store.loadSavedToken())

    store.saveTokenIfRemembered("hf_persisted_read_token_123", remember = true)
    assertTrue(store.isRememberEnabled())
    assertEquals("hf_persisted_read_token_123", store.loadSavedToken())

    store.clearSavedToken()
    assertFalse(store.isRememberEnabled())
    assertNull(store.loadSavedToken())
  }

  @Test
  fun `redactToken removes secret strings cleanly from logs or error messages`() {
    val secret = "hf_abcDEF123456"
    val raw = "Failed request with Authorization Bearer $secret for repo mehdi-hf/cilla-mini"
    val redacted = HfTokenStore.redactToken(raw, secret)

    assertFalse(redacted.contains(secret))
    assertTrue(redacted.contains("[REDACTED]"))
    assertEquals("Normal text", HfTokenStore.redactToken("Normal text", null))
  }
}
