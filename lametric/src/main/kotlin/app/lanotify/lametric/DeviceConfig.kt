package app.lanotify.lametric

/** How the client talks to a LaMetric device. */
enum class Transport {
    /** HTTPS on :4343 with TLS 1.2 forced and a trust-all certificate manager. */
    HTTPS_TLS12_TRUST_ALL,

    /** Plain HTTP on :8080 (fallback where TLS does not work). */
    HTTP,
}

/**
 * Connection details for one LaMetric device.
 *
 * The token is opaque to this library: callers own its storage/encryption and
 * pass the decrypted value per call. It is deliberately excluded from
 * [toString] so logs never leak it.
 */
data class DeviceConfig(
    val host: String,
    val port: Int = 4343,
    val transport: Transport = Transport.HTTPS_TLS12_TRUST_ALL,
    val token: String,
) {
    init {
        require(host.isNotBlank()) { "host must not be blank" }
        require(port in 1..65535) { "port out of range: $port" }
        require(token.isNotBlank()) { "token must not be blank" }
    }

    val baseUrl: String = when (transport) {
        Transport.HTTPS_TLS12_TRUST_ALL -> "https://$host:$port"
        Transport.HTTP -> "http://$host:$port"
    }

    override fun toString(): String =
        "DeviceConfig(host=$host, port=$port, transport=$transport, token=<redacted>)"
}
