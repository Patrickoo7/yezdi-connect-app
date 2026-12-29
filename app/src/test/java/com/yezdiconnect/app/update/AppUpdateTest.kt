package com.yezdiconnect.app.update

import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.BuildConfig
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.web.Web
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

private const val FILE = "https://github.com/Patrickoo7/yezdi-connect-app/releases/download/v99.0.0/yezdi-connect.apk"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class AppUpdateTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val installer get() = app.packageManager.packageInstaller
    private var riding = false
    private var download: (String) -> InputStream = { ByteArrayInputStream(ByteArray(300_000)) }
    private var asked: String? = null

    /** The part of GitHub's answer that counts, taken from the real one on 2026-12-29. */
    private fun github(tag: String, url: String = FILE, name: String = "yezdi-connect.apk") = Web.Answer(
        200,
        """{"tag_name":"$tag","prerelease":false,"draft":false,"assets":[{"browser_download_url":"$url","name":"$name","size":300000,"state":"uploaded"}]}""",
    )

    private fun update(answer: () -> Web.Answer) =
        AppUpdate(app, app.appScope, { url, _, _ -> asked = url; answer() }, app.diag, busy = { riding }, open = { download(it) })

    private fun AppUpdate.settled(): UpdateState? {
        val end = System.currentTimeMillis() + 5_000
        do {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        } while ((state.value is UpdateState.Checking || state.value is UpdateState.Loading) && System.currentTimeMillis() < end)
        return state.value
    }

    private fun checked(answer: () -> Web.Answer) = update(answer).apply { check() }.settled()

    @Test fun `versions are compared as numbers`() {
        for ((new, old) in listOf("0.6.1" to "0.6.0", "0.10.0" to "0.9.9", "1.0" to "0.9.9", "0.6.0.1" to "0.6.0")) assertTrue("$new after $old", isNewer(new, old))
        for ((new, old) in listOf("0.6.0" to "0.6.0", "0.5.9" to "0.6.0", "0.6" to "0.6.0", "latest" to "0.6.0", "" to "0.6.0")) assertFalse("$new after $old", isNewer(new, old))
    }

    @Test fun `a newer version is offered, the same or an older one isn't`() {
        assertEquals(UpdateState.Offer("99.0.0", FILE, 300_000), checked { github("v99.0.0") })
        assertEquals("https://api.github.com/repos/Patrickoo7/yezdi-connect-app/releases/latest", asked)
        assertEquals(UpdateState.Newest, checked { github("v${BuildConfig.VERSION_NAME}") })
        assertEquals(UpdateState.Newest, checked { github("v0.1.0") })
        assertEquals("nothing published yet", UpdateState.Newest, checked { Web.Answer(404, "{}") })
    }

    @Test fun `only the app's own file from its own project counts`() {
        assertEquals(UpdateState.CheckFailed, checked { github("v99.0.0", url = "https://github.com/someone/else/releases/download/v99.0.0/yezdi-connect.apk") })
        assertEquals(UpdateState.CheckFailed, checked { github("v99.0.0", name = "other.apk") })
    }

    @Test fun `no internet or a strange answer is said to be a failed check`() {
        assertEquals(UpdateState.CheckFailed, checked { throw IOException() })
        assertEquals(UpdateState.CheckFailed, checked { Web.Answer(403, """{"message":"rate limit"}""") })
        assertEquals(UpdateState.CheckFailed, checked { Web.Answer(200, "<html>") })
    }

    @Test fun `installing hands the file to Android, for this app only`() {
        val update = update { github("v99.0.0") }.apply { check(); settled(); install() }
        assertTrue("${update.settled()}", update.settled() is UpdateState.Installing)
        assertEquals(app.packageName, installer.mySessions.single().appPackageName)
    }

    @Test fun `a broken download leaves nothing behind and can be tried again`() {
        download = { object : InputStream() { override fun read(): Int = throw IOException("cut off") } }
        val update = update { github("v99.0.0") }.apply { check(); settled(); install() }
        assertEquals(UpdateState.Offer("99.0.0", FILE, 300_000, R.string.update_problem_offline), update.settled())
        assertTrue(installer.mySessions.isEmpty())
        download = { ByteArrayInputStream(ByteArray(300_000)) }
        update.install()
        assertTrue(update.settled() is UpdateState.Installing)
    }

    @Test fun `never during a ride, not even one that began while the file was loading`() {
        riding = true
        val update = update { github("v99.0.0") }.apply { check(); settled(); install() }
        assertEquals(R.string.update_problem_busy, (update.settled() as UpdateState.Offer).problem)
        assertTrue(installer.mySessions.isEmpty())
        riding = false
        download = { riding = true; ByteArrayInputStream(ByteArray(300_000)) }
        update.install()
        assertEquals(R.string.update_problem_busy, (update.settled() as UpdateState.Offer).problem)
        assertTrue(installer.mySessions.isEmpty())
    }

    /** Android's answer to the update that is being installed. */
    private fun android(update: AppUpdate, status: Int, extras: Intent.() -> Unit = {}) =
        update.onAnswer(Intent().putExtra(PackageInstaller.EXTRA_STATUS, status).apply(extras))

    @Test fun `when Android wants a confirmation, its question is shown`() {
        val update = update { github("v99.0.0") }.apply { check(); settled(); install(); settled() }
        android(update, PackageInstaller.STATUS_PENDING_USER_ACTION) { putExtra(Intent.EXTRA_INTENT, Intent("android.content.pm.action.CONFIRM_INSTALL")) }
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity.action)
        assertTrue(update.state.value is UpdateState.Installing)
    }

    @Test fun `when Android stops the update, the reason is clear and the offer stays`() {
        for ((status, problem) in listOf(
            PackageInstaller.STATUS_FAILURE_ABORTED to R.string.update_problem_stopped, // how Android reports Play Protect
            PackageInstaller.STATUS_FAILURE_BLOCKED to R.string.update_problem_stopped,
            PackageInstaller.STATUS_FAILURE_STORAGE to R.string.update_problem_space,
            PackageInstaller.STATUS_FAILURE_CONFLICT to R.string.update_problem_refused,
        )) {
            val update = update { github("v99.0.0") }.apply { check(); settled(); install(); settled() }
            android(update, status)
            assertEquals(UpdateState.Offer("99.0.0", FILE, 300_000, problem), update.state.value)
        }
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
