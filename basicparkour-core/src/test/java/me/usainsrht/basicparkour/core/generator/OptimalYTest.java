package me.usainsrht.basicparkour.core.generator;

import me.usainsrht.basicparkour.api.course.DieMode;
import me.usainsrht.basicparkour.api.generator.BlockAppearAnimation;
import me.usainsrht.basicparkour.api.generator.BlockMode;
import me.usainsrht.basicparkour.api.generator.EntryMode;
import me.usainsrht.basicparkour.api.generator.GeneratorDifficulty;
import me.usainsrht.basicparkour.api.generator.GeneratorTemplate;
import me.usainsrht.basicparkour.api.generator.GeneratorTheme;
import me.usainsrht.basicparkour.api.generator.LengthType;
import me.usainsrht.basicparkour.api.generator.SlidingWindowMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

public class OptimalYTest {

    private static final int RANGE = 15;

    private GeneratorTemplate template(GeneratorDifficulty difficulty, Integer optimalY, double pull) {
        GeneratorTheme theme = new GeneratorTheme("Test", List.of(Material.STONE), List.of(), List.of());
        return new GeneratorTemplate(
            "test_opt", "<white>Test</white>", difficulty, theme, LengthType.INFINITE, 30,
            BlockMode.SLIDING_WINDOW, 15, 30, EntryMode.DEDICATED_WORLD, "world", 10000, false, null,
            "test_opt", null, List.of("1x1"), 2, 4, -3, 1, 1, 1, 0.0, 0.0, Map.of(),
            DieMode.FAIL_DIE, BlockAppearAnimation.NONE, SlidingWindowMode.BLOCKS, 0.0, null, null,
            90.0, null, 0, RANGE, null, null, optimalY, pull);
    }

    /** Runs {@code count} platforms and returns the Y of every platform (index 0 = start). */
    private List<Integer> run(GeneratorTemplate t, int startY, int count, long seed) {
        Random rng = new Random(seed);
        Location start = new Location(null, 0, startY, 0);
        JumpToJumpAlgorithm.GeneratedPlatform cur = JumpToJumpAlgorithm.generateStart(t, null, start, 0f, rng);
        Location last = cur.centerLocation();
        float yaw = cur.outgoingYawDeg();
        List<Location> recent = new ArrayList<>();
        recent.add(last);
        List<Integer> ys = new ArrayList<>();
        ys.add(last.getBlockY());
        for (int i = 1; i <= count; i++) {
            JumpToJumpAlgorithm.GeneratedPlatform next =
                JumpToJumpAlgorithm.generateNext(t, null, last, yaw, 0f, start, recent, i, rng);
            double dist = Math.hypot(next.centerLocation().getX() - last.getX(),
                next.centerLocation().getZ() - last.getZ());
            int dy = next.centerLocation().getBlockY() - last.getBlockY();
            assertTrue(dy <= 1, "step up > 1 at " + i);
            assertTrue(dist <= JumpToJumpAlgorithm.getMaxAllowedDistance(dy, 90.0) + 6.2,
                "unreasonable jump at " + i);
            recent.add(next.centerLocation());
            if (recent.size() > 30) recent.remove(0);
            last = next.centerLocation();
            yaw = next.outgoingYawDeg();
            ys.add(last.getBlockY());
        }
        return ys;
    }

    @Test
    public void climbsFromFarBelowIntoRangeAndStaysThere() {
        for (GeneratorDifficulty d : GeneratorDifficulty.values()) {
            int optimal = 120;
            List<Integer> ys = run(template(d, optimal, 0.7), 40, 2000, 7);

            int arrived = -1;
            for (int i = 0; i < ys.size(); i++) {
                if (Math.abs(ys.get(i) - optimal) <= RANGE) { arrived = i; break; }
            }
            assertTrue(arrived > 0, d + ": never reached the optimal range");
            for (int i = arrived; i < ys.size(); i++) {
                assertTrue(Math.abs(ys.get(i) - optimal) <= RANGE,
                    d + ": left range at platform " + i + " y=" + ys.get(i));
            }
            // approach is noisy, not a pure staircase
            boolean sawDown = false;
            for (int i = 1; i < arrived; i++) {
                if (ys.get(i) < ys.get(i - 1)) { sawDown = true; break; }
            }
            // Easy can only go up by pulling; allow it to be monotonic only if the path was very short.
            if (arrived > 100) assertTrue(sawDown, d + ": approach was monotonic");
        }
    }

    @Test
    public void descendsFromFarAboveIntoRange() {
        int optimal = 64;
        List<Integer> ys = run(template(GeneratorDifficulty.MEDIUM, optimal, 0.7), 150, 1500, 3);
        int last = ys.get(ys.size() - 1);
        assertTrue(Math.abs(last - optimal) <= RANGE, "ended at " + last);
    }

    @Test
    public void higherPullArrivesFaster() {
        int optimal = 120;
        int slow = arrival(run(template(GeneratorDifficulty.MEDIUM, optimal, 0.2), 40, 3000, 11), optimal);
        int fast = arrival(run(template(GeneratorDifficulty.MEDIUM, optimal, 0.95), 40, 3000, 11), optimal);
        assertTrue(fast < slow, "fast=" + fast + " slow=" + slow);
    }

    private int arrival(List<Integer> ys, int optimal) {
        for (int i = 0; i < ys.size(); i++) if (Math.abs(ys.get(i) - optimal) <= RANGE) return i;
        return Integer.MAX_VALUE;
    }

    @Test
    public void disabledKeepsOriginalBehavior() {
        List<Integer> ys = run(template(GeneratorDifficulty.MEDIUM, null, 0.7), 64, 1000, 5);
        for (int y : ys) assertTrue(Math.abs(y - 64) <= RANGE, "tether from start broken: " + y);
    }
}
