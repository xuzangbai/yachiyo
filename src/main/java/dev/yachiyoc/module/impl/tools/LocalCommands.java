package dev.yachiyoc.module.impl.tools;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.network.ClientCommandSource;
import net.minecraft.command.CommandRegistryAccess;
import net.minecraft.command.argument.*;
import net.minecraft.command.permission.LeveledPermissionPredicate;
import net.minecraft.entity.SpawnReason;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.command.CommandManager;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import java.util.List;

/** Commands execute against the same local actor and block journal used by mouse interactions. */
final class LocalCommands {
    final CommandDispatcher<ClientCommandSource> dispatcher = new CommandDispatcher<>();
    private final FakeAdmin.Session s;
    private final CommandRegistryAccess registries;
    private Vec3d commandOrigin;
    private static final SimpleCommandExceptionType OUTSIDE = new SimpleCommandExceptionType(Text.translatable("message.yachiyoc.fake_admin.outside"));

    LocalCommands(FakeAdmin.Session session) {
        s = session;
        registries = CommandRegistryAccess.of(s.world.getRegistryManager(), s.world.getEnabledFeatures());
        var mode = lit("gamemode");
        for (GameMode gameMode : GameMode.values()) {
            var name = lit(gameMode.getId()).executes(c -> mode(gameMode));
            for (String target : targets()) name.then(lit(target).executes(c -> mode(gameMode)));
            mode.then(name);
        }
        dispatcher.register(mode);
        var give = lit("give");
        var clear = lit("clear").executes(c -> clear());
        var tp = lit("teleport").then(destination());
        var playerDestination = arg("player", StringArgumentType.word())
                .suggests((c,b) -> net.minecraft.command.CommandSource.suggestMatching(
                        s.world.getPlayers().stream().map(p -> p.getGameProfile().name()).distinct(), b))
                .executes(c -> {
                    String name = StringArgumentType.getString(c,"player");
                    for (var player : s.world.getPlayers()) {
                        if (player != s.actor && player.getGameProfile().name().equalsIgnoreCase(name)) {
                            check(player.getBlockPos());
                            s.actor.refreshPositionAfterTeleport(player.getEntityPos());
                            return 1;
                        }
                    }
                    throw new SimpleCommandExceptionType(Text.translatable("argument.entity.notfound.player")).create();
                });
        tp.then(playerDestination);
        for (String target : targets()) {
            give.then(lit(target).then(arg("item", ItemStackArgumentType.itemStack(registries))
                    .executes(c -> give(c, 1)).then(arg("count", IntegerArgumentType.integer(1, 6400))
                            .executes(c -> give(c, IntegerArgumentType.getInteger(c, "count"))))));
            clear.then(lit(target).executes(c -> clear()));
            tp.then(lit(target).then(destination()).then(playerDestination));
        }
        dispatcher.register(give);
        dispatcher.register(clear);
        var teleport = dispatcher.register(tp);
        dispatcher.register(lit("tp").redirect(teleport));
        dispatcher.register(lit("setblock").then(arg("pos", BlockPosArgumentType.blockPos()).then(
                arg("block", BlockStateArgumentType.blockState(registries)).executes(c -> setBlock(c, false))
                        .then(lit("replace").executes(c -> setBlock(c, false)))
                        .then(lit("keep").executes(c -> setBlock(c, true))))));
        var fillBlock = arg("block", BlockStateArgumentType.blockState(registries)).executes(c -> fill(c, "replace"));
        for (String option : List.of("replace", "keep", "outline", "hollow")) fillBlock.then(lit(option).executes(c -> fill(c, option)));
        dispatcher.register(lit("fill").then(arg("from", BlockPosArgumentType.blockPos()).then(
                arg("to", BlockPosArgumentType.blockPos()).then(fillBlock))));
        var destination = arg("destination",BlockPosArgumentType.blockPos()).executes(c -> cloneBlocks(c,false));
        destination.then(lit("masked").executes(c -> cloneBlocks(c,true)));
        destination.then(lit("replace").executes(c -> cloneBlocks(c,false)));
        dispatcher.register(lit("clone").then(arg("from",BlockPosArgumentType.blockPos())
                .then(arg("to",BlockPosArgumentType.blockPos()).then(destination))));
        dispatcher.register(lit("summon").then(arg("entity", IdentifierArgumentType.identifier())
                .suggests((c, b) -> net.minecraft.command.CommandSource.suggestIdentifiers(Registries.ENTITY_TYPE.getIds(), b))
                .executes(c -> summon(c, s.actor.getEntityPos()))
                .then(arg("pos", Vec3ArgumentType.vec3()).executes(c -> summon(c, position(c, "pos"))))));
        dispatcher.register(lit("say").then(arg("message", StringArgumentType.greedyString()).executes(c -> {
            s.say(Text.translatable("chat.type.announcement", s.actor.getName(), StringArgumentType.getString(c, "message"))); return 1;
        })));
        dispatcher.register(lit("help").executes(c -> {
            s.say(Text.literal(String.join(", ", dispatcher.getRoot().getChildren().stream().map(n -> "/" + n.getName()).sorted().toList())));
            return 1;
        }));
        registerPlayerCommands();
        registerEnvironment();
    }

