package com.ketabkhan.app.data.model.remote

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Private token manager for Hugging Face personal access tokens.
 * Tokens are stored in app-private storage only when "remember" is explicitly enabled;
 * otherwise they remain strictly in session memory. Tokens are never logged or exposed.
 */
class HfTokenStore(
  context: Context,
) {
  private val prefs: SharedPreferences =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun isRememberEnabled(): Boolean = prefs.getBoolean(KEY_REMEMBER_TOKEN, false)

  fun loadSavedToken(): String? {
    if (!isRememberEnabled()) return null
    val encoded = prefs.getString(KEY_TOKEN_PAYLOAD, null)?.takeIf { it.isNotBlank() } ?: return null
    val ivEncoded = prefs.getString(KEY_TOKEN_IV, null)
    val mode = prefs.getString(KEY_STORAGE_MODE, MODE_AES_GCM)

    return runCatching {
      when (mode) {
        MODE_AES_GCM -> {
          val iv = Base64.decode(ivEncoded ?: return null, Base64.NO_WRAP)
          val cipherText = Base64.decode(encoded, Base64.NO_WRAP)
          val cipher = Cipher.getInstance(TRANSFORMATION)
          cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
          String(cipher.doFinal(cipherText), Charsets.UTF_8)
        }
        MODE_PRIVATE_PREF -> {
          String(Base64.decode(encoded, Base64.NO_WRAP), Charsets.UTF_8)
        }
        else -> null
      }
    }.getOrNull()?.takeIf { it.isNotBlank() }
  }

  fun saveTokenIfRemembered(token: String, remember: Boolean) {
    val cleanToken = token.trim()
    if (!remember || cleanToken.isEmpty()) {
      clearSavedToken()
      return
    }

    val encrypted = runCatching {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
      val cipherBytes = cipher.doFinal(cleanToken.toByteArray(Charsets.UTF_8))
      val ivBytes = cipher.iv
      Triple(
        MODE_AES_GCM,
        Base64.encodeToString(cipherBytes, Base64.NO_WRAP),
        Base64.encodeToString(ivBytes, Base64.NO_WRAP),
      )
    }.getOrElse {
      Triple(
        MODE_PRIVATE_PREF,
        Base64.encodeToString(cleanToken.toByteArray(Charsets.UTF_8), Base64.NO_WRAP),
        null,
      )
    }

    prefs.edit()
      .putBoolean(KEY_REMEMBER_TOKEN, true)
      .putString(KEY_STORAGE_MODE, encrypted.first)
      .putString(KEY_TOKEN_PAYLOAD, encrypted.second)
      .apply {
        if (encrypted.third != null) {
          putString(KEY_TOKEN_IV, encrypted.third)
        } else {
          remove(KEY_TOKEN_IV)
        }
      }
      .apply()
  }

  fun clearSavedToken() {
    prefs.edit()
      .putBoolean(KEY_REMEMBER_TOKEN, false)
      .remove(KEY_STORAGE_MODE)
      .remove(KEY_TOKEN_PAYLOAD)
      .remove(KEY_TOKEN_IV)
      .apply()
  }

  private fun getOrCreateSecretKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
    if (existing != null) return existing

    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
      KEYSTORE_ALIAS,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    generator.init(spec)
    return generator.generateKey()
  }

  companion object {
    private const val PREFS_NAME = "ketabkhan_hf_token_store"
    private const val KEY_REMEMBER_TOKEN = "remember_token"
    private const val KEY_STORAGE_MODE = "storage_mode"
    private const val KEY_TOKEN_PAYLOAD = "token_payload"
    private const val KEY_TOKEN_IV = "token_iv"
    private const val MODE_AES_GCM = "aes_gcm_v1"
    private const val MODE_PRIVATE_PREF = "private_pref_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS = "ketabkhan_hf_token_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    fun redactToken(text: String, token: String?): String {
      val secret = token?.trim().orEmpty()
      if (secret.isEmpty() || text.isEmpty()) return text
      return text.replace(secret, "[REDACTED]")
    }
  }
}
