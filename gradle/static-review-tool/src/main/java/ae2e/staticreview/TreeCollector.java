package ae2e.staticreview;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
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
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.Tree;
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
    private static final Set<String> TEST_ANNOTATIONS = Set.of("Test", "ParameterizedTest", "RepeatedTest");
    private static final Set<String> INTERESTING_CALLS = Set.of(
            "packet", "getMethod", "getDeclaredMethod", "getField", "getDeclaredField",
            "format", "block", "item", "simple", "part", "tile", "super");

    private final FileFacts facts;
    private final CompilationUnitTree unit;
    private final SourcePositions positions;
    private final String[] lines;
    private final Deque<Tree> stack = new ArrayDeque<>();
    private final IdentityHashMap<Tree, Facts.ClassFact> classFacts = new IdentityHashMap<>();
    private final IdentityHashMap<Tree, Facts.MethodFact> methodFacts = new IdentityHashMap<>();
    private final IdentityHashMap<Tree, String> guiIds = new IdentityHashMap<>();
    private final Set<Integer> fqnLines = new HashSet<>();

    TreeCollector(FileFacts facts, CompilationUnitTree unit, SourcePositions positions) {
        this.facts = facts;
        this.unit = unit;
        this.positions = positions;
        this.lines = Util.readLines(facts.file).toArray(new String[0]);
    }

    void collect() {
        scan(unit, null);
        facts.fqnCount = fqnLines.size();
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
            facts.imports.add(importTree.getQualifiedIdentifier().toString());
        } else if (node instanceof MemberSelectTree select) {
            handleSelect(select);
        } else if (node instanceof MethodInvocationTree call) {
            handleCall(call);
        } else if (node instanceof MemberReferenceTree reference) {
            facts.memberRefs.add(reference.getName().toString());
        } else if (node instanceof NewClassTree newClass) {
            handleNewClass(newClass, parent);
        } else if (node instanceof MethodTree method) {
            handleMethod(method, parent);
        } else if (node instanceof ClassTree classTree) {
            handleClass(classTree, parent);
        } else if (node instanceof VariableTree variable) {
            handleVariable(variable, parent);
        } else if (node instanceof LiteralTree literal && literal.getValue() instanceof String value) {
            if (value.contains("src/main/java")) {
                facts.srcMainLiteral = true;
            }
        }
    }

    // -- selects ------------------------------------------------------------

    private void handleSelect(MemberSelectTree select) {
        String ident = select.getIdentifier().toString();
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

    private void handleCall(MethodInvocationTree call) {
        String name = invocationName(call);
        String receiver = invocationReceiver(call);
        List<Facts.Arg> args = INTERESTING_CALLS.contains(name) ? buildCallArgs(call, name, receiver) : null;
        Facts.Call fact = new Facts.Call(name, receiver, line(call), args);
        facts.calls.add(fact);
        Facts.MethodFact enclosing = enclosingMethod();
        if (enclosing != null && enclosing.interesting) {
            enclosing.bodyCalls.add(fact);
        }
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
        if (typeText.equals("AssertionError")) {
            Facts.MethodFact enclosing = enclosingMethod();
            if (enclosing != null && enclosing.interesting) {
                enclosing.assertionErrorNew = true;
            }
        }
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
        Facts.ClassFact fact = new Facts.ClassFact(node.getSimpleName().toString(), line(node),
                node.getKind().name(), annotations,
                flags.contains(Modifier.PUBLIC), flags.contains(Modifier.PRIVATE),
                flags.contains(Modifier.PROTECTED), flags.contains(Modifier.ABSTRACT),
                parent instanceof ClassTree);
        fact.tagValues.addAll(tagValues(node.getModifiers()));
        classFacts.put(node, fact);
        facts.classes.add(fact);
    }

    private void handleMethod(MethodTree method, Tree parent) {
        Set<String> annotations = annotations(method.getModifiers());
        Set<Modifier> flags = method.getModifiers().getFlags();
        Facts.ClassFact owner = classFacts.get(parent);
        String name = method.getName().toString();
        boolean interesting = annotations.stream().anyMatch(TEST_ANNOTATIONS::contains)
                || name.equals("getUpdateTag") || name.equals("handleUpdateTag");
        List<String> parameterNames = new ArrayList<>();
        for (VariableTree parameter : method.getParameters()) {
            parameterNames.add(parameter.getName().toString());
        }
        Facts.MethodFact fact = new Facts.MethodFact(name, line(method), annotations,
                flags.contains(Modifier.PUBLIC), flags.contains(Modifier.PRIVATE),
                flags.contains(Modifier.PROTECTED), flags.contains(Modifier.STATIC),
                flags.contains(Modifier.ABSTRACT), method.getBody() != null,
                method.getReturnType() != null, parameterNames,
                owner == null ? "" : owner.simpleName, owner == null ? "CLASS" : owner.kind, interesting);
        fact.tagValues.addAll(tagValues(method.getModifiers()));
        methodFacts.put(method, fact);
        if (owner != null) {
            owner.methods.add(fact);
            owner.methodNames.add(name);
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
        facts.vars.add(new Facts.VarFact(variable.getName().toString(), line(variable),
                annotations(variable.getModifiers()), flags.contains(Modifier.PUBLIC),
                flags.contains(Modifier.PRIVATE), flags.contains(Modifier.PROTECTED),
                flags.contains(Modifier.STATIC), flags.contains(Modifier.ABSTRACT),
                parent instanceof ClassTree, owner == null ? "" : owner.simpleName,
                owner == null ? "CLASS" : owner.kind, initKind, stringValue, intValue,
                selectIdent, selectExprSimple, selectExprIsIdent));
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
