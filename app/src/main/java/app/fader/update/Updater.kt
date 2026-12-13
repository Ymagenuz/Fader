package app.fader.update

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A published version of Fader that can be installed over this one. */
data class Release(
    val version: String,
    val apkUrl: String,
    val apkSize: Long,
    /** Hex SHA-256 of the APK as GitHub reports it, when it does. */
    val sha256: String?,
)

enum class UpdateFailure {
    /** GitHub could not be reached or answered with an error. */
    Network,
    /** The download did not match what GitHub said it should be, or Android found it damaged. */
    Corrupt,
    /** The update is signed with a different key than the installed app, e.g. over a debug build. */
    Incompatible,
    /** Android or the phone's settings refused the install. */
    Blocked,
    Storage,
    Other,
}

sealed interface UpdateState {
    /** Not checked since the app started. */
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    /** @param progress 0..1 */
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    /** Downloaded; Android wants the user to confirm the install on its own screen. */
    data class Confirm(val release: Release, val intent: Intent) : UpdateState
    /** Handed to Android, which replaces the app and restarts it. */
    data class Installing(val release: Release) : UpdateState
    /** @param release what to offer again, if the failure came after an update was found. */
    data class Failed(val failure: UpdateFailure, val release: Release?) : UpdateState
}

/**
 * Updates Fader from its GitHub releases. Checks the latest release, and when its version is
 * newer, streams its APK into an Android install session. Android itself makes sure the update
 * is signed with the same key as the installed app, and asks the user before installing.
 */
