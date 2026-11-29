package com.tinnomore.sprint3

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * HU-14 · Pruebas del lector de audiogramas (Kotlin puro, sin Android).
 * Las imágenes se dibujan aquí: un gráfico «plano» descrito como función de color y, para simular
 * una foto, se proyecta con una homografía (inclinación + perspectiva) antes de muestrearlo.
 */
private val freqs = listOf(250, 500, 1000, 2000, 4000, 8000)

class AudiogramVisionTest {

    /** Gráfico plano de 1400×1000: recuadro, cuadrícula, números de los ejes y una o dos curvas. */
    private class Chart(
        val left: List<Int>? = listOf(10, 15, 20, 30, 60, 40),
        val right: List<Int>? = null,
        val leftSymbol: String = "X", val rightSymbol: String = "O",
        val grid: Int = 0xffb4b4b4.toInt(), val connect: Boolean = true,
        val boxes: List<IntArray> = listOf(intArrayOf(200, 150, 1300, 900)),
        val rightBox: Int = 0, val leftBox: Int = 0,
        val topDb: Int = -10, val bottomDb: Int = 120,
    ) {
        val w = 1400; val h = 1000
        fun x(b: IntArray, hz: Double) = b[0] + (b[2] - b[0]) * (log2(hz / 125.0) / log2(8000 / 125.0))
        fun y(b: IntArray, db: Double) = b[1] + (b[3] - b[1]) * (db - topDb) / (bottomDb - topDb)

        /** Etiquetas como las daría un OCR perfecto, en coordenadas del gráfico plano. */
        fun labels(hzText: (Int) -> String = { if (it >= 1000) "${it / 1000}k" else "$it" }, dbText: (Int) -> String = { "$it" }): List<AxisLabel> =
            boxes.flatMap { b ->
                listOf(125, 250, 500, 1000, 2000, 4000, 8000).map { AxisLabel(hzText(it), x(b, it.toDouble()), b[1] - 25.0) } +
                    (topDb..bottomDb step 10).map { AxisLabel(dbText(it), b[0] - 35.0, y(b, it.toDouble())) }
            }

        fun colour(px: Double, py: Double): Int {
            for ((bi, b) in boxes.withIndex()) {
                if (px < b[0] - 60 || px > b[2] + 60 || py < b[1] - 60 || py > b[3] + 60) continue
                for ((curve, isLeft) in listOf(left to true, right to false)) {
                    if (curve == null || (isLeft && bi != leftBox) || (!isLeft && bi != rightBox)) continue
                    val col = if (isLeft) 0xff1e3cc8.toInt() else 0xffd21e1e.toInt()
                    val sym = if (isLeft) leftSymbol else rightSymbol
                    val pts = freqs.zip(curve).map { (f, db) -> x(b, f.toDouble()) to y(b, db.toDouble()) }
                    for ((cx, cy) in pts) {
                        val dx = px - cx; val dy = py - cy; val s = 11.0
                        val hit = when (sym) {
                            "X" -> abs(dx) <= s && abs(dy) <= s && (abs(dx - dy) < 2.2 || abs(dx + dy) < 2.2)
                            "O" -> abs(hypot(dx, dy) - s) < 1.6
                            else -> hypot(dx, dy) < 6
                        }
                        if (hit) return col
                    }
                    if (connect) for ((p, q) in pts.zipWithNext()) {
                        val t = ((px - p.first) * (q.first - p.first) + (py - p.second) * (q.second - p.second)) / ((q.first - p.first).pow(2) + (q.second - p.second).pow(2))
                        if (t in 0.0..1.0 && hypot(px - (p.first + t * (q.first - p.first)), py - (p.second + t * (q.second - p.second))) < 1.3 &&
                            hypot(px - p.first, py - p.second) > 12 && hypot(px - q.first, py - q.second) > 12) return col
                    }
                }
                val inside = px >= b[0] - 1 && px <= b[2] + 1 && py >= b[1] - 1 && py <= b[3] + 1
                if (inside) {
                    if (abs(px - b[0]) < 1.5 || abs(px - b[2]) < 1.5 || abs(py - b[1]) < 1.5 || abs(py - b[3]) < 1.5) return 0xff282828.toInt()
                    for (f in listOf(250, 500, 1000, 2000, 4000)) if (abs(px - x(b, f.toDouble())) < .8) return grid
                    for (db in topDb + 10 until bottomDb step 10) if (abs(py - y(b, db.toDouble())) < .8) return grid
                }
            }
            return -1
        }
    }

