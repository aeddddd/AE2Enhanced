package ae2e.staticreview;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 单次 AST 遍历产出的紧凑事实，不保留 javac 树。 */
public final class Facts {

    private Facts() {
    }

    /** 一次方法调用/方法引用。args 只对规则关心的调用名填充。 */
    public static final class Call {
        public final String name;
        public final String receiver; // 仅当 select 是 x.foo() 且 x 是标识符
        public final int line;
        public final List<Arg> args;

        public Call(String name, String receiver, int line, List<Arg> args) {
            this.name = name;
            this.receiver = receiver;
            this.line = line;
            this.args = args;
        }
    }

    public enum ArgKind { STRING, INT, IDENT, SELECT, NEW, OTHER }

    public static final class Arg {
        public final ArgKind kind;
        public final String text;       // SELECT/NEW/IDENT 的点分文本
        public final String ident;      // SELECT 的最后一段
        public final String exprText;   // SELECT 表达式文本
        public final String exprSimple; // SELECT 表达式最后一段
        public final boolean exprIsIdent;
        public final String stringValue;
        public final Long intValue;
        public final List<SelectFact> selects; // 仅 Registry 声明调用收集

        private Arg(ArgKind kind, String text, String ident, String exprText, String exprSimple,
                    boolean exprIsIdent, String stringValue, Long intValue, List<SelectFact> selects) {
            this.kind = kind;
            this.text = text;
            this.ident = ident;
            this.exprText = exprText;
            this.exprSimple = exprSimple;
            this.exprIsIdent = exprIsIdent;
            this.stringValue = stringValue;
            this.intValue = intValue;
            this.selects = selects;
        }

        public static Arg string(String value) {
            return new Arg(ArgKind.STRING, null, null, null, null, false, value, null, null);
        }

        public static Arg integer(long value) {
            return new Arg(ArgKind.INT, null, null, null, null, false, null, value, null);
        }

        public static Arg ident(String name) {
            return new Arg(ArgKind.IDENT, name, name, null, null, false, null, null, null);
        }

        public static Arg select(String text, String ident, String exprText, String exprSimple,
                                 boolean exprIsIdent, List<SelectFact> selects) {
            return new Arg(ArgKind.SELECT, text, ident, exprText, exprSimple, exprIsIdent, null, null, selects);
        }

        public static Arg newType(String text) {
            return new Arg(ArgKind.NEW, text, Util.lastSegment(text), null, null, false, null, null, null);
        }

        public static Arg other() {
            return new Arg(ArgKind.OTHER, null, null, null, null, false, null, null, null);
        }

        /** 任意参数形态都可以携带子树里的 Registry 选择表达式。 */
        public Arg withSelects(List<SelectFact> values) {
            return new Arg(kind, text, ident, exprText, exprSimple, exprIsIdent, stringValue, intValue, values);
        }
    }

    /** Registry 调用参数里出现的 X.Y（X 为标识符）选择表达式。 */
    public record SelectFact(String exprName, String ident) {
    }

    public static final class NewClassFact {
        public final String typeText;
        public final String simpleName;
        public final int line;
        public final boolean hasBody;
        public final List<String> bodyMethodNames;
        public final boolean superArg;
        public final String enclosingGuiId;
        public final List<Arg> args;

        public NewClassFact(String typeText, String simpleName, int line, boolean hasBody,
                            List<String> bodyMethodNames, boolean superArg, String enclosingGuiId,
                            List<Arg> args) {
            this.typeText = typeText;
            this.simpleName = simpleName;
            this.line = line;
            this.hasBody = hasBody;
            this.bodyMethodNames = bodyMethodNames;
            this.superArg = superArg;
            this.enclosingGuiId = enclosingGuiId;
            this.args = args;
        }
    }

    public enum InitKind { NONE, STRING, INT, IDENT, SELECT, OTHER }

    public static final class VarFact {
        public final String name;
        public final int line;
        public final Set<String> annotations;
        public final boolean isPublic;
        public final boolean isPrivate;
        public final boolean isProtected;
        public final boolean isStatic;
        public final boolean isAbstract;
        public final boolean parentIsClass;
        public final String className;
        public final String classKind;
        public final InitKind initKind;
        public final String stringValue;
        public final Long intValue;
        public final String selectIdent;
        public final String selectExprSimple;
        public final boolean selectExprIsIdent;

        public VarFact(String name, int line, Set<String> annotations, boolean isPublic, boolean isPrivate,
                       boolean isProtected, boolean isStatic, boolean isAbstract, boolean parentIsClass,
                       String className, String classKind, InitKind initKind, String stringValue, Long intValue,
                       String selectIdent, String selectExprSimple, boolean selectExprIsIdent) {
            this.name = name;
            this.line = line;
            this.annotations = annotations;
            this.isPublic = isPublic;
            this.isPrivate = isPrivate;
            this.isProtected = isProtected;
            this.isStatic = isStatic;
            this.isAbstract = isAbstract;
            this.parentIsClass = parentIsClass;
            this.className = className;
            this.classKind = classKind;
            this.initKind = initKind;
            this.stringValue = stringValue;
            this.intValue = intValue;
            this.selectIdent = selectIdent;
            this.selectExprSimple = selectExprSimple;
            this.selectExprIsIdent = selectExprIsIdent;
        }
    }

    public static final class MethodFact {
        public final String name;
        public final int line;
        public final Set<String> annotations;
        public final boolean isPublic;
        public final boolean isPrivate;
        public final boolean isProtected;
        public final boolean isStatic;
        public final boolean isAbstract;
        public final boolean hasBody;
        public final boolean hasReturnType;
        public final List<String> paramNames;
        public final String className;
        public final String classKind;
        public final boolean interesting;
        public final Set<String> tagValues = new LinkedHashSet<>();
        public final List<Call> bodyCalls = new ArrayList<>();
        public boolean assertionErrorNew;

        public MethodFact(String name, int line, Set<String> annotations, boolean isPublic, boolean isPrivate,
                          boolean isProtected, boolean isStatic, boolean isAbstract, boolean hasBody,
                          boolean hasReturnType, List<String> paramNames, String className, String classKind,
                          boolean interesting) {
            this.name = name;
            this.line = line;
            this.annotations = annotations;
            this.isPublic = isPublic;
            this.isPrivate = isPrivate;
            this.isProtected = isProtected;
            this.isStatic = isStatic;
            this.isAbstract = isAbstract;
            this.hasBody = hasBody;
            this.hasReturnType = hasReturnType;
            this.paramNames = paramNames;
            this.className = className;
            this.classKind = classKind;
            this.interesting = interesting;
        }
    }

    public static final class ClassFact {
        public final String simpleName;
        public final int line;
        public final String kind;
        public final Set<String> annotations;
        public final boolean isPublic;
        public final boolean isPrivate;
        public final boolean isProtected;
        public final boolean isAbstract;
        public final boolean nested;
        public final Set<String> tagValues = new LinkedHashSet<>();
        public final List<MethodFact> methods = new ArrayList<>();
        public final Set<String> methodNames = new LinkedHashSet<>();

        public ClassFact(String simpleName, int line, String kind, Set<String> annotations, boolean isPublic,
                         boolean isPrivate, boolean isProtected, boolean isAbstract, boolean nested) {
            this.simpleName = simpleName;
            this.line = line;
            this.kind = kind;
            this.annotations = annotations;
            this.isPublic = isPublic;
            this.isPrivate = isPrivate;
            this.isProtected = isProtected;
            this.isAbstract = isAbstract;
            this.nested = nested;
        }
    }

    public record StreamFact(int line, String which) {
    }
}
