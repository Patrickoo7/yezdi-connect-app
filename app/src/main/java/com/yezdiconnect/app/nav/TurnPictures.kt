package com.yezdiconnect.app.nav

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val SIZE = 24
private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

/**
 * Turns a notification icon into 192 characters: 24 × 24 dots of four levels (transparent, dark, medium, light),
 * three dots per character. The same picture always gives the same text, and only the very same text matches.
 */
fun pictureOf(drawable: Drawable): String {
    val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    try {
        val saved = Rect(drawable.bounds)
        drawable.setBounds(0, 0, SIZE, SIZE)
        try {
            drawable.draw(Canvas(bitmap))
        } finally {
            drawable.bounds = saved
        }
        val pixels = IntArray(SIZE * SIZE)
        bitmap.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        return buildString(pixels.size / 3) {
            var i = 0
            while (i < pixels.size) {
                val code = (dot(pixels[i]) shl 4) or (dot(pixels[i + 1]) shl 2) or dot(pixels[i + 2])
                append(ALPHABET[code])
                i += 3
            }
        }
    } finally {
        bitmap.recycle()
    }
}

/** The way back from [pictureOf], for showing the icon to the rider. */
fun bitmapOf(picture: String): Bitmap {
    val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(SIZE * SIZE)
    val count = minOf(picture.length, pixels.size / 3)
    for (i in 0 until count) {
        val code = ALPHABET.indexOf(picture[i])
        if (code < 0) continue
        pixels[i * 3] = levelColor((code shr 4) and 3)
        pixels[i * 3 + 1] = levelColor((code shr 2) and 3)
        pixels[i * 3 + 2] = levelColor(code and 3)
    }
    bitmap.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
    return bitmap
}

private fun dot(pixel: Int): Int {
    if (Color.alpha(pixel) < 128) return 0
    val light = (3 * Color.red(pixel) + 6 * Color.green(pixel) + Color.blue(pixel)) / 10
    return when {
        light < 85 -> 1
        light < 170 -> 2
        else -> 3
    }
}

private fun levelColor(level: Int): Int = when (level) {
    1 -> 0xFF000000.toInt()
    2 -> 0xFF808080.toInt()
    3 -> 0xFFFFFFFF.toInt()
    else -> 0
}

/**
 * Remembers which turn Google Maps' notification pictures stand for.
 * The app doesn't analyse a picture: it learns it when Google also writes the turn in words, or when the rider names it.
 */
class TurnPictures(context: Context) {
    private val prefs = context.getSharedPreferences("turns", Context.MODE_PRIVATE)
    private val _unknown = MutableStateFlow(readUnknown())
    val unknown: StateFlow<List<String>> = _unknown.asStateFlow()

    /**
     * With [said], [picture] stands for that turn from now on, whatever it stood for before.
     * Without, returns what [picture] stands for, or null (noting a new one in [unknown]).
     */
    @Synchronized
    fun type(picture: String, said: ManeuverType?): ManeuverType? {
        val spoken = said?.takeUnless { it == ManeuverType.UNKNOWN }
        if (spoken != null) {
            store(picture, spoken.name)
            return spoken
        }
        val stored = prefs.getString(picture, null)
        if (stored == null) {
            store(picture, UNKNOWN)
            return null
        }
        return ManeuverType.entries.firstOrNull { it.name == stored && it != ManeuverType.UNKNOWN }
    }

    /** Keeps what the rider named [picture], or marks it so it isn't asked again when [type] is null. */
    @Synchronized
    fun teach(picture: String, type: ManeuverType?) {
        val value = type?.takeUnless { it == ManeuverType.UNKNOWN }?.name ?: SKIPPED
        store(picture, value)
    }

    @Synchronized
    fun all(): Map<String, String> = prefs.all.entries
        .mapNotNull { (k, v) -> (v as? String)?.let { k to it } }
        .sortedBy { it.first }
        .toMap()

    private fun store(picture: String, value: String) {
        if (!prefs.contains(picture) && prefs.all.size >= MAX_PICTURES) return
        if (prefs.getString(picture, null) == value) return
        prefs.edit().putString(picture, value).apply()
        _unknown.value = when {
            value == UNKNOWN -> if (picture in _unknown.value) _unknown.value else _unknown.value + picture
            picture in _unknown.value -> _unknown.value - picture
            else -> _unknown.value
        }
    }

    private fun readUnknown(): List<String> = prefs.all.entries
        .filter { it.value == UNKNOWN }
        .map { it.key }
        .sorted()

    private companion object {
        const val MAX_PICTURES = 60
        const val UNKNOWN = "?"
        const val SKIPPED = "-"
    }
}
