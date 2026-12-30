package com.kayai.assistant

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural meshes for the Kaya 3D triangular avatar, ported from the fun.inc
 * Joyride "Unwrap" artwork (UnwrapMesh cursor + knot). Copyright 2026 Thomas
 * Dimson and contributors / Fun Limited Liability Company; Joyride is
 * MIT/Apache-2.0 licensed. The pouch/foil/tile builders are not needed here.
 */

/** Indexed surfaces. Each vertex: position, outward normal, flat pattern coords. */
internal class TriMesh(val vertices: FloatArray, val indices: ShortArray)

internal class TriMeshBuilder(colsIn: Int, rowsIn: Int, sheets: Int) {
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

    /** Smoothed surface normals from the actual relief, wrapping longitude. */
    fun normals(sheet: Int, side: Int) {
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
            val nx = ay * bz - az * by
            val ny = az * bx - ax * bz
            val nz = ax * by - ay * bx
            val scale = side / sqrt(nx * nx + ny * ny + nz * nz)
            p[i + 3] = nx * scale; p[i + 4] = ny * scale; p[i + 5] = nz * scale
        }
    }

    fun build() = TriMesh(vertices, indices)

    companion object { const val STRIDE = 8 }
}

// Counter-clockwise cubics around a rounded navigation arrow. The inside corner
// curves inward between the two feet. The eyes sit over the fullest part.
private val TRI_RIM: Array<FloatArray> = arrayOf(
    floatArrayOf(-.88f, .54f, -.80f, .15f, -.64f, -.40f, -.50f, -.74f),
    floatArrayOf(-.50f, -.74f, -.39f, -1.01f, -.15f, -.98f, -.04f, -.76f),
    floatArrayOf(-.04f, -.76f, .04f, -.60f, .10f, -.45f, .16f, -.32f),
    floatArrayOf(.16f, -.32f, .20f, -.23f, .25f, -.19f, .35f, -.16f),
    floatArrayOf(.35f, -.16f, .51f, -.11f, .65f, -.08f, .78f, -.04f),
    floatArrayOf(.78f, -.04f, 1.02f, .04f, .99f, .30f, .78f, .41f),
    floatArrayOf(.78f, .41f, .48f, .57f, -.17f, .81f, -.55f, .90f),
    floatArrayOf(-.55f, .90f, -.79f, .96f, -.94f, .84f, -.88f, .54f)
)
private const val TRI_CX = -.17f
private const val TRI_CY = .155f
private const val TRI_STEPS = 16
private const val TRI_LONGITUDE = TRI_STEPS * 8
private const val TRI_LATITUDE = 40
private const val TRI_SIDES = 28

private fun triBezier(p: FloatArray, axis: Int, t: Float): Float {
    val u = 1f - t
    return u * u * u * p[axis] + 3 * u * u * t * p[axis + 2] + 3 * u * t * t * p[axis + 4] + t * t * t * p[axis + 6]
}

internal fun triEase(a: Float, b: Float, v: Float): Float {
    val t = ((v - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

/** Inflate the outline around the face: body sheet plus two eye sheets. */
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
            val depth = .5f + (.22f - .18f * (dx * dx + dy * dy)) * r * r
            mesh.point(0, i, j, TRI_CX + dx * r, TRI_CY + dy * r, depth * z, 0f, 0f)
            val x = cos(lon).toFloat() * r
            val y = sin(lon).toFloat() * r
            for (eye in 1..2) {
                mesh.point(
                    eye, i, j,
                    TRI_CX + (if (eye == 1) -.185f else .185f) + x * .087f,
                    TRI_CY + y * .137f,
                    .49f + z * .060f,
                    eye.toFloat(), x
                )
            }
        }
    }
    for (s in 0..2) mesh.normals(s, 1)
    return mesh.build()
}

