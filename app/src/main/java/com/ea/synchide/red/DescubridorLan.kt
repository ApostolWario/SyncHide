package com.ea.synchide.red

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.ea.synchide.datos.BaseDatosSync
import com.ea.synchide.datos.DispositivoDescubierto
import com.ea.synchide.datos.PreferenciasSeguras
import com.ea.synchide.sincronizacion.MotorSincronizacion
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Descubre y anuncia dispositivos SyncHide en la red local Wi-Fi combinando:
 * 1) Android NsdManager (mDNS / DNS-SD: _synchide._tcp.)
 * 2) Baliza UDP de respaldo en el puerto 45821 para routers que filtran mDNS.
 */
object DescubridorLan {

    private const val TIPO_SERVICIO_NSD = "_synchide._tcp."
    private const val TIPO_PROBE_UDP = "SYNCHIDE_PROBE"
    private const val TIPO_ANUNCIO_UDP = "SYNCHIDE_HERE"

    private var nsdManager: NsdManager? = null
    private var listenerRegistro: NsdManager.RegistrationListener? = null
    private var listenerDescubrimiento: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private val escuchaUdpActiva = AtomicBoolean(false)
    private var socketUdp: DatagramSocket? = null
    private var ejecutorUdp: ExecutorService? = null

    @Synchronized
    fun iniciarAnuncio(context: Context, puertoTcp: Int) {
        val appCtx = context.applicationContext
        val prefs = PreferenciasSeguras(appCtx)

        iniciarEscuchaUdp(appCtx)

        try {
            val manager = appCtx.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = manager
            detenerRegistroNsd()

            val info = NsdServiceInfo().apply {
                serviceName = "SyncHide-${prefs.idDispositivoLocal.take(6)}"
                serviceType = TIPO_SERVICIO_NSD
                port = puertoTcp
                setAttribute("id", prefs.idDispositivoLocal)
                setAttribute("name", prefs.nombreDispositivoLocal.take(40))
            }

            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            listenerRegistro = listener
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun detenerAnuncio(context: Context) {
        detenerRegistroNsd()
        detenerEscuchaUdp()
        liberarMulticastLock()
    }

    /**
     * Activa la búsqueda de otros SyncHide en la Wi-Fi actual (mDNS + sonda UDP).
     */
    @Synchronized
    fun iniciarBusqueda(context: Context) {
        val appCtx = context.applicationContext
        adquirirMulticastLock(appCtx)
        iniciarEscuchaUdp(appCtx)
        enviarSondaUdp(appCtx)

        try {
            val manager = appCtx.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = manager
            detenerBusquedaNsd()

            val listener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (!serviceInfo.serviceType.contains("_synchide")) return
                    @Suppress("DEPRECATION")
                    manager.resolveService(
                        serviceInfo,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(resuelto: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val host = resuelto.host?.hostAddress ?: return
                                val puerto = resuelto.port
                                val attrs = resuelto.attributes
                                val id = attrs["id"]?.let { String(it, Charsets.UTF_8) }
                                    ?: resuelto.serviceName
                                val nombre = attrs["name"]?.let { String(it, Charsets.UTF_8) }
                                    ?: resuelto.serviceName
                                procesarPeerDescubierto(appCtx, id, nombre, host, puerto)
                            }
                        }
                    )
                }
            }
            listenerDescubrimiento = listener
            manager.discoverServices(TIPO_SERVICIO_NSD, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun detenerBusqueda() {
        detenerBusquedaNsd()
        liberarMulticastLock()
    }

    fun enviarSondaUdp(context: Context) {
        val appCtx = context.applicationContext
        Executors.newSingleThreadExecutor().execute {
            try {
                val prefs = PreferenciasSeguras(appCtx)
                val paqueteJson = JSONObject().apply {
                    put("tipo", TIPO_PROBE_UDP)
                    put("id", prefs.idDispositivoLocal)
                    put("nombre", prefs.nombreDispositivoLocal)
                    put("puerto", if (ServidorSyncLan.puertoActivo > 0) ServidorSyncLan.puertoActivo else prefs.puertoServidorLan)
                }.toString().toByteArray(Charsets.UTF_8)

                DatagramSocket().use { ds ->
                    ds.broadcast = true
                    for (destino in obtenerDireccionesBroadcast()) {
                        try {
                            val packet = DatagramPacket(
                                paqueteJson,
                                paqueteJson.size,
                                destino,
                                PreferenciasSeguras.PUERTO_DESCUBRIMIENTO_UDP
                            )
                            ds.send(packet)
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    private fun iniciarEscuchaUdp(context: Context) {
        if (escuchaUdpActiva.get() && socketUdp?.isClosed == false) return
        val appCtx = context.applicationContext

        try {
            val ds = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(PreferenciasSeguras.PUERTO_DESCUBRIMIENTO_UDP))
            }
            socketUdp = ds
            escuchaUdpActiva.set(true)
            ejecutorUdp = Executors.newSingleThreadExecutor()
            ejecutorUdp?.execute {
                val buffer = ByteArray(2048)
                while (escuchaUdpActiva.get() && !ds.isClosed) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        ds.receive(packet)
                        val texto = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val json = JSONObject(texto)
                        val tipo = json.optString("tipo")
                        val idRemoto = json.optString("id")
                        val nombreRemoto = json.optString("nombre", "SyncHide")
                        val puertoRemoto = json.optInt("puerto", PreferenciasSeguras.PUERTO_DEFECTO_LAN)
                        val ipRemota = packet.address?.hostAddress ?: continue

                        val prefs = PreferenciasSeguras(appCtx)
                        if (idRemoto.isBlank() || idRemoto == prefs.idDispositivoLocal) continue

                        if (tipo == TIPO_PROBE_UDP) {
                            procesarPeerDescubierto(appCtx, idRemoto, nombreRemoto, ipRemota, puertoRemoto)
                            if (ServidorSyncLan.estaActivo()) {
                                val respuesta = JSONObject().apply {
                                    put("tipo", TIPO_ANUNCIO_UDP)
                                    put("id", prefs.idDispositivoLocal)
                                    put("nombre", prefs.nombreDispositivoLocal)
                                    put("puerto", ServidorSyncLan.puertoActivo)
                                }.toString().toByteArray(Charsets.UTF_8)
                                ds.send(
                                    DatagramPacket(
                                        respuesta,
                                        respuesta.size,
                                        packet.address,
                                        PreferenciasSeguras.PUERTO_DESCUBRIMIENTO_UDP
                                    )
                                )
                            }
                        } else if (tipo == TIPO_ANUNCIO_UDP) {
                            procesarPeerDescubierto(appCtx, idRemoto, nombreRemoto, ipRemota, puertoRemoto)
                        }
                    } catch (_: Exception) {
                        if (!escuchaUdpActiva.get()) break
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun procesarPeerDescubierto(
        context: Context,
        idRemoto: String,
        nombre: String,
        ip: String,
        puerto: Int
    ) {
        val prefs = PreferenciasSeguras(context)
        if (idRemoto.isBlank() || idRemoto == prefs.idDispositivoLocal) return

        GestorVinculacion.registrarDescubierto(
            DispositivoDescubierto(
                idDispositivo = idRemoto,
                nombre = nombre,
                ip = ip,
                puerto = puerto
            )
        )

        // Si ya es un dispositivo de confianza, actualizar su IP/puerto DHCP automáticamente
        val db = BaseDatosSync.obtener(context)
        if (db.obtenerDispositivoPorIdRemoto(idRemoto) != null) {
            db.actualizarDireccionDispositivo(idRemoto, ip, puerto, nombre)
        }
        MotorSincronizacion.notificarCambiosUi(context)
    }

    private fun obtenerDireccionesBroadcast(): List<InetAddress> {
        val resultado = LinkedHashSet<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    ia.broadcast?.let { resultado.add(it) }
                }
            }
        } catch (_: Exception) {
        }
        try {
            resultado.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {
        }
        return resultado.toList()
    }

    private fun detenerRegistroNsd() {
        val l = listenerRegistro ?: return
        try {
            nsdManager?.unregisterService(l)
        } catch (_: Exception) {
        }
        listenerRegistro = null
    }

    private fun detenerBusquedaNsd() {
        val l = listenerDescubrimiento ?: return
        try {
            nsdManager?.stopServiceDiscovery(l)
        } catch (_: Exception) {
        }
        listenerDescubrimiento = null
    }

    private fun detenerEscuchaUdp() {
        escuchaUdpActiva.set(false)
        try {
            socketUdp?.close()
        } catch (_: Exception) {
        }
        socketUdp = null
        ejecutorUdp?.shutdownNow()
        ejecutorUdp = null
    }

    private fun adquirirMulticastLock(context: Context) {
        try {
            if (multicastLock?.isHeld == true) return
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            multicastLock = wm.createMulticastLock("synchide_mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun liberarMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {
        }
        multicastLock = null
    }
}
