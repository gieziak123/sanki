package pl.eventowki.sanki;

import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.Input;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;

import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

public class SankiPlugin extends JavaPlugin implements Listener {
    private static class Ride {
        ArmorStand seat; ItemDisplay model; Location pos;
        double speed, fall; float yaw; int ticks;
    }
    private final Map<UUID, Ride> rides = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private NamespacedKey key;
    private Klatka klatka;
    private Plaszcz plaszcz;
    private Spodnie spodnie;

    @Override public void onEnable() {
        klatka = new Klatka(this);
        plaszcz = new Plaszcz(this);
        new Tarcza(this);
        spodnie = new Spodnie(this);
        saveDefaultConfig();
        key = new NamespacedKey(this, "sanki");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1, 1);
    }
    @Override public void onDisable() { if (klatka != null) klatka.clear(); if (plaszcz != null) plaszcz.clear(); if (spodnie != null) spodnie.clear(); new ArrayList<>(rides.keySet()).forEach(this::stop); }

    private Component text(String s) { return MiniMessage.miniMessage().deserialize(s); }
    private double num(String path) { return getConfig().getDouble(path); }

    private ItemStack item() {
        Material m = Material.matchMaterial(getConfig().getString("item.material", "STICK"));
        ItemStack it = new ItemStack(m == null ? Material.STICK : m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(text(getConfig().getString("item.name")));
        meta.lore(getConfig().getStringList("item.lore").stream().map(this::text).toList());
        meta.setItemModel(NamespacedKey.fromString(getConfig().getString("item.model")));
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        var cd = meta.getUseCooldown();
        cd.setCooldownSeconds((float) Math.max(1, getConfig().getLong("odnowienie")));
        cd.setCooldownGroup(key);
        meta.setUseCooldown(cd);
        it.setItemMeta(meta);
        return it;
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length > 0 && a[0].equalsIgnoreCase("reload")) {
            reloadConfig(); s.sendMessage("Sanki: przeladowano."); return true;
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
        if (!p.hasPermission("sanki.use") || p.isInsideVehicle()) return;
        if (getConfig().getStringList("zablokowane-swiaty").contains(p.getWorld().getName())) {
            p.sendMessage(text(getConfig().getString("wiadomosci.swiat"))); return;
        }
        long left = cooldowns.getOrDefault(p.getUniqueId(), 0L) - System.currentTimeMillis();
        if (left > 0) {
            p.sendMessage(text(getConfig().getString("wiadomosci.cooldown").replace("%s", "" + (left + 999) / 1000)));
            return;
        }
        start(p);
    }

    private void start(Player p) {
        Ride r = new Ride();
        r.pos = p.getLocation(); r.yaw = r.pos.getYaw(); r.pos.setPitch(0);
        r.ticks = getConfig().getInt("czas-uzycia") * 20;
        r.seat = p.getWorld().spawn(seatAt(r), ArmorStand.class, a -> {
            a.setMarker(true); a.setInvisible(true); a.setGravity(false); a.setPersistent(false);
        });
        r.model = p.getWorld().spawn(modelAt(r), ItemDisplay.class, d -> {
            float s = (float) num("model.skala");
            d.setItemStack(item()); d.setPersistent(false); d.setTeleportDuration(2);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f()));
        });
        r.seat.addPassenger(p);
        rides.put(p.getUniqueId(), r);
    }

    private Location seatAt(Ride r) { return r.pos.clone().add(0, num("model.siedzenie"), 0); }
    private Location modelAt(Ride r) {
        Location l = r.pos.clone().add(0, num("model.wysokosc"), 0);
        l.setYaw(r.yaw + (float) num("model.obrot"));
        return l;
    }

    private void tick() {
        for (UUID id : new ArrayList<>(rides.keySet())) {
            Ride r = rides.get(id);
            Player p = Bukkit.getPlayer(id);
            if (p == null || !r.seat.isValid() || !r.seat.getPassengers().contains(p)) { stop(id); continue; }
            if (--r.ticks <= 0) { p.sendMessage(text(getConfig().getString("wiadomosci.koniec"))); stop(id); continue; }
            p.sendActionBar(text("<aqua>Sanki: " + (r.ticks / 20 + 1) + " s"));
            move(p, r);
            r.seat.teleport(seatAt(r), TeleportFlag.EntityState.RETAIN_PASSENGERS);
            r.model.teleport(modelAt(r));
        }
    }

    private void move(Player p, Ride r) {
        Input in = p.getCurrentInput();
        Material under = r.pos.clone().add(0, -0.2, 0).getBlock().getType();
        boolean slippery = under.name().contains("ICE") || under.name().contains("SNOW");
        double max = num("jazda.max-predkosc") * (slippery ? num("jazda.mnoznik-lod-snieg") : 1);
        if (in.isLeft()) r.yaw -= (float) num("jazda.skret");
        if (in.isRight()) r.yaw += (float) num("jazda.skret");
        if (in.isForward()) r.speed += num("jazda.przyspieszenie");
        else if (in.isBackward()) r.speed -= num("jazda.przyspieszenie");
        else r.speed *= num("jazda.tarcie");
        r.speed = Math.max(-num("jazda.predkosc-wstecz"), Math.min(max, r.speed));

        double step = num("jazda.wysokosc-wjazdu");
        double rad = Math.toRadians(r.yaw);
        Location next = r.pos.clone().add(-Math.sin(rad) * r.speed, 0, Math.cos(rad) * r.speed);
        double ground = ground(next, step);
        double y = Double.isNaN(ground) ? r.pos.getY() : Math.max(ground, r.pos.getY());
        Location head = next.clone(); head.setY(y);
        if (ground - r.pos.getY() > step + 0.01 || !head.clone().add(0, 0.3, 0).getBlock().isPassable() && ground < y
                || !head.add(0, 1.2, 0).getBlock().isPassable()) {
            r.speed = 0; next = r.pos.clone(); ground = ground(next, step);
        }
        if (!Double.isNaN(ground) && ground >= r.pos.getY() - 0.05) { next.setY(ground); r.fall = 0; }
        else {
            r.fall = Math.min(1.0, r.fall + 0.08);
            double target = next.getY() - r.fall;
            next.setY(Double.isNaN(ground) ? target : Math.max(ground, target));
        }
        r.pos = next;
    }

    /** Wysokosc gornej powierzchni bloku pod punktem, NaN gdy nic nie ma w zasiegu. */
    private double ground(Location at, double step) {
        Location from = at.clone().add(0, step + 0.05, 0);
        RayTraceResult hit = from.getWorld().rayTraceBlocks(from, new Vector(0, -1, 0), step + 3, FluidCollisionMode.NEVER, true);
        return hit == null ? Double.NaN : hit.getHitPosition().getY();
    }

    private void stop(UUID id) {
        Ride r = rides.remove(id);
        if (r == null) return;
        r.seat.remove(); r.model.remove();
        Player p = Bukkit.getPlayer(id);
        int ticks = (int) (getConfig().getLong("odnowienie") * 20);
        if (p != null && ticks > 0) p.setCooldown(item(), ticks);
        cooldowns.put(id, System.currentTimeMillis() + getConfig().getLong("odnowienie") * 1000);
    }

    @EventHandler public void onDismount(EntityDismountEvent e) {
        Ride r = rides.get(e.getEntity().getUniqueId());
        if (r != null && r.seat.equals(e.getDismounted())) stop(e.getEntity().getUniqueId());
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) { stop(e.getPlayer().getUniqueId()); }
    @EventHandler public void onDeath(PlayerDeathEvent e) { stop(e.getEntity().getUniqueId()); }
}
