package com.luis.camara

import android.graphics.*

/** Retoque automático: niveles, saturación y nitidez. */
object Mejora {
    fun aplicar(src: Bitmap, saturacion: Float, nitidez: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)

        val hist = IntArray(256)
        for (p in px) hist[luz(p)]++
        val corte = px.size / 200
        var bajo = 0
        var alto = 255
        var s = 0
        while (bajo < 255 && s + hist[bajo] < corte) { s += hist[bajo]; bajo++ }
        s = 0
        while (alto > 0 && s + hist[alto] < corte) { s += hist[alto]; alto-- }
        bajo = bajo.coerceAtMost(40)
        alto = alto.coerceAtLeast(200)
        val media = hist.indices.sumOf { it.toLong() * hist[it] }.toDouble() / px.size
        val gamma = if (media < 100) 0.82 else 1.0
        val tabla = IntArray(256) {
            val n = ((it - bajo).toDouble() / (alto - bajo)).coerceIn(0.0, 1.0)
            (Math.pow(n, gamma) * 255).toInt()
        }
        for (i in px.indices) {
            val p = px[i]
            val r = tabla[p shr 16 and 255]
            val g = tabla[p shr 8 and 255]
            val b = tabla[p and 255]
            val y = (r * 77 + g * 150 + b * 29) shr 8
            px[i] = Color.rgb(
                (y + (r - y) * saturacion).toInt().coerceIn(0, 255),
                (y + (g - y) * saturacion).toInt().coerceIn(0, 255),
                (y + (b - y) * saturacion).toInt().coerceIn(0, 255)
            )
        }
        val out = px.copyOf()
        if (nitidez > 0f) for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val c = px[i]
            val a = px[i - 1]; val b = px[i + 1]; val d = px[i - w]; val e = px[i + w]
            fun canal(sh: Int): Int {
                val v = c shr sh and 255
                val prom = ((a shr sh and 255) + (b shr sh and 255) + (d shr sh and 255) + (e shr sh and 255)) / 4
                return (v + (v - prom) * nitidez).toInt().coerceIn(0, 255)
            }
            out[i] = Color.rgb(canal(16), canal(8), canal(0))
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    fun luz(p: Int) = ((p shr 16 and 255) * 77 + (p shr 8 and 255) * 150 + (p and 255) * 29) shr 8
}
