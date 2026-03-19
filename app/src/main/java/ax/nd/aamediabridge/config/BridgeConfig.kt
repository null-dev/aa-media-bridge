package ax.nd.aamediabridge.config

enum class BridgeMode {
    AUTO,
    MANUAL
}

data class BridgeConfig(
    val mode: BridgeMode = BridgeMode.AUTO,
    val manualAllowlist: Set<String> = emptySet()
)
