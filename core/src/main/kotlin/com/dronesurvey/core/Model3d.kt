package com.dronesurvey.core

import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 3D results from WebODM or Meshroom, read into one model the phone can draw: PLY (ascii and binary, points or mesh),
 * LAS 1.0-1.4 (uncompressed) and OBJ + MTL. Files are read as a stream; the numbers go straight into direct (off-heap)
 * buffers so a big file doesn't fill the Java heap.
 *
 * Georeferenced output is in UTM metres (x ~ 600000, y ~ 4300000), which a Float can't hold to the millimetre. Every
 * reader keeps coordinates in Double relative to the first vertex, finds the bounding-box centre in Double, and only then
 * stores centred Floats. The centre is kept in [Model3d.centerX]/[Model3d.centerY]/[Model3d.centerZ].
 */
enum class ModelKind { POINTS, MESH }

enum class UpAxis { X, Y, Z }

/** A file we can't read, with a message a pilot can act on. */
class ModelFormatException(message: String) : IOException(message)

data class Rgb(val r: Float, val g: Float, val b: Float)

/**
 * One draw call of a mesh: corners [firstCorner, firstCorner + count) (three per triangle) drawn with [texture] if it loads,
 * else the material colour [kd], else grey.
 */
data class DrawGroup(val firstCorner: Int, val count: Int, val material: String?, val texture: File?, val kd: Rgb?)

class Model3d(
    val kind: ModelKind,
    /** x, y, z per point (POINTS) or per triangle corner (MESH, triangles expanded, no index), centred. position 0, limit 3 per vertex. */
    val positions: FloatBuffer,
    /** R, G, B, A bytes per point or corner, or null when the file has no colour. */
    val colors: ByteBuffer?,
    /** u, v per corner (OBJ texture coordinates, v up as in the file), or null. */
    val uvs: FloatBuffer?,
    /** The face normal repeated on each corner of the face (MESH only). */
    val normals: FloatBuffer?,
    /** Draw groups (MESH only; empty for POINTS). */
    val groups: List<DrawGroup>,
    /** Bounding box after centring, metres (or the file's units). */
    val min: FloatArray,
    val max: FloatArray,
    /** The centre that was subtracted, in the file's own coordinates. */
    val centerX: Double,
    val centerY: Double,
    val centerZ: Double,
    /** Points or triangles drawn, and how many the file holds. */
    val shown: Long,
    val total: Long,
    val warnings: List<String>,
) {
    val vertexCount: Int get() = positions.limit() / 3
    fun extent(axis: Int): Float = max[axis] - min[axis]

    /** Half the bounding-box diagonal (at least a few millimetres so a camera never divides by zero). */
    val radius: Float get() {
        val dx = extent(0); val dy = extent(1); val dz = extent(2)
        return max(0.005f, 0.5f * sqrt(dx * dx + dy * dy + dz * dz))
    }

    /** Terrain is flat-ish, so the axis with the smallest extent is probably up. ODM output is Z-up; Meshroom is usually Y-up. */
    val upGuess: UpAxis get() {
        val ex = extent(0); val ey = extent(1); val ez = extent(2)
        return when {
            ez <= ex && ez <= ey -> UpAxis.Z
            ey <= ex && ey <= ez -> UpAxis.Y
            else -> UpAxis.X
        }
    }

    val textureCount: Int get() = groups.mapNotNull { it.texture }.distinct().size

    /** "1.2M points" or "430k triangles · 12 textures". */
    fun statsLine(): String = when (kind) {
        ModelKind.POINTS -> "${shortCount(shown)} points"
        ModelKind.MESH -> {
            val t = textureCount
            "${shortCount(shown)} triangles" + (if (t > 0) " · $t texture" + (if (t == 1) "" else "s") else "")
        }
    }

    companion object {
        /** 950, 1.5k, 430k, 2.0M. */
        fun shortCount(n: Long): String = when {
            n < 1_000 -> n.toString()
            n < 10_000 -> String.format(Locale.US, "%.1fk", n / 1000.0)
            n < 1_000_000 -> "${(n + 500) / 1000}k"
            else -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
        }
    }
}

object Model3dReader {
    /** A phone survives this many points (16 bytes each with colour) ... */
    const val MAX_POINTS = 2_000_000
    /** ... and this many triangles (about 100 bytes each with uv and normals, expanded). */
    const val MAX_TRIANGLES = 700_000

    const val LAZ_MESSAGE = "LAZ is compressed: in WebODM download the point cloud as PLY or LAS instead."
    const val GLTF_MESSAGE = "glTF/GLB isn't supported yet: in WebODM download the Textured model (OBJ zip) or the point cloud as PLY instead."

    /** Reads by extension (.ply, .las, .obj; .laz and .glb/.gltf are refused with a helpful message). */
    fun read(file: File, maxPoints: Int = MAX_POINTS, maxTriangles: Int = MAX_TRIANGLES): Model3d {
        if (!file.isFile) throw ModelFormatException("The file ${file.name} is missing.")
        return when (file.extension.lowercase(Locale.US)) {
            "ply" -> FileInputStream(file).use { readPly(it, maxPoints, maxTriangles) }
            "las" -> FileInputStream(file).use { readLas(it, maxPoints) }
            "obj" -> readObj(file, maxPoints, maxTriangles)
            "laz" -> throw ModelFormatException(LAZ_MESSAGE)
            "glb", "gltf" -> throw ModelFormatException(GLTF_MESSAGE)
            else -> throw ModelFormatException("Can't open .${file.extension} files: use PLY, LAS or OBJ.")
        }
    }

    // ------------------------------------------------------------------------------------------------ PLY

    private enum class PType(val size: Int) {
        I8(1), U8(1), I16(2), U16(2), I32(4), U32(4), F32(4), F64(8);

        companion object {
            fun of(s: String): PType = when (s) {
                "char", "int8" -> I8; "uchar", "uint8" -> U8
                "short", "int16" -> I16; "ushort", "uint16" -> U16
                "int", "int32" -> I32; "uint", "uint32" -> U32
                "float", "float32" -> F32; "double", "float64" -> F64
                else -> throw ModelFormatException("This PLY file uses an unknown number type \"$s\".")
            }
        }
    }

