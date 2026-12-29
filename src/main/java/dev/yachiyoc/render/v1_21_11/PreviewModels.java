package dev.yachiyoc.render.v1_21_11;

import dev.yachiyoc.platform.Debug;
import dev.yachiyoc.ui.render.Render2D;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.entity.EmptyEntityRenderer;
import net.minecraft.client.render.entity.state.ArrowEntityRenderState;
import net.minecraft.client.render.entity.state.BoatEntityRenderState;
import net.minecraft.client.render.entity.state.DisplayEntityRenderState;
import net.minecraft.client.render.entity.state.EnderDragonEntityRenderState;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.client.render.entity.state.EvokerFangsEntityRenderState;
import net.minecraft.client.render.entity.state.FlyingItemEntityRenderState;
import net.minecraft.client.render.entity.state.ItemEntityRenderState;
import net.minecraft.client.render.entity.state.ItemFrameEntityRenderState;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.client.render.entity.state.MinecartEntityRenderState;
import net.minecraft.client.render.entity.state.PaintingEntityRenderState;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.OminousItemSpawnerEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.entity.player.PlayerModelPart;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.math.AffineTransformation;
import net.minecraft.util.math.Direction;
import org.joml.Matrix4f;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

import java.util.Arrays;

/** 只缓存当前类型的预览实体，不加入世界，不修改真实玩家或全局渲染器。 */
public final class PreviewModels {
    private ClientWorld world;
    private EntityType<?> selected;
    private Entity sample;

    public Model prepare(EntityType<?> type) {
        var client = MinecraftClient.getInstance();
        EntityRenderState state = null;
        try {
            if (world != client.world || selected != type) {
                world = client.world;
                selected = type;
                sample = null;
                if (world != null) sample = create(client, type);
            }
            if (sample != null && client.getEntityRenderDispatcher().camera != null) {
                state = snapshot(client, sample);
            }
        } catch (RuntimeException ex) {
            // 注册表也可能包含需要额外生成数据、不能直接在客户端实例化的模组实体。
            sample = null;
            Debug.log("entity_preview", "Cannot preview {}", type, ex);
        }
        float width = sample == null ? type.getWidth() : sample.getWidth();
        float height = sample == null ? type.getHeight() : sample.getHeight();
        float eye = sample == null ? type.getDimensions().eyeHeight() : sample.getStandingEyeHeight();
        return new Model(width, height, eye, state);
    }

    private static Entity create(MinecraftClient client, EntityType<?> type) {
        if (type == EntityType.PLAYER) {
            if (client.player == null) return null;
            return new OtherClientPlayerEntity(client.world, client.player.getGameProfile()) {
                // 临时玩家不会收到皮肤部件同步，直接读取本地玩家的外层开关。
                @Override public boolean isModelPartVisible(PlayerModelPart part) {
                    return client.player != null && client.player.isModelPartVisible(part);
                }
            };
        }
        if (type == EntityType.OMINOUS_ITEM_SPAWNER) {
            var spawner = OminousItemSpawnerEntity.create(client.world, new ItemStack(Items.OMINOUS_BOTTLE));
            spawner.age = 53; // 原版在前 50 刻从零开始放大
            return spawner;
        }
        Entity entity = type.create(client.world, SpawnReason.LOAD);
        if (entity == null) return null;
        entity.setYaw(180);
        if (entity instanceof ItemEntity item) item.setStack(new ItemStack(Items.DIAMOND));
        if (entity instanceof DisplayEntity display) {
            if (display instanceof DisplayEntity.BlockDisplayEntity block) {
                block.setBlockState(Blocks.GRASS_BLOCK.getDefaultState());
                block.setTransformation(new AffineTransformation(new Matrix4f().translation(-0.5F, -0.5F, -0.5F)));
            } else if (display instanceof DisplayEntity.ItemDisplayEntity item) {
                item.setItemStack(new ItemStack(Items.DIAMOND_SWORD));
            } else if (display instanceof DisplayEntity.TextDisplayEntity text) {
                text.setText(type.getName());
            }
            display.tick(); // 展示实体在首次客户端 tick 才生成渲染数据
        }
        return entity;
    }

