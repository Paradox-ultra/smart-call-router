package com.paradox.smartcallrouter.domain.model

/** Matching Telecom's Bluetooth endpoint names to paired devices. Pure, so it is unit-tested. */
object BtNames {
    fun normalize(s: String): String =
        s.replace('’', '\'').replace(Regex("\\s+"), " ").trim().lowercase()

    /**
     * [index] maps normalised names (system name and user alias) to addresses.
     * Exact match first; then, if exactly one paired device's name contains the endpoint name or vice
     * versa (e.g. alias "Chinmay's Redmi Buds 5" vs endpoint "Redmi Buds 5"), use it. Ambiguity -> null.
     */
    fun match(endpointName: String, index: Map<String, String>): String? {
        val n = normalize(endpointName)
        if (n.isEmpty()) return null
        index[n]?.let { return it }
        val partial = index.filterKeys { it.contains(n) || n.contains(it) }.values.toSet()
        return partial.singleOrNull()
    }
}
