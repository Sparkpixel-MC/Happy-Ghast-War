package top.sparkpixel.hgw.schedule;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Waiting room allocator (V1 pure-logic test, no Bukkit dependency).
 * Covers the boundaries required by the task brief: 24-player capacity, fill existing rooms first, no overbooking, open a new room only when all are full, never split a party.
 */
class WaitingRoomAllocatorTest {

    private static final int CAPACITY = 24;
    private static final List<String> ROOMS = List.of("waiting_room_01", "waiting_room_02", "waiting_room_03");

    private static WaitingRoomAllocator fresh() {
        return new WaitingRoomAllocator(ROOMS, CAPACITY, ROOMS.size());
    }

    private static void fill(WaitingRoomAllocator allocator, String room, int players) {
        for (int i = 0; i < players; i++) {
            WaitingRoomAllocator.Allocation allocation = allocator.allocate();
            assertFalse(allocation.isFull(), "allocation should succeed while filling " + room);
            assertEquals(room, allocation.room().name());
        }
    }

    @Test
    void firstPlayerOpensTheFirstRoomAndTheNextTwentyThreeFillIt() {
        WaitingRoomAllocator allocator = fresh();
        WaitingRoomAllocator.Allocation first = allocator.allocate();
        assertTrue(first.created(), "the very first player triggers a new room");
        assertEquals("waiting_room_01", first.room().name());

        fill(allocator, "waiting_room_01", CAPACITY - 1);

        assertEquals(1, allocator.usedRooms(), "no second room may be opened while the first is not full");
        assertEquals(CAPACITY, allocator.totalAssigned());
        assertTrue(allocator.room("waiting_room_01").isFull());
        assertTrue(allocator.room("waiting_room_02").state() == WaitingRoomAllocator.RoomState.CLOSED);
    }

    @Test
    void newRoomIsOpenedOnlyWhenEveryOpenRoomIsFull() {
        WaitingRoomAllocator allocator = fresh();
        fill(allocator, "waiting_room_01", CAPACITY - 1);

        WaitingRoomAllocator.Allocation twentyThird = allocator.allocate();
        assertFalse(twentyThird.created(), "room 1 still has a free seat");
        assertEquals("waiting_room_01", twentyThird.room().name());

        WaitingRoomAllocator.Allocation twentyFifth = allocator.allocate();
        assertTrue(twentyFifth.created(), "room 1 is full → a new room is opened");
        assertEquals("waiting_room_02", twentyFifth.room().name());
        assertEquals(2, allocator.usedRooms());
    }

    @Test
    void roomsNeverExceedTheirCapacity() {
        WaitingRoomAllocator allocator = fresh();
        int total = CAPACITY * ROOMS.size();
        for (int i = 0; i < total; i++) {
            assertFalse(allocator.allocate().isFull());
        }
        for (WaitingRoomAllocator.Room room : allocator.rooms()) {
            assertTrue(room.assigned() <= room.capacity(), room.name() + " over-booked");
        }
        assertEquals(total, allocator.totalAssigned());
        assertEquals(ROOMS.size(), allocator.usedRooms());
    }

    @Test
    void fullIsReturnedOnceEveryRoomIsFull() {
        WaitingRoomAllocator allocator = fresh();
        fill(allocator, "waiting_room_01", CAPACITY);
        fill(allocator, "waiting_room_02", CAPACITY);
        fill(allocator, "waiting_room_03", CAPACITY);

        assertTrue(allocator.allocate().isFull());
        assertTrue(allocator.allocate(4).isFull());
        assertEquals(CAPACITY * ROOMS.size(), allocator.totalAssigned(), "a rejected request must not reserve seats");
    }

    @Test
    void maxRoomsCapsHowManyRoomsCanExist() {
        WaitingRoomAllocator allocator = new WaitingRoomAllocator(ROOMS, CAPACITY, 1);
        fill(allocator, "waiting_room_01", CAPACITY);

        assertTrue(allocator.allocate().isFull());
        assertEquals(1, allocator.usedRooms());
        assertEquals(CAPACITY, allocator.totalAssigned());
    }

    @Test
    void freedSeatsAreReusedBeforeOpeningAnotherRoom() {
        WaitingRoomAllocator allocator = fresh();
        fill(allocator, "waiting_room_01", CAPACITY);
        fill(allocator, "waiting_room_02", CAPACITY / 2);

        // Room 2 has more players but is not full: the new player should enter the fullest non-full room (fill first), rather than opening room 3
        WaitingRoomAllocator.Allocation next = allocator.allocate();
        assertFalse(next.created());
        assertEquals("waiting_room_02", next.room().name());

        allocator.release("waiting_room_01", 3);
        WaitingRoomAllocator.Allocation afterRelease = allocator.allocate();
        assertFalse(afterRelease.created(), "an existing room with free seats must be reused");
        assertEquals("waiting_room_01", afterRelease.room().name());
        assertEquals(2, allocator.usedRooms());
    }

