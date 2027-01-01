package dev.cl0ud9.krate.data.catalog

import android.content.Context
import android.os.Build
import dev.cl0ud9.krate.domain.model.Announcement
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.DeviceProfile
import dev.cl0ud9.krate.domain.repository.CatalogRepository
import dev.cl0ud9.krate.security.manifest.ManifestVerifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val MANIFEST_URL = "https://github.com/Cl0ud-9/Krate/releases/download/manifest-latest/manifest.json"
private const val SIGNATURE_URL = "$MANIFEST_URL.sig"
private const val CACHE_FILE_NAME = "manifest-cache.json"
private val FIRST_LOAD_RETRIES_MS = listOf(5_000L, 15_000L, 45_000L)

// bounds worst-case first-launch latency before falling back, section 32 never blocks the ui indefinitely
private const val NETWORK_TIMEOUT_SECONDS = 8L

private fun currentDevice(context: Context): DeviceProfile =
    DeviceProfile(
        sdkInt = Build.VERSION.SDK_INT,
        supportedAbis = Build.SUPPORTED_ABIS.toList(),
        krateVersionCode =
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }
                .getOrDefault(0L),
    )

private class ParsedManifest(
    val apps: List<AppProfile>,
    val announcements: List<Announcement>,
)

private fun parseManifest(
    json: Json,
    device: DeviceProfile,
    bytes: ByteArray,
): ParsedManifest {
    val manifest = json.decodeFromString<ManifestDto>(bytes.decodeToString())
    return ParsedManifest(
        apps = manifest.apps.mapNotNull { it.toDomain(device) },
        announcements = manifest.announcements.mapNotNull { it.toDomain(device) },
    )
}

// a signed catalog this version can't read counts as a failed fetch, so the last good copy stays where it is
private fun parseAndKeep(
    json: Json,
    device: DeviceProfile,
    bytes: ByteArray,
    cacheFile: File,
): ParsedManifest? =
    runCatching { parseManifest(json, device, bytes) }
        .getOrNull()
        ?.also { runCatching { cacheFile.replaceWith(bytes) } }

// written beside and moved into place, so a reader never sees half a catalog
private fun File.replaceWith(bytes: ByteArray) {
    // a name of its own, since two refreshes can be saving at once
    val next = File.createTempFile(name, ".tmp", parentFile)
    next.writeBytes(bytes)
    if (!next.renameTo(this)) {
        writeBytes(bytes)
        next.delete()
    }
}

// invited entries (while a GitHub token is saved) join the public ones
private fun withPrivateApps(
    privateSource: PrivateCatalogSource?,
    json: Json,
    device: DeviceProfile,
    manifest: ParsedManifest,
): ParsedManifest {
    val privateApps =
        privateSource?.cached()?.let { runCatching { parseManifest(json, device, it).apps }.getOrNull() }.orEmpty()
    return ParsedManifest((manifest.apps + privateApps).distinctBy { it.id }, manifest.announcements)
}

internal fun defaultHttpClient(): OkHttpClient =
    OkHttpClient
        .Builder()
        .connectTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

