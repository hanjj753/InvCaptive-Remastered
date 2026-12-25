package com.github.monun.invcaptive.plugin

import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.block.ShulkerBox
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityResurrectEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockbukkit.mockbukkit.inventory.PlayerInventoryViewMock
import java.io.ByteArrayInputStream

/**
 * Fires real Bukkit events through the loaded plugin, then applies a fixed vanilla-like
 * state change ONLY when the event is allowed. MockBukkit is not a Minecraft packet/client engine.
 */
class ContainerTransactionsTest {
    private lateinit var server: ServerMock
    private lateinit var plugin: InvCaptivePlugin
    private lateinit var groups: InventoryGroups
    private lateinit var alice: Player
    private lateinit var bob: Player
    private lateinit var game: InventoryGroup
    private val views = mutableMapOf<java.util.UUID, InventoryView>()

    private class TestPlayer(server: ServerMock, name: String) : PlayerMock(server, name) {
        override fun saveData() = Unit // MockBukkit does not implement player.dat writes.
    }

    @BeforeEach
    fun setup() {
        server = MockBukkit.mock()
        plugin = MockBukkit.loadWithConfig(InvCaptivePlugin::class.java,
            ByteArrayInputStream("update-check: false\nauto-update: false\n".toByteArray()))
        groups = InvCaptivePlugin::class.java.getDeclaredField("groups").apply { isAccessible = true }.get(plugin) as InventoryGroups
        alice = player("Alice")
        bob = player("Bob")
        groups.configure("team", listOf("Alice", "Bob"))
        game = groups.join(alice, "team")
        groups.join(bob, "team")
    }

    @AfterEach
    fun teardown() = MockBukkit.unmock()

    private fun player(name: String): Player = TestPlayer(server, name).also { server.addPlayer(it) }
    private fun tick() = server.scheduler.performOneTick()
    private fun empty() = ItemStack(Material.AIR)
    private fun count(item: ItemStack?): Int = if (item == null || item.type.isAir) 0 else item.amount

    private fun bundle(vararg items: ItemStack) = ItemStack(Material.BUNDLE).apply {
        itemMeta = (itemMeta as BundleMeta).apply { setItems(items.map { it.clone() }) }
    }

    private fun shulker(vararg items: ItemStack) = ItemStack(Material.PURPLE_SHULKER_BOX).apply {
        val meta = itemMeta as BlockStateMeta
        val box = meta.blockState as ShulkerBox
        items.forEachIndexed { slot, item -> box.inventory.setItem(slot, item.clone()) }
        meta.blockState = box
        itemMeta = meta
    }

    private fun namedDiamonds(amount: Int) = ItemStack(Material.DIAMOND, amount).apply {
        editMeta {
            it.displayName(Component.text("Preserve container metadata"))
            it.persistentDataContainer.set(NamespacedKey("test", "marker"), PersistentDataType.STRING, "nested-value")
        }
    }

    private fun bundleItems(item: ItemStack) = (item.itemMeta as BundleMeta).items
    private fun shulkerItems(item: ItemStack) =
        ((item.itemMeta as BlockStateMeta).blockState as ShulkerBox).inventory.contents.filterNotNull()

    private fun view(player: Player): InventoryView = views.getOrPut(player.uniqueId) {
        // SimpleInventoryViewMock lacks countSlots; InventoryViewMock.getItem also
        // omits convertSlot for the player's hotbar. Supply the real slot mapping.
        object : PlayerInventoryViewMock(player, server.createInventory(null, 9)) {
            override fun getItem(rawSlot: Int): ItemStack? =
                getInventory(rawSlot)?.getItem(convertSlot(rawSlot))

            override fun setItem(rawSlot: Int, item: ItemStack?) {
                getInventory(rawSlot)?.setItem(convertSlot(rawSlot), item)
            }
        }
    }

    private fun rawSlot(player: Player, storageSlot: Int = 0): Int {
        val view = view(player)
        return (0 until view.countSlots()).first { view.getInventory(it) == player.inventory && view.convertSlot(it) == storageSlot }
    }