    private static EntityRenderState snapshot(MinecraftClient client, Entity entity) {
        var dispatcher = client.getEntityRenderDispatcher();
        var renderer = dispatcher.getRenderer(entity);
        if (renderer == null || renderer instanceof EmptyEntityRenderer<?>) return null;
        // 和背包一样，给延迟绘制队列独立的帧快照；不复用世界渲染状态。
        EntityRenderState state = renderer.getAndUpdateRenderState(entity, 1F);
        if (dispatcher.getRenderer(state) == null) return null;
        state.light = LightmapTextureManager.MAX_LIGHT_COORDINATE;
        state.shadowPieces.clear();
        state.outlineColor = EntityRenderState.NO_OUTLINE;
        state.displayName = null;
        state.invisible = false;
        if (state instanceof LivingEntityRenderState living) {
            living.bodyYaw = 180;
            living.relativeHeadYaw = living.pitch = 0;
            living.invisibleToPlayer = false;
            living.flipUpsideDown = false;
            if (living instanceof PlayerEntityRenderState player) player.spectator = false;
        } else if (state instanceof EnderDragonEntityRenderState dragon) {
            dragon.sittingOrHovering = false;
        } else if (state instanceof EvokerFangsEntityRenderState fangs) {
            fangs.animationProgress = 0.5F;
        } else if (state instanceof ItemEntityRenderState item) {
            // 固定掉落物的浮动和自转相位，避免重新选中时只看到侧边。
            item.age = item.uniqueOffset = 0;
        } else if (state instanceof PaintingEntityRenderState painting) {
            if (painting.variant == null) return null;
            painting.facing = Direction.NORTH;
            Arrays.fill(painting.lightmapCoordinates, state.light);
        } else if (state instanceof ItemFrameEntityRenderState frame) {
            frame.facing = Direction.NORTH;
        } else if (state instanceof DisplayEntityRenderState display) {
            if (display.displayRenderState == null || !display.canRender()) return null;
        }
        return state;
    }

    /** 碰撞箱与实际模型尺寸不一致时只修正取景，不改变投影使用的方块单位。 */
    public record Framing(float width, float height, float centerY) { }

    public record Model(float width, float height, float eyeHeight, EntityRenderState state) {
        public boolean visible() {
            return state != null;
        }

        public Matrix4f eyeTransform() {
            Matrix4f head = state instanceof PlayerEntityRenderState
                    ? PlayerHeadPose.preview(state) : DragonHeadPose.preview(state);
            return head != null ? head : new Matrix4f().translation(0, eyeHeight, 0).scale(1, 1, -1);
        }

