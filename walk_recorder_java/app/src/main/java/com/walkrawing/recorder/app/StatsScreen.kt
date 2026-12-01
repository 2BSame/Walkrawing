package com.walkrawing.recorder.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.walkrawing.engine.Period
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 걸음 통계: 걸음 기록을 분석해 몇 걸음 걸었는지, 걸음 템포(분당 걸음), 거리·시간을 숫자와 그래프로 보여 준다.
 * 분석은 곡 만들기와 같은 것(PhoneMaker.records)을 쓴다.
 *  - 2026-11-24: 작업창 자리에 넣음
 *  - 2026-11-25 사용자 지시: 하루 · 주간 · 달 단위로 보기(‹ › 로 앞뒤 기간), 맨 아래에 달력을 두고 날마다 걸은 거리를 적는다.
 *    달력의 날짜를 누르면 그날(하루)로 간다.
 */
class StatsScreen(act: AppActivity) : Screen(act) {
    private var recs: List<Period.Record>? = null
    private var busy = false
    private var mode = "day"                       // day · week · month
    private var anchor: LocalDate? = null          // 보고 있는 기간 안의 날(처음에는 마지막으로 걸은 날)
    private var calMonth: YearMonth? = null        // 달력에 보이는 달

    private var loadedKey: String? = null

    override fun reload() { recs = null; onShown(); act.redraw() }

    override fun onShown() {
        if (busy) return
        busy = true
        loadedKey = PhoneMaker.recordsKey(act)
        act.scope.launch {
            recs = withContext(Dispatchers.Default) { runCatching { PhoneMaker.records(act) }.getOrDefault(emptyList()) }
            busy = false
            act.redrawIf(this@StatsScreen)
        }
    }

    private fun range(d: LocalDate): Pair<LocalDate, LocalDate> = when (mode) {
        "week" -> d.with(DayOfWeek.MONDAY).let { it to it.plusDays(6) }
        "month" -> d.withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        else -> d to d
    }

    private fun title(a: LocalDate, b: LocalDate): String = when (mode) {
        "week" -> "${a.monthValue}/${a.dayOfMonth} ~ ${b.monthValue}/${b.dayOfMonth}"
        "month" -> "${a.year}년 ${a.monthValue}월"
        else -> "${a.monthValue}월 ${a.dayOfMonth}일 (${WEEK[a.dayOfWeek.value - 1]})"
    }

    private fun move(step: Int) {
        val d = anchor ?: return
        anchor = when (mode) { "week" -> d.plusWeeks(step.toLong()); "month" -> d.plusMonths(step.toLong()); else -> d.plusDays(step.toLong()) }
        calMonth = YearMonth.from(anchor)
        act.redraw()
    }

