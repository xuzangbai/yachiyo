package dev.yachiyoc.mixin;

import dev.yachiyoc.YachiyoC;
import dev.yachiyoc.easteregg.Him;
import dev.yachiyoc.module.impl.render.AntiAliasing;
import dev.yachiyoc.module.impl.render.CameraOptions;
import dev.yachiyoc.module.impl.render.HandView;
import dev.yachiyoc.module.impl.render.NoRender;
import dev.yachiyoc.module.impl.render.RenderModule;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.DefaultFramebufferSet;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.util.memory.ObjectPool;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(GameRenderer.class)
abstract class VisualGameRendererMixin {
    @Shadow @Final private ObjectPool pool;

    @Inject(method = "renderWorld", at = @At("TAIL"))
    private void yachiyoc$antiAliasing(RenderTickCounter tick, CallbackInfo ci) {
        var aa = RenderModule.active("anti_aliasing", AntiAliasing.class);
        if (aa == null) return;
        var client = ((GameRenderer) (Object) this).getClient();
        var processor = client.getShaderLoader().loadPostEffect(aa.effect(), DefaultFramebufferSet.MAIN_ONLY);
        if (processor != null) processor.render(client.getFramebuffer(), pool);
    }

    @Inject(method = "renderHand", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideHands(CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.HANDS)) ci.cancel();
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void yachiyoc$fov(Camera camera, float delta, boolean worldFov, CallbackInfoReturnable<Float> cir) {
        if (!worldFov) {
            var view = RenderModule.active("hand_view", HandView.class);
            if (view != null) cir.setReturnValue(view.itemFov(cir.getReturnValueF()));
            return;
        }
        var registry = YachiyoC.modules();
        float fov = cir.getReturnValueF();
        if (registry != null && registry.byId("zoom") instanceof CameraOptions.Zoom zoom) {
            fov = zoom.fov(fov);
        }
        cir.setReturnValue(Him.worldFov(fov));
    }

    @ModifyArg(method = "getBasicProjectionMatrix", at = @At(value = "INVOKE",
            target = "Lorg/joml/Matrix4f;perspective(FFFF)Lorg/joml/Matrix4f;"), index = 1)
    private float yachiyoc$aspect(float aspect) {
        var module = RenderModule.active("aspect_ratio", CameraOptions.AspectRatio.class);
        return module == null ? aspect : module.ratio();
    }

    @Inject(method = "tiltViewWhenHurt", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$hideHurt(MatrixStack matrices, float delta, CallbackInfo ci) {
        if (NoRender.hides(NoRender.Part.HURT_CAMERA)) ci.cancel();
    }

    @ModifyArgs(method = "bobView", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/math/MatrixStack;translate(FFF)V"))
    private void yachiyoc$bobTranslation(Args args) {
        var module = RenderModule.active("no_bob", CameraOptions.NoBob.class);
        if (module == null) return;
        for (int i = 0; i < 3; i++) args.set(i, args.<Float>get(i) * module.multiplier());
    }

    @ModifyArg(method = "bobView", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/util/math/MatrixStack;multiply(Lorg/joml/Quaternionfc;)V"))
    private Quaternionfc yachiyoc$bobRotation(Quaternionfc original) {
        var module = RenderModule.active("no_bob", CameraOptions.NoBob.class);
        return module == null ? original : new Quaternionf().slerp(original, module.multiplier());
    }

    @Inject(method = "shouldRenderBlockOutline", at = @At("HEAD"), cancellable = true)
    private void yachiyoc$replaceOutline(CallbackInfoReturnable<Boolean> cir) {
        if (RenderModule.active("block_highlight", dev.yachiyoc.module.impl.render.BlockHighlight.class) != null) {
            cir.setReturnValue(false);
        }
    }
}
