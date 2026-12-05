package ae2e.staticreview;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 单个 Java 文件的索引事实。构建完成后只读。 */
public final class FileFacts {

    public final File file;
    public final String rel;
    public String packageName = "";
    public final List<String> imports = new ArrayList<>();
    public final List<Facts.ImportFact> importFacts = new ArrayList<>();
    public final Set<String> usedIdentifiers = new LinkedHashSet<>();
    public final Set<String> memberSelectNames = new LinkedHashSet<>();
    public final Set<String> readIdentifiers = new LinkedHashSet<>();
    public final Set<String> readMembers = new LinkedHashSet<>();
    public final List<Facts.ReferenceFact> references = new ArrayList<>();
    public final List<String> stringLiterals = new ArrayList<>();
    public final List<Facts.EmptyCatchFact> emptyCatches = new ArrayList<>();
    public final List<Facts.DiscardedCallFact> discardedCalls = new ArrayList<>();
    public final List<Facts.ExactUseFact> exactUses = new ArrayList<>();
    public final List<Facts.SizeGuardFact> sizeGuards = new ArrayList<>();
    public final List<Facts.AssertionFact> assertions = new ArrayList<>();
    public final List<Facts.WritePathFact> writePaths = new ArrayList<>();
    public final List<Facts.AnnotationFact> annotations = new ArrayList<>();
    public final List<Facts.AssignmentFact> assignments = new ArrayList<>();
    public final List<Facts.LiteralFact> configLiterals = new ArrayList<>();
    public final List<Facts.ConstructorRefFact> constructorRefs = new ArrayList<>();
    public final List<Facts.Call> calls = new ArrayList<>();
    public final List<Facts.InjectionFact> injections = new ArrayList<>();
    public final List<Facts.AndFact> andFacts = new ArrayList<>();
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
