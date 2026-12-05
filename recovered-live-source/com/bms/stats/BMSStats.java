/*
 * Decompiled with CFR 0.152.
 */
package com.bms.stats;

import com.bms.stats.BossTracker;
import com.bms.stats.Exporter;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import l.M.x.__v3_;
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
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class BMSStats
extends JavaPlugin {
    private final HttpClient http;
    private final AtomicBoolean running;
    private final Map<String, String> sentHash;
    private BukkitTask task;
    private String lastResult;
    private BossTracker tracker;

    public BMSStats() {
        __v3_.v();
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8L)).build();
        this.running = new AtomicBoolean(false);
        this.sentHash = new HashMap<String, String>();
        this.lastResult = "not run yet";
    }

    public void onEnable() {
        this.saveDefaultConfig();
        this.getCommand("bmsstats").setExecutor((CommandExecutor)this);
        if (this.getConfig().getBoolean("track-bosses")) {
            this.tracker = new BossTracker(this, this.season());
            this.tracker.register();
        }
        this.schedule();
    }

    public void onDisable() {
        if (this.task != null) {
            this.task.cancel();
        }
        if (this.tracker != null) {
            this.tracker.flush();
        }
    }

    private void schedule() {
        if (this.task != null) {
            this.task.cancel();
        }
        if (!this.getConfig().getBoolean("enabled", true)) {
            this.getLogger().info("Disabled in config.");
            return;
        }
        if (this.secret().isBlank() || this.secret().startsWith("REPLACE")) {
            this.getLogger().warning("Set 'secret' in config.yml, then /bmsstats reload.");
            return;
        }
        long every = Math.max(1L, this.getConfig().getLong("interval-minutes", 5L)) * 60L * 20L;
        this.task = Bukkit.getScheduler().runTaskTimerAsynchronously((Plugin)this, this::runOnce, 1200L, every);
        this.getLogger().info("Sending season " + this.season() + " stats every " + this.getConfig().getLong("interval-minutes", 5L) + " min to " + this.siteUrl());
    }

    private String season() {
        return this.getConfig().getString("season", "s5").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private String siteUrl() {
        return this.getConfig().getString("site-url", "").replaceAll("/+$", "");
    }

    private String secret() {
        return this.getConfig().getString("secret", "");
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private void runOnce() {
        if (!this.running.compareAndSet(false, true)) {
            return;
        }
        long t0 = System.currentTimeMillis();
        try {
            Path root = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
            Exporter ex = new Exporter(root, this.season(), this.getLogger(), this.getConfig().getStringList("public-currencies"), new LiveImpl(), this.tracker == null ? null : this.tracker.file().toPath());
            Map<String, byte[]> parts = ex.run();
            int sent = 0;
            for (Map.Entry<String, byte[]> e : parts.entrySet()) {
                String h = BMSStats.sha(e.getValue());
                if (!e.getKey().equals("index") && h.equals(this.sentHash.get(e.getKey()))) continue;
                this.put("/api/game/ingest/" + this.season() + "/" + e.getKey(), e.getValue(), "application/gzip");
                this.sentHash.put(e.getKey(), h);
                ++sent;
            }
            int skins = this.sendSkins(root, ex);
            this.lastResult = "OK " + String.valueOf(new Date()) + " - " + sent + " parts, " + skins + " skins, " + (System.currentTimeMillis() - t0) + " ms";
        }
        catch (Throwable e) {
            this.lastResult = "FAILED " + String.valueOf(new Date()) + " - " + String.valueOf(e);
            this.getLogger().warning("Stats run failed: " + String.valueOf(e));
        }
        finally {
            this.running.set(false);
        }
    }

    private void put(String path, byte[] body, String type) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(this.siteUrl() + path)).timeout(Duration.ofSeconds(30L)).header("Authorization", "Bearer " + this.secret()).header("Content-Type", type).PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        HttpResponse<String> r = this.http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) {
            throw new IOException(path + " -> HTTP " + r.statusCode() + " " + r.body());
        }
    }

    private String getJson(String path) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(this.siteUrl() + path)).timeout(Duration.ofSeconds(20L)).header("Authorization", "Bearer " + this.secret()).GET().build();
        HttpResponse<String> r = this.http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 != 2) {
            throw new IOException(path + " -> HTTP " + r.statusCode());
        }
        return r.body();
    }

    private int sendSkins(Path root, Exporter ex) throws Exception {
        Path dir = root.resolve("plugins").resolve("PixelProfiler").resolve("export").resolve("skins_full");
        if (!Files.isDirectory(dir, new LinkOption[0])) {
            return 0;
        }
        Path state = this.getDataFolder().toPath().resolve("skins-sent-" + this.season() + ".txt");
        HashMap<String, String> sent = new HashMap<String, String>();
        if (Files.isRegularFile(state, new LinkOption[0])) {
            for (String l : Files.readAllLines(state)) {
                int i = l.indexOf(58);
                if (i <= 0) continue;
                sent.put(l.substring(0, i), l.substring(i + 1));
            }
        }
        int limit = Math.max(1, this.getConfig().getInt("skins-per-run", 400));
        int n = 0;
        ArrayList<String[]> batch = new ArrayList<String[]>();
        for (String u : ex.names.keySet()) {
            byte[] png;
            String h;
            if (n >= limit) break;
            Path f = dir.resolve(u + ".png");
            if (!Files.isRegularFile(f, new LinkOption[0]) || Files.size(f) > 65536L || (h = BMSStats.sha(png = Files.readAllBytes(f))).equals(sent.get(u))) continue;
            batch.add(new String[]{u, Base64.getEncoder().encodeToString(png), h});
            if (batch.size() != 25) continue;
            n += this.flushSkins(batch, sent);
        }
        if (!batch.isEmpty()) {
            n += this.flushSkins(batch, sent);
        }
        if (n > 0) {
            StringBuilder b = new StringBuilder();
            for (Map.Entry e : sent.entrySet()) {
                b.append((String)e.getKey()).append(':').append((String)e.getValue()).append('\n');
            }
            Files.createDirectories(state.getParent(), new FileAttribute[0]);
            Files.writeString(state, (CharSequence)b.toString(), new OpenOption[0]);
        }
        return n;
    }

    private int flushSkins(List<String[]> batch, Map<String, String> sent) throws Exception {
        JsonObject o = new JsonObject();
        JsonArray a = new JsonArray();
        for (String[] s : batch) {
            JsonArray x = new JsonArray();
            x.add(s[0]);
            x.add(s[1]);
            a.add((JsonElement)x);
        }
        o.add("skins", (JsonElement)a);
        this.put("/api/game/ingest/" + this.season() + "/skins", o.toString().getBytes(StandardCharsets.UTF_8), "application/json");
        for (String[] s : batch) {
            sent.put(s[0], s[2]);
        }
        int n = batch.size();
        batch.clear();
        return n;
    }

    static String sha(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(b);
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 12; ++i) {
                s.append(String.format("%02x", d[i]));
            }
            return s.toString();
        }
        catch (Exception e) {
            return String.valueOf(Arrays.hashCode(b));
        }
    }

    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        String a;
        switch (a = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT)) {
            case "reload": {
                this.reloadConfig();
                this.sentHash.clear();
                this.schedule();
                s.sendMessage("\u00a7aBMSStats reloaded.");
                break;
            }
            case "now": {
                s.sendMessage("\u00a7eSending stats now...");
                Bukkit.getScheduler().runTaskAsynchronously((Plugin)this, () -> {
                    this.runOnce();
                    s.sendMessage("\u00a77" + this.lastResult);
                });
                break;
            }
            default: {
                s.sendMessage("\u00a7bBMSStats \u00a77season \u00a7f" + this.season() + "\u00a77: " + this.lastResult);
            }
        }
        return true;
    }

    private final class LiveImpl
    implements Exporter.Live {
        private LiveImpl() {
        }

        private Object economy() {
            try {
                Class<?> c = Class.forName("net.milkbowl.vault.economy.Economy");
                RegisteredServiceProvider r = Bukkit.getServicesManager().getRegistration(c);
                return r == null ? null : r;
            }
            catch (Throwable e) {
                return null;
            }
        }

        @Override
        public String economyProvider() {
            Object r = this.economy();
            return r == null ? null : ((RegisteredServiceProvider)r).getPlugin().getName();
        }

        @Override
        public Map<UUID, Double> onlineBalances() {
            Object r = this.economy();
            if (r == null) {
                return Map.of();
            }
            try {
                return (Map)Bukkit.getScheduler().callSyncMethod((Plugin)BMSStats.this, () -> {
                    Object eco = ((RegisteredServiceProvider)r).getProvider();
                    Method m = eco.getClass().getMethod("getBalance", OfflinePlayer.class);
                    HashMap<UUID, Double> out = new HashMap<UUID, Double>();
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        try {
                            out.put(p.getUniqueId(), ((Number)m.invoke(eco, p)).doubleValue());
                        }
                        catch (Throwable throwable) {}
                    }
                    return out;
                }).get(20L, TimeUnit.SECONDS);
            }
            catch (Throwable e) {
                return Map.of();
            }
        }

        private LuckPerms lp() {
            if (Bukkit.getPluginManager().getPlugin("LuckPerms") == null) {
                return null;
            }
            try {
                return LuckPermsProvider.get();
            }
            catch (Throwable e) {
                return null;
            }
        }

        @Override
        public Map<UUID, List<Object[]>> ranks() {
            LuckPerms lp = this.lp();
            if (lp == null) {
                return Map.of();
            }
            Map all = (Map)lp.getUserManager().searchAll(NodeMatcher.type((NodeType)NodeType.INHERITANCE)).join();
            HashMap<UUID, List<Object[]>> out = new HashMap<UUID, List<Object[]>>();
            long now = System.currentTimeMillis() / 1000L;
            for (Map.Entry e : all.entrySet()) {
                ArrayList<Object[]> gs = new ArrayList<Object[]>();
                for (InheritanceNode n : (Collection)e.getValue()) {
                    long exp;
                    String disp;
                    String g;
                    if (!n.getValue() || n.hasExpired() || !n.getContexts().isEmpty() || "default".equalsIgnoreCase(g = n.getGroupName())) continue;
                    Group grp = lp.getGroupManager().getGroup(g);
                    String string = disp = grp == null ? null : Exporter.strip(grp.getDisplayName());
                    if (disp == null || disp.isBlank()) {
                        disp = Exporter.pretty(g);
                    }
                    int w = grp == null ? 0 : grp.getWeight().orElse(0);
                    long l = exp = n.getExpiry() == null ? 0L : n.getExpiry().getEpochSecond();
                    if (exp != 0L && exp < now) continue;
                    gs.add(new Object[]{g, disp, w, exp});
                }
                if (gs.isEmpty()) continue;
                gs.sort((a, b) -> Integer.compare((Integer)b[2], (Integer)a[2]));
                out.put((UUID)e.getKey(), gs);
            }
            return out;
        }

        @Override
        public Map<UUID, Set<String>> owned() throws RuntimeException {
            if (!BMSStats.this.getConfig().getBoolean("owned-items", true)) {
                return Map.of();
            }
            LuckPerms lp = this.lp();
            if (lp == null) {
                return Map.of();
            }
            HashMap<String, String> nodeToProduct = new HashMap<String, String>();
            try {
                JsonObject o = JsonParser.parseString((String)BMSStats.this.getJson("/api/game/owned-map")).getAsJsonObject().getAsJsonObject("nodes");
                for (Map.Entry e : o.entrySet()) {
                    nodeToProduct.put(((String)e.getKey()).toLowerCase(Locale.ROOT), ((JsonElement)e.getValue()).getAsString());
                }
            }
            catch (Exception e) {
                throw new RuntimeException("owned-map: " + e.getMessage());
            }
            TreeSet<String> prefixes = new TreeSet<String>();
            for (String n : nodeToProduct.keySet()) {
                int i = n.indexOf(46);
                prefixes.add(i > 0 ? n.substring(0, i + 1) : n);
            }
            HashMap<UUID, Set<String>> out = new HashMap<UUID, Set<String>>();
            for (String pre : prefixes) {
                Map hits = (Map)lp.getUserManager().searchAll(NodeMatcher.keyStartsWith((String)pre)).join();
                for (Map.Entry e : hits.entrySet()) {
                    for (Node n : (Collection)e.getValue()) {
                        String pid;
                        if (!n.getValue() || n.hasExpired() || (pid = (String)nodeToProduct.get(n.getKey().toLowerCase(Locale.ROOT))) == null) continue;
                        out.computeIfAbsent((UUID)e.getKey(), k -> new TreeSet()).add(pid);
                    }
                }
            }
            return out;
        }
    }
}

