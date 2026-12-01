package com.walkrawing.engine

/**
 * 작곡 엔진(Kotlin) 입구: 기간 묶기(Period, Java)의 작업 하나를 곡으로 만든다(works.run_job의 작곡 부분).
 * 작곡 엔진은 Kotlin으로 남겨 두기로 해서, Period.compose가 이 함수를 부른다. 소리 만들기는 SongRenderer/Mixdown 경로.
 */
object PeriodCompose {
    @JvmStatic
    fun compose(job: Period.Job): Period.Composed {
        val input = Period.composerInput(Period.mergeSegments(job.unit))        // 긴 하루도 목표 길이 안에(MAX_SEGMENTS)
        val seg = input.first; val steps = input.second; val day = input.third
        val seed = job.seed
        if (NewGenres.isNew(job.genre)) {
            val s = NewGenres.compose(seg, steps, seed, job.genre, targetSongSec = job.sec)
            val bpm = s.bpm.toInt()
            return Period.Composed(s.midiBytes(), s, bpm, bpm, NewGenres.keyName(s.tonic, s.mode), "", "", s.endSec(), s.tracks.values.sumOf { it.notes.size })
        }
        val (prog, _) = Theory.chooseProgression(day.mood, seed)
        val song = Composer.compose(seg, steps, day, prog, Structure.pickStyle(day.variability), seed, job.genre,
            form = job.form, introSeed = job.introSeed ?: (seed % 1_000_000), introMode = job.intro, targetSongSec = job.sec,
            comp = job.comp, chorus = job.chorus, pre = job.pre)
        val sk = song.skeleton
        return Period.Composed(MidiWriter.bytes(song), null, song.bpm, song.bpmPeak, NewGenres.keyName(sk.tonic, sk.mode),
            sk.formKey ?: "", prog.name, song.lengthSec, song.insts.sumOf { it.notes.size })
    }
}
