package com.github.yuriysemen.resipark.gate

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ACCEPT_GREEN = Color(0xFF00E676)
private val REJECT_RED = Color(0xFFFF1744)
private val MANUAL_CYAN = Color(0xFF00E5FF)
private val FOLLOWED_ORANGE = Color(0xFFFF9100)

internal fun decisionLabel(d: PlateDecision): String = when (d) {
    PlateDecision.AUTO_ACCEPTED -> "Auto-accepted"
    PlateDecision.REJECTED -> "Rejected"
    PlateDecision.ACCEPTED_MANUALLY -> "Accepted (manual)"
    PlateDecision.FOLLOWED_IN -> "Came in behind"
    PlateDecision.LET_IN_BY_REMOTE -> "Let in by remote/panel"
}

internal fun decisionColor(d: PlateDecision): Color = when (d) {
    PlateDecision.AUTO_ACCEPTED -> ACCEPT_GREEN
    PlateDecision.REJECTED -> REJECT_RED
    PlateDecision.ACCEPTED_MANUALLY -> MANUAL_CYAN
    PlateDecision.FOLLOWED_IN -> FOLLOWED_ORANGE
    PlateDecision.LET_IN_BY_REMOTE -> MANUAL_CYAN
}

/**
 * Small card for the camera screen, on the right under the gate panel: the latest recognised plates (newest first)
 * with what was done: auto-accepted, rejected, accepted by hand, or came in behind another car
 * through the open gate. Hidden until the first plate.
 */
@Composable
fun RecentPlatesBox(recent: List<RecentPlate>, modifier: Modifier = Modifier) {
    if (recent.isEmpty()) return
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    Column(
        modifier = modifier
            .width(196.dp)
            .background(Color(0xCC101418), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        recent.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(decisionColor(r.decision))
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            r.plate,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(fmt.format(Date(r.wallMs)), color = Color(0xFFB0BEC5), fontSize = 11.sp)
                    }
                    Text(
                        decisionLabel(r.decision) + if (r.detail.isNotBlank()) " · ${r.detail}" else "",
                        color = decisionColor(r.decision),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