    private class PProp(val name: String, val type: PType, val countType: PType?)
    private class PElem(val name: String, val count: Long) {
        val props = ArrayList<PProp>()
        fun index(vararg names: String): Int = props.indexOfFirst { p -> p.countType == null && names.any { it == p.name } }
    }

    private fun decode(bb: ByteBuffer, off: Int, t: PType): Double = when (t) {
        PType.I8 -> bb.get(off).toDouble()
        PType.U8 -> (bb.get(off).toInt() and 0xFF).toDouble()
        PType.I16 -> bb.getShort(off).toDouble()
        PType.U16 -> (bb.getShort(off).toInt() and 0xFFFF).toDouble()
        PType.I32 -> bb.getInt(off).toDouble()
        PType.U32 -> (bb.getInt(off).toLong() and 0xFFFFFFFFL).toDouble()
        PType.F32 -> bb.getFloat(off).toDouble()
        PType.F64 -> bb.getDouble(off)
    }

    /** A colour value scaled to 0..1 from its type (uchar /255, ushort /65535, float as is, or /255 if it looks like 0..255). */
    private fun colour01(v: Double, t: PType): Float {
        val x = when (t) {
            PType.U16 -> v / 65535.0
            PType.F32, PType.F64 -> if (v > 1.0) v / 255.0 else v
            else -> v / 255.0
        }
        return x.coerceIn(0.0, 1.0).toFloat()
    }

    /** Reads one element record, binary or ascii. Values of scalar properties land in [vals]; the list named [listName] in [list]. */
    private class PlyRecords(private val e: PElem, private val src: ByteSource, order: ByteOrder?, private val ascii: AsciiTokens?) {
        private val props = e.props
        private val fixed = order != null && props.all { it.countType == null }
        private val recSize = props.sumOf { it.type.size }
        private val offs = IntArray(props.size).also { var o = 0; for (i in props.indices) { it[i] = o; o += props[i].type.size } }
        private val rec = ByteArray(max(recSize, 8))
        private val recBB = ByteBuffer.wrap(rec).order(order ?: ByteOrder.LITTLE_ENDIAN)
        val vals = DoubleArray(props.size)
        var listName: String? = null
        var list = IntArray(16)
        var listCount = 0

        private fun scalar(t: PType): Double {
            if (ascii != null) return ascii.double()
            src.readFully(rec, 0, t.size)
            return decode(recBB, 0, t)
        }

        fun skip() { if (fixed) src.skipFully(recSize.toLong()) else read() }

        fun read() {
            if (fixed) {
                src.readFully(rec, 0, recSize)
                for (i in props.indices) vals[i] = decode(recBB, offs[i], props[i].type)
                return
            }
            for (i in props.indices) {
                val p = props[i]
                val ct = p.countType
                if (ct == null) { vals[i] = scalar(p.type); continue }
                val n = scalar(ct).toLong()
                if (n < 0 || n > 100_000) throw ModelFormatException("This PLY file has a damaged ${e.name} list.")
                val collect = p.name == listName
                if (collect) { if (list.size < n) list = IntArray(n.toInt() * 2); listCount = n.toInt() }
                for (j in 0 until n.toInt()) {
                    val v = scalar(p.type)
                    if (collect) list[j] = if (v >= 0 && v <= Int.MAX_VALUE) v.toInt() else -1
                }
                vals[i] = Double.NaN
            }
        }
    }

