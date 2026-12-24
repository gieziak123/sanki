package pl.eventowki.sanki;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.util.*;

public class Plaszcz implements Listener, CommandExecutor {
    private final SankiPlugin plugin;
    private final NamespacedKey key;
    private YamlConfiguration cfg;
    private final Map<UUID, Integer> charge = new HashMap<>();
    private final Map<UUID, Location> last = new HashMap<>();
    private final Map<UUID, Integer> active = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Set<UUID> gaveEffect = new HashSet<>();

    public Plaszcz(SankiPlugin plugin) {
        this.plugin = plugin;
        key = new NamespacedKey(plugin, "plaszcz");
        load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("plaszcz").setExecutor(this);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1, 1);
    }

    private void load() {
        File f = new File(plugin.getDataFolder(), "plaszcz.yml");
        if (!f.exists()) plugin.saveResource("plaszcz.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
    }
    private Component text(String s) { return MiniMessage.miniMessage().deserialize(s); }
    private boolean on(String path) { return cfg.getBoolean(path); }

    private ItemStack item() {
        Material m = Material.matchMaterial(cfg.getString("material", ""));
        ItemStack it = new ItemStack(m == null ? Material.DIAMOND_CHESTPLATE : m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(text(cfg.getString("nazwa")));
        meta.lore(cfg.getStringList("opis").stream().map(this::text).toList());
        meta.setItemModel(NamespacedKey.fromString("santa:frost_cloak"));
        var eq = meta.getEquippable();
        eq.setSlot(EquipmentSlot.CHEST);
        eq.setModel(NamespacedKey.fromString("santa:frost"));
        meta.setEquippable(eq);
        var cd = meta.getUseCooldown();
        cd.setCooldownSeconds(Math.max(1, cfg.getInt("odnowienie")));
        cd.setCooldownGroup(key);
        meta.setUseCooldown(cd);
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private boolean wears(Player p) {
        ItemStack it = p.getInventory().getChestplate();
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key);
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length > 0 && a[0].equalsIgnoreCase("reload")) {
            load(); s.sendMessage("Plaszcz: przeladowano."); return true;
        }
        if (a.length > 0 && a[0].equalsIgnoreCase("give")) {
            Player p = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : (s instanceof Player pl ? pl : null);
            if (p == null) { s.sendMessage("Nie ma takiego gracza."); return true; }
            p.getInventory().addItem(item()); return true;
        }
        return false;
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            Location now = p.getLocation(), before = last.get(id);
            boolean moved = before != null && (before.getWorld() != now.getWorld() || before.distanceSquared(now) > 0.0025);
            Integer left = active.get(id);
            if (left != null) {
                // przy aktywnym plaszczu "last" to miejsce znikniecia
                if (!wears(p) || left <= 0
                        || on("widoczny-po-ruchu") && moved
                        || on("widoczny-po-puszczeniu-shifta") && !p.isSneaking()) { reveal(p); continue; }
                active.put(id, left - 1);
                if (left % 10 == 0) p.sendActionBar(text("<aqua>❄ Niewidzialny: " + (left / 20 + 1) + " s"));
                continue;
            }
            last.put(id, now);
            if (!p.isSneaking() || !wears(p) || on("wymagaj-bezruchu") && moved
                    || cooldowns.getOrDefault(id, 0L) > System.currentTimeMillis()) { charge.remove(id); continue; }
            int need = Math.max(1, (int) (cfg.getDouble("czas-shiftowania") * 20));
            int c = charge.merge(id, 1, Integer::sum);
            if (c >= need) vanish(p);
            else if (c % 5 == 0) {
                int bars = c * 10 / need;
                p.sendActionBar(text("<aqua>" + "■".repeat(bars) + "<dark_gray>" + "■".repeat(10 - bars)));
            }
        }
    }

    private void vanish(Player p) {
        UUID id = p.getUniqueId();
        charge.remove(id);
        active.put(id, cfg.getInt("czas-niewidzialnosci") * 20);
        last.put(id, p.getLocation());
        if (!p.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, false, false));
            gaveEffect.add(id);
        }
        if (on("ukryj-zbroje-i-nick"))
            for (Player o : Bukkit.getOnlinePlayers()) if (!o.equals(p)) o.hidePlayer(plugin, p);
        effects(p);
    }

    private void reveal(Player p) {
        UUID id = p.getUniqueId();
        if (active.remove(id) == null) return;
        if (gaveEffect.remove(id)) p.removePotionEffect(PotionEffectType.INVISIBILITY);
        for (Player o : Bukkit.getOnlinePlayers()) o.showPlayer(plugin, p);
        effects(p);
        int cd = cfg.getInt("odnowienie");
        cooldowns.put(id, System.currentTimeMillis() + cd * 1000L);
        p.setCooldown(item(), cd * 20);
    }

    private void effects(Player p) {
        if (on("czasteczki")) p.getWorld().spawnParticle(Particle.SNOWFLAKE, p.getLocation().add(0, 1, 0), 40, 0.4, 0.6, 0.4, 0.02);
        if (on("dzwiek")) p.getWorld().playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.4f);
    }

    public void clear() { for (Player p : Bukkit.getOnlinePlayers()) reveal(p); }

    @EventHandler(ignoreCancelled = true) public void onDamage(EntityDamageByEntityEvent e) {
        var d = e.getDamager() instanceof Projectile pr ? pr.getShooter() : e.getDamager();
        if (d instanceof Player a && active.containsKey(a.getUniqueId()) && on("widoczny-po-uderzeniu")) reveal(a);
        if (e.getEntity() instanceof Player v && active.containsKey(v.getUniqueId()) && on("widoczny-po-obrazeniach")) reveal(v);
    }
    @EventHandler public void onJoin(PlayerJoinEvent e) {
        if (!on("ukryj-zbroje-i-nick")) return;
        for (UUID id : active.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) e.getPlayer().hidePlayer(plugin, p);
        }
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) { reveal(e.getPlayer()); }
    @EventHandler public void onDeath(PlayerDeathEvent e) { reveal(e.getEntity()); }
}