    private static LiteralArgumentBuilder<ClientCommandSource> lit(String value) {
        return LiteralArgumentBuilder.literal(value);
    }
    private static <T> RequiredArgumentBuilder<ClientCommandSource,T> arg(String name, ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }
    private List<String> targets() { return List.of("@s", "@p", "@a", s.body.getGameProfile().name()); }
    private int mode(GameMode mode) {
        s.changeMode(mode);
        s.say(Text.translatable("commands.gamemode.success.self", mode.getSimpleTranslatableName()));
        return 1;
    }
    private int clear() { s.actor.getInventory().clear(); return 1; }
    private int give(CommandContext<ClientCommandSource> c, int count) throws CommandSyntaxException {
        var item = ItemStackArgumentType.getItemStackArgument(c, "item");
        ItemStack one = item.createStack(1, false);
        for (int left = count; left > 0;) {
            int n = Math.min(left, one.getMaxCount());
            var stack = one.copyWithCount(n);
            s.actor.getInventory().insertStack(stack);
            if (!stack.isEmpty()) s.manager.drop(stack);
            left -= n;
        }
        s.say(Text.translatable("commands.give.success.single", count, one.toHoverableText(), s.actor.getName()));
        return count;
    }

    private Vec3d position(CommandContext<ClientCommandSource> c, String key) {
        var source = CommandManager.createSource(LeveledPermissionPredicate.OWNERS).withEntity(s.actor)
                .withPosition(commandOrigin == null ? s.actor.getEntityPos() : commandOrigin).withRotation(s.actor.getRotationClient());
        return c.getArgument(key, PosArgument.class).getPos(source);
    }
    private RequiredArgumentBuilder<ClientCommandSource, PosArgument> destination() {
        return arg("destination", Vec3ArgumentType.vec3()).executes(c -> {
            Vec3d dest = position(c, "destination");
            check(BlockPos.ofFloored(dest));
            s.actor.refreshPositionAfterTeleport(dest);
            s.actor.setVelocity(Vec3d.ZERO);
            return 1;
        });
    }
    private void check(BlockPos pos) throws CommandSyntaxException {
        if (!s.loaded(pos)) throw OUTSIDE.create();
    }
    private int setBlock(CommandContext<ClientCommandSource> c, boolean keep) throws CommandSyntaxException {
        BlockPos pos = BlockPos.ofFloored(position(c, "pos"));
        check(pos);
        if (keep && !s.world.isAir(pos)) return 0;
        return write(pos, c.getArgument("block", BlockStateArgument.class));
    }
    private int write(BlockPos pos, BlockStateArgument argument) {
        int changed = write(pos, argument.getBlockState());
        var nbt = ((dev.yachiyoc.mixin.LocalBlockArgumentAccess)argument).yachiyoc$nbt();
        if (nbt != null && s.world.getBlockEntity(pos) instanceof net.minecraft.block.entity.BlockEntity entity) {
            s.changes.remember(pos);
            var data = entity.createNbt(s.world.getRegistryManager()).copyFrom(nbt);
            entity.read(net.minecraft.storage.NbtReadView.create(net.minecraft.util.ErrorReporter.EMPTY, s.world.getRegistryManager(), data));
            entity.markDirty();
            s.changed(pos);
            return 1;
        }
        return changed;
    }
    private int write(BlockPos pos, BlockState block) {
        return s.world.setBlockState(pos, block, Block.NOTIFY_ALL) ? 1 : 0;
    }
    private int fill(CommandContext<ClientCommandSource> c, String mode) throws CommandSyntaxException {
        BlockPos from = BlockPos.ofFloored(position(c, "from")), to = BlockPos.ofFloored(position(c, "to"));
        BlockPos low = BlockPos.min(from, to), high = BlockPos.max(from, to);
        check(low); check(high);
        long volume = ((long)high.getX()-low.getX()+1) * ((long)high.getZ()-low.getZ()+1)
                * ((long)high.getY()-low.getY()+1);
        if (volume > 32768) throw new SimpleCommandExceptionType(Text.translatable("commands.fill.toobig", 32768, volume)).create();
        for (int x=low.getX()>>4; x<=high.getX()>>4; x++)
            for (int z=low.getZ()>>4; z<=high.getZ()>>4; z++)
                if (!s.tracksChunk(x,z)) throw OUTSIDE.create();
        int changed = 0;
        var state = c.getArgument("block", BlockStateArgument.class);
        for (BlockPos pos : BlockPos.iterate(low, high)) {
            boolean edge = pos.getX()==low.getX() || pos.getX()==high.getX() || pos.getY()==low.getY()
                    || pos.getY()==high.getY() || pos.getZ()==low.getZ() || pos.getZ()==high.getZ();
            if ((mode.equals("keep") && !s.world.isAir(pos)) || (mode.equals("outline") && !edge)) continue;
            changed += mode.equals("hollow") && !edge ? write(pos, Blocks.AIR.getDefaultState()) : write(pos, state);
        }
        s.say(Text.translatable("commands.fill.success", changed));
        return changed;
    }
    private int summon(CommandContext<ClientCommandSource> c, Vec3d pos) throws CommandSyntaxException {
        check(BlockPos.ofFloored(pos));
        Identifier id = c.getArgument("entity", Identifier.class);
        var type = Registries.ENTITY_TYPE.getOptionalValue(id).orElseThrow(() ->
                new SimpleCommandExceptionType(Text.translatable("commands.summon.failed")).create());
        var entity = type.create(s.world, SpawnReason.COMMAND);
        if (entity == null) throw new SimpleCommandExceptionType(Text.translatable("commands.summon.failed")).create();
        entity.refreshPositionAndAngles(pos, 0, 0);
        s.manager.spawn(entity);
        return 1;
    }

