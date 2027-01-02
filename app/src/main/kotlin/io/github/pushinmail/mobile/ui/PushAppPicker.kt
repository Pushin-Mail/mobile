package io.github.pushinmail.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.data.storage.AppSettings
import io.github.pushinmail.mobile.push.PushApp
import io.github.pushinmail.mobile.push.chooseDistributor

@Composable
fun PushAppPicker(apps: List<PushApp>, preference: String?, onChoose: (String) -> Unit) {
    val selected = chooseDistributor(preference, apps.map { it.packageName }) ?: AppSettings.BUILT_IN_PUSH
    Column(Modifier.fillMaxWidth().selectableGroup().testTag("push_apps")) {
        Text(stringResource(R.string.push_app_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.push_app_text))
        PushAppRow(stringResource(R.string.push_app_built_in), selected == AppSettings.BUILT_IN_PUSH, "push_app_built_in") {
            onChoose(AppSettings.BUILT_IN_PUSH)
        }
        apps.forEach { app ->
            PushAppRow(app.label, selected == app.packageName, "push_app_option") { onChoose(app.packageName) }
        }
    }
}

@Composable
private fun PushAppRow(label: String, selected: Boolean, tag: String, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .testTag(tag)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label)
    }
}
