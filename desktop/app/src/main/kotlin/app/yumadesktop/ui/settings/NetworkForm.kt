/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.network.DEFAULT_DNS_PROVIDER
import app.yumadesktop.network.dohUrl
import app.yumadesktop.network.proxyConfig
import app.yumadesktop.settings.CustomDnsUrlKey
import app.yumadesktop.settings.DnsOverHttpsProviderKey
import app.yumadesktop.settings.EnableDnsOverHttpsKey
import app.yumadesktop.settings.ProxyEnabledKey
import app.yumadesktop.settings.ProxyHostKey
import app.yumadesktop.settings.ProxyPasswordKey
import app.yumadesktop.settings.ProxyPortKey
import app.yumadesktop.settings.ProxyTypeKey
import app.yumadesktop.settings.ProxyUsernameKey
import java.net.Proxy

/** The network settings as typed. They are saved together, when the user presses Apply. */
data class NetworkForm(
    val proxyOn: Boolean = false,
    val type: String = Proxy.Type.HTTP.name,
    val host: String = "",
    val port: String = "",
    val username: String = "",
    val password: String = "",
    val dnsOn: Boolean = false,
    val provider: String = DEFAULT_DNS_PROVIDER,
    val customUrl: String = "",
) {
    /** The proxy is switched on but cannot be used as typed. */
    val proxyIncomplete: Boolean
        get() = proxyOn && proxyConfig(Proxy.Type.valueOf(type), host, port.toIntOrNull(), username, password) == null

    val dnsIncomplete: Boolean get() = dnsOn && dohUrl(provider, customUrl) == null

    fun writeTo(preferences: MutablePreferences) {
        preferences[ProxyEnabledKey] = proxyOn
        preferences[ProxyTypeKey] = type
        preferences[ProxyHostKey] = host.trim()
        val number = port.toIntOrNull()
        if (number == null) preferences.remove(ProxyPortKey) else preferences[ProxyPortKey] = number
        preferences[ProxyUsernameKey] = username.trim()
        preferences[ProxyPasswordKey] = password
        preferences[EnableDnsOverHttpsKey] = dnsOn
        preferences[DnsOverHttpsProviderKey] = provider
        preferences[CustomDnsUrlKey] = customUrl.trim()
    }

    /** The password never appears in text. */
    override fun toString() = "NetworkForm(proxyOn=$proxyOn, dnsOn=$dnsOn)"

    companion object {
        fun from(preferences: Preferences) =
            NetworkForm(
                proxyOn = preferences[ProxyEnabledKey] ?: false,
                type =
                    preferences[ProxyTypeKey]?.takeIf { it == Proxy.Type.SOCKS.name } ?: Proxy.Type.HTTP.name,
                host = preferences[ProxyHostKey].orEmpty(),
                port = preferences[ProxyPortKey]?.toString().orEmpty(),
                username = preferences[ProxyUsernameKey].orEmpty(),
                password = preferences[ProxyPasswordKey].orEmpty(),
                dnsOn = preferences[EnableDnsOverHttpsKey] ?: false,
                provider = preferences[DnsOverHttpsProviderKey] ?: DEFAULT_DNS_PROVIDER,
                customUrl = preferences[CustomDnsUrlKey].orEmpty(),
            )
    }
}
