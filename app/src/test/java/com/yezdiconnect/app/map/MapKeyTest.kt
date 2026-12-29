package com.yezdiconnect.app.map

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class MapKeyTest {
    private val app = ApplicationProvider.getApplicationContext<YezdiApp>()
    private val key = "AIzaSyA_0-000000000000000000000000000000"

    @Test fun `a key is still there after a restart, and gone once removed`() {
        assertTrue(MapKey(app).save(" $key\n"))
        assertEquals(key, MapKey(app).value.value)
        MapKey(app).remove()
        assertNull(MapKey(app).value.value)
    }

    @Test fun `only what can be a key is saved, because it goes into the map's page`() {
        val mapKey = MapKey(app)
        for (text in listOf("", "AIza", "https://console.cloud.google.com/apis/credentials", "$key\"></script><script>", "$key $key")) {
            assertFalse(text, mapKey.save(text))
        }
        assertNull(mapKey.value.value)
    }
}
