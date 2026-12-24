package com.adityavarma.phonecam_link;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bounded error evidence, including exceptions whose message is empty. */
public final class CameraDiagnosticFailure {
    private CameraDiagnosticFailure() {}

    public static String summary(Throwable failure) {
        String message = failure.getMessage();
        return failure.getClass().getName() +
                (message == null || message.trim().isEmpty() ? "" : ": " + limit(message, 1500));
    }

    public static Map<String, Object> details(Throwable failure, String operation) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("operation", operation);
        result.put("summary", summary(failure));
        List<Map<String, Object>> causes = new ArrayList<>();
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = failure;
        while (current != null && causes.size() < 4 && visited.add(current)) {
            Map<String, Object> cause = describe(current);
            Throwable[] suppressed = current.getSuppressed();
            List<Map<String, Object>> cleanup = new ArrayList<>();
            for (int i = 0; i < Math.min(suppressed.length, 4); i++) cleanup.add(describe(suppressed[i]));
            cause.put("suppressed", cleanup);
            cause.put("suppressedTruncated", suppressed.length > 4);
            causes.add(cause);
            current = current.getCause();
        }
        result.put("causes", causes);
        result.put("causeChainTruncated", current != null);
        return result;
    }

    private static Map<String, Object> describe(Throwable failure) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", failure.getClass().getName());
        result.put("message", failure.getMessage() == null ? null : limit(failure.getMessage(), 1500));
        List<String> stack = new ArrayList<>();
        for (StackTraceElement frame : failure.getStackTrace()) {
            if (stack.size() == 12) break;
            stack.add(limit(frame.toString(), 300));
        }
        result.put("stack", stack);
        return result;
    }

    static String limit(String value, int maximum) {
        return value.length() <= maximum ? value : value.substring(0, maximum) + "…";
    }
}