class Updater(private val app: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val installedVersion: String =
        app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "?"

    private val busy: Boolean
        get() = when (state.value) {
            UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Confirm, is UpdateState.Installing -> true
            else -> false
        }

    /** Checks at most once a day, quietly: a failure leaves nothing on screen. */
    fun checkIfDue() {
        val last = prefs.getLong(KEY_LAST_CHECK, 0L)
        if (System.currentTimeMillis() - last >= CHECK_INTERVAL_MS) check(quiet = true)
    }

    fun check(quiet: Boolean = false) {
        if (busy) return
        val before = state.value
        if (!quiet) _state.value = UpdateState.Checking
        scope.launch {
            val latest = try {
                withContext(Dispatchers.IO) { fetchLatest() }
            } catch (e: IOException) {
                Log.w(TAG, "update check failed: $e")
                _state.value = if (quiet) before else UpdateState.Failed(UpdateFailure.Network, null)
                return@launch
            } catch (e: org.json.JSONException) {
                Log.w(TAG, "unexpected answer from GitHub: $e")
                _state.value = if (quiet) before else UpdateState.Failed(UpdateFailure.Network, null)
                return@launch
            }
            prefs.edit { putLong(KEY_LAST_CHECK, System.currentTimeMillis()) }
            _state.value = if (latest != null && isNewer(latest.version, installedVersion)) {
                UpdateState.Available(latest)
            } else {
                UpdateState.UpToDate
            }
        }
    }

    /** Downloads the update found by [check] and hands it to Android to install. */
    fun install() {
        val release = when (val s = state.value) {
            is UpdateState.Available -> s.release
            is UpdateState.Failed -> s.release
            else -> null
        } ?: return
        _state.value = UpdateState.Downloading(release, 0f)
        scope.launch {
            val installer = app.packageManager.packageInstaller
            var sessionId = -1
            try {
                withContext(Dispatchers.IO) {
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                        setAppPackageName(app.packageName)
                        if (release.apkSize > 0) setSize(release.apkSize)
                    }
                    sessionId = installer.createSession(params)
                    installer.openSession(sessionId).use { session ->
                        download(release, session)
                        val status = Intent(app, InstallReceiver::class.java).setAction(InstallReceiver.ACTION_STATUS)
                        // Mutable: Android adds the outcome to it.
                        val sender = PendingIntent.getBroadcast(
                            app, sessionId, status, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                        ).intentSender
                        session.commit(sender)
                    }
                }
                // Android may already have asked for confirmation; that must not be overwritten.
                if (state.value is UpdateState.Downloading) _state.value = UpdateState.Installing(release)
            } catch (e: CancellationException) {
                abandon(installer, sessionId)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update download failed: $e")
                abandon(installer, sessionId)
                val failure = (e as? UpdateException)?.failure ?: when (e) {
                    is IOException -> UpdateFailure.Network
                    else -> UpdateFailure.Other
                }
                _state.value = UpdateState.Failed(failure, release)
            }
        }
    }

    /** The confirmation screen has been opened; it reports back through [onInstallResult]. */
    fun onConfirmShown() {
        val s = state.value
        if (s is UpdateState.Confirm) _state.value = UpdateState.Installing(s.release)
    }

    internal fun onNeedsConfirmation(intent: Intent) {
        val release = release() ?: return
        _state.value = UpdateState.Confirm(release, intent)
    }

    internal fun onInstallResult(status: Int, message: String?) {
        Log.i(TAG, "install status $status: $message")
        val release = release() ?: return
        _state.value = when (status) {
            // On success Android replaces the app and this process ends; nothing to show.
            PackageInstaller.STATUS_SUCCESS -> UpdateState.Installing(release)
            // Cancelled on the confirmation screen: offer it again.
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Available(release)
            PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UpdateState.Failed(UpdateFailure.Incompatible, release)
            PackageInstaller.STATUS_FAILURE_INVALID -> UpdateState.Failed(UpdateFailure.Corrupt, release)
            PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateState.Failed(UpdateFailure.Blocked, release)
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Failed(UpdateFailure.Storage, release)
            else -> UpdateState.Failed(UpdateFailure.Other, release)
        }
    }

    private fun release(): Release? = when (val s = state.value) {
        is UpdateState.Available -> s.release
        is UpdateState.Downloading -> s.release
        is UpdateState.Confirm -> s.release
        is UpdateState.Installing -> s.release
        is UpdateState.Failed -> s.release
        else -> null
    }

    /** The newest published release that carries an APK, or null if there is none. */
    private fun fetchLatest(): Release? {
        val connection = open(LATEST_RELEASE_URL).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> Unit
                // No release published yet.
                HttpURLConnection.HTTP_NOT_FOUND -> return null
                else -> throw IOException("GitHub answered $code")
            }
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length())
                .map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk", ignoreCase = true) }
                ?: return null
            return Release(
                version = json.getString("tag_name").removePrefix("v"),
                apkUrl = apk.getString("browser_download_url"),
                apkSize = apk.optLong("size", -1L),
                sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun download(release: Release, session: PackageInstaller.Session) {
        val connection = open(release.apkUrl)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("download answered ${connection.responseCode}")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
            val digest = MessageDigest.getInstance("SHA-256")
            session.openWrite("fader.apk", 0, if (total > 0) total else -1L).use { out ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != shown) {
                                shown = percent
                                _state.value = UpdateState.Downloading(release, percent / 100f)
                            }
                        }
                    }
                }
                session.fsync(out)
            }
            val expected = release.sha256
            if (expected != null) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expected, ignoreCase = true)) throw UpdateException(UpdateFailure.Corrupt)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            // GitHub's API refuses requests without one.
            setRequestProperty("User-Agent", "Fader-Android/$installedVersion")
        }

    private fun abandon(installer: PackageInstaller, sessionId: Int) {
        if (sessionId < 0) return
        try {
            installer.abandonSession(sessionId)
        } catch (e: SecurityException) {
            // Already committed or gone.
        }
    }

    private class UpdateException(val failure: UpdateFailure) : Exception(failure.name)

    companion object {
        private const val TAG = "Fader"
        private const val LATEST_RELEASE_URL = "https://api.github.com/repos/Ymagenuz/Fader/releases/latest"
        private const val KEY_LAST_CHECK = "last_check"
        private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
        private const val TIMEOUT_MS = 20_000

        /** Compares dotted version numbers part by part, so 1.10 is newer than 1.9. */
        internal fun isNewer(candidate: String, installed: String): Boolean {
            val a = parts(candidate)
            val b = parts(installed)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        private fun parts(version: String): List<Int> =
            version.split('.', '-', '+').map { part -> part.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    }
}