    fun readPly(input: InputStream, maxPoints: Int = MAX_POINTS, maxTriangles: Int = MAX_TRIANGLES): Model3d = guard("PLY") {
        val src = ByteSource(input)
        val line = LineBuf()
        if (!src.readLine(line) || line.string().trim() != "ply") throw ModelFormatException("This isn't a PLY file (it doesn't start with \"ply\").")
        var format: String? = null
        val elems = ArrayList<PElem>()
        while (true) {
            if (!src.readLine(line)) throw ModelFormatException("This PLY file's header never ends.")
            val t = line.string().trim().split(WS)
            when (t[0]) {
                "format" -> format = t.getOrNull(1)
                "element" -> elems += PElem(t[1], t[2].toLong())
                "property" -> {
                    val e = elems.lastOrNull() ?: throw ModelFormatException("This PLY file's header is damaged.")
                    e.props += if (t[1] == "list") PProp(t[4], PType.of(t[3]), PType.of(t[2])) else PProp(t[2], PType.of(t[1]), null)
                }
                "end_header" -> break
                else -> {}
            }
        }
        val order = when (format) {
            "ascii" -> null
            "binary_little_endian" -> ByteOrder.LITTLE_ENDIAN
            "binary_big_endian" -> ByteOrder.BIG_ENDIAN
            else -> throw ModelFormatException("Unknown PLY format \"$format\".")
        }
        val ascii = if (order == null) AsciiTokens(src) else null
        val ve = elems.firstOrNull { it.name == "vertex" } ?: throw ModelFormatException("This PLY file has no vertices.")
        val fe = elems.firstOrNull { it.name == "face" && it.count > 0 }
        val faceList = fe?.props?.firstOrNull { it.countType != null && (it.name == "vertex_indices" || it.name == "vertex_index") }
        val isMesh = fe != null && faceList != null
        val ix = ve.index("x"); val iy = ve.index("y"); val iz = ve.index("z")
        if (ix < 0 || iy < 0 || iz < 0) throw ModelFormatException("This PLY file's vertices have no x, y, z.")
        val ir = ve.index("red", "diffuse_red"); val ig = ve.index("green", "diffuse_green"); val ib = ve.index("blue", "diffuse_blue")
        val hasColor = ir >= 0 && ig >= 0 && ib >= 0
        val warnings = ArrayList<String>()

        if (!isMesh) {
            val n = ve.count
            if (n <= 0) throw ModelFormatException("This PLY file has no points.")
            val keep = minOf(n, maxPoints.toLong()).toInt()
            val sampler = Sampler(n, keep.toLong())
            val pos = FloatSink(3L * keep)
            val col = if (hasColor) ByteSink(4L * keep) else null
            val b = DBounds()
            for (e in elems) {
                val r = PlyRecords(e, src, order, ascii)
                if (e !== ve) { for (i in 0 until e.count) r.skip(); continue }
                for (i in 0 until n) {
                    if (!sampler.keep(i)) { r.skip(); continue }
                    r.read()
                    b.addPoint(r.vals[ix], r.vals[iy], r.vals[iz], pos)
                    col?.addRgba(colour01(r.vals[ir], ve.props[ir].type), colour01(r.vals[ig], ve.props[ig].type), colour01(r.vals[ib], ve.props[ib].type))
                }
                break // nothing after the vertices matters for a point cloud
            }
            if (keep < n) warnings += "Showing ${Model3d.shortCount(keep.toLong())} of ${Model3d.shortCount(n)} points"
            return@guard finish(ModelKind.POINTS, pos, col, null, null, emptyList(), b, keep.toLong(), n, warnings)
        }

        // Mesh: keep every vertex (faces index them), expand the triangles we keep.
        val nv = ve.count
        if (nv > Int.MAX_VALUE / 4) throw ModelFormatException("This mesh has too many vertices for a phone.")
        val vpos = FloatSink(3L * nv)
        val vcol = if (hasColor) ByteSink(4L * nv) else null
        val b = DBounds()
        val nFaces = fe!!.count
        val k = ceilDiv(nFaces, maxTriangles.toLong())
        val mesh = MeshOut(minOf(nFaces, maxTriangles.toLong()), withColor = hasColor, withUv = false)
        var verticesRead = false
        var triIndex = 0L
        var bad = 0L
        for (e in elems) {
            val r = PlyRecords(e, src, order, ascii)
            when {
                e === ve -> {
                    for (i in 0 until nv) {
                        r.read()
                        b.addPoint(r.vals[ix], r.vals[iy], r.vals[iz], vpos)
                        vcol?.addRgba(colour01(r.vals[ir], ve.props[ir].type), colour01(r.vals[ig], ve.props[ig].type), colour01(r.vals[ib], ve.props[ib].type))
                    }
                    verticesRead = true
                }
                e === fe -> {
                    if (!verticesRead) throw ModelFormatException("This PLY file lists its faces before its vertices, which isn't supported.")
                    r.listName = faceList!!.name
                    val nvi = vpos.size / 3
                    for (f in 0 until e.count) {
                        r.read()
                        val c = r.listCount
                        val l = r.list
                        for (t in 1 until c - 1) {
                            if (triIndex++ % k != 0L) continue
                            val a = l[0]; val bb = l[t]; val cc = l[t + 1]
                            if (a < 0 || bb < 0 || cc < 0 || a >= nvi || bb >= nvi || cc >= nvi) { bad++; continue }
                            mesh.addTriangle(vpos, vcol, null, a, bb, cc, -1, -1, -1)
                        }
                    }
                    break // nothing after the faces is needed
                }
                else -> for (i in 0 until e.count) r.skip()
            }
        }
        if (mesh.triangles == 0L) throw ModelFormatException("This PLY mesh has no usable faces.")
        if (k > 1) warnings += "Showing ${Model3d.shortCount(mesh.triangles)} of ${Model3d.shortCount(triIndex)} triangles"
        if (bad > 0) warnings += "Skipped $bad faces with bad vertex numbers"
        val groups = listOf(DrawGroup(0, mesh.corners, null, null, null))
        finish(ModelKind.MESH, mesh.pos, mesh.col, null, mesh.nrm, groups, b, mesh.triangles, triIndex, warnings)
    }

    // ------------------------------------------------------------------------------------------------ LAS

    /** Smallest record for each point format 0..10 (LAS 1.4 table). */
    private val LAS_MIN_RECORD = intArrayOf(20, 28, 26, 34, 57, 63, 30, 36, 38, 59, 67)

