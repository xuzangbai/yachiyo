package dev.yachiyoc.mixin;

import dev.yachiyoc.module.impl.render.EntityOverlay;
import dev.yachiyoc.module.impl.render.ModelEffects;
import dev.yachiyoc.module.impl.render.NameTags;
import dev.yachiyoc.module.impl.render.NoRender;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderManager;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderManager.class)
abstract class VisualEntityManagerMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$visibility(Entity entity, Frustum frustum, double x, double y, double z,
                                     CallbackInfoReturnable<Boolean> cir) {
        if (NoRender.hides(entity)) cir.setReturnValue(false);
    }

    @Inject(method = "getAndUpdateRenderState", at = @At("RETURN"))
    private void yachiyoc$entityAppearance(Entity entity, float delta, CallbackInfoReturnable<EntityRenderState> cir) {
        var state = cir.getReturnValue();
        var trueSight = RenderModule.active("true_sight", ModelEffects.TrueSight.class);
        if (trueSight != null && trueSight.reveals(entity)) {
            state.invisible = false;
            if (state instanceof LivingEntityRenderState living) living.invisibleToPlayer = false;
        }
        if (NoRender.hides(NoRender.Part.ENTITY_FIRE)) state.onFire = false;
        if (NoRender.hides(NoRender.Part.ENTITY_SHADOW)) {
            state.shadowRadius = 0;
            state.shadowPieces.clear();
        }
        var nameTags = RenderModule.active("nametags", NameTags.class);
        if (NoRender.hides(NoRender.Part.ENTITY_LABEL) || nameTags != null && nameTags.replacesLabel(entity)) {
            state.displayName = null;
        }
        if (NoRender.hides(NoRender.Part.ENTITY_GLOW)) state.outlineColor = EntityRenderState.NO_OUTLINE;
        if (state instanceof LivingEntityRenderState living) {
            if (NoRender.hides(NoRender.Part.HURT_TINT)) living.hurt = false;
            var animations = RenderModule.active("animations", ModelEffects.Animations.class);
            if (animations != null) animations.apply(living);
        }
        Integer outline = EntityOverlay.outline(MinecraftClient.getInstance(), entity);
        var crystal = RenderModule.active("crystal_model", ModelEffects.Crystal.class);
        var chams = RenderModule.active("chams", ModelEffects.Chams.class);
        if (outline != null) state.outlineColor = outline | 0xFF000000;
        else if (crystal != null && crystal.glow() && state instanceof net.minecraft.client.render.entity.state.EndCrystalEntityRenderState) {
            state.outlineColor = crystal.tint() | 0xFF000000;
        } else if (chams != null && chams.outline() && chams.matches(entity)) {
            state.outlineColor = chams.tint() | 0xFF000000;
        }
    }
}
