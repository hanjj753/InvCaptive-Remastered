package com.github.monun.invcaptive.plugin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.io.File
import java.util.UUID
import kotlin.math.min

/**
 * 한 그룹의 참여자들이 공유하는 인벤토리.
 *
 * NMS 없이 Bukkit API만 사용한다. 서버가 기준(canonical) 인벤토리를 하나 들고 있고,
 * InventoryTransactions가 같은 그룹의 동시 변경을 이벤트에서 먼저 막는다.
 * 매 틱마다 (1) 허용된 편집자의 변경을 기준 인벤토리로 모으고(pull)
 * (2) 기준 인벤토리를 모든 플레이어에게 복제한다(push).
 *
 * 슬롯 번호는 Bukkit PlayerInventory 기준이다.
 * 0..35 = 일반 칸, 36..39 = 방어구(신발 -> 투구), 40 = 보조 손
 */
class SharedInventory(private val participants: () -> Collection<Player>) {
    companion object {
        const val SIZE = 41

        private val sealKey = NamespacedKey("invcaptive", "seal_condition")
        private val lockKey = NamespacedKey("invcaptive", "lock_item")

        fun isBarrier(item: ItemStack?): Boolean = item != null && item.type == Material.BARRIER
        fun isSeal(item: ItemStack?): Boolean = sealConditionOf(item) != null
        fun isLockItem(item: ItemStack?): Boolean = isBarrier(item) || isSeal(item)
        fun isTaggedLockItem(item: ItemStack?): Boolean = isSeal(item) ||
            (isBarrier(item) && item?.itemMeta?.persistentDataContainer?.has(lockKey, PersistentDataType.BYTE) == true)

        private fun barrierItem(): ItemStack = ItemStack(Material.BARRIER).apply {
            editMeta { it.persistentDataContainer.set(lockKey, PersistentDataType.BYTE, 1.toByte()) }
        }
        fun sealConditionOf(item: ItemStack?): String? {
            if (item == null || item.type != Material.STRUCTURE_VOID) return null
            return item.itemMeta?.persistentDataContainer?.get(sealKey, PersistentDataType.STRING)
        }
    }

    /** 봉인의 원인이 된 사망 정보 (Lore 에 표시) */
    data class DeathInfo(val playerName: String, val time: String, val message: Component?)

    private val slots = arrayOfNulls<ItemStack>(SIZE)

    // Vanilla finishes an action after its Bukkit event returns. Until the next commit,
    // only that player may write the group's replicated inventories.
    private var editor: UUID? = null
    private val awaitingRollback = mutableSetOf<UUID>()

    fun beginInteraction(player: Player): Boolean {
        if (!active) return true
        if (player.uniqueId in awaitingRollback) return false
        val current = editor
        if (current != null && current != player.uniqueId) return false
        editor = player.uniqueId
        return true
    }

    fun markCancelledInteraction(player: Player): Boolean = awaitingRollback.add(player.uniqueId)

    fun finishCancelledInteraction(player: Player) {
        awaitingRollback.remove(player.uniqueId)
        applyTo(player)
    }

    fun forgetInteraction(player: Player) {
        awaitingRollback.remove(player.uniqueId)
        if (editor == player.uniqueId) editor = null
    }

    /** Non-cancellable lifecycle changes run after the preceding action has finished. */
    fun beginLifecycleChange(player: Player) {
        sync()
        finishCancelledInteraction(player)
        editor = player.uniqueId
    }

    /** A stopped group keeps its progress and can be resumed without resetting. */
    var active: Boolean = false
        private set

    var started: Boolean = false
        private set

    fun start() {
        if (!started) {
            captive()
        } else {
            active = true
            push(participants())
        }
    }

    /** 해당 칸이 아직 장벽이나 봉인으로 잠겨 있는지 */
    fun isLocked(slot: Int): Boolean = slot in 0 until SIZE && isLockItem(slots[slot])

    /** 해당 칸이 장벽으로 잠겨 있는지 (봉인은 해당 없음) */
    fun isBarrierSlot(slot: Int): Boolean = slot in 0 until SIZE && isBarrier(slots[slot])

    fun itemAt(slot: Int): ItemStack? = slots.getOrNull(slot)

    /** 봉인된 칸 -> 해제 조건 id */
    fun sealedSlots(): Map<Int, String> {
        val result = LinkedHashMap<Int, String>()
        for (i in 0 until SIZE) sealConditionOf(slots[i])?.let { result[i] = it }
        return result
    }

