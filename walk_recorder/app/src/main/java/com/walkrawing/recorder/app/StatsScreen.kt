package com.walkrawing.recorder.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.walkrawing.engine.Period
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 걸음 통계(2026-11-24 사용자 지시: 작업창 자리에): 걸음 기록을 분석해 몇 걸음 걸었는지, 평균 걸음 템포(분당 걸음),
 * 한 번에 걷는 평균 시간 등을 숫자와 그래프로 알기 쉽게 보여 준다. 분석은 곡 만들기와 같은 것(PhoneMaker.records)을 쓴다.
 */
class StatsScreen(act: AppActivity) : Screen(act) {
    private var recs: List<Period.Record>? = null
    private var busy = false

    override fun onShown() {
        if (busy) return
        busy = true
        act.scope.launch {
            recs = withContext(Dispatchers.Default) { runCatching { PhoneMaker.records(act) }.getOrDefault(emptyList()) }
            busy = false
            act.redrawIf(this@StatsScreen)
        }
    }

    override fun build(): View = page("걸음 통계") {
        val all = recs
        if (all == null) { add(hint(act, "걸음 기록을 분석하는 중입니다…")); return@page }
        val walks = all.filter { it.day != null && it.day.steps > 0 }
        if (walks.isEmpty()) { add(hint(act, "아직 분석할 걸음 기록이 없습니다. 설정에서 자동 걸음 기록을 켜거나 걸음 재기를 해 보세요.")); return@page }
        val examples = walks.count { it.source.startsWith(Examples.PREFIX) }
        if (examples > 0) add(hint(act, "예시 기록 ${examples}개가 함께 들어 있습니다(앱에 들어 있는 11월 17일 기록)."))

        val steps = walks.sumOf { it.day!!.steps }
        val sec = walks.sumOf { it.day!!.durationSec }
        val distKm = walks.sumOf { it.day!!.totalDistM } / 1000.0
        val days = walks.map { it.date }.distinct()
        val tempo = walks.sumOf { it.day!!.meanCadence * it.day.durationSec } / sec.coerceAtLeast(1.0)
        val stride = if (steps > 0) walks.sumOf { it.day!!.totalDistM } / steps else 0.0

        // ---- 큰 숫자
        add(vbox(act, padDp = 16, gapDp = 12) {
            background = round(C.PANEL, 14f, act, C.LINE)
            add(text(act, "모두 ${"%,d".format(steps)}걸음", 28f, C.TEXT, bold = true))
            add(hint(act, "걸음 기록 ${walks.size}번 · 걸은 날 ${days.size}일 · ${"%.1f".format(distKm)}km · ${hm(sec)}"))
            add(hbox(act, 8) {
                add(stat("평균 걸음 템포", "${tempo.toInt()}", "걸음/분"), 0, -2, 1f)
                add(stat("한 번 평균", hm(sec / walks.size), "걷는 시간"), 0, -2, 1f)
                add(stat("하루 평균", "%,d".format(steps / days.size.coerceAtLeast(1)), "걸음"), 0, -2, 1f)
            })
            add(hbox(act, 8) {
                add(stat("평균 보폭", if (stride > 0) "%.2f".format(stride) else "-", "m"), 0, -2, 1f)
                add(stat("한 번 평균 걸음", "%,d".format(steps / walks.size), "걸음"), 0, -2, 1f)
                add(stat("가장 많이 걸은 날", walks.groupBy { it.date }.maxByOrNull { e -> e.value.sumOf { it.day!!.steps } }?.key?.substring(5)?.replace("-", "/") ?: "-", ""), 0, -2, 1f)
            })
        })

        // ---- 날짜별 걸음
        add(section(act, "날짜별 걸음"))
        val byDay = walks.groupBy { it.date }.toSortedMap().entries.toList().takeLast(14)
        add(BarChart(act, byDay.map { e -> e.value.sumOf { it.day!!.steps }.toDouble() }, byDay.map { it.key.substring(5).replace("-", "/") }, C.ACCENT),
            -1, act.dp(170))

        // ---- 시간대별 걸음
        add(section(act, "언제 걸었나요(시간대별 걸음)"))
        val hours = DoubleArray(24)
        for (r in walks) { val h = r.startHour ?: r.start.substring(11, 13).toIntOrNull() ?: continue; hours[h.coerceIn(0, 23)] += r.day!!.steps.toDouble() }
        add(BarChart(act, hours.toList(), List(24) { if (it % 6 == 0) "${it}시" else "" }, C.ACCENT2), -1, act.dp(150))

        // ---- 걸음 템포
        add(section(act, "걸음 템포(분당 걸음)"))
        add(hint(act, "100 안팎이면 느긋하게, 120 안팎이면 보통, 140 넘으면 빠르게 걸은 것입니다. 곡의 빠르기(BPM)도 이 값을 따릅니다."))
        val recent = walks.sortedBy { it.start }.takeLast(12)
        add(BarChart(act, recent.map { it.day!!.meanCadence }, recent.map { it.start.substring(5, 10).replace("-", "/") }, C.OK, minZero = false), -1, act.dp(150))

        // ---- 기록 목록
        add(section(act, "걸음 기록 ${walks.size}개"))
        walks.sortedByDescending { it.start }.forEach { r ->
            val d = r.day!!
            add(vbox(act, padDp = 12, gapDp = 2) {
                background = round(C.PANEL, 10f, act, C.LINE)
                add(text(act, whenText(r.start) + if (r.source.startsWith(Examples.PREFIX)) "  · 예시" else "", 15f, bold = true))
                add(hint(act, "${"%,d".format(d.steps)}걸음 · ${hm(d.durationSec)} · 템포 ${d.meanCadence.toInt()}걸음/분 · ${"%.2f".format(d.totalDistM / 1000)}km"))
            })
        }
    }

