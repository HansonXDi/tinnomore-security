package com.tinnomore.sprint3

import kotlin.math.*

/**
 * HU-14 · Lector de audiogramas en el teléfono, sin modelos pesados (0 MB añadidos).
 *
 * 1. Control de calidad (CA3): resolución, luz y nitidez.
 * 2. Detección de la cuadrícula con transformada de Hough sobre líneas finas
 *    (tolera cuadrículas grises claras o de color, líneas punteadas, rotación y perspectiva).
 * 3. Rectificación con homografía a partir del marco del gráfico.
 * 4. Calibración de ejes con los números reconocidos por OCR (RANSAC) y ajuste fino a las líneas.
 * 5. Lectura de los símbolos del oído elegido por color (azul = izquierdo, rojo = derecho)
 *    en una ventana alrededor de cada frecuencia, con valores redondeados a 5 dB.
 *
 * Código Kotlin puro (sin android.*) para poder probarlo en la JVM.
 */
enum class AudiogramIssue { SMALL, DARK, BLURRY, NO_GRID, NO_AXES, NO_CURVE }

class AudiogramReadException(val issue: AudiogramIssue, message: String) : IllegalArgumentException(message)

/** Matriz 3×3 por filas. */
class Homography(val m: DoubleArray) {
    fun map(x: Double, y: Double): DoubleArray {
        val w = m[6] * x + m[7] * y + m[8]
        return doubleArrayOf((m[0] * x + m[1] * y + m[2]) / w, (m[3] * x + m[4] * y + m[5]) / w)
    }

    fun inverse(): Homography {
        val a = m
        val c00 = a[4] * a[8] - a[5] * a[7]; val c01 = a[5] * a[6] - a[3] * a[8]; val c02 = a[3] * a[7] - a[4] * a[6]
        val det = a[0] * c00 + a[1] * c01 + a[2] * c02
        require(abs(det) > 1e-12) { "Homografía singular" }
        return Homography(doubleArrayOf(
            c00 / det, (a[2] * a[7] - a[1] * a[8]) / det, (a[1] * a[5] - a[2] * a[4]) / det,
            c01 / det, (a[0] * a[8] - a[2] * a[6]) / det, (a[2] * a[3] - a[0] * a[5]) / det,
            c02 / det, (a[1] * a[6] - a[0] * a[7]) / det, (a[0] * a[4] - a[1] * a[3]) / det,
        ))
    }

    companion object {
        /** Homografía que lleva src[i] → dst[i] (4 puntos). */
        fun fromQuad(src: List<DoubleArray>, dst: List<DoubleArray>): Homography {
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val (x, y) = src[i][0] to src[i][1]; val (u, v) = dst[i][0] to dst[i][1]
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            for (c in 0 until 8) {
                val p = (c until 8).maxByOrNull { abs(a[it][c]) }!!
                require(abs(a[p][c]) > 1e-12) { "Esquinas degeneradas" }
                val t = a[c]; a[c] = a[p]; a[p] = t
                for (r in 0 until 8) if (r != c) {
                    val f = a[r][c] / a[c][c]
                    if (f != 0.0) for (k in c..8) a[r][k] -= f * a[c][k]
                }
            }
            return Homography(DoubleArray(9) { if (it == 8) 1.0 else a[it][8] / a[it][it] })
        }
    }
}

/**
 * Relación entre (Hz, dB) y la imagen. [boxToImage] lleva el recuadro del gráfico (u,v ∈ 0..1)
 * a coordenadas de imagen normalizadas (0..1). u = a + b·log2(Hz); v = c + d·dB.
 */
data class AudiogramProjection(val boxToImage: DoubleArray, val a: Double, val b: Double, val c: Double, val d: Double) {
    fun u(hz: Int) = a + b * log2(hz.toDouble())
    fun v(db: Int) = c + d * db
    fun dbAt(v: Double) = (v - c) / d
    fun toImage(hz: Int, db: Int): Pair<Float, Float> {
        val p = Homography(boxToImage).map(u(hz), v(db))
        return p[0].toFloat() to p[1].toFloat()
    }
}

data class VisionResult(
    val values: Map<Int, Int>,
    /** Frecuencias leídas con poca seguridad (se proponen igual, pero conviene revisarlas). */
    val doubtful: Set<Int>,
    val projection: AudiogramProjection,
    val usedOcr: Boolean,
)

object AudiogramVision {
    val frequencies = listOf(250, 500, 1000, 2000, 4000, 8000)
    private const val WORK_MAX = 2000

    const val MSG_SMALL = "La imagen tiene muy poca resolución. Toma la foto más cerca, con el gráfico ocupando casi toda la pantalla."
    const val MSG_DARK = "La imagen está muy oscura. Toma otra foto con buena luz y sin sombras sobre el gráfico."
    const val MSG_BLURRY = "La imagen está borrosa. Toma otra foto enfocando el gráfico, con buena luz y sin mover el teléfono."
    const val MSG_NO_GRID = "No reconocemos un audiograma en esta imagen. Sube una imagen clara del gráfico completo, de frente, con la cuadrícula y los números de los ejes visibles."
    const val MSG_NO_AXES = "Encontramos el gráfico, pero no pudimos leer los números de los ejes. Acércate o usa una imagen más nítida, o pulsa «¿No lo lee? Marcar el gráfico a mano»."
    fun msgNoCurve(ear: String) = "No encontramos la curva ${if (ear == "LEFT") "azul del oído izquierdo" else "roja del oído derecho"}. " +
        "Revisa que elegiste el oído correcto y que la imagen muestre el gráfico con claridad."

    // ── Imagen de trabajo ────────────────────────────────────────────────────
    class Img(val w: Int, val h: Int, val px: IntArray) {
        val gray: IntArray by lazy {
            IntArray(w * h) { val p = px[it]; (((p shr 16) and 255) * 299 + ((p shr 8) and 255) * 587 + (p and 255) * 114) / 1000 }
        }
    }

