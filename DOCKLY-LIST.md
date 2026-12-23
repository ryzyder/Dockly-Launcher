# Dockly Launcher 1.4.0 y EmuCore 0.0.4

## Configurar la colección

En Ajustes de Dockly Launcher abre **Dockly List**. Puedes pegar un código de Pastebin, un enlace HTTPS, el índice XML de una consola identificable por la ruta o el texto de la lista. Para usar un USB elige **Importar archivo** y selecciona un .dkl o .txt en UTF-8. La actualización es manual. Si cambias un archivo en el USB vuelve a importarlo. La opción «Actualizar lista» vuelve a consultar el origen remoto o los índices de la copia local.

Las secciones se escriben en inglés. Las líneas que empiezan con # o ; son comentarios. Una lista de ejemplo sería la siguiente.

```ini
[DOCKLY]
version=1
name=My library

[ROMS]
GENESIS|https://example.org/collection/collection_files.xml

[IPTV]
My TV|https://example.org/list.m3u

[CHANNELS]
News One|News|https://example.org/live.m3u8|https://example.org/logo.png
News Two|News|https://example.org/live2.m3u8

[VIDEOS]
My film|Family|https://example.org/movie.mp4
```

Los enlaces del ejemplo son ilustrativos. Usa tus propias copias y fuentes autorizadas. No publiques contraseñas, listas privadas ni credenciales en Pastebin. No se necesita una cuenta de Pastebin para importar archivos locales.

- **ROMS** recibe índices XML con raíz `files` y entradas `file` originales. El primer campo identifica la consola, como GENESIS, MD, NES, SNES, GB o GBA. Se elige una edición por consola y título. Se prioriza Europa, luego EE. UU. y por último World. Dentro de la región se favorece el idioma del equipo entre español, inglés y portugués. Los archivos sin idioma declarado siguen disponibles. Los nombres distintos de un mismo juego pueden aparecer por separado. No se descargan ROM al importar.
- **IPTV** acepta listas M3U y emisiones HLS. **CHANNELS** añade canales sueltos, con logotipo opcional. **VIDEOS** añade vídeos directos. Puedes conservar la configuración de Google Sheets y las listas anteriores.
- Al quitar la lista se conservan las descargas y guardados. Cambiar el idioma recalcula la selección al volver a abrir Juegos.

## Jugar y guardar

Instala los dos APK firmados del mismo distribuidor. Desde **Juegos → Perfil** puedes crear, elegir y renombrar jugadores. El principal conserva la ubicación anterior de los guardados. Los demás tienen carpetas independientes en EmuCore. Al desinstalar o borrar datos se pueden perder perfiles y partidas.

Al pulsar una ROM remota aparece su ficha. **Temporal** descarga una única copia en la caché de EmuCore y abre la partida. Se elimina al salir. Si Android interrumpe el proceso los restos se recogen con la siguiente descarga temporal. Hace falta internet para volver a jugar. **Completa** la conserva en la biblioteca para abrirla sin conexión. Los catálogos XML quedan fuera de «Descargar todo».

Guarda dentro del juego antes de salir con **Select + Start**. Se comparte el progreso si se mantienen el perfil, el mismo archivo y el núcleo. Los juegos sin función de guardado no adquieren guardado automático. Los perfiles adicionales y el modo temporal requieren un núcleo compatible de EmuCore 0.0.4 o posterior. Con otro emulador puedes usar el perfil principal y la descarga completa.

## Carátulas y resúmenes

En **Juegos → Carátulas** elige la página actual, la colección local, una consola o el catálogo. Puedes detener la búsqueda y continuar más tarde. Las miniaturas se reutilizan en los dos modos. El presupuesto de imágenes es de 48 MB en disco y 3 MB de caché en memoria, además de las vistas activas. Liberar las carátulas desactiva su descarga automática.

Las fichas consultan el título en Wikipedia y muestran una introducción en el idioma del equipo o en inglés cuando hay una coincidencia. El botón Fuente abre el artículo. El texto procede de los colaboradores de Wikipedia bajo [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) y puede estar abreviado. Las carátulas proceden de los servidores de miniaturas de Libretro y dependen de su disponibilidad. En Ajustes → Juegos se puede desactivar la búsqueda automática de carátulas. En ese caso usa **Bajar carátula** en la ficha. Abrir la ficha no descarga el juego.

## Comprobaciones de desarrollo

Los casos de prueba en `tests/ListChecks.java` se ejecutan con JDK 17 y aserciones activadas. Compilar junto con Games.java, ArchiveIndex.java y DocklyList.java usando android.jar en el classpath. No requieren un catálogo real.
