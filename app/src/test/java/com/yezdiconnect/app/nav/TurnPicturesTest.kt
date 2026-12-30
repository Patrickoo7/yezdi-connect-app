package com.yezdiconnect.app.nav

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yezdiconnect.app.YezdiApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class TurnPicturesTest {
    private val app get() = ApplicationProvider.getApplicationContext<YezdiApp>()

    private fun drawable(draw: (Canvas, Paint) -> Unit): BitmapDrawable {
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap), Paint())
        return BitmapDrawable(app.resources, bitmap)
    }

    private fun iconLeft() = drawable { canvas, paint ->
        paint.color = Color.WHITE
        canvas.drawRect(2f, 8f, 18f, 16f, paint)
        canvas.drawRect(14f, 8f, 20f, 22f, paint)
    }

    private fun iconRight() = drawable { canvas, paint ->
        paint.color = Color.WHITE
        canvas.drawRect(6f, 8f, 22f, 16f, paint)
        canvas.drawRect(4f, 8f, 10f, 22f, paint)
    }

    @Test fun `the same picture gives the same text, another one a different text`() {
        val first = pictureOf(iconLeft())
        val same = pictureOf(iconLeft())
        val other = pictureOf(iconRight())

        assertEquals(192, first.length)
        assertEquals(first, same)
        assertNotEquals(first, other)

        // Four levels: transparent, dark, medium, light — and bitmapOf restores all four.
        val levels = drawable { canvas, paint ->
            paint.color = Color.argb(60, 255, 255, 255)
            canvas.drawRect(0f, 0f, 12f, 12f, paint)
            paint.color = Color.rgb(30, 30, 30)
            canvas.drawRect(12f, 0f, 24f, 12f, paint)
            paint.color = Color.rgb(120, 120, 120)
            canvas.drawRect(0f, 12f, 12f, 24f, paint)
            paint.color = Color.rgb(220, 220, 220)
            canvas.drawRect(12f, 12f, 24f, 24f, paint)
        }
        val text = pictureOf(levels)
        assertEquals(192, text.length)
        val back = bitmapOf(text)
        assertEquals(24, back.width)
        assertEquals(24, back.height)
        assertEquals(0, back.getPixel(4, 4))
        assertEquals(0xFF000000.toInt(), back.getPixel(18, 4))
        assertEquals(0xFF808080.toInt(), back.getPixel(4, 18))
        assertEquals(0xFFFFFFFF.toInt(), back.getPixel(18, 18))
        assertEquals(text, pictureOf(BitmapDrawable(app.resources, back)))

        // A larger drawable is scaled to 24 × 24; green counts more than blue in luminance ((3r+6g+b)/10).
        val large = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it)
            c.drawRect(0f, 0f, 24f, 48f, Paint().apply { color = Color.rgb(0, 150, 0) }) // lum = 90 -> medium
            c.drawRect(24f, 0f, 48f, 48f, Paint().apply { color = Color.rgb(0, 0, 150) }) // lum = 15 -> dark
        }
        val scaled = bitmapOf(pictureOf(BitmapDrawable(app.resources, large)))
        assertEquals(0xFF808080.toInt(), scaled.getPixel(4, 12))
        assertEquals(0xFF000000.toInt(), scaled.getPixel(18, 12))
    }

    @Test fun `words teach a picture, and it speaks for itself from then on`() {
        val turns = TurnPictures(app)
        val pic = pictureOf(iconLeft())

        assertEquals(ManeuverType.TURN_LEFT, turns.type(pic, ManeuverType.TURN_LEFT))
        assertEquals(ManeuverType.TURN_LEFT, turns.type(pic, null))
        assertTrue(turns.unknown.value.isEmpty())
        assertEquals(mapOf(pic to "TURN_LEFT"), turns.all())

        val reloaded = TurnPictures(app)
        assertEquals(ManeuverType.TURN_LEFT, reloaded.type(pic, null))
        assertTrue(reloaded.unknown.value.isEmpty())
    }

    @Test fun `words correct what was learned`() {
        val turns = TurnPictures(app)
        val pic = pictureOf(iconLeft())

        turns.teach(pic, ManeuverType.SLIGHT_LEFT)
        assertEquals(ManeuverType.SLIGHT_LEFT, turns.type(pic, null))

        assertEquals(ManeuverType.TURN_LEFT, turns.type(pic, ManeuverType.TURN_LEFT))
        assertEquals(ManeuverType.TURN_LEFT, turns.type(pic, null))
        assertEquals(ManeuverType.TURN_LEFT, TurnPictures(app).type(pic, null))
    }

    @Test fun `an unknown picture is asked about once`() {
        val turns = TurnPictures(app)
        val pic = pictureOf(iconLeft())

        assertNull(turns.type(pic, null))
        assertEquals(listOf(pic), turns.unknown.value)
        assertEquals(mapOf(pic to "?"), turns.all())

        assertNull(turns.type(pic, null))
        assertEquals(listOf(pic), turns.unknown.value)
        assertEquals(listOf(pic), TurnPictures(app).unknown.value)

        turns.teach(pic, ManeuverType.SLIGHT_LEFT)
        assertTrue(turns.unknown.value.isEmpty())
        assertEquals(ManeuverType.SLIGHT_LEFT, turns.type(pic, null))

        // Words later also clear a picture from unknown.
        val pic2 = pictureOf(iconRight())
        assertNull(turns.type(pic2, null))
        assertEquals(listOf(pic2), turns.unknown.value)
        assertEquals(ManeuverType.TURN_RIGHT, turns.type(pic2, ManeuverType.TURN_RIGHT))
        assertTrue(turns.unknown.value.isEmpty())
    }

    @Test fun `what the rider can't tell isn't asked again`() {
        val turns = TurnPictures(app)
        val pic = pictureOf(iconRight())

        assertNull(turns.type(pic, null))
        assertEquals(listOf(pic), turns.unknown.value)

        turns.teach(pic, null)
        assertTrue(turns.unknown.value.isEmpty())
        assertNull(turns.type(pic, null))
        assertTrue(turns.unknown.value.isEmpty())

        val reloaded = TurnPictures(app)
        assertTrue(reloaded.unknown.value.isEmpty())
        assertNull(reloaded.type(pic, null))
        assertTrue(reloaded.unknown.value.isEmpty())

        // Words later can still teach it.
        assertEquals(ManeuverType.TURN_RIGHT, reloaded.type(pic, ManeuverType.TURN_RIGHT))
        assertEquals(ManeuverType.TURN_RIGHT, reloaded.type(pic, null))
    }

    @Test fun `at most 60 pictures are kept`() {
        val turns = TurnPictures(app)
        val pics = List(65) { i ->
            val prefix = i.toString().padStart(3, '0')
            prefix + "A".repeat(192 - prefix.length)
        }
        pics.forEach { turns.type(it, null) }

        assertEquals(60, turns.all().size)
        assertEquals(60, turns.unknown.value.size)
        // Updating an already-stored picture still works at the cap, and words still return their turn.
        assertEquals(ManeuverType.TURN_LEFT, turns.type(pics.first(), ManeuverType.TURN_LEFT))
        assertEquals(ManeuverType.TURN_LEFT, turns.type(pics.first(), null))
        assertEquals(ManeuverType.TURN_RIGHT, turns.type(pics.last(), ManeuverType.TURN_RIGHT))
        assertEquals(60, turns.all().size)
    }
}
