package net.hostspal.android.ui

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A text action that fills the row. */
@Composable
fun LinkRow(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label, style = MaterialTheme.typography.bodyLarge,
        color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 12.dp),
    )
}

/** "3 hours ago", in lower case for use inside a sentence. */
fun relativeTime(time: Long, now: Long = System.currentTimeMillis()): String =
    DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString()
        .replaceFirstChar { it.lowercaseChar() }
