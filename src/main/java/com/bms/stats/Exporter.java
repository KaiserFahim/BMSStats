package com.bms.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonWriter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/**
 * Collects public leaderboard values from other plugins' files. READ-ONLY: every database is opened
 * read-only and only SELECT queries run. Builds the website parts (index + one part per group).
 */
final class Exporter {

    /** Things that need the running server (LuckPerms, Vault). The local test passes a stub. */
    interface Live {
        String economyProvider();
        /** Balances of online players, read through Vault. */
        Map<UUID, Double> onlineBalances();
        /** uuid -> rank groups {name, display, weight, expires(sec, 0 = never)} */
        Map<UUID, List<Object[]>> ranks();
        /** uuid -> store product ids the player owns (empty when owned-items is off). */
        Map<UUID, Set<String>> owned();
    }

    static final Pattern UUID_RE = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    static final String[][] GROUPS = {
            {"survival", "Survival"}, {"pvp", "PvP"}, {"mining", "Mining"}, {"activity", "Activity"},
            {"battlepass", "Battle Pass"}, {"jobs", "Jobs"}, {"fishing", "Fishing"}, {"dungeons", "Dungeons"},
            {"minigames", "Minigames"}, {"koth", "KOTH"}, {"chatgames", "Chat Games"}, {"pets", "Combat Pets"},
            {"crews", "Clans"}, {"bosses", "Bosses & Dungeons"}, {"skills", "Skills & Crafting"}, {"fun", "Fun Stats"}
    };

    final Path root;
    final String season;
    final Logger log;
    final Set<String> publicCurrencies;
    final Live live;

    final Map<String, Board> boards = new LinkedHashMap<>();
    final Map<String, String> names = new HashMap<>();          // uuid -> last known name
    final Map<String, String> byLowerName = new HashMap<>();    // lower name -> uuid
    final Map<String, String> teamNames = new LinkedHashMap<>();// team id -> name
    final Map<String, Integer> teamSize = new HashMap<>();
    final Map<String, String> playerTeam = new HashMap<>();     // uuid -> team id
    final Map<String, String> sources = new LinkedHashMap<>();  // provider -> ok / missing / error
    final List<String> notes = new ArrayList<>();

    final Path trackedFile; // boss kills / dungeon clears counted by this plugin (BossTracker)

    Exporter(Path root, String season, Logger log, Collection<String> publicCurrencies, Live live, Path trackedFile) {
        this.root = root; this.season = season; this.log = log; this.live = live; this.trackedFile = trackedFile;
        this.publicCurrencies = new HashSet<>(); for (String c : publicCurrencies) this.publicCurrencies.add(c.toLowerCase(Locale.ROOT));
    }

    // ---------------------------------------------------------------- categories
    Board cat(String id, String group, String label, String desc, String unit) { return cat(id, group, label, desc, unit, "desc", null, false); }

    Board cat(String id, String group, String label, String desc, String unit, String sort, String sub, boolean team) {
        return boards.computeIfAbsent(id, k -> new Board(id, group, label, desc, unit, sort, sub, team));
    }

    void name(String uuid, String name) {
        if (uuid == null || name == null || name.isBlank()) return;
        uuid = uuid.toLowerCase(Locale.ROOT);
        if (!UUID_RE.matcher(uuid).matches()) return;
        names.putIfAbsent(uuid, name);
        byLowerName.putIfAbsent(name.toLowerCase(Locale.ROOT), uuid);
    }

    static String id(String uuid) { return uuid == null ? null : uuid.toLowerCase(Locale.ROOT); }

