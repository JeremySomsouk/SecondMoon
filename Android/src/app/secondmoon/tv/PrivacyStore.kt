package app.secondmoon.tv

import android.content.Context
import java.io.File

/** Atomic local storage for PrivacyState, kept separate from layout.json and excluded from backups. */
internal class PrivacyStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "privacy.json")

    fun load(): PrivacyState =
        AtomicFileOps.readWithFallback(file, PrivacyCodec::decode, ::PrivacyState)

    fun save(state: PrivacyState): Boolean =
        AtomicFileOps.writeUtf8(file, PrivacyCodec.encode(state))
}
