package app.secondmoon.tv

import android.content.Context
import java.io.File

/** Atomic persistence for SandwalkState. Never stores credentials or PIN hashes. */
internal class SandwalkStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "sandwalk.json")

    fun load(): SandwalkState =
        AtomicFileOps.readWithFallback(file, SandwalkCodec::decode, ::SandwalkState)

    fun save(state: SandwalkState): Boolean =
        AtomicFileOps.writeUtf8(file, SandwalkCodec.encode(state))
}
