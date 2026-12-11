# Bitácora de AlertaVecinal

## 8 de diciembre de 2026

1. Recuperé el PDF adjunto del chat anterior y extraje el texto de sus tres páginas. La rúbrica suma 100 % en cinco dimensiones, 25 % arquitectura, 25 % persistencia, 20 % presentación y sensores, 15 % inyección y 15 % seguridad y pruebas.
2. Comprobé el acceso a la carpeta de trabajo, CMD, Git, Android Studio instalado, el SDK Android en `C:\Android\Sdk` y la instalación local de Gradle 9.5. El inventario de ventanas mostró Android Studio y dos ventanas de Brave, una de GitHub y otra de Supabase.
3. El primer intento de ADB falló al iniciar el servicio. La segunda ejecución logró listar un dispositivo con estado `device`. Omití su número de serie.
4. Inicialicé Git en la carpeta de AlertaVecinal. El commit `9c7c54f` incorpora la configuración Android y los contratos de dominio. El commit `9b64599` añade Room, DataStore, la sesión cifrada y la integración con Supabase.
5. Gradle ejecutó `:app:dependencies --configuration debugRuntimeClasspath` con `BUILD SUCCESSFUL`. El reporte resolvió, entre otras dependencias, Compose, OkHttp y MapLibre.
6. Añadí la UI Compose, cámara, galería, GPS, marcadores, descarga de zona, reintentos y cinco pruebas unitarias. El commit 93d0d47 incorpora estos cambios.

7. La primera compilación generó el APK. Cuatro pruebas pasaron y la del ViewModel falló durante el cierre del entorno de corrutinas, porque quedaban cancelaciones encoladas al restaurar Dispatchers.Main. El commit b5cd915 drena el planificador de pruebas antes de restaurar el dispatcher.
8. El inventario de Brave identificó GitHub y Supabase, pero la inspección de sus ventanas agotó los tiempos de espera. Tras abrir el proyecto nuevo en Brave, pude identificar AlertaVecinal en Supabase.

9. La compilación local de diagnóstico ejecutó `:app:assembleDebug :app:testDebugUnitTest` con `BUILD SUCCESSFUL`. Pasaron 4 pruebas de dominio y 1 del ViewModel, con 0 fallos, errores u omisiones.
10. ADB devolvió `Success` al instalar el APK de diagnóstico. El arranque en frío devolvió `Status: ok` y mostró la actividad `mx.alertavecinal/.MainActivity`. La [captura del teléfono físico](evidencia/inicio-dispositivo.png) muestra el formulario de acceso. La captura acredita instalación y arranque.
11. Creé el [repositorio privado Daniefrix1/AlertaVecinal](https://github.com/Daniefrix1/AlertaVecinal) bajo la cuenta autenticada.

12. Publiqué main en GitHub y cotejé el SHA local y remoto de la primera publicación, 87d207ad66573e78744fa65756997f0b400c65f6.
13. Ejecuté la migración en SQL Editor del proyecto AlertaVecinal. Supabase devolvió `Success. No rows returned`. Configuré la URL y la clave publicable en local.properties, ignorado por Git.
14. Verifiqué la API del proyecto con la clave publicable. La consulta por proximidad respondió HTTP 200 y el intento de inserción anónima respondió HTTP 401. Estas comprobaciones cubren la consulta geográfica y el rechazo de escritura anónima.
15. Seleccioné OpenFreeMap Liberty como mapa base. La descarga de una zona pequeña se inicia manualmente y usa un identificador de aplicación, concurrencia máxima de cuatro solicitudes y límites conservadores de bytes y recursos.

16. Recompilé el APK con la configuración de Supabase y el mapa base. Gradle devolvió BUILD SUCCESSFUL con las cinco pruebas aprobadas. Reinstalé el APK en el teléfono físico y ADB confirmó un arranque en frío con Status: ok. Actualicé la captura con esta ejecución.

17. Inicié el emulador Pixel 9, instalé el mismo APK y ADB devolvió `Success` en la instalación y `Status: ok` al iniciar la actividad.

18. Creé dos cuentas de demostración confirmadas desde Authentication, sin enviar correo. La API autenticó las dos cuentas.
19. Subí un JPEG sintético con la cuenta autora y publiqué una incidencia de prueba marcada como demostración en las coordenadas de un sitio público. La segunda cuenta recibió el evento INSERT de Realtime. Probé la inserción repetida y encontré una sola copia en la consulta de proximidad. La segunda cuenta descargó la foto con HTTP 200, su primer voto devolvió true y el segundo false. Una cuenta ajena no pudo cambiar el estado. La cuenta autora lo cambió a En revisión.

20. Al intentar abrir la sesión en el emulador, el sistema mostró inicialmente un aviso de Android System UI. Tras descartarlo se pudo utilizar el formulario, pero la app mostró un error de conexión o configuración al autenticar. La verificación de la configuración del APK coincidió con el proyecto, y el emulador resolvió y alcanzó el host de Supabase. La comprobación adicional del reloj y del registro de certificados quedó sin autorización. En el teléfono, la interfaz de AlertaVecinal dejó de estar disponible para automatización después de la prueba de arranque.

## Primera comprobación mediante la API

En esta etapa usé clientes de API independientes para comprobar Auth, Storage y Realtime. También verifiqué el arranque en ambos dispositivos y las pruebas unitarias. La demostración posterior desde las pantallas Android se describe en el cierre.

## Referencias técnicas

- [Protocolo de Supabase Realtime](https://supabase.com/docs/guides/realtime/protocol)
- [API de regiones offline de MapLibre](https://maplibre.org/maplibre-native/android/api/-map-libre%20-native%20-android/org.maplibre.android.offline/index.html)

## Comprobación posterior en el teléfono físico

Inicié sesión y vi el reporte de prueba en el mapa del teléfono. En ese momento registré el resultado por escrito. CMD detectó el teléfono y el emulador, aunque la primera conexión desde la sesión de trabajo no estuvo disponible. Más adelante repetí la prueba en los dos dispositivos y tomé las capturas.

## Cierre de la demostración en dispositivos

1. Confirmé la cuenta de prueba en Supabase e inicié sesión en el Pixel 9. Antes de publicar, el mapa del emulador mostraba un reporte.
2. Completé el formulario en el teléfono, tomé una foto de un libro y publiqué el reporte Demostracion Foto y Realtime.
3. La primera comprobación positiva en el Pixel 9 fue 6,5 segundos después de pulsar Guardar reporte. El mapa pasó de uno a dos reportes sin pulsar Actualizar. En el detalle se vio la misma fotografía.
4. Activé el modo avión, apagué el Wi-Fi y reabrí la app. El reporte y los ajustes seguían visibles. Restablecí la conexión al terminar.
5. Incorporé las capturas como figuras 21 a 35 del documento Word de entrega.
