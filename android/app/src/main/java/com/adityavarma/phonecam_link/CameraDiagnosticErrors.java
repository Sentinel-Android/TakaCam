package com.adityavarma.phonecam_link;

import android.hardware.camera2.CameraAccessException;
import android.media.MediaCodec;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Android exception details, without replacing the original class, message or cause chain. */
public final class CameraDiagnosticErrors {
    private CameraDiagnosticErrors() {}

    public static Map<String, Object> details(Throwable failure, String operation) {
        Map<String, Object> result = CameraDiagnosticFailure.details(failure, operation);
        List<Map<String, Object>> platform = new ArrayList<>();
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 4; depth++, current = current.getCause()) {
            if (current instanceof CameraAccessException) {
                platform.add(CameraCapabilityProbe.map("causeIndex", depth, "cameraAccessReason", ((CameraAccessException)current).getReason()));
            }
            if (current instanceof MediaCodec.CodecException) {
                MediaCodec.CodecException codec = (MediaCodec.CodecException)current;
                Map<String, Object> entry = CameraCapabilityProbe.map("causeIndex", depth,
                        "diagnosticInfo", codec.getDiagnosticInfo(), "recoverable", codec.isRecoverable(), "transient", codec.isTransient());
                if (Build.VERSION.SDK_INT >= 23) entry.put("codecErrorCode", codec.getErrorCode());
                platform.add(entry);
            }
        }
        result.put("platformDetails", platform);
        return result;
    }
}
