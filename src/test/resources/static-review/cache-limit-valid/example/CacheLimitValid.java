package example;

import java.util.HashMap;
import java.util.Map;

class CacheLimitValid {
    private static final int MAX_ENTRIES = 4;
    private final Map<String, String> cache = new HashMap<>();

    void put(String key, String value) {
        if (cache.size() >= MAX_ENTRIES) {
            evict();
        }
        cache.put(key, value);
    }

    private void evict() {
        cache.clear();
    }
}
