# Komanda POS

Aplicación Android nativa del **punto de venta** de Komanda: toma de pedidos,
tablero de cocina, caja e impresión térmica ESC/POS.

- Stack: Kotlin + Jetpack Compose + Coroutines + Retrofit/Moshi + Room
- `applicationId`: `com.komanda.pos`
- Bundle: `com.komanda.business`

## Requisitos

- JDK 17 (`org.gradle.java.home` ya apunta a `/usr/lib/jvm/java-17-openjdk`)
- Android SDK con la plataforma **API 37**
- Gradle se ejecuta con el wrapper incluido (9.5.0)

## Build de desarrollo

```bash
./gradlew :app:assembleDebug
./gradlew :app:installDebug          # con un dispositivo/emulador conectado
```

## Pedidos y pantalla del cliente

- Al revisar un pedido manual, nombre, descuento y notas están visibles antes de los productos.
- El tablero identifica cada compra por su número. El PIN de retiro sigue disponible para la validación interna y el campo de cobro oculta los dígitos.
- Al crear, preparar, entregar, anular, cobrar, devolver efectivo, imprimir manualmente o facturar, hay seis segundos para tocar **Deshacer**. **Confirmar ahora** evita la espera. El POS envía la acción al vencer el plazo o al confirmarla. Después del envío, este control ya no revierte la operación.
- Cada compra tiene su propio plazo. La sesión mantiene los cambios pendientes del tablero al navegar entre pantallas. Cerrar la sesión o terminar el proceso descarta las acciones que todavía no se enviaron.
- La pantalla trasera del Telpo reproduce en bucle y sin audio el video local `res/raw/komanda_crt_tv.mp4`. Si falla la reproducción, se muestra la imagen de marca.

## Fijar la pantalla en Android

Komanda POS solicita fijarse automáticamente al abrirse, sin botón en el tablero.
En un dispositivo común, Android pide confirmación. Si no aparece el aviso, revisá
**Fijar aplicaciones** (o **Fijar pantalla**) en los ajustes de seguridad de Android.
Para salir, usá el gesto de desfijar que indica Android; si los controles están ocultos,
deslizá desde el borde para mostrarlos. El dispositivo puede pedir el PIN de desbloqueo.
Si el administrador del dispositivo autoriza `com.komanda.pos` para modo kiosco,
Android puede fijarlo sin confirmación y el administrador controla la salida.

## Backend

La URL base se inyecta como `BuildConfig.DEFAULT_BASE_URL` y por defecto es
`https://kda.ar`. Se puede cambiar sin tocar código:

```bash
./gradlew :app:assembleDebug -Pkomanda.baseUrl=http://10.0.2.2:3000
# o
KOMANDA_BASE_URL=http://10.0.2.2:3000 ./gradlew :app:assembleDebug
```

Además, desde la pantalla de login se puede editar la URL del servidor; queda
guardada en las preferencias del dispositivo y tiene prioridad sobre el default.

## Firma y release

Las credenciales se leen de `keystore.properties` (gitignored) o de variables de
entorno. Si el archivo no existe, el build de release sale **sin firmar**.

```bash
./gradlew :app:bundleRelease
jarsigner -verify app/build/outputs/bundle/release/app-release.aab
```

Variables de entorno equivalentes (CI):

```
KOMANDA_KEYSTORE_FILE=/ruta/al/upload.jks
KOMANDA_KEYSTORE_PASSWORD=…
KOMANDA_KEY_ALIAS=komanda-pos
KOMANDA_KEY_PASSWORD=…
```

> La upload key vive **fuera del repo**, en `~/.komanda/keys/`. Hacé backup del
> `.jks` y de sus contraseñas: sin ella no se pueden firmar actualizaciones.

## Versionado

`version.properties` es la única fuente de verdad:

```properties
versionCode=3
versionName=0.0.2
```

`versionCode` debe incrementarse en 1 en cada subida a Play Console.

## Tests

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintRelease
```

## Publicación en Play

Ver [`PLAY.md`](PLAY.md) y [`PRIVACY.md`](PRIVACY.md).
