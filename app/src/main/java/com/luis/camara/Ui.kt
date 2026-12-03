package com.luis.camara

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.*

object Ui {
    val FONDO = Color.parseColor("#0E0F12")
    val PANEL = Color.parseColor("#1B1D23")
    val ACENTO = Color.parseColor("#FFB547")
    val TEXTO = Color.parseColor("#F2F2F0")
    val SUAVE = Color.parseColor("#8B8F99")

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()
    fun forma(c: Context, color: Int, radio: Int = 18) = GradientDrawable().apply { setColor(color); cornerRadius = dp(c, radio).toFloat() }

    fun animar(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        v.animate().cancel()
        v.scaleX = 0.88f; v.scaleY = 0.88f
        v.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(OvershootInterpolator()).start()
    }

    fun aparecer(v: View) {
        v.alpha = 0f; v.translationY = dp(v.context, 12).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(200).start()
    }

    fun boton(c: Context, texto: String, fondo: Int = PANEL, color: Int = TEXTO, tam: Float = 16f, accion: (TextView) -> Unit) =
        TextView(c).apply {
            text = texto; textSize = tam; setTextColor(color); gravity = Gravity.CENTER
            background = forma(c, fondo)
            setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8))
            setOnClickListener { animar(this); accion(this) }
        }

    fun marcar(b: TextView, activo: Boolean) {
        b.background = forma(b.context, if (activo) ACENTO else PANEL)
        b.setTextColor(if (activo) FONDO else TEXTO)
    }

    /** Fila deslizable de opciones; la elegida queda resaltada. */
    fun chips(c: Context, nombres: List<String>, inicial: Int, elegir: (Int) -> Unit): HorizontalScrollView {
        val fila = LinearLayout(c)
        val botones = mutableListOf<TextView>()
        nombres.forEachIndexed { i, n ->
            val b = boton(c, n, tam = 14f) { botones.forEachIndexed { j, x -> marcar(x, i == j) }; elegir(i) }
            botones.add(b)
            fila.addView(b, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3)) })
        }
        botones.getOrNull(inicial)?.let { marcar(it, true) }
        return HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(fila) }
    }

    fun columna(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
}
