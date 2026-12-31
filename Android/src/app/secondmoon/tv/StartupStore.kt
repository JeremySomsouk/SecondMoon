package app.secondmoon.tv

import android.content.Context
import java.io.File

/** Atomic local storage for StartupPreference. */
internal class StartupStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "startup.json")

    fun load(): StartupPreference =
        AtomicFileOps.readWithFallback(file, StartupCodec::decode, ::StartupPreference)

    fun save(preference: StartupPreference): Boolean =
        AtomicFileOps.writeUtf8(file, StartupCodec.encode(preference))
}
