package com.volmit.rift.debug;

import art.arcane.volmlib.util.diagnostics.DebugDumpContributor;
import art.arcane.volmlib.util.localization.LanguageUpstreamSync;
import com.volmit.rift.Rift;
import com.volmit.rift.hotload.RiftHotloadService;
import com.volmit.rift.storage.TrashEntry;
import com.volmit.rift.storage.WorldProfile;
import com.volmit.rift.world.RiftWorldIdentity;
import com.volmit.rift.world.WorldSnapshot;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;

public final class RiftDebugContributor implements DebugDumpContributor {
    private final Rift plugin;

    public RiftDebugContributor(Rift plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
    }

    @Override
    public Report capture() {
        RiftDebugSnapshot snapshot = captureSnapshot();
        return () -> RiftDebugReport.create(snapshot);
    }

    private RiftDebugSnapshot captureSnapshot() {
        List<RiftDebugSnapshot.PluginState> plugins = new ArrayList<>();
        for (Plugin installed : Bukkit.getPluginManager().getPlugins()) {
            PluginDescriptionFile description = installed.getDescription();
            plugins.add(new RiftDebugSnapshot.PluginState(
                    installed.getName(),
                    description.getVersion(),
                    installed.isEnabled(),
                    description.getMain(),
                    List.copyOf(description.getAuthors()),
                    description.getLoad().name(),
                    Objects.toString(description.getAPIVersion(), "unspecified"),
                    List.copyOf(description.getDepend()),
                    List.copyOf(description.getSoftDepend())
            ));
        }
        plugins.sort(Comparator.comparing(RiftDebugSnapshot.PluginState::name, String.CASE_INSENSITIVE_ORDER));

        List<RiftDebugSnapshot.WorldState> worlds = new ArrayList<>();
        for (WorldSnapshot world : plugin.runtime().worldInventory().snapshots()) {
            Optional<WorldProfile> profile = plugin.runtime().profiles().find(world.name());
            World loadedWorld = RiftWorldIdentity.findLoaded(world.name(), plugin.runtime().profiles());
            Path detectedDirectory = loadedWorld == null
                    ? plugin.runtime().worldInventory().discoveredDirectory(world.name()).orElse(null)
                    : loadedWorld.getWorldPath().toAbsolutePath().normalize();
            if (detectedDirectory == null && profile.isPresent() && !profile.get().getDirectory().isBlank()) {
                detectedDirectory = plugin.runtime().paths().worldContainer().resolve(profile.get().getDirectory()).normalize();
            }
            String detectedRelative = relativeWorldDirectory(detectedDirectory, plugin.runtime().paths().worldContainer());
            worlds.add(new RiftDebugSnapshot.WorldState(
                    world.name(), world.loaded(), world.managed(), world.presentOnDisk(), world.autoLoad(),
                    world.protectedWorld(),
                    world.environment(),
                    profile.map(WorldProfile::getWorldType)
                            .orElseGet(() -> loadedWorld == null ? "unknown" : loadedWorld.getWorldType().name()),
                    world.generator(),
                    profile.map(WorldProfile::getDirectory).orElse(""),
                    detectedRelative,
                    storageLayout(detectedRelative),
                    profile.map(WorldProfile::getDifficulty).orElse("unmanaged"),
                    profile.map(WorldProfile::getPvp).orElse("unmanaged"),
                    profile.map(WorldProfile::getGameMode).orElse("unmanaged"),
                    profile.map(WorldProfile::getFlight).orElse("unmanaged"),
                    profile.map(WorldProfile::getWeather).orElse("unmanaged"),
                    profile.map(WorldProfile::getNaturalAnimals).orElse("unmanaged"),
                    profile.map(WorldProfile::getNaturalMonsters).orElse("unmanaged"),
                    profile.map(WorldProfile::getPlayerLimit).orElse(0),
                    profile.map(WorldProfile::getTravelEntry).orElse("unmanaged"),
                    profile.map(WorldProfile::getTravelExit).orElse("unmanaged"),
                    profile.map(WorldProfile::getFirstJoinWorld).orElse(""),
                    profile.map(WorldProfile::getLoginWorld).orElse(""),
                    profile.map(WorldProfile::getGameRules).orElse(Map.of()),
                    profile.map(RiftDebugContributor::spawnPolicy).orElse("unmanaged"),
                    profile.map(RiftDebugContributor::borderPolicy).orElse("unmanaged"),
                    profile.map(WorldProfile::getAccessPermission).orElse(""),
                    profile.map(WorldProfile::getAccessDeniedMessage).orElse(""),
                    profile.map(WorldProfile::getRespawnWorld).orElse(""),
                    profile.map(WorldProfile::getTags).orElse(List.of()),
                    plugin.runtime().lifecycle().isBusy(world.name())
            ));
        }

        List<RiftDebugSnapshot.TrashState> quarantine = new ArrayList<>();
        for (TrashEntry entry : plugin.runtime().trash().all()) {
            quarantine.add(new RiftDebugSnapshot.TrashState(entry.getId(), entry.getWorldName(), entry.deletedAt()));
        }

        Map<String, Integer> worldsByEnvironment = new LinkedHashMap<>();
        for (World world : Bukkit.getWorlds()) {
            worldsByEnvironment.merge(world.getEnvironment().name(), 1, Integer::sum);
        }
        RiftHotloadService.Status hotReload = plugin.runtime().hotload().status();
        Optional<LanguageUpstreamSync.Status> languageStatus = plugin.runtime().language().upstreamStatus();

        return new RiftDebugSnapshot(
                Instant.now(),
                plugin.getDescription().getVersion(),
                Bukkit.getName(),
                Bukkit.getVersion(),
                Bukkit.getBukkitVersion(),
                Bukkit.getMinecraftVersion(),
                Bukkit.getOnlineMode(),
                Bukkit.getOnlinePlayers().size(),
                Bukkit.getMaxPlayers(),
                Bukkit.getViewDistance(),
                Bukkit.getSimulationDistance(),
                Bukkit.getDefaultGameMode().name(),
                Bukkit.isHardcore(),
                Bukkit.getAllowFlight(),
                Bukkit.hasWhitelist(),
                Bukkit.getSpawnRadius(),
                Bukkit.getIdleTimeout(),
                plugin.runtime().capabilities().isFolia() ? -1 : Bukkit.getScheduler().getPendingTasks().size(),
                Bukkit.getWorlds().size(),
                Map.copyOf(worldsByEnvironment),
                tickRates(),
                averageTickMillis(),
                plugin.runtime().capabilities().isFolia() ? "Folia" : "Paper",
                plugin.runtime().capabilities().supportsDynamicWorldLifecycle(),
                new RiftDebugSnapshot.HotReloadState(
                        hotReload.running(),
                        hotReload.generation(),
                        hotReload.polls(),
                        hotReload.successfulPolls(),
                        hotReload.failures(),
                        hotReload.lastPollEpochMillis(),
                        hotReload.lastSuccessfulPollEpochMillis(),
                        hotReload.lastFailure()
                ),
                plugin.runtime().metrics().isRunning(),
                plugin.runtime().placeholders().isRegistered(),
                Files.isWritable(plugin.runtime().paths().worldContainer()),
                plugin.runtime().language().activeLocale(),
                dataRelative(plugin.runtime().language().file().toPath()),
                plugin.runtime().language().availableLocales(),
                plugin.runtime().language().sourceDescription(),
                languageStatus.flatMap(LanguageUpstreamSync.Status::revision).orElse("not checked"),
                languageStatus.map(LanguageUpstreamSync.Status::checkedMillis).orElse(0L),
                languageLastError(languageStatus),
                plugin.runtime().profiles().all().size(),
                plugin.runtime().worldInventory().discoverWorldDirectories().size(),
                "shared debug command",
                plugin.runtime().config().get(),
                List.copyOf(plugins),
                List.copyOf(worlds),
                List.copyOf(quarantine),
                plugin.getDataFolder().toPath().toAbsolutePath().normalize(),
                plugin.runtime().paths().worldContainer(),
                codeSource()
        );
    }

