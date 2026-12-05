package com.volmit.rift.gui;

import art.arcane.volmlib.util.localization.MessageArgs;
import art.arcane.volmlib.util.localization.TextKey;
import art.arcane.volmlib.util.plugin.ComponentText;
import art.arcane.volmlib.util.scheduling.FoliaScheduler;
import com.volmit.rift.Rift;
import com.volmit.rift.RiftRuntime;
import com.volmit.rift.config.RiftConfig;
import com.volmit.rift.config.RiftConfigManager;
import com.volmit.rift.localization.RiftLocalization;
import com.volmit.rift.storage.TrashStore;
import com.volmit.rift.storage.WorldProfile;
import com.volmit.rift.storage.WorldProfileStore;
import com.volmit.rift.world.RiftWorldIdentity;
import com.volmit.rift.world.WorldInventory;
import com.volmit.rift.world.WorldLifecycleService;
import com.volmit.rift.world.WorldSnapshot;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldType;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class RiftWorldBrowserMenuTest {
    private static final Set<String> ALL_PERMISSIONS = Set.of("rift.list", "rift.teleport", "rift.load", "rift.unload",
            "rift.import", "rift.policy", "rift.config", "rift.delete", "rift.unmanage", "rift.create", "rift.restore");

    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<RiftWorldIdentity> identity;
    private MockedConstruction<ItemStack> items;
    private Rift plugin;
    private World world;

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), anyString()))
                .thenAnswer(call -> mock(Inventory.class));
        identity = mockStatic(RiftWorldIdentity.class);
        items = mockConstruction(ItemStack.class, (item, context) -> when(item.getItemMeta()).thenReturn(mock(ItemMeta.class)));
        world = mock(World.class);
        when(world.getPlayers()).thenReturn(List.of());
        identity.when(() -> RiftWorldIdentity.findLoaded(eq("example"), any(WorldProfileStore.class))).thenReturn(world);
        identity.when(() -> RiftWorldIdentity.isPrimary(world)).thenReturn(false);
        plugin = plugin();
    }

    @AfterEach
    void tearDown() {
        items.close();
        identity.close();
        bukkit.close();
    }

    @Test
    void rowsCenterTheirButtonsAndRejectOverflow() {
        assertThat(RiftWorldBrowserMenu.rowSlots(1, 2)).containsExactly(22);
        assertThat(RiftWorldBrowserMenu.rowSlots(3, 2)).containsExactly(21, 22, 23);
        assertThat(RiftWorldBrowserMenu.rowSlots(7, 4)).containsExactly(37, 38, 39, 40, 41, 42, 43);
        assertThat(RiftWorldBrowserMenu.rowSlots(0, 2)).isEmpty();
        assertThatThrownBy(() -> RiftWorldBrowserMenu.rowSlots(8, 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void filtersCycleBothWaysAndSelectByLoadState() {
        assertThat(RiftWorldBrowserMenu.Filter.ALL.step(1)).isEqualTo(RiftWorldBrowserMenu.Filter.LOADED);
        assertThat(RiftWorldBrowserMenu.Filter.ALL.step(-1)).isEqualTo(RiftWorldBrowserMenu.Filter.QUARANTINE);
        WorldSnapshot loaded = snapshot("loaded", true, true, "NORMAL", "");
        WorldSnapshot unloaded = snapshot("unloaded", false, true, "NETHER", "");
        List<WorldSnapshot> all = List.of(loaded, unloaded);
        assertThat(RiftWorldBrowserMenu.filter(all, RiftWorldBrowserMenu.Filter.ALL)).containsExactly(loaded, unloaded);
        assertThat(RiftWorldBrowserMenu.filter(all, RiftWorldBrowserMenu.Filter.LOADED)).containsExactly(loaded);
        assertThat(RiftWorldBrowserMenu.filter(all, RiftWorldBrowserMenu.Filter.UNLOADED)).containsExactly(unloaded);
        assertThat(RiftWorldBrowserMenu.filter(all, RiftWorldBrowserMenu.Filter.QUARANTINE)).isEmpty();
        assertThat(RiftWorldBrowserMenu.cycle(List.of("a", "b", "c"), "c", ClickType.LEFT)).isEqualTo("a");
        assertThat(RiftWorldBrowserMenu.cycle(List.of("a", "b", "c"), "a", ClickType.RIGHT)).isEqualTo("c");
    }

    @Test
    void iconsShowMissingFilesVoidWorldsAndEnvironment() {
        assertThat(RiftWorldBrowserMenu.icon(snapshot("gone", false, false, "NORMAL", ""))).isEqualTo(Material.BARRIER);
        assertThat(RiftWorldBrowserMenu.icon(snapshot("empty", true, true, "NORMAL", "void"))).isEqualTo(Material.GLASS);
        assertThat(RiftWorldBrowserMenu.icon(snapshot("hot", true, true, "NETHER", ""))).isEqualTo(Material.NETHERRACK);
        assertThat(RiftWorldBrowserMenu.icon(snapshot("far", true, true, "THE_END", ""))).isEqualTo(Material.END_STONE);
        assertThat(RiftWorldBrowserMenu.icon(snapshot("found", false, true, "unknown", ""))).isEqualTo(Material.STONE);
    }

    @Test
    void detailOffersOnlyTheActionsThePlayerMayUse() throws Exception {
        managedLoaded();
        Object everything = populate(player(ALL_PERMISSIONS), detail());
        Object viewer = populate(player(Set.of("rift.list")), detail());
        // Back, close, teleport, unload, policies, auto-load, protection, unmanage, quarantine.
        assertThat(actions(everything)).hasSize(9);
        assertThat(actions(viewer)).containsOnlyKeys(45, 53);
    }

    @Test
    void busyWorldsHideMutatingActionsButKeepTeleport() throws Exception {
        managedLoaded();
        when(plugin.runtime().lifecycle().isBusy("example")).thenReturn(true);
        Object holder = populate(player(ALL_PERMISSIONS), detail());
        // Back, close, teleport, policies.
        assertThat(actions(holder)).hasSize(4);
    }

    @Test
    void protectedWorldsCannotBeQuarantinedOrUnmanagedFromTheMenu() throws Exception {
        WorldProfile profile = managedLoaded();
        profile.setProtectedWorld(true);
        Object holder = populate(player(ALL_PERMISSIONS), detail());
        assertThat(actions(holder)).hasSize(7);
    }

    @Test
    void confirmedQuarantineSkipsTheRepeatCommandStepOnlyFromItsOwnScreen() throws Exception {
        managedLoaded();
        Player player = player(ALL_PERMISSIONS);
        RiftWorldBrowserMenu.Confirm confirm = new RiftWorldBrowserMenu.Confirm(RiftWorldBrowserMenu.Danger.DELETE, "example", detail());
        Object holder = populate(player, confirm);
        actions(holder).get(20).accept(player, ClickType.LEFT);
        verify(plugin.runtime().lifecycle(), never()).deleteConfirmed(any(), anyString());
        actions(holder).get(24).accept(player, ClickType.LEFT);
        verify(plugin.runtime().lifecycle()).deleteConfirmed(player, "example");
        verify(plugin.runtime().lifecycle(), never()).delete(any(), anyString());
    }

    @Test
    void queuedClickChecksListPermissionAgainBeforeActing() throws Exception {
        Player player = player(Set.of());
        RiftWorldBrowserMenu menu = new RiftWorldBrowserMenu(plugin);
        Object holder = holder(detail());
        boolean[] ran = new boolean[1];
        actions(holder).put(10, (target, click) -> ran[0] = true);
        Inventory inventory = mock(Inventory.class);
        when(inventory.getHolder()).thenReturn((InventoryHolder) holder);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(inventory);
        when(player.getOpenInventory()).thenReturn(view);
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getRawSlot()).thenReturn(10);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        ArrayDeque<Runnable> callbacks = new ArrayDeque<>();
        try (MockedStatic<FoliaScheduler> scheduler = mockStatic(FoliaScheduler.class)) {
            scheduler.when(() -> FoliaScheduler.runEntity(eq(plugin), eq(player), any(Runnable.class), eq(1L)))
                    .thenAnswer(call -> { callbacks.add(call.getArgument(2)); return true; });
            menu.onClick(event);
            callbacks.removeFirst().run();
        }
        verify(event).setCancelled(true);
        verify(player).closeInventory();
        assertThat(ran[0]).isFalse();
    }

    @Test
    void typedNameCreatesTheDraftedWorldAndCancelDoesNot() throws Exception {
        Player player = player(ALL_PERMISSIONS);
        RiftWorldBrowserMenu menu = new RiftWorldBrowserMenu(plugin);
        RiftWorldBrowserMenu.Create draft = new RiftWorldBrowserMenu.Create(World.Environment.NETHER, "void", WorldType.FLAT,
                new RiftWorldBrowserMenu.Browse(RiftWorldBrowserMenu.Filter.ALL, "", 0));
        ArrayDeque<Runnable> callbacks = new ArrayDeque<>();
        try (MockedStatic<FoliaScheduler> scheduler = mockStatic(FoliaScheduler.class)) {
            scheduler.when(() -> FoliaScheduler.runEntity(eq(plugin), eq(player), any(Runnable.class)))
                    .thenAnswer(call -> { callbacks.add(call.getArgument(2)); return true; });
            scheduler.when(() -> FoliaScheduler.runEntity(eq(plugin), eq(player), any(Runnable.class), eq(1200L), any(Runnable.class)))
                    .thenReturn(true);
            Method prompt = RiftWorldBrowserMenu.class.getDeclaredMethod("prompt", Player.class, RiftWorldBrowserMenu.Create.class);
            prompt.setAccessible(true);

            prompt.invoke(menu, player, draft);
            menu.onChat(chat(player, "cancel"));
            callbacks.removeFirst().run();
            verify(plugin.runtime().lifecycle(), never()).create(any(), anyString(), any(), anyString(), anyString(), any());

            prompt.invoke(menu, player, draft);
            menu.onChat(chat(player, " lobby "));
            callbacks.removeFirst().run();
        }
        verify(plugin.runtime().lifecycle()).create(player, "lobby", World.Environment.NETHER, "void", "random", WorldType.FLAT);
    }

    private AsyncPlayerChatEvent chat(Player player, String message) {
        AsyncPlayerChatEvent event = mock(AsyncPlayerChatEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getMessage()).thenReturn(message);
        return event;
    }

    private WorldProfile managedLoaded() {
        WorldProfile profile = new WorldProfile();
        profile.setName("example");
        when(plugin.runtime().profiles().find("example")).thenReturn(Optional.of(profile));
        when(plugin.runtime().worldInventory().find("example")).thenReturn(Optional.of(snapshot("example", true, true, "NORMAL", "")));
        return profile;
    }

    private static RiftWorldBrowserMenu.Detail detail() {
        return new RiftWorldBrowserMenu.Detail("example", new RiftWorldBrowserMenu.Browse(RiftWorldBrowserMenu.Filter.ALL, "", 0));
    }

    private Object populate(Player player, RiftWorldBrowserMenu.Screen screen) throws Exception {
        RiftWorldBrowserMenu menu = new RiftWorldBrowserMenu(plugin);
        Object holder = holder(screen);
        Field inventory = holder.getClass().getDeclaredField("inventory");
        inventory.setAccessible(true);
        inventory.set(holder, mock(Inventory.class));
        Method populate = RiftWorldBrowserMenu.class.getDeclaredMethod("populate", Player.class, holder.getClass());
        populate.setAccessible(true);
        populate.invoke(menu, player, holder);
        return holder;
    }

    private static Object holder(RiftWorldBrowserMenu.Screen screen) throws Exception {
        Class<?> type = Class.forName(RiftWorldBrowserMenu.class.getName() + "$Holder");
        Constructor<?> constructor = type.getDeclaredConstructor(RiftWorldBrowserMenu.Screen.class);
        constructor.setAccessible(true);
        return constructor.newInstance(screen);
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, BiConsumer<Player, ClickType>> actions(Object holder) throws Exception {
        Field field = holder.getClass().getDeclaredField("actions");
        field.setAccessible(true);
        return (Map<Integer, BiConsumer<Player, ClickType>>) field.get(holder);
    }

    private static WorldSnapshot snapshot(String name, boolean loaded, boolean onDisk, String environment, String generator) {
        return new WorldSnapshot(name, loaded, !environment.equals("unknown"), onDisk, false, false, environment, generator, 0L);
    }

    private static Player player(Set<String> permissions) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        for (String permission : permissions) {
            when(player.hasPermission(permission)).thenReturn(true);
        }
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(mock(Inventory.class));
        when(player.getOpenInventory()).thenReturn(view);
        return player;
    }

    private static Rift plugin() {
        Rift plugin = mock(Rift.class);
        when(plugin.runtime()).thenReturn(mock(RiftRuntime.class));
        RiftLocalization language = mock(RiftLocalization.class);
        ComponentText text = mock(ComponentText.class);
        when(text.legacy()).thenReturn("text");
        when(language.text(any(TextKey.class))).thenReturn(text);
        when(language.text(any(TextKey.class), any(MessageArgs.class))).thenReturn(text);
        when(plugin.runtime().language()).thenReturn(language);
        when(plugin.runtime().lifecycle()).thenReturn(mock(WorldLifecycleService.class));
        WorldProfileStore profiles = mock(WorldProfileStore.class);
        when(profiles.find(anyString())).thenReturn(Optional.empty());
        when(profiles.all()).thenReturn(List.of());
        when(plugin.runtime().profiles()).thenReturn(profiles);
        WorldInventory inventory = mock(WorldInventory.class);
        when(inventory.find(anyString())).thenReturn(Optional.empty());
        when(inventory.snapshots()).thenReturn(List.of());
        when(plugin.runtime().worldInventory()).thenReturn(inventory);
        TrashStore trash = mock(TrashStore.class);
        when(trash.all()).thenReturn(List.of());
        when(plugin.runtime().trash()).thenReturn(trash);
        RiftConfigManager config = mock(RiftConfigManager.class);
        when(config.get()).thenReturn(new RiftConfig());
        when(plugin.runtime().config()).thenReturn(config);
        when(plugin.runtime().policyMenu()).thenReturn(mock(RiftWorldPolicyMenu.class));
        when(plugin.runtime().configMenu()).thenReturn(mock(RiftConfigMenu.class));
        return plugin;
    }
}