    static double num(Object o) {
        if (o == null) return Double.NaN;
        if (o instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(o).trim()); } catch (Exception e) { return Double.NaN; }
    }

    // ---------------------------------------------------------------- run
    Map<String, byte[]> run() {
        step("pixelprofiler", this::pixelProfiler);
        step("money", this::money);
        step("vanilla", this::vanilla);
        step("battlepass", this::battlePass);
        step("morphdungeon", this::morphDungeon);
        step("chatgames", this::chatGames);
        step("morphicgames", this::morphicGames);
        step("koth", this::koth);
        step("tracked", this::tracked);
        step("forging999", this::forging999);
        step("coreteams", this::coreTeams);
        step("excellentjobs", this::jobs);
        step("pyrofishing", this::pyroFishing);
        return build();
    }

    interface Step { void run() throws Exception; }

    void step(String name, Step s) {
        long t = System.currentTimeMillis();
        try { s.run(); if (!sources.containsKey(name)) sources.put(name, "ok"); }
        catch (Throwable e) { sources.put(name, "error"); log.warning("[" + name + "] " + e); }
        long ms = System.currentTimeMillis() - t;
        if (ms > 3000) log.info("[" + name + "] took " + ms + " ms");
    }

    Path plugin(String... parts) { Path p = root.resolve("plugins"); for (String s : parts) p = p.resolve(s); return p; }

    /** Opens a SQLite file READ-ONLY. Returns null when the file does not exist. */
    Connection sqlite(Path file) throws SQLException {
        if (!Files.isRegularFile(file)) return null;
        Properties p = new Properties();
        p.setProperty("open_mode", "1");          // SQLITE_OPEN_READONLY
        p.setProperty("busy_timeout", "4000");
        return DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath(), p);
    }

    static boolean hasTable(Connection c, String t) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) { ps.setString(1, t); try (ResultSet r = ps.executeQuery()) { return r.next(); } }
    }

    static Set<String> columns(Connection c, String t) throws SQLException {
        Set<String> s = new HashSet<>();
        try (Statement st = c.createStatement(); ResultSet r = st.executeQuery("PRAGMA table_info(\"" + t.replace("\"", "") + "\")")) { while (r.next()) s.add(r.getString("name").toLowerCase(Locale.ROOT)); }
        return s;
    }

    static void query(Connection c, String sql, Consumer<ResultSet> row) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet r = st.executeQuery(sql)) { while (r.next()) row.accept(r); }
    }

    static String str(ResultSet r, int i) { try { return r.getString(i); } catch (SQLException e) { return null; } }
    static double dbl(ResultSet r, int i) { try { Object o = r.getObject(i); return num(o); } catch (SQLException e) { return Double.NaN; } }

    // ---------------------------------------------------------------- PixelProfiler
    static final String[][] PP_FIELDS = {
            // field, id, group, label, description, unit
            {"deaths", "deaths", "pvp", "Deaths", "Every death, from any cause.", "count"},
            {"stat_ores_mined", "ores_mined", "mining", "Ores Mined", "All ores mined, every kind together.", "count"},
            {"stat_mined_diamond", "mined_diamond", "mining", "Diamond Ore", "Diamond ores mined.", "count"},
            {"stat_mined_ancient_debris", "mined_ancient_debris", "mining", "Ancient Debris", "Ancient debris mined.", "count"},
            {"stat_mined_emerald", "mined_emerald", "mining", "Emerald Ore", "Emerald ores mined.", "count"},
            {"stat_mined_gold", "mined_gold", "mining", "Gold Ore", "Gold ores mined.", "count"},
            {"stat_mined_iron", "mined_iron", "mining", "Iron Ore", "Iron ores mined.", "count"},
            {"stat_mined_copper", "mined_copper", "mining", "Copper Ore", "Copper ores mined.", "count"},
            {"stat_mined_coal", "mined_coal", "mining", "Coal Ore", "Coal ores mined.", "count"},
            {"stat_mined_lapis", "mined_lapis", "mining", "Lapis Ore", "Lapis ores mined.", "count"},
            {"stat_mined_redstone", "mined_redstone", "mining", "Redstone Ore", "Redstone ores mined.", "count"},
            {"stat_items_sold", "items_sold", "survival", "Items Sold", "Items sold to the server shop.", "count"},
            {"stat_login_streak", "login_streak", "activity", "Login Streak", "Days in a row the player joined.", "days"},
            {"stat_double_kill", "double_kills", "pvp", "Double Kills", "Two player kills in a row, quickly.", "count"},
            {"stat_triple_kill", "triple_kills", "pvp", "Triple Kills", "Three player kills in a row, quickly.", "count"},
            {"stat_bounty_hunter", "bounty_hunter", "pvp", "Bounties Claimed", "Bounties collected by killing the target.", "count"},
            {"stat_mace_pvp_kills", "mace_kills", "pvp", "Mace Kills", "Player kills with a mace.", "count"},
            {"stat_brewed", "potions_brewed", "fun", "Potions Brewed", "Potions brewed in a brewing stand.", "count"},
            {"stat_snowball_hits", "snowball_hits", "fun", "Snowball Hits", "Snowballs that hit a player.", "count"},
            {"stat_cat_tamed", "cats_tamed", "fun", "Cats Tamed", "Cats tamed.", "count"},
            {"stat_villager_bred", "villagers_bred", "fun", "Villagers Bred", "Villagers bred.", "count"},
            {"stat_vault_open", "vaults_opened", "fun", "Vaults Opened", "Trial vaults opened.", "count"},
            {"stat_wander_trade", "wandering_trades", "fun", "Wandering Trader Trades", "Trades with the wandering trader.", "count"},
            {"stat_guestbooks_signed", "guestbooks_signed", "fun", "Guestbooks Signed", "Player guestbooks signed.", "count"},
            {"stat_death_fall", "death_fall", "fun", "Fall Deaths", "Deaths from falling.", "count"},
            {"stat_death_lava", "death_lava", "fun", "Lava Deaths", "Deaths in lava.", "count"},
            {"stat_death_creeper", "death_creeper", "fun", "Creeper Deaths", "Deaths from creepers.", "count"},
            {"stat_death_void", "death_void", "fun", "Void Deaths", "Deaths in the void.", "count"},
            {"stat_death_drown", "death_drown", "fun", "Drowning Deaths", "Deaths from drowning.", "count"},
            {"stat_death_warden", "death_warden", "fun", "Warden Deaths", "Deaths to the warden.", "count"},
    };

    double playtimeFactor = Double.NaN; // seconds per stored unit of PixelProfiler total_played
    final Map<String, Double> ppPlaytimeRaw = new HashMap<>();

    void pixelProfiler() throws Exception {
        try (Connection c = sqlite(plugin("PixelProfiler", "storage", "pixelprofile.db"))) {
            if (c == null) { sources.put("pixelprofiler", "missing"); return; }
            if (hasTable(c, "pixelprofile_playtime")) {
                query(c, "SELECT uuid, name, total_played FROM pixelprofile_playtime", r -> {
                    String u = id(str(r, 1)); name(u, str(r, 2));
                    double v = dbl(r, 3); if (u != null && v > 0) ppPlaytimeRaw.put(u, v);
                });
            }
            if (hasTable(c, "pixelprofile_userData")) query(c, "SELECT uuid, name FROM pixelprofile_userData", r -> name(id(str(r, 1)), str(r, 2)));

            if (hasTable(c, "pixelprofile_combat_kills")) {
                Board k = cat("pvp_kills", "pvp", "Player Kills", "Other players killed in PvP.", "count");
                Board d = cat("pvp_deaths", "pvp", "PvP Deaths", "Times killed by another player.", "count");
                query(c, "SELECT killer_uuid, victim_uuid, kills FROM pixelprofile_combat_kills", r -> {
                    String a = id(str(r, 1)), b = id(str(r, 2)); double n = dbl(r, 3);
                    if (a == null || b == null || a.equals(b) || !(n > 0)) return;
                    k.add(a, n); d.add(b, n);
                });
                Board kdr = cat("pvp_kdr", "pvp", "Kill / Death Ratio", "Player kills divided by PvP deaths. Needs at least 10 PvP fights; 0 deaths counts as 1.", "ratio");
                Set<String> all = new HashSet<>(k.rows.keySet()); all.addAll(d.rows.keySet());
                for (String u : all) {
                    double kills = k.rows.containsKey(u) ? k.rows.get(u)[0] : 0, deaths = d.rows.containsKey(u) ? d.rows.get(u)[0] : 0;
                    if (kills + deaths >= 10) kdr.put(u, kills / Math.max(1, deaths), kills);
                }
            }
            if (hasTable(c, "pixelprofile_daily_stat")) {
                Board dmg = cat("damage_dealt", "pvp", "Damage Dealt", "All damage dealt, added up day by day.", "hp");
                Board taken = cat("damage_taken", "pvp", "Damage Taken", "All damage taken, added up day by day.", "hp");
                query(c, "SELECT uuid, category, SUM(value) FROM pixelprofile_daily_stat WHERE category IN ('damage','damage_taken') GROUP BY uuid, category", r -> {
                    String u = id(str(r, 1)), cg = str(r, 2); double v = dbl(r, 3);
                    if (!(v > 0)) return;
                    if ("damage".equals(cg)) dmg.put(u, v); else taken.put(u, v);
                });
            }
            if (hasTable(c, "pixelprofile_profile_fields")) {
                Map<String, String[]> want = new HashMap<>(); for (String[] f : PP_FIELDS) want.put(f[0], f);
                StringBuilder in = new StringBuilder(); for (String f : want.keySet()) { if (in.length() > 0) in.append(','); in.append('\'').append(f).append('\''); }
                query(c, "SELECT uuid, field, value FROM pixelprofile_profile_fields WHERE field IN (" + in + ")", r -> {
                    String[] f = want.get(str(r, 2)); double v = dbl(r, 3);
                    if (f == null || Double.isNaN(v) || v <= 0) return;
                    cat(f[1], f[2], f[3], f[4], f[5]).put(id(str(r, 1)), v);
                });
            }
            if (hasTable(c, "pixelprofile_reputation") && columns(c, "pixelprofile_reputation").contains("amount")) {
                Board rep = cat("respect", "activity", "Respect", "Respect points other players gave (/rep).", "count");
                query(c, "SELECT target_uuid, SUM(amount) FROM pixelprofile_reputation GROUP BY target_uuid", r -> { double v = dbl(r, 2); if (v > 0) rep.put(id(str(r, 1)), v); });
            }
            if (hasTable(c, "pixelprofile_currency_balances")) {
                for (String cur : publicCurrencies) {
                    String label = cur.substring(0, 1).toUpperCase(Locale.ROOT) + cur.substring(1) + "s";
                    Board b = cat("currency_" + cur, "survival", label, label + " balance right now.", cur);
                    try (PreparedStatement ps = c.prepareStatement("SELECT uuid, amount FROM pixelprofile_currency_balances WHERE lower(currency)=?")) {
                        ps.setString(1, cur);
                        try (ResultSet r = ps.executeQuery()) { while (r.next()) { double v = dbl(r, 2); if (v > 0) b.put(id(str(r, 1)), v); } }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- money
    void money() throws Exception {
        Board b = cat("money", "survival", "Money", "Money in the player's balance right now (/bal).", "money");
        String provider = live.economyProvider();
        Path dir = plugin("Essentials", "userdata");
        if ((provider == null || provider.toLowerCase(Locale.ROOT).contains("essentials")) && Files.isDirectory(dir)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.yml")) {
                for (Path f : ds) {
                    String u = f.getFileName().toString().replace(".yml", "").toLowerCase(Locale.ROOT);
                    if (!UUID_RE.matcher(u).matches()) continue;
                    YamlConfiguration y = new YamlConfiguration();
                    try { y.load(f.toFile()); } catch (Exception e) { continue; }
                    if (y.getBoolean("npc", false)) continue;
                    name(u, y.getString("last-account-name", y.getString("lastAccountName")));
                    double v = num(y.get("money"));
                    if (v > 0) b.put(u, v);
                }
            }
        } else if (provider != null) {
            notes.add("Money comes from " + provider + " and is only updated for players who are online.");
        }
        for (Map.Entry<UUID, Double> e : live.onlineBalances().entrySet()) if (e.getValue() != null && e.getValue() > 0) b.put(e.getKey().toString(), e.getValue());
    }

    // ---------------------------------------------------------------- vanilla statistics
    void vanilla() throws Exception {
        Path dir = null;
        for (String w : new String[]{"world"}) {
            for (Path p : new Path[]{root.resolve(w).resolve("players").resolve("stats"), root.resolve(w).resolve("stats")}) if (Files.isDirectory(p)) { dir = p; break; }
            if (dir != null) break;
        }
        if (dir == null) { sources.put("vanilla", "missing"); return; }
        Board mobs = cat("mob_kills", "activity", "Mobs Killed", "Hostile and passive mobs killed.", "count");
        Board bred = cat("animals_bred", "activity", "Animals Bred", "Animals bred.", "count");
        Board fish = cat("fish_caught", "fishing", "Fish Caught (all)", "Everything caught with a fishing rod, vanilla count.", "count");
        Board ench = cat("items_enchanted", "activity", "Items Enchanted", "Items enchanted at an enchanting table.", "count");
        Board trades = cat("villager_trades", "activity", "Villager Trades", "Trades with villagers.", "count");
        Board raids = cat("raids_won", "activity", "Raids Won", "Village raids won.", "count");
        Board walk = cat("distance_walked", "activity", "Distance Walked", "Distance walked and sprinted on foot.", "meters");
        Board fly = cat("distance_flown", "activity", "Distance Flown", "Distance flown with an elytra.", "meters");
        Board jumps = cat("jumps", "fun", "Jumps", "Times jumped.", "count");
        Board mined = cat("blocks_mined", "mining", "Blocks Mined", "Every block broken, all kinds together.", "count");
        Board crafted = cat("items_crafted", "activity", "Items Crafted", "Items crafted, all kinds together.", "count");
        Board vplay = new Board("vanilla_play", "", "", "", "", "desc", null, false);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json")) {
            for (Path f : ds) {
                String u = f.getFileName().toString().replace(".json", "").toLowerCase(Locale.ROOT);
                if (!UUID_RE.matcher(u).matches()) continue;
                JsonObject s;
                try (Reader rd = Files.newBufferedReader(f, StandardCharsets.UTF_8)) { JsonElement e = JsonParser.parseReader(rd); if (!e.isJsonObject()) continue; s = e.getAsJsonObject().getAsJsonObject("stats"); }
                catch (Exception e) { continue; }
                if (s == null) continue;
                JsonObject cu = s.getAsJsonObject("minecraft:custom");
                if (cu != null) {
                    put(mobs, u, cu, "minecraft:mob_kills", 1); put(bred, u, cu, "minecraft:animals_bred", 1); put(fish, u, cu, "minecraft:fish_caught", 1);
                    put(ench, u, cu, "minecraft:enchant_item", 1); put(trades, u, cu, "minecraft:traded_with_villager", 1); put(raids, u, cu, "minecraft:raid_win", 1);
                    put(jumps, u, cu, "minecraft:jump", 1); put(fly, u, cu, "minecraft:aviate_one_cm", 0.01);
                    double w = get(cu, "minecraft:walk_one_cm") + get(cu, "minecraft:sprint_one_cm") + get(cu, "minecraft:crouch_one_cm");
                    if (w > 0) walk.put(u, w / 100.0);
                    double pt = get(cu, "minecraft:play_time"); if (pt <= 0) pt = get(cu, "minecraft:play_one_minute");
                    if (pt > 0) vplay.put(u, pt / 20.0);
                }
                sum(mined, u, s.getAsJsonObject("minecraft:mined"));
                sum(crafted, u, s.getAsJsonObject("minecraft:crafted"));
            }
        }
        // play time: PixelProfiler when it has data (its unit is matched against vanilla), otherwise vanilla
        Board play = cat("playtime", "activity", "Play Time", "Total time spent online on this server.", "seconds");
        if (!ppPlaytimeRaw.isEmpty()) {
            playtimeFactor = matchUnit(ppPlaytimeRaw, vplay.rows);
            for (Map.Entry<String, Double> e : ppPlaytimeRaw.entrySet()) play.put(e.getKey(), Math.round(e.getValue() * playtimeFactor));
        } else for (Map.Entry<String, double[]> e : vplay.rows.entrySet()) play.put(e.getKey(), Math.round(e.getValue()[0]));
    }

    /** Picks the unit of PixelProfiler's total_played by comparing it with vanilla play time. */
    double matchUnit(Map<String, Double> pp, Map<String, double[]> vanillaSeconds) {
        double[] factors = {0.001, 1, 0.05, 60};  // ms, s, ticks, minutes
        List<Double> ratios = new ArrayList<>();
        for (Map.Entry<String, Double> e : pp.entrySet()) { double[] v = vanillaSeconds.get(e.getKey()); if (v != null && v[0] > 600 && e.getValue() > 0) ratios.add(v[0] / e.getValue()); }
        if (ratios.size() < 3) { notes.add("Play time unit assumed milliseconds."); return 0.001; }
        Collections.sort(ratios); double med = ratios.get(ratios.size() / 2), best = 0.001, gap = Double.MAX_VALUE;
        for (double f : factors) { double g = Math.abs(Math.log(med / f)); if (g < gap) { gap = g; best = f; } }
        log.info("Play time: PixelProfiler unit x" + best + " (median ratio " + String.format(Locale.ROOT, "%.4f", med) + " from " + ratios.size() + " players)");
        return best;
    }

    static double get(JsonObject o, String k) { JsonElement e = o.get(k); return e == null || !e.isJsonPrimitive() ? 0 : e.getAsDouble(); }
    static void put(Board b, String u, JsonObject o, String k, double mult) { double v = get(o, k) * mult; if (v > 0) b.put(u, Math.round(v)); }
    static void sum(Board b, String u, JsonObject o) { sum(b, u, o, false); }
    static void sum(Board b, String u, JsonObject o, boolean skip) {
        if (o == null || skip) return; double t = 0;
        for (Map.Entry<String, JsonElement> e : o.entrySet()) if (e.getValue().isJsonPrimitive()) t += e.getValue().getAsDouble();
        if (t > 0) b.put(u, t);
    }

    // ---------------------------------------------------------------- Battle Pass
    void battlePass() throws Exception {
        try (Connection c = sqlite(plugin("AnotherLevelBattlePass", "database.sqlite"))) {
            if (c == null || !hasTable(c, "battlepass")) { sources.put("battlepass", "missing"); return; }
            Board lv = cat("bp_level", "battlepass", "Battle Pass Level", "Highest Battle Pass level, then the most EXP inside that level.", "level", "desc", "XP", false);
            int[] unknown = {0};
            query(c, "SELECT Nome, Livello, Esperienza FROM battlepass", r -> {
                String n = str(r, 1); if (n == null) return;
                String u = findName(n);
                if (u == null) { unknown[0]++; return; }
                double l = dbl(r, 2), x = dbl(r, 3);
                if (l > 0 || x > 0) lv.put(u, Math.max(0, l), Math.max(0, x));
            });
            if (unknown[0] > 0) log.info("Battle Pass: " + unknown[0] + " names not matched to a player");
        }
    }

    /** Name -> uuid. Battle Pass keeps only 16 characters, and Bedrock names may have a "." or "*" in front. */
    String findName(String n) {
        String k = n.toLowerCase(Locale.ROOT).trim();
        String u = byLowerName.get(k); if (u != null) return u;
        for (String pre : new String[]{".", "*", "_"}) { u = byLowerName.get(pre + k); if (u != null) return u; if (k.startsWith(pre)) { u = byLowerName.get(k.substring(1)); if (u != null) return u; } }
        if (k.length() >= 15) { // cut name: use it only if exactly one player's name starts with it
            String hit = null;
            for (Map.Entry<String, String> e : byLowerName.entrySet()) if (e.getKey().startsWith(k) || e.getKey().replaceFirst("^[.*_]", "").startsWith(k)) { if (hit != null && !hit.equals(e.getValue())) return null; hit = e.getValue(); }
            return hit;
        }
        return null;
    }

    // ---------------------------------------------------------------- MorphDungeon
    static final String[][] MD_METRICS = {
            {"total_runs", "Dungeon Runs", "Dungeon runs started.", "count"},
            {"extractions", "Extractions", "Runs escaped alive with the loot.", "count"},
            {"failed_runs", "Failed Runs", "Runs lost.", "count"},
            {"elite_kills", "Elite Kills", "Elite mobs killed in dungeons.", "count"},
            {"mob_kills", "Dungeon Mob Kills", "Mobs killed in dungeons.", "count"},
            {"artifacts_found", "Artifacts Found", "Artifacts found in dungeons.", "count"},
            {"artifacts_banked", "Artifacts Banked", "Artifacts brought back safely.", "count"},
            {"loot_value", "Loot Value", "Value of all loot brought out.", "count"},
            {"best_extraction_value", "Best Extraction", "Most valuable single escape.", "count"},
            {"chests_opened", "Dungeon Chests", "Chests opened in dungeons.", "count"},
            {"items_extracted", "Items Extracted", "Items carried out of dungeons.", "count"},
            {"objectives_completed", "Objectives Done", "Dungeon objectives completed.", "count"},
            {"highest_tier", "Highest Tier", "Highest dungeon tier reached.", "count"},
            {"pve_deaths", "Dungeon Deaths", "Deaths inside dungeons.", "count"},
            {"playtime_s", "Dungeon Time", "Time spent inside dungeons.", "seconds"},
    };

    void morphDungeon() throws Exception {
        try (Connection c = sqlite(plugin("MorphDungeon", "morphdungeon.db"))) {
            if (c == null) { sources.put("morphdungeon", "missing"); return; }
            if (hasTable(c, "profiles")) {
                Board lv = cat("dungeon_level", "dungeons", "Dungeon Level", "Dungeon profile level, then the most XP.", "level", "desc", "XP", false);
                Board best = cat("dungeon_best_streak", "dungeons", "Best Run Streak", "Most successful runs in a row.", "count");
                query(c, "SELECT uuid, name, level, xp, best_streak FROM profiles", r -> {
                    String u = id(str(r, 1)); name(u, str(r, 2));
                    double l = dbl(r, 3), x = dbl(r, 4), b = dbl(r, 5);
                    if (l > 0 || x > 0) lv.put(u, l, x);
                    if (b > 0) best.put(u, b);
                });
            }
            if (hasTable(c, "stats")) {
                List<String> periods = new ArrayList<>();
                query(c, "SELECT DISTINCT period FROM stats", r -> periods.add(str(r, 1)));
                String period = null;
                for (String want : new String[]{"all", "alltime", "all_time", "lifetime", "total", "global"}) for (String p : periods) if (p != null && p.equalsIgnoreCase(want)) period = p;
                if (period == null) { notes.add("Dungeon stats: no all-time period found (" + periods + ")."); return; }
                Map<String, String[]> want = new HashMap<>(); for (String[] m : MD_METRICS) want.put(m[0], m);
                try (PreparedStatement ps = c.prepareStatement("SELECT uuid, metric, value FROM stats WHERE period=?")) {
                    ps.setString(1, period);
                    try (ResultSet r = ps.executeQuery()) {
                        while (r.next()) {
                            String[] m = want.get(r.getString(2)); double v = num(r.getObject(3));
                            if (m == null || !(v > 0)) continue;
                            cat("dungeon_" + m[0], "dungeons", m[1], m[2], m[3]).put(id(r.getString(1)), v);
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- ChatGames
    void chatGames() throws Exception {
        try (Connection c = sqlite(plugin("ChatGames-Premium", "chatgames-data.db"))) {
            if (c == null) { sources.put("chatgames", "missing"); return; }
            if (hasTable(c, "chatgames")) {
                Set<String> cols = columns(c, "chatgames");
                Board pts = cat("chat_points", "chatgames", "Chat Game Points", "Points from answering chat games first.", "count");
                Board fast = cols.contains("fastest") ? cat("chat_fastest", "chatgames", "Fastest Answer", "Quickest correct chat game answer. Lower is better.", "secs", "asc", null, false) : null;
                query(c, "SELECT UUID, POINTS" + (fast != null ? ", fastest" : "") + " FROM chatgames", r -> {
                    String u = id(str(r, 1)); double p = dbl(r, 2); if (p > 0) pts.put(u, p);
                    if (fast != null) { double f = dbl(r, 3); if (f > 0 && f < 3600) fast.put(u, f); }
                });
            }
            if (hasTable(c, "chatgames_stats")) {
                String[][] st = {{"wins", "Chat Game Wins", "Chat games won."}, {"wins.reaction", "Reaction Wins", "Reaction games won."},
                        {"wins.guess_the_number", "Number Guess Wins", "Guess-the-number games won."}, {"challenges_completed", "Chat Challenges", "Chat game challenges completed."},
                        {"streak.daily.longest", "Best Daily Streak", "Most days in a row with a chat game win."}};
                Map<String, String[]> want = new HashMap<>(); for (String[] s : st) want.put(s[0], s);
                query(c, "SELECT UUID, stat, stat_value FROM chatgames_stats", r -> {
                    String[] s = want.get(str(r, 2)); double v = dbl(r, 3);
                    if (s == null || !(v > 0)) return;
                    cat("chat_" + s[0].replace('.', '_'), "chatgames", s[1], s[2], s[0].contains("streak") ? "days" : "count").put(id(str(r, 1)), v);
                });
            }
            if (hasTable(c, "chatgames_fastest_times")) {
                query(c, "SELECT UUID, game_name, fastest_time FROM chatgames_fastest_times WHERE fastest_time > 0", r -> {
                    String g = str(r, 2); double v = dbl(r, 3);
                    if (g == null || !(v > 0) || v > 3600) return;
                    String key = g.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                    cat("chat_fast_" + key, "chatgames", "Fastest: " + pretty(g), "Quickest correct answer in " + pretty(g) + ". Lower is better.", "secs", "asc", null, false).min(id(str(r, 1)), v);
                });
            }
        }
    }

    static String pretty(String s) {
        String[] w = s.replace('_', ' ').replace('-', ' ').trim().split("\\s+"); StringBuilder b = new StringBuilder();
        for (String x : w) { if (x.isEmpty()) continue; if (b.length() > 0) b.append(' '); b.append(Character.toUpperCase(x.charAt(0))).append(x.substring(1).toLowerCase(Locale.ROOT)); }
        return b.toString();
    }

    // ---------------------------------------------------------------- MorphicGames (minigames)
    static final Map<String, String> GAME_NAMES = Map.ofEntries(
            Map.entry("hitw", "Hole in the Wall"), Map.entry("blockparty", "Block Party"), Map.entry("tntrun", "TNT Run"), Map.entry("tnttag", "TNT Tag"),
            Map.entry("bedwars", "BedWars"), Map.entry("bridgewars", "Bridge Wars"), Map.entry("duel", "Duels"), Map.entry("showdown", "Showdown"),
            Map.entry("splegg", "Splegg"), Map.entry("honeycomb", "Honeycomb"), Map.entry("cannon", "Cannon"), Map.entry("circuit", "Circuit"),
            Map.entry("jousting", "Jousting"), Map.entry("lavaknocker", "Lava Knocker"));

    void morphicGames() throws Exception {
        Path f = plugin("MorphicGames", "stats.yml");
        if (!Files.isRegularFile(f)) { sources.put("morphicgames", "missing"); return; }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f.toFile());
        ConfigurationSection players = y.getConfigurationSection("players"); if (players == null) return;
        Board totalWins = cat("mg_total_wins", "minigames", "Minigame Wins (all)", "Wins in every minigame added together.", "count");
        Board totalPlayed = cat("mg_total_played", "minigames", "Minigames Played", "Minigame matches played, all games.", "count");
        for (String u : players.getKeys(false)) {
            ConfigurationSection p = players.getConfigurationSection(u); if (p == null) continue;
            String uid = id(u); name(uid, p.getString("name"));
            ConfigurationSection boardsSec = p.getConfigurationSection("boards"); if (boardsSec == null) continue;
            for (String g : boardsSec.getKeys(false)) {
                ConfigurationSection b = boardsSec.getConfigurationSection(g); if (b == null) continue;
                String gn = GAME_NAMES.getOrDefault(g.toLowerCase(Locale.ROOT), pretty(g)), key = g.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                double wins = num(b.get("wins")), played = num(b.get("played")), points = num(b.get("points")), best = num(b.get("best"));
                if (wins > 0) { cat("mg_" + key + "_wins", "minigames", gn + " Wins", gn + " matches won.", "count").put(uid, wins); totalWins.add(uid, wins); }
                if (played > 0) { cat("mg_" + key + "_played", "minigames", gn + " Played", gn + " matches played.", "count").put(uid, played); totalPlayed.add(uid, played); }
                if (points > 0) cat("mg_" + key + "_points", "minigames", gn + " Points", "Points earned in " + gn + ".", "count").put(uid, points);
                if (best > 0) cat("mg_" + key + "_best", "minigames", gn + " Best Streak", "Most " + gn + " wins in a row.", "count").put(uid, best);
                if (played >= 10 && wins >= 0) cat("mg_" + key + "_winrate", "minigames", gn + " Win Rate", "Share of " + gn + " matches won. Needs at least 10 matches.", "percent", "desc", "wins", false).put(uid, Math.round(wins / played * 1000) / 10.0, Math.max(0, wins));
            }
        }
    }

    // ---------------------------------------------------------------- KOTH
    void koth() throws Exception {
        Path f = plugin("Koth", "stats.yml");
        if (!Files.isRegularFile(f)) { sources.put("koth", "missing"); return; }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f.toFile());
        ConfigurationSection m = y.getConfigurationSection("matches"); if (m == null) return;
        Board wins = cat("koth_wins", "koth", "KOTH Wins", "KOTH events finished in 1st place.", "count");
        Board played = cat("koth_played", "koth", "KOTH Played", "KOTH events taken part in.", "count");
        Board score = cat("koth_score", "koth", "KOTH Score", "Score from all KOTH events together.", "count");
        Board money = cat("koth_money", "koth", "KOTH Money", "Money won in KOTH events.", "money");
        Board kills = cat("koth_kills", "koth", "KOTH Player Kills", "Players killed during KOTH events.", "count");
        Board deaths = cat("koth_deaths", "koth", "KOTH Deaths", "Deaths during KOTH events.", "count");
        Board top3 = cat("koth_top3", "koth", "KOTH Top 3", "KOTH events finished in the top 3.", "count");
        for (String mid : m.getKeys(false)) {
            ConfigurationSection ps = m.getConfigurationSection(mid + ".players"); if (ps == null) continue;
            for (String u : ps.getKeys(false)) {
                ConfigurationSection p = ps.getConfigurationSection(u); if (p == null) continue;
                String uid = id(u); name(uid, p.getString("name"));
                played.add(uid, 1);
                double place = num(p.get("place"));
                if (place == 1) wins.add(uid, 1);
                if (place >= 1 && place <= 3) top3.add(uid, 1);
                double s = num(p.get("score")); if (s > 0) score.add(uid, s);
                double mo = num(p.get("money")); if (mo > 0) money.add(uid, mo);
                double k = num(p.get("player-kills")); if (k > 0) kills.add(uid, k);
                double d = num(p.get("deaths")); if (d > 0) deaths.add(uid, d);
            }
        }
    }

    // ---------------------------------------------------------------- bosses + Mythic dungeons (counted by BossTracker from plugin 1.1)
    void tracked() throws Exception {
        if (trackedFile == null || !Files.isRegularFile(trackedFile)) { sources.put("tracked", "missing"); return; }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(trackedFile.toFile());
        ConfigurationSection nm = y.getConfigurationSection("names");
        if (nm != null) for (String u : nm.getKeys(false)) name(u, nm.getString(u));
        String since = y.getString("since", "");
        Board total = cat("boss_total", "bosses", "Boss Kills (all)", "Bosses defeated, every boss together. Counted since " + since + ".", "count");
        ConfigurationSection bs = y.getConfigurationSection("boss");
        if (bs != null) for (String b : bs.getKeys(false)) {
            String label = bs.getString(b + ".name", pretty(b)), key = b.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
            ConfigurationSection k = bs.getConfigurationSection(b + ".kills"), f = bs.getConfigurationSection(b + ".best");
            if (k != null) for (String u : k.getKeys(false)) { double v = k.getDouble(u); if (v > 0) { cat("boss_" + key, "bosses", label + " Kills", "Times this player helped defeat " + label + ". Counted since " + since + ".", "count").put(id(u), v); total.add(id(u), v); } }
            if (f != null) for (String u : f.getKeys(false)) { double v = f.getDouble(u); if (v > 0) cat("boss_" + key + "_fast", "bosses", "Fastest " + label, "Quickest " + label + " fight, from first hit to defeat. Lower is better.", "clock", "asc", null, false).put(id(u), v / 1000.0); }
        }
        ConfigurationSection cs = y.getConfigurationSection("count"); // ores, crops, enchants, forge (from plugin 1.2)
        if (cs != null) for (String k : cs.getKeys(false)) {
            ConfigurationSection ps = cs.getConfigurationSection(k + ".players"); if (ps == null) continue;
            Board b = cat("trk_" + k.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_"), cs.getString(k + ".group", "skills"), cs.getString(k + ".label", pretty(k)), cs.getString(k + ".desc", "") + " Counted since " + since + ".", "count");
            for (String u : ps.getKeys(false)) { double v = ps.getDouble(u); if (v > 0) b.put(id(u), v); }
        }
        ConfigurationSection ds = y.getConfigurationSection("dungeon");
        if (ds != null) for (String d : ds.getKeys(false)) {
            String label = ds.getString(d + ".name", pretty(d)), key = d.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
            ConfigurationSection c = ds.getConfigurationSection(d + ".clears"), bb = ds.getConfigurationSection(d + ".bosses");
            if (c != null) for (String u : c.getKeys(false)) { double v = c.getDouble(u); if (v > 0) cat("dng_" + key + "_clears", "bosses", label + " Clears", label + " dungeon finished. Counted since " + since + ".", "count").put(id(u), v); }
            if (bb != null) for (String u : bb.getKeys(false)) { double v = bb.getDouble(u); if (v > 0) cat("dng_" + key + "_bosses", "bosses", label + " Bosses", "Big bosses defeated inside " + label + ". Counted since " + since + ".", "count").put(id(u), v); }
        }
    }

    // ---------------------------------------------------------------- Forging999 (blacksmith): plugins/Forging999/data.yml  <uuid>.forge_level
    void forging999() throws Exception {
        Path f = plugin("Forging999", "data.yml");
        if (!Files.isRegularFile(f)) { sources.put("forging999", "missing"); return; }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f.toFile());
        Board lv = cat("blacksmith_level", "skills", "Blacksmith Level", "Forge level at the blacksmith (Forging999).", "level");
        for (String u : y.getKeys(false)) { if (!UUID_RE.matcher(u).matches()) continue; double l = num(y.get(u + ".forge_level")); if (l > 0) lv.put(id(u), l); }
    }

    // ---------------------------------------------------------------- CoreTeams (crews)
    void coreTeams() throws Exception {
        try (Connection c = sqlite(plugin("CoreTeams", "CoreTeamsData.db"))) {
            if (c == null) { sources.put("coreteams", "missing"); return; }
            if (hasTable(c, "coreteams_users")) query(c, "SELECT uuid, username FROM coreteams_users", r -> name(id(str(r, 1)), str(r, 2)));
            if (hasTable(c, "coreteams_teams")) {
                query(c, "SELECT id, name, data FROM coreteams_teams", r -> {
                    String tid = str(r, 1), tn = str(r, 2); if (tid == null) return;
                    teamNames.put(tid, tn == null || tn.isBlank() ? "Crew" : strip(tn));
                    String data = str(r, 3); if (data == null) return;
                    try {
                        JsonElement e = JsonParser.parseString(data);
                        if (!e.isJsonObject()) return;
                        JsonElement mem = e.getAsJsonObject().get("members");
                        Set<String> ids = new HashSet<>();
                        if (mem != null) { Matcher mt = UUID_RE.matcher(mem.toString()); while (mt.find()) ids.add(mt.group().toLowerCase(Locale.ROOT)); }
                        JsonElement own = e.getAsJsonObject().get("owner"); if (own == null) own = e.getAsJsonObject().get("leader");
                        if (own != null) { Matcher mt = UUID_RE.matcher(own.toString()); while (mt.find()) ids.add(mt.group().toLowerCase(Locale.ROOT)); }
                        for (String u : ids) playerTeam.put(u, tid);
                        if (!ids.isEmpty()) teamSize.put(tid, ids.size());
                    } catch (Exception ignored) { }
                });
            }
            if (hasTable(c, "coreteams_progress")) {
                Board pres = cat("crew_prestige", "crews", "Crew Prestige", "Crew prestige level, then season points.", "level", "desc", "points", true);
                Board sp = cat("crew_season_points", "crews", "Crew Season Points", "Crew points earned this crew season.", "count", "desc", null, true);
                Board lp = cat("crew_lifetime_points", "crews", "Crew Lifetime Points", "All crew points ever earned.", "count", "desc", null, true);
                Board bank = cat("crew_bank", "crews", "Crew Bank", "Money in the crew bank.", "money", "desc", null, true);
                query(c, "SELECT team_id, prestige_level, season_points, lifetime_points, bank_balance FROM coreteams_progress", r -> {
                    String t = str(r, 1); if (t == null || !teamNames.containsKey(t)) return;
                    double p = dbl(r, 2), s = dbl(r, 3), l = dbl(r, 4), b = dbl(r, 5);
                    pres.put(t, Math.max(0, p), Math.max(0, s)); if (s > 0) sp.put(t, s); if (l > 0) lp.put(t, l); if (b > 0) bank.put(t, b);
                });
            }
        }
    }

    // ---------------------------------------------------------------- ExcellentJobs
    void jobs() throws Exception {
        try (Connection c = sqlite(plugin("ExcellentJobs", "data.db"))) {
            if (c == null) { sources.put("excellentjobs", "missing"); return; }
            if (hasTable(c, "excellentjobsjob_data")) {
                Board total = cat("jobs_total_level", "jobs", "Total Job Levels", "Levels of all jobs added up.", "level");
                query(c, "SELECT playerId, jobId, level, xp FROM excellentjobsjob_data", r -> {
                    String u = id(str(r, 1)), j = str(r, 2); double l = dbl(r, 3), x = dbl(r, 4);
                    if (u == null || j == null || !(l > 0 || x > 0)) return;
                    String key = j.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                    cat("job_" + key, "jobs", pretty(j) + " Level", pretty(j) + " job level, then the most XP.", "level", "desc", "XP", false).put(u, Math.max(0, l), Math.max(0, x));
                    if (l > 0) total.add(u, l);
                });
            }
            if (hasTable(c, "excellentjobsjob_stats")) {
                Board inc = cat("jobs_income", "jobs", "Job Income", "Money earned from all jobs.", "money");
                query(c, "SELECT player_id, SUM(income) FROM excellentjobsjob_stats GROUP BY player_id", r -> { double v = dbl(r, 2); if (v > 0) inc.put(id(str(r, 1)), v); });
            }
        }
    }

    // ---------------------------------------------------------------- PyroFishingPro
    void pyroFishing() throws Exception {
        Path dir = plugin("PyroFishingPro", "PlayerData");
        if (!Files.isDirectory(dir)) { sources.put("pyrofishing", "missing"); return; }
        String[][] st = {{"TotalFishCaught", "Fish Caught", "Custom fish caught."}, {"MythicalFishCaught", "Mythical Fish", "Mythical fish caught."},
                {"PlatinumFishCaught", "Platinum Fish", "Platinum fish caught."}, {"DiamondFishCaught", "Diamond Fish", "Diamond fish caught."},
                {"GoldFishCaught", "Gold Fish", "Gold fish caught."}, {"MoneyMade", "Fishing Money", "Money made from fishing."},
                {"DeliveriesMade", "Fish Deliveries", "Fish deliveries finished."}, {"TournamentsWon", "Fishing Tournaments Won", "Fishing tournaments won."},
                {"LongestFish", "Longest Fish", "Longest fish ever caught."}, {"CrabsKilled", "Crabs Killed", "Crabs killed while fishing."},
                {"AugmentsCrafted", "Augments Crafted", "Fishing augments crafted."}};
        Board lv = cat("fishing_level", "fishing", "Fishing Level", "Fishing skill level, then the most XP.", "level", "desc", "XP", false);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.yml")) {
            for (Path f : ds) {
                String u = f.getFileName().toString().replace(".yml", "").toLowerCase(Locale.ROOT);
                if (!UUID_RE.matcher(u).matches()) continue;
                YamlConfiguration y = new YamlConfiguration();
                try { y.load(f.toFile()); } catch (Exception e) { continue; }
                double l = num(y.get("Skills.SkillTree.Main.Level")), x = num(y.get("Skills.SkillTree.Main.Experience"));
                if (l > 0 || x > 0) lv.put(u, Math.max(0, l), Math.max(0, x));
                for (String[] s : st) {
                    double v = num(y.get("Stats." + s[0]));
                    if (v > 0) cat("fishing_" + s[0].toLowerCase(Locale.ROOT), "fishing", s[1], s[2], s[0].equals("MoneyMade") ? "money" : s[0].equals("LongestFish") ? "length" : "count").put(u, v);
                }
            }
        }
    }

    // ---------------------------------------------------------------- output
    static String strip(String s) {
        if (s == null) return null;
        String t = s.replaceAll("(?i)[§&][0-9a-fk-orx]", "").replaceAll("(?i)<[^>]{1,40}>", "").replaceAll("[\\uE000-\\uF8FF]", "").replaceAll("\\p{Cntrl}", "").trim();
        return t;
    }

    /** Builds the website parts. index = players + categories; one part per group with the ranked rows. */
    Map<String, byte[]> build() {
        Map<UUID, List<Object[]>> ranks = Collections.emptyMap();
        Map<UUID, Set<String>> owned = Collections.emptyMap();
        try { ranks = live.ranks(); } catch (Throwable e) { sources.put("luckperms", "error"); log.warning("[ranks] " + e); }
        try { owned = live.owned(); } catch (Throwable e) { sources.put("owned", "error"); log.warning("[owned] " + e); }

        // every player that appears anywhere gets an index number
        Map<String, Integer> idx = new LinkedHashMap<>();
        List<String> order = new ArrayList<>();
        for (Board b : boards.values()) if (!b.team) for (String u : b.rows.keySet()) if (!idx.containsKey(u) && names.containsKey(u)) { idx.put(u, order.size()); order.add(u); }
        for (UUID u : owned.keySet()) { String s = u.toString(); if (!idx.containsKey(s) && names.containsKey(s)) { idx.put(s, order.size()); order.add(s); } }
        for (String s : playerTeam.keySet()) if (!idx.containsKey(s) && names.containsKey(s)) { idx.put(s, order.size()); order.add(s); } // every clan member
        Map<String, Integer> tIdx = new LinkedHashMap<>(); List<String> tOrder = new ArrayList<>(teamNames.keySet());
        for (int i = 0; i < tOrder.size(); i++) tIdx.put(tOrder.get(i), i);

        Map<String, byte[]> parts = new LinkedHashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (String[] g : GROUPS) {
            JsonObject out = new JsonObject(), cs = new JsonObject();
            for (Board b : boards.values()) {
                if (!b.group.equals(g[0])) continue;
                List<Map.Entry<String, double[]>> rows = new ArrayList<>();
                for (Map.Entry<String, double[]> e : b.rows.entrySet()) if ((b.team ? tIdx : idx).containsKey(e.getKey())) rows.add(e);
                boolean asc = "asc".equals(b.sort);
                rows.sort((a, c) -> {
                    int k = Double.compare(a.getValue()[0], c.getValue()[0]); if (k != 0) return asc ? k : -k;
                    double sa = a.getValue()[1], sc = c.getValue()[1];
                    if (!Double.isNaN(sa) || !Double.isNaN(sc)) { k = Double.compare(Double.isNaN(sc) ? -1 : sc, Double.isNaN(sa) ? -1 : sa); if (k != 0) return k; }
                    String na = b.team ? teamNames.get(a.getKey()) : names.get(a.getKey()), nc = b.team ? teamNames.get(c.getKey()) : names.get(c.getKey());
                    return String.valueOf(na).compareToIgnoreCase(String.valueOf(nc));
                });
                JsonArray arr = new JsonArray();
                for (Map.Entry<String, double[]> e : rows) {
                    JsonArray r = new JsonArray();
                    r.add((b.team ? tIdx : idx).get(e.getKey()));
                    r.add(round(e.getValue()[0]));
                    if (!Double.isNaN(e.getValue()[1])) r.add(round(e.getValue()[1]));
                    arr.add(r);
                }
                counts.put(b.id, arr.size());
                if (arr.size() > 0) cs.add(b.id, arr);
            }
            out.add("c", cs);
            parts.put("g-" + g[0], gzip(out.toString()));
        }

        JsonObject ix = new JsonObject();
        ix.addProperty("v", 1);
        ix.addProperty("season", season);
        ix.addProperty("generatedAt", System.currentTimeMillis());
        JsonArray gs = new JsonArray();
        for (String[] g : GROUPS) { JsonArray a = new JsonArray(); a.add(g[0]); a.add(g[1]); gs.add(a); }
        ix.add("groups", gs);
        JsonArray cats = new JsonArray();
        for (Board b : boards.values()) {
            if (b.group.isEmpty()) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", b.id); o.addProperty("g", b.group); o.addProperty("l", b.label); o.addProperty("d", b.desc); o.addProperty("u", b.unit);
            if (!"desc".equals(b.sort)) o.addProperty("s", b.sort);
            if (b.sub != null) o.addProperty("sub", b.sub);
            if (b.team) o.addProperty("t", 1);
            o.addProperty("n", counts.getOrDefault(b.id, 0));
            cats.add(o);
        }
        ix.add("cats", cats);
        JsonArray ps = new JsonArray();
        for (String u : order) {
            JsonArray p = new JsonArray();
            p.add(u); p.add(names.get(u));
            List<Object[]> rk = ranks.get(UUID.fromString(u));
            p.add(rk == null || rk.isEmpty() ? null : String.valueOf(rk.get(0)[1]));
            String t = playerTeam.get(u); p.add(t == null || !tIdx.containsKey(t) ? null : tIdx.get(t));
            ps.add(p);
        }
        ix.add("players", ps);
        JsonArray ts = new JsonArray();
        for (String t : tOrder) { JsonArray a = new JsonArray(); a.add(teamNames.get(t)); a.add(teamSize.getOrDefault(t, 0)); ts.add(a); }
        ix.add("teams", ts);
        JsonObject src = new JsonObject(); for (Map.Entry<String, String> e : sources.entrySet()) src.addProperty(e.getKey(), e.getValue()); ix.add("sources", src);
        JsonArray ns = new JsonArray(); for (String n : notes) ns.add(n); ix.add("notes", ns);
        parts.put("index", gzip(ix.toString()));

        // ranks + owned items, by player index
        JsonObject extra = new JsonObject(), rk = new JsonObject(), ow = new JsonObject();
        for (Map.Entry<UUID, List<Object[]>> e : ranks.entrySet()) {
            Integer i = idx.get(e.getKey().toString()); if (i == null) continue;
            JsonArray a = new JsonArray();
            for (Object[] g : e.getValue()) { JsonArray x = new JsonArray(); x.add(String.valueOf(g[1])); x.add(((Number) g[3]).longValue()); a.add(x); }
            rk.add(String.valueOf(i), a);
        }
        for (Map.Entry<UUID, Set<String>> e : owned.entrySet()) {
            Integer i = idx.get(e.getKey().toString()); if (i == null || e.getValue().isEmpty()) continue;
            JsonArray a = new JsonArray(); for (String s : new TreeSet<>(e.getValue())) a.add(s); ow.add(String.valueOf(i), a);
        }
        extra.add("ranks", rk); extra.add("owned", ow);
        parts.put("extra", gzip(extra.toString()));
        log.info("Built " + order.size() + " players, " + tOrder.size() + " crews, " + counts.values().stream().filter(n -> n > 0).count() + " leaderboards with data");
        return parts;
    }

    static double round(double v) { return Math.abs(v) >= 1000 ? Math.round(v) : Math.round(v * 100) / 100.0; }

    static byte[] gzip(String s) {
        try (ByteArrayOutputStream bo = new ByteArrayOutputStream(); GZIPOutputStream gz = new GZIPOutputStream(bo)) {
            gz.write(s.getBytes(StandardCharsets.UTF_8)); gz.finish(); return bo.toByteArray();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
