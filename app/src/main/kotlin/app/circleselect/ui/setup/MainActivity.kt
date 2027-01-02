package app.circleselect.ui.setup

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import app.circleselect.core.search.ImageEngine
import app.circleselect.core.search.SearchUrls
import app.circleselect.core.search.TextEngine
import app.circleselect.search.SearchPrefs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.circleselect.CircleSelectApp
import app.circleselect.R
import app.circleselect.capture.CaptureService
import app.circleselect.core.models.ModelPack
import app.circleselect.core.models.ModelPacks
import app.circleselect.engine.ModelState
import app.circleselect.ui.theme.CircleSelectTheme
import kotlinx.coroutines.launch

/** Setup: how to open Circle Select, and the one-time model downloads. */
class MainActivity : ComponentActivity() {
    private val refresh = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as CircleSelectApp
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { refresh.intValue++ }
        }
        setContent {
            CircleSelectTheme {
                Surface(Modifier.fillMaxSize()) {
                    @Suppress("UNUSED_VARIABLE") val tick = refresh.intValue
                    SetupScreen(
                        a11yOn = isServiceOn(),
                        assistOn = isAssistant(),
                        onOpenA11y = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        onOpenAssist = { openAssistantSettings() },
                        app = app,
                    )
                }
            }
        }
    }

    private fun isServiceOn(): Boolean {
        if (CaptureService.instance != null) return true
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = ComponentName(this, CaptureService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun isAssistant(): Boolean {
        val rm = getSystemService(RoleManager::class.java) ?: return false
        return rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
    }

    private fun openAssistantSettings() {
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (i in intents) if (runCatching { startActivity(i) }.isSuccess) return
    }
}

@Composable
private fun SetupScreen(
    a11yOn: Boolean,
    assistOn: Boolean,
    onOpenA11y: () -> Unit,
    onOpenAssist: () -> Unit,
    app: CircleSelectApp,
) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.setup_subtitle), style = MaterialTheme.typography.bodyLarge)

        Text(stringResource(R.string.setup_open_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        StatusCard(
            title = stringResource(R.string.setup_a11y_title),
            body = stringResource(if (a11yOn) R.string.setup_a11y_on else R.string.setup_a11y_off),
            done = a11yOn,
            onAction = onOpenA11y,
        )
        StatusCard(
            title = stringResource(R.string.setup_assist_title),
            body = stringResource(if (assistOn) R.string.setup_assist_on else R.string.setup_assist_off),
            done = assistOn,
            onAction = onOpenAssist,
        )

        Text(stringResource(R.string.setup_models_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        Text(stringResource(R.string.setup_models_note), style = MaterialTheme.typography.bodyMedium)
        ModelCard(app, ModelPacks.TEXT, R.string.model_text_title, R.string.model_text_desc)
        ModelCard(app, ModelPacks.CUTOUT, R.string.model_cutout_title, R.string.model_cutout_desc)

        Text(stringResource(R.string.settings_search_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        SearchSettings(app.search)
    }
}

@Composable
private fun SearchSettings(prefs: SearchPrefs) {
    var text by remember { mutableStateOf(prefs.textEngine) }
    var custom by remember { mutableStateOf(prefs.customTemplate) }
    var image by remember { mutableStateOf(prefs.imageEngine) }
    var ask by remember { mutableStateOf(prefs.askBeforeImage) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Text(stringResource(R.string.settings_text_search), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            TextEngine.entries.forEach { e ->
                Choice(e.label, null, selected = text == e) { text = e; prefs.textEngine = e }
            }
            if (text == TextEngine.CUSTOM) {
                val bad = custom.isNotBlank() && !SearchUrls.isValidTemplate(custom)
                OutlinedTextField(
                    value = custom,
                    onValueChange = { custom = it; prefs.customTemplate = it },
                    label = { Text(stringResource(R.string.settings_custom_hint)) },
                    placeholder = { Text("https://example.com/search?q=%s") },
                    singleLine = true,
                    isError = bad,
                    supportingText = if (bad) ({ Text(stringResource(R.string.settings_custom_invalid)) }) else null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            Text(stringResource(R.string.settings_image_search), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
            ImageEngine.entries.forEach { e ->
                val note = if (e == ImageEngine.LENS) stringResource(R.string.settings_lens_note) else null
                Choice(e.label, note, selected = image == e) { image = e; prefs.imageEngine = e }
            }
            Row(
                Modifier.fillMaxWidth().toggleable(ask, role = Role.Switch) { ask = it; prefs.askBeforeImage = it }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.settings_ask_image), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = ask, onCheckedChange = null)
            }
            Text(stringResource(R.string.settings_search_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
    }
}

@Composable
private fun Choice(label: String, note: String?, selected: Boolean, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onPick).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun StatusCard(title: String, body: String, done: Boolean, onAction: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium)
            if (!done) {
                FilledTonalButton(onClick = onAction) { Text(stringResource(R.string.setup_open_settings)) }
            }
        }
    }
}

private fun mb(bytes: Long) = ((bytes + 512 * 1024) / (1024 * 1024)).toInt()

@Composable
private fun ModelCard(app: CircleSelectApp, pack: ModelPack, titleRes: Int, descRes: Int) {
    val state by remember(pack) { app.models.state(pack) }.collectAsState()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(descRes, mb(pack.downloadBytes)), style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.width(12.dp))
                when (val s = state) {
                    ModelState.Ready -> Text(stringResource(R.string.model_ready), color = MaterialTheme.colorScheme.primary)
                    is ModelState.Downloading -> Unit
                    ModelState.Failed -> Button(onClick = { app.models.download(pack) }) { Text(stringResource(R.string.model_try_again)) }
                    ModelState.Missing -> Button(onClick = { app.models.download(pack) }) { Text(stringResource(R.string.model_download)) }
                }
            }
            when (val s = state) {
                is ModelState.Downloading -> {
                    LinearProgressIndicator(
                        progress = { if (s.total > 0) s.done.toFloat() / s.total else 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.model_downloading, mb(s.done), mb(s.total)), style = MaterialTheme.typography.bodySmall)
                }
                ModelState.Failed -> Text(stringResource(R.string.model_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else -> Unit
            }
        }
    }
}
