package com.volmit.rift.gui;

import art.arcane.volmlib.util.localization.LanguageAudience;
import art.arcane.volmlib.util.localization.MessageArgs;
import art.arcane.volmlib.util.localization.TextKey;
import art.arcane.volmlib.util.scheduling.FoliaScheduler;
import com.volmit.rift.Rift;
import com.volmit.rift.localization.RiftMessages;
import com.volmit.rift.storage.TrashEntry;
import com.volmit.rift.storage.WorldProfile;
import com.volmit.rift.world.RiftWorldIdentity;
import com.volmit.rift.world.WorldSnapshot;
import com.volmit.rift.world.WorldTagSelector;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Chest menu for finding a world and acting on it: teleport, load, unload, policies, quarantine. */
public final class RiftWorldBrowserMenu implements Listener {
    static final int SIZE = 54;
    static final int PAGE_SIZE = 28;
    private static final int FILTER_SLOT = 45;
    private static final int TAG_SLOT = 46;
    private static final int PREVIOUS_SLOT = 48;
    private static final int CREATE_SLOT = 49;
    private static final int NEXT_SLOT = 50;
    private static final int SETTINGS_SLOT = 52;
    private static final int CLOSE_SLOT = 53;
    private static final int PLAYER_NAMES = 10;
    private static final long REFRESH_TICKS = 20L;
    private static final int REFRESH_LIMIT = 60;
    private static final List<World.Environment> ENVIRONMENTS = List.of(
            World.Environment.NORMAL, World.Environment.NETHER, World.Environment.THE_END);

    private final Rift plugin;
    private final Map<UUID, Prompt> prompts = new ConcurrentHashMap<>();

    public RiftWorldBrowserMenu(Rift plugin) {
        this.plugin = plugin;
    }

    public void open(Player player) {
        FoliaScheduler.runEntity(plugin, player, () -> {
            if (plugin.runtime().configMenu() != null) {
                plugin.runtime().configMenu().cancelPrompt(player.getUniqueId());
            }
            if (plugin.runtime().policyMenu() != null) {
                plugin.runtime().policyMenu().cancelPrompt(player.getUniqueId());
            }
            show(player, new Browse(Filter.ALL, "", 0));
        });
    }

    public void cancelPrompt(UUID playerId) {
        prompts.remove(playerId);
    }

