package com.github.monun.invcaptive.plugin

import java.util.Locale

/** Named groups and their admission lists. An empty list means an open group. */
class GroupRoster {
    private val groups = linkedMapOf<String, List<String>>()

    fun ids(): List<String> = groups.keys.toList()
    fun contains(id: String): Boolean = groups.containsKey(key(id))
    fun members(id: String): List<String> = groups[key(id)].orEmpty()

    fun create(id: String) {
        require(Regex("[a-zA-Z0-9_-]{1,64}").matches(id)) { "그룹 이름은 영문, 숫자, _, -로 1~64자까지 입력하세요." }
        groups.putIfAbsent(key(id), emptyList())
    }

    fun set(id: String, names: List<String>) {
        require(names.all { Regex("[a-zA-Z0-9_]{1,16}").matches(it) }) { "정확한 마인크래프트 플레이어 이름을 입력하세요." }
        create(id)
        groups[key(id)] = names.distinctBy(::key)
    }

    fun canJoin(id: String, name: String): Boolean =
        contains(id) && (members(id).isEmpty() || members(id).any { it.equals(name, ignoreCase = true) })

    companion object {
        fun key(value: String): String = value.lowercase(Locale.ROOT)
    }
}