    private String languageLastError(Optional<LanguageUpstreamSync.Status> status) {
        Optional<Throwable> failure = plugin.runtime().language().sourceFailure();
        if (failure.isPresent()) {
            return failure.get().getClass().getSimpleName() + ": "
                    + Objects.toString(failure.get().getMessage(), "no message");
        }
        return status.flatMap(LanguageUpstreamSync.Status::lastError).orElse("none");
    }

    private static String spawnPolicy(WorldProfile profile) {
        if (!profile.isCustomSpawn()) {
            return "INHERIT";
        }
        return profile.getSpawnX() + "," + profile.getSpawnY() + "," + profile.getSpawnZ()
                + " yaw=" + profile.getSpawnYaw();
    }

    private static String borderPolicy(WorldProfile profile) {
        if (!profile.isManagedBorder()) {
            return "INHERIT";
        }
        return "size=" + profile.getBorderSize()
                + " center=" + profile.getBorderCenterX() + "," + profile.getBorderCenterZ()
                + " warningDistance=" + profile.getBorderWarningDistance()
                + " warningTime=" + profile.getBorderWarningTime()
                + " damage=" + profile.getBorderDamageAmount()
                + " buffer=" + profile.getBorderDamageBuffer();
    }

    private Path dataRelative(Path file) {
        Path dataFolder = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path normalized = file.toAbsolutePath().normalize();
        return normalized.startsWith(dataFolder) ? dataFolder.relativize(normalized) : normalized.getFileName();
    }