    public void shutdown() {
        prompts.clear();
        OpenMenus.close(plugin, Holder.class);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Holder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getRawSlot() < 0 || event.getRawSlot() >= SIZE) {
            return;
        }
        ClickType click = event.getClick();
        if (!RiftWorldPolicyMenu.supported(click)) {
            return;
        }
        BiConsumer<Player, ClickType> action = holder.actions.get(event.getRawSlot());
        if (action != null) {
            FoliaScheduler.runEntity(plugin, player, () -> {
                if (player.getOpenInventory().getTopInventory().getHolder() == holder && allowed(player)) {
                    LanguageAudience.run(player.getUniqueId(), () -> action.accept(player, click));
                }
            }, 1L);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        Prompt prompt = prompts.remove(player.getUniqueId());
        if (prompt == null) {
            return;
        }
        event.setCancelled(true);
        String value = event.getMessage().trim();
        FoliaScheduler.runEntity(plugin, player, () -> {
            if (!allowed(player)) {
                return;
            }
            if (value.equalsIgnoreCase("cancel")) {
                plugin.runtime().language().send(player, RiftMessages.GUI_PROMPT_CANCELLED);
                show(player, prompt.screen());
                return;
            }
            create(player, prompt.screen(), value);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        cancelPrompt(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cancelPrompt(event.getPlayer().getUniqueId());
    }

    private boolean allowed(Player player) {
        if (has(player, "rift.list")) {
            return true;
        }
        cancelPrompt(player.getUniqueId());
        player.closeInventory();
        plugin.runtime().language().send(player, RiftMessages.PERMISSION_DENIED,
                MessageArgs.builder().untrusted("permission", "rift.list").build());
        return false;
    }

    static boolean has(Player player, String permission) {
        return player.hasPermission(permission) || player.hasPermission("rift.admin");
    }

    private void show(Player player, Screen screen) {
        if (!allowed(player)) {
            return;
        }
        cancelPrompt(player.getUniqueId());
        LanguageAudience.run(player.getUniqueId(), () -> {
            Holder holder = new Holder(screen);
            holder.inventory = Bukkit.createInventory(holder, SIZE, title(screen));
            populate(player, holder);
            player.openInventory(holder.inventory);
            refreshWhileBusy(player, holder);
        });
    }

    private String title(Screen screen) {
        return switch (screen) {
            case Browse ignored -> text(RiftMessages.GUI_BROWSER_TITLE);
            case Detail detail -> text(RiftMessages.GUI_BROWSER_WORLD_TITLE, worldArgs(detail.world()));
            case Confirm ignored -> text(RiftMessages.GUI_BROWSER_CONFIRM_TITLE);
            case Create ignored -> text(RiftMessages.GUI_BROWSER_CREATE_TITLE);
        };
    }

    /** Lifecycle work finishes later, so the open menu redraws in place until nothing is queued. */
    private void refreshWhileBusy(Player player, Holder holder) {
        if (holder.refreshes >= REFRESH_LIMIT || plugin.runtime().lifecycle().activeOperationCount() == 0) {
            return;
        }
        holder.refreshes++;
        FoliaScheduler.runEntity(plugin, player, () -> {
            if (player.getOpenInventory().getTopInventory().getHolder() != holder || !has(player, "rift.list")) {
                return;
            }
            LanguageAudience.run(player.getUniqueId(), () -> populate(player, holder));
            refreshWhileBusy(player, holder);
        }, REFRESH_TICKS);
    }

    private void populate(Player player, Holder holder) {
        holder.actions.clear();
        ItemStack filler = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), false);
        for (int slot = 0; slot < SIZE; slot++) {
            holder.inventory.setItem(slot, filler);
        }
        button(holder, CLOSE_SLOT, Material.BARRIER, text(RiftMessages.GUI_CLOSE), List.of(), (target, click) -> target.closeInventory());
        switch (holder.screen) {
            case Browse browse -> browse(player, holder, browse);
            case Detail detail -> detail(player, holder, detail);
            case Confirm confirm -> confirm(holder, confirm);
            case Create create -> create(player, holder, create);
        }
    }

    private void browse(Player player, Holder holder, Browse browse) {
        List<WorldSnapshot> snapshots = plugin.runtime().worldInventory().snapshots();
        List<TrashEntry> quarantine = plugin.runtime().trash().all();
        summary(holder, snapshots, quarantine.size());
        WorldTagSelector selector = new WorldTagSelector(plugin.runtime().profiles().all());
        List<String> tags = new ArrayList<>(new TreeSet<>(plugin.runtime().profiles().all().stream()
                .flatMap(profile -> profile.getTags().stream()).toList()));
        String tag = tags.contains(browse.tag()) ? browse.tag() : "";

        List<String> filterLore = new ArrayList<>();
        for (Filter filter : Filter.values()) {
            filterLore.add((filter == browse.filter() ? "§a» " : "§7  ") + text(filter.label()));
        }
        filterLore.add(text(RiftMessages.GUI_BROWSER_HINT_CYCLE));
        button(holder, FILTER_SLOT, Material.HOPPER, text(RiftMessages.GUI_BROWSER_FILTER, valueArgs(text(browse.filter().label()))),
                filterLore, (target, click) -> show(target, new Browse(browse.filter().step(click.isRightClick() ? -1 : 1), tag, 0)));
        if (browse.filter() != Filter.QUARANTINE && !tags.isEmpty()) {
            List<String> options = new ArrayList<>();
            options.add("");
            options.addAll(tags);
            List<String> tagLore = new ArrayList<>();
            for (String option : options) {
                tagLore.add((option.equals(tag) ? "§a» " : "§7  ") + (option.isEmpty() ? text(RiftMessages.GUI_BROWSER_TAG_ALL) : option));
            }
            tagLore.add(text(RiftMessages.GUI_BROWSER_HINT_CYCLE));
            button(holder, TAG_SLOT, Material.NAME_TAG,
                    text(RiftMessages.GUI_BROWSER_TAG, valueArgs(tag.isEmpty() ? text(RiftMessages.GUI_BROWSER_TAG_ALL) : tag)),
                    tagLore, (target, click) -> show(target, new Browse(browse.filter(),
                            options.get(Math.floorMod(options.indexOf(tag) + (click.isRightClick() ? -1 : 1), options.size())), 0)));
        }
        if (has(player, "rift.create")) {
            button(holder, CREATE_SLOT, Material.OAK_SAPLING, text(RiftMessages.GUI_BROWSER_CREATE),
                    List.of(text(RiftMessages.GUI_BROWSER_CREATE_HINT)),
                    (target, click) -> show(target, new Create(World.Environment.NORMAL, "vanilla", WorldType.NORMAL, browse)));
        }
        if (has(player, "rift.config") && plugin.runtime().configMenu() != null) {
            button(holder, SETTINGS_SLOT, Material.COMPARATOR, text(RiftMessages.GUI_BROWSER_SETTINGS),
                    List.of(text(RiftMessages.GUI_BROWSER_SETTINGS_HINT)), (target, click) -> plugin.runtime().configMenu().open(target));
        }

        Browse current = new Browse(browse.filter(), tag, browse.page());
        if (browse.filter() == Filter.QUARANTINE) {
            quarantine(player, holder, current, quarantine);
            return;
        }
        List<WorldSnapshot> shown = filter(selector.select(snapshots, tag.isEmpty() ? "all" : tag), browse.filter());
        if (shown.isEmpty()) {
            holder.inventory.setItem(22, item(Material.PAPER, text(RiftMessages.GUI_BROWSER_EMPTY),
                    List.of(text(RiftMessages.GUI_BROWSER_EMPTY_HINT)), false));
            return;
        }
        int offset = RiftWorldPolicyMenu.pageOffset(browse.page(), shown.size());
        for (int i = offset; i < Math.min(offset + PAGE_SIZE, shown.size()); i++) {
            WorldSnapshot snapshot = shown.get(i);
            World world = snapshot.loaded() ? RiftWorldIdentity.findLoaded(snapshot.name(), plugin.runtime().profiles()) : null;
            boolean teleport = world != null && has(player, "rift.teleport");
            List<String> lore = describe(snapshot, world, selector.tags(snapshot.name()));
            lore.add(text(teleport ? RiftMessages.GUI_BROWSER_HINT_TELEPORT : RiftMessages.GUI_BROWSER_HINT_OPEN));
            if (teleport) {
                lore.add(text(RiftMessages.GUI_BROWSER_HINT_MANAGE));
            }
            button(holder, RiftWorldPolicyMenu.contentSlot(i - offset), icon(snapshot), "§d" + snapshot.name(), lore,
                    snapshot.loaded(), (target, click) -> {
                        if (teleport && !click.isRightClick() && has(target, "rift.teleport")) {
                            target.closeInventory();
                            plugin.runtime().lifecycle().teleport(target, target, snapshot.name());
                        } else {
                            show(target, new Detail(snapshot.name(), current));
                        }
                    });
        }
        pagination(holder, current, offset, shown.size());
    }

    private void summary(Holder holder, List<WorldSnapshot> snapshots, int quarantined) {
        long loaded = snapshots.stream().filter(WorldSnapshot::loaded).count();
        long managed = snapshots.stream().filter(WorldSnapshot::managed).count();
        holder.inventory.setItem(4, item(Material.KNOWLEDGE_BOOK, text(RiftMessages.GUI_BROWSER_SUMMARY), List.of(
                text(RiftMessages.GUI_BROWSER_SUMMARY_LOADED, countArgs(loaded)),
                text(RiftMessages.GUI_BROWSER_SUMMARY_MANAGED, countArgs(managed)),
                text(RiftMessages.GUI_BROWSER_SUMMARY_QUARANTINE, countArgs(quarantined))), false));
    }

    private void quarantine(Player player, Holder holder, Browse browse, List<TrashEntry> entries) {
        if (entries.isEmpty()) {
            holder.inventory.setItem(22, item(Material.PAPER, text(RiftMessages.GUI_BROWSER_EMPTY_QUARANTINE), List.of(), false));
            return;
        }
        boolean restore = has(player, "rift.restore");
        int offset = RiftWorldPolicyMenu.pageOffset(browse.page(), entries.size());
        for (int i = offset; i < Math.min(offset + PAGE_SIZE, entries.size()); i++) {
            TrashEntry entry = entries.get(i);
            List<String> lore = new ArrayList<>();
            lore.add(text(RiftMessages.GUI_BROWSER_QUARANTINE_ID, MessageArgs.builder().untrusted("id", entry.getId()).build()));
            if (restore) {
                lore.add(text(RiftMessages.GUI_BROWSER_QUARANTINE_HINT));
            }
            int slot = RiftWorldPolicyMenu.contentSlot(i - offset);
            if (!restore) {
                holder.inventory.setItem(slot, item(Material.CHEST, "§d" + entry.getWorldName(), lore, false));
                continue;
            }
            button(holder, slot, Material.CHEST, "§d" + entry.getWorldName(), lore, false, (target, click) -> {
                if (has(target, "rift.restore")) {
                    plugin.runtime().lifecycle().restore(target, entry.getId());
                    show(target, browse);
                }
            });
        }
        pagination(holder, browse, offset, entries.size());
    }

    private void detail(Player player, Holder holder, Detail detail) {
        WorldSnapshot snapshot = plugin.runtime().worldInventory().find(detail.world()).orElse(null);
        button(holder, FILTER_SLOT, Material.ARROW, text(RiftMessages.GUI_BACK), List.of(), (target, click) -> show(target, detail.back()));
        if (snapshot == null) {
            holder.inventory.setItem(22, item(Material.BARRIER, "§d" + detail.world(),
                    List.of(text(RiftMessages.GUI_BROWSER_STATE_MISSING)), false));
            return;
        }
        String name = snapshot.name();
        World world = snapshot.loaded() ? RiftWorldIdentity.findLoaded(name, plugin.runtime().profiles()) : null;
        WorldProfile profile = plugin.runtime().profiles().find(name).orElse(null);
        boolean busy = plugin.runtime().lifecycle().isBusy(name);
        boolean primary = world != null && RiftWorldIdentity.isPrimary(world);
        List<String> tags = profile == null ? List.of() : profile.getTags();
        holder.inventory.setItem(4, item(icon(snapshot), "§d" + name, describe(snapshot, world, tags), snapshot.loaded()));

        List<Button> routine = new ArrayList<>();
        if (world != null && has(player, "rift.teleport")) {
            routine.add(new Button(Material.ENDER_PEARL, text(RiftMessages.GUI_BROWSER_TELEPORT),
                    List.of(text(RiftMessages.GUI_BROWSER_TELEPORT_HINT)), (target, click) -> {
                        if (has(target, "rift.teleport")) {
                            target.closeInventory();
                            plugin.runtime().lifecycle().teleport(target, target, name);
                        }
                    }));
        }
        if (!busy && snapshot.managed() && world == null && snapshot.presentOnDisk() && has(player, "rift.load")) {
            routine.add(new Button(Material.LIME_DYE, text(RiftMessages.GUI_BROWSER_LOAD), List.of(),
                    lifecycleAction(detail, "rift.load", target -> plugin.runtime().lifecycle().load(target, name, "vanilla"))));
        }
        if (!busy && world != null && !primary && has(player, "rift.unload")) {
            routine.add(new Button(Material.ORANGE_DYE, text(RiftMessages.GUI_BROWSER_UNLOAD),
                    List.of(text(RiftMessages.GUI_BROWSER_UNLOAD_HINT)),
                    lifecycleAction(detail, "rift.unload", target -> plugin.runtime().lifecycle().unload(target, name, true))));
        }
        if (!busy && !snapshot.managed() && snapshot.presentOnDisk() && has(player, "rift.import")) {
            routine.add(new Button(Material.LIME_DYE, text(RiftMessages.GUI_BROWSER_IMPORT),
                    RiftWorldPolicyMenu.descriptionLore(text(RiftMessages.GUI_BROWSER_IMPORT_HINT)),
                    lifecycleAction(detail, "rift.import", target -> plugin.runtime().lifecycle().importWorld(target, name, "vanilla", true))));
        }
        if (profile != null && has(player, "rift.policy") && plugin.runtime().policyMenu() != null) {
            routine.add(new Button(Material.WRITABLE_BOOK, text(RiftMessages.GUI_BROWSER_POLICIES),
                    RiftWorldPolicyMenu.descriptionLore(text(RiftMessages.GUI_BROWSER_POLICIES_HINT)),
                    (target, click) -> plugin.runtime().policyMenu().open(target, name)));
        }
        if (!busy && profile != null && has(player, "rift.config")) {
            boolean autoLoad = profile.isAutoLoad();
            routine.add(new Button(Material.CLOCK, text(RiftMessages.GUI_BROWSER_AUTOLOAD),
                    List.of(current(autoLoad), text(RiftMessages.GUI_TOGGLE)),
                    lifecycleAction(detail, "rift.config", target -> plugin.runtime().lifecycle().setAutoLoad(target, name, !autoLoad))));
            if (!primary) {
                boolean protectedWorld = profile.isProtectedWorld();
                routine.add(new Button(Material.OBSIDIAN, text(RiftMessages.GUI_BROWSER_PROTECT),
                        List.of(current(protectedWorld), text(RiftMessages.GUI_TOGGLE)),
                        lifecycleAction(detail, "rift.config", target -> plugin.runtime().lifecycle().setProtected(target, name, !protectedWorld))));
            }
        }
        place(holder, routine, 2);

        if (world != null) {
            List<Player> present = List.copyOf(world.getPlayers());
            if (!present.isEmpty()) {
                List<String> names = new ArrayList<>();
                for (int i = 0; i < Math.min(PLAYER_NAMES, present.size()); i++) {
                    names.add("§f" + present.get(i).getName());
                }
                if (present.size() > PLAYER_NAMES) {
                    names.add(text(RiftMessages.GUI_BROWSER_PLAYER_MORE, countArgs(present.size() - PLAYER_NAMES)));
                }
                holder.inventory.setItem(31, item(Material.PLAYER_HEAD, text(RiftMessages.GUI_BROWSER_PLAYER_LIST), names, false));
            }
        }

        List<Button> destructive = new ArrayList<>();
        if (!busy && profile != null && !profile.isProtectedWorld() && !primary) {
            if (has(player, "rift.unmanage")) {
                destructive.add(new Button(Material.SHEARS, text(RiftMessages.GUI_BROWSER_UNMANAGE),
                        RiftWorldPolicyMenu.descriptionLore(text(RiftMessages.GUI_BROWSER_UNMANAGE_HINT)),
                        (target, click) -> show(target, new Confirm(Danger.UNMANAGE, name, detail))));
            }
            if (has(player, "rift.delete") && plugin.runtime().config().get().isAllowWorldDeletion()) {
                destructive.add(new Button(Material.LAVA_BUCKET, text(RiftMessages.GUI_BROWSER_DELETE),
                        RiftWorldPolicyMenu.descriptionLore(text(RiftMessages.GUI_BROWSER_DELETE_HINT)),
                        (target, click) -> show(target, new Confirm(Danger.DELETE, name, detail))));
            }
        }
        place(holder, destructive, 4);
    }

    private BiConsumer<Player, ClickType> lifecycleAction(Detail detail, String permission,
                                                          Consumer<Player> operation) {
        return (target, click) -> {
            if (has(target, permission)) {
                operation.accept(target);
                show(target, detail);
            }
        };
    }

    private void confirm(Holder holder, Confirm confirm) {
        boolean delete = confirm.danger() == Danger.DELETE;
        String permission = delete ? "rift.delete" : "rift.unmanage";
        button(holder, FILTER_SLOT, Material.ARROW, text(RiftMessages.GUI_BACK), List.of(), (target, click) -> show(target, confirm.back()));
        button(holder, 20, Material.LIME_CONCRETE, text(RiftMessages.GUI_BROWSER_CANCEL), List.of(),
                (target, click) -> show(target, confirm.back()));
        button(holder, 24, delete ? Material.LAVA_BUCKET : Material.SHEARS,
                text(delete ? RiftMessages.GUI_BROWSER_CONFIRM_DELETE : RiftMessages.GUI_BROWSER_CONFIRM_UNMANAGE, worldArgs(confirm.world())),
                RiftWorldPolicyMenu.descriptionLore(text(delete ? RiftMessages.GUI_BROWSER_CONFIRM_DELETE_HINT
                        : RiftMessages.GUI_BROWSER_CONFIRM_UNMANAGE_HINT)),
                (target, click) -> {
                    if (!has(target, permission)) {
                        return;
                    }
                    if (delete) {
                        plugin.runtime().lifecycle().deleteConfirmed(target, confirm.world());
                    } else {
                        plugin.runtime().lifecycle().unmanage(target, confirm.world());
                    }
                    show(target, confirm.back().back());
                });
    }

    private void create(Player player, Holder holder, Create create) {
        button(holder, FILTER_SLOT, Material.ARROW, text(RiftMessages.GUI_BACK), List.of(), (target, click) -> show(target, create.back()));
        List<String> generators = new ArrayList<>(plugin.runtime().lifecycle().configuredGenerators());
        List<WorldType> types = List.of(WorldType.values());
        button(holder, 20, environmentIcon(create.environment().name()), text(RiftMessages.GUI_BROWSER_CREATE_ENVIRONMENT),
                List.of(current(create.environment().name()), text(RiftMessages.GUI_BROWSER_HINT_CYCLE)),
                (target, click) -> show(target, create.withEnvironment(cycle(ENVIRONMENTS, create.environment(), click))));
        button(holder, 22, Material.PISTON, text(RiftMessages.GUI_BROWSER_CREATE_GENERATOR),
                List.of(current(create.generator()), text(RiftMessages.GUI_BROWSER_HINT_CYCLE)),
                (target, click) -> show(target, create.withGenerator(cycle(generators, create.generator(), click))));
        button(holder, 24, Material.FILLED_MAP, text(RiftMessages.GUI_BROWSER_CREATE_TYPE),
                List.of(current(create.type().name()), text(RiftMessages.GUI_BROWSER_HINT_CYCLE)),
                (target, click) -> show(target, create.withType(cycle(types, create.type(), click))));
        holder.inventory.setItem(31, item(Material.WHEAT_SEEDS, text(RiftMessages.GUI_BROWSER_CREATE_SEED), List.of(), false));
        if (has(player, "rift.create")) {
            button(holder, 40, Material.OAK_SAPLING, text(RiftMessages.GUI_BROWSER_CREATE_NAME),
                    List.of(text(RiftMessages.GUI_BROWSER_CREATE_NAME_HINT)), (target, click) -> prompt(target, create));
        }
    }

    private void prompt(Player player, Create create) {
        Prompt prompt = new Prompt(create);
        player.closeInventory();
        prompts.put(player.getUniqueId(), prompt);
        plugin.runtime().language().send(player, RiftMessages.GUI_PROMPT,
                MessageArgs.builder().untrusted("setting", text(RiftMessages.PARAM_NAME)).build());
        plugin.runtime().language().send(player, RiftMessages.GUI_PROMPT_CANCEL);
        if (!FoliaScheduler.runEntity(plugin, player, () -> {
            if (prompts.remove(player.getUniqueId(), prompt)) {
                plugin.runtime().language().send(player, RiftMessages.GUI_PROMPT_TIMEOUT);
                show(player, create);
            }
        }, 1200L, () -> cancelPrompt(player.getUniqueId()))) {
            cancelPrompt(player.getUniqueId());
            plugin.runtime().language().send(player, RiftMessages.GUI_PROMPT_CANCELLED);
        }
    }

    private void create(Player player, Create create, String name) {
        if (!has(player, "rift.create")) {
            plugin.runtime().language().send(player, RiftMessages.PERMISSION_DENIED,
                    MessageArgs.builder().untrusted("permission", "rift.create").build());
            return;
        }
        plugin.runtime().lifecycle().create(player, name, create.environment(), create.generator(), "random", create.type());
        show(player, create.back());
    }

    static <T> T cycle(List<T> values, T current, ClickType click) {
        int index = values.indexOf(current);
        return values.get(Math.floorMod(index + (click.isRightClick() ? -1 : 1), values.size()));
    }

    static List<WorldSnapshot> filter(List<WorldSnapshot> snapshots, Filter filter) {
        return switch (filter) {
            case ALL -> snapshots;
            case LOADED -> snapshots.stream().filter(WorldSnapshot::loaded).toList();
            case UNLOADED -> snapshots.stream().filter(snapshot -> !snapshot.loaded()).toList();
            case QUARANTINE -> List.of();
        };
    }

    static Material icon(WorldSnapshot snapshot) {
        if (!snapshot.presentOnDisk()) {
            return Material.BARRIER;
        }
        if ("void".equalsIgnoreCase(snapshot.generator())) {
            return Material.GLASS;
        }
        return environmentIcon(snapshot.environment());
    }

    static Material environmentIcon(String environment) {
        return switch (environment.toUpperCase(Locale.ROOT)) {
            case "NORMAL" -> Material.GRASS_BLOCK;
            case "NETHER" -> Material.NETHERRACK;
            case "THE_END" -> Material.END_STONE;
            default -> Material.STONE;
        };
    }

    /** Centers up to seven buttons on one row. */
    static int[] rowSlots(int count, int row) {
        if (count < 0 || count > 7) {
            throw new IllegalArgumentException("A browser row holds at most seven buttons: " + count);
        }
        int[] slots = new int[count];
        int start = row * 9 + (9 - count) / 2;
        for (int i = 0; i < count; i++) {
            slots[i] = start + i;
        }
        return slots;
    }

    private List<String> describe(WorldSnapshot snapshot, World world, List<String> tags) {
        List<String> lore = new ArrayList<>();
        if (!snapshot.presentOnDisk()) {
            lore.add(text(RiftMessages.GUI_BROWSER_STATE_MISSING));
        } else if (plugin.runtime().lifecycle().isBusy(snapshot.name())) {
            lore.add(text(RiftMessages.GUI_BROWSER_STATE_BUSY));
        } else {
            lore.add(text(snapshot.loaded() ? RiftMessages.GUI_BROWSER_STATE_LOADED : RiftMessages.GUI_BROWSER_STATE_UNLOADED));
        }
        if (!snapshot.managed()) {
            lore.add(text(RiftMessages.GUI_BROWSER_UNMANAGED));
        }
        if (world != null) {
            if (RiftWorldIdentity.isPrimary(world)) {
                lore.add(text(RiftMessages.GUI_BROWSER_PRIMARY));
            }
            int limit = plugin.runtime().profiles().find(snapshot.name()).map(WorldProfile::getPlayerLimit).orElse(0);
            int players = world.getPlayers().size();
            lore.add(limit > 0
                    ? text(RiftMessages.GUI_BROWSER_PLAYERS_LIMIT, MessageArgs.builder().untrusted("count", players).untrusted("limit", limit).build())
                    : text(RiftMessages.GUI_BROWSER_PLAYERS, countArgs(players)));
        }
        if (!snapshot.environment().equalsIgnoreCase("unknown")) {
            lore.add(text(RiftMessages.GUI_BROWSER_ENVIRONMENT, valueArgs(snapshot.environment())));
            lore.add(text(RiftMessages.GUI_BROWSER_GENERATOR, valueArgs(snapshot.generator().isBlank() ? "vanilla" : snapshot.generator())));
        }
        if (!tags.isEmpty()) {
            lore.add(text(RiftMessages.GUI_BROWSER_TAGS, valueArgs(String.join(", ", tags))));
        }
        if (snapshot.managed() && snapshot.autoLoad()) {
            lore.add(text(RiftMessages.GUI_BROWSER_AUTOLOADS));
        }
        if (snapshot.managed() && snapshot.protectedWorld()) {
            lore.add(text(RiftMessages.GUI_BROWSER_PROTECTED));
        }
        return lore;
    }

    private void place(Holder holder, List<Button> buttons, int row) {
        int[] slots = rowSlots(buttons.size(), row);
        for (int i = 0; i < buttons.size(); i++) {
            Button button = buttons.get(i);
            button(holder, slots[i], button.material(), button.title(), button.lore(), button.action());
        }
    }

    private void pagination(Holder holder, Browse browse, int offset, int total) {
        int page = offset / PAGE_SIZE;
        if (offset > 0) {
            button(holder, PREVIOUS_SLOT, Material.ARROW, text(RiftMessages.GUI_POLICY_PREVIOUS), List.of(),
                    (target, click) -> show(target, new Browse(browse.filter(), browse.tag(), page - 1)));
        }
        if (offset + PAGE_SIZE < total) {
            button(holder, NEXT_SLOT, Material.ARROW, text(RiftMessages.GUI_POLICY_NEXT), List.of(),
                    (target, click) -> show(target, new Browse(browse.filter(), browse.tag(), page + 1)));
        }
    }

    private String current(Object value) {
        return text(RiftMessages.GUI_CURRENT, valueArgs(String.valueOf(value)));
    }

    private static MessageArgs valueArgs(String value) {
        return MessageArgs.builder().untrusted("value", value).build();
    }

    private static MessageArgs countArgs(long count) {
        return MessageArgs.builder().untrusted("count", count).build();
    }

    private static MessageArgs worldArgs(String world) {
        return MessageArgs.builder().untrusted("world", world).build();
    }

    private String text(TextKey key) {
        return plugin.runtime().language().text(key).legacy();
    }

    private String text(TextKey key, MessageArgs arguments) {
        return plugin.runtime().language().text(key, arguments).legacy();
    }

    private void button(Holder holder, int slot, Material material, String title, List<String> lore,
                        BiConsumer<Player, ClickType> action) {
        button(holder, slot, material, title, lore, false, action);
    }

    private void button(Holder holder, int slot, Material material, String title, List<String> lore, boolean glint,
                        BiConsumer<Player, ClickType> action) {
        holder.inventory.setItem(slot, item(material, title, lore, glint));
        holder.actions.put(slot, action);
    }

    private static ItemStack item(Material material, String title, List<String> lore, boolean glint) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(title);
        meta.setLore(lore);
        if (glint) {
            meta.setEnchantmentGlintOverride(true);
        }
        item.setItemMeta(meta);
        return item;
    }

