package me.usainsrht.basicparkour.core.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import me.usainsrht.basicparkour.api.BasicParkourAPI;
import me.usainsrht.basicparkour.api.course.ParkourCourse;
import me.usainsrht.basicparkour.api.storage.LeaderboardEntry;
import me.usainsrht.basicparkour.api.storage.ParkourRepository;
import me.usainsrht.basicparkour.api.storage.PlayerRecord;
import me.usainsrht.basicparkour.core.BasicParkourPlugin;
import me.usainsrht.connect.api.UpexerConnectAPI;
import me.usainsrht.connect.api.data.DataException;
import me.usainsrht.connect.api.data.DataQuery;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;

/**
 * Reports BasicParkour data to the website through UpexerConnect.
 *
 * <p>This is the only class that touches {@code me.usainsrht.connect.api}; it must only be
 * loaded when UpexerConnect is enabled. Providers run on a website worker thread, so they only
 * use the repository and the course registry (never Bukkit world/entity APIs).
 * Timestamps ({@code recordedAt}) are epoch milliseconds.</p>
 */
public final class UpexerConnectHook {

    private static final long TIMEOUT_SECONDS = 4;

    private UpexerConnectHook() {}

    public static void register(BasicParkourPlugin plugin) {
        UpexerConnectAPI api = UpexerConnectAPI.get();
        String owner = plugin.getName();
        try {
            api.registerData(owner, "parkour.courses",
                    "Parkour courses: [{id, name (plain text), world, checkpoints}]",
                    List.of(), 300, q -> courses());

            api.registerData(owner, "parkour.leaderboard",
                    "Course leaderboard {course, entries:[{rank, uuid, name, timeMs, blocks}]}",
                    List.of("course", "limit"), 30, q -> leaderboard(plugin, q));

            api.registerData(owner, "parkour.personal_best",
                    "A player's best record on a course (record object or null); recordedAt is epoch ms",
                    List.of("player", "course"), 30, q -> personalBest(plugin, q));

            api.registerData(owner, "parkour.records",
                    "All of a player's records: [{uuid, name, course, timeMs, blocks, recordedAt (epoch ms)}]",
                    List.of("player"), 30, q -> records(plugin, q));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().log(Level.WARNING,
                    "[BasicParkour] Could not register UpexerConnect data ids: " + e.getMessage(), e);
            api.unregisterAllData(owner);
            return;
        }
        plugin.getLogger().info("[BasicParkour] Registered website data with UpexerConnect.");
    }

    public static void unregister(BasicParkourPlugin plugin) {
        UpexerConnectAPI.get().unregisterAllData(plugin.getName());
    }

    // ── Providers ───────────────────────────────────────────────────────────

    private static JsonElement courses() {
        JsonArray out = new JsonArray();
        BasicParkourAPI.get().getCourseRegistry().getCourses().stream()
                .sorted(Comparator.comparing(ParkourCourse::getId))
                .forEach(c -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("id", c.getId());
                    o.addProperty("name", PlainTextComponentSerializer.plainText().serialize(c.getDisplayName()));
                    o.addProperty("world", c.getWorldName());
                    o.addProperty("checkpoints", c.getCheckpoints().size());
                    out.add(o);
                });
        return out;
    }

    private static JsonElement leaderboard(BasicParkourPlugin plugin, DataQuery q) throws Exception {
        String requested = q.require("course");
        int limit = q.integer("limit", 10, 1, 100);
        ParkourCourse course = BasicParkourAPI.get().getCourseRegistry().getCourse(requested)
                .orElseThrow(() -> DataException.notFound("Unknown course: " + requested));

        List<LeaderboardEntry> entries = await(plugin.getRepository().getLeaderboard(course.getId(), limit));
        JsonArray arr = new JsonArray();
        for (LeaderboardEntry e : entries) {
            if (arr.size() >= limit) break;
            JsonObject o = new JsonObject();
            o.addProperty("rank", e.rank());
            o.addProperty("uuid", e.playerUuid().toString());
            o.addProperty("name", e.playerName());
            o.addProperty("timeMs", e.timeMs());
            o.addProperty("blocks", e.blocks());
            arr.add(o);
        }
        JsonObject out = new JsonObject();
        out.addProperty("course", course.getId());
        out.add("entries", arr);
        return out;
    }

    private static JsonElement personalBest(BasicParkourPlugin plugin, DataQuery q) throws Exception {
        UUID player = resolvePlayer(q.require("player"));
        String requested = q.require("course");
        ParkourCourse course = BasicParkourAPI.get().getCourseRegistry().getCourse(requested)
                .orElseThrow(() -> DataException.notFound("Unknown course: " + requested));
        return await(plugin.getRepository().getPersonalBest(player, course.getId()))
                .<JsonElement>map(UpexerConnectHook::record)
                .orElse(JsonNull.INSTANCE);
    }

    private static JsonElement records(BasicParkourPlugin plugin, DataQuery q) throws Exception {
        UUID player = resolvePlayer(q.require("player"));
        JsonArray arr = new JsonArray();
        for (PlayerRecord r : await(plugin.getRepository().getAllRecords(player))) {
            arr.add(record(r));
        }
        return arr;
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static JsonObject record(PlayerRecord r) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", r.playerUuid().toString());
        o.addProperty("name", r.playerName());
        o.addProperty("course", r.courseId());
        o.addProperty("timeMs", r.timeMs());
        o.addProperty("blocks", r.blocks());
        o.addProperty("recordedAt", r.recordedAt());
        return o;
    }

    /** UUID (dashed or not) or the name of a player that has joined before. */
    private static UUID resolvePlayer(String raw) throws DataException {
        String s = raw.trim();
        String compact = s.replace("-", "");
        if (compact.length() == 32 && compact.matches("[0-9a-fA-F]{32}")) {
            return UUID.fromString(compact.replaceFirst(
                    "(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{12})",
                    "$1-$2-$3-$4-$5"));
        }
        OfflinePlayer p = Bukkit.getOfflinePlayerIfCached(s);
        if (p == null) throw DataException.notFound("Unknown player: " + s);
        return p.getUniqueId();
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        try {
            return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw DataException.unavailable("Parkour storage did not answer in time");
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            throw c instanceof Exception ex ? ex : e;
        }
    }
}
