package com.yezdiconnect.app.dash

import android.os.Build
import android.telephony.SignalStrength
import android.telephony.TelephonyManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.CellSignalStrengthLteBuilder
import org.robolectric.shadows.ShadowTelephonyManager
import org.robolectric.shadows.SignalStrengthBuilder
import org.robolectric.util.ReflectionHelpers

@Implements(TelephonyManager::class)
class ThrowingTelephonyManager : ShadowTelephonyManager() {
    @Implementation
    override fun getSignalStrength(): SignalStrength? {
        if (failing) throw SecurityException("denied")
        return super.getSignalStrength()
    }

    companion object {
        var failing = false
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], shadows = [ThrowingTelephonyManager::class])
class SignalBarsTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val telephony = app.getSystemService(TelephonyManager::class.java)!!

    @Before fun reset() {
        ThrowingTelephonyManager.failing = false
        shadowOf(telephony).setSignalStrength(null)
    }

    private fun strengthWithRsrp(rsrp: Int): SignalStrength =
        SignalStrengthBuilder.newBuilder()
            .setCellSignalStrengths(listOf(CellSignalStrengthLteBuilder.newBuilder().setRsrp(rsrp).build()))
            .build()

    @Test fun `Android's 0 to 4 levels become 1 to 5 bars`() {
        for ((rsrp, level) in listOf(-120 to 0, -110 to 1, -100 to 2, -90 to 3, -80 to 4)) {
            val strength = strengthWithRsrp(rsrp)
            assertEquals("RSRP $rsrp should be level $level", level, strength.level)
            shadowOf(telephony).setSignalStrength(strength)
            assertEquals(level + 1, signalBars(app))
        }
    }

    @Test fun `null without a signal value`() {
        shadowOf(telephony).setSignalStrength(null)
        assertNull(signalBars(app))
    }

    @Test fun `null before API 28`() {
        shadowOf(telephony).setSignalStrength(strengthWithRsrp(-90))
        assertEquals(4, signalBars(app))
        val before = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 27)
        try {
            assertNull(signalBars(app))
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", before)
        }
    }

    @Test fun `null when TelephonyManager throws`() {
        shadowOf(telephony).setSignalStrength(strengthWithRsrp(-90))
        ThrowingTelephonyManager.failing = true
        assertNull(signalBars(app))
    }
}
