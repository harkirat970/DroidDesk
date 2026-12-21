package dev.androix.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Build search results from the same labels, permissions and actions as the unfiltered list. */
internal class SettingsIndex(query: String) {
    private val terms = query.trim().split(Regex("\\s+"))
    val groups = linkedMapOf<String, MutableList<@Composable () -> Unit>>()
    private var section = ""

    fun group(name: String, content: SettingsIndex.() -> Unit) {
        section = name
        content()
    }

    private fun add(title: String, subtitle: String, content: @Composable () -> Unit) {
        val text = "$section $title $subtitle"
        if (terms.all { text.contains(it, ignoreCase = true) }) {
            groups.getOrPut(section) { mutableListOf() }.add(content)
        }
    }

    fun row(icon: ImageVector?, title: String, subtitle: String, logo: Int? = null,
            enabled: Boolean = true, onClick: () -> Unit) {
        add(title, subtitle) { SettingsRow(icon, title, subtitle, logo, enabled, onClick) }
    }

    fun toggle(icon: ImageVector, title: String, subtitle: String, value: Boolean,
               enabled: Boolean = true, onChange: (Boolean) -> Unit) {
        add(title, subtitle) { SettingsSwitch(icon, title, subtitle, value, enabled, onChange) }
    }
}

@Composable
internal fun SearchableSettings(query: String, update: (String) -> Unit, content: SettingsIndex.() -> Unit) {
    val focus = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme
    TextField(value = query, onValueChange = update, modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Search settings") }, singleLine = true, shape = RoundedCornerShape(20.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = scheme.onSurfaceVariant) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { update(""); focus.clearFocus() }) {
                Icon(Icons.Rounded.Close, "Clear search")
            }
        },
        colors = TextFieldDefaults.colors(focusedContainerColor = scheme.surface, unfocusedContainerColor = scheme.surface,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
    val index = SettingsIndex(query).apply(content)
    if (index.groups.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No matching settings", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { update(""); focus.clearFocus() }) { Text("Show all settings") }
        }
    }
    index.groups.forEach { (name, rows) ->
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(name, fontSize = 11.sp, letterSpacing = 1.3.sp, color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 9.dp, top = 4.dp))
            Surface(shape = RoundedCornerShape(24.dp), color = scheme.surface) {
                Column {
                    rows.forEachIndexed { i, row ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 62.dp), thickness = .5.dp,
                            color = scheme.onSurface.copy(alpha = .08f))
                        row()
                    }
                }
            }
        }
    }
}
