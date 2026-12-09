package me.usainsrht.basicparkour.core.display;

import me.usainsrht.basicparkour.api.storage.LeaderboardEntry;
import me.usainsrht.basicparkour.core.BasicParkourPlugin;
import me.usainsrht.basicparkour.core.miniplaceholders.MiniPlaceholdersHook;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turns a player (online or offline) into a display-name {@link Component} using the MiniMessage
 * format configured at {@code player-display.format} in config.yml.
 *
 * <p>The format may use MiniMessage and any MiniPlaceholders tag, e.g.
 * {@code <red><luckperms_prefix><player>} or {@code <scchatuser_displayname>}. Available built-in tags:
 * {@code <player>} (plain name) and {@code <uuid>}.</p>
 *
 * <ul>
 *   <li><b>Online players:</b> MiniPlaceholders audience + global placeholders are resolved against the player
 *       (on the player's entity thread).</li>
 *   <li><b>Offline players:</b> there is no audience, so only global placeholders resolve. Audience-only tags are
 *       removed instead of being printed raw. {@code <scchatuser_displayname>} is special-cased: the display
 *       name is fetched asynchronously from SCChat (which loads the LuckPerms user) and inserted.</li>
 * </ul>
 * Results are cached for {@code player-display.cache-seconds}.
 */
public final class PlayerNameResolver {

    private static final String SCCHAT_TAG = "scchatuser_displayname";
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final BasicParkourPlugin plugin;
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();
    private volatile String cachedFormat = "";


    private record Cached(Component component, long expiresAt) {}

    public PlayerNameResolver(@NotNull BasicParkourPlugin plugin) {
        this.plugin = plugin;
    }

    // ── Public API ─────────────────────────────────────────────────────────

    public @NotNull String getFormat() {
        String f = plugin.getConfig().getString("player-display.format", "<player>");
        return f == null || f.isBlank() ? "<player>" : f;
    }

    /** Resolves one player's display name. Never fails: falls back to the plain name. */
    public @NotNull CompletableFuture<Component> resolve(@NotNull UUID uuid, @Nullable String fallbackName) {
        final String name = fallbackName != null ? fallbackName : "Unknown";
        final String format = getFormat();

        if (!format.equals(cachedFormat)) { // config reloaded with a different format
            cache.clear();
            cachedFormat = format;
        }
        long ttlMs = (long) (plugin.getConfig().getDouble("player-display.cache-seconds", 30.0) * 1000.0);
        long now = System.currentTimeMillis();
        Cached hit = cache.get(uuid);
        if (hit != null && ttlMs > 0 && hit.expiresAt() > now) {
            return CompletableFuture.completedFuture(hit.component());
        }

        CompletableFuture<Component> result;
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline()) {
            result = resolveOnline(online, format, name);
        } else {
            result = resolveOffline(uuid, format, name);
        }

        return result
            .exceptionally(ex -> Component.text(name))
            .thenApply(resolved -> {
                // Offline players have no audience: placeholders may all be stripped / empty. Never show nothing.
                boolean fallback = isBlank(resolved);
                Component component = fallback ? Component.text(name) : resolved;
                if (ttlMs > 0 && !fallback) { // never cache a fallback, so the real name shows up on the next refresh
                    long t = System.currentTimeMillis();
                    cache.put(uuid, new Cached(component, t + ttlMs));
                    if (cache.size() > 256) cache.values().removeIf(c -> c.expiresAt() <= t); // keep it bounded
                }
                return component;
            });
    }

    /**
     * Synchronous lookup for placeholders: the cached display name, or the plain name while it is (re)resolved
     * in the background. Never blocks.
     */
    public @NotNull Component peekDisplay(@NotNull UUID uuid, @NotNull String fallbackName) {
        Cached hit = cache.get(uuid);
        if (hit == null || hit.expiresAt() <= System.currentTimeMillis()) {
            resolve(uuid, fallbackName); // refreshes the cache when it completes
        }
        return hit != null ? hit.component() : Component.text(fallbackName);
    }

    /** Resolves every distinct player of a leaderboard. The map is keyed by player UUID. */
    public @NotNull CompletableFuture<Map<UUID, Component>> resolveAll(@NotNull Collection<LeaderboardEntry> entries) {
        Map<UUID, Component> out = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> futures = new java.util.ArrayList<>();
        for (LeaderboardEntry e : entries) {
            if (out.containsKey(e.playerUuid())) continue;
            out.put(e.playerUuid(), Component.text(e.playerName())); // placeholder until resolved
            futures.add(resolve(e.playerUuid(), e.playerName())
                .thenAccept(c -> out.put(e.playerUuid(), c)));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).thenApply(v -> out);
    }

    /** Same as {@link #resolveAll} but as MiniMessage strings, for text-based hologram templates. */
    public @NotNull CompletableFuture<Map<UUID, String>> resolveAllAsMiniMessage(@NotNull Collection<LeaderboardEntry> entries) {
        Map<UUID, String> plainNames = new HashMap<>();
        for (LeaderboardEntry e : entries) plainNames.putIfAbsent(e.playerUuid(), e.playerName());
        return resolveAll(entries).thenApply(map -> {
            Map<UUID, String> strings = new HashMap<>();
            map.forEach((uuid, comp) -> {
                String plainName = plainNames.getOrDefault(uuid, "Unknown");
                String serialized;
                try {
                    // Holograms are plain text lines: hover/click/insertion events are meaningless there and
                    // can break the text-display parser, so drop them before turning the name back into MiniMessage.
                    serialized = MINI.serialize(stripInteractivity(comp));
                } catch (Throwable t) {
                    serialized = "";
                }
                if (serialized.isBlank()) {
                    serialized = MINI.escapeTags(plainName); // never leave the name empty
                }
                plugin.getDebugManager().log("PlayerDisplay", "hologram name for " + plainName + " = " + serialized);
                strings.put(uuid, serialized);
            });
            return strings;
        });
    }

    /**
     * Copy of {@code component} that survives a round trip through MiniMessage text: no hover/click/insertion
     * events, and object components (player heads, as in SCChat's {@code <player_head>}) are dropped because the
     * MiniMessage serializer cannot write them, which used to wipe the whole name. Applied recursively.
     */
    private static @NotNull Component stripInteractivity(@NotNull Component component) {
        Component stripped = component instanceof net.kyori.adventure.text.ObjectComponent obj
            ? simplifyObject(obj)
            : component;
        stripped = stripped.hoverEvent(null).clickEvent(null).insertion(null);
        List<Component> children = new java.util.ArrayList<>();
        for (Component child : stripped.children()) children.add(stripInteractivity(child));
        return stripped.children(children);
    }

    // ── Placeholder-tag mode (FancyHolograms + MiniPlaceholders) ───────────

    /** Name of the MiniPlaceholders tag ({@code <basicparkour_player_display:UUID>}) that inserts a resolved name. */
    public static final String DISPLAY_TAG = "basicparkour_player_display";

    /** Full (object-component preserving) names of the latest leaderboard render, for the placeholder tag. */
    private final Map<UUID, Component> tagComponents = new ConcurrentHashMap<>();

    /**
     * Resolves every player like {@link #resolveAll}, but returns {@code <basicparkour_player_display:UUID>} tags
     * instead of MiniMessage text. The real component (including player heads with custom texture properties,
     * which MiniMessage text cannot express) is kept and inserted by the tag when FancyHolograms resolves
     * MiniPlaceholders, so nothing is lost in a text round trip.
     */
    public @NotNull CompletableFuture<Map<UUID, String>> resolveAllAsTags(@NotNull Collection<LeaderboardEntry> entries) {
        return resolveAll(entries).thenApply(map -> {
            if (tagComponents.size() > 1024) tagComponents.clear();
            Map<UUID, String> tags = new HashMap<>();
            map.forEach((uuid, comp) -> {
                tagComponents.put(uuid, stripEvents(comp));
                tags.put(uuid, "<" + DISPLAY_TAG + ":" + uuid + ">");
            });
            return tags;
        });
    }

    /** The component behind a {@code <basicparkour_player_display:UUID>} tag, or null when unknown. */
    public @Nullable Component tagComponent(@NotNull UUID uuid) {
        return tagComponents.get(uuid);
    }

    /** Resolver for the same tag, used to measure lines locally (FancyHolograms resolves it through MiniPlaceholders). */
    public @NotNull TagResolver displayTagResolver() {
        return TagResolver.resolver(DISPLAY_TAG, (ArgumentQueue args, Context ctx) -> {
            Component c = null;
            if (args.hasNext()) {
                try {
                    c = tagComponent(UUID.fromString(args.pop().value()));
                } catch (IllegalArgumentException ignored) {
                    // not a UUID
                }
            }
            return Tag.selfClosingInserting(c != null ? c : Component.empty());
        });
    }

    /** Copy of {@code component} without hover/click/insertion events (objects are kept). Applied recursively. */
    private static @NotNull Component stripEvents(@NotNull Component component) {
        Component stripped = component.hoverEvent(null).clickEvent(null).insertion(null);
        List<Component> children = new java.util.ArrayList<>();
        for (Component child : stripped.children()) children.add(stripEvents(child));
        return stripped.children(children);
    }

    /**
     * MiniMessage can only write player heads that carry exactly one of name / id / texture
     * ({@code <head:Name>}); anything richer throws "Unclaimed component". Reduce a head to its name
     * (preferred, works for any account) or its id, keep its hat flag and style; other objects are dropped.
     */
    private static @NotNull Component simplifyObject(@NotNull net.kyori.adventure.text.ObjectComponent obj) {
        if (obj.contents() instanceof net.kyori.adventure.text.object.PlayerHeadObjectContents head) {
            var builder = net.kyori.adventure.text.object.ObjectContents.playerHead().hat(head.hat());
            if (head.name() != null) {
                builder.name(head.name());
            } else if (head.id() != null) {
                builder.id(head.id());
            } else if (head.texture() != null) {
                builder.texture(head.texture());
            } else {
                return Component.empty().style(obj.style());
            }
            return Component.object(builder.build()).style(obj.style());
        }
        return Component.empty().style(obj.style());
    }

    /** True when the component shows no visible text and no object (e.g. player head). */
    private static boolean isBlank(@Nullable Component component) {
        if (component == null) return true;
        if (component instanceof net.kyori.adventure.text.ObjectComponent) return false;
        if (!net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(component).isBlank()) return false;
        for (Component child : component.children()) {
            if (!isBlank(child)) return false;
        }
        return true;
    }

    public void clearCache() {
        cache.clear();
    }

    // ── Online ─────────────────────────────────────────────────────────────

    private @NotNull CompletableFuture<Component> resolveOnline(@NotNull Player player, @NotNull String format, @NotNull String name) {
        CompletableFuture<Component> scChat = format.contains(SCCHAT_TAG)
            ? fetchScChatDisplayName(player.getUniqueId())
            : CompletableFuture.completedFuture(null);
        CompletableFuture<Component> future = new CompletableFuture<>();
        scChat.handle((scName, err) -> scName).thenAccept(scName ->
            // MiniPlaceholders audience placeholders read live player state: do it on the entity's thread
            plugin.getScheduler().runOnEntity(player, () -> {
                try {
                    TagResolver base = TagResolver.resolver(
                        Placeholder.unparsed("player", name),
                        Placeholder.unparsed("uuid", player.getUniqueId().toString()));
                    TagResolver sc = isBlank(scName) ? TagResolver.empty()
                        : TagResolver.resolver(SCCHAT_TAG,
                            (ArgumentQueue args, Context ctx) -> Tag.selfClosingInserting(scName));
                    future.complete(MINI.deserialize(format, player,
                        base, sc, MiniPlaceholdersHook.getAudienceResolver(player)));
                } catch (Throwable t) {
                    future.complete(Component.text(name));
                }
            }));
        return future;
    }

    // ── Offline ────────────────────────────────────────────────────────────

    private @NotNull CompletableFuture<Component> resolveOffline(@NotNull UUID uuid, @NotNull String format, @NotNull String name) {
        CompletableFuture<Component> scChat = format.contains(SCCHAT_TAG)
            ? fetchScChatDisplayName(uuid)
            : CompletableFuture.completedFuture(null);

        return scChat.handle((scName, err) -> {
            try {
                TagResolver base = TagResolver.resolver(
                    Placeholder.unparsed("player", name),
                    Placeholder.unparsed("uuid", uuid.toString()));
                Component scComponent = !isBlank(scName) ? scName : Component.text(name);
                TagResolver scTag = TagResolver.resolver(SCCHAT_TAG,
                    (ArgumentQueue args, Context ctx) -> Tag.selfClosingInserting(scComponent));
                // Format is just the SCChat tag: SCChat's component already is the display name
                if (format.trim().equals("<" + SCCHAT_TAG + ">")) return scComponent;
                // No audience offline: global MiniPlaceholders only; leftover namespaced tags are stripped
                return MINI.deserialize(format, base, scTag,
                    MiniPlaceholdersHook.getGlobalResolver(), STRIP_UNKNOWN_PLACEHOLDERS);
            } catch (Throwable t) {
                plugin.getLogger().log(java.util.logging.Level.WARNING,
                    "[PlayerDisplay] offline format failed for " + name + ", using plain name", t);
                return Component.text(name);
            }
        });
    }

    /**
     * Removes placeholder-looking tags (namespace_name) nobody resolved, so an offline player never shows a raw
     * {@code <luckperms_prefix>}. Real MiniMessage tags with underscores (named colours, lang_or) are excluded.
     */
    static final TagResolver STRIP_UNKNOWN_PLACEHOLDERS = new TagResolver() {
        @Override
        public @Nullable Tag resolve(@NotNull String name, @NotNull ArgumentQueue arguments, @NotNull Context ctx) {
            if (!has(name)) return null;
            while (arguments.hasNext()) arguments.pop();
            return Tag.selfClosingInserting(Component.empty());
        }

        @Override
        public boolean has(@NotNull String name) {
            return name.indexOf('_') > 0
                && NamedTextColor.NAMES.value(name) == null
                && !name.equals("lang_or");
        }
    };

    // ── SCChat (optional soft dependency) ──────────────────────────────────

    /**
     * Asks SCChat for the player's display name (it loads the LuckPerms user asynchronously for offline players).
     * Completes with {@code null} when SCChat is missing or the call fails.
     */
    private @NotNull CompletableFuture<Component> fetchScChatDisplayName(@NotNull UUID uuid) {
        if (!SCChatHook.isAvailable()) return CompletableFuture.completedFuture(null);
        try {
            return SCChatHook.displayName(uuid);
        } catch (Throwable t) { // e.g. NoClassDefFoundError / incompatible SCChat
            plugin.getDebugManager().log("PlayerDisplay", "SCChat display name lookup failed: " + t);
            return CompletableFuture.completedFuture(null);
        }
    }
}