    internal fun downscale(px: IntArray, w: Int, h: Int, maxSide: Int = WORK_MAX): Img {
        val f = ceil(max(w, h).toDouble() / maxSide).toInt()
        if (f <= 1) return Img(w, h, px)
        val nw = w / f; val nh = h / f
        val out = IntArray(nw * nh)
        val n = f * f
        for (y in 0 until nh) for (x in 0 until nw) {
            var r = 0; var g = 0; var b = 0
            for (yy in y * f until y * f + f) { val row = yy * w; for (xx in x * f until x * f + f) { val p = px[row + xx]; r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255 } }
            out[y * nw + x] = (0xff shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
        }
        return Img(nw, nh, out)
    }

    // ── 1. Calidad (CA3) ─────────────────────────────────────────────────────
    data class Quality(val sharpness: Double, val brightness: Double)

    internal fun quality(img: Img): Quality {
        val g = img.gray; val w = img.w; val h = img.h
        val lum = IntArray(256)
        for (v in g) lum[v]++
        fun pct(hh: IntArray, q: Double): Int { val total = hh.sum(); var acc = 0; for (i in hh.indices) { acc += hh[i]; if (acc >= total * q) return i }; return hh.size - 1 }
        val bright = lum.indices.sumOf { it.toLong() * lum[it] }.toDouble() / max(1, lum.sum())
        val contrast = pct(lum, .99) - pct(lum, .01)
        // Nitidez = qué tan abrupto es un borde comparado con el contraste a su alrededor:
        // gradiente (3×3) / rango local (9×9) en los bordes más marcados. Nítido ≈ 0,3–0,5; movido < 0,12.
        val grad = IntArray(w * h)
        val gh = IntArray(1024)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = (g[i - w + 1] + 2 * g[i + 1] + g[i + w + 1]) - (g[i - w - 1] + 2 * g[i - 1] + g[i + w - 1])
            val gy = (g[i + w - 1] + 2 * g[i + w] + g[i + w + 1]) - (g[i - w - 1] + 2 * g[i - w] + g[i - w + 1])
            val m = min(1023, (abs(gx) + abs(gy)) / 4)
            grad[i] = m; gh[m]++
        }
        val strong = max(6, pct(gh, .995))
        val ratios = ArrayList<Double>()
        var y = 4
        while (y < h - 4) {
            var x = 4
            while (x < w - 4) {
                val i = y * w + x
                if (grad[i] >= strong) {
                    var lo = 255; var hi = 0
                    for (dy in -4..4) { val r = (y + dy) * w; for (dx in -4..4) { val v = g[r + x + dx]; if (v < lo) lo = v; if (v > hi) hi = v } }
                    if (hi - lo >= 12) ratios.add(grad[i].toDouble() / (hi - lo))
                }
                x += 2
            }
            y += 2
        }
        if (ratios.size < 30) return Quality(if (contrast >= 25) 0.0 else Double.POSITIVE_INFINITY, bright)
        ratios.sort()
        return Quality(ratios[ratios.size / 2], bright)
    }

    // ── 2. Líneas: evidencia + Hough ─────────────────────────────────────────
    /** Píxeles más oscuros que sus vecinos a ambos lados (líneas finas, no bordes de sombras). */
    /** Ruido del sensor (σ) estimado con la mediana de diferencias entre píxeles vecinos. */
    internal fun noise(img: Img): Double {
        val g = img.gray; val hist = IntArray(256); var n = 0
        var i = 0
        while (i < g.size - 1) { if ((i + 1) % img.w != 0) { hist[abs(g[i] - g[i + 1])]++; n++ }; i += 3 }
        var acc = 0; var med = 0
        for (k in 0 until 256) { acc += hist[k]; if (acc * 2 >= n) { med = k; break } }
        return max(.5, med * 1.4826 / sqrt(2.0))
    }

    internal fun lineEvidence(img: Img, horizontal: Boolean, t: Int = (noise(img) * 3).roundToInt().coerceIn(5, 12)): BooleanArray {
        val g = img.gray; val w = img.w; val h = img.h
        val out = BooleanArray(w * h)
        for (d in intArrayOf(2, 4)) {
            val off = if (horizontal) d * w else d
            val y0 = if (horizontal) d else 0; val y1 = if (horizontal) h - d else h
            val x0 = if (horizontal) 0 else d; val x1 = if (horizontal) w else w - d
            for (y in y0 until y1) for (x in x0 until x1) {
                val i = y * w + x
                val v = g[i]
                if (v + t < min(g[i - off], g[i + off])) out[i] = true
            }
        }
        return out
    }

    data class Seg(val nx: Double, val ny: Double, val rho: Double, val s0: Double, val s1: Double, val horizontal: Boolean, val fill: Double) {
        val len get() = s1 - s0
        fun point(s: Double) = doubleArrayOf(rho * nx - s * ny, rho * ny + s * nx)
        fun proj(x: Double, y: Double) = -x * ny + y * nx
    }

    private fun intersect(a: Seg, b: Seg): DoubleArray? {
        val det = a.nx * b.ny - a.ny * b.nx
        if (abs(det) < 1e-6) return null
        return doubleArrayOf((a.rho * b.ny - a.ny * b.rho) / det, (a.nx * b.rho - a.rho * b.nx) / det)
    }

    internal fun hough(img: Img, ev: BooleanArray, horizontal: Boolean): List<Seg> {
        val w = img.w; val h = img.h
        val angStep = 0.25; val nAng = (40 / angStep).toInt() + 1
        val base = if (horizontal) 90.0 else 0.0
        val cosT = DoubleArray(nAng) { cos(Math.toRadians(base - 20 + it * angStep)) }
        val sinT = DoubleArray(nAng) { sin(Math.toRadians(base - 20 + it * angStep)) }
        val diag = ceil(hypot(w.toDouble(), h.toDouble())).toInt()
        val nRho = 2 * diag + 1
        val acc = IntArray(nAng * nRho)
        for (y in 0 until h) for (x in 0 until w) if (ev[y * w + x]) {
            for (a in 0 until nAng) {
                val r = (x * cosT[a] + y * sinT[a]).roundToInt() + diag
                acc[a * nRho + r]++
            }
        }
        val minVotes = max(40, (max(w, h) * .07).toInt())
        val cells = ArrayList<Int>()
        for (i in acc.indices) if (acc[i] >= minVotes) cells.add(i)
        cells.sortByDescending { acc[it] }
        val peaks = ArrayList<IntArray>()
        for (c in cells) {
            val a = c / nRho; val r = c % nRho
            if (peaks.any { abs(it[0] - a) <= 12 && abs(it[1] - r) <= 4 }) continue
            peaks.add(intArrayOf(a, r))
            if (peaks.size >= 120) break
        }
        val segs = ArrayList<Seg>()
        for ((a, r) in peaks.map { it[0] to it[1] }) {
            segs.addAll(refine(img, ev, cosT[a], sinT[a], (r - diag).toDouble(), horizontal))
        }
        // Fusionar duplicados (bordes de líneas gruesas, picos vecinos).
        val merged = ArrayList<Seg>()
        for (s in segs.sortedByDescending { it.len * it.fill }) {
            val dup = merged.any { m ->
                val mid = s.point((s.s0 + s.s1) / 2)
                abs(mid[0] * m.nx + mid[1] * m.ny - m.rho) < 3.5 && abs(acos(min(1.0, abs(s.nx * m.nx + s.ny * m.ny)))) < Math.toRadians(2.0) &&
                    min(s.s1, m.s1) - max(s.s0, m.s0) > -5
            }
            if (!dup) merged.add(s)
        }
        return merged
    }

