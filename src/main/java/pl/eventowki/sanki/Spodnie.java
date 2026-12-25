package pl.eventowki.sanki;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.util.*;

public class Spodnie implements Listener, CommandExecutor {
    private final NamespacedKey key;
    private final SankiPlugin plugin;
    private YamlConfiguration cfg;
    private final Map<UUID, Long> lastSneak = new HashMap<>();
    private final Map<UUID, Integer> active = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    public Spodnie(SankiPlugin plugin) {
        this.plugin = plugin;
        key = new NamespacedKey(plugin, "skrzat");
        load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("spodnie").setExecutor(this);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1, 1);
    }

    private void load() {
        File f = new File(plugin.getDataFolder(), "spodnie.yml");
        if (!f.exists()) plugin.saveResource("spodnie.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
    }
    private Component text(String s) { return MiniMessage.miniMessage().deserialize(s); }

    private ItemStack item() {
        Material m = Material.matchMaterial(cfg.getString("material", ""));
        ItemStack it = new ItemStack(m == null ? Material.DIAMOND_LEGGINGS : m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(text(cfg.getString("nazwa")));
        meta.lore(cfg.getStringList("opis").stream().map(this::text).toList());
        meta.setItemModel(NamespacedKey.fromString("santa:elf_pants"));
        var eq = meta.getEquippable();
        eq.setSlot(EquipmentSlot.LEGS);
        eq.setModel(NamespacedKey.fromString("santa:skrzat"));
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
        ItemStack it = p.getInventory().getLeggings();
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key);
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length > 0 && a[0].equalsIgnoreCase("reload")) {
            load(); s.sendMessage("Spodnie: przeladowano."); return true;
        }
        if (a.length > 0 && a[0].equalsIgnoreCase("give")) {
            Player p = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : (s instanceof Player pl ? pl : null);
            if (p == null) { s.sendMessage("Nie ma takiego gracza."); return true; }
            p.getInventory().addItem(item()); return true;
        }
        return false;
    }

    @EventHandler public void onSneak(PlayerToggleSneakEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (!e.isSneaking() || active.containsKey(id) || !wears(p)) return;
        long now = System.currentTimeMillis();
        Long prev = lastSneak.put(id, now);
        if (prev == null || now - prev > cfg.getLong("czas-na-podwojny-shift-ms")) return;
        lastSneak.remove(id);
        long left = cooldowns.getOrDefault(id, 0L) - now;
        if (left > 0) { p.sendActionBar(text("<red>Poczekaj jeszcze " + (left + 999) / 1000 + " s")); return; }
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (scale == null) return;
        scale.removeModifier(key);
        scale.addTransientModifier(new AttributeModifier(key, cfg.getDouble("rozmiar") - 1,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        active.put(id, cfg.getInt("czas-trwania") * 20);
        effects(p);
    }

    private void tick() {
        for (UUID id : new ArrayList<>(active.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) { active.remove(id); continue; }
            int left = active.get(id) - 1;
            if (left > 0 && wears(p)) {
                active.put(id, left);
                if (left % 10 == 0) p.sendActionBar(text("<green>Mały skrzat: " + (left / 20 + 1) + " s"));
            } else if (fits(p)) end(p);
            else { active.put(id, 1); p.sendActionBar(text("<yellow>Za mało miejsca, żeby urosnąć")); }
        }
    }

    /** Czy gracz zmiesci sie po powrocie do normalnego rozmiaru. */
    private boolean fits(Player p) {
        Location l = p.getLocation();
        for (double x : new double[]{-0.29, 0.29})
            for (double z : new double[]{-0.29, 0.29})
                for (double y : new double[]{0.6, 1.2, 1.75})
                    if (!l.clone().add(x, y, z).getBlock().isPassable()) return false;
        return true;
    }

    private void end(Player p) {
        UUID id = p.getUniqueId();
        if (active.remove(id) == null) return;
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (scale != null) scale.removeModifier(key);
        effects(p);
        int cd = cfg.getInt("odnowienie");
        cooldowns.put(id, System.currentTimeMillis() + cd * 1000L);
        p.setCooldown(item(), cd * 20);
    }

    private void effects(Player p) {
        if (cfg.getBoolean("czasteczki"))
            p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 0.6, 0), 20, 0.4, 0.5, 0.4);
        if (cfg.getBoolean("dzwiek")) p.getWorld().playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.8f);
    }

    public void clear() { for (UUID id : new ArrayList<>(active.keySet())) { Player p = Bukkit.getPlayer(id); if (p != null) end(p); } }
    @EventHandler public void onQuit(PlayerQuitEvent e) { end(e.getPlayer()); }
    @EventHandler public void onDeath(PlayerDeathEvent e) { end(e.getEntity()); }
}
