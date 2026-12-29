package dev.yachiyoc.module.impl.render;

import dev.yachiyoc.module.ModuleRegistry;
import dev.yachiyoc.render.Render3DCallbacks;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;

import java.util.List;

public final class RenderFeatures {
    private ClientWorld world;
    private final List<RenderModule> modules;

    private RenderFeatures() {
        modules = List.of(
            new BlockHighlight(), new BlockSearch(), new Borders(), new BreakHighlight(),
            new EntityOverlay(EntityOverlay.Kind.ESP), new EntityOverlay(EntityOverlay.Kind.TRACERS),
            new EntityOverlay(EntityOverlay.Kind.SKELETON), new EntityOverlay(EntityOverlay.Kind.SHADER),
            new TerrainOverlay(TerrainOverlay.Kind.HOLE), new TerrainOverlay(TerrainOverlay.Kind.TUNNEL),
            new TerrainOverlay(TerrainOverlay.Kind.VOID), new PhaseEsp(), new StorageEsp(),
            new Trails(), new Trajectories(), new Waypoints(), new LogoutSpots(), new LaserEyes(),
            new PlaceEcho(), new PlayerEffects(PlayerEffects.Kind.POP),
            new PlayerEffects(PlayerEffects.Kind.KILL), new XRay(), new NoRender(), new ParticleEffects(),
            new CameraOptions.Zoom(), new CameraOptions.ViewClip(), new CameraOptions.FreeLook(),
            new CameraOptions.AspectRatio(), new CameraOptions.NoBob(), new AntiAliasing(),
            new ModelEffects.Chams(), new ModelEffects.TrueSight(), new ModelEffects.Animations(),
            new ModelEffects.Crystal(), new ModelEffects.Glint(),
            new WorldAtmosphere.Ambience(), new WorldAtmosphere.Skybox(), new WorldAtmosphere.Fullbright(),
            new HudEffects.Crosshair(), new HudEffects.Hitmarker(), new HudEffects.BetterHotbar(), new HudEffects.Blur(),
            new Tooltips());
    }

    public static void register(ModuleRegistry registry) {
        var features = new RenderFeatures();
        features.modules.forEach(registry::register);
        ClientTickEvents.END_CLIENT_TICK.register(features::tick);
        for (var module : features.modules) {
            Render3DCallbacks.register(() -> {
                var client = MinecraftClient.getInstance();
                if (module.enabled() && client.world != null && client.player != null) module.renderWorld(client);
            });
        }
    }

    private void tick(MinecraftClient client) {
        if (world != client.world) {
            world = client.world;
            modules.forEach(RenderModule::onDisable);
        }
        if (world == null || client.player == null) return;
        for (var module : modules) {
            if (module.enabled()) module.tickWorld(client);
        }
    }
}
