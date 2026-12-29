package com.yezdiconnect.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.IntentCompat
import com.yezdiconnect.app.BuildConfig
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.diag.DiagLog
import com.yezdiconnect.app.web.Web
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.URL

private const val PROJECT = "Patrickoo7/yezdi-connect-app"

sealed interface UpdateState {
    data object Checking : UpdateState
    data object Newest : UpdateState
    data object CheckFailed : UpdateState

    /** There is a newer version. [problem] is why the last try to install it failed. */
    data class Offer(val version: String, val url: String, val size: Long, @StringRes val problem: Int? = null) : UpdateState
    data class Loading(val offer: Offer, val percent: Int) : UpdateState
    data class Installing(val offer: Offer) : UpdateState
}

/** Whether [version] comes after [than]. "0.10.0" comes after "0.9.0". */
fun isNewer(version: String, than: String): Boolean {
    val a = version.split('.').map { it.toIntOrNull() ?: return false }
    val b = than.split('.').map { it.toIntOrNull() ?: return false }
    return (0 until maxOf(a.size, b.size)).map { a.getOrElse(it) { 0 }.compareTo(b.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } == 1
}

/**
 * Looks for a newer version among the project's releases on GitHub and hands it to Android, only when the rider asks.
 * Android accepts it only if it is this app, signed with the same key: nobody else can make an update.
 */
class AppUpdate(
    private val context: Context,
    private val scope: CoroutineScope,
    private val web: Web,
    private val diag: DiagLog,
    /** Whether something is being recorded. An update closes the app. */
    private val busy: () -> Boolean,
    private val open: (String) -> InputStream = ::download,
) {
    private val _state = MutableStateFlow<UpdateState?>(null)
    val state: StateFlow<UpdateState?> = _state.asStateFlow()
    private val installer get() = context.packageManager.packageInstaller

    fun check() {
        _state.value = UpdateState.Checking
        scope.launch(Dispatchers.Main.immediate) {
            _state.value = try {
                val answer = web.ask("https://api.github.com/repos/$PROJECT/releases/latest", mapOf("Accept" to "application/vnd.github+json"), null)
                when (answer.code) {
                    200 -> newest(JSONObject(answer.body))
                    404 -> UpdateState.Newest // nothing is published
                    else -> UpdateState.CheckFailed
                }
            } catch (_: IOException) {
                UpdateState.CheckFailed
            } catch (_: JSONException) {
                UpdateState.CheckFailed
            }
        }
    }

    private fun newest(release: JSONObject): UpdateState {
        val version = release.getString("tag_name").removePrefix("v")
        if (!isNewer(version, BuildConfig.VERSION_NAME)) return UpdateState.Newest
        val files = release.getJSONArray("assets")
        val file = (0 until files.length()).map(files::getJSONObject).firstOrNull { it.optString("name") == "yezdi-connect.apk" }
        val url = file?.optString("browser_download_url").orEmpty()
        if (file == null || !url.startsWith("https://github.com/$PROJECT/releases/download/")) return UpdateState.CheckFailed
        return UpdateState.Offer(version, url, file.getLong("size"))
    }

    fun install() {
        val offer = state.value as? UpdateState.Offer ?: return
        _state.value = UpdateState.Loading(offer, 0)
        scope.launch(Dispatchers.Main.immediate) {
            val problem = try {
                if (busy()) R.string.update_problem_busy else handOver(offer)
            } catch (e: IOException) {
                diag.log("UPDATE", "Download: $e")
                R.string.update_problem_offline
            } catch (e: SecurityException) {
                diag.log("UPDATE", "Android: $e")
                R.string.update_problem_refused
            }
            if (problem != null) _state.value = offer.copy(problem = problem)
        }
    }

    /** Loads the file and asks Android to install it. Returns a problem, or null when Android has taken over. */
    private suspend fun handOver(offer: UpdateState.Offer): Int? {
        val session = withContext(Dispatchers.IO) { load(offer) }
        if (busy()) { // a ride began in the meantime
            installer.abandonSession(session)
            return R.string.update_problem_busy
        }
        _state.value = UpdateState.Installing(offer)
        // Android fills in its answer, so the intent has to be changeable. It can only reach this app's own receiver.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val answer = PendingIntent.getBroadcast(context, 0, Intent(context, UpdateAnswer::class.java), flags)
        installer.openSession(session).use { it.commit(answer.intentSender) }
        return null
    }

    private fun load(offer: UpdateState.Offer): Int {
        installer.mySessions.forEach { installer.abandonSession(it.sessionId) } // left from a try that was cut off
        val params = SessionParams(SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName) // it may replace this app and nothing else
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(SessionParams.USER_ACTION_NOT_REQUIRED) // the rider has just asked for it
        val id = installer.createSession(params)
        var complete = false
        try {
            installer.openSession(id).use { session ->
                session.openWrite("app", 0, offer.size).use { to ->
                    open(offer.url).use { from ->
                        val buffer = ByteArray(64 * 1024)
                        var loaded = 0L
                        while (true) {
                            val count = from.read(buffer)
                            if (count < 0) break
                            to.write(buffer, 0, count)
                            loaded += count
                            _state.value = UpdateState.Loading(offer, (loaded * 100 / offer.size.coerceAtLeast(1)).toInt().coerceAtMost(100))
                        }
                    }
                    session.fsync(to)
                }
            }
            complete = true
        } finally {
            if (!complete) installer.abandonSession(id)
        }
        return id
    }

    /** Android's answer: a question for the rider, or why it didn't install the update. After a success this app no longer runs. */
    fun onAnswer(answer: Intent) {
        val status = answer.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            IntentCompat.getParcelableExtra(answer, Intent.EXTRA_INTENT, Intent::class.java)
                ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        diag.log("UPDATE", "Android: $status ${answer.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        val offer = (state.value as? UpdateState.Installing)?.offer ?: return
        _state.value = offer.copy(
            problem = when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED, PackageInstaller.STATUS_FAILURE_BLOCKED -> R.string.update_problem_stopped
                PackageInstaller.STATUS_FAILURE_STORAGE -> R.string.update_problem_space
                else -> R.string.update_problem_refused
            },
        )
    }
}

private fun download(url: String): InputStream = URL(url).openConnection().run {
    connectTimeout = 10_000
    readTimeout = 20_000
    getInputStream()
}

/** Receives Android's answer to an update. */
class UpdateAnswer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = (context.applicationContext as YezdiApp).appUpdate.onAnswer(intent)
}
