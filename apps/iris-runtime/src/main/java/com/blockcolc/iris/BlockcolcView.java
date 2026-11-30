package com.blockcolc.iris;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorPresets;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import org.lwjgl.opengl.GL11;

/** Fabric entrypoint in the optional Java 25 VM. The Android host owns focus and domain storage. */
public final class BlockcolcView implements ClientModInitializer {
    private static final String LEVEL = "blockcolc-view";
    private final RoomFurnishings furnishings = new RoomFurnishings();
    private Path game;
    private Path control;
    private ViewWorld world;
    private boolean opening;
    private int lastStartupStage;

    private void startupStage(int stage) throws IOException {
        if (stage <= lastStartupStage) return;
        publish(control.resolve("startup-stage"),Integer.toString(stage));
        lastStartupStage = stage;
    }
    private volatile boolean failed;
    private String frameRevision = "";
    private long lastPoll;
    private String shaderRequest;
    private long lastConfigPoll;
    private java.util.concurrent.CompletableFuture<Void> reloadingResources;

    @Override public void onInitializeClient() {
        if (!Boolean.getBoolean("blockcolc.iris.view")) return;
        game = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
        control = game.resolve("bridge");
        try {
            Files.createDirectories(control);
            Files.deleteIfExists(control.resolve("frame.json"));
            Files.deleteIfExists(control.resolve("failure.txt"));
            world = new ViewWorld(control,game.resolve("saves").resolve(LEVEL));
            if (Boolean.getBoolean("blockcolc.earlySceneDecode")) {
                world.startEarlyDecode();
                ClientLifecycleEvents.CLIENT_STOPPING.register(client -> world.cancelEarlyDecode());
            }
            startupStage(1);
        } catch (IOException e) { throw new IllegalStateException(e); }
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (failed || !opening || !server.isSingleplayer()) return;
            Path root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            if (!root.equals(game.resolve("saves").resolve(LEVEL))) return;
            try {
                world.tick(server);
                if (Boolean.getBoolean("blockcolc.iris.diagnostics") && Files.deleteIfExists(control.resolve("verify-region-save"))) {
                    server.saveEverything(false,true,false);
                    publish(control.resolve("verify-region-saved"),"ok");
                }
            } catch (Exception failure) { fail(failure); }
        });
    }

    private void tick(Minecraft mc) {
        if (failed) return;
        try {
            if (!opening && mc.gui.screen() instanceof TitleScreen && mc.gui.overlay() == null) {
                opening = true;
                // Graphics capability comes from the live desktop GL context.
                var caps = org.lwjgl.opengl.GL.getCapabilities();
                if (!caps.OpenGL43) throw new IOException("OpenGL 4.3 required for Iris compute shaders");
                startupStage(2);
                var flows = mc.createWorldOpenFlows();
                if (Files.isRegularFile(game.resolve("saves/" + LEVEL + "/level.dat"))) {
                    flows.openWorld(LEVEL, () -> fail(new IOException("Opening the render world was cancelled")));
                } else {
                    var settings = new LevelSettings(LEVEL, GameType.SPECTATOR,
                        new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, true), false,
                        WorldDataConfiguration.DEFAULT);
                    flows.createFreshLevel(LEVEL, settings, new WorldOptions(0L, false, false), registries -> {
                        var flat = registries.lookupOrThrow(Registries.FLAT_LEVEL_GENERATOR_PRESET)
                            .getOrThrow(FlatLevelGeneratorPresets.THE_VOID).value().settings();
                        return WorldPresets.createNormalWorldDimensions(registries).replaceOverworldGenerator(
                            registries, new FlatLevelSource(flat.withBiomeAndLayers(java.util.List.of(),
                                Optional.empty(), flat.getBiome())));
                    }, mc.gui.screen());
                }
                return;
            }
            if (mc.level == null || mc.player == null) return;
            startupStage(3);
            // The host owns foreground/background transitions and camera input in this dedicated view.
            if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.PauseScreen) mc.gui.setScreen(null);
            long now = System.nanoTime();
            if (now - lastPoll < 50_000_000L) return;
            lastPoll = now;
            if (Boolean.getBoolean("blockcolc.iris.diagnostics")) {
                String screen = mc.gui.screen() == null ? "world" : mc.gui.screen().getClass().getName();
                if (!screen.equals(lastScreen)) {
                    System.out.println("Blockcolc view screen " + screen + (mc.gui.screen()==null ? "" : " " + mc.gui.screen().getTitle().getString()));
                    lastScreen=screen;
                }
            }
            // Preserve the official demo, including its time limit. Surface its welcome
            // action through the host because the renderer owns no Android input UI.
            if (mc.isDemo() && mc.gui.screen() instanceof net.minecraft.client.gui.components.PopupScreen popup
                && "Minecraft Demo Mode".equals(popup.getTitle().getString())) {
                if (Boolean.getBoolean("blockcolc.iris.diagnostics") || Files.deleteIfExists(control.resolve("demo-accept"))) {
                    popup.onClose();
                    Files.deleteIfExists(control.resolve("demo-welcome"));
                } else if (!Files.exists(control.resolve("demo-welcome"))) {
                    publish(control.resolve("demo-welcome"),popup.getTitle().getString());
                }
                if (mc.gui.screen() == popup) return;
            }
            Path config = game.resolve("config/iris.properties");
            if (now-lastConfigPoll > 250_000_000L && Files.isRegularFile(config)) {
                lastConfigPoll = now;
                var props = new java.util.Properties();
                try (var in = Files.newInputStream(config)) { props.load(in); }
                String next = props.getProperty("enableShaders","true") + "/" + props.getProperty("shaderPack","");
                if (shaderRequest != null && !next.equals(shaderRequest)) {
                    if (!org.lwjgl.opengl.GL.getCapabilities().OpenGL43) throw new IOException("OpenGL 4.3 unavailable");
                    Iris.getIrisConfig().load();
                    Iris.reload();
                    if (Iris.isFallback() || (Iris.getIrisConfig().getShaderPackName().isPresent() && !Iris.isPackInUseQuick()))
                        throw new IOException("Iris could not activate the selected shader pack");
                    frameRevision = "";
                }
                shaderRequest = next;
            }
            var ready = world.applied;
            if (ready != null) startupStage(4);
            int roomParts = ready == null ? 0 : furnishings.synchronize(mc.level,ready);
            if(ready!=null && Boolean.getBoolean("blockcolc.iris.diagnostics") && Files.exists(control.resolve("sample-camera"))) {
                var actual=new ViewWorld.Camera(mc.player.getX(),mc.player.getY(),mc.player.getZ(),mc.player.getYRot(),mc.player.getXRot());
                if(!actual.equals(lastSample) || !ready.revision().equals(sampledRevision)) {
                    var pose=new com.google.gson.JsonObject();
                    pose.add("camera",new com.google.gson.Gson().toJsonTree(actual));
                    pose.addProperty("revision",ready.revision());
                    publish(control.resolve("client-camera.json"),pose.toString());
                    lastSample=actual;
                    sampledRevision=ready.revision();
                }
            }
            if (ready!=null && Boolean.getBoolean("blockcolc.iris.diagnostics") && Files.deleteIfExists(control.resolve("sample-sky"))) {
                net.minecraft.client.Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(),image->{
                    try(image) {
                        var staged=control.resolve("sample-sky.part");
                        image.writeToFile(staged);
                        Files.move(staged,control.resolve("sample-sky.png"),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                    } catch(IOException error) { fail(error); }
                });
            }
            if (ready!=null && Boolean.getBoolean("blockcolc.iris.diagnostics") && Files.exists(control.resolve("sample-weather"))) {
                var sample=new com.google.gson.JsonObject();
                sample.addProperty("source",ready.source());
                sample.addProperty("ticks",Math.floorMod(mc.level.getOverworldClockTime(),24000));
                sample.addProperty("rain",mc.level.getRainLevel(1));
                sample.addProperty("lunarDay",Math.floorMod(mc.level.getOverworldClockTime()/24000,8));
                sample.addProperty("nightPasses",SkyField.draws());
                sample.addProperty("precipitation",mc.level.getPrecipitationAt(ready.witness()).name());
                String report=sample.toString();
                if(!report.equals(lastWeather)) {
                    publish(control.resolve("client-weather.json"),report);
                    lastWeather=report;
                }
            }
            if (ready == null || ready.revision().equals(frameRevision) || mc.gui.overlay() != null) return;
            if (reloadingResources!=null) {
                if(!reloadingResources.isDone()) return;
                reloadingResources.join();
                reloadingResources=null;
            }
            var repository=mc.getResourcePackRepository();
            var current=repository.getSelectedIds().stream().filter(id->id.startsWith("file/blockcolc-")).toList();
            if (!current.equals(ready.resources())) {
                repository.reload();
                if (!repository.getAvailableIds().containsAll(ready.resources())) throw new IOException("Imported Minecraft resources unavailable");
                var next=new java.util.ArrayList<>(repository.getSelectedIds());
                next.removeIf(id->id.startsWith("file/blockcolc-"));
                next.addAll(ready.resources());
                repository.setSelected(next);
                reloadingResources=mc.reloadResourcePacks();
                return;
            }
            if (!mc.level.getBlockState(ready.witness()).equals(ready.state())) return;
            if (!mc.levelRenderer.isSectionCompiledAndVisible(ready.witness())) return;
            if (!Iris.isPackInUseQuick() || Iris.isFallback()) throw new IOException("Iris shader pipeline unavailable");
            var info = new com.google.gson.JsonObject();
            info.addProperty("revision", ready.revision());
            info.addProperty("source",ready.source());
            info.addProperty("furnishingParts",roomParts);
            if (Boolean.getBoolean("blockcolc.iris.verifyResourceStack")) {
                var texture = mc.getResourceManager().getResourceOrThrow(
                    net.minecraft.resources.Identifier.parse("minecraft:textures/block/stone.png"));
                try (var bytes = texture.open()) {
                    var digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes.readAllBytes());
                    info.addProperty("textureSha256",java.util.HexFormat.of().formatHex(digest));
                    info.addProperty("texturePack",texture.sourcePackId());
                }
            }
            info.addProperty("shader", Iris.getCurrentPackName());
            info.addProperty("renderer", GL11.glGetString(GL11.GL_RENDERER));
            info.addProperty("gl", GL11.glGetString(GL11.GL_VERSION));
            // This is a client chunk/pipeline receipt. Android measures actual surface presentation separately.
            publish(control.resolve("frame.json"), info.toString());
            frameRevision = ready.revision();
        } catch (Exception failure) { fail(failure); }
    }

    private String lastWeather = "";
    private String lastScreen = "";
    private ViewWorld.Camera lastSample;
    private String sampledRevision;

    private synchronized void fail(Exception e) {
        failed = true;
        if (world != null) world.cancelEarlyDecode();
        try { publish(control.resolve("failure.txt"), e.getClass().getSimpleName() + ": " + e.getMessage()); }
        catch (IOException ignored) { System.err.println("Could not write Blockcolc runtime error"); }
        e.printStackTrace();
    }

    static void publish(Path destination, String value) throws IOException {
        Path temp = Files.createTempFile(destination.getParent(), ".pending-", ".tmp");
        try {
            Files.writeString(temp, value);
            for (int attempt=0;;attempt++) {
                try {
                    Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    break;
                } catch (java.nio.file.AccessDeniedException reader) {
                    // Windows readers can momentarily hold a file without FILE_SHARE_DELETE.
                    if (attempt>=5 || !System.getProperty("os.name","").startsWith("Windows")) throw reader;
                    try { Thread.sleep(5L << attempt); }
                    catch (InterruptedException stop) {
                        Thread.currentThread().interrupt();
                        throw new java.io.InterruptedIOException("Interrupted while publishing "+destination.getFileName());
                    }
                }
            }
        } finally { Files.deleteIfExists(temp); }
    }
}
