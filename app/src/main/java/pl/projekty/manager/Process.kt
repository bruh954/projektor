package pl.projekty.manager

import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.UUID

/* ============================================================
 *  Model procesu w logice BPMN
 * ============================================================ */

enum class NodeType(val label: String, val bpmnTag: String) {
    START("Start", "startEvent"),
    TASK("Zadanie", "task"),
    XOR("Decyzja (XOR)", "exclusiveGateway"),
    AND("Równolegle (AND)", "parallelGateway"),
    END("Koniec", "endEvent");

    val isGateway get() = this == XOR || this == AND
    val isEvent get() = this == START || this == END
}

data class ProcNode(
    val id: String = "n_" + UUID.randomUUID().toString().take(8),
    val type: NodeType,
    val name: String = "",
    /** Rola / wykonawca (odpowiednik toru – lane – w BPMN). */
    val lane: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("type", type.name).put("name", name).put("lane", lane)

    companion object {
        fun fromJson(o: JSONObject) = ProcNode(
            id = o.getString("id"),
            type = runCatching { NodeType.valueOf(o.getString("type")) }.getOrDefault(NodeType.TASK),
            name = o.optString("name", ""),
            lane = o.optString("lane", "")
        )
    }
}

data class ProcFlow(
    val id: String = "f_" + UUID.randomUUID().toString().take(8),
    val from: String,
    val to: String,
    /** Warunek / etykieta przepływu (np. "tak", "nie"). */
    val label: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("from", from).put("to", to).put("label", label)

    companion object {
        fun fromJson(o: JSONObject) = ProcFlow(
            id = o.getString("id"), from = o.getString("from"), to = o.getString("to"), label = o.optString("label", "")
        )
    }
}

