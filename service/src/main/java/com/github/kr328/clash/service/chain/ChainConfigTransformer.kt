package com.github.kr328.clash.service.chain

import org.snakeyaml.engine.v2.api.Dump
import org.snakeyaml.engine.v2.api.DumpSettings
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.common.FlowStyle

/**
 * Pure config transformation for chain proxy support.
 *
 * Given the original profile YAML and the user's chain settings, produces a
 * derived YAML where:
 *  - the exit proxy is cloned (or created, for a manual socks5/http exit)
 *    with `dialer-proxy` pointing at the entry proxy / proxy-group, so
 *    traffic flows device -> entry -> exit -> target;
 *  - a select group [CHAIN_GROUP_NAME] containing the cloned exit is added;
 *  - that group is appended to every select group except the entry group
 *    and groups the entry can transitively select, so the user can switch
 *    a main group onto the chain without creating a dialer loop.
 *
 * The original profile file is never modified; the derived YAML is written
 * next to it as `config.chain.yaml` (see ChainProxyManager) so relative
 * proxy-provider paths keep resolving inside the same profile directory.
 */
object ChainConfigTransformer {
    const val CHAIN_GROUP_NAME = "⛓ 链式出口"
    const val DERIVED_FILE_NAME = "config.chain.yaml"
    const val ORIGINAL_FILE_NAME = "config.yaml"

    private val BUILTIN_NAMES = setOf("DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE", "GLOBAL")

    class ChainException(message: String) : Exception(message)

    data class ProfileNames(
        val proxyNames: List<String>,
        val groupNames: List<String>
    )

    /** Extract proxy and proxy-group names from a profile YAML, for the UI pickers. */
    fun parseNames(yaml: String): ProfileNames {
        val root = loadRoot(yaml)
        return ProfileNames(
            proxyNames = namedEntries(root["proxies"]).map { it.first },
            groupNames = namedEntries(root["proxy-groups"]).map { it.first }
        )
    }

    /**
     * Build the derived config YAML. Throws [ChainException] with a Chinese,
     * user-facing message when the settings cannot form a valid chain.
     */
    fun transform(yaml: String, settings: ChainProxySettings): String {
        if (!settings.enabled) {
            throw ChainException("链式代理未启用")
        }
        val root = deepCopy(loadRoot(yaml)) as MutableMap<String, Any?>

        val proxies = mutableEntries(root, "proxies")
        val groups = mutableEntries(root, "proxy-groups")
        val proxyByName = proxies.associateBy { it["name"] as String }
        val groupByName = groups.associateBy { it["name"] as String }
        val allNames = proxyByName.keys + groupByName.keys

        val entry = settings.entry.trim()
        if (entry.isEmpty()) {
            throw ChainException("请先选择入口节点或策略组")
        }
        if (entry in BUILTIN_NAMES) {
            throw ChainException("入口不能是 $entry，请选择一个节点或策略组")
        }
        if (entry !in allNames) {
            throw ChainException("入口「$entry」不在当前配置中，订阅可能已更新，请重新选择")
        }

        // Resolve the exit proxy definition (without dialer-proxy yet).
        val exitBase: MutableMap<String, Any?> = if (settings.manualExit) {
            manualExitProxy(settings, allNames)
        } else {
            val exitName = settings.exitName.trim()
            if (exitName.isEmpty()) {
                throw ChainException("请先选择出口节点")
            }
            if (exitName == entry) {
                throw ChainException("入口和出口不能是同一个节点，这样会形成环路")
            }
            val found = proxyByName[exitName]
                ?: throw ChainException(
                    "出口「$exitName」不在当前配置的节点列表中" +
                        "（通过 proxy-providers 引入的节点不能直接做出口，可改用手动填写落地）"
                )
            @Suppress("UNCHECKED_CAST")
            deepCopy(found) as MutableMap<String, Any?>
        }
        val exitDisplayName = exitBase["name"] as String

        // The entry must not be able to resolve back to the exit itself,
        // otherwise the exit would dial through itself.
        if (entry in groupByName && exitDisplayName in reachableMembers(entry, groupByName)) {
            throw ChainException(
                "入口策略组「$entry」包含出口「$exitDisplayName」，这样会形成环路，请换一个入口或出口"
            )
        }
        if (!settings.manualExit && entry == exitDisplayName) {
            throw ChainException("入口和出口不能是同一个节点，这样会形成环路")
        }

        // Clone the exit with dialer-proxy pointing at the entry.
        val cloneName = uniqueName("⛓ $exitDisplayName", allNames)
        val clone = LinkedHashMap<String, Any?>()
        clone["name"] = cloneName
        for ((key, value) in exitBase) {
            if (key != "name" && key != "dialer-proxy") {
                clone[key] = value
            }
        }
        clone["dialer-proxy"] = entry
        proxies.add(clone)

        // Chain group holding the cloned exit.
        val chainGroupName = uniqueName(CHAIN_GROUP_NAME, allNames + cloneName)
        val chainGroup = LinkedHashMap<String, Any?>()
        chainGroup["name"] = chainGroupName
        chainGroup["type"] = "select"
        chainGroup["proxies"] = mutableListOf<Any?>(cloneName)
        groups.add(chainGroup)

        // Offer the chain inside existing select groups, except the entry
        // group itself and groups the entry can transitively select:
        // putting the chain there would let the entry's dialer resolve back
        // into the chain and loop. Groups that merely contain the entry
        // (e.g. the main select group) are safe and are exactly where the
        // user needs to switch onto the chain.
        val entryReachable = if (entry in groupByName) {
            reachableMembers(entry, groupByName)
        } else {
            emptySet()
        }
        for (group in groups) {
            val name = group["name"] as String
            if (name == chainGroupName) continue
            if ((group["type"] as? String) != "select") continue
            if (name == entry || name in entryReachable) continue
            val members = (group["proxies"] as? MutableList<Any?>)
                ?: mutableListOf<Any?>().also { group["proxies"] = it }
            if (chainGroupName !in members) {
                members.add(chainGroupName)
            }
        }

        root["proxies"] = proxies
        root["proxy-groups"] = groups

        val dumpSettings = DumpSettings.builder()
            .setDefaultFlowStyle(FlowStyle.BLOCK)
            .build()
        return Dump(dumpSettings).dumpToString(root)
    }

