package com.adityavarma.phonecam_link;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read-only diagnostic inventory. It never creates CameraModes or authorizes capture. */
public final class CameraCapabilityProbe {
    public static final String SAMSUNG_HIGH_SPEED = "samsung.android.scaler.availableHighSpeedVideoConfigurations";
    private static final int MAX_CAMERAS = 64;
    private static final int MAX_KEYS = 1024;
    private static final int MAX_VENDOR_VALUES = 256;
    private static final int MAX_ARRAY = 1024;

    public enum KeyGroup { CHARACTERISTICS, REQUEST, RESULT, SESSION, PHYSICAL_REQUEST }
    public enum ValueKind { INTS, BYTES }

    public interface Metadata {
        List<String> physicalIds() throws Exception;
        List<String> keys(KeyGroup group) throws Exception;
        Object value(String name) throws Exception;
        Object namedValue(String name, ValueKind kind) throws Exception;
        List<int[]> standardHighSpeedModes() throws Exception;
        Map<String, Object> optics() throws Exception;
    }

    public interface Source {
        List<String> cameraIds() throws Exception;
        Metadata read(String cameraId) throws Exception;
        default Map<String, Object> failure(Exception error, String operation) {
            return CameraDiagnosticFailure.details(error, operation);
        }
    }

    private CameraCapabilityProbe() {}

    /** These observed IDs are queried for metadata only, and only on the reported model. */
    public static List<String> observedIds(String manufacturer, String model) {
        return "samsung".equalsIgnoreCase(manufacturer) && "SM-S928B".equalsIgnoreCase(model)
                ? Arrays.asList("20", "56", "58") : Collections.emptyList();
    }

    public static Map<String, ValueKind> namedChecks(String manufacturer) {
        Map<String, ValueKind> checks = new LinkedHashMap<>();
        if ("samsung".equalsIgnoreCase(manufacturer)) {
            checks.put(SAMSUNG_HIGH_SPEED, ValueKind.INTS);
            checks.put("samsung.android.scaler.availableVideoConfigurations", ValueKind.INTS);
            checks.put("samsung.android.sensor.info.sensorName", ValueKind.BYTES);
            checks.put("samsung.android.sensor.info.driverSensorId", ValueKind.INTS);
            checks.put("samsung.android.sensor.info.physicalType", ValueKind.INTS);
            checks.put("samsung.android.logicalMultiCamera.masterPhysicalId", ValueKind.BYTES);
        }
        return checks;
    }

    public static Map<String, Object> collect(Source source, String manufacturer, String model) {
        Map<String, Object> report = map("formatVersion", 1, "diagnosticOnly", true,
                "cameraOpenAttempted", false, "captureSupportVerified", false,
                "manufacturer", manufacturer, "model", model,
                "scope", "Metadata queries in this application's permission context");
        Map<String, Set<String>> origins = new LinkedHashMap<>();
        List<String> enumerated = new ArrayList<>();
        try {
            enumerated.addAll(source.cameraIds());
            for (String id : enumerated) add(origins, id, "cameraIdList");
            report.put("enumerationStatus", "ok");
        } catch (Exception error) {
            report.put("enumerationStatus", "error");
            report.put("enumerationError", source.failure(error, "getCameraIdList"));
        }
        report.put("cameraIdListBefore", enumerated);
        List<String> observed = observedIds(manufacturer, model);
        if (!observed.isEmpty()) report.put("observedIdSource",
                "SM-S928B stock camera dumps supplied 2026-10-23; metadata hints only");
        for (String id : observed) add(origins, id, "observed_stock_camera_id");
        Set<String> visited = new LinkedHashSet<>();
        List<Map<String, Object>> cameras = new ArrayList<>();
        while (visited.size() < MAX_CAMERAS) {
            String id = null;
            for (String candidate : origins.keySet()) if (!visited.contains(candidate)) { id = candidate; break; }
            if (id == null) break;
            visited.add(id);
            Map<String, Object> camera = map("id", id, "enumerated", enumerated.contains(id),
                    "openAccess", "not_tested", "captureSupport", "not_tested");
            cameras.add(camera);
            try {
                Metadata info = source.read(id);
                camera.put("metadataStatus", "readable");
                try { camera.put("optics", info.optics()); }
                catch (Exception error) { camera.put("opticsError", source.failure(error, "optics")); }
                try {
                    List<String> physical = info.physicalIds();
                    camera.put("physicalCameraIds", physical);
                    for (String child : physical) add(origins, child, "physical_member_of:" + id);
                } catch (Exception error) { camera.put("physicalIdsError", source.failure(error, "physicalCameraIds")); }
                inspectMetadata(source, info, manufacturer, camera);
            } catch (Exception error) {
                camera.put("metadataStatus", error instanceof SecurityException ? "permission_denied" : "query_failed");
                camera.put("metadataError", source.failure(error, "getCameraCharacteristics"));
            }
        }
        for (Map<String, Object> camera : cameras) camera.put("origins", new ArrayList<>(origins.get(camera.get("id"))));
        report.put("cameras", cameras);
        report.put("cameraLimitReached", origins.size() > visited.size());
        try {
            List<String> after = source.cameraIds();
            report.put("cameraIdListAfter", after);
            report.put("enumerationChanged", "ok".equals(report.get("enumerationStatus"))
                    ? !new LinkedHashSet<>(enumerated).equals(new LinkedHashSet<>(after)) : null);
        } catch (Exception error) { report.put("enumerationAfterError", source.failure(error, "getCameraIdList")); }
        return report;
    }

