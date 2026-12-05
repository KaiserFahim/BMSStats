package com.bms.stats;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Counts boss kills and Mythic Dungeon clears from now on (nothing stores them on the server).
 * Only LISTENS to events; it never changes fights. Saved in plugins/BMSStats/tracked-<season>.yml.
 *  - Boss kill: a MythicMobs mob listed under "bosses" dies. Everyone who hit it gets the kill;
 *    fight time = first hit until death.
 *  - Dungeon: a big MythicMobs mob (max health >= dungeon-boss-health) dies inside a dungeon world
 *    ("Bosses" board), and MythicDungeons' finish event, when the server has it ("Clears" board).
 */
final class BossTracker implements Listener {
    private final JavaPlugin plugin;
    private final File file;
    private final YamlConfiguration data;
    private final Map<String, String> bosses = new HashMap<>();   // mob internal name (lower) -> display
    private final Map<String, String> dungeons = new LinkedHashMap<>(); // world-name key (lower) -> display
    private final double dungeonBossHealth;
    private final Map<String, String> ores = new LinkedHashMap<>(); // part of the ItemsAdder block id -> ore name
    /** entity uuid -> {first hit ms, players who hit it} */
    private final Map<UUID, Object[]> fights = new HashMap<>();
    private boolean dirty;

