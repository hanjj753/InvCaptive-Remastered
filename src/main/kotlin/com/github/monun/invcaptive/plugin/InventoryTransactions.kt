package com.github.monun.invcaptive.plugin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.EntityPlaceEvent
import org.bukkit.event.entity.EntityResurrectEvent
import org.bukkit.event.entity.EntityShootBowEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerBucketEmptyEvent
import org.bukkit.event.player.PlayerBucketFillEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerItemDamageEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.plugin.java.JavaPlugin

/** Reject overlapping writers BEFORE vanilla moves items into cursors, containers or the world. */
class InventoryTransactions(private val plugin: JavaPlugin, private val groups: InventoryGroups) : Listener {
    private fun acquire(player: Player, event: Cancellable) {
        val game = groups.activeGroup(player) ?: return
        if (game.inventory.beginInteraction(player)) return

        event.isCancelled = true
        if (!game.inventory.markCancelledInteraction(player)) return
        player.sendActionBar(Component.text("다른 그룹원의 변경을 반영 중입니다. 다시 시도해주세요.", NamedTextColor.YELLOW))
        // A cancelled drop can be rolled back by vanilla AFTER this event. Do not overwrite
        // its slots/cursor inside the event, or pull its transient state into the group.
        plugin.server.scheduler.runTask(plugin, Runnable {
            if (player.isOnline && groups.activeGroup(player) === game) {
                game.inventory.finishCancelledInteraction(player)
                player.updateInventory()
            } else {
                game.inventory.forgetInteraction(player)
            }
        })
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onClick(event: InventoryClickEvent) {
        (event.whoClicked as? Player)?.let { acquire(it, event) }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onDrag(event: InventoryDragEvent) {
        val player = event.whoClicked as? Player ?: return
        if (groups.activeGroup(player) == null) return
        if (event.rawSlots.any { SharedInventory.isLockItem(event.view.getItem(it)) }) {
            event.isCancelled = true
            return
        }
        acquire(player, event)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onInteract(event: PlayerInteractEvent) {
        if (event.action.isRightClick) acquire(event.player, event)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onDrop(event: PlayerDropItemEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onSwap(event: PlayerSwapHandItemsEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onConsume(event: PlayerItemConsumeEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onDamage(event: PlayerItemDamageEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onPickup(event: EntityPickupItemEvent) {
        (event.entity as? Player)?.let { acquire(it, event) }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onShoot(event: EntityShootBowEvent) {
        (event.entity as? Player)?.let { acquire(it, event) }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onResurrect(event: EntityResurrectEvent) {
        val player = event.entity as? Player ?: return
        val game = groups.activeGroup(player) ?: return
        val hand = event.hand ?: return
        val expected = player.inventory.getItem(hand).clone()
        game.inventory.beginLifecycleChange(player)
        val current = player.inventory.getItem(hand)
        // Do not deny a valid life-saving totem just because another member was editing.
        // A stale replica of a totem that has already been consumed must not revive twice.
        if (expected.amount != current.amount || !expected.isSimilar(current)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onEntityPlace(event: EntityPlaceEvent) {
        event.player?.let { acquire(it, event) }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onEntityInteract(event: PlayerInteractEntityEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onEntityInteractAt(event: PlayerInteractAtEntityEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onBucketEmpty(event: PlayerBucketEmptyEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onBucketFill(event: PlayerBucketFillEvent) = acquire(event.player, event)

    @EventHandler(priority = EventPriority.LOWEST)
    fun onClose(event: InventoryCloseEvent) {
        val player = event.player as? Player ?: return
        if (groups.isSettling(player)) return
        groups.activeGroup(player)?.inventory?.beginLifecycleChange(player)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onDeath(event: PlayerDeathEvent) {
        groups.prepareInventoryChange(event.entity)
        groups.activeGroup(event.entity)?.inventory?.beginInteraction(event.entity)
    }
}
