package example;

import java.util.HashMap;
import java.util.Map;

class CacheLimitInvalid {
    private static final int MAX_ENTRIES = 4;
    private final Map<String, String> cache = new HashMap<>();

    void put(String key, String value) {
        cache.put(key, value);
        if (cache.size() > MAX_ENTRIES) {
            cache.clear();
        }
    }
}
