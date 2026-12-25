package com.github.monun.invcaptive.plugin

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import java.io.File

class InventoryGroupsTest {
    private lateinit var server: ServerMock
    private lateinit var plugin: JavaPlugin
    private lateinit var groups: InventoryGroups

    @BeforeEach
    fun setup() {
        server = MockBukkit.mock()
        plugin = MockBukkit.createMockPlugin()
        groups = InventoryGroups(plugin)
        groups.load()
    }

    @AfterEach
    fun teardown() {
        MockBukkit.unmock()
    }

    private class TestPlayer(server: ServerMock, name: String) : PlayerMock(server, name) {
        // MockBukkit does not implement disk player-data writes; exercise all restoration logic.
        override fun saveData() = Unit
    }

    private fun player(name: String): Player = TestPlayer(server, name).also { server.addPlayer(it) }

    private fun assignment(offset: Int): Map<Material, Int> {
        val pool = Material.values().filter { !it.isLegacy && it.isBlock && !it.isAir }.take(45)
        return (0 until SharedInventory.SIZE).associate { pool[(it + offset) % pool.size] to it }
    }

    @Test
    fun `new named and solo groups use separate tables and restore them without rerolling`() {
        var generated = 0
        groups = InventoryGroups(plugin, legacySlotAssignments = assignment(3),
            createSlotAssignments = { assignment(generated++) }).also { it.load() }
        groups.configure("red", listOf("Alice"))
        groups.configure("blue", listOf("Bob"))
        val solo = groups.joinSolo(player("Carol"))
        val red = groups.find("red")!!
        val blue = groups.find("blue")!!
        assertEquals(assignment(0), red.slotBlocks)
        assertEquals(assignment(1), blue.slotBlocks)
        assertEquals(assignment(2), solo.slotBlocks)
        assertFalse(red.inventory.started)
        assertFalse(blue.inventory.started)
        groups.configure("red", listOf("Alice", "Dave"))
        assertEquals(3, generated)
        val restored = InventoryGroups(plugin, legacySlotAssignments = assignment(4),
            createSlotAssignments = { fail("Loading must not regenerate saved assignments") }).also { it.load() }
        assertEquals(red.slotBlocks, restored.find("red")!!.slotBlocks)
        assertEquals(blue.slotBlocks, restored.find("blue")!!.slotBlocks)
        assertEquals(solo.slotBlocks, restored.find(solo.id)!!.slotBlocks)
    }

    @Test
    fun `pre-table groups keep their legacy conditions and progress through the first upgrade`() {
        val alice = player("Alice")
        groups.configure("red", listOf("Alice"))
        val game = groups.join(alice, "red")
        game.inventory.release(2)
        game.blocks.recordRelease(Material.DIRT, 2, "Alice")
        alice.inventory.setItem(0, ItemStack(Material.DIAMOND, 9))
        groups.saveAll()
        val tableFile = File(plugin.dataFolder, "groups/red/slot-blocks.yml")
        assertFalse(tableFile.exists()) // The pre-1.0.2 manager had no allocation table.
        val upgraded = InventoryGroups(plugin, legacySlotAssignments = assignment(0),
            createSlotAssignments = { assignment(1) }).also { it.load(); it.onJoin(alice) }
        val restored = upgraded.find("red")!!
        assertEquals(assignment(0), restored.slotBlocks)
        assertEquals(9, restored.inventory.itemAt(0)?.amount)
        assertFalse(restored.inventory.isLocked(2))
        assertEquals("Alice", restored.blocks.releaseOf(Material.DIRT)?.player)
        assertTrue(tableFile.exists())
        val secondLoad = InventoryGroups(plugin, legacySlotAssignments = assignment(3)).also { it.load() }
        assertEquals(assignment(0), secondLoad.find("red")!!.slotBlocks)
    }

    @Test
    fun `stopping rejoining and confirmed resetting retain a groups allocation table`() {
        groups = InventoryGroups(plugin, createSlotAssignments = { assignment(2) }).also { it.load() }
        val alice = player("Alice")
        groups.configure("red", listOf("Alice"))
        val red = groups.join(alice, "red")
        groups.stop(red)
        groups.join(alice, "red")
        assertEquals(assignment(2), red.slotBlocks)
        groups.reset(red)
        assertEquals(assignment(2), red.slotBlocks)
        val restored = InventoryGroups(plugin).also { it.load() }
        assertEquals(assignment(2), restored.find("red")!!.slotBlocks)
    }