    /** Recorre la recta y devuelve cada tramo continuo largo (tolerando trazos), con posición ajustada.
     *  Dos gráficos lado a lado comparten las mismas rectas horizontales: cada uno da su propio tramo. */
    private fun refine(img: Img, ev: BooleanArray, cs: Double, sn: Double, rho: Double, horizontal: Boolean): List<Seg> {
        val w = img.w; val h = img.h
        val diag = hypot(w.toDouble(), h.toDouble())
        val n = (2 * diag).toInt()
        val on = BooleanArray(n)
        val offs = DoubleArray(n)
        for (k in 0 until n) {
            val s = k - diag
            val px = rho * cs - s * sn; val py = rho * sn + s * cs
            var hit = false; var best = 9.0
            for (o in -2..2) {
                val x = (px + o * cs).roundToInt(); val y = (py + o * sn).roundToInt()
                if (x < 0 || y < 0 || x >= w || y >= h) continue
                if (ev[y * w + x] && abs(o.toDouble()) < abs(best)) { hit = true; best = o.toDouble() }
            }
            on[k] = hit; offs[k] = best
        }
        val gap = max(8, (max(w, h) * .02).toInt())
        val runs = ArrayList<IntArray>()
        var start = -1; var last = -1; var hits = 0
        for (k in 0 until n) if (on[k]) {
            if (start >= 0 && k - last > gap) { runs.add(intArrayOf(start, last, hits)); start = -1 }
            if (start < 0) { start = k; hits = 0 }
            hits++; last = k
        }
        if (start >= 0) runs.add(intArrayOf(start, last, hits))
        val out = ArrayList<Seg>()
        for ((a0, b0, hc) in runs.map { Triple(it[0], it[1], it[2]) }) {
            val len = (b0 - a0).toDouble()
            val fill = hc / max(1.0, len)
            if (len < max(w, h) * .10 || fill < .45) continue
            var sxx = 0.0; var sx = 0.0; var sy = 0.0; var sxy = 0.0; var cnt = 0
            for (k in a0..b0) if (on[k]) { val s = (k - diag); sx += s; sy += offs[k]; sxx += s * s; sxy += s * offs[k]; cnt++ }
            val den = cnt * sxx - sx * sx
            val slope = if (abs(den) > 1e-9) (cnt * sxy - sx * sy) / den else 0.0
            val icpt = (sy - slope * sx) / cnt
            val ang = atan2(sn, cs) - atan(slope)
            val nx = cos(ang); val ny = sin(ang)
            val mid = (a0 + b0) / 2.0 - diag
            val p = doubleArrayOf(rho * cs - mid * sn + (icpt + slope * mid) * cs, rho * sn + mid * cs + (icpt + slope * mid) * sn)
            val newRho = p[0] * nx + p[1] * ny
            val a = doubleArrayOf(rho * cs - (a0 - diag) * sn, rho * sn + (a0 - diag) * cs)
            val b = doubleArrayOf(rho * cs - (b0 - diag) * sn, rho * sn + (b0 - diag) * cs)
            val pa = -a[0] * ny + a[1] * nx; val pb = -b[0] * ny + b[1] * nx
            out.add(Seg(nx, ny, newRho, min(pa, pb), max(pa, pb), horizontal, fill))
        }
        return out
    }

    // ── 3. Agrupar en cuadrículas y rectificar ───────────────────────────────
    class Grid(val corners: List<DoubleArray>, val imageToBox: Homography, val uLines: List<Double>, val vLines: List<Double>, val aspect: Double)

    internal fun grids(img: Img): List<Grid> {
        val hs = hough(img, lineEvidence(img, true), true)
        val vs = hough(img, lineEvidence(img, false), false)
        if (hs.size < 4 || vs.size < 4) return emptyList()
        val out = ArrayList<Grid>()
        for ((gh0, gv0) in components(hs, vs)) {
            // Una recta mucho más larga que las demás (fila de texto, borde de página) puede unir
            // dos gráficos vecinos: se quita y se vuelve a agrupar.
            // Longitud típica: la que comparten más rectas (las líneas de una cuadrícula miden lo mismo).
            fun typical(l: List<Seg>): Double {
                val lens = l.map { it.len }; val big = lens.filter { it >= lens.max() * .3 }
                return big.maxWithOrNull(compareBy<Double>({ len -> big.count { abs(it - len) <= len * .15 } }, { it }))!!
            }
            val mh = typical(gh0); val mv = typical(gv0)
            val gh1 = gh0.filter { it.len <= mh * 1.4 + 10 }; val gv1 = gv0.filter { it.len <= mv * 1.4 + 10 }
            val parts = if (gh1.size == gh0.size && gv1.size == gv0.size) listOf(gh0 to gv0) else components(gh1, gv1)
            for ((gh, gv) in parts) {
                val ch = consistent(gh); val cv = consistent(gv)
                if (ch.size < 4 || cv.size < 4) continue
                buildGrid(img, ch, cv)?.let { out.add(it) }
            }
        }
        return out.sortedByDescending { it.uLines.size * it.vLines.size }
    }

