# AlertaVecinal

Aplicación Android para reportar, confirmar y seguir incidencias urbanas geolocalizadas. Los reportes se muestran en el mapa y en una lista accesible. La aplicación guarda reportes cercanos y pendientes en Room, y las preferencias de cada cuenta en DataStore.

## Configuración

1. Abre esta carpeta en Android Studio. El proyecto usa el Gradle Wrapper, JDK 17 o posterior compatible con Gradle 9.5 y el SDK Android 36.1. El mínimo para ejecutar la app es Android 8.
2. En un proyecto de Supabase dedicado, ejecuta la [migración inicial](supabase/migrations/20261208000000_incidents.sql) una vez con SQL Editor o con el flujo de migraciones de la CLI. La migración crea las tablas, el índice PostGIS, la función de proximidad, las políticas RLS, el bucket privado y la publicación Realtime.
3. Habilita el proveedor de correo en Supabase Auth. Si la confirmación de correo está activa, confirma cada cuenta de prueba antes de iniciar sesión.
4. En el archivo local `local.properties`, junto a `sdk.dir`, define las propiedades que aparecen a continuación. También se pueden pasar como variables de entorno. Usa únicamente la clave publicable del proyecto.
5. El mapa base usa el estilo Liberty de OpenFreeMap por defecto. Puedes definir MAP_STYLE_URL para usar otro proveedor que permita descargas sin conexión. Las descargas se inician manualmente para una zona visible reducida y tienen límites de solicitudes, tamaño y concurrencia. [Política de OpenFreeMap](https://openfreemap.org/tos/).

```properties
SUPABASE_URL=https://TU_PROYECTO.supabase.co
SUPABASE_KEY=sb_publishable_...
MAP_STYLE_URL=https://tiles.openfreemap.org/styles/liberty
```

La clave publicable es visible en el APK y está sujeta a las políticas RLS. Conserva las claves secretas y las contraseñas de las cuentas fuera de archivos de configuración, commits, capturas y APK. Los tokens de sesión se cifran con Android Keystore y quedan fuera de las copias de seguridad del sistema.

## Compilar y ejecutar

En Windows, desde CMD:

```bat
gradlew.bat :app:assembleDebug :app:testDebugUnitTest
adb devices
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n mx.alertavecinal/.MainActivity
```

Los resultados por prueba quedan en `app/build/test-results/testDebugUnitTest/`. Consulta la [bitácora](docs/bitacora.md) para los resultados observados y los pasos pendientes.

## Arquitectura

```mermaid
flowchart LR
    UI["Compose · mapa, detalle, reporte, ajustes"] --> VM["ViewModel · StateFlow / eventos"]
    VM --> D["Domain · modelos, contratos, casos de uso"]
    DI["Hilt · di"] --> VM
    DI --> R["Data · repositorios, mappers y sensores"]
    R -. implementa .-> D
    R --> Room["Room · caché y cola"]
    R --> DS["DataStore · preferencias"]
    R --> GPS["LocationManager"]
    R --> Cloud["Supabase · Auth / PostGIS / Storage / Realtime"]
    W["WorkManager · reintentos con red"] --> R
    UI --> Map["MapLibre · estilo, marcadores y zonas descargadas"]
```

La UI observa Room a través de los casos de uso. Los avisos de Realtime vuelven a ejecutar la consulta por proximidad y reemplazan la caché de la cuenta dentro de una transacción, conservando las filas pendientes. Cada reporte nuevo tiene un UUID estable para reintentar la subida de la foto y la inserción sin duplicados. La función SQL de confirmación registra un voto por cuenta y reporte, e incrementa el contador en la misma transacción. El autor puede cambiar el estado a Pendiente, En revisión o Resuelto. Cualquier cliente puede leer los datos del reporte mediante la API, y la lectura de fotos exige una sesión autenticada.

## Demostración de la rúbrica

| Criterio | Cómo demostrarlo |
| --- | --- |
| Clean Architecture (25 %) | Revisar `domain`, los contratos y los mappers. Ejecutar las pruebas de validación y proximidad. |
| Persistencia híbrida (25 %) | En el dispositivo A, iniciar sesión y guardar una incidencia con una foto. En B, iniciar sesión con otra cuenta, situar ambos dentro del radio y observar el reporte sin pulsar Actualizar. Verificar la fila y el objeto en Supabase. |
| Presentación, mapas y sensores (20 %) | Aceptar permisos de ubicación y cámara, confirmar coordenadas, abrir un marcador y filtrar categorías en Ajustes. Probar también la galería. |
| Inyección (15 %) | Revisar los módulos Hilt y los contratos inyectados en ViewModel y WorkManager. |
| Seguridad y pruebas (15 %) | Confirmar dos veces con la misma cuenta y verificar un solo voto. Intentar cambiar estado desde otra cuenta y verificar rechazo. Ejecutar las cinco pruebas unitarias. |

Para verificar el modo avión, descarga primero una zona del mapa y confirma que la app tiene reportes en caché. Cambia el radio, tema y categorías. Activa modo avión, vuelve a abrir la app y verifica los marcadores, la zona descargada y las preferencias. Para probar la cola, crea un reporte offline con una ubicación GPS obtenida en el dispositivo y verifica su estado pendiente. Restablece la red y confirma que aparece una sola copia en Supabase y en el dispositivo B.

Las fotos remotas necesitan conexión. La captura ya comprimida de un reporte pendiente permanece local hasta que se publica. La prueba integral requiere dos sesiones, un proyecto Supabase configurado y un proveedor de mapa con descarga habilitada.