    private fun stat(label: String, value: String, unit: String) = vbox(act, gapDp = 1) {
        add(hint(act, label))
        add(text(act, value, 20f, bold = true))
        if (unit.isNotEmpty()) add(text(act, unit, 11f, C.MUTED))
    }

    private fun hm(sec: Double): String {
        val m = (sec / 60).toInt()
        return if (m >= 60) "${m / 60}시간 ${m % 60}분" else "${m}분"
    }
}

/** 막대그래프: 값마다 막대 하나, 아래에 이름(빈 문자열이면 생략), 가장 큰 값 위에 숫자 */
class BarChart(ctx: Context, private val values: List<Double>, private val labels: List<String>, private val color: Int,
               private val minZero: Boolean = true) : View(ctx) {
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.MUTED; textSize = ctx.dp(10).toFloat(); textAlign = Paint.Align.CENTER }
    private val top = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = ctx.dp(11).toFloat(); textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    override fun onDraw(c: Canvas) {
        if (values.isEmpty()) return
        val w = width.toFloat(); val h = height.toFloat()
        val bottom = h - context.dp(18); val ceil = context.dp(16).toFloat()
        val mx = values.maxOrNull()!!.coerceAtLeast(1e-9)
        val mn = if (minZero) 0.0 else (values.filter { it > 0 }.minOrNull() ?: 0.0) * 0.8
        val slot = w / values.size
        val bw = slot * 0.62f
        val iMax = values.indexOf(values.maxOrNull()!!)
        values.forEachIndexed { i, v ->
            val x = slot * i + slot / 2
            val frac = if (mx > mn) ((v - mn) / (mx - mn)).coerceIn(0.0, 1.0) else 1.0
            val y = bottom - ((bottom - ceil) * frac).toFloat()
            bar.color = if (v > 0) color else C.LINE
            c.drawRoundRect(RectF(x - bw / 2, if (v > 0) y else bottom - 3, x + bw / 2, bottom), bw / 4, bw / 4, bar)
            if (labels.getOrNull(i)?.isNotEmpty() == true) c.drawText(labels[i], x, h - context.dp(4), txt)
            if (i == iMax && v > 0) c.drawText(if (v >= 1000) "%,d".format(v.toInt()) else v.toInt().toString(), x, y - context.dp(4), top)
        }
    }
}