// Sweep a rounded section along an XY path, with tangent (cos a, sin a).
private fun triSection(
    mesh: TriMeshBuilder, sheet: Int, row: Int,
    x: Double, y: Double, z: Double, a: Double, radius: Double, cap: Double
) {
    for (i in 0..TRI_SIDES) {
        val b = 2 * PI * i / TRI_SIDES
        val outward = cos(b) * cos(cap)
        val along = sin(cap)
        val nx = sin(a) * outward + cos(a) * along
        val ny = -cos(a) * outward + sin(a) * along
        val nz = -sin(b) * cos(cap)
        mesh.point(
            sheet, i, row,
            (x + radius * nx).toFloat(), (y + radius * ny).toFloat(), (z + radius * nz).toFloat(),
            0f, 0f
        )
        mesh.normal(sheet, i, row, nx.toFloat(), ny.toFloat(), nz.toFloat())
    }
}

/** Six equal arcs. Each dives under its two neighbours, leaving a hexagonal window. */
internal fun buildTriKnot(): TriMesh {
    val mesh = TriMeshBuilder(TRI_SIDES, 64, 6)
    for (s in 0 until 6) {
        val turn = s * PI / 3
        for (j in 0..64) {
            val a = PI * (.151 + .849 * ((j - 5).coerceIn(0, 31)) / 31.0)
            val x = .194 * cos(a)
            val y = .241 + .194 * sin(a) - min(23, max(0, j - 36)) * .0153
            val z = .053 - .105 * (1 - triEase(4f, 24f, j.toFloat()) + triEase(44f, 59f, j.toFloat()))
            val cap = (min(0, j - 5) + max(0, j - 59)) * PI / 10
            triSection(
                mesh, s, j,
                x * cos(turn) - y * sin(turn), x * sin(turn) + y * cos(turn),
                z, a + PI / 2 + turn, .062, cap
            )
        }
    }
    return mesh.build()
}

// ---------- Pouch, tile and floor support (UnwrapMesh remainder, verbatim) ----------

internal const val TRI_MARK_X = .674f
internal const val TRI_MARK_Y = -.637f
internal const val TRI_MARK_SIZE = .304f

private fun triWave(x: Float): Float = sin(x).toFloat()

internal fun filmX(x: Float, y: Float): Float {
    val notch = .042f * max(0f, 1f - abs(y - KayaTriMotion.SEAM) * 26f)
    return x * (1f - .027f * (1f - y * y) + .007f * triWave(11f * y + x) - notch)
}

internal fun filmY(x: Float, y: Float): Float {
    return y * (1f - .025f * (1f - x * x) + .008f * triWave(9f * x - y))
}

internal fun filmZ(x: Float, y: Float, side: Float): Float {
    val edge = min(1f - abs(x), 1f - abs(y))
    val warp = .047f * x * y + .022f * triWave(6f * x + 3f * y) + .013f * triWave(12f * y - 7f * x)
    return warp + side * (triLoft(x * side, y, side > 0) + min(.004f, edge * .4f))
}

/** A tapered crease running inward from a weld, with a smaller counter-fold along one side. */
private fun triCrease(along: Float, across: Float, width: Float, reach: Float): Float {
    val u = along / reach
    val v = across / (width * (.5f + u))
    return max(0f, 1f - u) * (1f / (1f + v * v) - .55f / (1f + (v - 1.8f) * (v - 1.8f)))
}