    /** 잠긴 칸을 뺀 공유 인벤토리에 해당 아이템이 있는지 */
    fun holds(type: Material): Boolean = slots.any { it != null && it.type == type && !isLockItem(it) }

    // ---------------------------------------------------------------- sync

    /** 매 틱 호출: 플레이어 변경 수집 후 전원에게 반영 */
    fun sync() {
        if (!active) return

        val players = participants()
        pull(players)
        push(players)
        editor = null
    }

    /**
     * 기준 인벤토리를 프로그램에서 직접 바꿀 때는 반드시 이 함수를 쓴다.
     * 먼저 아직 반영되지 않은 플레이어 변경을 수집하고, 바꾼 뒤 바로 전원에게 반영한다.
     */
    fun <T> mutate(action: () -> T): T {
        val players = participants()
        pull(players)
        val result = action()
        push(players)
        return result
    }

    /** 플레이어 인벤토리 -> 기준 인벤토리 */
    fun pull(players: Collection<Player>) {
        if (!active || players.isEmpty()) return

        val base = slots.copyOf()
        val claimed = BooleanArray(SIZE)

        for (player in players) {
            if (player.uniqueId in awaitingRollback) continue
            if (editor != null && player.uniqueId != editor) continue
            val inventory = player.inventory

            for (slot in 0 until SIZE) {
                val mine = inventory.getItem(slot).normalized()
                if (same(mine, base[slot])) continue

                if (!claimed[slot]) {
                    slots[slot] = mine?.clone()
                    claimed[slot] = true
                } else if (!same(mine, slots[slot])) {
                    // 같은 틱에 두 명 이상이 같은 칸을 서로 다르게 바꾼 경우
                    resolveConflict(player, base[slot], mine, slot)
                }
            }
        }
    }

    /** 기준 인벤토리 -> 플레이어 인벤토리 */
    fun push(players: Collection<Player>) {
        for (player in players) applyTo(player)
    }

    /** 접속 직후처럼 한 명에게만 기준 인벤토리를 덮어쓸 때 */
    fun applyTo(player: Player) {
        if (!active || player.uniqueId in awaitingRollback) return

        val inventory = player.inventory

        for (slot in 0 until SIZE) {
            val target = slots[slot]
            if (!same(inventory.getItem(slot).normalized(), target)) {
                inventory.setItem(slot, target?.clone())
            }
        }
    }

    /**
     * 이벤트 없이 인벤토리를 바꾸는 외부 코드에 대한 기존 충돌 처리.
     * 커서·월드로 이동한 내용물은 스냅샷만으로 복구할 수 없으므로 일반 플레이의
     * 동시 수정은 InventoryTransactions에서 이동 전에 차단한다.
     * - 빈 칸에 새 아이템을 넣은 경우: 그 아이템을 플레이어 위치에 드롭
     * - 같은 아이템을 더 주운 경우: 늘어난 만큼만 합치고 넘치면 드롭
     * - 그 외(꺼내기, 이동 등): 변경을 무시
     */
    private fun resolveConflict(player: Player, base: ItemStack?, mine: ItemStack?, slot: Int) {
        if (mine == null || isLockItem(mine)) return

        if (base == null) {
            drop(player, mine.clone())
            return
        }

        if (mine.isSimilar(base) && mine.amount > base.amount) {
            val extra = mine.amount - base.amount
            val current = slots[slot]

            if (current != null && current.isSimilar(base)) {
                val add = min(current.maxStackSize - current.amount, extra)
                current.amount += add
                if (extra > add) drop(player, base.clone().apply { amount = extra - add })
            } else {
                drop(player, base.clone().apply { amount = extra })
            }
        }
    }

    private fun drop(player: Player, item: ItemStack) {
        player.world.dropItemNaturally(player.location, item)
    }

    // ---------------------------------------------------------------- game rules

    /** Initialize a new game, or reset it after explicit administrator confirmation. */
    fun captive() {
        active = true
        started = true
        editor = null

        // 전부 덮어쓰므로 플레이어 변경을 먼저 수집(pull)할 필요가 없다
        for (i in 0 until SIZE) slots[i] = barrierItem()
        slots[0] = null

        val players = participants()
        push(players)

        for (player in players) player.updateInventory()
    }

    /**
     * Pause without destroying slots. The group manager restores personal inventories.
     */
    fun stop() {
        pull(participants())
        active = false
    }

    /** 해당 칸이 장벽이면 "새로운 인벤토리" 황금 사과로 바꾸고 true */
    fun release(slot: Int): Boolean = mutate {
        if (slot !in 0 until SIZE || !isBarrier(slots[slot])) {
            false
        } else {
            slots[slot] = releaseMarker()
            true
        }
    }

