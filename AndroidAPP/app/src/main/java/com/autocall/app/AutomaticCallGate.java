package com.autocall.app;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** Suppresses repeated accessibility events for the same automatic call. */
final class AutomaticCallGate {
    static final long COOLDOWN_MS = 60_000L;
    private final Map<String, Long> calls = new HashMap<>();

    boolean canCall(String phone, long now) {
        Iterator<Map.Entry<String, Long>> iterator = calls.entrySet().iterator();
        while (iterator.hasNext()) {
            long elapsed = now - iterator.next().getValue();
            if (elapsed < 0 || elapsed >= COOLDOWN_MS) {
                iterator.remove();
            }
        }
        return !calls.containsKey(phone);
    }

    void recordCall(String phone, long now) {
        calls.put(phone, now);
    }
}
