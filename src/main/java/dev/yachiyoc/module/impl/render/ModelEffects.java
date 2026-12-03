package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.setting.BoolSetting;
import dev.yachiyoc.module.setting.ColorSetting;
import dev.yachiyoc.module.setting.DoubleSetting;
import dev.yachiyoc.module.setting.RegistryListSetting;
import dev.yachiyoc.platform.RegistryKind;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.entity.Entity;
import net.minecraft.registry.Registries;

public final class ModelEffects {
    private ModelEffects() { }

    public static final class Chams extends RenderModule {
        private final RegistryListSetting entities = selection("entities", RegistryKind.ENTITY, "minecraft:player");
        private final ColorSetting color = color("color", 0x7879C7FF);
        private final BoolSetting throughWalls = toggle("through_walls", true);
        private final BoolSetting original = toggle("original_model", true);
        private final BoolSetting outline = toggle("outline_model", false);

        public Chams() { super("chams"); }

        public boolean matches(EntityRenderState state) {
            return state.entityType != null && entities.contains(Registries.ENTITY_TYPE.getId(state.entityType).toString());
        }

        public boolean matches(Entity entity) {
            return entities.contains(Registries.ENTITY_TYPE.getId(entity.getType()).toString());
        }

        public int tint() { return color.argb(); }
        public boolean throughWalls() { return throughWalls.get(); }
        public boolean original() { return original.get(); }
        public boolean outline() { return outline.get(); }
    }

    public static final class TrueSight extends RenderModule {
        private final RegistryListSetting entities = selection("entities", RegistryKind.ENTITY);

        public TrueSight() { super("true_sight"); }

        public boolean reveals(Entity entity) {
            return entity != MinecraftClient.getInstance().player
                    && (entities.count() == 0 || entities.contains(Registries.ENTITY_TYPE.getId(entity.getType()).toString()));
        }
    }

    public static final class Animations extends RenderModule {
        private final BoolSetting staticPlayers = toggle("static_players", false);
        private final BoolSetting staticDeath = toggle("static_death", false);
        private final DoubleSetting limbAmplitude = number("limb_amplitude", 1, 0, 3, 0.05);

        public Animations() { super("animations"); }

        public void apply(LivingEntityRenderState state) {
            state.limbSwingAmplitude *= limbAmplitude.get().floatValue();
            if (state instanceof net.minecraft.client.render.entity.state.PlayerEntityRenderState && staticPlayers.get()) {
                state.limbSwingAmplitude = 0;
                state.limbSwingAnimationProgress = 0;
            }
            if (staticDeath.get()) state.deathTime = 0;
        }
    }

    public static final class Crystal extends RenderModule {
        private final DoubleSetting scale = number("scale", 1, 0.1, 3, 0.05);
        private final DoubleSetting speed = number("spin_speed", 1, 0, 5, 0.05);
        private final BoolSetting bounce = toggle("bounce", true);
        private final BoolSetting base = toggle("base", true);
        private final BoolSetting inner = toggle("inner", true);
        private final BoolSetting outer = toggle("outer", true);
        private final BoolSetting core = toggle("core", true);
        private final BoolSetting glow = toggle("glow", false);
        private final ColorSetting color = color("color", 0xFFE090FF);

        public Crystal() { super("crystal_model"); }

        public float scale() { return scale.get().floatValue(); }
        public float speed() { return speed.get().floatValue(); }
        public boolean bounce() { return bounce.get(); }
        public boolean base() { return base.get(); }
        public boolean inner() { return inner.get(); }
        public boolean outer() { return outer.get(); }
        public boolean core() { return core.get(); }
        public boolean glow() { return glow.get(); }
        public int tint() { return color.argb(); }
    }

    public static final class Glint extends RenderModule {
        private final ColorSetting color = color("color", 0xFFC782FF);
        private final DoubleSetting brightness = number("brightness", 1, 0, 2, 0.05);

        public Glint() { super("glint"); }

        public int tint() { return color.argb(); }
        public float brightness() { return brightness.get().floatValue(); }
    }
}
