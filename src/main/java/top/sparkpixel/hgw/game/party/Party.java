package top.sparkpixel.hgw.game.party;

import top.sparkpixel.hgw.HappyGhastWar;
import top.sparkpixel.hgw.util.SoundUtil;
import top.sparkpixel.hgw.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class Party {

    public enum PartyRole {
        LEADER,
        MEMBER
    }

    public enum InviteStatus {
        PENDING,
        ACCEPTED,
        DECLINED,
        EXPIRED
    }

    public final UUID partyId;
    public Player leader;
    public final Map<UUID, PartyRole> members;
    private final Map<UUID, PartyInvite> pendingInvites;
    private final Set<UUID> partyChatEnabled;
    private BukkitTask cleanupTask;
    public String partyName;

    /** Rule 5.3: a party has at most 8 members */
    public static final int MAX_SIZE = 8;

    public Party(Player leader) {
        this.partyId = UUID.randomUUID();
        this.leader = leader;
        this.members = new ConcurrentHashMap<>();
        this.pendingInvites = new ConcurrentHashMap<>();
        this.partyChatEnabled = ConcurrentHashMap.newKeySet();
        this.partyName = leader.getName() + "'s Party";

        // Add the leader as a member
        members.put(leader.getUniqueId(), PartyRole.LEADER);

        // Start the cleanup task
        startCleanupTask();
    }



    /**
     * Invite a player to join the party
     */
    public boolean invitePlayer(Player inviter, Player target) {
        // Check whether the target is already in the party
        if (isMember(target)) {
            Text.send(inviter, "<red>" + target.getName() + " 已经在队伍中!");
            return false;
        }

        // Check whether the target already has a pending invite
        if (pendingInvites.containsKey(target.getUniqueId())) {
            Text.send(inviter, "<yellow>" + target.getName() + " 已经有待处理的邀请!");
            return false;
        }

        // Rule 5.3: a party has at most 8 members (configurable via party.max-size)
        int max = Math.max(2, HappyGhastWar.getInstance().getConfig().getInt("party.max-size", MAX_SIZE));
        if (members.size() >= max) {
            Text.send(inviter, "<red>队伍已满（最多 " + max + " 人）!");
            return false;
        }

        // Create the invite
        PartyInvite invite = new PartyInvite(inviter.getUniqueId(), target.getUniqueId(), partyId);
        pendingInvites.put(target.getUniqueId(), invite);

        // Send the message
        String message = HappyGhastWar.getInstance().getLanguage(inviter).getContent("party.invite-sent")
                .replace("{inviter}", inviter.getName())
                .replace("{target}", target.getName());
        sendMessageToAll("<green>" + message);

        // Send the invite message to the target player
        String inviteMsg = HappyGhastWar.getInstance().getLanguage(target).getContent("party.invite-received")
                .replace("{inviter}", inviter.getName())
                .replace("{party}", partyName);
        Text.send(target, "<gold>" + inviteMsg);
        Text.send(target, "<yellow>使用 <green>/party accept " + inviter.getName() + "<yellow> 接受邀请");
        Text.send(target, "<yellow>使用 <red>/party decline " + inviter.getName() + "<yellow> 拒绝邀请");

        // Play the sound (if supported)
        SoundUtil.play(target, "party-notify", Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f);

        return true;
    }

    /**
     * Accept an invite
     */
    public boolean acceptInvite(Player player) {
        PartyInvite invite = pendingInvites.get(player.getUniqueId());
        if (invite == null) {
            Text.send(player, "<red>没有待处理的邀请!");
            return false;
        }

        // Check whether the invite has expired
        if (System.currentTimeMillis() - invite.getInviteTime() > 120000) { // Expires after 2 minutes
            pendingInvites.remove(player.getUniqueId());
            Text.send(player, "<red>邀请已过期!");
            return false;
        }

        // The party may have filled up after the invite was sent: validate again on accept
        int max = Math.max(2, HappyGhastWar.getInstance().getConfig().getInt("party.max-size", MAX_SIZE));
        if (members.size() >= max) {
            pendingInvites.remove(player.getUniqueId());
            Text.send(player, "<red>队伍已满（最多 " + max + " 人）!");
            return false;
        }

        // Add to the party
        members.put(player.getUniqueId(), PartyRole.MEMBER);
        pendingInvites.remove(player.getUniqueId());

        // Send the join message
        String joinMessage = HappyGhastWar.getInstance().getLanguage(player).getContent("party.player-joined")
                .replace("{player}", player.getName());
        sendMessageToAll("<green>" + joinMessage);

        return true;
    }

    /**
     * Decline an invite
     */
    public boolean declineInvite(Player player) {
        PartyInvite invite = pendingInvites.remove(player.getUniqueId());
        if (invite == null) {
            Text.send(player, "<red>没有待处理的邀请!");
            return false;
        }

        Player inviter = Bukkit.getPlayer(invite.getInviterId());
        if (inviter != null && inviter.isOnline()) {
            String declineMsg = HappyGhastWar.getInstance().getLanguage(inviter).getContent("party.invite-declined")
                    .replace("{player}", player.getName());
            Text.send(inviter, "<red>" + declineMsg);
        }

        Text.send(player, "<yellow>已拒绝组队邀请");
        return true;
    }

    /**
     * Kick a player
     */
    public boolean kickPlayer(Player kicker, String targetName) {
        // Check permissions
        if (members.get(kicker.getUniqueId()) != PartyRole.LEADER) {
            Text.send(kicker, "<red>只有队长可以踢出队员!");
            return false;
        }

        // Find the target player
        Player target = null;
        for (UUID memberId : members.keySet()) {
            Player member = Bukkit.getPlayer(memberId);
            if (member != null && member.getName().equalsIgnoreCase(targetName)) {
                target = member;
                break;
            }
        }

        if (target == null) {
            Text.send(kicker, "<red>找不到玩家 " + targetName + "!");
            return false;
        }

        // Cannot kick yourself
        if (target.getUniqueId().equals(kicker.getUniqueId())) {
            Text.send(kicker, "<red>不能踢出自己!");
            return false;
        }

        // Kick the player
        members.remove(target.getUniqueId());

        // Send the message
        String kickMsg = HappyGhastWar.getInstance().getLanguage(kicker).getContent("party.player-kicked")
                .replace("{player}", target.getName())
                .replace("{kicker}", kicker.getName());
        sendMessageToAll("<red>" + kickMsg);

        Text.send(target, "<red>你被踢出了队伍!");

        return true;
    }

    /**
     * Leave the party
     */
    public boolean leaveParty(Player player) {
        // When the leader leaves, leadership must be transferred or the party disbanded
        if (members.get(player.getUniqueId()) == PartyRole.LEADER) {
            // If there are other members, transfer leadership
            if (members.size() > 1) {
                // Find the first other member as the new leader
                for (UUID memberId : members.keySet()) {
                    if (!memberId.equals(player.getUniqueId())) {
                        Player newLeader = Bukkit.getPlayer(memberId);
                        if (newLeader != null) {
                            setLeader(newLeader);
                            break;
                        }
                    }
                }
            }
        }

        // Remove the player
        members.remove(player.getUniqueId());
        partyChatEnabled.remove(player.getUniqueId());

        String leaveMsg = HappyGhastWar.getInstance().getLanguage(player).getContent("party.player-left")
                .replace("{player}", player.getName());
        sendMessageToAll("<yellow>" + leaveMsg);
        cancelCleanupIfIdle();

        return true;
    }

    /**
     * Transfer leadership
     */
    public boolean transferLeadership(Player currentLeader, String newLeaderName) {
        // Check permissions
        if (members.get(currentLeader.getUniqueId()) != PartyRole.LEADER) {
            Text.send(currentLeader, "<red>只有队长可以转让权限!");
            return false;
        }

        // Find the new leader
        Player newLeader = null;
        for (UUID memberId : members.keySet()) {
            Player member = Bukkit.getPlayer(memberId);
            if (member != null && member.getName().equalsIgnoreCase(newLeaderName)) {
                newLeader = member;
                break;
            }
        }

        if (newLeader == null) {
            Text.send(currentLeader, "<red>找不到队员 " + newLeaderName + "!");
            return false;
        }

        // Transfer leadership
        setLeader(newLeader);

        String transferMsg = HappyGhastWar.getInstance().getLanguage(newLeader).getContent("party.leadership-transferred")
                .replace("{oldLeader}", currentLeader.getName())
                .replace("{newLeader}", newLeader.getName());
        sendMessageToAll("<gold>" + transferMsg);

        return true;
    }

    /**
     * Disband the party
     */
    public void disband(Player disbander) {
        // Send the disband message (cleanupAll passes null when the plugin is disabled)
        String disbandMsg = HappyGhastWar.getInstance().getLanguage(disbander).getContent("party.disbanded")
                .replace("{player}", disbander == null ? "-" : disbander.getName());
        sendMessageToAll("<red>" + disbandMsg);

        // Clear all invites
        pendingInvites.clear();

        // Cancel the cleanup task
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
    }

    /**
     * Send a message to all members
     */
    public void sendMessageToAll(String message) {
        for (UUID memberId : members.keySet()) {
            Player member = Bukkit.getPlayer(memberId);
            if (member != null && member.isOnline()) {
                Text.send(member, message);
            }
        }
    }

    /**
     * Set the new leader
     */
    private void setLeader(Player newLeader) {
        members.put(leader.getUniqueId(), PartyRole.MEMBER);
        members.put(newLeader.getUniqueId(), PartyRole.LEADER);
        leader = newLeader;
    }


    /**
     * Start the invite cleanup task
     */
    private void startCleanupTask() {
        // Main-thread task: cleanup queries players and sends messages, so Bukkit objects must not be touched on an async thread
        cleanupTask = Bukkit.getScheduler().runTaskTimer(
                HappyGhastWar.getInstance(),
                this::cleanupExpiredInvites,
                20L * 30, // Starts after 30 seconds
                20L * 30  // Runs once every 30 seconds
        );
    }

    /**
     * Clean up expired invites
     */
    private void cleanupExpiredInvites() {
        long currentTime = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, PartyInvite>> iterator = pendingInvites.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, PartyInvite> entry = iterator.next();
            PartyInvite invite = entry.getValue();

            if (currentTime - invite.getInviteTime() > 120000) { // Expires after 2 minutes
                iterator.remove();

                Player target = Bukkit.getPlayer(entry.getKey());
                if (target != null && target.isOnline()) {
                    Text.send(target, "<red>组队邀请已过期!");
                }
            }
        }
        cancelCleanupIfIdle();
    }

    /** When the party is empty and there are no pending invites, the cleanup task has nothing left to do; cancel it to avoid spinning every 30 seconds */
    private void cancelCleanupIfIdle() {
        if (cleanupTask != null && members.isEmpty() && pendingInvites.isEmpty()) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
    }


    public UUID getPartyId() {
        return partyId;
    }

    public Player getLeader() {
        return leader;
    }

    public Map<UUID, PartyRole> getMembers() {
        return new HashMap<>(members);
    }

    public List<Player> getOnlineMembers() {
        List<Player> onlineMembers = new ArrayList<>();
        for (UUID memberId : members.keySet()) {
            Player member = Bukkit.getPlayer(memberId);
            if (member != null && member.isOnline()) {
                onlineMembers.add(member);
            }
        }
        return onlineMembers;
    }

    public int getMemberCount() {
        return members.size();
    }

    public int getMaxSize() {
        return 8; // Configurable maximum party size
    }

    public boolean isMember(Player player) {
        return members.containsKey(player.getUniqueId());
    }

    public boolean isLeader(Player player) {
        return leader.getUniqueId().equals(player.getUniqueId());
    }

    public String getPartyName() {
        return partyName;
    }

    public void setPartyName(String partyName) {
        this.partyName = partyName;
    }

    public Map<UUID, PartyInvite> getPendingInvites() {
        return new HashMap<>(pendingInvites);
    }

    /**
     * Invite information class
     */
    public static class PartyInvite {
        private final UUID inviterId;
        private final UUID targetId;
        private final UUID partyId;
        private final long inviteTime;

        public PartyInvite(UUID inviterId, UUID targetId, UUID partyId) {
            this.inviterId = inviterId;
            this.targetId = targetId;
            this.partyId = partyId;
            this.inviteTime = System.currentTimeMillis();
        }

        public UUID getInviterId() {
            return inviterId;
        }

        public UUID getTargetId() {
            return targetId;
        }

        public UUID getPartyId() {
            return partyId;
        }

        public long getInviteTime() {
            return inviteTime;
        }
    }
}