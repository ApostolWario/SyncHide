package com.ea.synchide

import android.Manifest
import android.accounts.AccountManager
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.CarpetaSincronizacion
import com.ea.synchide.datos.EstiloWidget
import com.ea.synchide.datos.ModoProgramacion
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.SesionBloqueo
import com.ea.synchide.nube.AuthGmailNativo
import com.ea.synchide.nube.OAuthGoogle
import com.ea.synchide.seguridad.ActividadDesbloqueo
import com.ea.synchide.seguridad.GestorVisibilidad
import com.ea.synchide.sincronizacion.ExploradorSaf
import com.ea.synchide.sincronizacion.MotorSincronizacion
import com.ea.synchide.sincronizacion.ProgramadorSync
import com.ea.synchide.sincronizacion.ServicioMonitor
import com.ea.synchide.widget.WidgetAcceso
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Pantalla principal de SyncHide: gestión de carpetas locales SAF,
 * sincronización en caliente y programada con Google Drive, ocultación
 * del icono en el launcher y configuración de PIN y widget discreto.
 */
class ActividadPrincipal : Activity() {

    private lateinit var prefs: PreferenciasSeguras
    private lateinit var db: BaseDatosSync
    private val ejecutor = Executors.newSingleThreadExecutor()

    private var pestanaActual = TAB_CARPETAS
    private var actualizandoControles = false
    private var receptorRegistrado = false

    // Cabecera y pestañas
    private lateinit var btnBloquearAhora: Button
    private lateinit var tabCarpetas: TextView
    private lateinit var tabHorario: TextView
    private lateinit var tabNube: TextView
    private lateinit var tabSeguridad: TextView

    // Paneles
    private lateinit var panelCarpetas: LinearLayout
    private lateinit var panelHorario: LinearLayout
    private lateinit var panelNube: LinearLayout
    private lateinit var panelSeguridad: LinearLayout

    // Panel Carpetas
    private lateinit var txtResumenCuenta: TextView
    private lateinit var txtResumenSync: TextView
    private lateinit var progresoSync: ProgressBar
    private lateinit var btnSincronizarTodo: Button
    private lateinit var btnAnadirCarpeta: Button
    private lateinit var txtSinCarpetas: TextView
    private lateinit var contenedorCarpetas: LinearLayout

    // Panel Horario
    private lateinit var swMonitorCaliente: Switch
    private lateinit var txtEstadoMonitor: TextView
    private lateinit var swProgramacionActiva: Switch
    private lateinit var txtResumenHorario: TextView
    private lateinit var rgModoHorario: RadioGroup
    private lateinit var rbModoIntervalo: RadioButton
    private lateinit var rbModoDiaria: RadioButton
    private lateinit var filaIntervalo: LinearLayout
    private lateinit var spIntervalo: Spinner
    private lateinit var filaHoraDiaria: LinearLayout
    private lateinit var btnElegirHora: Button
    private lateinit var swSoloWifi: Switch
    private lateinit var swSoloCargando: Switch
    private lateinit var swIniciarSistema: Switch
    private lateinit var btnGuardarHorario: Button

    // Panel Nube (Google)
    private lateinit var txtEstadoCuenta: TextView
    private lateinit var txtCuotaDrive: TextView
    private lateinit var btnProbarConexion: Button
    private lateinit var btnDesconectarGoogle: Button
    private lateinit var btnConectarGmailNativo: Button
    private lateinit var btnGuardarRaizDrive: Button
    private lateinit var txtSha1App: TextView
    private lateinit var btnCopiarSha1: Button
    private lateinit var btnToggleAvanzadoGoogle: TextView
    private lateinit var panelOAuthAvanzado: LinearLayout
    private lateinit var edtClientId: EditText
    private lateinit var edtClientSecret: EditText
    private lateinit var edtCarpetaRaizDrive: EditText
    private lateinit var btnConectarGoogle: Button
    private lateinit var btnTokenManual: Button
    private var correoPendienteGmail: String? = null
    private var huellaSha1Actual: String = ""

    // Panel Seguridad
    private lateinit var txtEstadoPin: TextView
    private lateinit var btnConfigurarPin: Button
    private lateinit var btnEliminarPin: Button
    private lateinit var txtEstadoWidgets: TextView
    private lateinit var btnFijarWidget: Button
    private lateinit var spEstiloWidget: Spinner
    private lateinit var edtTituloWidget: EditText
    private lateinit var btnGuardarWidget: Button
    private lateinit var swOcultarIcono: Switch
    private lateinit var swBloquearCapturas: Switch
    private lateinit var txtHistorialEventos: TextView
    private lateinit var btnLimpiarHistorial: TextView

