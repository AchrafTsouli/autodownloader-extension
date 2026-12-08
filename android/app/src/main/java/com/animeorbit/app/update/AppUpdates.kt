package com.animeorbit.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Updates from the project's GitHub Releases: a release tagged
 * `android-v<version>` with the signed APK attached. The app compares the tag
 * with its own version, downloads the APK and hands it to Android's installer,
 * which asks the user to confirm (and, the first time, to allow Anime Orbit to
 * install apps). The APK must be signed with the same release key, or Android
 * refuses it; see tools/release-android.ps1.
 */
object AppUpdates {
    private const val TAG = "OrbitUpdate"
    const val REPOSITORY = "AchrafTsouli/autodownloader-extension"
    const val TAG_PREFIX = "android-v"
    private const val ACTION_INSTALLED = "com.animeorbit.app.UPDATE_INSTALLED"

    data class Release(val version: String, val notes: String, val apkUrl: String, val size: Long, val page: String)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val percent: Int) : State
        data object Installing : State
        data class Failed(val message: String) : State
    }

    var state by mutableStateOf<State>(State.Idle); private set
    /** The user said "Later" to this version: no more prompts for it until the next one. */
    var dismissed by mutableStateOf<String?>(null)

    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    fun installedVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    /** 1.10.0 > 1.9.2; missing parts count as 0. */
    fun newer(candidate: String, current: String): Boolean {
        val a = candidate.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** The newest published Android release, from the releases list (the repository also has other releases). */
    fun parseLatest(json: String): Release? {
        val releases = JSONArray(json)
        var best: Release? = null
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue
            val tag = release.optString("tag_name")
            if (!tag.startsWith(TAG_PREFIX)) continue
            val assets = release.optJSONArray("assets") ?: continue
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk", true) } ?: continue
            val candidate = Release(tag.removePrefix(TAG_PREFIX), release.optString("body").trim(), apk.getString("browser_download_url"),
                apk.optLong("size"), release.optString("html_url"))
            if (best == null || newer(candidate.version, best.version)) best = candidate
        }
        return best
    }

    /** Asks GitHub for the newest release; [quiet] keeps errors out of [state] (automatic checks). */
    suspend fun check(context: Context, quiet: Boolean = false) {
        if (state is State.Downloading || state is State.Installing) return
        if (!quiet) state = State.Checking
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url("https://api.github.com/repos/$REPOSITORY/releases?per_page=30")
                    .header("Accept", "application/vnd.github+json").header("User-Agent", "AnimeOrbit-Android").build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("GitHub answered HTTP ${response.code}")
                    parseLatest(response.body.string())
                }
            }
        }
        result.onSuccess { release ->
            state = if (release != null && newer(release.version, installedVersion(context))) State.Available(release)
                else if (quiet) State.Idle else State.UpToDate
        }.onFailure {
            Log.w(TAG, "update check failed", it)
            state = if (quiet) State.Idle else State.Failed(it.message ?: "Could not reach GitHub")
        }
    }

    /** Downloads the APK into an installer session, then Android shows its confirmation. */
    suspend fun install(context: Context, release: Release) {
        state = State.Downloading(release, 0)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    client.newCall(Request.Builder().url(release.apkUrl).header("User-Agent", "AnimeOrbit-Android").build()).execute().use { response ->
                        if (!response.isSuccessful) throw IOException("Download failed (HTTP ${response.code})")
                        val total = response.body.contentLength().takeIf { it > 0 } ?: release.size
                        session.openWrite("anime-orbit.apk", 0, total.takeIf { it > 0 } ?: -1).use { out ->
                            val input = response.body.byteStream()
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            var shown = -1
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                done += read
                                val percent = if (total > 0) (done * 100 / total).toInt() else 0
                                if (percent != shown) { shown = percent; withContext(Dispatchers.Main) { state = State.Downloading(release, percent) } }
                            }
                            session.fsync(out)
                        }
                    }
                    val intent = Intent(context, UpdateReceiver::class.java).setAction(ACTION_INSTALLED)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
                }
            }
        }
        state = result.fold({ State.Installing }, { State.Failed(it.message ?: "The update could not be installed") })
    }

    internal fun installerAnswered(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> state = State.Idle
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Log.w(TAG, "install failed: $status $message")
                state = State.Failed(when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "Update cancelled"
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "This update is signed with a different key than the installed app"
                    else -> message ?: "The update could not be installed"
                })
            }
        }
    }
}

/** Android's installer reports here: ask the user to confirm, or show the result. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = AppUpdates.installerAnswered(context, intent)
}
