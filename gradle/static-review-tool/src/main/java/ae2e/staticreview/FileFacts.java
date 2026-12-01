package ae2e.staticreview;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 单个 Java 文件的索引事实。构建完成后只读。 */
public final class FileFacts {

    public final File file;
    public final String rel;
    public final List<String> imports = new ArrayList<>();
    public final List<Facts.Call> calls = new ArrayList<>();
    public final List<Facts.NewClassFact> newClasses = new ArrayList<>();
    public final List<Facts.VarFact> vars = new ArrayList<>();
    public final List<Facts.ClassFact> classes = new ArrayList<>();
    public final List<Facts.StreamFact> streams = new ArrayList<>();
    public final List<String> memberRefs = new ArrayList<>();
    public int fqnCount;
    public boolean srcMainLiteral;

    public FileFacts(File file, String rel) {
        this.file = file;
        this.rel = rel;
    }
}
