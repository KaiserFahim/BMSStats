/*
 * Decompiled with CFR 0.152.
 */
package com.bms.stats;

import com.bms.stats.Board;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

final class Exporter {
    static final Pattern UUID_RE = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    static final String[][] GROUPS = new String[][]{{"survival", "Survival"}, {"pvp", "PvP"}, {"mining", "Mining"}, {"activity", "Activity"}, {"battlepass", "Battle Pass"}, {"jobs", "Jobs"}, {"fishing", "Fishing"}, {"dungeons", "Dungeons"}, {"minigames", "Minigames"}, {"koth", "KOTH"}, {"chatgames", "Chat Games"}, {"pets", "Combat Pets"}, {"crews", "Clans"}, {"bosses", "Bosses & Dungeons"}, {"skills", "Skills & Crafting"}, {"fun", "Fun Stats"}};
    final Path root;
    final String season;
    final Logger log;
    final Set<String> publicCurrencies;
    final Live live;
    final Map<String, Board> boards = new LinkedHashMap<String, Board>();
    final Map<String, String> names = new HashMap<String, String>();
    final Map<String, String> byLowerName = new HashMap<String, String>();
    final Map<String, String> teamNames = new LinkedHashMap<String, String>();
    final Map<String, Integer> teamSize = new HashMap<String, Integer>();
    final Map<String, String> playerTeam = new HashMap<String, String>();
    final Map<String, String> sources = new LinkedHashMap<String, String>();
    final List<String> notes = new ArrayList<String>();
    final Path trackedFile;
    static final String[][] PP_FIELDS = new String[][]{{"deaths", "deaths", "pvp", "Deaths", "Every death, from any cause.", "count"}, {"stat_ores_mined", "ores_mined", "mining", "Ores Mined", "All ores mined, every kind together.", "count"}, {"stat_mined_diamond", "mined_diamond", "mining", "Diamond Ore", "Diamond ores mined.", "count"}, {"stat_mined_ancient_debris", "mined_ancient_debris", "mining", "Ancient Debris", "Ancient debris mined.", "count"}, {"stat_mined_emerald", "mined_emerald", "mining", "Emerald Ore", "Emerald ores mined.", "count"}, {"stat_mined_gold", "mined_gold", "mining", "Gold Ore", "Gold ores mined.", "count"}, {"stat_mined_iron", "mined_iron", "mining", "Iron Ore", "Iron ores mined.", "count"}, {"stat_mined_copper", "mined_copper", "mining", "Copper Ore", "Copper ores mined.", "count"}, {"stat_mined_coal", "mined_coal", "mining", "Coal Ore", "Coal ores mined.", "count"}, {"stat_mined_lapis", "mined_lapis", "mining", "Lapis Ore", "Lapis ores mined.", "count"}, {"stat_mined_redstone", "mined_redstone", "mining", "Redstone Ore", "Redstone ores mined.", "count"}, {"stat_items_sold", "items_sold", "survival", "Items Sold", "Items sold to the server shop.", "count"}, {"stat_login_streak", "login_streak", "activity", "Login Streak", "Days in a row the player joined.", "days"}, {"stat_double_kill", "double_kills", "pvp", "Double Kills", "Two player kills in a row, quickly.", "count"}, {"stat_triple_kill", "triple_kills", "pvp", "Triple Kills", "Three player kills in a row, quickly.", "count"}, {"stat_bounty_hunter", "bounty_hunter", "pvp", "Bounties Claimed", "Bounties collected by killing the target.", "count"}, {"stat_mace_pvp_kills", "mace_kills", "pvp", "Mace Kills", "Player kills with a mace.", "count"}, {"stat_brewed", "potions_brewed", "fun", "Potions Brewed", "Potions brewed in a brewing stand.", "count"}, {"stat_snowball_hits", "snowball_hits", "fun", "Snowball Hits", "Snowballs that hit a player.", "count"}, {"stat_cat_tamed", "cats_tamed", "fun", "Cats Tamed", "Cats tamed.", "count"}, {"stat_villager_bred", "villagers_bred", "fun", "Villagers Bred", "Villagers bred.", "count"}, {"stat_vault_open", "vaults_opened", "fun", "Vaults Opened", "Trial vaults opened.", "count"}, {"stat_wander_trade", "wandering_trades", "fun", "Wandering Trader Trades", "Trades with the wandering trader.", "count"}, {"stat_guestbooks_signed", "guestbooks_signed", "fun", "Guestbooks Signed", "Player guestbooks signed.", "count"}, {"stat_death_fall", "death_fall", "fun", "Fall Deaths", "Deaths from falling.", "count"}, {"stat_death_lava", "death_lava", "fun", "Lava Deaths", "Deaths in lava.", "count"}, {"stat_death_creeper", "death_creeper", "fun", "Creeper Deaths", "Deaths from creepers.", "count"}, {"stat_death_void", "death_void", "fun", "Void Deaths", "Deaths in the void.", "count"}, {"stat_death_drown", "death_drown", "fun", "Drowning Deaths", "Deaths from drowning.", "count"}, {"stat_death_warden", "death_warden", "fun", "Warden Deaths", "Deaths to the warden.", "count"}};
    double playtimeFactor = Double.NaN;
    final Map<String, Double> ppPlaytimeRaw = new HashMap<String, Double>();
    static final String[][] MD_METRICS = new String[][]{{"total_runs", "Dungeon Runs", "Dungeon runs started.", "count"}, {"extractions", "Extractions", "Runs escaped alive with the loot.", "count"}, {"failed_runs", "Failed Runs", "Runs lost.", "count"}, {"elite_kills", "Elite Kills", "Elite mobs killed in dungeons.", "count"}, {"mob_kills", "Dungeon Mob Kills", "Mobs killed in dungeons.", "count"}, {"artifacts_found", "Artifacts Found", "Artifacts found in dungeons.", "count"}, {"artifacts_banked", "Artifacts Banked", "Artifacts brought back safely.", "count"}, {"loot_value", "Loot Value", "Value of all loot brought out.", "count"}, {"best_extraction_value", "Best Extraction", "Most valuable single escape.", "count"}, {"chests_opened", "Dungeon Chests", "Chests opened in dungeons.", "count"}, {"items_extracted", "Items Extracted", "Items carried out of dungeons.", "count"}, {"objectives_completed", "Objectives Done", "Dungeon objectives completed.", "count"}, {"highest_tier", "Highest Tier", "Highest dungeon tier reached.", "count"}, {"pve_deaths", "Dungeon Deaths", "Deaths inside dungeons.", "count"}, {"playtime_s", "Dungeon Time", "Time spent inside dungeons.", "seconds"}};
    static final Map<String, String> GAME_NAMES = Map.ofEntries(Map.entry("hitw", "Hole in the Wall"), Map.entry("blockparty", "Block Party"), Map.entry("tntrun", "TNT Run"), Map.entry("tnttag", "TNT Tag"), Map.entry("bedwars", "BedWars"), Map.entry("bridgewars", "Bridge Wars"), Map.entry("duel", "Duels"), Map.entry("showdown", "Showdown"), Map.entry("splegg", "Splegg"), Map.entry("honeycomb", "Honeycomb"), Map.entry("cannon", "Cannon"), Map.entry("circuit", "Circuit"), Map.entry("jousting", "Jousting"), Map.entry("lavaknocker", "Lava Knocker"));

    Exporter(Path root, String season, Logger log, Collection<String> publicCurrencies, Live live, Path trackedFile) {
        this.root = root;
        this.season = season;
        this.log = log;
        this.live = live;
        this.trackedFile = trackedFile;
        this.publicCurrencies = new HashSet<String>();
        for (String c : publicCurrencies) {
            this.publicCurrencies.add(c.toLowerCase(Locale.ROOT));
        }
    }