    private val receptorActualizacion = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refrescarTodo()
        }
    }

    private val opcionesIntervalo = listOf(
        15 to "Cada 15 minutos",
        30 to "Cada 30 minutos",
        60 to "Cada 1 hora",
        360 to "Cada 6 horas",
        720 to "Cada 12 horas",
        1440 to "Cada 24 horas"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PreferenciasSeguras(this)
        db = BaseDatosSync.obtener(this)

        if (requiereDesbloqueoPin()) {
            lanzarPantallaDesbloqueo()
            return
        }

        aplicarFlagSegura()
        setContentView(R.layout.actividad_principal)
        enlazarVistas()
        configurarSpinners()
        configurarEventos()

        pestanaActual = intent?.getIntExtra(EXTRA_TAB_INICIAL, TAB_CARPETAS) ?: TAB_CARPETAS
        mostrarPestana(pestanaActual)
        refrescarTodo()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val tab = intent?.getIntExtra(EXTRA_TAB_INICIAL, -1) ?: -1
        if (tab in TAB_CARPETAS..TAB_SEGURIDAD) {
            mostrarPestana(tab)
        }
    }

    override fun onResume() {
        super.onResume()
        if (requiereDesbloqueoPin()) {
            lanzarPantallaDesbloqueo()
            return
        }
        SesionBloqueo.registrarActividad()
        registrarReceptorUi()
        refrescarTodo()
    }

    override fun onPause() {
        anularReceptorUi()
        super.onPause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        SesionBloqueo.registrarActividad()
    }

    override fun onDestroy() {
        ejecutor.shutdown()
        super.onDestroy()
    }

    private fun requiereDesbloqueoPin(): Boolean {
        return prefs.tienePinConfigurado() && !SesionBloqueo.estaDesbloqueada()
    }

    private fun lanzarPantallaDesbloqueo() {
        val intent = Intent(this, ActividadDesbloqueo::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
        finish()
    }

    private fun aplicarFlagSegura() {
        if (prefs.bloquearCapturas) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun registrarReceptorUi() {
        if (receptorRegistrado) return
        val filtro = IntentFilter(MotorSincronizacion.ACCION_ACTUALIZAR_UI)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receptorActualizacion, filtro, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receptorActualizacion, filtro)
        }
        receptorRegistrado = true
    }

    private fun anularReceptorUi() {
        if (!receptorRegistrado) return
        try {
            unregisterReceiver(receptorActualizacion)
        } catch (_: Exception) {
        }
        receptorRegistrado = false
    }

    private fun enlazarVistas() {
        btnBloquearAhora = findViewById(R.id.btnBloquearAhora)
        tabCarpetas = findViewById(R.id.tabCarpetas)
        tabHorario = findViewById(R.id.tabHorario)
        tabNube = findViewById(R.id.tabNube)
        tabSeguridad = findViewById(R.id.tabSeguridad)

        panelCarpetas = findViewById(R.id.panelCarpetas)
        panelHorario = findViewById(R.id.panelHorario)
        panelNube = findViewById(R.id.panelNube)
        panelSeguridad = findViewById(R.id.panelSeguridad)

        txtResumenCuenta = findViewById(R.id.txtResumenCuenta)
        txtResumenSync = findViewById(R.id.txtResumenSync)
        progresoSync = findViewById(R.id.progresoSync)
        btnSincronizarTodo = findViewById(R.id.btnSincronizarTodo)
        btnAnadirCarpeta = findViewById(R.id.btnAnadirCarpeta)
        txtSinCarpetas = findViewById(R.id.txtSinCarpetas)
        contenedorCarpetas = findViewById(R.id.contenedorCarpetas)

        swMonitorCaliente = findViewById(R.id.swMonitorCaliente)
        txtEstadoMonitor = findViewById(R.id.txtEstadoMonitor)
        swProgramacionActiva = findViewById(R.id.swProgramacionActiva)
        txtResumenHorario = findViewById(R.id.txtResumenHorario)
        rgModoHorario = findViewById(R.id.rgModoHorario)
        rbModoIntervalo = findViewById(R.id.rbModoIntervalo)
        rbModoDiaria = findViewById(R.id.rbModoDiaria)
        filaIntervalo = findViewById(R.id.filaIntervalo)
        spIntervalo = findViewById(R.id.spIntervalo)
        filaHoraDiaria = findViewById(R.id.filaHoraDiaria)
        btnElegirHora = findViewById(R.id.btnElegirHora)
        swSoloWifi = findViewById(R.id.swSoloWifi)
        swSoloCargando = findViewById(R.id.swSoloCargando)
        swIniciarSistema = findViewById(R.id.swIniciarSistema)
        btnGuardarHorario = findViewById(R.id.btnGuardarHorario)

        txtEstadoCuenta = findViewById(R.id.txtEstadoCuenta)
        txtCuotaDrive = findViewById(R.id.txtCuotaDrive)
        btnProbarConexion = findViewById(R.id.btnProbarConexion)
        btnDesconectarGoogle = findViewById(R.id.btnDesconectarGoogle)
        btnConectarGmailNativo = findViewById(R.id.btnConectarGmailNativo)
        btnGuardarRaizDrive = findViewById(R.id.btnGuardarRaizDrive)
        txtSha1App = findViewById(R.id.txtSha1App)
        btnCopiarSha1 = findViewById(R.id.btnCopiarSha1)
        btnToggleAvanzadoGoogle = findViewById(R.id.btnToggleAvanzadoGoogle)
        panelOAuthAvanzado = findViewById(R.id.panelOAuthAvanzado)
        edtClientId = findViewById(R.id.edtClientId)
        edtClientSecret = findViewById(R.id.edtClientSecret)
        edtCarpetaRaizDrive = findViewById(R.id.edtCarpetaRaizDrive)
        btnConectarGoogle = findViewById(R.id.btnConectarGoogle)
        btnTokenManual = findViewById(R.id.btnTokenManual)

        huellaSha1Actual = AuthGmailNativo.obtenerHuellaSha1App(this)
        txtSha1App.text = "SHA-1: $huellaSha1Actual"

        txtEstadoPin = findViewById(R.id.txtEstadoPin)
        btnConfigurarPin = findViewById(R.id.btnConfigurarPin)
        btnEliminarPin = findViewById(R.id.btnEliminarPin)
        txtEstadoWidgets = findViewById(R.id.txtEstadoWidgets)
        btnFijarWidget = findViewById(R.id.btnFijarWidget)
        spEstiloWidget = findViewById(R.id.spEstiloWidget)
        edtTituloWidget = findViewById(R.id.edtTituloWidget)
        btnGuardarWidget = findViewById(R.id.btnGuardarWidget)
        swOcultarIcono = findViewById(R.id.swOcultarIcono)
        swBloquearCapturas = findViewById(R.id.swBloquearCapturas)
        txtHistorialEventos = findViewById(R.id.txtHistorialEventos)
        btnLimpiarHistorial = findViewById(R.id.btnLimpiarHistorial)
    }

    private fun configurarSpinners() {
        val adaptadorIntervalo = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            opcionesIntervalo.map { it.second }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spIntervalo.adapter = adaptadorIntervalo

        val adaptadorWidget = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            EstiloWidget.entries.map { it.etiqueta }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spEstiloWidget.adapter = adaptadorWidget
    }

    private fun configurarEventos() {
        tabCarpetas.setOnClickListener { mostrarPestana(TAB_CARPETAS) }
        tabHorario.setOnClickListener { mostrarPestana(TAB_HORARIO) }
        tabNube.setOnClickListener { mostrarPestana(TAB_NUBE) }
        tabSeguridad.setOnClickListener { mostrarPestana(TAB_SEGURIDAD) }

        btnBloquearAhora.setOnClickListener {
            SesionBloqueo.bloquearAhora()
            finish()
        }

        // --- Carpetas ---
        btnAnadirCarpeta.setOnClickListener { abrirSelectorCarpeta() }

        btnSincronizarTodo.setOnClickListener {
            ejecutarSyncEnFondo {
                MotorSincronizacion.sincronizarTodas(applicationContext, "Manual", ignorarRestricciones = true)
            }
        }

        // --- Horario y detección en caliente ---
        swMonitorCaliente.setOnCheckedChangeListener { _, activo ->
            if (actualizandoControles) return@setOnCheckedChangeListener
            if (activo) {
                activarMonitorCaliente()
            } else {
                prefs.monitorCalienteActivo = false
                ServicioMonitor.detener(this)
                db.registrarEvento("MONITOR", "Detección en caliente desactivada.")
                refrescarHorario()
            }
        }

        rgModoHorario.setOnCheckedChangeListener { _, checkedId ->
            val esDiaria = checkedId == R.id.rbModoDiaria
            filaIntervalo.visibility = if (esDiaria) View.GONE else View.VISIBLE
            filaHoraDiaria.visibility = if (esDiaria) View.VISIBLE else View.GONE
        }

        btnElegirHora.setOnClickListener {
            TimePickerDialog(
                this,
                { _, hora, minuto ->
                    prefs.horaDiaria = hora
                    prefs.minutoDiario = minuto
                    btnElegirHora.text = String.format(Locale.getDefault(), "%02d:%02d", hora, minuto)
                },
                prefs.horaDiaria,
                prefs.minutoDiario,
                true
            ).show()
        }

        btnGuardarHorario.setOnClickListener {
            prefs.programacionActiva = swProgramacionActiva.isChecked
            prefs.modoProgramacion = if (rbModoDiaria.isChecked) {
                ModoProgramacion.HORA_DIARIA
            } else {
                ModoProgramacion.INTERVALO
            }
            val pos = spIntervalo.selectedItemPosition.coerceIn(0, opcionesIntervalo.lastIndex)
            prefs.intervaloMinutos = opcionesIntervalo[pos].first
            prefs.soloWifi = swSoloWifi.isChecked
            prefs.soloCargando = swSoloCargando.isChecked
            prefs.iniciarConSistema = swIniciarSistema.isChecked

            ProgramadorSync.aplicarProgramacion(this)
            val resumen = ProgramadorSync.describirProgramacion(prefs)
            db.registrarEvento("HORARIO", "Programación guardada: $resumen")
            refrescarHorario()
            mostrarAviso("Programación guardada: $resumen")
        }

        // --- Google Drive ---
        btnConectarGmailNativo.setOnClickListener {
            guardarCamposOAuth()
            iniciarSelectorCuentaGmail()
        }

        btnGuardarRaizDrive.setOnClickListener {
            prefs.nombreCarpetaRaizDrive = edtCarpetaRaizDrive.text.toString()
            refrescarCarpetas()
            mostrarAviso("Carpeta raíz en Drive: /${prefs.nombreCarpetaRaizDrive}")
        }

        btnCopiarSha1.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("SHA-1 SyncHide", huellaSha1Actual))
            mostrarAviso("Huella SHA-1 copiada al portapapeles.")
        }

        btnToggleAvanzadoGoogle.setOnClickListener {
            val mostrar = panelOAuthAvanzado.visibility != View.VISIBLE
            panelOAuthAvanzado.visibility = if (mostrar) View.VISIBLE else View.GONE
            btnToggleAvanzadoGoogle.text = if (mostrar) {
                "▾ Opciones avanzadas (Client ID / Token manual)"
            } else {
                "▸ Opciones avanzadas (Client ID / Token manual)"
            }
        }

        btnConectarGoogle.setOnClickListener {
            guardarCamposOAuth()
            try {
                val intentAuth = OAuthGoogle(this).crearIntentAutorizacion()
                SesionBloqueo.iniciarFlujoExterno()
                startActivity(intentAuth)
            } catch (e: Exception) {
                mostrarAviso(e.message ?: "No se pudo abrir el inicio de sesión de Google.")
            }
        }

        btnTokenManual.setOnClickListener {
            guardarCamposOAuth()
            mostrarDialogoTokenManual()
        }

        btnProbarConexion.setOnClickListener {
            guardarCamposOAuth()
            progresoSync.visibility = View.VISIBLE
            ejecutor.execute {
                val msg = try {
                    val info = OAuthGoogle(applicationContext).probarConexion()
                    db.registrarEvento("GOOGLE", "Conexión verificada (${info.correo})")
                    "Conexión correcta: ${info.correo.ifEmpty { "Google Drive" }}"
                } catch (e: Exception) {
                    e.message ?: "Error al verificar la conexión."
                }
                runOnUiThread {
                    progresoSync.visibility = View.GONE
                    refrescarTodo()
                    mostrarAviso(msg)
                }
            }
        }

        btnDesconectarGoogle.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Desconectar cuenta Google")
                .setMessage("Se eliminarán los tokens locales. Tus archivos ya respaldados en Google Drive se conservarán.")
                .setPositiveButton("Desconectar") { _, _ ->
                    prefs.cerrarSesionGoogle()
                    db.registrarEvento("GOOGLE", "Cuenta Google desconectada.")
                    refrescarTodo()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        // --- Seguridad y ocultación ---
        btnConfigurarPin.setOnClickListener { mostrarDialogoConfigurarPin() }

        btnEliminarPin.setOnClickListener {
            if (GestorVisibilidad.estaIconoOculto(this)) {
                mostrarAviso("Muestra primero el icono en el launcher antes de quitar el PIN.")
                return@setOnClickListener
            }
            mostrarDialogoEliminarPin()
        }

        btnFijarWidget.setOnClickListener {
            val solicitado = GestorVisibilidad.solicitarFijarWidget(this)
            if (solicitado) {
                mostrarAviso("Confirma en el aviso del sistema para fijar el widget en inicio.")
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Añadir widget manualmente")
                    .setMessage(
                        "Mantén pulsado un espacio vacío de tu pantalla de inicio → Widgets → busca «Notas rápidas» (SyncHide) y colócalo. Al tocarlo te pedirá tu PIN."
                    )
                    .setPositiveButton("Entendido", null)
                    .show()
            }
        }

        btnGuardarWidget.setOnClickListener {
            val pos = spEstiloWidget.selectedItemPosition.coerceIn(0, EstiloWidget.entries.lastIndex)
            prefs.estiloWidget = EstiloWidget.entries[pos]
            prefs.tituloDiscretoWidget = edtTituloWidget.text.toString().trim().ifEmpty { "Notas rápidas" }
            WidgetAcceso.actualizarTodos(this)
            mostrarAviso("Widget actualizado.")
        }

        swOcultarIcono.setOnCheckedChangeListener { _, ocultar ->
            if (actualizandoControles) return@setOnCheckedChangeListener
            if (ocultar) {
                solicitarOcultarIcono()
            } else {
                GestorVisibilidad.establecerIconoOculto(this, false)
                refrescarSeguridad()
                mostrarAviso("Icono visible de nuevo en el launcher.")
            }
        }

        swBloquearCapturas.setOnCheckedChangeListener { _, activo ->
            if (actualizandoControles) return@setOnCheckedChangeListener
            prefs.bloquearCapturas = activo
            aplicarFlagSegura()
        }

        btnLimpiarHistorial.setOnClickListener {
            db.limpiarEventos()
            refrescarSeguridad()
        }
    }

    private fun mostrarPestana(tab: Int) {
        pestanaActual = tab
        panelCarpetas.visibility = if (tab == TAB_CARPETAS) View.VISIBLE else View.GONE
        panelHorario.visibility = if (tab == TAB_HORARIO) View.VISIBLE else View.GONE
        panelNube.visibility = if (tab == TAB_NUBE) View.VISIBLE else View.GONE
        panelSeguridad.visibility = if (tab == TAB_SEGURIDAD) View.VISIBLE else View.GONE

        val tabs = listOf(
            TAB_CARPETAS to tabCarpetas,
            TAB_HORARIO to tabHorario,
            TAB_NUBE to tabNube,
            TAB_SEGURIDAD to tabSeguridad
        )
        for ((indice, vista) in tabs) {
            if (indice == tab) {
                vista.setBackgroundResource(R.drawable.fondo_tab_activa)
                vista.setTextColor(getColor(R.color.blanco))
            } else {
                vista.background = null
                vista.setTextColor(getColor(R.color.texto_claro))
            }
        }
    }

    private fun refrescarTodo() {
        btnBloquearAhora.visibility = if (prefs.tienePinConfigurado()) View.VISIBLE else View.GONE
        refrescarCarpetas()
        refrescarHorario()
        refrescarNube()
        refrescarSeguridad()
    }

    private fun refrescarCarpetas() {
        val correo = prefs.correoCuentaGoogle
        txtResumenCuenta.text = if (prefs.estaConectadoGoogle()) {
            "Google Drive: ${correo.ifEmpty { "Conectado" }}"
        } else {
            "Google Drive: sin conectar (ve a pestaña Google)"
        }

        val ultima = prefs.ultimaSyncGlobal
        val prefijoHora = if (ultima > 0L) "${formatearFecha(ultima)} · " else ""
        txtResumenSync.text = prefijoHora + prefs.ultimoResumenGlobal

        val carpetas = db.listarCarpetas()
        txtSinCarpetas.visibility = if (carpetas.isEmpty()) View.VISIBLE else View.GONE
        contenedorCarpetas.removeAllViews()

        val inflater = LayoutInflater.from(this)
        for (carpeta in carpetas) {
            val item = inflater.inflate(R.layout.item_carpeta, contenedorCarpetas, false)
            vincularItemCarpeta(item, carpeta)
            contenedorCarpetas.addView(item)
        }
    }

    private fun vincularItemCarpeta(vista: View, carpeta: CarpetaSincronizacion) {
        val txtNombre = vista.findViewById<TextView>(R.id.txtNombreCarpeta)
        val txtDestino = vista.findViewById<TextView>(R.id.txtDestinoCarpeta)
        val txtEstado = vista.findViewById<TextView>(R.id.txtEstadoCarpeta)
        val swActiva = vista.findViewById<Switch>(R.id.swCarpetaActiva)
        val chkCaliente = vista.findViewById<CheckBox>(R.id.chkCarpetaCaliente)
        val chkSub = vista.findViewById<CheckBox>(R.id.chkCarpetaSubcarpetas)
        val btnSync = vista.findViewById<Button>(R.id.btnSyncCarpeta)
        val btnEditar = vista.findViewById<Button>(R.id.btnEditarCarpeta)
        val btnQuitar = vista.findViewById<Button>(R.id.btnQuitarCarpeta)

        txtNombre.text = carpeta.nombreMostrar
        txtDestino.text = "Drive: /${prefs.nombreCarpetaRaizDrive}/${carpeta.carpetaRemota}"
        val fechaTxt = if (carpeta.ultimaSincronizacion > 0L) {
            " · ${formatearFecha(carpeta.ultimaSincronizacion)}"
        } else {
            ""
        }
        txtEstado.text = "${carpeta.estadoUltimo}$fechaTxt"

        swActiva.isChecked = carpeta.activa
        chkCaliente.isChecked = carpeta.modoCaliente
        chkSub.isChecked = carpeta.incluirSubcarpetas

        val guardarCambios = {
            db.actualizarOpcionesCarpeta(
                id = carpeta.id,
                activa = swActiva.isChecked,
                modoCaliente = chkCaliente.isChecked,
                incluirSubcarpetas = chkSub.isChecked,
                carpetaRemota = carpeta.carpetaRemota
            )
            if (prefs.monitorCalienteActivo) {
                ServicioMonitor.iniciarORecargar(this)
            }
            WidgetAcceso.actualizarTodos(this)
        }

        swActiva.setOnCheckedChangeListener { _, _ -> guardarCambios() }
        chkCaliente.setOnCheckedChangeListener { _, _ -> guardarCambios() }
        chkSub.setOnCheckedChangeListener { _, _ -> guardarCambios() }

        btnSync.setOnClickListener {
            ejecutarSyncEnFondo {
                MotorSincronizacion.sincronizarCarpeta(applicationContext, carpeta.id, "Manual")
            }
        }

        btnEditar.setOnClickListener {
            val entrada = EditText(this).apply {
                setText(carpeta.carpetaRemota)
                hint = "Nombre de carpeta en Google Drive"
            }
            AlertDialog.Builder(this)
                .setTitle("Carpeta destino en Google Drive")
                .setView(entrada)
                .setPositiveButton("Guardar") { _, _ ->
                    val nuevoNombre = entrada.text.toString().trim().ifEmpty { carpeta.carpetaRemota }
                    db.actualizarOpcionesCarpeta(
                        id = carpeta.id,
                        activa = swActiva.isChecked,
                        modoCaliente = chkCaliente.isChecked,
                        incluirSubcarpetas = chkSub.isChecked,
                        carpetaRemota = nuevoNombre
                    )
                    refrescarCarpetas()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        btnQuitar.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Quitar carpeta")
                .setMessage("¿Dejar de sincronizar «${carpeta.nombreMostrar}»? No borra archivos locales ni en Google Drive.")
                .setPositiveButton("Quitar") { _, _ ->
                    db.eliminarCarpeta(carpeta.id)
                    if (prefs.monitorCalienteActivo) {
                        ServicioMonitor.iniciarORecargar(this)
                    }
                    refrescarTodo()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun refrescarHorario() {
        actualizandoControles = true
        try {
            swMonitorCaliente.isChecked = prefs.monitorCalienteActivo
            val nCalientes = db.listarCarpetasCalientes().size
            txtEstadoMonitor.text = if (prefs.monitorCalienteActivo) {
                "Activo · vigilando $nCalientes carpeta(s)"
            } else {
                "Inactivo ($nCalientes carpeta(s) listas para modo caliente)"
            }

            swProgramacionActiva.isChecked = prefs.programacionActiva
            txtResumenHorario.text = ProgramadorSync.describirProgramacion(prefs)

            val esDiaria = prefs.modoProgramacion == ModoProgramacion.HORA_DIARIA
            rbModoDiaria.isChecked = esDiaria
            rbModoIntervalo.isChecked = !esDiaria
            filaIntervalo.visibility = if (esDiaria) View.GONE else View.VISIBLE
            filaHoraDiaria.visibility = if (esDiaria) View.VISIBLE else View.GONE

            val idxIntervalo = opcionesIntervalo.indexOfFirst { it.first == prefs.intervaloMinutos }
                .takeIf { it >= 0 } ?: 2
            spIntervalo.setSelection(idxIntervalo)

            btnElegirHora.text = String.format(
                Locale.getDefault(),
                "%02d:%02d",
                prefs.horaDiaria,
                prefs.minutoDiario
            )
            swSoloWifi.isChecked = prefs.soloWifi
            swSoloCargando.isChecked = prefs.soloCargando
            swIniciarSistema.isChecked = prefs.iniciarConSistema
        } finally {
            actualizandoControles = false
        }
    }

    private fun refrescarNube() {
        if (prefs.estaConectadoGoogle()) {
            val correo = prefs.correoCuentaGoogle.ifEmpty { "Cuenta Google conectada" }
            val nombre = prefs.nombreCuentaGoogle
            txtEstadoCuenta.text = if (nombre.isNotEmpty() && nombre != correo) {
                "$nombre ($correo)"
            } else {
                correo
            }
            val usada = prefs.cuotaUsadaBytes
            val limite = prefs.cuotaLimiteBytes
            val sufijoModo = if (prefs.modoAuthGoogle == PreferenciasSeguras.MODO_AUTH_GMAIL_NATIVO) {
                " · Gmail nativo"
            } else {
                ""
            }
            txtCuotaDrive.text = if (limite > 0L) {
                "Espacio en Drive: ${formatearTamano(usada)} de ${formatearTamano(limite)}$sufijoModo"
            } else {
                "Sesión activa cifrada con Android Keystore$sufijoModo"
            }
        } else {
            txtEstadoCuenta.text = "Sin cuenta vinculada"
            txtCuotaDrive.text = "Pulsa «Conectar con cuenta Gmail» para vincular tu Google Drive."
        }

        if (!edtClientId.hasFocus()) edtClientId.setText(prefs.clientIdOAuth)
        if (!edtClientSecret.hasFocus()) edtClientSecret.setText(prefs.clientSecretOAuth)
        if (!edtCarpetaRaizDrive.hasFocus()) edtCarpetaRaizDrive.setText(prefs.nombreCarpetaRaizDrive)
    }

    private fun refrescarSeguridad() {
        actualizandoControles = true
        try {
            val tienePin = prefs.tienePinConfigurado()
            txtEstadoPin.text = if (tienePin) {
                "PIN activo (almacenado con hash seguro PBKDF2-SHA256)"
            } else {
                "Sin PIN configurado. Define uno antes de ocultar el icono."
            }
            btnConfigurarPin.text = if (tienePin) "Cambiar PIN" else "Definir PIN"
            btnEliminarPin.visibility = if (tienePin) View.VISIBLE else View.GONE

            val widgets = GestorVisibilidad.cantidadWidgetsColocados(this)
            txtEstadoWidgets.text = if (widgets > 0) {
                "Widgets activos en pantalla de inicio: $widgets"
            } else {
                "Todavía no hay ningún widget colocado en la pantalla de inicio."
            }

            val idxEstilo = EstiloWidget.entries.indexOf(prefs.estiloWidget).coerceAtLeast(0)
            spEstiloWidget.setSelection(idxEstilo)
            if (!edtTituloWidget.hasFocus()) {
                edtTituloWidget.setText(prefs.tituloDiscretoWidget)
            }

            swOcultarIcono.isChecked = GestorVisibilidad.estaIconoOculto(this)
            swBloquearCapturas.isChecked = prefs.bloquearCapturas
        } finally {
            actualizandoControles = false
        }

        val eventos = db.listarEventos(30)
        if (eventos.isEmpty()) {
            txtHistorialEventos.text = "Sin eventos registrados todavía."
        } else {
            txtHistorialEventos.text = eventos.joinToString("\n") { ev ->
                "[${formatearFecha(ev.timestamp)}] ${ev.tipo}: ${ev.mensaje}"
            }
        }
    }

    // --- Selector nativo de cuenta Gmail (Play Services Auth) ---

    private fun iniciarSelectorCuentaGmail() {
        try {
            val intentSelector = AuthGmailNativo.crearIntentSelectorCuenta(prefs.correoCuentaGoogle)
            SesionBloqueo.iniciarFlujoExterno()
            @Suppress("DEPRECATION")
            startActivityForResult(intentSelector, REQ_ELEGIR_CUENTA_GMAIL)
        } catch (_: ActivityNotFoundException) {
            // Si el dispositivo no expone el selector de AccountManager, delegar directo a Play Services
            iniciarAutorizacionGmail(null)
        }
    }

    private fun iniciarAutorizacionGmail(correoCuenta: String?) {
        correoPendienteGmail = correoCuenta
        progresoSync.visibility = View.VISIBLE
        AuthGmailNativo.solicitarAutorizacion(
            activity = this,
            correoCuenta = correoCuenta,
            onTokenListo = { token ->
                completarConexionGmailNativo(correoCuenta, token)
            },
            onRequiereResolucion = { pendingIntent ->
                progresoSync.visibility = View.GONE
                try {
                    SesionBloqueo.iniciarFlujoExterno()
                    @Suppress("DEPRECATION")
                    startIntentSenderForResult(
                        pendingIntent.intentSender,
                        REQ_AUTORIZAR_GMAIL,
                        null,
                        0,
                        0,
                        0
                    )
                } catch (e: IntentSender.SendIntentException) {
                    SesionBloqueo.finalizarFlujoExterno()
                    mostrarAviso("No se pudo abrir la pantalla de permiso de Google: ${e.message ?: "error"}")
                }
            },
            onError = { mensajeError ->
                progresoSync.visibility = View.GONE
                db.registrarEvento("ERROR", "Gmail nativo: $mensajeError")
                refrescarSeguridad()
                AlertDialog.Builder(this)
                    .setTitle("No se pudo vincular la cuenta Gmail")
                    .setMessage(mensajeError)
                    .setPositiveButton("Entendido", null)
                    .show()
            }
        )
    }

    private fun completarConexionGmailNativo(correoElegido: String?, accessToken: String) {
        progresoSync.visibility = View.VISIBLE
        ejecutor.execute {
            val resultado = try {
                val perfil = OAuthGoogle(applicationContext).guardarSesionGmailNativo(correoElegido, accessToken)
                val etiqueta = perfil.correo.ifEmpty { correoElegido.orEmpty().ifEmpty { "Gmail" } }
                db.registrarEvento("GOOGLE", "Cuenta Gmail vinculada: $etiqueta")
                MotorSincronizacion.notificarCambiosUi(applicationContext)
                "Cuenta vinculada: $etiqueta"
            } catch (e: Exception) {
                val err = e.message ?: "Error al verificar la cuenta Gmail."
                db.registrarEvento("ERROR", err)
                err
            }
            runOnUiThread {
                progresoSync.visibility = View.GONE
                refrescarTodo()
                mostrarAviso(resultado)
            }
        }
    }

    // --- Selector SAF de carpetas ---

    private fun abrirSelectorCarpeta() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        }
        SesionBloqueo.iniciarFlujoExterno()
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_SELECCIONAR_CARPETA)
    }

    @Deprecated("Se usa el flujo estándar de Activity sin dependencias externas")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_ELEGIR_CUENTA_GMAIL -> {
                SesionBloqueo.finalizarFlujoExterno()
                if (resultCode != RESULT_OK) return
                val correo = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
                if (!correo.isNullOrBlank()) {
                    iniciarAutorizacionGmail(correo)
                }
            }
            REQ_AUTORIZAR_GMAIL -> {
                SesionBloqueo.finalizarFlujoExterno()
                if (resultCode != RESULT_OK) {
                    mostrarAviso("Permiso de Google Drive cancelado.")
                    return
                }
                try {
                    val token = AuthGmailNativo.extraerTokenDesdeResultado(this, data)
                    completarConexionGmailNativo(correoPendienteGmail, token)
                } catch (e: Exception) {
                    val err = e.message ?: "No se pudo completar la autorización de Gmail."
                    db.registrarEvento("ERROR", err)
                    refrescarSeguridad()
                    mostrarAviso(err)
                }
            }
            REQ_SELECCIONAR_CARPETA -> {
                SesionBloqueo.finalizarFlujoExterno()
                if (resultCode != RESULT_OK) return
                val treeUri: Uri = data?.data ?: return
                try {
                    contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }

                val nombre = ExploradorSaf.obtenerNombreCarpeta(this, treeUri)
                val remota = ExploradorSaf.sugerirNombreRemoto(nombre)
                db.insertarOActualizarCarpeta(
                    CarpetaSincronizacion(
                        uriArbol = treeUri.toString(),
                        nombreMostrar = nombre,
                        carpetaRemota = remota,
                        incluirSubcarpetas = true,
                        modoCaliente = true,
                        activa = true
                    )
                )
                db.registrarEvento("CARPETA", "Carpeta añadida: $nombre → Drive/$remota")
                if (prefs.monitorCalienteActivo) {
                    ServicioMonitor.iniciarORecargar(this)
                }
                WidgetAcceso.actualizarTodos(this)
                refrescarCarpetas()
                mostrarAviso("Carpeta añadida: $nombre")
            }
        }
    }

    // --- Permiso notificaciones y servicio caliente ---

    private fun activarMonitorCaliente() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICACIONES)
            return
        }
        iniciarServicioMonitorConfirmado()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFICACIONES) {
            // El servicio puede arrancar aunque el usuario decida ocultar notificaciones, pero informamos.
            iniciarServicioMonitorConfirmado()
        }
    }

    private fun iniciarServicioMonitorConfirmado() {
        prefs.monitorCalienteActivo = true
        ServicioMonitor.iniciarORecargar(this)
        db.registrarEvento("MONITOR", "Detección en caliente activada.")
        refrescarHorario()
        mostrarAviso("Detección en caliente activada.")
    }

    // --- Sincronización en hilo de fondo ---

    private fun ejecutarSyncEnFondo(tarea: () -> com.ea.synchide.datos.ResultadoSincronizacion) {
        if (MotorSincronizacion.estaSincronizando()) {
            mostrarAviso("Ya hay una sincronización en curso.")
            return
        }
        progresoSync.visibility = View.VISIBLE
        btnSincronizarTodo.isEnabled = false
        ejecutor.execute {
            val res = tarea()
            runOnUiThread {
                progresoSync.visibility = View.GONE
                btnSincronizarTodo.isEnabled = true
                refrescarTodo()
                mostrarAviso(res.mensaje.ifEmpty { "Sincronización finalizada." })
            }
        }
    }

    // --- OAuth y token manual ---

    private fun guardarCamposOAuth() {
        prefs.clientIdOAuth = edtClientId.text.toString()
        prefs.clientSecretOAuth = edtClientSecret.text.toString()
        prefs.nombreCarpetaRaizDrive = edtCarpetaRaizDrive.text.toString()
    }

    private fun mostrarDialogoTokenManual() {
        val contenedor = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val edtAccess = EditText(this).apply {
            hint = "Access Token de Google Drive"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val edtRefresh = EditText(this).apply {
            hint = "Refresh Token (opcional)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        contenedor.addView(edtAccess)
        contenedor.addView(edtRefresh)

        AlertDialog.Builder(this)
            .setTitle("Conectar con token OAuth")
            .setMessage("Pega un token válido con alcance drive.file o drive.")
            .setView(contenedor)
            .setPositiveButton("Conectar") { _, _ ->
                val access = edtAccess.text.toString()
                val refresh = edtRefresh.text.toString()
                progresoSync.visibility = View.VISIBLE
                ejecutor.execute {
                    val msg = try {
                        val info = OAuthGoogle(applicationContext).conectarConTokenManual(access, refresh)
                        db.registrarEvento("GOOGLE", "Token manual verificado (${info.correo})")
                        "Conectado: ${info.correo.ifEmpty { "Google Drive" }}"
                    } catch (e: Exception) {
                        e.message ?: "Token no válido."
                    }
                    runOnUiThread {
                        progresoSync.visibility = View.GONE
                        refrescarTodo()
                        mostrarAviso(msg)
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // --- Diálogos de PIN y ocultación ---

    private fun mostrarDialogoConfigurarPin() {
        val tienePin = prefs.tienePinConfigurado()
        val contenedor = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val edtActual = EditText(this).apply {
            hint = "PIN actual"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val edtNuevo = EditText(this).apply {
            hint = "Nuevo PIN (4 a 8 dígitos)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val edtConfirmar = EditText(this).apply {
            hint = "Repite el nuevo PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }

        if (tienePin) contenedor.addView(edtActual)
        contenedor.addView(edtNuevo)
        contenedor.addView(edtConfirmar)

        AlertDialog.Builder(this)
            .setTitle(if (tienePin) "Cambiar PIN de acceso" else "Definir PIN de acceso")
            .setView(contenedor)
            .setPositiveButton("Guardar") { _, _ ->
                if (tienePin && !prefs.verificarPin(edtActual.text.toString())) {
                    mostrarAviso("El PIN actual no es correcto.")
                    return@setPositiveButton
                }
                val nuevo = edtNuevo.text.toString().trim()
                val confirma = edtConfirmar.text.toString().trim()
                if (nuevo.length !in ActividadDesbloqueo.MIN_DIGITOS_PIN..ActividadDesbloqueo.MAX_DIGITOS_PIN ||
                    !nuevo.all { it.isDigit() }
                ) {
                    mostrarAviso("El PIN debe tener entre 4 y 8 dígitos numéricos.")
                    return@setPositiveButton
                }
                if (nuevo != confirma) {
                    mostrarAviso("Los dos PIN no coinciden.")
                    return@setPositiveButton
                }
                prefs.guardarPin(nuevo)
                SesionBloqueo.marcarDesbloqueada()
                db.registrarEvento("SEGURIDAD", "PIN de desbloqueo actualizado.")
                refrescarTodo()
                mostrarAviso("PIN guardado correctamente.")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun mostrarDialogoEliminarPin() {
        val edtActual = EditText(this).apply {
            hint = "Introduce tu PIN actual"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Quitar PIN de protección")
            .setView(edtActual)
            .setPositiveButton("Quitar") { _, _ ->
                if (prefs.verificarPin(edtActual.text.toString())) {
                    prefs.eliminarPin()
                    db.registrarEvento("SEGURIDAD", "PIN de desbloqueo eliminado.")
                    refrescarTodo()
                    mostrarAviso("PIN eliminado.")
                } else {
                    mostrarAviso("PIN incorrecto.")
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun solicitarOcultarIcono() {
        if (!prefs.tienePinConfigurado()) {
            actualizandoControles = true
            swOcultarIcono.isChecked = false
            actualizandoControles = false
            mostrarAviso("Define primero un PIN antes de ocultar el icono.")
            return
        }

        val widgets = GestorVisibilidad.cantidadWidgetsColocados(this)
        val avisoWidget = if (widgets == 0) {
            "\n\nAviso: todavía no se detecta ningún widget colocado en tu pantalla de inicio. Añádelo antes o justo después para poder volver a abrir SyncHide."
        } else {
            "\n\nTienes $widgets widget(s) activo(s) en la pantalla de inicio para desbloquear con tu PIN."
        }

        AlertDialog.Builder(this)
            .setTitle("Ocultar icono en el launcher")
            .setMessage(
                "SyncHide desaparecerá del cajón de aplicaciones y solo se abrirá tocando el widget e introduciendo tu PIN.$avisoWidget"
            )
            .setPositiveButton("Ocultar ahora") { _, _ ->
                GestorVisibilidad.establecerIconoOculto(this, true)
                WidgetAcceso.actualizarTodos(this)
                refrescarSeguridad()
                mostrarAviso("Icono ocultado. Usa el widget + PIN para entrar.")
            }
            .setNegativeButton("Cancelar") { _, _ ->
                actualizandoControles = true
                swOcultarIcono.isChecked = false
                actualizandoControles = false
            }
            .setOnCancelListener {
                actualizandoControles = true
                swOcultarIcono.isChecked = false
                actualizandoControles = false
            }
            .show()
    }

    // --- Utilidades de formato ---

    private fun formatearFecha(ms: Long): String {
        return SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(ms))
    }

    private fun formatearTamano(bytes: Long): String {
        val gb = 1024.0 * 1024.0 * 1024.0
        val mb = 1024.0 * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.getDefault(), "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.getDefault(), "%.1f MB", bytes / mb)
            else -> "${bytes / 1024L} KB"
        }
    }

    private fun mostrarAviso(texto: String) {
        Toast.makeText(this, texto, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_TAB_INICIAL = "tab_inicial"
        const val TAB_CARPETAS = 0
        const val TAB_HORARIO = 1
        const val TAB_NUBE = 2
        const val TAB_SEGURIDAD = 3

        private const val REQ_SELECCIONAR_CARPETA = 301
        private const val REQ_NOTIFICACIONES = 302
        private const val REQ_ELEGIR_CUENTA_GMAIL = 303
        private const val REQ_AUTORIZAR_GMAIL = 304
    }
}
