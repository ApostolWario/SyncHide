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
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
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
import com.ea.synchide.datos.RolLocal
import com.ea.synchide.datos.RolRemoto
import com.ea.synchide.datos.SesionBloqueo
import com.ea.synchide.red.ActividadEscanerQr
import com.ea.synchide.red.ActividadExploradorRemoto
import com.ea.synchide.red.CacheStreamServidor
import com.ea.synchide.red.ClienteSyncLan
import com.ea.synchide.red.ComprobadorActualizaciones
import com.ea.synchide.red.DescubridorLan
import com.ea.synchide.red.GestorVinculacion
import com.ea.synchide.red.InfoActualizacion
import com.ea.synchide.red.ProtocoloLan
import com.ea.synchide.red.QrVinculacion
import com.ea.synchide.red.ServidorSyncLan
import com.ea.synchide.seguridad.ActividadDesbloqueo
import com.ea.synchide.seguridad.CamuflajeDiagnostico
import com.ea.synchide.seguridad.GestorPermisosAlmacenamiento
import com.ea.synchide.seguridad.GestorVisibilidad
import com.ea.synchide.sincronizacion.ExploradorSaf
import com.ea.synchide.sincronizacion.MotorSincronizacion
import com.ea.synchide.sincronizacion.ProgramadorSync
import com.ea.synchide.widget.WidgetAcceso
import com.ea.synchide.widget.WidgetServidorHosts
import com.ea.synchide.widget.WidgetStealth
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pantalla principal de SyncHide: gestión de carpetas locales SAF,
 * descubrimiento y vinculación de confianza entre dispositivos SyncHide en Wi-Fi local,
 * modo detección en caliente, programación de tareas, ocultación del icono y PIN/widget.
 */
class ActividadPrincipal : Activity() {

    private lateinit var prefs: PreferenciasSeguras
    private lateinit var db: BaseDatosSync
    private val ejecutor = Executors.newSingleThreadExecutor()
    private val ejecutorCoordinadorPresencia = Executors.newSingleThreadExecutor()
    private val ejecutorPresencia = Executors.newFixedThreadPool(4)
    private val sondeoPresenciaEnCurso = AtomicBoolean(false)
    private val handlerUi = Handler(Looper.getMainLooper())

    private var pestanaActual = TAB_CARPETAS
    private var actualizandoControles = false
    private var receptorRegistrado = false
    private var ultimoMapaPresencia: Map<String, Boolean> = emptyMap()

    // Cabecera y pestañas
    private lateinit var txtSubtituloCabecera: TextView
    private lateinit var btnBloquearAhora: Button
    private lateinit var tabCarpetas: TextView
    private lateinit var tabHorario: TextView
    private lateinit var tabClientesServidor: TextView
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

    // Barra global de progreso y cancelación
    private lateinit var tarjetaProgresoSync: LinearLayout
    private lateinit var txtProgresoDetalle: TextView
    private lateinit var txtProgresoArchivo: TextView
    private lateinit var txtProgresoPorcentaje: TextView
    private lateinit var btnCancelarSync: Button
    private lateinit var barraProgresoSync: ProgressBar

    // Panel Horario y Exclusiones
    private lateinit var edtPatronesExcluidos: EditText
    private lateinit var edtDirectoriosExcluidos: EditText
    private lateinit var btnGuardarExclusiones: Button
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
    private lateinit var tarjetaHeroServidor: LinearLayout
    private lateinit var txtResumenServidorClientes: TextView
    private lateinit var txtResumenServidorSync: TextView
    private lateinit var txtAnilloClientesServidor: TextView
    private lateinit var btnSincronizarServidorGlobal: Button
    private lateinit var tarjetaPermisoAlmacenamientoServidor: LinearLayout
    private lateinit var btnConcederPermisoAlmacenamientoServidor: Button
    private lateinit var txtInfoDispositivoLocal: TextView
    private lateinit var edtNombreDispositivo: EditText
    private lateinit var btnGuardarNombreDispositivo: Button
    private lateinit var swReceptorWifi: Switch
    private lateinit var txtEstadoBateriaRed: TextView
    private lateinit var btnValidarBateriaRed: Button
    private lateinit var seccionControlesServidor: LinearLayout
    private lateinit var txtCarpetaRecepcion: TextView
    private lateinit var btnElegirCarpetaRecepcion: Button
    private lateinit var txtInfoCacheStream: TextView
    private lateinit var btnVaciarCacheStream: Button
    private lateinit var cajaCodigoVinculacion: LinearLayout
    private lateinit var txtCodigoVinculacion: TextView
    private lateinit var txtExpiraCodigo: TextView
    private lateinit var contenedorQrVinculacion: View
    private lateinit var imgQrVinculacion: ImageView
    private lateinit var txtAvisoQrVinculacion: TextView
    private lateinit var btnGenerarCodigo: Button
    private lateinit var tarjetaDescubiertosCliente: LinearLayout
    private lateinit var txtContadorDescubiertos: TextView
    private lateinit var btnBuscarDispositivos: Button
    private lateinit var btnVincularManualIp: Button
    private lateinit var btnEscanearQr: Button
    private var ultimoContenidoQr: String? = null
    private lateinit var txtSinDescubiertos: TextView
    private lateinit var contenedorDescubiertos: LinearLayout
    private lateinit var txtTituloConfianza: TextView
    private lateinit var txtContadorConfianza: TextView
    private lateinit var txtSinConfianza: TextView
    private lateinit var contenedorConfianza: LinearLayout
    private lateinit var txtAyudaVinculacion: TextView

    // Panel Seguridad
    private lateinit var txtRolActualDispositivo: TextView
    private lateinit var btnCambiarRolDispositivo: Button
    private lateinit var txtVersionAppActual: TextView
    private lateinit var txtEstadoActualizacion: TextView
    private lateinit var btnComprobarActualizaciones: Button
    private lateinit var tarjetaWidgetServidor: LinearLayout
    private lateinit var txtEstadoWidgetServidor: TextView
    private lateinit var btnFijarWidgetServidor: Button
    private lateinit var tarjetaPinSeguridad: LinearLayout
    private lateinit var tarjetaOcultacionWidget: LinearLayout
    private lateinit var txtEstadoPin: TextView
    private lateinit var btnConfigurarPin: Button
    private lateinit var btnEliminarPin: Button
    private lateinit var txtEstadoWidgets: TextView
    private lateinit var btnFijarWidget: Button
    private lateinit var spEstiloWidget: Spinner
    private lateinit var edtTituloWidget: EditText
    private lateinit var btnGuardarWidget: Button
    private lateinit var raizPrincipal: View
    private lateinit var chipLogoCabecera: View
    private lateinit var swOcultarIcono: Switch
    private lateinit var swBloquearCapturas: Switch
    private lateinit var swCamuflajeDiagnostico: Switch
    private lateinit var txtHistorialEventos: TextView
    private lateinit var btnLimpiarHistorial: TextView

    private var camuflajeRevelado: Boolean = false
    private var pulsandoLogoCamuflaje: Boolean = false
    private val ubicacionLogoPantalla = IntArray(2)

    private val runnableRevelarCamuflaje = Runnable {
        if (!pulsandoLogoCamuflaje || !estaCamufladoActualmente()) return@Runnable
        pulsandoLogoCamuflaje = false
        camuflajeRevelado = true
        chipLogoCabecera.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        aplicarEstadoCamuflajeDiagnostico()
    }

