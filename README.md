# SyncHide

Aplicación Android de sincronización local cifrada en red **Wi-Fi** entre dispositivos **SyncHide**, sin servidores externos ni cuentas en la nube, con roles visuales diferenciados (**Cliente** en violeta y **Servidor** en verde esmeralda), caché local de streaming, ocultación de icono en el launcher y acceso protegido mediante **widget discreto + PIN**.

- **Paquete:** `com.ea.synchide`
- **Versión actual:** `0.1.2-beta` (`versionCode 20`)
- **Compatibilidad:** Android 7.0+ (`minSdk 24`, `compileSdk 36`, `targetSdk 36`, 100 % Kotlin sobre el marco nativo de Android sin AndroidX ni Compose; usa únicamente `com.google.zxing:core:3.5.3` Java puro para códigos QR y no requiere notificaciones fijas en primer plano)

## Características principales

### 1. Selección de rol y temas visuales diferenciados
- **Selección inicial de rol (`ActividadSeleccionRol`)**: al abrir la app por primera vez eliges si el teléfono actuará como **Modo Cliente** o **Modo Servidor** (cambiable en cualquier momento desde la pestaña **Oculto**).
- **Interfaz exclusiva por rol**: cada rol muestra únicamente sus pestañas y herramientas, con soporte completo de márgenes seguros (`WindowInsets` para Android 15+/edge-to-edge).
- **Identidad visual clara**:
  - **Modo Cliente:** tema claro con acento **violeta / lavanda** (`#5F33E1`).
  - **Modo Servidor:** tema claro con acento **verde esmeralda / menta** (`#128C5C`) en pantalla principal, tarjeta hero, barra inferior, botones, explorador remoto y pantalla de PIN.

### 2. Red local Wi-Fi, vinculación y presencia en tiempo real
- **Descubrimiento automático** en la misma Wi-Fi mediante **Android NsdManager (mDNS `_synchide._tcp.`)** y **baliza UDP (`45821`)**, además de vinculación rápida por **código QR** o por **IP manual**.
- **Vinculación segura por código temporal de 6 dígitos y código QR**: al generar un código en el Servidor (vigente 3 minutos, bloqueo tras 5 intentos fallidos) se muestra automáticamente un código QR (`synchide://pair?...`) listo para escanear desde el Cliente con el escáner nativo **Camera2** (`ActividadEscanerQr`, con autofoco y linterna), derivando la clave temporal (`PBKDF2WithHmacSHA256`) e intercambiando cifrada con **AES-256-GCM** una clave compartida de 256 bits almacenada con **Android Keystore**.
- **Seguridad extremo a extremo**: todas las órdenes van autenticadas con **HMAC-SHA256** (con protección anti-replay) y los archivos viajan cifrados en bloques de 64 KB con **AES-256-GCM**.
- **Esfera de estado en línea (Modo Servidor)**: cada Cliente vinculado muestra una esfera **verde (Conectado)** o **roja (Desconectado)** respaldada por comprobación activa periódica `PING` en primer plano y actividad de red.

### 3. Sincronización inteligente, filtros y progreso en vivo
- **Inicio desde Cliente o desde Servidor**:
  - En **Modo Cliente**: selecciona carpetas locales (incluyendo archivos/carpetas ocultos), define exclusiones por comodines (`*.pdf`, `*.tmp`) y directorios, y configura tareas programadas por intervalo (**desde cada 5 minutos hasta cada 24 horas**) o a **hora diaria fija** mediante `JobScheduler` (sin servicio en primer plano ni notificación permanente).
  - En **Modo Servidor**: botón global **«Sincronizar ahora»** y botón individual **«Sincronizar»** por Cliente vinculado mediante los comandos autenticados `TRIGGER_SYNC`, `GET_SYNC_STATUS` y `CANCEL_SYNC`, orquestando tanto subidas **Cliente → Servidor** como envíos **Servidor → Cliente** y **Bidireccional**.
- **Ruta de recepción por defecto en el Servidor**: `/storage/emulated/0/<nombre_cliente>/<carpeta>/` (o carpeta SAF personalizada), con indexación multimedia automática (`MediaScannerConnection`).
- **Barra de progreso determinada y cancelación inmediata**: muestra porcentaje real, contador `X / N`, nombre del archivo actual y botón **Cancelar** operativo en ambos roles (incluyendo recepciones pasivas `UPLOAD_FILE`).
- **Registro individual por archivo**: historial detallado de eventos (`SUBIDO`, `ACTUALIZADO`, `ENVIADO`, `RECIBIDO`, `CANCELADO`, etc., hasta 500 eventos retenidos y 100 visibles).

