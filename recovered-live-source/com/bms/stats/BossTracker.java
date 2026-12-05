/*
 * Decompiled with CFR 0.152.
 */
package com.bms.stats;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

final class BossTracker
implements Listener {
    private final JavaPlugin plugin;
    private final File file;
    private final YamlConfiguration data;
    private final Map<String, String> bosses = new HashMap<String, String>();
    private final Map<String, String> dungeons = new LinkedHashMap<String, String>();
    private final double dungeonBossHealth;
    private final Map<String, String> ores = new LinkedHashMap<String, String>();
    private final Map<UUID, Object[]> fights = new HashMap<UUID, Object[]>();
    private boolean dirty;

    BossTracker(JavaPlugin plugin, String season) {
        ConfigurationSection d;
        ConfigurationSection b;
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "tracked-" + season + ".yml");
        this.data = YamlConfiguration.loadConfiguration((File)this.file);
        if (!this.data.isSet("since")) {
            this.data.set("since", (Object)LocalDate.now(ZoneId.of("Asia/Dhaka")).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)));
        }
        if ((b = plugin.getConfig().getConfigurationSection("bosses")) != null) {
            for (Object k : b.getKeys(false)) {
                this.bosses.put(((String)k).toLowerCase(Locale.ROOT), b.getString((String)k));
            }
        }
        if ((d = plugin.getConfig().getConfigurationSection("dungeons")) != null) {
            for (String k : d.getKeys(false)) {
                this.dungeons.put(k.toLowerCase(Locale.ROOT), d.getString(k));
            }
        }
        this.dungeonBossHealth = plugin.getConfig().getDouble("dungeon-boss-health", 400.0);
        ConfigurationSection o = plugin.getConfig().getConfigurationSection("custom-ores");
        if (o != null) {
            for (String k : o.getKeys(false)) {
                this.ores.put(k.toLowerCase(Locale.ROOT), o.getString(k));
            }
        }
    }

    File file() {
        return this.file;
    }

    void register() {
        Bukkit.getPluginManager().registerEvents((Listener)this, (Plugin)this.plugin);
        boolean mm = this.hook("io.lumine.mythic.bukkit.events.MythicMobDeathEvent", this::onMythicDeath);
        int md = 0;
        for (String c : new String[]{"net.playavalon.mythicdungeons.api.events.dungeon.PlayerFinishDungeonEvent", "net.playavalon.mythicdungeons.api.events.dungeon.DungeonEndEvent", "net.playavalon.mythicdungeons.api.events.dungeon.DungeonCompleteEvent", "net.playavalon.mythicdungeons.api.events.dungeon.PlayerCompleteDungeonEvent"}) {
            if (!this.hook(c, this::onDungeonFinish)) continue;
            ++md;
            break;
        }
        boolean ia = this.hook("dev.lone.itemsadder.api.Events.CustomBlockBreakEvent", this::onCustomBlock);
        boolean cc = this.hook("net.momirealms.customcrops.api.event.CropBreakEvent", this::onCrop);
        boolean ae = this.hook("net.advancedplugins.ae.api.EnchantApplyEvent", this::onEnchant);
        this.plugin.getLogger().info("Activity tracking: ItemsAdder ores " + (ia ? "on" : "not found") + ", CustomCrops " + (cc ? "on" : "not found") + ", AdvancedEnchantments " + (ae ? "on" : "not found") + ", forge (smithing) on, " + this.ores.size() + " custom ores");
        this.plugin.getLogger().info("Boss tracking: MythicMobs " + (mm ? "on" : "not found") + ", " + this.bosses.size() + " bosses, " + this.dungeons.size() + " dungeons, MythicDungeons finish event " + (md > 0 ? "on" : "not found (bosses inside dungeons are still counted)"));
        Bukkit.getScheduler().runTaskTimer((Plugin)this.plugin, this::flush, 600L, 600L);
        Bukkit.getScheduler().runTaskTimer((Plugin)this.plugin, () -> {
            long old = System.currentTimeMillis() - 10800000L;
            this.fights.values().removeIf(f -> (Long)f[0] < old);
        }, 12000L, 12000L);
    }

    private boolean hook(String className, Handler h) {
        try {
            Class<?> c = Class.forName(className);
            Bukkit.getPluginManager().registerEvent(c, (Listener)this, EventPriority.MONITOR, (l, e) -> {
                if (!c.isInstance(e)) {
                    return;
                }
                try {
                    h.handle(e);
                }
                catch (Throwable t) {
                    this.plugin.getLogger().fine("tracker: " + String.valueOf(t));
                }
            }, (Plugin)this.plugin, true);
            return true;
        }
        catch (Throwable t) {
            return false;
        }
    }

    /*
     * Exception decompiling
     */
    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onHit(EntityDamageByEntityEvent e) {
        /*
         * This method has failed to decompile.  When submitting a bug report, please provide this stack trace, and (if you hold appropriate legal rights) the relevant class file.
         * 
         * java.lang.UnsupportedOperationException
         *     at org.benf.cfr.reader.bytecode.analysis.parse.expression.NewAnonymousArray.getDimSize(NewAnonymousArray.java:142)
         *     at org.benf.cfr.reader.bytecode.analysis.opgraph.op4rewriters.LambdaRewriter.isNewArrayLambda(LambdaRewriter.java:455)
         *     at org.benf.cfr.reader.bytecode.analysis.opgraph.op4rewriters.LambdaRewriter.rewriteDynamicExpression(LambdaRewriter.java:409)
         *     at org.benf.cfr.reader.bytecode.analysis.opgraph.op4rewriters.LambdaRewriter.rewriteDynamicExpression(LambdaRewriter.java:167)
         *     at org.benf.cfr.reader.bytecode.analysis.opgraph.op4rewriters.LambdaRewriter.rewriteExpression(LambdaRewriter.java:105)
         *     at org.benf.cfr.reader.bytecode.analysis.parse.rewriters.ExpressionRewriterHelper.applyForwards(ExpressionRewriterHelper.java:12)
         *     at org.benf.cfr.reader.bytecode.analysis.parse.expression.AbstractMemberFunctionInvokation.applyExpressionRewriterToArgs(AbstractMemberFunctionInvokation.java:101)
         *     at org.benf.cfr.reader.bytecode.analysis.parse.expression.AbstractMemberFunctionInvokation.applyExpressionRewriter(AbstractMemberFunctionInvokation.java:88)
         *     at org.benf.cfr.reader.bytecode.analysis.opgraph.op4rewriters.LambdaRewriter.rewriteExpression(LambdaRewriter.java:103)
         *     at org.benf.cfr.reader.bytecode.analysis.structured.statement.StructuredAssignment.rewriteExpressions(StructuredAssignment.java:146)
         *     at org.benf.cfr.reader.bytecode.analysis.opgraph.op4rewriters.LambdaRewriter.rewrite(LambdaRewriter.java:88)
         *     at org.benf.cfr.reader.bytecode.analysis.opgraph.Op04StructuredStatement.rewriteLambdas(Op04StructuredStatement.java:1137)
         *     at org.benf.cfr.reader.bytecode.CodeAnalyser.getAnalysisInner(CodeAnalyser.java:912)
         *     at org.benf.cfr.reader.bytecode.CodeAnalyser.getAnalysisOrWrapFail(CodeAnalyser.java:278)
         *     at org.benf.cfr.reader.bytecode.CodeAnalyser.getAnalysis(CodeAnalyser.java:201)
         *     at org.benf.cfr.reader.entities.attributes.AttributeCode.analyse(AttributeCode.java:94)
         *     at org.benf.cfr.reader.entities.Method.analyse(Method.java:531)
         *     at org.benf.cfr.reader.entities.ClassFile.analyseMid(ClassFile.java:1055)
         *     at org.benf.cfr.reader.entities.ClassFile.analyseTop(ClassFile.java:942)
         *     at org.benf.cfr.reader.Driver.doJarVersionTypes(Driver.java:257)
         *     at org.benf.cfr.reader.Driver.doJar(Driver.java:139)
         *     at org.benf.cfr.reader.CfrDriverImpl.analyse(CfrDriverImpl.java:76)
         *     at org.benf.cfr.reader.Main.main(Main.java:54)
         */
        throw new IllegalStateException("Decompilation failed");
    }

    static double maxHealth(LivingEntity le) {
        try {
            Object reg = Class.forName("org.bukkit.Registry").getField("ATTRIBUTE").get(null);
            Method get = reg.getClass().getMethod("get", NamespacedKey.class);
            Object attr = get.invoke(reg, NamespacedKey.minecraft((String)"max_health"));
            if (attr == null) {
                attr = get.invoke(reg, NamespacedKey.minecraft((String)"generic.max_health"));
            }
            if (attr != null) {
                Object inst;
                Method ga = null;
                for (Method m : le.getClass().getMethods()) {
                    if (!m.getName().equals("getAttribute") || m.getParameterCount() != 1) continue;
                    ga = m;
                    break;
                }
                Object object = inst = ga == null ? null : ga.invoke((Object)le, attr);
                if (inst != null) {
                    return ((Number)inst.getClass().getMethod("getValue", new Class[0]).invoke(inst, new Object[0])).doubleValue();
                }
            }
        }
        catch (Throwable throwable) {
            // empty catch block
        }
        try {
            return ((Number)le.getClass().getMethod("getMaxHealth", new Class[0]).invoke((Object)le, new Object[0])).doubleValue();
        }
        catch (Throwable throwable) {
            return le.getHealth();
        }
    }

    private static Object call(Object o, String ... methods) {
        for (String m : methods) {
            try {
                Method x = o.getClass().getMethod(m, new Class[0]);
                return x.invoke(o, new Object[0]);
            }
            catch (Throwable throwable) {
            }
        }
        return null;
    }

    private void onMythicDeath(Event e) {
        LivingEntity le;
        Object type = BossTracker.call(e, "getMobType");
        String internal = type == null ? null : String.valueOf(BossTracker.call(type, "getInternalName"));
        Entity ent = (Entity)BossTracker.call(e, "getEntity");
        if (internal == null || ent == null) {
            return;
        }
        Object[] f = this.fights.remove(ent.getUniqueId());
        Set<UUID> who = f == null ? new HashSet() : (Set)f[1];
        Object killer = BossTracker.call(e, "getKiller");
        if (killer instanceof Player) {
            Player kp = (Player)killer;
            who.add(kp.getUniqueId());
            this.data.set("names." + String.valueOf(kp.getUniqueId()), (Object)kp.getName());
        }
        if (who.isEmpty()) {
            return;
        }
        long took = f == null ? 0L : System.currentTimeMillis() - (Long)f[0];
        String boss = this.bosses.get(internal.toLowerCase(Locale.ROOT));
        if (boss != null) {
            String key = internal.toLowerCase(Locale.ROOT);
            this.data.set("boss." + key + ".name", (Object)boss);
            for (UUID u : who) {
                this.data.set("boss." + key + ".kills." + String.valueOf(u), (Object)(this.data.getInt("boss." + key + ".kills." + String.valueOf(u)) + 1));
                long best = this.data.getLong("boss." + key + ".best." + String.valueOf(u), 0L);
                if (took <= 5000L || best != 0L && took >= best) continue;
                this.data.set("boss." + key + ".best." + String.valueOf(u), (Object)took);
            }
            this.dirty = true;
            return;
        }
        World w = ent.getWorld();
        String dk = this.dungeonOf(w == null ? "" : w.getName());
        if (dk != null && ent instanceof LivingEntity && BossTracker.maxHealth(le = (LivingEntity)ent) >= this.dungeonBossHealth) {
            this.data.set("dungeon." + dk + ".name", (Object)this.dungeons.get(dk));
            for (UUID u : who) {
                this.data.set("dungeon." + dk + ".bosses." + String.valueOf(u), (Object)(this.data.getInt("dungeon." + dk + ".bosses." + String.valueOf(u)) + 1));
            }
            this.dirty = true;
        }
    }

    private void onDungeonFinish(Event e) {
        String dk;
        Object dp;
        Object p = BossTracker.call(e, "getPlayer");
        if (!(p instanceof Player) && (dp = BossTracker.call(e, "getDungeonPlayer", "getMythicPlayer")) != null) {
            p = BossTracker.call(dp, "getPlayer");
        }
        Object dungeon = BossTracker.call(e, "getDungeon", "getInstance");
        String name = null;
        if (dungeon != null) {
            Object dd;
            Object n = BossTracker.call(dungeon, "getWorldName", "getName", "getFolderName");
            if (n == null && (dd = BossTracker.call(dungeon, "getDungeon")) != null) {
                n = BossTracker.call(dd, "getWorldName", "getName", "getFolderName");
            }
            String string = name = n == null ? null : String.valueOf(n);
        }
        if (name == null && p instanceof Player) {
            Player pl = (Player)p;
            name = pl.getWorld().getName();
        }
        if ((dk = this.dungeonOf(name == null ? "" : name)) == null) {
            return;
        }
        ArrayList<Player> players = new ArrayList<Player>();
        if (p instanceof Player) {
            Player pl = (Player)p;
            players.add(pl);
        } else {
            Object list = BossTracker.call(e, "getPlayers");
            if (list instanceof Collection) {
                Collection c = (Collection)list;
                for (Object o : c) {
                    if (o instanceof Player) {
                        Player pl = (Player)o;
                        players.add(pl);
                        continue;
                    }
                    Object x = BossTracker.call(o, "getPlayer");
                    if (!(x instanceof Player)) continue;
                    Player pl = (Player)x;
                    players.add(pl);
                }
            }
        }
        if (players.isEmpty()) {
            return;
        }
        this.data.set("dungeon." + dk + ".name", (Object)this.dungeons.get(dk));
        for (Player pl : players) {
            this.data.set("names." + String.valueOf(pl.getUniqueId()), (Object)pl.getName());
            this.data.set("dungeon." + dk + ".clears." + String.valueOf(pl.getUniqueId()), (Object)(this.data.getInt("dungeon." + dk + ".clears." + String.valueOf(pl.getUniqueId())) + 1));
        }
        this.dirty = true;
    }

    private void count(String key, String label, String group, String desc, Player p) {
        this.count(key, label, group, desc, p, 1);
    }

    private void count(String key, String label, String group, String desc, Player p, int n) {
        if (n <= 0) {
            return;
        }
        this.data.set("count." + key + ".label", (Object)label);
        this.data.set("count." + key + ".group", (Object)group);
        this.data.set("count." + key + ".desc", (Object)desc);
        this.data.set("count." + key + ".players." + String.valueOf(p.getUniqueId()), (Object)(this.data.getInt("count." + key + ".players." + String.valueOf(p.getUniqueId())) + n));
        this.data.set("names." + String.valueOf(p.getUniqueId()), (Object)p.getName());
        this.dirty = true;
    }

    private void onCustomBlock(Event e) {
        Player pl;
        Object id;
        block7: {
            block6: {
                Cancellable c;
                if (e instanceof Cancellable && (c = (Cancellable)e).isCancelled()) {
                    return;
                }
                Object p = BossTracker.call(e, "getPlayer");
                id = BossTracker.call(e, "getNamespacedID");
                if (!(p instanceof Player)) break block6;
                pl = (Player)p;
                if (id != null) break block7;
            }
            return;
        }
        String s = String.valueOf(id).toLowerCase(Locale.ROOT);
        if (pl.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        for (Map.Entry<String, String> o : this.ores.entrySet()) {
            if (!s.contains(o.getKey())) continue;
            this.count("ore_" + o.getKey(), o.getValue() + " Ore", "mining", o.getValue() + " ore blocks mined.", pl);
            this.count("ore_custom", "Custom Ores", "mining", "Mythril, Silver and Malachite ores mined together.", pl);
            return;
        }
    }

    private void onCrop(Event e) {
        Cancellable c;
        if (e instanceof Cancellable && (c = (Cancellable)e).isCancelled()) {
            return;
        }
        Object p = BossTracker.call(e, "entityBreaker", "getEntityBreaker", "getPlayer");
        if (p instanceof Player) {
            Player pl = (Player)p;
            this.count("crops", "Crops Harvested", "skills", "Custom crops harvested (CustomCrops).", pl);
        }
    }

    private void onEnchant(Event e) {
        Cancellable c;
        if (e instanceof Cancellable && (c = (Cancellable)e).isCancelled()) {
            return;
        }
        Object p = BossTracker.call(e, "getPlayer");
        if (p instanceof Player) {
            Player pl = (Player)p;
            this.count("custom_enchants", "Custom Enchants Applied", "skills", "Custom enchants put on items.", pl);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onSmith(SmithItemEvent e) {
        ItemStack it;
        HumanEntity humanEntity = e.getWhoClicked();
        if (!(humanEntity instanceof Player)) {
            return;
        }
        Player pl = (Player)humanEntity;
        ItemStack itemStack = it = e.getCurrentItem() != null ? e.getCurrentItem() : e.getInventory().getResult();
        if (it == null) {
            return;
        }
        String s = (String.valueOf(it.getType()) + " " + (it.hasItemMeta() ? it.getItemMeta().toString() : "")).toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> o : this.ores.entrySet()) {
            if (!s.contains(o.getKey())) continue;
            this.count("forge_" + o.getKey(), o.getValue() + " Gear Forged", "skills", o.getValue() + " armor, weapons and tools made at the forge.", pl);
            this.count("forge_all", "Gear Forged", "skills", "Custom gear made at the forge, all metals together.", pl);
            return;
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onTableEnchant(EnchantItemEvent e) {
        this.count("enchanted", "Items Enchanted", "activity", "Items enchanted at an enchanting table.", e.getEnchanter());
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onBreed(EntityBreedEvent e) {
        LivingEntity livingEntity = e.getBreeder();
        if (livingEntity instanceof Player) {
            Player pl = (Player)livingEntity;
            this.count("bred", "Animals Bred", "activity", "Animals bred.", pl);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onMobKill(EntityDeathEvent e) {
        if (e.getEntity() instanceof Player) {
            return;
        }
        Player k = e.getEntity().getKiller();
        if (k != null) {
            this.count("mob_kills", "Mobs Killed", "activity", "Mobs killed.", k);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onCraft(CraftItemEvent e) {
        HumanEntity humanEntity = e.getWhoClicked();
        if (!(humanEntity instanceof Player)) {
            return;
        }
        Player pl = (Player)humanEntity;
        ItemStack r = e.getRecipe().getResult();
        int n = r.getAmount();
        if (e.isShiftClick()) {
            int min = 64;
            for (ItemStack i : e.getInventory().getMatrix()) {
                if (i == null || i.getType().isAir()) continue;
                min = Math.min(min, i.getAmount());
            }
            n *= min;
        }
        this.count("crafted", "Items Crafted", "activity", "Items crafted, all kinds together.", pl, n);
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onJump(PlayerJumpEvent e) {
        this.count("jumps", "Jumps", "activity", "Times jumped.", e.getPlayer());
    }

    private String dungeonOf(String world) {
        String w = world.toLowerCase(Locale.ROOT);
        for (String k : this.dungeons.keySet()) {
            if (!w.contains(k)) continue;
            return k;
        }
        return null;
    }

    void flush() {
        if (!this.dirty) {
            return;
        }
        this.dirty = false;
        String text = this.data.saveToString();
        Bukkit.getScheduler().runTaskAsynchronously((Plugin)this.plugin, () -> {
            try {
                this.file.getParentFile().mkdirs();
                Files.writeString(this.file.toPath(), (CharSequence)text, new OpenOption[0]);
            }
            catch (Exception ex) {
                this.plugin.getLogger().warning("Could not save " + this.file.getName() + ": " + String.valueOf(ex));
            }
        });
    }

    static interface Handler {
        public void handle(Event var1) throws Exception;
    }
}