    enum Filter {
        ALL, LOADED, UNLOADED, QUARANTINE;

        Filter step(int direction) {
            Filter[] values = values();
            return values[Math.floorMod(ordinal() + direction, values.length)];
        }

        TextKey label() {
            return switch (this) {
                case ALL -> RiftMessages.GUI_BROWSER_FILTER_ALL;
                case LOADED -> RiftMessages.GUI_BROWSER_FILTER_LOADED;
                case UNLOADED -> RiftMessages.GUI_BROWSER_FILTER_UNLOADED;
                case QUARANTINE -> RiftMessages.GUI_BROWSER_FILTER_QUARANTINE;
            };
        }
    }

    enum Danger { DELETE, UNMANAGE }

    sealed interface Screen permits Browse, Detail, Confirm, Create { }

    record Browse(Filter filter, String tag, int page) implements Screen { }

    record Detail(String world, Browse back) implements Screen { }

    record Confirm(Danger danger, String world, Detail back) implements Screen { }

    record Create(World.Environment environment, String generator, WorldType type, Browse back) implements Screen {
        Create withEnvironment(World.Environment value) {
            return new Create(value, generator, type, back);
        }

        Create withGenerator(String value) {
            return new Create(environment, value, type, back);
        }

        Create withType(WorldType value) {
            return new Create(environment, generator, value, back);
        }
    }

    private record Button(Material material, String title, List<String> lore, BiConsumer<Player, ClickType> action) { }

    private record Prompt(Create screen) { }

    private static final class Holder implements InventoryHolder {
        private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
        private final Screen screen;
        private Inventory inventory;
        private int refreshes;

        private Holder(Screen screen) {
            this.screen = screen;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
