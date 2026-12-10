/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.APP_NAME
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.about_contributors
import app.yumadesktop.resources.close
import app.yumadesktop.resources.desktop_all_contributors
import app.yumadesktop.resources.desktop_author
import app.yumadesktop.resources.desktop_credits
import app.yumadesktop.resources.desktop_licence
import app.yumadesktop.resources.desktop_licence_missing
import app.yumadesktop.resources.desktop_licence_title
import app.yumadesktop.resources.desktop_open_source_parts
import app.yumadesktop.resources.desktop_read_licence
import app.yumadesktop.resources.desktop_source_code
import app.yumadesktop.resources.desktop_team
import app.yumadesktop.resources.desktop_translators
import app.yumadesktop.resources.desktop_unofficial
import app.yumadesktop.resources.desktop_version
import app.yumadesktop.resources.yuma_app_icon
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.update.UpdateChecker
import app.yumadesktop.ui.yds.SettingsGroup
import app.yumadesktop.ui.yds.SettingsGroupRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The version the build wrote into the app; null in tests. */
val appVersion: String? = System.getProperty("yuma.version")

/**
 * About (task 5.14): the version, what this app is and is not, its licence and source, and who
 * made what it is built from.
 */
@Composable
internal fun AboutSettings(
    version: String? = appVersion,
    settings: SettingsStore? = null,
    updates: UpdateChecker? = null,
) {
    val links = LocalUriHandler.current
    var reading by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Image(painterResource(Res.drawable.yuma_app_icon), contentDescription = null, modifier = Modifier.size(80.dp).testTag("about-icon"))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(APP_NAME, style = MaterialTheme.typography.headlineSmall)
            if (version != null) {
                Text(stringResource(Res.string.desktop_version, version), modifier = Modifier.testTag("about-version"))
            }
        }
    }
    Text(stringResource(Res.string.desktop_author), modifier = Modifier.padding(top = 12.dp).testTag("about-author"))
    Text(stringResource(Res.string.desktop_unofficial), modifier = Modifier.padding(top = 4.dp).testTag("about-unofficial"))

    if (settings != null && updates != null) UpdateSettings(settings, updates)

    SettingsSection(stringResource(Res.string.desktop_licence_title))
    Text(
        stringResource(Res.string.desktop_licence),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag("about-licence-notice"),
    )
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { reading = true }, modifier = Modifier.hand().testTag("about-licence")) {
            Text(stringResource(Res.string.desktop_read_licence))
        }
        OutlinedButton(onClick = { links.openUri(SOURCE_URL) }, modifier = Modifier.hand().testTag("about-source")) {
            Text(stringResource(Res.string.desktop_source_code))
        }
    }

    SettingsSection(stringResource(Res.string.desktop_credits))
    SettingsGroup(title = null) {
        for (credit in Credits) {
            SettingsGroupRow(
                title = "${credit.name} · ${credit.by}",
                description = stringResource(credit.what),
                onClick = { links.openUri(credit.url) },
                modifier = Modifier.hand().testTag("credit-${credit.name}"),
            )
        }
    }

    SettingsSection(stringResource(Res.string.desktop_team))
    People(YumaTeam, "team")

    SettingsSection(stringResource(Res.string.about_contributors))
    val contributors by produceState(emptyList<Person>()) { value = withContext(Dispatchers.IO) { AboutFiles.contributors() } }
    People(contributors, "contributor")
    Column {
        Link(stringResource(Res.string.desktop_all_contributors), CONTRIBUTORS_URL, "about-all-contributors")
        Link(stringResource(Res.string.desktop_translators), TRANSLATORS_URL, "about-translators")
    }

    SettingsSection(stringResource(Res.string.desktop_open_source_parts))
    for ((part, licence) in OpenSourceParts) {
        Column(Modifier.padding(vertical = 3.dp)) {
            Text(part, style = MaterialTheme.typography.bodyMedium)
            Hint(licence)
        }
    }

    if (reading) LicenceDialog { reading = false }
}

private fun Modifier.hand(): Modifier = pointerHoverIcon(PointerIcon.Hand)

/** Names that open their owner's page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun People(
    people: List<Person>,
    testTag: String,
) {
    val links = LocalUriHandler.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (person in people) {
            AssistChip(
                onClick = { links.openUri(person.url) },
                label = { Text(person.name) },
                modifier = Modifier.hand().testTag("$testTag-${person.name}"),
            )
        }
    }
}

@Composable
private fun Link(
    text: String,
    url: String,
    testTag: String,
) {
    val links = LocalUriHandler.current
    TextButton(onClick = { links.openUri(url) }, modifier = Modifier.hand().testTag(testTag)) { Text(text) }
}

/** The whole licence, line by line so that only what is in view is laid out. */
@Composable
private fun LicenceDialog(onDismiss: () -> Unit) {
    val missing = stringResource(Res.string.desktop_licence_missing)
    val lines by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) { AboutFiles.licence()?.lines() ?: listOf(missing) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.desktop_licence_title)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("licence-text")) {
                items(lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog-confirm")) {
                Text(stringResource(Res.string.close))
            }
        },
    )
}
