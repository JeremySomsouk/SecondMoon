package app.secondmoon.tv

/** Dedicated JSON codec for PrivacyState, kept separate from LayoutCodec and backups. */
internal object PrivacyCodec {
    fun encode(state: PrivacyState): String = buildString {
        append('{')
        field("schemaVersion", state.schemaVersion); append(',')
        append("\"credential\":")
        val cred = state.credential
        if (cred == null) {
            append("null")
        } else {
            append('{')
            fieldString("saltHex", cred.saltHex); append(',')
            fieldString("hashHex", cred.hashHex); append(',')
            field("iterations", cred.iterations)
            append('}')
        }
        append(',')
        fieldStringList("lockedApps", state.lockedApps.sorted()); append(',')
        field("layoutLocked", state.layoutLocked); append(',')
        field("settingsLocked", state.settingsLocked); append(',')
        field("failedAttempts", state.failedAttempts); append(',')
        field("lockoutUntilMs", state.lockoutUntilMs)
        append('}')
    }

    fun decode(json: String): PrivacyState? {
        val root = MiniJson.parseObjectOrNull(json) ?: return null
        val schema = (root["schemaVersion"] as? Number)?.toInt() ?: PrivacyState.CURRENT_SCHEMA_VERSION
        if (schema < 1 || schema > PrivacyState.CURRENT_SCHEMA_VERSION) return null
        val credObj = root["credential"] as? Map<*, *>
        val credential = if (credObj != null) {
            val saltHex = credObj["saltHex"] as? String ?: return null
            val hashHex = credObj["hashHex"] as? String ?: return null
            val iterations = (credObj["iterations"] as? Number)?.toInt() ?: return null
            if (saltHex.isEmpty() || hashHex.isEmpty() || iterations !in PinHasher.MIN_ITERATIONS..PinHasher.MAX_ITERATIONS) {
                return null
            }
            PinCredential(saltHex, hashHex, iterations)
        } else {
            null
        }
        val lockedApps = (root["lockedApps"] as? List<*>)
            ?.mapNotNull { it as? String }
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet()
        val layoutLocked = (root["layoutLocked"] as? Boolean ?: false) && credential != null
        val settingsLocked = (root["settingsLocked"] as? Boolean ?: false) && credential != null
        val failedAttempts = ((root["failedAttempts"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        val lockoutUntilMs = ((root["lockoutUntilMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
        return PrivacyState(
            schemaVersion = schema,
            credential = credential,
            lockedApps = if (credential != null) lockedApps else emptySet(),
            layoutLocked = layoutLocked,
            settingsLocked = settingsLocked,
            failedAttempts = failedAttempts,
            lockoutUntilMs = lockoutUntilMs,
        )
    }

    private fun StringBuilder.field(key: String, value: Int) {
        MiniJson.appendQuoted(this, key); append(':'); append(value)
    }

    private fun StringBuilder.field(key: String, value: Long) {
        MiniJson.appendQuoted(this, key); append(':'); append(value)
    }

    private fun StringBuilder.field(key: String, value: Boolean) {
        MiniJson.appendQuoted(this, key); append(':'); append(value)
    }

    private fun StringBuilder.fieldString(key: String, value: String) {
        MiniJson.appendQuoted(this, key); append(':'); MiniJson.appendQuoted(this, value)
    }

    private fun StringBuilder.fieldStringList(key: String, values: List<String>) {
        MiniJson.appendQuoted(this, key); append(":[")
        values.forEachIndexed { i, v ->
            if (i > 0) append(',')
            MiniJson.appendQuoted(this, v)
        }
        append(']')
    }
}
