package com.irvingguerra.litedash.feature.map

import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Escritor mínimo de LDM0 para las pruebas: sigue exactamente `prototipos/mapas/armar_mapa.py` (cabecera de 64 B,
 * celdas de 0.01° ordenadas, vértices ordenados por celda, medias aristas con permisos, aristas, forma con varints
 * zigzag desde el vértice de origen, nombres y vueltas ordenadas por vía).
 */
internal object LdmWriter {
    /** Tramo de [a] a [b] (vértices originales); [oneway] 1 = solo a→b, -1 = solo b→a, 0 = los dos. */
    data class Edge(
        val a: Int, val b: Int, val inner: List<IntArray> = emptyList(), val cls: Int = 6, val maxKmh: Int = 0,
        val name: String = "", val oneway: Int = 0,
    )

    /** Vuelta en el vértice original [via]: [kind] 0 = prohibida, 1 = obligatoria. */
    data class Turn(val via: Int, val inEdge: Int, val outEdge: Int, val kind: Int)

    /**
     * Marca del camino (como `marks` de armar_mapa.py, struct «<IHBBI»): en el tramo [target] (índice en la lista) a [pos]
     * (0–65535 desde su vértice [Edge.a]) o, con [edge] = false, en el vértice original [target]; [type] (5 = radar),
     * [sense] (0 cualquiera, 1 ida, 2 vuelta) y [value] (km/h de un radar).
     */
    data class Mark(val target: Int, val edge: Boolean, val pos: Int, val type: Int, val sense: Int = 0, val value: Int = 0, val text: String? = null)

    /** Carriles de un tramo (como el perfil de armar_mapa.py): total, ida, vuelta, flechas de ida y vuelta, letrero. */
    data class Lanes(
        val total: Int = 0, val fwd: Int = 0, val bwd: Int = 0, val turnF: String? = null, val turnB: String? = null,
        val dest: String? = null, val destRef: String? = null,
    )

    fun cellOf(lat: Int, lon: Int): Int =
        ((lat / 1e6 + 90) / 0.01).toInt() * 65536 + ((lon / 1e6 + 180) / 0.01).toInt()

    /** Igual que dist_dm de armar_mapa.py, en decímetros. */
    private fun distDm(aLat: Int, aLon: Int, bLat: Int, bLon: Int): Double {
        val lat = Math.toRadians((aLat + bLat) / 2e6)
        val dy = (bLat - aLat) * 0.111195
        val dx = (bLon - aLon) * 0.111195 * cos(lat)
        return sqrt(dx * dx + dy * dy) * 10
    }

    fun lengthDm(e: Edge, vertices: List<IntArray>): Long {
        val pts = listOf(vertices[e.a]) + e.inner + listOf(vertices[e.b])
        var sum = 0.0
        for (k in 0 until pts.size - 1) sum += distDm(pts[k][0], pts[k][1], pts[k + 1][0], pts[k + 1][1])
        return Math.round(sum)
    }

