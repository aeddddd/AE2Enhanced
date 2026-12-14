package ae2e.staticreview;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;

import javax.lang.model.element.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 单遍 AST 遍历：把规则需要的结构压缩成 FileFacts。
 * 不再保留 javac 树，规则阶段只读索引。
 */
final class TreeCollector extends TreeScanner<Void, Void> {

    static final String PKG_PREFIX = Util.PKG_PREFIX;
    private static final Set<String> REGISTRY_OWNERS = Set.of("BlockRegistry", "ItemRegistry", "PartRegistry");
    private static final Set<String> INTERESTING_CALLS = Set.of(
            "packet", "put", "getMethod", "getDeclaredMethod", "getField", "getDeclaredField",
            "format", "block", "item", "simple", "part", "tile", "super",
            "stripFixed", "max", "scaleOutputsByCount");
    private static final Set<String> EXACT_CALLS = Set.of(
            "addExact", "subtractExact", "multiplyExact", "incrementExact", "decrementExact",
            "negateExact", "toIntExact");
    private static final Set<String> ASSERTION_CALLS = Set.of(
            "assertTrue", "assertFalse", "assertEquals", "assertNotEquals", "assertSame", "assertNotSame",
            "assertNull", "assertNotNull", "fail");
    private static final Set<String> REMOVAL_CALLS = Set.of(
            "remove", "removeIf", "clear", "poll", "pollFirst", "pollLast", "evict", "purge", "trim");
    private static final Set<String> WRITE_SINKS = Set.of(
            "FileOutputStream", "FileWriter", "PrintWriter", "PrintStream");
    private static final Set<String> FILE_WRITE_CALLS = Set.of(
            "write", "newOutputStream", "createFile", "createDirectories");
    private static final Set<String> INJECTION_ANNOTATIONS = Set.of(
            "Inject", "Redirect", "WrapOperation");

    private final FileFacts facts;
    private final CompilationUnitTree unit;
    private final SourcePositions positions;
    private final String[] lines;
    private final String rawText;
    private final Deque<Tree> stack = new ArrayDeque<>();
    private final IdentityHashMap<Tree, Facts.ClassFact> classFacts = new IdentityHashMap<>();
    private final IdentityHashMap<Tree, Facts.MethodFact> methodFacts = new IdentityHashMap<>();
    private final IdentityHashMap<Tree, String> guiIds = new IdentityHashMap<>();
    private final Set<Integer> fqnLines = new HashSet<>();

    TreeCollector(FileFacts facts, CompilationUnitTree unit, SourcePositions positions) {
        this.facts = facts;
        this.unit = unit;
        this.positions = positions;
        this.rawText = Util.readText(facts.file);
        this.lines = rawText.lines().toArray(String[]::new);
    }

    void collect() {
        if (unit.getPackageName() != null) {
            facts.packageName = unit.getPackageName().toString();
        }
        scan(unit, null);
        facts.fqnCount = fqnLines.size();
    }

    @Override
    public Void visitImport(ImportTree node, Void unused) {
        // 导入名不是使用点；import 本身已由 onNode 记录。
        return null;
    }

    @Override
    public Void scan(Tree tree, Void unused) {
        if (tree == null) {
            return null;
        }
        Tree parent = stack.peek();
        onNode(tree, parent);
        stack.push(tree);
        try {
            return super.scan(tree, unused);
        } finally {
            stack.pop();
        }
    }

    private void onNode(Tree node, Tree parent) {
        if (node instanceof ImportTree importTree) {
            String qualified = importTree.getQualifiedIdentifier().toString();
            facts.imports.add(qualified);
            facts.importFacts.add(new Facts.ImportFact(qualified, importTree.isStatic(), line(importTree)));
        } else if (node instanceof AnnotationTree annotation) {
            handleAnnotation(annotation);
        } else if (node instanceof AssignmentTree assignment) {
            handleAssignment(assignment);
        } else if (node instanceof CompoundAssignmentTree compound) {
            handleWrite(compound.getVariable());
        } else if (node instanceof BinaryTree binary && binary.getKind() == Tree.Kind.CONDITIONAL_AND) {
            handleAnd(binary);
        } else if (node instanceof UnaryTree unary) {
            if (unary.getKind() == Tree.Kind.PREFIX_INCREMENT || unary.getKind() == Tree.Kind.PREFIX_DECREMENT
                    || unary.getKind() == Tree.Kind.POSTFIX_INCREMENT
                    || unary.getKind() == Tree.Kind.POSTFIX_DECREMENT) {
                handleWrite(unary.getExpression());
            }
        } else if (node instanceof TryTree tryTree) {
            handleTry(tryTree);
        } else if (node instanceof IfTree ifTree) {
            handleIf(ifTree);
        } else if (node instanceof IdentifierTree identifier) {
            String name = identifier.getName().toString();
            facts.usedIdentifiers.add(name);
            recordReference(identifier, parent, name, null);
        } else if (node instanceof MemberSelectTree select) {
            handleSelect(select);
            String qualifier = select.getExpression() instanceof IdentifierTree expression
                    ? expression.getName().toString() : null;
            recordReference(select, parent, select.getIdentifier().toString(), qualifier);
        } else if (node instanceof MethodInvocationTree call) {
            handleCall(call, parent);
        } else if (node instanceof MemberReferenceTree reference) {
            String referenceName = reference.getName().toString();
            facts.memberRefs.add(referenceName);
            if (referenceName.equals("new") || referenceName.equals("<init>")) {
                String type = chainText(reference.getQualifierExpression());
                if (type != null) {
                    facts.constructorRefs.add(new Facts.ConstructorRefFact(type, line(reference)));
                }
            }
        } else if (node instanceof NewClassTree newClass) {
            handleNewClass(newClass, parent);
        } else if (node instanceof MethodTree method) {
            handleMethod(method, parent);
        } else if (node instanceof ClassTree classTree) {
            handleClass(classTree, parent);
        } else if (node instanceof VariableTree variable) {
            handleVariable(variable, parent);
        } else if (node instanceof LiteralTree literal && literal.getValue() instanceof String value) {
            facts.stringLiterals.add(value);
            if (value.replace('\\', '/').contains("src/main/java")) {
                facts.sourcePathLines.add(line(literal));
            }
            if (value.startsWith("config.")) {
                facts.configLiterals.add(new Facts.LiteralFact(value, line(literal)));
            }
        }
    }

