# Trivia Local para Android (Wi-Fi y Bluetooth)

## Compilar en GitHub
1. Crea un repositorio nuevo en github.com.
2. Descomprime el ZIP en una PC y sube **el contenido** de la carpeta TriviaLocal. La forma segura es GitHub Desktop, porque la carpeta oculta `.github` debe subirse también.
3. Abre la pestaña **Actions**, entra en la ejecución **APK** y espera la marca verde.
4. Descarga **TriviaLocal-APK** (abajo, en Artifacts) y descomprímelo.

## Instalar
Copia `app-debug.apk` al teléfono, ábrelo y permite "instalar apps desconocidas". Cada compilación usa una firma distinta: desinstala la versión anterior antes de actualizar.

## Jugar
1. El anfitrión activa su zona Wi-Fi, abre la app y toca **Crear partida**; guarda su perfil y crea la sala.
2. Toca **Invitar** para mostrar la dirección y el QR.
3. Los demás se conectan a esa Wi-Fi y escanean el QR con la cámara (navegador), o usan **Unirse** en la app.

**Importar** agrega archivos JSON con el mismo formato que los incluidos.

## Jugar por Bluetooth
1. Todos instalan la APK.
2. El anfitrión elige **Crear partida · Bluetooth**, acepta que el teléfono sea visible y crea la sala.
3. Los demás eligen **Unirse · Bluetooth**, tocan el teléfono del anfitrión, guardan su perfil y pulsan **Buscar partida**.
4. La visibilidad dura 5 minutos; el botón **Invitar** la activa otra vez.

En Android 11 o anterior hay que encender la ubicación para buscar.

## Estado
La APK no se ha compilado ni probado en teléfonos.
