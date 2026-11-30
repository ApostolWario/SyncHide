package com.ea.synchide.red

import android.app.Activity
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.VideoView
import com.ea.synchide.R
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.SesionBloqueo
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Visor multimedia en streaming desde el Servidor hacia un archivo alojado en un Cliente.
 * - Fotos/imágenes: descarga cifrada en memoria y visualización a pantalla completa.
 * - Vídeos: streaming progresivo HTTP Range (206) vía ProxyStreamLocal cifrado AES-256-GCM en Wi-Fi.
 */
class ActividadVisorRemoto : Activity() {

    private lateinit var imgFoto: ImageView
    private lateinit var videoView: VideoView
    private lateinit var progreso: ProgressBar
    private lateinit var txtError: TextView

    private val ejecutor = Executors.newSingleThreadExecutor()
    private var proxyStream: ProxyStreamLocal? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PreferenciasSeguras(this).bloquearCapturas) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        setContentView(R.layout.actividad_visor_remoto)

        val idCliente = intent?.getStringExtra(EXTRA_ID_CLIENTE).orEmpty()
        val rutaRelativa = intent?.getStringExtra(EXTRA_RUTA_RELATIVA).orEmpty()
        val nombre = intent?.getStringExtra(EXTRA_NOMBRE).orEmpty().ifEmpty { rutaRelativa.substringAfterLast('/') }
        val mime = intent?.getStringExtra(EXTRA_MIME).orEmpty()

        findViewById<TextView>(R.id.txtTituloVisor).text = nombre
        findViewById<Button>(R.id.btnCerrarVisor).setOnClickListener { finish() }

        imgFoto = findViewById(R.id.imgVisorFoto)
        videoView = findViewById(R.id.videoVisorStream)
        progreso = findViewById(R.id.progresoVisor)
        txtError = findViewById(R.id.txtErrorVisor)

        val cliente = BaseDatosSync.obtener(this).obtenerDispositivoPorIdRemoto(idCliente)
        if (cliente == null || rutaRelativa.isEmpty()) {
            mostrarError("No se encontró el dispositivo cliente o la ruta del archivo.")
            return
        }

        if (mime.startsWith("video/")) {
            iniciarStreamingVideo(cliente, rutaRelativa)
        } else {
            cargarFotoRemota(cliente, rutaRelativa)
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        SesionBloqueo.registrarActividad()
    }

    override fun onDestroy() {
        try {
            videoView.stopPlayback()
        } catch (_: Exception) {
        }
        proxyStream?.detener()
        proxyStream = null
        ejecutor.shutdownNow()
        super.onDestroy()
    }

    private fun cargarFotoRemota(cliente: DispositivoConfianza, rutaRelativa: String) {
        ejecutor.execute {
            try {
                val info = ClienteSyncLan.obtenerInfoArchivoRemoto(applicationContext, cliente, rutaRelativa)
                val baos = ByteArrayOutputStream()
                ClienteSyncLan.descargarRangoAFlujo(
                    context = applicationContext,
                    cliente = cliente,
                    rutaRelativa = rutaRelativa,
                    offset = 0L,
                    longitud = info.tamano,
                    destino = baos
                )
                val bytes = baos.toByteArray()

                val optsBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, optsBounds)
                var sample = 1
                val maxDim = maxOf(optsBounds.outWidth, optsBounds.outHeight)
                while (maxDim / sample > 2048) {
                    sample *= 2
                }
                val optsDecode = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, optsDecode)
                    ?: throw IllegalStateException("No se pudo decodificar la imagen.")

                runOnUiThread {
                    progreso.visibility = View.GONE
                    imgFoto.visibility = View.VISIBLE
                    imgFoto.setImageBitmap(bmp)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    mostrarError(e.message ?: "No se pudo cargar la imagen.")
                }
            }
        }
    }

    private fun iniciarStreamingVideo(cliente: DispositivoConfianza, rutaRelativa: String) {
        ejecutor.execute {
            try {
                val info = ClienteSyncLan.obtenerInfoArchivoRemoto(applicationContext, cliente, rutaRelativa)
                val proxy = ProxyStreamLocal(applicationContext, cliente, rutaRelativa, info)
                val urlLocal = proxy.iniciar()
                proxyStream = proxy

                runOnUiThread {
                    videoView.visibility = View.VISIBLE
                    val controller = MediaController(this)
                    controller.setAnchorView(videoView)
                    videoView.setMediaController(controller)
                    videoView.setOnPreparedListener {
                        progreso.visibility = View.GONE
                        videoView.start()
                    }
                    videoView.setOnErrorListener { _, what, extra ->
                        mostrarError("Error reproduciendo vídeo en streaming ($what/$extra).")
                        true
                    }
                    videoView.setVideoURI(Uri.parse(urlLocal))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    mostrarError(e.message ?: "No se pudo iniciar el streaming del vídeo.")
                }
            }
        }
    }

    private fun mostrarError(mensaje: String) {
        progreso.visibility = View.GONE
        txtError.visibility = View.VISIBLE
        txtError.text = mensaje
    }

    companion object {
        const val EXTRA_ID_CLIENTE = "id_cliente"
        const val EXTRA_RUTA_RELATIVA = "ruta_relativa"
        const val EXTRA_NOMBRE = "nombre"
        const val EXTRA_MIME = "mime"
    }
}