    private void handleAnnotation(AnnotationTree annotation) {
        String name = Util.lastSegment(annotation.getAnnotationType().toString());
        List<String> values = new ArrayList<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitLiteral(LiteralTree node, Void unused) {
                if (node.getValue() instanceof String value) {
                    values.add(value);
                }
                return null;
            }
        }.scan(annotation, null);
        facts.annotations.add(new Facts.AnnotationFact(name, line(annotation), values));
    }

    private void handleAssignment(AssignmentTree assignment) {
        ExpressionTree target = assignment.getVariable();
        String text = chainText(target);
        if (text == null) {
            return;
        }
        ExpressionTree value = assignment.getExpression();
        List<String> selects = new ArrayList<>();
        List<Long> ints = new ArrayList<>();
        collectExpressionFacts(value, selects, ints);
        String rhs = normalize(value.toString());
        Facts.AssignmentFact fact = new Facts.AssignmentFact(text, line(target), rhs, selects, ints,
                monitor());
        facts.assignments.add(fact);
        Facts.MethodFact enclosing = enclosingMethod();
        if (enclosing != null) {
            enclosing.bodyAssignments.add(fact);
        }
    }

    /** 自增/自减与复合赋值只记录写点，没有右值。 */
    private void handleWrite(ExpressionTree target) {
        String text = chainText(target);
        if (text != null) {
            Facts.AssignmentFact fact = new Facts.AssignmentFact(text, line(target), "", List.of(), List.of(),
                    monitor());
            facts.assignments.add(fact);
            Facts.MethodFact enclosing = enclosingMethod();
            if (enclosing != null) {
                enclosing.bodyAssignments.add(fact);
            }
        }
    }

    private void recordReference(Tree tree, Tree parent, String name, String qualifier) {
        if (parent instanceof MethodInvocationTree call && call.getMethodSelect() == tree) return;
        var reference = new Facts.ReferenceFact(name, enclosingClassNames(), qualifier, line(tree));
        if (isWriteTarget(tree, parent)) {
            facts.writes.add(reference);
            if (parent instanceof AssignmentTree) return;
        }
        facts.references.add(reference);
    }

    private void handleTry(TryTree tryTree) {
        for (CatchTree catchTree : tryTree.getCatches()) {
            if (catchTree.getBlock().getStatements().isEmpty()) {
                facts.emptyCatches.add(new Facts.EmptyCatchFact(
                        normalize(catchTree.getParameter().getType().toString()), line(catchTree)));
            }
        }
    }

    /** 只识别 {@code collection.size() >= CONST} 及其反向写法。 */
    private void handleIf(IfTree ifTree) {
        ExpressionTree condition = unwrap(ifTree.getCondition());
        if (!(condition instanceof BinaryTree binary)) {
            return;
        }
        Tree.Kind kind = binary.getKind();
        if (kind != Tree.Kind.GREATER_THAN && kind != Tree.Kind.GREATER_THAN_EQUAL
                && kind != Tree.Kind.LESS_THAN && kind != Tree.Kind.LESS_THAN_EQUAL) {
            return;
        }
        SizeComparison comparison = sizeComparison(binary.getLeftOperand(), binary.getRightOperand(), kind);
        if (comparison != null) {
            Facts.MethodFact method = enclosingMethod();
            facts.sizeGuards.add(new Facts.SizeGuardFact(comparison.collection, comparison.constant,
                    line(ifTree), endLine(ifTree), containsRemoval(ifTree.getThenStatement()),
                    containsExit(ifTree.getThenStatement()), methodName(),
                    method == null ? "" : method.className));
        }
    }

    private record SizeComparison(String collection, String constant) {
    }

    private static SizeComparison sizeComparison(ExpressionTree left, ExpressionTree right, Tree.Kind kind) {
        ExpressionTree sizeSide = left;
        ExpressionTree constantSide = right;
        if (kind == Tree.Kind.LESS_THAN || kind == Tree.Kind.LESS_THAN_EQUAL) {
            sizeSide = right;
            constantSide = left;
        }
        String collection = sizeReceiver(unwrap(sizeSide));
        if (collection == null || !(unwrap(constantSide) instanceof IdentifierTree constant)) {
            return null;
        }
        return new SizeComparison(collection, constant.getName().toString());
    }

    private static String sizeReceiver(ExpressionTree expression) {
        if (expression instanceof MethodInvocationTree call && invocationName(call).equals("size")) {
            return invocationReceiver(call);
        }
        return null;
    }

    private static boolean containsRemoval(Tree tree) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
                if (REMOVAL_CALLS.contains(invocationName(node))) {
                    found[0] = true;
                }
                return super.visitMethodInvocation(node, unused);
            }
        }.scan(tree, null);
        return found[0];
    }

    private static boolean containsExit(Tree tree) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitReturn(ReturnTree node, Void unused) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitThrow(ThrowTree node, Void unused) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitContinue(ContinueTree node, Void unused) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitBreak(BreakTree node, Void unused) {
                found[0] = true;
                return null;
            }
        }.scan(tree, null);
        return found[0];
    }

    private static ExpressionTree unwrap(ExpressionTree expression) {
        ExpressionTree node = expression;
        while (node instanceof ParenthesizedTree parenthesized) {
            node = parenthesized.getExpression();
        }
        return node;
    }

    private static boolean isWriteTarget(Tree node, Tree parent) {
        if (parent instanceof AssignmentTree assignment) {
            return assignment.getVariable() == node;
        }
        if (parent instanceof CompoundAssignmentTree compound) {
            return compound.getVariable() == node;
        }
        if (parent instanceof UnaryTree unary) {
            return unary.getExpression() == node
                    && (unary.getKind() == Tree.Kind.PREFIX_INCREMENT
                    || unary.getKind() == Tree.Kind.PREFIX_DECREMENT
                    || unary.getKind() == Tree.Kind.POSTFIX_INCREMENT
                    || unary.getKind() == Tree.Kind.POSTFIX_DECREMENT);
        }
        return false;
    }

    private List<String> enclosingClassNames() {
        List<String> names = new ArrayList<>();
        for (Tree tree : stack) {
            if (tree instanceof ClassTree classTree) {
                Facts.ClassFact fact = classFacts.get(classTree);
                if (fact != null) {
                    names.add(fact.simpleName);
                }
            }
        }
        return names;
    }

    /** 最近的 synchronized 监视器；同步方法退化为 this / 类名，未同步返回 null。 */
    private String monitor() {
        for (Tree tree : stack) {
            if (tree instanceof SynchronizedTree synchronizedTree) {
                return normalize(synchronizedTree.getExpression().toString());
            }
        }
        Facts.MethodFact method = enclosingMethod();
        if (method != null && method.isSynchronized) {
            return method.isStatic ? "class:" + method.className : "this";
        }
        return null;
    }

    private String methodName() {
        Facts.MethodFact method = enclosingMethod();
        return method == null ? "" : method.name;
    }

    private void handleAnd(BinaryTree binary) {
        String left = chainText(binary.getLeftOperand());
        if (left != null) {
            facts.andFacts.add(new Facts.AndFact(left, normalize(binary.getRightOperand().toString()),
                    line(binary)));
        }
    }

    private static void collectExpressionFacts(ExpressionTree expression, List<String> selects,
                                               List<Long> ints) {
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                String chain = chainText(node);
                if (chain != null) {
                    selects.add(chain);
                }
                return super.visitMemberSelect(node, unused);
            }

            @Override
            public Void visitLiteral(LiteralTree node, Void unused) {
                if (node.getValue() instanceof Integer integer) {
                    ints.add(integer.longValue());
                }
                return null;
            }
        }.scan(expression, null);
    }

    private static String normalize(String text) {
        return text.replaceAll("\\s+", "");
    }

    // -- selects ------------------------------------------------------------

    private void handleSelect(MemberSelectTree select) {
        String ident = select.getIdentifier().toString();
        facts.memberSelectNames.add(ident);
        ExpressionTree expression = select.getExpression();
        if ((ident.equals("out") || ident.equals("err"))
                && expression instanceof IdentifierTree identifier
                && identifier.getName().contentEquals("System")) {
            facts.streams.add(new Facts.StreamFact(line(select), ident));
        }
        String chain = chainText(select);
        if (chain != null && chain.startsWith(PKG_PREFIX)) {
            int line = line(select);
            if (line > 0 && line <= lines.length) {
                String text = lines[line - 1].trim();
                if (!text.startsWith("import ") && !text.startsWith("package ")) {
                    fqnLines.add(line);
                }
            }
        }
    }

    private static String chainText(ExpressionTree expression) {
        if (expression instanceof IdentifierTree identifier) {
            return identifier.getName().toString();
        }
        if (expression instanceof MemberSelectTree select) {
            String base = chainText(select.getExpression());
            return base == null ? null : base + "." + select.getIdentifier();
        }
        return null;
    }

    // -- calls --------------------------------------------------------------

    private void handleCall(MethodInvocationTree call, Tree parent) {
        String name = invocationName(call);
        String receiver = invocationReceiver(call);
        List<Facts.Arg> args = INTERESTING_CALLS.contains(name) ? buildCallArgs(call, name, receiver) : null;
        boolean local = call.getMethodSelect() instanceof IdentifierTree || "this".equals(receiver);
        Facts.Call fact = new Facts.Call(name, receiver, line(call), args, methodName(), call.getArguments().size(), local);
        facts.calls.add(fact);
        if ((name.equals("getField") || name.equals("getDeclaredField")) && !args.isEmpty()
                && args.getFirst().kind == Facts.ArgKind.STRING) {
            String owner = null;
            if (call.getMethodSelect() instanceof MemberSelectTree method
                    && unwrap(method.getExpression()) instanceof MemberSelectTree type
                    && type.getIdentifier().contentEquals("class")) {
                owner = Util.lastSegment(type.getExpression().toString());
            }
            facts.reflectedFields.add(new Facts.ReferenceFact(args.getFirst().stringValue, enclosingClassNames(), owner, line(call)));
        }
        recordFileApiWrite(call, receiver, name);
        if (EXACT_CALLS.contains(name) && "Math".equals(receiver)) {
            String signature = normalize(call.toString());
            if (parent instanceof ExpressionStatementTree) {
                facts.discardedCalls.add(new Facts.DiscardedCallFact(name, receiver, line(call),
                        arithmeticProtected(), methodName(), signature));
            } else {
                facts.exactUses.add(new Facts.ExactUseFact(signature, methodName(), line(call)));
            }
        }
        if (ASSERTION_CALLS.contains(name) && parent instanceof ExpressionStatementTree) {
            List<String> texts = new ArrayList<>();
            for (ExpressionTree argument : call.getArguments()) {
                texts.add(normalize(argument.toString()));
            }
            facts.assertions.add(new Facts.AssertionFact(name, line(call), texts));
        }
        Facts.MethodFact enclosing = enclosingMethod();
        if (enclosing != null) {
            enclosing.bodyCalls.add(fact);
        }
    }

    private boolean arithmeticProtected() {
        for (Tree tree : stack) {
            if (!(tree instanceof TryTree tryTree)) {
                continue;
            }
            for (CatchTree catchTree : tryTree.getCatches()) {
                String type = normalize(catchTree.getParameter().getType().toString());
                if (type.equals("ArithmeticException") || type.endsWith(".ArithmeticException")
                        || type.equals("RuntimeException") || type.endsWith(".RuntimeException")
                        || type.equals("Exception") || type.endsWith(".Exception")
                        || type.equals("Throwable") || type.endsWith(".Throwable")) {
                    return true;
                }
            }
        }
        return false;
    }

    static String invocationName(MethodInvocationTree call) {
        ExpressionTree select = call.getMethodSelect();
        if (select instanceof IdentifierTree identifier) {
            return identifier.getName().toString();
        }
        if (select instanceof MemberSelectTree memberSelect) {
            return memberSelect.getIdentifier().toString();
        }
        return "";
    }

    static String invocationReceiver(MethodInvocationTree call) {
        if (call.getMethodSelect() instanceof MemberSelectTree select
                && select.getExpression() instanceof IdentifierTree identifier) {
            return identifier.getName().toString();
        }
        return null;
    }

    private List<Facts.Arg> buildCallArgs(MethodInvocationTree call, String name, String receiver) {
        if (name.equals("format") && !"I18n".equals(receiver)) {
            return null;
        }
        boolean registry = name.equals("block") || name.equals("item") || name.equals("simple") || name.equals("part");
        List<? extends ExpressionTree> arguments = call.getArguments();
        List<Facts.Arg> result = new ArrayList<>(arguments.size());
        for (ExpressionTree argument : arguments) {
            Facts.Arg arg = argFor(argument, null);
            if (registry) {
                arg = arg.withSelects(registrySelects(argument));
            }
            result.add(arg);
        }
        return result;
    }

    private List<Facts.Arg> buildArguments(List<? extends ExpressionTree> arguments) {
        List<Facts.Arg> result = new ArrayList<>(arguments.size());
        for (ExpressionTree argument : arguments) {
            result.add(argFor(argument, null));
        }
        return result;
    }

    private static Facts.Arg argFor(ExpressionTree expression, List<Facts.SelectFact> selects) {
        if (expression instanceof LiteralTree literal) {
            Object value = literal.getValue();
            if (value instanceof String string) {
                return Facts.Arg.string(string);
            }
            if (value instanceof Integer integer) {
                return Facts.Arg.integer(integer);
            }
            return Facts.Arg.other();
        }
        if (expression instanceof IdentifierTree identifier) {
            return Facts.Arg.ident(identifier.getName().toString());
        }
        if (expression instanceof MemberSelectTree select) {
            String text = chainText(select);
            String exprText = chainText(select.getExpression());
            String ident = select.getIdentifier().toString();
            boolean exprIsIdent = select.getExpression() instanceof IdentifierTree;
            String exprSimple = exprText == null ? "" : Util.lastSegment(exprText);
            return Facts.Arg.select(text, ident, exprText, exprSimple, exprIsIdent, selects);
        }
        if (expression instanceof NewClassTree newClass) {
            return Facts.Arg.newType(newClass.getIdentifier().toString());
        }
        return Facts.Arg.other();
    }

    private static List<Facts.SelectFact> registrySelects(Tree tree) {
        List<Facts.SelectFact> selects = new ArrayList<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                if (node.getExpression() instanceof IdentifierTree identifier
                        && REGISTRY_OWNERS.contains(identifier.getName().toString())) {
                    selects.add(new Facts.SelectFact(identifier.getName().toString(),
                            node.getIdentifier().toString()));
                }
                return super.visitMemberSelect(node, unused);
            }
        }.scan(tree, null);
        return selects;
    }

    // -- new class ----------------------------------------------------------

    private void handleNewClass(NewClassTree node, Tree parent) {
        String typeText = node.getIdentifier().toString();
        boolean hasBody = node.getClassBody() != null;
        List<String> bodyMethods = null;
        if (hasBody) {
            bodyMethods = new ArrayList<>();
            for (Tree member : node.getClassBody().getMembers()) {
                if (member instanceof MethodTree method) {
                    bodyMethods.add(method.getName().toString());
                }
            }
        }
        boolean superArg = parent instanceof MethodInvocationTree call && "super".equals(invocationName(call));
        List<Facts.Arg> args = typeText.equals("TextComponentTranslation")
                ? buildArguments(node.getArguments()) : null;
        facts.newClasses.add(new Facts.NewClassFact(typeText, Util.lastSegment(typeText), line(node),
                hasBody, bodyMethods, superArg, enclosingGuiId(), args));
        if (WRITE_SINKS.contains(Util.lastSegment(typeText))) {
            String literal = writeLiteral(node.getArguments());
            if (literal != null) {
                facts.writePaths.add(new Facts.WritePathFact(literal, line(node)));
            }
        }
        if (parent instanceof ThrowTree && Util.lastSegment(typeText).equals("AssertionError")) {
            Facts.MethodFact enclosing = enclosingMethod();
            if (enclosing != null) {
                enclosing.assertionErrorNew = true;
            }
        }
    }

    private void recordFileApiWrite(MethodInvocationTree call, String receiver, String name) {
        if (!"Files".equals(receiver) || !FILE_WRITE_CALLS.contains(name) || call.getArguments().isEmpty()) {
            return;
        }
        ExpressionTree target = call.getArguments().get(0);
        if (!(target instanceof MethodInvocationTree pathCall)) {
            return;
        }
        String pathReceiver = invocationReceiver(pathCall);
        String pathName = invocationName(pathCall);
        if (!("Paths".equals(pathReceiver) || "Path".equals(pathReceiver))
                || !(pathName.equals("get") || pathName.equals("of")) || pathCall.getArguments().isEmpty()) {
            return;
        }
        ExpressionTree argument = pathCall.getArguments().get(0);
        if (argument instanceof LiteralTree literal && literal.getValue() instanceof String value) {
            facts.writePaths.add(new Facts.WritePathFact(value, line(call)));
        }
    }

    private String writeLiteral(List<? extends ExpressionTree> arguments) {
        for (ExpressionTree argument : arguments) {
            if (argument instanceof LiteralTree literal && literal.getValue() instanceof String value) {
                return value;
            }
            if (argument instanceof NewClassTree file && Util.lastSegment(file.getIdentifier().toString())
                    .equals("File")) {
                List<? extends ExpressionTree> fileArguments = file.getArguments();
                if (!fileArguments.isEmpty() && fileArguments.get(0) instanceof LiteralTree literal
                        && literal.getValue() instanceof String value) {
                    return value;
                }
            }
        }
        return null;
    }

    private String enclosingGuiId() {
        for (Tree tree : stack) {
            if (tree instanceof IfTree ifTree) {
                String id = guiId(ifTree);
                if (id != null) {
                    return id;
                }
            }
        }
        return null;
    }

    private String guiId(IfTree ifTree) {
        if (guiIds.containsKey(ifTree)) {
            return guiIds.get(ifTree);
        }
        String id = guiConditionId(ifTree.getCondition());
        guiIds.put(ifTree, id);
        return id;
    }

    static String guiConditionId(Tree condition) {
        Tree node = condition;
        while (node instanceof ParenthesizedTree parenthesized) {
            node = parenthesized.getExpression();
        }
        if (node instanceof BinaryTree binary) {
            if (binary.getKind() == Tree.Kind.EQUAL_TO) {
                String left = guiIdentifier(binary.getLeftOperand());
                if (left != null) {
                    return left;
                }
                String right = guiIdentifier(binary.getRightOperand());
                if (right != null) {
                    return right;
                }
            }
            String left = guiConditionId(binary.getLeftOperand());
            return left != null ? left : guiConditionId(binary.getRightOperand());
        }
        return null;
    }

    private static String guiIdentifier(Tree node) {
        if (node instanceof IdentifierTree identifier && identifier.getName().toString().startsWith("GUI_")) {
            return identifier.getName().toString();
        }
        return null;
    }

    // -- members ------------------------------------------------------------

    private void handleClass(ClassTree node, Tree parent) {
        Set<String> annotations = annotations(node.getModifiers());
        Set<Modifier> flags = node.getModifiers().getFlags();
        String extendsText = node.getExtendsClause() == null ? ""
                : node.getExtendsClause().toString();
        int generic = extendsText.indexOf('<');
        if (generic >= 0) {
            extendsText = extendsText.substring(0, generic);
        }
        String superName = extendsText.isEmpty() ? "" : Util.lastSegment(extendsText);
        Facts.ClassFact fact = new Facts.ClassFact(node.getSimpleName().toString(), line(node),
                node.getKind().name(), annotations,
                flags.contains(Modifier.PUBLIC), flags.contains(Modifier.PRIVATE),
                flags.contains(Modifier.PROTECTED), flags.contains(Modifier.ABSTRACT),
                parent instanceof ClassTree, superName);
        fact.tagValues.addAll(tagValues(node.getModifiers()));
        for (AnnotationTree annotation : node.getModifiers().getAnnotations()) {
            if (Util.lastSegment(annotation.getAnnotationType().toString()).equals("Mixin")) {
                fact.mixinPriority = 1000;
                for (ExpressionTree argument : annotation.getArguments()) {
                    if (argument instanceof AssignmentTree assignment) {
                        ExpressionTree value = assignment.getExpression();
                        switch (assignment.getVariable().toString()) {
                            case "priority" -> {
                                fact.priorityExpression = value.toString();
                                fact.mixinPriority = integerConstant(value);
                            }
                            case "value", "targets" -> mixinTargets(value, fact.mixinTargets);
                            case "remap" -> fact.mixinRemap = !value.toString().equals("false");
                        }
                    } else {
                        mixinTargets(argument, fact.mixinTargets);
                    }
                }
            }
        }
        classFacts.put(node, fact);
        facts.classes.add(fact);
    }

    private void handleMethod(MethodTree method, Tree parent) {
        Set<String> annotations = annotations(method.getModifiers());
        Set<Modifier> flags = method.getModifiers().getFlags();
        Facts.ClassFact owner = classFacts.get(parent);
        String name = method.getName().toString();
        List<String> parameterNames = new ArrayList<>();
        for (VariableTree parameter : method.getParameters()) {
            parameterNames.add(parameter.getName().toString());
        }
        Facts.MethodFact fact = new Facts.MethodFact(name, line(method), annotations,
                flags.contains(Modifier.PUBLIC), flags.contains(Modifier.PRIVATE),
                flags.contains(Modifier.PROTECTED), flags.contains(Modifier.STATIC),
                flags.contains(Modifier.ABSTRACT), method.getBody() != null,
                method.getReturnType() != null, parameterNames,
                owner == null ? "" : owner.simpleName, owner == null ? "CLASS" : owner.kind);
        fact.tagValues.addAll(tagValues(method.getModifiers()));
        fact.isSynchronized = flags.contains(Modifier.SYNCHRONIZED);
        fact.varargs = !method.getParameters().isEmpty() && method.getParameters().getLast().toString().contains("...");
        if (method.getBody() != null) {
            fact.normalizedBody = normalizeBody(method.getBody());
        }
        methodFacts.put(method, fact);
        if (owner != null) {
            owner.methods.add(fact);
            owner.methodNames.add(name);
        }
        for (AnnotationTree annotation : method.getModifiers().getAnnotations()) {
            String annotationName = Util.lastSegment(annotation.getAnnotationType().toString());
            if (owner != null && INJECTION_ANNOTATIONS.contains(annotationName)) {
                owner.injections.add(injectionFact(annotation, annotationName, name, owner.mixinRemap));
            }
        }
    }

    private Facts.InjectionFact injectionFact(AnnotationTree annotation, String annotationName, String handler, boolean remap) {
        List<String> targets = new ArrayList<>();
        List<Facts.AtFact> points = new ArrayList<>();
        int require = -1;
        for (ExpressionTree argument : annotation.getArguments()) {
            if (!(argument instanceof AssignmentTree assignment)) {
                continue;
            }
            String member = assignment.getVariable().toString();
            ExpressionTree value = assignment.getExpression();
            if (member.equals("method")) {
                collectStrings(value, targets);
            } else if (member.equals("at")) {
                collectPoints(value, points);
            } else if (member.equals("remap")) {
                remap = !value.toString().equals("false");
            } else if (member.equals("require") && value instanceof LiteralTree literal
                    && literal.getValue() instanceof Integer integer) {
                require = integer;
            }
        }
        return new Facts.InjectionFact(annotationName, handler, line(annotation), targets,
                points, require, remap);
    }

    private void mixinTargets(ExpressionTree expression, Set<String> targets) {
        if (expression instanceof NewArrayTree array) {
            for (var item : array.getInitializers()) mixinTargets(item, targets);
        } else if (expression instanceof LiteralTree literal && literal.getValue() instanceof String name) {
            targets.add(name.replace('.', '/'));
        } else if (expression instanceof MemberSelectTree select && select.getIdentifier().contentEquals("class")) {
            String name = select.getExpression().toString();
            if (!name.contains(".")) {
                String suffix = "." + name;
                name = facts.imports.stream().filter(i -> i.endsWith(suffix)).findFirst()
                        .orElse(facts.packageName.isEmpty() ? name : facts.packageName + suffix);
            }
            targets.add(name.replace('.', '/'));
        }
    }

    private static Integer integerConstant(ExpressionTree expression) {
        if (expression instanceof LiteralTree literal && literal.getValue() instanceof Integer value) return value;
        if (expression instanceof ParenthesizedTree nested) return integerConstant(nested.getExpression());
        if (expression instanceof UnaryTree unary) {
            Integer value = integerConstant(unary.getExpression());
            if (value == null) return null;
            return switch (unary.getKind()) {
                case UNARY_PLUS -> value;
                case UNARY_MINUS -> -value;
                case BITWISE_COMPLEMENT -> ~value;
                default -> null;
            };
        }
        if (!(expression instanceof BinaryTree binary)) return null;
        Integer a = integerConstant(binary.getLeftOperand());
        Integer b = integerConstant(binary.getRightOperand());
        if (a == null || b == null) return null;
        return switch (binary.getKind()) {
            case PLUS -> a + b;
            case MINUS -> a - b;
            case MULTIPLY -> a * b;
            case DIVIDE -> b == 0 ? null : a / b;
            case REMAINDER -> b == 0 ? null : a % b;
            case LEFT_SHIFT -> a << b;
            case RIGHT_SHIFT -> a >> b;
            case UNSIGNED_RIGHT_SHIFT -> a >>> b;
            case AND -> a & b;
            case OR -> a | b;
            case XOR -> a ^ b;
            default -> null;
        };
    }

    private static void collectPoints(ExpressionTree expression, List<Facts.AtFact> points) {
        if (expression instanceof NewArrayTree array) {
            for (var item : array.getInitializers()) collectPoints(item, points);
        } else if (expression instanceof AnnotationTree annotation) {
            String value = "", target = "", shift = "NONE", opcode = "", ordinal = "";
            for (ExpressionTree argument : annotation.getArguments()) {
                String key = "value";
                if (argument instanceof AssignmentTree assignment) {
                    key = assignment.getVariable().toString();
                    argument = assignment.getExpression();
                }
                String text = argument instanceof LiteralTree literal ? String.valueOf(literal.getValue()) : argument.toString();
                switch (key) {
                    case "value" -> value = text;
                    case "target" -> target = text;
                    case "shift" -> shift = Util.lastSegment(text);
                    case "opcode" -> opcode = Util.lastSegment(text);
                    case "ordinal" -> ordinal = text;
                }
            }
            points.add(new Facts.AtFact(value, target, shift, opcode, ordinal));
        }
    }

    private static void collectStrings(ExpressionTree expression, List<String> out) {
        if (expression instanceof LiteralTree literal && literal.getValue() instanceof String text) {
            out.add(text);
        } else if (expression instanceof NewArrayTree array) {
            for (ExpressionTree initializer : array.getInitializers()) {
                collectStrings(initializer, out);
            }
        }
    }

    private void handleVariable(VariableTree variable, Tree parent) {
        Facts.ClassFact owner = classFacts.get(parent);
        Set<Modifier> flags = variable.getModifiers().getFlags();
        Facts.InitKind initKind = Facts.InitKind.NONE;
        String stringValue = null;
        Long intValue = null;
        String selectIdent = null;
        String selectExprSimple = null;
        boolean selectExprIsIdent = false;
        ExpressionTree initializer = variable.getInitializer();
        if (initializer instanceof LiteralTree literal) {
            if (literal.getValue() instanceof String value) {
                initKind = Facts.InitKind.STRING;
                stringValue = value;
            } else if (literal.getValue() instanceof Integer value) {
                initKind = Facts.InitKind.INT;
                intValue = value.longValue();
            } else {
                initKind = Facts.InitKind.OTHER;
            }
        } else if (initializer instanceof IdentifierTree identifier) {
            initKind = Facts.InitKind.IDENT;
            stringValue = identifier.getName().toString();
        } else if (initializer instanceof MemberSelectTree select) {
            initKind = Facts.InitKind.SELECT;
            selectIdent = select.getIdentifier().toString();
            selectExprIsIdent = select.getExpression() instanceof IdentifierTree;
            String exprText = chainText(select.getExpression());
            selectExprSimple = exprText == null ? "" : Util.lastSegment(exprText);
        } else if (initializer != null) {
            initKind = Facts.InitKind.OTHER;
        }
        GuiSyncRef guiSync = guiSyncRef(variable.getModifiers());
        facts.vars.add(new Facts.VarFact(variable.getName().toString(), line(variable),
                annotations(variable.getModifiers()), flags.contains(Modifier.PUBLIC),
                flags.contains(Modifier.PRIVATE), flags.contains(Modifier.PROTECTED),
                flags.contains(Modifier.STATIC), flags.contains(Modifier.ABSTRACT),
                parent instanceof ClassTree, owner == null ? "" : owner.simpleName,
                owner == null ? "CLASS" : owner.kind, initKind, stringValue, intValue,
                selectIdent, selectExprSimple, selectExprIsIdent,
                variable.getType() == null ? "" : variable.getType().toString(),
                flags.contains(Modifier.FINAL), guiSync.value(), guiSync.constant()));
    }

    private record GuiSyncRef(Long value, String constant) {
    }

    private static GuiSyncRef guiSyncRef(ModifiersTree modifiers) {
        for (AnnotationTree annotation : modifiers.getAnnotations()) {
            if (!Util.lastSegment(annotation.getAnnotationType().toString()).equals("GuiSync")) {
                continue;
            }
            for (ExpressionTree argument : annotation.getArguments()) {
                ExpressionTree value = argument instanceof AssignmentTree assignment
                        ? assignment.getExpression() : argument;
                if (value instanceof LiteralTree literal && literal.getValue() instanceof Integer integer) {
                    return new GuiSyncRef(integer.longValue(), null);
                }
                if (value instanceof IdentifierTree identifier) {
                    return new GuiSyncRef(null, identifier.getName().toString());
                }
            }
        }
        return new GuiSyncRef(null, null);
    }

    private String normalizeBody(Tree body) {
        long start = positions.getStartPosition(unit, body);
        long end = positions.getEndPosition(unit, body);
        if (start < 0 || end < 0 || end > rawText.length()) {
            return "";
        }
        String text = rawText.substring((int) start, (int) end);
        text = stripComments(text);
        return text.replaceAll("\\s+", "");
    }

    /** 去掉注释但保留字符串/字符字面量里的 // 与 /*，避免把不同字面量归一成同一方法体。 */
    private static String stripComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean lineComment = false;
        boolean blockComment = false;
        boolean string = false;
        boolean character = false;
        boolean escape = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : '\0';
            if (lineComment) {
                if (c == '\n') {
                    lineComment = false;
                    out.append(c);
                }
                continue;
            }
            if (blockComment) {
                if (c == '*' && next == '/') {
                    blockComment = false;
                    i++;
                }
                continue;
            }
            if (string || character) {
                out.append(c);
                if (escape) {
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (string && c == '"') {
                    string = false;
                } else if (character && c == '\'') {
                    character = false;
                }
                continue;
            }
            if (c == '/' && next == '/') {
                lineComment = true;
                i++;
            } else if (c == '/' && next == '*') {
                blockComment = true;
                i++;
            } else {
                if (c == '"') {
                    string = true;
                } else if (c == '\'') {
                    character = true;
                }
                out.append(c);
            }
        }
        return out.toString();
    }

    private Facts.MethodFact enclosingMethod() {
        for (Tree tree : stack) {
            if (tree instanceof MethodTree method) {
                return methodFacts.get(method);
            }
        }
        return null;
    }

    // -- helpers ------------------------------------------------------------

    private int line(Tree tree) {
        long position = positions.getStartPosition(unit, tree);
        if (position < 0) {
            return 0;
        }
        return (int) unit.getLineMap().getLineNumber(position);
    }

    private int endLine(Tree tree) {
        long position = positions.getEndPosition(unit, tree);
        if (position < 0) {
            return 0;
        }
        return (int) unit.getLineMap().getLineNumber(position);
    }

    static Set<String> annotations(ModifiersTree modifiers) {
        Set<String> result = new LinkedHashSet<>();
        for (AnnotationTree annotation : modifiers.getAnnotations()) {
            result.add(Util.lastSegment(annotation.getAnnotationType().toString()));
        }
        return result;
    }

    static Set<String> tagValues(ModifiersTree modifiers) {
        Set<String> result = new LinkedHashSet<>();
        for (AnnotationTree annotation : modifiers.getAnnotations()) {
            if (!Util.lastSegment(annotation.getAnnotationType().toString()).equals("Tag")) {
                continue;
            }
            for (ExpressionTree argument : annotation.getArguments()) {
                if (argument instanceof LiteralTree literal && literal.getValue() instanceof String value) {
                    result.add(value);
                }
            }
        }
        return result;
    }
}
