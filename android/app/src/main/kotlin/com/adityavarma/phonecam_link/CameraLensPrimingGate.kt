package com.adityavarma.phonecam_link

/** A priming session must verify the lens and close before high-speed capture can start. */
class CameraLensPrimingGate(private val startedMs: Long, private val timeoutMs: Long = 2_000) {
    enum class Action { NONE, CLOSE, START_HIGH_SPEED, FAIL }
    private enum class State { WAITING, CLOSING, DONE, FAILED }
    private var state = State.WAITING
    fun observe(verified: Boolean, mismatch: Boolean, nowMs: Long): Action {
        if (state != State.WAITING) return Action.NONE
        if (nowMs - startedMs >= timeoutMs || mismatch) return fail()
        if (!verified) return Action.NONE
        state = State.CLOSING
        return Action.CLOSE
    }
    fun closed(): Action = when (state) {
        State.CLOSING -> { state = State.DONE; Action.START_HIGH_SPEED }
        State.WAITING -> fail()
        else -> Action.NONE
    }
    fun timeout(nowMs: Long): Action =
        if (state in setOf(State.WAITING, State.CLOSING) && nowMs - startedMs >= timeoutMs) fail()
        else Action.NONE
    fun fail(): Action {
        if (state in setOf(State.DONE, State.FAILED)) return Action.NONE
        state = State.FAILED
        return Action.FAIL
    }
}

object CameraLensPrimingPolicy {
    fun warmup(mode: CameraMode, normalModes: List<CameraMode>): CameraMode? {
        if (!mode.highSpeed || !mode.primePhysicalLens || mode.routePhysicalId != null ||
            mode.expectedPhysicalId == null || mode.routeZoomRatio == null) return null
        val candidates = normalModes.filter { !it.highSpeed && !it.runtimeProbe &&
            it.width == mode.width && it.height == mode.height && it.fps <= 30 }
        return CameraModePolicy.select(candidates, mode.width, mode.height, 30)?.copy(
            routeCameraId = mode.routeCameraId, routePhysicalId = null,
            expectedPhysicalId = mode.expectedPhysicalId, routeZoomRatio = mode.routeZoomRatio,
            primePhysicalLens = false)
    }
}