    private fun manualExitProxy(
        settings: ChainProxySettings,
        existingNames: Set<String>
    ): MutableMap<String, Any?> {
        val type = settings.manualType.trim().lowercase()
        if (type != "socks5" && type != "http") {
            throw ChainException("手动出口只支持 socks5 或 http 类型")
        }
        val server = settings.manualServer.trim()
        if (server.isEmpty()) {
            throw ChainException("请填写手动出口的服务器地址")
        }
        if (settings.manualPort !in 1..65535) {
            throw ChainException("手动出口端口必须在 1-65535 之间")
        }
        val name = settings.manualName.trim().ifEmpty { "链式落地" }
        if (name in existingNames || name in BUILTIN_NAMES) {
            throw ChainException("手动出口名称「$name」与配置中已有节点或策略组重名，请换一个名称")
        }
        val proxy = LinkedHashMap<String, Any?>()
        proxy["name"] = name
        proxy["type"] = type
        proxy["server"] = server
        proxy["port"] = settings.manualPort
        if (settings.manualUsername.isNotEmpty()) {
            proxy["username"] = settings.manualUsername
        }
        if (settings.manualPassword.isNotEmpty()) {
            proxy["password"] = settings.manualPassword
        }
        if (type == "socks5") {
            proxy["udp"] = true
        }
        return proxy
    }

    /** All proxy/group names reachable from [groupName] through group membership. */
    private fun reachableMembers(
        groupName: String,
        groupByName: Map<String, MutableMap<String, Any?>>
    ): Set<String> {
        val seen = mutableSetOf<String>()
        val stack = ArrayDeque<String>()
        stack.add(groupName)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val group = groupByName[current] ?: continue
            val members = group["proxies"] as? List<*> ?: continue
            for (member in members) {
                val memberName = member as? String ?: continue
                if (seen.add(memberName) && memberName in groupByName) {
                    stack.add(memberName)
                }
            }
        }
        return seen
    }

    private fun uniqueName(base: String, taken: Set<String>): String {
        if (base !in taken) return base
        var index = 2
        while ("$base ($index)" in taken) index++
        return "$base ($index)"
    }

    private fun loadRoot(yaml: String): Map<String, Any?> {
        val loaded = try {
            Load(LoadSettings.builder().build()).loadFromString(yaml)
        } catch (e: Exception) {
            throw ChainException("配置 YAML 解析失败：${e.message}")
        }
        @Suppress("UNCHECKED_CAST")
        return loaded as? Map<String, Any?>
            ?: throw ChainException("配置 YAML 顶层不是映射，无法处理")
    }

    /** (name, entry) pairs for a proxies/proxy-groups list, skipping malformed items. */
    private fun namedEntries(value: Any?): List<Pair<String, Map<String, Any?>>> {
        val list = value as? List<*> ?: return emptyList()
        return list.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val map = item as? Map<String, Any?> ?: return@mapNotNull null
            val name = map["name"] as? String ?: return@mapNotNull null
            name to map
        }
    }

    /**
     * Mutable list of named entries from [root], resolving YAML merge keys so
     * anchored subscription configs survive the round-trip.
     */
    private fun mutableEntries(
        root: MutableMap<String, Any?>,
        key: String
    ): MutableList<MutableMap<String, Any?>> {
        val list = root[key] as? List<*> ?: return mutableListOf()
        val result = mutableListOf<MutableMap<String, Any?>>()
        for (item in list) {
            @Suppress("UNCHECKED_CAST")
            val map = item as? MutableMap<String, Any?> ?: continue
            resolveMergeKeys(map)
            if (map["name"] is String) {
                result.add(map)
            }
        }
        return result
    }

    private fun resolveMergeKeys(map: MutableMap<String, Any?>) {
        val merge = map.remove("<<") ?: return
        val sources: List<Map<*, *>> = when (merge) {
            is Map<*, *> -> listOf(merge)
            is List<*> -> merge.filterIsInstance<Map<*, *>>()
            else -> emptyList()
        }
        // Earlier sources win over later ones; explicit keys win over merged.
        for (source in sources.asReversed()) {
            for ((k, v) in source) {
                val key = k as? String ?: continue
                if (key !in map) {
                    map[key] = deepCopy(v)
                }
            }
        }
    }

    private fun deepCopy(value: Any?): Any? = when (value) {
        is Map<*, *> -> {
            val copy = LinkedHashMap<String, Any?>()
            for ((k, v) in value) {
                copy[k.toString()] = deepCopy(v)
            }
            copy
        }
        is List<*> -> value.map { deepCopy(it) }.toMutableList()
        else -> value
    }
}
