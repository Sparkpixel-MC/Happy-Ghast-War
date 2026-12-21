package top.sparkpixel.hgw.game.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Win/loss and elimination resolution (Rules 2.1 / 2.2 / 2.3). Pure logic, no Bukkit dependency.
 * <p>
 * <ul>
 *   <li>2.2: all of a team's ghasts destroyed → eliminated immediately; team has no players left → eliminated.</li>
 *   <li>2.1: only one non-eliminated team remains → that team wins (not eliminated implies its ghasts are alive).</li>
 *   <li>2.3: time runs out with multiple teams' ghasts alive → compare in order: surviving ghast count → total ghast health → team total kills; if still tied, an admin decides.</li>
 * </ul>
 */
public final class WinResolver {

    private WinResolver() {
    }

    /** Snapshot of a team at a given moment */
    public record TeamState(String id, int players, int ghasts, double ghastHealth, int kills) {
        /** Rules 2.2: eliminated when all ghasts are destroyed or no players remain */
        public boolean isEliminated() {
            return ghasts <= 0 || players <= 0;
        }
    }

    /**
     * The result of one resolution.
     *
     * @param winnerId        Winning team; null if undecided or tied
     * @param finished        Whether the match should end
     * @param newlyEliminated Teams newly eliminated by this resolution
     * @param reason          End reason (last-team / all-eliminated / timeout-ghasts / timeout-health / timeout-kills / timeout-tie)
     */
    public record Verdict(String winnerId, boolean finished, List<String> newlyEliminated, String reason) {
        public static final Verdict RUNNING = new Verdict(null, false, List.of(), "running");
    }

    /**
     * Regular resolution (called every check cycle).
     *
     * @param teams             Snapshots of all participating teams
     * @param alreadyEliminated IDs of teams already eliminated previously
     */
    public static Verdict evaluate(List<TeamState> teams, Set<String> alreadyEliminated) {
        if (teams == null || teams.isEmpty()) {
            return new Verdict(null, true, List.of(), "no-teams");
        }
        List<TeamState> alive = new ArrayList<>();
        List<String> newly = new ArrayList<>();
        for (TeamState team : teams) {
            if (team.isEliminated()) {
                if (!alreadyEliminated.contains(team.id())) {
                    newly.add(team.id());
                }
            } else {
                alive.add(team);
            }
        }
        if (alive.isEmpty()) {
            return new Verdict(null, true, newly, "all-eliminated");
        }
        if (alive.size() == 1) {
            return new Verdict(alive.get(0).id(), true, newly, "last-team");
        }
        return new Verdict(null, false, newly, "running");
    }

    /**
     * Resolution chain when time runs out (Rules 2.3).
     *
     * @param aliveTeams Teams still not eliminated
     * @return The resolution; if still tied after the three comparisons, winnerId = null and reason = "timeout-tie" (admin decides)
     */
    public static Verdict resolveTimeout(List<TeamState> aliveTeams) {
        if (aliveTeams == null || aliveTeams.isEmpty()) {
            return new Verdict(null, true, List.of(), "all-eliminated");
        }
        if (aliveTeams.size() == 1) {
            return new Verdict(aliveTeams.get(0).id(), true, List.of(), "last-team");
        }
        TeamState byGhasts = best(aliveTeams, Comparator.comparingInt(TeamState::ghasts));
        if (byGhasts != null) {
            return new Verdict(byGhasts.id(), true, List.of(), "timeout-ghasts");
        }
        TeamState byHealth = best(aliveTeams, Comparator.comparingDouble(TeamState::ghastHealth));
        if (byHealth != null) {
            return new Verdict(byHealth.id(), true, List.of(), "timeout-health");
        }
        TeamState byKills = best(aliveTeams, Comparator.comparingInt(TeamState::kills));
        if (byKills != null) {
            return new Verdict(byKills.id(), true, List.of(), "timeout-kills");
        }
        return new Verdict(null, true, List.of(), "timeout-tie");
    }

    /** Returns the unique maximum according to the given comparator; returns null on a tie for the maximum */
    private static TeamState best(List<TeamState> teams, Comparator<TeamState> comparator) {
        TeamState top = null;
        boolean tie = false;
        for (TeamState team : teams) {
            if (top == null || comparator.compare(team, top) > 0) {
                top = team;
                tie = false;
            } else if (top != null && comparator.compare(team, top) == 0) {
                tie = true;
            }
        }
        return tie ? null : top;
    }

    /** Convenience helper for callers to build an "already eliminated set" */
    public static Set<String> ids(Iterable<String> ids) {
        Set<String> set = new LinkedHashSet<>();
        for (String id : ids) {
            set.add(id);
        }
        return set;
    }
}