data class Process(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val nodes: List<ProcNode> = emptyList(),
    val flows: List<ProcFlow> = emptyList()
) {
    fun node(id: String) = nodes.find { it.id == id }
    fun outgoing(id: String) = flows.filter { it.from == id }
    fun incoming(id: String) = flows.filter { it.to == id }

    /** Wstawia lub aktualizuje węzeł razem z jego przepływami wychodzącymi. */
    fun withNode(node: ProcNode, outgoing: List<ProcFlow>, connectFrom: String? = null): Process {
        val newNodes = if (nodes.any { it.id == node.id }) nodes.map { if (it.id == node.id) node else it } else nodes + node
        var newFlows = flows.filterNot { it.from == node.id } + outgoing.map { it.copy(from = node.id) }
        if (connectFrom != null && connectFrom != node.id && newFlows.none { it.from == connectFrom && it.to == node.id }) {
            newFlows = newFlows + ProcFlow(from = connectFrom, to = node.id)
        }
        return copy(nodes = newNodes, flows = newFlows)
    }

    fun withoutNode(id: String) = copy(nodes = nodes.filterNot { it.id == id }, flows = flows.filterNot { it.from == id || it.to == id })

    /** Prosta walidacja w duchu BPMN – zwraca listę ostrzeżeń. */
    fun validate(): List<String> = buildList {
        if (nodes.none { it.type == NodeType.START }) add("Brak zdarzenia startowego")
        if (nodes.none { it.type == NodeType.END }) add("Brak zdarzenia końcowego")
        for (n in nodes) {
            val label = n.name.ifBlank { n.type.label }
            if (n.type != NodeType.START && incoming(n.id).isEmpty()) add("„$label” nie ma wejścia")
            if (n.type != NodeType.END && outgoing(n.id).isEmpty()) add("„$label” nie ma wyjścia")
            if (n.type == NodeType.XOR && outgoing(n.id).size > 1 && outgoing(n.id).any { it.label.isBlank() })
                add("Decyzja „$label”: opisz warunki na wyjściach")
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("description", description)
        .put("nodes", JSONArray().apply { nodes.forEach { put(it.toJson()) } })
        .put("flows", JSONArray().apply { flows.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): Process {
            val n = o.optJSONArray("nodes") ?: JSONArray()
            val f = o.optJSONArray("flows") ?: JSONArray()
            return Process(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = o.optString("name", "Proces"),
                description = o.optString("description", ""),
                nodes = (0 until n.length()).map { ProcNode.fromJson(n.getJSONObject(it)) },
                flows = (0 until f.length()).map { ProcFlow.fromJson(f.getJSONObject(it)) }
            )
        }

        /** Nowy proces: Start → pierwszy krok → Koniec. */
        fun template(name: String): Process {
            val s = ProcNode(type = NodeType.START, name = "Start")
            val t = ProcNode(type = NodeType.TASK, name = "Pierwszy krok")
            val e = ProcNode(type = NodeType.END, name = "Koniec")
            return Process(name = name, nodes = listOf(s, t, e), flows = listOf(ProcFlow(from = s.id, to = t.id), ProcFlow(from = t.id, to = e.id)))
        }
    }
}

/* ============================================================
 *  Automatyczny układ diagramu (warstwy wg najdłuższej ścieżki)
 * ============================================================ */

data class ProcLayout(
    /** węzeł -> (warstwa, pozycja w warstwie) */
    val pos: Map<String, Pair<Int, Int>>,
    val levelSizes: List<Int>,
    /** przepływy wracające (pętle) */
    val backFlows: Set<String>
) {
    val levels get() = levelSizes.size
    val maxWidth get() = levelSizes.maxOrNull() ?: 0
}

fun Process.layout(): ProcLayout {
    if (nodes.isEmpty()) return ProcLayout(emptyMap(), emptyList(), emptySet())
    val out = nodes.associate { n -> n.id to outgoing(n.id) }

    // 1. DFS – wykrycie pętli (krawędzie do węzła na stosie)
    val starts = nodes.filter { it.type == NodeType.START }.ifEmpty { nodes.filter { incoming(it.id).isEmpty() } }.ifEmpty { listOf(nodes.first()) }
    val visited = mutableSetOf<String>()
    val onStack = mutableSetOf<String>()
    val back = mutableSetOf<String>()
    val order = mutableListOf<String>()
    fun dfs(id: String) {
        visited += id; onStack += id; order += id
        for (f in out[id].orEmpty()) {
            if (node(f.to) == null) continue
            if (f.to in onStack) back += f.id
            else if (f.to !in visited) dfs(f.to)
        }
        onStack -= id
    }
    starts.forEach { if (it.id !in visited) dfs(it.id) }
    nodes.forEach { if (it.id !in visited) dfs(it.id) }

    // 2. Najdłuższa ścieżka w DAG (bez pętli) – sortowanie topologiczne Kahna
    val fwd = flows.filter { it.id !in back && node(it.from) != null && node(it.to) != null }
    val indeg = nodes.associate { it.id to 0 }.toMutableMap()
    fwd.forEach { indeg[it.to] = indeg.getValue(it.to) + 1 }
    val level = nodes.associate { it.id to 0 }.toMutableMap()
    val queue = ArrayDeque(order.filter { indeg[it] == 0 })
    while (queue.isNotEmpty()) {
        val id = queue.removeFirst()
        for (f in fwd.filter { it.from == id }) {
            level[f.to] = maxOf(level.getValue(f.to), level.getValue(id) + 1)
            indeg[f.to] = indeg.getValue(f.to) - 1
            if (indeg[f.to] == 0) queue.addLast(f.to)
        }
    }

    // 3. Kolejność w warstwach – kolejność DFS + jedno przejście barycentryczne
    val maxLevel = level.values.maxOrNull() ?: 0
    val rows = (0..maxLevel).map { l -> order.filter { level[it] == l }.toMutableList() }
    val index = mutableMapOf<String, Int>()
    rows.forEach { r -> r.forEachIndexed { i, id -> index[id] = i } }
    for (l in 1..maxLevel) {
        val r = rows[l]
        val bary = r.associateWith { id ->
            val preds = fwd.filter { it.to == id }.mapNotNull { index[it.from] }
            if (preds.isEmpty()) index.getValue(id).toDouble() else preds.average()
        }
        r.sortBy { bary.getValue(it) }
        r.forEachIndexed { i, id -> index[id] = i }
    }
    return ProcLayout(
        pos = nodes.associate { it.id to (level.getValue(it.id) to index.getValue(it.id)) },
        levelSizes = rows.map { it.size },
        backFlows = back
    )
}

/** Węzły typu zadanie w kolejności przebiegu procesu. */
fun Process.tasksInOrder(): List<ProcNode> {
    val l = layout()
    return nodes.filter { it.type == NodeType.TASK }.sortedWith(compareBy({ l.pos[it.id]?.first }, { l.pos[it.id]?.second }))
}

/* ============================================================
 *  Import / eksport BPMN 2.0 XML (zgodny z Camunda, bpmn.io)
 * ============================================================ */

object Bpmn {

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun xmlId(s: String) = if (s.first().isLetter() || s.first() == '_') s else "_$s"

    fun export(p: Process): String {
        val l = p.layout()
        val lanes = p.nodes.map { it.lane }.filter { it.isNotBlank() }.distinct()
        val procId = xmlId("Process_" + p.id.take(8))
        // diagram poziomy: warstwa -> x, pozycja -> y
        val cellW = 180; val cellH = 120; val ox = 60; val oy = 60
        fun center(id: String): Pair<Int, Int> {
            val (lv, ix) = l.pos.getValue(id)
            val offset = (l.maxWidth - l.levelSizes[lv]) * cellH / 2
            return (ox + lv * cellW + cellW / 2) to (oy + offset + ix * cellH + cellH / 2)
        }
        fun size(t: NodeType) = when { t.isEvent -> 36 to 36; t.isGateway -> 50 to 50; else -> 100 to 80 }

        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI" xmlns:dc="http://www.omg.org/spec/DD/20100524/DC" xmlns:di="http://www.omg.org/spec/DD/20100524/DI" id="Definitions_1" targetNamespace="http://bpmn.io/schema/bpmn" exporter="ProjektManager" exporterVersion="1.0">""")
            appendLine("""  <bpmn:process id="$procId" name="${esc(p.name)}" isExecutable="false">""")
            if (p.description.isNotBlank()) appendLine("""    <bpmn:documentation>${esc(p.description)}</bpmn:documentation>""")
            if (lanes.isNotEmpty()) {
                appendLine("""    <bpmn:laneSet id="LaneSet_1">""")
                lanes.forEachIndexed { i, lane ->
                    appendLine("""      <bpmn:lane id="Lane_$i" name="${esc(lane)}">""")
                    p.nodes.filter { it.lane == lane }.forEach { appendLine("""        <bpmn:flowNodeRef>${xmlId(it.id)}</bpmn:flowNodeRef>""") }
                    appendLine("""      </bpmn:lane>""")
                }
                appendLine("""    </bpmn:laneSet>""")
            }
            for (n in p.nodes) {
                val tag = if (n.type == NodeType.TASK && n.lane.isNotBlank()) "userTask" else n.type.bpmnTag
                appendLine("""    <bpmn:$tag id="${xmlId(n.id)}" name="${esc(n.name)}">""")
                p.incoming(n.id).forEach { appendLine("""      <bpmn:incoming>${xmlId(it.id)}</bpmn:incoming>""") }
                p.outgoing(n.id).forEach { appendLine("""      <bpmn:outgoing>${xmlId(it.id)}</bpmn:outgoing>""") }
                appendLine("""    </bpmn:$tag>""")
            }
            for (f in p.flows) {
                if (p.node(f.from) == null || p.node(f.to) == null) continue
                appendLine("""    <bpmn:sequenceFlow id="${xmlId(f.id)}" name="${esc(f.label)}" sourceRef="${xmlId(f.from)}" targetRef="${xmlId(f.to)}" />""")
            }
            appendLine("""  </bpmn:process>""")
            appendLine("""  <bpmndi:BPMNDiagram id="BPMNDiagram_1">""")
            appendLine("""    <bpmndi:BPMNPlane id="BPMNPlane_1" bpmnElement="$procId">""")
            for (n in p.nodes) {
                val (cx, cy) = center(n.id); val (w, h) = size(n.type)
                appendLine("""      <bpmndi:BPMNShape id="${xmlId(n.id)}_di" bpmnElement="${xmlId(n.id)}"${if (n.type.isGateway) " isMarkerVisible=\"true\"" else ""}>""")
                appendLine("""        <dc:Bounds x="${cx - w / 2}" y="${cy - h / 2}" width="$w" height="$h" />""")
                appendLine("""      </bpmndi:BPMNShape>""")
            }
            for (f in p.flows) {
                val a = p.node(f.from) ?: continue; val b = p.node(f.to) ?: continue
                val (ax, ay) = center(a.id); val (bx, by) = center(b.id)
                val aw = size(a.type).first / 2; val bw = size(b.type).first / 2
                appendLine("""      <bpmndi:BPMNEdge id="${xmlId(f.id)}_di" bpmnElement="${xmlId(f.id)}">""")
                if (bx > ax) {
                    appendLine("""        <di:waypoint x="${ax + aw}" y="$ay" />""")
                    if (ay != by) { appendLine("""        <di:waypoint x="${(ax + aw + bx - bw) / 2}" y="$ay" />"""); appendLine("""        <di:waypoint x="${(ax + aw + bx - bw) / 2}" y="$by" />""") }
                    appendLine("""        <di:waypoint x="${bx - bw}" y="$by" />""")
                } else { // pętla – obejście od dołu
                    val low = oy + l.maxWidth * cellH + 20
                    appendLine("""        <di:waypoint x="$ax" y="${ay + size(a.type).second / 2}" />""")
                    appendLine("""        <di:waypoint x="$ax" y="$low" />""")
                    appendLine("""        <di:waypoint x="$bx" y="$low" />""")
                    appendLine("""        <di:waypoint x="$bx" y="${by + size(b.type).second / 2}" />""")
                }
                appendLine("""      </bpmndi:BPMNEdge>""")
            }
            appendLine("""    </bpmndi:BPMNPlane>""")
            appendLine("""  </bpmndi:BPMNDiagram>""")
            appendLine("""</bpmn:definitions>""")
        }
    }

    private val taskTags = setOf(
        "task", "userTask", "serviceTask", "manualTask", "scriptTask", "sendTask", "receiveTask",
        "businessRuleTask", "subProcess", "callActivity", "intermediateCatchEvent", "intermediateThrowEvent"
    )
    private val xorTags = setOf("exclusiveGateway", "inclusiveGateway", "eventBasedGateway", "complexGateway")

    /** Wczytuje wszystkie procesy z pliku .bpmn (bez informacji graficznej – układ liczony automatycznie). */
    fun import(xml: String): List<Process> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(StringReader(xml.removePrefix("﻿")))

        val result = mutableListOf<Process>()
        var procName = ""
        var nodes = mutableListOf<ProcNode>()
        var flows = mutableListOf<ProcFlow>()
        val laneOf = mutableMapOf<String, String>()
        var currentLane: String? = null
        var inProcess = false
        var depth = 0 // zagnieżdżenie w subProcess – elementy wewnątrz pomijamy

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            val tag = parser.name
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when {
                    tag == "process" -> {
                        inProcess = true; procName = parser.getAttributeValue(null, "name") ?: parser.getAttributeValue(null, "id") ?: "Proces"
                        nodes = mutableListOf(); flows = mutableListOf(); laneOf.clear()
                    }
                    !inProcess -> {}
                    tag == "lane" -> { currentLane = parser.getAttributeValue(null, "name") ?: "" }
                    tag == "flowNodeRef" && currentLane != null -> { laneOf[parser.nextText().trim()] = currentLane!! }
                    depth > 0 -> { if (tag == "subProcess") depth++ }
                    tag == "sequenceFlow" -> flows += ProcFlow(
                        id = parser.getAttributeValue(null, "id") ?: ("f_" + flows.size),
                        from = parser.getAttributeValue(null, "sourceRef") ?: "",
                        to = parser.getAttributeValue(null, "targetRef") ?: "",
                        label = parser.getAttributeValue(null, "name") ?: ""
                    )
                    else -> {
                        val type = when (tag) {
                            "startEvent" -> NodeType.START
                            "endEvent" -> NodeType.END
                            "parallelGateway" -> NodeType.AND
                            in xorTags -> NodeType.XOR
                            in taskTags -> NodeType.TASK
                            else -> null
                        }
                        if (type != null) {
                            val id = parser.getAttributeValue(null, "id") ?: ("n_" + nodes.size)
                            nodes += ProcNode(id = id, type = type, name = parser.getAttributeValue(null, "name") ?: "")
                            if (tag == "subProcess") depth = 1
                        }
                    }
                }
                XmlPullParser.END_TAG -> when {
                    tag == "subProcess" && depth > 0 -> { depth-- }
                    tag == "lane" -> { currentLane = null }
                    tag == "process" && inProcess -> {
                        inProcess = false
                        val ids = nodes.map { it.id }.toSet()
                        result += Process(
                            name = procName,
                            nodes = nodes.map { it.copy(lane = laneOf[it.id] ?: "") },
                            flows = flows.filter { it.from in ids && it.to in ids }
                        )
                    }
                }
            }
        }
        return result
    }
}
