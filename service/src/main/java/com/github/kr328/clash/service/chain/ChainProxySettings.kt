package com.github.kr328.clash.service.chain

import android.content.Context
import com.github.kr328.clash.common.store.Store
import com.github.kr328.clash.common.store.asStoreProvider
import com.github.kr328.clash.service.PreferenceProvider

/**
 * User configuration for chain proxy (dialer-proxy).
 *
 * Persisted in the app-private multiprocess preferences shared between the
 * UI process and the background service process. Manual exit credentials
 * live only here on the device; they are never logged or uploaded.
 */
data class ChainProxySettings(
    val enabled: Boolean = false,
    /** Entry hop: name of a proxy or a proxy-group in the active profile. */
    val entry: String = "",
    /** True when the exit hop is a manually entered socks5/http proxy. */
    val manualExit: Boolean = false,
    /** Exit hop proxy name from the active profile (when [manualExit] is false). */
    val exitName: String = "",
    val manualType: String = "socks5",
    val manualName: String = "链式落地",
    val manualServer: String = "",
    val manualPort: Int = 1080,
    val manualUsername: String = "",
    val manualPassword: String = ""
)

class ChainProxyStore(context: Context) {
    private val store = Store(
        PreferenceProvider
            .createSharedPreferencesFromContext(context)
            .asStoreProvider()
    )

    private var enabled: Boolean by store.boolean("chain_enabled", false)
    private var entry: String by store.string("chain_entry", "")
    private var manualExit: Boolean by store.boolean("chain_manual_exit", false)
    private var exitName: String by store.string("chain_exit_name", "")
    private var manualType: String by store.string("chain_manual_type", "socks5")
    private var manualName: String by store.string("chain_manual_name", "链式落地")
    private var manualServer: String by store.string("chain_manual_server", "")
    private var manualPort: Int by store.int("chain_manual_port", 1080)
    private var manualUsername: String by store.string("chain_manual_username", "")
    private var manualPassword: String by store.string("chain_manual_password", "")

    fun load(): ChainProxySettings = ChainProxySettings(
        enabled = enabled,
        entry = entry,
        manualExit = manualExit,
        exitName = exitName,
        manualType = manualType,
        manualName = manualName,
        manualServer = manualServer,
        manualPort = manualPort,
        manualUsername = manualUsername,
        manualPassword = manualPassword
    )

    fun save(settings: ChainProxySettings) {
        enabled = settings.enabled
        entry = settings.entry
        manualExit = settings.manualExit
        exitName = settings.exitName
        manualType = settings.manualType
        manualName = settings.manualName
        manualServer = settings.manualServer
        manualPort = settings.manualPort
        manualUsername = settings.manualUsername
        manualPassword = settings.manualPassword
    }
}
