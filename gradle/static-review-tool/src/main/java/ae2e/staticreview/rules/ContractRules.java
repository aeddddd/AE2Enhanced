package ae2e.staticreview.rules;

import ae2e.staticreview.Context;
import ae2e.staticreview.Facts;
import ae2e.staticreview.FileFacts;
import ae2e.staticreview.Issue;
import ae2e.staticreview.Result;
import ae2e.staticreview.Rule;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** R22 SlotItemHandler 栈上限 / R23 Tile update tag 对称性。 */
public final class ContractRules {

    private ContractRules() {
    }

    public static List<Rule> rules() {
        return List.of(new SlotHandlerLimits(), new TileUpdateTagSymmetry());
    }

    private static final class SlotHandlerLimits extends Rule {
        SlotHandlerLimits() {
            super("R22", "slot-handler-limit");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int files = 0;
            int slots = 0;
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                boolean found = false;
                for (Facts.NewClassFact newClass : facts.newClasses) {
                    if (!newClass.hasBody || !newClass.typeText.endsWith("SlotItemHandler")) {
                        continue;
                    }
                    found = true;
                    slots++;
                    List<String> methods = newClass.bodyMethodNames;
                    if (methods.contains("getSlotStackLimit") && !methods.contains("getItemStackLimit")) {
                        issues.add(Issue.error("R22-LIMIT", facts.rel + ":" + newClass.line
                                + " SlotItemHandler 覆写 getSlotStackLimit 时必须同时覆写 getItemStackLimit(ItemStack)"));
                    }
                }
                if (found) {
                    files++;
                }
            }
            return Result.of(files + " 个文件、" + slots + " 个 SlotItemHandler 匿名子类", issues);
        }
    }

    private static final class TileUpdateTagSymmetry extends Rule {
        TileUpdateTagSymmetry() {
            super("R23", "tile-update-tag-symmetry");
        }

        @Override
        public Result run(Context context) {
            List<Issue> issues = new ArrayList<>();
            int checked = 0;
            for (FileFacts facts : context.filesUnder(context.srcRoot())) {
                for (Facts.ClassFact cls : facts.classes) {
                    List<Facts.MethodFact> getters = new ArrayList<>();
                    List<Facts.MethodFact> handlers = new ArrayList<>();
                    for (Facts.MethodFact method : cls.methods) {
                        if (method.name.equals("getUpdateTag")) {
                            getters.add(method);
                        } else if (method.name.equals("handleUpdateTag")) {
                            handlers.add(method);
                        }
                    }
                    if (getters.isEmpty() || handlers.isEmpty()) {
                        continue;
                    }
                    checked++;
                    boolean fullTag = false;
                    for (Facts.MethodFact getter : getters) {
                        for (Facts.Call call : getter.bodyCalls) {
                            if ((call.name.equals("writeToNBT") || call.name.equals("writeInternal"))
                                    && (call.receiver == null || call.receiver.equals("this")
                                    || call.receiver.equals("super"))) {
                                fullTag = true;
                            }
                        }
                    }
                    for (Facts.MethodFact handler : handlers) {
                        boolean fullRead = false;
                        boolean interprets = false;
                        Set<String> parameters = new java.util.LinkedHashSet<>(handler.paramNames);
                        for (Facts.Call call : handler.bodyCalls) {
                            if (call.name.equals("readFromNBT")
                                    || (call.name.equals("handleUpdateTag") && "super".equals(call.receiver))) {
                                fullRead = true;
                            }
                            if (call.receiver != null && parameters.contains(call.receiver)
                                    && call.name.startsWith("get")) {
                                interprets = true;
                            }
                        }
                        if (!fullTag && fullRead && !interprets) {
                            issues.add(Issue.error("R23-ASYMMETRY", facts.rel + ":" + handler.line
                                    + " getUpdateTag 只写瘦身字段，但 handleUpdateTag 走完整 read"));
                        }
                    }
                }
            }
            return Result.of(checked + " 个 Tile 同时覆写 get/handleUpdateTag", issues);
        }
    }
}
