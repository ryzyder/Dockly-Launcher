# Dockly Launcher

Launcher ligero para Android TV / Google TV con estilo tipo Apple TV y diseño de **cristal**: fichas 16:9, temas animados, orden por uso, app de inicio con vigilante, modo kiosco, una **Biblioteca** de apps, y secciones de **Juegos**, **Video** y **TV**. Sin dependencias pesadas (APK de unos 3 MB).

Dockly **no incluye ni ofrece contenido** (ni juegos, ni listas, ni videos). Cada usuario usa sus propias copias y sus propias listas.

## Capturas
Android TV 14 (emulador, 1080p), Dockly 1.0.5.

| Inicio | Secciones |
|---|---|
| ![Inicio](docs/capturas/01-inicio.png) | ![Secciones](docs/capturas/02-secciones.png) |

| Juegos | Video |
|---|---|
| ![Juegos](docs/capturas/03-juegos.png) | ![Video](docs/capturas/04-video.png) |

| TV | Opciones |
|---|---|
| ![TV](docs/capturas/05-tv.png) | ![Opciones](docs/capturas/06-opciones.png) |

## Funciones
- **Inicio:** apps instaladas ordenadas por uso (sin duplicados); fijar, mover, ocultar, carátula propia y eliminar o borrar datos (pulsación larga sobre una ficha).
- **Inicio automático:** app por defecto al arrancar y vigilante que la reabre. Modo kiosco (desbloqueo: Atrás ×10).
- **Temas:** Medianoche, Grafito, Negro, imagen propia y fondos animados (Atardecer, Aurora, Océano de noche, Océano playa). Vista previa en vivo desde Opciones.
- **Opciones** por categorías, con el mismo estilo de cristal.
- **Biblioteca:** catálogo de apps desde una hoja de Google Sheets (ver formato abajo).
- **Juegos:** detecta emuladores instalados (RetroArch, Dolphin, PPSSPP, DuckStation, NetherSX2, Flycast, melonDS…), escanea carpetas (selector del sistema o carpeta propia de Dockly), clasifica por sistema (20 sistemas), descarga carátulas públicas de libretro y lanza cada juego con su emulador. Puede descargar tus copias desde la pestaña `Juegos` de tu hoja.
- **Video:** videos sueltos (pestaña `Videos` de la hoja y los que añadas a mano). Reproductor con barra de progreso y búfer ampliado.
- **TV:** listas de canales M3U/M3U8 (por enlace o pestaña `Canales`): grupos, iconos, favoritos, ocultar canales o grupos, cambio de canal con las flechas o los números, lista de canales con OK, filtro de enlaces repetidos y validación opcional de enlaces caídos (con caché de 24 h).
- **Importar el ID de la hoja** desde un archivo `.idsx` (selector de archivos o USB).

## Una sola hoja de Google para todo
Con el ID de la hoja, Dockly lee estas pestañas (los nombres de pestaña y de columna, exactos, en la fila 1):

| Pestaña | Sección | Columnas |
|---|---|---|
| `Biblioteca` (la primera) | Biblioteca | `nombre, descripcion, paquete, version, enlace, foto, perfil, sha256` |
| `Juegos` | Juegos | `nombre, sistema, enlace, archivo, sha256` |
| `Videos` | Video | `nombre, grupo, enlace` |
| `Canales` | TV | `nombre, enlace, grupo, logo` |

- `Biblioteca`: `version` es un entero (el `versionCode` del APK); `enlace` es HTTPS directo al APK (los enlaces de Drive se convierten solos); `sha256` se verifica antes de instalar. Quien pueda editar la hoja controla lo que se instala: restringe la edición.
- `Juegos`: `sistema` acepta el id, el nombre o una palabra clave (`snes`, `Super Nintendo`…). Se descargan a la carpeta de Dockly.
- `Canales` y `Videos`: el enlace puede ser un video o canal suelto, o una lista M3U completa (se detecta por su contenido, por ejemplo una de Pastebin).
- Comparte la hoja como «cualquiera con el enlace puede ver». Hay una plantilla con las cuatro pestañas de ejemplo.

## Compilar
Requisitos: JDK 17, Android SDK (platform 37.2, build-tools 37.0.0), Gradle 9.9.4, AGP 9.5.3.

1. Copia `local.properties.example` a `local.properties` y ajusta `sdk.dir`.
2. (Opcional) copia `keystore.properties.example` a `keystore.properties` con tu llave; sin ella se firma con la de depuración.
3. Dos sabores:
   - `./gradlew assembleDirectaRelease` → `app/build/outputs/apk/directa/release/app-directa-release.apk`. Para distribuir fuera de Google Play: autoactualización desde GitHub Releases y la opción «Mantener Dockly como inicio» (servicio de accesibilidad, opcional).
   - `./gradlew bundlePlayRelease` → `app/build/outputs/bundle/playRelease/app-play-release.aab`. Para Google Play: **sin** accesibilidad ni autoactualización, ni en el código ni en el manifest.
4. Versiones: solo se edita `appVersion` en `app/build.gradle` (hasta 4 cifras). `versionCode = 2000000 + mayor·1.000.000 + menor·10.000 + parche·100 + revisión`. El tag del release es `v` + esa versión y el actualizador compara el nombre de versión.
5. Regla del proyecto: nada que use `su`, accesibilidad u otras APIs que Play no admita puede entrar en el sabor `play`; va solo en `src/directa`.

Paquete: `com.dockly.launcher`. minSdk 26, targetSdk 36. Reproductor: Media3 ExoPlayer (solo núcleo y HLS).

## Notas
- Los lanzamientos de cada emulador usan los intents públicos conocidos de cada uno; si alguno falla, abre un issue con el emulador y su versión.
- RetroArch necesita su núcleo instalado y poder leer la ruta del archivo (en Android 11 o superior no puede leer la carpeta interna de Dockly).
- Las carátulas se buscan por el nombre del archivo en el repositorio público `libretro-thumbnails` (se envía solo el nombre del juego).
