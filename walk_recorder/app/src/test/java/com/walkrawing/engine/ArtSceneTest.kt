package com.walkrawing.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * 걸음 3D 작품(ArtScene·ArtCamera·ArtRenderer, 2026-11-25):
 *  - 같은 입력 → 같은 장면(보관함에 저장했다 다시 열어도 같다), JSON 왕복
 *  - 처음 3초·끝 3초는 작품 전체가 화면 안에 들어온다
 *  - 따라가기 동안 카메라는 흰 공을 바라보고, 구조물 안·바닥 아래로 들어가지 않으며, 시선이 거의 막히지 않는다
 *  - 그림이 그려진다(바탕만 있는 장면이 없다). 미리 보기 그림은 build/art_preview 에 남긴다(사람이 눈으로 볼 것)
 */
class ArtSceneTest {
    private fun demoPath(): Walk3D.Path {
        // Walk3DPreview와 같은 데모 길(걷는 길 + 신호등 정지 두 번)
        val way = listOf(0 to 0, 100 to 0, 100 to 60, 40 to 60, 40 to 140, 160 to 140, 160 to 40)
        val lat0 = 36.5684; val lon0 = 128.7294
        val pts = ArrayList<Walk3D.PathPoint>(); var t = 0.0
        fun push(x: Double, y: Double) { pts += Walk3D.PathPoint(lat0 + y / 110540, lon0 + x / (111320 * cos(lat0 * PI / 180)), t); t += 1000 }
        for (i in 0 until way.size - 1) {
            val (x0, y0) = way[i]; val (x1, y1) = way[i + 1]
            val n = Math.round(Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()) / 1.3).toInt()
            for (s in 0 until n) push(x0 + (x1 - x0) * s.toDouble() / n, y0 + (y1 - y0) * s.toDouble() / n)
            if (i == 1 || i == 3) repeat(40) { push(x1.toDouble(), y1.toDouble()) }
        }
        push(way.last().first.toDouble(), way.last().second.toDouble())
        return Walk3D.pathTo3D(pts)
    }

    /** 걸음 가속도 대신 쓰는 고리(리사주) */
    private fun demoClips() = List(5) { k ->
        val pts = Array(GaitClips.POINTS) { i ->
            val a = 2 * PI * i / GaitClips.POINTS
            doubleArrayOf(0.6 * sin(2 * a + k), cos(a), 0.4 * sin(3 * a + 0.5 * k))
        }
        ArtScene.Clip((k + 0.5) / 5, 1.1, 1.0 + k * 0.3, pts)
    }

    private fun input(palette: String, seed: Long = 7L): ArtScene.Input {
        val p = demoPath()
        return ArtScene.Input(p.vecs, demoClips(), seed, palette, "square", p.durationSec, p.distanceM)
    }

    @Test fun sameInputSameScene() {
        val a = ArtScene.compose(input("wall"))
        val back = ArtScene.fromJson(org.json.JSONObject(ArtScene.toJson(input("wall")).toString()))
        val b = ArtScene.compose(back)
        assertEquals(a.nTri, b.nTri); assertEquals(a.nSeg, b.nSeg); assertEquals(a.nDot, b.nDot)
        assertEquals(a.groups.map { it.kind }, b.groups.map { it.kind })
        for (i in 0 until a.nSeg * 6 step 97) assertEquals(a.segPos[i], b.segPos[i], 1e-3)
        // 구조물 종류가 고루 들어간다
        val kinds = a.groups.map { it.kind }.toSet()
        println("[3D 작품] 묶음 ${a.groups.size}개 ${a.groups.groupingBy { it.kind }.eachCount()}  삼각형 ${a.nTri} 선 ${a.nSeg} 점 ${a.nDot}")
        assertTrue("걸음 조각이 있어야 함: $kinds", kinds.any { it in setOf("knot", "strings", "totem") })
        assertTrue("판·원이 있어야 함: $kinds", "slab" in kinds && "stop" in kinds)
    }

    /** 노래마다(만들 때마다 새 seed) 조형물 배치·개수·모양이 달라야 한다(2026-11-26) */
    @Test fun differentEachSong() {
        val sigs = (1L..6L).map { seed ->
            val sc = ArtScene.compose(input("wall", seed * 7919))
            val k = sc.groups.groupingBy { it.kind }.eachCount()
            "${sc.nTri}/${sc.nSeg}/${sc.nDot}/${k["sphere"]}/${k["block"]}/${k["column"]}/${k["frame"]}"
        }
        println("[3D 작품] seed마다 " + sigs.joinToString(" | "))
        assertTrue("작품마다 달라야 함: $sigs", sigs.toSet().size >= 5)
    }

    /** 뛰는 구간(빠르게 멀리·급하게 꺾음)이 있어도 카메라가 휙 돌지 않고 흰 공을 따라간다 */
    @Test fun runningFollow() {
        val lat0 = 36.5684; val lon0 = 128.7294
        val pts = ArrayList<Walk3D.PathPoint>(); var t = 0.0; var x = 0.0; var y = 0.0
        fun push() { pts += Walk3D.PathPoint(lat0 + y / 110540, lon0 + x / (111320 * cos(lat0 * PI / 180)), t); t += 1000 }
        repeat(120) { x += 1.3; push() }                                   // 걷기
        repeat(90) { k -> x += 4.2 * cos(k * 0.5); y += 4.2 * sin(k * 0.5) + 1.5; push() }   // 뛰며 지그재그
        repeat(60) { y += 1.3; push() }                                    // 다시 걷기
        val p = Walk3D.pathTo3D(pts)
        val sc = ArtScene.compose(ArtScene.Input(p.vecs, demoClips(), 5L, "wall", "square", p.durationSec, p.distanceM))
        val fps = 24; val n = 60 * fps
        val shots = ArtCamera.plan(sc, n, fps, 1.0, 5L)
        var worst = 0.0
        for (i in 1 until n) {
            val a = shots[i - 1]; val b = shots[i]
            if (a.overview > 0 || b.overview > 0) continue
            val da = DoubleArray(3) { a.cam.eye[it] - a.cam.target[it] }; val db = DoubleArray(3) { b.cam.eye[it] - b.cam.target[it] }
            val la = Math.sqrt(da.sumOf { it * it }); val lb = Math.sqrt(db.sumOf { it * it })
            val c = ((da[0] * db[0] + da[1] * db[1] + da[2] * db[2]) / (la * lb)).coerceIn(-1.0, 1.0)
            worst = maxOf(worst, Math.acos(c) * fps)
            // 카메라는 늘 흰 공을 바라본다
            val ball = sc.curve.getPoint(b.u)
            for (k in 0..2) assertEquals(ball[k], b.cam.target[k], 1e-9)
        }
        println("[3D 작품] 뛰는 구간 포함 카메라 최대 회전 ${"%.2f".format(worst)} rad/초")
        assertTrue("카메라가 너무 빨리 돈다: $worst", worst < 1.25)
    }

    @Test fun cameraRules() {
        val fps = 24; val sec = 40.0
        for ((pal, aspect) in listOf("wall" to 1.0, "night" to 0.8)) {
            val sc = ArtScene.compose(input(pal, 11L))
            val n = (sec * fps).toInt()
            val shots = ArtCamera.plan(sc, n, fps, aspect, 11L)
            var blocked = 0; var follow = 0
            for ((i, s) in shots.withIndex()) {
                val e = s.cam.eye
                assertTrue("바닥 아래 $i", e[1] >= 1.19)
                for (g in sc.groups) if (g.occluder && g.box != null) assertTrue("구조물 안 $i ${g.kind}", !g.box!!.contains(e, 0.0) || s.overview > 0.05)
                if (s.time <= ArtCamera.INTRO_SEC || s.time >= sec - 1.0 / fps - ArtCamera.OUTRO_SEC) {
                    assertEquals(1.0, s.overview, 1e-9)
                    assertAllInside(sc, s.cam, aspect, "전체 모습 $i")
                }
                if (s.overview == 0.0) {
                    follow++
                    // 카메라는 흰 공(경로 위 현재 위치)을 바라본다
                    val ball = sc.curve.getPoint(s.u)
                    for (k in 0..2) assertEquals(ball[k], s.cam.target[k], 1e-9)
                    val bi = Math.round(s.u * (sc.vecs.size - 1)).toInt()
                    if (ArtCamera.occlusion(sc, e, ball, bi) > 1.0) blocked++
                }
            }
            println("[3D 작품] $pal 따라가기 ${follow}장 중 시선이 막힌 장면 $blocked")
            assertTrue("시선이 막힌 장면이 너무 많음 $blocked/$follow", blocked <= follow / 20)
            assertEquals(0.0, shots.first().u, 0.0); assertEquals(1.0, shots.last().u, 1e-9)
            // 따라가는 동안 흰 공은 3D 선 위를 같은 빠르기로 간다(멈춘 곳 = 세로 기둥에서도 느려지지 않음)
            val speeds = (1 until shots.size).filter { shots[it].overview == 0.0 && shots[it - 1].overview == 0.0 }.map { i ->
                val p = sc.curve.getPoint(shots[i].u); val q = sc.curve.getPoint(shots[i - 1].u)
                Math.sqrt((p[0] - q[0]) * (p[0] - q[0]) + (p[1] - q[1]) * (p[1] - q[1]) + (p[2] - q[2]) * (p[2] - q[2])) * fps
            }.sorted()
            val med = speeds[speeds.size / 2]
            println("[3D 작품] $pal 공 속도 ${"%.2f".format(speeds.first())}~${"%.2f".format(speeds.last())}/초(가운데 ${"%.2f".format(med)})")
            assertTrue("공 속도가 고르지 않음 ${speeds.first()}~${speeds.last()}", speeds.first() > med * 0.85 && speeds.last() < med * 1.15)
        }
    }

    private fun assertAllInside(sc: ArtScene.Scene, cam: ArtRenderer.Cam, aspect: Double, msg: String) {
        val e = cam.eye; val t = cam.target
        val z = DoubleArray(3) { e[it] - t[it] }.let { v -> val l = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); DoubleArray(3) { v[it] / l } }
        val x = doubleArrayOf(z[2], 0.0, -z[0]).let { v -> val l = Math.hypot(v[0], v[2]); doubleArrayOf(v[0] / l, 0.0, v[2] / l) }
        val y = doubleArrayOf(z[1] * x[2], z[2] * x[0] - z[0] * x[2], -z[1] * x[0])
        val tv = tan(Math.toRadians(cam.fovDeg) / 2); val th = tv * aspect
        for (p in sc.cloud) {
            val r = DoubleArray(3) { p[it] - e[it] }
            val dep = -(r[0] * z[0] + r[1] * z[1] + r[2] * z[2])
            val sx = (r[0] * x[0] + r[2] * x[2]) / dep / th; val sy = (r[0] * y[0] + r[1] * y[1] + r[2] * y[2]) / dep / tv
            assertTrue("$msg: 화면 밖 ($sx, $sy)", dep > 0 && Math.abs(sx) <= 0.95 && Math.abs(sy) <= 0.95)
        }
    }

    @Test fun drawsAndPreview() {
        val outDir = File("build/art_preview").apply { mkdirs() }
        for ((pal, wh) in listOf("wall" to (480 to 480), "paper" to (432 to 540), "night" to (480 to 480), "stone" to (432 to 540))) {
            val (w, h) = wh
            val sc = ArtScene.compose(input(pal, pal.hashCode().toLong()))
            val fps = 24; val sec = 30.0; val n = (sec * fps).toInt()
            val shots = ArtCamera.plan(sc, n, fps, w.toDouble() / h, 3L)
            ArtRenderer(w, h, threads = 4).use { rd ->
                val px = IntArray(w * h)
                val t0 = System.nanoTime(); var drawn = 0
                for (i in shots.indices) {
                    val s = shots[i]
                    rd.render(sc, s.cam, s.time, 1.0 / fps, ArtRenderer.Fx(s.u, 0.5 * (1 - s.overview), 1 - s.overview), px)
                    drawn++
                    val bg = px[0]
                    val nonBg = px.count { it != bg }
                    assertTrue("$pal $i: 거의 빈 화면($nonBg)", nonBg > w * h / 200)
                    if (i in listOf(0, 60, 100, 300, 500, n - 1)) save(px, w, h, File(outDir, "${pal}_$i.png"))
                }
                println("[3D 작품] $pal ${w}x$h 장면당 ${"%.1f".format((System.nanoTime() - t0) / 1e6 / drawn)} ms")
            }
        }
    }

    private fun save(px: IntArray, w: Int, h: Int, f: File) {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, w, h, px, 0, w)
        ImageIO.write(img, "png", f)
    }

    /**
     * 사람이 볼 미리 보기(환경 변수 WALK_PREVIEW=1 일 때만): 실제 기록으로 영상 한 편(액자 4:5)의 장면 모음표 + 움직이는 GIF,
     * 그리고 영상 크기(960×960, 768×960)에서 장면 한 장 그리는 시간.
     */
    @Test fun previewMovie() {
        if (System.getenv("WALK_PREVIEW") == null) return
        val dir = File("../../music/data")
        val zips = dir.listFiles { f -> f.name.endsWith(".zip") }?.sorted() ?: return
        val loaded = zips.map { RecordingReader.load(it) }
        val recs = loaded.mapNotNull { l -> Period.recordOf(Analysis.analyze(l), l.label, null)?.let { r -> l to r } }
            .sortedBy { it.second.start }.filter { it.second.path.size >= 2 }
        val day = recs.groupBy { it.second.date }.maxByOrNull { it.value.size }?.value ?: return
        val path = Walk3D.pathTo3D(Walk3D.mergeDay(day.map { it.second.path }))
        val clips = GaitClips.forDay(day.map { it.first to it.second.path }, 6)
        val (tempo, clock) = ArtTimeline.build(day.map { it.second })!!
        val outDir = File("build/art_preview").apply { mkdirs() }
        for ((pal, seed, genre) in listOf(Triple("wall", 5L, "pop"), Triple("night", 9L, "dnb"))) {
            val sc = ArtScene.compose(ArtScene.Input(path.vecs, clips, seed, pal, "square", path.durationSec, path.distanceM, tempo, clock))
            val bpm = if (genre == "dnb") 172.0 else 124.0
            // 시간 재기(움직임 포함)
            for ((w, h) in listOf(960 to 960, 768 to 960)) ArtRenderer(w, h, threads = 4).use { rd ->
                val shots = ArtCamera.plan(sc, 24 * 30, 24, w.toDouble() / h, seed)
                val motion = ArtMotion(sc, ArtMotion.style(genre), null, bpm)
                val info = ArtInfo(sc, w, h, awt, bpm, motion.style.name)
                val px = IntArray(w * h)
                var t0 = 0L
                for (i in 0 until 200) {
                    if (i == 80) t0 = System.nanoTime()
                    val s = shots[i]
                    val mf = motion.update(i, s.time, 1 / 24.0, s.u, 1 - s.overview)
                    rd.render(sc, s.cam, s.time, 1 / 24.0, ArtRenderer.Fx(s.u, 0.5 * (1 - s.overview), 1 - s.overview), px, mf)
                    info.draw(px, s.cam, s.u, 1 - s.overview, mf)
                }
                println("[미리 보기] $pal ${w}x$h 장면당 ${"%.1f".format((System.nanoTime() - t0) / 1e6 / 120)} ms (PC, 4스레드, 움직임·글자 포함)")
                if (w == 960) save(px, w, h, File(outDir, "big_$pal.png"))
            }
            // 40초짜리 영상(곡 길이 대신)을 초당 12장으로
            val w = 360; val h = 450; val fps = 12; val sec = 40.0
            val n = (sec * fps).toInt()
            val shots = ArtCamera.plan(sc, n, fps, w.toDouble() / h, seed)
            val motion = ArtMotion(sc, ArtMotion.style(genre), null, bpm)
            val info = ArtInfo(sc, w, h, awt, bpm, motion.style.name)
            // 장면 모음표 4×3(고른 시각의 장면만 남기고, GIF는 한 장씩 바로 쓴다: 메모리를 아끼려고)
            val picks = listOf(0.0, 1.5, 3.0, 4.0, 5.0, 8.0, 14.0, 20.0, 27.0, 33.0, 36.0, 39.0)
            val pickIdx = picks.map { (it * fps).toInt().coerceIn(0, n - 1) }
            val sheet = BufferedImage(w * 4, h * 3, BufferedImage.TYPE_INT_RGB)
            val g = sheet.createGraphics()
            val gif = GifOut(File(outDir, "movie_$pal.gif"), 100 / fps)
            ArtRenderer(w, h, threads = 4).use { rd ->
                val px = IntArray(w * h)
                for ((i, s) in shots.withIndex()) {
                    val mf = motion.update(i, s.time, 1.0 / fps, s.u, 1 - s.overview)
                    rd.render(sc, s.cam, s.time, 1.0 / fps, ArtRenderer.Fx(s.u, 0.5 * (1 - s.overview), 1 - s.overview), px, mf)
                    info.draw(px, s.cam, s.u, 1 - s.overview, mf)
                    ArtRenderer.hairline(px, w, h, s.u, sc.palette.line, 0.35 * (1 - s.overview))
                    val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { it.setRGB(0, 0, w, h, px, 0, w) }
                    gif.add(img)
                    pickIdx.withIndex().filter { it.value == i }.forEach { (k, _) ->
                        g.drawImage(img, (k % 4) * w, (k / 4) * h, null)
                        g.color = java.awt.Color(120, 120, 120); g.drawString("${"%.1f".format(s.time)}초", (k % 4) * w + 6, (k / 4) * h + 14)
                    }
                }
            }
            gif.close()
            g.dispose()
            ImageIO.write(sheet, "png", File(outDir, "sheet_$pal.png"))
        }
    }

    /** JVM에서 글자 그림(안드로이드는 Canvas로 같은 일을 한다) */
    private val awt = ArtInfo.TextPainter { text, size, rgb, bold ->
        val font = java.awt.Font("Malgun Gothic", if (bold) java.awt.Font.BOLD else java.awt.Font.PLAIN, Math.max(8, Math.round(size)))
        val probe = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics().apply { this.font = font }
        val fm = probe.fontMetrics
        val tw = Math.max(1, fm.stringWidth(text) + 2); val th = fm.ascent + fm.descent + 1
        probe.dispose()
        val img = BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.font = font; g.color = java.awt.Color(rgb); g.drawString(text, 1, fm.ascent); g.dispose()
        ArtInfo.TextImg(img.getRGB(0, 0, tw, th, null, 0, tw), tw, th)
    }

    /** 움직이는 GIF를 한 장씩 써 나간다 */
    private class GifOut(f: File, private val delayCs: Int) {
        private val writer = ImageIO.getImageWritersBySuffix("gif").next()
        private val ios = ImageIO.createImageOutputStream(f)
        private var i = 0
        init { writer.output = ios; writer.prepareWriteSequence(null) }
        fun close() { writer.endWriteSequence(); ios.close() }
        fun add(img: BufferedImage) {
                val meta = writer.getDefaultImageMetadata(javax.imageio.ImageTypeSpecifier.createFromRenderedImage(img), writer.defaultWriteParam)
                val fmt = meta.nativeMetadataFormatName
                val root = meta.getAsTree(fmt) as javax.imageio.metadata.IIOMetadataNode
                fun child(name: String): javax.imageio.metadata.IIOMetadataNode {
                    for (k in 0 until root.length) if (root.item(k).nodeName == name) return root.item(k) as javax.imageio.metadata.IIOMetadataNode
                    return javax.imageio.metadata.IIOMetadataNode(name).also { root.appendChild(it) }
                }
                child("GraphicControlExtension").apply {
                    setAttribute("disposalMethod", "none"); setAttribute("userInputFlag", "FALSE"); setAttribute("transparentColorFlag", "FALSE")
                    setAttribute("delayTime", delayCs.toString()); setAttribute("transparentColorIndex", "0")
                }
                if (i == 0) child("ApplicationExtensions").appendChild(javax.imageio.metadata.IIOMetadataNode("ApplicationExtension").apply {
                    setAttribute("applicationID", "NETSCAPE"); setAttribute("authenticationCode", "2.0"); userObject = byteArrayOf(1, 0, 0)
                })
                meta.setFromTree(fmt, root)
                writer.writeToSequence(javax.imageio.IIOImage(img, null, meta), writer.defaultWriteParam)
                i++
        }
    }

    @Test fun realRecordsIfPresent() {
        val dir = File("../../music/data")
        val zips = dir.listFiles { f -> f.name.endsWith(".zip") }?.sorted() ?: emptyList()
        if (zips.isEmpty()) { println("[3D 작품] music/data 없음 → 건너뜀"); return }
        val loaded = zips.map { RecordingReader.load(it) }
        val recs = loaded.mapNotNull { l -> Period.recordOf(Analysis.analyze(l), l.label, null)?.let { r -> l to r } }
            .sortedBy { it.second.start }.filter { it.second.path.size >= 2 }
        if (recs.isEmpty()) { println("[3D 작품] GPS 있는 기록 없음 → 건너뜀"); return }
        val byDate = recs.groupBy { it.second.date }
        val (date, day) = byDate.maxByOrNull { it.value.size }!!
        val path = Walk3D.pathTo3D(Walk3D.mergeDay(day.map { it.second.path }))
        val clips = GaitClips.forDay(day.map { it.first to it.second.path }, 5)
        println("[3D 작품] 실제 기록 $date: 기록 ${day.size}개, ${"%.0f".format(path.distanceM)} m, ${"%.0f".format(path.durationSec)} 초, 걸음 조각 ${clips.size}개 " +
            clips.joinToString { "u=${"%.2f".format(it.u)} ${"%.2f".format(it.seconds)}초 e=${"%.2f".format(it.energy)}" })
        assertTrue("걸음 조각을 못 만듦", clips.isNotEmpty())
        for (c in clips) assertTrue(c.seconds in 1.0..2.0)
        // 진행도마다 걸음 템포·시각(인포그래픽): 걷는 동안 사람 걸음 범위, 시각은 앞으로만 간다
        val (tempo, clock) = ArtTimeline.build(day.map { it.second })!!
        val walking = tempo.filter { it > 1 }
        println("[3D 작품] 템포 평균 ${"%.0f".format(walking.average())} 걸음/분(걷는 점 ${walking.size}/${tempo.size}), 시각 ${ArtScene.hhmm(clock.first())}~${ArtScene.hhmm(clock.last())}")
        assertTrue(walking.size > tempo.size / 3 && walking.average() in 70.0..150.0)
        for (k in 1 until clock.size) assertTrue(clock[k] >= clock[k - 1] - 1e-6)
        val sc = ArtScene.compose(ArtScene.Input(path.vecs, clips, 42L, "wall", "square", path.durationSec, path.distanceM, tempo, clock))
        assertTrue("붙임표가 있어야 함", sc.labels.size >= 3)
        assertTrue("템포 막대가 있어야 함", sc.groups.count { it.kind == "bar" } >= 12)
        val w = 480; val h = 600
        val fps = 24; val n = (90 * fps)
        val shots = ArtCamera.plan(sc, n, fps, w.toDouble() / h, 42L)
        val outDir = File("build/art_preview").apply { mkdirs() }
        ArtRenderer(w, h, threads = 4).use { rd ->
            val px = IntArray(w * h)
            for (i in listOf(0, 72, 110, 400, 900, 1500, 2000, n - 1)) {
                val s = shots[i]
                rd.reset()
                rd.render(sc, s.cam, s.time, 0.0, ArtRenderer.Fx(s.u, 0.5 * (1 - s.overview), 1 - s.overview), px)
                save(px, w, h, File(outDir, "real_$i.png"))
            }
            // 보관함 3D 보기(돌려 보기) 모습
            val ang = ArtCamera.angles(sc, 42L, w.toDouble() / h)
            for ((k, ae) in listOf(ang.az0 to 0.5, ang.az0 + 1.2 to 0.9, ang.az0 to 1.54).withIndex()) {
                rd.reset()
                rd.render(sc, ArtCamera.orbit(sc, ae.first, ae.second, 1.0, w.toDouble() / h), 0.0, 0.0, ArtRenderer.Fx(), px)
                save(px, w, h, File(outDir, "real_orbit_$k.png"))
            }
        }
    }
}
