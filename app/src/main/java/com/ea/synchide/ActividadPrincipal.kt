package com.ea.synchide

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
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
import com.ea.synchide.datos.DireccionSync
import com.ea.synchide.datos.DispositivoConfianza
import com.ea.synchide.datos.DispositivoDescubierto
import com.ea.synchide.datos.EstiloWidget
import com.ea.synchide.datos.ModoProgramacion
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.datos.ResultadoSincronizacion
import com.ea.synchide.datos.RolRemoto
import com.ea.synchide.datos.SesionBloqueo
import com.ea.synchide.red.ActividadExploradorRemoto
import com.ea.synchide.red.ClienteSyncLan
import com.ea.synchide.red.DescubridorLan
import com.ea.synchide.red.GestorVinculacion
import com.ea.synchide.red.ProtocoloLan
import com.ea.synchide.red.ServidorSyncLan
import com.ea.synchide.seguridad.ActividadDesbloqueo
import com.ea.synchide.seguridad.GestorPermisosAlmacenamiento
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
 * descubrimiento y vinculación de confianza entre dispositivos SyncHide en Wi-Fi local,
 * modo detección en caliente, programación de tareas, ocultación del icono y PIN/widget.
 */
class ActividadPrincipal : Activity() {

    private lateinit var prefs: PreferenciasSeguras
    private lateinit var db: BaseDatosSync
    private val ejecutor = Executors.newSingleThreadExecutor()
    private val handlerUi = Handler(Looper.getMainLooper())

    private var pestanaActual = TAB_CARPETAS
    private var actualizandoControles = false
    private var receptorRegistrado = false

    // Cabecera y pestañas
    private lateinit var btnBloquearAhora: Button
    private lateinit var tabCarpetas: TextView
    private lateinit var tabHorario: TextView
    private lateinit var tabRed: TextView
    private lateinit var tabSeguridad: TextView
    private lateinit var btnFabAccionRapida: TextView

    // Paneles
    private lateinit var panelCarpetas: LinearLayout
    private lateinit var panelHorario: LinearLayout
    private lateinit var panelRed: LinearLayout
    private lateinit var panelSeguridad: LinearLayout

    // Panel Carpetas
    private lateinit var txtResumenRed: TextView
    private lateinit var txtResumenSync: TextView
    private lateinit var txtAnilloCarpetas: TextView
    private lateinit var progresoSync: ProgressBar
    private lateinit var btnSincronizarTodo: Button
    private lateinit var btnAnadirCarpeta: Button
    private lateinit var tarjetaPermisoAlmacenamiento: LinearLayout
    private lateinit var btnConcederPermisoAlmacenamiento: Button
    private lateinit var tarjetaBateriaSinRestricciones: LinearLayout
    private lateinit var btnPermitirBateriaSinRestricciones: Button
    private lateinit var txtContadorCarpetas: TextView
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

    // Panel Red Wi-Fi
    private lateinit var txtInfoDispositivoLocal: TextView
    private lateinit var edtNombreDispositivo: EditText
    private lateinit var btnGuardarNombreDispositivo: Button
    private lateinit var swReceptorWifi: Switch
    private lateinit var txtEstadoBateriaRed: TextView
    private lateinit var btnValidarBateriaRed: Button
    private lateinit var txtCarpetaRecepcion: TextView
    private lateinit var btnElegirCarpetaRecepcion: Button
    private lateinit var cajaCodigoVinculacion: LinearLayout
    private lateinit var txtCodigoVinculacion: TextView
    private lateinit var txtExpiraCodigo: TextView
    private lateinit var btnGenerarCodigo: Button
    private lateinit var txtContadorDescubiertos: TextView
    private lateinit var btnBuscarDispositivos: Button
    private lateinit var btnVincularManualIp: Button
    private lateinit var txtSinDescubiertos: TextView
    private lateinit var contenedorDescubiertos: LinearLayout
    private lateinit var txtContadorConfianza: TextView
    private lateinit var txtSinConfianza: TextView
    private lateinit var contenedorConfianza: LinearLayout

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

