package com.adityavarma.phonecam_link;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Host tests of the actual diagnostic core; no Android SDK, hardware or emulated API needed. */
public final class CameraCapabilityProbeTest {
    private static final String HIGH_SPEED = CameraCapabilityProbe.SAMSUNG_HIGH_SPEED;
    // Static metadata present in both user-supplied stock camera reports.
    private static final int[] SAMSUNG_TABLE = {
        3840, 2160, 120, 120, 0, 1920, 1080, 120, 120, 0,
        1920, 1080, 240, 240, 0, 1920, 824, 120, 120, 0,
        1280, 720, 120, 120, 0, 1280, 720, 240, 240, 0
    };
    private static int passed;

    public static void main(String[] args) {
        run("stock Samsung table keeps 4K120 unverified", CameraCapabilityProbeTest::stockTable);
        run("unknown and malformed tables do not produce candidates", CameraCapabilityProbeTest::malformedTables);
        run("missing standard metadata remains unknown", CameraCapabilityProbeTest::unknownStandard);
        run("unlisted metadata does not imply camera open access", CameraCapabilityProbeTest::unlistedAccess);
        run("observed IDs are scoped to the reported device", CameraCapabilityProbeTest::modelScope);
        run("generic manufacturers retain their own vendor metadata", CameraCapabilityProbeTest::genericDevice);
        run("failed key enumeration does not block named reads", CameraCapabilityProbeTest::failedEnumeration);
        run("individual named key errors remain isolated", CameraCapabilityProbeTest::individualKeyErrors);
        run("camera access failures do not abort other cameras", CameraCapabilityProbeTest::cameraErrors);
        run("failed initial camera list does not imply a list change", CameraCapabilityProbeTest::failedCameraList);
        run("physical members are deduplicated and preserve origins", CameraCapabilityProbeTest::physicalMembers);
        run("camera inventory is bounded", CameraCapabilityProbeTest::cameraLimit);
        run("vendor truncation excludes separately inspected keys", CameraCapabilityProbeTest::vendorLimit);
        run("key lists are bounded with an explicit truncation flag", CameraCapabilityProbeTest::keyLimit);
        run("array, text and non-finite values are bounded", CameraCapabilityProbeTest::values);
        run("empty exception messages still identify the exception", CameraCapabilityProbeTest::emptyFailure);
        run("cause cycles and cleanup failures are bounded", CameraCapabilityProbeTest::failureBounds);
        run("camera list changes and refresh errors are recorded", CameraCapabilityProbeTest::listChanges);
        System.out.println("PASS: " + passed + " diagnostic core tests");
    }

    private static void stockTable() {
        Map<String, Object> table = CameraCapabilityProbe.samsungHighSpeed(SAMSUNG_TABLE, Arrays.asList(
                new int[] {1920, 1080, 120, 120}, new int[] {1280, 720, 240, 240}));
        eq("decoded_observed_layout", table.get("status"));
        eq(false, table.get("captureSupportVerified"));
        List<Map<String, Object>> candidates = rows(table.get("candidates"));
        eq(6, candidates.size());
        eq(3840, candidates.get(0).get("width"));
        eq(2160, candidates.get(0).get("height"));
        eq(120, candidates.get(0).get("maxFps"));
        eq(false, candidates.get(0).get("standardHighSpeedMatch"));
        eq(true, candidates.get(1).get("standardHighSpeedMatch"));
        for (Map<String, Object> candidate : candidates) {
            eq("vendor_advertised_unverified", candidate.get("status"));
            eq(0, candidate.get("uninterpretedField"));
        }
        Map<String,Object> differentRange = rows(CameraCapabilityProbe.samsungHighSpeed(
                new int[] {1920,1080,30,120,9}, Collections.singletonList(new int[] {1920,1080,120,120}))
                .get("candidates")).get(0);
        eq(false, differentRange.get("standardHighSpeedMatch"));
        eq(9, differentRange.get("uninterpretedField"));
    }

