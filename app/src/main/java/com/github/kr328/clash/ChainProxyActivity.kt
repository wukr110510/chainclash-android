package com.github.kr328.clash

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.github.kr328.clash.service.chain.ChainConfigTransformer
import com.github.kr328.clash.service.chain.ChainProxySettings
import com.github.kr328.clash.service.chain.ChainProxyStore
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.importedDir
import com.github.kr328.clash.service.util.sendOverrideChanged
import java.io.File

/**
 * Chain proxy settings page (ChainClash addition).
 *
 * Picks an entry hop (proxy or proxy-group from the active profile) and an
 * exit hop (profile proxy, or a manually entered socks5/http landing). On
 * save, settings persist in app-private storage and a reload broadcast makes
 * the running service regenerate the derived config immediately.
 */
class ChainProxyActivity : AppCompatActivity() {
    private lateinit var store: ChainProxyStore
    private var proxyNames: List<String> = emptyList()
    private var groupNames: List<String> = emptyList()
    private var profileConfig: File? = null

    private lateinit var enabledSwitch: Switch
    private lateinit var entrySpinner: Spinner
    private lateinit var exitSpinner: Spinner
    private lateinit var manualLayout: LinearLayout
    private lateinit var manualTypeSpinner: Spinner
    private lateinit var manualNameInput: EditText
    private lateinit var manualServerInput: EditText
    private lateinit var manualPortInput: EditText
    private lateinit var manualUsernameInput: EditText
    private lateinit var manualPasswordInput: EditText
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "链式代理"
        store = ChainProxyStore(this)
        loadProfileNames()
        buildUi()
        applySettings(store.load())
    }

    private fun loadProfileNames() {
        try {
            val uuid = ServiceStore(this).activeProfile ?: return
            val config = importedDir.resolve(uuid.toString())
                .resolve(ChainConfigTransformer.ORIGINAL_FILE_NAME)
            if (config.isFile) {
                profileConfig = config
                val names = ChainConfigTransformer.parseNames(config.readText())
                proxyNames = names.proxyNames
                groupNames = names.groupNames
            }
        } catch (e: Exception) {
            // Names stay empty; the page explains that a profile is needed.
        }
    }

    private fun entryOptions(): List<String> =
        groupNames.map { "策略组：$it" } + proxyNames.map { "节点：$it" }

    private fun entryValues(): List<String> = groupNames + proxyNames

    private fun exitOptions(): List<String> =
        proxyNames.map { "节点：$it" } + MANUAL_EXIT_LABEL

    private fun buildUi() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }

        fun label(text: String): TextView = TextView(this).apply {
            this.text = text
            textSize = 15f
            setPadding(0, dp(16), 0, dp(6))
        }

        fun hint(text: String): TextView = TextView(this).apply {
            this.text = text
            textSize = 13f
            alpha = 0.75f
            setPadding(0, dp(4), 0, dp(4))
        }

        fun input(hintText: String, numeric: Boolean = false, password: Boolean = false): EditText =
            EditText(this).apply {
                hint = hintText
                inputType = when {
                    password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    numeric -> InputType.TYPE_CLASS_NUMBER
                    else -> InputType.TYPE_CLASS_TEXT
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

        fun spinner(items: List<String>): Spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ChainProxyActivity,
                android.R.layout.simple_spinner_dropdown_item,
                items.ifEmpty { listOf("（当前配置为空，请先导入订阅）") }
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        root.addView(hint("流量路径：本机 → 入口 → 出口 → 目标。入口负责连通，出口决定最终 IP。"))
        root.addView(hint("保存后若 VPN 正在运行会自动重载配置；然后去「代理」页，把主策略组切到「${ChainConfigTransformer.CHAIN_GROUP_NAME}」即走链式。"))

        enabledSwitch = Switch(this).apply {
            text = "启用链式代理"
            textSize = 16f
            setPadding(0, dp(12), 0, dp(4))
        }
        root.addView(enabledSwitch)

        root.addView(label("入口（先连这一跳）"))
        entrySpinner = spinner(entryOptions())
        root.addView(entrySpinner)
        root.addView(hint("可选策略组（如自动测速组，入口会自动切换）或单个节点。"))

        root.addView(label("出口（最终落地）"))
        exitSpinner = spinner(exitOptions())
        root.addView(exitSpinner)
        root.addView(hint("可选当前配置里的节点，或手动填写 socks5/http 落地（如家宽静态 IP）。通过 proxy-providers 引入的节点不能直接做出口。"))

        manualLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        manualLayout.addView(label("手动出口类型"))
        manualTypeSpinner = spinner(listOf("socks5", "http"))
        manualLayout.addView(manualTypeSpinner)
        manualNameInput = input("出口名称，如：家宽落地")
        manualLayout.addView(manualNameInput)
        manualServerInput = input("服务器地址（IP 或域名）")
        manualLayout.addView(manualServerInput)
        manualPortInput = input("端口", numeric = true)
        manualLayout.addView(manualPortInput)
        manualUsernameInput = input("用户名（可空）")
        manualLayout.addView(manualUsernameInput)
        manualPasswordInput = input("密码（可空，仅保存在本机）", password = true)
        manualLayout.addView(manualPasswordInput)
        root.addView(manualLayout)

        exitSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                manualLayout.visibility =
                    if (position == proxyNames.size) View.VISIBLE else View.GONE
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        statusText = hint("")
        root.addView(statusText)

        val saveButton = Button(this).apply {
            text = "保存并应用"
            setOnClickListener { save() }
        }
        root.addView(saveButton)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun applySettings(settings: ChainProxySettings) {
        enabledSwitch.isChecked = settings.enabled

        val entryIndex = entryValues().indexOf(settings.entry)
        if (entryIndex >= 0) entrySpinner.setSelection(entryIndex)

        if (settings.manualExit) {
            exitSpinner.setSelection(proxyNames.size)
            manualLayout.visibility = View.VISIBLE
        } else {
            val exitIndex = proxyNames.indexOf(settings.exitName)
            if (exitIndex >= 0) exitSpinner.setSelection(exitIndex)
        }

        manualTypeSpinner.setSelection(if (settings.manualType == "http") 1 else 0)
        manualNameInput.setText(settings.manualName)
        manualServerInput.setText(settings.manualServer)
        manualPortInput.setText(settings.manualPort.toString())
        manualUsernameInput.setText(settings.manualUsername)
        manualPasswordInput.setText(settings.manualPassword)

        statusText.text = when {
            profileConfig == null -> "当前没有可用的订阅配置，请先在「配置」页导入并启用一个配置，再回来设置链式代理。"
            settings.enabled -> "当前已启用：入口「${settings.entry}」→ 出口「${if (settings.manualExit) settings.manualName else settings.exitName}」。"
            else -> "当前未启用。"
        }
    }

    private fun collectSettings(): ChainProxySettings {
        val entry = entryValues().getOrNull(entrySpinner.selectedItemPosition) ?: ""
        val manual = exitSpinner.selectedItemPosition == proxyNames.size
        return ChainProxySettings(
            enabled = enabledSwitch.isChecked,
            entry = entry,
            manualExit = manual,
            exitName = if (manual) "" else proxyNames.getOrNull(exitSpinner.selectedItemPosition) ?: "",
            manualType = if (manualTypeSpinner.selectedItemPosition == 1) "http" else "socks5",
            manualName = manualNameInput.text.toString().trim().ifEmpty { "链式落地" },
            manualServer = manualServerInput.text.toString().trim(),
            manualPort = manualPortInput.text.toString().trim().toIntOrNull() ?: 0,
            manualUsername = manualUsernameInput.text.toString(),
            manualPassword = manualPasswordInput.text.toString()
        )
    }

    private fun save() {
        val settings = collectSettings()
        if (settings.enabled) {
            val config = profileConfig
            if (config == null) {
                toast("请先导入并启用一个订阅配置，再启用链式代理")
                return
            }
            try {
                // Validate against the real profile before persisting, so
                // loop / missing-node errors surface here in Chinese.
                ChainConfigTransformer.transform(config.readText(), settings)
            } catch (e: ChainConfigTransformer.ChainException) {
                toast(e.message ?: "链式代理配置无效")
                return
            } catch (e: Exception) {
                toast("校验失败：${e.message}")
                return
            }
        }
        store.save(settings)
        // Reload the running service (if any) so the derived config is
        // regenerated and applied without restarting the VPN manually.
        sendOverrideChanged()
        toast(
            if (settings.enabled)
                "已保存并应用。去「代理」页把主策略组切到「${ChainConfigTransformer.CHAIN_GROUP_NAME}」"
            else
                "已关闭链式代理，配置已恢复原样"
        )
        applySettings(settings)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val MANUAL_EXIT_LABEL = "手动填写落地（socks5/http）"
    }
}
