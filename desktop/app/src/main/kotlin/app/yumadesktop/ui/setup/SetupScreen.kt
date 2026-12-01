/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/onboarding/OnboardingScreen.kt @ 525b6cf
 * Desktop: three steps (welcome and language, theme, optional sign-in). Android's permission and
 * community pages are left out.
 */
package app.yumadesktop.ui.setup

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.yumadesktop.account.SignInController
import app.yumadesktop.platform.Log
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.back_button_desc
import app.yumadesktop.resources.desktop_setup_sign_in_subtitle
import app.yumadesktop.resources.desktop_setup_sign_in_title
import app.yumadesktop.resources.desktop_setup_skip
import app.yumadesktop.resources.desktop_setup_theme_subtitle
import app.yumadesktop.resources.desktop_setup_welcome_subtitle
import app.yumadesktop.resources.desktop_unofficial
import app.yumadesktop.resources.next
import app.yumadesktop.resources.onboarding_customization_title
import app.yumadesktop.resources.onboarding_finish
import app.yumadesktop.resources.onboarding_welcome_title
import app.yumadesktop.resources.yuma_chill
import app.yumadesktop.settings.OnboardingCompletedKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.language.InAppLanguage
import app.yumadesktop.ui.settings.AccountSettings
import app.yumadesktop.ui.settings.LanguageSetting
import app.yumadesktop.ui.settings.SignInDialogs
import app.yumadesktop.ui.settings.ThemeChoices
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Shows [setup] on a first run until it is finished or skipped, then [app]. [needed] is what the
 * saved settings said when the app started.
 */
@Composable
fun FirstRun(
    settings: SettingsStore,
    needed: Boolean,
    setup: @Composable () -> Unit,
    app: @Composable () -> Unit,
) {
    if (!needed) {
        app()
        return
    }
    val done by remember(settings) { settings.observe(OnboardingCompletedKey, false) }.collectAsState(false)
    if (done) app() else setup()
}

/** Marks first-run setup as seen, so it does not come back. */
suspend fun finishSetup(settings: SettingsStore) {
    settings.set(OnboardingCompletedKey, true)
    Log.i("app", "First-run setup finished")
}

private const val STEPS = 3

/**
 * First-run setup (task 5.13): language, theme and an optional sign-in. Every choice is saved
 * as it is made, so leaving early loses nothing.
 */
@Composable
fun SetupScreen(
    theme: ThemeSettings,
    settings: SettingsStore,
    youTube: YouTubeSession? = null,
    signIn: SignInController? = null,
) {
    // Outside the language switch, so that choosing a language does not go back to the start.
    var step by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val finish: () -> Unit = { scope.launch { finishSetup(settings) } }

    InAppLanguage(theme.language) {
        YumaTheme(theme) {
            Surface(Modifier.fillMaxSize().testTag("setup")) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // Each step starts at its top.
                    key(step) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Column(Modifier.widthIn(max = 560.dp).testTag("setup-step-$step")) {
                                when (step) {
                                    0 -> Welcome(settings)
                                    1 -> Looks(settings)
                                    else -> SignInStep(youTube, signIn)
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            if (step == 0) {
                                Quiet(stringResource(Res.string.desktop_setup_skip), "setup-skip", finish)
                            } else {
                                Quiet(stringResource(Res.string.back_button_desc), "setup-back") { step-- }
                            }
                        }
                        Dots(step)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            val last = step == STEPS - 1
                            Button(
                                onClick = { if (last) finish() else step++ },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("setup-next"),
                            ) { Text(stringResource(if (last) Res.string.onboarding_finish else Res.string.next)) }
                        }
                    }
                }
            }
            // The sign-in questions (download the browser, problems).
            if (signIn != null) SignInDialogs(signIn)
        }
    }
}

@Composable
private fun Quiet(
    text: String,
    testTag: String,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag)) { Text(text) }
}

@Composable
private fun Dots(step: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(STEPS) {
            val color = if (it == step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
            Box(Modifier.size(8.dp).background(color, CircleShape))
        }
    }
}

@Composable
private fun Header(
    title: String,
    subtitle: String,
) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalYumaColors.current.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Welcome(settings: SettingsStore) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(Res.drawable.yuma_chill), contentDescription = null, modifier = Modifier.size(160.dp))
    }
    Header(stringResource(Res.string.onboarding_welcome_title), stringResource(Res.string.desktop_setup_welcome_subtitle))
    LanguageSetting(settings)
    Text(
        stringResource(Res.string.desktop_unofficial),
        style = MaterialTheme.typography.bodySmall,
        color = LocalYumaColors.current.textSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
    )
}

@Composable
private fun Looks(settings: SettingsStore) {
    Header(stringResource(Res.string.onboarding_customization_title), stringResource(Res.string.desktop_setup_theme_subtitle))
    ThemeChoices(settings)
}

@Composable
private fun SignInStep(
    youTube: YouTubeSession?,
    signIn: SignInController?,
) {
    Header(
        stringResource(Res.string.desktop_setup_sign_in_title),
        stringResource(Res.string.desktop_setup_sign_in_subtitle),
    )
    // Made a moment after the window; until then the step has only its text.
    if (youTube != null && signIn != null) AccountSettings(youTube, signIn)
}