    private val refrescoCuentaAtrasCodigo = object : Runnable {
        override fun run() {
            actualizarVistaCodigoVinculacion()
            if (GestorVinculacion.obtenerCodigoVigente() != null) {
                handlerUi.postDelayed(this, 1000L)
            }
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

        if (prefs.receptorWifiActivo) {
            ServidorSyncLan.iniciar(this)
        }
        if (prefs.receptorWifiActivo || prefs.monitorCalienteActivo) {
            ServicioMonitor.sincronizarEstadoServicio(this)
        }
        DescubridorLan.iniciarBusqueda(this)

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
        SesionBloqueo.finalizarFlujoExterno()
        if (requiereDesbloqueoPin()) {
            lanzarPantallaDesbloqueo()
            return
        }
        SesionBloqueo.registrarActividad()
        registrarReceptorUi()
        if (prefs.receptorWifiActivo && !ServidorSyncLan.estaActivo()) {
            ServidorSyncLan.iniciar(this)
        }
        if (prefs.receptorWifiActivo || prefs.monitorCalienteActivo) {
            ServicioMonitor.sincronizarEstadoServicio(this)
        }
        DescubridorLan.iniciarBusqueda(this)
        refrescarTodo()
        handlerUi.removeCallbacks(refrescoCuentaAtrasCodigo)
        handlerUi.post(refrescoCuentaAtrasCodigo)
    }

    override fun onPause() {
        handlerUi.removeCallbacks(refrescoCuentaAtrasCodigo)
        anularReceptorUi()
        if (!prefs.monitorCalienteActivo && !prefs.receptorWifiActivo) {
            DescubridorLan.detenerBusqueda()
        }
        super.onPause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        SesionBloqueo.registrarActividad()
    }

    override fun onDestroy() {
        handlerUi.removeCallbacksAndMessages(null)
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
        tabRed = findViewById(R.id.tabRed)
        tabSeguridad = findViewById(R.id.tabSeguridad)
        btnFabAccionRapida = findViewById(R.id.btnFabAccionRapida)

        panelCarpetas = findViewById(R.id.panelCarpetas)
        panelHorario = findViewById(R.id.panelHorario)
        panelRed = findViewById(R.id.panelRed)
        panelSeguridad = findViewById(R.id.panelSeguridad)

        txtResumenRed = findViewById(R.id.txtResumenRed)
        txtResumenSync = findViewById(R.id.txtResumenSync)
        txtAnilloCarpetas = findViewById(R.id.txtAnilloCarpetas)
        progresoSync = findViewById(R.id.progresoSync)
        btnSincronizarTodo = findViewById(R.id.btnSincronizarTodo)
        btnAnadirCarpeta = findViewById(R.id.btnAnadirCarpeta)
        tarjetaPermisoAlmacenamiento = findViewById(R.id.tarjetaPermisoAlmacenamiento)
        btnConcederPermisoAlmacenamiento = findViewById(R.id.btnConcederPermisoAlmacenamiento)
        tarjetaBateriaSinRestricciones = findViewById(R.id.tarjetaBateriaSinRestricciones)
        btnPermitirBateriaSinRestricciones = findViewById(R.id.btnPermitirBateriaSinRestricciones)
        txtContadorCarpetas = findViewById(R.id.txtContadorCarpetas)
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

        txtInfoDispositivoLocal = findViewById(R.id.txtInfoDispositivoLocal)
        edtNombreDispositivo = findViewById(R.id.edtNombreDispositivo)
        btnGuardarNombreDispositivo = findViewById(R.id.btnGuardarNombreDispositivo)
        swReceptorWifi = findViewById(R.id.swReceptorWifi)
        txtEstadoBateriaRed = findViewById(R.id.txtEstadoBateriaRed)
        btnValidarBateriaRed = findViewById(R.id.btnValidarBateriaRed)
        txtCarpetaRecepcion = findViewById(R.id.txtCarpetaRecepcion)
        btnElegirCarpetaRecepcion = findViewById(R.id.btnElegirCarpetaRecepcion)
        cajaCodigoVinculacion = findViewById(R.id.cajaCodigoVinculacion)
        txtCodigoVinculacion = findViewById(R.id.txtCodigoVinculacion)
        txtExpiraCodigo = findViewById(R.id.txtExpiraCodigo)
        btnGenerarCodigo = findViewById(R.id.btnGenerarCodigo)
        txtContadorDescubiertos = findViewById(R.id.txtContadorDescubiertos)
        btnBuscarDispositivos = findViewById(R.id.btnBuscarDispositivos)
        btnVincularManualIp = findViewById(R.id.btnVincularManualIp)
        txtSinDescubiertos = findViewById(R.id.txtSinDescubiertos)
        contenedorDescubiertos = findViewById(R.id.contenedorDescubiertos)
        txtContadorConfianza = findViewById(R.id.txtContadorConfianza)
        txtSinConfianza = findViewById(R.id.txtSinConfianza)
        contenedorConfianza = findViewById(R.id.contenedorConfianza)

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
        aplicarMargenesSistema()
    }

    private fun aplicarMargenesSistema() {
        val raiz = findViewById<View>(R.id.raizPrincipal)
        val cabecera = findViewById<View>(R.id.cabeceraPrincipal)
        val contenedorInferior = findViewById<View>(R.id.contenedorBarraInferior)
        val barraInferior = findViewById<View>(R.id.barraInferiorNav)
        val padTopBase = cabecera.paddingTop
        val padBottomBarraBase = barraInferior.paddingBottom
        val alturaContenedorBase = contenedorInferior.layoutParams.height
        val alturaBarraBase = barraInferior.layoutParams.height

        raiz.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = sys.top
                bottom = sys.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            cabecera.setPadding(
                cabecera.paddingLeft,
                padTopBase + top,
                cabecera.paddingRight,
                cabecera.paddingBottom
            )
            barraInferior.setPadding(
                barraInferior.paddingLeft,
                barraInferior.paddingTop,
                barraInferior.paddingRight,
                padBottomBarraBase + bottom
            )
            barraInferior.layoutParams = barraInferior.layoutParams.apply {
                height = alturaBarraBase + bottom
            }
            contenedorInferior.layoutParams = contenedorInferior.layoutParams.apply {
                height = alturaContenedorBase + bottom
            }
            insets
        }
        raiz.requestApplyInsets()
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
        tabRed.setOnClickListener { mostrarPestana(TAB_RED) }
        tabSeguridad.setOnClickListener { mostrarPestana(TAB_SEGURIDAD) }
        btnFabAccionRapida.setOnClickListener {
            if (pestanaActual == TAB_RED) {
                btnGenerarCodigo.performClick()
            } else {
                abrirSelectorCarpeta(REQ_SELECCIONAR_CARPETA, escritura = false)
            }
        }

        btnBloquearAhora.setOnClickListener {
            SesionBloqueo.bloquearAhora()
            finish()
        }

        // --- Carpetas ---
        btnAnadirCarpeta.setOnClickListener { abrirSelectorCarpeta(REQ_SELECCIONAR_CARPETA, escritura = false) }

        btnConcederPermisoAlmacenamiento.setOnClickListener {
            GestorPermisosAlmacenamiento.solicitarPermisoCompleto(this)
        }

        btnPermitirBateriaSinRestricciones.setOnClickListener {
            GestorPermisosAlmacenamiento.solicitarBateriaSinRestricciones(this)
        }

        btnValidarBateriaRed.setOnClickListener {
            GestorPermisosAlmacenamiento.solicitarBateriaSinRestricciones(this)
        }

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
                ServicioMonitor.sincronizarEstadoServicio(this)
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

        // --- Red Wi-Fi local y vinculación ---
        btnGuardarNombreDispositivo.setOnClickListener {
            prefs.nombreDispositivoLocal = edtNombreDispositivo.text.toString()
            if (ServidorSyncLan.estaActivo()) {
                DescubridorLan.iniciarAnuncio(this, ServidorSyncLan.puertoActivo)
            }
            refrescarRed()
            mostrarAviso("Nombre actualizado: ${prefs.nombreDispositivoLocal}")
        }

        swReceptorWifi.setOnCheckedChangeListener { _, activo ->
            if (actualizandoControles) return@setOnCheckedChangeListener
            prefs.receptorWifiActivo = activo
            if (activo) {
                val puerto = ServidorSyncLan.iniciar(this)
                ServicioMonitor.sincronizarEstadoServicio(this)
                db.registrarEvento("RED", "Receptor Wi-Fi iniciado en segundo plano (puerto $puerto).")
                verificarBateriaSinRestriccionesConAviso()
            } else {
                GestorVinculacion.cancelarCodigoTemporal()
                ServidorSyncLan.detener(this)
                ServicioMonitor.sincronizarEstadoServicio(this)
                db.registrarEvento("RED", "Receptor Wi-Fi detenido.")
            }
            refrescarRed()
        }

        btnElegirCarpetaRecepcion.setOnClickListener {
            abrirSelectorCarpeta(REQ_CARPETA_RECEPCION, escritura = true)
        }

        btnElegirCarpetaRecepcion.setOnLongClickListener {
            if (prefs.uriCarpetaRecepcion.isNotBlank()) {
                AlertDialog.Builder(this)
                    .setTitle("Restablecer carpeta de recepción")
                    .setMessage("¿Volver a usar la ruta por defecto /storage/emulated/0/<nombre_cliente>/?")
                    .setPositiveButton("Restablecer") { _, _ ->
                        prefs.uriCarpetaRecepcion = ""
                        prefs.nombreCarpetaRecepcion = "/storage/emulated/0/<nombre_cliente>/"
                        db.registrarEvento("RED", "Carpeta de recepción restablecida a /storage/emulated/0/<nombre_cliente>/.")
                        refrescarRed()
                        mostrarAviso("Ruta por defecto restablecida.")
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
                true
            } else {
                false
            }
        }

        btnGenerarCodigo.setOnClickListener {
            if (!ServidorSyncLan.estaActivo()) {
                prefs.receptorWifiActivo = true
                ServidorSyncLan.iniciar(this)
            }
            GestorVinculacion.generarCodigoTemporal()
            handlerUi.removeCallbacks(refrescoCuentaAtrasCodigo)
            handlerUi.post(refrescoCuentaAtrasCodigo)
            refrescarRed()
            mostrarAviso("Código de vinculación activo durante 3 minutos.")
        }

        btnBuscarDispositivos.setOnClickListener {
            DescubridorLan.iniciarBusqueda(this)
            DescubridorLan.enviarSondaUdp(this)
            mostrarAviso("Buscando otros dispositivos SyncHide en tu red Wi-Fi…")
            handlerUi.postDelayed({ refrescarRed() }, 1500L)
        }

        btnVincularManualIp.setOnClickListener {
            mostrarDialogoVincularManualIp()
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
        panelRed.visibility = if (tab == TAB_RED) View.VISIBLE else View.GONE
        panelSeguridad.visibility = if (tab == TAB_SEGURIDAD) View.VISIBLE else View.GONE

        val tabs = listOf(
            TAB_CARPETAS to tabCarpetas,
            TAB_HORARIO to tabHorario,
            TAB_RED to tabRed,
            TAB_SEGURIDAD to tabSeguridad
        )
        for ((indice, vista) in tabs) {
            if (indice == tab) {
                vista.setBackgroundResource(R.drawable.fondo_tab_activa)
                vista.setTextColor(getColor(R.color.blanco))
            } else {
                vista.background = null
                vista.setTextColor(getColor(R.color.tinta_suave))
            }
        }
    }

    private fun refrescarTodo() {
        btnBloquearAhora.visibility = if (prefs.tienePinConfigurado()) View.VISIBLE else View.GONE
        refrescarCarpetas()
        refrescarHorario()
        refrescarRed()
        refrescarSeguridad()
    }

    private fun refrescarCarpetas() {
        val tienePermiso = GestorPermisosAlmacenamiento.tienePermisoCompleto(this)
        tarjetaPermisoAlmacenamiento.visibility = if (tienePermiso) View.GONE else View.VISIBLE

        val bateriaOk = GestorPermisosAlmacenamiento.estaBateriaSinRestricciones(this)
        tarjetaBateriaSinRestricciones.visibility = if (bateriaOk) View.GONE else View.VISIBLE

        val servidores = db.listarServidoresActivos()
        val clientes = db.listarClientesActivos()
        val enLineaSrv = servidores.count { GestorVinculacion.estaEnLinea(it.idDispositivo) }
        val enLineaCli = clientes.count { GestorVinculacion.estaEnLinea(it.idDispositivo) }
        txtResumenRed.text = when {
            servidores.isEmpty() && clientes.isEmpty() ->
                "Red Wi-Fi: sin dispositivos vinculados (ve a Red Wi-Fi)"
            servidores.isNotEmpty() && clientes.isEmpty() ->
                "Modo Cliente → ${servidores.size} Servidor(es) ($enLineaSrv en línea)"
            clientes.isNotEmpty() && servidores.isEmpty() ->
                "Modo Servidor ← ${clientes.size} Cliente(s) ($enLineaCli en línea)"
            else ->
                "Red Wi-Fi: ${servidores.size} Servidor(es) · ${clientes.size} Cliente(s)"
        }

        val ultima = prefs.ultimaSyncGlobal
        val prefijoHora = if (ultima > 0L) "${formatearFecha(ultima)} · " else ""
        txtResumenSync.text = prefijoHora + prefs.ultimoResumenGlobal

        val carpetas = db.listarCarpetas()
        txtContadorCarpetas.text = carpetas.size.toString()
        txtAnilloCarpetas.text = carpetas.count { it.activa }.toString()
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
        txtDestino.text = "Modo: ${carpeta.direccionSync.etiqueta} · /${prefs.nombreDispositivoLocal}/${carpeta.carpetaRemota}"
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
                hint = "Nombre de carpeta en el dispositivo receptor"
            }
            AlertDialog.Builder(this)
                .setTitle("Nombre de carpeta destino")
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
                .setMessage("¿Dejar de sincronizar «${carpeta.nombreMostrar}»? No borra archivos locales ni recibidos.")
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

    private fun refrescarRed() {
        actualizandoControles = true
        try {
            val ip = ProtocoloLan.obtenerIpLocalWifi()
            val estadoSrv = if (ServidorSyncLan.estaActivo()) {
                "Activo en $ip:${ServidorSyncLan.puertoActivo}"
            } else {
                "Detenido (IP Wi-Fi: $ip)"
            }
            txtInfoDispositivoLocal.text = "ID: ${prefs.idDispositivoLocal.take(8)} · $estadoSrv"
            if (!edtNombreDispositivo.hasFocus()) {
                edtNombreDispositivo.setText(prefs.nombreDispositivoLocal)
            }
            swReceptorWifi.isChecked = prefs.receptorWifiActivo
            val bateriaSinRestricciones = GestorPermisosAlmacenamiento.estaBateriaSinRestricciones(this)
            if (bateriaSinRestricciones) {
                txtEstadoBateriaRed.text = "✓ Batería sin restricciones (streaming en segundo plano listo)"
                txtEstadoBateriaRed.setTextColor(getColor(R.color.verde_ok))
                btnValidarBateriaRed.visibility = View.GONE
            } else {
                txtEstadoBateriaRed.text = "⚠ Batería restringida: el streaming puede cortarse en segundo plano"
                txtEstadoBateriaRed.setTextColor(getColor(R.color.rojo_alerta))
                btnValidarBateriaRed.visibility = View.VISIBLE
            }
            txtCarpetaRecepcion.text = if (prefs.uriCarpetaRecepcion.isBlank()) {
                if (GestorPermisosAlmacenamiento.tienePermisoCompleto(this)) {
                    "Carpeta de recepción: /storage/emulated/0/<nombre_cliente>/"
                } else {
                    "Carpeta de recepción: interna (activa «Acceso a todos los archivos» para guardar en /storage/emulated/0/<nombre_cliente>/)"
                }
            } else {
                "Carpeta de recepción: ${prefs.nombreCarpetaRecepcion} (mantén pulsado para volver a /storage/emulated/0/)"
            }
        } finally {
            actualizandoControles = false
        }

        actualizarVistaCodigoVinculacion()

        val confiables = db.listarDispositivosConfianza()
        val idsConfiables = confiables.map { it.idDispositivo }.toSet()

        // Lista de dispositivos descubiertos (excluyendo los ya vinculados)
        val descubiertos = GestorVinculacion.listarDescubiertos()
            .filter { it.idDispositivo !in idsConfiables }

        txtContadorDescubiertos.text = descubiertos.size.toString()
        txtSinDescubiertos.visibility = if (descubiertos.isEmpty()) View.VISIBLE else View.GONE
        contenedorDescubiertos.removeAllViews()
        val inflater = LayoutInflater.from(this)

        for (disp in descubiertos) {
            val item = inflater.inflate(R.layout.item_dispositivo_descubierto, contenedorDescubiertos, false)
            vincularItemDescubierto(item, disp)
            contenedorDescubiertos.addView(item)
        }

        // Lista de dispositivos de confianza
        txtContadorConfianza.text = confiables.size.toString()
        txtSinConfianza.visibility = if (confiables.isEmpty()) View.VISIBLE else View.GONE
        contenedorConfianza.removeAllViews()
        for (peer in confiables) {
            val item = inflater.inflate(R.layout.item_dispositivo_confianza, contenedorConfianza, false)
            vincularItemConfianza(item, peer)
            contenedorConfianza.addView(item)
        }
    }

    private fun actualizarVistaCodigoVinculacion() {
        val vigente = GestorVinculacion.obtenerCodigoVigente()
        if (vigente == null) {
            cajaCodigoVinculacion.visibility = View.GONE
        } else {
            cajaCodigoVinculacion.visibility = View.VISIBLE
            val formateado = "${vigente.first.substring(0, 3)} ${vigente.first.substring(3)}"
            txtCodigoVinculacion.text = formateado
            txtExpiraCodigo.text = "Válido durante ${vigente.second} s"
        }
    }

    private fun vincularItemDescubierto(vista: View, disp: DispositivoDescubierto) {
        vista.findViewById<TextView>(R.id.txtNombreDescubierto).text = disp.nombre
        vista.findViewById<TextView>(R.id.txtDireccionDescubierto).text = "${disp.ip}:${disp.puerto}"
        vista.findViewById<Button>(R.id.btnVincularDescubierto).setOnClickListener {
            mostrarDialogoIntroducirCodigo(disp.nombre, disp.ip, disp.puerto)
        }
    }

    private fun vincularItemConfianza(vista: View, peer: DispositivoConfianza) {
        val txtNombre = vista.findViewById<TextView>(R.id.txtNombreConfianza)
        val txtRol = vista.findViewById<TextView>(R.id.txtRolConfianza)
        val txtDetalle = vista.findViewById<TextView>(R.id.txtDetalleConfianza)
        val swActivo = vista.findViewById<Switch>(R.id.swDispositivoActivo)
        val btnExplorar = vista.findViewById<Button>(R.id.btnExplorarCliente)
        val btnProbar = vista.findViewById<Button>(R.id.btnProbarDispositivo)
        val btnRevocar = vista.findViewById<Button>(R.id.btnRevocarDispositivo)

        val enLinea = GestorVinculacion.estaEnLinea(peer.idDispositivo)
        val etiquetaLinea = if (enLinea) "● En línea" else "○ Sin detectar ahora"
        txtNombre.text = "${peer.nombre}  $etiquetaLinea"

        if (peer.rolRemoto == RolRemoto.CLIENTE) {
            val carpetaCliente = ProtocoloLan.sanitizarSegmento(peer.nombre)
            txtRol.text = "CLIENTE vinculado · Este teléfono es SERVIDOR (carpeta: /$carpetaCliente)"
            btnExplorar.visibility = View.VISIBLE
            btnExplorar.setOnClickListener {
                val intent = Intent(this, ActividadExploradorRemoto::class.java).apply {
                    putExtra(ActividadExploradorRemoto.EXTRA_ID_CLIENTE, peer.idDispositivo)
                }
                startActivity(intent)
            }
        } else {
            txtRol.text = "SERVIDOR vinculado · Este teléfono es CLIENTE"
            btnExplorar.visibility = View.GONE
        }

        val ultimaTxt = if (peer.ultimaConexion > 0L) {
            " · Última: ${formatearFecha(peer.ultimaConexion)}"
        } else {
            ""
        }
        txtDetalle.text = "${peer.ultimaIp}:${peer.puerto}$ultimaTxt"
        swActivo.isChecked = peer.activo

        swActivo.setOnCheckedChangeListener { _, activo ->
            db.cambiarEstadoDispositivo(peer.id, activo)
            refrescarCarpetas()
        }

        btnProbar.setOnClickListener {
            progresoSync.visibility = View.VISIBLE
            ejecutor.execute {
                val msg = try {
                    ClienteSyncLan.probarConexion(applicationContext, peer)
                } catch (e: Exception) {
                    "Sin respuesta de ${peer.nombre}: ${e.message ?: "error"}"
                }
                runOnUiThread {
                    progresoSync.visibility = View.GONE
                    refrescarTodo()
                    mostrarAviso(msg)
                }
            }
        }

        btnRevocar.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Revocar confianza")
                .setMessage("¿Eliminar la relación de confianza con «${peer.nombre}»? Ya no podrá enviar ni recibir archivos hasta volver a vincularlo.")
                .setPositiveButton("Revocar") { _, _ ->
                    db.revocarDispositivo(peer.id)
                    db.registrarEvento("SEGURIDAD", "Confianza revocada con ${peer.nombre}.")
                    refrescarTodo()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun mostrarDialogoIntroducirCodigo(nombre: String, ip: String, puerto: Int) {
        val edtCodigo = EditText(this).apply {
            hint = "Código de 6 dígitos mostrado en $nombre"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        AlertDialog.Builder(this)
            .setTitle("Vincular con $nombre")
            .setMessage("Introduce el código temporal de 6 dígitos generado en el otro SyncHide ($ip:$puerto).")
            .setView(edtCodigo)
            .setPositiveButton("Establecer confianza") { _, _ ->
                ejecutarVinculacion(ip, puerto, edtCodigo.text.toString())
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun mostrarDialogoVincularManualIp() {
        val cont = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 8)
        }
        val edtIp = EditText(this).apply {
            hint = "IP local del otro teléfono (ej. 192.168.1.45)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val edtPuerto = EditText(this).apply {
            hint = "Puerto (por defecto ${PreferenciasSeguras.PUERTO_DEFECTO_LAN})"
            setText(PreferenciasSeguras.PUERTO_DEFECTO_LAN.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val edtCodigo = EditText(this).apply {
            hint = "Código de vinculación (6 dígitos)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        cont.addView(edtIp)
        cont.addView(edtPuerto)
        cont.addView(edtCodigo)

        AlertDialog.Builder(this)
            .setTitle("Vincular por IP manual")
            .setView(cont)
            .setPositiveButton("Vincular") { _, _ ->
                val ip = edtIp.text.toString().trim()
                val puerto = edtPuerto.text.toString().toIntOrNull() ?: PreferenciasSeguras.PUERTO_DEFECTO_LAN
                if (ip.isEmpty()) {
                    mostrarAviso("Introduce una dirección IP local.")
                    return@setPositiveButton
                }
                ejecutarVinculacion(ip, puerto, edtCodigo.text.toString())
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun ejecutarVinculacion(ip: String, puerto: Int, codigo: String) {
        progresoSync.visibility = View.VISIBLE
        ejecutor.execute {
            val msg = try {
                val peer = ClienteSyncLan.vincularConDispositivo(applicationContext, ip, puerto, codigo)
                "Relación de confianza establecida con ${peer.nombre}"
            } catch (e: Exception) {
                val err = e.message ?: "No se pudo completar la vinculación."
                db.registrarEvento("ERROR", "Vinculación ($ip): $err")
                err
            }
            runOnUiThread {
                progresoSync.visibility = View.GONE
                refrescarTodo()
                mostrarAviso(msg)
            }
        }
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

    // --- Selector SAF de carpetas ---

    private fun abrirSelectorCarpeta(codigoPeticion: Int, escritura: Boolean) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
            (if (escritura) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(flags)
        }
        SesionBloqueo.iniciarFlujoExterno()
        @Suppress("DEPRECATION")
        startActivityForResult(intent, codigoPeticion)
    }

    @Deprecated("Se usa el flujo estándar de Activity sin dependencias externas")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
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
                val rutaRel = ExploradorSaf.extraerRutaRelativaSiExiste(treeUri.toString())
                val identificador = if (rutaRel != null && GestorPermisosAlmacenamiento.tienePermisoCompleto(this)) {
                    ExploradorSaf.crearIdentificadorRutaLocal(rutaRel)
                } else {
                    treeUri.toString()
                }
                db.insertarOActualizarCarpeta(
                    CarpetaSincronizacion(
                        uriArbol = identificador,
                        nombreMostrar = nombre,
                        carpetaRemota = remota,
                        incluirSubcarpetas = true,
                        modoCaliente = true,
                        activa = true,
                        direccionSync = DireccionSync.CLIENTE_A_SERVIDOR
                    )
                )
                db.registrarEvento("CARPETA", "Carpeta añadida: $nombre → /$remota")
                if (prefs.monitorCalienteActivo) {
                    ServicioMonitor.iniciarORecargar(this)
                }
                WidgetAcceso.actualizarTodos(this)
                refrescarCarpetas()
                mostrarAviso("Carpeta añadida: $nombre")
            }
            REQ_CARPETA_RECEPCION -> {
                SesionBloqueo.finalizarFlujoExterno()
                if (resultCode != RESULT_OK) return
                val treeUri: Uri = data?.data ?: return
                try {
                    contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
                val nombre = ExploradorSaf.obtenerNombreCarpeta(this, treeUri)
                prefs.uriCarpetaRecepcion = treeUri.toString()
                prefs.nombreCarpetaRecepcion = nombre
                db.registrarEvento("RED", "Carpeta de recepción configurada: $nombre")
                refrescarRed()
                mostrarAviso("Carpeta de recepción: $nombre")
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
            iniciarServicioMonitorConfirmado()
        } else if (requestCode == GestorPermisosAlmacenamiento.REQ_PERMISOS_ALMACENAMIENTO) {
            refrescarCarpetas()
        }
    }

    private fun iniciarServicioMonitorConfirmado() {
        prefs.monitorCalienteActivo = true
        ServicioMonitor.sincronizarEstadoServicio(this)
        db.registrarEvento("MONITOR", "Detección en caliente activada.")
        refrescarHorario()
        mostrarAviso("Detección en caliente activada.")
        verificarBateriaSinRestriccionesConAviso()
    }

    private fun verificarBateriaSinRestriccionesConAviso() {
        if (GestorPermisosAlmacenamiento.estaBateriaSinRestricciones(this)) return
        AlertDialog.Builder(this)
            .setTitle("Batería sin restricciones recomendada")
            .setMessage(
                "Para que SyncHide mantenga el streaming de fotos/vídeos y la sincronización en segundo plano sin que Android la detenga al apagar la pantalla, concede «Batería sin restricciones»."
            )
            .setPositiveButton("Configurar ahora") { _, _ ->
                GestorPermisosAlmacenamiento.solicitarBateriaSinRestricciones(this)
            }
            .setNegativeButton("Más tarde", null)
            .show()
    }

    // --- Sincronización en hilo de fondo ---

    private fun ejecutarSyncEnFondo(tarea: () -> ResultadoSincronizacion) {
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

    private fun formatearFecha(ms: Long): String {
        return SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(ms))
    }

    private fun mostrarAviso(texto: String) {
        Toast.makeText(this, texto, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_TAB_INICIAL = "tab_inicial"
        const val TAB_CARPETAS = 0
        const val TAB_HORARIO = 1
        const val TAB_RED = 2
        const val TAB_SEGURIDAD = 3

        private const val REQ_SELECCIONAR_CARPETA = 301
        private const val REQ_NOTIFICACIONES = 302
        private const val REQ_CARPETA_RECEPCION = 303
    }
}
