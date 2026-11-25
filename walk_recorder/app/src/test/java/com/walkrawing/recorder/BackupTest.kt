package com.walkrawing.recorder

import com.walkrawing.recorder.app.Backup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 기록 내보내기 → 앱을 새로 깐 것처럼 빈 폴더에 가져오기 → 같은 파일이 그대로 돌아오는지 */
class BackupTest {
    private fun roots(base: File) = mapOf("sessions" to File(base, "ext/sessions")) +
        listOf("offline", "mine", "videos").associate { "files/$it" to File(base, "files/$it") }

    private fun write(f: File, s: String) { f.parentFile.mkdirs(); f.writeText(s) }

    @Test fun roundTrip() {
        val a = Files.createTempDirectory("bk_a").toFile(); val b = Files.createTempDirectory("bk_b").toFile()
        try {
            val ra = roots(a)
            write(File(ra["sessions"], "walk_20261125_090000/Accelerometer.csv"), "time,x\n1,2\n")
            write(File(ra["sessions"], "walk_20261125_090000/meta.json"), "{\"status\":\"done\"}")
            write(File(ra["files/offline"], "phone_1/album.json"), "{\"id\":\"phone_1\"}")
            File(ra["files/offline"], "phone_1/01.mp3").writeBytes(ByteArray(5000) { (it % 251).toByte() })
            write(File(ra["files/mine"], "m1/mine.json"), "{}")
            File(ra["files/videos"]!!, "v.mp4").apply { parentFile.mkdirs(); writeBytes(ByteArray(300) { 7 }) }

            val out = ByteArrayOutputStream()
            val c = Backup.export(ra, out, "test")
            assertEquals(1, c.sessions); assertEquals(1, c.albums); assertEquals(1, c.mine); assertEquals(1, c.videos)

            val rb = roots(b)
            write(File(rb["files/offline"], "phone_0/album.json"), "keep")          // 새로 깐 폰에 이미 있던 것은 남아야 한다
            val got = Backup.import(rb, ByteArrayInputStream(out.toByteArray()))
            assertEquals(1, got.sessions)
            for ((k, dir) in ra) dir.walkTopDown().filter { it.isFile }.forEach { f ->
                val g = File(rb.getValue(k), f.relativeTo(dir).path)
                assertTrue("없음: $g", g.isFile)
                assertTrue(f.readBytes().contentEquals(g.readBytes()))
            }
            assertEquals("keep", File(rb["files/offline"], "phone_0/album.json").readText())
            assertTrue(b.walkTopDown().none { it.name.endsWith(".restoring") })
        } finally { a.deleteRecursively(); b.deleteRecursively() }
    }

    @Test fun rejectsOtherZips() {
        val b = Files.createTempDirectory("bk_c").toFile()
        try {
            // 목록 파일이 없는 zip: 아무것도 쓰지 않아야 한다
            val plain = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("sessions/x/a.csv")); z.write(1); z.closeEntry() } }
            val r1 = runCatching { Backup.import(roots(b), ByteArrayInputStream(plain.toByteArray())) }
            assertTrue(r1.exceptionOrNull() is Backup.BadBackup)
            assertFalse(File(b, "ext/sessions/x/a.csv").exists())
            assertTrue(b.walkTopDown().none { it.isFile })
            // ../ 로 밖에 쓰려는 zip
            val evil = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z ->
                z.putNextEntry(ZipEntry(Backup.MANIFEST)); z.write("{}".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("sessions/../../evil.txt")); z.write(1); z.closeEntry() } }
            val r2 = runCatching { Backup.import(roots(b), ByteArrayInputStream(evil.toByteArray())) }
            assertTrue(r2.exceptionOrNull() is Backup.BadBackup)
            assertFalse(File(b, "evil.txt").exists())
        } finally { b.deleteRecursively() }
    }
}
