package tz.deadparrot.control

private val connectionAddressPattern =
    Regex("""^((?:[a-zA-Z][a-zA-Z0-9+.-]*://)?(?:\[[^]]+]|[^:/?#]+))(?::([0-9]+))?([/?#].*)?$""")

internal data class ConnectionAddress(val address: String, val port: String) {
    fun combined(): String? {
        val match = connectionAddressPattern.matchEntire(address.trim()) ?: return null
        if (match.groupValues[2].isNotEmpty()) return null
        val portText = port.trim()
        if (portText.isEmpty() || portText.any { it !in '0'..'9' } || portText.toIntOrNull() !in 1..65535) return null
        val combined = "${match.groupValues[1]}:$portText${match.groupValues[3]}"
        return try {
            ApiClient.normalizeBaseUrl(combined)
            combined
        } catch (_: ApiException) {
            null
        }
    }

    companion object {
        fun fromStored(value: String): ConnectionAddress {
            val stored = value.trim()
            val match = connectionAddressPattern.matchEntire(stored) ?: return ConnectionAddress(stored, "")
            val address = match.groupValues[1] + match.groupValues[3]
            val port = match.groupValues[2].ifEmpty {
                if (address.startsWith("https://", ignoreCase = true)) "443" else "80"
            }
            return ConnectionAddress(address, port)
        }
    }
}
