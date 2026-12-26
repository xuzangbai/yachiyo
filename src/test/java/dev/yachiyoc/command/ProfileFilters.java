package dev.yachiyoc.command;

import dev.yachiyoc.config.ModuleProfiles;
import dev.yachiyoc.module.Module;

import java.util.List;
import java.util.Set;

public final class ProfileFilters {
    public static void verify(List<Module> modules) {
        var all = Set.of("aura", "auto_eat");
        assert ProfileCommand.select(modules, false, List.of()).ids().equals(all);
        assert ProfileCommand.select(modules, true, List.of()).keys();
        assert ProfileCommand.select(modules, false, List.of("add:杀戮光环", "auto_eat")).ids().equals(all);
        assert ProfileCommand.select(modules, true, List.of("add:", "Auto", "Eat")).ids().equals(Set.of("auto_eat"));
        var skip = ProfileCommand.select(modules, true, List.of("--no-keys", "exclude：", "AURA"));
        assert skip.ids().equals(Set.of("auto_eat")) && !skip.keys();
        assert ProfileCommand.select(modules, true, List.of("exclude:auto_eat", "--no-keys")).ids().equals(Set.of("aura"));
        for (String input : List.of("add:", "exclude:", "add:typo", "exclude:typo", "aura", "--no-keys")) {
            try {
                ProfileCommand.select(modules, false, List.of(input));
                throw new AssertionError(input);
            } catch (ModuleProfiles.Problem expected) { }
        }
    }
}
