package dev.yachiyoc.module.impl.tools;

import dev.yachiyoc.mixin.LocalFurnaceAccess;
import dev.yachiyoc.platform.Debug;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.CrafterBlock;
import net.minecraft.block.entity.CrafterBlockEntity;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.screen.CrafterScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldEvents;
import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.item.FuelRegistry;
import net.minecraft.item.ItemStack;
import net.minecraft.recipe.*;
import net.minecraft.recipe.input.CraftingRecipeInput;
import net.minecraft.recipe.input.SingleStackRecipeInput;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.resource.LifecycledResourceManagerImpl;
import net.minecraft.resource.ResourceType;
import net.minecraft.resource.VanillaDataPackProvider;
import net.minecraft.screen.AbstractCraftingScreenHandler;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.profiler.DummyProfiler;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Uses the bundled vanilla data pack for recipes that are not sent by multiplayer servers. */
final class LocalRecipes {
    private static RegistryWrapper.WrapperLookup registry;
    private static CompletableFuture<Book> loading;
    private final FakeAdmin.Session session;
    private final Set<BlockPos> furnaces = new HashSet<>();
    private final java.util.List<CrafterBlockEntity> waiting = new java.util.ArrayList<>();
    private final Set<CrafterBlockEntity> flashing = new HashSet<>();
    private ScreenHandler lastMenu;
    private CraftingRecipeInput lastGrid;
    private ItemStack lastResult = ItemStack.EMPTY;
    private record Book(ServerRecipeManager recipes, FuelRegistry fuels) {}

    private static final class Recipes extends ServerRecipeManager {
        Recipes(RegistryWrapper.WrapperLookup lookup) { super(lookup); }
        void read() {
            try (var resources = new LifecycledResourceManagerImpl(ResourceType.SERVER_DATA,
                    List.of(VanillaDataPackProvider.createDefaultPack()))) {
                var profiler = DummyProfiler.INSTANCE;
                apply(prepare(resources, profiler),resources,profiler);
            }
        }
    }

    LocalRecipes(FakeAdmin.Session session) { this.session = session; }

    static void release() { registry = null; loading = null; }

    private Book book() {
        var lookup = session.world.getRegistryManager();
        if (registry != lookup || loading == null) {
            var features = session.world.getEnabledFeatures();
            registry = lookup;
            loading = CompletableFuture.supplyAsync(() -> {
                var recipes = new Recipes(lookup);
                recipes.read();
                return new Book(recipes, FuelRegistry.createDefault(lookup,features));
            }).exceptionally(error -> { Debug.log("fake_admin","Recipe loading failed: {}",error.toString()); return null; });
        }
        return loading.getNow(null);
    }

    void openFurnace(BlockPos pos) { furnaces.add(pos.toImmutable()); }
    void tick() {
        var handler = session.actor.currentScreenHandler;
        if (session.client.currentScreen != null && handler instanceof CrafterScreenHandler crafter &&
                crafter.getInputInventory() instanceof CrafterBlockEntity machine) {
            var stacks = java.util.stream.IntStream.range(0,machine.size()).mapToObj(i -> machine.getStack(i).copy()).toList();
            updatePreview(crafter,crafter.slots.getLast(),CraftingRecipeInput.create(3,3,stacks));
        } else if (session.client.currentScreen != null && handler instanceof AbstractCraftingScreenHandler menu) {
            updateCraft(menu);
        } else lastMenu = null;
        if (!waiting.isEmpty() && book() != null) {
            var pending = List.copyOf(waiting);
            waiting.clear();
            for (var machine : pending) if (!machine.isRemoved() && session.world.getBlockEntity(machine.getPos()) == machine)
                craft(machine.getPos());
        }
        flashing.removeIf(machine -> {
            if (machine.isRemoved() || !machine.getCachedState().get(CrafterBlock.CRAFTING)) return true;
            CrafterBlockEntity.tickCrafting(session.world,machine.getPos(),machine.getCachedState(),machine);
            return !machine.getCachedState().get(CrafterBlock.CRAFTING);
        });
        if (furnaces.isEmpty()) return;
        var book = book();
        if (book != null) furnaces.removeIf(pos -> !cook(pos,book));
    }

    void updateCraft(AbstractCraftingScreenHandler menu) {
        var slots = menu.getInputSlots();
        if (slots.stream().allMatch(slot -> slot.getStack().isEmpty())) {
            menu.getOutputSlot().setStack(ItemStack.EMPTY);
            lastGrid = null;
            return;
        }
        var stacks = slots.stream().map(slot -> slot.getStack().copy()).toList();
        updatePreview(menu,menu.getOutputSlot(),CraftingRecipeInput.create(menu.getWidth(),menu.getHeight(),stacks));
    }

    private void updatePreview(ScreenHandler menu, Slot output, CraftingRecipeInput input) {
        if (lastMenu == menu && input.equals(lastGrid) && ItemStack.areEqual(output.getStack(),lastResult)) return;
        var book = book();
        if (book == null) return;
        lastGrid = input;
        lastMenu = menu;
        var result = preview(input,book);
        output.setStack(result);
        lastResult = result.copy();
    }

    private ItemStack preview(CraftingRecipeInput input, Book book) {
        return book.recipes.getFirstMatch(RecipeType.CRAFTING,input,session.world)
                .map(entry -> entry.value().craft(input,session.world.getRegistryManager()))
                .filter(stack -> stack.isItemEnabled(session.world.getEnabledFeatures())).orElse(ItemStack.EMPTY);
    }

