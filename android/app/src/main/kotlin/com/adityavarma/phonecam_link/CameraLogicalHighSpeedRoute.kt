package com.adityavarma.phonecam_link

/** Optical geometry supplies a routing hint, never proof of physical identity. */
object CameraLogicalHighSpeedRoute {
    fun candidates(logicalId: String, expectedId: String,
        logical: CameraLensIdentity.Signature?, members: Map<String,CameraLensIdentity.Signature?>,
        zoomLower: Float, zoomUpper: Float, advertisedModes: List<CameraMode>): List<CameraMode> {
        if (logical?.complete()!=true || members.isEmpty() ||
            members.values.any { it?.complete()!=true } ||
            !zoomLower.isFinite() || !zoomUpper.isFinite() || zoomLower<=0f || zoomUpper<zoomLower)
            return emptyList()
        val anchor=CameraLensIdentity.uniqueMatch(logical,members) ?: return emptyList()
        // Keep the established unzoomed logical route for its native member.
        if(anchor==expectedId) return emptyList()
        val target=members[expectedId] ?: return emptyList()
        val baseFocal=logical.focalLengths.singleOrNull() ?: return emptyList()
        val targetFocal=target.focalLengths.singleOrNull() ?: return emptyList()
        val ratio=(targetFocal/target.sensorWidth)/(baseFocal/logical.sensorWidth)
        if(!ratio.isFinite() || ratio<=0f || (ratio<1f && zoomLower>=1f) ||
            (ratio>1f && zoomUpper<=1f)) return emptyList()
        // At the uniquely widest member, use the camera's own zoom-out boundary.
        // Geometry is approximate and can sit just above a HAL lens-switch threshold.
        val powers=members.mapValues { (_,sensor) ->
            sensor!!.focalLengths.singleOrNull()?.div(sensor.sensorWidth)
        }
        val minimum=powers.values.filterNotNull().minOrNull()
        val widest=if(powers.values.all { it!=null } && minimum!=null)
            powers.filterValues { it==minimum }.keys.singleOrNull() else null
        val hint=if(ratio<1f && widest==expectedId) zoomLower
            else ratio.coerceIn(zoomLower,zoomUpper)
        return advertisedModes.filter { it.highSpeed && CameraStreamLimits.accepts(it) }.map {
            it.copy(routeCameraId=logicalId,routePhysicalId=null,expectedPhysicalId=expectedId,
                routeZoomRatio=hint,runtimeProbe=true,primePhysicalLens=true,
                evidence="primed logical high-speed optical routing probe; live physical identity and encoded FPS required")
        }.distinctBy { it.variant }
    }
}
