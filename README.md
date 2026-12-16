# Dockly Launcher

Launcher ligero para Android TV / Google TV con estilo tipo Apple TV: fichas 16:9, banda de cristal en la primera fila, orden por uso, app de inicio automática con vigilante, modo kiosco y una **biblioteca propia** que lee su catálogo de una hoja de Google Sheets.

## Funciones
- Lista las apps instaladas ordenadas por uso (sin duplicados); fijar, mover, ocultar y carátula propia (pulsación larga sobre una ficha).
- App por defecto al iniciar + vigilante que la reabre; modo kiosco (desbloqueo: Atrás ×10).
- Indicador de red y IP.
- **Biblioteca**: `Opciones > Abrir biblioteca`. La primera vez pide el ID de la hoja de Google Sheets (publicada/compartida para lectura). Agrupa por categoría.

## Formato del catálogo (fila 1 = encabezados, minúsculas, sin tildes)
`nombre | descripcion | paquete | version | enlace | foto | perfil | sha256`

- `version`: entero = `versionCode` del APK (se compara con el instalado: Instalar / Actualizar / Instalada).
- `enlace`: HTTPS directo al APK (los enlaces de Drive se convierten solos).
- `foto`: imagen de la ficha (opcional). `perfil`: categoría para agrupar. `sha256`: recomendado, se verifica antes de instalar.
- Quien pueda editar la hoja controla lo que se instala: restringe la edición.

## Compilar
Requisitos: JDK 17, Android SDK (platform 37.2), Gradle 9.9.4, AGP 9.5.3.

1. Copia `local.properties.example` a `local.properties` y ajusta `sdk.dir`.
2. (Opcional) copia `keystore.properties.example` a `keystore.properties` con tu keystore; sin él se firma con la clave de depuración.
3. Dos sabores:
   - `./gradlew assembleDirectaRelease` → `app/build/outputs/apk/directa/release/app-directa-release.apk`. Para distribuir fuera de Google Play: incluye autoactualización desde GitHub Releases y la opción «Mantener Dockly como inicio» (servicio de accesibilidad, opcional).
   - `./gradlew bundlePlayRelease` → `app/build/outputs/bundle/playRelease/app-play-release.aab`. Para Google Play: **sin** accesibilidad ni autoactualización, ni en el código ni en el manifest.
   - Versiones: solo se edita `appVersion` en `app/build.gradle` (hasta 4 cifras, p. ej. `1.2.1` o `1.2.1.1`); `versionCode` se calcula solo. El tag del release es `v` + esa versión.
   - Regla del proyecto: nada que use `su`, accesibilidad u otras APIs que Play no admita puede entrar en `main` ni en el sabor `play`; va solo en `src/directa`.

Paquete: `com.dockly.launcher`. minSdk 26, targetSdk 34.
