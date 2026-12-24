package pl.eventowki.sanki;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.util.*;

public class Klatka implements Listener, CommandExecutor {
    private final SankiPlugin plugin;
    private final NamespacedKey key;
    private YamlConfiguration cfg;
    private final Map<Block, BlockData> original = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> trapped = new HashMap<>();

    public Klatka(SankiPlugin plugin) {
        this.plugin = plugin;
        key = new NamespacedKey(plugin, "klatka");
        load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("klatka").setExecutor(this);
    }

    private void load() {
        File f = new File(plugin.getDataFolder(), "klatka.yml");
        if (!f.exists()) plugin.saveResource("klatka.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
    }

    private Component text(String s) { return MiniMessage.miniMessage().deserialize(s); }
    private Material mat(String path) {
        Material m = Material.matchMaterial(cfg.getString(path, ""));
        return m == null || !m.isBlock() ? Material.PACKED_MUD : m;
    }

    private ItemStack item() {
        ItemStack it = new ItemStack(Material.STICK);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(text(cfg.getString("nazwa")));
        meta.lore(cfg.getStringList("opis").stream().map(this::text).toList());
        meta.setItemModel(NamespacedKey.fromString("santa:cage"));
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        var cd = meta.getUseCooldown();
        cd.setCooldownSeconds(Math.max(1, cfg.getInt("odnowienie")));
        cd.setCooldownGroup(key);
        meta.setUseCooldown(cd);
        it.setItemMeta(meta);
        return it;
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length > 0 && a[0].equalsIgnoreCase("reload")) {
            load(); s.sendMessage("Klatka: przeladowano."); return true;
        }
        if (a.length > 0 && a[0].equalsIgnoreCase("give")) {
            Player p = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : (s instanceof Player pl ? pl : null);
            if (p == null) { s.sendMessage("Nie ma takiego gracza."); return true; }
            p.getInventory().addItem(item()); return true;
        }
        return false;
    }

    @EventHandler public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getItem() == null || !e.getItem().hasItemMeta()) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!e.getItem().getItemMeta().getPersistentDataContainer().has(key)) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (cfg.getStringList("zablokowane-swiaty").contains(p.getWorld().getName())) return;
        long left = cooldowns.getOrDefault(p.getUniqueId(), 0L) - System.currentTimeMillis();
        if (left > 0) {
            p.sendActionBar(text("<red>Poczekaj jeszcze " + (left + 999) / 1000 + " s")); return;
        }
        double range = cfg.getDouble("zasieg");
        List<Player> targets = p.getWorld().getPlayers().stream()
                .filter(t -> t.getGameMode() != GameMode.SPECTATOR)
                .filter(t -> !t.equals(p) || cfg.getBoolean("zamknij-siebie"))
                .filter(t -> t.getLocation().distance(p.getLocation()) <= range)
                .toList();
        if (targets.isEmpty()) { p.sendActionBar(text("<red>Brak graczy w zasiegu")); return; }
        targets.forEach(this::cage);
        int cooldown = cfg.getInt("odnowienie");
        cooldowns.put(p.getUniqueId(), System.currentTimeMillis() + cooldown * 1000L);
        p.setCooldown(item(), cooldown * 20);
    }

    private void cage(Player t) {
        int r = Math.max(0, cfg.getInt("promien-wnetrza")), h = Math.max(2, cfg.getInt("wysokosc"));
        int w = r + 1, seconds = cfg.getInt("czas-w-klatce");
        Block base = t.getLocation().getBlock();
        t.teleport(base.getLocation().add(0.5, 0, 0.5).setDirection(t.getLocation().getDirection()));
        List<Block> placed = new ArrayList<>();
        for (int x = -w; x <= w; x++) for (int z = -w; z <= w; z++) for (int y = -1; y <= h; y++) {
            boolean wall = Math.abs(x) == w || Math.abs(z) == w;
            if (!wall && y >= 0 && y < h) continue;
            Block b = base.getRelative(x, y, z);
            if (!b.isReplaceable() || original.containsKey(b)) continue;
            original.put(b, b.getBlockData());
            String part = y == h ? "bloki.dach" : y < 0 ? "bloki.podloga"
                    : Math.abs(x) == w && Math.abs(z) == w ? "bloki.rogi" : "bloki.sciany";
            b.setType(mat(part), false);
            placed.add(b);
        }
        for (Block b : placed) {
            if (!(b.getBlockData() instanceof MultipleFacing data)) continue;
            for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST})
                data.setFace(f, original.containsKey(b.getRelative(f)));
            b.setBlockData(data, false);
        }
        trapped.put(t.getUniqueId(), System.currentTimeMillis() + seconds * 1000L);
        t.sendMessage(text(cfg.getString("wiadomosc")));
        Bukkit.getScheduler().runTaskLater(plugin, () -> placed.forEach(this::restore), seconds * 20L);
    }

    private void restore(Block b) {
        BlockData old = original.remove(b);
        if (old != null) b.setBlockData(old, false);
    }
    public void clear() { new ArrayList<>(original.keySet()).forEach(this::restore); }

    @EventHandler(ignoreCancelled = true) public void onBreak(BlockBreakEvent e) {
        if (original.containsKey(e.getBlock())) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onBurn(BlockBurnEvent e) {
        if (original.containsKey(e.getBlock())) e.setCancelled(true);
    }
    @EventHandler public void onExplode(EntityExplodeEvent e) { e.blockList().removeIf(original::containsKey); }
    @EventHandler public void onBlockExplode(BlockExplodeEvent e) { e.blockList().removeIf(original::containsKey); }
    @EventHandler(ignoreCancelled = true) public void onTeleport(PlayerTeleportEvent e) {
        String cause = e.getCause().name();
        if (trapped.getOrDefault(e.getPlayer().getUniqueId(), 0L) > System.currentTimeMillis()
                && (cause.equals("ENDER_PEARL") || cause.equals("CHORUS_FRUIT") || cause.equals("CONSUMABLE_EFFECT")))
            e.setCancelled(true);
    }
    @EventHandler public void onDeath(org.bukkit.event.entity.PlayerDeathEvent e) { trapped.remove(e.getEntity().getUniqueId()); }
}
