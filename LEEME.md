# SyncHide

Aplicación Android nativa (100 % Kotlin sobre el marco de Android, sin AndroidX ni Compose, con `com.google.zxing:core:3.5.3` Java puro para códigos QR) para sincronización local cifrada en red **Wi-Fi** entre dispositivos **SyncHide**, con roles diferenciados **Cliente** (violeta) y **Servidor** (verde esmeralda), vinculación por código QR (`Camera2`), caché privada de streaming, comprobador de actualizaciones, ocultación de icono y desbloqueo por **widget + PIN**.

- **Paquete:** `com.ea.synchide` (`app/build.gradle.kts`, `namespace` y `applicationId`).
- **Versión:** `0.1.2-beta` (`versionCode 20`).
- **Pantallas principales:** `ActividadLanzador`, `ActividadSeleccionRol` y `ActividadPrincipal` (`app/src/main/java/com/ea/synchide/`).
- **Red local, QR, streaming y actualizaciones:** `app/src/main/java/com/ea/synchide/red/` (`CriptoLan`, `ProtocoloLan`, `DescubridorLan`, `QrVinculacion`, `ActividadEscanerQr`, `ServidorSyncLan`, `ClienteSyncLan`, `ProxyStreamLocal`, `CacheStreamServidor`, `ComprobadorActualizaciones`, `ActividadExploradorRemoto`, `ActividadVisorRemoto`).
- **Sincronización y datos:** `app/src/main/java/com/ea/synchide/sincronizacion/` (`MotorSincronizacion`, `ExploradorSaf`, `ProgramadorSync`) y `datos/` (`BaseDatosSync`, `PreferenciasSeguras`, `Modelos`).
- **Seguridad y widgets por rol:** `app/src/main/java/com/ea/synchide/seguridad/` (`ActividadDesbloqueo`, `CamuflajeDiagnostico`, `GestorVisibilidad`, `GestorPermisosAlmacenamiento`) y `widget/` (`WidgetAcceso`, `WidgetStealth`, `WidgetServidorHosts`).

Consulta [README.md](README.md) para la guía completa de funciones y puesta en marcha.
