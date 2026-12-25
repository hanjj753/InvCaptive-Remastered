package com.github.monun.invcaptive.plugin

import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

class InventoryGroup(val id: String, participants: () -> Collection<Player>) {
    val inventory = SharedInventory(participants)
    val blocks = BlockLog()
    var slotBlocks: Map<Material, Int> = emptyMap()
        internal set
    var revision = 0L
}

/** Owns persistent group progress, opt-in membership and pre-game personal inventories. */
class InventoryGroups(
    private val plugin: JavaPlugin,
    private val legacySlotAssignments: Map<Material, Int> = emptyMap(),
    private val createSlotAssignments: () -> Map<Material, Int> = { emptyMap() }
) {
    val roster = GroupRoster()
    private val games = linkedMapOf<String, InventoryGroup>()
    private val enrolled = linkedMapOf<UUID, String>()
    private val personal = linkedMapOf<UUID, Array<ItemStack?>>()
    private val applied = mutableMapOf<UUID, String>()
    private val settling = mutableSetOf<UUID>()
    private val indexFile get() = File(plugin.dataFolder, "groups.yml")
    private val personalFile get() = File(plugin.dataFolder, "personal-inventories.yml")

    fun all(): List<InventoryGroup> = games.values.toList()
    fun find(id: String): InventoryGroup? = games[GroupRoster.key(id)]
    fun groupOf(player: Player): InventoryGroup? = enrolled[player.uniqueId]?.let(::find)
    fun activeGroup(player: Player): InventoryGroup? = groupOf(player)?.takeIf { it.inventory.active }
    fun onlineMembers(game: InventoryGroup): List<Player> = Bukkit.getOnlinePlayers().filter {
        enrolled[it.uniqueId] == game.id && applied[it.uniqueId] == game.id
    }
    fun choices(player: Player): List<InventoryGroup> = all().filter { roster.canJoin(it.id, player.name) }

    private fun instantiate(id: String, restoring: Boolean = false): InventoryGroup = games.getOrPut(GroupRoster.key(id)) {
        val key = GroupRoster.key(id)
        InventoryGroup(key) { games[key]?.let(::onlineMembers).orEmpty() }.apply {
            if (!restoring) slotBlocks = createSlotAssignments().toMap()
        }
    }

    fun load() {
        plugin.dataFolder.mkdirs()
        if (indexFile.exists()) {
            val yaml = YamlConfiguration().apply { load(indexFile) }
            require(yaml.getInt("format", 1) == 1) { "지원하지 않는 groups.yml 형식입니다." }
            for (id in yaml.getConfigurationSection("groups")?.getKeys(false).orEmpty()) {
                roster.set(id, yaml.getStringList("groups.$id.members"))
                val game = instantiate(id, restoring = true)
                game.slotBlocks = loadSlotAssignments(game)
                game.inventory.load(File(groupFolder(game), "inventory.yml"))
                game.blocks.load(File(groupFolder(game), "broken-blocks.yml"))
                saveSlotAssignments(game)
            }
            for (uuid in yaml.getConfigurationSection("participants")?.getKeys(false).orEmpty()) {
                val id = yaml.getString("participants.$uuid") ?: continue
                val parsed = runCatching { UUID.fromString(uuid) }.getOrNull() ?: continue
                if (find(id) != null) enrolled[parsed] = GroupRoster.key(id)
            }
        } else {
            migrateLegacy()
        }
        if (personalFile.exists()) {
            val yaml = YamlConfiguration().apply { load(personalFile) }
            for (uuid in yaml.getKeys(false)) {
                val parsed = runCatching { UUID.fromString(uuid) }.getOrNull() ?: continue
                personal[parsed] = Array(SharedInventory.SIZE) { yaml.getItemStack("$uuid.slots.$it")?.clone() }
            }
        }
        saveIndex()
    }

    private fun migrateLegacy() {
        val oldInventory = File(plugin.dataFolder, "inventory.yml")
        if (!oldInventory.exists()) return
        val known = Bukkit.getOfflinePlayers().mapNotNull { player -> player.name?.let { player.uniqueId to it } } +
            Bukkit.getOnlinePlayers().map { it.uniqueId to it.name }
        roster.set("legacy", known.map { it.second }.distinctBy { GroupRoster.key(it) })
        val game = instantiate("legacy", restoring = true)
        game.slotBlocks = loadSlotAssignments(game)
        game.inventory.load(oldInventory)
        game.blocks.load(File(plugin.dataFolder, "broken-blocks.yml"))
        known.forEach { (uuid, _) -> enrolled[uuid] = game.id }
        // Keep the original files, and write the converted state before committing the new index.
        saveGame(game)
        plugin.logger.info("기존 진행도를 legacy 그룹으로 옮겼습니다. 원본 저장 파일은 유지됩니다.")
    }

    fun configure(id: String, names: List<String>) {
        require(!id.startsWith("solo-", ignoreCase = true) && (!id.equals("legacy", ignoreCase = true) || find(id) != null)) {
            "solo- 접두사와 legacy는 저장된 게임용으로 예약되어 있습니다."
        }
        sync()
        roster.set(id, names)
        val game = instantiate(id)
        game.revision++
        for (player in Bukkit.getOnlinePlayers()) {
            if (enrolled[player.uniqueId] == game.id && !roster.canJoin(game.id, player.name)) {
                prepareInventoryChange(player)
                enrolled.remove(player.uniqueId)
            }
        }
        saveIndex()
        reconcileAll()
        saveAll()
    }

    fun joinSolo(player: Player): InventoryGroup {
        val id = "solo-${player.uniqueId}"
        roster.set(id, listOf(player.name))
        instantiate(id)
        return join(player, id)
    }

    fun join(player: Player, id: String): InventoryGroup {
        val game = find(id) ?: throw IllegalArgumentException("존재하지 않는 그룹입니다.")
        require(roster.canJoin(game.id, player.name)) { "이 그룹에 등록된 플레이어가 아닙니다." }
        if (enrolled[player.uniqueId] == game.id && game.inventory.active && applied[player.uniqueId] == game.id) return game
        prepareInventoryChange(player)
        sync()
        enrolled[player.uniqueId]?.let(::find)?.let { it.revision++ }
        enrolled[player.uniqueId] = game.id
        game.revision++
        game.inventory.start()
        saveIndex()
        reconcileAll()
        saveAll()
        return game
    }

    fun leave(player: Player) {
        prepareInventoryChange(player)
        sync()
        enrolled.remove(player.uniqueId)?.let(::find)?.let { it.revision++ }
        saveIndex()
        reconcile(player)
        saveAll()
    }

    fun reset(game: InventoryGroup) {
        onlineMembers(game).forEach(::prepareInventoryChange)
        sync()
        game.inventory.captive()
        game.blocks.clear()
        game.revision++
        reconcileAll()
        saveAll()
    }

    fun stop(game: InventoryGroup) {
        onlineMembers(game).forEach(::prepareInventoryChange)
        sync()
        game.inventory.stop()
        game.revision++
        reconcileAll()
        saveAll()
    }

    fun onJoin(player: Player) {
        val game = groupOf(player)
        if (game != null && !roster.canJoin(game.id, player.name)) {
            enrolled.remove(player.uniqueId)
            saveIndex()
        }
        reconcile(player)
    }

    fun onQuit(player: Player) {
        val game = activeGroup(player)
        prepareInventoryChange(player)
        saveAll()
        game?.inventory?.forgetInteraction(player)
        applied.remove(player.uniqueId)
    }

    fun isSettling(player: Player): Boolean = player.uniqueId in settling

    /** Close crafting/container views and settle the cursor before changing ownership or saving shutdown. */
    fun prepareInventoryChange(player: Player) {
        if (!settling.add(player.uniqueId)) return
        try {
            val game = activeGroup(player)
            game?.inventory?.beginLifecycleChange(player)
            // Detach the carried item before closing so neither vanilla nor another close
            // handler can return it a second time or omit it from the ownership change.
            val carried = player.itemOnCursor.clone()
            player.setItemOnCursor(null)
            player.closeInventory()
            if (!carried.type.isAir && carried.amount > 0) {
                player.inventory.addItem(carried).values.forEach { player.world.dropItemNaturally(player.location, it) }
            }
            game?.inventory?.sync()
        } finally {
            settling.remove(player.uniqueId)
        }
    }

    fun shutdown() {
        Bukkit.getOnlinePlayers().filter { activeGroup(it) != null }.forEach(::prepareInventoryChange)
        sync()
        saveAll()
    }

    private fun reconcileAll() = Bukkit.getOnlinePlayers().forEach(::reconcile)

    private fun reconcile(player: Player) {
        val game = activeGroup(player)
        if (game == null) {
            personal[player.uniqueId]?.let { inventory ->
                for (slot in 0 until SharedInventory.SIZE) player.inventory.setItem(slot, inventory[slot]?.clone())
                player.saveData()
                personal.remove(player.uniqueId)
                savePersonal()
            }
            applied.remove(player.uniqueId)
        } else {
            if (!personal.containsKey(player.uniqueId)) {
                personal[player.uniqueId] = Array(SharedInventory.SIZE) { player.inventory.getItem(it)?.clone() }
                savePersonal() // Save the original inventory before replacing it.
            }
            applied[player.uniqueId] = game.id
            game.inventory.applyTo(player)
        }
    }

    fun sync() = all().forEach { it.inventory.sync() }

    fun saveAll() {
        all().forEach(::saveGame)
        savePersonal()
        saveIndex()
    }

    private fun groupFolder(game: InventoryGroup): File = File(plugin.dataFolder, "groups/${game.id}")

    private fun saveGame(game: InventoryGroup) {
        game.inventory.save(File(groupFolder(game), "inventory.yml"))
        game.blocks.save(File(groupFolder(game), "broken-blocks.yml"))
        saveSlotAssignments(game)
    }

    private fun loadSlotAssignments(game: InventoryGroup): Map<Material, Int> {
        val file = File(groupFolder(game), "slot-blocks.yml")
        // Older releases used one server-wide table. Freeze that table for existing
        // groups rather than silently changing the conditions of an ongoing game.
        if (!file.exists()) return legacySlotAssignments.toMap()
        val yaml = YamlConfiguration().apply { load(file) }
        require(yaml.getInt("format") == 1) { "지원하지 않는 블록 배정 형식입니다: $file" }
        val blocks = yaml.getStringList("blocks").map { name ->
            Material.matchMaterial(name)?.takeIf { it.isBlock && !it.isAir }
                ?: throw IllegalArgumentException("알 수 없는 해제 블록 '$name': $file")
        }
        require(blocks.size == SharedInventory.SIZE && blocks.distinct().size == SharedInventory.SIZE) {
            "해제 블록은 중복 없는 ${SharedInventory.SIZE}개여야 합니다: $file"
        }
        return blocks.mapIndexed { slot, type -> type to slot }.toMap()
    }

    private fun saveSlotAssignments(game: InventoryGroup) {
        if (game.slotBlocks.isEmpty()) return // A state-only manager may omit the allocation factory.
        require(game.slotBlocks.size == SharedInventory.SIZE &&
            game.slotBlocks.values.toSet() == (0 until SharedInventory.SIZE).toSet()) {
            "모든 슬롯에 해제 블록이 하나씩 있어야 합니다: ${game.id}"
        }
        val yaml = YamlConfiguration()
        yaml.set("format", 1)
        yaml.set("blocks", game.slotBlocks.entries.sortedBy { it.value }.map { it.key.name })
        saveYamlAtomically(yaml, File(groupFolder(game), "slot-blocks.yml"))
    }

    private fun saveIndex() {
        val yaml = YamlConfiguration()
        yaml.set("format", 1)
        for (game in all()) yaml.set("groups.${game.id}.members", roster.members(game.id))
        for ((uuid, group) in enrolled) yaml.set("participants.$uuid", group)
        saveYamlAtomically(yaml, indexFile)
    }

    private fun savePersonal() {
        val yaml = YamlConfiguration()
        for ((uuid, inventory) in personal) {
            yaml.createSection("$uuid.slots")
            for (slot in inventory.indices) inventory[slot]?.let { yaml.set("$uuid.slots.$slot", it) }
        }
        saveYamlAtomically(yaml, personalFile)
    }
}

internal fun saveYamlAtomically(yaml: YamlConfiguration, file: File) {
    val parent = file.absoluteFile.parentFile.also { it.mkdirs() }
    val temporary = Files.createTempFile(parent.toPath(), file.name, ".tmp")
    try {
        yaml.save(temporary.toFile())
        try {
            Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        Files.deleteIfExists(temporary)
    }
}
