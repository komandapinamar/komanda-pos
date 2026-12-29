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

## Raspberry Pi

La [edición para Raspberry Pi](https://github.com/komandapinamar/komanda-pos/releases/download/raspberry-pi/KomandaPOS-Pi.apk)
se actualiza desde GitHub con conexión a internet. Requiere Android 12 o posterior.
Está firmada para actualizar la instalación original de la Pi de Komanda y las versiones
posteriores de este canal. La edición de Google Play tiene otra firma.

1. Cuando no haya ventas en curso, desfijá la pantalla si hace falta. Abrí el APK en
   Android desde el navegador o un pendrive y elegí **Actualizar**. Si Android rechaza la
   firma, conservá la instalación y comprobá a qué canal pertenece. No borres los datos.
2. Abrí Komanda POS, tocá **Abrir ajustes**, activá **Permitir desde esta fuente** para
   **Komanda POS** y volvé. Si lo postergaste, el permiso está en Ajustes → Aplicaciones →
   Acceso especial → Instalar aplicaciones desconocidas. El permiso del navegador o
   del explorador de archivos se puede revocar después de la primera instalación.
3. Comprobá la versión y el estado en el inicio de sesión o el backoffice. Si Android
   pregunta qué app usar para el inicio, elegí **Komanda POS** y **Siempre**.

Con el POS en primer plano, la app consulta el canal al abrirse y cada 15 minutos.
Para instalar espera tres minutos sin interacción en el inicio de sesión o en el
tablero, incluido el modo cocina. El tablero debe estar sincronizado, sin pedidos
activos, cambios de estado en curso ni carrito. Aunque cocina se vea vacía, un
pedido pendiente de cobro o listo para entregar aplaza la instalación. La app
verifica la descarga y vuelve a comprobar el uso del POS antes de actualizarlo.
Android reinicia la app al reemplazarla
y puede pedir confirmación según las políticas del dispositivo. Si falla la red,
se conserva la versión instalada y se reintenta automáticamente.

Cada push a `main` ejecuta [las pruebas y la publicación](https://github.com/komandapinamar/komanda-pos/actions/workflows/raspberry-pi.yml).
La variante `pi` usa `versionCode = 1000000 + GITHUB_RUN_NUMBER` y muestra el commit en
`versionName`. La [publicación raspberry-pi](https://github.com/komandapinamar/komanda-pos/releases/tag/raspberry-pi)
mantiene un enlace estable. El commit vigente figura en las notas y en `update.properties`.
Para distribuir una corrección, hacé un nuevo commit en `main` o ejecutá el flujo manualmente.
Para revertir un cambio, revertí el commit en `main` y dejá que se publique con un número mayor.

El entorno de GitHub `raspberry-pi` limita la firma a `main` y contiene `PI_KEYSTORE_BASE64`,
`PI_STORE_PASSWORD` y `PI_LINEAGE_BASE64` (prueba de rotación de firma). Conservá una
copia privada de esos archivos. El flujo de Play y las variantes normales siguen separados.

## Factura B a consumidor final

En el tablero o el historial, abrí un pedido cobrado y tocá **Factura B**.
Revisá el número del pedido, el CUIT emisor, el total y el IVA del 21 % ya incluido en ese total. **Cancelar** cierra la
vista previa. En producción, tanto **Emitir factura B** como **Reintentar emisión de
factura B** pueden emitir una factura real. En desarrollo los botones dicen
**Simular factura B** y **Reintentar simulación**. La copia de prueba indica
que carece de validez fiscal.

Al aprobarse, podés abrir el PDF o imprimir una copia en la impresora de mostrador.
Si se corta la conexión, consultá el estado en el mismo pedido. El reintento conserva
la clave del primer intento. Una reimpresión nunca solicita otra factura.
La copia omite el PIN de retiro, los datos de contacto y las instrucciones de cobro.
El botón **Ticket** mantiene la impresión interna.

## Editar productos desde el backoffice

Abrí el candado del tablero e ingresá con el usuario del dueño del local.
En **Productos**, buscá por nombre o código de barras, o filtrá por categoría.
Tocá **Editar** para modificar el nombre, el precio o la categoría. Para un
producto pesable, el precio es el de referencia por kilo. **Guardar cambios**
conserva el estado del producto y no modifica el stock ni el código de barras.

Si alguien modificó el producto mientras lo editabas, el POS vuelve a cargar
el catálogo. Revisá los datos antes de volver a editar. Si cambia el precio o
la categoría de un producto en un pedido en curso, volvé a aplicar su promoción.

El acceso a Productos depende del dueño que entra al backoffice. Si la caja
está a nombre de un empleado o administrador, el POS usa una sesión temporal
del dueño para el catálogo y solicita su cierre al volver a pedidos. El acceso
del dueño se cierra al pasar la app a segundo plano o después de 10 minutos
sin actividad. Los cambios sin guardar se descartan.

## Códigos promocionales en pedidos manuales

Agregá los productos, tocá **Ver carrito** y completá **Código promocional**.
Con perfil de dueño o administrador, tocá **Aplicar** para ver el descuento
y el total. Si cambiás los productos o las cantidades, volvé a aplicar el código.
Podés tocar **Quitar** para seguir sin la promoción.

Con perfil de empleado, el carrito muestra el subtotal y el sistema valida el
código al tocar **Crear pedido**. El POS muestra el total confirmado al finalizar.
Si el código se rechaza, el carrito se conserva para corregirlo o quitarlo.

## Modo cocina

Desde el tablero, tocá **Modo cocina** para ver a pantalla completa el total
de productos y los tickets en preparación. Cada lista se desplaza por separado.
Podés imprimir una comanda o marcarla como lista sin acceder a los controles
de caja ni al backoffice.

Mientras está abierta la vista de cocina, suena una campanita por cada pedido
que entra a preparación con el pago confirmado. Los tickets que ya estaban al
abrir la vista no suenan.

Si se cancela un pedido pago en preparación o listo para entregar, el POS anuncia
su número por voz y muestra el nombre y los productos del pedido cancelado.
Tocá **Entendido** para cerrar cada aviso. Si hay varias cancelaciones, se
muestran una por una. Si Android no tiene voz en español disponible, se escucha
«Atención, se canceló un pedido» y el número sigue visible en pantalla. Ajustá
el volumen multimedia de Android para regular los avisos.

Para volver al tablero, tocá **Salir del modo cocina** en el encabezado de los
tickets. El gesto Atrás de Android mantiene abierta la vista de cocina.

## Pantalla del cliente

Con el POS en primer plano, la pantalla trasera reproduce en bucle y sin sonido
el video local `komanda_crt_tv.mp4`. Al agregar el primer producto de un pedido
manual, el video se pausa y se muestran los productos y sus cantidades.
Al crear el pedido, vaciar el carrito o volver al tablero se reanuda el video.
Si falla el envío, el pedido sigue visible para corregirlo o reintentar.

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
