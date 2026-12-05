package com.bms.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.matcher.NodeMatcher;
import net.luckperms.api.node.types.InheritanceNode;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * BMSStats: every few minutes, reads public leaderboard values from other plugins (read-only) and
 * sends them to the BMS website, where each season is stored separately and kept after the server
 * is switched off.
 */
public final class BMSStats extends JavaPlugin {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Map<String, String> sentHash = new HashMap<>();
    private BukkitTask task;
    private String lastResult = "not run yet";
    private BossTracker tracker;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getCommand("bmsstats").setExecutor(this);
        if (getConfig().getBoolean("track-bosses")) /* default comes from the jar config.yml (true), so older configs need no edit */ { tracker = new BossTracker(this, season()); tracker.register(); }
        schedule();
    }

    @Override
    public void onDisable() { if (task != null) task.cancel(); if (tracker != null) { tracker.flush(); } }

    private void schedule() {
        if (task != null) task.cancel();
        if (!getConfig().getBoolean("enabled", true)) { getLogger().info("Disabled in config."); return; }
        if (secret().isBlank() || secret().startsWith("REPLACE")) { getLogger().warning("Set 'secret' in config.yml, then /bmsstats reload."); return; }
        long every = Math.max(1, getConfig().getLong("interval-minutes", 5)) * 60L * 20L;
        task = Bukkit.getScheduler().runTaskTimerAsynchronously(this, this::runOnce, 20L * 60L, every); // first run 1 minute after start
        getLogger().info("Sending season " + season() + " stats every " + getConfig().getLong("interval-minutes", 5) + " min to " + siteUrl());
    }

    private String season() { return getConfig().getString("season", "s5").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }
    private String siteUrl() { return getConfig().getString("site-url", "").replaceAll("/+$", ""); }
    private String secret() { return getConfig().getString("secret", ""); }

    // ---------------------------------------------------------------- one run
    private void runOnce() {
        if (!running.compareAndSet(false, true)) return;
        long t0 = System.currentTimeMillis();
        try {
            Path root = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
            Exporter ex = new Exporter(root, season(), getLogger(), getConfig().getStringList("public-currencies"), new LiveImpl(), tracker == null ? null : tracker.file().toPath());
            Map<String, byte[]> parts = ex.run();
            int sent = 0;
            for (Map.Entry<String, byte[]> e : parts.entrySet()) {
                String h = sha(e.getValue());
                if (!e.getKey().equals("index") && h.equals(sentHash.get(e.getKey()))) continue; // unchanged
                put("/api/game/ingest/" + season() + "/" + e.getKey(), e.getValue(), "application/gzip");
                sentHash.put(e.getKey(), h); sent++;
            }
            int skins = sendSkins(root, ex);
            lastResult = "OK " + new Date() + " - " + sent + " parts, " + skins + " skins, " + (System.currentTimeMillis() - t0) + " ms";
        } catch (Throwable e) {
            lastResult = "FAILED " + new Date() + " - " + e;
            getLogger().warning("Stats run failed: " + e);
        } finally { running.set(false); }
    }

    private void put(String path, byte[] body, String type) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(siteUrl() + path)).timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + secret()).header("Content-Type", type)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) throw new IOException(path + " -> HTTP " + r.statusCode() + " " + r.body());
    }

    private String getJson(String path) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(siteUrl() + path)).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + secret()).GET().build();
        HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) throw new IOException(path + " -> HTTP " + r.statusCode());
        return r.body();
    }

    // ---------------------------------------------------------------- skins (PixelProfiler's saved 64x64 skins)
    private int sendSkins(Path root, Exporter ex) throws Exception {
        Path dir = root.resolve("plugins").resolve("PixelProfiler").resolve("export").resolve("skins_full");
        if (!Files.isDirectory(dir)) return 0;
        Path state = getDataFolder().toPath().resolve("skins-sent-" + season() + ".txt");
        Map<String, String> sent = new HashMap<>();
        if (Files.isRegularFile(state)) for (String l : Files.readAllLines(state)) { int i = l.indexOf(':'); if (i > 0) sent.put(l.substring(0, i), l.substring(i + 1)); }
        int limit = Math.max(1, getConfig().getInt("skins-per-run", 400)), n = 0;
        List<String[]> batch = new ArrayList<>();
        for (String u : ex.names.keySet()) {
            if (n >= limit) break;
            Path f = dir.resolve(u + ".png");
            if (!Files.isRegularFile(f) || Files.size(f) > 64 * 1024) continue;
            byte[] png = Files.readAllBytes(f);
            String h = sha(png);
            if (h.equals(sent.get(u))) continue;
            batch.add(new String[]{u, Base64.getEncoder().encodeToString(png), h});
            if (batch.size() == 25) { n += flushSkins(batch, sent); }
        }
        if (!batch.isEmpty()) n += flushSkins(batch, sent);
        if (n > 0) {
            StringBuilder b = new StringBuilder(); for (Map.Entry<String, String> e : sent.entrySet()) b.append(e.getKey()).append(':').append(e.getValue()).append('\n');
            Files.createDirectories(state.getParent()); Files.writeString(state, b.toString());
        }
        return n;
    }

    private int flushSkins(List<String[]> batch, Map<String, String> sent) throws Exception {
        JsonObject o = new JsonObject(); JsonArray a = new JsonArray();
        for (String[] s : batch) { JsonArray x = new JsonArray(); x.add(s[0]); x.add(s[1]); a.add(x); }
        o.add("skins", a);
        put("/api/game/ingest/" + season() + "/skins", o.toString().getBytes(StandardCharsets.UTF_8), "application/json");
        for (String[] s : batch) sent.put(s[0], s[2]);
        int n = batch.size(); batch.clear(); return n;
    }

    static String sha(byte[] b) {
        try { byte[] d = MessageDigest.getInstance("SHA-256").digest(b); StringBuilder s = new StringBuilder(); for (int i = 0; i < 12; i++) s.append(String.format("%02x", d[i])); return s.toString(); }
        catch (Exception e) { return String.valueOf(Arrays.hashCode(b)); }
    }

    // ---------------------------------------------------------------- live server data
    private final class LiveImpl implements Exporter.Live {
        private Object economy() {
            try {
                Class<?> c = Class.forName("net.milkbowl.vault.economy.Economy");
                RegisteredServiceProvider<?> r = Bukkit.getServicesManager().getRegistration(c);
                return r == null ? null : r;
            } catch (Throwable e) { return null; }
        }

        @Override public String economyProvider() {
            Object r = economy();
            return r == null ? null : ((RegisteredServiceProvider<?>) r).getPlugin().getName();
        }

        @Override public Map<UUID, Double> onlineBalances() {
            Object r = economy(); if (r == null) return Map.of();
            try {
                return Bukkit.getScheduler().callSyncMethod(BMSStats.this, () -> {
                    Object eco = ((RegisteredServiceProvider<?>) r).getProvider();
                    java.lang.reflect.Method m = eco.getClass().getMethod("getBalance", OfflinePlayer.class);
                    Map<UUID, Double> out = new HashMap<>();
                    for (Player p : Bukkit.getOnlinePlayers()) { try { out.put(p.getUniqueId(), ((Number) m.invoke(eco, p)).doubleValue()); } catch (Throwable ignored) { } }
                    return out;
                }).get(20, TimeUnit.SECONDS);
            } catch (Throwable e) { return Map.of(); }
        }

        private LuckPerms lp() {
            if (Bukkit.getPluginManager().getPlugin("LuckPerms") == null) return null;
            try { return LuckPermsProvider.get(); } catch (Throwable e) { return null; }
        }

        @Override public Map<UUID, List<Object[]>> ranks() {
            LuckPerms lp = lp(); if (lp == null) return Map.of();
            Map<UUID, Collection<InheritanceNode>> all = lp.getUserManager().searchAll(NodeMatcher.type(NodeType.INHERITANCE)).join();
            Map<UUID, List<Object[]>> out = new HashMap<>();
            long now = System.currentTimeMillis() / 1000;
            for (Map.Entry<UUID, Collection<InheritanceNode>> e : all.entrySet()) {
                List<Object[]> gs = new ArrayList<>();
                for (InheritanceNode n : e.getValue()) {
                    if (!n.getValue() || n.hasExpired() || !n.getContexts().isEmpty()) continue;
                    String g = n.getGroupName(); if ("default".equalsIgnoreCase(g)) continue;
                    Group grp = lp.getGroupManager().getGroup(g);
                    String disp = grp == null ? null : Exporter.strip(grp.getDisplayName());
                    if (disp == null || disp.isBlank()) disp = Exporter.pretty(g);
                    int w = grp == null ? 0 : grp.getWeight().orElse(0);
                    long exp = n.getExpiry() == null ? 0 : n.getExpiry().getEpochSecond();
                    if (exp != 0 && exp < now) continue;
                    gs.add(new Object[]{g, disp, w, exp});
                }
                if (gs.isEmpty()) continue;
                gs.sort((a, b) -> Integer.compare((Integer) b[2], (Integer) a[2]));
                out.put(e.getKey(), gs);
            }
            return out;
        }

        @Override public Map<UUID, Set<String>> owned() throws RuntimeException {
            if (!getConfig().getBoolean("owned-items", true)) return Map.of();
            LuckPerms lp = lp(); if (lp == null) return Map.of();
            Map<String, String> nodeToProduct = new HashMap<>();
            try {
                JsonObject o = JsonParser.parseString(getJson("/api/game/owned-map")).getAsJsonObject().getAsJsonObject("nodes");
                for (Map.Entry<String, JsonElement> e : o.entrySet()) nodeToProduct.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue().getAsString());
            } catch (Exception e) { throw new RuntimeException("owned-map: " + e.getMessage()); }
            Set<String> prefixes = new TreeSet<>();
            for (String n : nodeToProduct.keySet()) { int i = n.indexOf('.'); prefixes.add(i > 0 ? n.substring(0, i + 1) : n); }
            Map<UUID, Set<String>> out = new HashMap<>();
            for (String pre : prefixes) {
                Map<UUID, Collection<Node>> hits = lp.getUserManager().searchAll(NodeMatcher.keyStartsWith(pre)).join();
                for (Map.Entry<UUID, Collection<Node>> e : hits.entrySet())
                    for (Node n : e.getValue()) {
                        if (!n.getValue() || n.hasExpired()) continue;
                        String pid = nodeToProduct.get(n.getKey().toLowerCase(Locale.ROOT));
                        if (pid != null) out.computeIfAbsent(e.getKey(), k -> new TreeSet<>()).add(pid);
                    }
            }
            return out;
        }
    }

    // ---------------------------------------------------------------- command
    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        String a = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (a) {
            case "reload" -> { reloadConfig(); sentHash.clear(); schedule(); s.sendMessage("§aBMSStats reloaded."); }
            case "now" -> { s.sendMessage("§eSending stats now..."); Bukkit.getScheduler().runTaskAsynchronously(this, () -> { runOnce(); s.sendMessage("§7" + lastResult); }); }
            default -> s.sendMessage("§bBMSStats §7season §f" + season() + "§7: " + lastResult);
        }
        return true;
    }
}
