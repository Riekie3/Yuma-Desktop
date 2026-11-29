/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.network.CUSTOM_DNS_PROVIDER
import app.yumadesktop.network.DnsProviders
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_apply
import app.yumadesktop.resources.desktop_dns_custom
import app.yumadesktop.resources.desktop_dns_incomplete
import app.yumadesktop.resources.desktop_dns_with_proxy
import app.yumadesktop.resources.desktop_network
import app.yumadesktop.resources.desktop_network_saved
import app.yumadesktop.resources.desktop_proxy_incomplete
import app.yumadesktop.resources.desktop_proxy_note
import app.yumadesktop.resources.dns_custom_url
import app.yumadesktop.resources.dns_over_https
import app.yumadesktop.resources.dns_over_https_desc
import app.yumadesktop.resources.dns_provider
import app.yumadesktop.resources.enable_proxy
import app.yumadesktop.resources.internet_warning_proxy
import app.yumadesktop.resources.proxy_auth
import app.yumadesktop.resources.proxy_host
import app.yumadesktop.resources.proxy_password
import app.yumadesktop.resources.proxy_port
import app.yumadesktop.resources.proxy_type
import app.yumadesktop.resources.proxy_username
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.theme.LocalYumaColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.net.Proxy

/** Proxy and DNS-over-HTTPS. Nothing changes until Apply, so half-typed addresses are never used. */
@Composable
internal fun NetworkSettings(settings: SettingsStore) {
    var saved by remember(settings) { mutableStateOf<NetworkForm?>(null) }
    var typed by remember(settings) { mutableStateOf<NetworkForm?>(null) }
    var justSaved by remember { mutableStateOf(false) }
    LaunchedEffect(settings) {
        NetworkForm.from(settings.data.first()).let {
            saved = it
            typed = it
        }
    }
    val form = typed ?: return
    val scope = rememberCoroutineScope()

    fun change(next: NetworkForm) {
        typed = next
        justSaved = false
    }

    SettingsSection(stringResource(Res.string.desktop_network))
    ToggleRow(
        checked = form.proxyOn,
        title = stringResource(Res.string.enable_proxy),
        description = stringResource(Res.string.internet_warning_proxy),
        testTag = "setting-proxy",
    ) { change(form.copy(proxyOn = it)) }
    if (form.proxyOn) {
        ChipRow(
            title = stringResource(Res.string.proxy_type),
            choices = listOf(Proxy.Type.HTTP.name to "HTTP", Proxy.Type.SOCKS.name to "SOCKS5"),
            selected = form.type,
            testTag = "proxy-type",
        ) { change(form.copy(type = it)) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(form.host, stringResource(Res.string.proxy_host), "proxy-host", Modifier.weight(1f)) {
                change(form.copy(host = it))
            }
            Field(form.port, stringResource(Res.string.proxy_port), "proxy-port", Modifier.width(140.dp)) { text ->
                change(form.copy(port = text.filter(Char::isDigit).take(5)))
            }
        }
        Hint(stringResource(Res.string.proxy_auth))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(form.username, stringResource(Res.string.proxy_username), "proxy-username", Modifier.weight(1f)) {
                change(form.copy(username = it))
            }
            Field(
                form.password,
                stringResource(Res.string.proxy_password),
                "proxy-password",
                Modifier.weight(1f),
                secret = true,
            ) { change(form.copy(password = it)) }
        }
        Hint(stringResource(Res.string.desktop_proxy_note))
    }

    ToggleRow(
        checked = form.dnsOn,
        title = stringResource(Res.string.dns_over_https),
        description =
            stringResource(
                if (form.dnsOn && form.proxyOn) {
                    Res.string.desktop_dns_with_proxy
                } else {
                    Res.string.dns_over_https_desc
                },
            ),
        testTag = "setting-dns",
    ) { change(form.copy(dnsOn = it)) }
    if (form.dnsOn) {
        ChipRow(
            title = stringResource(Res.string.dns_provider),
            choices =
                DnsProviders.keys.map { it to it } +
                    (CUSTOM_DNS_PROVIDER to stringResource(Res.string.desktop_dns_custom)),
            selected = form.provider,
            testTag = "dns-provider",
        ) { change(form.copy(provider = it)) }
        if (form.provider == CUSTOM_DNS_PROVIDER) {
            Field(form.customUrl, stringResource(Res.string.dns_custom_url), "dns-url", Modifier.fillMaxWidth()) {
                change(form.copy(customUrl = it))
            }
        }
    }

    Row(
        Modifier.padding(top = 8.dp, bottom = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Button(
            enabled = form != saved,
            onClick = {
                scope.launch {
                    if (settings.edit(form::writeTo)) {
                        saved = form
                        justSaved = true
                    }
                }
            },
            modifier = Modifier.testTag("network-apply"),
        ) { Text(stringResource(Res.string.desktop_apply)) }
        val problem =
            when {
                form.proxyIncomplete -> Res.string.desktop_proxy_incomplete
                form.dnsIncomplete -> Res.string.desktop_dns_incomplete
                else -> null
            }
        if (problem != null || justSaved) {
            Text(
                stringResource(problem ?: Res.string.desktop_network_saved),
                style = MaterialTheme.typography.bodySmall,
                color = if (problem != null) MaterialTheme.colorScheme.error else LocalYumaColors.current.textSecondary,
                modifier = Modifier.testTag("network-status"),
            )
        }
    }
}
