package io.github.bobdallama.nirodirect

import android.content.Context
import android.content.SharedPreferences

/** Separate from Region: the existing US/Canadian account is retained while Pleos is selected. */
enum class AccountConnection(val label: String) {
    LEGACY("Kia Access / Kia Connect — US or Canada"), PLEOS("UK/Europe — read-only");
    companion object {
        private const val KEY = "accountConnection"
        internal const val REVISION = "connectionRevision"
        internal const val PICKED = "connectionPicked"
        fun of(p: SharedPreferences) = entries.firstOrNull { it.name == p.getString(KEY, null) } ?: LEGACY
        fun of(c: Context) = of(c.getSharedPreferences("settings", Context.MODE_PRIVATE))
        fun legacy(c: Context) = of(c) == LEGACY
        fun save(p: SharedPreferences, mode: AccountConnection): Boolean = p.edit().putString(KEY, mode.name)
            .putLong(REVISION, p.getLong(REVISION, 0) + 1).putBoolean(PICKED, true).commit()
    }
}

internal class ConnectionInactive : IllegalStateException("The existing Kia connection is paused. UK/Europe supports manual read-only status only.")

/** Every US/Canadian HTTP call, including requests from jobs and old API instances, checks the selected connection. */
internal fun legacyTransport(store: Store, delegate: Transport): Transport {
    val revision = store.connectionRevision
    fun check() { if (!store.legacyConnectionActive || store.connectionRevision != revision) throw ConnectionInactive() }
    return Transport { url, method, headers, body ->
        check()
        delegate.send(url, method, headers, body).also { check() }
    }
}