    /** Muestrea el gráfico a través de una homografía «foto → plano» (sobremuestreo 2×2). */
    private fun render(c: Chart, photoToFlat: Homography? = null, w: Int = c.w, h: Int = c.h, bg: Int = -1): IntArray = IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        var r = 0; var g = 0; var b = 0
        for (sy in 0..1) for (sx in 0..1) {
            val q = photoToFlat?.map(x + .25 + .5 * sx, y + .25 + .5 * sy) ?: doubleArrayOf(x + .25 + .5 * sx, y + .25 + .5 * sy)
            val col = if (q[0] < 0 || q[1] < 0 || q[0] >= c.w || q[1] >= c.h) bg else c.colour(q[0], q[1])
            r += (col shr 16) and 255; g += (col shr 8) and 255; b += col and 255
        }
        (0xff shl 24) or ((r / 4) shl 16) or ((g / 4) shl 8) or (b / 4)
    }

    private fun assertValues(expected: List<Int>, got: Map<Int, Int>) {
        assertEquals("Frecuencias leídas: $got", 6, got.size)
        freqs.zip(expected).forEach { (f, e) -> assertEquals("$f Hz", e, got[f]) }
    }

    @Test fun readsFlatChartAutomatically() {
        val c = Chart()
        val r = AudiogramVision.analyze(render(c), c.w, c.h, c.labels(), "LEFT")
        assertValues(c.left!!, r.values)
    }

    @Test fun readsHollowCirclesWithoutConnectingLines() {
        // Antes un «O» se veía como dos marcas (arriba y abajo) y se descartaba.
        val c = Chart(left = null, right = listOf(40, 45, 60, 70, 80, 90), connect = false)
        val r = AudiogramVision.analyze(render(c), c.w, c.h, c.labels(), "RIGHT")
        assertValues(c.right!!, r.values)
    }

    @Test fun readsTiltedPhotoWithPerspective() {
        val c = Chart(left = listOf(20, 25, 30, 50, 60, 40), right = listOf(40, 45, 60, 70, 80, 90))
        // Esquinas del gráfico plano → posición en la «foto» (giro ~5° y fuga).
        val flatToPhoto = Homography.fromQuad(
            listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(1400.0, 0.0), doubleArrayOf(1400.0, 1000.0), doubleArrayOf(0.0, 1000.0)),
            listOf(doubleArrayOf(150.0, 190.0), doubleArrayOf(1320.0, 90.0), doubleArrayOf(1390.0, 1010.0), doubleArrayOf(90.0, 1060.0)))
        val w = 1500; val h = 1150
        val px = render(c, flatToPhoto.inverse(), w, h, bg = 0xff505a64.toInt())
        val labels = c.labels().map { l -> val p = flatToPhoto.map(l.x, l.y); AxisLabel(l.text, p[0], p[1]) }
        assertValues(c.left!!, AudiogramVision.analyze(px, w, h, labels, "LEFT").values)
        val right = AudiogramVision.analyze(px, w, h, labels, "RIGHT")
        assertValues(c.right!!, right.values)
        // La proyección devuelve los puntos sobre la foto (para dibujarlos en la revisión).
        val (u, v) = right.projection.toImage(1000, 60)
        val exp = flatToPhoto.map(c.x(c.boxes[0], 1000.0), c.y(c.boxes[0], 60.0))
        assertEquals(exp[0] / (w - 1), u.toDouble(), .006); assertEquals(exp[1] / (h - 1), v.toDouble(), .006)
    }

    @Test fun blueGridDoesNotHideBlueCurveAndFlatCurveOnGridLineIsKept() {
        val c = Chart(left = listOf(20, 20, 20, 20, 20, 20), grid = 0xffa0c4ec.toInt())
        assertValues(c.left!!, AudiogramVision.analyze(render(c), c.w, c.h, c.labels(), "LEFT").values)
    }

    @Test fun toleratesTypicalOcrConfusionsAndMissingLabels() {
        val c = Chart()
        val noisy = c.labels(hzText = { mapOf(250 to "258", 1000 to "IK", 4000 to "4K")[it] ?: "$it" }, dbText = { if (it == 10) "16" else if (it == 40) "4O" else "$it" })
            .filterIndexed { i, _ -> i % 3 != 1 } // un tercio de los números sin leer
        assertValues(c.left!!, AudiogramVision.analyze(render(c), c.w, c.h, noisy, "LEFT").values)
    }

    @Test fun picksTheChartOfTheChosenEarWhenThereAreTwo() {
        val boxes = listOf(intArrayOf(120, 150, 640, 900), intArrayOf(820, 150, 1340, 900))
        val c = Chart(left = listOf(10, 10, 15, 20, 25, 30), right = listOf(50, 55, 60, 60, 65, 70), boxes = boxes, rightBox = 0, leftBox = 1)
        val px = render(c)
        assertValues(c.left!!, AudiogramVision.analyze(px, c.w, c.h, c.labels(), "LEFT").values)
        assertValues(c.right!!, AudiogramVision.analyze(px, c.w, c.h, c.labels(), "RIGHT").values)
    }

    @Test fun secondOcrPassOnStraightenedChartIsUsedWhenFirstPassFails() {
        val c = Chart()
        var calls = 0
        // Lector que «solo entiende» el recorte enderezado: devuelve las etiquetas en sus coordenadas.
        val reader = AudiogramVision.TextReader { _, w, h ->
            calls++
            val toCrop = { u: Double, v: Double -> AxisLabel("", (u + .24) / 1.38 * (w - 1), (v + .2) / 1.4 * (h - 1)) }
            val b = c.boxes[0]
            c.labels().map { l -> val p = toCrop((l.x - b[0]) / (b[2] - b[0]), (l.y - b[1]) / (b[3] - b[1])); p.copy(text = l.text) }
        }
        val r = AudiogramVision.analyze(render(c), c.w, c.h, emptyList(), "LEFT", reader)
        assertTrue(calls >= 1); assertValues(c.left!!, r.values)
    }

    @Test fun rejectsBlankBlurredAndUnrelatedImagesWithSpecificMessages() {
        fun issue(block: () -> Unit) = try { block(); null } catch (e: AudiogramReadException) { e.issue }
        val c = Chart()
        assertEquals(AudiogramIssue.NO_GRID, issue { AudiogramVision.analyze(IntArray(1400 * 1000) { 0xffececec.toInt() }, 1400, 1000, emptyList(), "LEFT") })
        assertEquals(AudiogramIssue.SMALL, issue { AudiogramVision.analyze(IntArray(200 * 150) { -1 }, 200, 150, emptyList(), "LEFT") })
        // Foto desenfocada: tres pasadas de promedio en cajas de 9 px (≈ desenfoque gaussiano σ 4,5 px).
        val sharp = render(c); val blurred = boxBlur(boxBlur(boxBlur(sharp, c.w, c.h, 4), c.w, c.h, 4), c.w, c.h, 4)
        assertEquals(AudiogramIssue.BLURRY, issue { AudiogramVision.analyze(blurred, c.w, c.h, c.labels(), "LEFT") })
        // Cuadrícula sin números legibles → hay que ubicar los ejes a mano.
        assertEquals(AudiogramIssue.NO_AXES, issue { AudiogramVision.analyze(sharp, c.w, c.h, emptyList(), "LEFT") })
        // Oído equivocado / sin curva de ese color.
        assertEquals(AudiogramIssue.NO_CURVE, issue { AudiogramVision.analyze(sharp, c.w, c.h, c.labels(), "RIGHT") })
        val dark = IntArray(c.w * c.h) { 0xff101010.toInt() }
        assertEquals(AudiogramIssue.DARK, issue { AudiogramVision.analyze(dark, c.w, c.h, emptyList(), "LEFT") })
    }

    @Test fun guidedCalibrationStillWorksAndChecksTheGrid() {
        val c = Chart()
        val b = c.boxes[0]
        val axes = AudiogramCalibration(b[0] / 1399f, b[1] / 999f, b[2] / 1399f, b[3] / 999f, 125, 8000, -10, 120)
        assertValues(c.left!!, AudiogramVision.analyzeCalibrated(render(c), c.w, c.h, "LEFT", axes).values)
        val spots = IntArray(c.w * c.h) { -1 }.also { p -> for (y in 400..410) for (x in 600..610) p[y * c.w + x] = 0xff1e3cc8.toInt() }
        assertTrue(runCatching { AudiogramVision.analyzeCalibrated(spots, c.w, c.h, "LEFT", axes) }.exceptionOrNull()!!.message!!.contains("cuadrícula"))
    }

    @Test fun parsingAndGeometryHelpers() {
        assertEquals(1000, AudiogramVision.parseHz("1k")); assertEquals(1500, AudiogramVision.parseHz("1.5K")); assertEquals(8000, AudiogramVision.parseHz("8000Hz"))
        assertNull(AudiogramVision.parseHz("Normal")); assertEquals(-10, AudiogramVision.parseDb("−10")); assertNull(AudiogramVision.parseDb("37"))
        assertTrue(250 in AudiogramVision.hzCandidates("258")); assertTrue(4000 in AudiogramVision.hzCandidates("4888")); assertTrue(10 in AudiogramVision.dbCandidates("16"))
        val h = Homography.fromQuad(listOf(doubleArrayOf(10.0, 20.0), doubleArrayOf(300.0, 5.0), doubleArrayOf(320.0, 280.0), doubleArrayOf(0.0, 260.0)),
            listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(1.0, 0.0), doubleArrayOf(1.0, 1.0), doubleArrayOf(0.0, 1.0)))
        val back = h.inverse().map(.3, .7); val again = h.map(back[0], back[1])
        assertEquals(.3, again[0], 1e-9); assertEquals(.7, again[1], 1e-9)
        val fit = AudiogramVision.ransac(listOf(1.0 to 3.0, 2.0 to 5.0, 3.0 to 7.0, 4.0 to 30.0, 5.0 to 11.0), 0.0, 10.0, .1)!!
        assertEquals(2.0, fit.b, 1e-9); assertEquals(4, fit.inliers)
    }

    private fun boxBlur(p: IntArray, w: Int, h: Int, r: Int): IntArray {
        fun pass(src: IntArray, horizontal: Boolean): IntArray = IntArray(w * h) { i ->
            val x = i % w; val y = i / w; var rr = 0; var gg = 0; var bb = 0; var n = 0
            for (k in -r..r) { val xx = if (horizontal) x + k else x; val yy = if (horizontal) y else y + k
                if (xx in 0 until w && yy in 0 until h) { val c = src[yy * w + xx]; rr += (c shr 16) and 255; gg += (c shr 8) and 255; bb += c and 255; n++ } }
            (0xff shl 24) or ((rr / n) shl 16) or ((gg / n) shl 8) or (bb / n)
        }
        return pass(pass(p, true), false)
    }
}
