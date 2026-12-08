package me.usainsrht.basicparkour.core.papi;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import me.usainsrht.basicparkour.api.BasicParkourAPI;
import me.usainsrht.basicparkour.core.BasicParkourPlugin;
import me.usainsrht.basicparkour.core.placeholder.PlaceholderService;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * PlaceholderAPI expansion for BasicParkour (identifier {@code basicparkour}). See PLACEHOLDERS.md for the
 * full list. {@code <course>} is a course id, or a generator template id / leaderboard id for endless runs.
 *
 * <p><b>General</b>: {@code course_count}, {@code active_sessions}, {@code course_display_<course>},
 * {@code course_checkpoints_<course>}, {@code course_players_<course>}</p>
 * <p><b>Leaderboard</b>: {@code top_<field>_<course>[_<rank>]} and {@code record_<field>_<course>} (rank 1),
 * field = player | display | uuid | time | time_raw | blocks | score; {@code total_<course>}</p>
 * <p><b>Player</b>: {@code pb[_raw|_blocks]_<course>}, {@code position_<course>}; with no course they use the
 * course the player is currently running</p>
 * <p><b>Session</b>: {@code in_session}, {@code current_course}, {@code current_course_display},
 * {@code current_time}, {@code current_time_raw}, {@code current_checkpoint}, {@code current_checkpoint_total},
 * {@code current_blocks}, {@code current_score}, {@code current_progress}, {@code current_pb},
 * {@code current_pb_raw}, {@code current_pb_blocks}, {@code current_position}</p>
 */
public final class BasicParkourExpansion extends PlaceholderExpansion {

    /** Longest first, so {@code time_raw} wins over {@code time}. */
    private static final String[] TOP_FIELD_ORDER = {"time_raw", "player", "display", "uuid", "blocks", "score", "time"};

    private final BasicParkourPlugin plugin;
    private final PlaceholderService svc;

    public BasicParkourExpansion(@NotNull BasicParkourPlugin plugin) {
        this.plugin = plugin;
        this.svc = plugin.getPlaceholderService();
    }

    @Override public @NotNull String getIdentifier() { return "basicparkour"; }
    @Override public @NotNull String getAuthor() { return "UsainSrht"; }
    @Override public @NotNull String getVersion() { return plugin.getPluginMeta().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public @Nullable String onRequest(@Nullable OfflinePlayer offline, @NotNull String params) {
        String p = params.toLowerCase(Locale.ROOT);
        Player player = offline != null && offline.isOnline() ? offline.getPlayer() : null;

        // ── General ──
        switch (p) {
            case "course_count":
                return String.valueOf(BasicParkourAPI.get().getCourseRegistry().getCourses().size());
            case "active_sessions":
                return String.valueOf(plugin.getSessionManager().getActiveSessions().size());
            case "in_session":
                return String.valueOf(player != null && plugin.getSessionManager().getSession(player).isPresent());
            default:
        }

        // ── Current session ──
        if (p.startsWith("current_")) {
            return current(offline, player, p.substring(8));
        }

        // ── Player values on the current course (no course given) ──
        switch (p) {
            case "pb": return pb("time", offline, currentCourse(player));
            case "pb_raw": return pb("time_raw", offline, currentCourse(player));
            case "pb_blocks": return pb("blocks", offline, currentCourse(player));
            case "position": return position(offline, currentCourse(player));
            case "total": return currentCourse(player) == null ? PlaceholderService.NONE : svc.total(currentCourse(player));
            default:
        }

        // ── Leaderboard entries ──
        for (String prefix : new String[] {"top_", "record_"}) {
            if (!p.startsWith(prefix)) continue;
            String rest = params.substring(prefix.length());
            for (String field : TOP_FIELD_ORDER) {
                if (!rest.toLowerCase(Locale.ROOT).startsWith(field + "_")) continue;
                String target = rest.substring(field.length() + 1);
                CourseRank cr = prefix.equals("record_") ? new CourseRank(target, 1) : parseCourseRank(target);
                if (field.equals("display")) {
                    return PlaceholderService.legacy(svc.topDisplay(cr.course, cr.rank));
                }
                return svc.top(field, cr.course, cr.rank);
            }
        }

        // ── Personal best (pb_blocks_ / pb_raw_ before pb_) ──
        if (p.startsWith("pb_blocks_")) return pb("blocks", offline, params.substring(10));
        if (p.startsWith("pb_raw_")) return pb("time_raw", offline, params.substring(7));
        if (p.startsWith("pb_")) return pb("time", offline, params.substring(3));

        // ── Per-course values ──
        if (p.startsWith("position_")) return position(offline, params.substring(9));
        if (p.startsWith("total_")) return svc.total(params.substring(6));
        if (p.startsWith("course_display_")) return PlaceholderService.legacy(svc.courseDisplay(params.substring(15)));
        if (p.startsWith("course_checkpoints_")) return String.valueOf(svc.courseCheckpoints(params.substring(19)));
        if (p.startsWith("course_players_")) return String.valueOf(svc.coursePlayers(params.substring(15)));

        return null;
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    private @Nullable String currentCourse(@Nullable Player player) {
        return player == null ? null : svc.currentCourseId(player);
    }

    private @NotNull String pb(@NotNull String field, @Nullable OfflinePlayer offline, @Nullable String course) {
        boolean numeric = !field.equals("time");
        if (offline == null || course == null) return numeric ? "0" : PlaceholderService.NONE;
        String v = svc.pb(field, offline.getUniqueId(), course);
        return v != null ? v : PlaceholderService.NONE;
    }

    private @NotNull String position(@Nullable OfflinePlayer offline, @Nullable String course) {
        if (offline == null || course == null) return PlaceholderService.UNRANKED;
        return svc.position(offline.getUniqueId(), course);
    }

    private @Nullable String current(@Nullable OfflinePlayer offline, @Nullable Player player, @NotNull String key) {
        switch (key) {
            case "course_display":
                return player == null ? PlaceholderService.NONE : PlaceholderService.legacy(svc.currentCourseDisplay(player));
            case "pb": return pb("time", offline, currentCourse(player));
            case "pb_raw": return pb("time_raw", offline, currentCourse(player));
            case "pb_blocks": return pb("blocks", offline, currentCourse(player));
            case "position": return position(offline, currentCourse(player));
            default:
        }
        if (player != null) return svc.current(player, key);
        return switch (key) {
            case "course" -> PlaceholderService.NONE;
            case "time" -> "00:00.000";
            case "time_raw", "checkpoint", "checkpoint_total", "blocks", "score", "progress" -> "0";
            default -> null;
        };
    }

    private record CourseRank(String course, int rank) {}

    /**
     * Splits {@code <course>[_<rank>]}. A whole string that is a known course wins, so a course called
     * {@code level_2} still works without a rank; otherwise a trailing number is the rank.
     */
    private @NotNull CourseRank parseCourseRank(@NotNull String rest) {
        if (svc.isKnownCourse(rest)) return new CourseRank(rest, 1);
        int i = rest.lastIndexOf('_');
        if (i > 0) {
            try {
                int rank = Integer.parseInt(rest.substring(i + 1));
                if (rank >= 1) return new CourseRank(rest.substring(0, i), rank);
            } catch (NumberFormatException ignored) {
                // no rank given
            }
        }
        return new CourseRank(rest, 1);
    }
}
