package top.sparkpixel.hgw.game.rule;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure logic for build and break rules (Rules §12). Coordinates are world coordinates; areas are represented by {@link Zone}.
 * <ul>
 *   <li>Ghast spawn protection: nobody can place or break blocks within the protection radius;</li>
 *   <li>Enemy spawn: non-members of that team cannot place blocks near the spawn (preventing endless spawn-camping), while anyone can break them;</li>
 *   <li>Lag-causing blocks: blacklisted blocks such as redstone and pistons cannot be placed;</li>
 *   <li>Map blocks can only be broken if they are resource blocks or in the "destructible whitelist"; blocks placed by players can be broken at any time.</li>
 * </ul>
 */
public final class BuildRules {

    /** Spherical protection zone */
    public record Zone(double x, double y, double z, double radius) {
        public static Zone of(double x, double y, double z, double radius) {
            return new Zone(x, y, z, Math.max(0, radius));
        }

        public boolean contains(double px, double py, double pz) {
            double dx = px - x;
            double dy = py - y;
            double dz = pz - z;
            return dx * dx + dy * dy + dz * dz <= radius * radius;
        }
    }

    /** Spawn area belonging to a team */
    public record TeamZone(String teamId, Zone zone) {
    }

    public enum Verdict {
        ALLOW,
        /** Ghast spawn protection block */
        GHAST_SPAWN_PROTECTED,
        /** Placement forbidden near enemy spawn */
        ENEMY_SPAWN_AREA,
        /** Lag-causing blacklisted block */
        BANNED_BLOCK,
        /** Map block not in the destructible range */
        NOT_DESTRUCTIBLE
    }

    private BuildRules() {
    }

    /** Whether a block can be placed */
    public static Verdict forPlacement(double x, double y, double z, String placerTeam,
                                       List<Zone> ghastSpawns, List<TeamZone> teamSpawns,
                                       String material, Set<String> banned) {
        if (inAny(ghastSpawns, x, y, z)) {
            return Verdict.GHAST_SPAWN_PROTECTED;
        }
        if (isBanned(material, banned)) {
            return Verdict.BANNED_BLOCK;
        }
        if (teamSpawns != null) {
            for (TeamZone teamZone : teamSpawns) {
                if (teamZone.zone().radius() > 0 && teamZone.zone().contains(x, y, z)
                        && !teamZone.teamId().equals(placerTeam)) {
                    return Verdict.ENEMY_SPAWN_AREA;
                }
            }
        }
        return Verdict.ALLOW;
    }

    /**
     * Whether a block can be broken.
     *
     * @param playerPlaced Whether the block was placed by a player during this match
     * @param destructible Material names of destructible map blocks (resource blocks + whitelist)
     */
    public static Verdict forBreaking(double x, double y, double z, boolean playerPlaced,
                                       List<Zone> ghastSpawns, String material, Set<String> destructible) {
        if (inAny(ghastSpawns, x, y, z)) {
            return Verdict.GHAST_SPAWN_PROTECTED;
        }
        if (playerPlaced) {
            return Verdict.ALLOW;
        }
        if (destructible != null && destructible.contains(normalize(material))) {
            return Verdict.ALLOW;
        }
        return Verdict.NOT_DESTRUCTIBLE;
    }

    public static boolean isBanned(String material, Set<String> banned) {
        return banned != null && banned.contains(normalize(material));
    }

    /** Whether the point is inside any ghast spawn protection zone */
    public static boolean inGhastSpawnProtection(List<Zone> ghastSpawns, double x, double y, double z) {
        return inAny(ghastSpawns, x, y, z);
    }

    private static boolean inAny(List<Zone> zones, double x, double y, double z) {
        if (zones == null) {
            return false;
        }
        for (Zone zone : zones) {
            if (zone.radius() > 0 && zone.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String material) {
        return material == null ? "" : material.toUpperCase(Locale.ROOT);
    }
}
