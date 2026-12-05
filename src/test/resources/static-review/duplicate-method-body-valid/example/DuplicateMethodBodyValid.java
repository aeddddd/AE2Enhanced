package example;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

class DuplicateMethodBodyValid {
    private static <T> List<T> copyOfList(List<T> source) {
        return Collections.unmodifiableList(new ArrayList<T>(source));
    }

    private static int sum(int[] values) {
        int total = 0;
        for (int value : values) {
            total += value;
        }
        return total;
    }

    private static int product(int[] values) {
        int total = 1;
        for (int value : values) {
            total *= value;
        }
        return total;
    }
}