    private static void malformedTables() {
        List<Object> invalid = Arrays.asList(new long[] {3840,2160,120,120,0},
                new int[] {3840,2160,120,120}, new int[] {3840,2160,120,120,0,1},
                new int[] {-1,2160,120,120,0}, new int[] {3840,2160,240,120,0},
                new int[] {3840,2160,120,10001,0}, new int[1025],
                new int[] {3840,2160,120,120,0,0,1080,120,120,0});
        for (Object value : invalid) {
            Map<String,Object> result = CameraCapabilityProbe.samsungHighSpeed(value, Collections.emptyList());
            check(!result.containsKey("candidates"), "Malformed table must not leave partial candidates");
            eq(false, result.get("captureSupportVerified"));
        }
    }

    private static void unknownStandard() {
        FakeMetadata info = samsung(); info.standardError = new IllegalStateException();
        Map<String,Object> camera = camera(collect(info, "Samsung", "another-model"), "0");
        check(camera.containsKey("standardHighSpeedError"), "Missing failure evidence");
        Map<String,Object> candidate = rows(obj(named(camera, HIGH_SPEED).get("table")).get("candidates")).get(0);
        eq(null, candidate.get("standardHighSpeedMatch"));
        eq("vendor_advertised_unverified", candidate.get("status"));
    }

    private static void unlistedAccess() {
        FakeSource source = new FakeSource(); source.ids = Arrays.asList("0", "2");
        source.metadata.put("58", samsung());
        Map<String,Object> report = CameraCapabilityProbe.collect(source, "Samsung", "SM-S928B");
        Map<String,Object> camera = camera(report, "58");
        eq(false, camera.get("enumerated")); eq("readable", camera.get("metadataStatus"));
        eq("not_tested", camera.get("openAccess")); eq("not_tested", camera.get("captureSupport"));
        eq(false, report.get("cameraOpenAttempted")); eq(false, report.get("captureSupportVerified"));
        eq(false, named(camera, HIGH_SPEED).get("listedByGetKeys"));
        eq("readable", named(camera, HIGH_SPEED).get("status"));
    }

    private static void modelScope() {
        eq(Arrays.asList("20", "56", "58"), CameraCapabilityProbe.observedIds("SAMSUNG", "sm-s928b"));
        eq(Collections.emptyList(), CameraCapabilityProbe.observedIds("Samsung", "SM-S928U"));
        eq(Collections.emptyList(), CameraCapabilityProbe.observedIds("Google", "SM-S928B"));
        eq(Collections.emptyList(), CameraCapabilityProbe.observedIds(null, null));
        Map<String,Object> report = collect(new FakeMetadata(), "Samsung", "SM-S928U");
        eq(1, rows(report.get("cameras")).size());
        check(!report.containsKey("observedIdSource"), "Unexpected model-specific source");
    }

    private static void genericDevice() {
        FakeMetadata info = new FakeMetadata();
        info.groups.put(CameraCapabilityProbe.KeyGroup.CHARACTERISTICS,
                Arrays.asList("android.lens.facing", "com.example.vendor.rate"));
        info.values.put("com.example.vendor.rate", new int[] {120, 240});
        Map<String,Object> camera = camera(collect(info, "Google", "generic"), "0");
        eq(0, info.namedReads.size()); eq(0, rows(camera.get("manufacturerChecks")).size());
        List<Map<String,Object>> values = rows(camera.get("listedVendorValues"));
        eq(1, values.size()); eq("com.example.vendor.rate", values.get(0).get("name"));
        eq(Arrays.asList(120,240), obj(values.get(0).get("value")).get("values"));
    }

    private static void failedEnumeration() {
        FakeMetadata info = samsung();
        info.groupErrors.put(CameraCapabilityProbe.KeyGroup.CHARACTERISTICS, new SecurityException("keys blocked"));
        info.groupErrors.put(CameraCapabilityProbe.KeyGroup.SESSION, new IllegalArgumentException("unavailable"));
        Map<String,Object> camera = camera(collect(info, "Samsung", "another-model"), "0");
        eq("readable", named(camera, HIGH_SPEED).get("status"));
        eq(null, named(camera, HIGH_SPEED).get("listedByGetKeys"));
        Map<String,Object> groups = obj(camera.get("keyGroups"));
        eq("error", obj(groups.get("CHARACTERISTICS")).get("status"));
        eq("ok", obj(groups.get("REQUEST")).get("status"));
    }