    private int cloneBlocks(CommandContext<ClientCommandSource> c, boolean masked) throws CommandSyntaxException {
        var from = BlockPos.ofFloored(position(c,"from"));
        var to = BlockPos.ofFloored(position(c,"to"));
        var dest = BlockPos.ofFloored(position(c,"destination"));
        var low = BlockPos.min(from,to);
        var high = BlockPos.max(from,to);
        check(low); check(high); check(dest); check(dest.add(high.subtract(low)));
        long size = ((long)high.getX()-low.getX()+1) * ((long)high.getY()-low.getY()+1) * ((long)high.getZ()-low.getZ()+1);
        if (size > 32768) throw new SimpleCommandExceptionType(Text.translatable("commands.clone.toobig",32768,size)).create();
        var cells = new java.util.LinkedHashMap<BlockPos,LocalChanges.Cell>();
        for (BlockPos source : BlockPos.iterate(low,high)) {
            var target = dest.add(source.subtract(low));
            check(source); check(target);
            if (!masked || !s.world.isAir(source)) cells.put(target,s.changes.read(source));
        }
        cells.forEach(s.changes::paste);
        return cells.size();
    }

    void execute(String input) { executeAt(input, s.actor.getEntityPos()); }

    int executeAt(String input, Vec3d origin) {
        String command = input.startsWith("/") ? input.substring(1) : input;
        if (command.startsWith("minecraft:")) command = command.substring(10);
        Vec3d previous = commandOrigin;
        commandOrigin = origin;
        try { return dispatcher.execute(command, s.handler.getCommandSource()); }
        catch (CommandSyntaxException e) { s.say(Text.literal(e.getMessage()).formatted(Formatting.RED)); return 0; }
        finally { commandOrigin = previous; }
    }

