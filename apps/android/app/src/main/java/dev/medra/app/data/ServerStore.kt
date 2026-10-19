package dev.medra.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The paired server's address and this device's token, kept encrypted with a key that lives in the Android Keystore
 * and never leaves it. The platform's own Keystore and AES-GCM, so no library is needed (Jetpack's security-crypto is
 * deprecated). Nothing here is ever logged. A value that cannot be read (a key lost after a restore) is no server.
 */
class ServerStore(context: Context) : Credentials {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
  @Volatile private var cached: Server? = null
  @Volatile private var loaded = false

  @Synchronized
  override fun server(): Server? {
    if (!loaded) {
      cached = runCatching {
        val url = prefs.getString(URL, null)?.let(::decrypt) ?: return@runCatching null
        Server(url, prefs.getString(TOKEN, null)?.let(::decrypt))
      }.getOrNull()
      loaded = true
    }
    return cached
  }

  @Synchronized
  override fun save(server: Server?) {
    val edit = prefs.edit()
    if (server == null) edit.remove(URL).remove(TOKEN)
    else {
      edit.putString(URL, encrypt(server.url))
      if (server.token != null) edit.putString(TOKEN, encrypt(server.token)) else edit.remove(TOKEN)
    }
    edit.commit()
    cached = server
    loaded = true
  }

  private fun key(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
      KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build(),
    )
    return generator.generateKey()
  }

  private fun encrypt(text: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
    val sealed = cipher.iv + cipher.doFinal(text.toByteArray())
    return Base64.encodeToString(sealed, Base64.NO_WRAP)
  }

  private fun decrypt(text: String): String {
    val sealed = Base64.decode(text, Base64.NO_WRAP)
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES)) }
    return String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES))
  }

  private companion object {
    const val PREFS = "medra-server"
    const val URL = "url"
    const val TOKEN = "token"
    const val KEYSTORE = "AndroidKeyStore"
    const val ALIAS = "medra-server"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val IV_BYTES = 12
  }
}
