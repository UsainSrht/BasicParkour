package me.usainsrht.basicparkour.core.miniplaceholders;

import io.github.miniplaceholders.api.Expansion;
import me.usainsrht.basicparkour.api.BasicParkourAPI;
import me.usainsrht.basicparkour.core.BasicParkourPlugin;
import me.usainsrht.basicparkour.core.placeholder.PlaceholderService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * MiniPlaceholders expansion for BasicParkour (namespace {@code basicparkour}). See PLACEHOLDERS.md for the
 * full list. Arguments are separated by {@code :}, e.g. {@code <basicparkour_top_player:spiral:1>}.
 * {@code <course>} is a course id, or a generator template id / leaderboard id for endless runs.
 *
 * <p><b>Global</b> (no player needed): {@code course_count}, {@code active_sessions},
 * {@code course_display:<course>}, {@code course_checkpoints:<course>}, {@code course_players:<course>},
 * {@code total:<course>}, and the leaderboard entries {@code top_<field>:<course>[:<rank>]} with field =
 * player | display | uuid | time | time_raw | blocks | score. {@code top_display} inserts the full
 * player-display component, so heads and prefixes show up; the others are plain text.</p>
 *
 * <p><b>Audience</b> (the viewing player): {@code in_session}, {@code current_course},
 * {@code current_course_display}, {@code current_time}, {@code current_time_raw}, {@code current_checkpoint},
 * {@code current_checkpoint_total}, {@code current_blocks}, {@code current_score}, {@code current_progress},
 * {@code current_pb[_raw|_blocks]}, {@code current_position}, {@code pb[_raw|_blocks][:<course>]},
 * {@code position[:<course>]}, {@code is_ghost_enabled}. Without a course, {@code pb} and {@code position}
 * use the course the player is running.</p>
 *
 * <p>Also {@code player_display:<uuid>}, used by leaderboard holograms.</p>
 */
public final class BasicParkourMiniPlaceholdersExpansion {

    private static final String[] TOP_FIELDS = {"player", "uuid", "time", "time_raw", "blocks", "score"};

    private final BasicParkourPlugin plugin;
    private final PlaceholderService svc;
    private Expansion expansion;

    public BasicParkourMiniPlaceholdersExpansion(@NotNull BasicParkourPlugin plugin) {
        this.plugin = plugin;
        this.svc = plugin.getPlaceholderService();
    }

    private static @NotNull Tag text(@NotNull String s) {
        return Tag.selfClosingInserting(Component.text(s));
    }

    private static @Nullable String arg(@NotNull ArgumentQueue q) {
        return q.hasNext() ? q.pop().value() : null;
    }

