package dev.yachiyoc.easteregg;

import com.mojang.authlib.GameProfile;
import dev.yachiyoc.YachiyoC;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.command.argument.EntityAnchorArgumentType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerModelPart;
import net.minecraft.entity.player.PlayerSkinType;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.text.Text;
import net.minecraft.util.AssetInfo;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** A real client-world player, without a server entity ID or a player-list entry. */
public final class HimPlayer extends OtherClientPlayerEntity {
    private static final String SYMBOLS = "@#$%&*?!+=<>^~|/\\{}[]_:";
    private static final SkinTextures SKIN = SkinTextures.create(
            new AssetInfo.TextureAssetInfo(Identifier.of(YachiyoC.MOD_ID, "entity/him")),
            null, null, PlayerSkinType.WIDE);
    private Text scrambledName = randomName();

    HimPlayer(ClientWorld world, Vec3d feet, Entity observer) {
        super(world, new GameProfile(UUID.randomUUID(), "HIM"));
        // ClientWorld.addEntity replaces an existing entity with the same ID.
        int id = -1_000_000;
        while (world.getEntityById(id) != null) id--;
        setId(id);
        refreshPositionAndAngles(feet, 0, 0);
        setOnGround(true);
        watch(observer);
    }

    void watch(Entity observer) {
        lookAt(EntityAnchorArgumentType.EntityAnchor.EYES, observer.getEyePos());
    }

    // 名字标签模块会取纯文本。直接换掉字符，让两种名牌在同一刻读到相同内容。
    private static Text randomName() {
        var random = ThreadLocalRandom.current();
        char[] symbols = new char[random.nextInt(24, 49)];
        for (int i = 0; i < symbols.length; i++) {
            symbols[i] = SYMBOLS.charAt(random.nextInt(SYMBOLS.length()));
        }
        return Text.literal(new String(symbols));
    }

    @Override public void tick() {
        super.tick();
        if (age % 2 == 0) scrambledName = randomName();
    }

    @Override public Text getName() { return scrambledName; }
    @Override public SkinTextures getSkin() { return SKIN; }
    @Override public GameMode getGameMode() { return GameMode.SURVIVAL; }
    @Override public boolean isModelPartVisible(PlayerModelPart part) { return true; }

    // 服务端没有此实体，禁止准星选中和双向推挤，避免交互包及本地位移偏差。
    @Override public boolean canHit() { return false; }
    @Override public boolean isAttackable() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override protected void tickCramming() { }
}
