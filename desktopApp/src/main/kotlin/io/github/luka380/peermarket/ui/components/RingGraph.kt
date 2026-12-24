package io.github.luka380.peermarket.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import io.github.luka380.peermarket.shared.NodeId
import io.github.luka380.peermarket.shared.protocol.NodeStatus
import io.github.luka380.peermarket.ui.cluster.short
import io.github.luka380.peermarket.ui.theme.LocalSignals
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val nodeSize = 14.dp
private val labelWidth = 96.dp
private val labelHeight = 20.dp

/** Where a node is on the ring, as an angle. Ids are spread over the ring by their hash, starting at the top. */
private fun angleOf(id: NodeId, order: List<NodeId>): Double = 2 * PI * order.indexOf(id) / order.size - PI / 2

/**
 * All nodes in the order of their ring positions, evenly spaced so that the names stay readable. The links of the
 * selected node are highlighted, and suspected neighbours are marked.
 */
@Composable
fun RingGraph(nodes: Map<NodeId, NodeStatus>, selected: NodeId?, onSelect: (NodeId) -> Unit) {
    // A node that no longer answers is shown for as long as the others have not given it up.
    val suspects = nodes.values.flatMap { it.suspects }
    val suspected = suspects.map { it.id }.toSet()
    val order = (nodes.values.map { it.self } + suspects).distinctBy { it.id }.sortedBy { it.key }.map { it.id }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val radius = min(maxWidth / 2 - labelWidth, maxHeight / 2 - labelHeight * 2).coerceAtLeast(40.dp)
        Links(nodes, order, selected, radius)
        for (id in order) {
            val angle = angleOf(id, order)
            Node(id, id == selected, id in suspected, angle, radius) { onSelect(id) }
        }
    }
}

@Composable
private fun Links(nodes: Map<NodeId, NodeStatus>, order: List<NodeId>, selected: NodeId?, radius: Dp) {
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current
    Canvas(Modifier.fillMaxSize()) {
        fun position(id: NodeId): Offset {
            val angle = angleOf(id, order)
            return center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius.toPx()
        }
        drawCircle(colors.outlineVariant, radius.toPx(), style = Stroke(1.dp.toPx()))
        val links =
            nodes.values.flatMap { status ->
                status.neighbours.map { setOf(status.self.id, it.peer.id) to it.suspected }
            }
                .filter { (ends, _) -> ends.size == 2 && ends.all { it in order } }
                .groupBy({ it.first }, { it.second })
        for ((ends, suspicions) in links.entries.sortedBy { selected in it.key }) {
            val (a, b) = ends.toList()
            val highlighted = selected in ends
            drawLine(
                color =
                    when {
                        suspicions.any { it } -> signals.warning
                        highlighted -> colors.primary
                        else -> colors.outline.copy(alpha = 0.35f)
                    },
                start = position(a),
                end = position(b),
                strokeWidth = if (highlighted) 2.dp.toPx() else 1.dp.toPx(),
                pathEffect = if (suspicions.any { it }) PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) else null,
            )
        }
    }
}

@Composable
private fun Node(
    id: NodeId,
    selected: Boolean,
    suspected: Boolean,
    angle: Double,
    radius: Dp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val signals = LocalSignals.current
    val x = cos(angle).toFloat()
    val y = sin(angle).toFloat()
    Box(Modifier.offset(radius * x, radius * y)) {
        Box(
            Modifier
                .size(if (selected) nodeSize + 6.dp else nodeSize)
                .background(if (suspected) signals.warning else colors.primary, CircleShape)
                .border(if (selected) 3.dp else 0.dp, if (selected) colors.onSurface else colors.primary, CircleShape)
                .clickable(onClick = onClick)
                .semantics { contentDescription = "Node $id" + if (suspected) ", suspected" else "" },
        )
    }
    // Names are outside of the ring, next to their node.
    val distance = radius + 14.dp
    Text(
        id.short(),
        Modifier
            .offset(distance * x + labelWidth / 2 * x, distance * y + labelHeight / 4 * y)
            .size(labelWidth, labelHeight)
            .clickable(onClick = onClick),
        style = MaterialTheme.typography.labelMedium,
        color = if (suspected) signals.warning else colors.onSurface,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        textAlign = if (x > 0.3) {
            TextAlign.Start
        } else if (x < -0.3) {
            TextAlign.End
        } else {
            TextAlign.Center
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