    private fun click(player: Player, action: InventoryAction = InventoryAction.PICKUP_FROM_BUNDLE, change: () -> Unit): InventoryClickEvent {
        val event = InventoryClickEvent(view(player), InventoryType.SlotType.QUICKBAR, rawSlot(player), ClickType.RIGHT, action)
        server.pluginManager.callEvent(event)
        if (!event.isCancelled) change()
        return event
    }

    private fun withdrawOne(player: Player): InventoryClickEvent = click(player) {
        val item = player.inventory.getItem(0)!!.clone()
        val contents = bundleItems(item).map { it.clone() }.toMutableList()
        val extracted = contents.first().clone().apply { amount = 1 }
        contents[0].amount--
        item.itemMeta = (item.itemMeta as BundleMeta).apply { setItems(contents.filter { it.amount > 0 }) }
        player.inventory.setItem(0, item)
        val oldCursor = player.itemOnCursor
        player.setItemOnCursor(if (oldCursor.type.isAir) extracted else oldCursor.clone().apply { amount++ })
    }

    private fun depositCursor(player: Player): InventoryClickEvent = click(player, InventoryAction.PLACE_ALL_INTO_BUNDLE) {
        val item = player.inventory.getItem(0)!!.clone()
        val contents = bundleItems(item).map { it.clone() } + player.itemOnCursor.clone()
        item.itemMeta = (item.itemMeta as BundleMeta).apply { setItems(contents) }
        player.inventory.setItem(0, item)
        player.setItemOnCursor(empty())
    }

    private fun inventoryOffhandSwap(player: Player, rawSlot: Int = rawSlot(player)): InventoryClickEvent {
        val view = view(player)
        val slotType = if (view.getInventory(rawSlot) == player.inventory && view.convertSlot(rawSlot) in 0..8) {
            InventoryType.SlotType.QUICKBAR
        } else InventoryType.SlotType.CONTAINER
        val event = InventoryClickEvent(view, slotType, rawSlot,
            ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP)
        server.pluginManager.callEvent(event)
        if (!event.isCancelled) {
            val previous = view.getItem(rawSlot)?.clone()
            view.setItem(rawSlot, player.inventory.itemInOffHand.clone())
            player.inventory.setItemInOffHand(previous)
        }
        return event
    }

    private fun worldOffhandSwap(player: Player): PlayerSwapHandItemsEvent {
        val event = PlayerSwapHandItemsEvent(player,
            player.inventory.itemInOffHand.clone(), player.inventory.itemInMainHand.clone())
        server.pluginManager.callEvent(event)
        if (!event.isCancelled) {
            player.inventory.setItemInMainHand(event.mainHandItem)
            player.inventory.setItemInOffHand(event.offHandItem)
        }
        return event
    }

