package com.ea.synchide.red

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.ea.synchide.R
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.CarpetaRemotaCliente
import com.ea.synchide.datos.DireccionSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.EntradaRemota
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.SesionBloqueo
import com.ea.synchide.sincronizacion.MotorSincronizacion
import java.util.concurrent.Executors

/**
 * Pantalla exclusiva del Servidor para explorar los directorios de un Cliente vinculado,
 * ver miniaturas de fotos/vídeos, abrirlos en streaming y añadir/quitar carpetas sincronizadas
 * o cambiar su dirección (Cliente→Servidor, Servidor→Cliente o Bidireccional).
 */
class ActividadExploradorRemoto : Activity() {

    private lateinit var cliente: DispositivoConfianza
    private lateinit var txtTitulo: TextView
    private lateinit var txtRutaActual: TextView
    private lateinit var btnSubirNivel: Button
    private lateinit var btnAlternarSyncActual: Button
    private lateinit var btnGestionarCarpetas: Button
    private lateinit var progreso: ProgressBar
    private lateinit var txtEstado: TextView
    private lateinit var grid: GridView

    private val ejecutorAcciones = Executors.newSingleThreadExecutor()
    private val ejecutorMiniaturas = Executors.newFixedThreadPool(3)

    private val cacheMiniaturas = object : LruCache<String, Bitmap>(120) {}