    /** Componentes conexas de rectas que se cruzan (con ≥ 4 horizontales y ≥ 4 verticales). */
    private fun components(hs: List<Seg>, vs: List<Seg>): List<Pair<List<Seg>, List<Seg>>> {
        val parent = IntArray(hs.size + vs.size) { it }
        fun find(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        for ((i, a) in hs.withIndex()) for ((j, b) in vs.withIndex()) {
            val p = intersect(a, b) ?: continue
            val ma = 6 + a.len * .04; val mb = 6 + b.len * .04
            val sa = a.proj(p[0], p[1]); val sb = b.proj(p[0], p[1])
            if (sa >= a.s0 - ma && sa <= a.s1 + ma && sb >= b.s0 - mb && sb <= b.s1 + mb) parent[find(i)] = find(hs.size + j)
        }
        return (hs.indices + vs.indices.map { it + hs.size }).groupBy { find(it) }.values.mapNotNull { g ->
            val gh = g.filter { it < hs.size }.map { hs[it] }; val gv = g.filter { it >= hs.size }.map { vs[it - hs.size] }
            if (gh.size >= 4 && gv.size >= 4) gh to gv else null
        }
    }

    /** Descarta rectas con inclinación ajena a la familia (p. ej. la propia curva del audiograma). */
    private fun consistent(segs: List<Seg>): List<Seg> {
        val angs = segs.map { atan2(it.ny, it.nx) }
        val weights = segs.map { it.len * it.fill }
        // Ángulo dominante ponderado por longitud (mediana ponderada).
        val order = angs.indices.sortedBy { angs[it] }
        var acc = 0.0; val half = weights.sum() / 2; var med = angs[order.last()]
        for (i in order) { acc += weights[i]; if (acc >= half) { med = angs[i]; break } }
        return segs.filterIndexed { i, _ -> abs(angs[i] - med) < Math.toRadians(7.0) }
    }

    private fun buildGrid(img: Img, hs: List<Seg>, vs: List<Seg>): Grid? {
        val refV = vs.sortedBy { it.len }.last(); val refH = hs.sortedBy { it.len }.last()
        val hy = hs.map { h -> h to (intersect(h, refV) ?: return null) }.sortedBy { it.second[1] }
        val vx = vs.map { v -> v to (intersect(v, refH) ?: return null) }.sortedBy { it.second[0] }
        // El marco debe ser una línea continua y larga; así se ignoran filas de texto o títulos.
        val maxH = hs.maxOf { it.len }; val maxV = vs.maxOf { it.len }
        fun frame(list: List<Pair<Seg, DoubleArray>>, maxLen: Double) = list.filter { it.first.len >= maxLen * .7 && it.first.fill >= .6 }
        val fh = frame(hy, maxH).ifEmpty { hy }; val fv = frame(vx, maxV).ifEmpty { vx }
        val top = fh.first().first; val bottom = fh.last().first; val left = fv.first().first; val right = fv.last().first
        if (top === bottom || left === right) return null
        val tl = intersect(top, left) ?: return null; val tr = intersect(top, right) ?: return null
        val br = intersect(bottom, right) ?: return null; val bl = intersect(bottom, left) ?: return null
        val quad = listOf(tl, tr, br, bl)
        // Cuadrilátero convexo y de tamaño razonable.
        var area = 0.0
        for (i in 0 until 4) { val p = quad[i]; val q = quad[(i + 1) % 4]; area += p[0] * q[1] - q[0] * p[1] }
        area /= 2
        if (area < img.w * img.h * .03) return null
        for (i in 0 until 4) {
            val a = quad[i]; val b = quad[(i + 1) % 4]; val c = quad[(i + 2) % 4]
            if ((b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0]) <= 0) return null
        }
        val toBox = runCatching { Homography.fromQuad(quad, listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(1.0, 0.0), doubleArrayOf(1.0, 1.0), doubleArrayOf(0.0, 1.0))) }.getOrNull() ?: return null
        val fromBox = toBox.inverse()
        fun midLine(horizontal: Boolean): Seg {
            val p = if (horizontal) fromBox.map(0.0, .5) else fromBox.map(.5, 0.0)
            val q = if (horizontal) fromBox.map(1.0, .5) else fromBox.map(.5, 1.0)
            val dx = q[0] - p[0]; val dy = q[1] - p[1]; val l = hypot(dx, dy)
            val nx = -dy / l; val ny = dx / l
            return Seg(nx, ny, p[0] * nx + p[1] * ny, -1e9, 1e9, horizontal, 1.0)
        }
        val midH = midLine(true); val midV = midLine(false)
        val us = vs.mapNotNull { v -> intersect(v, midH)?.let { toBox.map(it[0], it[1])[0] } }.filter { it in -.02..1.02 }.sorted()
        val vsPos = hs.mapNotNull { h -> intersect(h, midV)?.let { toBox.map(it[0], it[1])[1] } }.filter { it in -.02..1.02 }.sorted()
        val wTop = hypot(tr[0] - tl[0], tr[1] - tl[1]); val wBot = hypot(br[0] - bl[0], br[1] - bl[1])
        val hL = hypot(bl[0] - tl[0], bl[1] - tl[1]); val hR = hypot(br[0] - tr[0], br[1] - tr[1])
        val aspect = ((hL + hR) / (wTop + wBot)).coerceIn(.3, 3.0)
        return Grid(quad, toBox, us, vsPos, aspect)
    }

    // ── 4. Ejes a partir del OCR ─────────────────────────────────────────────
    private val HZ = listOf(125, 250, 500, 750, 1000, 1500, 2000, 3000, 4000, 6000, 8000, 12000)

    /** Lecturas alternativas por confusiones típicas del OCR en dígitos no iniciales (8/6/9/3 ↔ 0). */
    internal fun variants(digits: String): List<String> {
        val pos = digits.indices.filter { it > 0 && digits[it] in "8693" }
        if (pos.isEmpty() || pos.size > 4) return listOf(digits)
        val out = ArrayList<String>()
        for (mask in 0 until (1 shl pos.size)) {
            val c = digits.toCharArray()
            for ((k, p) in pos.withIndex()) if (mask and (1 shl k) != 0) c[p] = '0'
            out.add(String(c))
        }
        return out
    }

    internal fun hzCandidates(raw: String): List<Int> {
        parseHz(raw)?.let { return listOf(it) }
        val t = raw.trim().lowercase().replace("hz", "").replace(" ", "")
        val k = t.endsWith("k")
        val body = fixDigits(t.removeSuffix("k")) ?: return emptyList()
        if (body.any { !it.isDigit() }) return emptyList()
        return variants(body).mapNotNull { parseHz(if (k) it + "k" else it) }.distinct()
    }

    internal fun dbCandidates(raw: String): List<Int> {
        parseDb(raw)?.let { return listOf(it) }
        val t = raw.trim().replace('−', '-').replace('–', '-').replace('—', '-').replace(" ", "")
        val neg = t.startsWith("-")
        val body = fixDigits(t.removePrefix("-")) ?: return emptyList()
        if (body.any { !it.isDigit() }) return emptyList()
        return variants(body).mapNotNull { parseDb((if (neg) "-" else "") + it) }.filter { it % 10 == 0 }.distinct()
    }

    internal fun parseHz(raw: String): Int? {
        var t = raw.trim().lowercase().replace("hz", "").replace(" ", "").trimEnd('.', ',', ':')
        if (t.isEmpty()) return null
        val k = t.endsWith("k") || t.endsWith("khz")
        t = t.removeSuffix("khz").removeSuffix("k")
        t = fixDigits(t) ?: return null
        val v = if (k) t.replace(",", ".").toDoubleOrNull()?.times(1000)?.roundToInt() else t.replace(".", "").replace(",", "").toIntOrNull()
        return v?.takeIf { it in HZ }
    }

    internal fun parseDb(raw: String): Int? {
        var t = raw.trim().replace('−', '-').replace('–', '-').replace('—', '-').replace(" ", "")
        val neg = t.startsWith("-")
        t = fixDigits(t.removePrefix("-")) ?: return null
        val v = t.toIntOrNull() ?: return null
        val db = if (neg) -v else v
        return db.takeIf { it in -20..140 && it % 5 == 0 }
    }

    /** Confusiones típicas del OCR en números (O→0, l→1…). Rechaza palabras. */
    private fun fixDigits(t: String): String? {
        if (t.isEmpty() || t.length > 6) return null
        val digits = t.count { it.isDigit() }
        if ((digits == 0 && t.length > 1) || digits < t.length - 1) return null
        return t.map { when (it) { 'o', 'O' -> '0'; 'l', 'I', '|', 'i' -> '1'; 's', 'S' -> '5'; 'B' -> '8'; else -> it } }.joinToString("")
            .takeIf { s -> s.all { it.isDigit() || it == '.' || it == ',' } }
    }

    data class Fit(val a: Double, val b: Double, val inliers: Int, val rms: Double)

    /** y = a + b·x robusto (RANSAC sobre pares) con límites de pendiente. */
    internal fun ransac(pts: List<Pair<Double, Double>>, bMin: Double, bMax: Double, tol: Double): Fit? {
        if (pts.size < 2) return null
        var best: Fit? = null
        for (i in pts.indices) for (j in i + 1 until pts.size) {
            val (x1, y1) = pts[i]; val (x2, y2) = pts[j]
            if (abs(x2 - x1) < 1e-9) continue
            val b = (y2 - y1) / (x2 - x1)
            if (b < bMin || b > bMax) continue
            val a = y1 - b * x1
            val inl = pts.filter { abs(a + b * it.first - it.second) < tol }
            // Un valor del eje no puede aparecer en dos posiciones distintas.
            val distinct = inl.map { it.first }.distinct().size
            if (distinct < 2) continue
            val f = lsq(inl) ?: continue
            if (f.b < bMin || f.b > bMax) continue
            val cand = Fit(f.a, f.b, distinct, f.rms)
            if (best == null || cand.inliers > best.inliers || (cand.inliers == best.inliers && cand.rms < best.rms)) best = cand
        }
        return best
    }

    private fun lsq(p: List<Pair<Double, Double>>): Fit? {
        if (p.size < 2) return null
        val mx = p.sumOf { it.first } / p.size; val my = p.sumOf { it.second } / p.size
        val vx = p.sumOf { (it.first - mx).pow(2) }
        if (vx < 1e-12) return null
        val b = p.sumOf { (it.first - mx) * (it.second - my) } / vx
        val a = my - b * mx
        return Fit(a, b, p.size, sqrt(p.sumOf { (a + b * it.first - it.second).pow(2) } / p.size))
    }

    /** Ajusta al centro de la línea de cuadrícula más cercana para ganar precisión. */
    private fun snapFit(pos: List<Double>, values: List<Double>, fit: Fit, lines: List<Double>, tol: Double): Fit {
        val pairs = values.mapNotNull { x ->
            val pred = fit.a + fit.b * x
            lines.minByOrNull { abs(it - pred) }?.takeIf { abs(it - pred) < tol }?.let { x to it }
        }
        if (pairs.size < 3) return fit
        val f = lsq(pairs) ?: return fit
        return if (abs(f.b - fit.b) / fit.b < .08) f else fit
    }

    /** Ajustes de ambos ejes en coordenadas del recuadro (cualquiera puede faltar). */
    internal fun axisFits(grid: Grid, labels: List<AxisLabel>): Pair<Fit?, Fit?> =
        axisFitsBox(grid, labels.map { l -> val p = grid.imageToBox.map(l.x, l.y); Triple(l.text, p[0], p[1]) })

    /** [mapped]: texto con su centro ya expresado en coordenadas del recuadro (u, v). */
    internal fun axisFitsBox(grid: Grid, mapped: List<Triple<String, Double, Double>>): Pair<Fit?, Fit?> {
        val hz = mapped.flatMap { (t, u, v) ->
            // Márgenes amplios: el recuadro detectado puede ser solo parte del gráfico.
            if ((v < -.003 || v > 1.003) && v in -.6..1.6 && u in -.35..1.35) hzCandidates(t).map { log2(it.toDouble()) to u } else emptyList()
        }
        val db = mapped.flatMap { (t, u, v) ->
            if ((u < -.003 || u > 1.003) && u in -.3..1.3 && v in -.35..1.35) dbCandidates(t).map { it.toDouble() to v } else emptyList()
        }
        // Con 3+ números basta; con 2 se exige que la cuadrícula confirme la escala.
        fun gridAgrees(f: Fit, values: List<Double>, lines: List<Double>, tol: Double, need: Int) =
            values.map { f.a + f.b * it }.filter { it in -.01..1.01 }.count { p -> lines.any { abs(it - p) < tol } } >= need
        val octaves = listOf(125, 250, 500, 1000, 2000, 4000, 8000).map { log2(it.toDouble()) }
        val tens = (-10..120 step 10).map { it.toDouble() }
        val fx = (ransac(hz, .11, .26, .03)?.takeIf { it.inliers >= 3 || (it.inliers == 2 && gridAgrees(it, octaves, grid.uLines, .015, 5)) }
            ?: latticeFit(hz, grid.uLines, listOf(5, 6, 7), 1.0))
            ?.let { snapFit(grid.uLines, HZ.map { log2(it.toDouble()) }, it, grid.uLines, .02) }
        val fy = (ransac(db, 1.0 / 150, 1.0 / 45, .025)?.takeIf { it.inliers >= 3 || (it.inliers == 2 && gridAgrees(it, tens, grid.vLines, .012, 7)) }
            ?: latticeFit(db, grid.vLines, (10..14).toList(), 10.0) ?: latticeFit(db, grid.vLines, (20..28).toList(), 5.0))
            ?.let { snapFit(grid.vLines, tens, it, grid.vLines, .015) }
        return fx to fy
    }

    /**
     * Pocas etiquetas legibles: si la cuadrícula es una red uniforme de N intervalos
     * (una octava o 10/5 dB por intervalo), basta un número que caiga sobre una de sus líneas.
     */
    private fun latticeFit(labels: List<Pair<Double, Double>>, lines: List<Double>, ns: List<Int>, unit: Double): Fit? {
        if (labels.isEmpty()) return null
        val n = ns.sortedDescending().firstOrNull { n ->
            val hit = (0..n).count { k -> lines.any { abs(it - k.toDouble() / n) < .012 } }
            // Además no debe haber líneas fuera de la red (salvo pocas espurias).
            val off = lines.count { l -> (0..n).none { k -> abs(l - k.toDouble() / n) < .02 } }
            hit >= n + 1 - (n + 1) / 10 && off <= max(1, n / 4)
        } ?: return null
        val b = 1.0 / n / unit
        // Cada etiqueta, situada en una línea de la red, propone un desplazamiento; se elige el más votado.
        val votes = labels.mapNotNull { (x, pos) ->
            val k = (pos * n).roundToInt()
            if (abs(pos - k.toDouble() / n) > .03 || k !in 0..n) null else k.toDouble() / n - b * x
        }
        val a = votes.groupBy { (it * 1000).roundToInt() }.maxByOrNull { it.value.size }?.value?.first() ?: return null
        return Fit(a, b, 1, 0.0)
    }

    /** Dos gráficos con la misma cuadrícula (p. ej. un oído en cada uno) comparten escala. */
    private fun sameLayout(a: List<Double>, b: List<Double>): Boolean =
        a.size >= 4 && abs(a.size - b.size) <= 1 && a.count { x -> b.any { abs(it - x) < .012 } } >= min(a.size, b.size) - 1

    internal fun axes(grid: Grid, labels: List<AxisLabel>, imgW: Int, imgH: Int): AudiogramProjection? {
        val (fx, fy) = axisFits(grid, labels)
        if (fx == null || fy == null) return null
        return AudiogramProjection(normalized(grid.imageToBox.inverse(), imgW, imgH), fx.a, fx.b, fy.a, fy.b)
    }

    private fun normalized(boxToImage: Homography, w: Int, h: Int): DoubleArray {
        val s = doubleArrayOf(1.0 / (w - 1), 0.0, 0.0, 0.0, 1.0 / (h - 1), 0.0, 0.0, 0.0, 1.0)
        val m = boxToImage.m
        return DoubleArray(9) { i -> val r = i / 3; val c = i % 3; (0..2).sumOf { s[r * 3 + it] * m[it * 3 + c] } }
    }

    // ── 5. Lectura de la curva ───────────────────────────────────────────────
    internal fun isEarColour(p: Int, ear: String, wb: DoubleArray = doubleArrayOf(1.0, 1.0, 1.0)): Boolean {
        val r = min(255, (((p shr 16) and 255) * wb[0]).toInt()); val g = min(255, (((p shr 8) and 255) * wb[1]).toInt()); val b = min(255, ((p and 255) * wb[2]).toInt())
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val ch = mx - mn
        if (mx < 45 || ch < 24 || ch < mx * .17) return false
        val hue = when (mx) {
            r -> (60.0 * (g - b) / ch + 360) % 360
            g -> 60.0 * (b - r) / ch + 120
            else -> 60.0 * (r - g) / ch + 240
        }
        return if (ear == "LEFT") hue in 185.0..270.0 else (hue <= 20 || hue >= 330)
    }

    /** Imagen rectificada del recuadro: ancho fijo, alto según la proporción real. */
    internal fun rectify(img: Img, boxToImagePx: Homography, wr: Int, hr: Int): IntArray {
        val out = IntArray(wr * hr)
        for (y in 0 until hr) for (x in 0 until wr) {
            val p = boxToImagePx.map(x.toDouble() / (wr - 1), y.toDouble() / (hr - 1))
            val px = p[0]; val py = p[1]
            if (px < 0 || py < 0 || px > img.w - 1.001 || py > img.h - 1.001) { out[y * wr + x] = -1; continue }
            val x0 = px.toInt(); val y0 = py.toInt(); val fx = px - x0; val fy = py - y0
            val i = y0 * img.w + x0
            fun ch(sh: Int): Int {
                val a = (img.px[i] shr sh) and 255; val b = (img.px[i + 1] shr sh) and 255
                val c = (img.px[i + img.w] shr sh) and 255; val d = (img.px[i + img.w + 1] shr sh) and 255
                return ((a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy).roundToInt()
            }
            out[y * wr + x] = (0xff shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        return out
    }


    data class CurveRead(val values: Map<Int, Int>, val doubtful: Set<Int>, val mass: Int)

    internal fun readCurve(img: Img, proj: AudiogramProjection, ear: String, gridU: List<Double>, gridV: List<Double>, aspect: Double): CurveRead {
        // Zona leída: todo el rango de los ejes (no solo el recuadro detectado, que puede ser parcial).
        val u0 = (proj.u(250) - .05).coerceIn(-.6, 1.0); val u1 = (proj.u(8000) + .05).coerceIn(0.0, 1.6)
        val v0 = (proj.v(-10) - .03).coerceIn(-.6, 1.0); val v1 = (proj.v(120) + .03).coerceIn(0.0, 1.6)
        val wr = 1000; val hr = (wr * aspect * (v1 - v0) / (u1 - u0)).roundToInt().coerceIn(300, 3000)
        fun uToX(u: Double) = ((u - u0) / (u1 - u0) * (wr - 1)).roundToInt()
        fun vToY(v: Double) = ((v - v0) / (v1 - v0) * (hr - 1)).roundToInt()
        val bx = Homography(proj.boxToImage).m
        // Volver de coordenadas normalizadas a píxeles de la imagen de trabajo, componiendo la zona leída.
        val toPx = DoubleArray(9) { i -> val r = i / 3; when (r) { 0 -> bx[i] * (img.w - 1); 1 -> bx[i] * (img.h - 1); else -> bx[i] } }
        val t = doubleArrayOf(u1 - u0, 0.0, u0, 0.0, v1 - v0, v0, 0.0, 0.0, 1.0)
        val rect = rectify(img, Homography(DoubleArray(9) { i -> val r = i / 3; val c = i % 3; (0..2).sumOf { toPx[r * 3 + it] * t[it * 3 + c] } }), wr, hr)
        // Balance de blancos con el color del papel (luz cálida o verdosa en fotos).
        val lh = IntArray(766); var nIn = 0
        for (p in rect) if (p != -1) { lh[((p shr 16) and 255) + ((p shr 8) and 255) + (p and 255)]++; nIn++ }
        var cum = 0; var lo = 0; var hi = 765
        for (k in 0..765) { cum += lh[k]; if (cum < nIn * .6) lo = k + 1; if (cum < nIn * .95) hi = k + 1 }
        val pm = DoubleArray(3); var pn = 0
        for (p in rect) if (p != -1) { val l = ((p shr 16) and 255) + ((p shr 8) and 255) + (p and 255)
            if (l in lo..hi) { pm[0] += (p shr 16) and 255; pm[1] += (p shr 8) and 255; pm[2] += p and 255; pn++ } }
        for (c in 0..2) pm[c] = if (pn > 0) pm[c] / pn else 255.0
        val avg = pm.average()
        val wb = DoubleArray(3) { (avg / max(1.0, pm[it])).coerceIn(.7, 1.4) }
        val mask = BooleanArray(wr * hr) { isEarColour(rect[it], ear, wb) }
        // Quitar cuadrícula de color: tramos largos sobre líneas detectadas o muy largos.
        val nearV = BooleanArray(wr); val nearH = BooleanArray(hr)
        for (u in gridU) for (dx in -3..3) { val x = uToX(u) + dx; if (x in 0 until wr) nearV[x] = true }
        for (v in gridV) for (dy in -3..3) { val y = vToY(v) + dy; if (y in 0 until hr) nearH[y] = true }
        // Líneas de la cuadrícula del mismo color que la curva (cuadrícula azul, marco rojo…):
        // cada línea detectada que esté «pintada» en la máscara se borra a lo largo de su posición.
        // Una curva plana sobre una línea no la pinta entera, así que no se pierde.
        val kill = BooleanArray(wr * hr)
        var gridIsColoured = false
        for (v in gridV) { val yg = vToY(v); if (yg !in 0 until hr) continue
            val hit = (0 until wr step 3).count { x -> (yg - 2..yg + 2).any { y -> y in 0 until hr && mask[y * wr + x] } }
            if (hit > wr / 3 * .5) { gridIsColoured = true; for (y in yg - 3..yg + 3) if (y in 0 until hr) for (x in 0 until wr) kill[y * wr + x] = true } }
        for (u in gridU) { val xg = uToX(u); if (xg !in 0 until wr) continue
            val hit = (0 until hr step 3).count { y -> (xg - 2..xg + 2).any { x -> x in 0 until wr && mask[y * wr + x] } }
            if (hit > hr / 3 * .5) { gridIsColoured = true; for (x in xg - 3..xg + 3) if (x in 0 until wr) for (y in 0 until hr) kill[y * wr + x] = true } }
        if (gridIsColoured) {
            // Cuadrícula clara del mismo tono: tramos largos sobre cualquier línea detectada.
            for (y in 0 until hr) { var x = 0; while (x < wr) { if (!mask[y * wr + x]) { x++; continue }; var e = x; while (e < wr && mask[y * wr + e]) e++
                if (nearH[y] && e - x > wr * .2) for (k in x until e) kill[y * wr + k] = true; x = e } }
            for (x in 0 until wr) { var y = 0; while (y < hr) { if (!mask[y * wr + x]) { y++; continue }; var e = y; while (e < hr && mask[e * wr + x]) e++
                if (nearV[x] && e - y > hr * .2) for (k in y until e) kill[k * wr + x] = true; y = e } }
        }
        for (i in mask.indices) if (kill[i]) mask[i] = false
        val mass = mask.count { it }
        val half = max(8, (wr * .016).roundToInt())
        val values = linkedMapOf<Int, Int>(); val doubtful = linkedSetOf<Int>()
        for (hz in frequencies) {
            val xc = uToX(proj.u(hz))
            if (xc < -half || xc > wr - 1 + half) continue
            val xs = max(0, xc - half)..min(wr - 1, xc + half)
            val prof = IntArray(hr) { y -> xs.count { x -> mask[y * wr + x] } }
            // Bloques verticales (un símbolo O aporta sus dos lados, por eso se toleran huecos).
            val blobs = ArrayList<IntArray>()
            var start = -1; var last = -1
            for (y in 0 until hr) if (prof[y] > 0) {
                if (start < 0 || y - last > half * 1.6) { if (start >= 0) blobs.add(intArrayOf(start, last)); start = y }
                last = y
            }
            if (start >= 0) blobs.add(intArrayOf(start, last))
            data class Cand(val top: Int, val bottom: Int, val score: Double)
            val cands = blobs.mapNotNull { (t, b) ->
                val m = (t..b).sumOf { prof[it] }
                if (m < 4) return@mapNotNull null
                if (b - t > hr * .22) return@mapNotNull null // trazo vertical largo: no es un punto
                // Continuidad con la línea que une los puntos (a los lados de la ventana).
                var side = 0
                for (y in max(0, t - half)..min(hr - 1, b + half)) for (x in (xc - 3 * half..xc - half - 1) + (xc + half + 1..xc + 3 * half))
                    if (x in 0 until wr && mask[y * wr + x]) side++
                Cand(t, b, m + .6 * min(side, 3 * m))
            }.sortedByDescending { it.score }
            if (cands.isEmpty()) continue
            val best = cands[0]
            if (cands.size > 1 && cands[1].score > best.score * .6) { doubtful.add(hz); continue }
            val yc = (best.top + best.bottom) / 2.0
            val raw = proj.dbAt(v0 + yc / (hr - 1) * (v1 - v0))
            val db = (raw / 5).roundToInt() * 5
            if (db !in -10..120) continue
            if (abs(raw - db) > 2.0 || best.bottom - best.top > half * 4.5) doubtful.add(hz)
            values[hz] = db
        }
        return CurveRead(values, doubtful, mass)
    }

    /** OCR inyectable (ML Kit en Android; otro motor en las pruebas de JVM). Se llama fuera del hilo principal. */
    fun interface TextReader { fun read(px: IntArray, w: Int, h: Int): List<AxisLabel> }

    // Zona que se le entrega al OCR: el recuadro y sus márgenes con los números de los ejes.
    private const val CU0 = -.24; private const val CU1 = 1.14; private const val CV0 = -.2; private const val CV1 = 1.2

    /** Recorte enderezado y ampliado alrededor del gráfico: el OCR lee mejor texto derecho y grande. */
    internal fun axisCrop(img: Img, grid: Grid): Img {
        val cw = 1600
        val ch = (cw * grid.aspect * (CV1 - CV0) / (CU1 - CU0)).roundToInt().coerceIn(400, 2600)
        val fromBox = grid.imageToBox.inverse()
        val m = fromBox.m
        // Caja → recorte: u = CU0 + x/(cw-1)·(CU1-CU0), v análogo; se compone con la homografía.
        val su = (CU1 - CU0) / (cw - 1); val sv = (CV1 - CV0) / (ch - 1)
        val t = doubleArrayOf(su, 0.0, CU0, 0.0, sv, CV0, 0.0, 0.0, 1.0)
        val comp = DoubleArray(9) { i -> val r = i / 3; val c = i % 3; (0..2).sumOf { m[r * 3 + it] * t[it * 3 + c] } }
        val unit = Homography(comp)
        val px = IntArray(cw * ch)
        for (y in 0 until ch) for (x in 0 until cw) {
            val p = unit.map(x.toDouble(), y.toDouble())
            val xi = p[0].roundToInt(); val yi = p[1].roundToInt()
            px[y * cw + x] = if (xi in 0 until img.w && yi in 0 until img.h) img.px[yi * img.w + xi] else -1
        }
        return Img(cw, ch, px)
    }

    private fun cropToBox(l: AxisLabel, crop: Img) =
        Triple(l.text, CU0 + l.x / (crop.w - 1) * (CU1 - CU0), CV0 + l.y / (crop.h - 1) * (CV1 - CV0))

    // ── API ──────────────────────────────────────────────────────────────────
    /**
     * Lectura automática. [labels] son los textos del OCR en coordenadas de [px].
     * Lanza [AudiogramReadException] con un mensaje para el usuario si la imagen no sirve.
     */
    fun analyze(px: IntArray, w: Int, h: Int, labels: List<AxisLabel>, ear: String, reader: TextReader? = null): VisionResult {
        require(ear in listOf("LEFT", "RIGHT")) { "Selecciona el oído." }
        if (min(w, h) < 250 || w.toLong() * h < 200_000) throw AudiogramReadException(AudiogramIssue.SMALL, MSG_SMALL)
        val img = downscale(px, w, h)
        val sx = (img.w - 1).toDouble() / (w - 1); val sy = (img.h - 1).toDouble() / (h - 1)
        val q = quality(img)
        if (q.brightness < 50) throw AudiogramReadException(AudiogramIssue.DARK, MSG_DARK)
        if (q.sharpness < SHARPNESS_MIN) throw AudiogramReadException(AudiogramIssue.BLURRY, MSG_BLURRY)
        val gs = grids(img)
        if (gs.isEmpty()) {
            // Sin cuadrícula y con poca nitidez: lo más probable es una foto movida o desenfocada.
            if (q.sharpness < SHARPNESS_SOFT) throw AudiogramReadException(AudiogramIssue.BLURRY, MSG_BLURRY)
            throw AudiogramReadException(AudiogramIssue.NO_GRID, MSG_NO_GRID)
        }
        val scaled = labels.map { AxisLabel(it.text, it.x * sx, it.y * sy) }
        var sawAxes = false
        var best: Pair<CurveRead, AudiogramProjection>? = null
        val cand = gs.take(3)
        val fits = cand.map { g ->
            val first = axisFits(g, scaled)
            if (first.first != null && first.second != null || reader == null) first
            else {
                // Segunda lectura sobre el gráfico enderezado y ampliado.
                val crop = axisCrop(img, g)
                val fromCrop = runCatching { reader.read(crop.px, crop.w, crop.h) }.getOrDefault(emptyList()).map { cropToBox(it, crop) }
                val mapped = scaled.map { l -> val p = g.imageToBox.map(l.x, l.y); Triple(l.text, p[0], p[1]) }
                val second = axisFitsBox(g, fromCrop + mapped)
                (first.first ?: second.first) to (first.second ?: second.second)
            }
        }
        for ((i, g) in cand.withIndex()) {
            val fx = fits[i].first ?: cand.indices.firstOrNull { j -> j != i && fits[j].first != null && sameLayout(g.uLines, cand[j].uLines) }?.let { fits[it].first }
            val fy = fits[i].second ?: cand.indices.firstOrNull { j -> j != i && fits[j].second != null && sameLayout(g.vLines, cand[j].vLines) }?.let { fits[it].second }
            if (fx == null || fy == null) continue
            val proj = AudiogramProjection(normalized(g.imageToBox.inverse(), img.w, img.h), fx.a, fx.b, fy.a, fy.b)
            sawAxes = true
            val read = readCurve(img, proj, ear, g.uLines, g.vLines, g.aspect)
            if (best == null || read.values.size * 1_000_000 + read.mass > best.first.values.size * 1_000_000 + best.first.mass) best = read to proj
        }
        if (!sawAxes) throw AudiogramReadException(AudiogramIssue.NO_AXES, MSG_NO_AXES)
        val (read, proj) = best!!
        if (read.values.size < 3) throw AudiogramReadException(AudiogramIssue.NO_CURVE, msgNoCurve(ear))
        return VisionResult(read.values, read.doubtful, proj, true)
    }

    /** Lectura con ejes marcados por la persona (sin OCR). Se supone el gráfico de frente. */
    fun analyzeCalibrated(px: IntArray, w: Int, h: Int, ear: String, c: AudiogramCalibration): VisionResult {
        c.validate()
        val img = downscale(px, w, h)
        val toBox = Homography.fromQuad(
            listOf(doubleArrayOf(c.left * (img.w - 1.0), c.top * (img.h - 1.0)), doubleArrayOf(c.right * (img.w - 1.0), c.top * (img.h - 1.0)),
                doubleArrayOf(c.right * (img.w - 1.0), c.bottom * (img.h - 1.0)), doubleArrayOf(c.left * (img.w - 1.0), c.bottom * (img.h - 1.0))),
            listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(1.0, 0.0), doubleArrayOf(1.0, 1.0), doubleArrayOf(0.0, 1.0)))
        val b = 1.0 / log2(c.lastHz.toDouble() / c.firstHz); val a = -b * log2(c.firstHz.toDouble())
        val d = 1.0 / (c.bottomDb - c.topDb); val cc = -d * c.topDb
        val proj = AudiogramProjection(normalized(toBox.inverse(), img.w, img.h), a, b, cc, d)
        // Comprobación mínima de cuadrícula dentro del recuadro marcado.
        val ev = lineEvidence(img, true); val evV = lineEvidence(img, false)
        val x0 = (c.left * (img.w - 1)).roundToInt(); val x1 = (c.right * (img.w - 1)).roundToInt()
        val y0 = (c.top * (img.h - 1)).roundToInt(); val y1 = (c.bottom * (img.h - 1)).roundToInt()
        val rows = (y0..y1).count { y -> (x0..x1).count { x -> ev[y * img.w + x] } > (x1 - x0) * .4 }
        val cols = (x0..x1).count { x -> (y0..y1).count { y -> evV[y * img.w + x] } > (y1 - y0) * .4 }
        if (rows < 3 || cols < 3) throw AudiogramReadException(AudiogramIssue.NO_GRID, "No se distingue la cuadrícula dentro de las esquinas marcadas. Revisa las esquinas o usa una imagen más clara.")
        val aspect = ((y1 - y0).toDouble() / max(1, x1 - x0)).coerceIn(.3, 3.0)
        val read = readCurve(img, proj, ear, emptyList(), emptyList(), aspect)
        if (read.values.size < 3) throw AudiogramReadException(AudiogramIssue.NO_CURVE, msgNoCurve(ear))
        return VisionResult(read.values, read.doubtful, proj, false)
    }

    /** Umbral de nitidez calibrado con el banco de pruebas (ver hu14/VALIDACION). */
    const val SHARPNESS_MIN = 0.42
    /** Por debajo de este valor, si además no se encuentra la cuadrícula, se informa «borrosa». */
    const val SHARPNESS_SOFT = 0.52
}