    private static void inspectMetadata(Source source, Metadata info, String manufacturer, Map<String, Object> out) {
        List<String> characteristicKeys = null;
        Map<String, Object> groups = new LinkedHashMap<>();
        for (KeyGroup group : KeyGroup.values()) {
            try {
                List<String> names = new ArrayList<>(new LinkedHashSet<>(info.keys(group)));
                Collections.sort(names);
                groups.put(group.name(), map("status", "ok", "count", names.size(),
                        "names", names.subList(0, Math.min(names.size(), MAX_KEYS)), "truncated", names.size() > MAX_KEYS));
                if (group == KeyGroup.CHARACTERISTICS) characteristicKeys = names;
            } catch (Exception error) {
                groups.put(group.name(), map("status", "error", "error", source.failure(error, "keys:" + group)));
            }
        }
        out.put("keyGroups", groups);
        List<int[]> standard = null;
        try {
            standard = info.standardHighSpeedModes();
            out.put("standardHighSpeedModes", standard);
        } catch (Exception error) { out.put("standardHighSpeedError", source.failure(error, "highSpeedVideoSizes/ranges")); }
        List<Map<String, Object>> checks = new ArrayList<>();
        Map<String, ValueKind> targeted = namedChecks(manufacturer);
        for (Map.Entry<String, ValueKind> check : targeted.entrySet()) {
            String name = check.getKey();
            Map<String, Object> result = map("name", name, "declaredType", check.getValue().name(),
                    "listedByGetKeys", characteristicKeys == null ? null : characteristicKeys.contains(name));
            checks.add(result);
            try {
                Object value = info.namedValue(name, check.getValue());
                result.put("status", value == null ? "absent" : "readable");
                if (value != null) result.put("value", boundedValue(value));
                if (SAMSUNG_HIGH_SPEED.equals(name) && value != null) result.put("table", samsungHighSpeed(value, standard));
            } catch (Exception error) {
                result.put("status", error instanceof SecurityException ? "permission_denied" : "query_failed");
                result.put("error", source.failure(error, "readNamedCharacteristic:" + name));
            }
        }
        out.put("manufacturerChecks", checks);
        List<Map<String, Object>> vendorValues = new ArrayList<>();
        int vendorCount = 0;
        int omittedVendorValues = 0;
        if (characteristicKeys != null) for (String name : characteristicKeys) {
            if (name.startsWith("android.")) continue;
            vendorCount++;
            if (targeted.containsKey(name)) continue;
            if (vendorValues.size() == MAX_VENDOR_VALUES) { omittedVendorValues++; continue; }
            Map<String, Object> value = map("name", name);
            vendorValues.add(value);
            try { value.put("value", boundedValue(info.value(name))); value.put("status", "read"); }
            catch (Exception error) { value.put("status", "error"); value.put("error", source.failure(error, "readCharacteristic:" + name)); }
        }
        out.put("listedVendorCharacteristicCount", vendorCount);
        out.put("listedVendorValues", vendorValues);
        out.put("vendorValueLimit", MAX_VENDOR_VALUES);
        out.put("vendorValuesOmitted", omittedVendorValues);
        out.put("vendorValuesTruncated", omittedVendorValues > 0);
    }

