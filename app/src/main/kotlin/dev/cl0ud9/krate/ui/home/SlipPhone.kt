package dev.cl0ud9.krate.ui.home

import android.content.Context
import androidx.core.content.edit
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.platform.autoupdate.autoUpdatePolicy
import dev.cl0ud9.krate.platform.autoupdate.autoUpdatesOn

private const val PREFS = "home_slip"
private const val KEY_SEEN = "seen_at"

// what the slip has to ask the phone itself. Every call reads from disk or Android, so none is made on the main thread
// except writeSeen, which only queues its write
internal interface SlipPhone {
    // the ids among [pending] that will be installed without the person being asked
    suspend fun installingThemselves(
        catalog: List<AppProfile>,
        pending: List<AppProfile>,
    ): Set<String>

    // when Home was last left, or null if it never has been
    fun readSeen(): Long?

    fun writeSeen(atMillis: Long)
}

internal class AndroidSlipPhone(
    context: Context,
) : SlipPhone {
    private val context = context.applicationContext

    private val prefs by lazy { this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    // the same switches and rule the background worker installs by
    override suspend fun installingThemselves(
        catalog: List<AppProfile>,
        pending: List<AppProfile>,
    ): Set<String> {
        if (pending.isEmpty() || !autoUpdatesOn(context)) return emptySet()
        val policy = autoUpdatePolicy(context, catalog)
        return pending.filter(policy::willUpdate).mapTo(mutableSetOf()) { it.id }
    }

    override fun readSeen(): Long? = prefs.getLong(KEY_SEEN, 0L).takeIf { it > 0L }

    override fun writeSeen(atMillis: Long) = prefs.edit { putLong(KEY_SEEN, atMillis) }
}
