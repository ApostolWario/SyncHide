package com.ea.synchide.sincronizacion

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.ModoProgramacion
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.seguridad.GestorVisibilidad
import com.ea.synchide.widget.WidgetAcceso
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * JobService nativo de Android para ejecutar las tareas de sincronización programadas.
 */
class ServicioTrabajoSync : JobService() {

    private val ejecutor = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters): Boolean {
        val jobId = params.jobId
        ejecutor.execute {
            try {
                val etiqueta = when (jobId) {
                    ProgramadorSync.JOB_ID_DIARIA -> "Programada diaria"
                    ProgramadorSync.JOB_ID_REANUDACION -> "Continuación"
                    else -> "Programada"
                }
                MotorSincronizacion.sincronizarTodas(applicationContext, etiqueta)

                // Reprogramar si era diaria fija o de intervalo corto (< 15 min, donde JobScheduler usa latencia mínima)
                val prefs = PreferenciasSeguras(applicationContext)
                if (prefs.programacionActiva) {
                    val esDiaria = jobId == ProgramadorSync.JOB_ID_DIARIA &&
                        prefs.modoProgramacion == ModoProgramacion.HORA_DIARIA
                    val esIntervaloCorto = jobId == ProgramadorSync.JOB_ID_PERIODICA &&
                        prefs.modoProgramacion == ModoProgramacion.INTERVALO &&
                        prefs.intervaloMinutos < 15
                    if (esDiaria || esIntervaloCorto) {
                        ProgramadorSync.aplicarProgramacion(applicationContext)
                    }
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        MotorSincronizacion.solicitarCancelacion(applicationContext)
        return true
    }

    override fun onDestroy() {
        ejecutor.shutdownNow()
        super.onDestroy()
    }
}

/**
 * Programa y cancela tareas periódicas o a hora diaria fija mediante JobScheduler.
 */
object ProgramadorSync {

    const val JOB_ID_PERIODICA = 4101
    const val JOB_ID_DIARIA = 4102
    const val JOB_ID_REANUDACION = 4103

    fun aplicarProgramacion(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val prefs = PreferenciasSeguras(context)

        scheduler.cancel(JOB_ID_PERIODICA)
        scheduler.cancel(JOB_ID_DIARIA)

        if (!prefs.programacionActiva) return

        val servicio = ComponentName(context, ServicioTrabajoSync::class.java)
        val tipoRed = if (prefs.soloWifi) {
            JobInfo.NETWORK_TYPE_UNMETERED
        } else {
            JobInfo.NETWORK_TYPE_ANY
        }

        if (prefs.modoProgramacion == ModoProgramacion.INTERVALO) {
            val minutos = prefs.intervaloMinutos.coerceAtLeast(5)
            val intervaloMs = minutos * 60_000L
            val builder = JobInfo.Builder(JOB_ID_PERIODICA, servicio)
                .setRequiredNetworkType(tipoRed)
                .setRequiresCharging(prefs.soloCargando)
                .setPersisted(true)
            if (minutos < 15) {
                builder
                    .setMinimumLatency(intervaloMs)
                    .setOverrideDeadline(intervaloMs + 2 * 60_000L)
            } else {
                builder.setPeriodic(intervaloMs)
            }
            scheduler.schedule(builder.build())
        } else {
            val retardoMs = calcularMilisHastaProximaHora(prefs.horaDiaria, prefs.minutoDiario)
            val job = JobInfo.Builder(JOB_ID_DIARIA, servicio)
                .setMinimumLatency(retardoMs)
                .setOverrideDeadline(retardoMs + 15 * 60_000L)
                .setRequiredNetworkType(tipoRed)
                .setRequiresCharging(prefs.soloCargando)
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        }
    }

    fun programarReanudacionRapida(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val prefs = PreferenciasSeguras(context)
        val servicio = ComponentName(context, ServicioTrabajoSync::class.java)
        val tipoRed = if (prefs.soloWifi) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
        val job = JobInfo.Builder(JOB_ID_REANUDACION, servicio)
            .setMinimumLatency(15 * 60_000L)
            .setRequiredNetworkType(tipoRed)
            .setPersisted(true)
            .build()
        scheduler.schedule(job)
    }

    fun describirProgramacion(prefs: PreferenciasSeguras): String {
        if (!prefs.programacionActiva) return "Desactivada"
        val detalles = mutableListOf<String>()
        if (prefs.modoProgramacion == ModoProgramacion.INTERVALO) {
            val min = prefs.intervaloMinutos
            detalles.add(
                if (min >= 60 && min % 60 == 0) {
                    val h = min / 60
                    if (h == 1) "Cada 1 hora" else "Cada $h horas"
                } else {
                    "Cada $min min"
                }
            )
        } else {
            detalles.add(String.format("Diaria a las %02d:%02d", prefs.horaDiaria, prefs.minutoDiario))
        }
        if (prefs.soloWifi) detalles.add("solo Wi-Fi")
        if (prefs.soloCargando) detalles.add("cargando")
        return detalles.joinToString(" · ")
    }

    private fun calcularMilisHastaProximaHora(hora: Int, minuto: Int): Long {
        val ahora = Calendar.getInstance()
        val objetivo = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hora)
            set(Calendar.MINUTE, minuto)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= ahora.timeInMillis + 30_000L) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return (objetivo.timeInMillis - ahora.timeInMillis).coerceAtLeast(60_000L)
    }
}

/**
 * Restaura la programación de tareas tras reiniciar el teléfono (sin servicio en primer plano ni notificación fija).
 */
class ReceptorArranque : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val accion = intent?.action ?: return
        if (accion != Intent.ACTION_BOOT_COMPLETED && accion != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val prefs = PreferenciasSeguras(context)
        GestorVisibilidad.sincronizarWidgetsSegunRol(context, prefs.rolLocal)
        WidgetAcceso.actualizarTodos(context)
        if (!prefs.iniciarConSistema) return

        if (prefs.programacionActiva) {
            ProgramadorSync.aplicarProgramacion(context)
        }
    }
}