    @Test
    fun `a corrupt assignment file fails without replacing progress or silently rerolling`() {
        groups = InventoryGroups(plugin, createSlotAssignments = { assignment(1) }).also { it.load() }
        groups.configure("red", listOf("Alice"))
        groups.join(player("Alice"), "red")
        val inventoryFile = File(plugin.dataFolder, "groups/red/inventory.yml")
        val savedProgress = inventoryFile.readText()
        val tableFile = File(plugin.dataFolder, "groups/red/slot-blocks.yml")
        val corrupt = "format: 1\nblocks:\n" + "- STONE\n".repeat(SharedInventory.SIZE)
        tableFile.writeText(corrupt)
        assertThrows(IllegalArgumentException::class.java) { InventoryGroups(plugin).load() }
        assertEquals(savedProgress, inventoryFile.readText())
        assertEquals(corrupt, tableFile.readText())
    }

    @Test
    fun `single-inventory legacy migration preserves the old server allocation table`() {
        player("Alice")
        SharedInventory { emptyList() }.apply {
            start()
            release(4)
            save(File(plugin.dataFolder, "inventory.yml"))
        }
        assertTrue(File(plugin.dataFolder, "groups.yml").delete())
        val restored = InventoryGroups(plugin, legacySlotAssignments = assignment(0),
            createSlotAssignments = { fail("Legacy migration must keep the old table") }).also { it.load() }
        assertEquals(assignment(0), restored.find("legacy")!!.slotBlocks)
        assertFalse(restored.find("legacy")!!.inventory.isLocked(4))
        assertTrue(File(plugin.dataFolder, "inventory.yml").exists())
        val secondLoad = InventoryGroups(plugin, legacySlotAssignments = assignment(1)).also { it.load() }
        assertEquals(assignment(0), secondLoad.find("legacy")!!.slotBlocks)
    }

    @Test
    fun `registration does not opt in and two groups never share items or unlock progress`() {
        val alice = player("Alice")
        val bob = player("Bob")
        val carol = player("Carol")
        val dave = player("Dave")
        carol.inventory.setItem(0, ItemStack(Material.DIAMOND, 3))
        groups.configure("red", listOf("Alice", "Bob"))
        groups.configure("blue", listOf("Dave"))
        groups.sync()
        assertNull(groups.groupOf(alice))
        assertEquals(Material.DIAMOND, carol.inventory.getItem(0)?.type)
        val red = groups.join(alice, "red")
        groups.join(bob, "red")
        val blue = groups.join(dave, "blue")
        alice.inventory.setItem(0, ItemStack(Material.STONE, 12))
        groups.sync()
        assertEquals(12, bob.inventory.getItem(0)?.amount)
        assertNull(dave.inventory.getItem(0))
        assertEquals(Material.DIAMOND, carol.inventory.getItem(0)?.type)
        red.inventory.release(1)
        red.blocks.recordRelease(Material.STONE, 1, "Alice")
        assertFalse(red.inventory.isLocked(1))
        assertTrue(blue.inventory.isLocked(1))
        assertFalse(blue.blocks.isBroken(Material.STONE))
        assertThrows(IllegalArgumentException::class.java) { groups.join(carol, "red") }
    }

    @Test
    fun `joining an existing group twice preserves its items and unlocked slots`() {
        val alice = player("Alice")
        groups.configure("red", listOf("Alice"))
        val game = groups.join(alice, "red")
        game.inventory.release(1)
        alice.inventory.setItem(0, ItemStack(Material.DIAMOND, 7))
        groups.join(alice, "RED")
        groups.sync()
        assertFalse(game.inventory.isLocked(1))
        assertEquals(7, alice.inventory.getItem(0)?.amount)
    }

    @Test
    fun `switching groups and leaving restore the original personal inventory`() {
        val alice = player("Alice")
        alice.inventory.setItem(0, ItemStack(Material.APPLE, 5))
        groups.configure("red", listOf("Alice"))
        groups.configure("blue", listOf("Alice"))
        val red = groups.join(alice, "red")
        alice.inventory.setItem(0, ItemStack(Material.STONE, 11))
        groups.join(alice, "blue")
        assertEquals(Material.STONE, red.inventory.itemAt(0)?.type)
        assertNull(alice.inventory.getItem(0))
        groups.leave(alice)
        assertNull(groups.groupOf(alice))
        assertEquals(Material.APPLE, alice.inventory.getItem(0)?.type)
        assertEquals(5, alice.inventory.getItem(0)?.amount)
    }

    @Test
    fun `inventory progress participation and personal backup survive loading a new manager`() {
        val alice = player("Alice")
        alice.inventory.setItem(0, ItemStack(Material.APPLE, 4))
        groups.configure("red", listOf("Alice"))
        val game = groups.join(alice, "red")
        game.inventory.release(4)
        game.blocks.recordRelease(Material.DIRT, 4, "Alice")
        alice.inventory.setItem(0, ItemStack(Material.DIAMOND, 9))
        groups.saveAll()
        val restored = InventoryGroups(plugin)
        restored.load()
        restored.onJoin(alice)
        val restoredGame = restored.groupOf(alice)!!
        assertEquals(9, alice.inventory.getItem(0)?.amount)
        assertFalse(restoredGame.inventory.isLocked(4))
        assertEquals("Alice", restoredGame.blocks.releaseOf(Material.DIRT)?.player)
        restored.leave(alice)
        assertEquals(Material.APPLE, alice.inventory.getItem(0)?.type)
        assertEquals(4, alice.inventory.getItem(0)?.amount)
    }