    private static void individualKeyErrors() {
        FakeMetadata info = samsung();
        String sensor = "samsung.android.sensor.info.sensorName";
        String video = "samsung.android.scaler.availableVideoConfigurations";
        info.namedErrors.put(HIGH_SPEED, new SecurityException("denied"));
        info.namedErrors.put(video, new IllegalArgumentException("unknown key"));
        info.values.put(sensor, new byte[] {'I','M','X','5','6','4',0});
        Map<String,Object> camera = camera(collect(info, "Samsung", "another-model"), "0");
        eq("permission_denied", named(camera, HIGH_SPEED).get("status"));
        eq("query_failed", named(camera, video).get("status"));
        eq("readable", named(camera, sensor).get("status"));
        eq("absent", named(camera, "samsung.android.sensor.info.driverSensorId").get("status"));
    }

    private static void cameraErrors() {
        FakeSource source = new FakeSource(); source.ids = Arrays.asList("0", "1", "2");
        source.readErrors.put("0", new SecurityException()); source.readErrors.put("1", new IllegalArgumentException());
        Map<String,Object> report = CameraCapabilityProbe.collect(source, "generic", "generic");
        eq("permission_denied", camera(report, "0").get("metadataStatus"));
        eq("query_failed", camera(report, "1").get("metadataStatus"));
        eq("readable", camera(report, "2").get("metadataStatus"));
        eq("java.lang.SecurityException", obj(camera(report,"0").get("metadataError")).get("summary"));
    }

    private static void failedCameraList() {
        FakeSource source = new FakeSource(); source.beforeError = new SecurityException();
        Map<String,Object> report = CameraCapabilityProbe.collect(source, "Samsung", "SM-S928B");
        eq("error", report.get("enumerationStatus")); eq(null, report.get("enumerationChanged"));
        eq("readable", camera(report, "58").get("metadataStatus"));
        eq(3, source.reads.size());
    }

    private static void physicalMembers() {
        FakeSource source = new FakeSource(); source.ids = Arrays.asList("0", "2");
        FakeMetadata main = new FakeMetadata(); main.physical = Arrays.asList("2", "5", "0");
        FakeMetadata ultra = new FakeMetadata(); ultra.physical = Arrays.asList("5", "0");
        source.metadata.put("0", main); source.metadata.put("2", ultra);
        Map<String,Object> report = CameraCapabilityProbe.collect(source, "generic", "generic");
        eq(Arrays.asList("0", "2", "5"), source.reads);
        eq(Arrays.asList("physical_member_of:0", "physical_member_of:2"), camera(report,"5").get("origins"));
    }

    private static void cameraLimit() {
        FakeSource source = new FakeSource(); source.ids = new ArrayList<>();
        for (int i = 0; i < 70; i++) source.ids.add(Integer.toString(i));
        Map<String,Object> report = CameraCapabilityProbe.collect(source, "generic", "generic");
        eq(64, source.reads.size()); eq(64, rows(report.get("cameras")).size());
        eq(true, report.get("cameraLimitReached"));
    }

    private static void vendorLimit() {
        FakeMetadata info = samsung();
        List<String> keys = new ArrayList<>(CameraCapabilityProbe.namedChecks("Samsung").keySet());
        for (int i = 0; i < 256; i++) keys.add("com.example.vendor." + i);
        info.groups.put(CameraCapabilityProbe.KeyGroup.CHARACTERISTICS, keys);
        Map<String,Object> camera = camera(collect(info, "Samsung", "generic"), "0");
        eq(262, camera.get("listedVendorCharacteristicCount"));
        eq(256, rows(camera.get("listedVendorValues")).size());
        eq(false, camera.get("vendorValuesTruncated")); eq(0, camera.get("vendorValuesOmitted"));
        keys.add("com.example.vendor.256");
        camera = camera(collect(info, "Samsung", "generic"), "0");
        eq(true, camera.get("vendorValuesTruncated")); eq(1, camera.get("vendorValuesOmitted"));
    }

