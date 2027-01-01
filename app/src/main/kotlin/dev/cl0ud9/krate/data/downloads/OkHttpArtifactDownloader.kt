package dev.cl0ud9.krate.data.downloads

import android.os.StatFs
import dev.cl0ud9.krate.data.auth.GitHubCredentialStore
import dev.cl0ud9.krate.domain.model.AppProfile
import dev.cl0ud9.krate.domain.model.ArtifactInfo
import dev.cl0ud9.krate.domain.model.DownloadStatus
import dev.cl0ud9.krate.security.apk.ApkArchiveReader
import dev.cl0ud9.krate.security.hash.hashesMatch
import dev.cl0ud9.krate.security.hash.sha256Hex
import dev.cl0ud9.krate.voice.KrateMemory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val STREAM_BUFFER_SIZE = 8192
private const val PROGRESS_EMIT_INTERVAL_BYTES = 256 * 1024L
private const val FOLLOW_POLL_MS = 500L

// a download gets a second go only when its file was cleared underneath it
private const val ATTEMPTS = 2
private const val CLEARED_MESSAGE =
    "That download was cleared from the phone before it finished. Tap to start it again."
private const val HTTP_PARTIAL_CONTENT = 206
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
private const val HTTP_RANGE_NOT_SATISFIABLE = 416

// a slow mobile connection can go quiet for a while without being gone
private const val CONNECT_TIMEOUT_SECONDS = 20L
private const val READ_TIMEOUT_SECONDS = 30L

// a dropped connection resumes from what's already on disk, after each of these pauses, before the download gives up
private val DEFAULT_RETRY_DELAYS_MS = listOf(2_000L, 5_000L, 10_000L, 20_000L)

// the saved token is for GitHub and nowhere else, whatever address a catalog entry names
private fun isGitHubApi(url: String): Boolean =
    url.toHttpUrlOrNull()?.let { it.isHttps && it.host == "api.github.com" } == true

private fun downloadHttpClient(): OkHttpClient =
    OkHttpClient
        .Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

// safety margin over the artifact size to leave room for the rollback copy and install staging, section 42.6
private const val STORAGE_SAFETY_MARGIN = 1.5
private const val BYTES_PER_MB = 1024L * 1024L
private const val DEFAULT_MIN_FREE_BYTES = 50L * BYTES_PER_MB
private val UNSAFE_FILE_NAME_CHARS = Regex("[^A-Za-z0-9._-]")

