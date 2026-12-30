package com.yezdiconnect.app.rides

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class GpxTest {
    private val gpxNs = "http://www.topografix.com/GPX/1/1"

    private fun parse(xml: String) = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(InputSource(StringReader(xml)))

    @Test fun `the file has every point with its time`() {
        val t0 = Instant.parse("2026-12-30T09:15:00Z").toEpochMilli()
        val t1 = Instant.parse("2026-12-30T09:15:12.500Z").toEpochMilli()
        val t2 = Instant.parse("2026-12-30T09:16:00Z").toEpochMilli()
        val ride = Ride(id = 7, startedAt = t0, endedAt = t2, distanceMeters = 1_250.0, maxSpeedKmh = 62.0)
        val points = listOf(
            RidePoint(rideId = 7, time = t0, lat = 18.5204, lng = 73.8567, speedKmh = 0.0, accuracyMeters = 4f),
            RidePoint(rideId = 7, time = t1, lat = 18.5251234, lng = 73.8609876, speedKmh = 45.0, accuracyMeters = 5f),
            RidePoint(rideId = 7, time = t2, lat = -33.86882, lng = 151.20929, speedKmh = 62.0, accuracyMeters = 6f),
        )

        val xml = gpx(ride, points)
        assertTrue(xml.startsWith("""<?xml version="1.0" encoding="UTF-8"?>"""))

        val doc = parse(xml)
        val root = doc.documentElement
        assertEquals("gpx", root.localName)
        assertEquals(gpxNs, root.namespaceURI)
        assertEquals("1.1", root.getAttribute("version"))
        assertEquals("Yezdi Connect", root.getAttribute("creator"))

        val metadata = doc.getElementsByTagNameNS(gpxNs, "metadata")
        assertEquals(1, metadata.length)
        val metaTime = (metadata.item(0) as Element).getElementsByTagNameNS(gpxNs, "time").item(0).textContent
        assertEquals("2026-12-30T09:15:00Z", metaTime)

        assertEquals(1, doc.getElementsByTagNameNS(gpxNs, "trk").length)
        assertEquals(1, doc.getElementsByTagNameNS(gpxNs, "trkseg").length)

        val trkpts = doc.getElementsByTagNameNS(gpxNs, "trkpt")
        assertEquals(3, trkpts.length)

        val expected = listOf(
            Triple("18.520400", "73.856700", "2026-12-30T09:15:00Z"),
            Triple("18.525123", "73.860988", "2026-12-30T09:15:12.500Z"),
            Triple("-33.868820", "151.209290", "2026-12-30T09:16:00Z"),
        )
        for (i in expected.indices) {
            val pt = trkpts.item(i) as Element
            assertEquals(expected[i].first, pt.getAttribute("lat"))
            assertEquals(expected[i].second, pt.getAttribute("lon"))
            val times = pt.getElementsByTagNameNS(gpxNs, "time")
            assertEquals(1, times.length)
            assertEquals(expected[i].third, times.item(0).textContent)
        }
    }

    @Test fun `coordinates use six decimals with a dot in any locale`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val started = ZonedDateTime.of(2026, 12, 30, 9, 15, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
            val ride = Ride(id = 1, startedAt = started, endedAt = started + 60_000L, distanceMeters = 500.0)
            val points = listOf(RidePoint(rideId = 1, time = started, lat = 18.5204, lng = 73.8567, speedKmh = 30.0, accuracyMeters = 5f))

            val doc = parse(gpx(ride, points))
            val pt = doc.getElementsByTagNameNS(gpxNs, "trkpt").item(0) as Element
            assertEquals("18.520400", pt.getAttribute("lat"))
            assertEquals("73.856700", pt.getAttribute("lon"))
            assertEquals("yezdi-ride-20261230-0915.gpx", gpxFileName(ride))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun `empty points still produce a valid empty track`() {
        val t0 = Instant.parse("2026-12-30T09:15:00Z").toEpochMilli()
        val doc = parse(gpx(Ride(startedAt = t0), emptyList()))
        assertEquals(1, doc.getElementsByTagNameNS(gpxNs, "trk").length)
        assertEquals(1, doc.getElementsByTagNameNS(gpxNs, "trkseg").length)
        assertEquals(0, doc.getElementsByTagNameNS(gpxNs, "trkpt").length)
    }

    @Test fun `writing puts the file in rides off the caller thread and clears older ones`() {
        val cacheDir = Files.createTempDirectory("yezdi-gpx-test").toFile()
        try {
            val ridesDir = File(cacheDir, "rides").apply { mkdirs() }
            val oldFile = File(ridesDir, "yezdi-ride-20260101-0800.gpx").apply { writeText("old") }
            val otherDir = File(cacheDir, "diagnostics").apply { mkdirs() }
            val otherFile = File(otherDir, "keep.txt").apply { writeText("keep") }

            val started = ZonedDateTime.of(2026, 12, 30, 9, 15, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
            val ride = Ride(id = 3, startedAt = started, endedAt = started + 60_000L, distanceMeters = 900.0)
            val backing = listOf(RidePoint(rideId = 3, time = started, lat = 18.5204, lng = 73.8567, speedKmh = 20.0, accuracyMeters = 4f))

            val caller = Thread.currentThread()
            var writer: Thread? = null
            val tracked = object : AbstractList<RidePoint>() {
                override val size get() = backing.size
                override fun get(index: Int): RidePoint {
                    writer = Thread.currentThread()
                    return backing[index]
                }
            }

            val file = runBlocking { writeGpx(cacheDir, ride, tracked) }

            assertNotNull(writer)
            assertNotEquals("file must be written off the caller thread", caller, writer)
            assertEquals(ridesDir, file.parentFile)
            assertEquals("yezdi-ride-20261230-0915.gpx", file.name)
            assertFalse("older GPX file should be deleted", oldFile.exists())
            assertTrue("other cache directories must stay untouched", otherFile.exists())
            assertEquals(listOf("yezdi-ride-20261230-0915.gpx"), ridesDir.listFiles()?.map { it.name })

            val doc = parse(file.readText())
            assertEquals(1, doc.getElementsByTagNameNS(gpxNs, "trkpt").length)
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
