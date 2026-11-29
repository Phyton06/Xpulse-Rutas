# Publicar una beta

El repositorio genera pruebas en GitHub Actions para cada pull request hacia `main` y cada actualización de `main`. Una publicación beta requiere un tag que coincida con `versionName` y una clave de firma de release configurada por el propietario.

## Antes del primer tag

1. Genera una clave Android de release fuera del repositorio y guarda una copia segura. No reutilices ni publiques la clave de depuración.
2. En la configuración del repositorio, crea estos **GitHub Actions secrets**:
   - `ANDROID_KEYSTORE_BASE64`: contenido de la keystore codificado en Base64.
   - `ANDROID_KEY_ALIAS`: alias de la clave.
   - `ANDROID_KEYSTORE_PASSWORD`: contraseña de la keystore.
   - `ANDROID_KEY_PASSWORD`: contraseña de la clave.
3. Conserva esa misma clave para cada actualización. Android solo permite actualizar una instalación si el paquete y el certificado de firma son compatibles.
4. Antes de distribuir la primera APK, verifica en un teléfono de prueba cómo migrar instalaciones debug existentes: una clave distinta puede requerir desinstalar y perder datos locales.

## Crear una beta

1. Cambia `versionName` en `app/build.gradle.kts` y aumenta `versionCode` respecto a todas las versiones distribuidas anteriormente.
2. Ejecuta localmente:

   ```bash
   ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
   ```

3. Crea un tag con el mismo nombre de versión, prefijado con `v`, por ejemplo `v0.1.0-beta.1`.
4. Publica el tag cuando la rama esté lista. `.github/workflows/beta-release.yml` comprueba el tag y los secretos, compila el APK de release, lo firma, verifica la firma, genera SHA-256 y crea una GitHub prerelease con la APK y su checksum.

El flujo falla antes de publicar si falta algún secreto o el tag no coincide con `versionName`. No crees tags de release hasta haber probado la clave y el proceso de actualización en un dispositivo. El instalador de Android conserva la decisión final de instalar y puede requerir que la persona habilite instalaciones desde esa fuente.

El actualizador integrado consulta las releases beta cada cierto tiempo con una conexión validada (también puede usar datos móviles). Verifica el nombre de los assets, el SHA-256, el paquete, `versionName`, `versionCode`, `minSdk` y la continuidad exacta del certificado antes de ofrecer la instalación. La APK se guarda en el espacio privado de la app y la instalación solo se inicia tras tocar la notificación; hace falta permitir notificaciones y, cuando Android lo pida, instalaciones desde XPulse Rutas. Si las notificaciones están bloqueadas, la descarga verificada queda pendiente y puede volver a mostrarse cuando se habiliten.

## Seguridad y mantenimiento

- La clave de firma nunca se guarda en Git, en los artefactos de CI ni en logs.
- El workflow de publicación solo se ejecuta para tags `v*-beta.*`; el workflow de pull requests no recibe secretos de firma.
- Revisa cada ejecución en **Actions** y confirma el checksum/certificado antes de compartir el enlace de una beta.
- Consulta el estado y descarga la APK desde [GitHub Releases](https://github.com/Phyton06/Xpulse-Rutas/releases).
