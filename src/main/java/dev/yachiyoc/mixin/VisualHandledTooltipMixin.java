package dev.yachiyoc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.yachiyoc.module.impl.render.RenderModule;
import dev.yachiyoc.module.impl.render.Tooltips;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipData;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.Optional;

@Mixin(HandledScreen.class)
abstract class VisualHandledTooltipMixin {
    @WrapOperation(method = "drawMouseoverTooltip", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/DrawContext;drawTooltip(Lnet/minecraft/client/font/TextRenderer;Ljava/util/List;Ljava/util/Optional;IILnet/minecraft/util/Identifier;)V"))
    private void yachiyoc$itemPreview(DrawContext context, TextRenderer renderer, List<Text> lines,
                                     Optional<TooltipData> data, int x, int y, Identifier style,
                                     Operation<Void> original, @Local ItemStack stack) {
        var tooltips = RenderModule.active("tooltips", Tooltips.class);
        if (tooltips == null) {
            original.call(context, renderer, lines, data, x, y, style);
            return;
        }
        var decorated = tooltips.decorate(stack, lines, data);
        original.call(context, renderer, decorated.lines(), decorated.data(), x, y, style);
    }
}
