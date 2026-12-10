package pl.projekty.manager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProcessScreen(project: Project, process: Process, vm: ProjectViewModel, onBack: () -> Unit) {
    var selected by remember { mutableStateOf<String?>(null) }
    var editNode by remember { mutableStateOf<ProcNode?>(null) }
    var addNode by remember { mutableStateOf(false) }
    var editProcess by remember { mutableStateOf(false) }
    var showWarnings by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var saveTpl by remember { mutableStateOf(false) }
    val isTemplate = project.id == Templates.PROCESS_LIBRARY_ID
    val sim = remember(process.id) { SimulationState() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun toast(s: String) = scope.launch { snackbar.showSnackbar(s) }
    fun save(p: Process) = vm.saveProcess(project.id, p)

    val exportBpmn = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/xml")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        vm.exportBpmn(uri, process).fold({ toast("Zapisano plik BPMN") }, { toast("Błąd: ${it.message}") })
    }
    val warnings = process.validate()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(process.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (sim.running) "Symulacja przebiegu" else if (isTemplate) "Szablon procesu" else project.name, style = MaterialTheme.typography.labelSmall)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
                actions = {
                    if (warnings.isNotEmpty()) IconButton(onClick = { showWarnings = true }) {
                        BadgedBox(badge = { Badge { Text("${warnings.size}") } }) { Icon(Icons.Default.Warning, "Uwagi") }
                    }
                    IconButton(onClick = { if (sim.running) sim.stop() else sim.start(process) }) {
                        Icon(if (sim.running) Icons.Default.Stop else Icons.Default.PlayArrow, "Symulacja")
                    }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Nazwa i opis") }, { menu = false; editProcess = true }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                        if (!isTemplate) DropdownMenuItem({ Text("Zapisz jako szablon procesu") }, { menu = false; saveTpl = true },
                            leadingIcon = { Icon(Icons.Default.BookmarkAdd, null) })
                        if (!isTemplate) DropdownMenuItem({ Text("Utwórz zadania z kroków") }, {
                            menu = false
                            val n = vm.createTasksFromProcess(project.id, process.id)
                            toast(if (n > 0) "Dodano $n zadań do projektu" else "Wszystkie kroki są już zadaniami")
                        }, leadingIcon = { Icon(Icons.Default.Checklist, null) })
                        DropdownMenuItem({ Text("Eksportuj .bpmn") }, {
                            menu = false; exportBpmn.launch(process.name.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_") + ".bpmn")
                        }, leadingIcon = { Icon(Icons.Default.IosShare, null) })
                    }
                }
            )
        },
        floatingActionButton = {
            if (!sim.running) ExtendedFloatingActionButton(
                onClick = { addNode = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(if (selected != null) "Dodaj po zaznaczonym" else "Dodaj element") })
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (sim.running) SimulationBar(sim, process)
            else Text(
                "Dotknij elementu, aby go zaznaczyć; dotknij ponownie, aby edytować.",
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline
            )
            ProcessDiagram(
                process = process,
                selected = selected,
                active = sim.tokens,
                done = sim.visited,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onTap = { id ->
                    if (sim.running) { if (id != null) sim.tap(process, id) }
                    else when {
                        id == null -> selected = null
                        id == selected -> editNode = process.node(id)
                        else -> selected = id
                    }
                }
            )
        }
    }

    // Wybór gałęzi przy decyzji XOR w symulacji
    sim.choiceAt?.let { gwId ->
        val gw = process.node(gwId)
        AlertDialog(
            onDismissRequest = { sim.choiceAt = null },
            title = { Text(gw?.name?.ifBlank { "Decyzja" } ?: "Decyzja") },
            text = {
                Column {
                    process.outgoing(gwId).forEach { f ->
                        val target = process.node(f.to)
                        TextButton(onClick = { sim.choose(process, gwId, f) }, modifier = Modifier.fillMaxWidth()) {
                            Text(f.label.ifBlank { "→ ${target?.name?.ifBlank { target.type.label }}" })
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    if (addNode) NodeDialog(
        process = process, initial = null, connectFromDefault = selected,
        onSave = { node, out, from -> save(process.withNode(node, out, from)); selected = node.id; addNode = false },
        onDismiss = { addNode = false }
    )
    editNode?.let { n ->
        NodeDialog(
            process = process, initial = n, connectFromDefault = null,
            onSave = { node, out, _ -> save(process.withNode(node, out)); editNode = null },
            onDismiss = { editNode = null },
            onDelete = { save(process.withoutNode(n.id)); editNode = null; selected = null }
        )
    }
    if (editProcess) {
        var name by remember { mutableStateOf(process.name) }
        var desc by remember { mutableStateOf(process.description) }
        var confirm by remember { mutableStateOf(false) }
        FormDialog("Proces", name.isNotBlank(),
            onConfirm = { save(process.copy(name = name.trim(), description = desc.trim())); editProcess = false },
            onDismiss = { editProcess = false },
            onDelete = { confirm = true }) {
            OutlinedTextField(name, { name = it }, label = { Text("Nazwa") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(desc, { desc = it }, label = { Text("Opis") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        }
        if (confirm) ConfirmDialog("Usunąć proces „${process.name}”?", {
            vm.deleteProcess(project.id, process.id); editProcess = false; onBack()
        }) { confirm = false }
    }
    if (saveTpl) {
        var name by remember { mutableStateOf(process.name) }
        FormDialog("Zapisz jako szablon procesu", name.isNotBlank(), onConfirm = {
            vm.saveProcessAsTemplate(process, name.trim()); saveTpl = false; toast("Zapisano szablon „${name.trim()}”")
        }, onDismiss = { saveTpl = false }) {
            OutlinedTextField(name, { name = it }, label = { Text("Nazwa szablonu") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
    }
    if (showWarnings) AlertDialog(
        onDismissRequest = { showWarnings = false },
        title = { Text("Uwagi do procesu") },
        text = { Text(warnings.joinToString("\n") { "• $it" }) },
        confirmButton = { TextButton(onClick = { showWarnings = false }) { Text("OK") } }
    )
}

/* ============================================================
 *  Symulacja (żetony – tokeny – jak w semantyce BPMN)
 * ============================================================ */

class SimulationState {
    var running by mutableStateOf(false)
    var tokens by mutableStateOf(setOf<String>())
    var visited by mutableStateOf(setOf<String>())
    var choiceAt by mutableStateOf<String?>(null)
    var finished by mutableStateOf(false)
    var steps by mutableIntStateOf(0)

    fun start(p: Process) {
        running = true; tokens = emptySet(); visited = emptySet(); finished = false; steps = 0
        val starts = p.nodes.filter { it.type == NodeType.START }.ifEmpty { p.nodes.filter { p.incoming(it.id).isEmpty() } }
        starts.forEach { route(p, it.id, 0) }
        checkFinished()
    }

    fun stop() { running = false; tokens = emptySet(); visited = emptySet(); choiceAt = null }

    /** Przesuwa żeton do węzła, automatycznie przechodząc przez zdarzenia i bramki. */
    private fun route(p: Process, id: String, depth: Int) {
        if (depth > 50) return
        val n = p.node(id) ?: return
        visited = visited + id
        val out = p.outgoing(id)
        when (n.type) {
            NodeType.START -> out.forEach { route(p, it.to, depth + 1) }
            NodeType.END -> {}
            NodeType.AND -> {
                // bramka łącząca czeka, aż żadna gałąź nie będzie jeszcze w toku przed nią
                if (out.isEmpty()) tokens = tokens + id else out.forEach { route(p, it.to, depth + 1) }
            }
            NodeType.XOR -> when (out.size) {
                0 -> tokens = tokens + id
                1 -> route(p, out.first().to, depth + 1)
                else -> tokens = tokens + id
            }
            NodeType.TASK -> tokens = tokens + id
        }
    }

    fun tap(p: Process, id: String) {
        if (id !in tokens) return
        val n = p.node(id) ?: return
        if (n.type == NodeType.XOR && p.outgoing(id).size > 1) { choiceAt = id; return }
        tokens = tokens - id
        steps++
        p.outgoing(id).forEach { route(p, it.to, 0) }
        checkFinished()
    }

    fun choose(p: Process, gwId: String, f: ProcFlow) {
        choiceAt = null
        tokens = tokens - gwId
        steps++
        route(p, f.to, 0)
        checkFinished()
    }

    private fun checkFinished() { finished = tokens.isEmpty() }
}

@Composable
private fun SimulationBar(sim: SimulationState, p: Process) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (sim.finished) "✔ Proces zakończony (${sim.steps} kroków)"
                else "Aktywne: " + sim.tokens.mapNotNull { p.node(it)?.name?.ifBlank { null } }.joinToString().ifBlank { "—" } +
                    "\nDotknij podświetlonego elementu, aby go wykonać.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { sim.start(p) }) { Text("Od nowa") }
        }
    }
}

/* ============================================================
 *  Rysowanie diagramu
 * ============================================================ */

@Composable
fun ProcessDiagram(
    process: Process,
    selected: String?,
    active: Set<String>,
    done: Set<String>,
    modifier: Modifier,
    onTap: (String?) -> Unit
) {
    val layout = remember(process) { process.layout() }
    val currentOnTap by rememberUpdatedState(onTap)
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val cellW = 170.dp; val cellH = 120.dp; val margin = 24.dp
    val loopSpace = if (layout.backFlows.isNotEmpty()) 60.dp else 0.dp
    val width = cellW * maxOf(layout.maxWidth, 1) + margin * 2 + loopSpace
    val height = cellH * maxOf(layout.levels, 1) + margin * 2

    val px = with(density) { object { val cw = cellW.toPx(); val ch = cellH.toPx(); val m = margin.toPx()
        val taskW = 140.dp.toPx(); val taskH = 60.dp.toPx(); val ev = 20.dp.toPx(); val gw = 26.dp.toPx(); val loop = loopSpace.toPx() } }

    fun center(id: String): Offset {
        val (lv, ix) = layout.pos.getValue(id)
        val offset = (layout.maxWidth - layout.levelSizes[lv]) * px.cw / 2
        return Offset(px.m + offset + ix * px.cw + px.cw / 2, px.m + lv * px.ch + px.ch / 2)
    }
    fun halfH(t: NodeType) = when { t.isEvent -> px.ev; t.isGateway -> px.gw; else -> px.taskH / 2 }
    fun halfW(t: NodeType) = when { t.isEvent -> px.ev; t.isGateway -> px.gw; else -> px.taskW / 2 }
    fun bounds(n: ProcNode): Rect { val c = center(n.id); return Rect(c.x - halfW(n.type), c.y - halfH(n.type), c.x + halfW(n.type), c.y + halfH(n.type)) }

    Box(modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
        Canvas(
            Modifier.size(width, height).pointerInput(process) {
                detectTapGestures { pos ->
                    val hit = process.nodes.firstOrNull { bounds(it).inflate(8f).contains(pos) }
                    currentOnTap(hit?.id)
                }
            }
        ) {
            val line = cs.onSurfaceVariant
            val labelStyle = TextStyle(fontSize = 11.sp, color = cs.onSurfaceVariant, background = cs.surface)

            // --- przepływy ---
            for (f in process.flows) {
                val a = process.node(f.from) ?: continue
                val b = process.node(f.to) ?: continue
                val ca = center(a.id); val cb = center(b.id)
                val color = if (f.from in done && f.to in done) cs.tertiary else line
                val path = Path()
                val end: Offset; val ctrl: Offset
                if (f.id in layout.backFlows || cb.y <= ca.y) {
                    // pętla – łuk po prawej stronie
                    val start = Offset(ca.x + halfW(a.type), ca.y)
                    end = Offset(cb.x + halfW(b.type), cb.y)
                    val bulge = maxOf(start.x, end.x) + px.cw * 0.35f + px.loop / 2
                    path.moveTo(start.x, start.y)
                    path.cubicTo(bulge, start.y, bulge, end.y, end.x, end.y)
                    ctrl = Offset(bulge, end.y)
                } else {
                    val start = Offset(ca.x, ca.y + halfH(a.type))
                    end = Offset(cb.x, cb.y - halfH(b.type))
                    val midY = (start.y + end.y) / 2
                    path.moveTo(start.x, start.y)
                    path.cubicTo(start.x, midY, end.x, midY, end.x, end.y)
                    ctrl = Offset(end.x, midY)
                }
                drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
                arrowHead(ctrl, end, color)
                if (f.label.isNotBlank()) {
                    val r = measurer.measure(f.label, labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = px.cw.toInt()))
                    val pos = if (cb.y > ca.y) Offset((ca.x + cb.x) / 2 + 4.dp.toPx(), (ca.y + halfH(a.type) + cb.y - halfH(b.type)) / 2 - r.size.height)
                    else Offset(ctrl.x - r.size.width / 2, (ca.y + cb.y) / 2)
                    drawText(r, topLeft = pos)
                }
            }

            // --- węzły ---
            for (n in process.nodes) {
                val c = center(n.id)
                val isSel = n.id == selected
                val isActive = n.id in active
                val fill = when {
                    isActive -> cs.tertiaryContainer
                    n.id in done -> cs.secondaryContainer
                    else -> cs.surfaceVariant
                }
                val border = when { isActive -> cs.tertiary; isSel -> cs.primary; else -> cs.outline }
                val bw = (if (isSel || isActive) 3.dp else 1.5.dp).toPx()
                when (n.type) {
                    NodeType.START, NodeType.END -> {
                        drawCircle(if (n.type == NodeType.START) Color(0xFFC8E6C9) else Color(0xFFFFCDD2), px.ev, c)
                        drawCircle(if (isSel || isActive) border else Color.DarkGray, px.ev, c,
                            style = Stroke(if (n.type == NodeType.END) 4.dp.toPx() else bw))
                        if (n.name.isNotBlank()) {
                            val r = measurer.measure(n.name, TextStyle(fontSize = 11.sp, color = cs.onSurface), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = px.cw.toInt() / 2))
                            drawText(r, topLeft = Offset(c.x + px.ev + 6.dp.toPx(), c.y - r.size.height / 2))
                        }
                    }
                    NodeType.XOR, NodeType.AND -> {
                        val d = Path().apply {
                            moveTo(c.x, c.y - px.gw); lineTo(c.x + px.gw, c.y); lineTo(c.x, c.y + px.gw); lineTo(c.x - px.gw, c.y); close()
                        }
                        drawPath(d, Color(0xFFFFF9C4)); drawPath(d, border, style = Stroke(bw))
                        val s = px.gw * 0.4f; val sw = 3.dp.toPx(); val mark = Color.DarkGray
                        if (n.type == NodeType.XOR) {
                            drawLine(mark, Offset(c.x - s, c.y - s), Offset(c.x + s, c.y + s), sw)
                            drawLine(mark, Offset(c.x - s, c.y + s), Offset(c.x + s, c.y - s), sw)
                        } else {
                            drawLine(mark, Offset(c.x - s * 1.3f, c.y), Offset(c.x + s * 1.3f, c.y), sw)
                            drawLine(mark, Offset(c.x, c.y - s * 1.3f), Offset(c.x, c.y + s * 1.3f), sw)
                        }
                        if (n.name.isNotBlank()) {
                            val r = measurer.measure(n.name, TextStyle(fontSize = 11.sp, color = cs.onSurface), maxLines = 2,
                                overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = (px.cw / 2 - px.gw).toInt()))
                            drawText(r, topLeft = Offset(c.x + px.gw + 4.dp.toPx(), c.y - px.gw - r.size.height / 2))
                        }
                    }
                    NodeType.TASK -> {
                        val tl = Offset(c.x - px.taskW / 2, c.y - px.taskH / 2)
                        val sz = Size(px.taskW, px.taskH)
                        val rad = CornerRadius(10.dp.toPx())
                        drawRoundRect(fill, tl, sz, rad)
                        drawRoundRect(border, tl, sz, rad, style = Stroke(bw))
                        var top = tl.y + 4.dp.toPx()
                        if (n.lane.isNotBlank()) {
                            val r = measurer.measure("👤 " + n.lane, TextStyle(fontSize = 9.sp, color = cs.primary), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = (px.taskW - 12.dp.toPx()).toInt()))
                            drawText(r, topLeft = Offset(tl.x + 6.dp.toPx(), top)); top += r.size.height
                        }
                        val avail = (tl.y + px.taskH - top).toInt().coerceAtLeast(1)
                        val r = measurer.measure(n.name.ifBlank { "(bez nazwy)" },
                            TextStyle(fontSize = 13.sp, color = cs.onSurface, textAlign = TextAlign.Center), maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            constraints = Constraints(maxWidth = (px.taskW - 12.dp.toPx()).toInt(), maxHeight = avail))
                        drawText(r, topLeft = Offset(c.x - r.size.width / 2, top + (avail - r.size.height) / 2))
                    }
                }
            }
        }
    }
}

private fun DrawScope.arrowHead(from: Offset, to: Offset, color: Color) {
    val angle = atan2(to.y - from.y, to.x - from.x)
    val len = 10.dp.toPx(); val spread = 0.45f
    val p = Path().apply {
        moveTo(to.x, to.y)
        lineTo(to.x - len * cos(angle - spread), to.y - len * sin(angle - spread))
        lineTo(to.x - len * cos(angle + spread), to.y - len * sin(angle + spread))
        close()
    }
    drawPath(p, color)
}

/* ============================================================
 *  Okno edycji elementu procesu
 * ============================================================ */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodeDialog(
    process: Process,
    initial: ProcNode?,
    connectFromDefault: String?,
    onSave: (ProcNode, List<ProcFlow>, String?) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    var type by remember { mutableStateOf(initial?.type ?: NodeType.TASK) }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var lane by remember { mutableStateOf(initial?.lane ?: "") }
    var outgoing by remember { mutableStateOf(initial?.let { process.outgoing(it.id) } ?: emptyList()) }
    var connectFrom by remember { mutableStateOf(connectFromDefault) }
    var confirmDelete by remember { mutableStateOf(false) }
    val nodeId = remember { initial?.id ?: ProcNode(type = NodeType.TASK).id }
    val others = process.nodes.filter { it.id != nodeId }
    fun nameOf(id: String?) = process.node(id ?: "")?.let { it.name.ifBlank { it.type.label } } ?: "—"
    val knownLanes = process.nodes.map { it.lane }.filter { it.isNotBlank() }.distinct()

    FormDialog(
        title = if (initial == null) "Nowy element" else "Edytuj element",
        confirmEnabled = type != NodeType.TASK || name.isNotBlank(),
        onConfirm = { onSave(ProcNode(id = nodeId, type = type, name = name.trim(), lane = lane.trim()), outgoing, connectFrom) },
        onDismiss = onDismiss,
        onDelete = onDelete?.let { { confirmDelete = true } }
    ) {
        Text("Typ", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(NodeType.entries, type, { it.label }) { type = it }
        OutlinedTextField(name, { name = it },
            label = { Text(if (type.isGateway) "Pytanie / warunek (np. „Zaakceptowano?”)" else "Nazwa") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        if (type == NodeType.TASK) {
            OutlinedTextField(lane, { lane = it }, label = { Text("Wykonawca / rola (tor)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (knownLanes.isNotEmpty()) ChoiceChips(knownLanes, lane, { it }) { lane = it }
        }

        if (initial == null && others.isNotEmpty()) {
            Text("Wejście – połącz od", style = MaterialTheme.typography.labelLarge)
            NodePicker(others, connectFrom, allowNone = true) { connectFrom = it }
        }

        if (type != NodeType.END) {
            Text("Wyjścia (przepływy)", style = MaterialTheme.typography.labelLarge)
            if (outgoing.isEmpty()) Text("Brak – dodaj połączenie do kolejnego elementu.", style = MaterialTheme.typography.bodySmall)
            outgoing.forEachIndexed { i, f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("→ ${nameOf(f.to)}", style = MaterialTheme.typography.bodyMedium)
                        if (type == NodeType.XOR || f.label.isNotBlank()) OutlinedTextField(
                            f.label, { v -> outgoing = outgoing.toMutableList().also { it[i] = f.copy(label = v) } },
                            label = { Text("Warunek (np. tak / nie)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                    }
                    IconButton(onClick = { outgoing = outgoing.filterIndexed { j, _ -> j != i } }) { Icon(Icons.Default.Close, "Usuń połączenie") }
                }
            }
            val candidates = others.filter { o -> outgoing.none { it.to == o.id } && o.type != NodeType.START }
            if (candidates.isNotEmpty()) {
                NodePicker(candidates, null, allowNone = false, placeholder = "+ Dodaj połączenie do…") { id ->
                    if (id != null) outgoing = outgoing + ProcFlow(from = nodeId, to = id)
                }
            }
        }
    }
    if (confirmDelete && onDelete != null) ConfirmDialog("Usunąć element „${nameOf(initial?.id)}” i jego połączenia?", onDelete) { confirmDelete = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodePicker(nodes: List<ProcNode>, value: String?, allowNone: Boolean, placeholder: String = "Brak", onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = nodes.find { it.id == value }?.let { "${it.type.label}: ${it.name}" } ?: placeholder
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = label, onValueChange = {}, readOnly = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (allowNone) DropdownMenuItem({ Text("Brak") }, { onPick(null); open = false })
            nodes.forEach { n ->
                DropdownMenuItem({ Text("${n.type.label}: ${n.name.ifBlank { "—" }}") }, { onPick(n.id); open = false })
            }
        }
    }
}