    void craft(BlockPos pos) {
        var world = session.world;
        if (!(world.getBlockEntity(pos) instanceof CrafterBlockEntity machine)) return;
        var book = book();
        if (book == null) {
            if (!loading.isDone()) waiting.add(machine);
            return;
        }
        var input = machine.createRecipeInput();
        var match = book.recipes.getFirstMatch(RecipeType.CRAFTING,input,world);
        var result = match.map(entry -> entry.value().craft(input,world.getRegistryManager())).orElse(ItemStack.EMPTY);
        if (result.isEmpty() || !result.isItemEnabled(world.getEnabledFeatures())) {
            world.syncWorldEvent(WorldEvents.CRAFTER_FAILS,pos,0);
            return;
        }
        var state = world.getBlockState(pos);
        var facing = state.get(Properties.ORIENTATION).getFacing();
        var target = pos.offset(facing);
        if (!session.loaded(target)) return;
        session.changes.remember(pos);
        session.manager.hoppers.rememberInventory(target);
        var remainders = match.orElseThrow().value().getRecipeRemainders(input);
        machine.setCraftingTicksRemaining(6);
        world.setBlockState(pos,state.with(CrafterBlock.CRAFTING,true),Block.NOTIFY_LISTENERS);
        flashing.add(machine);
        var outputs = new java.util.ArrayList<ItemStack>();
        outputs.add(result);
        outputs.addAll(remainders);
        var dest = HopperBlockEntity.getInventoryAt(world,target);
        for (var stack : outputs) {
            if (stack.isEmpty()) continue;
            if (dest instanceof CrafterBlockEntity) {
                while (!stack.isEmpty() && HopperBlockEntity.transfer(machine,dest,stack.copyWithCount(1),facing.getOpposite()).isEmpty())
                    stack.decrement(1);
            } else if (dest != null) stack = HopperBlockEntity.transfer(machine,dest,stack,facing.getOpposite());
            if (!stack.isEmpty()) {
                var dir = Vec3d.of(facing.getVector());
                var origin = Vec3d.ofCenter(pos).add(dir.multiply(0.7));
                var drop = new ItemEntity(world,origin.x,origin.y,origin.z,stack);
                drop.setVelocity(dir.multiply(0.2).add(0,0.1,0));
                session.manager.spawn(drop);
                world.syncWorldEvent(WorldEvents.CRAFTER_SHOOTS,pos,facing.getIndex());
            }
        }
        for (int slot=0; slot<machine.size(); slot++) machine.removeStack(slot,1);
        machine.markDirty();
        session.changed(pos);
        session.changed(target);
        world.syncWorldEvent(WorldEvents.CRAFTER_CRAFTS,pos,0);
    }

    private boolean cook(BlockPos pos, Book book) {
        if (!session.loaded(pos) || !(session.world.getBlockEntity(pos) instanceof AbstractFurnaceBlockEntity furnace)) return false;
        var state = session.world.getBlockState(pos);
        RecipeType<? extends AbstractCookingRecipe> type = state.isOf(Blocks.SMOKER) ? RecipeType.SMOKING
                : state.isOf(Blocks.BLAST_FURNACE) ? RecipeType.BLASTING : RecipeType.SMELTING;
        var input = new SingleStackRecipeInput(furnace.getStack(0));
        var recipe = book.recipes.getFirstMatch(type,input,session.world);
        var progress = ((LocalFurnaceAccess)furnace).yachiyoc$progress();
        int burn = progress.get(0);
        var output = furnace.getStack(2);
        var result = recipe.isEmpty() ? ItemStack.EMPTY : recipe.get().value().craft(input,session.world.getRegistryManager());
        boolean fits = !result.isEmpty() && (output.isEmpty() || (ItemStack.areItemsAndComponentsEqual(result,output)
                && output.getCount()+result.getCount() <= output.getMaxCount()));
        if (burn == 0 && !fits && progress.get(2) == 0) return true;
        session.changes.remember(pos);
        if (burn > 0) burn--;
        if (burn == 0 && fits) {
            var fuel = furnace.getStack(1);
            burn = book.fuels.getFuelTicks(fuel);
            if (burn > 0) {
                if (type != RecipeType.SMELTING) burn = Math.max(1,burn/2);
                progress.set(1,burn);
                var remainder = fuel.getItem().getRecipeRemainder();
                fuel.decrement(1);
                if (fuel.isEmpty()) furnace.setStack(1,remainder);
            }
        }
        progress.set(0,burn);
        if (state.get(Properties.LIT) != (burn > 0)) session.world.setBlockState(pos,state.with(Properties.LIT,burn>0),Block.NOTIFY_LISTENERS);
        if (burn <= 0 || !fits) { progress.set(2,Math.max(0,progress.get(2)-2)); return true; }
        int duration = recipe.orElseThrow().value().getCookingTime();
        progress.set(3,duration);
        int cooked = progress.get(2)+1;
        if (cooked >= duration) {
            furnace.removeStack(0,1);
            if (output.isEmpty()) furnace.setStack(2,result);
            else output.increment(result.getCount());
            cooked = 0;
        }
        progress.set(2,cooked);
        return true;
    }
}
