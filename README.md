<p align="center">
  <img src="app/src/main/assets/branding/kit/horizontal-color.svg" alt="XPulse Rutas" width="420">
</p>

<h1 align="center">XPulse Rutas</h1>

<p align="center">
  Navegación de rutas para XPulse, con GPS del teléfono y conexión al tablero por Bluetooth.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/versi%C3%B3n-0.1.0--beta.1-cb2027" alt="Versión 0.1.0-beta.1">
  <img src="https://img.shields.io/badge/Android-31%2B-3DDC84?logo=android&logoColor=white" alt="Android 31 o posterior">
  <img src="https://img.shields.io/badge/licencia-propietaria-333333" alt="Software propietario">
  <a href="https://github.com/Phyton06/Xpulse-Rutas/actions/workflows/android-ci.yml"><img src="https://github.com/Phyton06/Xpulse-Rutas/actions/workflows/android-ci.yml/badge.svg?branch=main" alt="Estado de Android CI"></a>
</p>

XPulse Rutas ayuda a planear una salida, seguir el recorrido y conservar una bitácora. La app está en **beta**: algunas funciones dependen de la cobertura, la versión de Android y el tablero conectado.

## Lo que puedes hacer

- **Planear rutas:** buscar por dirección o coordenadas y consultar el trazado y las maniobras.
- **Seguir el recorrido:** usar el GPS del teléfono, escuchar indicaciones con la voz local de Android y enviar avisos al tablero por Bluetooth.
- **Guardar rutas y favoritos:** volver a consultar la geometría y las indicaciones sin conexión.
- **Revisar el historial:** conservar recorridos y datos GPS aproximados en el teléfono.
- **Buscar puntos de interés:** localizar gasolineras, farmacias, restaurantes y cajeros en Nayarit.
- **Sincronizar la biblioteca:** respaldar las rutas de la cuenta cuando haya sesión e Internet; las rutas y los recorridos confirmados se conservan primero en el dispositivo.

## Descargar e instalar

La distribución beta se prepara en [GitHub Releases](https://github.com/Phyton06/Xpulse-Rutas/releases). Cuando haya una versión disponible, descarga su APK adjunta y confirma la instalación en Android. El sistema puede pedir permiso para instalar aplicaciones desde esa fuente. El proceso para preparar nuevas betas está en [Publicar una beta](docs/release.md).

> La app no se distribuye por Google Play. Android muestra su propio diálogo de confirmación para instalar una APK externa; XPulse Rutas no instala actualizaciones en silencio.

### Actualizaciones

El actualizador consulta las releases beta públicas en segundo plano y descarga una APK nueva solo si corresponde al paquete, supera la versión instalada, es compatible con Android y conserva el certificado de firma. También comprueba el SHA-256 publicado junto a la APK. La comprobación se agenda al abrir la app y se repite periódicamente cuando Android lo permite; usa cualquier conexión a Internet validada, incluidos datos móviles. La descarga queda en el almacenamiento privado de la app.

Cuando termina, XPulse Rutas muestra una notificación para revisar la actualización. Si las notificaciones están desactivadas, el archivo puede quedar pendiente hasta que vuelvan a habilitarse. Al continuar, Android abre su instalador y conserva la confirmación final: XPulse Rutas **no instala actualizaciones en silencio**. Para ofrecer una beta firmada hace falta que el propietario configure una clave estable; todavía no se ha publicado una APK firmada.

## Requisitos y límites

- Android 12 o posterior (API 31+).
- Internet para buscar rutas nuevas, iniciar sesión y sincronizar la biblioteca.
- El recorrido guiado permanece en primer plano. La narración sin Internet requiere una voz en español instalada en Android.
- Las rutas guardadas conservan su geometría y maniobras, pero la app **no descarga mapas de calles para uso sin conexión**.
- El tablero requiere Bluetooth y compatibilidad con XPulse Companion.
- Los puntos de interés incluidos son datos de Nayarit; su fecha de extracción no está documentada en el archivo fuente.

La app usa el geocodificador de Android para resolver direcciones, OSRM/FOSSGIS para calcular rutas y teselas de OpenStreetMap para mostrar el mapa en línea. La disponibilidad y cobertura de esos servicios puede variar.

## Compilar y probar

Necesitas JDK 17 y Android SDK 36. Desde la raíz del proyecto:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

El APK de depuración queda en `app/build/outputs/apk/debug/app-debug.apk`. Los flujos que dependen de una motocicleta, GPS real, Bluetooth, voz del sistema, reinicio del dispositivo o Supabase deben comprobarse también en un dispositivo; las pruebas JVM no sustituyen esas verificaciones.

## Datos y componentes de terceros

- Los registros del archivo `denue_nayarit.tsv` proceden del **Directorio Estadístico Nacional de Unidades Económicas (DENUE), INEGI**, recortados para búsquedas locales en Nayarit. Fuente: INEGI, DENUE. La fecha de extracción no viene indicada en el archivo. La selección y presentación de XPulse Rutas no es un producto oficial ni implica aval del INEGI. Consulta los [Términos de Libre Uso de la Información del INEGI](https://www.inegi.org.mx/inegi/terminos.html).
- El mapa usa [Leaflet](https://leafletjs.com/); su aviso BSD se conserva en [`app/src/main/assets/leaflet-LICENSE.txt`](app/src/main/assets/leaflet-LICENSE.txt). Los datos de calles y las teselas visibles corresponden a OpenStreetMap; consulta la atribución mostrada en el mapa y los [términos de uso de sus teselas](https://operations.osmfoundation.org/policies/tiles/).
- Los nombres, marcas y servicios externos pertenecen a sus respectivos titulares. Más avisos están en [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Licencia

XPulse Rutas es **software propietario**. El repositorio es público para consulta y seguimiento del proyecto, pero esa visibilidad no concede permiso para copiar, modificar o redistribuir el código ni las APK. Consulta [`LICENSE`](LICENSE). Los componentes y datos de terceros conservan sus propios avisos y condiciones.

---

Proyecto independiente en beta. Los comentarios y reportes de fallos son bienvenidos en [Issues](https://github.com/Phyton06/Xpulse-Rutas/issues).