    BossTracker(JavaPlugin plugin, String season) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "tracked-" + season + ".yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        if (!data.isSet("since")) data.set("since", LocalDate.now(ZoneId.of("Asia/Dhaka")).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)));
        ConfigurationSection b = plugin.getConfig().getConfigurationSection("bosses");
        if (b != null) for (String k : b.getKeys(false)) bosses.put(k.toLowerCase(Locale.ROOT), b.getString(k));
        ConfigurationSection d = plugin.getConfig().getConfigurationSection("dungeons");
        if (d != null) for (String k : d.getKeys(false)) dungeons.put(k.toLowerCase(Locale.ROOT), d.getString(k));
        dungeonBossHealth = plugin.getConfig().getDouble("dungeon-boss-health", 400);
        ConfigurationSection o = plugin.getConfig().getConfigurationSection("custom-ores");
        if (o != null) for (String k : o.getKeys(false)) ores.put(k.toLowerCase(Locale.ROOT), o.getString(k));
    }

    File file() { return file; }

    void register() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        boolean mm = hook("io.lumine.mythic.bukkit.events.MythicMobDeathEvent", this::onMythicDeath);
        int md = 0;
        for (String c : new String[]{
                "net.playavalon.mythicdungeons.api.events.dungeon.PlayerFinishDungeonEvent",
                "net.playavalon.mythicdungeons.api.events.dungeon.DungeonEndEvent",
                "net.playavalon.mythicdungeons.api.events.dungeon.DungeonCompleteEvent",
                "net.playavalon.mythicdungeons.api.events.dungeon.PlayerCompleteDungeonEvent"})
            if (hook(c, this::onDungeonFinish)) { md++; break; }
        boolean ia = hook("dev.lone.itemsadder.api.Events.CustomBlockBreakEvent", this::onCustomBlock);
        boolean cc = hook("net.momirealms.customcrops.api.event.CropBreakEvent", this::onCrop);
        boolean ae = hook("net.advancedplugins.ae.api.EnchantApplyEvent", this::onEnchant);
        plugin.getLogger().info("Activity tracking: ItemsAdder ores " + (ia ? "on" : "not found") + ", CustomCrops " + (cc ? "on" : "not found")
                + ", AdvancedEnchantments " + (ae ? "on" : "not found") + ", forge (smithing) on, " + ores.size() + " custom ores");
        plugin.getLogger().info("Boss tracking: MythicMobs " + (mm ? "on" : "not found") + ", " + bosses.size() + " bosses, "
                + dungeons.size() + " dungeons, MythicDungeons finish event " + (md > 0 ? "on" : "not found (bosses inside dungeons are still counted)"));
        Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 20L * 30, 20L * 30);
        Bukkit.getScheduler().runTaskTimer(plugin, () -> { long old = System.currentTimeMillis() - 3 * 3600_000L; fights.values().removeIf(f -> (long) f[0] < old); }, 20L * 600, 20L * 600);
    }

    interface Handler { void handle(Event e) throws Exception; }

    @SuppressWarnings("unchecked")
    private boolean hook(String className, Handler h) {
        try {
            Class<? extends Event> c = (Class<? extends Event>) Class.forName(className);
            Bukkit.getPluginManager().registerEvent(c, this, EventPriority.MONITOR, (l, e) -> {
                if (!c.isInstance(e)) return;
                try { h.handle(e); } catch (Throwable t) { plugin.getLogger().fine("tracker: " + t); }
            }, plugin, true);
            return true;
        } catch (Throwable t) { return false; }
    }

    // who hit which big mob, and when the fight started
    @SuppressWarnings("unchecked")
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity le) || le instanceof Player) return;
        Player p = null;
        Entity d = e.getDamager();
        if (d instanceof Player pl) p = pl;
        else if (d instanceof Projectile pr && pr.getShooter() instanceof Player pl) p = pl;
        if (p == null) return;
        if (maxHealth(le) < Math.min(100, dungeonBossHealth)) return; // ignore normal mobs
        Object[] f = fights.computeIfAbsent(le.getUniqueId(), k -> new Object[]{System.currentTimeMillis(), new HashSet<UUID>()});
        ((Set<UUID>) f[1]).add(p.getUniqueId());
        data.set("names." + p.getUniqueId(), p.getName());
    }

    /** Max health on any server version (the attribute was renamed in 1.21.3, getMaxHealth may be gone later). */
    static double maxHealth(LivingEntity le) {
        try {
            Object reg = Class.forName("org.bukkit.Registry").getField("ATTRIBUTE").get(null);
            Method get = reg.getClass().getMethod("get", org.bukkit.NamespacedKey.class);
            Object attr = get.invoke(reg, org.bukkit.NamespacedKey.minecraft("max_health"));
            if (attr == null) attr = get.invoke(reg, org.bukkit.NamespacedKey.minecraft("generic.max_health"));
            if (attr != null) {
                Method ga = null;
                for (Method m : le.getClass().getMethods()) if (m.getName().equals("getAttribute") && m.getParameterCount() == 1) { ga = m; break; }
                Object inst = ga == null ? null : ga.invoke(le, attr);
                if (inst != null) return ((Number) inst.getClass().getMethod("getValue").invoke(inst)).doubleValue();
            }
        } catch (Throwable ignored) { }
        try { return ((Number) le.getClass().getMethod("getMaxHealth").invoke(le)).doubleValue(); } catch (Throwable ignored) { }
        return le.getHealth();
    }

    private static Object call(Object o, String... methods) {
        for (String m : methods) {
            try { Method x = o.getClass().getMethod(m); return x.invoke(o); } catch (Throwable ignored) { }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void onMythicDeath(Event e) {
        Object type = call(e, "getMobType");
        String internal = type == null ? null : String.valueOf(call(type, "getInternalName"));
        Entity ent = (Entity) call(e, "getEntity");
        if (internal == null || ent == null) return;
        Object[] f = fights.remove(ent.getUniqueId());
        Set<UUID> who = f == null ? new HashSet<>() : (Set<UUID>) f[1];
        Object killer = call(e, "getKiller");
        if (killer instanceof Player kp) { who.add(kp.getUniqueId()); data.set("names." + kp.getUniqueId(), kp.getName()); }
        if (who.isEmpty()) return;
        long took = f == null ? 0 : System.currentTimeMillis() - (long) f[0];

        String boss = bosses.get(internal.toLowerCase(Locale.ROOT));
        if (boss != null) {
            String key = internal.toLowerCase(Locale.ROOT);
            data.set("boss." + key + ".name", boss);
            for (UUID u : who) {
                data.set("boss." + key + ".kills." + u, data.getInt("boss." + key + ".kills." + u) + 1);
                long best = data.getLong("boss." + key + ".best." + u, 0);
                if (took > 5000 && (best == 0 || took < best)) data.set("boss." + key + ".best." + u, took);
            }
            dirty = true;
            return;
        }
        // a big mob inside a dungeon world
        World w = ent.getWorld();
        String dk = dungeonOf(w == null ? "" : w.getName());
        if (dk != null && ent instanceof LivingEntity le) {
            if (maxHealth(le) >= dungeonBossHealth) {
                data.set("dungeon." + dk + ".name", dungeons.get(dk));
                for (UUID u : who) data.set("dungeon." + dk + ".bosses." + u, data.getInt("dungeon." + dk + ".bosses." + u) + 1);
                dirty = true;
            }
        }
    }

    private void onDungeonFinish(Event e) {
        Object p = call(e, "getPlayer");
        if (!(p instanceof Player)) { Object dp = call(e, "getDungeonPlayer", "getMythicPlayer"); if (dp != null) p = call(dp, "getPlayer"); }
        Object dungeon = call(e, "getDungeon", "getInstance");
        String name = null;
        if (dungeon != null) { Object n = call(dungeon, "getWorldName", "getName", "getFolderName"); if (n == null) { Object dd = call(dungeon, "getDungeon"); if (dd != null) n = call(dd, "getWorldName", "getName", "getFolderName"); } name = n == null ? null : String.valueOf(n); }
        if (name == null && p instanceof Player pl) name = pl.getWorld().getName();
        String dk = dungeonOf(name == null ? "" : name);
        if (dk == null) return;
        List<Player> players = new ArrayList<>();
        if (p instanceof Player pl) players.add(pl);
        else { Object list = call(e, "getPlayers"); if (list instanceof Collection<?> c) for (Object o : c) { if (o instanceof Player pl) players.add(pl); else { Object x = call(o, "getPlayer"); if (x instanceof Player pl) players.add(pl); } } }
        if (players.isEmpty()) return;
        data.set("dungeon." + dk + ".name", dungeons.get(dk));
        for (Player pl : players) { data.set("names." + pl.getUniqueId(), pl.getName()); data.set("dungeon." + dk + ".clears." + pl.getUniqueId(), data.getInt("dungeon." + dk + ".clears." + pl.getUniqueId()) + 1); }
        dirty = true;
    }

    // ---- other S5 activity, counted from now on -----------------------------------------------------
    /** Adds 1 to a counter: count.<key>.<player>, with the label and group the website shows. */
    private void count(String key, String label, String group, String desc, Player p) { count(key, label, group, desc, p, 1); }
    private void count(String key, String label, String group, String desc, Player p, int n) {
        if (n <= 0) return;
        data.set("count." + key + ".label", label); data.set("count." + key + ".group", group); data.set("count." + key + ".desc", desc);
        data.set("count." + key + ".players." + p.getUniqueId(), data.getInt("count." + key + ".players." + p.getUniqueId()) + n);
        data.set("names." + p.getUniqueId(), p.getName());
        dirty = true;
    }

    // ItemsAdder custom ores (Mythril, Silver, Malachite)
    private void onCustomBlock(Event e) {
        if (e instanceof org.bukkit.event.Cancellable c && c.isCancelled()) return;
        Object p = call(e, "getPlayer"), id = call(e, "getNamespacedID");
        if (!(p instanceof Player pl) || id == null) return;
        String s = String.valueOf(id).toLowerCase(Locale.ROOT);
        if (pl.getGameMode() == org.bukkit.GameMode.CREATIVE) return;
        for (Map.Entry<String, String> o : ores.entrySet())
            if (s.contains(o.getKey())) { count("ore_" + o.getKey(), o.getValue() + " Ore", "mining", o.getValue() + " ore blocks mined.", pl); count("ore_custom", "Custom Ores", "mining", "Mythril, Silver and Malachite ores mined together.", pl); return; }
    }

    // CustomCrops: a crop broken by a player
    private void onCrop(Event e) {
        if (e instanceof org.bukkit.event.Cancellable c && c.isCancelled()) return;
        Object p = call(e, "entityBreaker", "getEntityBreaker", "getPlayer");
        if (p instanceof Player pl) count("crops", "Crops Harvested", "skills", "Custom crops harvested (CustomCrops).", pl);
    }

    // AdvancedEnchantments: a custom enchant put on an item
    private void onEnchant(Event e) {
        if (e instanceof org.bukkit.event.Cancellable c && c.isCancelled()) return;
        Object p = call(e, "getPlayer");
        if (p instanceof Player pl) count("custom_enchants", "Custom Enchants Applied", "skills", "Custom enchants put on items.", pl);
    }

    // The Forge: Mythril / Silver / Malachite made onto gear at a smithing table
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSmith(org.bukkit.event.inventory.SmithItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player pl)) return;
        org.bukkit.inventory.ItemStack it = e.getCurrentItem() != null ? e.getCurrentItem() : e.getInventory().getResult();
        if (it == null) return;
        String s = (it.getType() + " " + (it.hasItemMeta() ? it.getItemMeta().toString() : "")).toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> o : ores.entrySet())
            if (s.contains(o.getKey())) { count("forge_" + o.getKey(), o.getValue() + " Gear Forged", "skills", o.getValue() + " armor, weapons and tools made at the forge.", pl); count("forge_all", "Gear Forged", "skills", "Custom gear made at the forge, all metals together.", pl); return; }
    }

    // Vanilla activity that S5 doesn't keep in its stats files: enchanting-table use and animal breeding
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTableEnchant(org.bukkit.event.enchantment.EnchantItemEvent e) {
        count("enchanted", "Items Enchanted", "activity", "Items enchanted at an enchanting table.", e.getEnchanter());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreed(org.bukkit.event.entity.EntityBreedEvent e) {
        if (e.getBreeder() instanceof Player pl) count("bred", "Animals Bred", "activity", "Animals bred.", pl);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMobKill(org.bukkit.event.entity.EntityDeathEvent e) {
        if (e.getEntity() instanceof Player) return;
        Player k = e.getEntity().getKiller();
        if (k != null) count("mob_kills", "Mobs Killed", "activity", "Mobs killed.", k);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(org.bukkit.event.inventory.CraftItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player pl)) return;
        org.bukkit.inventory.ItemStack r = e.getRecipe().getResult();
        int n = r.getAmount();
        if (e.isShiftClick()) { // shift-click crafts as many as the smallest stack in the grid allows
            int min = 64;
            for (org.bukkit.inventory.ItemStack i : e.getInventory().getMatrix()) if (i != null && !i.getType().isAir()) min = Math.min(min, i.getAmount());
            n *= min;
        }
        count("crafted", "Items Crafted", "activity", "Items crafted, all kinds together.", pl, n);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onJump(com.destroystokyo.paper.event.player.PlayerJumpEvent e) {
        count("jumps", "Jumps", "activity", "Times jumped.", e.getPlayer());
    }

    private String dungeonOf(String world) {
        String w = world.toLowerCase(Locale.ROOT);
        for (String k : dungeons.keySet()) if (w.contains(k)) return k;
        return null;
    }

    void flush() {
        if (!dirty) return;
        dirty = false;
        String text = data.saveToString();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try { file.getParentFile().mkdirs(); java.nio.file.Files.writeString(file.toPath(), text); } catch (Exception ex) { plugin.getLogger().warning("Could not save " + file.getName() + ": " + ex); }
        });
    }
}
