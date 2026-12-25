package com.github.kr328.clash.service.chain

import android.content.Context
import com.github.kr328.clash.common.log.Log
import java.io.File

/**
 * Prepares the derived chain config inside a profile directory before the
 * core loads it. The Go core prefers `config.chain.yaml` over `config.yaml`
 * when present (see core load.go); both live in the same directory so
 * relative proxy-provider paths are unchanged.
 *
 * Called on every profile load, so a subscription update (which replaces
 * the whole profile directory) is followed by automatic regeneration from
 * the persisted [ChainProxySettings]. When chain proxy is disabled, or the
 * settings no longer match the updated profile, the derived file is removed
 * and the original config loads exactly as upstream.
 */
object ChainProxyManager {
    fun prepare(context: Context, profileDir: File) {
        val derived = profileDir.resolve(ChainConfigTransformer.DERIVED_FILE_NAME)
        try {
            val settings = ChainProxyStore(context).load()
            if (!settings.enabled) {
                derived.delete()
                return
            }
            val original = profileDir.resolve(ChainConfigTransformer.ORIGINAL_FILE_NAME)
            if (!original.isFile) {
                derived.delete()
                return
            }
            val yaml = ChainConfigTransformer.transform(original.readText(), settings)
            val temp = profileDir.resolve(ChainConfigTransformer.DERIVED_FILE_NAME + ".tmp")
            temp.writeText(yaml)
            if (!temp.renameTo(derived)) {
                derived.writeText(yaml)
                temp.delete()
            }
            Log.d("Chain proxy derived config generated")
        } catch (e: Exception) {
            // Never block the VPN on a stale chain setting (e.g. the entry
            // node disappeared after a subscription update): fall back to
            // the original profile and surface the reason in the log.
            Log.w("Chain proxy disabled for this load: ${e.message}", e)
            derived.delete()
        }
    }
}
