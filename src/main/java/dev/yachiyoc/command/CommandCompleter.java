package dev.yachiyoc.command;

import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

import java.util.Locale;

/** Supplies local candidates to the vanilla chat suggestor. Null leaves normal chat and /commands alone. */
public final class CommandCompleter {
    private CommandCompleter() { }

    public static Suggestions suggest(CommandManager manager, String prefix, String text, int cursor) {
        boolean himOnly = CommandManager.useDefaultHimPrefix(text, prefix, true);
        if (himOnly) prefix = "--";
        if (!text.startsWith(prefix)) return null;
        if (cursor < prefix.length()) return Suggestions.empty().join();

        // Brigadier applies this range to the original input. Keep aliases, whitespace and the suffix intact.
        String input = text.substring(0, cursor);
        int start = cursor;
        while (start > prefix.length() && !Character.isWhitespace(input.charAt(start - 1))) start--;
        var builder = new SuggestionsBuilder(input, start);
        String preceding = input.substring(prefix.length(), start).strip();
        if (preceding.isEmpty()) {
            if (!himOnly) {
                for (var command : manager.commands()) {
                    offer(builder, command.name());
                    for (String alias : command.aliases()) offer(builder, alias);
                }
            }
            offer(builder, CommandManager.HIM.name());
        } else {
            String[] parts = input.substring(prefix.length()).strip().split("\\s+");
            ClientCommand command = manager.forInput(parts[0]);
            if (command != null && (!himOnly || command == CommandManager.HIM)) {
                int index = parts.length - (start == cursor ? 1 : 2);
                for (String value : manager.suggestionsFor(command.name(), index, parts, builder.getRemaining())) {
                    offer(builder, value);
                }
            }
        }
        return builder.build();
    }

    private static void offer(SuggestionsBuilder builder, String candidate) {
        if (candidate.toLowerCase(Locale.ROOT).startsWith(builder.getRemainingLowerCase())) builder.suggest(candidate);
    }
}
