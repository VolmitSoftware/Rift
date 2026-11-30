package com.volmit.rift.command;

import art.arcane.volmlib.util.director.annotations.Director;
import art.arcane.volmlib.util.director.annotations.Param;
import art.arcane.volmlib.util.localization.MessageArgs;
import art.arcane.volmlib.util.localization.TextKey;
import com.volmit.rift.Rift;
import com.volmit.rift.localization.RiftMessages;
import com.volmit.rift.storage.WorldProfile;
import com.volmit.rift.world.WorldPolicyService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Director(name = "policy", description = "Inspect and edit per-world policies", descriptionKey = "rift.command.policy")
public final class RiftPolicyCommands {
    private final Rift plugin;
    private final WorldPolicyService policies;

    public RiftPolicyCommands(Rift plugin) {
        this.plugin = plugin;
        this.policies = plugin.runtime().worldPolicies();
    }

    @Director(name = "show", description = "Show the active policy profile for a managed world", descriptionKey = "rift.command.policy_show")
    public void show(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        if (allowed(sender)) {
            policies.show(sender, name);
        }
    }

    @Director(name = "edit", description = "Open the world-policy editor", descriptionKey = "rift.command.policy_edit")
    public void edit(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", defaultValue = "all", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        if (!allowed(sender)) {
            return;
        }
        if (sender instanceof Player player) {
            plugin.runtime().policyMenu().open(player, name);
        } else {
            plugin.runtime().language().send(sender, RiftMessages.PLAYER_ONLY);
        }
    }

    @Director(name = "difficulty", description = "Set PEACEFUL, EASY, NORMAL, HARD, or INHERIT", descriptionKey = "rift.command.policy_difficulty")
    public void difficulty(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "Difficulty or INHERIT", descriptionKey = "rift.parameter.policy_difficulty") String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_DIFFICULTY, () -> policies.setDifficulty(sender, name, value));
    }

    @Director(name = "pvp", description = "Set ALLOW, DENY, or INHERIT", descriptionKey = "rift.command.policy_pvp")
    public void pvp(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "ALLOW, DENY, or INHERIT", descriptionKey = "rift.parameter.policy_pvp") String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_PVP, () -> policies.setPvp(sender, name, value));
    }

    @Director(name = "gamerule", description = "Set a game rule value or stop managing it with INHERIT", descriptionKey = "rift.command.policy_gamerule")
    public void gameRule(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "rule", description = "Minecraft game-rule name", descriptionKey = "rift.parameter.game_rule") String rule,
            @Param(name = "value", description = "Rule value or INHERIT", descriptionKey = "rift.parameter.game_rule_value") String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_GAME_RULES, () -> policies.setGameRule(sender, name, rule, value));
    }

    @Director(name = "gamemode", description = "Set the game mode on entry, join, and respawn", descriptionKey = "rift.command.policy_game_mode")
    public void gameMode(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "Game mode or INHERIT", descriptionKey = "rift.parameter.policy_game_mode", customHandler = GameModeChoice.class) String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_GAME_MODE, () -> policies.setGameMode(sender, name, value));
    }

    @Director(name = "flight", description = "Control flight in survival and adventure modes", descriptionKey = "rift.command.policy_flight")
    public void flight(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "ALLOW, DENY, or INHERIT", descriptionKey = "rift.parameter.policy_pvp", customHandler = PermissionChoice.class) String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_FLIGHT, () -> policies.setFlight(sender, name, value));
    }

    @Director(name = "weather", description = "Lock clear, rain, or thunder, or stop managing weather", descriptionKey = "rift.command.policy_weather")
    public void weather(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "CLEAR, RAIN, THUNDER, or INHERIT", descriptionKey = "rift.parameter.policy_weather", customHandler = WeatherChoice.class) String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_WEATHER, () -> policies.setWeather(sender, name, value));
    }

    @Director(name = "natural-animals", description = "Control natural animal spawns", descriptionKey = "rift.command.policy_natural_animals")
    public void naturalAnimals(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "ALLOW, DENY, or INHERIT", descriptionKey = "rift.parameter.policy_pvp", customHandler = PermissionChoice.class) String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_NATURAL_ANIMALS, () -> policies.setNaturalAnimals(sender, name, value));
    }

    @Director(name = "natural-monsters", description = "Control natural monster spawns", descriptionKey = "rift.command.policy_natural_monsters")
    public void naturalMonsters(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "ALLOW, DENY, or INHERIT", descriptionKey = "rift.parameter.policy_pvp", customHandler = PermissionChoice.class) String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_NATURAL_MONSTERS, () -> policies.setNaturalMonsters(sender, name, value));
    }

    @Director(name = "player-limit", description = "Limit players entering this world; 0 means unlimited", descriptionKey = "rift.command.policy_player_limit")
    public void playerLimit(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "Maximum players, or 0 for unlimited", descriptionKey = "rift.parameter.player_limit") int value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_PLAYER_LIMIT, () -> policies.setPlayerLimit(sender, name, value));
    }

    @Director(name = "travel-entry", description = "Control travel into this world from other worlds", descriptionKey = "rift.command.policy_travel_entry")
    public void travelEntry(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "ALLOW, DENY, or INHERIT", descriptionKey = "rift.parameter.policy_pvp", customHandler = PermissionChoice.class) String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_TRAVEL_ENTRY, () -> policies.setTravelEntry(sender, name, value));
    }

    @Director(name = "travel-exit", description = "Control travel from this world to other worlds", descriptionKey = "rift.command.policy_travel_exit")
    public void travelExit(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "value", description = "ALLOW, DENY, or INHERIT", descriptionKey = "rift.parameter.policy_pvp", customHandler = PermissionChoice.class) String value,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_TRAVEL_EXIT, () -> policies.setTravelExit(sender, name, value));
    }

    @Director(name = "first-join", description = "Choose a managed destination for first-ever joins from this world", descriptionKey = "rift.command.policy_first_join")
    public void firstJoin(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "destination", description = "Managed world or default", descriptionKey = "rift.parameter.respawn_destination", customHandler = DestinationChoice.class) String destination,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_FIRST_JOIN_WORLD, () -> policies.setFirstJoin(sender, name, destination));
    }

    @Director(name = "login", description = "Choose a managed destination for logins from this world", descriptionKey = "rift.command.policy_login")
    public void login(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "destination", description = "Managed world or default", descriptionKey = "rift.parameter.respawn_destination", customHandler = DestinationChoice.class) String destination,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_LOGIN_WORLD, () -> policies.setLogin(sender, name, destination));
    }

    @Director(name = "spawn", description = "Use your current safe location as this world's spawn", descriptionKey = "rift.command.policy_spawn")
    public void spawn(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        if (!(sender instanceof Player player)) {
            plugin.runtime().language().send(sender, RiftMessages.PLAYER_ONLY);
            return;
        }
        run(sender, name, RiftMessages.LABEL_POLICY_CUSTOM_SPAWN, () -> policies.setSpawn(sender, name, player));
    }

    @Director(name = "spawn-clear", description = "Stop managing this world's spawn", descriptionKey = "rift.command.policy_spawn_clear")
    public void clearSpawn(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_CUSTOM_SPAWN, () -> policies.clearSpawn(sender, name));
    }

    @Director(name = "border", description = "Configure this world's managed border", descriptionKey = "rift.command.policy_border")
    public void border(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "size", description = "Border diameter", descriptionKey = "rift.parameter.border_size") double size,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_MANAGED_BORDER,
                () -> policies.setBorder(sender, name, size));
    }

    @Director(name = "border-center", description = "Configure this world's border center", descriptionKey = "rift.command.policy_border")
    public void borderCenter(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "x", description = "Border center X", descriptionKey = "rift.parameter.border_center_x") double centerX,
            @Param(name = "z", description = "Border center Z", descriptionKey = "rift.parameter.border_center_z") double centerZ,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_MANAGED_BORDER,
                () -> policies.setBorderCenter(sender, name, centerX, centerZ));
    }

    @Director(name = "border-warning", description = "Configure this world's border warning", descriptionKey = "rift.command.policy_border")
    public void borderWarning(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "distance", description = "Warning distance", descriptionKey = "rift.parameter.border_warning_distance") int warningDistance,
            @Param(name = "seconds", description = "Warning seconds", descriptionKey = "rift.parameter.border_warning_time") int warningTime,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_MANAGED_BORDER,
                () -> policies.setBorderWarning(sender, name, warningDistance, warningTime));
    }

    @Director(name = "border-damage", description = "Configure this world's border damage", descriptionKey = "rift.command.policy_border")
    public void borderDamage(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "amount", description = "Damage per outside block", descriptionKey = "rift.parameter.border_damage") double damageAmount,
            @Param(name = "buffer", description = "Safe damage buffer", descriptionKey = "rift.parameter.border_buffer") double damageBuffer,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_MANAGED_BORDER,
                () -> policies.setBorderDamage(sender, name, damageAmount, damageBuffer));
    }

    @Director(name = "border-clear", description = "Reset this world's border and stop managing it", descriptionKey = "rift.command.policy_border_clear")
    public void clearBorder(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_MANAGED_BORDER, () -> policies.clearBorder(sender, name));
    }

    @Director(name = "access", description = "Require a permission to enter this world, or use clear", descriptionKey = "rift.command.policy_access")
    public void access(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "permission", description = "Permission node or clear", descriptionKey = "rift.parameter.access_permission") String permission,
            @Param(name = "denied-message", description = "Optional denial message", descriptionKey = "rift.parameter.access_denied_message", defaultValue = "default") String deniedMessage,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_ACCESS_PERMISSION,
                () -> policies.setAccess(sender, name, permission, deniedMessage));
    }

    @Director(name = "respawn", description = "Route deaths from this world to another managed world, or use default", descriptionKey = "rift.command.policy_respawn")
    public void respawn(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "destination", description = "Managed world or default", descriptionKey = "rift.parameter.respawn_destination") String destination,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_RESPAWN_WORLD,
                () -> policies.setRespawn(sender, name, destination));
    }

    @Director(name = "tag", description = "Add or remove an operator tag", descriptionKey = "rift.command.policy_tag")
    public void tag(
            @Param(name = "name", description = "Managed world", descriptionKey = "rift.parameter.managed_world", customHandler = RiftCommandHandlers.ManagedWorld.class) String name,
            @Param(name = "tag", description = "Tag name", descriptionKey = "rift.parameter.policy_tag") String tag,
            @Param(name = "enabled", description = "true adds and false removes", descriptionKey = "rift.parameter.tag_enabled") boolean enabled,
            @Param(name = "sender", description = "Command sender", descriptionKey = "rift.parameter.sender", contextual = true) CommandSender sender
    ) {
        run(sender, name, RiftMessages.LABEL_POLICY_TAGS, () -> policies.setTag(sender, name, tag, enabled));
    }

    private void run(CommandSender sender, String world, TextKey operation, Runnable action) {
        if (!allowed(sender)) {
            return;
        }
        try {
            action.run();
        } catch (RuntimeException exception) {
            plugin.runtime().language().send(sender, RiftMessages.OPERATION_FAILED, MessageArgs.builder()
                    .untrusted("operation", plugin.runtime().language().text(sender, operation).plain())
                    .untrusted("world", world)
                    .untrusted("reason", exception.getMessage())
                    .build());
        }
    }

    private boolean allowed(CommandSender sender) {
        if (sender.hasPermission("rift.policy") || sender.hasPermission("rift.admin")) {
            return true;
        }
        plugin.runtime().language().send(sender, RiftMessages.PERMISSION_DENIED, MessageArgs.builder()
                .untrusted("permission", "rift.policy")
                .build());
        return false;
    }

    public static final class GameModeChoice extends RiftCommandHandlers.StringHandler {
        @Override
        protected Set<String> values() {
            return new LinkedHashSet<>(List.of("INHERIT", "SURVIVAL", "CREATIVE", "ADVENTURE", "SPECTATOR"));
        }
    }

    public static final class PermissionChoice extends RiftCommandHandlers.StringHandler {
        @Override
        protected Set<String> values() {
            return new LinkedHashSet<>(List.of("INHERIT", "ALLOW", "DENY"));
        }
    }

    public static final class WeatherChoice extends RiftCommandHandlers.StringHandler {
        @Override
        protected Set<String> values() {
            return new LinkedHashSet<>(List.of("INHERIT", "CLEAR", "RAIN", "THUNDER"));
        }
    }

    public static final class DestinationChoice extends RiftCommandHandlers.StringHandler {
        @Override
        protected Set<String> values() {
            Set<String> values = new LinkedHashSet<>();
            values.add("default");
            for (WorldProfile profile : Rift.get().runtime().profiles().all()) {
                values.add(profile.getName());
            }
            return values;
        }
    }
}
