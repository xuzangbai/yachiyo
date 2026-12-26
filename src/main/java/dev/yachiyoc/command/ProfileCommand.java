package dev.yachiyoc.command;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.config.ModuleProfiles;
import dev.yachiyoc.module.Module;
import dev.yachiyoc.ui.moon.ProfileScreen;
import net.minecraft.text.Text;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static dev.yachiyoc.config.ModuleProfiles.message;

final class ProfileCommand {
    private static final String NO_KEYS = "--no-keys";
    private static final List<String> ACTIONS = List.of("save", "load", "list");
    record Selection(Set<String> ids, boolean keys) {}

    static void execute(CommandContext ctx) {
        String action = ctx.arg(0).toLowerCase(Locale.ROOT);
        boolean load = action.equals("load");
        var profiles = YachiyoC.profiles();
        try {
            if (action.equals("list") && ctx.args().length == 1) {
                var files = profiles.files();
                ctx.reply(files.isEmpty() ? message("no_files") : message("list", String.join(", ", files)));
                return;
            }
            if (!action.isEmpty() && !load && !action.equals("save")) {
                ctx.error(Text.translatable("command.yachiyoc.config.usage", YachiyoC.prefix()));
                return;
            }
            if (ctx.arg(1).isEmpty()) {
                // Chat closes at the end of the send event, so open on the following client task.
                ctx.client().send(() -> ctx.client().setScreen(new ProfileScreen(null, load)));
                return;
            }
            String name = ModuleProfiles.name(ctx.arg(1));
            var selection = select(YachiyoC.modules().all(), load, List.of(ctx.args()).subList(2, ctx.args().length));
            int count = load ? profiles.load(name, selection.ids, selection.keys) : profiles.save(name, selection.ids);
            ctx.reply(message(load ? selection.keys ? "loaded" : "kept_keys" : "saved", name, count));
        } catch (IOException | RuntimeException e) {
            ctx.error(ModuleProfiles.error(e));
        }
    }

    // Reject an empty / misspelled filter before touching either file, particularly for exclusions.
    static Selection select(List<Module> modules, boolean load, List<String> arguments) {
        boolean keys = true;
        String filter = "";
        var names = new ArrayList<String>();
        for (String arg : arguments) {
            String word = arg.replace('：', ':').toLowerCase(Locale.ROOT);
            if (load && word.equals(NO_KEYS)) {
                keys = false;
                continue;
            }
            if (filter.isEmpty()) {
                if (!word.startsWith("add:") && !word.startsWith("exclude:")) throw new ModuleProfiles.Problem("filter");
                int end = word.indexOf(':');
                filter = word.substring(0, end);
                word = word.substring(end + 1);
                if (word.isEmpty()) continue;
            }
            names.add(word);
        }
        if (!filter.isEmpty() && names.isEmpty()) throw new ModuleProfiles.Problem("filter");
        var selected = new LinkedHashSet<String>();
        if (!filter.equals("add")) modules.forEach(m -> selected.add(m.id()));
        for (int i = 0; i < names.size();) {
            // Prefer the longest localized name, including multi-word English labels.
            Module match = null;
            int length = 0;
            for (Module module : modules) {
                if (module.id().equals(names.get(i)) && length == 0) {
                    match = module;
                    length = 1;
                }
                String[] label = module.name().getString().toLowerCase(Locale.ROOT).split("\\s+");
                if (label.length > length && i + label.length <= names.size()
                        && names.subList(i, i + label.length).equals(List.of(label))) {
                    match = module;
                    length = label.length;
                }
            }
            if (match == null) throw new ModuleProfiles.Problem("unknown_module", names.get(i));
            if (filter.equals("add")) selected.add(match.id());
            else selected.remove(match.id());
            i += length;
        }
        return new Selection(selected, keys);
    }

    static List<String> suggestions(int index, String[] parts, String current) {
        if (index == 0) return ACTIONS;
        if (parts.length < 2) return List.of();
        boolean load = parts[1].equalsIgnoreCase("load");
        if (!load && !parts[1].equalsIgnoreCase("save")) return List.of();
        if (index == 1) {
            try { return YachiyoC.profiles().files(); }
            catch (IOException e) { return List.of(); }
        }
        boolean filter = false, keep = false;
        for (int i = 3; i < index + 1; i++) {
            String word = parts[i].toLowerCase(Locale.ROOT).replace('：', ':');
            filter |= word.startsWith("add:") || word.startsWith("exclude:");
            keep |= word.equals(NO_KEYS);
        }
        var result = new ArrayList<String>();
        String prefix = current.replace('：', ':').toLowerCase(Locale.ROOT);
        if (filter || prefix.startsWith("add:") || prefix.startsWith("exclude:")) {
            String lead = filter ? "" : current.substring(0, prefix.indexOf(':') + 1);
            for (Module module : YachiyoC.modules().all()) {
                result.add(lead + module.id());
                String label = module.name().getString();
                if (!prefix.isEmpty() && !label.equalsIgnoreCase(module.id())
                        && label.codePoints().anyMatch(c -> c > 127)) result.add(lead + label);
            }
        } else {
            result.add("add:");
            result.add("exclude:");
        }
        if (load && !keep) result.add(NO_KEYS);
        return result;
    }

    private ProfileCommand() {}
}
