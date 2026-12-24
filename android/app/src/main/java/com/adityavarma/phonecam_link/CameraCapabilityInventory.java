package com.adityavarma.phonecam_link;

import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.util.Range;
import android.util.Size;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Android boundary for the diagnostic probe. No camera opens, hidden APIs or request writes. */
public final class CameraCapabilityInventory {
    private CameraCapabilityInventory() {}

    public static Map<String, Object> snapshot(CameraManager manager) {
        return CameraCapabilityProbe.collect(new CameraCapabilityProbe.Source() {
            @Override public List<String> cameraIds() throws Exception { return Arrays.asList(manager.getCameraIdList()); }
            @Override public CameraCapabilityProbe.Metadata read(String id) throws Exception {
                return new DeviceMetadata(manager.getCameraCharacteristics(id));
            }
            @Override public Map<String, Object> failure(Exception error, String operation) {
                return CameraDiagnosticErrors.details(error, operation);
            }
        }, Build.MANUFACTURER, Build.MODEL);
    }

    private static final class DeviceMetadata implements CameraCapabilityProbe.Metadata {
        private final CameraCharacteristics info;
        private Map<String, CameraCharacteristics.Key<?>> characteristicKeys;
        DeviceMetadata(CameraCharacteristics info) { this.info = info; }

        @Override public List<String> physicalIds() {
            return Build.VERSION.SDK_INT >= 28 ? new ArrayList<>(info.getPhysicalCameraIds()) : Collections.emptyList();
        }

        @Override public List<String> keys(CameraCapabilityProbe.KeyGroup group) {
            List<String> names = new ArrayList<>();
            switch (group) {
                case CHARACTERISTICS:
                    characteristicKeys = new LinkedHashMap<>();
                    for (CameraCharacteristics.Key<?> key : info.getKeys()) characteristicKeys.put(key.getName(), key);
                    names.addAll(characteristicKeys.keySet()); break;
                case REQUEST:
                    for (CaptureRequest.Key<?> key : info.getAvailableCaptureRequestKeys()) names.add(key.getName()); break;
                case RESULT:
                    for (CaptureResult.Key<?> key : info.getAvailableCaptureResultKeys()) names.add(key.getName()); break;
                case SESSION:
                    if (Build.VERSION.SDK_INT >= 28) {
                        List<CaptureRequest.Key<?>> keys = info.getAvailableSessionKeys();
                        if (keys != null) for (CaptureRequest.Key<?> key : keys) names.add(key.getName());
                    }
                    break;
                case PHYSICAL_REQUEST:
                    if (Build.VERSION.SDK_INT >= 28) {
                        List<CaptureRequest.Key<?>> keys = info.getAvailablePhysicalCameraRequestKeys();
                        if (keys != null) for (CaptureRequest.Key<?> key : keys) names.add(key.getName());
                    }
                    break;
            }
            return names;
        }

        @Override public Object value(String name) {
            if (characteristicKeys == null) keys(CameraCapabilityProbe.KeyGroup.CHARACTERISTICS);
            CameraCharacteristics.Key<?> key = characteristicKeys.get(name);
            return key == null ? null : info.get(key);
        }

        @Override public Object namedValue(String name, CameraCapabilityProbe.ValueKind kind) {
            // Public typed Key constructors. A missing or inaccessible vendor value remains evidence only.
            if (Build.VERSION.SDK_INT < 29) {
                if (characteristicKeys == null) keys(CameraCapabilityProbe.KeyGroup.CHARACTERISTICS);
                CameraCharacteristics.Key<?> key = characteristicKeys.get(name);
                if (key != null) return info.get(key);
                throw new UnsupportedOperationException("Named characteristic lookup requires API 29; key was not enumerated");
            }
            if (kind == CameraCapabilityProbe.ValueKind.BYTES)
                return info.get(new CameraCharacteristics.Key<byte[]>(name, byte[].class));
            return info.get(new CameraCharacteristics.Key<int[]>(name, int[].class));
        }

        @Override public List<int[]> standardHighSpeedModes() {
            List<int[]> result = new ArrayList<>();
            int[] capabilities = info.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
            boolean highSpeed = false;
            if (capabilities != null) for (int capability : capabilities)
                if (capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO) highSpeed = true;
            if (!highSpeed) return result;
            StreamConfigurationMap map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new IllegalStateException("No stream configuration map");
            for (Size size : map.getHighSpeedVideoSizes()) for (Range<Integer> fps : map.getHighSpeedVideoFpsRangesFor(size))
                result.add(new int[] {size.getWidth(), size.getHeight(), fps.getLower(), fps.getUpper()});
            return result;
        }

        @Override public Map<String, Object> optics() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("facing", info.get(CameraCharacteristics.LENS_FACING));
            result.put("focalLengths", CameraCapabilityProbe.boundedValue(info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)));
            result.put("apertures", CameraCapabilityProbe.boundedValue(info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)));
            result.put("sensorPhysicalSize", String.valueOf(info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)));
            result.put("pixelArraySize", String.valueOf(info.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)));
            return result;
        }
    }
}
