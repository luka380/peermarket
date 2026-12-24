package io.github.luka380.peermarket.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.luka380.peermarket.shared.id.NodeId
import io.github.luka380.peermarket.ui.store.Health
import io.github.luka380.peermarket.ui.store.Intent
import io.github.luka380.peermarket.ui.store.LinkView
import io.github.luka380.peermarket.ui.store.State
import org.jetbrains.skia.Font
import org.jetbrains.skia.Paint
import org.jetbrains.skia.TextLine
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Static-render graph:
 *   • force-directed layout runs ONCE off-thread on a node-set or canvas-size
 *     change — no per-frame Canvas redraws blocking the UI;
 *   • edges are DIRECTED (a = finger holder, b = pointed-at) with arrowheads
 *     at the target, so each node clearly shows MAX_NEIGHBORS outgoing arrows;
 *   • tapping an edge selects it — the slider then sets the simulated latency
 *     for that specific source → target direction, via a one-shot /control
 *     frame to the source node (not the currently-attached one).
 */
@Composable
fun GraphCanvas(state: State, dispatch: (Intent) -> Unit) {
    var selectedNode by remember { mutableStateOf<NodeId?>(null) }
    var selectedEdge by remember { mutableStateOf<Pair<NodeId, NodeId>?>(null) }
    var positions by remember { mutableStateOf<Map<NodeId, Offset>>(emptyMap()) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val nodeSig = remember(state.nodes) {
        state.nodes.keys.asSequence().map { it.value }.sorted().joinToString("|")
    }
    LaunchedEffect(nodeSig, canvasSize) {
        val w = canvasSize.width.toFloat(); val h = canvasSize.height.toFloat()
        if (w < 1f || h < 1f) return@LaunchedEffect
        val ids = state.nodes.keys.toList()
        if (ids.isEmpty()) { positions = emptyMap(); return@LaunchedEffect }
        val links = state.links
        val initial = positions
        val next = withContext(Dispatchers.Default) {
            computeLayout(ids, links, w, h, initial)
        }
        positions = next
    }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Text(
            "Overlay graph (${state.nodes.size} nodes, ${state.links.size} directed fingers)",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        if (state.nodes.isEmpty()) {
            Text("Attach to a node to see the graph.", style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Canvas(
                modifier = Modifier.fillMaxSize()
                    .pointerInput(positions, state.links) {
                        detectTapGestures(
                            onTap = { tap ->
                                // Hit-test nodes first (priority).
                                val hitNode = positions.entries.minByOrNull { (_, p) ->
                                    val dx = tap.x - p.x; val dy = tap.y - p.y
                                    dx * dx + dy * dy
                                }?.takeIf {
                                    val dx = tap.x - it.value.x; val dy = tap.y - it.value.y
                                    dx * dx + dy * dy < 22f * 22f
                                }
                                if (hitNode != null) {
                                    selectedNode = hitNode.key
                                    selectedEdge = null
                                    return@detectTapGestures
                                }
                                // Edge hit-test: find nearest edge segment within 8 px.
                                val hitEdge = state.links.minByOrNull { link ->
                                    val pa = positions[link.a] ?: return@minByOrNull Float.MAX_VALUE
                                    val pb = positions[link.b] ?: return@minByOrNull Float.MAX_VALUE
                                    pointToSegmentDistance(tap, pa, pb)
                                }
                                if (hitEdge != null) {
                                    val pa = positions[hitEdge.a]; val pb = positions[hitEdge.b]
                                    if (pa != null && pb != null &&
                                        pointToSegmentDistance(tap, pa, pb) < 8f
                                    ) {
                                        selectedEdge = hitEdge.a to hitEdge.b
                                        selectedNode = null
                                        return@detectTapGestures
                                    }
                                }
                                selectedNode = null
                                selectedEdge = null
                            },
                        )
                    },
            ) {
                if (canvasSize.width != size.width.toInt() || canvasSize.height != size.height.toInt()) {
                    canvasSize = IntSize(size.width.toInt(), size.height.toInt())
                }
                val cur = positions
                for (link in state.links) {
                    val pa = cur[link.a] ?: continue
                    val pb = cur[link.b] ?: continue
                    val highlighted = selectedEdge == (link.a to link.b) ||
                        selectedNode == link.a || selectedNode == link.b
                    drawDirectedEdge(pa, pb, link, highlighted)
                }
                for (id in state.nodes.keys) {
                    val pos = cur[id] ?: continue
                    drawNode(
                        id, pos,
                        health = state.nodes[id]?.health ?: Health.UNKNOWN,
                        attached = id == state.attachedNode,
                        selected = id == selectedNode,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        // Selection / latency controls
        when {
            selectedEdge != null -> {
                val (a, b) = selectedEdge!!
                EdgeLatencyControls(
                    state, a, b, dispatch,
                    deselect = { selectedEdge = null },
                )
            }
            selectedNode != null -> {
                NodeControls(state, selectedNode!!, dispatch)
            }
            else -> {
                Text(
                    "Tap a node to select; tap an edge to adjust its latency.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun NodeControls(
    state: State, selected: NodeId, dispatch: (Intent) -> Unit,
) {
    Text("Selected node: ${selected.value.take(12)}…", style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Button(onClick = { dispatch(Intent.KillNode(selected)) }) { Text("Kill selected node") }
        Spacer(Modifier.width(8.dp))
        Text(
            "${state.links.count { it.a == selected }} outgoing · ${state.links.count { it.b == selected }} incoming",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun EdgeLatencyControls(
    state: State, a: NodeId, b: NodeId, dispatch: (Intent) -> Unit,
    deselect: () -> Unit,
) {
    val edge = state.links.firstOrNull { it.a == a && it.b == b }
    val sourcePeer = state.discovered.firstOrNull { it.nodeId == a.value }
    val targetView = state.nodes[b]
    val targetPeerKey = targetView?.let { "${it.host}:${it.port}" }
    Column {
        Text(
            "Edge: ${a.value.take(8)}… → ${b.value.take(8)}…  (current ${edge?.simulatedMs ?: 0} ms)",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(4.dp))
        if (sourcePeer == null || sourcePeer.controlPort <= 0 || targetPeerKey == null) {
            Text(
                "(can't reach source's /control — try another edge)",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = deselect) { Text("Deselect") }
        } else {
            var slider by remember(a, b) { mutableStateOf((edge?.simulatedMs ?: 0).toFloat()) }
            Slider(
                value = slider,
                onValueChange = { slider = it },
                valueRange = 0f..1000f,
                onValueChangeFinished = {
                    dispatch(
                        Intent.SetEdgeLatency(
                            sourceHost = sourcePeer.host,
                            sourceControlPort = sourcePeer.controlPort,
                            targetPeerKey = targetPeerKey,
                            ms = slider.toInt(),
                        ),
                    )
                },
            )
            Text("set ${slider.toInt()} ms (released to apply)", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Pure compute, safe to run on Dispatchers.Default. */
private fun computeLayout(
    ids: List<NodeId>,
    links: List<LinkView>,
    w: Float, h: Float,
    initialPositions: Map<NodeId, Offset>,
): Map<NodeId, Offset> {
    if (ids.isEmpty()) return emptyMap()
    val cx = w / 2f; val cy = h / 2f
    val r0 = min(w, h) / 3f
    val pos = HashMap<NodeId, Offset>(ids.size)
    ids.forEachIndexed { i, id ->
        pos[id] = initialPositions[id] ?: run {
            val angle = 2.0 * Math.PI * i / ids.size +
                Random.nextDouble(-0.1, 0.1)
            Offset(cx + r0 * cos(angle).toFloat(), cy + r0 * sin(angle).toFloat())
        }
    }
    if (ids.size < 2) return pos

    val areaPerNode = (w * h) / ids.size
    val idealEdge = (sqrt(areaPerNode.toDouble()) * 0.55).toFloat()
    val kSpring = 0.04f
    val kRepulse = idealEdge * idealEdge * 1.6f
    val centerPull = 0.005f
    val damping = 0.82f
    val maxStep = 8f

    val vel = HashMap<NodeId, Offset>(ids.size).apply { ids.forEach { put(it, Offset.Zero) } }

    repeat(200) { frame ->
        val forces = HashMap<NodeId, Offset>(ids.size)
        for (id in ids) forces[id] = Offset.Zero

        for (i in ids.indices) {
            val pa = pos[ids[i]] ?: continue
            for (j in i + 1 until ids.size) {
                val pb = pos[ids[j]] ?: continue
                val dx = pa.x - pb.x; val dy = pa.y - pb.y
                val d2 = (dx * dx + dy * dy).coerceAtLeast(1f)
                val d  = sqrt(d2)
                val f  = kRepulse / d2
                val fx = (dx / d) * f; val fy = (dy / d) * f
                forces[ids[i]] = forces[ids[i]]!! + Offset(fx, fy)
                forces[ids[j]] = forces[ids[j]]!! - Offset(fx, fy)
            }
        }
        for (link in links) {
            val pa = pos[link.a] ?: continue
            val pb = pos[link.b] ?: continue
            val dx = pb.x - pa.x; val dy = pb.y - pa.y
            val d  = hypot(dx, dy).coerceAtLeast(1f)
            val f  = kSpring * (d - idealEdge)
            val fx = (dx / d) * f; val fy = (dy / d) * f
            forces[link.a] = forces[link.a]!! + Offset(fx, fy)
            forces[link.b] = forces[link.b]!! - Offset(fx, fy)
        }
        var maxV = 0f
        for (id in ids) {
            val p = pos[id] ?: continue
            val gx = (cx - p.x) * centerPull
            val gy = (cy - p.y) * centerPull
            val f = forces[id]!! + Offset(gx, gy)
            var v = (vel[id] ?: Offset.Zero) + f
            v = Offset(v.x * damping, v.y * damping)
            val s = hypot(v.x, v.y)
            if (s > maxStep) v = Offset(v.x / s * maxStep, v.y / s * maxStep)
            vel[id] = v
            pos[id] = Offset(
                (p.x + v.x).coerceIn(20f, w - 20f),
                (p.y + v.y).coerceIn(20f, h - 20f),
            )
            if (s > maxV) maxV = s
        }
        if (frame > 40 && maxV < 0.05f) return@repeat
    }
    return pos
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDirectedEdge(
    pa: Offset, pb: Offset, link: LinkView, highlighted: Boolean,
) {
    val color = edgeColor(link.simulatedMs, highlighted)
    val dx = pb.x - pa.x; val dy = pb.y - pa.y
    val len = hypot(dx, dy).coerceAtLeast(1f)
    val nx = dx / len; val ny = dy / len
    // Stop the line short of the target circle so the arrowhead doesn't overlap.
    val nodeR = 18f
    val endX = pb.x - nx * nodeR
    val endY = pb.y - ny * nodeR
    val startX = pa.x + nx * (nodeR - 2f)
    val startY = pa.y + ny * (nodeR - 2f)
    drawLine(
        color = color,
        start = Offset(startX, startY),
        end = Offset(endX, endY),
        strokeWidth = if (highlighted) 3.2f else 1.6f,
    )
    // Arrowhead at (endX, endY): two short lines at ±25° from the reverse direction.
    val arrowSize = 9f
    val angle = atan2(dy, dx)
    val a1 = angle + Math.PI - Math.PI / 7
    val a2 = angle + Math.PI + Math.PI / 7
    drawLine(
        color = color,
        start = Offset(endX, endY),
        end = Offset(endX + cos(a1).toFloat() * arrowSize, endY + sin(a1).toFloat() * arrowSize),
        strokeWidth = if (highlighted) 3f else 1.6f,
    )
    drawLine(
        color = color,
        start = Offset(endX, endY),
        end = Offset(endX + cos(a2).toFloat() * arrowSize, endY + sin(a2).toFloat() * arrowSize),
        strokeWidth = if (highlighted) 3f else 1.6f,
    )
    // Latency label at midpoint
    val mx = (pa.x + pb.x) / 2f
    val my = (pa.y + pb.y) / 2f
    drawIntoCanvas { c ->
        val text = "${link.simulatedMs}ms"
        val font = Font().apply { size = 11f }
        val tl = TextLine.make(text, font)
        val tw = tl.width; val th = font.size
        val bg = Paint().apply { this.color = 0xCC101418.toInt() }
        c.nativeCanvas.drawRect(
            org.jetbrains.skia.Rect.makeXYWH(mx - tw / 2f - 4f, my - th / 2f - 2f, tw + 8f, th + 4f),
            bg,
        )
        val paint = Paint().apply {
            this.color = if (highlighted) 0xFFFFFFFF.toInt() else 0xFFBBBBBB.toInt()
        }
        c.nativeCanvas.drawTextLine(tl, mx - tw / 2f, my + th / 2f - 2f, paint)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNode(
    id: NodeId, pos: Offset, health: Health, attached: Boolean, selected: Boolean,
) {
    val fill = when (health) {
        Health.LIVE    -> Color(0xFF4CAF50)
        Health.SUSPECT -> Color(0xFFFFC107)
        Health.DEAD    -> Color(0xFFE53935)
        Health.UNKNOWN -> Color(0xFF888888)
    }
    val ring = when {
        attached -> Color(0xFF1E88E5)
        selected -> Color(0xFFFFFFFF)
        else     -> Color.Transparent
    }
    if (ring != Color.Transparent) {
        drawCircle(color = ring, radius = 22f, center = pos, style = Stroke(width = 3f))
    }
    drawCircle(color = fill, radius = 16f, center = pos)
    drawIntoCanvas { c ->
        val font = Font().apply { size = 10f }
        val tl = TextLine.make(id.value.take(6), font)
        val paint = Paint().apply { this.color = 0xFFE6E9EF.toInt() }
        c.nativeCanvas.drawTextLine(tl, pos.x - tl.width / 2f, pos.y + 30f, paint)
    }
}

private fun edgeColor(ms: Int, highlighted: Boolean): Color {
    if (highlighted) return Color(0xFF1E88E5)
    return when {
        ms < 80  -> Color(0xFF7C8895)
        ms < 250 -> Color(0xFFFFC107)
        else     -> Color(0xFFE53935)
    }
}

/** Shortest distance from point [p] to the segment [a]→[b]. */
private fun pointToSegmentDistance(p: Offset, a: Offset, b: Offset): Float {
    val dx = b.x - a.x; val dy = b.y - a.y
    val len2 = dx * dx + dy * dy
    if (len2 == 0f) return hypot(p.x - a.x, p.y - a.y)
    val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).coerceIn(0f, 1f)
    val px = a.x + t * dx; val py = a.y + t * dy
    return hypot(p.x - px, p.y - py)
}