    private fun assertItems(expected: List<ItemStack>, actual: List<ItemStack>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (a, b) ->
            assertEquals(a.amount, b.amount)
            assertTrue(a.isSimilar(b), "Nested item metadata must be preserved")
        }
    }

    @Test
    fun `bundle withdrawals by two players conserve ten items across cursors and the group`() {
        alice.inventory.setItem(0, bundle(ItemStack(Material.DIAMOND, 10)))
        groups.sync()
        assertFalse(withdrawOne(alice).isCancelled)
        assertTrue(withdrawOne(bob).isCancelled)
        assertEquals(0, count(bob.itemOnCursor))
        tick()
        assertFalse(withdrawOne(bob).isCancelled)
        tick()
        val total = bundleItems(game.inventory.itemAt(0)!!).sumOf { it.amount } + count(alice.itemOnCursor) + count(bob.itemOnCursor)
        assertEquals(10, total)
        assertEquals(8, bundleItems(game.inventory.itemAt(0)!!).single().amount)
    }

    @Test
    fun `different concurrent deposits keep the rejected cursor intact and succeed on retry`() {
        alice.inventory.setItem(0, bundle())
        groups.sync()
        alice.setItemOnCursor(ItemStack(Material.DIAMOND))
        bob.setItemOnCursor(ItemStack(Material.EMERALD))
        assertFalse(depositCursor(alice).isCancelled)
        assertTrue(depositCursor(bob).isCancelled)
        assertEquals(Material.EMERALD, bob.itemOnCursor.type)
        tick()
        assertFalse(depositCursor(bob).isCancelled)
        tick()
        assertItems(listOf(ItemStack(Material.DIAMOND), ItemStack(Material.EMERALD)), bundleItems(game.inventory.itemAt(0)!!))
        assertEquals(0, count(alice.itemOnCursor) + count(bob.itemOnCursor))
    }

    @Test
    fun `two actions from the same player remain allowed before the next tick`() {
        alice.inventory.setItem(0, bundle(ItemStack(Material.DIAMOND, 10)))
        groups.sync()
        assertFalse(withdrawOne(alice).isCancelled)
        assertFalse(withdrawOne(alice).isCancelled)
        tick()
        assertEquals(8, bundleItems(bob.inventory.getItem(0)!!).single().amount)
        assertEquals(2, alice.itemOnCursor.amount)
    }

    @Test
    fun `right clicking bundles in air cannot eject the same contents twice`() {
        alice.inventory.setItem(0, bundle(namedDiamonds(10)))
        groups.sync()
        fun eject(player: Player): PlayerInteractEvent {
            val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, player.inventory.getItem(0),
                null, BlockFace.SELF, EquipmentSlot.HAND)
            // Paper may predict no block interaction in air while item use is still valid.
            event.setUseInteractedBlock(Event.Result.DENY)
            // Full dispatch reaches the pre-existing armor guard, but MockBukkit's
            // ItemTypeMock.getDefaultData(EQUIPPABLE) is unimplemented. Exercise the
            // real transaction handler directly for this air-use regression only.
            InventoryTransactions(plugin, groups).onInteract(event)
            if (event.useItemInHand() != Event.Result.DENY) {
                bundleItems(player.inventory.getItem(0)!!).forEach { player.world.dropItemNaturally(player.location, it) }
                player.inventory.setItem(0, bundle())
            }
            return event
        }
        assertNotEquals(Event.Result.DENY, eject(alice).useItemInHand())
        assertEquals(Event.Result.DENY, eject(bob).useItemInHand())
        tick()
        assertTrue(bundleItems(game.inventory.itemAt(0)!!).isEmpty())
        val drops = alice.world.entities.filterIsInstance<org.bukkit.entity.Item>().map { it.itemStack }
        assertItems(listOf(namedDiamonds(10)), drops)
    }

    private fun place(player: Player, x: Int): BlockPlaceEvent {
        val item = player.inventory.getItem(0)!!.clone()
        val block = player.world.getBlockAt(x, 70, 0)
        val previous = block.state
        block.type = item.type
        val state = block.state as ShulkerBox
        val source = (item.itemMeta as BlockStateMeta).blockState as ShulkerBox
        state.inventory.contents = source.inventory.contents.map { it?.clone() }.toTypedArray()
        // BlockMock.getState() is the live state. Calling update() would recreate its
        // tile inventory, unlike the vanilla placement step being modelled here.
        val event = BlockPlaceEvent(block, previous, block.getRelative(BlockFace.DOWN), item, player, true, EquipmentSlot.HAND)
        server.pluginManager.callEvent(event)
        if (event.isCancelled) previous.update(true, false) else player.inventory.setItem(0, null)
        return event
    }

    @Test
    fun `only one filled shulker can be placed from the same shared item`() {
        alice.inventory.setItem(0, shulker(namedDiamonds(10)))
        groups.sync()
        assertFalse(place(alice, 10).isCancelled)
        assertTrue(place(bob, 11).isCancelled)
        tick()
        assertNull(game.inventory.itemAt(0))
        assertNull(bob.inventory.getItem(0))
        val contents = (alice.world.getBlockAt(10, 70, 0).state as ShulkerBox).inventory.contents.filterNotNull()
        assertItems(listOf(namedDiamonds(10)), contents)
        assertEquals(Material.AIR, bob.world.getBlockAt(11, 70, 0).type)
    }

    @Test
    fun `shulker metadata changes and an enclosed bundle survive synchronization and reload`() {
        val expected = listOf(namedDiamonds(37), bundle(namedDiamonds(9), ItemStack(Material.EMERALD, 2)))
        alice.inventory.setItem(0, shulker(*expected.toTypedArray()))
        groups.sync()
        assertItems(expected, shulkerItems(bob.inventory.getItem(0)!!))
        groups.saveAll()
        val restored = InventoryGroups(plugin).also { it.load(); it.onJoin(bob) }
        assertItems(expected, shulkerItems(restored.groupOf(bob)!!.inventory.itemAt(0)!!))
        assertItems(expected, shulkerItems(bob.inventory.getItem(0)!!))
    }

    @Test
    fun `bundle contents and custom metadata survive synchronization and reload`() {
        val expected = listOf(namedDiamonds(11), ItemStack(Material.EMERALD, 6))
        alice.inventory.setItem(0, bundle(*expected.toTypedArray()))
        groups.sync()
        assertItems(expected, bundleItems(bob.inventory.getItem(0)!!))
        groups.saveAll()
        val restored = InventoryGroups(plugin).also { it.load(); it.onJoin(bob) }
        assertItems(expected, bundleItems(restored.groupOf(bob)!!.inventory.itemAt(0)!!))
        assertItems(expected, bundleItems(bob.inventory.getItem(0)!!))
    }

    @Test
    fun `a cancelled post-removal drop cannot restore an outdated bundle into the group`() {
        alice.inventory.setItem(0, bundle(ItemStack(Material.DIAMOND, 10)))
        groups.sync()
        withdrawOne(alice)
        val oldReplica = bob.inventory.getItem(0)!!.clone()
        bob.inventory.setItem(0, null) // Vanilla has removed the item before PlayerDropItemEvent.
        val dropped = bob.world.dropItemNaturally(bob.location, oldReplica.clone())
        val event = PlayerDropItemEvent(bob, dropped)
        server.pluginManager.callEvent(event)
        assertTrue(event.isCancelled)
        if (event.isCancelled) {
            dropped.remove()
            bob.inventory.setItem(0, oldReplica) // Vanilla's cancellation rollback.
        }
        groups.saveAll() // Even a save before the resync must ignore this stale replica.
        tick()
        assertEquals(9, bundleItems(bob.inventory.getItem(0)!!).single().amount)
        assertEquals(10, bundleItems(game.inventory.itemAt(0)!!).single().amount + alice.itemOnCursor.amount)
        assertFalse(dropped.isValid)
    }

    @Test
    fun `drag and offhand swap cannot bypass a pending bundle transaction`() {
        game.inventory.release(1)
        game.inventory.release(40)
        alice.inventory.setItem(1, null)
        alice.inventory.setItem(40, null)
        alice.inventory.setItem(0, bundle(ItemStack(Material.DIAMOND, 10)))
        groups.sync()
        withdrawOne(alice)
        bob.setItemOnCursor(ItemStack(Material.EMERALD))
        val drag = InventoryDragEvent(view(bob), empty(), bob.itemOnCursor.clone(), false,
            mapOf(rawSlot(bob, 1) to ItemStack(Material.EMERALD)))
        server.pluginManager.callEvent(drag)
        assertTrue(drag.isCancelled)
        val swap = PlayerSwapHandItemsEvent(bob, bob.inventory.itemInOffHand, bob.inventory.itemInMainHand)
        server.pluginManager.callEvent(swap)
        assertTrue(swap.isCancelled)
        tick()
        assertEquals(Material.EMERALD, bob.itemOnCursor.type)
        assertEquals(9, bundleItems(bob.inventory.getItem(0)!!).single().amount)
    }

    @Test
    fun `inventory F key cannot move a locked offhand barrier into the shared hotbar`() {
        alice.inventory.setItem(0, namedDiamonds(5))
        groups.sync()
        assertTrue(inventoryOffhandSwap(alice).isCancelled)
        tick()
        assertItems(listOf(namedDiamonds(5)), listOf(alice.inventory.getItem(0)!!))
        assertItems(listOf(namedDiamonds(5)), listOf(bob.inventory.getItem(0)!!))
        assertTrue(game.inventory.isLocked(40))
        assertEquals(Material.BARRIER, bob.inventory.itemInOffHand.type)
    }

    @Test
    fun `world F key cannot move a locked offhand barrier into the shared hotbar`() {
        alice.inventory.setItem(0, namedDiamonds(5))
        groups.sync()
        assertTrue(worldOffhandSwap(alice).isCancelled)
        tick()
        assertItems(listOf(namedDiamonds(5)), listOf(bob.inventory.getItem(0)!!))
        assertEquals(Material.BARRIER, bob.inventory.itemInOffHand.type)
    }

    @Test
    fun `inventory F key cannot move a locked offhand barrier into an empty unlocked slot`() {
        game.inventory.release(1)
        alice.inventory.setItem(1, null)
        groups.sync()
        assertTrue(inventoryOffhandSwap(alice, rawSlot(alice, 1)).isCancelled)
        tick()
        assertFalse(game.inventory.isLocked(1))
        assertNull(bob.inventory.getItem(1))
        assertEquals(Material.BARRIER, bob.inventory.itemInOffHand.type)
    }

    @Test
    fun `inventory F key cannot export an offhand barrier into an external container`() {
        view(alice).topInventory.setItem(0, namedDiamonds(5))
        assertTrue(inventoryOffhandSwap(alice, 0).isCancelled)
        tick()
        assertItems(listOf(namedDiamonds(5)), listOf(view(alice).topInventory.getItem(0)!!))
        assertEquals(Material.BARRIER, alice.inventory.itemInOffHand.type)
        assertTrue(game.inventory.isLocked(40))
    }

    @Test
    fun `inventory F key also protects a sealed offhand slot`() {
        game.inventory.release(40)
        val sealed = game.inventory.sealRandomSlot(SharedInventory.DeathInfo("Alice", "test", null)) {
            SealConditions.obtain(Material.EMERALD)
        }
        assertEquals(40, sealed)
        alice.inventory.setItem(0, namedDiamonds(5))
        groups.sync()
        assertTrue(inventoryOffhandSwap(alice).isCancelled)
        tick()
        assertItems(listOf(namedDiamonds(5)), listOf(bob.inventory.getItem(0)!!))
        assertEquals("obtain:EMERALD", SharedInventory.sealConditionOf(bob.inventory.itemInOffHand))
        assertFalse(SharedInventory.isSeal(bob.inventory.getItem(0)))
    }

    @Test
    fun `F key swaps between unlocked slots remain allowed in inventory and world`() {
        game.inventory.release(40)
        alice.inventory.setItem(0, namedDiamonds(5))
        alice.inventory.setItemInOffHand(ItemStack(Material.EMERALD, 3))
        groups.sync()
        assertFalse(inventoryOffhandSwap(alice).isCancelled)
        tick()
        assertEquals(Material.EMERALD, bob.inventory.getItem(0)?.type)
        assertEquals(3, bob.inventory.getItem(0)?.amount)
        assertItems(listOf(namedDiamonds(5)), listOf(bob.inventory.itemInOffHand))
        assertFalse(worldOffhandSwap(bob).isCancelled)
        tick()
        assertItems(listOf(namedDiamonds(5)), listOf(alice.inventory.getItem(0)!!))
        assertEquals(Material.EMERALD, alice.inventory.itemInOffHand.type)
        assertEquals(3, alice.inventory.itemInOffHand.amount)
    }

    @Test
    fun `inventory F key cannot bypass another members pending bundle edit`() {
        game.inventory.release(40)
        alice.inventory.setItemInOffHand(ItemStack(Material.EMERALD, 3))
        alice.inventory.setItem(0, bundle(namedDiamonds(10)))
        groups.sync()
        assertFalse(withdrawOne(alice).isCancelled)
        assertTrue(inventoryOffhandSwap(bob).isCancelled)
        tick()
        assertItems(listOf(namedDiamonds(9)), bundleItems(bob.inventory.getItem(0)!!))
        assertEquals(Material.EMERALD, bob.inventory.itemInOffHand.type)
        assertEquals(3, bob.inventory.itemInOffHand.amount)
        assertEquals(1, alice.itemOnCursor.amount)
    }

    @Test
    fun `other groups and nonparticipants are not blocked by a group transaction`() {
        val carol = player("Carol")
        val outsider = player("Outsider")
        val solo = groups.joinSolo(carol)
        alice.inventory.setItem(0, bundle(ItemStack(Material.DIAMOND, 10)))
        carol.inventory.setItem(0, bundle(ItemStack(Material.DIAMOND, 5)))
        groups.sync()
        assertFalse(withdrawOne(alice).isCancelled)
        assertFalse(withdrawOne(carol).isCancelled)
        assertFalse(click(outsider, InventoryAction.NOTHING) {}.isCancelled)
        tick()
        assertEquals(9, bundleItems(game.inventory.itemAt(0)!!).single().amount)
        assertEquals(4, bundleItems(solo.inventory.itemAt(0)!!).single().amount)
    }

    @Test
    fun `leaving while holding a shared bundle returns it to the group instead of exporting it`() {
        alice.inventory.setItem(0, bundle(namedDiamonds(10)))
        groups.sync()
        assertFalse(click(alice, InventoryAction.PICKUP_ALL) {
            alice.setItemOnCursor(alice.inventory.getItem(0)!!.clone())
            alice.inventory.setItem(0, null)
        }.isCancelled)
        groups.leave(alice)
        assertEquals(0, count(alice.itemOnCursor))
        assertNull(alice.inventory.getItem(0))
        assertItems(listOf(namedDiamonds(10)), bundleItems(bob.inventory.getItem(0)!!))
        assertItems(listOf(namedDiamonds(10)), bundleItems(game.inventory.itemAt(0)!!))
    }

    @Test
    fun `shutdown settles a shared cursor before writing group data`() {
        alice.inventory.setItem(0, shulker(namedDiamonds(10)))
        groups.sync()
        click(alice, InventoryAction.PICKUP_ALL) {
            alice.setItemOnCursor(alice.inventory.getItem(0)!!.clone())
            alice.inventory.setItem(0, null)
        }
        groups.shutdown()
        assertEquals(0, count(alice.itemOnCursor))
        val restored = InventoryGroups(plugin).also { it.load(); it.onJoin(bob) }
        assertItems(listOf(namedDiamonds(10)), shulkerItems(restored.groupOf(bob)!!.inventory.itemAt(0)!!))
    }

    @Test
    fun `a personal cursor is included in the pre-game inventory backup`() {
        val carol = player("Carol")
        carol.setItemOnCursor(bundle(namedDiamonds(12)))
        groups.joinSolo(carol)
        assertEquals(0, count(carol.itemOnCursor))
        groups.leave(carol)
        assertItems(listOf(namedDiamonds(12)), bundleItems(carol.inventory.getItem(0)!!))
        assertEquals(0, count(carol.itemOnCursor))
    }

    @Test
    fun `the last writer quitting and a stale member reconnecting retain the latest nested contents`() {
        game.inventory.release(1)
        alice.inventory.setItem(1, null)
        alice.inventory.setItem(0, bundle(namedDiamonds(10)))
        groups.sync()
        server.pluginManager.callEvent(PlayerQuitEvent(bob, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED))
        assertFalse(withdrawOne(alice).isCancelled)
        server.pluginManager.callEvent(PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED))
        assertEquals(10, bundleItems(game.inventory.itemAt(0)!!).single().amount + game.inventory.itemAt(1)!!.amount)
        assertEquals(10, bundleItems(bob.inventory.getItem(0)!!).single().amount) // Old disconnected replica.
        server.pluginManager.callEvent(PlayerJoinEvent(bob, Component.empty()))
        assertItems(listOf(namedDiamonds(9)), bundleItems(bob.inventory.getItem(0)!!))
        assertItems(listOf(namedDiamonds(1)), listOf(bob.inventory.getItem(1)!!))
        assertEquals(0, count(alice.itemOnCursor))
    }

    @Test
    fun `closing a view commits the preceding editor before vanilla returns the next cursor`() {
        game.inventory.release(1)
        alice.inventory.setItem(1, null)
        alice.inventory.setItem(0, bundle(namedDiamonds(10)))
        groups.sync()
        bob.setItemOnCursor(ItemStack(Material.EMERALD, 3))
        assertFalse(withdrawOne(alice).isCancelled)
        server.pluginManager.callEvent(InventoryCloseEvent(view(bob)))
        // The server returns carried items after the close event.
        bob.inventory.setItem(1, bob.itemOnCursor.clone())
        bob.setItemOnCursor(null)
        tick()
        assertItems(listOf(namedDiamonds(9)), bundleItems(game.inventory.itemAt(0)!!))
        assertEquals(Material.EMERALD, alice.inventory.getItem(1)?.type)
        assertEquals(3, alice.inventory.getItem(1)?.amount)
    }

    @Test
    fun `a death during another members edit drops the latest contents exactly once`() {
        alice.inventory.setItem(0, shulker(namedDiamonds(10)))
        groups.sync()
        assertFalse(click(alice, InventoryAction.PICKUP_ALL) {
            alice.setItemOnCursor(alice.inventory.getItem(0)!!.clone())
            alice.inventory.setItem(0, null)
        }.isCancelled)
        // The shared slot is already in Alice's cursor when Bob dies, before a sync tick.
        val death = PlayerDeathEvent(bob, DamageSource.builder(DamageType.GENERIC).build(), mutableListOf(),
            0, Component.text("Test death"), true)
        server.pluginManager.callEvent(death)
        assertTrue(death.keepInventory)
        assertTrue(death.drops.isEmpty())
        assertNull(game.inventory.itemAt(0))
        assertItems(listOf(namedDiamonds(10)), shulkerItems(alice.itemOnCursor))

        // When the cursor owner dies, its carried shulker is settled and dropped once.
        val ownerDeath = PlayerDeathEvent(alice, DamageSource.builder(DamageType.GENERIC).build(), mutableListOf(),
            0, Component.text("Test death"), true)
        server.pluginManager.callEvent(ownerDeath)
        assertEquals(1, ownerDeath.drops.size)
        assertItems(listOf(namedDiamonds(10)), shulkerItems(ownerDeath.drops.single()))
        assertEquals(0, count(alice.itemOnCursor))
        assertNull(bob.inventory.getItem(0))
    }

    @Test
    fun `one shared totem cannot revive two members before a synchronization tick`() {
        alice.inventory.setItem(0, ItemStack(Material.TOTEM_OF_UNDYING))
        groups.sync()
        val first = EntityResurrectEvent(alice, EquipmentSlot.HAND)
        server.pluginManager.callEvent(first)
        assertFalse(first.isCancelled)
        alice.inventory.setItem(0, null) // Vanilla consumes the totem after the event.
        val second = EntityResurrectEvent(bob, EquipmentSlot.HAND)
        server.pluginManager.callEvent(second)
        assertTrue(second.isCancelled)
        tick()
        assertNull(game.inventory.itemAt(0))
        assertNull(bob.inventory.getItem(0))
    }

    @Test
    fun `a valid totem still works while another member edits an unrelated bundle`() {
        game.inventory.release(40)
        alice.inventory.setItem(40, ItemStack(Material.TOTEM_OF_UNDYING))
        alice.inventory.setItem(0, bundle(namedDiamonds(10)))
        groups.sync()
        assertFalse(withdrawOne(alice).isCancelled)
        val resurrection = EntityResurrectEvent(bob, EquipmentSlot.OFF_HAND)
        server.pluginManager.callEvent(resurrection)
        assertFalse(resurrection.isCancelled)
        bob.inventory.setItem(40, null)
        tick()
        assertNull(game.inventory.itemAt(40))
        assertItems(listOf(namedDiamonds(9)), bundleItems(game.inventory.itemAt(0)!!))
        assertEquals(1, alice.itemOnCursor.amount)
    }
}
