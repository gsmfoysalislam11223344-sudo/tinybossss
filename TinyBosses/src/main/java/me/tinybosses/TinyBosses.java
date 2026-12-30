package me.tinybosses;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class TinyBosses extends JavaPlugin implements Listener {

    private NamespacedKey itemKey, unlockedKey, activeKey, petKey, allyKey;
    private final Map<UUID, Entity> pets = new HashMap<>();
    private final Map<UUID, Long> allyCooldown = new HashMap<>();
    private final Set<Entity> allies = new HashSet<>();
    private long tick;

    private static final class Menu implements InventoryHolder {
        Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        itemKey = new NamespacedKey(this, "item");
        unlockedKey = new NamespacedKey(this, "unlocked");
        activeKey = new NamespacedKey(this, "active");
        petKey = new NamespacedKey(this, "pet");
        allyKey = new NamespacedKey(this, "ally");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::update, 20L, 2L);
    }

    @Override
    public void onDisable() {
        pets.values().forEach(Entity::remove);
        pets.clear();
        allies.forEach(Entity::remove);
        allies.clear();
    }

    // ---------- data ----------

    private PetType active(Player p) {
        String id = p.getPersistentDataContainer().get(activeKey, PersistentDataType.STRING);
        return id == null ? null : PetType.byId(id);
    }

    private Set<String> unlocked(Player p) {
        String s = p.getPersistentDataContainer().getOrDefault(unlockedKey, PersistentDataType.STRING, "");
        Set<String> set = new LinkedHashSet<>(Arrays.asList(s.split(",")));
        set.remove("");
        return set;
    }

    private void unlock(Player p, PetType t) {
        Set<String> set = unlocked(p);
        set.add(t.id);
        p.getPersistentDataContainer().set(unlockedKey, PersistentDataType.STRING, String.join(",", set));
    }

    private void summon(Player p, PetType t) {
        dismiss(p);
        p.getPersistentDataContainer().set(activeKey, PersistentDataType.STRING, t.id);
        say(p, t.title + " is following you. " + t.ability + ".", NamedTextColor.GREEN);
    }

    private void dismiss(Player p) {
        Entity e = pets.remove(p.getUniqueId());
        if (e != null) e.remove();
        p.getPersistentDataContainer().remove(activeKey);
    }

    private void say(CommandSender to, String msg, NamedTextColor color) {
        to.sendMessage(Component.text(msg, color));
    }

    // ---------- pet body and following ----------

    private Entity spawnPet(Player p, PetType t, Location at) {
        if (t.body == null) {
            return at.getWorld().spawn(at, ItemDisplay.class, d -> {
                d.setItemStack(new ItemStack(t.icon));
                d.setTeleportDuration(3);
                var tr = d.getTransformation();
                tr.getScale().set((float) t.scale);
                d.setTransformation(tr);
                prepare(d, p, t);
            });
        }
        Class<? extends Entity> type = t.body.getEntityClass();
        return at.getWorld().spawn(at, type, e -> {
            if (e instanceof LivingEntity le) {
                le.setAI(false);
                le.setCollidable(false);
                AttributeInstance scale = le.getAttribute(Attribute.SCALE);
                if (scale != null) scale.setBaseValue(t.scale);
            }
            if (e instanceof Wither w && w.getBossBar() != null) w.getBossBar().setVisible(false);
            prepare(e, p, t);
        });
    }

    private void prepare(Entity e, Player owner, PetType t) {
        e.setPersistent(false);
        e.setInvulnerable(true);
        e.setSilent(true);
        e.setGravity(false);
        e.customName(Component.text(owner.getName() + "'s " + t.title, NamedTextColor.AQUA));
        e.setCustomNameVisible(true);
        e.getPersistentDataContainer().set(petKey, PersistentDataType.BYTE, (byte) 1);
    }

    private void update() {
        tick += 2;
        allies.removeIf(a -> !a.isValid());
        for (Player p : getServer().getOnlinePlayers()) {
            PetType t = active(p);
            Entity pet = pets.get(p.getUniqueId());
            if (t == null || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) {
                if (pet != null) pet.remove();
                pets.remove(p.getUniqueId());
                continue;
            }
            float yaw = p.getLocation().getYaw();
            double rad = Math.toRadians(yaw + 135);
            Location goal = p.getLocation().add(-Math.sin(rad) * 1.4,
                    1.2 + Math.sin(tick / 10.0) * 0.15, Math.cos(rad) * 1.4);
            goal.setYaw(yaw);
            goal.setPitch(0);

            if (pet == null || !pet.isValid() || pet.getWorld() != p.getWorld()) {
                if (pet != null) pet.remove();
                pets.put(p.getUniqueId(), spawnPet(p, t, goal));
            } else {
                Location from = pet.getLocation();
                if (from.distanceSquared(goal) < 144) {
                    Vector step = goal.toVector().subtract(from.toVector()).multiply(0.35);
                    Location next = from.add(step);
                    next.setYaw(yaw);
                    next.setPitch(0);
                    pet.teleport(next);
                } else {
                    pet.teleport(goal);
                }
            }
            ability(p, t);
        }
    }

    // ---------- abilities ----------

    private void effect(Player p, PotionEffectType type, int level) {
        p.addPotionEffect(new PotionEffect(type, 60, level, true, false, true));
    }

    private void ability(Player p, PetType t) {
        if (p.isGliding() && t == PetType.WYRM && p.isSneaking()) {
            Vector push = p.getLocation().getDirection().multiply(getConfig().getDouble("wyrm-boost", 1.3));
            p.setVelocity(p.getVelocity().multiply(0.6).add(push.multiply(0.4)));
            p.getWorld().spawnParticle(Particle.FLAME, p.getLocation(), 4, 0.2, 0.2, 0.2, 0.01);
        }
        if (tick % 20 != 0) return;
        if (t == PetType.BUBBLE) {
            effect(p, PotionEffectType.WATER_BREATHING, 0);
            effect(p, PotionEffectType.DOLPHINS_GRACE, 0);
        } else if (t == PetType.WHISPER) {
            effect(p, PotionEffectType.STRENGTH, 0);
            if (tick % 60 == 0) blast(p);
        }
    }

    private void blast(Player p) {
        double r = getConfig().getDouble("whisper-range", 7);
        for (Entity e : p.getNearbyEntities(r, r, r)) {
            if (e instanceof Enemy && e instanceof LivingEntity target && !isPet(e) && p.hasLineOfSight(e)) {
                p.getWorld().spawnParticle(Particle.SONIC_BOOM, target.getLocation().add(0, 1, 0), 1);
                p.getWorld().playSound(target.getLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 0.6f, 1.4f);
                target.damage(getConfig().getDouble("whisper-damage", 10), p);
                return;
            }
        }
    }

    private boolean isPet(Entity e) {
        return e.getPersistentDataContainer().has(petKey);
    }

    private void callAlly(Player p, Location at) {
        long now = System.currentTimeMillis();
        if (now < allyCooldown.getOrDefault(p.getUniqueId(), 0L)) return;
        allyCooldown.put(p.getUniqueId(), now + getConfig().getLong("ally-cooldown-seconds", 10) * 1000);
        Wolf wolf = at.getWorld().spawn(at, Wolf.class, w -> {
            w.setOwner(p);
            w.setPersistent(false);
            w.setBreed(false);
            w.customName(Component.text("Skull Ally", NamedTextColor.DARK_GRAY));
            w.getPersistentDataContainer().set(allyKey, PersistentDataType.BYTE, (byte) 1);
        });
        allies.add(wolf);
        p.getNearbyEntities(12, 6, 12).stream()
                .filter(e -> e instanceof Enemy && e instanceof LivingEntity && !isPet(e) && !e.isDead())
                .findFirst().ifPresent(e -> wolf.setTarget((LivingEntity) e));
        getServer().getScheduler().runTaskLater(this, wolf::remove,
                getConfig().getLong("ally-seconds", 20) * 20);
    }

    // ---------- events ----------

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        if (dead.getPersistentDataContainer().has(allyKey)) {
            e.getDrops().clear();
            e.setDroppedExp(0);
            return;
        }
        Player killer = dead.getKiller();
        if (killer == null || isPet(dead)) return;
        if (active(killer) == PetType.SKULL) callAlly(killer, dead.getLocation());

        for (PetType t : PetType.values()) {
            String path = "pets." + t.id;
            if (!dead.getType().name().equalsIgnoreCase(getConfig().getString(path + ".boss"))) continue;
            if (ThreadLocalRandom.current().nextDouble() >= getConfig().getDouble(path + ".drop-chance")) continue;
            // Straight to the inventory so lava and the void can't destroy it
            killer.getInventory().addItem(petItem(t)).values()
                    .forEach(i -> killer.getWorld().dropItem(killer.getLocation(), i));
            say(killer, "You won the " + t.title + " charm! Right-click it to tame.", NamedTextColor.GOLD);
        }
    }

    private Material tameItem(PetType t) {
        Material m = Material.matchMaterial(getConfig().getString("pets." + t.id + ".tame", ""));
        return m == null ? Material.EMERALD : m;
    }

    private ItemStack petItem(PetType t) {
        ItemStack item = new ItemStack(t.icon);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(t.title + " Charm", NamedTextColor.GOLD));
        meta.lore(List.of(
                Component.text(t.ability, NamedTextColor.GRAY),
                Component.text("Right-click while carrying " + tameItem(t).name().toLowerCase().replace('_', ' '),
                        NamedTextColor.YELLOW)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, t.id);
        item.setItemMeta(meta);
        return item;
    }

    private String charmId(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack item = e.getItem();
        if (item == null) return;
        String id = charmId(item);
        if (id != null) {
            e.setCancelled(true); // stops skulls being placed
            PetType t = PetType.byId(id);
            if (t == null || e.getHand() != EquipmentSlot.HAND) return;
            if (unlocked(p).contains(t.id)) {
                say(p, "You already own this pet. Trade the charm to a friend!", NamedTextColor.RED);
                return;
            }
            Material need = tameItem(t);
            for (ItemStack s : p.getInventory().getStorageContents()) {
                if (s != null && s.getType() == need && charmId(s) == null) {
                    s.setAmount(s.getAmount() - 1);
                    item.setAmount(item.getAmount() - 1);
                    unlock(p, t);
                    summon(p, t);
                    return;
                }
            }
            say(p, "You need: " + need.name().toLowerCase().replace('_', ' '), NamedTextColor.RED);
        } else if (e.getHand() == EquipmentSlot.HAND && item.getType() == Material.POISONOUS_POTATO
                && active(p) == PetType.TATER && !p.hasPotionEffect(PotionEffectType.ABSORPTION)) {
            e.setCancelled(true);
            item.setAmount(item.getAmount() - 1);
            p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 20 * 20, 1));
            p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 20 * 60, 1));
            say(p, "Tater Tot munches happily and protects you!", NamedTextColor.GREEN);
        }
    }

    @EventHandler
    public void onElytraWear(PlayerItemDamageEvent e) {
        if (e.getItem().getType() == Material.ELYTRA && active(e.getPlayer()) == PetType.WYRM) e.setCancelled(true);
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (isPet(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onPetClick(PlayerInteractEntityEvent e) {
        if (isPet(e.getRightClicked())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Entity pet = pets.remove(e.getPlayer().getUniqueId());
        if (pet != null) pet.remove();
    }

    // ---------- menu and command ----------

    private void openMenu(Player p) {
        Menu menu = new Menu();
        menu.inv = getServer().createInventory(menu, 9, Component.text("Your Tiny Bosses"));
        Set<String> owned = unlocked(p);
        for (PetType t : PetType.values()) {
            boolean has = owned.contains(t.id);
            ItemStack item = new ItemStack(has ? t.icon : Material.GRAY_DYE);
            ItemMeta meta = item.getItemMeta();
            meta.displayName(Component.text(t.title, has ? NamedTextColor.GREEN : NamedTextColor.GRAY));
            String source = getConfig().getString("pets." + t.id + ".boss", "?").toLowerCase().replace('_', ' ');
            meta.lore(List.of(Component.text(t.ability, NamedTextColor.GRAY),
                    Component.text(has ? "Click to summon" : "Locked: defeat a " + source, NamedTextColor.YELLOW)));
            item.setItemMeta(meta);
            menu.inv.setItem(t.ordinal(), item);
        }
        ItemStack off = new ItemStack(Material.BARRIER);
        ItemMeta meta = off.getItemMeta();
        meta.displayName(Component.text("Send pet away", NamedTextColor.RED));
        off.setItemMeta(meta);
        menu.inv.setItem(8, off);
        p.openInventory(menu.inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int slot = e.getRawSlot();
        if (slot == 8) {
            dismiss(p);
        } else if (slot >= 0 && slot < PetType.values().length) {
            PetType t = PetType.values()[slot];
            if (!unlocked(p).contains(t.id)) return;
            summon(p, t);
        } else return;
        getServer().getScheduler().runTask(this, () -> p.closeInventory());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        boolean admin = sender.hasPermission("tinybosses.admin");
        if (args.length == 1 && args[0].equalsIgnoreCase("reload") && admin) {
            reloadConfig();
            say(sender, "TinyBosses reloaded.", NamedTextColor.GREEN);
        } else if (args.length == 3 && args[0].equalsIgnoreCase("give") && admin) {
            Player target = getServer().getPlayerExact(args[1]);
            PetType t = PetType.byId(args[2]);
            if (target == null || t == null) {
                say(sender, "Unknown player or pet (skull, whisper, bubble, tater, wyrm).", NamedTextColor.RED);
            } else {
                target.getInventory().addItem(petItem(t)).values()
                        .forEach(i -> target.getWorld().dropItem(target.getLocation(), i));
                say(sender, "Charm given.", NamedTextColor.GREEN);
            }
        } else if (sender instanceof Player p) {
            if (args.length == 0) openMenu(p);
            else if (args[0].equalsIgnoreCase("off")) dismiss(p);
            else {
                PetType t = PetType.byId(args[0]);
                if (t != null && unlocked(p).contains(t.id)) summon(p, t);
                else say(p, "You don't own that pet.", NamedTextColor.RED);
            }
        } else {
            say(sender, "Use: pet give <player> <name>", NamedTextColor.RED);
        }
        return true;
    }
}