    override fun build(): View = page("걸음 통계", act.refreshButton(this)) {
        if (!busy && recs != null && loadedKey != PhoneMaker.recordsKey(act)) onShown()     // 새 걸음 기록이 생김
        val all = recs
        if (all == null) { add(hint(act, "걸음 기록을 분석하는 중입니다…")); return@page }
        val walks = all.filter { it.day != null && it.day.steps > 0 }
        if (walks.isEmpty()) { add(hint(act, "아직 분석할 걸음 기록이 없습니다. 설정에서 자동 걸음 기록을 켜거나 걸음 재기를 해 보세요.")); return@page }
        val d0 = anchor ?: LocalDate.parse(walks.maxOf { it.date }).also { anchor = it }
        if (calMonth == null) calMonth = YearMonth.from(d0)

        add(segment(act, listOf("day" to "하루", "week" to "주간", "month" to "달"), mode) { mode = it; calMonth = YearMonth.from(anchor); act.redraw() })

        // ---- 기간 고르기: ‹ 11월 24일 (월) ›
        val (a, b) = range(d0)
        add(hbox(act) {
            add(arrow("‹") { move(-1) }, act.dp(52), act.dp(44))
            add(text(act, title(a, b), 18f, bold = true).apply { gravity = Gravity.CENTER }, 0, -2, 1f)
            add(arrow("›") { move(1) }, act.dp(52), act.dp(44))
        })

        val inRange = walks.filter { LocalDate.parse(it.date).let { d -> !d.isBefore(a) && !d.isAfter(b) } }
        val steps = inRange.sumOf { it.day!!.steps }
        val sec = inRange.sumOf { it.day!!.durationSec }
        val distM = inRange.sumOf { it.day!!.totalDistM }
        val tempo = if (sec > 0) inRange.sumOf { it.day!!.meanCadence * it.day.durationSec } / sec else 0.0
        val days = inRange.map { it.date }.distinct()

        // ---- 큰 숫자
        add(vbox(act, padDp = 16, gapDp = 12) {
            background = round(C.PANEL, 14f, act, C.LINE)
            add(text(act, "${"%,d".format(steps)}걸음", 28f, C.TEXT, bold = true))
            add(hint(act, if (inRange.isEmpty()) "이 기간에는 걸음 기록이 없습니다."
                          else "${"%.2f".format(distM / 1000)}km · ${hm(sec)} · 걸음 기록 ${inRange.size}번" + if (mode != "day") " · 걸은 날 ${days.size}일" else ""))
            add(hbox(act, 8) {
                add(stat("평균 걸음 템포", if (tempo > 0) "${tempo.toInt()}" else "-", "걸음/분"), 0, -2, 1f)
                add(stat("평균 보폭", if (steps > 0) "%.2f".format(distM / steps) else "-", "m"), 0, -2, 1f)
                if (mode == "day") add(stat("한 번 평균", if (inRange.isNotEmpty()) hm(sec / inRange.size) else "-", "걷는 시간"), 0, -2, 1f)
                else add(stat("하루 평균", if (days.isNotEmpty()) "%,d".format(steps / days.size) else "-", "걸음"), 0, -2, 1f)
            })
        })

        // ---- 그래프: 하루 = 시간대별, 주간 = 요일별, 달 = 날짜별
        when (mode) {
            "day" -> {
                add(section(act, "시간대별 걸음"))
                val hours = DoubleArray(24)
                for (r in inRange) {
                    val t0 = r.start.substring(11, 13).toInt() * 3600 + r.start.substring(14, 16).toInt() * 60
                    if (r.segments.isEmpty()) hours[(r.startHour ?: t0 / 3600).coerceIn(0, 23)] += r.day!!.steps.toDouble()
                    else r.segments.forEach { s -> hours[(((t0 + s.start) / 3600).toInt()).coerceIn(0, 23)] += s.steps.toDouble() }
                }
                add(BarChart(act, hours.toList(), List(24) { if (it % 6 == 0) "${it}시" else "" }, C.ACCENT2), -1, act.dp(150))
            }
            else -> {
                val dates = generateSequence(a) { it.plusDays(1) }.takeWhile { !it.isAfter(b) }.toList()
                val byDate = inRange.groupBy { it.date }
                add(section(act, if (mode == "week") "요일별 걸음" else "날짜별 걸음"))
                add(BarChart(act, dates.map { d -> (byDate[d.toString()] ?: emptyList()).sumOf { it.day!!.steps }.toDouble() },
                    dates.mapIndexed { i, d -> if (mode == "week") WEEK[i] else if (d.dayOfMonth == 1 || d.dayOfMonth % 5 == 0) "${d.dayOfMonth}" else "" }, C.ACCENT),
                    -1, act.dp(160))
            }
        }

        // ---- 이 기간의 걸음 기록
        if (inRange.isNotEmpty()) {
            add(section(act, "걸음 기록 ${inRange.size}개"))
            inRange.sortedByDescending { it.start }.take(if (mode == "month") 31 else 20).forEach { r ->
                val d = r.day!!
                add(vbox(act, padDp = 12, gapDp = 2) {
                    background = round(C.PANEL, 10f, act, C.LINE)
                    add(text(act, whenText(r.start) + if (r.source.startsWith(Examples.PREFIX)) "  · 예시" else "", 15f, bold = true))
                    add(hint(act, "${"%,d".format(d.steps)}걸음 · ${hm(d.durationSec)} · 템포 ${d.meanCadence.toInt()}걸음/분 · ${"%.2f".format(d.totalDistM / 1000)}km"))
                })
            }
        }

        // ---- 달력: 날마다 걸은 거리
        add(calendar(walks))
    }

