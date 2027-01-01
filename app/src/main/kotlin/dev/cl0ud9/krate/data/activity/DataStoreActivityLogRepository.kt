package dev.cl0ud9.krate.data.activity

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.cl0ud9.krate.domain.model.ActivityAction
import dev.cl0ud9.krate.domain.model.ActivityEntry
import dev.cl0ud9.krate.domain.repository.ActivityLogRepository
import dev.cl0ud9.krate.voice.KrateMemory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.activityDataStore by preferencesDataStore(name = "activity_log")
private val ENTRIES_KEY = stringPreferencesKey("entries")
private const val MAX_ENTRIES = 20

// how a failed download's detail starts (see AppDetailsViewModel), telling it apart from a failed install
const val DOWNLOAD_FAILURE_PREFIX = "Download:"
const val INSTALL_FAILURE_PREFIX = "Install:"

@Serializable
private data class ActivityEntryDto(
    val id: String,
    val appId: String,
    val appName: String,
    val action: String,
    val timestampMillis: Long,
    val detail: String? = null,
    val packageName: String? = null,
    val versionName: String? = null,
    val buildKey: String? = null,
)

private fun ActivityEntryDto.toDomain(): ActivityEntry =
    ActivityEntry(
        id = id,
        appId = appId,
        appName = appName,
        action = runCatching { ActivityAction.valueOf(action) }.getOrDefault(ActivityAction.UPDATED),
        timestampMillis = timestampMillis,
        detail = detail,
        packageName = packageName,
        versionName = versionName,
        buildKey = buildKey,
    )

private fun ActivityEntry.toDto(): ActivityEntryDto =
    ActivityEntryDto(
        id = id,
        appId = appId,
        appName = appName,
        action = action.name,
        timestampMillis = timestampMillis,
        detail = detail,
        packageName = packageName,
        versionName = versionName,
        buildKey = buildKey,
    )

// a small local history of completed installs/updates/uninstalls, capped to MAX_ENTRIES newest-first
// - backs the Home screen's Recent activity section with real data instead of a permanent placeholder
class DataStoreActivityLogRepository(
    private val context: Context,
) : ActivityLogRepository {
    private val json = Json { ignoreUnknownKeys = true }

    override fun observeRecent(): Flow<List<ActivityEntry>> =
        context.activityDataStore.data.map { prefs ->
            val raw = prefs[ENTRIES_KEY] ?: return@map emptyList()
            runCatching { json.decodeFromString<List<ActivityEntryDto>>(raw) }
                .getOrDefault(emptyList())
                .map { it.toDomain() }
        }

    override suspend fun record(entry: ActivityEntry) {
        // counted for good, not just the last few shown on Home: milestones, update counts, the weekly round-up
        KrateMemory.noteActivity(entry.action, entry.packageName, entry.timestampMillis)
        updateEntries { existing ->
            val kept =
                if (entry.action == ActivityAction.FAILED) {
                    existing.filterNot { it.appId == entry.appId && it.action == ActivityAction.FAILED.name }
                } else {
                    existing
                }
            (listOf(entry.toDto()) + kept).take(MAX_ENTRIES)
        }
    }

    override suspend fun clearFailures(
        appId: String,
        downloadsOnly: Boolean,
    ) {
        updateEntries { existing ->
            existing.filterNot { entry ->
                entry.appId == appId &&
                    entry.action == ActivityAction.FAILED.name &&
                    (!downloadsOnly || entry.detail?.startsWith(DOWNLOAD_FAILURE_PREFIX) == true)
            }
        }
    }

    private suspend fun updateEntries(transform: (List<ActivityEntryDto>) -> List<ActivityEntryDto>) {
        context.activityDataStore.edit { prefs ->
            val existing =
                prefs[ENTRIES_KEY]?.let { raw ->
                    runCatching { json.decodeFromString<List<ActivityEntryDto>>(raw) }.getOrDefault(emptyList())
                } ?: emptyList()
            val updated = transform(existing)
            if (updated != existing) prefs[ENTRIES_KEY] = json.encodeToString(updated)
        }
    }
}