    private static String relativeWorldDirectory(Path directory, Path worldContainer) {
        if (directory == null) {
            return "";
        }
        Path normalizedContainer = worldContainer.toAbsolutePath().normalize();
        Path normalizedDirectory = directory.toAbsolutePath().normalize();
        if (!normalizedDirectory.startsWith(normalizedContainer)) {
            return RiftDebugSnapshot.OUTSIDE_WORLD_CONTAINER;
        }
        return normalizedContainer.relativize(normalizedDirectory).toString().replace('\\', '/');
    }

    private static String storageLayout(String relativeDirectory) {
        if (relativeDirectory.isBlank()) {
            return "not detected";
        }
        String normalized = relativeDirectory.replace('\\', '/');
        String lowercase = normalized.toLowerCase(Locale.ROOT);
        if (lowercase.contains("/dimensions/rift/")) {
            return "Rift namespaced dimension";
        }
        if (lowercase.contains("/dimensions/minecraft/")) {
            return "Minecraft namespaced dimension";
        }
        if (lowercase.contains("/dimensions/")) {
            return "other namespaced dimension";
        }
        return "unrecognized Paper dimension storage";
    }

    private Path codeSource() {
        try {
            if (plugin.getClass().getProtectionDomain().getCodeSource() == null) {
                return null;
            }
            File source = new File(plugin.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
            return source.toPath().toAbsolutePath().normalize();
        } catch (URISyntaxException | RuntimeException exception) {
            plugin.getLogger().log(Level.FINE, "Unable to resolve the Rift code source for diagnostics", exception);
            return null;
        }
    }

    private static String tickRates() {
        try {
            double[] rates = Bukkit.getTPS();
            if (rates.length < 3) {
                return "unavailable";
            }
            return String.format(Locale.ROOT, "%.2f, %.2f, %.2f", rates[0], rates[1], rates[2]);
        } catch (RuntimeException exception) {
            return "unavailable";
        }
    }

    private static String averageTickMillis() {
        try {
            return String.format(Locale.ROOT, "%.3f ms", Bukkit.getAverageTickTime());
        } catch (RuntimeException exception) {
            return "unavailable";
        }
    }
}
