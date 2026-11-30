# SyncHide

Aplicación Android pura (100 % Kotlin sobre el marco nativo de Android, sin AndroidX ni dependencias externas) para sincronización local cifrada en red **Wi-Fi** entre dispositivos **SyncHide**, con roles diferenciados **Cliente** (violeta) y **Servidor** (verde esmeralda), caché privada de streaming, comprobador de actualizaciones, ocultación de icono y desbloqueo por **widget + PIN**.

- **Paquete:** `com.ea.synchide` (`app/build.gradle.kts`, `namespace` y `applicationId`).
- **Versión:** `0.0.14-alpha` (`versionCode 14`).
- **Pantallas principales:** `ActividadLanzador`, `ActividadSeleccionRol` y `ActividadPrincipal` (`app/src/main/java/com/ea/synchide/`).
- **Red local, streaming y actualizaciones:** `app/src/main/java/com/ea/synchide/red/` (`CriptoLan`, `ProtocoloLan`, `DescubridorLan`, `ServidorSyncLan`, `ClienteSyncLan`, `ProxyStreamLocal`, `CacheStreamServidor`, `ComprobadorActualizaciones`, `ActividadExploradorRemoto`, `ActividadVisorRemoto`).
- **Sincronización y datos:** `app/src/main/java/com/ea/synchide/sincronizacion/` (`MotorSincronizacion`, `ExploradorSaf`, `ProgramadorSync`) y `datos/` (`BaseDatosSync`, `PreferenciasSeguras`, `Modelos`).
- **Seguridad y widget:** `app/src/main/java/com/ea/synchide/seguridad/` (`ActividadDesbloqueo`, `GestorVisibilidad`, `GestorPermisosAlmacenamiento`) y `widget/` (`WidgetAcceso`).

Consulta [README.md](README.md) para la guía completa de funciones y puesta en marcha.
