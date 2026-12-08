package me.usainsrht.basicparkour.core.placeholder;

import me.usainsrht.basicparkour.api.BasicParkourAPI;
import me.usainsrht.basicparkour.api.course.ParkourCourse;
import me.usainsrht.basicparkour.api.generator.GeneratedParkourCourse;
import me.usainsrht.basicparkour.api.generator.GeneratorTemplate;
import me.usainsrht.basicparkour.api.session.ParkourSession;
import me.usainsrht.basicparkour.api.storage.LeaderboardEntry;
import me.usainsrht.basicparkour.api.storage.PlayerRecord;
import me.usainsrht.basicparkour.core.BasicParkourPlugin;
import me.usainsrht.basicparkour.core.util.TimerFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Data behind every BasicParkour placeholder, shared by the PlaceholderAPI and MiniPlaceholders expansions.
 *
 * <p>Placeholders are resolved synchronously on arbitrary threads, so database data is served from short-lived
 * caches that are refreshed asynchronously. Until the first load finishes a lookup returns {@link #LOADING}.
 * Leaderboards are cached whole (top {@link #BOARD_SIZE}), which also gives a player's position.</p>
 *
 * <p>Wherever a course id is accepted, a generator template id works too (it is mapped to the template's
 * leaderboard id). Endless/generated runs use that leaderboard id as their course id.</p>
 */
public final class PlaceholderService {

    /** Returned while a value is still being loaded from the database. */
    public static final String LOADING = "...";
    /** Returned for a missing text value (no such rank, no record, unknown course). */
    public static final String NONE = "None";
    /** Returned for a missing position. */
    public static final String UNRANKED = "-";

    /** How many leaderboard entries are cached per course (also the deepest rank/position that resolves). */
    public static final int BOARD_SIZE = 1000;
    private static final long TTL_MS = 10_000L;
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final BasicParkourPlugin plugin;

    private record Board(List<LeaderboardEntry> entries, long loadedAt) {}
    private record Pb(Optional<PlayerRecord> record, long loadedAt) {}

    private final Map<String, Board> boards = new ConcurrentHashMap<>();
    private final Set<String> boardsLoading = ConcurrentHashMap.newKeySet();
    private final Map<String, Pb> pbs = new ConcurrentHashMap<>();
    private final Set<String> pbsLoading = ConcurrentHashMap.newKeySet();

    public PlaceholderService(@NotNull BasicParkourPlugin plugin) {
        this.plugin = plugin;
    }

    // ── Course ids ──────────────────────────────────────────────────────────

    /** Maps a generator template id to its leaderboard id; any other id is returned unchanged. */
    public @NotNull String normalize(@NotNull String id) {
        if (plugin.getGeneratorManager() != null) {
            for (GeneratorTemplate t : plugin.getGeneratorManager().getTemplates()) {
                if (t.id().equalsIgnoreCase(id)) return t.leaderboardCourseId();
            }
        }
        return id;
    }

    /** Whether {@code id} is a course, a template, or a template's leaderboard id. */
    public boolean isKnownCourse(@NotNull String id) {
        if (BasicParkourAPI.get().getCourseRegistry().getCourse(id).isPresent()) return true;
        if (plugin.getGeneratorManager() != null) {
            for (GeneratorTemplate t : plugin.getGeneratorManager().getTemplates()) {
                if (t.id().equalsIgnoreCase(id) || t.leaderboardCourseId().equalsIgnoreCase(id)) return true;
            }
        }
        return false;
    }

    /** The leaderboard id of the course the player is currently running, or null when not in a session. */
    public @Nullable String currentCourseId(@NotNull Player player) {
        return plugin.getSessionManager().getSession(player).map(this::leaderboardId).orElse(null);
    }

    private @NotNull String leaderboardId(@NotNull ParkourSession session) {
        ParkourCourse course = session.getCourse();
        return course instanceof GeneratedParkourCourse g ? g.getTemplate().leaderboardCourseId() : course.getId();
    }

    // ── Course info ─────────────────────────────────────────────────────────

    public @NotNull Component courseDisplay(@NotNull String courseId) {
        Optional<ParkourCourse> course = BasicParkourAPI.get().getCourseRegistry().getCourse(courseId);
        if (course.isPresent()) return course.get().getDisplayName();
        if (plugin.getGeneratorManager() != null) {
            for (GeneratorTemplate t : plugin.getGeneratorManager().getTemplates()) {
                if (t.id().equalsIgnoreCase(courseId) || t.leaderboardCourseId().equalsIgnoreCase(courseId)) {
                    return MINI.deserialize(t.displayName());
                }
            }
        }
        return Component.text(NONE);
    }

    public int courseCheckpoints(@NotNull String courseId) {
        return BasicParkourAPI.get().getCourseRegistry().getCourse(courseId)
            .map(c -> c.getCheckpoints().size()).orElse(0);
    }

    /** Number of players currently running the course. */
    public int coursePlayers(@NotNull String courseId) {
        String id = normalize(courseId);
        int n = 0;
        for (ParkourSession s : plugin.getSessionManager().getActiveSessions()) {
            if (leaderboardId(s).equalsIgnoreCase(id)) n++;
        }
        return n;
    }

    // ── Leaderboard ─────────────────────────────────────────────────────────

    /** The cached leaderboard (best first) or null until the first load completes. Triggers a refresh when stale. */
    public @Nullable List<LeaderboardEntry> board(@NotNull String courseId) {
        String id = normalize(courseId);
        Board b = boards.get(id);
        if ((b == null || System.currentTimeMillis() - b.loadedAt() > TTL_MS) && boardsLoading.add(id)) {
            plugin.getRepository().getLeaderboard(id, BOARD_SIZE).whenComplete((list, ex) -> {
                boardsLoading.remove(id);
                if (ex == null && list != null) boards.put(id, new Board(list, System.currentTimeMillis()));
            });
        }
        return b == null ? null : b.entries();
    }

    /** Drops the cached leaderboard so the next lookup reloads it. */
    public void invalidate(@NotNull String courseId) {
        boards.remove(normalize(courseId));
    }

    /** The entry at {@code rank} (1-based): present, absent, or null while loading. */
    public @Nullable Optional<LeaderboardEntry> entry(@NotNull String courseId, int rank) {
        List<LeaderboardEntry> board = board(courseId);
        if (board == null) return null;
        return rank >= 1 && rank <= board.size() ? Optional.of(board.get(rank - 1)) : Optional.empty();
    }

    /**
     * One field of the entry at {@code rank}: {@code player}, {@code uuid}, {@code time}, {@code time_raw},
     * {@code blocks} (alias {@code score}). Returns null for an unknown field.
     */
    public @Nullable String top(@NotNull String field, @NotNull String courseId, int rank) {
        boolean numeric = field.equals("time_raw") || field.equals("blocks") || field.equals("score");
        if (!numeric && !field.equals("player") && !field.equals("uuid") && !field.equals("time")) return null;
        Optional<LeaderboardEntry> e = entry(courseId, rank);
        if (e == null) return LOADING;
        if (e.isEmpty()) return numeric ? "0" : NONE;
        LeaderboardEntry le = e.get();
        return switch (field) {
            case "player" -> le.playerName();
            case "uuid" -> le.playerUuid().toString();
            case "time" -> TimerFormatter.format(le.timeMs());
            case "time_raw" -> String.valueOf(le.timeMs());
            default -> String.valueOf(le.blocks());
        };
    }

    /** The entry's player-display-format name (prefix, heads...), a plain name until it is resolved. */
    public @NotNull Component topDisplay(@NotNull String courseId, int rank) {
        Optional<LeaderboardEntry> e = entry(courseId, rank);
        if (e == null) return Component.text(LOADING);
        if (e.isEmpty()) return Component.text(NONE);
        return plugin.getPlayerNameResolver().peekDisplay(e.get().playerUuid(), e.get().playerName());
    }

    /** A player's rank on the course, {@link #UNRANKED} without a record, "&gt;1000" beyond the cached range. */
    public @NotNull String position(@NotNull UUID player, @NotNull String courseId) {
        List<LeaderboardEntry> board = board(courseId);
        if (board == null) return LOADING;
        for (LeaderboardEntry e : board) {
            if (e.playerUuid().equals(player)) return String.valueOf(e.rank());
        }
        return board.size() >= BOARD_SIZE && personalBest(player, courseId).isPresent() ? ">" + BOARD_SIZE : UNRANKED;
    }

    /** Number of recorded players on the course (capped at {@link #BOARD_SIZE}, shown with a trailing +). */
    public @NotNull String total(@NotNull String courseId) {
        List<LeaderboardEntry> board = board(courseId);
        if (board == null) return LOADING;
        return board.size() >= BOARD_SIZE ? BOARD_SIZE + "+" : String.valueOf(board.size());
    }

    // ── Personal best ───────────────────────────────────────────────────────

    private @NotNull Optional<PlayerRecord> personalBest(@NotNull UUID player, @NotNull String courseId) {
        Pb p = pbs.get(player + "|" + normalize(courseId));
        return p == null ? Optional.empty() : p.record();
    }

    /** One field of a player's personal best: {@code time}, {@code time_raw}, {@code blocks}. Null if unknown field. */
    public @Nullable String pb(@NotNull String field, @NotNull UUID player, @NotNull String courseId) {
        if (!field.equals("time") && !field.equals("time_raw") && !field.equals("blocks")) return null;
        String id = normalize(courseId);
        String key = player + "|" + id;
        Pb p = pbs.get(key);
        if ((p == null || System.currentTimeMillis() - p.loadedAt() > TTL_MS) && pbsLoading.add(key)) {
            plugin.getRepository().getPersonalBest(player, id).whenComplete((rec, ex) -> {
                pbsLoading.remove(key);
                if (ex == null && rec != null) pbs.put(key, new Pb(rec, System.currentTimeMillis()));
            });
        }
        if (p == null) return LOADING;
        boolean numeric = !field.equals("time");
        if (p.record().isEmpty()) return numeric ? "0" : NONE;
        PlayerRecord r = p.record().get();
        return switch (field) {
            case "time" -> TimerFormatter.format(r.timeMs());
            case "time_raw" -> String.valueOf(r.timeMs());
            default -> String.valueOf(r.blocks());
        };
    }

    // ── Current session ─────────────────────────────────────────────────────

    /**
     * A value about the player's running session: {@code course}, {@code time}, {@code time_raw},
     * {@code checkpoint}, {@code checkpoint_total}, {@code blocks} (alias {@code score}), {@code progress}
     * (percent of checkpoints, 0 for endless runs). Null for an unknown key; sensible defaults outside a session.
     */
    public @Nullable String current(@NotNull Player player, @NotNull String key) {
        Optional<ParkourSession> opt = plugin.getSessionManager().getSession(player);
        switch (key) {
            case "course":
                return opt.map(s -> s.getCourse().getId()).orElse(NONE);
            case "time":
                return opt.map(s -> TimerFormatter.format(s.getElapsedMillis())).orElse("00:00.000");
            case "time_raw":
                return String.valueOf(opt.map(ParkourSession::getElapsedMillis).orElse(0L));
            case "checkpoint":
                return String.valueOf(opt.map(ParkourSession::getCurrentCheckpointIndex).orElse(0));
            case "checkpoint_total":
                return String.valueOf(opt.map(s -> s.getCourse().getCheckpoints().size()).orElse(0));
            case "blocks":
            case "score":
                return String.valueOf(opt.map(s -> Math.max(0, s.getCurrentCheckpointIndex())).orElse(0));
            case "progress": {
                if (opt.isEmpty() || opt.get().getCourse() instanceof GeneratedParkourCourse) return "0";
                int total = opt.get().getCourse().getCheckpoints().size();
                int idx = Math.max(0, opt.get().getCurrentCheckpointIndex());
                return String.valueOf(total <= 0 ? 0 : Math.min(100, idx * 100 / total));
            }
            default:
                return null;
        }
    }

    public @NotNull Component currentCourseDisplay(@NotNull Player player) {
        return plugin.getSessionManager().getSession(player)
            .map(s -> s.getCourse().getDisplayName())
            .orElse(Component.text(NONE));
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    /** Legacy (section sign) text for PlaceholderAPI; objects such as heads cannot be represented and are dropped. */
    public static @NotNull String legacy(@NotNull Component component) {
        return LegacyComponentSerializer.legacySection().serialize(component);
    }
}