    Board cat(String id, String group, String label, String desc, String unit) {
        return this.cat(id, group, label, desc, unit, "desc", null, false);
    }

    Board cat(String id, String group, String label, String desc, String unit, String sort, String sub, boolean team) {
        return this.boards.computeIfAbsent(id, k -> new Board(id, group, label, desc, unit, sort, sub, team));
    }

    void name(String uuid, String name) {
        if (uuid == null || name == null || name.isBlank()) {
            return;
        }
        if (!UUID_RE.matcher(uuid = uuid.toLowerCase(Locale.ROOT)).matches()) {
            return;
        }
        this.names.putIfAbsent(uuid, name);
        this.byLowerName.putIfAbsent(name.toLowerCase(Locale.ROOT), uuid);
    }

    static String id(String uuid) {
        return uuid == null ? null : uuid.toLowerCase(Locale.ROOT);
    }

    static double num(Object o) {
        if (o == null) {
            return Double.NaN;
        }
        if (o instanceof Number) {
            Number n = (Number)o;
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o).trim());
        }
        catch (Exception e) {
            return Double.NaN;
        }
    }

    Map<String, byte[]> run() {
        this.step("pixelprofiler", this::pixelProfiler);
        this.step("money", this::money);
        this.step("vanilla", this::vanilla);
        this.step("battlepass", this::battlePass);
        this.step("morphdungeon", this::morphDungeon);
        this.step("chatgames", this::chatGames);
        this.step("morphicgames", this::morphicGames);
        this.step("koth", this::koth);
        this.step("tracked", this::tracked);
        this.step("forging999", this::forging999);
        this.step("coreteams", this::coreTeams);
        this.step("excellentjobs", this::jobs);
        this.step("pyrofishing", this::pyroFishing);
        return this.build();
    }

    void step(String name, Step s) {
        long t = System.currentTimeMillis();
        try {
            s.run();
            if (!this.sources.containsKey(name)) {
                this.sources.put(name, "ok");
            }
        }
        catch (Throwable e) {
            this.sources.put(name, "error");
            this.log.warning("[" + name + "] " + String.valueOf(e));
        }
        long ms = System.currentTimeMillis() - t;
        if (ms > 3000L) {
            this.log.info("[" + name + "] took " + ms + " ms");
        }
    }

    Path plugin(String ... parts) {
        Path p = this.root.resolve("plugins");
        for (String s : parts) {
            p = p.resolve(s);
        }
        return p;
    }

    Connection sqlite(Path file) throws SQLException {
        if (!Files.isRegularFile(file, new LinkOption[0])) {
            return null;
        }
        Properties p = new Properties();
        p.setProperty("open_mode", "1");
        p.setProperty("busy_timeout", "4000");
        return DriverManager.getConnection("jdbc:sqlite:" + String.valueOf(file.toAbsolutePath()), p);
    }

    static boolean hasTable(Connection c, String t) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?");){
            boolean bl;
            block12: {
                ps.setString(1, t);
                ResultSet r = ps.executeQuery();
                try {
                    bl = r.next();
                    if (r == null) break block12;
                }
                catch (Throwable throwable) {
                    if (r != null) {
                        try {
                            r.close();
                        }
                        catch (Throwable throwable2) {
                            throwable.addSuppressed(throwable2);
                        }
                    }
                    throw throwable;
                }
                r.close();
            }
            return bl;
        }
    }

    static Set<String> columns(Connection c, String t) throws SQLException {
        HashSet<String> s = new HashSet<String>();
        try (Statement st = c.createStatement();
             ResultSet r = st.executeQuery("PRAGMA table_info(\"" + t.replace("\"", "") + "\")");){
            while (r.next()) {
                s.add(r.getString("name").toLowerCase(Locale.ROOT));
            }
        }
        return s;
    }

    static void query(Connection c, String sql, Consumer<ResultSet> row) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet r = st.executeQuery(sql);){
            while (r.next()) {
                row.accept(r);
            }
        }
    }

    static String str(ResultSet r, int i) {
        try {
            return r.getString(i);
        }
        catch (SQLException e) {
            return null;
        }
    }

    static double dbl(ResultSet r, int i) {
        try {
            Object o = r.getObject(i);
            return Exporter.num(o);
        }
        catch (SQLException e) {
            return Double.NaN;
        }
    }

    void pixelProfiler() throws Exception {
        block30: {
            try (Connection c = this.sqlite(this.plugin("PixelProfiler", "storage", "pixelprofile.db"));){
                if (c == null) {
                    this.sources.put("pixelprofiler", "missing");
                    return;
                }
                if (Exporter.hasTable(c, "pixelprofile_playtime")) {
                    Exporter.query(c, "SELECT uuid, name, total_played FROM pixelprofile_playtime", r -> {
                        String u = Exporter.id(Exporter.str(r, 1));
                        this.name(u, Exporter.str(r, 2));
                        double v2 = Exporter.dbl(r, 3);
                        if (u != null && v2 > 0.0) {
                            this.ppPlaytimeRaw.put(u, v2);
                        }
                    });
                }
                if (Exporter.hasTable(c, "pixelprofile_userData")) {
                    Exporter.query(c, "SELECT uuid, name FROM pixelprofile_userData", r -> this.name(Exporter.id(Exporter.str(r, 1)), Exporter.str(r, 2)));
                }
                if (Exporter.hasTable(c, "pixelprofile_combat_kills")) {
                    Board k = this.cat("pvp_kills", "pvp", "Player Kills", "Other players killed in PvP.", "count");
                    Board board = this.cat("pvp_deaths", "pvp", "PvP Deaths", "Times killed by another player.", "count");
                    Exporter.query(c, "SELECT killer_uuid, victim_uuid, kills FROM pixelprofile_combat_kills", r -> {
                        String a = Exporter.id(Exporter.str(r, 1));
                        String b = Exporter.id(Exporter.str(r, 2));
                        double n = Exporter.dbl(r, 3);
                        if (a == null || b == null || a.equals(b) || !(n > 0.0)) {
                            return;
                        }
                        k.add(a, n);
                        d.add(b, n);
                    });
                    Board kdr = this.cat("pvp_kdr", "pvp", "Kill / Death Ratio", "Player kills divided by PvP deaths. Needs at least 10 PvP fights; 0 deaths counts as 1.", "ratio");
                    HashSet<String> all = new HashSet<String>(k.rows.keySet());
                    all.addAll(board.rows.keySet());
                    for (String u : all) {
                        double kills = k.rows.containsKey(u) ? k.rows.get(u)[0] : 0.0;
                        double d = board.rows.containsKey(u) ? board.rows.get(u)[0] : 0.0;
                        double deaths = d;
                        if (!(kills + deaths >= 10.0)) continue;
                        kdr.put(u, kills / Math.max(1.0, deaths), kills);
                    }
                }
                if (Exporter.hasTable(c, "pixelprofile_daily_stat")) {
                    Board dmg = this.cat("damage_dealt", "pvp", "Damage Dealt", "All damage dealt, added up day by day.", "hp");
                    Board board = this.cat("damage_taken", "pvp", "Damage Taken", "All damage taken, added up day by day.", "hp");
                    Exporter.query(c, "SELECT uuid, category, SUM(value) FROM pixelprofile_daily_stat WHERE category IN ('damage','damage_taken') GROUP BY uuid, category", r -> {
                        String u = Exporter.id(Exporter.str(r, 1));
                        String cg = Exporter.str(r, 2);
                        double v2 = Exporter.dbl(r, 3);
                        if (!(v2 > 0.0)) {
                            return;
                        }
                        if ("damage".equals(cg)) {
                            dmg.put(u, v2);
                        } else {
                            board.put(u, v2);
                        }
                    });
                }
                if (Exporter.hasTable(c, "pixelprofile_profile_fields")) {
                    HashMap<String, String[]> want = new HashMap<String, String[]>();
                    for (String[] f : PP_FIELDS) {
                        want.put(f[0], f);
                    }
                    StringBuilder stringBuilder = new StringBuilder();
                    for (String f : want.keySet()) {
                        if (stringBuilder.length() > 0) {
                            stringBuilder.append(',');
                        }
                        stringBuilder.append('\'').append(f).append('\'');
                    }
                    Exporter.query(c, "SELECT uuid, field, value FROM pixelprofile_profile_fields WHERE field IN (" + String.valueOf(stringBuilder) + ")", r -> {
                        String[] f = (String[])want.get(Exporter.str(r, 2));
                        double v2 = Exporter.dbl(r, 3);
                        if (f == null || Double.isNaN(v2) || v2 <= 0.0) {
                            return;
                        }
                        this.cat(f[1], f[2], f[3], f[4], f[5]).put(Exporter.id(Exporter.str(r, 1)), v2);
                    });
                }
                if (Exporter.hasTable(c, "pixelprofile_reputation") && Exporter.columns(c, "pixelprofile_reputation").contains("amount")) {
                    Board rep = this.cat("respect", "activity", "Respect", "Respect points other players gave (/rep).", "count");
                    Exporter.query(c, "SELECT target_uuid, SUM(amount) FROM pixelprofile_reputation GROUP BY target_uuid", r -> {
                        double v2 = Exporter.dbl(r, 2);
                        if (v2 > 0.0) {
                            rep.put(Exporter.id(Exporter.str(r, 1)), v2);
                        }
                    });
                }
                if (!Exporter.hasTable(c, "pixelprofile_currency_balances")) break block30;
                for (String string : this.publicCurrencies) {
                    String label = string.substring(0, 1).toUpperCase(Locale.ROOT) + string.substring(1) + "s";
                    Board b = this.cat("currency_" + string, "survival", label, label + " balance right now.", string);
                    PreparedStatement ps = c.prepareStatement("SELECT uuid, amount FROM pixelprofile_currency_balances WHERE lower(currency)=?");
                    try {
                        ps.setString(1, string);
                        ResultSet r2 = ps.executeQuery();
                        try {
                            while (r2.next()) {
                                double v2 = Exporter.dbl(r2, 2);
                                if (!(v2 > 0.0)) continue;
                                b.put(Exporter.id(Exporter.str(r2, 1)), v2);
                            }
                        }
                        finally {
                            if (r2 == null) continue;
                            r2.close();
                        }
                    }
                    finally {
                        if (ps == null) continue;
                        ps.close();
                    }
                }
            }
        }
    }

    void money() throws Exception {
        Board b = this.cat("money", "survival", "Money", "Money in the player's balance right now (/bal).", "money");
        String provider = this.live.economyProvider();
        Path dir = this.plugin("Essentials", "userdata");
        if ((provider == null || provider.toLowerCase(Locale.ROOT).contains("essentials")) && Files.isDirectory(dir, new LinkOption[0])) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.yml");){
                for (Path f : ds) {
                    String u = f.getFileName().toString().replace(".yml", "").toLowerCase(Locale.ROOT);
                    if (!UUID_RE.matcher(u).matches()) continue;
                    YamlConfiguration y = new YamlConfiguration();
                    try {
                        y.load(f.toFile());
                    }
                    catch (Exception e) {
                        continue;
                    }
                    if (y.getBoolean("npc", false)) continue;
                    this.name(u, y.getString("last-account-name", y.getString("lastAccountName")));
                    double v2 = Exporter.num(y.get("money"));
                    if (!(v2 > 0.0)) continue;
                    b.put(u, v2);
                }
            }
        }
        if (provider != null) {
            this.notes.add("Money comes from " + provider + " and is only updated for players who are online.");
        }
        for (Map.Entry<UUID, Double> e : this.live.onlineBalances().entrySet()) {
            if (e.getValue() == null || !(e.getValue() > 0.0)) continue;
            b.put(e.getKey().toString(), e.getValue());
        }
    }

    void vanilla() throws Exception {
        Path dir = null;
        for (String w : new String[]{"world"}) {
            for (Path p : new Path[]{this.root.resolve(w).resolve("players").resolve("stats"), this.root.resolve(w).resolve("stats")}) {
                if (!Files.isDirectory(p, new LinkOption[0])) continue;
                dir = p;
                break;
            }
            if (dir != null) break;
        }
        if (dir == null) {
            this.sources.put("vanilla", "missing");
            return;
        }
        Board mobs = this.cat("mob_kills", "activity", "Mobs Killed", "Hostile and passive mobs killed.", "count");
        Board bred = this.cat("animals_bred", "activity", "Animals Bred", "Animals bred.", "count");
        Board fish = this.cat("fish_caught", "fishing", "Fish Caught (all)", "Everything caught with a fishing rod, vanilla count.", "count");
        Board ench = this.cat("items_enchanted", "activity", "Items Enchanted", "Items enchanted at an enchanting table.", "count");
        Board trades = this.cat("villager_trades", "activity", "Villager Trades", "Trades with villagers.", "count");
        Board raids = this.cat("raids_won", "activity", "Raids Won", "Village raids won.", "count");
        Board walk = this.cat("distance_walked", "activity", "Distance Walked", "Distance walked and sprinted on foot.", "meters");
        Board fly = this.cat("distance_flown", "activity", "Distance Flown", "Distance flown with an elytra.", "meters");
        Board jumps = this.cat("jumps", "fun", "Jumps", "Times jumped.", "count");
        Board mined = this.cat("blocks_mined", "mining", "Blocks Mined", "Every block broken, all kinds together.", "count");
        Board crafted = this.cat("items_crafted", "activity", "Items Crafted", "Items crafted, all kinds together.", "count");
        Board vplay = new Board("vanilla_play", "", "", "", "", "desc", null, false);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json");){
            for (Path path : ds) {
                JsonObject s;
                String u;
                block26: {
                    u = path.getFileName().toString().replace(".json", "").toLowerCase(Locale.ROOT);
                    if (!UUID_RE.matcher(u).matches()) continue;
                    try {
                        BufferedReader rd = Files.newBufferedReader(path, StandardCharsets.UTF_8);
                        try {
                            JsonElement e = JsonParser.parseReader((Reader)rd);
                            if (!e.isJsonObject()) continue;
                            s = e.getAsJsonObject().getAsJsonObject("stats");
                            break block26;
                        }
                        finally {
                            if (rd == null) continue;
                            ((Reader)rd).close();
                        }
                    }
                    catch (Exception e) {}
                    continue;
                }
                if (s == null) continue;
                JsonObject cu = s.getAsJsonObject("minecraft:custom");
                if (cu != null) {
                    double pt;
                    Exporter.put(mobs, u, cu, "minecraft:mob_kills", 1.0);
                    Exporter.put(bred, u, cu, "minecraft:animals_bred", 1.0);
                    Exporter.put(fish, u, cu, "minecraft:fish_caught", 1.0);
                    Exporter.put(ench, u, cu, "minecraft:enchant_item", 1.0);
                    Exporter.put(trades, u, cu, "minecraft:traded_with_villager", 1.0);
                    Exporter.put(raids, u, cu, "minecraft:raid_win", 1.0);
                    Exporter.put(jumps, u, cu, "minecraft:jump", 1.0);
                    Exporter.put(fly, u, cu, "minecraft:aviate_one_cm", 0.01);
                    double w = Exporter.get(cu, "minecraft:walk_one_cm") + Exporter.get(cu, "minecraft:sprint_one_cm") + Exporter.get(cu, "minecraft:crouch_one_cm");
                    if (w > 0.0) {
                        walk.put(u, w / 100.0);
                    }
                    if ((pt = Exporter.get(cu, "minecraft:play_time")) <= 0.0) {
                        pt = Exporter.get(cu, "minecraft:play_one_minute");
                    }
                    if (pt > 0.0) {
                        vplay.put(u, pt / 20.0);
                    }
                }
                Exporter.sum(mined, u, s.getAsJsonObject("minecraft:mined"));
                Exporter.sum(crafted, u, s.getAsJsonObject("minecraft:crafted"));
            }
        }
        Board play = this.cat("playtime", "activity", "Play Time", "Total time spent online on this server.", "seconds");
        if (!this.ppPlaytimeRaw.isEmpty()) {
            this.playtimeFactor = this.matchUnit(this.ppPlaytimeRaw, vplay.rows);
            for (Map.Entry entry : this.ppPlaytimeRaw.entrySet()) {
                play.put((String)entry.getKey(), Math.round((Double)entry.getValue() * this.playtimeFactor));
            }
        } else {
            for (Map.Entry entry : vplay.rows.entrySet()) {
                play.put((String)entry.getKey(), Math.round(((double[])entry.getValue())[0]));
            }
        }
    }

    double matchUnit(Map<String, Double> pp, Map<String, double[]> vanillaSeconds) {
        double[] factors = new double[]{0.001, 1.0, 0.05, 60.0};
        ArrayList<Double> ratios = new ArrayList<Double>();
        for (Map.Entry<String, Double> e : pp.entrySet()) {
            double[] v2 = vanillaSeconds.get(e.getKey());
            if (v2 == null || !(v2[0] > 600.0) || !(e.getValue() > 0.0)) continue;
            ratios.add(v2[0] / e.getValue());
        }
        if (ratios.size() < 3) {
            this.notes.add("Play time unit assumed milliseconds.");
            return 0.001;
        }
        Collections.sort(ratios);
        double med = (Double)ratios.get(ratios.size() / 2);
        double best = 0.001;
        double gap = Double.MAX_VALUE;
        for (double f : factors) {
            double g = Math.abs(Math.log(med / f));
            if (!(g < gap)) continue;
            gap = g;
            best = f;
        }
        this.log.info("Play time: PixelProfiler unit x" + best + " (median ratio " + String.format(Locale.ROOT, "%.4f", med) + " from " + ratios.size() + " players)");
        return best;
    }

    static double get(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || !e.isJsonPrimitive() ? 0.0 : e.getAsDouble();
    }

    static void put(Board b, String u, JsonObject o, String k, double mult) {
        double v2 = Exporter.get(o, k) * mult;
        if (v2 > 0.0) {
            b.put(u, Math.round(v2));
        }
    }

    static void sum(Board b, String u, JsonObject o) {
        Exporter.sum(b, u, o, false);
    }

    static void sum(Board b, String u, JsonObject o, boolean skip) {
        if (o == null || skip) {
            return;
        }
        double t = 0.0;
        for (Map.Entry e : o.entrySet()) {
            if (!((JsonElement)e.getValue()).isJsonPrimitive()) continue;
            t += ((JsonElement)e.getValue()).getAsDouble();
        }
        if (t > 0.0) {
            b.put(u, t);
        }
    }

    void battlePass() throws Exception {
        try (Connection c = this.sqlite(this.plugin("AnotherLevelBattlePass", "database.sqlite"));){
            if (c == null || !Exporter.hasTable(c, "battlepass")) {
                this.sources.put("battlepass", "missing");
                return;
            }
            Board lv = this.cat("bp_level", "battlepass", "Battle Pass Level", "Highest Battle Pass level, then the most EXP inside that level.", "level", "desc", "XP", false);
            int[] unknown = new int[]{0};
            Exporter.query(c, "SELECT Nome, Livello, Esperienza FROM battlepass", r -> {
                String n = Exporter.str(r, 1);
                if (n == null) {
                    return;
                }
                String u = this.findName(n);
                if (u == null) {
                    unknown[0] = unknown[0] + 1;
                    return;
                }
                double l = Exporter.dbl(r, 2);
                double x = Exporter.dbl(r, 3);
                if (l > 0.0 || x > 0.0) {
                    lv.put(u, Math.max(0.0, l), Math.max(0.0, x));
                }
            });
            if (unknown[0] > 0) {
                this.log.info("Battle Pass: " + unknown[0] + " names not matched to a player");
            }
        }
    }

    String findName(String n) {
        String k = n.toLowerCase(Locale.ROOT).trim();
        String u = this.byLowerName.get(k);
        if (u != null) {
            return u;
        }
        for (String pre : new String[]{".", "*", "_"}) {
            u = this.byLowerName.get(pre + k);
            if (u != null) {
                return u;
            }
            if (!k.startsWith(pre) || (u = this.byLowerName.get(k.substring(1))) == null) continue;
            return u;
        }
        if (k.length() >= 15) {
            String hit = null;
            for (Map.Entry<String, String> e : this.byLowerName.entrySet()) {
                if (!e.getKey().startsWith(k) && !e.getKey().replaceFirst("^[.*_]", "").startsWith(k)) continue;
                if (hit != null && !hit.equals(e.getValue())) {
                    return null;
                }
                hit = e.getValue();
            }
            return hit;
        }
        return null;
    }

    void morphDungeon() throws Exception {
        block27: {
            try (Connection c = this.sqlite(this.plugin("MorphDungeon", "morphdungeon.db"));){
                if (c == null) {
                    this.sources.put("morphdungeon", "missing");
                    return;
                }
                if (Exporter.hasTable(c, "profiles")) {
                    Board lv = this.cat("dungeon_level", "dungeons", "Dungeon Level", "Dungeon profile level, then the most XP.", "level", "desc", "XP", false);
                    Board best = this.cat("dungeon_best_streak", "dungeons", "Best Run Streak", "Most successful runs in a row.", "count");
                    Exporter.query(c, "SELECT uuid, name, level, xp, best_streak FROM profiles", r -> {
                        String u = Exporter.id(Exporter.str(r, 1));
                        this.name(u, Exporter.str(r, 2));
                        double l = Exporter.dbl(r, 3);
                        double x = Exporter.dbl(r, 4);
                        double b = Exporter.dbl(r, 5);
                        if (l > 0.0 || x > 0.0) {
                            lv.put(u, l, x);
                        }
                        if (b > 0.0) {
                            best.put(u, b);
                        }
                    });
                }
                if (!Exporter.hasTable(c, "stats")) break block27;
                ArrayList periods = new ArrayList();
                Exporter.query(c, "SELECT DISTINCT period FROM stats", r -> periods.add(Exporter.str(r, 1)));
                String period = null;
                for (String want : new String[]{"all", "alltime", "all_time", "lifetime", "total", "global"}) {
                    for (String p : periods) {
                        if (p == null || !p.equalsIgnoreCase(want)) continue;
                        period = p;
                    }
                }
                if (period == null) {
                    this.notes.add("Dungeon stats: no all-time period found (" + String.valueOf(periods) + ").");
                    return;
                }
                HashMap<String, String[]> want = new HashMap<String, String[]>();
                for (String[] m : MD_METRICS) {
                    want.put(m[0], m);
                }
                try (PreparedStatement ps = c.prepareStatement("SELECT uuid, metric, value FROM stats WHERE period=?");){
                    ps.setString(1, period);
                    try (ResultSet r2 = ps.executeQuery();){
                        while (r2.next()) {
                            String[] m = (String[])want.get(r2.getString(2));
                            double v2 = Exporter.num(r2.getObject(3));
                            if (m == null || !(v2 > 0.0)) continue;
                            this.cat("dungeon_" + m[0], "dungeons", m[1], m[2], m[3]).put(Exporter.id(r2.getString(1)), v2);
                        }
                    }
                }
            }
        }
    }

    void chatGames() throws Exception {
        try (Connection c = this.sqlite(this.plugin("ChatGames-Premium", "chatgames-data.db"));){
            if (c == null) {
                this.sources.put("chatgames", "missing");
                return;
            }
            if (Exporter.hasTable(c, "chatgames")) {
                Set<String> cols = Exporter.columns(c, "chatgames");
                Board pts = this.cat("chat_points", "chatgames", "Chat Game Points", "Points from answering chat games first.", "count");
                Board fast = cols.contains("fastest") ? this.cat("chat_fastest", "chatgames", "Fastest Answer", "Quickest correct chat game answer. Lower is better.", "secs", "asc", null, false) : null;
                Exporter.query(c, "SELECT UUID, POINTS" + (fast != null ? ", fastest" : "") + " FROM chatgames", r -> {
                    double f;
                    String u = Exporter.id(Exporter.str(r, 1));
                    double p = Exporter.dbl(r, 2);
                    if (p > 0.0) {
                        pts.put(u, p);
                    }
                    if (fast != null && (f = Exporter.dbl(r, 3)) > 0.0 && f < 3600.0) {
                        fast.put(u, f);
                    }
                });
            }
            if (Exporter.hasTable(c, "chatgames_stats")) {
                String[][] st = new String[][]{{"wins", "Chat Game Wins", "Chat games won."}, {"wins.reaction", "Reaction Wins", "Reaction games won."}, {"wins.guess_the_number", "Number Guess Wins", "Guess-the-number games won."}, {"challenges_completed", "Chat Challenges", "Chat game challenges completed."}, {"streak.daily.longest", "Best Daily Streak", "Most days in a row with a chat game win."}};
                HashMap<String, String[]> want = new HashMap<String, String[]>();
                for (String[] s : st) {
                    want.put(s[0], s);
                }
                Exporter.query(c, "SELECT UUID, stat, stat_value FROM chatgames_stats", r -> {
                    String[] s = (String[])want.get(Exporter.str(r, 2));
                    double v2 = Exporter.dbl(r, 3);
                    if (s == null || !(v2 > 0.0)) {
                        return;
                    }
                    this.cat("chat_" + s[0].replace('.', '_'), "chatgames", s[1], s[2], s[0].contains("streak") ? "days" : "count").put(Exporter.id(Exporter.str(r, 1)), v2);
                });
            }
            if (Exporter.hasTable(c, "chatgames_fastest_times")) {
                Exporter.query(c, "SELECT UUID, game_name, fastest_time FROM chatgames_fastest_times WHERE fastest_time > 0", r -> {
                    String g = Exporter.str(r, 2);
                    double v2 = Exporter.dbl(r, 3);
                    if (g == null || !(v2 > 0.0) || v2 > 3600.0) {
                        return;
                    }
                    String key = g.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                    this.cat("chat_fast_" + key, "chatgames", "Fastest: " + Exporter.pretty(g), "Quickest correct answer in " + Exporter.pretty(g) + ". Lower is better.", "secs", "asc", null, false).min(Exporter.id(Exporter.str(r, 1)), v2);
                });
            }
        }
    }

    static String pretty(String s) {
        String[] w = s.replace('_', ' ').replace('-', ' ').trim().split("\\s+");
        StringBuilder b = new StringBuilder();
        for (String x : w) {
            if (x.isEmpty()) continue;
            if (b.length() > 0) {
                b.append(' ');
            }
            b.append(Character.toUpperCase(x.charAt(0))).append(x.substring(1).toLowerCase(Locale.ROOT));
        }
        return b.toString();
    }

    void morphicGames() throws Exception {
        Path f = this.plugin("MorphicGames", "stats.yml");
        if (!Files.isRegularFile(f, new LinkOption[0])) {
            this.sources.put("morphicgames", "missing");
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration((File)f.toFile());
        ConfigurationSection players = y.getConfigurationSection("players");
        if (players == null) {
            return;
        }
        Board totalWins = this.cat("mg_total_wins", "minigames", "Minigame Wins (all)", "Wins in every minigame added together.", "count");
        Board totalPlayed = this.cat("mg_total_played", "minigames", "Minigames Played", "Minigame matches played, all games.", "count");
        for (String u : players.getKeys(false)) {
            ConfigurationSection p = players.getConfigurationSection(u);
            if (p == null) continue;
            String uid = Exporter.id(u);
            this.name(uid, p.getString("name"));
            ConfigurationSection boardsSec = p.getConfigurationSection("boards");
            if (boardsSec == null) continue;
            for (String g : boardsSec.getKeys(false)) {
                ConfigurationSection b = boardsSec.getConfigurationSection(g);
                if (b == null) continue;
                String gn = GAME_NAMES.getOrDefault(g.toLowerCase(Locale.ROOT), Exporter.pretty(g));
                String key = g.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                double wins = Exporter.num(b.get("wins"));
                double played = Exporter.num(b.get("played"));
                double points = Exporter.num(b.get("points"));
                double best = Exporter.num(b.get("best"));
                if (wins > 0.0) {
                    this.cat("mg_" + key + "_wins", "minigames", gn + " Wins", gn + " matches won.", "count").put(uid, wins);
                    totalWins.add(uid, wins);
                }
                if (played > 0.0) {
                    this.cat("mg_" + key + "_played", "minigames", gn + " Played", gn + " matches played.", "count").put(uid, played);
                    totalPlayed.add(uid, played);
                }
                if (points > 0.0) {
                    this.cat("mg_" + key + "_points", "minigames", gn + " Points", "Points earned in " + gn + ".", "count").put(uid, points);
                }
                if (best > 0.0) {
                    this.cat("mg_" + key + "_best", "minigames", gn + " Best Streak", "Most " + gn + " wins in a row.", "count").put(uid, best);
                }
                if (!(played >= 10.0) || !(wins >= 0.0)) continue;
                this.cat("mg_" + key + "_winrate", "minigames", gn + " Win Rate", "Share of " + gn + " matches won. Needs at least 10 matches.", "percent", "desc", "wins", false).put(uid, (double)Math.round(wins / played * 1000.0) / 10.0, Math.max(0.0, wins));
            }
        }
    }

    void koth() throws Exception {
        Path f = this.plugin("Koth", "stats.yml");
        if (!Files.isRegularFile(f, new LinkOption[0])) {
            this.sources.put("koth", "missing");
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration((File)f.toFile());
        ConfigurationSection m = y.getConfigurationSection("matches");
        if (m == null) {
            return;
        }
        Board wins = this.cat("koth_wins", "koth", "KOTH Wins", "KOTH events finished in 1st place.", "count");
        Board played = this.cat("koth_played", "koth", "KOTH Played", "KOTH events taken part in.", "count");
        Board score = this.cat("koth_score", "koth", "KOTH Score", "Score from all KOTH events together.", "count");
        Board money = this.cat("koth_money", "koth", "KOTH Money", "Money won in KOTH events.", "money");
        Board kills = this.cat("koth_kills", "koth", "KOTH Player Kills", "Players killed during KOTH events.", "count");
        Board deaths = this.cat("koth_deaths", "koth", "KOTH Deaths", "Deaths during KOTH events.", "count");
        Board top3 = this.cat("koth_top3", "koth", "KOTH Top 3", "KOTH events finished in the top 3.", "count");
        for (String mid : m.getKeys(false)) {
            ConfigurationSection ps = m.getConfigurationSection(mid + ".players");
            if (ps == null) continue;
            for (String u : ps.getKeys(false)) {
                double d;
                double k;
                double mo;
                double s;
                ConfigurationSection p = ps.getConfigurationSection(u);
                if (p == null) continue;
                String uid = Exporter.id(u);
                this.name(uid, p.getString("name"));
                played.add(uid, 1.0);
                double place = Exporter.num(p.get("place"));
                if (place == 1.0) {
                    wins.add(uid, 1.0);
                }
                if (place >= 1.0 && place <= 3.0) {
                    top3.add(uid, 1.0);
                }
                if ((s = Exporter.num(p.get("score"))) > 0.0) {
                    score.add(uid, s);
                }
                if ((mo = Exporter.num(p.get("money"))) > 0.0) {
                    money.add(uid, mo);
                }
                if ((k = Exporter.num(p.get("player-kills"))) > 0.0) {
                    kills.add(uid, k);
                }
                if (!((d = Exporter.num(p.get("deaths"))) > 0.0)) continue;
                deaths.add(uid, d);
            }
        }
    }

    void tracked() throws Exception {
        ConfigurationSection ds;
        ConfigurationSection cs;
        if (this.trackedFile == null || !Files.isRegularFile(this.trackedFile, new LinkOption[0])) {
            this.sources.put("tracked", "missing");
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration((File)this.trackedFile.toFile());
        ConfigurationSection nm = y.getConfigurationSection("names");
        if (nm != null) {
            for (String u : nm.getKeys(false)) {
                this.name(u, nm.getString(u));
            }
        }
        String since = y.getString("since", "");
        Board total = this.cat("boss_total", "bosses", "Boss Kills (all)", "Bosses defeated, every boss together. Counted since " + since + ".", "count");
        ConfigurationSection bs = y.getConfigurationSection("boss");
        if (bs != null) {
            for (Object b : bs.getKeys(false)) {
                double v2;
                String label = bs.getString((String)b + ".name", Exporter.pretty((String)b));
                String key = ((String)b).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                ConfigurationSection k = bs.getConfigurationSection((String)b + ".kills");
                ConfigurationSection f = bs.getConfigurationSection((String)b + ".best");
                if (k != null) {
                    for (String u : k.getKeys(false)) {
                        v2 = k.getDouble(u);
                        if (!(v2 > 0.0)) continue;
                        this.cat("boss_" + key, "bosses", label + " Kills", "Times this player helped defeat " + label + ". Counted since " + since + ".", "count").put(Exporter.id(u), v2);
                        total.add(Exporter.id(u), v2);
                    }
                }
                if (f == null) continue;
                for (String u : f.getKeys(false)) {
                    v2 = f.getDouble(u);
                    if (!(v2 > 0.0)) continue;
                    this.cat("boss_" + key + "_fast", "bosses", "Fastest " + label, "Quickest " + label + " fight, from first hit to defeat. Lower is better.", "clock", "asc", null, false).put(Exporter.id(u), v2 / 1000.0);
                }
            }
        }
        if ((cs = y.getConfigurationSection("count")) != null) {
            for (String k : cs.getKeys(false)) {
                ConfigurationSection ps = cs.getConfigurationSection(k + ".players");
                if (ps == null) continue;
                Board b = this.cat("trk_" + k.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_"), cs.getString(k + ".group", "skills"), cs.getString(k + ".label", Exporter.pretty(k)), cs.getString(k + ".desc", "") + " Counted since " + since + ".", "count");
                for (String u : ps.getKeys(false)) {
                    double v3 = ps.getDouble(u);
                    if (!(v3 > 0.0)) continue;
                    b.put(Exporter.id(u), v3);
                }
            }
        }
        if ((ds = y.getConfigurationSection("dungeon")) != null) {
            for (String d : ds.getKeys(false)) {
                double v8;
                String label = ds.getString(d + ".name", Exporter.pretty(d));
                String key = d.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                ConfigurationSection c = ds.getConfigurationSection(d + ".clears");
                ConfigurationSection bb = ds.getConfigurationSection(d + ".bosses");
                if (c != null) {
                    for (String u : c.getKeys(false)) {
                        v8 = c.getDouble(u);
                        if (!(v8 > 0.0)) continue;
                        this.cat("dng_" + key + "_clears", "bosses", label + " Clears", label + " dungeon finished. Counted since " + since + ".", "count").put(Exporter.id(u), v8);
                    }
                }
                if (bb == null) continue;
                for (String u : bb.getKeys(false)) {
                    v8 = bb.getDouble(u);
                    if (!(v8 > 0.0)) continue;
                    this.cat("dng_" + key + "_bosses", "bosses", label + " Bosses", "Big bosses defeated inside " + label + ". Counted since " + since + ".", "count").put(Exporter.id(u), v8);
                }
            }
        }
    }

    void forging999() throws Exception {
        Path f = this.plugin("Forging999", "data.yml");
        if (!Files.isRegularFile(f, new LinkOption[0])) {
            this.sources.put("forging999", "missing");
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration((File)f.toFile());
        Board lv = this.cat("blacksmith_level", "skills", "Blacksmith Level", "Forge level at the blacksmith (Forging999).", "level");
        for (String u : y.getKeys(false)) {
            double l;
            if (!UUID_RE.matcher(u).matches() || !((l = Exporter.num(y.get(u + ".forge_level"))) > 0.0)) continue;
            lv.put(Exporter.id(u), l);
        }
    }

    void coreTeams() throws Exception {
        try (Connection c = this.sqlite(this.plugin("CoreTeams", "CoreTeamsData.db"));){
            if (c == null) {
                this.sources.put("coreteams", "missing");
                return;
            }
            if (Exporter.hasTable(c, "coreteams_users")) {
                Exporter.query(c, "SELECT uuid, username FROM coreteams_users", r -> this.name(Exporter.id(Exporter.str(r, 1)), Exporter.str(r, 2)));
            }
            if (Exporter.hasTable(c, "coreteams_teams")) {
                Exporter.query(c, "SELECT id, name, data FROM coreteams_teams", r -> {
                    String tid = Exporter.str(r, 1);
                    String tn = Exporter.str(r, 2);
                    if (tid == null) {
                        return;
                    }
                    this.teamNames.put(tid, tn == null || tn.isBlank() ? "Crew" : Exporter.strip(tn));
                    String data = Exporter.str(r, 3);
                    if (data == null) {
                        return;
                    }
                    try {
                        JsonElement own;
                        JsonElement e = JsonParser.parseString((String)data);
                        if (!e.isJsonObject()) {
                            return;
                        }
                        JsonElement mem = e.getAsJsonObject().get("members");
                        HashSet<String> ids = new HashSet<String>();
                        if (mem != null) {
                            Matcher mt = UUID_RE.matcher(mem.toString());
                            while (mt.find()) {
                                ids.add(mt.group().toLowerCase(Locale.ROOT));
                            }
                        }
                        if ((own = e.getAsJsonObject().get("owner")) == null) {
                            own = e.getAsJsonObject().get("leader");
                        }
                        if (own != null) {
                            Matcher mt = UUID_RE.matcher(own.toString());
                            while (mt.find()) {
                                ids.add(mt.group().toLowerCase(Locale.ROOT));
                            }
                        }
                        for (String u : ids) {
                            this.playerTeam.put(u, tid);
                        }
                        if (!ids.isEmpty()) {
                            this.teamSize.put(tid, ids.size());
                        }
                    }
                    catch (Exception exception) {
                        // empty catch block
                    }
                });
            }
            if (Exporter.hasTable(c, "coreteams_progress")) {
                Board pres = this.cat("crew_prestige", "crews", "Crew Prestige", "Crew prestige level, then season points.", "level", "desc", "points", true);
                Board sp = this.cat("crew_season_points", "crews", "Crew Season Points", "Crew points earned this crew season.", "count", "desc", null, true);
                Board lp = this.cat("crew_lifetime_points", "crews", "Crew Lifetime Points", "All crew points ever earned.", "count", "desc", null, true);
                Board bank = this.cat("crew_bank", "crews", "Crew Bank", "Money in the crew bank.", "money", "desc", null, true);
                Exporter.query(c, "SELECT team_id, prestige_level, season_points, lifetime_points, bank_balance FROM coreteams_progress", r -> {
                    String t = Exporter.str(r, 1);
                    if (t == null || !this.teamNames.containsKey(t)) {
                        return;
                    }
                    double p = Exporter.dbl(r, 2);
                    double s = Exporter.dbl(r, 3);
                    double l = Exporter.dbl(r, 4);
                    double b = Exporter.dbl(r, 5);
                    pres.put(t, Math.max(0.0, p), Math.max(0.0, s));
                    if (s > 0.0) {
                        sp.put(t, s);
                    }
                    if (l > 0.0) {
                        lp.put(t, l);
                    }
                    if (b > 0.0) {
                        bank.put(t, b);
                    }
                });
            }
        }
    }

    void jobs() throws Exception {
        try (Connection c = this.sqlite(this.plugin("ExcellentJobs", "data.db"));){
            if (c == null) {
                this.sources.put("excellentjobs", "missing");
                return;
            }
            if (Exporter.hasTable(c, "excellentjobsjob_data")) {
                Board total = this.cat("jobs_total_level", "jobs", "Total Job Levels", "Levels of all jobs added up.", "level");
                Exporter.query(c, "SELECT playerId, jobId, level, xp FROM excellentjobsjob_data", r -> {
                    String u = Exporter.id(Exporter.str(r, 1));
                    String j = Exporter.str(r, 2);
                    double l = Exporter.dbl(r, 3);
                    double x = Exporter.dbl(r, 4);
                    if (u == null || j == null || !(l > 0.0) && !(x > 0.0)) {
                        return;
                    }
                    String key = j.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                    this.cat("job_" + key, "jobs", Exporter.pretty(j) + " Level", Exporter.pretty(j) + " job level, then the most XP.", "level", "desc", "XP", false).put(u, Math.max(0.0, l), Math.max(0.0, x));
                    if (l > 0.0) {
                        total.add(u, l);
                    }
                });
            }
            if (Exporter.hasTable(c, "excellentjobsjob_stats")) {
                Board inc = this.cat("jobs_income", "jobs", "Job Income", "Money earned from all jobs.", "money");
                Exporter.query(c, "SELECT player_id, SUM(income) FROM excellentjobsjob_stats GROUP BY player_id", r -> {
                    double v2 = Exporter.dbl(r, 2);
                    if (v2 > 0.0) {
                        inc.put(Exporter.id(Exporter.str(r, 1)), v2);
                    }
                });
            }
        }
    }

    void pyroFishing() throws Exception {
        Path dir = this.plugin("PyroFishingPro", "PlayerData");
        if (!Files.isDirectory(dir, new LinkOption[0])) {
            this.sources.put("pyrofishing", "missing");
            return;
        }
        String[][] st = new String[][]{{"TotalFishCaught", "Fish Caught", "Custom fish caught."}, {"MythicalFishCaught", "Mythical Fish", "Mythical fish caught."}, {"PlatinumFishCaught", "Platinum Fish", "Platinum fish caught."}, {"DiamondFishCaught", "Diamond Fish", "Diamond fish caught."}, {"GoldFishCaught", "Gold Fish", "Gold fish caught."}, {"MoneyMade", "Fishing Money", "Money made from fishing."}, {"DeliveriesMade", "Fish Deliveries", "Fish deliveries finished."}, {"TournamentsWon", "Fishing Tournaments Won", "Fishing tournaments won."}, {"LongestFish", "Longest Fish", "Longest fish ever caught."}, {"CrabsKilled", "Crabs Killed", "Crabs killed while fishing."}, {"AugmentsCrafted", "Augments Crafted", "Fishing augments crafted."}};
        Board lv = this.cat("fishing_level", "fishing", "Fishing Level", "Fishing skill level, then the most XP.", "level", "desc", "XP", false);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.yml");){
            for (Path f : ds) {
                String u = f.getFileName().toString().replace(".yml", "").toLowerCase(Locale.ROOT);
                if (!UUID_RE.matcher(u).matches()) continue;
                YamlConfiguration y = new YamlConfiguration();
                try {
                    y.load(f.toFile());
                }
                catch (Exception e) {
                    continue;
                }
                double l = Exporter.num(y.get("Skills.SkillTree.Main.Level"));
                double x = Exporter.num(y.get("Skills.SkillTree.Main.Experience"));
                if (l > 0.0 || x > 0.0) {
                    lv.put(u, Math.max(0.0, l), Math.max(0.0, x));
                }
                for (String[] s : st) {
                    double v2 = Exporter.num(y.get("Stats." + s[0]));
                    if (!(v2 > 0.0)) continue;
                    this.cat("fishing_" + s[0].toLowerCase(Locale.ROOT), "fishing", s[1], s[2], s[0].equals("MoneyMade") ? "money" : (s[0].equals("LongestFish") ? "length" : "count")).put(u, v2);
                }
            }
        }
    }

    static String strip(String s) {
        if (s == null) {
            return null;
        }
        String t = s.replaceAll("(?i)[\u00a7&][0-9a-fk-orx]", "").replaceAll("(?i)<[^>]{1,40}>", "").replaceAll("[\\uE000-\\uF8FF]", "").replaceAll("\\p{Cntrl}", "").trim();
        return t;
    }

    Map<String, byte[]> build() {
        Map<Object, Object> ranks = Collections.emptyMap();
        Map<Object, Object> owned = Collections.emptyMap();
        try {
            ranks = this.live.ranks();
        }
        catch (Throwable e) {
            this.sources.put("luckperms", "error");
            this.log.warning("[ranks] " + String.valueOf(e));
        }
        try {
            owned = this.live.owned();
        }
        catch (Throwable e) {
            this.sources.put("owned", "error");
            this.log.warning("[owned] " + String.valueOf(e));
        }
        LinkedHashMap<String, Integer> idx = new LinkedHashMap<String, Integer>();
        ArrayList<String> order = new ArrayList<String>();
        for (Board board : this.boards.values()) {
            if (board.team) continue;
            for (String u : board.rows.keySet()) {
                if (idx.containsKey(u) || !this.names.containsKey(u)) continue;
                idx.put(u, order.size());
                order.add(u);
            }
        }
        for (UUID uUID : owned.keySet()) {
            String s = uUID.toString();
            if (idx.containsKey(s) || !this.names.containsKey(s)) continue;
            idx.put(s, order.size());
            order.add(s);
        }
        for (String string : this.playerTeam.keySet()) {
            if (idx.containsKey(string) || !this.names.containsKey(string)) continue;
            idx.put(string, order.size());
            order.add(string);
        }
        LinkedHashMap<String, Integer> tIdx = new LinkedHashMap<String, Integer>();
        ArrayList<String> arrayList = new ArrayList<String>(this.teamNames.keySet());
        for (int i2 = 0; i2 < arrayList.size(); ++i2) {
            tIdx.put((String)arrayList.get(i2), i2);
        }
        LinkedHashMap<String, byte[]> parts = new LinkedHashMap<String, byte[]>();
        HashMap<String, Integer> counts = new HashMap<String, Integer>();
        for (String[] g : GROUPS) {
            JsonObject out = new JsonObject();
            JsonObject jsonObject = new JsonObject();
            for (Board board : this.boards.values()) {
                if (!board.group.equals(g[0])) continue;
                ArrayList<Map.Entry<String, double[]>> rows = new ArrayList<Map.Entry<String, double[]>>();
                for (Map.Entry<String, double[]> e : board.rows.entrySet()) {
                    if (!(board.team ? tIdx : idx).containsKey(e.getKey())) continue;
                    rows.add(e);
                }
                boolean asc = "asc".equals(board.sort);
                rows.sort((a, c) -> {
                    int k = Double.compare(((double[])a.getValue())[0], ((double[])c.getValue())[0]);
                    if (k != 0) {
                        return asc ? k : -k;
                    }
                    double sa = ((double[])a.getValue())[1];
                    double sc = ((double[])c.getValue())[1];
                    if (!(Double.isNaN(sa) && Double.isNaN(sc) || (k = Double.compare(Double.isNaN(sc) ? -1.0 : sc, Double.isNaN(sa) ? -1.0 : sa)) == 0)) {
                        return k;
                    }
                    String na = b.team ? this.teamNames.get(a.getKey()) : this.names.get(a.getKey());
                    String nc = b.team ? this.teamNames.get(c.getKey()) : this.names.get(c.getKey());
                    return String.valueOf(na).compareToIgnoreCase(String.valueOf(nc));
                });
                JsonArray arr = new JsonArray();
                for (Map.Entry entry : rows) {
                    JsonArray r = new JsonArray();
                    r.add((Number)(board.team ? tIdx : idx).get(entry.getKey()));
                    r.add((Number)Exporter.round(((double[])entry.getValue())[0]));
                    if (!Double.isNaN(((double[])entry.getValue())[1])) {
                        r.add((Number)Exporter.round(((double[])entry.getValue())[1]));
                    }
                    arr.add((JsonElement)r);
                }
                counts.put(board.id, arr.size());
                if (arr.size() <= 0) continue;
                jsonObject.add(board.id, (JsonElement)arr);
            }
            out.add("c", (JsonElement)jsonObject);
            parts.put("g-" + g[0], Exporter.gzip(out.toString()));
        }
        JsonObject ix = new JsonObject();
        ix.addProperty("v", (Number)1);
        ix.addProperty("season", this.season);
        ix.addProperty("generatedAt", (Number)System.currentTimeMillis());
        JsonArray gs = new JsonArray();
        for (String[] stringArray : GROUPS) {
            JsonArray jsonArray = new JsonArray();
            jsonArray.add(stringArray[0]);
            jsonArray.add(stringArray[1]);
            gs.add((JsonElement)jsonArray);
        }
        ix.add("groups", (JsonElement)gs);
        JsonArray cats = new JsonArray();
        for (Board b : this.boards.values()) {
            if (b.group.isEmpty()) continue;
            JsonObject jsonObject = new JsonObject();
            jsonObject.addProperty("id", b.id);
            jsonObject.addProperty("g", b.group);
            jsonObject.addProperty("l", b.label);
            jsonObject.addProperty("d", b.desc);
            jsonObject.addProperty("u", b.unit);
            if (!"desc".equals(b.sort)) {
                jsonObject.addProperty("s", b.sort);
            }
            if (b.sub != null) {
                jsonObject.addProperty("sub", b.sub);
            }
            if (b.team) {
                jsonObject.addProperty("t", (Number)1);
            }
            jsonObject.addProperty("n", (Number)counts.getOrDefault(b.id, 0));
            cats.add((JsonElement)jsonObject);
        }
        ix.add("cats", (JsonElement)cats);
        JsonArray ps = new JsonArray();
        for (String string : order) {
            JsonArray jsonArray = new JsonArray();
            jsonArray.add(string);
            jsonArray.add(this.names.get(string));
            List list = (List)ranks.get(UUID.fromString(string));
            jsonArray.add(list == null || list.isEmpty() ? null : String.valueOf(((Object[])list.get(0))[1]));
            String t = this.playerTeam.get(string);
            jsonArray.add(t == null || !tIdx.containsKey(t) ? null : (Integer)tIdx.get(t));
            ps.add((JsonElement)jsonArray);
        }
        ix.add("players", (JsonElement)ps);
        JsonArray ts = new JsonArray();
        for (String string : arrayList) {
            JsonArray jsonArray = new JsonArray();
            jsonArray.add(this.teamNames.get(string));
            jsonArray.add((Number)this.teamSize.getOrDefault(string, 0));
            ts.add((JsonElement)jsonArray);
        }
        ix.add("teams", (JsonElement)ts);
        JsonObject jsonObject = new JsonObject();
        for (Map.Entry<String, String> entry : this.sources.entrySet()) {
            jsonObject.addProperty(entry.getKey(), entry.getValue());
        }
        ix.add("sources", (JsonElement)jsonObject);
        JsonArray jsonArray = new JsonArray();
        for (String n2 : this.notes) {
            jsonArray.add(n2);
        }
        ix.add("notes", (JsonElement)jsonArray);
        parts.put("index", Exporter.gzip(ix.toString()));
        JsonObject jsonObject2 = new JsonObject();
        JsonObject rk = new JsonObject();
        JsonObject ow = new JsonObject();
        for (Map.Entry<Object, Object> e : ranks.entrySet()) {
            Integer n2 = (Integer)idx.get(((UUID)e.getKey()).toString());
            if (n2 == null) continue;
            JsonArray a2 = new JsonArray();
            for (Object[] g : (List)e.getValue()) {
                JsonArray x = new JsonArray();
                x.add(String.valueOf(g[1]));
                x.add((Number)((Number)g[3]).longValue());
                a2.add((JsonElement)x);
            }
            rk.add(String.valueOf(n2), (JsonElement)a2);
        }
        for (Map.Entry<Object, Object> e : owned.entrySet()) {
            Integer n3 = (Integer)idx.get(((UUID)e.getKey()).toString());
            if (n3 == null || ((Set)e.getValue()).isEmpty()) continue;
            JsonArray a2 = new JsonArray();
            for (String s : new TreeSet((Collection)e.getValue())) {
                a2.add(s);
            }
            ow.add(String.valueOf(n3), (JsonElement)a2);
        }
        jsonObject2.add("ranks", (JsonElement)rk);
        jsonObject2.add("owned", (JsonElement)ow);
        parts.put("extra", Exporter.gzip(jsonObject2.toString()));
        this.log.info("Built " + order.size() + " players, " + arrayList.size() + " crews, " + counts.values().stream().filter(n -> n > 0).count() + " leaderboards with data");
        return parts;
    }

    static double round(double v2) {
        return Math.abs(v2) >= 1000.0 ? (double)Math.round(v2) : (double)Math.round(v2 * 100.0) / 100.0;
    }

    /*
     * Enabled aggressive exception aggregation
     */
    static byte[] gzip(String s) {
        try (ByteArrayOutputStream bo = new ByteArrayOutputStream();){
            byte[] byArray;
            try (GZIPOutputStream gz = new GZIPOutputStream(bo);){
                gz.write(s.getBytes(StandardCharsets.UTF_8));
                gz.finish();
                byArray = bo.toByteArray();
            }
            return byArray;
        }
        catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static interface Live {
        public String economyProvider();

        public Map<UUID, Double> onlineBalances();

        public Map<UUID, List<Object[]>> ranks();

        public Map<UUID, Set<String>> owned();
    }

    static interface Step {
        public void run() throws Exception;
    }
}

