package com.kayai.assistant

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Procedural meshes for the Kaya 3D triangular avatar: an inflated rounded-arrow
 * outline (body), two front eye sheets and a six-arc woven knot core.
 *
 * Geometry approach adapted from the fun.inc Joyride "Unwrap" artwork.
 * Copyright 2026 Thomas Dimson and contributors / Fun Limited Liability Company;
 * Joyride is MIT/Apache-2.0 licensed. Outline points and proportions here are
 * reworked for Kaya.
 */

// ---------- Mesh building (points, normals, pattern coords; stride 8 floats) ----------

internal class TriMesh(val vertices: FloatArray, val indices: ShortArray)

internal class TriMeshBuilder(colsIn: Int, rowsIn: Int, private val sheets: Int) {
    private val cols = colsIn + 1
    private val rows = rowsIn + 1
    val vertices = FloatArray(cols * rows * sheets * STRIDE)
    val indices = ShortArray(colsIn * rowsIn * sheets * 6)
    private var nextIndex = 0

    private fun index(sheet: Int, x: Int, y: Int) = (sheet * rows + y) * cols + x

    fun point(sheet: Int, x: Int, y: Int, px: Float, py: Float, pz: Float, u: Float, v: Float) {
        val i = index(sheet, x, y)
        val p = STRIDE * i
        vertices[p] = px; vertices[p + 1] = py; vertices[p + 2] = pz
        vertices[p + 6] = u; vertices[p + 7] = v
        if (x == 0 || y == 0) return
        indices[nextIndex++] = (i - cols - 1).toShort()
        indices[nextIndex++] = (i - cols).toShort()
        indices[nextIndex++] = i.toShort()
        indices[nextIndex++] = (i - cols - 1).toShort()
        indices[nextIndex++] = i.toShort()
        indices[nextIndex++] = (i - 1).toShort()
    }

    fun normal(sheet: Int, x: Int, y: Int, nx: Float, ny: Float, nz: Float) {
        val p = index(sheet, x, y) * STRIDE
        vertices[p + 3] = nx; vertices[p + 4] = ny; vertices[p + 5] = nz
    }

    /** Smoothed normals from neighbouring points, wrapping longitude on closed sheets. */
    fun normals(sheet: Int, side: Float) {
        val p = vertices
        for (y in 0 until rows) for (x in 0 until cols) {
            val i = index(sheet, x, y) * STRIDE
            if (y == 0 || y == rows - 1) {
                p[i + 5] = if (y == 0) -1f else 1f
                continue
            }
            val l = index(sheet, if (x == 0) cols - 2 else x - 1, y) * STRIDE
            val r = index(sheet, if (x == cols - 1) 1 else x + 1, y) * STRIDE
            val b = index(sheet, x, max(0, y - 1)) * STRIDE
            val t = index(sheet, x, min(rows - 1, y + 1)) * STRIDE
            val ax = p[r] - p[l]; val ay = p[r + 1] - p[l + 1]; val az = p[r + 2] - p[l + 2]
            val bx = p[t] - p[b]; val by = p[t + 1] - p[b + 1]; val bz = p[t + 2] - p[b + 2]
            var nx = ay * bz - az * by
            var ny = az * bx - ax * bz
            var nz = ax * by - ay * bx
            val scale = side / kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
            nx *= scale; ny *= scale; nz *= scale
            p[i + 3] = nx; p[i + 4] = ny; p[i + 5] = nz
        }
    }

    fun build() = TriMesh(vertices, indices)

    companion object { const val STRIDE = 8 }
}

// Rounded navigation-arrow outline: 8 cubic segments, slightly re-proportioned for Kaya
// (rounder right tip, taller body). The blob mesh inflates this outline front-to-back.
internal val TRI_RIM: Array<FloatArray> = arrayOf(
    floatArrayOf(-.86f, .50f, -.78f, .14f, -.62f, -.42f, -.48f, -.76f),
    floatArrayOf(-.48f, -.76f, -.37f, -1.03f, -.14f, -1.00f, -.03f, -.78f),
    floatArrayOf(-.03f, -.78f, .05f, -.62f, .11f, -.46f, .17f, -.33f),
    floatArrayOf(.17f, -.33f, .21f, -.23f, .26f, -.19f, .36f, -.16f),
    floatArrayOf(.36f, -.16f, .52f, -.11f, .66f, -.09f, .79f, -.05f),
    floatArrayOf(.79f, -.05f, .98f, .03f, .96f, .30f, .77f, .42f),
    floatArrayOf(.77f, .42f, .44f, .60f, -.20f, .84f, -.58f, .88f),
    floatArrayOf(-.58f, .88f, -.80f, .95f, -.94f, .82f, -.86f, .50f)
)
internal const val TRI_CX = -.15f
internal const val TRI_CY = .14f
internal const val TRI_STEPS = 16
internal const val TRI_LONGITUDE = TRI_STEPS * 8
internal const val TRI_LATITUDE = 40
internal const val TRI_SIDES = 28

