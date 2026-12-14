package app.lanotify.lametric

/** Typed failures from [LaMetricClient] so callers can apply their own retry policy. */
sealed class LaMetricException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

    /** Host unreachable / timed out / TLS handshake failed. */
    class Unreachable(message: String, cause: Throwable? = null) :
        LaMetricException(message, cause)

    /** The device rejected the credentials (HTTP 401/403). */
    class AuthRequired(message: String) : LaMetricException(message)

    /**
     * The device refused a non-critical notification because the screensaver is
     * showing: "Only notifications with priority 'critical' are allowed in
     * current mode". Callers may retry with [Priority.CRITICAL].
     */
    class CriticalOnly(message: String) : LaMetricException(message)

    /** Any other non-success HTTP response. */
    class HttpError(val status: Int, val body: String) :
        LaMetricException("HTTP $status: $body")

    /** Response body could not be understood. */
    class Parse(message: String, cause: Throwable? = null) :
        LaMetricException(message, cause)
}