    @Test
    void releaseNeverMakesTheCountNegative() {
        WaitingRoomAllocator allocator = fresh();
        fill(allocator, "waiting_room_01", 2);
        allocator.release("waiting_room_01", 10);
        assertEquals(0, allocator.room("waiting_room_01").assigned());
    }

    @Test
    void partiesAreKeptTogetherAndNeverSplit() {
        WaitingRoomAllocator allocator = fresh();
        fill(allocator, "waiting_room_01", CAPACITY - 2); // Only 2 free slots left

        WaitingRoomAllocator.Allocation partyOfFive = allocator.allocate(5);
        assertFalse(partyOfFive.isFull());
        assertTrue(partyOfFive.created(), "room 1 cannot seat the whole party → new room");
        assertEquals("waiting_room_02", partyOfFive.room().name());
        assertEquals(5, partyOfFive.room().assigned());
        assertEquals(CAPACITY - 2, allocator.room("waiting_room_01").assigned(), "no partial reservation anywhere");

        // No room can fit them: return FULL and reserve no slot
        // (Use allocateIn to top up room 2: a single allocation would first fill the 2 remaining slots in room 1)
        for (int i = 0; i < CAPACITY - 5; i++) {
            assertFalse(allocator.allocateIn("waiting_room_02", 1).isFull());
        }
        fill(allocator, "waiting_room_01", 2);   // Fill existing rooms first: solo players top up room 1 first
        assertEquals(CAPACITY, allocator.room("waiting_room_01").assigned());
        fill(allocator, "waiting_room_03", CAPACITY - 1);   // Both rooms full → open room 3
        int before = allocator.totalAssigned();
        assertTrue(allocator.allocate(3).isFull());
        assertEquals(before, allocator.totalAssigned());

        assertTrue(allocator.allocate(CAPACITY + 1).isFull(), "a party larger than one room can never be seated");
        assertEquals(before, allocator.totalAssigned());
    }

    @Test
    void allocateInIsStrictAndNeverFallsBack() {
        WaitingRoomAllocator allocator = fresh();
        fill(allocator, "waiting_room_01", CAPACITY);

        WaitingRoomAllocator.Allocation follow = allocator.allocateIn("waiting_room_01", 2);
        assertTrue(follow.isFull(), "the requested room is full → FULL, even though room 2 is empty");
        assertNull(follow.room());
        assertEquals(1, allocator.usedRooms());

        // The specified room must already be open (the scheduler opens the room before calling allocateIn)
        assertTrue(allocator.allocateIn("waiting_room_02", 2).isFull(), "a closed room is not accepting");
        allocator.markOpen("waiting_room_02");
        WaitingRoomAllocator.Allocation ok = allocator.allocateIn("waiting_room_02", 2);
        assertFalse(ok.isFull());
        assertNotNull(ok.room());
        assertEquals("waiting_room_02", ok.room().name());
        assertEquals(2, ok.room().assigned());
    }

    @Test
    void loadingRoomAcceptsSeatsSoPlayersAreNotSentToTwoWorldsForOneRoom() {
        WaitingRoomAllocator allocator = fresh();
        WaitingRoomAllocator.Allocation first = allocator.allocate();
        assertTrue(first.created());
        assertEquals(WaitingRoomAllocator.RoomState.LOADING, first.room().state());

        WaitingRoomAllocator.Allocation second = allocator.allocate();
        assertFalse(second.created());
        assertEquals("waiting_room_01", second.room().name());

        allocator.markLoadFailed("waiting_room_01");
        assertFalse(allocator.room("waiting_room_01").isAccepting());
    }

    @Test
    void overCapacityGroupDoesNotOpenARoom() {
        WaitingRoomAllocator allocator = fresh();
        WaitingRoomAllocator.Allocation over = allocator.allocate(CAPACITY + 1);
        assertTrue(over.isFull(), "a group larger than one room must be rejected even when rooms are closed");
        assertEquals(0, allocator.usedRooms());
        assertEquals(0, allocator.totalAssigned());
    }

    @Test
    void constructorCapsMaxRoomsAtTheNumberOfNames() {
        WaitingRoomAllocator allocator = new WaitingRoomAllocator(ROOMS, CAPACITY, 99);
        fill(allocator, "waiting_room_01", CAPACITY);
        fill(allocator, "waiting_room_02", CAPACITY);
        fill(allocator, "waiting_room_03", CAPACITY);
        assertTrue(allocator.allocate().isFull());
        assertEquals(ROOMS.size(), allocator.usedRooms());
    }
}
