package com.yezdiconnect.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.bike.RecorderState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port-420dpi")
class RecorderScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val all get() = compose.onAllNodesWithText("Share all saved recordings")

    private fun file(name: String) =
        File(app.filesDir, "recordings").apply { mkdirs() }.resolve(name).apply { writeText(name) }

    private fun open(state: RecorderState = RecorderState.Idle) {
        app.bikeRecorder.showSample(state, emptyList(), null)
        compose.setContent { RecorderScreen(app) }
        compose.waitForIdle()
    }

    @Suppress("DEPRECATION")
    @Test fun `all saved recordings can be sent from the first screen`() {
        file("bike-1.txt"); file("bike-2.txt")
        open()
        all.assertCountEquals(1)
        compose.onNodeWithText("Share all saved recordings").performScrollTo().performClick()
        compose.waitForIdle()
        val send = shadowOf(app).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, send.action)
        assertEquals(2, send.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!.size)
    }

    @Test fun `no button without a recording`() {
        open()
        all.assertCountEquals(0)
    }

    @Test fun `no button while recording`() {
        file("bike-1.txt")
        open(RecorderState.Recording("Bike", System.currentTimeMillis(), file("bike-2.txt")))
        all.assertCountEquals(0)
    }

    @Test fun `after a recording the button is there only if an earlier one exists`() {
        val current = file("bike-2.txt")
        open(RecorderState.Finished("Bike", current, 3, "Stopped by rider"))
        all.assertCountEquals(0)
        file("bike-1.txt")
        app.bikeRecorder.showSample(RecorderState.Failed("Bike", "No.", null), emptyList(), null)
        compose.waitForIdle()
        app.bikeRecorder.showSample(RecorderState.Finished("Bike", current, 3, "Stopped by rider"), emptyList(), null)
        compose.waitForIdle()
        all.assertCountEquals(1)
    }
}
