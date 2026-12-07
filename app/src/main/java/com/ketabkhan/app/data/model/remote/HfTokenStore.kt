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

interface KeyStoreKeyProvider {
  fun getOrCreateSecretKey(): SecretKey
}

private object AndroidKeyStoreKeyProvider : KeyStoreKeyProvider {
  private const val ANDROID_KEYSTORE = "AndroidKeyStore"
  private const val KEYSTORE_ALIAS = "ketabkhan_hf_token_key_v1"

  override fun getOrCreateSecretKey(): SecretKey {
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
}

sealed interface SaveTokenResult {
  data object SavedEncrypted : SaveTokenResult
  data object Cleared : SaveTokenResult
  data class RejectedInsecureStorage(val message: String) : SaveTokenResult
}

/**
 * Private encrypted token manager for Hugging Face personal access tokens.
 * - Never persists plaintext or unencrypted Base64 tokens: if Android Keystore AES-GCM
 *   encryption is unavailable, persistent saving is strictly refused and the token stays
 *   strictly in memory for the current session only.
 * - Tokens are never logged or exposed.
 */
class HfTokenStore(
  context: Context,
  private val keyProvider: KeyStoreKeyProvider = AndroidKeyStoreKeyProvider,
) {
  private val prefs: SharedPreferences =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun isRememberEnabled(): Boolean =
    prefs.getBoolean(KEY_REMEMBER_TOKEN, false) &&
      prefs.getString(KEY_STORAGE_MODE, null) == MODE_AES_GCM

  fun isSecureEncryptionAvailable(): Boolean {
    return runCatching {
      val key = keyProvider.getOrCreateSecretKey()
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, key)
      true
    }.getOrDefault(false)
  }

  fun loadSavedToken(): String? {
    if (!prefs.getBoolean(KEY_REMEMBER_TOKEN, false)) return null
    val mode = prefs.getString(KEY_STORAGE_MODE, null)
    if (mode != MODE_AES_GCM) {
      // Wipe any legacy or non-Keystore entry immediately; plaintext fallback is forbidden.
      clearSavedToken()
      return null
    }
    val encoded = prefs.getString(KEY_TOKEN_PAYLOAD, null)?.takeIf { it.isNotBlank() } ?: return null
    val ivEncoded = prefs.getString(KEY_TOKEN_IV, null)?.takeIf { it.isNotBlank() } ?: return null

    return runCatching {
      val iv = Base64.decode(ivEncoded, Base64.NO_WRAP)
      val cipherText = Base64.decode(encoded, Base64.NO_WRAP)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, keyProvider.getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
      String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }.getOrNull()?.takeIf { it.isNotBlank() }
  }

  fun saveTokenIfRemembered(token: String, remember: Boolean): SaveTokenResult {
    val cleanToken = token.trim()
    if (!remember || cleanToken.isEmpty()) {
      clearSavedToken()
      return SaveTokenResult.Cleared
    }

    val encrypted = runCatching {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, keyProvider.getOrCreateSecretKey())
      val cipherBytes = cipher.doFinal(cleanToken.toByteArray(Charsets.UTF_8))
      val ivBytes = cipher.iv
      if (ivBytes == null || ivBytes.isEmpty()) {
        error("Empty GCM IV")
      }
      Base64.encodeToString(cipherBytes, Base64.NO_WRAP) to
        Base64.encodeToString(ivBytes, Base64.NO_WRAP)
    }.getOrNull()

    if (encrypted == null) {
      clearSavedToken()
      return SaveTokenResult.RejectedInsecureStorage(INSECURE_STORAGE_REJECTED_MESSAGE)
    }

    prefs.edit()
      .putBoolean(KEY_REMEMBER_TOKEN, true)
      .putString(KEY_STORAGE_MODE, MODE_AES_GCM)
      .putString(KEY_TOKEN_PAYLOAD, encrypted.first)
      .putString(KEY_TOKEN_IV, encrypted.second)
      .apply()
    return SaveTokenResult.SavedEncrypted
  }

  fun clearSavedToken() {
    prefs.edit()
      .putBoolean(KEY_REMEMBER_TOKEN, false)
      .remove(KEY_STORAGE_MODE)
      .remove(KEY_TOKEN_PAYLOAD)
      .remove(KEY_TOKEN_IV)
      .apply()
  }

  companion object {
    private const val PREFS_NAME = "ketabkhan_hf_token_store"
    private const val KEY_REMEMBER_TOKEN = "remember_token"
    private const val KEY_STORAGE_MODE = "storage_mode"
    private const val KEY_TOKEN_PAYLOAD = "token_payload"
    private const val KEY_TOKEN_IV = "token_iv"
    private const val MODE_AES_GCM = "aes_gcm_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    const val INSECURE_STORAGE_REJECTED_MESSAGE =
      "رمزنگاری امن با Android Keystore در این دستگاه در دسترس نیست؛ توکن به‌صورت دائمی ذخیره نشد و فقط تا پایان همین نشست در حافظه نگه داشته می‌شود."

    fun redactToken(text: String, token: String?): String {
      val secret = token?.trim().orEmpty()
      if (secret.isEmpty() || text.isEmpty()) return text
      return text.replace(secret, "[REDACTED]")
    }
  }
}
