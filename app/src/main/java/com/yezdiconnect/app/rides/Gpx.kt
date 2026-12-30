package com.yezdiconnect.app.rides

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

const val GPX_MIME_TYPE = "application/gpx+xml"

private val FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)

/** GPX 1.1 file of a finished ride: one track with every point and its UTC time. */
fun gpx(ride: Ride, points: List<RidePoint>): String = buildString {
    appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
    appendLine("""<gpx version="1.1" creator="Yezdi Connect" xmlns="http://www.topografix.com/GPX/1/1">""")
    appendLine("  <metadata><time>${Instant.ofEpochMilli(ride.startedAt)}</time></metadata>")
    appendLine("  <trk>")
    appendLine("    <trkseg>")
    for (p in points) {
        val lat = "%.6f".format(Locale.ROOT, p.lat)
        val lon = "%.6f".format(Locale.ROOT, p.lng)
        appendLine("""      <trkpt lat="$lat" lon="$lon"><time>${Instant.ofEpochMilli(p.time)}</time></trkpt>""")
    }
    appendLine("    </trkseg>")
    appendLine("  </trk>")
    appendLine("</gpx>")
}

fun gpxFileName(ride: Ride): String =
    "yezdi-ride-${FILE_STAMP.format(Instant.ofEpochMilli(ride.startedAt).atZone(ZoneId.systemDefault()))}.gpx"

/** Writes the ride as a GPX file into cacheDir/rides off the main thread, removing older exports first. */
suspend fun writeGpx(cacheDir: File, ride: Ride, points: List<RidePoint>): File = withContext(Dispatchers.IO) {
    val dir = File(cacheDir, "rides").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() } // only ever keep the newest exported ride
    val file = File(dir, gpxFileName(ride))
    file.writeText(gpx(ride, points))
    file
}