### 4. Explorador remoto, visor en streaming y caché local del Servidor
- **Explorador remoto (`ActividadExploradorRemoto`)**: navega por los directorios del Cliente, visualiza miniaturas cifradas, añade/quita carpetas sincronizadas y cambia su dirección (`Cliente → Servidor`, `Servidor → Cliente`, `Bidireccional`).
- **Visor multimedia con gestos (`ActividadVisorRemoto`)**: fotos a pantalla completa y **vídeos en streaming progresivo** (`HTTP 206 Partial Content` vía proxy local `127.0.0.1`), navegación deslizando a izquierda/derecha (`‹` / `›`) y acciones remotas de **descarga cifrada**, **renombrado** y **eliminación**.
- **Caché privada de streaming en el Servidor (`CacheStreamServidor`)**: guarda en disco privado (`cacheDir/stream_cache`, fuera de la galería, cuota LRU de 512 MB) cada foto, rango de vídeo y miniatura visualizados para acelerar repeticiones y *seek*, junto con indicador de espacio ocupado y botón **«Vaciar caché»** en el Modo Servidor.

### 5. Widgets por rol, Modo Oculto (exclusivo Cliente), Ajustes y actualizaciones
- **Modo Oculto y widgets de acceso (exclusivos del Modo Cliente)**: **PIN de desbloqueo** (4 a 8 dígitos con hash salado `PBKDF2WithHmacSHA256` y bloqueo temporal tras 5 intentos fallidos), bloqueo de capturas (`FLAG_SECURE`), **camuflaje técnico diagnóstico** (`CamuflajeDiagnostico`: disfraza toda la interfaz como un informe de telemetría ilegible, bloquea todos los botones y solo se revela manteniendo pulsado el icono superior durante 3 segundos), **ocultación del icono en el launcher** (`ActividadLanzador`) y **widgets discretos** (`WidgetAcceso` y `WidgetStealth` 1×1 traslúcido, habilitados únicamente en Modo Cliente).
- **Widget «Hosts en línea» (exclusivo del Modo Servidor)**: en **Modo Servidor**, la pestaña pasa a llamarse **Ajustes** (restaurando automáticamente el icono si estaba oculto), se deshabilitan los widgets de Cliente y se habilita el widget verde **Hosts en línea** (`WidgetServidorHosts`), que muestra hasta 5 Clientes vinculados con esferas verde/roja, botón de refresco en vivo por `PING` y acceso directo al explorador remoto de cada Cliente.
- **Comprobador de actualizaciones**: botón **«Comprobar actualizaciones»** en la pestaña **Oculto** (Cliente) / **Ajustes** (Servidor) que consulta las releases de GitHub de `ApostolWario/SyncHide` y ofrece descarga directa del nuevo APK.

## Uso rápido entre dos teléfonos

1. Descarga e instala `SyncHide-v0.1.2-beta.apk` desde [Releases](https://github.com/ApostolWario/SyncHide/releases) en ambos dispositivos conectados a la misma Wi-Fi.
2. Al abrir la app, elige **Modo Servidor** (verde) en el teléfono receptor y **Modo Cliente** (violeta) en el teléfono que compartirá sus carpetas.
3. Concede **«Acceso a todos los archivos»** y **«Batería sin restricciones»** en ambos teléfonos para acceder a todo el almacenamiento y evitar cortes en segundo plano.
4. En el **Servidor**, pulsa **«Generar código y QR de vinculación»**; en el **Cliente**, entra en **Red Wi-Fi** y pulsa **«Escanear QR del Servidor»** para vincular al instante (o usa **«Buscar en Wi-Fi»** / **«Por IP manual»** con el código de 6 dígitos).
5. Desde el **Servidor** verás la esfera verde/roja de cada Cliente, podrás pulsar **«Sincronizar ahora»** con barra de progreso en vivo, explorar y reproducir fotos/vídeos en streaming (con caché local vaciable) y gestionar sus carpetas sincronizadas.
