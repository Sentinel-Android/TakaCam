package com.adityavarma.phonecam_link

/** Rolling output check tolerates startup and valid codec presentation reordering. */
class CameraFrameRateCheck(private val target: Int) {
    enum class Result { WAITING, PASSED, TOO_SLOW }
    private data class Sample(val nowMs: Long,val ptsUs: Long)
    private val samples=java.util.ArrayDeque<Sample>()
    private val seenPts=mutableSetOf<Long>()
    private var started=-1L
    var measuredFps=0.0
        private set
    fun frame(nowMs: Long,ptsUs: Long): Result {
        if (target<60) return Result.PASSED
        if (started<0) started=nowMs
        if (nowMs-started<750) return Result.WAITING
        if (seenPts.add(ptsUs)) samples.addLast(Sample(nowMs,ptsUs))
        while (samples.size>1 && nowMs-samples.first.nowMs>1200)
            seenPts.remove(samples.removeFirst().ptsUs)
        if (samples.size>=2) {
            val wallMs=samples.last.nowMs-samples.first.nowMs
            val ptsMs=(samples.maxOf { it.ptsUs }-samples.minOf { it.ptsUs })/1000.0
            if (wallMs>=1000) {
                measuredFps=(samples.size-1)*1000.0/maxOf(wallMs.toDouble(),ptsMs)
                if (measuredFps>=target*0.85) return Result.PASSED
            }
        }
        return if (nowMs-started>=5000) Result.TOO_SLOW else Result.WAITING
    }
}
