package com.yezdiconnect.app.bike

import android.bluetooth.BluetoothAdapter
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.diag.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BikeRecorderTest {
    @Test fun `a 21st recording deletes only the oldest`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = File(context.filesDir, "recordings").apply { mkdirs() }
        val old = (1..20).map { i -> File(dir, "old-$i.txt").apply { writeText("x"); setLastModified(i * 1_000_000L) } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val recorder = BikeRecorder(context, scope, DiagLog())
        recorder.start(BluetoothAdapter.getDefaultAdapter().getRemoteDevice("00:11:22:33:44:55"))
        val end = System.currentTimeMillis() + 5_000
        fun new() = dir.listFiles()!!.filter { it.name.startsWith("bike-") }
        while (new().isEmpty() && System.currentTimeMillis() < end) Thread.sleep(5)
        recorder.stop()
        scope.cancel()
        assertEquals(new() + old.drop(1).reversed(), recorder.recordings())
    }
}