    /**
     * Escribe el archivo; regresa el número nuevo de cada vértice original (ya ordenados por celda). Con [roundabouts]
     * (índices de tramos) o [marks] sale un LDM1 sin dibujo, con perfiles (esos tramos llevan la bandera de glorieta) y
     * sus marcas. [wideProfiles] = índice de perfil de 4 bytes (armar_mapa.py lo usa con más de 65 535 perfiles).
     */
    fun write(
        file: File, vertices: List<IntArray>, edges: List<Edge>, turns: List<Turn>, roundabouts: Set<Int> = emptySet(),
        marks: List<Mark> = emptyList(), wideProfiles: Boolean = false, lanes: Map<Int, Lanes> = emptyMap(), leftHand: Boolean = false,
    ): IntArray {
        val ldm1 = roundabouts.isNotEmpty() || marks.isNotEmpty() || lanes.isNotEmpty()
        val base = if (ldm1) 128 else 64
        val order = vertices.indices.sortedWith(
            compareBy<Int>({ cellOf(vertices[it][0], vertices[it][1]) }, { vertices[it][0] }, { vertices[it][1] }),
        )
        val index = IntArray(vertices.size)
        order.forEachIndexed { i, v -> index[v] = i }

        val names = ArrayList<String>()
        val nameId = HashMap<String, Int>()
        val shape = ByteArrayOutputStream()
        val edgeRows = ArrayList<LongArray>() // largo, clase, máxima, nombre, forma
        for (e in edges) {
            val nm = nameId.getOrPut(e.name) { names += e.name; names.size - 1 }
            val off = shape.size()
            varint(shape, e.inner.size.toLong())
            var pla = vertices[e.a][0]
            var plo = vertices[e.a][1]
            for (p in e.inner) {
                varint(shape, zig(p[0] - pla))
                varint(shape, zig(p[1] - plo))
                pla = p[0]
                plo = p[1]
            }
            edgeRows += longArrayOf(lengthDm(e, vertices), e.cls.toLong(), e.maxKmh.toLong(), nm.toLong(), off.toLong())
        }

        fun sid(t: String?): Int = if (t == null) -1 else nameId.getOrPut(t) { names += t; names.size - 1 }
        val laneRows = lanes.entries.sortedBy { it.key }.map { (e, l) -> e to intArrayOf(sid(l.turnF), sid(l.turnB), sid(l.destRef), sid(l.dest)) }
        val markText = marks.map { sid(it.text) }

        // Medias aristas por vértice nuevo (target, arista con bit 31, permisos).
        val out = Array(vertices.size) { ArrayList<IntArray>() }
        edges.forEachIndexed { ei, e ->
            val fwd = e.oneway >= 0
            val back = e.oneway <= 0
            out[index[e.a]] += intArrayOf(index[e.b], ei, (if (fwd) 1 else 0) or (if (back) 2 else 0))
            out[index[e.b]] += intArrayOf(index[e.a], ei or Int.MIN_VALUE, (if (back) 1 else 0) or (if (fwd) 2 else 0))
        }

        val mapped = turns.map { intArrayOf(index[it.via], it.inEdge, it.outEdge, it.kind) }
            .sortedWith(compareBy<IntArray>({ it[0] }, { it[1] }, { it[2] }, { it[3] }))

        val body = Le()
        val sec = IntArray(7)
        // celdas
        sec[0] = base + body.size()
        var last = Int.MIN_VALUE
        for (i in order.indices) {
            val v = order[i]
            val c = cellOf(vertices[v][0], vertices[v][1])
            if (c != last) {
                body.u32(c); body.u32(i); last = c
            }
        }
        val cellCount = (base + body.size() - sec[0]) / 8
        // vértices
        sec[1] = base + body.size()
        var first = 0
        for (i in order.indices) {
            val v = order[i]
            body.u32(vertices[v][0]); body.u32(vertices[v][1]); body.u32(first)
            first += out[i].size
        }
        // medias
        sec[2] = base + body.size()
        for (lst in out) for (h in lst) {
            body.u32(h[0]); body.u32(h[1]); body.u8(h[2])
        }
        // aristas
        sec[3] = base + body.size()
        for (r in edgeRows) {
            body.u32(r[0].toInt()); body.u8(r[1].toInt()); body.u8(r[2].toInt()); body.u32(r[3].toInt()); body.u32(r[4].toInt())
        }
        // forma
        sec[4] = base + body.size()
        body.bytes(shape.toByteArray())
        // nombres
        sec[5] = base + body.size()
        val blob = ByteArrayOutputStream()
        val offs = names.map { s -> blob.size().also { blob.write(s.toByteArray(Charsets.UTF_8)) } }
        body.u32(names.size)
        offs.forEach { body.u32(it) }
        body.bytes(blob.toByteArray())
        // vueltas
        sec[6] = base + body.size()
        for (t in mapped) {
            body.u32(t[0]); body.u32(t[1]); body.u32(t[2]); body.u8(t[3])
        }

        // perfiles (LDM1): por tramo, 0 = nada o 1 = glorieta; el renglón 0 vacío y el 1 con la bandera
        var oEdgeProfile = 0
        var oProfiles = 0
        if (ldm1) {
            oEdgeProfile = base + body.size()
            val laneRow = laneRows.mapIndexed { i, (e, _) -> e to i + 2 }.toMap()
            for (e in edges.indices) {
                val p = laneRow[e] ?: if (e in roundabouts) 1 else 0
                if (wideProfiles) body.u32(p) else body.u16(p)
            }
            oProfiles = base + body.size()
            for (flags in intArrayOf(0, 1)) {
                body.u8(flags)
                repeat(7) { body.u8(0) }
                repeat(5) { body.u32(-1) }
            }
            // Un renglón por tramo con carriles: banderas, capa, total, ida, vuelta, ancho, relleno y los 5 textos.
            for ((e, t) in laneRows) {
                val l = lanes.getValue(e)
                body.u8(if (e in roundabouts) 1 else 0); body.u8(0); body.u8(l.total); body.u8(l.fwd); body.u8(l.bwd); body.u8(0); body.u16(0)
                body.u32(t[0]); body.u32(t[1]); body.u32(-1); body.u32(t[3]); body.u32(t[2])
            }
        }

        // marcas (LDM1): ordenadas por destino (el tramo con el bit 31, sin signo), sin texto
        val oMarks = base + body.size()
        val rows = marks.mapIndexed { i, m -> Triple(if (m.edge) (m.target.toLong() or 0x80000000L) else index[m.target].toLong(), m, markText[i]) }.sortedBy { it.first }
        for ((dest, m, t) in rows) {
            body.u32(dest.toInt()); body.u16(m.pos); body.u8(m.type or (m.sense shl 6)); body.u8(m.value); body.u32(t)
        }

        val head = Le()
        head.bytes((if (ldm1) "LDM1" else "LDM0").toByteArray(Charsets.US_ASCII))
        head.u16(if (ldm1) 1 else 0); head.u16(0)
        for (c in intArrayOf(cellCount, vertices.size, out.sumOf { it.size }, edges.size, names.size, mapped.size)) head.u32(c)
        for (o in sec) head.u32(o)
        if (ldm1) {
            head.u32(0) // fecha de OSM
            head.u32(2 + laneRows.size) // perfiles
            head.u32(marks.size) // marcas
            head.u32(oEdgeProfile); head.u32(oProfiles); head.u32(oMarks)
            head.u8(if (wideProfiles) 4 else 2); head.u8(if (leftHand) 1 else 0) // ancho del índice de perfil; 1 = por la izquierda
        }
        while (head.size() < base) head.u8(0)
        file.writeBytes(head.toByteArray() + body.toByteArray())
        return index
    }

    private fun zig(v: Int): Long = (((v shl 1) xor (v shr 31)).toLong()) and 0xFFFFFFFFL

    private fun varint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (v >= 0x80) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    /** Bytes en little-endian. */
    private class Le : ByteArrayOutputStream() {
        fun u8(v: Int) = write(v and 0xFF)
        fun u16(v: Int) {
            u8(v); u8(v shr 8)
        }

        fun u32(v: Int) {
            u8(v); u8(v shr 8); u8(v shr 16); u8(v shr 24)
        }

        fun bytes(b: ByteArray) = write(b, 0, b.size)
    }
}
