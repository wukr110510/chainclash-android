package com.github.kr328.clash.service.chain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

class ChainConfigTransformerTest {
    private val sample = """
        mixed-port: 7890
        mode: rule
        proxies:
          - name: entry-a
            type: ss
            server: entry.example.com
            port: 443
            cipher: aes-128-gcm
            password: entry-pass
          - name: "on"
            type: trojan
            server: on.example.com
            port: 443
            password: on-pass
          - name: exit-b
            type: socks5
            server: 203.0.113.10
            port: 1080
            username: user1
            password: pass1
        proxy-providers:
          provider1:
            type: http
            url: https://example.com/sub
            path: ./providers/provider1.yaml
            interval: 3600
        proxy-groups:
          - name: 入口组
            type: url-test
            proxies:
              - entry-a
              - "on"
            url: https://www.gstatic.com/generate_204
            interval: 300
          - name: 主策略
            type: select
            proxies:
              - 入口组
              - entry-a
              - exit-b
              - DIRECT
          - name: 入口子组
            type: select
            proxies:
              - entry-a
        rules:
          - MATCH,主策略
    """.trimIndent()

    @Suppress("UNCHECKED_CAST")
    private fun parse(yaml: String): Map<String, Any?> =
        Load(LoadSettings.builder().build()).loadFromString(yaml) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun entries(root: Map<String, Any?>, key: String): List<Map<String, Any?>> =
        (root[key] as List<*>).map { it as Map<String, Any?> }

    @Test
    fun cloneExitWithDialerProxyAndInjectChainGroup() {
        val out = ChainConfigTransformer.transform(
            sample,
            ChainProxySettings(enabled = true, entry = "入口组", exitName = "exit-b")
        )
        val root = parse(out)
        val proxies = entries(root, "proxies")
        val clone = proxies.single { it["name"] == "⛓ exit-b" }
        assertEquals("入口组", clone["dialer-proxy"])
        assertEquals("socks5", clone["type"])
        assertEquals("203.0.113.10", clone["server"])
        // Original exit untouched.
        val original = proxies.single { it["name"] == "exit-b" }
        assertFalse(original.containsKey("dialer-proxy"))
        // String-typed name "on" survives the round-trip as a string.
        assertTrue(proxies.any { it["name"] == "on" })

        val groups = entries(root, "proxy-groups")
        val chain = groups.single { it["name"] == ChainConfigTransformer.CHAIN_GROUP_NAME }
        assertEquals("select", chain["type"])
        assertEquals(listOf("⛓ exit-b"), chain["proxies"])

        // Main select group (which contains the entry group) offers the chain.
        val main = groups.single { it["name"] == "主策略" }
        assertTrue((main["proxies"] as List<*>).contains(ChainConfigTransformer.CHAIN_GROUP_NAME))
        // url-test entry group is not modified.
        val entryGroup = groups.single { it["name"] == "入口组" }
        assertFalse((entryGroup["proxies"] as List<*>).contains(ChainConfigTransformer.CHAIN_GROUP_NAME))
        // proxy-providers preserved.
        assertTrue(root.containsKey("proxy-providers"))
    }

    @Test
    fun chainNotInjectedIntoGroupsEntryCanSelect() {
        val yaml = """
            proxies:
              - {name: a, type: ss, server: a.example.com, port: 443, cipher: aes-128-gcm, password: p}
              - {name: b, type: ss, server: b.example.com, port: 443, cipher: aes-128-gcm, password: p}
            proxy-groups:
              - name: 入口组
                type: select
                proxies: [子组, a]
              - name: 子组
                type: select
                proxies: [a]
              - name: 主策略
                type: select
                proxies: [入口组, b]
            rules:
              - MATCH,主策略
        """.trimIndent()
        val out = ChainConfigTransformer.transform(
            yaml,
            ChainProxySettings(enabled = true, entry = "入口组", exitName = "b")
        )
        val groups = entries(parse(out), "proxy-groups")
        val chainName = ChainConfigTransformer.CHAIN_GROUP_NAME
        assertFalse((groups.single { it["name"] == "入口组" }["proxies"] as List<*>).contains(chainName))
        assertFalse((groups.single { it["name"] == "子组" }["proxies"] as List<*>).contains(chainName))
        assertTrue((groups.single { it["name"] == "主策略" }["proxies"] as List<*>).contains(chainName))
    }

    @Test
    fun manualSocks5Exit() {
        val out = ChainConfigTransformer.transform(
            sample,
            ChainProxySettings(
                enabled = true,
                entry = "entry-a",
                manualExit = true,
                manualType = "socks5",
                manualName = "家宽落地",
                manualServer = "198.51.100.20",
                manualPort = 10808,
                manualUsername = "u",
                manualPassword = "p"
            )
        )
        val proxies = entries(parse(out), "proxies")
        val clone = proxies.single { it["name"] == "⛓ 家宽落地" }
        assertEquals("socks5", clone["type"])
        assertEquals("198.51.100.20", clone["server"])
        assertEquals(10808, clone["port"])
        assertEquals("entry-a", clone["dialer-proxy"])
    }

    @Test
    fun rejectsEntryEqualsExit() {
        try {
            ChainConfigTransformer.transform(
                sample,
                ChainProxySettings(enabled = true, entry = "exit-b", exitName = "exit-b")
            )
            fail("expected ChainException")
        } catch (e: ChainConfigTransformer.ChainException) {
            assertTrue(e.message!!.contains("环路"))
        }
    }

    @Test
    fun rejectsEntryGroupContainingExit() {
        try {
            ChainConfigTransformer.transform(
                sample,
                ChainProxySettings(enabled = true, entry = "主策略", exitName = "exit-b")
            )
            fail("expected ChainException")
        } catch (e: ChainConfigTransformer.ChainException) {
            assertTrue(e.message!!.contains("环路"))
        }
    }

    @Test
    fun disabledSettingsDoNotTransform() {
        try {
            ChainConfigTransformer.transform(
                sample,
                ChainProxySettings(enabled = false, entry = "入口组", exitName = "exit-b")
            )
            fail("expected ChainException")
        } catch (e: ChainConfigTransformer.ChainException) {
            assertTrue(e.message!!.contains("未启用"))
        }
    }

    @Test
    fun parseNamesListsProxiesAndGroups() {
        val names = ChainConfigTransformer.parseNames(sample)
        assertEquals(listOf("entry-a", "on", "exit-b"), names.proxyNames)
        assertEquals(listOf("入口组", "主策略", "入口子组"), names.groupNames)
    }

    @Test
    fun mergeKeysAreResolved() {
        val yaml = """
            proxies:
              - &base
                name: a
                type: ss
                server: a.example.com
                port: 443
                cipher: aes-128-gcm
                password: p
              - <<: *base
                name: b
                server: b.example.com
            proxy-groups:
              - name: 主策略
                type: select
                proxies: [a, b]
            rules:
              - MATCH,主策略
        """.trimIndent()
        val out = ChainConfigTransformer.transform(
            yaml,
            ChainProxySettings(enabled = true, entry = "a", exitName = "b")
        )
        assertFalse(out.contains("<<"))
        val clone = entries(parse(out), "proxies").single { it["name"] == "⛓ b" }
        assertEquals("ss", clone["type"])
        assertEquals("b.example.com", clone["server"])
        assertEquals("a", clone["dialer-proxy"])
    }
}
