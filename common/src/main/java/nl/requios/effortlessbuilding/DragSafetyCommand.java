package nl.requios.effortlessbuilding;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import nl.requios.effortlessbuilding.utilities.DragSafety;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/**
 * {@code /effortlessbuilding dragsafety dump|explain <block>}: makes every drag-safety verdict visible.
 */
public final class DragSafetyCommand {

    private DragSafetyCommand() {
    }

    /**
     * Registers the command.
     *
     * @param dispatcher the server command dispatcher
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal(Constants.MOD_ID)
                .then(Commands.literal("dragsafety")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("dump").executes(DragSafetyCommand::dump))
                        .then(Commands.literal("explain")
                                .then(Commands.argument("block", ResourceLocationArgument.id())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggestResource(
                                                BuiltInRegistries.BLOCK.keySet(), builder))
                                        .executes(DragSafetyCommand::explain)))));
    }

    private static int dump(CommandContext<CommandSourceStack> context) {
        List<String> table = DragSafety.buildTable();
        String hash = DragSafety.hash(table);
        long unsafe = table.stream().filter(line -> line.contains(";UNSAFE;")).count();
        Path file;
        try {
            file = writeTable(context.getSource().getServer().getServerDirectory(), table);
        } catch (IOException e) {
            context.getSource().sendFailure(Component.literal("Could not write the drag safety table: " + e.getMessage()));
            return 0;
        }
        context.getSource().sendSuccess(() -> Component.literal(String.format(
                "Drag safety: %d blocks, %d unsafe, sha256 %s, written to %s",
                table.size(), unsafe, hash, file.toAbsolutePath())), false);
        return table.size();
    }

    /**
     * Writes the table to {@code <serverDirectory>/effortlessbuilding/dragsafety-<hash8>.csv}.
     *
     * @param serverDirectory the server's root directory
     * @param table           lines from {@link DragSafety#buildTable()}
     * @return the written file
     * @throws IOException if the file cannot be written
     */
    public static Path writeTable(Path serverDirectory, List<String> table) throws IOException {
        String hash = DragSafety.hash(table);
        Path file = serverDirectory.resolve(Constants.MOD_ID).resolve("dragsafety-" + hash.substring(0, 8) + ".csv");
        Files.createDirectories(file.getParent());
        Files.write(file, table, StandardCharsets.UTF_8);
        return file;
    }

    private static int explain(CommandContext<CommandSourceStack> context) {
        ResourceLocation id = ResourceLocationArgument.getId(context, "block");
        if (!BuiltInRegistries.BLOCK.containsKey(id)) {
            context.getSource().sendFailure(Component.literal("Unknown block " + id));
            return 0;
        }
        Block block = BuiltInRegistries.BLOCK.get(id);
        DragSafety.Verdict verdict = DragSafety.classify(block);
        String signals = verdict.signals().isEmpty() ? "none"
                : verdict.signals().stream().map(Enum::name).sorted().collect(Collectors.joining(", "));
        context.getSource().sendSuccess(() -> Component.literal(
                id + ": " + (verdict.safe() ? "SAFE" : "UNSAFE") + " (signals: " + signals + ")"), false);
        return verdict.safe() ? 1 : 0;
    }
}