    private static int rank(@NotNull ArgumentQueue q) {
        if (!q.hasNext()) return 1;
        try {
            return Math.max(1, Integer.parseInt(q.pop().value()));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    public void register() {
        Expansion.Builder builder = Expansion.builder("basicparkour")
                .author("UsainSrht")
                .version(plugin.getPluginMeta().getVersion());

        // ── Global ────────────────────────────────────────────────────────

        builder.globalPlaceholder("course_count", (q, ctx) ->
                text(String.valueOf(BasicParkourAPI.get().getCourseRegistry().getCourses().size())));
        builder.globalPlaceholder("active_sessions", (q, ctx) ->
                text(String.valueOf(plugin.getSessionManager().getActiveSessions().size())));

        builder.globalPlaceholder("course_display", (q, ctx) -> {
            String course = arg(q);
            return Tag.selfClosingInserting(course == null ? Component.text(PlaceholderService.NONE) : svc.courseDisplay(course));
        });
        builder.globalPlaceholder("course_checkpoints", (q, ctx) -> {
            String course = arg(q);
            return text(course == null ? "0" : String.valueOf(svc.courseCheckpoints(course)));
        });
        builder.globalPlaceholder("course_players", (q, ctx) -> {
            String course = arg(q);
            return text(course == null ? "0" : String.valueOf(svc.coursePlayers(course)));
        });
        builder.globalPlaceholder("total", (q, ctx) -> {
            String course = arg(q);
            return text(course == null ? PlaceholderService.NONE : svc.total(course));
        });

        // <basicparkour_top_<field>:<course>[:<rank>]>
        for (String field : TOP_FIELDS) {
            builder.globalPlaceholder("top_" + field, (q, ctx) -> {
                String course = arg(q);
                if (course == null) return text(PlaceholderService.NONE);
                String v = svc.top(field, course, rank(q));
                return text(v != null ? v : PlaceholderService.NONE);
            });
        }
        // <basicparkour_top_display:<course>[:<rank>]>  (full component: prefix, heads...)
        builder.globalPlaceholder("top_display", (q, ctx) -> {
            String course = arg(q);
            if (course == null) return text(PlaceholderService.NONE);
            return Tag.selfClosingInserting(svc.topDisplay(course, rank(q)));
        });

        // <basicparkour_player_display:<uuid>>  (leaderboard holograms: the resolved player-display component,
        // player heads included, inserted without a MiniMessage text round trip)
        builder.globalPlaceholder("player_display", (q, ctx) -> {
            String raw = arg(q);
            if (raw != null) {
                try {
                    Component c = plugin.getPlayerNameResolver().tagComponent(UUID.fromString(raw));
                    if (c != null) return Tag.selfClosingInserting(c);
                } catch (IllegalArgumentException ignored) {
                    // not a UUID
                }
            }
            return text("?");
        });

        // ── Audience: current session ─────────────────────────────────────

        builder.audiencePlaceholder(Player.class, "in_session", (player, q, ctx) ->
                text(String.valueOf(plugin.getSessionManager().getSession(player).isPresent())));
        builder.audiencePlaceholder(Player.class, "current_course_display", (player, q, ctx) ->
                Tag.selfClosingInserting(svc.currentCourseDisplay(player)));
        for (String key : new String[] {"course", "time", "time_raw", "checkpoint", "checkpoint_total",
                "blocks", "score", "progress"}) {
            builder.audiencePlaceholder(Player.class, "current_" + key, (player, q, ctx) -> {
                String v = svc.current(player, key);
                return text(v != null ? v : PlaceholderService.NONE);
            });
        }

        // ── Audience: personal best & position ────────────────────────────

        for (String[] pair : new String[][] {{"pb", "time"}, {"pb_raw", "time_raw"}, {"pb_blocks", "blocks"}}) {
            String name = pair[0];
            String field = pair[1];
            builder.audiencePlaceholder(Player.class, name, (player, q, ctx) -> {
                String course = arg(q);
                if (course == null) course = svc.currentCourseId(player);
                return text(pbValue(field, player, course));
            });
            builder.audiencePlaceholder(Player.class, "current_" + name, (player, q, ctx) ->
                    text(pbValue(field, player, svc.currentCourseId(player))));
        }
        builder.audiencePlaceholder(Player.class, "position", (player, q, ctx) -> {
            String course = arg(q);
            if (course == null) course = svc.currentCourseId(player);
            return text(course == null ? PlaceholderService.UNRANKED : svc.position(player.getUniqueId(), course));
        });
        builder.audiencePlaceholder(Player.class, "current_position", (player, q, ctx) -> {
            String course = svc.currentCourseId(player);
            return text(course == null ? PlaceholderService.UNRANKED : svc.position(player.getUniqueId(), course));
        });

        // <basicparkour_is_ghost_enabled>
        builder.audiencePlaceholder(Player.class, "is_ghost_enabled", (player, q, ctx) ->
                text(String.valueOf(plugin.getGhostRecorder().isPlayerGhostEnabled(player.getUniqueId()))));

        this.expansion = builder.build();
        this.expansion.register();
    }

    private @NotNull String pbValue(@NotNull String field, @NotNull Player player, @Nullable String course) {
        if (course == null) return field.equals("time") ? PlaceholderService.NONE : "0";
        String v = svc.pb(field, player.getUniqueId(), course);
        return v != null ? v : PlaceholderService.NONE;
    }

    public void unregister() {
        if (expansion != null) {
            expansion.unregister();
            expansion = null;
        }
    }
}
