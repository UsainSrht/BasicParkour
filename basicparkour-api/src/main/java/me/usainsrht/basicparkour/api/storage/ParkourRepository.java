package me.usainsrht.basicparkour.api.storage;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous data repository interface for persisting parkour records and leaderboards.
 *
 * <p>All methods return {@link CompletableFuture} and are safe to call from any thread.
 * The underlying I/O operations are performed off the main thread. Do not block on the
 * returned futures from the server main thread.</p>
 *
 * <p>Implementations are provided for:</p>
 * <ul>
 *   <li>{@code InMemoryRepository} — development/testing, no persistence</li>
 *   <li>{@code SQLiteRepository} — single-server deployments</li>
 *   <li>{@code MySQLRepository} — multi-server/production deployments (also supports PostgreSQL)</li>
 * </ul>
 */
public interface ParkourRepository {

    /**
     * Initialises the repository (creates tables, opens connection pools, etc.).
     * Called once during plugin startup. Blocks until initialisation is complete.
     *
     * @throws Exception if initialisation fails
     */
    void init() throws Exception;

    /**
     * Closes the repository and releases all resources.
     * Called once during plugin shutdown.
     */
    void close();

    /**
     * Saves a player's completion record.
     * If a better time already exists for this player on this course, the new time
     * is only persisted if it is faster (implementation-dependent; SQL variant uses UPSERT).
     *
     * @param record the record to save
     * @return a future that completes with {@code true} if this was a personal best
     */
    @NotNull
    CompletableFuture<Boolean> saveRecord(@NotNull PlayerRecord record);

    /**
     * Retrieves the personal best record for a player on a specific course.
     *
     * @param playerUuid the player's UUID
     * @param courseId   the course ID
     * @return a future containing the personal best, or empty if no record exists
     */
    @NotNull
    CompletableFuture<Optional<PlayerRecord>> getPersonalBest(@NotNull UUID playerUuid,
                                                               @NotNull String courseId);

    /**
     * Retrieves the top-N leaderboard entries for a specific course, ordered by
     * ascending completion time.
     *
     * @param courseId the course ID
     * @param limit    maximum number of entries to return
     * @return a future containing the ranked leaderboard list
     */
    @NotNull
    CompletableFuture<List<LeaderboardEntry>> getLeaderboard(@NotNull String courseId, int limit);

    /**
     * Retrieves all records for a given player across all courses.
     *
     * @param playerUuid the player's UUID
     * @return a future containing all records for the player
     */
    @NotNull
    CompletableFuture<List<PlayerRecord>> getAllRecords(@NotNull UUID playerUuid);

    /**
     * Deletes all records for a player (admin reset functionality).
     *
     * @param playerUuid the player's UUID
     * @return a future that completes when deletion is done
     */
    @NotNull
    CompletableFuture<Void> deleteRecords(@NotNull UUID playerUuid);

    /**
     * Deletes one player's record (and ghost, if any) on a single course (admin leaderboard management).
     *
     * @param playerUuid the player's UUID
     * @param courseId   the course / leaderboard ID
     * @return a future containing {@code true} if a record existed and was removed
     */
    @NotNull
    default CompletableFuture<Boolean> deleteRecord(@NotNull UUID playerUuid, @NotNull String courseId) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("deleteRecord not supported"));
    }

    /**
     * Deletes every record (and ghost) on a course (admin leaderboard management).
     *
     * @param courseId the course / leaderboard ID
     * @return a future containing the number of removed records
     */
    @NotNull
    default CompletableFuture<Integer> clearCourse(@NotNull String courseId) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("clearCourse not supported"));
    }

    /**
     * Unconditionally writes a record, replacing any existing one for the same player and course,
     * even if it is worse than the existing record (admin leaderboard management).
     *
     * @param record the record to write
     * @return a future that completes when written
     */
    @NotNull
    default CompletableFuture<Void> setRecord(@NotNull PlayerRecord record) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("setRecord not supported"));
    }

    /**
     * Saves or updates a serialized ghost run for a player on a course.
     *
     * @param playerUuid the player UUID
     * @param playerName the player name
     * @param courseId the course ID
     * @param timeMs the completion time in ms
     * @param framesData serialized binary frames
     * @return future completing when saved
     */
    @NotNull
    default CompletableFuture<Void> saveGhostRecord(@NotNull UUID playerUuid,
                                                    @NotNull String playerName,
                                                    @NotNull String courseId,
                                                    long timeMs,
                                                    byte @NotNull [] framesData) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * Gets the fastest ghost run data for the specified course.
     *
     * @param courseId the course ID
     * @return future containing optional byte array of serialized frames
     */
    @NotNull
    default CompletableFuture<Optional<byte[]>> getBestGhost(@NotNull String courseId) {
        return CompletableFuture.completedFuture(Optional.empty());
    }

    /**
     * Gets the personal ghost run data for a player on a course.
     *
     * @param playerUuid the player UUID
     * @param courseId the course ID
     * @return future containing optional byte array of serialized frames
     */
    @NotNull
    default CompletableFuture<Optional<byte[]>> getPlayerGhost(@NotNull UUID playerUuid, @NotNull String courseId) {
        return CompletableFuture.completedFuture(Optional.empty());
    }
}
