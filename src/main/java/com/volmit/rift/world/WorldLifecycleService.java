package com.volmit.rift.world;

import art.arcane.volmlib.util.config.ConfigJson;
import art.arcane.volmlib.util.localization.MessageArgs;
import art.arcane.volmlib.util.scheduling.FoliaScheduler;
import com.volmit.rift.Rift;
import com.volmit.rift.config.RiftConfig;
import com.volmit.rift.config.RiftConfigManager;
import com.volmit.rift.feedback.RiftFeedbackService;
import com.volmit.rift.localization.RiftLocalization;
import com.volmit.rift.localization.RiftMessages;
import com.volmit.rift.storage.RiftPaths;
import com.volmit.rift.storage.TrashEntry;
import com.volmit.rift.storage.TrashStore;
import com.volmit.rift.storage.WorldDirectoryResolver;
import com.volmit.rift.storage.WorldNamePolicy;
import com.volmit.rift.storage.WorldProfile;
import com.volmit.rift.storage.WorldProfileStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class WorldLifecycleService {
    private static final int MOVE_ATTEMPTS = 10;
    private static final long MOVE_RETRY_MILLIS = 100L;
    private static final DateTimeFormatter TRASH_ID_TIME = DateTimeFormatter
            .ofPattern("yyyyMMdd'T'HHmmssSSS'Z'")
            .withZone(ZoneOffset.UTC);

    private final Rift plugin;
    private final RiftConfigManager config;
    private final RiftLocalization language;
    private final RiftPaths paths;
    private final WorldNamePolicy names;
    private final WorldDirectoryResolver directories;
    private final WorldProfileStore profiles;
    private final TrashStore trash;
    private final PlatformCapabilities capabilities;
    private final WorldInventory inventory;
    private final RiftFeedbackService feedback;
    private final WorldPolicyService policies;
    private final RiftWorldCreatorFactory worldCreators;
    private final WorldOperationLocks locks = new WorldOperationLocks();
    private final DeleteConfirmationService confirmations = new DeleteConfirmationService();
    private final TeleportService teleports;

    public WorldLifecycleService(
            Rift plugin,
            RiftConfigManager config,
            RiftLocalization language,
            RiftPaths paths,
            WorldNamePolicy names,
            WorldDirectoryResolver directories,
            WorldProfileStore profiles,
            TrashStore trash,
            PlatformCapabilities capabilities,
            WorldInventory inventory,
            RiftFeedbackService feedback,
            WorldPolicyService policies
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.config = Objects.requireNonNull(config, "config");
        this.language = Objects.requireNonNull(language, "language");
        this.paths = Objects.requireNonNull(paths, "paths");
        this.names = Objects.requireNonNull(names, "names");
        this.directories = Objects.requireNonNull(directories, "directories");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.trash = Objects.requireNonNull(trash, "trash");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities");
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.feedback = Objects.requireNonNull(feedback, "feedback");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.worldCreators = new RiftWorldCreatorFactory(directories);
        this.teleports = new TeleportService(plugin);
    }

    public void loadManagedAtStartup() {
        ManagedWorldStartupReconciler reconciler = new ManagedWorldStartupReconciler(
                new ManagedWorldStartupReconciler.Options(
                        plugin.getLogger(),
                        directories,
                        profiles,
                        inventory,
                        name -> RiftWorldIdentity.findLoaded(name, profiles) != null
                )
        );
        List<WorldProfile> availableProfiles = reconciler.reconcile();
        if (!config.get().isAutoLoadManagedWorlds()) {
            return;
        }
        if (!capabilities.supportsDynamicWorldLifecycle()) {
            plugin.getLogger().warning("Managed-world startup loading is disabled on Folia because dynamic world loading is unsupported");
            return;
        }
        for (WorldProfile profile : availableProfiles) {
            if (!profile.isAutoLoad() || RiftWorldIdentity.findLoaded(profile) != null) {
                continue;
            }
            try {
                World world = createWorld(profile);
                if (world == null) {
                    throw new IOException("Bukkit returned no world");
                }
                verbose("Loaded managed world " + profile.getName() + " during startup");
            } catch (Throwable exception) {
                plugin.getLogger().log(Level.SEVERE, "Unable to load managed world " + profile.getName() + " during startup", exception);
            }
        }
    }

    public void create(
            CommandSender sender,
            String name,
            World.Environment environment,
            String generator,
            String seedText,
            WorldType type
    ) {
        queueDynamic(sender, name, "create", () -> {
            String validName = validName(name);
            if (RiftWorldIdentity.findAnyLoaded(validName) != null
                    || directories.exists(validName)
                    || profiles.find(validName).isPresent()) {
                language.send(sender, RiftMessages.WORLD_ALREADY_EXISTS, worldArg(validName));
                return;
            }
            requireGenerator(generator);
            OptionalLong seed = parseSeed(seedText);
            WorldCreator creator = worldCreators.forNewWorld(validName)
                    .environment(Objects.requireNonNull(environment, "environment"))
                    .type(Objects.requireNonNull(type, "type"));
            applyGenerator(creator, generator);
            if (seed.isPresent()) {
                creator.seed(seed.getAsLong());
            }
            World world = creator.createWorld();
            if (world == null) {
                throw new IOException("Bukkit returned no world");
            }
            try {
                profiles.save(profileFromWorld(validName, world, generator, type, true));
                policies.apply(world);
            } catch (IOException exception) {
                Bukkit.unloadWorld(world, true);
                throw exception;
            }
            inventory.markPresent(validName);
            language.send(sender, RiftMessages.CREATED, worldArg(validName));
            feedback.world(sender, "Created", validName);
        });
    }

    public void importWorld(CommandSender sender, String name, String generator, boolean autoLoad) {
        queueDynamic(sender, name, "import", () -> {
            String validName = validName(name);
            if (profiles.find(validName).isPresent()) {
                throw new WorldOperationRefused("world is already managed");
            }
            requireGenerator(generator);
            World world = RiftWorldIdentity.findLoaded(validName, profiles);
            boolean loadedHere = false;
            if (world == null) {
                Path directory = directories.require(validName);
                WorldCreator creator = worldCreators.forStoredWorld(validName, directory);
                applyGenerator(creator, generator);
                world = creator.createWorld();
                loadedHere = true;
            }
            if (world == null) {
                throw new IOException("Bukkit returned no world");
            }
            try {
                profiles.save(profileFromWorld(validName, world, generator, WorldType.NORMAL, autoLoad));
                policies.apply(world);
            } catch (IOException exception) {
                if (loadedHere) {
                    Bukkit.unloadWorld(world, true);
                }
                throw exception;
            }
            inventory.markPresent(validName);
            language.send(sender, RiftMessages.IMPORTED, worldArg(validName));
            feedback.world(sender, "Imported", validName);
        });
    }

    public void load(CommandSender sender, String name, String generator) {
        queueDynamic(sender, name, "load", () -> {
            String validName = validName(name);
            if (RiftWorldIdentity.findLoaded(validName, profiles) != null) {
                throw new WorldOperationRefused("world is already loaded");
            }
            WorldProfile profile = profiles.find(validName).orElse(null);
            World world;
            if (profile == null) {
                Path directory = directories.require(validName);
                requireGenerator(generator);
                WorldCreator creator = worldCreators.forStoredWorld(validName, directory);
                applyGenerator(creator, generator);
                world = creator.createWorld();
            } else {
                world = createWorld(profile);
            }
            if (world == null) {
                throw new IOException("Bukkit returned no world");
            }
            inventory.markPresent(validName);
            language.send(sender, RiftMessages.LOADED, worldArg(validName));
            feedback.world(sender, "Loaded", validName);
        });
    }

    public void unload(CommandSender sender, String name, boolean save) {
        queueDynamic(sender, name, "unload", () -> {
            World world = requireLoaded(name);
            String logicalName = RiftWorldIdentity.logicalName(world, profiles);
            unloadWorld(world, save);
            language.send(sender, RiftMessages.UNLOADED, worldArg(logicalName));
            feedback.world(sender, "Unloaded", logicalName);
        });
    }

    public void delete(CommandSender sender, String name) {
        delete(sender, name, false);
    }

    /** The world browser confirms on its own screen, so it skips the repeat-the-command step. */
    public void deleteConfirmed(CommandSender sender, String name) {
        delete(sender, name, true);
    }

    private void delete(CommandSender sender, String name, boolean confirmed) {
        String validName;
        try {
            validName = validName(name);
        } catch (WorldOperationRefused refused) {
            fail(sender, "delete", Objects.requireNonNullElse(name, ""), refused);
            return;
        }
        RiftConfig current = config.get();
        if (!current.isAllowWorldDeletion()) {
            fail(sender, "delete", validName, new WorldOperationRefused("world quarantine is disabled in config.toml"));
            return;
        }
        if (!confirmed && !confirmations.confirm(sender.getName(), validName, current.getDeleteConfirmationSeconds())) {
            language.send(sender, RiftMessages.DELETE_CONFIRM, MessageArgs.builder()
                    .untrusted("world", validName)
                    .untrusted("seconds", current.getDeleteConfirmationSeconds())
                    .build());
            return;
        }
        queueDynamic(sender, validName, "delete", () -> quarantine(sender, validName));
    }

    public void restore(CommandSender sender, String id) {
        TrashEntry entry = trash.find(id).orElse(null);
        if (entry == null) {
            fail(sender, "restore", Objects.requireNonNullElse(id, ""), new WorldOperationRefused("quarantine entry does not exist or is invalid"));
            return;
        }
        queueDynamic(sender, entry.getWorldName(), "restore", () -> restore(sender, entry));
    }

    public void unmanage(CommandSender sender, String name) {
        WorldProfile profile = profiles.find(name).orElse(null);
        if (profile == null) {
            fail(sender, "unmanage", Objects.requireNonNullElse(name, ""), new WorldOperationRefused("world is not managed"));
            return;
        }
        if (profile.isProtectedWorld()) {
            fail(sender, "unmanage", profile.getName(), new WorldOperationRefused("world profile is protected from unmanage"));
            return;
        }
        boolean loaded = RiftWorldIdentity.findLoaded(profile) != null;
        queueIo(sender, profile.getName(), "unmanage", () -> {
            WorldProfile active = profiles.find(profile.getName())
                    .orElseThrow(() -> new WorldOperationRefused("world is no longer managed"));
            if (active.isProtectedWorld()) {
                throw new WorldOperationRefused("world profile is protected from unmanage");
            }
            if (profiles.retire(active.getName()).isEmpty()) {
                throw new IOException("managed profile file does not exist");
            }
            policies.forget(active.getName());
            language.send(sender, loaded ? RiftMessages.UNMANAGED_LOADED : RiftMessages.UNMANAGED_UNLOADED,
                    worldArg(active.getName()));
            feedback.world(sender, "Unmanaged", active.getName());
        });
    }

    public void check(CommandSender sender, String name, Consumer<WorldCheck> completion) {
        try {
            completion.accept(inspect(name));
        } catch (Throwable exception) {
            fail(sender, "check", Objects.requireNonNullElse(name, ""), exception);
        }
    }

    public void checkAll(CommandSender sender, List<WorldSnapshot> worlds, Consumer<Map<String, WorldCheck>> completion) {
        Map<String, WorldCheck> results = new LinkedHashMap<>();
        for (WorldSnapshot snapshot : worlds) {
            try {
                results.put(snapshot.name(), inspect(snapshot));
            } catch (IOException | RuntimeException exception) {
                fail(sender, "check", snapshot.name(), exception);
            }
        }
        completion.accept(Collections.unmodifiableMap(results));
    }

    public void setAutoLoad(CommandSender sender, String name, boolean enabled) {
        updateProfile(sender, name, "auto-load", profile -> profile.setAutoLoad(enabled), String.valueOf(enabled));
    }

    public void setProtected(CommandSender sender, String name, boolean enabled) {
        if (!enabled && isPrimary(name)) {
            fail(sender, "protect", name, new WorldOperationRefused("primary world protection cannot be disabled"));
            return;
        }
        updateProfile(sender, name, "protected", profile -> profile.setProtectedWorld(enabled), String.valueOf(enabled));
    }

    public void teleport(CommandSender sender, Player player, String worldName) {
        World world = RiftWorldIdentity.findLoaded(worldName, profiles);
        if (world == null) {
            fail(sender, "teleport", worldName, new WorldOperationRefused("world is not loaded"));
            return;
        }
        String logicalName = RiftWorldIdentity.logicalName(world, profiles);
        teleports.teleport(player, world.getSpawnLocation(), success -> {
            if (success) {
                language.send(sender, RiftMessages.TELEPORTED, MessageArgs.builder()
                        .untrusted("player", player.getName())
                        .untrusted("world", logicalName)
                        .build());
                feedback.teleport(player, logicalName);
            } else {
                fail(sender, "teleport", worldName, new IOException("server rejected the teleport"));
            }
        });
    }

    public Set<String> configuredGenerators() {
        Set<String> generators = new LinkedHashSet<>();
        generators.add("vanilla");
        generators.add("void");
        for (WorldProfile profile : profiles.all()) {
            if (!profile.getGenerator().isBlank()) {
                generators.add(profile.getGenerator());
            }
        }
        return Collections.unmodifiableSet(generators);
    }

    public boolean isBusy(String worldName) {
        return locks.isActive(worldName);
    }

    public int activeOperationCount() {
        return locks.activeCount();
    }

    public void close() {
        confirmations.clear();
    }

    private WorldCheck inspect(String name) throws IOException {
        String validName = validName(name);
        WorldSnapshot snapshot = inventory.find(validName)
                .orElseThrow(() -> new WorldOperationRefused("world is not loaded, managed, or present on disk"));
        return inspect(snapshot);
    }

    private WorldCheck inspect(WorldSnapshot snapshot) throws IOException {
        World world = RiftWorldIdentity.findLoaded(snapshot.name(), profiles);
        WorldProfile profile = profiles.find(snapshot.name()).orElse(null);
        Path storagePath = resolveStoragePath(snapshot, world, profile);
        String worldKey = world == null
                ? directories.worldKey(storagePath, snapshot.name()).toString()
                : world.getKey().toString();
        String generator = snapshot.generator().isBlank() ? "vanilla" : snapshot.generator();
        boolean generatorAvailable = generatorAvailable(generator);
        boolean writable = Files.isDirectory(storagePath, LinkOption.NOFOLLOW_LINKS)
                && Files.isWritable(storagePath);
        boolean primaryWorld = world != null ? RiftWorldIdentity.isPrimary(world) : profile != null && isPrimary(profile);
        boolean operationActive = isBusy(snapshot.name());
        boolean ready = snapshot.presentOnDisk()
                && generatorAvailable
                && writable
                && !operationActive;
        return new WorldCheck(
                snapshot.name(),
                worldKey,
                storagePath,
                directories.storageLayout(storagePath),
                snapshot.loaded(),
                snapshot.managed(),
                snapshot.presentOnDisk(),
                snapshot.autoLoad(),
                snapshot.protectedWorld(),
                primaryWorld,
                operationActive,
                world == null ? 0 : world.getPlayers().size(),
                snapshot.environment(),
                generator,
                generatorAvailable,
                writable,
                ready
        );
    }

    private Path resolveStoragePath(WorldSnapshot snapshot, World world, WorldProfile profile) throws IOException {
        if (world != null) {
            return world.getWorldPath().toAbsolutePath().normalize();
        }
        if (profile != null) {
            Optional<Path> stored = directories.find(profile);
            return stored.isPresent() ? stored.get() : directories.restoreTarget(profile);
        }
        return inventory.discoveredDirectory(snapshot.name())
                .orElseThrow(() -> new IOException("world storage path could not be resolved"));
    }

    private void quarantine(CommandSender sender, String name) throws Exception {
        WorldProfile profile = profiles.find(name).orElseThrow(() -> new WorldOperationRefused("only managed worlds can be quarantined"));
        requireMutable(profile, "delete");
        World loaded = RiftWorldIdentity.findLoaded(profile);
        Path source = loaded == null
                ? directories.require(profile)
                : loaded.getWorldPath().toAbsolutePath().normalize();
        WorldProfile storedProfile = copyProfile(profile);
        storedProfile.setDirectory(directories.relative(source, profile.getName()));
        if (loaded != null) {
            unloadWorld(loaded, true);
        }
        Files.createDirectories(paths.quarantineDirectory());
        String id = TRASH_ID_TIME.format(Instant.now()) + "-" + profile.getName();
        Path destination = paths.quarantineDirectory().resolve(id);
        if (Files.exists(destination)) {
            throw new IOException("quarantine id already exists: " + id);
        }
        TrashEntry entry = TrashEntry.from(id, storedProfile);
        moveDirectory(source, destination);
        boolean manifestSaved = false;
        try {
            trash.save(entry);
            manifestSaved = true;
            profiles.delete(profile.getName());
            policies.forget(profile.getName());
        } catch (Throwable failure) {
            boolean rolledBack = rollbackMove(destination, source, "quarantine " + profile.getName());
            if (rolledBack) {
                try {
                    profiles.save(storedProfile);
                } catch (Throwable cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
                if (manifestSaved) {
                    try {
                        trash.delete(id);
                    } catch (Throwable cleanupFailure) {
                        failure.addSuppressed(cleanupFailure);
                    }
                }
            }
            throw failure;
        }
        language.send(sender, RiftMessages.QUARANTINED, MessageArgs.builder()
                .untrusted("world", profile.getName())
                .untrusted("id", id)
                .build());
        inventory.markAbsent(profile.getName());
        feedback.world(sender, "Quarantined", profile.getName());
    }

    private void restore(CommandSender sender, TrashEntry entry) throws Exception {
        String name = validName(entry.getWorldName());
        Path source = paths.quarantineDirectory().resolve(entry.getId()).toAbsolutePath().normalize();
        if (!paths.quarantineDirectory().toAbsolutePath().normalize().equals(source.getParent())) {
            throw new IOException("quarantine path escapes its directory");
        }
        if (!isQuarantinedWorldDirectory(source)) {
            throw new IOException("quarantined world directory is missing or invalid");
        }
        WorldProfile restoredProfile = entry.toProfile();
        Path destination = directories.restoreTarget(restoredProfile);
        if (Files.exists(destination) || directories.exists(name)
                || profiles.find(name).isPresent() || RiftWorldIdentity.findAnyLoaded(name) != null) {
            throw new WorldOperationRefused("restore target already exists");
        }
        Files.createDirectories(destination.getParent());
        moveDirectory(source, destination);
        boolean profileSaved = false;
        try {
            profiles.save(restoredProfile);
            profileSaved = true;
            trash.delete(entry.getId());
        } catch (Throwable failure) {
            boolean rolledBack = rollbackMove(destination, source, "restore " + name);
            if (rolledBack && profileSaved) {
                try {
                    profiles.delete(name);
                } catch (Throwable cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }
        language.send(sender, RiftMessages.RESTORED, MessageArgs.builder()
                .untrusted("world", name)
                .untrusted("id", entry.getId())
                .build());
        inventory.markPresent(name);
        feedback.world(sender, "Restored", name);
    }

    private void updateProfile(
            CommandSender sender,
            String name,
            String setting,
            Consumer<WorldProfile> mutation,
            String value
    ) {
        queueIo(sender, name, setting, () -> {
            WorldProfile candidate = profiles.update(name, mutation);
            language.send(sender, RiftMessages.PROFILE_UPDATED, MessageArgs.builder()
                    .untrusted("setting", setting)
                    .untrusted("world", candidate.getName())
                    .untrusted("value", value)
                    .build());
        });
    }

    private World createWorld(WorldProfile profile) throws IOException {
        Path directory = directories.require(profile);
        requireGenerator(profile.getGenerator());
        WorldCreator creator = worldCreators.forStoredWorld(profile.getName(), directory)
                .environment(profile.environment())
                .type(profile.type())
                .seed(profile.getSeed());
        applyGenerator(creator, profile.getGenerator());
        World world = creator.createWorld();
        if (world != null) {
            persistDirectory(profile, world);
            policies.apply(world);
        }
        return world;
    }

    private WorldProfile profileFromWorld(
            String logicalName,
            World world,
            String generator,
            WorldType type,
            boolean autoLoad
    ) throws IOException {
        WorldProfile profile = WorldProfile.fromWorld(logicalName, world, generator, type, autoLoad);
        profile.setDirectory(directories.relative(world.getWorldPath(), logicalName));
        return profile;
    }

    private void persistDirectory(WorldProfile profile, World world) throws IOException {
        String directory = directories.relative(world.getWorldPath(), profile.getName());
        if (directory.equals(profile.getDirectory())) {
            return;
        }
        profiles.update(profile.getName(), candidate -> candidate.setDirectory(directory));
    }

    private static WorldProfile copyProfile(WorldProfile profile) {
        return ConfigJson.fromJson(ConfigJson.toJson(profile, false), WorldProfile.class);
    }

    private static boolean isQuarantinedWorldDirectory(Path directory) {
        if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        return Files.isRegularFile(directory.resolve("level.dat"), LinkOption.NOFOLLOW_LINKS)
                || Files.isDirectory(directory.resolve("region"), LinkOption.NOFOLLOW_LINKS)
                || Files.isRegularFile(directory.resolve("paper-world.yml"), LinkOption.NOFOLLOW_LINKS);
    }

    private void unloadWorld(World world, boolean save) throws IOException {
        WorldProfile profile = RiftWorldIdentity.profile(world, profiles).orElse(null);
        if (profile != null) {
            requireMutable(profile, "unload");
        }
        if (RiftWorldIdentity.isPrimary(world)) {
            throw new WorldOperationRefused("the server's overworld, nether, and end cannot be unloaded while it runs");
        }
        World evacuation = evacuationWorld();
        if (evacuation.equals(world)) {
            throw new WorldOperationRefused("configured evacuation world cannot be unloaded");
        }
        Location destination = evacuation.getSpawnLocation();
        for (Player player : List.copyOf(world.getPlayers())) {
            if (!policies.moveOutOfUnloadingWorld(player, world, destination)) {
                throw new IOException("could not evacuate player " + player.getName()
                        + ": no loaded world they can access accepted the move");
            }
        }
        if (save) {
            world.save();
        }
        if (!Bukkit.unloadWorld(world, save)) {
            throw new IOException("Bukkit rejected the world unload");
        }
    }

    private World evacuationWorld() throws IOException {
        RiftConfig current = config.get();
        if (!current.getEvacuationWorld().isBlank()) {
            World configured = RiftWorldIdentity.findLoaded(current.getEvacuationWorld(), profiles);
            if (configured == null) {
                throw new WorldOperationRefused("configured evacuation world is not loaded: " + current.getEvacuationWorld());
            }
            return configured;
        }
        List<World> worlds = Bukkit.getWorlds();
        if (worlds.isEmpty()) {
            throw new IOException("server has no loaded evacuation world");
        }
        return worlds.get(0);
    }

    private void requireMutable(WorldProfile profile, String operation) throws IOException {
        if (profile.isProtectedWorld()) {
            throw new WorldOperationRefused("world profile is protected from " + operation);
        }
        if (isPrimary(profile)) {
            throw new WorldOperationRefused("the server's overworld, nether, and end are protected from " + operation);
        }
    }

    private boolean isPrimary(WorldProfile profile) {
        World loaded = RiftWorldIdentity.findLoaded(profile);
        if (loaded != null) {
            return RiftWorldIdentity.isPrimary(loaded);
        }
        return RiftWorldIdentity.recordedKey(profile).map(RiftWorldIdentity::isPrimaryKey).orElse(false);
    }

    private boolean isPrimary(String name) {
        Optional<WorldProfile> profile = profiles.find(name);
        if (profile.isPresent()) {
            return isPrimary(profile.get());
        }
        return RiftWorldIdentity.isPrimary(RiftWorldIdentity.findLoaded(name, profiles));
    }

    private String validName(String name) throws WorldOperationRefused {
        try {
            return names.requireValid(name);
        } catch (IllegalArgumentException exception) {
            throw new WorldOperationRefused(exception.getMessage());
        }
    }

    private World requireLoaded(String name) throws IOException {
        String validName = validName(name);
        World world = RiftWorldIdentity.findLoaded(validName, profiles);
        if (world == null) {
            throw new WorldOperationRefused("world is not loaded");
        }
        return world;
    }

    private void requireGenerator(String generator) throws IOException {
        if (isVanilla(generator) || isVoid(generator)) {
            return;
        }
        String value = generator.trim();
        String owner = value.contains(":") ? value.substring(0, value.indexOf(':')) : value;
        Plugin generatorPlugin = Bukkit.getPluginManager().getPlugin(owner);
        if (generatorPlugin == null || !generatorPlugin.isEnabled()) {
            throw new WorldOperationRefused("generator plugin is not enabled: " + owner);
        }
    }

    private boolean generatorAvailable(String generator) {
        if (isVanilla(generator) || isVoid(generator)) {
            return true;
        }
        String value = generator.trim();
        String owner = value.contains(":") ? value.substring(0, value.indexOf(':')) : value;
        Plugin generatorPlugin = Bukkit.getPluginManager().getPlugin(owner);
        return generatorPlugin != null && generatorPlugin.isEnabled();
    }

    private static boolean isVanilla(String generator) {
        return generator == null || generator.isBlank()
                || generator.equalsIgnoreCase("vanilla")
                || generator.equalsIgnoreCase("normal");
    }

    private static boolean isVoid(String generator) {
        return generator != null && generator.trim().equalsIgnoreCase("void");
    }

    private static void applyGenerator(WorldCreator creator, String generator) {
        if (isVanilla(generator)) {
            return;
        }
        if (isVoid(generator)) {
            creator.generator(VoidChunkGenerator.instance());
            return;
        }
        creator.generator(generator.trim());
    }

    private static OptionalLong parseSeed(String value) throws IOException {
        if (value == null || value.isBlank() || value.equalsIgnoreCase("random")) {
            return OptionalLong.empty();
        }
        try {
            return OptionalLong.of(Long.parseLong(value.trim()));
        } catch (NumberFormatException exception) {
            throw new WorldOperationRefused("seed must be 'random' or a signed 64-bit integer");
        }
    }

    private void queueDynamic(CommandSender sender, String worldName, String operation, ThrowingOperation task) {
        if (!capabilities.supportsDynamicWorldLifecycle()) {
            language.send(sender, RiftMessages.FOLIA_LIMIT, MessageArgs.builder().untrusted("operation", operation).build());
            return;
        }
        queue(sender, worldName, operation, task, false);
    }

    private void queueIo(CommandSender sender, String worldName, String operation, ThrowingOperation task) {
        queue(sender, worldName, operation, task, true);
    }

    private void queue(CommandSender sender, String worldName, String operation, ThrowingOperation task, boolean async) {
        String identity = worldName == null ? "" : worldName;
        if (!locks.acquire(identity)) {
            fail(sender, operation, identity, new WorldOperationRefused("another Rift operation is already active for this world"));
            return;
        }
        language.send(sender, RiftMessages.OPERATION_QUEUED, MessageArgs.builder()
                .untrusted("operation", operation)
                .untrusted("world", identity)
                .build());
        Runnable runnable = () -> {
            try {
                task.run();
                if (!FoliaScheduler.runAsync(plugin, inventory::refreshDiskSnapshot)) {
                    plugin.getLogger().warning("Unable to schedule the world inventory refresh after " + operation);
                }
            } catch (Throwable exception) {
                fail(sender, operation, identity, exception);
            } finally {
                locks.release(identity);
            }
        };
        boolean scheduled = async
                ? FoliaScheduler.runAsync(plugin, runnable)
                : FoliaScheduler.runGlobal(plugin, runnable);
        if (!scheduled) {
            locks.release(identity);
            fail(sender, operation, identity, new IOException("scheduler rejected the operation"));
        }
    }

    private void fail(CommandSender sender, String operation, String world, Throwable exception) {
        String reason = exception.getMessage() == null || exception.getMessage().isBlank()
                ? exception.getClass().getSimpleName()
                : exception.getMessage();
        if (exception instanceof WorldOperationRefused) {
            plugin.getLogger().info("Rift " + operation + " refused for " + world + ": " + reason);
        } else {
            plugin.getLogger().log(Level.SEVERE, "Rift " + operation + " failed for " + world, exception);
        }
        language.send(sender, RiftMessages.OPERATION_FAILED, MessageArgs.builder()
                .untrusted("operation", operation)
                .untrusted("world", world)
                .untrusted("reason", reason)
                .build());
        feedback.failure(sender, operation, world);
    }

    private void verbose(String message) {
        if (config.get().isVerbose()) {
            plugin.getLogger().info(message);
        }
    }

    private boolean rollbackMove(Path source, Path target, String context) {
        try {
            if (Files.exists(source) && !Files.exists(target)) {
                moveDirectory(source, target);
            }
            return Files.exists(target) && !Files.exists(source);
        } catch (IOException rollbackFailure) {
            plugin.getLogger().log(Level.SEVERE, "Failed to roll back Rift " + context, rollbackFailure);
            return false;
        }
    }

    /**
     * Windows can keep a just-unloaded world's files open for a moment, which makes the rename fail
     * with access denied. Retry briefly before giving up; other failures are reported at once.
     */
    static void moveDirectory(Path source, Path target) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                moveOnce(source, target);
                return;
            } catch (AccessDeniedException exception) {
                if (attempt >= MOVE_ATTEMPTS) {
                    throw exception;
                }
                try {
                    Thread.sleep(MOVE_RETRY_MILLIS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw exception;
                }
            }
        }
    }

    private static void moveOnce(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, target);
        }
    }

    private static MessageArgs worldArg(String world) {
        return MessageArgs.builder().untrusted("world", world).build();
    }

    @FunctionalInterface
    private interface ThrowingOperation {
        void run() throws Exception;
    }
}
