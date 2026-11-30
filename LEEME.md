# SyncHide

Aplicación Android de sincronización local cifrada en red **Wi-Fi** entre dispositivos **SyncHide** con roles **Cliente / Servidor**, detección en caliente, tareas programadas, explorador remoto con miniaturas y streaming, ocultación de icono y desbloqueo por **widget + PIN**.

- **Paquete:** `com.ea.synchide` (`app/build.gradle.kts`, `namespace` y `applicationId`).
- **Versión:** `0.0.4-alpha` (`versionCode 4`).
- **Pantalla principal:** `app/src/main/java/com/ea/synchide/ActividadPrincipal.kt` y `app/src/main/res/layout/actividad_principal.xml`.
- **Red local y streaming:** `app/src/main/java/com/ea/synchide/red/` (`CriptoLan`, `ProtocoloLan`, `DescubridorLan`, `ServidorSyncLan`, `ClienteSyncLan`, `ProxyStreamLocal`, `ActividadExploradorRemoto`, `ActividadVisorRemoto`).
- **Sincronización y datos:** `app/src/main/java/com/ea/synchide/sincronizacion/` y `datos/`.
- **Seguridad y widget:** `app/src/main/java/com/ea/synchide/seguridad/` y `widget/`.

Consulta [README.md](README.md) para la guía completa de funcionamiento y vinculación.
