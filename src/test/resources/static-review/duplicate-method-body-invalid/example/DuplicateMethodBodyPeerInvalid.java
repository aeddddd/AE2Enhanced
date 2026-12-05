package example;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

class DuplicateMethodBodyPeerInvalid {
    private static <T> List<T> copyOfList(List<T> source) {
        List<T> copy = new ArrayList<T>(source.size());
        for (T element : source) {
            copy.add(Objects.requireNonNull(element));
        }
        return Collections.unmodifiableList(copy);
    }
}
