package com.github.monun.invcaptive.plugin

import org.bukkit.Material
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import java.io.ByteArrayInputStream

class PluginCommandsTest {
    private lateinit var server: ServerMock
    private lateinit var plugin: InvCaptivePlugin

    private class TestPlayer(server: ServerMock, name: String) : PlayerMock(server, name) {
        override fun saveData() = Unit
    }

    @BeforeEach
    fun setup() {
        server = MockBukkit.mock()
        plugin = MockBukkit.loadWithConfig(
            InvCaptivePlugin::class.java,
            ByteArrayInputStream("update-check: false\nauto-update: false\n".toByteArray())
        )
    }

    @AfterEach
    fun teardown() = MockBukkit.unmock()

    private fun player(name: String): TestPlayer = TestPlayer(server, name).also { server.addPlayer(it) }

    @Test
    fun `normal players can opt in and out and repeated joining never resets progress`() {
        val alice = player("Alice")
        alice.inventory.setItem(0, ItemStack(Material.APPLE, 4))
        assertFalse(alice.isOp)
        assertEquals(Material.APPLE, alice.inventory.getItem(0)?.type)
        assertTrue(server.dispatchCommand(alice, "invcaptive solo"))
        assertEquals(Material.BARRIER, alice.inventory.getItem(1)?.type)
        alice.inventory.setItem(0, ItemStack(Material.DIAMOND, 6))
        assertTrue(server.dispatchCommand(alice, "inv solo"))
        assertEquals(6, alice.inventory.getItem(0)?.amount)
        assertEquals(Material.DIAMOND, alice.inventory.getItem(0)?.type)
        assertTrue(server.dispatchCommand(alice, "inv leave"))
        assertEquals(Material.APPLE, alice.inventory.getItem(0)?.type)
        assertEquals(4, alice.inventory.getItem(0)?.amount)
    }

    @Test
    fun `real block event records progress for only the participating players group`() {
        val alice = player("Alice")
        val bob = player("Bob")
        val outsider = player("Outsider")
        server.dispatchCommand(server.consoleSender, "inv group set red Alice")
        server.dispatchCommand(server.consoleSender, "inv group set blue Bob")
        server.dispatchCommand(alice, "inv join red")
        server.dispatchCommand(bob, "inv join blue")
        val field = InvCaptivePlugin::class.java.getDeclaredField("groups").apply { isAccessible = true }
        val groups = field.get(plugin) as InventoryGroups
        val block = alice.world.getBlockAt(10, 65, 10).apply { type = Material.STONE }
        plugin.onBlockBreak(BlockBreakEvent(block, outsider))
        assertFalse(groups.find("red")!!.blocks.isBroken(Material.STONE))
        assertFalse(groups.find("blue")!!.blocks.isBroken(Material.STONE))
        plugin.onBlockBreak(BlockBreakEvent(block, alice))
        assertTrue(groups.find("red")!!.blocks.isBroken(Material.STONE))
        assertFalse(groups.find("blue")!!.blocks.isBroken(Material.STONE))
    }
}