    /** 맨 아래 달력. 날마다 걸은 거리(km)를 적고, 많이 걸은 날일수록 진하게 칠한다. 날짜를 누르면 그날 통계 */
    private fun calendar(walks: List<Period.Record>): View = vbox(act, padDp = 12, gapDp = 6) {
        background = round(C.PANEL, 14f, act, C.LINE)
        val ym = calMonth!!
        val km = walks.filter { YearMonth.from(LocalDate.parse(it.date)) == ym }.groupBy { LocalDate.parse(it.date).dayOfMonth }
            .mapValues { e -> e.value.sumOf { it.day!!.totalDistM } / 1000.0 }
        val maxKm = km.values.maxOrNull() ?: 0.0
        add(hbox(act) {
            add(arrow("‹") { calMonth = ym.minusMonths(1); act.redraw() }, act.dp(44), act.dp(40))
            add(vbox(act) {
                gravity = Gravity.CENTER
                add(text(act, "${ym.year}년 ${ym.monthValue}월", 16f, bold = true).apply { gravity = Gravity.CENTER })
                add(text(act, "총 ${"%.2f".format(km.values.sum())}km · 걸은 날 ${km.size}일", 12f, C.MUTED).apply { gravity = Gravity.CENTER })
            }, 0, -2, 1f)
            add(arrow("›") { calMonth = ym.plusMonths(1); act.redraw() }, act.dp(44), act.dp(40))
        })
        add(hbox(act) { WEEK.forEachIndexed { i, w -> add(text(act, w, 12f, if (i == 6) C.ACCENT else C.MUTED).apply { gravity = Gravity.CENTER }, 0, -2, 1f) } })
        val first = ym.atDay(1)
        val lead = first.dayOfWeek.value - 1                     // 월요일부터
        val cells = lead + ym.lengthOfMonth()
        val sel = if (mode == "day") anchor else null
        for (row in 0 until (cells + 6) / 7) {
            add(hbox(act, 4) {
                for (col in 0 until 7) {
                    val n = row * 7 + col - lead + 1
                    if (n < 1 || n > ym.lengthOfMonth()) { add(View(act), 0, act.dp(50), 1f); continue }
                    val date = ym.atDay(n)
                    val k = km[n]
                    add(vbox(act) {
                        gravity = Gravity.CENTER
                        val strength = if (k != null && maxKm > 0) (0.25 + 0.75 * k / maxKm) else 0.0
                        val fill = if (k != null) Color.argb((strength * 150).toInt(), 0xFF, 0x3D, 0x6E) else Color.TRANSPARENT
                        background = round(fill, 8f, act, if (date == sel) C.ACCENT else null)
                        add(text(act, "$n", 13f, if (k != null) C.TEXT else C.MUTED, bold = k != null).apply { gravity = Gravity.CENTER })
                        add(text(act, if (k != null) (if (k >= 10) "%.0fkm" else "%.1fkm").format(k) else "", 10f, C.TEXT).apply { gravity = Gravity.CENTER })
                        setOnClickListener { mode = "day"; anchor = date; act.redraw() }
                    }, 0, act.dp(50), 1f)
                }
            })
        }
    }

    private fun arrow(s: String, onClick: () -> Unit) = text(act, s, 26f, C.TEXT, bold = true).apply {
        gravity = Gravity.CENTER
        background = round(C.PANEL2, 12f, act)
        setOnClickListener { onClick() }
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

    companion object { val WEEK = listOf("월", "화", "수", "목", "금", "토", "일") }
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