    /** The observed Samsung record has five integers; the fifth remains uninterpreted. */
    public static Map<String, Object> samsungHighSpeed(Object value, List<int[]> standard) {
        Map<String, Object> result = map("schema", "Observed Samsung 5-int records; trailing field uninterpreted",
                "captureSupportVerified", false);
        if (!(value instanceof int[])) { result.put("status", "unexpected_type"); return result; }
        int[] values = (int[]) value;
        if (values.length > MAX_ARRAY || values.length % 5 != 0) {
            result.put("status", "unrecognised_layout"); return result;
        }
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (int i = 0; i < values.length; i += 5) {
            int w = values[i], h = values[i + 1], low = values[i + 2], high = values[i + 3];
            if (w <= 0 || h <= 0 || w > 65536 || h > 65536 || low <= 0 || low > high || high > 10000) {
                result.put("status", "unrecognised_layout"); return result;
            }
            boolean match = false;
            if (standard != null) for (int[] mode : standard) {
                if (mode.length >= 4 && mode[0] == w && mode[1] == h && mode[2] == low && mode[3] == high) { match = true; break; }
            }
            candidates.add(map("width", w, "height", h, "minFps", low, "maxFps", high,
                    "uninterpretedField", values[i + 4], "standardHighSpeedMatch", standard == null ? null : match,
                    "status", "vendor_advertised_unverified"));
        }
        result.put("status", "decoded_observed_layout");
        result.put("candidates", candidates);
        return result;
    }

    public static Map<String, Object> boundedValue(Object value) {
        if (value == null) return map("type", "null", "value", null);
        Map<String, Object> result = map("type", value.getClass().getName());
        if (value.getClass().isArray()) {
            int count = Array.getLength(value);
            List<Object> values = new ArrayList<>();
            for (int i = 0; i < Math.min(count, MAX_ARRAY); i++) values.add(scalar(Array.get(value, i)));
            result.put("count", count); result.put("values", values); result.put("truncated", count > MAX_ARRAY);
            if (value instanceof byte[] && count <= MAX_ARRAY) {
                byte[] bytes = (byte[]) value;
                StringBuilder ascii = new StringBuilder();
                boolean printable = bytes.length <= MAX_ARRAY;
                for (byte b : bytes) {
                    int c = b & 255;
                    if (c == 0) { ascii.append('|'); continue; }
                    if (c < 32 || c > 126) { printable = false; break; }
                    ascii.append((char)c);
                }
                if (printable) result.put("asciiWithNulSeparators", ascii.toString());
            }
        } else result.put("value", scalar(value));
        return result;
    }

    private static Object scalar(Object value) {
        if (value == null || value instanceof Boolean) return value;
        if (value instanceof Number) {
            double number = ((Number)value).doubleValue();
            return Double.isNaN(number) || Double.isInfinite(number) ? value.toString() : value;
        }
        return CameraDiagnosticFailure.limit(value.toString(), 512);
    }

    private static void add(Map<String, Set<String>> origins, String id, String origin) {
        if (id != null && !id.isEmpty() && id.length() <= 256 && (origins.size() < MAX_CAMERAS + 1 || origins.containsKey(id)))
            origins.computeIfAbsent(id, ignored -> new LinkedHashSet<>()).add(origin);
    }

    static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String)pairs[i], pairs[i + 1]);
        return result;
    }
}
