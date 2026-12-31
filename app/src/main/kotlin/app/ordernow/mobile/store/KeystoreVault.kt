package app.ordernow.mobile.store

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import app.ordernow.core.model.Tokens
import app.ordernow.core.net.TokenVault
import app.ordernow.core.net.json
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val ALIAS = "ordernow.tokens"
private const val CIPHER = "AES/GCM/NoPadding"
private const val IV_BYTES = 12

/** 토큰을 Android Keystore 안의 키로 잠가 둔다. 키는 이 휴대폰 밖으로 나가지 않는다. [name] 은 서버마다 다르다 */
class KeystoreVault(context: Context, private val name: String) : TokenVault {
    private val prefs = context.getSharedPreferences("tokens", Context.MODE_PRIVATE)

    /** 못 풀면 처음 온 것과 같다. 휴대폰을 옮겼거나 키가 지워졌을 때다 */
    override fun load(): Tokens? = try {
        prefs.getString(name, null)?.let { json.decodeFromString<Tokens>(open(it)) }
    } catch (e: GeneralSecurityException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    override fun save(tokens: Tokens?) = prefs.edit {
        if (tokens == null) remove(name) else putString(name, seal(json.encodeToString(tokens)))
    }

    private fun seal(text: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun open(sealed: String): String {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES)) }
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }
}