    fun readLas(input: InputStream, maxPoints: Int = MAX_POINTS): Model3d = guard("LAS") {
        val src = ByteSource(input)
        val h = ByteArray(375)
        try { src.readFully(h, 0, 227) } catch (e: EOFException) { throw ModelFormatException("This LAS file is too short to be real.") }
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        if (h[0] != 'L'.code.toByte() || h[1] != 'A'.code.toByte() || h[2] != 'S'.code.toByte() || h[3] != 'F'.code.toByte())
            throw ModelFormatException("This isn't a LAS file (no LASF signature).")
        val minor = h[25].toInt() and 0xFF
        val headerSize = bb.getShort(94).toInt() and 0xFFFF
        val offsetToPoints = bb.getInt(96).toLong() and 0xFFFFFFFFL
        val fmtRaw = h[104].toInt() and 0xFF
        if (fmtRaw and 0xC0 != 0) throw ModelFormatException(LAZ_MESSAGE) // LASzip sets the top bits
        val fmt = fmtRaw and 0x3F
        if (fmt > 10) throw ModelFormatException("LAS point format $fmt isn't supported.")
        val recLen = bb.getShort(105).toInt() and 0xFFFF
        if (recLen < LAS_MIN_RECORD[fmt]) throw ModelFormatException("This LAS file's point records are too short for format $fmt.")
        var count = bb.getInt(107).toLong() and 0xFFFFFFFFL
        val sx = bb.getDouble(131); val sy = bb.getDouble(139); val sz = bb.getDouble(147)
        val ox = bb.getDouble(155); val oy = bb.getDouble(163); val oz = bb.getDouble(171)
        var read = 227
        if (minor >= 4 && headerSize >= 375 && offsetToPoints >= 375) {
            src.readFully(h, 227, 375 - 227); read = 375
            val c64 = bb.getLong(247)
            if (c64 > 0) count = c64
        }
        if (offsetToPoints < read) throw ModelFormatException("This LAS file's header is damaged.")
        src.skipFully(offsetToPoints - read)
        if (count <= 0) throw ModelFormatException("This LAS file has no points.")
        val rgbOff = when (fmt) { 2 -> 20; 3, 5 -> 28; 7, 8, 10 -> 30; else -> -1 }

        val keep = minOf(count, maxPoints.toLong()).toInt()
        val sampler = Sampler(count, keep.toLong())
        val pos = FloatSink(3L * keep)
        val raw = if (rgbOff >= 0) ByteBuffer.allocateDirect(keep * 6).order(ByteOrder.nativeOrder()).asShortBuffer() else null
        var maxRaw = 0
        val b = DBounds()
        val batch = maxOf(1, 65536 / recLen)
        val chunk = ByteArray(batch * recLen)
        val cb = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        val warnings = ArrayList<String>()
        var i = 0L
        var kept = 0
        outer@ while (i < count) {
            val n = minOf(batch.toLong(), count - i).toInt()
            try { src.readFully(chunk, 0, n * recLen) } catch (e: EOFException) {
                warnings += "File ended early: read ${Model3d.shortCount(i)} of ${Model3d.shortCount(count)} points"
                break@outer
            }
            for (j in 0 until n) {
                if (sampler.keep(i + j) && kept < keep) {
                    val o = j * recLen
                    b.addPoint(cb.getInt(o) * sx + ox, cb.getInt(o + 4) * sy + oy, cb.getInt(o + 8) * sz + oz, pos)
                    if (raw != null) {
                        val r = cb.getShort(o + rgbOff).toInt() and 0xFFFF
                        val g = cb.getShort(o + rgbOff + 2).toInt() and 0xFFFF
                        val bl = cb.getShort(o + rgbOff + 4).toInt() and 0xFFFF
                        maxRaw = maxOf(maxRaw, r, g, bl)
                        raw.put(r.toShort()); raw.put(g.toShort()); raw.put(bl.toShort())
                    }
                    kept++
                }
            }
            i += n
        }
        if (kept == 0) throw ModelFormatException("This LAS file has no points.")
        var col: ByteSink? = null
        // Many tools write 0..255 instead of the spec's 0..65535, and some write no colour at all (all zero).
        if (raw != null && maxRaw > 0) {
            col = ByteSink(4L * kept)
            val shift = if (maxRaw <= 255) 0 else 8
            for (p in 0 until kept) {
                col.addRaw((raw.get(p * 3).toInt() and 0xFFFF) shr shift, (raw.get(p * 3 + 1).toInt() and 0xFFFF) shr shift, (raw.get(p * 3 + 2).toInt() and 0xFFFF) shr shift)
            }
        }
        if (keep < count) warnings.add(0, "Showing ${Model3d.shortCount(kept.toLong())} of ${Model3d.shortCount(count)} points")
        finish(ModelKind.POINTS, pos, col, null, null, emptyList(), b, kept.toLong(), count, warnings)
    }

    // ------------------------------------------------------------------------------------------------ OBJ

    private class Mtl(var kd: Rgb? = null, var texture: File? = null)
    private class Run(val start: Int, val material: String?)

