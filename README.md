# SyncHide

Aplicación Android de sincronización local cifrada en red **Wi-Fi** entre dispositivos **SyncHide**, sin servidores externos ni cuentas en la nube, con ocultación de icono en el launcher y acceso protegido mediante **widget discreto + PIN**.

- **Paquete:** `com.ea.synchide`
- **Versión actual:** `0.0.4-alpha` (`versionCode 4`)
- **Compatibilidad:** Android 7.0+ (`minSdk 24`, `targetSdk 36`, 100 % Kotlin sobre el marco nativo de Android, sin dependencias externas)

## Características principales

### 1. Red local Wi-Fi y relación de confianza (Cliente / Servidor)
- **Descubrimiento automático** de otros dispositivos SyncHide en la misma Wi-Fi combinando **Android NsdManager (mDNS `_synchide._tcp.`)** y **baliza UDP (`45821`)**, además de vinculación por **IP manual**.
- **Vinculación segura por código temporal de 6 dígitos** (vigente 3 minutos, bloqueo tras 5 intentos fallidos): deriva una clave temporal (`PBKDF2WithHmacSHA256`) e intercambia cifrada con **AES-256-GCM** una clave compartida única de 256 bits almacenada con **Android Keystore**.
- **Roles automáticos al vincular:**
  - Quien **genera el código** adopta el rol de **Servidor** y crea automáticamente una carpeta de recepción con el **nombre del dispositivo Cliente**.
  - Quien **introduce el código** adopta el rol de **Cliente**.
- Todas las órdenes van autenticadas con **HMAC-SHA256** (con protección anti-replay) y las transferencias de archivos viajan cifradas extremo a extremo con **AES-256-GCM por bloques de 64 KB**.

### 2. Sincronización inteligente y control desde el Servidor
- **Cliente:** selecciona qué carpetas locales sincronizar. Su configuración por defecto es **direccional en caliente hacia el Servidor** (`Cliente → Servidor`).
- **Detección en caliente y tareas programadas:** servicio en primer plano (`dataSync`) con `FileObserver` + `ContentObserver` y barrido incremental, además de programación por intervalo (15 min a 24 h) o a hora diaria fija con `JobScheduler` y reactivación al iniciar el teléfono.
- **Control exclusivo del Servidor:** solo el Servidor puede añadir o eliminar carpetas de la sincronización del Cliente y cambiar la dirección a **Servidor → Cliente** o **Bidireccional**.

### 3. Explorador remoto, miniaturas y streaming en el Servidor
- Navegación por la estructura de directorios del Cliente desde el Servidor (requiere conceder **«Acceso a todos los archivos»** en el Cliente).
- Vista en cuadrícula con **miniaturas cifradas** de fotos y vídeos (con caché en memoria).
- **Visor integrado:** fotos a pantalla completa y **vídeos en streaming progresivo** con barra de avance/retroceso (`HTTP 206 Partial Content` mediante proxy loopback local `127.0.0.1` alimentado por rangos cifrados desde el Cliente).

### 4. Ocultación, PIN y Widget discreto
- **PIN de desbloqueo** (4 a 8 dígitos) protegido con hash salado `PBKDF2WithHmacSHA256`, `FLAG_SECURE` y bloqueo temporal tras 5 fallos.
- **Ocultación del icono en el launcher** mediante `.AliasLauncher`.
- **Widget discreto** en la pantalla de inicio con 3 estilos (*Notas rápidas*, *Minimalista* y *Estado de respaldo*) que solicita el PIN para abrir la app.

## Uso rápido entre dos teléfonos

1. Instala `SyncHide-0.0.4-alpha.apk` en ambos dispositivos conectados a la misma red Wi-Fi.
2. En el teléfono **Cliente**, concede **«Acceso a todos los archivos»** y **«Batería sin restricciones»** desde la pestaña **Carpetas** (para ver todos los archivos/ocultos y mantener el streaming activo en segundo plano).
3. En el teléfono **Servidor**, abre **Red Wi-Fi** y pulsa **«Generar código de vinculación»**.
4. En el teléfono **Cliente**, abre **Red Wi-Fi → «Buscar en Wi-Fi»**, toca **«Vincular»** sobre el Servidor e introduce el código de 6 dígitos.
5. Desde el Servidor podrás abrir **«Explorar archivos, miniaturas y carpetas sync»** sobre el Cliente vinculado para ver sus directorios, reproducir fotos/vídeos en streaming y gestionar sus carpetas y direcciones de sincronización.