    private var rutaActual: String = ""
    private var actualSincronizada: Boolean = false
    private var entradasActuales: List<EntradaRemota> = emptyList()
    private lateinit var adaptador: AdaptadorEntradas

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PreferenciasSeguras(this).bloquearCapturas) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        val idCliente = intent?.getStringExtra(EXTRA_ID_CLIENTE).orEmpty()
        val encontrado = BaseDatosSync.obtener(this).obtenerDispositivoPorIdRemoto(idCliente)
        if (encontrado == null) {
            Toast.makeText(this, "Dispositivo cliente no encontrado.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        cliente = encontrado

        setContentView(R.layout.actividad_explorador_remoto)
        enlazarVistas()
        configurarEventos()
        cargarDirectorio("")
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        SesionBloqueo.registrarActividad()
    }

    @Deprecated("Navegación estándar de Activity")
    override fun onBackPressed() {
        if (rutaActual.isNotEmpty()) {
            subirNivel()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        ejecutorAcciones.shutdownNow()
        ejecutorMiniaturas.shutdownNow()
        super.onDestroy()
    }

    private fun enlazarVistas() {
        txtTitulo = findViewById(R.id.txtTituloExplorador)
        txtRutaActual = findViewById(R.id.txtRutaActual)
        btnSubirNivel = findViewById(R.id.btnSubirNivel)
        btnAlternarSyncActual = findViewById(R.id.btnAlternarSyncActual)
        btnGestionarCarpetas = findViewById(R.id.btnGestionarCarpetasCliente)
        progreso = findViewById(R.id.progresoExplorador)
        txtEstado = findViewById(R.id.txtEstadoExplorador)
        grid = findViewById(R.id.gridExplorador)

        txtTitulo.text = "Cliente: ${cliente.nombre}"
        adaptador = AdaptadorEntradas()
        grid.adapter = adaptador
    }

    private fun configurarEventos() {
        findViewById<Button>(R.id.btnCerrarExplorador).setOnClickListener { finish() }
        btnSubirNivel.setOnClickListener { subirNivel() }

        btnAlternarSyncActual.setOnClickListener {
            if (rutaActual.isEmpty()) return@setOnClickListener
            if (actualSincronizada) {
                confirmarQuitarCarpetaRemota(rutaActual)
            } else {
                mostrarDialogoAnadirCarpetaRemota(rutaActual)
            }
        }

        btnGestionarCarpetas.setOnClickListener {
            abrirGestorCarpetasSincronizadas()
        }

        grid.setOnItemClickListener { _, _, position, _ ->
            val entrada = entradasActuales.getOrNull(position) ?: return@setOnItemClickListener
            if (entrada.esDirectorio) {
                cargarDirectorio(entrada.rutaRelativa)
            } else if (entrada.esMultimedia) {
                val i = Intent(this, ActividadVisorRemoto::class.java).apply {
                    putExtra(ActividadVisorRemoto.EXTRA_ID_CLIENTE, cliente.idDispositivo)
                    putExtra(ActividadVisorRemoto.EXTRA_RUTA_RELATIVA, entrada.rutaRelativa)
                    putExtra(ActividadVisorRemoto.EXTRA_NOMBRE, entrada.nombre)
                    putExtra(ActividadVisorRemoto.EXTRA_MIME, entrada.mimeType)
                }
                startActivity(i)
            } else {
                Toast.makeText(
                    this,
                    "${entrada.nombre} (${formatearTamano(entrada.tamano)})",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        grid.setOnItemLongClickListener { _, _, position, _ ->
            val entrada = entradasActuales.getOrNull(position) ?: return@setOnItemLongClickListener false
            if (entrada.esDirectorio) {
                if (entrada.estaSincronizada) {
                    confirmarQuitarCarpetaRemota(entrada.rutaRelativa)
                } else {
                    mostrarDialogoAnadirCarpetaRemota(entrada.rutaRelativa)
                }
                true
            } else {
                false
            }
        }
    }

    private fun subirNivel() {
        if (rutaActual.isEmpty()) return
        val padre = if (rutaActual.contains('/')) {
            rutaActual.substringBeforeLast('/')
        } else {
            ""
        }
        cargarDirectorio(padre)
    }

    private fun cargarDirectorio(ruta: String) {
        progreso.visibility = View.VISIBLE
        txtEstado.visibility = View.GONE
        ejecutorAcciones.execute {
            try {
                val resp = ClienteSyncLan.listarDirectorioRemoto(applicationContext, cliente, ruta)
                runOnUiThread {
                    progreso.visibility = View.GONE
                    rutaActual = resp.rutaActual
                    actualSincronizada = resp.estaSincronizadaActual
                    entradasActuales = resp.entradas
                    actualizarCabeceraRuta()
                    adaptador.notifyDataSetChanged()
                    if (entradasActuales.isEmpty()) {
                        txtEstado.text = "Carpeta vacía."
                        txtEstado.visibility = View.VISIBLE
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progreso.visibility = View.GONE
                    txtEstado.text = e.message ?: "No se pudo leer el directorio del cliente."
                    txtEstado.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun actualizarCabeceraRuta() {
        val carpetas = entradasActuales.count { it.esDirectorio }
        val archivos = entradasActuales.size - carpetas
        val base = if (rutaActual.isEmpty()) "/ (Almacenamiento)" else "/$rutaActual"
        txtRutaActual.text = "$base · $carpetas carp., $archivos arch."
        btnSubirNivel.isEnabled = rutaActual.isNotEmpty()
        btnSubirNivel.alpha = if (rutaActual.isNotEmpty()) 1f else 0.45f

        if (rutaActual.isEmpty()) {
            btnAlternarSyncActual.visibility = View.GONE
        } else {
            btnAlternarSyncActual.visibility = View.VISIBLE
            btnAlternarSyncActual.text = if (actualSincronizada) {
                "✓ Quitar de sync"
            } else {
                "+ Sincronizar carpeta"
            }
        }
    }

    private fun mostrarDialogoAnadirCarpetaRemota(rutaRelativa: String) {
        val opciones = DireccionSync.entries.map { it.etiqueta }.toTypedArray()
        var seleccionada = 0
        AlertDialog.Builder(this)
            .setTitle("Sincronizar /$rutaRelativa")
            .setSingleChoiceItems(opciones, 0) { _, which ->
                seleccionada = which
            }
            .setPositiveButton("Añadir al cliente") { _, _ ->
                val dir = DireccionSync.entries[seleccionada]
                progreso.visibility = View.VISIBLE
                ejecutorAcciones.execute {
                    val msg = try {
                        ClienteSyncLan.anadirCarpetaSyncEnCliente(applicationContext, cliente, rutaRelativa, dir)
                        "Carpeta /$rutaRelativa añadida (${dir.etiqueta})."
                    } catch (e: Exception) {
                        e.message ?: "Error al añadir carpeta."
                    }
                    runOnUiThread {
                        progreso.visibility = View.GONE
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        cargarDirectorio(rutaActual)
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmarQuitarCarpetaRemota(rutaRelativa: String) {
        AlertDialog.Builder(this)
            .setTitle("Quitar carpeta sincronizada")
            .setMessage("¿Dejar de sincronizar «/$rutaRelativa» en ${cliente.nombre}?")
            .setPositiveButton("Quitar") { _, _ ->
                progreso.visibility = View.VISIBLE
                ejecutorAcciones.execute {
                    val msg = try {
                        ClienteSyncLan.eliminarCarpetaSyncEnCliente(
                            applicationContext,
                            cliente,
                            carpetaId = -1L,
                            rutaRelativa = rutaRelativa
                        )
                        "Carpeta /$rutaRelativa eliminada de la sincronización."
                    } catch (e: Exception) {
                        e.message ?: "No se pudo quitar la carpeta."
                    }
                    runOnUiThread {
                        progreso.visibility = View.GONE
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        cargarDirectorio(rutaActual)
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun abrirGestorCarpetasSincronizadas() {
        progreso.visibility = View.VISIBLE
        ejecutorAcciones.execute {
            try {
                val carpetas = ClienteSyncLan.listarCarpetasSyncDeCliente(applicationContext, cliente)
                runOnUiThread {
                    progreso.visibility = View.GONE
                    mostrarDialogoListaCarpetasCliente(carpetas)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progreso.visibility = View.GONE
                    Toast.makeText(
                        this,
                        e.message ?: "No se pudieron consultar las carpetas del cliente.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun mostrarDialogoListaCarpetasCliente(carpetas: List<CarpetaRemotaCliente>) {
        if (carpetas.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Carpetas de ${cliente.nombre}")
                .setMessage("Este cliente todavía no tiene carpetas en sincronización. Navega por sus directorios y pulsa «+ Sincronizar carpeta» (o mantén pulsada cualquier carpeta).")
                .setPositiveButton("Entendido", null)
                .show()
            return
        }

        val etiquetas = carpetas.map { c ->
            "${c.nombreMostrar}\nModo: ${c.direccionSync.etiqueta} · ${c.estadoUltimo}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Carpetas sincronizadas (${carpetas.size})")
            .setItems(etiquetas) { _, idx ->
                mostrarOpcionesCarpetaCliente(carpetas[idx])
            }
            .setNeutralButton("Enviar Servidor → Cliente") { _, _ ->
                progreso.visibility = View.VISIBLE
                ejecutorAcciones.execute {
                    val res = MotorSincronizacion.sincronizarServidorHaciaCliente(applicationContext, cliente, "Servidor")
                    runOnUiThread {
                        progreso.visibility = View.GONE
                        Toast.makeText(this, res.mensaje, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun mostrarOpcionesCarpetaCliente(carpeta: CarpetaRemotaCliente) {
        val opciones = arrayOf(
            "Cambiar a: Cliente → Servidor (caliente)",
            "Cambiar a: Servidor → Cliente",
            "Cambiar a: Bidireccional",
            "Eliminar de sincronización"
        )
        AlertDialog.Builder(this)
            .setTitle(carpeta.nombreMostrar)
            .setItems(opciones) { _, which ->
                progreso.visibility = View.VISIBLE
                ejecutorAcciones.execute {
                    val msg = try {
                        when (which) {
                            0 -> {
                                ClienteSyncLan.cambiarDireccionSyncEnCliente(
                                    applicationContext, cliente, carpeta.id, DireccionSync.CLIENTE_A_SERVIDOR
                                )
                                "Dirección actualizada: Cliente → Servidor."
                            }
                            1 -> {
                                ClienteSyncLan.cambiarDireccionSyncEnCliente(
                                    applicationContext, cliente, carpeta.id, DireccionSync.SERVIDOR_A_CLIENTE
                                )
                                "Dirección actualizada: Servidor → Cliente."
                            }
                            2 -> {
                                ClienteSyncLan.cambiarDireccionSyncEnCliente(
                                    applicationContext, cliente, carpeta.id, DireccionSync.BIDIRECCIONAL
                                )
                                "Dirección actualizada: Bidireccional."
                            }
                            else -> {
                                ClienteSyncLan.eliminarCarpetaSyncEnCliente(
                                    applicationContext, cliente, carpetaId = carpeta.id
                                )
                                "Carpeta eliminada de ${cliente.nombre}."
                            }
                        }
                    } catch (e: Exception) {
                        e.message ?: "No se pudo aplicar el cambio."
                    }
                    runOnUiThread {
                        progreso.visibility = View.GONE
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        cargarDirectorio(rutaActual)
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun formatearTamano(bytes: Long): String {
        val mb = 1024.0 * 1024.0
        return when {
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= 1024L -> "${bytes / 1024L} KB"
            else -> "$bytes B"
        }
    }

    private inner class AdaptadorEntradas : BaseAdapter() {
        private val inflater = LayoutInflater.from(this@ActividadExploradorRemoto)

        override fun getCount(): Int = entradasActuales.size
        override fun getItem(position: Int): Any = entradasActuales[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val vista = convertView ?: inflater.inflate(R.layout.item_entrada_remota, parent, false)
            val entrada = entradasActuales[position]

            val imgMiniatura = vista.findViewById<ImageView>(R.id.imgMiniatura)
            val imgIcono = vista.findViewById<ImageView>(R.id.imgIconoTipo)
            val txtBadge = vista.findViewById<TextView>(R.id.txtBadgeSync)
            val txtNombre = vista.findViewById<TextView>(R.id.txtNombreEntrada)
            val txtMeta = vista.findViewById<TextView>(R.id.txtMetaEntrada)

            txtNombre.text = entrada.nombre
            txtBadge.visibility = if (entrada.estaSincronizada) View.VISIBLE else View.GONE

            val claveCache = "${entrada.rutaRelativa}|${entrada.ultimaModificacion}"
            imgMiniatura.tag = claveCache

            if (entrada.esDirectorio) {
                imgMiniatura.setImageDrawable(null)
                imgIcono.visibility = View.VISIBLE
                imgIcono.setImageResource(R.drawable.ic_carpeta)
                txtMeta.text = if (entrada.estaSincronizada) "Sincronizada" else "Carpeta"
            } else if (entrada.esMultimedia) {
                txtMeta.text = (if (entrada.esVideo) "Vídeo · " else "Foto · ") + formatearTamano(entrada.tamano)
                val cached = cacheMiniaturas.get(claveCache)
                if (cached != null) {
                    imgMiniatura.setImageBitmap(cached)
                    imgIcono.visibility = if (entrada.esVideo) View.VISIBLE else View.GONE
                    if (entrada.esVideo) imgIcono.setImageResource(R.drawable.ic_video)
                } else {
                    imgMiniatura.setImageDrawable(null)
                    imgIcono.visibility = View.VISIBLE
                    imgIcono.setImageResource(if (entrada.esVideo) R.drawable.ic_video else R.drawable.ic_archivo)
                    solicitarMiniaturaAsync(entrada, claveCache, imgMiniatura, imgIcono)
                }
            } else {
                imgMiniatura.setImageDrawable(null)
                imgIcono.visibility = View.VISIBLE
                imgIcono.setImageResource(R.drawable.ic_archivo)
                txtMeta.text = formatearTamano(entrada.tamano)
            }

            return vista
        }
    }

    private fun solicitarMiniaturaAsync(
        entrada: EntradaRemota,
        claveCache: String,
        imgMiniatura: ImageView,
        imgIcono: ImageView
    ) {
        ejecutorMiniaturas.execute {
            try {
                val bytes = ClienteSyncLan.obtenerMiniaturaRemota(applicationContext, cliente, entrada.rutaRelativa)
                    ?: return@execute
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@execute
                cacheMiniaturas.put(claveCache, bmp)
                runOnUiThread {
                    if (imgMiniatura.tag == claveCache) {
                        imgMiniatura.setImageBitmap(bmp)
                        imgIcono.visibility = if (entrada.esVideo) View.VISIBLE else View.GONE
                        if (entrada.esVideo) imgIcono.setImageResource(R.drawable.ic_video)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        const val EXTRA_ID_CLIENTE = "id_cliente"
    }
}
