package com.luis.camara

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.provider.MediaStore
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.*
import androidx.camera.core.Camera
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import kotlin.math.pow

@androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
class CameraActivity : ComponentActivity() {
    private lateinit var vista: PreviewView
    private lateinit var aviso: TextView
    private lateinit var panel: LinearLayout
    private lateinit var disparador: TextView
    private lateinit var rejilla: View
    private var provider: ProcessCameraProvider? = null
    private var extensiones: ExtensionsManager? = null
    private var camara: Camera? = null
    private var foto: ImageCapture? = null
    private var video: VideoCapture<Recorder>? = null
    private var grabacion: Recording? = null
    private var cuenta: CountDownTimer? = null

    private var lente = 0
    private var modoVideo = false
    private var extension = ExtensionMode.NONE
    private var retocar = true
    private var saturacion = 1.12f
    private var nitidez = 0.35f
    private var espera = 0
    private var flash = ImageCapture.FLASH_MODE_OFF
    private var ancho = false
    private var calidad = 0
    private var apilar = false
    private var ocupado = false
    private var rafaga = 0
    private var giroEquipo = Surface.ROTATION_0
    private var ultima: Uri? = null
    private lateinit var miniatura: ImageView
    private lateinit var nivel: View
    private var inclinacion = 0f
    private val prefs by lazy { getSharedPreferences("camara", MODE_PRIVATE) }