private fun triLoft(x: Float, y: Float, front: Boolean): Float {
    val l = .926f + x
    val r = .926f - x
    val b = .91f + y
    val t = .752f - y
    val d = min(min(l, r), min(b, t))
    if (d <= 0) return 0f
    val air = sqrt(l * r * b * t)
    val puff = .392f * air + .032f * min(1f, d * 10f)
    var folds = .017f * triWave(4f * x + y * 3f) + .010f * triWave(7f * y - 4f * x + triWave(5f * y)) +
        .006f * triWave(12f * x + 2f * triWave(y * 3f) + y * 5f)
    folds += .083f * triCrease(l, b - .14f - .87f * l - .05f * l * triWave(6f * l), .062f, 1.20f) -
        .068f * triCrease(b, l - .11f - .46f * b, .055f, .76f) +
        .075f * triCrease(r, b - .13f - .49f * r, .060f, .85f) -
        .057f * triCrease(r, b - .05f - .28f * r, .04f, .77f) +
        .085f * triCrease(t, r - .09f - .56f * t - .055f * t * triWave(7f * t), .068f, 1.09f) -
        .061f * triCrease(t, l - .08f - .83f * t, .055f, .69f) +
        .056f * triCrease(l, t - .14f - .35f * l, .041f, .86f) -
        .055f * triCrease(b, x + .20f - .31f * b, .053f, .71f) +
        .040f * triCrease(t, x - .12f + .17f * t, .046f, .62f)
    val fine = triWave(37f * x + 19f * y + 3f * triWave(8f * y - x * 4f)) +
        triWave(44f * y - 17f * x + 2f * triWave(11f * x + y))
    folds += (.0054f * fine + .0028f * triWave(81f * y + 23f * x + triWave(17f * x))) / (1f + 74f * d * d)
    if (front) {
        val distance = hypot(x - TRI_MARK_X, y - TRI_MARK_Y) / TRI_MARK_SIZE
        folds *= .08f + .92f * triEase(.44f, .94f, distance)
    }
    return max(.004f, puff + folds * min(1f, 12f * d))
}

internal fun buildTriPouch(strip: Boolean): TriMesh {
    val w = 144
    val h = if (strip) 18 else 128
    val mesh = TriMeshBuilder(w, h, 2)
    for (s in 0..1) {
        val side = (1 - 2 * s).toFloat()
        for (i in 0..w) {
            val x = 2f * i / w - 1f
            val tear = .005f * triWave(i * 14.53f) + .003f * triWave(i * 1.78f)
            for (j in 0..h) {
                val row = if (strip) j else h - j
                val span = (if (strip) 1f else -1f) - KayaTriMotion.SEAM
                val y = KayaTriMotion.SEAM + (if (row == 0) tear else span * row / h)
                mesh.point(s, i, j, filmX(x, y), filmY(x, y), filmZ(x, y, side), x, y)
            }
        }
        mesh.normals(s, side.toInt())
    }
    // The back has the same flat pattern; reverse its winding for hidden-face culling.
    for (i in mesh.indices.size / 2 until mesh.indices.size step 3) {
        val a = mesh.indices[i]
        mesh.indices[i] = mesh.indices[i + 1]
        mesh.indices[i + 1] = a
    }
    return mesh.build()
}

/** Softly bevelled squircle. Longitude continues around the rim, including a complete rear face. */
internal fun buildTriTile(): TriMesh {
    val w = 64
    val h = 26
    val m = TriMeshBuilder(w, h, 1)
    for (i in 0..w) {
        val a = 2 * PI * i / w
        val r = (cos(a).pow(4) + sin(a).pow(4)).pow(-.25)
        for (j in 0..h) {
            val b = PI * (j / h.toDouble() - .5)
            val extent = r * cos(b).pow(.46)
            val zAbs = .32 * abs(sin(b)).pow(.53)
            val z = if (b < 0) -zAbs else zAbs
            m.point(0, i, j, (extent * cos(a)).toFloat(), (extent * sin(a)).toFloat(), z.toFloat(), 0f, 0f)
        }
    }
    m.normals(0, 1)
    return m.build()
}

internal val TRI_CURSOR_MESH: TriMesh by lazy { buildTriCursor() }

/** Project a sparse sample of the actual shell onto the floor normal. */
internal fun triSupport(rotation: FloatArray, squash: Float, taper: Float): Float {
    var low = 0f
    val v = TRI_CURSOR_MESH.vertices
    for (j in 0..TRI_LATITUDE step 2) {
        for (i in 0 until TRI_LONGITUDE step 4) {
            val p = (j * (TRI_LONGITUDE + 1) + i) * TriMeshBuilder.STRIDE
            low = max(low, -rotation[1] * v[p] - rotation[4] * v[p + 1] - rotation[7] * v[p + 2])
        }
    }
    return low * squash / (1f - low * taper)
}
