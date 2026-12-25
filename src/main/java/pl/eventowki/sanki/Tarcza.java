package pl.eventowki.sanki;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.*;

public class Tarcza implements Listener, CommandExecutor {
    private final SankiPlugin plugin;
    private final NamespacedKey key;
    private YamlConfiguration cfg;
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    public Tarcza(SankiPlugin plugin) {
        this.plugin = plugin;
        key = new NamespacedKey(plugin, "tarcza");
        load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("tarcza").setExecutor(this);
    }

    private void load() {
        File f = new File(plugin.getDataFolder(), "tarcza.yml");
        if (!f.exists()) plugin.saveResource("tarcza.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
    }
    private Component text(String s) { return MiniMessage.miniMessage().deserialize(s); }

    private ItemStack item() {
        ItemStack it = new ItemStack(Material.SHIELD);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(text(cfg.getString("nazwa")));
        meta.lore(cfg.getStringList("opis").stream().map(this::text).toList());
        meta.setItemModel(NamespacedKey.fromString("santa:ice_shield"));
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        if (cfg.getBoolean("cooldown-blokuje-tarcze")) {
            var cd = meta.getUseCooldown();
            cd.setCooldownSeconds(0.05f);
            cd.setCooldownGroup(key);
            meta.setUseCooldown(cd);
        }
        it.setItemMeta(meta);
        return it;
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length > 0 && a[0].equalsIgnoreCase("reload")) {
            load(); s.sendMessage("Tarcza: przeladowano."); return true;
        }
        if (a.length > 0 && a[0].equalsIgnoreCase("give")) {
            Player p = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : (s instanceof Player pl ? pl : null);
            if (p == null) { s.sendMessage("Nie ma takiego gracza."); return true; }
            p.getInventory().addItem(item()); return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.MONITOR)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player p) || !(e.getDamager() instanceof LivingEntity attacker)) return;
        if (!p.isBlocking() || e.getDamage(DamageModifier.BLOCKING) >= 0) return;
        ItemStack shield = p.getActiveItem().clone();
        if (!shield.hasItemMeta() || !shield.getItemMeta().getPersistentDataContainer().has(key)) return;
        ItemStack weapon = attacker.getEquipment() == null ? null : attacker.getEquipment().getItemInMainHand();
        boolean axe = weapon != null && weapon.getType().name().endsWith("_AXE");
        if (axe && !cfg.getBoolean("odpychaj-przy-siekierze")) return;
        if (cooldowns.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis()) return;

        double blocks = cfg.getDouble("odepchniecie");
        Vector dir = attacker.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() < 0.001) dir = p.getLocation().getDirection().setY(0);
        Vector push = dir.normalize().multiply(blocks * 0.3).setY(cfg.getDouble("podbicie"));
        Bukkit.getScheduler().runTask(plugin, () -> attacker.setVelocity(push));
        if (cfg.getBoolean("dzwiek")) p.getWorld().playSound(p.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.6f, 1.5f);
        if (cfg.getBoolean("czasteczki"))
            p.getWorld().spawnParticle(Particle.SNOWFLAKE, attacker.getLocation().add(0, 1, 0), 20, 0.3, 0.4, 0.3, 0.05);

        int seconds = cfg.getInt("odnowienie");
        if (seconds > 0) {
            cooldowns.put(p.getUniqueId(), System.currentTimeMillis() + seconds * 1000L);
            if (cfg.getBoolean("cooldown-blokuje-tarcze")) p.setCooldown(shield, seconds * 20);
        }
    }
}
