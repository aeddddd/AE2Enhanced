package com.github.aeddddd.ae2enhanced.command;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.chamber.ChamberRecipe;
import com.github.aeddddd.ae2enhanced.chamber.RecipeCatalog;
import com.github.aeddddd.ae2enhanced.crafting.BlackHoleRecipe;
import com.github.aeddddd.ae2enhanced.crafting.SingularityRecipe;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.command.ICommandSender;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextComponentTranslation;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DumpRecipesCommandTest {
    @BeforeAll
    static void boot() { AE2TestBootstrap.boot(); }

    @Test
    void permissionUsageAndCompletionsGoThroughTheCommandRouter() {
        CommandAE2Enhanced command = new CommandAE2Enhanced();
        ICommandSender sender = mock(ICommandSender.class);
        String[] args = {"dumprecipes", "c"};
        assertTrue(command.getTabCompletions(null, sender, args, null).isEmpty());
        command.execute(null, sender, args);
        verify(sender).sendMessage(argThat(text -> ((TextComponentTranslation) text).getKey()
                .equals("chat.ae2enhanced.command.no_permission")));
        when(sender.canUseCommand(eq(2), anyString())).thenReturn(true);
        assertEquals(Collections.singletonList("chamber"), command.getTabCompletions(null, sender, args, null));
        command.execute(null, sender, args);
        verify(sender).sendMessage(argThat(text -> ((TextComponentTranslation) text).getKey()
                .equals("chat.ae2enhanced.command.recipes_usage")));
    }

    @Test
    void currentIdsAreSortedQuotedAndGroupedAfterScriptChanges() {
        ICommandSender sender = mock(ICommandSender.class);
        when(sender.canUseCommand(eq(2), anyString())).thenReturn(true);
        List<String> lines = new ArrayList<>();
        Logger logger = (Logger) AE2Enhanced.LOGGER;
        AbstractAppender capture = new AbstractAppender("captureRecipeIds", null, null, false, Property.EMPTY_ARRAY) {
            @Override public void append(LogEvent event) { lines.add(event.getMessage().getFormattedMessage()); }
        };
        capture.start();
        logger.addAppender(capture);
        try {
            for (String id : Arrays.asList("issue44_z", "issue44_a", "issue44_removed")) {
                RecipeCatalog.addScripted(new BlackHoleRecipe(id, Collections.singletonMap("minecraft:apple:0", 1),
                        new ItemStack(Items.STICK)));
            }
            RecipeCatalog.removeScriptedBlackHole("issue44_removed");
            RecipeCatalog.addScripted(new SingularityRecipe("issue44_ritual", Collections.emptyList()));
            RecipeCatalog.addScripted(ChamberRecipe.builder("issue44_chamber").input(new ItemStack(Items.APPLE), 1)
                    .output(new ItemStack(Items.STICK)).time(1).build());
            CommandAE2Enhanced command = new CommandAE2Enhanced();
            command.execute(null, sender, new String[]{"dumprecipes"});
            assertTrue(lines.contains("[AE2E] BlackHole \"issue44_a\""), lines.toString());
            assertTrue(lines.indexOf("[AE2E] BlackHole \"issue44_a\"") < lines.indexOf("[AE2E] BlackHole \"issue44_z\""));
            assertTrue(lines.contains("[AE2E] SingularityRitual \"issue44_ritual\""));
            assertTrue(lines.contains("[AE2E] SingularityChamber \"issue44_chamber\""));
            assertTrue(lines.contains("[AE2E] SingularityChamber \"blackhole:issue44_a\""));
            assertFalse(lines.stream().anyMatch(s -> s.contains("issue44_removed")));
            lines.clear();
            command.execute(null, sender, new String[]{"dumprecipes", "ritual"});
            assertTrue(lines.contains("[AE2E] SingularityRitual \"issue44_ritual\""));
            assertFalse(lines.stream().anyMatch(s -> s.contains("BlackHole") || s.contains("SingularityChamber")));
        } finally {
            logger.removeAppender(capture);
            capture.stop();
            RecipeCatalog.removeScriptedBlackHole("issue44_a");
            RecipeCatalog.removeScriptedBlackHole("issue44_z");
            RecipeCatalog.removeScriptedSingularity("issue44_ritual");
            RecipeCatalog.finalizeRecipes();
            RecipeCatalog.removeScriptedChamber("issue44_chamber");
        }
    }
}