    private static void keyLimit() {
        FakeMetadata info = new FakeMetadata(); List<String> keys = new ArrayList<>();
        for (int i = 0; i < 1025; i++) keys.add("android.example." + i);
        info.groups.put(CameraCapabilityProbe.KeyGroup.CHARACTERISTICS, keys);
        Map<String,Object> camera = camera(collect(info, "generic", "generic"), "0");
        Map<String,Object> group = obj(obj(camera.get("keyGroups")).get("CHARACTERISTICS"));
        eq(1025, group.get("count")); eq(true, group.get("truncated"));
        eq(1024, ((List<?>) group.get("names")).size());
    }

    private static void values() {
        byte[] large = new byte[5000]; Arrays.fill(large, (byte)'A');
        Map<String,Object> value = CameraCapabilityProbe.boundedValue(large);
        eq(5000, value.get("count")); eq(1024, ((List<?>) value.get("values")).size());
        eq(true, value.get("truncated")); check(!value.containsKey("asciiWithNulSeparators"), "Unbounded ASCII");
        eq("IMX564|", CameraCapabilityProbe.boundedValue(new byte[] {'I','M','X','5','6','4',0}).get("asciiWithNulSeparators"));
        check(!CameraCapabilityProbe.boundedValue(new byte[] {1,2}).containsKey("asciiWithNulSeparators"), "Binary treated as text");
        eq("NaN", CameraCapabilityProbe.boundedValue(Double.NaN).get("value"));
        eq("Infinity", CameraCapabilityProbe.boundedValue(Double.POSITIVE_INFINITY).get("value"));
        eq(null, CameraCapabilityProbe.boundedValue(null).get("value"));
        eq(513, ((String) CameraCapabilityProbe.boundedValue("a".repeat(2000)).get("value")).length());
    }

    private static void emptyFailure() {
        eq("java.lang.IllegalStateException", CameraDiagnosticFailure.summary(new IllegalStateException()));
        eq("java.lang.IllegalArgumentException", CameraDiagnosticFailure.summary(new IllegalArgumentException("  ")));
        Map<String,Object> details = CameraDiagnosticFailure.details(new IllegalStateException(), "writeSampleData");
        eq("writeSampleData", details.get("operation"));
        eq("java.lang.IllegalStateException", details.get("summary"));
    }

    private static void failureBounds() {
        Exception first = new Exception("original"); Exception second = new Exception("cause");
        first.initCause(second); second.initCause(first);
        for (int i = 0; i < 5; i++) first.addSuppressed(new IllegalStateException("cleanup " + i));
        StackTraceElement[] frames = new StackTraceElement[50];
        Arrays.fill(frames, new StackTraceElement("Long".repeat(100), "method", "File.java", 10));
        first.setStackTrace(frames);
        Map<String,Object> details = CameraDiagnosticFailure.details(first, "writeSampleData");
        eq(true, details.get("causeChainTruncated"));
        List<Map<String,Object>> causes = rows(details.get("causes")); eq(2, causes.size());
        Map<String,Object> cause = causes.get(0);
        eq(4, rows(cause.get("suppressed")).size()); eq(true, cause.get("suppressedTruncated"));
        List<?> stack = (List<?>) cause.get("stack"); eq(12, stack.size()); eq(301, ((String) stack.get(0)).length());
        Exception chain = new Exception("x".repeat(2000));
        for (int i = 0; i < 7; i++) chain = new Exception("parent", chain);
        details = CameraDiagnosticFailure.details(chain, "dequeueOutputBuffer");
        eq(4, rows(details.get("causes")).size()); eq(true, details.get("causeChainTruncated"));
    }