    private void registerEnvironment() {
        var time = lit("time");
        var set = lit("set");
        for (var entry : java.util.Map.of("day", 1000, "noon", 6000, "night", 13000, "midnight", 18000).entrySet())
            set.then(lit(entry.getKey()).executes(c -> setTime(entry.getValue())));
        set.then(arg("ticks", IntegerArgumentType.integer(0)).executes(c -> setTime(IntegerArgumentType.getInteger(c,"ticks"))));
        time.then(set).then(lit("add").then(arg("ticks", IntegerArgumentType.integer(0))
                .executes(c -> { s.dayOffset += IntegerArgumentType.getInteger(c,"ticks"); return 1; })));
        time.then(lit("query").then(lit("daytime").executes(c -> {
            int ticks = (int)Math.floorMod(s.world.getTimeOfDay(),24000L);
            s.say(Text.translatable("commands.time.query",ticks)); return ticks;
        })));
        dispatcher.register(time);
        var weather = lit("weather");
        for (String forecast : List.of("clear","rain","thunder")) weather.then(lit(forecast).executes(c -> {
            s.rain = forecast.equals("clear") ? 0F : 1F;
            s.thunder = forecast.equals("thunder") ? 1F : 0F;
            return 1;
        }));
        dispatcher.register(weather);
    }
    private int setTime(int value) {
        s.dayOffset += value - s.world.getTimeOfDay();
        return 1;
    }

    private void registerPlayerCommands() {
        var effect = lit("effect");
        var grant = lit("give");
        var clear = lit("clear").executes(c -> { s.actor.clearStatusEffects(); return 1; });
        var xp = lit("experience");
        var add = lit("add");
        var enchant = lit("enchant");
        for (String target : targets()) {
            var effectId = arg("effect", IdentifierArgumentType.identifier())
                    .suggests((c,b) -> net.minecraft.command.CommandSource.suggestIdentifiers(Registries.STATUS_EFFECT.getIds(),b))
                    .executes(c -> giveEffect(c,30,0));
            effectId.then(arg("seconds",IntegerArgumentType.integer(1,1000000))
                    .executes(c -> giveEffect(c,IntegerArgumentType.getInteger(c,"seconds"),0))
                    .then(arg("amplifier",IntegerArgumentType.integer(0,255)).executes(c ->
                            giveEffect(c,IntegerArgumentType.getInteger(c,"seconds"),IntegerArgumentType.getInteger(c,"amplifier")))));
            grant.then(lit(target).then(effectId));
            clear.then(lit(target).executes(c -> { s.actor.clearStatusEffects(); return 1; }));
            var amount = arg("amount",IntegerArgumentType.integer());
            amount.executes(c -> { s.actor.addExperience(IntegerArgumentType.getInteger(c,"amount")); return 1; });
            amount.then(lit("points").executes(c -> { s.actor.addExperience(IntegerArgumentType.getInteger(c,"amount")); return 1; }));
            amount.then(lit("levels").executes(c -> { s.actor.addExperienceLevels(IntegerArgumentType.getInteger(c,"amount")); return 1; }));
            add.then(lit(target).then(amount));
            enchant.then(lit(target).then(arg("enchantment",IdentifierArgumentType.identifier())
                    .executes(c -> enchant(c,1)).then(arg("level",IntegerArgumentType.integer(1,255)).executes(c ->
                            enchant(c,IntegerArgumentType.getInteger(c,"level"))))));
        }
        dispatcher.register(effect.then(grant).then(clear));
        dispatcher.register(lit("xp").redirect(dispatcher.register(xp.then(add))));
        dispatcher.register(enchant);
    }

    private int giveEffect(CommandContext<ClientCommandSource> c, int seconds, int amplifier) throws CommandSyntaxException {
        var id = c.getArgument("effect", Identifier.class);
        var type = Registries.STATUS_EFFECT.getOptionalValue(id).orElseThrow(() ->
                new SimpleCommandExceptionType(Text.translatable("argument.resource.not_found",id,"mob_effect")).create());
        s.actor.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(Registries.STATUS_EFFECT.getEntry(type),
                type.isInstant() ? 1 : seconds * 20, amplifier));
        return 1;
    }
    private int enchant(CommandContext<ClientCommandSource> c, int level) throws CommandSyntaxException {
        var id = c.getArgument("enchantment", Identifier.class);
        var registry = s.world.getRegistryManager().getOrThrow(net.minecraft.registry.RegistryKeys.ENCHANTMENT);
        var entry = registry.getOptional(net.minecraft.registry.RegistryKey.of(net.minecraft.registry.RegistryKeys.ENCHANTMENT,id))
                .orElseThrow(() -> new SimpleCommandExceptionType(Text.translatable("argument.resource.not_found",id,"enchantment")).create());
        var stack = s.actor.getMainHandStack();
        if (!entry.value().isAcceptableItem(stack) || level > entry.value().getMaxLevel())
            throw new SimpleCommandExceptionType(Text.translatable("commands.enchant.failed.incompatible",stack.getName())).create();
        stack.addEnchantment(entry,level);
        return 1;
    }
}
