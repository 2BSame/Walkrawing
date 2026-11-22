package com.walkrawing.recorder.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.util.zip.ZipFile

class StorageTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val seoul: ZoneId = ZoneId.of("Asia/Seoul")

    private fun meta(name: String, start: Long) = SessionMetadata(
        name = name, deviceName = "SM-A546S", startEpochMs = start, timezone = "Asia/Seoul",
        appVersion = "0.1.0", platformVersion = 36, sensors = listOf("TotalAcceleration", "Location", "Pedometer"),
        sampleRateMs = 10,
    )

    @Test
    fun csvSinkCreatesFileOnFirstRowOnly() {
        val f = File(tmp.root, "Location.csv")
        val sink = CsvSink(f, "h1,h2")
        sink.flush()
        assertFalse("행이 없으면 파일을 만들지 않는다", f.exists())
        sink.write("1,2")
        sink.close()
        assertEquals("h1,h2\n1,2\n", f.readText())
    }

    @Test
    fun csvSinkAppendsWithoutSecondHeader() {
        val f = File(tmp.root, "Events.csv")
        CsvSink(f, "h").apply { write("a"); close() }
        CsvSink(f, "h").apply { write("b"); close() }
        assertEquals("h\na\nb\n", f.readText())
    }

    @Test
    fun sessionNameUsesLocalTime() {
        // 1794877890901 = 2026-11-17 01:11:30 UTC = 10:11:30 한국 시간 (베스트 곡 기록)
        assertEquals("walk_2026-11-17_10-11-30", SessionStore.sessionName(1_794_877_890_901L, seoul))
    }

    @Test
    fun createMakesUniqueFolders() {
        val store = SessionStore(File(tmp.root, "sessions"))
        val a = store.create(1_794_877_890_901L, seoul)
        val b = store.create(1_794_877_890_901L, seoul)
        assertEquals("walk_2026-11-17_10-11-30", a.name)
        assertEquals("walk_2026-11-17_10-11-30_2", b.name)
    }

    @Test
    fun metadataRoundTripsAndListIsNewestFirst() {
        val store = SessionStore(File(tmp.root, "sessions"))
        val older = store.create(1_000_000_000_000L, seoul)
        val newer = store.create(1_000_000_600_000L, seoul)
        store.writeMetadata(older, meta(older.name, 1_000_000_000_000L).copy(deviceName = "Galaxy, \"A54\""))
        store.writeMetadata(newer, meta(newer.name, 1_000_000_600_000L))
        store.writeMetadata(newer, meta(newer.name, 1_000_000_600_000L).copy(
            status = SessionMetadata.COMPLETED, stopEpochMs = 1_000_000_660_000L, stopReason = "user"))

        val list = store.list()
        assertEquals(listOf(newer.name, older.name), list.map { it.name })
        val n = list[0].meta!!
        assertEquals(SessionMetadata.COMPLETED, n.status)
        assertEquals(60_000L, n.durationMs(0))
        assertEquals("user", n.stopReason)
        assertEquals(listOf("TotalAcceleration", "Location", "Pedometer"), n.sensors)
        assertEquals("Galaxy, \"A54\"", list[1].meta!!.deviceName)
        assertFalse(File(newer, "Metadata.csv.tmp").exists())
    }

    @Test
    fun markInterruptedSkipsActiveSession() {
        val store = SessionStore(File(tmp.root, "sessions"))
        val dead = store.create(1_000_000_000_000L, seoul)
        val live = store.create(1_000_000_600_000L, seoul)
        store.writeMetadata(dead, meta(dead.name, 1_000_000_000_000L))
        store.writeMetadata(live, meta(live.name, 1_000_000_600_000L))

        assertEquals(1, store.markInterrupted(activeName = live.name))
        assertEquals(SessionMetadata.INTERRUPTED, store.readMetadata(dead)!!.status)
        assertEquals("app_killed", store.readMetadata(dead)!!.stopReason)
        assertNotNull(store.readMetadata(dead)!!.stopEpochMs)
        assertEquals(SessionMetadata.RECORDING, store.readMetadata(live)!!.status)
    }

    @Test
    fun exportZipPutsFilesAtRoot() {
        val store = SessionStore(File(tmp.root, "sessions"))
        val dir = store.create(1_794_877_890_901L, seoul)
        CsvSink(File(dir, SensorLoggerFormat.TOTAL_ACC), SensorLoggerFormat.XYZ_HEADER).apply {
            write(SensorLoggerFormat.xyzRow(1, 0, 1f, 2f, 9.8f)); close()
        }
        store.writeMetadata(dir, meta(dir.name, 1_794_877_890_901L))
        File(dir, "Metadata.csv.tmp").writeText("쓰다 만 파일")

        val zip = store.exportZip(dir, File(tmp.root, "exports"))
        assertEquals("walk_2026-11-17_10-11-30.zip", zip.name)
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }
            assertEquals(listOf("Metadata.csv", "TotalAcceleration.csv"), names)
            val acc = z.getInputStream(z.getEntry("TotalAcceleration.csv")).reader().readText()
            assertTrue(acc.startsWith("time,seconds_elapsed,z,y,x\n1,0,9.8,2.0,1.0"))
        }
    }
}
