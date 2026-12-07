package com.ketabkhan.app.data.model.remote

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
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

  @Before
  fun setUp() {
    HfTokenStore(context).clearSavedToken()
  }

  @Test
  fun `rejects persistent saving when Android Keystore encryption is unavailable and never stores plaintext`() {
    val unavailableKeyProvider = object : KeyStoreKeyProvider {
      override fun getOrCreateSecretKey(): SecretKey {
        throw IllegalStateException("AndroidKeyStore unavailable in test environment")
      }
    }
    val store = HfTokenStore(context, unavailableKeyProvider)
    val secretToken = "hf_must_not_persist_plaintext"

    assertFalse(store.isSecureEncryptionAvailable())
    val outcome = store.saveTokenIfRemembered(secretToken, remember = true)

    assertTrue(outcome is SaveTokenResult.RejectedInsecureStorage)
    val msg = (outcome as SaveTokenResult.RejectedInsecureStorage).message
    assertTrue(msg.contains("Keystore") || msg.contains("نشست"))
    assertFalse(store.isRememberEnabled())
    assertNull(store.loadSavedToken())

    val rawPrefs = context.getSharedPreferences("ketabkhan_hf_token_store", Context.MODE_PRIVATE)
    val allValues = rawPrefs.all.values.joinToString("|")
    assertFalse(allValues.contains(secretToken))
    val base64OfToken = Base64.encodeToString(secretToken.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    assertFalse(allValues.contains(base64OfToken))
  }

  @Test
  fun `legacy plaintext preferences entry is wiped and refused on load`() {
    val rawPrefs = context.getSharedPreferences("ketabkhan_hf_token_store", Context.MODE_PRIVATE)
    rawPrefs.edit()
      .putBoolean("remember_token", true)
      .putString("storage_mode", "private_pref_v1")
      .putString("token_payload", Base64.encodeToString("hf_legacy".toByteArray(), Base64.NO_WRAP))
      .apply()

    val store = HfTokenStore(context)
    assertFalse(store.isRememberEnabled())
    assertNull(store.loadSavedToken())
    assertNull(rawPrefs.getString("token_payload", null))
  }

  @Test
  fun `encrypts with AES GCM when Keystore key provider works and clears cleanly`() {
    val testKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val workingKeyProvider = object : KeyStoreKeyProvider {
      override fun getOrCreateSecretKey(): SecretKey = testKey
    }
    val store = HfTokenStore(context, workingKeyProvider)
    val secret = "hf_encrypted_token_987"

    assertTrue(store.isSecureEncryptionAvailable())
    val saveOutcome = store.saveTokenIfRemembered(secret, remember = true)
    assertTrue(saveOutcome is SaveTokenResult.SavedEncrypted)
    assertTrue(store.isRememberEnabled())
    assertEquals(secret, store.loadSavedToken())

    val rawPrefs = context.getSharedPreferences("ketabkhan_hf_token_store", Context.MODE_PRIVATE)
    assertFalse(rawPrefs.getString("token_payload", "").orEmpty().contains(secret))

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
