package ae2e.staticreview;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 不可变源码索引：一次解析结果，所有规则共享。 */
public final class SourceIndex {

    private final List<FileFacts> files;
    private final Map<String, FileFacts> byPath = new HashMap<>();

    public SourceIndex(List<FileFacts> files) {
        this.files = List.copyOf(files);
        for (FileFacts facts : this.files) {
            byPath.put(facts.file.getAbsolutePath(), facts);
        }
    }

    public List<FileFacts> files() {
        return files;
    }

    public List<FileFacts> under(File dir) {
        List<FileFacts> result = new ArrayList<>();
        for (FileFacts facts : files) {
            if (Util.isUnder(dir, facts.file)) {
                result.add(facts);
            }
        }
        return result;
    }

    public FileFacts byFile(File file) {
        return byPath.get(file.getAbsolutePath());
    }
}
