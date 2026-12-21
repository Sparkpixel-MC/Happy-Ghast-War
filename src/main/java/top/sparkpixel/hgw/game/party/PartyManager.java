package top.sparkpixel.hgw.game.party;

import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class PartyManager {

    public final Map<UUID, Party> playerParties;
    private final Map<UUID, Party> parties;

    public PartyManager() {
        this.playerParties = new HashMap<>();
        this.parties = new HashMap<>();
    }

    /**
     * Create a party
     */
    public Party createParty(Player leader) {
        // Check whether the player is already in a party
        if (hasParty(leader)) {
            return null;
        }

        Party party = new Party(leader);
        parties.put(party.getPartyId(), party);
        playerParties.put(leader.getUniqueId(), party);

        return party;
    }

    /**
     * Disband the party
     */
    public boolean disbandParty(Player leader) {
        Party party = getParty(leader);
        if (party == null || !party.isLeader(leader)) {
            return false;
        }

        // Remove from all mappings
        for (UUID memberId : party.getMembers().keySet()) {
            playerParties.remove(memberId);
        }
        parties.remove(party.getPartyId());

        party.disband(leader);
        return true;
    }

    /**
     * Get the player's party
     */
    public Party getParty(Player player) {
        return playerParties.get(player.getUniqueId());
    }

    /**
     * Get a party by ID
     */
    public Party getParty(UUID partyId) {
        return parties.get(partyId);
    }

    /**
     * Check whether the player has a party
     */
    public boolean hasParty(Player player) {
        return playerParties.containsKey(player.getUniqueId());
    }

    /**
     * Player leaves the party
     */
    public boolean leaveParty(Player player) {
        Party party = getParty(player);
        if (party == null) {
            return false;
        }

        boolean success = party.leaveParty(player);
        if (success) {
            playerParties.remove(player.getUniqueId());

            // If the party is empty, clean up the party
            if (party.getMemberCount() == 0) {
                parties.remove(party.getPartyId());
            }
        }

        return success;
    }

    /**
     * Kick a player from the party
     */
    public boolean kickFromParty(Player kicker, String targetName) {
        Party party = getParty(kicker);
        if (party == null) {
            return false;
        }

        // Resolve the kicked player's UUID from the member map by name first (after a successful kick the member is no longer in members)
        UUID targetId = null;
        for (UUID memberId : party.getMembers().keySet()) {
            Player member = org.bukkit.Bukkit.getPlayer(memberId);
            if (member != null && member.getName().equalsIgnoreCase(targetName)) {
                targetId = memberId;
                break;
            }
        }

        boolean success = party.kickPlayer(kicker, targetName);
        if (success && targetId != null) {
            playerParties.remove(targetId);
        }

        return success;
    }

    /**
     * Get all parties
     */
    public Map<UUID, Party> getAllParties() {
        return new HashMap<>(parties);
    }

    /**
     * Clean up all parties (on server shutdown)
     */
    public void cleanupAll() {
        for (Party party : parties.values()) {
            party.disband(null);
        }
        playerParties.clear();
        parties.clear();
    }
}