    fun readObj(file: File, maxPoints: Int = MAX_POINTS, maxTriangles: Int = MAX_TRIANGLES): Model3d = guard("OBJ") {
        val dir = file.absoluteFile.parentFile ?: File(".")
        // Pass 1: count vertices and triangles so the buffers are sized once and the cap can be applied evenly.
        var nV = 0L; var nVt = 0L; var nTri = 0L; var vColors = false; var firstV = true
        val line = LineBuf()
        val tk = Tokens()
        FileInputStream(file).use { ins ->
            val src = ByteSource(ins)
            while (src.readLine(line)) {
                val n = tk.split(line)
                if (n == 0) continue
                when {
                    tk.isWord(line, 0, "v") -> { nV++; if (firstV) { vColors = n >= 7; firstV = false } }
                    tk.isWord(line, 0, "vt") -> nVt++
                    tk.isWord(line, 0, "f") -> if (n >= 4) nTri += n - 3
                }
            }
        }
        if (nV == 0L) throw ModelFormatException("This OBJ file has no vertices.")
        val warnings = ArrayList<String>()
        val isMesh = nTri > 0
        val b = DBounds()
        val materials = HashMap<String, Mtl>()

        if (!isMesh) {
            val keep = minOf(nV, maxPoints.toLong()).toInt()
            val sampler = Sampler(nV, keep.toLong())
            val pos = FloatSink(3L * keep)
            val col = if (vColors) ByteSink(4L * keep) else null
            var vi = 0L
            FileInputStream(file).use { ins ->
                val src = ByteSource(ins)
                while (src.readLine(line)) {
                    val n = tk.split(line)
                    if (n < 4 || !tk.isWord(line, 0, "v")) continue
                    if (sampler.keep(vi++)) {
                        b.addPoint(tk.double(line, 1), tk.double(line, 2), tk.double(line, 3), pos)
                        if (col != null) {
                            if (n >= 7) col.addRgba(objColour(tk.double(line, n - 3)), objColour(tk.double(line, n - 2)), objColour(tk.double(line, n - 1)))
                            else col.addRgba(0.8f, 0.8f, 0.8f)
                        }
                    }
                }
            }
            if (keep < nV) warnings += "Showing ${Model3d.shortCount(keep.toLong())} of ${Model3d.shortCount(nV)} points"
            return@guard finish(ModelKind.POINTS, pos, col, null, null, emptyList(), b, keep.toLong(), nV, warnings)
        }

        if (nV > Int.MAX_VALUE / 4 || nVt > Int.MAX_VALUE / 4) throw ModelFormatException("This mesh has too many vertices for a phone.")
        val k = ceilDiv(nTri, maxTriangles.toLong())
        val vpos = FloatSink(3L * nV)
        val vcol = if (vColors) ByteSink(4L * nV) else null
        val vt = if (nVt > 0) FloatSink(2L * nVt) else null
        val mesh = MeshOut(minOf(nTri, maxTriangles.toLong()), withColor = vColors, withUv = vt != null)
        val runs = ArrayList<Run>()
        var runStart = 0
        var material: String? = null
        var triIndex = 0L
        var bad = 0L
        var cornerV = IntArray(16)
        var cornerT = IntArray(16)
        val missingMtl = ArrayList<String>()
        FileInputStream(file).use { ins ->
            val src = ByteSource(ins)
            while (src.readLine(line)) {
                val n = tk.split(line)
                if (n == 0) continue
                when {
                    tk.isWord(line, 0, "v") -> {
                        if (n < 4) throw ModelFormatException("This OBJ file has a vertex without x, y, z.")
                        b.addPoint(tk.double(line, 1), tk.double(line, 2), tk.double(line, 3), vpos)
                        if (vcol != null) {
                            if (n >= 7) vcol.addRgba(objColour(tk.double(line, n - 3)), objColour(tk.double(line, n - 2)), objColour(tk.double(line, n - 1)))
                            else vcol.addRgba(0.8f, 0.8f, 0.8f)
                        }
                    }
                    tk.isWord(line, 0, "vt") -> {
                        vt!!.add(if (n > 1) tk.double(line, 1).toFloat() else 0f)
                        vt.add(if (n > 2) tk.double(line, 2).toFloat() else 0f)
                    }
                    tk.isWord(line, 0, "f") -> {
                        val c = n - 1
                        if (c < 3) continue
                        if (cornerV.size < c) { cornerV = IntArray(c * 2); cornerT = IntArray(c * 2) }
                        val nvNow = vpos.size / 3
                        val ntNow = (vt?.size ?: 0) / 2
                        var ok = true
                        for (j in 0 until c) {
                            val s = tk.start(j + 1); val e = tk.end(j + 1)
                            var slash = s
                            while (slash < e && line.data[slash] != '/'.code.toByte()) slash++
                            val v = resolveIndex(parseLong(line.data, s, slash), nvNow)
                            var t = -1
                            if (slash < e) {
                                val ts = slash + 1
                                var te = ts
                                while (te < e && line.data[te] != '/'.code.toByte()) te++
                                if (te > ts) t = resolveIndex(parseLong(line.data, ts, te), ntNow)
                            }
                            if (v < 0) ok = false
                            cornerV[j] = v; cornerT[j] = t
                        }
                        for (t in 1 until c - 1) {
                            if (triIndex++ % k != 0L) continue
                            if (!ok) { bad++; continue }
                            mesh.addTriangle(vpos, vcol, vt, cornerV[0], cornerV[t], cornerV[t + 1], cornerT[0], cornerT[t], cornerT[t + 1])
                        }
                    }
                    tk.isWord(line, 0, "usemtl") -> {
                        val name = if (n > 1) tk.rest(line, 1) else ""
                        if (name != material) {
                            if (mesh.corners > runStart) runs += Run(runStart, material)
                            runStart = mesh.corners
                            material = name
                        }
                    }
                    tk.isWord(line, 0, "mtllib") -> if (n > 1) {
                        val rest = tk.rest(line, 1)
                        val whole = File(dir, rest.replace('\\', '/'))
                        val files = if (whole.isFile) listOf(whole) else (1 until n).map { File(dir, tk.word(line, it).replace('\\', '/')) }
                        for (f in files) if (f.isFile) readMtl(f, materials) else missingMtl += f.name
                    }
                }
            }
        }
        if (mesh.corners > runStart) runs += Run(runStart, material)
        if (mesh.triangles == 0L) throw ModelFormatException("This OBJ file has no usable faces.")
        val groups = runs.mapIndexed { idx, r ->
            val end = if (idx + 1 < runs.size) runs[idx + 1].start else mesh.corners
            val m = r.material?.let { materials[it] }
            DrawGroup(r.start, end - r.start, r.material, m?.texture, m?.kd)
        }
        if (k > 1) warnings += "Showing ${Model3d.shortCount(mesh.triangles)} of ${Model3d.shortCount(triIndex)} triangles"
        if (bad > 0) warnings += "Skipped $bad faces with bad vertex numbers"
        if (missingMtl.isNotEmpty()) warnings += "Material file ${missingMtl.first()} is missing, so photo colours won't show"
        val missingTex = groups.mapNotNull { it.texture }.distinct().count { !it.isFile }
        if (missingTex > 0) warnings += "$missingTex texture file" + (if (missingTex == 1) " is" else "s are") + " missing"
        finish(ModelKind.MESH, mesh.pos, mesh.col, mesh.uv, mesh.nrm, groups, b, mesh.triangles, triIndex, warnings)
    }

    private fun objColour(v: Double): Float = (if (v > 1.0) v / 255.0 else v).coerceIn(0.0, 1.0).toFloat()

    /** OBJ indices are 1-based; negative ones count back from the newest. Returns -1 when out of range. */
    private fun resolveIndex(i: Long, count: Int): Int {
        val r = when {
            i > 0 -> i - 1
            i < 0 -> count + i
            else -> -1
        }
        return if (r in 0 until count) r.toInt() else -1
    }

    private fun readMtl(f: File, into: MutableMap<String, Mtl>) {
        val dir = f.absoluteFile.parentFile ?: File(".")
        val line = LineBuf()
        val tk = Tokens()
        var cur: Mtl? = null
        FileInputStream(f).use { ins ->
            val src = ByteSource(ins)
            while (src.readLine(line)) {
                val n = tk.split(line)
                if (n == 0) continue
                when {
                    tk.isWord(line, 0, "newmtl") -> { cur = Mtl(); into[if (n > 1) tk.rest(line, 1) else ""] = cur!! }
                    tk.isWordIgnoreCase(line, 0, "Kd") -> if (n >= 4) cur?.kd = Rgb(objColour(tk.double(line, 1)), objColour(tk.double(line, 2)), objColour(tk.double(line, 3)))
                    tk.isWordIgnoreCase(line, 0, "map_Kd") -> if (n > 1) cur?.texture = resolveTexture(dir, tk.rest(line, 1))
                }
            }
        }
    }