        public Framing framing() {
            if (state instanceof PlayerEntityRenderState) return new Framing(width, height, height * 0.5F);
            if (state instanceof PaintingEntityRenderState painting) {
                return new Framing(painting.variant.width(), painting.variant.height(), 0);
            }
            if (state instanceof ItemFrameEntityRenderState) return new Framing(1, 1, 0);
            if (state instanceof ItemEntityRenderState item) {
                float size = (float) item.itemRenderState.getModelBoundingBox().getLengthY();
                // 原版掉落物在模型底部额外加 1/16 格和 0.1 格浮动。
                return new Framing(0.6F, 0.75F, size * 0.5F + 0.1625F);
            }
            if (state instanceof DisplayEntityRenderState) {
                return new Framing(state.entityType == EntityType.TEXT_DISPLAY ? 2.5F : 1.2F, 1.2F, 0);
            }
            if (state instanceof BoatEntityRenderState) return new Framing(2.6F, 2, height * 0.5F);
            if (state instanceof MinecartEntityRenderState) return new Framing(1.35F, 1.2F, 0.4F);
            if (state instanceof ArrowEntityRenderState) return new Framing(1.3F, 1, 0);
            if (state != null) {
                var type = state.entityType;
                if (type == EntityType.FIREBALL || type == EntityType.DRAGON_FIREBALL) return new Framing(2, 2, 0.5F);
                if (state instanceof FlyingItemEntityRenderState) return new Framing(0.75F, 0.75F, 0.12F);
                // 恶魂触手垂到碰撞箱下方近四格，末影龙的躯干也低于碰撞箱中心。
                if (type == EntityType.GHAST) return new Framing(6.5F, 8.5F, 0);
                if (type == EntityType.HAPPY_GHAST) return new Framing(5.6F, 6.25F, 1.1F);
                if (type == EntityType.ENDER_DRAGON) return new Framing(16, 12, 1.5F);
                if (type == EntityType.CHICKEN) return new Framing(0.8F, 0.9F, 0.42F);
                if (type == EntityType.EVOKER_FANGS) return new Framing(1, 1.8F, 0.82F);
                if (type == EntityType.SQUID || type == EntityType.GLOW_SQUID) return new Framing(1.8F, 2.2F, -0.12F);
                if (type == EntityType.WITCH || type == EntityType.WARDEN || type == EntityType.COPPER_GOLEM)
                    return new Framing(width, height * 1.25F, height * 0.59F);
                if (type == EntityType.VEX) return new Framing(1.2F, 1, height / 2);
                if (type == EntityType.PHANTOM) return new Framing(3.2F, 2.4F, 0.25F);
                if (type == EntityType.SNIFFER) return new Framing(4.5F, 3.4F, 1.1F);
                if (type == EntityType.DOLPHIN || type == EntityType.TURTLE) return new Framing(2.1F, 1.8F, 0.35F);
                if (type == EntityType.AXOLOTL || type == EntityType.FOX || type == EntityType.CAT
                        || type == EntityType.OCELOT) return new Framing(1.45F, 1.1F, height / 2);
                if (type == EntityType.HORSE || type == EntityType.SKELETON_HORSE || type == EntityType.ZOMBIE_HORSE
                        || type == EntityType.DONKEY || type == EntityType.MULE) return new Framing(2.7F, 2.4F, 1.08F);
                if (type == EntityType.LLAMA || type == EntityType.TRADER_LLAMA || type == EntityType.CAMEL
                        || type == EntityType.CAMEL_HUSK || type == EntityType.MOOSHROOM || type == EntityType.GOAT)
                    return new Framing(width * 1.5F, height * 1.22F, height * 0.59F);
                if (type == EntityType.RAVAGER || type == EntityType.HOGLIN || type == EntityType.ZOGLIN
                        || type == EntityType.POLAR_BEAR || type == EntityType.PANDA)
                    return new Framing(width * 1.8F, height * 1.4F, height / 2);
                if (type == EntityType.SPIDER || type == EntityType.CAVE_SPIDER || type == EntityType.NAUTILUS
                        || type == EntityType.ZOMBIE_NAUTILUS) return new Framing(width * 1.8F, width * 1.45F, height / 2);
                if (type == EntityType.LIGHTNING_BOLT) return new Framing(64, 128, 64);
                if (type == EntityType.TRIDENT) return new Framing(2, 1.5F, 0);
                if (type == EntityType.FISHING_BOBBER) return new Framing(0.6F, 0.75F, 0);
            }
            // 为方块和宽体实体旋转到斜角时多出的对角线跨度留白。
            float span = Math.max(0.6F, width * 1.25F);
            return new Framing(span, Math.max(0.75F, Math.max(height, span)), height * 0.5F);
        }

        public void submit(DrawContext ctx, float scale, Vector3f offset, Quaternionfc rotation, Quaternionfc camera,
                           int x, int y, int width, int height) {
            Render2D.entity(ctx, state, scale, offset, rotation, camera, x, y, width, height);
        }
    }
}
