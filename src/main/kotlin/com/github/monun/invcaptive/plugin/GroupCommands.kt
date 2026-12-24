package com.github.monun.invcaptive.plugin

import io.papermc.paper.dialog.Dialog
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.action.DialogActionCallback
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin

class GroupCommands(private val plugin: JavaPlugin, private val groups: InventoryGroups) {
    private val confirmations = ResetConfirmations()
    private val selections = mutableMapOf<String, String>()

    private fun senderKey(sender: CommandSender): String =
        if (sender is Player) sender.uniqueId.toString() else "console:${sender.name}"

    fun selected(sender: CommandSender): InventoryGroup? =
        selections[senderKey(sender)]?.takeIf { sender.hasPermission("invcaptive.command") }?.let(groups::find)
            ?: (sender as? Player)?.let(groups::groupOf)
            ?: if (sender !is Player) groups.all().singleOrNull() else null

    private fun admin(sender: CommandSender): Boolean {
        if (sender.hasPermission("invcaptive.command")) return true
        message(sender, "이 명령어를 사용할 권한이 없습니다.", NamedTextColor.RED)
        return false
    }

    private fun target(sender: CommandSender, explicit: String? = null): InventoryGroup? {
        val game = explicit?.let(groups::find) ?: if (explicit == null) selected(sender) else null
        if (game == null) message(sender, "대상 그룹을 선택하세요. /invcaptive 또는 /invcaptive group select <그룹>", NamedTextColor.YELLOW)
        return game
    }

    /** Returns false for the remaining game/configuration commands handled by the plugin. */
    fun handle(sender: CommandSender, label: String, args: Array<out String>): Boolean {
        when (args.firstOrNull()?.lowercase()) {
            null, "join", "solo", "leave" -> {
                if (!sender.hasPermission("invcaptive.play")) {
                    message(sender, "참여 권한이 없습니다.", NamedTextColor.RED)
                    return true
                }
                val player = sender as? Player
                if (player == null) {
                    message(sender, "참여는 플레이어가 할 수 있습니다. 관리: /$label group <create|set|list|select>")
                    return true
                }
                when (args.firstOrNull()?.lowercase()) {
                    null -> choose(player)
                    "join" -> {
                        val id = args.getOrNull(1)
                        if (id == null) choose(player) else safely(player) {
                            val game = groups.join(player, id)
                            selections.remove(senderKey(player))
                            message(player, "[${game.id}] 그룹에 참여했습니다. 기존 진행도는 유지됩니다.")
                        }
                    }
                    "solo" -> safely(player) {
                        groups.joinSolo(player)
                        selections.remove(senderKey(player))
                        message(player, "1인 그룹에 참여했습니다. 기존 1인 그룹이 있으면 이어서 진행합니다.")
                    }
                    "leave" -> {
                        groups.leave(player)
                        selections.remove(senderKey(player))
                        message(player, "그룹에서 나왔습니다. 참여 전 개인 인벤토리를 복원했습니다.")
                    }
                }
            }
            "group" -> if (admin(sender)) handleGroup(sender, label, args.drop(1))
            "reset" -> if (admin(sender)) {
                val confirm = args.getOrNull(1).equals("confirm", true)
                val explicit = args.getOrNull(if (confirm) 2 else 1)
                val game = target(sender, explicit) ?: return true
                val key = senderKey(sender)
                if (confirm) {
                    if (!confirmations.confirm(key, game.id, game.revision)) {
                        message(sender, "확인이 만료되었거나 대상 그룹이 바뀌었습니다. /$label reset ${game.id} 부터 다시 입력하세요.", NamedTextColor.YELLOW)
                    } else {
                        groups.reset(game)
                        message(sender, "[${game.id}] 인벤토리, 잠금·봉인, 블록 기록을 초기화했습니다.")
                    }
                } else {
                    confirmations.request(key, game.id, game.revision)
                    sender.sendMessage(Component.text("[${game.id}]의 모든 공유 아이템과 진행도를 초기화할까요? 30초 안에 /$label reset confirm ${game.id}", NamedTextColor.RED)
                        .clickEvent(ClickEvent.runCommand("/$label reset confirm ${game.id}")))
                }
            }
            "stop" -> if (admin(sender)) {
                val game = target(sender, args.getOrNull(1)) ?: return true
                groups.stop(game)
                message(sender, "[${game.id}] 공유를 일시 중지하고 개인 인벤토리를 복원했습니다. 다시 참여하면 이어서 진행합니다.")
            }
            else -> return false
        }
        return true
    }

