package com.volmit.rift;

import art.arcane.volmlib.integration.ReloadAware;
import io.github.slimjar.app.builder.SpigotApplicationBuilder;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * The plugin class. Startup, services and shutdown live in {@link RiftRuntime}: the packed jar keeps every class
 * this one names outside its compressed runtime, so this class stays small.
 */
public final class Rift extends JavaPlugin implements ReloadAware {
    private static Rift instance;

    private boolean bootstrapReady;
    private RiftRuntime runtime;

    @Override
    public void onLoad() {
        String minecraftVersion = getServer().getMinecraftVersion();
        int javaVersion = Runtime.version().feature();
        if (!RiftCompatibility.supports(minecraftVersion, javaVersion)) {
            getLogger().severe(RiftCompatibility.rejectionMessage(minecraftVersion, javaVersion));
            return;
        }
        getLogger().info("Loading libraries...");
        new SpigotApplicationBuilder(this).build();
        getLogger().info("Libraries loaded.");
        bootstrapReady = true;
    }

    public static Rift get() {
        return Objects.requireNonNull(instance, "Rift is not enabled");
    }

    @Override
    public void onEnable() {
        if (!bootstrapReady) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        instance = this;
        runtime = new RiftRuntime(this);
        runtime.enable();
    }

    @Override
    public void onDisable() {
        stop();
    }

    @Override
    public CompletionStage<Void> commitReload(PreUnloadReason reason) {
        stop();
        return CompletableFuture.completedFuture(null);
    }

    public RiftRuntime runtime() {
        return runtime;
    }

    private void stop() {
        if (runtime == null) {
            return;
        }
        runtime.stop();
        if (instance == this) {
            instance = null;
        }
    }
}