// streams the artifact to a resumable .part file, then verifies hash + certificate + package name before
// handing back a ready-to-install path, section 19, 42.5, 42.6, 42.9 of the spec
// one cohesive responsibility (managing downloaded artifacts end to end: download, verify, and now
// also clean up), just with more than detekt's default function-count threshold of small, single-
// purpose steps - splitting it up would fragment that cohesion rather than clarify it
@Suppress("TooManyFunctions")
class OkHttpArtifactDownloader(
    private val downloadsDir: File,
    private val archiveReader: ApkArchiveReader,
    private val credentialStore: GitHubCredentialStore,
    private val httpClient: OkHttpClient = downloadHttpClient(),
    private val retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS,
    private val mayReceiveToken: (String) -> Boolean = ::isGitHubApi,
) : ArtifactDownloader {
    // one writer per file, and clearing the cache leaves a locked file alone
    private val locks = ConcurrentHashMap<String, Mutex>()

    override fun download(
        app: AppProfile,
        artifact: ArtifactInfo,
    ): Flow<DownloadStatus> =
        flow {
            val token = credentialStore.getToken()
            if (artifact.requiresAuth && token == null) {
                emit(
                    DownloadStatus.Failed("This app needs a GitHub access token. Add one in Settings > GitHub access."),
                )
                return@flow
            }
            downloadsDir.mkdirs()
            val fileId = fileIdFor(app, artifact)
            val lock = locks.getOrPut(fileId) { Mutex() }
            val followed = followRunningDownload(lock, File(downloadsDir, "$fileId.apk.part"))
            try {
                val readyFile = File(downloadsDir, "$fileId.apk")
                if (followed && readyFile.exists()) {
                    emit(DownloadStatus.ReadyToInstall(readyFile.absolutePath))
                } else {
                    fetch(app, artifact, token, fileId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (
                @Suppress("TooGenericExceptionCaught") exception: Exception,
            ) {
                // whatever went wrong, it ends as a message on the app, never as the app closing
                emit(DownloadStatus.Failed(unexpectedFailure(exception)))
            } finally {
                lock.unlock()
            }
        }.flowOn(Dispatchers.IO)

    // takes the file's lock. If the background check or Update All already has this build coming, it shows that
    // download's progress until it ends instead of writing over it; true when it had to wait
    private suspend fun FlowCollector<DownloadStatus>.followRunningDownload(
        lock: Mutex,
        partFile: File,
    ): Boolean {
        var waited = false
        while (!lock.tryLock()) {
            waited = true
            emit(DownloadStatus.Downloading(partFile.length(), null))
            delay(FOLLOW_POLL_MS)
        }
        return waited
    }

    // from the first byte to a verified file ready to install. If the file disappears while it's being worked on (the
    // phone's own "Clear cache", say), it starts again once, and only then gives up with a plain explanation
    private suspend fun FlowCollector<DownloadStatus>.fetch(
        app: AppProfile,
        artifact: ArtifactInfo,
        token: String?,
        fileId: String,
    ) {
        val partFile = File(downloadsDir, "$fileId.apk.part")
        val readyFile = File(downloadsDir, "$fileId.apk")
        val storageProblem = checkStoragePreflight(artifact, token)
        if (storageProblem != null) {
            emit(DownloadStatus.Failed(storageProblem))
            return
        }
        var outcome = Outcome.CLEARED
        var attempt = 0
        while (outcome == Outcome.CLEARED && attempt < ATTEMPTS) {
            if (attempt > 0) emit(DownloadStatus.Downloading(0L, null))
            outcome = attemptOnce(app, artifact, token, partFile, readyFile)
            attempt++
        }
        if (outcome == Outcome.CLEARED) emit(DownloadStatus.Failed(CLEARED_MESSAGE))
    }

    // how an attempt ended: settled (ready, or failed with its reason already said), or its file went missing
    private enum class Outcome { SETTLED, CLEARED }

    private suspend fun FlowCollector<DownloadStatus>.attemptOnce(
        app: AppProfile,
        artifact: ArtifactInfo,
        token: String?,
        partFile: File,
        readyFile: File,
    ): Outcome {
        val downloadFailure = runDownload(artifact, token, partFile, this)
        if (downloadFailure != null) {
            emit(DownloadStatus.Failed(downloadFailure))
            return Outcome.SETTLED
        }
        emit(DownloadStatus.Verifying)
        val check = runCatching { verify(artifact, app.packageName, partFile) }
        // a file that couldn't be read is a file that's gone; any other failure to check is never taken as a pass
        check.exceptionOrNull()?.let { if (it !is IOException) throw it }
        val rejection = check.getOrNull()
        return when {
            check.isFailure || !partFile.exists() -> Outcome.CLEARED
            rejection != null -> {
                partFile.delete()
                emit(DownloadStatus.Failed(rejection))
                Outcome.SETTLED
            }
            // a move, not a copy: instant, no second copy on disk, and the ready file is never left half written
            runCatching { Files.move(partFile.toPath(), readyFile.toPath(), ATOMIC_MOVE) }.isFailure -> Outcome.CLEARED
            else -> {
                KrateMemory.noteVerified()
                emit(DownloadStatus.ReadyToInstall(readyFile.absolutePath))
                Outcome.SETTLED
            }
        }
    }

    // plain words for the unexpected, never an exception's own text, which can carry file paths
    private fun unexpectedFailure(exception: Exception): String =
        if (exception is IOException) {
            "Something got in the way of the download. Try again."
        } else {
            "The download didn't finish. Try again."
        }

    override fun deleteDownloadedFile(filePath: String) {
        File(filePath).delete()
    }

    override fun clearCache(keep: Set<String>): Long {
        val files = downloadsDir.listFiles() ?: return 0L
        return files
            .filterNot { file -> file.absolutePath in keep || locks[file.name.fileId()]?.isLocked == true }
            .sumOf { file -> file.length().also { file.delete() } }
    }

    // "<id>.apk" and "<id>.apk.part" are both the download <id>
    private fun String.fileId(): String = removeSuffix(".part").removeSuffix(".apk")

    override fun existingReadyFile(
        app: AppProfile,
        artifact: ArtifactInfo,
    ): String? {
        val readyFile = File(downloadsDir, "${fileIdFor(app, artifact)}.apk")
        return if (readyFile.exists()) readyFile.absolutePath else null
    }

    override fun adoptReadyFile(
        app: AppProfile,
        artifact: ArtifactInfo,
        file: File,
    ) {
        downloadsDir.mkdirs()
        val readyFile = File(downloadsDir, "${fileIdFor(app, artifact)}.apk")
        if (!file.renameTo(readyFile)) {
            file.copyTo(readyFile, overwrite = true)
            file.delete()
        }
    }

    override fun forgetDownloads(app: AppProfile) {
        val prefix = "${app.id}-"
        downloadsDir.listFiles()?.forEach { file -> if (file.name.startsWith(prefix)) file.delete() }
    }

    override fun pruneOtherBuilds(
        app: AppProfile,
        keep: ArtifactInfo,
        otherAppIds: Collection<String>,
    ) {
        val keepId = fileIdFor(app, keep)
        val prefix = "${app.id}-"
        // an app whose id extends this one's ("reader" vs "reader-plus") owns its own files
        val longerIds = otherAppIds.filter { it != app.id && it.startsWith(prefix) }.map { "$it-" }
        downloadsDir.listFiles()?.forEach { file ->
            val id = file.name.removeSuffix(".part").removeSuffix(".apk")
            if (id.startsWith(prefix) && id != keepId && longerIds.none { id.startsWith(it) }) file.delete()
        }
    }

    // the build (or, for manifests without build ids, the version) is part of the file name, not
    // just app.id - otherwise a stale .part/.apk from a different version, or from an older build of
    // the same version (a rebuild keeps the app's own version), could look resumable/ready here
    private fun fileIdFor(
        app: AppProfile,
        artifact: ArtifactInfo,
    ): String {
        val build = artifact.buildId ?: artifact.versionName
        return "${app.id}-${build.replace(UNSAFE_FILE_NAME_CHARS, "_")}"
    }

    // returns a user-facing failure message, or null on success. A dropped connection picks up where it stopped a few
    // times before giving up; a refusal from the server doesn't. A cancellation (the user tapped Cancel, or left the
    // screen) is rethrown rather than reported as a failed download
    private suspend fun runDownload(
        artifact: ArtifactInfo,
        token: String?,
        partFile: File,
        collector: FlowCollector<DownloadStatus>,
    ): String? {
        val pauses = retryDelaysMs.iterator()
        var failure: IOException?
        do {
            failure =
                try {
                    streamDownload(artifact, token, partFile, collector)
                    null
                } catch (exception: IOException) {
                    exception
                }
            val retry = failure != null && failure !is UserFacingIOException && pauses.hasNext()
            if (retry) delay(pauses.next())
        } while (retry)
        return failure?.let(::friendlyNetworkError)
    }

    private fun checkStoragePreflight(
        artifact: ArtifactInfo,
        token: String?,
    ): String? {
        val contentLength = headContentLength(artifact, token)
        val required = ((contentLength ?: DEFAULT_MIN_FREE_BYTES) * STORAGE_SAFETY_MARGIN).toLong()
        val available = runCatching { StatFs(downloadsDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (available < required) {
            val requiredMb = required / BYTES_PER_MB
            val availableMb = available / BYTES_PER_MB
            return "Not enough storage. This needs about $requiredMb MB free, but only $availableMb MB is available."
        }
        return null
    }

    private fun headContentLength(
        artifact: ArtifactInfo,
        token: String?,
    ): Long? =
        runCatching {
            httpClient
                .newCall(authorizedRequestBuilder(artifact, token).head().build())
                .execute()
                .use { response ->
                    response.header("Content-Length")?.toLongOrNull()
                }
        }.getOrNull()

    // a plain browser_download_url needs no headers, but a private/draft release asset's
    // api.github.com URL only returns the actual binary (rather than JSON asset metadata) with both
    // an authenticated request and this Accept header
    private fun authorizedRequestBuilder(
        artifact: ArtifactInfo,
        token: String?,
    ): Request.Builder {
        val builder = Request.Builder().url(artifact.downloadUrl)
        if (artifact.requiresAuth && token != null && mayReceiveToken(artifact.downloadUrl)) {
            builder.header("Authorization", "Bearer $token")
            builder.header("Accept", "application/octet-stream")
        }
        return builder
    }

    // a bare "Server returned HTTP 403" told the user nothing actionable - for a requiresAuth
    // artifact hosted on the private artifacts repo, this almost always means the token is scoped
    // to the wrong repo, was created before being added as a collaborator there, or was revoked
    // (GitHub sometimes reports 404 instead of 403 to avoid confirming a private resource exists
    // to a token that can't see it)
    private fun downloadFailureMessage(
        artifact: ArtifactInfo,
        code: Int,
    ): String {
        val isAuthCode = code == HTTP_UNAUTHORIZED || code == HTTP_FORBIDDEN || code == HTTP_NOT_FOUND
        if (!artifact.requiresAuth || !isAuthCode) return friendlyHttpError(code)
        return "GitHub didn't allow this download. Your access token in Settings > GitHub access may " +
            "have expired or been removed. Add a new one and try again."
    }

    // streams the response body to the part file, resuming from its existing length when the server allows it
    private suspend fun streamDownload(
        artifact: ArtifactInfo,
        token: String?,
        partFile: File,
        collector: FlowCollector<DownloadStatus>,
    ) {
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val requestBuilder = authorizedRequestBuilder(artifact, token)
        if (existingBytes > 0) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }
        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            // the part file already holds the whole thing; verification decides whether it's any good
            if (response.code == HTTP_RANGE_NOT_SATISFIABLE && existingBytes > 0) return
            if (!response.isSuccessful) throw UserFacingIOException(downloadFailureMessage(artifact, response.code))
            val resuming = response.code == HTTP_PARTIAL_CONTENT
            val body = response.body
            val totalBytes = resolveTotalBytes(response, resuming, existingBytes, body.contentLength())
            val startingAt = if (resuming) existingBytes else 0L
            writeBody(body.byteStream(), partFile, append = resuming, startingAt = startingAt) { written ->
                collector.emit(DownloadStatus.Downloading(bytesDownloaded = written, totalBytes = totalBytes))
            }
        }
    }

    private fun resolveTotalBytes(
        response: Response,
        resuming: Boolean,
        existingBytes: Long,
        bodyContentLength: Long,
    ): Long {
        if (resuming) {
            val total = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
            return total ?: (existingBytes + bodyContentLength)
        }
        return bodyContentLength
    }

    private suspend fun writeBody(
        input: InputStream,
        partFile: File,
        append: Boolean,
        startingAt: Long,
        onProgress: suspend (Long) -> Unit,
    ) {
        input.use { stream ->
            FileOutputStream(partFile, append).use { output ->
                copyWithProgress(stream, output, startingAt, onProgress)
            }
        }
    }

    private suspend fun copyWithProgress(
        input: InputStream,
        output: FileOutputStream,
        startingAt: Long,
        onProgress: suspend (Long) -> Unit,
    ) {
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        var written = startingAt
        var sinceLastEmit = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            // a cancelled download stops writing now, so one started straight after doesn't wait long for the file
            currentCoroutineContext().ensureActive()
            output.write(buffer, 0, read)
            written += read
            sinceLastEmit += read
            if (sinceLastEmit >= PROGRESS_EMIT_INTERVAL_BYTES) {
                sinceLastEmit = 0L
                onProgress(written)
            }
        }
        onProgress(written)
    }

    private fun verify(
        artifact: ArtifactInfo,
        expectedPackageName: String,
        file: File,
    ): String? {
        // a tracked app's build can come without a published digest; its pinned signature still has to match below
        val hashMatches = artifact.sha256.isBlank() || hashesMatch(artifact.sha256, sha256Hex(file))
        val archiveInfo = archiveReader.read(file.absolutePath)
        return when {
            !hashMatches -> {
                "The download was damaged or changed on the way, so it wasn't installed. Try downloading again."
            }

            archiveInfo == null -> {
                "The downloaded file isn't a valid app package. Try downloading again."
            }

            archiveInfo.packageName != expectedPackageName -> {
                "The downloaded app isn't the one this page is for, so it wasn't installed."
            }

            !hashesMatch(artifact.certificateSha256, archiveInfo.certificateSha256Hex) -> {
                "The download isn't signed by the expected developer, so it wasn't installed for your safety."
            }

            else -> {
                null
            }
        }
    }
}
