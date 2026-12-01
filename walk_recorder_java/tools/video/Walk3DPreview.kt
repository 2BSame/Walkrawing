// JVM에서 앱과 같은 코드(Walk3D·VideoPlan)로 영상 프레임을 그린다. verify_video.py 가 부른다.
// kotlinc Walk3D.kt VideoPlan.kt Walk3DPreview.kt -d out; java -cp out:kotlin-stdlib.jar Walk3DPreviewKt 파일.rgb 가로 세로 fps 초  (파일.yuv 도 같이 씀: 앱 인코더에 넣는 YUV420)
import com.walkrawing.engine.VideoPlan
import com.walkrawing.engine.Walk3D
import java.nio.ByteBuffer
import java.io.File
import java.io.BufferedOutputStream
import java.io.FileOutputStream

fun main(a: Array<String>) {
    val out = a[0]; val w = a[1].toInt(); val h = a[2].toInt(); val fps = a[3].toInt(); val sec = a[4].toDouble()
    // walk3d.html 의 데모 경로와 같은 모양(걷는 길 + 신호등 정지)
    val way = listOf(0 to 0, 100 to 0, 100 to 60, 40 to 60, 40 to 140, 160 to 140)
    val lat0 = 36.5684; val lon0 = 128.7294
    val pts = ArrayList<Walk3D.PathPoint>(); var t = 0.0
    fun push(x: Double, y: Double) { pts += Walk3D.PathPoint(lat0 + y / 110540, lon0 + x / (111320 * Math.cos(lat0 * Math.PI / 180)), t); t += 1000 }
    for (i in 0 until way.size - 1) {
        val (x0, y0) = way[i]; val (x1, y1) = way[i + 1]
        val n = Math.round(Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()) / 1.3).toInt()
        for (s in 0 until n) push(x0 + (x1 - x0) * s.toDouble() / n, y0 + (y1 - y0) * s.toDouble() / n)
        if (i == 1) repeat(25) { push(x1.toDouble(), y1.toDouble()) }
    }
    push(way.last().first.toDouble(), way.last().second.toDouble())
    val path = Walk3D.pathTo3D(pts)
    val tube = Walk3D.buildTube(path.curve, "square", Walk3D.SIZE * Walk3D.RADIUS_RATIO, Walk3D.TUBE_SAMPLES)
    val cam = Walk3D.FlyCamera(path.curve)
    val rd = Walk3D.Renderer(w, h)
    val px = IntArray(w * h)
    val n = (sec * fps).toInt()
    val t0 = System.nanoTime()
    val yuvOut = BufferedOutputStream(FileOutputStream(File(out.removeSuffix(".rgb") + ".yuv")), 1 shl 20)
    BufferedOutputStream(FileOutputStream(File(out)), 1 shl 20).use { os ->
        val buf = ByteArray(w * h * 3)
        for (i in 0 until n) {
            val u = if (n > 1) i.toDouble() / (n - 1) else 0.0
            cam.update(u, 1.0 / fps)
            rd.render(tube, path.curve, cam.pos, cam.target, u, px)
            for (k in px.indices) { buf[3 * k] = (px[k] shr 16).toByte(); buf[3 * k + 1] = (px[k] shr 8).toByte(); buf[3 * k + 2] = px[k].toByte() }
            os.write(buf)
            val yb = ByteBuffer.allocate(w * h * 3 / 2)
            VideoPlan.argbToYuv(px, w, h, VideoPlan.Plane(yb.duplicate().also { it.position(0) }.slice(), w, 1),
                VideoPlan.Plane(yb.duplicate().also { it.position(w * h) }.slice(), w / 2, 1),
                VideoPlan.Plane(yb.duplicate().also { it.position(w * h + w * h / 4) }.slice(), w / 2, 1))
            yuvOut.write(yb.array())
        }
    }
    yuvOut.close()
    println("프레임 $n 개, 프레임당 ${(System.nanoTime() - t0) / 1e6 / n} ms")
}