// fetches the signed remote manifest, section 9 + amendment 44.3 of the spec
// falls back to the last verified cache, then to the seed asset, never fabricates availability (section 32)
//
// this repository is a singleton for the app's process lifetime (owned by AppContainer), and holds its
// last-fetched result in memory so every screen shares one cache instead of each independently
// re-fetching: a screen's own resume-triggered refresh() only re-checks device-local installed state
// (cheap, no network), while refresh() here is the one place that actually hits the network again -
// pull-to-refresh and the WorkManager periodic check both go through this, and whichever screens are
// on screen at the time all see the result reactively, since they share this one MutableStateFlow
class RemoteCatalogRepository(
    context: Context,
    private val fallback: CatalogRepository,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val verifier: ManifestVerifier = ManifestVerifier(),
    private val device: DeviceProfile = currentDevice(context),
    // the invite-only entries, merged in only while a GitHub token is saved
    private val privateSource: PrivateCatalogSource? = null,
) : CatalogRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheFile = File(context.filesDir, CACHE_FILE_NAME)
    private val apps = MutableStateFlow<List<AppProfile>?>(null)
    private val announcements = MutableStateFlow<List<Announcement>>(emptyList())
    private val loadMutex = Mutex()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun observeApps(): Flow<List<AppProfile>> = apps.onSubscription { ensureLoaded() }.filterNotNull()

    override fun observeApp(id: String): Flow<AppProfile?> = observeApps().map { list -> list.find { it.id == id } }

    override fun observeAnnouncements(): Flow<List<Announcement>> = announcements.onSubscription { ensureLoaded() }

    // a failed download keeps what's already showing and throws, so pull-to-refresh can say so
    override suspend fun refresh() {
        // the invite-only catalog stands on its own: a saved token is checked alongside the public catalog, never
        // after it, so a slow or unreachable public fetch can't hold up (or skip) the token check
        val bytes =
            coroutineScope {
                val invite = async(Dispatchers.IO) { privateSource?.refresh() }
                val public = withContext(Dispatchers.IO) { fetchVerifiedManifestBytes() }
                invite.await()
                public
            }
        val fresh = bytes?.let { withContext(Dispatchers.IO) { parseAndKeep(json, device, it, cacheFile) } }
        if (fresh == null) {
            ensureLoaded()
            // what's already known, with whatever the invite-only check just found
            withContext(Dispatchers.IO) { loadCachedManifest() }?.let(::publish)
            throw IOException("Couldn't reach the catalog")
        }
        publish(withContext(Dispatchers.IO) { withPrivateApps(privateSource, json, device, fresh) })
    }

    override fun refreshInBackground() {
        backgroundScope.launch { runCatching { refresh() } }
    }

    // only the first subscriber (across the whole app) actually pays for a fetch - later ones, even on
    // a different screen, get what's already cached instantly. Guarded by a mutex so two screens
    // subscribing at nearly the same moment (e.g. Home and Apps both composing on cold start) can't
    // both kick off a redundant simultaneous fetch
    private suspend fun ensureLoaded() {
        if (apps.value != null) return
        loadMutex.withLock {
            if (apps.value != null) return
            // the last verified catalog shows instantly and the network catches up behind it, instead of
            // every cold start waiting on the network before anything appears
            val cached = withContext(Dispatchers.IO) { loadCachedManifest() }
            if (cached != null) {
                publish(cached)
                backgroundScope.launch { runCatching { refresh() } }
            } else {
                val (manifest, fresh) = loadManifest()
                publish(manifest)
                // a blip on the very first load would otherwise leave the bundled seed showing until a manual refresh
                if (!fresh) {
                    backgroundScope.launch {
                        for (wait in FIRST_LOAD_RETRIES_MS) {
                            delay(wait)
                            if (runCatching { refresh() }.isSuccess) break
                        }
                    }
                }
            }
        }
    }

    // announcements first, so a screen reacting to the new app list already sees its notices
    private fun publish(manifest: ParsedManifest) {
        announcements.value = manifest.announcements
        apps.value = manifest.apps
    }

    // the manifest to show, and whether it came fresh from the network
    private suspend fun loadManifest(): Pair<ParsedManifest, Boolean> =
        withContext(Dispatchers.IO) {
            val fromNetwork = fetchVerifiedManifestBytes()?.let { parseAndKeep(json, device, it, cacheFile) }
            if (fromNetwork != null) runCatching { privateSource?.refresh() }
            val manifest =
                fromNetwork ?: loadCachedManifest() ?: ParsedManifest(fallback.observeApps().first(), emptyList())
            withPrivateApps(privateSource, json, device, manifest) to (fromNetwork != null)
        }

    private fun loadCachedManifest(): ParsedManifest? {
        val cached = runCatching { cacheFile.takeIf { it.exists() }?.readBytes() }.getOrNull() ?: return null
        return runCatching {
            withPrivateApps(
                privateSource,
                json,
                device,
                parseManifest(json, device, cached),
            )
        }.getOrNull()
    }

    // the signature is tiny, so it's asked for first: when it still signs the copy on this phone, nothing has changed
    // and the catalog, icons and all, isn't downloaded again
    private fun fetchVerifiedManifestBytes(): ByteArray? {
        val signature = httpClient.bytesOrNull(SIGNATURE_URL) ?: return null
        val cached = runCatching { cacheFile.takeIf { it.exists() }?.readBytes() }.getOrNull()
        return cached?.takeIf { verifier.verify(it, signature) }
            ?: httpClient.bytesOrNull(MANIFEST_URL)?.takeIf { verifier.verify(it, signature) }
    }
}

private fun OkHttpClient.bytesOrNull(url: String): ByteArray? =
    runCatching {
        newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) response.body.bytes() else null
        }
    }.getOrNull()
