/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/ProxyUtils.kt and the DNS
 * providers in app/init/AppAsyncInitializer.kt @ 525b6cf. IP rotation is deliberately left out.
 */
package app.yumadesktop.network

import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.settings.CustomDnsUrlKey
import app.yumadesktop.settings.DnsOverHttpsProviderKey
import app.yumadesktop.settings.EnableDnsOverHttpsKey
import app.yumadesktop.settings.ProxyEnabledKey
import app.yumadesktop.settings.ProxyHostKey
import app.yumadesktop.settings.ProxyPasswordKey
import app.yumadesktop.settings.ProxyPortKey
import app.yumadesktop.settings.ProxyTypeKey
import app.yumadesktop.settings.ProxyUsernameKey
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Proxy

/** A proxy to send everything through. Its text form never shows the password. */
data class ProxyConfig(
    val type: Proxy.Type,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
) {
    override fun toString() = "$type proxy $host:$port" + if (username.isNotEmpty()) " with a user name" else ""
}

/** How the app reaches the internet. Both null: directly, with the computer's own DNS. */
data class NetworkConfig(
    val proxy: ProxyConfig? = null,
    /** DNS-over-HTTPS address. Not used with a proxy: the proxy looks up names itself. */
    val dohUrl: String? = null,
) {
    val isDirect: Boolean get() = proxy == null && dohUrl == null
}

/** The DNS-over-HTTPS services offered, by the names Android saves. */
val DnsProviders: Map<String, String> =
    linkedMapOf(
        "Cloudflare" to "https://cloudflare-dns.com/dns-query",
        "Google" to "https://dns.google/dns-query",
        "AdGuard" to "https://dns.adguard.com/dns-query",
        "Quad9" to "https://dns.quad9.net/dns-query",
    )
const val DEFAULT_DNS_PROVIDER = "Cloudflare"
const val CUSTOM_DNS_PROVIDER = "Custom"

/** A proxy needs a host and a port from 1 to 65535; anything else means "no proxy". */
fun proxyConfig(
    type: Proxy.Type,
    host: String,
    port: Int?,
    username: String,
    password: String,
): ProxyConfig? {
    val address = host.trim()
    if (address.isEmpty() || address.any { it.isWhitespace() || it == '/' } || port == null || port !in 1..65535) return null
    if (type == Proxy.Type.DIRECT) return null
    return ProxyConfig(type, address, port, username.trim(), password)
}

/** The DNS-over-HTTPS address for a saved choice, or null when the custom address is not usable. */
fun dohUrl(
    provider: String,
    customUrl: String,
): String? =
    if (provider == CUSTOM_DNS_PROVIDER) {
        customUrl.trim().takeIf { it.startsWith("https://") && it.toHttpUrlOrNull() != null }
    } else {
        DnsProviders[provider] ?: DnsProviders.getValue(DEFAULT_DNS_PROVIDER)
    }

fun networkConfig(preferences: Preferences): NetworkConfig {
    val proxy =
        if (preferences[ProxyEnabledKey] == true) {
            proxyConfig(
                type = Proxy.Type.entries.firstOrNull { it.name == preferences[ProxyTypeKey] } ?: Proxy.Type.HTTP,
                host = preferences[ProxyHostKey].orEmpty(),
                port = preferences[ProxyPortKey],
                username = preferences[ProxyUsernameKey].orEmpty(),
                password = preferences[ProxyPasswordKey].orEmpty(),
            )
        } else {
            null
        }
    val doh =
        if (preferences[EnableDnsOverHttpsKey] == true) {
            dohUrl(preferences[DnsOverHttpsProviderKey] ?: DEFAULT_DNS_PROVIDER, preferences[CustomDnsUrlKey].orEmpty())
        } else {
            null
        }
    return NetworkConfig(proxy, doh)
}