    /** 봉인 수가 (장벽이 아닌 칸 = 열린 칸 + 봉인된 칸)의 절반에 닿아 더 봉인하면 절반 이상이 되는지 */
    fun sealLimitReached(): Boolean {
        val pool = (0 until SIZE).count { !isBarrier(slots[it]) }
        return (sealedSlots().size + 1) * 2 >= pool
    }

    /**
     * 사망 페널티: 핫바 1번 칸(0)을 제외한 잠기지 않은 칸 하나를 골라 봉인한다. 봉인한 칸 번호(없으면 null).
     * 칸에 아이템이 남아 있으면 사라지므로, 사망 시 아이템을 먼저 꺼낸 뒤 호출해야 한다.
     */
    fun sealRandomSlot(death: DeathInfo, conditionId: (Set<String>) -> SealCondition?): Int? = mutate {
        val candidates = (1 until SIZE).filter { !isLockItem(slots[it]) }
        if (candidates.isEmpty()) return@mutate null

        val condition = conditionId(sealedSlots().values.toSet()) ?: return@mutate null
        val slot = candidates.random()

        slots[slot] = sealItem(condition, death)
        slot
    }

    /** 봉인된 칸을 "새로운 인벤토리" 황금 사과로 바꾼다. 봉인 칸이 아니면 false */
    fun unseal(slot: Int): Boolean = mutate {
        if (slot in 0 until SIZE && isSeal(slots[slot])) {
            slots[slot] = releaseMarker()
            true
        } else {
            false
        }
    }

    private fun sealItem(condition: SealCondition, death: DeathInfo): ItemStack = ItemStack(Material.STRUCTURE_VOID).apply {
        editMeta { meta ->
            meta.displayName(Component.text("봉인된 인벤토리", NamedTextColor.DARK_RED).decoration(TextDecoration.ITALIC, false))
            val lore = ArrayList<Component>()
            lore += (death.message ?: Component.text("${death.playerName}이(가) 죽었습니다."))
                .colorIfAbsent(NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false)
            lore += Component.text(death.time, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
            lore += Component.empty()
            lore += Component.text("봉인 해제 조건", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
            lore += Component.text().append(condition.description.color(NamedTextColor.YELLOW))
                .decoration(TextDecoration.ITALIC, false).build()

            meta.lore(lore)
            meta.persistentDataContainer.set(sealKey, PersistentDataType.STRING, condition.id)
        }
    }

    /** 사망 시: 장벽을 제외한 모든 아이템을 꺼내 반환하고 기준 인벤토리에서 제거 */
    fun takeAllExceptBarriers(): List<ItemStack> = mutate {
        val taken = ArrayList<ItemStack>()

        for (i in 0 until SIZE) {
            val item = slots[i] ?: continue
            if (isLockItem(item)) continue

            taken += item
            slots[i] = null
        }

        taken
    }

    private fun releaseMarker(): ItemStack = ItemStack(Material.GOLDEN_APPLE).apply {
        editMeta { meta ->
            meta.displayName(Component.text("새로운 인벤토리", NamedTextColor.GOLD))
        }
    }

    // ---------------------------------------------------------------- persistence

    fun load(file: File) {
        if (!file.exists()) return

        val yaml = YamlConfiguration().apply { load(file) }

        editor = null
        awaitingRollback.clear()
        active = yaml.getBoolean("active", true)
        started = yaml.getBoolean("started", true)

        for (i in 0 until SIZE) {
            slots[i] = yaml.getItemStack("slots.$i").normalized()
            if (isBarrier(slots[i])) slots[i] = barrierItem()
        }
    }

    fun save(file: File) {
        mutate { } // 마지막 변경까지 수집

        val yaml = YamlConfiguration()

        yaml.set("active", active)
        yaml.set("started", started)

        for (i in 0 until SIZE) {
            slots[i]?.let { yaml.set("slots.$i", it) }
        }

        file.parentFile?.mkdirs()
        saveYamlAtomically(yaml, file)
    }

    // ---------------------------------------------------------------- helpers

    private fun ItemStack?.normalized(): ItemStack? {
        if (this == null || type.isAir || amount <= 0) return null
        return this
    }

    private fun same(a: ItemStack?, b: ItemStack?): Boolean {
        if (a == null || b == null) return a == null && b == null
        return a.amount == b.amount && a.isSimilar(b)
    }
}
