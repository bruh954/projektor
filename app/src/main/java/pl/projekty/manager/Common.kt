package pl.projekty.manager

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.*

val ProjectColors = listOf(
    Color(0xFF3F51B5), Color(0xFF009688), Color(0xFFE91E63), Color(0xFFFF9800),
    Color(0xFF673AB7), Color(0xFF4CAF50), Color(0xFF795548), Color(0xFF2196F3)
)

fun projectColor(index: Int) = ProjectColors[Math.floorMod(index, ProjectColors.size)]

fun priorityColor(p: Priority) = when (p) {
    Priority.HIGH -> Color(0xFFE53935)
    Priority.MEDIUM -> Color(0xFFFFA000)
    Priority.LOW -> Color(0xFF43A047)
}

fun statusColor(s: TaskStatus) = when (s) {
    TaskStatus.TODO -> Color(0xFF757575)
    TaskStatus.IN_PROGRESS -> Color(0xFF1E88E5)
    TaskStatus.DONE -> Color(0xFF43A047)
}

private val dayFmt = SimpleDateFormat("d MMM yyyy", Locale("pl"))
private val dateTimeFmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("pl"))

fun formatDate(ms: Long): String = dayFmt.format(Date(ms))
fun formatDateTime(ms: Long): String = dateTimeFmt.format(Date(ms))

fun startOfToday(): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

fun isOverdue(ms: Long?): Boolean = ms != null && ms < startOfToday()

/** Pole wyboru daty z przyciskiem wyczyszczenia. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, value: Long?, onChange: (Long?) -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedCard(onClick = { show = true }, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Icon(Icons.Default.Event, null)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall)
                Text(value?.let { formatDate(it) } ?: "Brak", style = MaterialTheme.typography.bodyLarge)
            }
            if (value != null) IconButton(onClick = { onChange(null) }) { Icon(Icons.Default.Close, "Wyczyść") }
        }
    }
    if (show) {
        val state = rememberDatePickerState(initialSelectedDateMillis = value ?: System.currentTimeMillis())
        DatePickerDialog(
            onDismissRequest = { show = false },
            confirmButton = {
                TextButton(onClick = {
                    // DatePicker zwraca północ UTC – przeliczamy na lokalną datę
                    state.selectedDateMillis?.let { utc ->
                        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
                        val local = Calendar.getInstance().apply {
                            clear(); set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
                        }
                        onChange(local.timeInMillis)
                    }
                    show = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { show = false }) { Text("Anuluj") } }
        ) { DatePicker(state) }
    }
}

/** Rząd chipów do wyboru jednej wartości z enuma. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) })
        }
    }
}

@Composable
fun FormDialog(
    title: String,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content()
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text("Zapisz") } },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) {
                    Text("Usuń", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("Anuluj") }
            }
        }
    )
}

@Composable
fun ConfirmDialog(text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Potwierdź") },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text("Usuń", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

/** Lista rozwijana: „Pusty” albo jeden z szablonów (id to nazwa). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatePicker(options: List<Pair<String, String>>, value: String?, emptyLabel: String = "Pusty (bez szablonu)", onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = options.find { it.first == value }?.second ?: emptyLabel
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = label, onValueChange = {}, readOnly = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem({ Text(emptyLabel) }, { onPick(null); open = false })
            options.forEach { (id, name) -> DropdownMenuItem({ Text(name) }, { onPick(id); open = false }) }
        }
    }
}