internal fun triBezier(p: FloatArray, axis: Int, t: Float): Float {
    val u = 1f - t
    return u * u * u * p[axis] + 3 * u * u * t * p[axis + 2] + 3 * u * t * t * p[axis + 4] + t * t * t * p[axis + 6]
}

internal fun triEase(a: Float, b: Float, v: Float): Float {
    val t = ((v - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

/** Body sheet plus two eye sheets, inflated around the outline; eyes sit on the front. */
internal fun buildTriCursor(): TriMesh {
    val mesh = TriMeshBuilder(TRI_LONGITUDE, TRI_LATITUDE, 3)
    for (i in 0..TRI_LONGITUDE) {
        val curve = TRI_RIM[(i / TRI_STEPS) % TRI_RIM.size]
        val t = (i % TRI_STEPS) / TRI_STEPS.toFloat()
        val dx = triBezier(curve, 0, t) - TRI_CX
        val dy = triBezier(curve, 1, t) - TRI_CY
        val lon = 2 * PI * i / TRI_LONGITUDE
        for (j in 0..TRI_LATITUDE) {
            val lat = PI * (j / TRI_LATITUDE.toDouble() - .5)
            val z = sin(lat).toFloat()
            val r = cos(lat).toFloat()
            val depth = .52f + (.20f - .16f * (dx * dx + dy * dy)) * r * r
            mesh.point(0, i, j, TRI_CX + dx * r, TRI_CY + dy * r, depth * z, 0f, 0f)
            val x = cos(lon).toFloat() * r
            val y = sin(lon).toFloat() * r
            for (eye in 1..2) {
                mesh.point(
                    eye, i, j,
                    TRI_CX + (if (eye == 1) -.19f else .19f) + x * .082f,
                    TRI_CY + y * .13f,
                    .49f + z * .060f,
                    eye.toFloat(), x
                )
            }
        }
    }
    for (s in 0..2) mesh.normals(s, 1f)
    return mesh.build()
}

/** Six equal arcs; each dives under its neighbours, leaving a hexagonal window. */
internal fun buildTriKnot(): TriMesh {
    val mesh = TriMeshBuilder(TRI_SIDES, 64, 6)
    for (s in 0 until 6) {
        val turn = s * PI / 3
        for (j in 0..64) {
            val a = PI * (.151 + .849 * ((j - 5).coerceIn(0, 31)) / 31.0)
            val x = .20 * cos(a)
            val y = .23 + .20 * sin(a) - min(23, max(0, j - 36)) * .0153
            val z = .05 - .105 * (1 - triEase(4f, 24f, j.toFloat()) + triEase(44f, 59f, j.toFloat()))
            val cap = (min(0, j - 5) + max(0, j - 59)) * PI / 10
            val px = x * cos(turn) - y * sin(turn)
            val py = x * sin(turn) + y * cos(turn)
            val tangent = a + PI / 2 + turn
            for (i2 in 0..TRI_SIDES) {
                val b = 2 * PI * i2 / TRI_SIDES
                val outward = cos(b) * cos(cap)
                val along = sin(cap)
                val nx = sin(tangent) * outward + cos(tangent) * along
                val ny = -cos(tangent) * outward + sin(tangent) * along
                val nz = -sin(b) * cos(cap)
                val rad = .058
                mesh.point(
                    s, i2, j,
                    (px + rad * nx).toFloat(), (py + rad * ny).toFloat(), (z + rad * nz).toFloat(),
                    0f, 0f
                )
                mesh.normal(s, i2, j, nx.toFloat(), ny.toFloat(), nz.toFloat())
            }
        }
    }
    return mesh.build()
}
