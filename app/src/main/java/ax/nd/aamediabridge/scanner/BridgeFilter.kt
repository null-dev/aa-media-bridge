package ax.nd.aamediabridge.scanner

import android.content.Intent
import android.content.pm.PackageManager
import ax.nd.aamediabridge.config.BridgeConfig
import ax.nd.aamediabridge.config.BridgeMode

object BridgeFilter {

    private const val OWN_PACKAGE = "ax.nd.aamediabridge"

    fun shouldBridge(packageName: String, config: BridgeConfig, pm: PackageManager): Boolean {
        if (packageName == OWN_PACKAGE) return false
        return when (config.mode) {
            BridgeMode.AUTO -> !hasAndroidAutoSupport(packageName, pm)
            BridgeMode.MANUAL -> packageName in config.manualAllowlist
        }
    }

    private fun hasAndroidAutoSupport(packageName: String, pm: PackageManager): Boolean {
        val intent = Intent("android.media.browse.MediaBrowserService").apply {
            setPackage(packageName)
        }
        val services = pm.queryIntentServices(intent, PackageManager.GET_RESOLVED_FILTER)
        return services.isNotEmpty()
    }
}
