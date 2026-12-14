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
        public final String method;
        public final int arity;
        public final boolean local;

        public Call(String name, String receiver, int line, List<Arg> args, String method, int arity, boolean local) {
            this.name = name;
            this.receiver = receiver;
            this.line = line;
            this.args = args;
            this.method = method;
            this.arity = arity;
            this.local = local;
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
        public final String typeText;
        public final boolean isFinal;
        public final Long guiSyncValue;
        public final String guiSyncConstant;

        public VarFact(String name, int line, Set<String> annotations, boolean isPublic, boolean isPrivate,
                       boolean isProtected, boolean isStatic, boolean isAbstract, boolean parentIsClass,
                       String className, String classKind, InitKind initKind, String stringValue, Long intValue,
                       String selectIdent, String selectExprSimple, boolean selectExprIsIdent,
                       String typeText, boolean isFinal, Long guiSyncValue, String guiSyncConstant) {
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
            this.typeText = typeText;
            this.isFinal = isFinal;
            this.guiSyncValue = guiSyncValue;
            this.guiSyncConstant = guiSyncConstant;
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
        public final Set<String> tagValues = new LinkedHashSet<>();
        public final List<Call> bodyCalls = new ArrayList<>();
        public final List<AssignmentFact> bodyAssignments = new ArrayList<>();
        public String normalizedBody = "";
        public boolean isSynchronized;
        public boolean assertionErrorNew;
        public boolean varargs;

        public boolean accepts(int arity) {
            return varargs ? arity >= paramNames.size() - 1 : arity == paramNames.size();
        }

        public MethodFact(String name, int line, Set<String> annotations, boolean isPublic, boolean isPrivate,
                          boolean isProtected, boolean isStatic, boolean isAbstract, boolean hasBody,
                          boolean hasReturnType, List<String> paramNames, String className, String classKind) {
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
        public final String superName;
        public final Set<String> tagValues = new LinkedHashSet<>();
        public final List<MethodFact> methods = new ArrayList<>();
        public final Set<String> methodNames = new LinkedHashSet<>();
        public final List<InjectionFact> injections = new ArrayList<>();
        public final Set<String> mixinTargets = new LinkedHashSet<>();
        public Integer mixinPriority;
        public String priorityExpression;
        public boolean mixinRemap = true;

        public ClassFact(String simpleName, int line, String kind, Set<String> annotations, boolean isPublic,
                         boolean isPrivate, boolean isProtected, boolean isAbstract, boolean nested,
                         String superName) {
            this.simpleName = simpleName;
            this.line = line;
            this.kind = kind;
            this.annotations = annotations;
            this.isPublic = isPublic;
            this.isPrivate = isPrivate;
            this.isProtected = isProtected;
            this.isAbstract = isAbstract;
            this.nested = nested;
            this.superName = superName;
        }
    }

    public record StreamFact(int line, String which) {
    }

    /** 注解及其字符串参数（只保留字面量，供语言键与配置键规则使用）。 */
    public record AnnotationFact(String name, int line, List<String> stringValues) {
    }

    /** 赋值目标链，例如 AE2EnhancedConfig.server.foo；自增/自减也记为写点。 */
    public record AssignmentFact(String target, int line, String rhs, List<String> selects, List<Long> ints,
                                 String monitor) {
    }

    /** 标识符/成员引用；owners 是逐层外围类，qualifier 是成员选择的前缀（若存在）。 */
    public record ReferenceFact(String name, List<String> owners, String qualifier, int line) {
    }

    /** catch 块为空的 try；注释不算语句，因此“仅注释”的 catch 也会被记录。 */
    public record EmptyCatchFact(String caughtType, int line) {
    }

    /** 结果被丢弃的 Math.*Exact 调用；arithmeticProtected 表示外层 try 捕获了 ArithmeticException。 */
    public record DiscardedCallFact(String name, String receiver, int line, boolean arithmeticProtected,
                                    String method, String signature) {
    }

    /** 结果被使用的 Math.*Exact 调用，用于识别“先全量预检、再统一变更”的两段式预检。 */
    public record ExactUseFact(String signature, String method, int line) {
    }

    /** if 中的 size 上限守卫：collection.size() 与常量比较，记录守卫体是否淘汰或提前退出。 */
    public record SizeGuardFact(String collection, String constant, int line, int endLine,
                                boolean hasRemoval, boolean hasExit, String method, String className) {
    }

    /** 断言调用的归一化参数文本。 */
    public record AssertionFact(String name, int line, List<String> args) {
    }

    /** 直接写文件的目标字面量（FileOutputStream/FileWriter 等构造参数）。 */
    public record WritePathFact(String value, int line) {
    }

    /** @Inject/@Redirect/@WrapOperation 注解：handler 是 Java 方法名，targets 是 method= 的值。 */
    public record InjectionFact(String annotation, String handler, int line, List<String> targets,
                                List<AtFact> points, int require, boolean remap) {
        public boolean unshifted(String kind, String target) {
            return points.size() == 1 && kind.equals(points.getFirst().value())
                    && target.equals(points.getFirst().target()) && points.getFirst().shift().equals("NONE");
        }
    }

    public record AtFact(String value, String target, String shift, String opcode, String ordinal) {}

    /** 条件与：左侧点分链与右侧表达式文本（AST 派生，不含注释）。 */
    public record AndFact(String left, String right, int line) {
    }

    /** 源码里的 config.* 字符串字面量。 */
    public record LiteralFact(String value, int line) {
    }

    /** 单条 import；保留行号供规则报错定位。 */
    public record ImportFact(String qualified, boolean staticImport, int line) {
    }

    /** Type::new 构造引用；与 new 表达式一样算构造点。 */
    public record ConstructorRefFact(String typeText, int line) {
    }
}