    @Test
    fun `stop and rejoin resume instead of resetting and a reset affects only its target`() {
        val alice = player("Alice")
        val bob = player("Bob")
        groups.configure("red", listOf("Alice"))
        groups.configure("blue", listOf("Bob"))
        val red = groups.join(alice, "red")
        val blue = groups.join(bob, "blue")
        red.inventory.release(1)
        blue.inventory.release(2)
        red.blocks.recordBreak(Material.STONE)
        groups.stop(red)
        assertFalse(red.inventory.active)
        groups.join(alice, "red")
        assertFalse(red.inventory.isLocked(1))
        assertTrue(red.blocks.isBroken(Material.STONE))
        groups.reset(red)
        assertTrue(red.inventory.isLocked(1))
        assertFalse(red.blocks.isBroken(Material.STONE))
        assertFalse(blue.inventory.isLocked(2))
    }

    @Test
    fun `stopping and resetting one group preserve another groups pending item changes`() {
        val alice = player("Alice")
        val bob = player("Bob")
        groups.configure("red", listOf("Alice"))
        groups.configure("blue", listOf("Bob"))
        val red = groups.join(alice, "red")
        val blue = groups.join(bob, "blue")
        bob.inventory.setItem(0, ItemStack(Material.DIAMOND, 8))
        groups.stop(red)
        assertEquals(8, bob.inventory.getItem(0)?.amount)
        assertEquals(8, blue.inventory.itemAt(0)?.amount)
        bob.inventory.setItem(0, ItemStack(Material.DIAMOND, 21))
        groups.reset(red)
        assertEquals(21, bob.inventory.getItem(0)?.amount)
        assertEquals(21, blue.inventory.itemAt(0)?.amount)
    }

    @Test
    fun `legacy progress is migrated once and original files are retained`() {
        val alice = player("Alice")
        val oldInventory = SharedInventory { emptyList() }
        oldInventory.start()
        oldInventory.release(3)
        oldInventory.save(File(plugin.dataFolder, "inventory.yml"))
        BlockLog().apply { recordBreak(Material.STONE) }.save(File(plugin.dataFolder, "broken-blocks.yml"))
        assertTrue(File(plugin.dataFolder, "groups.yml").delete())
        val migrated = InventoryGroups(plugin)
        migrated.load()
        val legacy = migrated.find("legacy")!!
        assertFalse(legacy.inventory.isLocked(3))
        assertTrue(legacy.blocks.isBroken(Material.STONE))
        assertEquals("legacy", migrated.groupOf(alice)?.id)
        assertTrue(File(plugin.dataFolder, "inventory.yml").exists())
        val reloaded = InventoryGroups(plugin)
        reloaded.load()
        assertEquals(listOf("legacy"), reloaded.roster.ids())
        assertFalse(reloaded.find("legacy")!!.inventory.isLocked(3))
    }

    @Test
    fun `reset command requires confirmation and resets only the named group`() {
        val alice = player("Alice")
        val bob = player("Bob")
        groups.configure("red", listOf("Alice"))
        groups.configure("blue", listOf("Bob"))
        val red = groups.join(alice, "red")
        val blue = groups.join(bob, "blue")
        red.inventory.release(1)
        blue.inventory.release(1)
        val commands = GroupCommands(plugin, groups)
        val console = server.consoleSender
        commands.handle(console, "inv", arrayOf("reset", "confirm", "red"))
        assertFalse(red.inventory.isLocked(1))
        commands.handle(console, "inv", arrayOf("reset", "red"))
        assertFalse(red.inventory.isLocked(1))
        commands.handle(console, "inv", arrayOf("reset", "confirm", "red"))
        assertTrue(red.inventory.isLocked(1))
        assertFalse(blue.inventory.isLocked(1))
    }

    @Test
    fun `solo groups remain separate and preserve their existing progress`() {
        val alice = player("Alice")
        val bob = player("Bob")
        val one = groups.joinSolo(alice)
        val two = groups.joinSolo(bob)
        assertNotEquals(one.id, two.id)
        one.inventory.release(2)
        groups.leave(alice)
        assertSame(one, groups.joinSolo(alice))
        assertFalse(one.inventory.isLocked(2))
        assertTrue(two.inventory.isLocked(2))
        assertThrows(IllegalArgumentException::class.java) { groups.join(bob, one.id) }
    }
}
