package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Model3dTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun ply(text: String) = Model3dReader.readPly(ByteArrayInputStream(text.trimIndent().plus("\n").toByteArray()))

    private fun pos(m: Model3d, vertex: Int) = floatArrayOf(m.positions.get(vertex * 3), m.positions.get(vertex * 3 + 1), m.positions.get(vertex * 3 + 2))

    @Test fun asciiPlyMeshFanTriangulatesAndKeepsColour() {
        val m = ply("""
            ply
            format ascii 1.0
            comment made by hand
            element vertex 4
            property float x
            property float y
            property float z
            property uchar red
            property uchar green
            property uchar blue
            element face 2
            property list uchar int vertex_indices
            end_header
            0 0 0 255 0 0
            2 0 0 0 255 0
            2 2 0 0 0 255
            0 2 0 255 255 255
            4 0 1 2 3
            3 0 1 2
        """)
        assertEquals(ModelKind.MESH, m.kind)
        assertEquals(3L, m.shown)
        assertEquals(9, m.vertexCount)
        assertEquals(1, m.groups.size)
        assertEquals(9, m.groups[0].count)
        // centred on (1, 1, 0)
        assertEquals(-1f, pos(m, 0)[0], 1e-6f); assertEquals(-1f, pos(m, 0)[1], 1e-6f)
        assertEquals(1.0, m.centerX, 1e-9); assertEquals(1.0, m.centerY, 1e-9)
        val c = m.colors!!
        assertEquals(255, c.get(0).toInt() and 0xFF); assertEquals(0, c.get(1).toInt() and 0xFF)
        assertEquals(255, c.get(4 + 1).toInt() and 0xFF) // second corner is vertex 1 (green)
        val n = m.normals!!
        assertEquals(1f, n.get(2), 1e-6f) // counter-clockwise in xy: normal +z
        assertEquals(UpAxis.Z, m.upGuess)
        assertEquals("3 triangles", m.statsLine())
    }

    @Test fun asciiPlyWithoutFacesIsAPointCloud() {
        val m = ply("""
            ply
            format ascii 1.0
            element vertex 3
            property double x
            property double y
            property double z
            property float nx
            end_header
            0 0 0 1
            0 4 1 1
            0 2 2 1
        """)
        assertEquals(ModelKind.POINTS, m.kind)
        assertEquals(3, m.vertexCount)
        assertNull(m.colors)
        assertEquals(0f, m.extent(0), 0f)
        assertEquals(UpAxis.X, m.upGuess)
        assertEquals(-2f, m.min[1], 1e-6f); assertEquals(2f, m.max[1], 1e-6f)
        assertEquals("3 points", m.statsLine())
    }

    private fun binaryPly(order: ByteOrder): ByteArray {
        val fmt = if (order == ByteOrder.LITTLE_ENDIAN) "binary_little_endian" else "binary_big_endian"
        val header = """
            ply
            format $fmt 1.0
            element vertex 3
            property float nx
            property double z
            property double x
            property double y
            property ushort quality
            property float red
            property float green
            property float blue
            element edge 1
            property int vertex1
            property int vertex2
            element face 1
            property uchar flags
            property list uchar uint vertex_indices
            end_header
        """.trimIndent() + "\n"
        val out = ByteArrayOutputStream()
        out.write(header.toByteArray())
        val bb = ByteBuffer.allocate(1024).order(order)
        val verts = arrayOf(doubleArrayOf(0.0, 0.0, 5.0), doubleArrayOf(10.0, 0.0, 5.0), doubleArrayOf(0.0, 10.0, 7.0))
        for ((i, v) in verts.withIndex()) {
            bb.putFloat(0f); bb.putDouble(v[2]); bb.putDouble(v[0]); bb.putDouble(v[1]); bb.putShort(7)
            bb.putFloat(if (i == 0) 1f else 0f); bb.putFloat(0.5f); bb.putFloat(0f)
        }
        bb.putInt(0); bb.putInt(1)
        bb.put(9); bb.put(3); bb.putInt(0); bb.putInt(1); bb.putInt(2)
        out.write(bb.array(), 0, bb.position())
        return out.toByteArray()
    }

    @Test fun binaryPlyBothByteOrders() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val m = Model3dReader.readPly(ByteArrayInputStream(binaryPly(order)))
            assertEquals(order.toString(), ModelKind.MESH, m.kind)
            assertEquals(1L, m.shown)
            assertEquals(5.0, m.centerX, 1e-9); assertEquals(5.0, m.centerY, 1e-9); assertEquals(6.0, m.centerZ, 1e-9)
            assertEquals(-5f, pos(m, 1)[0] - 10f, 1e-5f)
            assertEquals(5f, pos(m, 1)[0], 1e-5f)
            assertEquals(1f, pos(m, 2)[2], 1e-5f)
            val c = m.colors!!
            assertEquals(255, c.get(0).toInt() and 0xFF)
            assertEquals(128, c.get(1).toInt() and 0xFF)
        }
    }

    private fun las12(points: List<IntArray>, rgb: List<IntArray>, scale: Double = 0.01, formatByte: Int = 2): ByteArray {
        val recLen = 26
        val bb = ByteBuffer.allocate(227 + points.size * recLen).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("LASF".toByteArray())
        bb.put(24, 1); bb.put(25, 2)
        bb.putShort(94, 227); bb.putInt(96, 227); bb.putInt(100, 0)
        bb.put(104, formatByte.toByte()); bb.putShort(105, recLen.toShort()); bb.putInt(107, points.size)
        bb.putDouble(131, scale); bb.putDouble(139, scale); bb.putDouble(147, scale)
        bb.putDouble(155, 600000.0); bb.putDouble(163, 4300000.0); bb.putDouble(171, 100.0)
        for ((i, p) in points.withIndex()) {
            val o = 227 + i * recLen
            bb.putInt(o, p[0]); bb.putInt(o + 4, p[1]); bb.putInt(o + 8, p[2])
            bb.putShort(o + 20, rgb[i][0].toShort()); bb.putShort(o + 22, rgb[i][1].toShort()); bb.putShort(o + 24, rgb[i][2].toShort())
        }
        return bb.array()
    }

    @Test fun las12Format2ScalesOffsetsAndColour() {
        val bytes = las12(
            listOf(intArrayOf(0, 0, 0), intArrayOf(1000, 2000, 300), intArrayOf(500, 1000, 100)),
            listOf(intArrayOf(65535, 0, 0), intArrayOf(0, 65535, 0), intArrayOf(32768, 32768, 32768)),
        )
        val m = Model3dReader.readLas(ByteArrayInputStream(bytes))
        assertEquals(ModelKind.POINTS, m.kind)
        assertEquals(3, m.vertexCount)
        assertEquals(600005.0, m.centerX, 1e-6)
        assertEquals(4300010.0, m.centerY, 1e-6)
        assertEquals(101.5, m.centerZ, 1e-6)
        assertEquals(-5f, pos(m, 0)[0], 1e-5f)
        assertEquals(1.5f, pos(m, 1)[2], 1e-5f)
        val c = m.colors!!
        assertEquals(255, c.get(0).toInt() and 0xFF)
        assertEquals(255, c.get(5).toInt() and 0xFF)
        assertEquals(128, c.get(8).toInt() and 0xFF)
        assertEquals(UpAxis.Z, m.upGuess)
    }

    @Test fun lasWith8BitColourIsNotDarkened() {
        val bytes = las12(listOf(intArrayOf(0, 0, 0), intArrayOf(100, 100, 1)), listOf(intArrayOf(200, 10, 0), intArrayOf(0, 0, 255)))
        val c = Model3dReader.readLas(ByteArrayInputStream(bytes)).colors!!
        assertEquals(200, c.get(0).toInt() and 0xFF)
        assertEquals(255, c.get(6).toInt() and 0xFF)
    }

    @Test fun lazIsRefusedWithAHelpfulMessage() {
        val bytes = las12(listOf(intArrayOf(0, 0, 0)), listOf(intArrayOf(0, 0, 0)), formatByte = 0x82)
        try {
            Model3dReader.readLas(ByteArrayInputStream(bytes)); fail()
        } catch (e: ModelFormatException) { assertTrue(e.message!!.contains("LAZ")) }
        val f = File(tmp.root, "cloud.laz").apply { writeBytes(bytes) }
        try { Model3dReader.read(f); fail() } catch (e: ModelFormatException) { assertTrue(e.message!!.contains("PLY or LAS")) }
    }

    @Test fun objWithNegativeIndicesQuadsMaterialsAndTextures() {
        val dir = tmp.newFolder("odm")
        File(dir, "tex 1.png").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "model.mtl").writeText("""
            newmtl grass
            Kd 0.2 0.8 0.2
            map_Kd -s 1 1 1 -clamp on tex 1.png
            newmtl rock
            Kd 0.5 0.5 0.5
        """.trimIndent())
        val obj = File(dir, "model.obj").apply {
            writeText("""
                # made by hand
                mtllib model.mtl
                v 0 0 0
                v 1 0 0
                v 1 1 0
                v 0 1 0
                vt 0 0
                vt 1 0
                vt 1 1
                vt 0 1
                vn 0 0 1
                usemtl grass
                f 1/1/1 2/2/1 3/3/1 4/4/1
                usemtl rock
                f -4//1 -3//1 -2//1
                f -4 -2 -1
            """.trimIndent())
        }
        val m = Model3dReader.read(obj)
        assertEquals(ModelKind.MESH, m.kind)
        assertEquals(4L, m.shown)
        assertEquals(2, m.groups.size)
        assertEquals(0, m.groups[0].firstCorner); assertEquals(6, m.groups[0].count)
        assertEquals(6, m.groups[1].firstCorner); assertEquals(6, m.groups[1].count)
        assertEquals(File(dir, "tex 1.png").absolutePath, m.groups[0].texture!!.absolutePath)
        assertEquals(Rgb(0.2f, 0.8f, 0.2f), m.groups[0].kd)
        assertNull(m.groups[1].texture)
        val uv = m.uvs!!
        assertEquals(1f, uv.get(2), 0f) // second corner of the quad's first triangle is vt 2 (1, 0)
        assertEquals(0f, uv.get(12), 0f) // rock faces have no uv
        // negative index -2 on the second face is vertex 3 (1, 1)
        assertEquals(0.5f, pos(m, 8)[0], 1e-6f); assertEquals(0.5f, pos(m, 8)[1], 1e-6f)
        assertNotNull(m.normals)
        assertTrue(m.warnings.isEmpty())
        assertEquals("4 triangles · 1 texture", m.statsLine())
    }

    @Test fun mtlTextureNamesWithOptionsSpacesAndWindowsPaths() {
        val dir = tmp.newFolder("tex")
        File(dir, "a b.jpg").writeBytes(byteArrayOf(0))
        File(dir, "plain.png").writeBytes(byteArrayOf(0))
        assertEquals("a b.jpg", Model3dReader.resolveTexture(dir, "a b.jpg").name)
        assertEquals("a b.jpg", Model3dReader.resolveTexture(dir, "-bm 0.5 a b.jpg").name)
        assertEquals("plain.png", Model3dReader.resolveTexture(dir, "-o 0 0 plain.png").name)
        assertEquals("plain.png", Model3dReader.resolveTexture(dir, "C:\\Users\\pilot\\scan\\plain.png").name)
        assertEquals(File(dir, "missing.png").absolutePath, Model3dReader.resolveTexture(dir, "missing.png").absolutePath)
    }

    @Test fun objMissingTextureAndMaterialAreWarnings() {
        val dir = tmp.newFolder("bad")
        File(dir, "m.mtl").writeText("newmtl a\nmap_Kd gone.png\n")
        val obj = File(dir, "m.obj").apply { writeText("mtllib m.mtl\nmtllib nope.mtl\nv 0 0 0\nv 1 0 0\nv 0 1 0\nusemtl a\nf 1 2 3\n") }
        val m = Model3dReader.read(obj)
        assertTrue(m.warnings.toString(), m.warnings.any { it.contains("nope.mtl") })
        assertTrue(m.warnings.toString(), m.warnings.any { it.contains("texture file is missing") })
    }

    @Test fun utmCoordinatesKeepMillimetres() {
        val m = ply("""
            ply
            format ascii 1.0
            element vertex 3
            property double x
            property double y
            property double z
            end_header
            600000.123 4300000.456 210.789
            600100.124 4300050.457 210.790
            600050.001 4300025.002 215.003
        """)
        assertEquals(600050.1235, m.centerX, 1e-6)
        assertEquals(4300025.4565, m.centerY, 1e-6)
        assertEquals(212.896, m.centerZ, 1e-6)
        assertEquals(-50.0005f, pos(m, 0)[0], 2e-4f)
        assertEquals(50.0005f, pos(m, 1)[0], 2e-4f)
        assertEquals(-0.1225f, pos(m, 2)[0], 2e-4f)
        assertEquals(-0.4545f, pos(m, 2)[1], 2e-4f)
        // back in the file's own coordinates, every point is within a millimetre
        assertEquals(600050.001, m.centerX + pos(m, 2)[0], 1e-3)
        assertEquals(4300000.456, m.centerY + pos(m, 0)[1], 1e-3)
    }

    @Test fun pointCapSamplesEvenly() {
        val sb = StringBuilder("ply\nformat ascii 1.0\nelement vertex 10\nproperty float x\nproperty float y\nproperty float z\nend_header\n")
        for (i in 0 until 10) sb.append("$i 0 0\n")
        val m = Model3dReader.readPly(ByteArrayInputStream(sb.toString().toByteArray()), maxPoints = 4)
        assertEquals(4, m.vertexCount)
        assertEquals(4L, m.shown); assertEquals(10L, m.total)
        assertTrue(m.warnings.toString(), m.warnings.first().startsWith("Showing 4 of 10 points"))
        // spread over the whole range, not just the first four
        assertTrue(m.extent(0) >= 6f)
    }

    @Test fun lasCapAndSampler() {
        val pts = (0 until 9).map { intArrayOf(it * 100, 0, 0) }
        val m = Model3dReader.readLas(ByteArrayInputStream(las12(pts, pts.map { intArrayOf(0, 0, 0) })), maxPoints = 3)
        assertEquals(3, m.vertexCount); assertEquals(9L, m.total)
        assertNull(m.colors) // all-zero colour means no colour
        var kept = 0
        val s = Sampler(5_300_000, 2_000_000)
        for (i in 0 until 5_300_000L) if (s.keep(i)) kept++
        assertEquals(2_000_000, kept)
    }

    @Test fun triangleCapKeepsEveryKthFace() {
        val sb = StringBuilder()
        for (i in 0 until 12) sb.append("v $i 0 0\nv $i 1 0\nv ${i + 1} 0 1\n")
        for (i in 0 until 10) sb.append("f ${i * 3 + 1} ${i * 3 + 2} ${i * 3 + 3}\n")
        val f = File(tmp.root, "big.obj").apply { writeText(sb.toString()) }
        val m = Model3dReader.read(f, maxTriangles = 3)
        assertEquals(3L, m.shown); assertEquals(10L, m.total)
        assertEquals(9, m.vertexCount)
        assertTrue(m.warnings.toString(), m.warnings.any { it == "Showing 3 of 10 triangles" })
    }

    @Test fun objWithoutFacesAndYUpGuess() {
        val f = File(tmp.root, "pts.obj").apply { writeText("v 0 0 0 1 0 0\nv 10 0.5 3 0 255 0\nv 4 0.2 9 0 0 1\n") }
        val m = Model3dReader.read(f)
        assertEquals(ModelKind.POINTS, m.kind)
        assertEquals(UpAxis.Y, m.upGuess)
        val c = m.colors!!
        assertEquals(255, c.get(0).toInt() and 0xFF)
        assertEquals(255, c.get(5).toInt() and 0xFF)
    }

    @Test fun badFilesGiveMessagesNotCrashes() {
        for (text in listOf("hello", "ply\nformat ascii 1.0\nelement vertex 2\nproperty float x\nend_header\n1\n2\n",
            "ply\nformat ascii 1.0\nelement vertex 3\nproperty float x\nproperty float y\nproperty float z\nend_header\n1 2 3\n")) {
            try { Model3dReader.readPly(ByteArrayInputStream(text.toByteArray())); fail(text) } catch (e: ModelFormatException) { assertNotNull(e.message) }
        }
        try { Model3dReader.readLas(ByteArrayInputStream(ByteArray(10))); fail() } catch (e: ModelFormatException) { assertNotNull(e.message) }
        val f = File(tmp.root, "x.glb").apply { writeBytes(byteArrayOf(1)) }
        try { Model3dReader.read(f); fail() } catch (e: ModelFormatException) { assertTrue(e.message!!.contains("OBJ")) }
    }

    @Test fun numberParserMatchesTheJdk() {
        for (s in listOf("0", "-0.5", "600000.123", "4300000.4567", "1e3", "-2.5E-3", ".25", "123456789012345678901", "3.14159265358979", "+7")) {
            val b = s.toByteArray()
            assertEquals(s, s.toDouble(), parseDouble(b, 0, b.size), 0.0)
        }
        assertEquals("1.2M", Model3d.shortCount(1_234_567))
        assertEquals("430k", Model3d.shortCount(430_200))
        assertEquals("950", Model3d.shortCount(950))
    }
}
