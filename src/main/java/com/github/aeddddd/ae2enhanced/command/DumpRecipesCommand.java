package com.github.aeddddd.ae2enhanced.command;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.chamber.ChamberRecipeIndex;
import com.github.aeddddd.ae2enhanced.chamber.RecipeCatalog;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;

import java.util.*;
import java.util.stream.Stream;

/** 在服务端按当前配方目录输出可复制的带引号 ID；不依赖 CraftTweaker。 */
final class DumpRecipesCommand implements CommandAdapter {
    private static final List<String> GROUPS = Arrays.asList("all", "blackhole", "ritual", "chamber");

    @Override
    public String name() { return "dumprecipes"; }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
        String group = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "all";
        if (args.length > 2 || !GROUPS.contains(group)) {
            sender.sendMessage(CommandSupport.msg(TextFormatting.RED, "chat.ae2enhanced.command.recipes_usage"));
            return;
        }
        int count = 0;
        if (group.equals("all") || group.equals("blackhole")) {
            count += dump("BlackHole", RecipeCatalog.blackHoleRecipes().stream().map(r -> r.getId()));
        }
        if (group.equals("all") || group.equals("ritual")) {
            count += dump("SingularityRitual", RecipeCatalog.singularityRecipes().stream().map(r -> r.getId()));
        }
        if (group.equals("all") || group.equals("chamber")) {
            count += dump("SingularityChamber", ChamberRecipeIndex.allRecipes().stream().map(r -> r.getId()));
        }
        sender.sendMessage(CommandSupport.msg(TextFormatting.GREEN, "chat.ae2enhanced.command.recipes_done", count));
    }

    private static int dump(String group, Stream<String> ids) {
        String[] sorted = ids.sorted().toArray(String[]::new);
        AE2Enhanced.LOGGER.info("[AE2E] {}: {} recipe IDs", group, sorted.length);
        for (String id : sorted) {
            AE2Enhanced.LOGGER.info("[AE2E] {} \"{}\"", group, id.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\r", "\\r").replace("\n", "\\n"));
        }
        return sorted.length;
    }

    @Override
    public List<String> tabComplete(MinecraftServer server, ICommandSender sender, String[] args, BlockPos pos) {
        return args.length == 2 ? CommandSupport.matching(args, GROUPS) : Collections.emptyList();
    }
}