    private fun handleGroup(sender: CommandSender, label: String, args: List<String>) {
        when (args.firstOrNull()?.lowercase()) {
            null, "list" -> {
                if (groups.all().isEmpty()) message(sender, "등록된 그룹이 없습니다. /$label group set <그룹> <이름...> 또는 /$label solo")
                for (game in groups.all()) {
                    val names = groups.roster.members(game.id).joinToString(", ").ifEmpty { "누구나 참여 가능" }
                    message(sender, "[${game.id}] $names · ${if (game.inventory.active) "진행 중" else "대기/일시 중지"}")
                }
            }
            "create", "set", "open" -> safely(sender) {
                val id = args.getOrNull(1) ?: throw IllegalArgumentException("사용법: /$label group set <그룹> <플레이어 이름...>")
                val names = if (args[0].equals("set", true)) args.drop(2).also {
                    require(it.isNotEmpty()) { "등록할 플레이어 이름을 입력하세요. 공개 그룹은 group open <그룹>입니다." }
                } else emptyList()
                if (args[0].equals("create", true)) require(groups.find(id) == null) { "이미 있는 그룹입니다. group set 또는 group open을 사용하세요." }
                groups.configure(id, names)
                message(sender, "[$id] 그룹 설정을 저장했습니다. ${if (names.isEmpty()) "누구나" else names.joinToString(", ")} /invcaptive에서 선택해 참여할 수 있습니다.")
            }
            "select" -> {
                val game = args.getOrNull(1)?.let(groups::find)
                if (game == null) message(sender, "그룹 이름을 확인하세요. /$label group list", NamedTextColor.YELLOW)
                else {
                    selections[senderKey(sender)] = game.id
                    message(sender, "관리 대상: [${game.id}]. blocks, list, reset, stop 명령에 적용됩니다. 실제 참여 그룹은 바뀌지 않습니다.")
                }
            }
            else -> message(sender, "사용법: /$label group <list|create|set|open|select>", NamedTextColor.YELLOW)
        }
    }

    private fun choose(player: Player) {
        val options = ClickCallback.Options.builder().build()
        fun button(text: String, action: () -> Unit): ActionButton = ActionButton.create(
            Component.text(text), null, 180,
            DialogAction.customClick(DialogActionCallback { _, audience ->
                if (audience is Player && audience.uniqueId == player.uniqueId) {
                    Bukkit.getScheduler().runTask(plugin, Runnable {
                        if (player.isOnline && player.hasPermission("invcaptive.play")) safely(player, action)
                    })
                }
            }, options)
        )
        val buttons = groups.choices(player).filterNot { it.id.startsWith("solo-") }.map { game ->
            button("${game.id}${if (groups.groupOf(player)?.id == game.id) " (현재 그룹)" else ""}") {
                groups.join(player, game.id)
                selections.remove(senderKey(player))
                message(player, "[${game.id}] 그룹에 참여했습니다. 기존 진행도는 유지됩니다.")
            }
        }.toMutableList()
        buttons += button("1인 그룹으로 플레이") {
            groups.joinSolo(player)
            selections.remove(senderKey(player))
            message(player, "1인 그룹에 참여했습니다. 기존 진행도는 유지됩니다.")
        }
        if (groups.groupOf(player) != null) buttons += button("참여 종료 · 개인 인벤토리 복원") {
            groups.leave(player)
            selections.remove(senderKey(player))
            message(player, "참여 전 개인 인벤토리를 복원했습니다.")
        }
        val base = DialogBase.builder(Component.text("공유 인벤토리 그룹 선택"))
            .body(listOf(DialogBody.plainMessage(Component.text("선택 전에는 현재 인벤토리가 유지됩니다. 처음 시작하는 그룹만 칸이 잠기며, 진행 중인 그룹은 그대로 이어집니다."), 380)))
            .pause(false).canCloseWithEscape(true).build()
        player.showDialog(Dialog.create { it.empty().base(base).type(DialogType.multiAction(buttons, null, 2)) })
    }

    fun completions(sender: CommandSender, args: Array<out String>): List<String>? {
        if (args.isEmpty()) return null
        val admin = sender.hasPermission("invcaptive.command")
        val ids = groups.all().map { it.id }
        val suggestions: List<String> = when (args[0].lowercase()) {
            "join" -> if (args.size == 2 && sender is Player) groups.choices(sender).map { it.id } else emptyList()
            "reset" -> if (!admin) emptyList() else when (args.size) {
                2 -> listOf("confirm") + ids
                3 -> if (args[1].equals("confirm", true)) ids else emptyList()
                else -> emptyList()
            }
            "stop" -> if (admin && args.size == 2) ids else emptyList()
            "group" -> if (!admin) emptyList() else when (args.size) {
                2 -> listOf("list", "create", "set", "open", "select")
                3 -> ids
                else -> if (args[1].equals("set", true)) Bukkit.getOnlinePlayers().map { it.name } else emptyList()
            }
            else -> return null
        }
        return suggestions.filter { it.startsWith(args.last(), true) }
    }

    private fun safely(sender: CommandSender, action: () -> Unit) {
        try { action() } catch (exception: IllegalArgumentException) {
            message(sender, exception.message ?: "입력을 확인하세요.", NamedTextColor.RED)
        }
    }

    private fun message(sender: CommandSender, text: String, color: NamedTextColor = NamedTextColor.GREEN) =
        sender.sendMessage(Component.text(text, color))
}