    private val orientacion by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(g: Int) {
                if (g == ORIENTATION_UNKNOWN) return
                giroEquipo = when (g) { in 45..134 -> Surface.ROTATION_270; in 135..224 -> Surface.ROTATION_180; in 225..314 -> Surface.ROTATION_90; else -> Surface.ROTATION_0 }
                foto?.targetRotation = giroEquipo
                video?.targetRotation = giroEquipo
                // desviación respecto al múltiplo de 90 más cercano
                inclinacion = (((g + 45) % 90) - 45).toFloat()
                nivel.rotation = -inclinacion
                nivel.setBackgroundColor(if (kotlin.math.abs(inclinacion) <= 1f) Ui.ACENTO else Color.argb(150, 255, 255, 255))
            }
        }
    }

    // ajustes manuales (null = automático)
    private var iso: Int? = null
    private var tiempo: Long? = null
    private var enfoque: Float? = null
    private var blancos = CaptureRequest.CONTROL_AWB_MODE_AUTO
    private var escena: Int? = null

    private fun dp(v: Int) = Ui.dp(this, v)

    private val permisos = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (tiene(Manifest.permission.CAMERA)) iniciar() else { decir("Sin permiso de cámara"); finish() }
    }

    private fun tiene(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun decir(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun estado(t: String) { aviso.text = t; Ui.aparecer(aviso) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        retocar = prefs.getBoolean("retocar", true)
        espera = prefs.getInt("espera", 0)
        ancho = prefs.getBoolean("ancho", false)
        calidad = prefs.getInt("calidad", 0)
        armarPantalla()
        val pedir = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT <= 28) pedir.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (pedir.all { tiene(it) }) iniciar() else permisos.launch(pedir.toTypedArray())
    }

    private fun armarPantalla() {
        val raiz = FrameLayout(this)
        vista = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        raiz.addView(vista)

        rejilla = object : View(this) {
            val p = Paint().apply { color = Color.argb(110, 255, 255, 255); strokeWidth = 2f }
            override fun onDraw(c: Canvas) {
                for (k in 1..2) {
                    c.drawLine(width * k / 3f, 0f, width * k / 3f, height.toFloat(), p)
                    c.drawLine(0f, height * k / 3f, width.toFloat(), height * k / 3f, p)
                }
            }
        }.apply { visibility = View.GONE }
        raiz.addView(rejilla)

        val zoom = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val z = camara?.cameraInfo?.zoomState?.value ?: return false
                val n = (z.zoomRatio * d.scaleFactor).coerceIn(z.minZoomRatio, z.maxZoomRatio)
                camara?.cameraControl?.setZoomRatio(n)
                aviso.text = "Zoom %.1fx".format(n)
                return true
            }
        })
        vista.setOnTouchListener { v, e ->
            zoom.onTouchEvent(e)
            if (e.action == MotionEvent.ACTION_UP && e.eventTime - e.downTime < 250 && !zoom.isInProgress) {
                val punto = vista.meteringPointFactory.createPoint(e.x, e.y)
                camara?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(punto).build())
                val aro = View(this).apply {
                    background = Ui.forma(context, Color.TRANSPARENT, 40).apply { setStroke(dp(2), Ui.ACENTO) }
                    x = e.x - dp(32); y = e.y - dp(32)
                }
                raiz.addView(aro, 3, FrameLayout.LayoutParams(dp(64), dp(64)))
                aro.scaleX = 1.5f; aro.scaleY = 1.5f
                aro.animate().scaleX(1f).scaleY(1f).setDuration(220).withEndAction {
                    aro.animate().alpha(0f).setStartDelay(300).withEndAction { raiz.removeView(aro) }
                }
                v.performClick()
            }
            true
        }

        nivel = View(this).apply { setBackgroundColor(Color.WHITE); visibility = View.GONE }
        raiz.addView(nivel, FrameLayout.LayoutParams(dp(120), dp(2), Gravity.CENTER))

        val arriba = Ui.columna(this).apply { setPadding(dp(8), dp(8), dp(8), 0) }
        arriba.addView(Ui.chips(this, listOf("Auto", "Retrato", "Paisaje", "Noche", "Comida", "Documento", "Acción"), 0) { perfil(it) })
        aviso = TextView(this).apply { setTextColor(Ui.TEXTO); gravity = Gravity.CENTER; setShadowLayer(6f, 0f, 0f, Color.BLACK) }
        arriba.addView(aviso, LinearLayout.LayoutParams(-1, -2))
        raiz.addView(arriba, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val abajo = Ui.columna(this).apply { setPadding(dp(8), 0, dp(8), dp(12)) }
        panel = Ui.columna(this).apply { background = Ui.forma(context, Color.argb(210, 14, 15, 18)); visibility = View.GONE }
        abajo.addView(panel)

        val herramientas = LinearLayout(this)
        fun agregar(b: View) = herramientas.addView(b, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        agregar(Ui.boton(this, "✨ Mejorar", Ui.ACENTO, Ui.FONDO) { mejorarAhora() })
        agregar(Ui.boton(this, "Manual") { alternarPanel() })
        agregar(Ui.boton(this, if (retocar) "Retoque: sí" else "Retoque: no") { retocar = !retocar; it.text = if (retocar) "Retoque: sí" else "Retoque: no" })
        agregar(Ui.boton(this, "Flash: no") {
            flash = when (flash) { ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO; ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON; else -> ImageCapture.FLASH_MODE_OFF }
            foto?.flashMode = flash
            it.text = when (flash) { ImageCapture.FLASH_MODE_OFF -> "Flash: no"; ImageCapture.FLASH_MODE_AUTO -> "Flash: auto"; else -> "Flash: sí" }
        })
        agregar(Ui.boton(this, "Linterna") {
            val on = camara?.cameraInfo?.torchState?.value != TorchState.ON
            camara?.cameraControl?.enableTorch(on); Ui.marcar(it, on)
        })
        agregar(Ui.boton(this, "Reloj: $espera") { espera = when (espera) { 0 -> 3; 3 -> 10; else -> 0 }; it.text = "Reloj: $espera" })
        agregar(Ui.boton(this, "Rejilla") {
            rejilla.visibility = if (rejilla.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            Ui.marcar(it, rejilla.visibility == View.VISIBLE)
        })
        agregar(Ui.boton(this, "Noche +") { apilar = !apilar; Ui.marcar(it, apilar); estado(if (apilar) "Une 6 fotos para reducir ruido. No muevas el celular" else "Noche + apagado") })
        agregar(Ui.boton(this, "Ráfaga") {
            if (rafaga == 0 && !ocupado && !modoVideo && !apilar) { rafaga = 10; capturar() } else estado("Ráfaga solo en Foto, sin Noche +")
        })
        agregar(Ui.boton(this, if (ancho) "16:9" else "4:3") {
            if (grabacion == null) { ancho = !ancho; it.text = if (ancho) "16:9" else "4:3"; enlazar() }
        })
        val calidades = listOf("Video 4K", "Video 1080p", "Video 720p")
        agregar(Ui.boton(this, calidades[calidad]) {
            if (grabacion == null) { calidad = (calidad + 1) % 3; it.text = calidades[calidad]; if (modoVideo) enlazar() }
        })
        agregar(Ui.boton(this, "Nivel") {
            nivel.visibility = if (nivel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            Ui.marcar(it, nivel.visibility == View.VISIBLE)
        })
        agregar(Ui.boton(this, "Diagnóstico") { diagnostico() })
        abajo.addView(HorizontalScrollView(this).apply { addView(herramientas); setPadding(0, dp(6), 0, dp(6)) })

        abajo.addView(Ui.chips(this, listOf("Min", "1x", "2x", "4x"), 1) { i ->
            val z = camara?.cameraInfo?.zoomState?.value
            if (z != null) camara?.cameraControl?.setZoomRatio(listOf(z.minZoomRatio, 1f, 2f, 4f)[i].coerceIn(z.minZoomRatio, z.maxZoomRatio))
        })

        abajo.addView(Ui.chips(this, listOf("Foto", "Video"), 0) {
            if (grabacion == null) { modoVideo = it == 1; extension = ExtensionMode.NONE; enlazar(); disparador.text = if (modoVideo) "● Grabar" else "Tomar foto" }
        })
        val fila = LinearLayout(this)
        miniatura = ImageView(this).apply {
            background = Ui.forma(context, Ui.PANEL); scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
            contentDescription = "Ver última foto"
            setOnClickListener {
                ultima?.let { u ->
                    Ui.animar(this)
                    try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, contentResolver.getType(u)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    catch (e: Exception) { estado("No hay app para abrirla") }
                }
            }
        }
        fila.addView(miniatura, LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(8) })
        disparador = Ui.boton(this, "Tomar foto", Ui.TEXTO, Ui.FONDO, 18f) { disparar() }
        fila.addView(disparador, LinearLayout.LayoutParams(0, dp(60), 1f))
        fila.addView(Ui.boton(this, "⟳ Lente") {
            val n = provider?.availableCameraInfos?.size ?: 1
            if (grabacion == null) { lente = (lente + 1) % n; extension = ExtensionMode.NONE; reiniciarManual(); enlazar() }
        }, LinearLayout.LayoutParams(-2, dp(60)).apply { marginStart = dp(8) })
        abajo.addView(fila)
        raiz.addView(abajo, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(raiz)
    }

    private fun iniciar() {
        val futuro = ProcessCameraProvider.getInstance(this)
        futuro.addListener({
            val p = futuro.get()
            provider = p
            val ext = ExtensionsManager.getInstanceAsync(this, p)
            ext.addListener({
                extensiones = try { ext.get() } catch (e: Exception) { null }
                enlazar()
            }, ContextCompat.getMainExecutor(this))
        }, ContextCompat.getMainExecutor(this))
    }

    private fun selectorBase(): CameraSelector {
        val info = provider!!.availableCameraInfos[lente]
        return CameraSelector.Builder().addCameraFilter { lista -> lista.filter { it == info } }.build()
    }

    private fun enlazar() {
        val p = provider ?: return
        try {
            p.unbindAll()
            var selector = selectorBase()
            val ext = extensiones
            if (!modoVideo && extension != ExtensionMode.NONE && ext != null && ext.isExtensionAvailable(selector, extension))
                selector = ext.getExtensionEnabledCameraSelector(selector, extension)
            val proporcion = if (ancho) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3
            val previa = Preview.Builder().setTargetAspectRatio(proporcion).build()
            previa.setSurfaceProvider(vista.surfaceProvider)
            camara = if (modoVideo) {
                foto = null
                val rec = Recorder.Builder().setQualitySelector(
                    listOf(Quality.UHD, Quality.FHD, Quality.HD)[calidad].let { q -> QualitySelector.from(q, FallbackStrategy.higherQualityOrLowerThan(q)) }
                ).build()
                val v = VideoCapture.withOutput(rec)
                video = v
                p.bindToLifecycle(this, selector, previa, v)
            } else {
                video = null
                val f = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setJpegQuality(97).setFlashMode(flash).setTargetAspectRatio(proporcion)
                    .setTargetRotation(giroEquipo).build()
                foto = f
                p.bindToLifecycle(this, selector, previa, f)
            }
            aplicarControles()
            estado("Lente ${lente + 1} de ${p.availableCameraInfos.size}")
        } catch (e: Exception) {
            estado("No se pudo abrir: ${e.message}")
        }
    }

    private fun <T> dato(k: CameraCharacteristics.Key<T>): T? =
        camara?.let { Camera2CameraInfo.from(it.cameraInfo).getCameraCharacteristic(k) }

    private fun manualDisponible() = dato(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true

    private fun aplicarControles() {
        val c = camara ?: return
        if (extension != ExtensionMode.NONE) return
        val o = CaptureRequestOptions.Builder()
        if (manualDisponible() && (iso != null || tiempo != null)) {
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso ?: 200)
            o.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, tiempo ?: 16_666_666L)
        }
        enfoque?.let {
            o.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            o.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, it)
        }
        if (blancos != CaptureRequest.CONTROL_AWB_MODE_AUTO) o.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, blancos)
        escena?.let {
            if (dato(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES)?.contains(it) == true) {
                o.setCaptureRequestOption(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_USE_SCENE_MODE)
                o.setCaptureRequestOption(CaptureRequest.CONTROL_SCENE_MODE, it)
            }
        }
        Camera2CameraControl.from(c.cameraControl).setCaptureRequestOptions(o.build())
    }

    private fun reiniciarManual() {
        iso = null; tiempo = null; enfoque = null; escena = null
        blancos = CaptureRequest.CONTROL_AWB_MODE_AUTO
        panel.visibility = View.GONE
    }

    private fun ponerExposicion(ev: Float) {
        val info = camara?.cameraInfo?.exposureState ?: return
        if (!info.isExposureCompensationSupported) return
        val paso = info.exposureCompensationStep.toFloat()
        val i = (ev / paso).toInt().coerceIn(info.exposureCompensationRange.lower, info.exposureCompensationRange.upper)
        camara?.cameraControl?.setExposureCompensationIndex(i)
    }

    private fun perfil(i: Int) {
        if (grabacion != null) return
        reiniciarManual()
        // saturación, nitidez
        val tabla = listOf(1.12f to 0.35f, 1.05f to 0.1f, 1.25f to 0.45f, 1.05f to 0.2f, 1.3f to 0.3f, 0.2f to 0.8f, 1.1f to 0.4f)
        saturacion = tabla[i].first; nitidez = tabla[i].second
        val deseada = if (modoVideo) ExtensionMode.NONE else when (i) { 1 -> ExtensionMode.BOKEH; 2 -> ExtensionMode.HDR; 3 -> ExtensionMode.NIGHT; else -> ExtensionMode.NONE }
        val hay = deseada != ExtensionMode.NONE && extensiones?.isExtensionAvailable(selectorBase(), deseada) == true
        extension = if (hay) deseada else ExtensionMode.NONE
        if (!hay) {
            escena = when (i) { 1 -> CaptureRequest.CONTROL_SCENE_MODE_PORTRAIT; 2 -> CaptureRequest.CONTROL_SCENE_MODE_LANDSCAPE; 3 -> CaptureRequest.CONTROL_SCENE_MODE_NIGHT; 6 -> CaptureRequest.CONTROL_SCENE_MODE_SPORTS; else -> null }
        }
        enlazar()
        ponerExposicion(when (i) { 3 -> 0.7f; 5 -> 0.3f; else -> 0f })
        if (i == 6 && manualDisponible()) { tiempo = 2_000_000L; iso = limitarIso(800); aplicarControles() }
        estado(if (hay) "Modo del fabricante activado" else "Perfil aplicado")
    }

    private fun limitarIso(v: Int): Int {
        val r = dato(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: return v
        return v.coerceIn(r.lower, r.upper)
    }

    /** Analiza lo que se ve y elige los ajustes. */
    private fun mejorarAhora() {
        if (grabacion != null) return
        val muestra = vista.bitmap ?: return estado("Espera a que se vea la imagen")
        val mini = Bitmap.createScaledBitmap(muestra, 64, 64, true)
        val px = IntArray(4096)
        mini.getPixels(px, 0, 64, 0, 0, 64, 64)
        val luces = px.map { Mejora.luz(it) }
        val media = luces.average()
        val quemado = luces.count { it > 245 } / 4096.0
        val oscuro = luces.count { it < 25 } / 4096.0

        reiniciarManual()
        var texto: String
        var ev = 0f
        var nueva = ExtensionMode.NONE
        when {
            media < 60 -> { texto = "Poca luz: más exposición. Apoya el celular"; ev = 1f; nueva = ExtensionMode.NIGHT; nitidez = 0.2f }
            quemado > 0.08 && oscuro > 0.15 -> { texto = "Contraluz: protegiendo las luces"; ev = -0.3f; nueva = ExtensionMode.HDR; nitidez = 0.35f }
            media > 180 -> { texto = "Mucha luz: bajando exposición"; ev = -0.7f; nitidez = 0.35f }
            else -> { texto = "Luz correcta: color y detalle optimizados"; nueva = ExtensionMode.AUTO; nitidez = 0.4f }
        }
        saturacion = 1.15f
        retocar = true
        val hay = !modoVideo && nueva != ExtensionMode.NONE && extensiones?.isExtensionAvailable(selectorBase(), nueva) == true
        val usar = if (hay) nueva else ExtensionMode.NONE
        if (usar != extension) { extension = usar; enlazar() } else aplicarControles()
        ponerExposicion(ev)
        val w = vista.width / 2f; val h = vista.height / 2f
        camara?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(vista.meteringPointFactory.createPoint(w, h)).build())
        if (hay) texto += " (con modo del fabricante)"
        estado("✨ $texto")
    }

    private fun alternarPanel() {
        if (panel.visibility == View.VISIBLE) { panel.visibility = View.GONE; return }
        panel.removeAllViews()
        if (extension != ExtensionMode.NONE) { extension = ExtensionMode.NONE; enlazar() }

        fun barra(nombre: String, inicial: Int, cambia: (Float) -> String) {
            val t = TextView(this).apply { text = "$nombre: auto"; setTextColor(Ui.TEXTO); setPadding(dp(12), dp(4), 0, 0) }
            val s = SeekBar(this).apply { max = 100; progress = inicial }
            s.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, usuario: Boolean) { if (usuario) t.text = "$nombre: ${cambia(v / 100f)}" }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { Ui.animar(t) }
            })
            panel.addView(t); panel.addView(s)
        }

        barra("Exposición", 50) { f ->
            val r = camara?.cameraInfo?.exposureState?.exposureCompensationRange
            if (r == null) "no disponible" else {
                val i = (r.lower + f * (r.upper - r.lower)).toInt()
                camara?.cameraControl?.setExposureCompensationIndex(i); "$i"
            }
        }
        val rIso = dato(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val rT = dato(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        if (manualDisponible() && rIso != null && rT != null) {
            barra("ISO", 10) { f -> val v = (rIso.lower + f * (rIso.upper - rIso.lower)).toInt(); iso = v; aplicarControles(); "$v" }
            barra("Velocidad", 50) { f ->
                // escala logarítmica entre 1/8000 s y 1/4 s
                val v = (125_000.0 * 2000.0.pow(f.toDouble())).toLong().coerceIn(rT.lower, rT.upper)
                tiempo = v; aplicarControles(); "1/${(1e9 / v).toInt()} s"
            }
        }
        val cerca = dato(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        if (cerca > 0f) barra("Enfoque", 0) { f -> enfoque = f * cerca; aplicarControles(); if (f == 0f) "infinito" else "%.1f".format(f * cerca) }

        val modos = listOf(CaptureRequest.CONTROL_AWB_MODE_AUTO, CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT, CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT, CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT)
        panel.addView(Ui.chips(this, listOf("Blancos auto", "Sol", "Nublado", "Bombillo", "Tubo"), 0) { blancos = modos[it]; aplicarControles() })
        panel.addView(Ui.boton(this, "Volver todo a automático") { reiniciarManual(); enlazar(); ponerExposicion(0f) })
        panel.visibility = View.VISIBLE
        Ui.aparecer(panel)
    }

    private fun disparar() {
        if (modoVideo) return grabar()
        cuenta?.let { it.cancel(); cuenta = null; return estado("Reloj cancelado") }
        if (ocupado || rafaga > 0) return
        if (espera == 0) return tomar()
        cuenta = object : CountDownTimer(espera * 1000L, 1000L) {
            override fun onTick(ms: Long) = estado("${(ms + 999) / 1000}")
            override fun onFinish() { cuenta = null; tomar() }
        }.start()
    }

    private fun valores(tipo: String, carpeta: String) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "CamaraPro_${System.currentTimeMillis()}")
        put(MediaStore.MediaColumns.MIME_TYPE, tipo)
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "$carpeta/CamaraPro")
    }

    private fun tomar() = if (apilar) apilado() else capturar()

    private fun mostrarMiniatura(u: Uri) {
        ultima = u
        if (Build.VERSION.SDK_INT >= 29) try {
            miniatura.setImageBitmap(contentResolver.loadThumbnail(u, android.util.Size(200, 200), null))
        } catch (e: Exception) {}
        else miniatura.setImageURI(u)
        Ui.animar(miniatura)
    }

    /** Toma varias fotos y las promedia: menos ruido con poca luz. */
    private fun apilado() {
        val f = foto ?: return
        ocupado = true
        val total = 6
        var suma: IntArray? = null
        var w = 0
        var h = 0
        var giro = 0
        fun fallar() { ocupado = false; estado("Noche + falló, intenta otra vez") }
        fun siguiente(n: Int) {
            estado("No te muevas: ${n + 1} de $total")
            f.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(imagen: ImageProxy) {
                    try {
                        giro = imagen.imageInfo.rotationDegrees
                        val buffer = imagen.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                        val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limites)
                        var muestra = 1
                        while (limites.outWidth.toLong() * limites.outHeight / (muestra * muestra) > 6_000_000) muestra *= 2
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = muestra })!!
                        w = bmp.width; h = bmp.height
                        val px = IntArray(w * h)
                        bmp.getPixels(px, 0, w, 0, 0, w, h)
                        bmp.recycle()
                        val s = suma ?: IntArray(w * h * 3).also { suma = it }
                        for (i in px.indices) {
                            s[i * 3] += px[i] shr 16 and 255
                            s[i * 3 + 1] += px[i] shr 8 and 255
                            s[i * 3 + 2] += px[i] and 255
                        }
                        if (n + 1 < total) siguiente(n + 1) else unir(s, w, h, total, giro)
                    } catch (e: Throwable) { fallar() } finally { imagen.close() }
                }
                override fun onError(e: ImageCaptureException) = fallar()
            })
        }
        siguiente(0)
    }

    private fun unir(s: IntArray, w: Int, h: Int, total: Int, giro: Int) {
        estado("Uniendo las fotos…")
        val app = applicationContext
        val sat = saturacion
        Thread {
            var nueva: Uri? = null
            try {
                val px = IntArray(w * h) { Color.rgb(s[it * 3] / total, s[it * 3 + 1] / total, s[it * 3 + 2] / total) }
                val media = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                var lista = Mejora.aplicar(media, sat, 0.3f)
                media.recycle()
                if (giro != 0) lista = Bitmap.createBitmap(lista, 0, 0, w, h, Matrix().apply { postRotate(giro.toFloat()) }, true)
                val u = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, valores("image/jpeg", "DCIM"))!!
                app.contentResolver.openOutputStream(u)!!.use { lista.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                nueva = u
            } catch (e: Throwable) {}
            runOnUiThread {
                ocupado = false
                val u = nueva
                if (u == null) estado("No se pudo guardar") else { estado("Foto Noche + guardada"); mostrarMiniatura(u) }
            }
        }.start()
    }

    override fun onKeyDown(codigo: Int, e: KeyEvent): Boolean {
        if (codigo == KeyEvent.KEYCODE_VOLUME_UP || codigo == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (e.repeatCount == 0) disparar()
            return true
        }
        return super.onKeyDown(codigo, e)
    }

    override fun onStart() { super.onStart(); orientacion.enable() }

    private fun capturar() {
        val f = foto ?: return
        ocupado = true
        val salida = ImageCapture.OutputFileOptions.Builder(contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, valores("image/jpeg", "DCIM")).build()
        vista.animate().alpha(0.2f).setDuration(70).withEndAction { vista.animate().alpha(1f).setDuration(120) }
        f.takePicture(salida, ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                ocupado = false
                val uri = r.savedUri
                if (uri != null) mostrarMiniatura(uri)
                if (rafaga > 0) {
                    rafaga--
                    estado("Ráfaga: ${10 - rafaga} de 10")
                    if (rafaga > 0) capturar()
                } else if (retocar && uri != null) { ocupado = true; estado("Guardada. Mejorando copia…"); retoque(uri) }
                else estado("Foto guardada")
            }
            override fun onError(e: ImageCaptureException) { ocupado = false; rafaga = 0; estado("Error: ${e.message}") }
        })
    }

    /** Crea una copia mejorada; la original se conserva. */
    private fun retoque(uri: Uri) {
        val sat = saturacion
        val nit = nitidez
        val app = applicationContext
        Thread {
            val msg = try {
                val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, limites) }
                // máximo ~12 MP para no agotar la memoria
                var muestra = 1
                while (limites.outWidth.toLong() * limites.outHeight / (muestra * muestra) > 13_000_000) muestra *= 2
                val op = BitmapFactory.Options().apply { inSampleSize = muestra }
                var bmp = app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, op) }!!
                val giro = app.contentResolver.openInputStream(uri)!!.use {
                    when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
                }
                var lista = Mejora.aplicar(bmp, sat, nit)
                bmp.recycle()
                if (giro != 0f) lista = Bitmap.createBitmap(lista, 0, 0, lista.width, lista.height, Matrix().apply { postRotate(giro) }, true)
                val nueva = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, valores("image/jpeg", "DCIM"))!!
                app.contentResolver.openOutputStream(nueva)!!.use { lista.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                "Original y mejorada guardadas"
            } catch (e: Throwable) {
                "Original guardada; no se pudo mejorar"
            }
            runOnUiThread { ocupado = false; estado(msg) }
        }.start()
    }

    private fun grabar() {
        grabacion?.let { it.stop(); grabacion = null; return }
        val v = video ?: return
        val salida = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(valores("video/mp4", "DCIM")).build()
        var pendiente = v.output.prepareRecording(this, salida)
        if (tiene(Manifest.permission.RECORD_AUDIO)) pendiente = pendiente.withAudioEnabled()
        grabacion = pendiente.start(ContextCompat.getMainExecutor(this)) { e ->
            if (e is VideoRecordEvent.Status) {
                val s = e.recordingStats.recordedDurationNanos / 1_000_000_000
                aviso.text = "● %02d:%02d".format(s / 60, s % 60)
            }
            if (e is VideoRecordEvent.Finalize) {
                grabacion = null
                disparador.text = "● Grabar"
                estado(if (e.hasError()) "El video terminó con error ${e.error}" else "Video guardado")
                if (!e.hasError()) mostrarMiniatura(e.outputResults.outputUri)
            }
        }
        disparador.text = "■ Detener"
    }

    private fun diagnostico() {
        val p = provider ?: return
        val sb = StringBuilder("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n")
        p.availableCameraInfos.forEachIndexed { i, info ->
            val c = Camera2CameraInfo.from(info)
            val frente = c.getCameraCharacteristic(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
            val caps = c.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            val sel = CameraSelector.Builder().addCameraFilter { l -> l.filter { it == info } }.build()
            val ext = listOf("HDR" to ExtensionMode.HDR, "Noche" to ExtensionMode.NIGHT, "Retrato" to ExtensionMode.BOKEH, "Auto" to ExtensionMode.AUTO)
                .filter { extensiones?.isExtensionAvailable(sel, it.second) == true }.joinToString { it.first }
            sb.append("\nLente ${i + 1}: ${if (frente) "frontal" else "trasera"}\n")
            sb.append("Focal: ${c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString()} mm\n")
            sb.append("Manual: ${if (caps?.contains(1) == true) "sí" else "no"} · RAW: ${if (caps?.contains(3) == true) "sí" else "no"}\n")
            sb.append("ISO: ${c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)}\n")
            sb.append("Modos del fabricante: ${ext.ifEmpty { "ninguno" }}\n")
        }
        android.app.AlertDialog.Builder(this).setTitle("Tu cámara").setMessage(sb.toString())
            .setPositiveButton("Compartir") { _, _ ->
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, sb.toString()), "Compartir"))
            }.setNegativeButton("Cerrar", null).show()
    }

    override fun onStop() {
        super.onStop()
        orientacion.disable()
        rafaga = 0
        prefs.edit().putBoolean("retocar", retocar).putInt("espera", espera).putBoolean("ancho", ancho).putInt("calidad", calidad).apply()
        cuenta?.cancel(); cuenta = null
        grabacion?.stop(); grabacion = null
    }
}