    private val receptorActualizacion = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == MotorSincronizacion.ACCION_PROGRESO_SYNC) {
                actualizarBarraProgresoSync()
            } else {
                actualizarBarraProgresoSync()
                refrescarTodo()
            }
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

    private val refrescoPresenciaClientes = object : Runnable {
        override fun run() {
            if (prefs.rolLocal == RolLocal.SERVIDOR) {
                sondearPresenciaClientesServidor()
                handlerUi.postDelayed(this, INTERVALO_SONDEO_PRESENCIA_MS)
            }
        }
    }

    private val opcionesIntervalo = listOf(
        5 to "Cada 5 minutos",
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
        if (!prefs.tieneRolDefinido()) {
            lanzarSeleccionRol()
            return
        }

        if (prefs.rolLocal == RolLocal.SERVIDOR) {
            setTheme(R.style.Tema_Servidor)
        }
        aplicarFlagSegura()
        setContentView(R.layout.actividad_principal)
        enlazarVistas()
        configurarSpinners()
        configurarEventos()
        aplicarInterfazSegunRol()

        prefs.monitorCalienteActivo = false
        if (prefs.receptorWifiActivo) {
            ServidorSyncLan.iniciar(this)
        }
        DescubridorLan.iniciarBusqueda(this)

        val tabPorDefecto = if (prefs.rolLocal == RolLocal.SERVIDOR) TAB_RED else TAB_CARPETAS
        pestanaActual = intent?.getIntExtra(EXTRA_TAB_INICIAL, tabPorDefecto) ?: tabPorDefecto
        mostrarPestana(pestanaActual)
        actualizarBarraProgresoSync()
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
        if (!prefs.tieneRolDefinido()) {
            lanzarSeleccionRol()
            return
        }
        SesionBloqueo.registrarActividad()
        registrarReceptorUi()
        aplicarInterfazSegunRol()
        if (prefs.receptorWifiActivo && !ServidorSyncLan.estaActivo()) {
            ServidorSyncLan.iniciar(this)
        }
        DescubridorLan.iniciarBusqueda(this)
        mostrarPestana(pestanaActual)
        actualizarBarraProgresoSync()
        refrescarTodo()
        WidgetAcceso.actualizarTodos(this)
        handlerUi.removeCallbacks(refrescoCuentaAtrasCodigo)
        handlerUi.post(refrescoCuentaAtrasCodigo)
        handlerUi.removeCallbacks(refrescoPresenciaClientes)
        if (prefs.rolLocal == RolLocal.SERVIDOR) {
            handlerUi.post(refrescoPresenciaClientes)
        }
    }

    override fun onPause() {
        cancelarPulsacionLogoCamuflaje()
        handlerUi.removeCallbacks(refrescoCuentaAtrasCodigo)
        handlerUi.removeCallbacks(refrescoPresenciaClientes)
        anularReceptorUi()
        if (!prefs.receptorWifiActivo) {
            DescubridorLan.detenerBusqueda()
        }
        super.onPause()
    }

    override fun onStop() {
        cancelarPulsacionLogoCamuflaje()
        if (!SesionBloqueo.estaEnFlujoExterno()) {
            camuflajeRevelado = false
            aplicarEstadoCamuflajeDiagnostico()
        }
        super.onStop()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!estaCamufladoActualmente()) {
            return super.dispatchTouchEvent(ev)
        }
        val enLogo = puntoDentroDeLogo(ev.rawX, ev.rawY)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelarPulsacionLogoCamuflaje()
                if (enLogo) {
                    pulsandoLogoCamuflaje = true
                    handlerUi.postDelayed(runnableRevelarCamuflaje, DURACION_PULSACION_CAMUFLAJE_MS)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (pulsandoLogoCamuflaje && !enLogo) {
                    cancelarPulsacionLogoCamuflaje()
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelarPulsacionLogoCamuflaje()
            }
        }
        // Absorbe todos los toques mientras el camuflaje diagnóstico está activo para bloquear botones y controles.
        return true
    }

    private fun estaCamufladoActualmente(): Boolean {
        return ::prefs.isInitialized &&
            prefs.rolLocal == RolLocal.CLIENTE &&
            prefs.camuflajeDiagnostico &&
            !camuflajeRevelado
    }

    private fun cancelarPulsacionLogoCamuflaje() {
        pulsandoLogoCamuflaje = false
        handlerUi.removeCallbacks(runnableRevelarCamuflaje)
    }

    private fun puntoDentroDeLogo(rawX: Float, rawY: Float): Boolean {
        if (!::chipLogoCabecera.isInitialized || chipLogoCabecera.width <= 0 || chipLogoCabecera.height <= 0) {
            return false
        }
        chipLogoCabecera.getLocationOnScreen(ubicacionLogoPantalla)
        val x0 = ubicacionLogoPantalla[0].toFloat()
        val y0 = ubicacionLogoPantalla[1].toFloat()
        return rawX >= x0 && rawX <= x0 + chipLogoCabecera.width &&
            rawY >= y0 && rawY <= y0 + chipLogoCabecera.height
    }

    private fun aplicarEstadoCamuflajeDiagnostico() {
        if (!::raizPrincipal.isInitialized) return
        val activo = estaCamufladoActualmente()
        if (activo) {
            currentFocus?.clearFocus()
        }
        CamuflajeDiagnostico.aplicarSobreArbol(raizPrincipal, activo)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        SesionBloqueo.registrarActividad()
    }

    override fun onDestroy() {
        handlerUi.removeCallbacksAndMessages(null)
        ejecutor.shutdown()
        ejecutorCoordinadorPresencia.shutdown()
        ejecutorPresencia.shutdown()
        super.onDestroy()
    }

    private fun requiereDesbloqueoPin(): Boolean {
        return prefs.rolLocal != RolLocal.SERVIDOR &&
            prefs.tienePinConfigurado() &&
            !SesionBloqueo.estaDesbloqueada()
    }

    private fun lanzarPantallaDesbloqueo() {
        val intent = Intent(this, ActividadDesbloqueo::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
        finish()
    }

    private fun lanzarSeleccionRol() {
        val intent = Intent(this, ActividadSeleccionRol::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
        finish()
    }

    private fun aplicarFlagSegura() {
        if (prefs.rolLocal != RolLocal.SERVIDOR && prefs.bloquearCapturas) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun registrarReceptorUi() {
        if (receptorRegistrado) return
        val filtro = IntentFilter().apply {
            addAction(MotorSincronizacion.ACCION_ACTUALIZAR_UI)
            addAction(MotorSincronizacion.ACCION_PROGRESO_SYNC)
        }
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
        txtSubtituloCabecera = findViewById(R.id.txtSubtituloCabecera)
        btnBloquearAhora = findViewById(R.id.btnBloquearAhora)
        tabCarpetas = findViewById(R.id.tabCarpetas)
        tabHorario = findViewById(R.id.tabHorario)
        tabClientesServidor = findViewById(R.id.tabClientesServidor)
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

        tarjetaProgresoSync = findViewById(R.id.tarjetaProgresoSync)
        txtProgresoDetalle = findViewById(R.id.txtProgresoDetalle)
        txtProgresoArchivo = findViewById(R.id.txtProgresoArchivo)
        txtProgresoPorcentaje = findViewById(R.id.txtProgresoPorcentaje)
        btnCancelarSync = findViewById(R.id.btnCancelarSync)
        barraProgresoSync = findViewById(R.id.barraProgresoSync)

        edtPatronesExcluidos = findViewById(R.id.edtPatronesExcluidos)
        edtDirectoriosExcluidos = findViewById(R.id.edtDirectoriosExcluidos)
        btnGuardarExclusiones = findViewById(R.id.btnGuardarExclusiones)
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

        tarjetaHeroServidor = findViewById(R.id.tarjetaHeroServidor)
        txtResumenServidorClientes = findViewById(R.id.txtResumenServidorClientes)
        txtResumenServidorSync = findViewById(R.id.txtResumenServidorSync)
        txtAnilloClientesServidor = findViewById(R.id.txtAnilloClientesServidor)
        btnSincronizarServidorGlobal = findViewById(R.id.btnSincronizarServidorGlobal)
        tarjetaPermisoAlmacenamientoServidor = findViewById(R.id.tarjetaPermisoAlmacenamientoServidor)
        btnConcederPermisoAlmacenamientoServidor = findViewById(R.id.btnConcederPermisoAlmacenamientoServidor)
        txtInfoDispositivoLocal = findViewById(R.id.txtInfoDispositivoLocal)
        edtNombreDispositivo = findViewById(R.id.edtNombreDispositivo)
        btnGuardarNombreDispositivo = findViewById(R.id.btnGuardarNombreDispositivo)
        swReceptorWifi = findViewById(R.id.swReceptorWifi)
        txtEstadoBateriaRed = findViewById(R.id.txtEstadoBateriaRed)
        btnValidarBateriaRed = findViewById(R.id.btnValidarBateriaRed)
        seccionControlesServidor = findViewById(R.id.seccionControlesServidor)
        txtCarpetaRecepcion = findViewById(R.id.txtCarpetaRecepcion)
        btnElegirCarpetaRecepcion = findViewById(R.id.btnElegirCarpetaRecepcion)
        txtInfoCacheStream = findViewById(R.id.txtInfoCacheStream)
        btnVaciarCacheStream = findViewById(R.id.btnVaciarCacheStream)
        cajaCodigoVinculacion = findViewById(R.id.cajaCodigoVinculacion)
        txtCodigoVinculacion = findViewById(R.id.txtCodigoVinculacion)
        txtExpiraCodigo = findViewById(R.id.txtExpiraCodigo)
        contenedorQrVinculacion = findViewById(R.id.contenedorQrVinculacion)
        imgQrVinculacion = findViewById(R.id.imgQrVinculacion)
        txtAvisoQrVinculacion = findViewById(R.id.txtAvisoQrVinculacion)
        btnGenerarCodigo = findViewById(R.id.btnGenerarCodigo)
        tarjetaDescubiertosCliente = findViewById(R.id.tarjetaDescubiertosCliente)
        txtContadorDescubiertos = findViewById(R.id.txtContadorDescubiertos)
        btnBuscarDispositivos = findViewById(R.id.btnBuscarDispositivos)
        btnVincularManualIp = findViewById(R.id.btnVincularManualIp)
        btnEscanearQr = findViewById(R.id.btnEscanearQr)
        txtSinDescubiertos = findViewById(R.id.txtSinDescubiertos)
        contenedorDescubiertos = findViewById(R.id.contenedorDescubiertos)
        txtTituloConfianza = findViewById(R.id.txtTituloConfianza)
        txtContadorConfianza = findViewById(R.id.txtContadorConfianza)
        txtSinConfianza = findViewById(R.id.txtSinConfianza)
        contenedorConfianza = findViewById(R.id.contenedorConfianza)
        txtAyudaVinculacion = findViewById(R.id.txtAyudaVinculacion)

        txtRolActualDispositivo = findViewById(R.id.txtRolActualDispositivo)
        btnCambiarRolDispositivo = findViewById(R.id.btnCambiarRolDispositivo)
        txtVersionAppActual = findViewById(R.id.txtVersionAppActual)
        txtEstadoActualizacion = findViewById(R.id.txtEstadoActualizacion)
        btnComprobarActualizaciones = findViewById(R.id.btnComprobarActualizaciones)
        tarjetaWidgetServidor = findViewById(R.id.tarjetaWidgetServidor)
        txtEstadoWidgetServidor = findViewById(R.id.txtEstadoWidgetServidor)
        btnFijarWidgetServidor = findViewById(R.id.btnFijarWidgetServidor)
        tarjetaPinSeguridad = findViewById(R.id.tarjetaPinSeguridad)
        tarjetaOcultacionWidget = findViewById(R.id.tarjetaOcultacionWidget)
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
        swCamuflajeDiagnostico = findViewById(R.id.swCamuflajeDiagnostico)
        raizPrincipal = findViewById(R.id.raizPrincipal)
        chipLogoCabecera = findViewById(R.id.chipLogoCabecera)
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
        tabClientesServidor.setOnClickListener { mostrarPestana(TAB_RED) }
        tabRed.setOnClickListener { mostrarPestana(TAB_RED) }
        tabSeguridad.setOnClickListener { mostrarPestana(TAB_SEGURIDAD) }
        btnFabAccionRapida.setOnClickListener {
            if (prefs.rolLocal == RolLocal.SERVIDOR) {
                mostrarPestana(TAB_RED)
                btnGenerarCodigo.performClick()
            } else {
                abrirSelectorCarpeta(REQ_SELECCIONAR_CARPETA, escritura = false)
            }
        }
        btnConcederPermisoAlmacenamientoServidor.setOnClickListener {
            GestorPermisosAlmacenamiento.solicitarPermisoCompleto(this)
        }
        btnCambiarRolDispositivo.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Cambiar rol del dispositivo")
                .setMessage("¿Quieres elegir otro rol (Cliente o Servidor) para este teléfono? Tus carpetas y dispositivos guardados no se borrarán.")
                .setPositiveButton("Cambiar rol") { _, _ ->
                    GestorVinculacion.cancelarCodigoTemporal()
                    prefs.rolLocal = RolLocal.NO_DEFINIDO
                    lanzarSeleccionRol()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        btnComprobarActualizaciones.setOnClickListener {
            comprobarActualizacionesApp()
        }

        btnFijarWidgetServidor.setOnClickListener {
            GestorVisibilidad.sincronizarWidgetsSegunRol(this, RolLocal.SERVIDOR)
            val solicitado = GestorVisibilidad.solicitarFijarWidgetServidor(this)
            if (solicitado) {
                mostrarAviso("Confirma en el aviso del sistema para fijar el widget «Hosts en línea» en tu escritorio.")
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Añadir widget manualmente")
                    .setMessage(
                        "Mantén pulsado un espacio vacío de tu pantalla de inicio → Widgets → busca «Hosts en línea» (SyncHide) y colócalo para ver tus Clientes conectados."
                    )
                    .setPositiveButton("Entendido", null)
                    .show()
            }
        }

        btnBloquearAhora.setOnClickListener {
            camuflajeRevelado = false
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

        btnSincronizarServidorGlobal.setOnClickListener {
            ejecutarSyncEnFondo {
                MotorSincronizacion.sincronizarTodosDesdeServidor(applicationContext, "Servidor")
            }
        }

        btnCancelarSync.setOnClickListener {
            MotorSincronizacion.solicitarCancelacion(applicationContext)
            actualizarBarraProgresoSync()
        }

        // --- Exclusiones y horario ---
        btnGuardarExclusiones.setOnClickListener {
            prefs.patronesExcluidos = edtPatronesExcluidos.text.toString()
            prefs.directoriosExcluidos = edtDirectoriosExcluidos.text.toString()
            db.registrarEvento(
                "FILTRO",
                "Exclusiones guardadas (patrones: '${prefs.patronesExcluidos.ifEmpty { "ninguno" }}', dirs: '${prefs.directoriosExcluidos.ifEmpty { "ninguno" }}')."
            )
            refrescarSeguridad()
            mostrarAviso("Exclusiones de sincronización guardadas.")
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
                db.registrarEvento("RED", "Receptor Wi-Fi iniciado (puerto $puerto).")
                verificarBateriaSinRestriccionesConAviso()
            } else {
                GestorVinculacion.cancelarCodigoTemporal()
                ServidorSyncLan.detener(this)
                db.registrarEvento("RED", "Receptor Wi-Fi detenido.")
            }
            refrescarRed()
        }

        btnElegirCarpetaRecepcion.setOnClickListener {
            abrirSelectorCarpeta(REQ_CARPETA_RECEPCION, escritura = true)
        }

        btnVaciarCacheStream.setOnClickListener {
            confirmarVaciarCacheStream()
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

        btnEscanearQr.setOnClickListener {
            iniciarEscaneoQr()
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

        spEstiloWidget.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val estilo = EstiloWidget.entries[position.coerceIn(0, EstiloWidget.entries.lastIndex)]
                actualizarControlesEstiloWidget(estilo)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        btnFijarWidget.setOnClickListener {
            val pos = spEstiloWidget.selectedItemPosition.coerceIn(0, EstiloWidget.entries.lastIndex)
            val estiloSeleccionado = EstiloWidget.entries[pos]
            prefs.estiloWidget = estiloSeleccionado
            val solicitado = GestorVisibilidad.solicitarFijarWidget(this, estiloSeleccionado)
            if (solicitado) {
                if (estiloSeleccionado == EstiloWidget.STEALTH) {
                    mostrarAviso("Confirma para fijar el widget Stealth (1×1 traslúcido) y memoriza su ubicación en inicio.")
                } else {
                    mostrarAviso("Confirma en el aviso del sistema para fijar el widget en inicio.")
                }
            } else {
                val mensajeManual = if (estiloSeleccionado == EstiloWidget.STEALTH) {
                    "Mantén pulsado un espacio vacío de tu pantalla de inicio → Widgets → busca «Stealth» (1×1 traslúcido) y colócalo. Recuerda bien la celda donde lo sitúas: al tocarla te pedirá tu PIN."
                } else {
                    "Mantén pulsado un espacio vacío de tu pantalla de inicio → Widgets → busca «Notas rápidas» (SyncHide) y colócalo. Al tocarlo te pedirá tu PIN."
                }
                AlertDialog.Builder(this)
                    .setTitle("Añadir widget manualmente")
                    .setMessage(mensajeManual)
                    .setPositiveButton("Entendido", null)
                    .show()
            }
        }

        btnGuardarWidget.setOnClickListener {
            val pos = spEstiloWidget.selectedItemPosition.coerceIn(0, EstiloWidget.entries.lastIndex)
            val estilo = EstiloWidget.entries[pos]
            prefs.estiloWidget = estilo
            if (estilo != EstiloWidget.STEALTH) {
                prefs.tituloDiscretoWidget = edtTituloWidget.text.toString().trim().ifEmpty { "Notas rápidas" }
            }
            actualizarControlesEstiloWidget(estilo)
            WidgetAcceso.actualizarTodos(this)
            WidgetStealth.actualizarInstancias(this)
            if (estilo == EstiloWidget.STEALTH) {
                mostrarAviso("Modo Stealth (1×1 traslúcido) activado. Recuerda su posición en inicio antes de ocultar el icono.")
            } else {
                mostrarAviso("Widget actualizado.")
            }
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

        swCamuflajeDiagnostico.setOnCheckedChangeListener { _, activo ->
            if (actualizandoControles) return@setOnCheckedChangeListener
            prefs.camuflajeDiagnostico = activo
            camuflajeRevelado = true
            aplicarEstadoCamuflajeDiagnostico()
            if (activo) {
                mostrarAviso("Camuflaje diagnóstico activado. Al salir y volver, mantén pulsado el icono superior 3 s para revelar el texto.")
            } else {
                mostrarAviso("Camuflaje diagnóstico desactivado.")
            }
        }

        btnLimpiarHistorial.setOnClickListener {
            db.limpiarEventos()
            refrescarSeguridad()
        }
    }

    private fun aplicarInterfazSegunRol() {
        val esServidor = prefs.rolLocal == RolLocal.SERVIDOR

        txtSubtituloCabecera.text = if (esServidor) {
            "Modo Servidor · Recepción y control remoto Wi-Fi"
        } else {
            "Modo Cliente · Sincronización cifrada Wi-Fi"
        }

        // Barra de navegación inferior: simétrica en ambos modos
        tabCarpetas.visibility = if (esServidor) View.GONE else View.VISIBLE
        tabHorario.visibility = if (esServidor) View.GONE else View.VISIBLE
        tabClientesServidor.visibility = if (esServidor) View.VISIBLE else View.GONE
        tabRed.visibility = if (esServidor) View.GONE else View.VISIBLE
        tabSeguridad.visibility = View.VISIBLE
        tabSeguridad.setText(if (esServidor) R.string.tab_ajustes else R.string.tab_seguridad)

        // Panel Red Wi-Fi: controles exclusivos del rol elegido
        tarjetaHeroServidor.visibility = if (esServidor) View.VISIBLE else View.GONE
        seccionControlesServidor.visibility = if (esServidor) View.VISIBLE else View.GONE
        tarjetaDescubiertosCliente.visibility = if (esServidor) View.GONE else View.VISIBLE
        txtTituloConfianza.text = if (esServidor) "Clientes vinculados" else "Servidores vinculados"
        txtAyudaVinculacion.setText(if (esServidor) R.string.ayuda_rol_servidor else R.string.ayuda_rol_cliente)

        // Panel Ajustes / Oculto (el modo oculto: PIN, widget, icono y bloqueo de capturas es exclusivo del Cliente)
        GestorVisibilidad.sincronizarWidgetsSegunRol(this, prefs.rolLocal)
        tarjetaWidgetServidor.visibility = if (esServidor) View.VISIBLE else View.GONE
        tarjetaPinSeguridad.visibility = if (esServidor) View.GONE else View.VISIBLE
        tarjetaOcultacionWidget.visibility = if (esServidor) View.GONE else View.VISIBLE
        if (esServidor && GestorVisibilidad.estaIconoOculto(this)) {
            GestorVisibilidad.establecerIconoOculto(this, false)
        }
        txtRolActualDispositivo.text = if (esServidor) {
            "Modo Servidor (recibe archivos y explora clientes)"
        } else {
            "Modo Cliente (selecciona carpetas y envía al servidor)"
        }
        findViewById<ImageView?>(R.id.imgRolDispositivo)?.setImageResource(
            if (esServidor) R.drawable.ic_rol_servidor else R.drawable.ic_rol_cliente
        )

        aplicarFlagSegura()
        aplicarTemaSegunRol(esServidor)
        aplicarEstadoCamuflajeDiagnostico()
    }

    private fun aplicarTemaSegunRol(esServidor: Boolean) {
        val acento = getColor(if (esServidor) R.color.verde_servidor else R.color.violeta)
        val tintAcento = ColorStateList.valueOf(acento)
        val tintFondoProgreso = ColorStateList.valueOf(
            getColor(if (esServidor) R.color.menta else R.color.lavanda)
        )
        val bgChip = if (esServidor) R.drawable.fondo_chip_verde else R.drawable.fondo_chip_lavanda
        val bgBtnSec = if (esServidor) R.drawable.fondo_boton_secundario_verde else R.drawable.fondo_boton_secundario
        val bgBtnPri = if (esServidor) R.drawable.fondo_boton_verde else R.drawable.fondo_boton

        findViewById<View>(R.id.raizPrincipal).setBackgroundResource(
            if (esServidor) R.drawable.fondo_pantalla_clara_servidor else R.drawable.fondo_pantalla_clara
        )
        findViewById<View>(R.id.barraInferiorNav).setBackgroundResource(
            if (esServidor) R.drawable.fondo_barra_inferior_servidor else R.drawable.fondo_barra_inferior
        )
        btnFabAccionRapida.setBackgroundResource(
            if (esServidor) R.drawable.fondo_fab_verde else R.drawable.fondo_fab_violeta
        )

        val chips = listOf(
            R.id.chipLogoCabecera to R.id.imgLogoCabecera,
            R.id.chipWifiLocal to R.id.imgWifiLocal,
            R.id.chipRolDispositivo to R.id.imgRolDispositivo,
            R.id.chipWidgetSeguridad to R.id.imgWidgetSeguridad
        )
        for ((idChip, idImg) in chips) {
            findViewById<View?>(idChip)?.setBackgroundResource(bgChip)
            findViewById<ImageView?>(idImg)?.imageTintList = tintAcento
        }

        barraProgresoSync.progressTintList = tintAcento
        barraProgresoSync.indeterminateTintList = tintAcento
        barraProgresoSync.progressBackgroundTintList = tintFondoProgreso
        txtProgresoPorcentaje.setTextColor(acento)

        val botonesSecundarios = listOf(
            btnBloquearAhora,
            btnGuardarNombreDispositivo,
            btnValidarBateriaRed,
            btnCambiarRolDispositivo,
            btnComprobarActualizaciones,
            btnFijarWidget,
            btnGuardarWidget
        )
        for (btn in botonesSecundarios) {
            btn.setBackgroundResource(bgBtnSec)
            btn.setTextColor(acento)
        }

        btnConfigurarPin.setBackgroundResource(bgBtnPri)
        txtContadorConfianza.setBackgroundResource(
            if (esServidor) R.drawable.fondo_contador_verde else R.drawable.fondo_contador_lavanda
        )
        txtContadorConfianza.setTextColor(acento)
        txtRolActualDispositivo.setTextColor(acento)
        btnLimpiarHistorial.setTextColor(acento)
    }

    private fun mostrarPestana(tab: Int) {
        val esServidor = prefs.rolLocal == RolLocal.SERVIDOR
        val tabEfectiva = if (esServidor && (tab == TAB_CARPETAS || tab == TAB_HORARIO)) {
            TAB_RED
        } else {
            tab
        }
        pestanaActual = tabEfectiva

        panelCarpetas.visibility = if (!esServidor && tabEfectiva == TAB_CARPETAS) View.VISIBLE else View.GONE
        panelHorario.visibility = if (!esServidor && tabEfectiva == TAB_HORARIO) View.VISIBLE else View.GONE
        panelRed.visibility = if (tabEfectiva == TAB_RED) View.VISIBLE else View.GONE
        panelSeguridad.visibility = if (tabEfectiva == TAB_SEGURIDAD) View.VISIBLE else View.GONE

        val tabs = if (esServidor) {
            listOf(
                TAB_RED to tabClientesServidor,
                TAB_SEGURIDAD to tabSeguridad
            )
        } else {
            listOf(
                TAB_CARPETAS to tabCarpetas,
                TAB_HORARIO to tabHorario,
                TAB_RED to tabRed,
                TAB_SEGURIDAD to tabSeguridad
            )
        }
        val fondoTabActiva = if (esServidor) {
            R.drawable.fondo_tab_activa_servidor
        } else {
            R.drawable.fondo_tab_activa
        }
        for ((indice, vista) in tabs) {
            if (indice == tabEfectiva) {
                vista.setBackgroundResource(fondoTabActiva)
                vista.setTextColor(getColor(R.color.blanco))
            } else {
                vista.background = null
                vista.setTextColor(getColor(R.color.tinta_suave))
            }
        }
        aplicarEstadoCamuflajeDiagnostico()
    }

    private fun refrescarTodo() {
        val mostrarBloqueo = prefs.rolLocal != RolLocal.SERVIDOR && prefs.tienePinConfigurado()
        btnBloquearAhora.visibility = if (mostrarBloqueo) View.VISIBLE else View.GONE
        refrescarCarpetas()
        refrescarHorario()
        refrescarRed()
        refrescarSeguridad()
        aplicarEstadoCamuflajeDiagnostico()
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
        chkSub.isChecked = carpeta.incluirSubcarpetas

        val guardarCambios = {
            db.actualizarOpcionesCarpeta(
                id = carpeta.id,
                activa = swActiva.isChecked,
                modoCaliente = false,
                incluirSubcarpetas = chkSub.isChecked,
                carpetaRemota = carpeta.carpetaRemota
            )
            WidgetAcceso.actualizarTodos(this)
        }

        swActiva.setOnCheckedChangeListener { _, _ -> guardarCambios() }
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
                        modoCaliente = false,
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
                    refrescarTodo()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun refrescarHorario() {
        actualizandoControles = true
        try {
            if (!edtPatronesExcluidos.hasFocus()) {
                edtPatronesExcluidos.setText(prefs.patronesExcluidos)
            }
            if (!edtDirectoriosExcluidos.hasFocus()) {
                edtDirectoriosExcluidos.setText(prefs.directoriosExcluidos)
            }

            swProgramacionActiva.isChecked = prefs.programacionActiva
            txtResumenHorario.text = ProgramadorSync.describirProgramacion(prefs)

            val esDiaria = prefs.modoProgramacion == ModoProgramacion.HORA_DIARIA
            rbModoDiaria.isChecked = esDiaria
            rbModoIntervalo.isChecked = !esDiaria
            filaIntervalo.visibility = if (esDiaria) View.GONE else View.VISIBLE
            filaHoraDiaria.visibility = if (esDiaria) View.VISIBLE else View.GONE

            val idxIntervalo = opcionesIntervalo.indexOfFirst { it.first == prefs.intervaloMinutos }
                .takeIf { it >= 0 } ?: 3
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
        val esServidor = prefs.rolLocal == RolLocal.SERVIDOR
        val tienePermiso = GestorPermisosAlmacenamiento.tienePermisoCompleto(this)
        tarjetaPermisoAlmacenamientoServidor.visibility = if (esServidor && !tienePermiso) View.VISIBLE else View.GONE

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
        if (esServidor) {
            refrescarResumenCacheStream()
        }

        val todosConfiables = db.listarDispositivosConfianza()
        val idsConfiables = todosConfiables.map { it.idDispositivo }.toSet()

        // Lista de dispositivos descubiertos (solo en Modo Cliente)
        val descubiertos = if (esServidor) {
            emptyList()
        } else {
            GestorVinculacion.listarDescubiertos().filter { it.idDispositivo !in idsConfiables }
        }

        txtContadorDescubiertos.text = descubiertos.size.toString()
        txtSinDescubiertos.visibility = if (descubiertos.isEmpty()) View.VISIBLE else View.GONE
        contenedorDescubiertos.removeAllViews()
        val inflater = LayoutInflater.from(this)

        for (disp in descubiertos) {
            val item = inflater.inflate(R.layout.item_dispositivo_descubierto, contenedorDescubiertos, false)
            vincularItemDescubierto(item, disp)
            contenedorDescubiertos.addView(item)
        }

        // Lista de dispositivos vinculados coherentes con el rol activo
        val confiables = todosConfiables.filter {
            if (esServidor) it.rolRemoto == RolRemoto.CLIENTE else it.rolRemoto == RolRemoto.SERVIDOR
        }
        if (esServidor) {
            val clientesActivos = confiables.filter { it.activo }
            val enLineaCli = clientesActivos.count { GestorVinculacion.estaEnLinea(it.idDispositivo) }
            txtAnilloClientesServidor.text = clientesActivos.size.toString()
            txtResumenServidorClientes.text = when {
                confiables.isEmpty() -> "Servidor: sin clientes vinculados"
                clientesActivos.isEmpty() -> "Servidor: ${confiables.size} cliente(s) en pausa"
                else -> "Modo Servidor · ${clientesActivos.size} cliente(s) activo(s) ($enLineaCli en línea)"
            }
            val ultima = prefs.ultimaSyncGlobal
            val prefijoHora = if (ultima > 0L) "${formatearFecha(ultima)} · " else ""
            txtResumenServidorSync.text = prefijoHora + prefs.ultimoResumenGlobal
            val puedeSyncGlobal = clientesActivos.isNotEmpty() && !MotorSincronizacion.estaSincronizando()
            btnSincronizarServidorGlobal.isEnabled = puedeSyncGlobal
            btnSincronizarServidorGlobal.alpha = if (puedeSyncGlobal) 1f else 0.55f
        }
        txtContadorConfianza.text = confiables.size.toString()
        txtSinConfianza.text = if (esServidor) {
            "Todavía no hay Clientes vinculados. Genera un código de 6 dígitos e introdúcelo en el teléfono Cliente."
        } else {
            "Todavía no hay ningún Servidor vinculado. Pulsa «Buscar en Wi-Fi» o «Por IP manual» e introduce el código del Servidor."
        }
        txtSinConfianza.visibility = if (confiables.isEmpty()) View.VISIBLE else View.GONE
        contenedorConfianza.removeAllViews()
        for (peer in confiables) {
            val item = inflater.inflate(R.layout.item_dispositivo_confianza, contenedorConfianza, false)
            vincularItemConfianza(item, peer)
            contenedorConfianza.addView(item)
        }
    }

    private fun actualizarVistaCodigoVinculacion() {
        if (prefs.rolLocal != RolLocal.SERVIDOR) {
            cajaCodigoVinculacion.visibility = View.GONE
            contenedorQrVinculacion.visibility = View.GONE
            imgQrVinculacion.setImageBitmap(null)
            ultimoContenidoQr = null
            return
        }
        val vigente = GestorVinculacion.obtenerCodigoVigente()
        if (vigente == null) {
            cajaCodigoVinculacion.visibility = View.GONE
            contenedorQrVinculacion.visibility = View.GONE
            imgQrVinculacion.setImageBitmap(null)
            ultimoContenidoQr = null
            return
        }

        cajaCodigoVinculacion.visibility = View.VISIBLE
        val formateado = "${vigente.first.substring(0, 3)} ${vigente.first.substring(3)}"
        txtCodigoVinculacion.text = formateado
        txtExpiraCodigo.text = "Válido durante ${vigente.second} s"

        val ip = ProtocoloLan.obtenerIpLocalWifi()
        val puerto = if (ServidorSyncLan.puertoActivo > 0) ServidorSyncLan.puertoActivo else prefs.puertoServidorLan
        if (ip.isBlank() || ip == "Sin Wi-Fi" || puerto !in 1..65535) {
            contenedorQrVinculacion.visibility = View.GONE
            imgQrVinculacion.setImageBitmap(null)
            ultimoContenidoQr = null
            txtAvisoQrVinculacion.text = "Conecta a Wi-Fi para generar también el código QR."
            return
        }

        val uriQr = QrVinculacion.construirUri(ip, puerto, vigente.first, prefs.nombreDispositivoLocal)
        if (uriQr != ultimoContenidoQr) {
            val bitmap = QrVinculacion.generarBitmapQr(uriQr, 560)
            if (bitmap != null) {
                imgQrVinculacion.setImageBitmap(bitmap)
                contenedorQrVinculacion.visibility = View.VISIBLE
                txtAvisoQrVinculacion.text = "Escanea este QR desde el teléfono Cliente ($ip:$puerto)"
                ultimoContenidoQr = uriQr
            } else {
                contenedorQrVinculacion.visibility = View.GONE
                imgQrVinculacion.setImageBitmap(null)
                ultimoContenidoQr = null
                txtAvisoQrVinculacion.text = "No se pudo generar el QR; usa el código de 6 dígitos."
            }
        } else {
            contenedorQrVinculacion.visibility = View.VISIBLE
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
        vista.tag = peer.idDispositivo
        val chipDisp = vista.findViewById<View>(R.id.chipDispositivoConfianza)
        val imgDisp = vista.findViewById<ImageView>(R.id.imgDispositivoConfianza)
        val indicadorEstado = vista.findViewById<View>(R.id.indicadorEstadoCliente)
        val txtEstadoConexion = vista.findViewById<TextView>(R.id.txtEstadoConexionCliente)
        val txtNombre = vista.findViewById<TextView>(R.id.txtNombreConfianza)
        val txtRol = vista.findViewById<TextView>(R.id.txtRolConfianza)
        val txtDetalle = vista.findViewById<TextView>(R.id.txtDetalleConfianza)
        val swActivo = vista.findViewById<Switch>(R.id.swDispositivoActivo)
        val filaAcciones = vista.findViewById<View>(R.id.filaAccionesCliente)
        val btnSincronizar = vista.findViewById<Button>(R.id.btnSincronizarCliente)
        val btnExplorar = vista.findViewById<Button>(R.id.btnExplorarCliente)
        val btnProbar = vista.findViewById<Button>(R.id.btnProbarDispositivo)
        val btnRevocar = vista.findViewById<Button>(R.id.btnRevocarDispositivo)

        val enLinea = GestorVinculacion.estaConectado(peer.idDispositivo)

        if (peer.rolRemoto == RolRemoto.CLIENTE) {
            val verde = getColor(R.color.verde_servidor)
            val carpetaCliente = ProtocoloLan.sanitizarSegmento(peer.nombre)
            chipDisp.setBackgroundResource(R.drawable.fondo_chip_verde)
            imgDisp.imageTintList = ColorStateList.valueOf(verde)
            txtNombre.text = peer.nombre
            indicadorEstado.visibility = View.VISIBLE
            txtEstadoConexion.visibility = View.VISIBLE
            aplicarEstadoVisualEsfera(indicadorEstado, txtEstadoConexion, enLinea)
            txtRol.setBackgroundResource(R.drawable.fondo_pill_estado_verde)
            txtRol.setTextColor(verde)
            txtRol.text = "CLIENTE vinculado · Este teléfono es SERVIDOR (carpeta: /$carpetaCliente)"
            filaAcciones.visibility = View.VISIBLE
            btnSincronizar.visibility = View.VISIBLE
            btnSincronizar.setBackgroundResource(R.drawable.fondo_boton_verde)
            btnExplorar.visibility = View.VISIBLE
            btnExplorar.setBackgroundResource(R.drawable.fondo_boton_secundario_verde)
            btnExplorar.setTextColor(verde)
            btnProbar.setBackgroundResource(R.drawable.fondo_boton_secundario_verde)
            btnProbar.setTextColor(verde)
            val puedeSync = peer.activo && !MotorSincronizacion.estaSincronizando()
            btnSincronizar.isEnabled = puedeSync
            btnSincronizar.alpha = if (puedeSync) 1f else 0.5f
            btnSincronizar.setOnClickListener {
                ejecutarSyncEnFondo {
                    MotorSincronizacion.sincronizarClienteDesdeServidor(applicationContext, peer, "Servidor")
                }
            }
            btnExplorar.setOnClickListener {
                val intent = Intent(this, ActividadExploradorRemoto::class.java).apply {
                    putExtra(ActividadExploradorRemoto.EXTRA_ID_CLIENTE, peer.idDispositivo)
                }
                startActivity(intent)
            }
        } else {
            val violeta = getColor(R.color.violeta)
            chipDisp.setBackgroundResource(R.drawable.fondo_chip_lavanda)
            imgDisp.imageTintList = ColorStateList.valueOf(violeta)
            val etiquetaLinea = if (enLinea) "● En línea" else "○ Sin detectar ahora"
            txtNombre.text = "${peer.nombre}  $etiquetaLinea"
            indicadorEstado.visibility = View.GONE
            txtEstadoConexion.visibility = View.GONE
            txtRol.setBackgroundResource(R.drawable.fondo_pill_estado)
            txtRol.setTextColor(violeta)
            txtRol.text = "SERVIDOR vinculado · Este teléfono es CLIENTE"
            filaAcciones.visibility = View.GONE
            btnSincronizar.visibility = View.GONE
            btnExplorar.visibility = View.GONE
            btnProbar.setBackgroundResource(R.drawable.fondo_boton_secundario)
            btnProbar.setTextColor(violeta)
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
            refrescarRed()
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
            val versionActual = ComprobadorActualizaciones.obtenerVersionInstalada(this)
            txtVersionAppActual.text = "Versión instalada: v${versionActual.removePrefix("v").removePrefix("V")}"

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

            val widgetsServidor = GestorVisibilidad.cantidadWidgetsServidorColocados(this)
            txtEstadoWidgetServidor.text = if (widgetsServidor > 0) {
                "Widgets de hosts activos en pantalla de inicio: $widgetsServidor"
            } else {
                "Todavía no hay ningún widget de hosts colocado en inicio."
            }

            val idxEstilo = EstiloWidget.entries.indexOf(prefs.estiloWidget).coerceAtLeast(0)
            spEstiloWidget.setSelection(idxEstilo)
            actualizarControlesEstiloWidget(prefs.estiloWidget)
            if (!edtTituloWidget.hasFocus()) {
                edtTituloWidget.setText(prefs.tituloDiscretoWidget)
            }

            swOcultarIcono.isChecked = GestorVisibilidad.estaIconoOculto(this)
            swBloquearCapturas.isChecked = prefs.bloquearCapturas
            swCamuflajeDiagnostico.isChecked = prefs.camuflajeDiagnostico
        } finally {
            actualizandoControles = false
        }

        val eventos = db.listarEventos(100)
        if (eventos.isEmpty()) {
            txtHistorialEventos.text = "Sin eventos registrados todavía."
        } else {
            txtHistorialEventos.text = eventos.joinToString("\n") { ev ->
                "[${formatearFecha(ev.timestamp)}] ${ev.tipo}: ${ev.mensaje}"
            }
        }
    }

    private fun actualizarControlesEstiloWidget(estilo: EstiloWidget) {
        val esStealth = estilo == EstiloWidget.STEALTH
        edtTituloWidget.visibility = if (esStealth) View.GONE else View.VISIBLE
        edtTituloWidget.isEnabled = !esStealth
        btnFijarWidget.text = if (esStealth) {
            "Añadir widget Stealth (1×1 traslúcido)"
        } else {
            "Añadir widget a la pantalla de inicio"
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
                        modoCaliente = false,
                        activa = true,
                        direccionSync = DireccionSync.CLIENTE_A_SERVIDOR
                    )
                )
                db.registrarEvento("CARPETA", "Carpeta añadida: $nombre → /$remota")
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
            REQ_ESCANEAR_QR -> {
                SesionBloqueo.finalizarFlujoExterno()
                if (resultCode != RESULT_OK || data == null) return
                val ip = data.getStringExtra(ActividadEscanerQr.EXTRA_IP).orEmpty().trim()
                val puerto = data.getIntExtra(ActividadEscanerQr.EXTRA_PUERTO, -1)
                val codigo = data.getStringExtra(ActividadEscanerQr.EXTRA_CODIGO).orEmpty().trim()
                val nombre = data.getStringExtra(ActividadEscanerQr.EXTRA_NOMBRE).orEmpty()
                    .ifBlank { ip }
                if (ip.isBlank() || puerto !in 1..65535 || codigo.length != 6) {
                    mostrarAviso("El código QR escaneado no es válido.")
                    return
                }
                mostrarAviso("QR leído ($nombre). Vinculando…")
                ejecutarVinculacion(ip, puerto, codigo)
            }
        }
    }

    private fun iniciarEscaneoQr() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            mostrarAviso("Este dispositivo no tiene cámara disponible. Usa «Buscar en Wi-Fi» o «Por IP manual».")
            return
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            abrirActividadEscanerQr()
        } else {
            SesionBloqueo.iniciarFlujoExterno()
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_PERMISO_CAMARA)
        }
    }

    private fun abrirActividadEscanerQr() {
        try {
            SesionBloqueo.iniciarFlujoExterno()
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(this, ActividadEscanerQr::class.java), REQ_ESCANEAR_QR)
        } catch (_: Exception) {
            SesionBloqueo.finalizarFlujoExterno()
            mostrarAviso("No se pudo abrir el escáner QR.")
        }
    }

    // --- Permisos y progreso de sincronización ---

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            GestorPermisosAlmacenamiento.REQ_PERMISOS_ALMACENAMIENTO -> {
                refrescarCarpetas()
                refrescarRed()
            }
            REQ_PERMISO_CAMARA -> {
                SesionBloqueo.finalizarFlujoExterno()
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    abrirActividadEscanerQr()
                } else {
                    mostrarAviso("Permiso de cámara denegado. Puedes vincular desde «Buscar en Wi-Fi» o «Por IP manual».")
                }
            }
        }
    }

    private fun verificarBateriaSinRestriccionesConAviso() {
        if (GestorPermisosAlmacenamiento.estaBateriaSinRestricciones(this)) return
        AlertDialog.Builder(this)
            .setTitle("Batería sin restricciones recomendada")
            .setMessage(
                "Para evitar que Android corte las transferencias o el streaming al apagar la pantalla, concede «Batería sin restricciones» para SyncHide."
            )
            .setPositiveButton("Configurar ahora") { _, _ ->
                GestorPermisosAlmacenamiento.solicitarBateriaSinRestricciones(this)
            }
            .setNegativeButton("Más tarde", null)
            .show()
    }

    private fun actualizarEstadoBotonesSync(ocupado: Boolean) {
        btnSincronizarTodo.isEnabled = !ocupado
        val hayClientesActivos = db.listarClientesActivos().isNotEmpty()
        val puedeGlobal = !ocupado && hayClientesActivos
        btnSincronizarServidorGlobal.isEnabled = puedeGlobal
        btnSincronizarServidorGlobal.alpha = if (puedeGlobal) 1f else 0.55f

        for (i in 0 until contenedorConfianza.childCount) {
            val item = contenedorConfianza.getChildAt(i)
            val btnSyncCli = item.findViewById<Button?>(R.id.btnSincronizarCliente) ?: continue
            val swCli = item.findViewById<Switch?>(R.id.swDispositivoActivo)
            val activo = swCli?.isChecked ?: true
            val habilitado = !ocupado && activo
            btnSyncCli.isEnabled = habilitado
            btnSyncCli.alpha = if (habilitado) 1f else 0.5f
        }
    }

    private fun actualizarBarraProgresoSync() {
        val p = MotorSincronizacion.progresoActual
        val ocupado = MotorSincronizacion.estaSincronizando()
        if (!p.enCurso) {
            tarjetaProgresoSync.visibility = View.GONE
            progresoSync.visibility = View.GONE
            actualizarEstadoBotonesSync(ocupado)
            return
        }

        tarjetaProgresoSync.visibility = View.VISIBLE
        progresoSync.visibility = View.GONE
        actualizarEstadoBotonesSync(ocupado = true)

        barraProgresoSync.isIndeterminate = p.indeterminado
        if (!p.indeterminado) {
            barraProgresoSync.progress = p.porcentaje
        }
        txtProgresoPorcentaje.text = if (p.indeterminado) "…" else "${p.porcentaje}%"
        txtProgresoDetalle.text = if (p.totalArchivos > 0 && !p.cancelando) {
            "${p.detalle} (${p.procesados}/${p.totalArchivos})"
        } else {
            p.detalle.ifEmpty { "Sincronizando…" }
        }
        txtProgresoArchivo.visibility = if (p.archivoActual.isNotBlank()) View.VISIBLE else View.GONE
        txtProgresoArchivo.text = p.archivoActual
        btnCancelarSync.isEnabled = !p.cancelando
        btnCancelarSync.text = if (p.cancelando) "Cancelando…" else "Cancelar"
    }

    // --- Sincronización en hilo de fondo ---

    private fun ejecutarSyncEnFondo(tarea: () -> ResultadoSincronizacion) {
        if (MotorSincronizacion.estaSincronizando()) {
            mostrarAviso("Ya hay una sincronización en curso.")
            return
        }
        tarjetaProgresoSync.visibility = View.VISIBLE
        barraProgresoSync.isIndeterminate = true
        txtProgresoPorcentaje.text = "…"
        txtProgresoDetalle.text = "Preparando sincronización…"
        txtProgresoArchivo.visibility = View.GONE
        btnCancelarSync.isEnabled = true
        btnCancelarSync.text = "Cancelar"
        actualizarEstadoBotonesSync(ocupado = true)

        ejecutor.execute {
            val res = tarea()
            runOnUiThread {
                actualizarBarraProgresoSync()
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

    private fun aplicarEstadoVisualEsfera(
        indicador: View,
        etiqueta: TextView,
        conectado: Boolean
    ) {
        indicador.setBackgroundResource(
            if (conectado) R.drawable.esfera_conectado else R.drawable.esfera_desconectado
        )
        indicador.contentDescription = if (conectado) "Conectado" else "Desconectado"
        etiqueta.text = if (conectado) "Conectado" else "Desconectado"
        etiqueta.setTextColor(getColor(if (conectado) R.color.verde_ok else R.color.rojo_alerta))
    }

    private fun sondearPresenciaClientesServidor() {
        if (!sondeoPresenciaEnCurso.compareAndSet(false, true)) return
        ejecutorCoordinadorPresencia.execute {
            try {
                val clientes = db.listarDispositivosConfianza()
                    .filter { it.rolRemoto == RolRemoto.CLIENTE }
                if (clientes.isEmpty()) {
                    ultimoMapaPresencia = emptyMap()
                    return@execute
                }

                DescubridorLan.enviarSondaUdp(applicationContext)
                val resultados = ConcurrentHashMap<String, Boolean>()
                val latch = CountDownLatch(clientes.size)
                for (cli in clientes) {
                    ejecutorPresencia.execute {
                        try {
                            val fresco = db.obtenerDispositivoPorIdRemoto(cli.idDispositivo) ?: cli
                            val conectado = ClienteSyncLan.comprobarEnLineaRapido(
                                context = applicationContext,
                                peer = fresco,
                                timeoutMs = TIMEOUT_SONDEO_PRESENCIA_MS
                            )
                            resultados[cli.idDispositivo] = conectado
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                latch.await(TIMEOUT_SONDEO_PRESENCIA_MS.toLong() + 1_500L, TimeUnit.MILLISECONDS)

                val nuevoMapa = resultados.toMap()
                if (nuevoMapa != ultimoMapaPresencia) {
                    ultimoMapaPresencia = nuevoMapa
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            actualizarIndicadoresPresenciaEnUi()
                        }
                    }
                }
                WidgetServidorHosts.actualizarInstancias(applicationContext)
            } catch (_: Exception) {
            } finally {
                sondeoPresenciaEnCurso.set(false)
            }
        }
    }

    private fun actualizarIndicadoresPresenciaEnUi() {
        if (prefs.rolLocal != RolLocal.SERVIDOR) return
        for (i in 0 until contenedorConfianza.childCount) {
            val item = contenedorConfianza.getChildAt(i)
            val idRemoto = item.tag as? String ?: continue
            val indicador = item.findViewById<View?>(R.id.indicadorEstadoCliente) ?: continue
            val etiqueta = item.findViewById<TextView?>(R.id.txtEstadoConexionCliente) ?: continue
            val conectado = GestorVinculacion.estaConectado(idRemoto)
            aplicarEstadoVisualEsfera(indicador, etiqueta, conectado)
        }

        val confiables = db.listarDispositivosConfianza().filter { it.rolRemoto == RolRemoto.CLIENTE }
        val clientesActivos = confiables.filter { it.activo }
        val enLineaCli = clientesActivos.count { GestorVinculacion.estaConectado(it.idDispositivo) }
        txtAnilloClientesServidor.text = clientesActivos.size.toString()
        txtResumenServidorClientes.text = when {
            confiables.isEmpty() -> "Servidor: sin clientes vinculados"
            clientesActivos.isEmpty() -> "Servidor: ${confiables.size} cliente(s) en pausa"
            else -> "Modo Servidor · ${clientesActivos.size} cliente(s) activo(s) ($enLineaCli en línea)"
        }
    }

    private fun comprobarActualizacionesApp() {
        btnComprobarActualizaciones.isEnabled = false
        btnComprobarActualizaciones.alpha = 0.6f
        btnComprobarActualizaciones.text = "Comprobando…"
        txtEstadoActualizacion.setTextColor(getColor(R.color.tinta_suave))
        txtEstadoActualizacion.text = "Consultando última versión disponible en GitHub…"

        ejecutorPresencia.execute {
            val resultado = try {
                Result.success(ComprobadorActualizaciones.comprobarActualizacion(applicationContext))
            } catch (e: Exception) {
                Result.failure(e)
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnComprobarActualizaciones.isEnabled = true
                btnComprobarActualizaciones.alpha = 1f
                btnComprobarActualizaciones.text = "Comprobar actualizaciones"

                resultado.fold(
                    onSuccess = { info ->
                        txtVersionAppActual.text = "Versión instalada: ${info.versionInstalada}"
                        if (info.hayActualizacion) {
                            val colorAcento = getColor(
                                if (prefs.rolLocal == RolLocal.SERVIDOR) R.color.verde_servidor else R.color.violeta
                            )
                            txtEstadoActualizacion.setTextColor(colorAcento)
                            txtEstadoActualizacion.text = "Nueva versión disponible: ${info.versionDisponible}"
                            db.registrarEvento(
                                "APP",
                                "Actualización disponible: ${info.versionInstalada} → ${info.versionDisponible}"
                            )
                            refrescarSeguridad()
                            mostrarDialogoActualizacionDisponible(info)
                        } else {
                            txtEstadoActualizacion.setTextColor(getColor(R.color.verde_ok))
                            txtEstadoActualizacion.text = "SyncHide está actualizado (${info.versionInstalada})."
                            mostrarAviso("SyncHide está en la última versión (${info.versionInstalada}).")
                        }
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "No se pudieron comprobar las actualizaciones."
                        txtEstadoActualizacion.setTextColor(getColor(R.color.rojo_alerta))
                        txtEstadoActualizacion.text = msg
                        mostrarAviso(msg)
                    }
                )
            }
        }
    }

    private fun mostrarDialogoActualizacionDisponible(info: InfoActualizacion) {
        val resumenNotas = info.notas
            .replace("\r\n", "\n")
            .trim()
            .let { if (it.length > 900) it.take(900) + "…" else it }
        val cuerpo = buildString {
            append("Versión instalada: ").append(info.versionInstalada).append('\n')
            append("Nueva versión: ").append(info.versionDisponible)
            if (resumenNotas.isNotBlank()) {
                append("\n\n").append(resumenNotas)
            }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("Actualización disponible (${info.versionDisponible})")
            .setMessage(cuerpo)
            .setNegativeButton("Más tarde", null)

        val destinoDescarga = info.urlApk.ifBlank { info.urlRelease }
        builder.setPositiveButton(if (info.urlApk.isNotBlank()) "Descargar APK" else "Abrir release") { _, _ ->
            abrirUrlExterna(destinoDescarga)
        }
        if (info.urlApk.isNotBlank() && info.urlRelease.isNotBlank()) {
            builder.setNeutralButton("Ver en GitHub") { _, _ ->
                abrirUrlExterna(info.urlRelease)
            }
        }
        builder.show()
    }

    private fun refrescarResumenCacheStream() {
        ejecutorPresencia.execute {
            val resumen = CacheStreamServidor.obtenerResumen(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val tamTxt = CacheStreamServidor.formatearTamano(resumen.bytesTotales)
                txtInfoCacheStream.text = if (resumen.bytesTotales > 0L) {
                    "Caché de streaming: $tamTxt (${resumen.cantidadArchivos} elem.)"
                } else {
                    "Caché de streaming: 0 B (vacía)"
                }
                val hayDatos = resumen.bytesTotales > 0L || resumen.cantidadArchivos > 0
                btnVaciarCacheStream.isEnabled = hayDatos
                btnVaciarCacheStream.alpha = if (hayDatos) 1f else 0.5f
            }
        }
    }

    private fun confirmarVaciarCacheStream() {
        AlertDialog.Builder(this)
            .setTitle("Vaciar caché de streaming")
            .setMessage("Se eliminarán las fotos, fragmentos de vídeo y miniaturas guardados en caché local del Servidor. Los archivos originales del Cliente y tus archivos sincronizados no se borran.")
            .setPositiveButton("Vaciar ahora") { _, _ ->
                btnVaciarCacheStream.isEnabled = false
                btnVaciarCacheStream.alpha = 0.5f
                ejecutorPresencia.execute {
                    val liberado = CacheStreamServidor.vaciarCache(applicationContext)
                    val tamTxt = CacheStreamServidor.formatearTamano(liberado.bytesTotales)
                    db.registrarEvento(
                        "CACHE",
                        "Caché de streaming vaciada ($tamTxt liberados, ${liberado.cantidadArchivos} elemento(s))."
                    )
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        refrescarResumenCacheStream()
                        refrescarSeguridad()
                        mostrarAviso("Caché vaciada ($tamTxt liberados).")
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun abrirUrlExterna(url: String) {
        try {
            SesionBloqueo.iniciarFlujoExterno()
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (_: Exception) {
            SesionBloqueo.finalizarFlujoExterno()
            mostrarAviso("No se encontró un navegador para abrir el enlace.")
        }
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
        private const val REQ_ESCANEAR_QR = 304
        private const val REQ_PERMISO_CAMARA = 305
        private const val INTERVALO_SONDEO_PRESENCIA_MS = 8_000L
        private const val TIMEOUT_SONDEO_PRESENCIA_MS = 1_500
        private const val DURACION_PULSACION_CAMUFLAJE_MS = 3_000L
    }
}
