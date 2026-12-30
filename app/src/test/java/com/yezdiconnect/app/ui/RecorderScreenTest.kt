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
import com.yezdiconnect.app.bike.CharacteristicStat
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

    private fun open(
        state: RecorderState = RecorderState.Idle,
        stats: List<CharacteristicStat> = emptyList(),
        waitingSince: Long? = null,
    ) {
        app.bikeRecorder.showSample(state, stats, null, waitingSince = waitingSince)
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

    @Test fun `while waiting it counts down from 1_50, and says ready once done or after 110 s`() {
        val rec = RecorderState.Recording("Bike", System.currentTimeMillis(), file("bike-1.txt"))
        open(rec, waitingSince = null)
        compose.onAllNodesWithText("Ready. Tap the next step, then do it.").assertCountEquals(1)

        val now = System.currentTimeMillis()
        app.bikeRecorder.showSample(rec, emptyList(), null, waitingSince = now)
        compose.waitForIdle()
        compose.onAllNodesWithText("Wait for the bike, up to 1:50").assertCountEquals(1)
        compose.onAllNodesWithText("Ready. Tap the next step, then do it.").assertCountEquals(0)

        app.bikeRecorder.showSample(rec, emptyList(), null, waitingSince = now - 15_000)
        compose.waitForIdle()
        compose.onAllNodesWithText("Wait for the bike, up to 1:35").assertCountEquals(1)

        app.bikeRecorder.showSample(rec, emptyList(), null, waitingSince = now - 110_000)
        compose.waitForIdle()
        compose.onAllNodesWithText("Ready. Tap the next step, then do it.").assertCountEquals(1)

        app.bikeRecorder.showSample(rec, emptyList(), null, waitingSince = null)
        compose.waitForIdle()
        compose.onAllNodesWithText("Ready. Tap the next step, then do it.").assertCountEquals(1)
    }

    @Test fun `shows the guided steps, new instructions, and address names`() {
        open()
        compose.onAllNodesWithText("Put the bike on its stand. Ignition on, kill switch on RUN, engine off.").assertCountEquals(1)
        compose.onAllNodesWithText(
            "The app says when the bike is ready, which can take 2 minutes. Then tap a step, do it, and wait until it says Ready again. Ignition off comes last: it can end the recording.",
        ).assertCountEquals(1)

        val rec = RecorderState.Recording("Bike", System.currentTimeMillis(), file("bike-1.txt"))
        val stats = listOf(
            CharacteristicStat("8110", "WRITE", name = "Call"),
            CharacteristicStat("8410", "READ|INDICATE"),
        )
        app.bikeRecorder.showSample(rec, stats, null, waitingSince = null)
        compose.waitForIdle()

        compose.onAllNodesWithText("TAP A STEP, THEN DO IT").assertCountEquals(1)
        val steps = listOf(
            "Rain mode", "Off-road mode", "Road mode",
            "Traction control off", "Traction control on", "Handlebar buttons",
            "Engine started", "Revving", "Riding", "Stopped", "Trip reset", "Ignition off",
        )
        for (step in steps) {
            compose.onNodeWithText(step).performScrollTo()
            compose.onAllNodesWithText(step).assertCountEquals(1)
        }
        compose.onAllNodesWithText("Ignition on").assertCountEquals(0)
        compose.onAllNodesWithText("Other").assertCountEquals(0)

        compose.onNodeWithText("8110").performScrollTo()
        compose.onAllNodesWithText("Call").assertCountEquals(1)
        compose.onAllNodesWithText("write").assertCountEquals(0)
        compose.onAllNodesWithText("read|indicate").assertCountEquals(1)
    }
}
