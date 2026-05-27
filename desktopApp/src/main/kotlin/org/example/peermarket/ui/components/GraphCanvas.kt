package org.example.peermarket.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.example.peermarket.shared.id.NodeId
import org.example.peermarket.ui.store.Health
import org.example.peermarket.ui.store.Intent
import org.example.peermarket.ui.store.State
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
fun GraphCanvas(state: State, dispatch: (Intent) -> Unit) {
    var selectedNode by remember { mutableStateOf<NodeId?>(null) }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Text("Overlay graph", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        if (state.nodes.isEmpty()) {
            Text("Attach to a node to see the graph.", style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            val ids = state.nodes.keys.toList()
            val self = state.attachedNode
            Canvas(
                modifier = Modifier.fillMaxSize()
                    .pointerInput(ids.size) {
                        detectTapGestures(
                            onTap = { offset ->
                                val w = size.width; val h = size.height
                                val cx = w / 2f; val cy = h / 2f
                                val r = min(w, h) / 2.4f
                                val hit = ids.withIndex().minByOrNull { (i, _) ->
                                    val a = 2.0 * Math.PI * i / ids.size
                                    val px = cx + r * cos(a).toFloat()
                                    val py = cy + r * sin(a).toFloat()
                                    val dx = offset.x - px; val dy = offset.y - py
                                    dx * dx + dy * dy
                                }?.value
                                selectedNode = hit
                            },
                        )
                    },
            ) {
                val w = size.width; val h = size.height
                val cx = w / 2f; val cy = h / 2f
                val r = min(w, h) / 2.4f
                val positions = ids.mapIndexed { i, id ->
                    val a = 2.0 * Math.PI * i / ids.size
                    id to Offset(cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat())
                }.toMap()

                // Edges
                for (link in state.links) {
                    val pa = positions[link.a] ?: continue
                    val pb = positions[link.b] ?: continue
                    drawLine(
                        color = Color(0xFF888888),
                        start = pa, end = pb,
                        strokeWidth = 2f,
                    )
                }
                // Nodes
                for ((id, pos) in positions) {
                    val nv = state.nodes[id] ?: continue
                    val color = when (nv.health) {
                        Health.LIVE    -> Color(0xFF4CAF50)
                        Health.SUSPECT -> Color(0xFFFFC107)
                        Health.DEAD    -> Color(0xFFE53935)
                        Health.UNKNOWN -> Color(0xFF888888)
                    }
                    val ring = if (id == self) Color(0xFF1E88E5) else Color.Transparent
                    if (ring != Color.Transparent) {
                        drawCircle(color = ring, radius = 22f, center = pos, style = Stroke(width = 3f))
                    }
                    drawCircle(color = color, radius = 18f, center = pos)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap a node to select it. Selected: ${selectedNode?.value ?: "—"}",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Button(
                onClick = { selectedNode?.let { dispatch(Intent.KillNode(it)) } },
                enabled = selectedNode != null,
            ) { Text("Kill selected node") }
            Spacer(Modifier.width(8.dp))
            val edgeMs = state.links.firstOrNull { it.b == selectedNode }?.simulatedMs ?: 0
            Text("Edge latency to selected: ${edgeMs}ms", style = MaterialTheme.typography.bodySmall)
        }
        if (selectedNode != null) {
            val edge = state.links.firstOrNull { it.b == selectedNode }
            if (edge != null) {
                var sliderValue by remember(selectedNode) { mutableStateOf(edge.simulatedMs.toFloat()) }
                Slider(
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    valueRange = 0f..1000f,
                    onValueChangeFinished = {
                        dispatch(Intent.AdjustLatency(selectedNode!!, sliderValue.toInt()))
                    },
                )
                Text("simulated: ${sliderValue.toInt()} ms", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