    private static void listChanges() {
        FakeSource source = new FakeSource(); source.after = Arrays.asList("0", "2");
        eq(true, CameraCapabilityProbe.collect(source, "generic", "generic").get("enumerationChanged"));
        source = new FakeSource(); source.ids = Arrays.asList("0", "2"); source.after = Arrays.asList("2", "0");
        eq(false, CameraCapabilityProbe.collect(source, "generic", "generic").get("enumerationChanged"));
        source = new FakeSource(); source.afterError = new IllegalStateException("refresh");
        Map<String,Object> report = CameraCapabilityProbe.collect(source, "generic", "generic");
        check(report.containsKey("enumerationAfterError"), "Lost refresh error");
        eq(1, rows(report.get("cameras")).size());
    }

    private static FakeMetadata samsung() {
        FakeMetadata result = new FakeMetadata(); result.values.put(HIGH_SPEED, SAMSUNG_TABLE);
        result.standard = Collections.singletonList(new int[] {1920,1080,120,120}); return result;
    }
    private static Map<String,Object> collect(FakeMetadata info, String manufacturer, String model) {
        FakeSource source = new FakeSource(); source.metadata.put("0", info);
        return CameraCapabilityProbe.collect(source, manufacturer, model);
    }
    private static Map<String,Object> camera(Map<String,Object> report, String id) {
        for (Map<String,Object> camera : rows(report.get("cameras"))) if (id.equals(camera.get("id"))) return camera;
        throw new AssertionError("Missing camera " + id);
    }
    private static Map<String,Object> named(Map<String,Object> camera, String name) {
        for (Map<String,Object> value : rows(camera.get("manufacturerChecks"))) if (name.equals(value.get("name"))) return value;
        throw new AssertionError("Missing check " + name);
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> obj(Object value) { return (Map<String,Object>)value; }
    @SuppressWarnings("unchecked") private static List<Map<String,Object>> rows(Object value) { return (List<Map<String,Object>>)value; }
    private static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private static void run(String name, Runnable test) { test.run(); passed++; System.out.println("PASS " + name); }

    private static final class FakeSource implements CameraCapabilityProbe.Source {
        List<String> ids = Collections.singletonList("0"), after;
        Exception beforeError, afterError;
        int enumerations;
        final Map<String,FakeMetadata> metadata = new LinkedHashMap<>();
        final Map<String,Exception> readErrors = new LinkedHashMap<>();
        final List<String> reads = new ArrayList<>();
        @Override public List<String> cameraIds() throws Exception {
            boolean first = enumerations++ == 0;
            Exception error = first ? beforeError : afterError;
            if (error != null) throw error;
            return !first && after != null ? after : ids;
        }
        @Override public CameraCapabilityProbe.Metadata read(String id) throws Exception {
            reads.add(id); if (readErrors.containsKey(id)) throw readErrors.get(id);
            return metadata.getOrDefault(id, new FakeMetadata());
        }
    }
    private static final class FakeMetadata implements CameraCapabilityProbe.Metadata {
        List<String> physical = Collections.emptyList();
        List<int[]> standard = Collections.emptyList();
        Exception standardError;
        final Map<CameraCapabilityProbe.KeyGroup,List<String>> groups = new EnumMap<>(CameraCapabilityProbe.KeyGroup.class);
        final Map<CameraCapabilityProbe.KeyGroup,Exception> groupErrors = new EnumMap<>(CameraCapabilityProbe.KeyGroup.class);
        final Map<String,Object> values = new LinkedHashMap<>();
        final Map<String,Exception> namedErrors = new LinkedHashMap<>();
        final List<String> namedReads = new ArrayList<>();
        @Override public List<String> physicalIds() { return physical; }
        @Override public List<String> keys(CameraCapabilityProbe.KeyGroup group) throws Exception {
            if (groupErrors.containsKey(group)) throw groupErrors.get(group);
            return groups.getOrDefault(group, Collections.emptyList());
        }
        @Override public Object value(String name) { return values.get(name); }
        @Override public Object namedValue(String name, CameraCapabilityProbe.ValueKind kind) throws Exception {
            namedReads.add(name); if (namedErrors.containsKey(name)) throw namedErrors.get(name); return values.get(name);
        }
        @Override public List<int[]> standardHighSpeedModes() throws Exception { if (standardError != null) throw standardError; return standard; }
        @Override public Map<String,Object> optics() { return Collections.emptyMap(); }
    }
}