    /** Options that may come before the file name in map_Kd, with how many values each takes. */
    private val MAP_OPTIONS = mapOf(
        "-blendu" to 1, "-blendv" to 1, "-bm" to 1, "-boost" to 1, "-cc" to 1, "-clamp" to 1, "-imfchan" to 1, "-texres" to 1,
        "-type" to 1, "-mm" to 2, "-o" to 3, "-s" to 3, "-t" to 3,
    )

    /** The texture named after map_Kd: the whole rest if that file exists, else without options, else the last word. */
    internal fun resolveTexture(dir: File, rest: String): File {
        val clean = rest.replace('\\', '/').trim()
        val words = clean.split(WS)
        var i = 0
        while (i < words.size - 1 && words[i].startsWith("-") && words[i].length > 1 && words[i][1].isLetter()) {
            val want = MAP_OPTIONS[words[i].lowercase(Locale.US)] ?: 1
            i++
            var took = 0
            // -o/-s/-t take 1 to 3 numbers; the others take a fixed count. The last word is always left for the name.
            while (took < want && i < words.size - 1) {
                if (took > 0 && words[i].toDoubleOrNull() == null) break
                i++; took++
            }
        }
        val noOptions = words.drop(i).joinToString(" ")
        val candidates = listOf(clean, noOptions, words.last()).distinct()
        for (c in candidates) {
            val f = local(dir, c)
            if (f.isFile) return f
        }
        return local(dir, noOptions.ifEmpty { words.last() })
    }

    /** Relative names resolve against the OBJ's folder; absolute paths from the PC are cut to the file name. */
    private fun local(dir: File, name: String): File {
        val absolute = name.startsWith("/") || (name.length > 2 && name[1] == ':' && name[2] == '/')
        return if (absolute) File(dir, name.substringAfterLast('/')) else File(dir, name)
    }

    // ------------------------------------------------------------------------------------------------ shared

    private val WS = Regex("\\s+")

    private fun ceilDiv(a: Long, b: Long): Long = if (a <= b) 1 else (a + b - 1) / b

    /** Turns slips in a damaged file into a readable message instead of a crash. */
    private inline fun guard(what: String, block: () -> Model3d): Model3d = try {
        block()
    } catch (e: ModelFormatException) {
        throw e
    } catch (e: EOFException) {
        throw ModelFormatException("This $what file ends early (it may be cut off).")
    } catch (e: NumberFormatException) {
        throw ModelFormatException("This $what file has a number that can't be read.")
    } catch (e: IndexOutOfBoundsException) {
        throw ModelFormatException("This $what file is damaged.")
    } catch (e: IllegalArgumentException) {
        throw ModelFormatException("This $what file is damaged or too large.")
    } catch (e: OutOfMemoryError) {
        throw ModelFormatException("This $what file is too large for the phone's memory.")
    }

    /** Centres the positions on the bounding-box centre (in Double) and wraps everything up. */
    private fun finish(
        kind: ModelKind, pos: FloatSink, col: ByteSink?, uv: FloatSink?, nrm: FloatSink?, groups: List<DrawGroup>, b: DBounds,
        shown: Long, total: Long, warnings: List<String>,
    ): Model3d {
        if (b.empty) throw ModelFormatException("The file has no points.")
        val sx = (b.minX + b.maxX) / 2; val sy = (b.minY + b.maxY) / 2; val sz = (b.minZ + b.maxZ) / 2
        val fb = pos.finish()
        val n = fb.limit()
        var i = 0
        while (i < n) {
            fb.put(i, (fb.get(i) - sx).toFloat())
            fb.put(i + 1, (fb.get(i + 1) - sy).toFloat())
            fb.put(i + 2, (fb.get(i + 2) - sz).toFloat())
            i += 3
        }
        return Model3d(
            kind, fb, col?.finish(), uv?.finish(), nrm?.finish(), groups,
            floatArrayOf((b.minX - sx).toFloat(), (b.minY - sy).toFloat(), (b.minZ - sz).toFloat()),
            floatArrayOf((b.maxX - sx).toFloat(), (b.maxY - sy).toFloat(), (b.maxZ - sz).toFloat()),
            b.originX + sx, b.originY + sy, b.originZ + sz, shown, total, warnings,
        )
    }
}

// ---------------------------------------------------------------------------------------------------- helpers

/** Picks exactly [keep] of [total] items, spread evenly, without knowing anything but the two counts. */
internal class Sampler(private val total: Long, private val keep: Long) {
    fun keep(i: Long): Boolean = keep >= total || (i * keep) % total < keep
}

/**
 * Bounds in Double relative to the first point (the origin), and the place where points are stored relative to it.
 * Stored values are later shifted by the box centre in [Model3dReader]'s finish step.
 */
internal class DBounds {
    var originX = 0.0; var originY = 0.0; var originZ = 0.0
    var empty = true
    var minX = 0.0; var minY = 0.0; var minZ = 0.0
    var maxX = 0.0; var maxY = 0.0; var maxZ = 0.0

    fun addPoint(x: Double, y: Double, z: Double, into: FloatSink) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) throw ModelFormatException("The file has a point with a broken coordinate.")
        if (empty) { originX = x; originY = y; originZ = z }
        val rx = x - originX; val ry = y - originY; val rz = z - originZ
        if (empty) { minX = rx; maxX = rx; minY = ry; maxY = ry; minZ = rz; maxZ = rz; empty = false }
        else {
            if (rx < minX) minX = rx; if (rx > maxX) maxX = rx
            if (ry < minY) minY = ry; if (ry > maxY) maxY = ry
            if (rz < minZ) minZ = rz; if (rz > maxZ) maxZ = rz
        }
        into.add(rx.toFloat()); into.add(ry.toFloat()); into.add(rz.toFloat())
    }
}

private const val MAX_BUFFER_BYTES = 1_600_000_000L

