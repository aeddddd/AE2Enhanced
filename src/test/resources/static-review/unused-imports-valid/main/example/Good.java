package example;

import java.util.ArrayList;
import java.util.List;
import static java.util.Collections.emptyList;

class Good {
    List<String> values = new ArrayList<>();

    Object empty() {
        return emptyList();
    }
}