private fun direct(bytes: Long): ByteBuffer {
    if (bytes > MAX_BUFFER_BYTES) throw ModelFormatException("This model is too large for a phone.")
    return ByteBuffer.allocateDirect(max(bytes, 64L).toInt()).order(ByteOrder.nativeOrder())
}

/** A growable list of floats in a direct buffer (absolute puts; position stays 0). */
internal class FloatSink(initialFloats: Long) {
    private var fb: FloatBuffer = direct(initialFloats * 4).asFloatBuffer()
    var size = 0
        private set

    fun add(v: Float) {
        if (size == fb.capacity()) grow()
        fb.put(size++, v)
    }

    operator fun get(i: Int): Float = fb.get(i)

    private fun grow() {
        val nf = direct(fb.capacity().toLong() * 8 + 64).asFloatBuffer()
        val src = fb.duplicate(); src.position(0); src.limit(size)
        nf.put(src); nf.clear()
        fb = nf
    }

    /** position 0, limit = size; copied to an exact-size buffer when much space would be wasted. */
    fun finish(): FloatBuffer {
        val src = fb.duplicate(); src.position(0); src.limit(size)
        if (fb.capacity() <= size + size / 4 + 1024) return src
        val out = direct(size.toLong() * 4).asFloatBuffer()
        out.put(src); out.flip()
        return out
    }
}

/** A growable list of RGBA bytes in a direct buffer. */
internal class ByteSink(initialBytes: Long) {
    private var bb: ByteBuffer = direct(initialBytes)
    var size = 0
        private set

    fun addRaw(r: Int, g: Int, b: Int) {
        if (size + 4 > bb.capacity()) grow()
        bb.put(size, r.toByte()); bb.put(size + 1, g.toByte()); bb.put(size + 2, b.toByte()); bb.put(size + 3, 255.toByte())
        size += 4
    }

    fun addRgba(r: Float, g: Float, b: Float) = addRaw((r * 255f + 0.5f).toInt(), (g * 255f + 0.5f).toInt(), (b * 255f + 0.5f).toInt())

    /** Copies colour [i] (a vertex) to the end. */
    fun copyFrom(other: ByteSink, i: Int) {
        val o = i * 4
        addRaw(other.bb.get(o).toInt() and 0xFF, other.bb.get(o + 1).toInt() and 0xFF, other.bb.get(o + 2).toInt() and 0xFF)
    }

    private fun grow() {
        val nb = direct(bb.capacity().toLong() * 2 + 64)
        val src = bb.duplicate(); src.position(0); src.limit(size)
        nb.put(src); nb.clear()
        bb = nb
    }

    fun finish(): ByteBuffer {
        val src = bb.duplicate().order(ByteOrder.nativeOrder()); src.position(0); src.limit(size)
        return src
    }
}

/** Expanded triangles of a mesh: corner positions, optional colour and uv, and the face normal on each corner. */
internal class MeshOut(triangles: Long, withColor: Boolean, withUv: Boolean) {
    val pos = FloatSink(triangles * 9)
    val nrm = FloatSink(triangles * 9)
    val col = if (withColor) ByteSink(triangles * 12) else null
    val uv = if (withUv) FloatSink(triangles * 6) else null
    var triangles = 0L
        private set
    val corners: Int get() = pos.size / 3

    fun addTriangle(v: FloatSink, vc: ByteSink?, vt: FloatSink?, a: Int, b: Int, c: Int, ta: Int, tb: Int, tc: Int) {
        val ax = v[a * 3]; val ay = v[a * 3 + 1]; val az = v[a * 3 + 2]
        val bx = v[b * 3]; val by = v[b * 3 + 1]; val bz = v[b * 3 + 2]
        val cx = v[c * 3]; val cy = v[c * 3 + 1]; val cz = v[c * 3 + 2]
        pos.add(ax); pos.add(ay); pos.add(az)
        pos.add(bx); pos.add(by); pos.add(bz)
        pos.add(cx); pos.add(cy); pos.add(cz)
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val wx = cx - ax; val wy = cy - ay; val wz = cz - az
        var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 0f && len.isFinite()) { nx /= len; ny /= len; nz /= len } else { nx = 0f; ny = 0f; nz = 1f }
        repeat(3) { nrm.add(nx); nrm.add(ny); nrm.add(nz) }
        if (col != null && vc != null) { col.copyFrom(vc, a); col.copyFrom(vc, b); col.copyFrom(vc, c) }
        if (uv != null) for (t in intArrayOf(ta, tb, tc)) {
            if (vt != null && t >= 0) { uv.add(vt[t * 2]); uv.add(vt[t * 2 + 1]) } else { uv.add(0f); uv.add(0f) }
        }
        triangles++
    }
}

/** A buffered byte reader without the per-call locking of BufferedInputStream. */
internal class ByteSource(private val ins: InputStream, size: Int = 1 shl 16) {
    private val buf = ByteArray(size)
    private var pos = 0
    private var lim = 0

    private fun fill(): Boolean {
        pos = 0
        lim = 0
        while (lim == 0) {
            val n = ins.read(buf, 0, buf.size)
            if (n < 0) return false
            lim = n
        }
        return true
    }

    fun readFully(dst: ByteArray, off: Int, len: Int) {
        var o = off
        var left = len
        while (left > 0) {
            if (pos >= lim && !fill()) throw EOFException()
            val n = minOf(left, lim - pos)
            System.arraycopy(buf, pos, dst, o, n)
            pos += n; o += n; left -= n
        }
    }

    fun skipFully(count: Long) {
        var left = count
        while (left > 0) {
            if (pos >= lim && !fill()) throw EOFException()
            val n = minOf(left, (lim - pos).toLong()).toInt()
            pos += n; left -= n
        }
    }

    /** The next line without its line ending; false at the end of the file. */
    fun readLine(into: LineBuf): Boolean {
        into.len = 0
        var any = false
        while (true) {
            if (pos >= lim && !fill()) return any
            any = true
            val c = buf[pos++]
            if (c == '\n'.code.toByte()) break
            into.append(c)
        }
        if (into.len > 0 && into.data[into.len - 1] == '\r'.code.toByte()) into.len--
        return true
    }
}

internal class LineBuf {
    var data = ByteArray(256)
    var len = 0
    fun append(b: Byte) {
        if (len == data.size) {
            if (len > 64 * 1024 * 1024) throw ModelFormatException("The file has a line that never ends.")
            data = data.copyOf(len * 2)
        }
        data[len++] = b
    }
    fun string(): String = String(data, 0, len, Charsets.UTF_8)
}

/** Splits a line into words (spaces and tabs; '#' starts a comment). */
internal class Tokens {
    private var starts = IntArray(32)
    private var ends = IntArray(32)
    var count = 0
        private set

    fun split(l: LineBuf): Int {
        count = 0
        var i = 0
        val d = l.data
        val n = l.len
        while (i < n) {
            while (i < n && d[i] <= ' '.code.toByte() && d[i] >= 0) i++
            if (i >= n || d[i] == '#'.code.toByte()) break
            val s = i
            while (i < n && !(d[i] <= ' '.code.toByte() && d[i] >= 0)) i++
            if (count == starts.size) { starts = starts.copyOf(count * 2); ends = ends.copyOf(count * 2) }
            starts[count] = s; ends[count] = i; count++
        }
        return count
    }

    fun start(i: Int) = starts[i]
    fun end(i: Int) = ends[i]
    fun double(l: LineBuf, i: Int): Double = parseDouble(l.data, starts[i], ends[i])
    fun word(l: LineBuf, i: Int): String = String(l.data, starts[i], ends[i] - starts[i], Charsets.UTF_8)
    /** Everything from word [i] to the end of the last word (names with spaces). */
    fun rest(l: LineBuf, i: Int): String = String(l.data, starts[i], ends[count - 1] - starts[i], Charsets.UTF_8)

    fun isWord(l: LineBuf, i: Int, w: String): Boolean {
        val s = starts[i]
        if (ends[i] - s != w.length) return false
        for (j in w.indices) if (l.data[s + j] != w[j].code.toByte()) return false
        return true
    }

    fun isWordIgnoreCase(l: LineBuf, i: Int, w: String): Boolean {
        val s = starts[i]
        if (ends[i] - s != w.length) return false
        for (j in w.indices) if (l.data[s + j].toInt().toChar().lowercaseChar() != w[j].lowercaseChar()) return false
        return true
    }
}

/** Words read one after another across lines (ascii PLY bodies). */
internal class AsciiTokens(private val src: ByteSource) {
    private val line = LineBuf()
    private val tk = Tokens()
    private var i = 0

    fun double(): Double {
        while (i >= tk.count) {
            if (!src.readLine(line)) throw EOFException()
            tk.split(line)
            i = 0
        }
        return tk.double(line, i++)
    }
}

private val POW10 = DoubleArray(23).also { var p = 1.0; for (i in it.indices) { it[i] = p; p *= 10.0 } }

/**
 * Parses a decimal number from ASCII bytes without making a String. Exact (one rounding) for up to 15 significant digits
 * and powers of ten within 1e22, which covers survey coordinates; anything else falls back to the JDK parser.
 */
internal fun parseDouble(b: ByteArray, s: Int, e: Int): Double {
    var i = s
    var neg = false
    if (i < e && (b[i] == '-'.code.toByte() || b[i] == '+'.code.toByte())) { neg = b[i] == '-'.code.toByte(); i++ }
    var mant = 0L
    var digits = 0
    var exp10 = 0
    var any = false
    var exact = true
    while (i < e && b[i] >= '0'.code.toByte() && b[i] <= '9'.code.toByte()) {
        val d = b[i] - '0'.code.toByte()
        if (digits < 18) { mant = mant * 10 + d; if (mant != 0L) digits++ } else { exp10++; if (d != 0) exact = false }
        any = true; i++
    }
    if (i < e && b[i] == '.'.code.toByte()) {
        i++
        while (i < e && b[i] >= '0'.code.toByte() && b[i] <= '9'.code.toByte()) {
            val d = b[i] - '0'.code.toByte()
            if (digits < 18) { mant = mant * 10 + d; if (mant != 0L) digits++; exp10-- } else if (d != 0) exact = false
            any = true; i++
        }
    }
    if (any && i < e && (b[i] == 'e'.code.toByte() || b[i] == 'E'.code.toByte())) {
        i++
        var eneg = false
        if (i < e && (b[i] == '-'.code.toByte() || b[i] == '+'.code.toByte())) { eneg = b[i] == '-'.code.toByte(); i++ }
        var ev = 0
        var edig = false
        while (i < e && b[i] >= '0'.code.toByte() && b[i] <= '9'.code.toByte()) { if (ev < 100000) ev = ev * 10 + (b[i] - '0'.code.toByte()); edig = true; i++ }
        if (!edig) any = false
        exp10 += if (eneg) -ev else ev
    }
    if (any && i == e && exact) {
        if (mant == 0L) return if (neg) -0.0 else 0.0
        if (mant < (1L shl 53) && exp10 >= -22 && exp10 <= 22) {
            val v = if (exp10 < 0) mant / POW10[-exp10] else mant * POW10[exp10]
            return if (neg) -v else v
        }
    }
    return String(b, s, e - s, Charsets.US_ASCII).toDouble()
}

internal fun parseLong(b: ByteArray, s: Int, e: Int): Long {
    var i = s
    var neg = false
    if (i < e && (b[i] == '-'.code.toByte() || b[i] == '+'.code.toByte())) { neg = b[i] == '-'.code.toByte(); i++ }
    if (i >= e) return 0
    var v = 0L
    while (i < e) {
        val c = b[i]
        if (c < '0'.code.toByte() || c > '9'.code.toByte()) throw NumberFormatException()
        if (v < 1_000_000_000_000L) v = v * 10 + (c - '0'.code.toByte())
        i++
    }
    return if (neg) -v else v
}
