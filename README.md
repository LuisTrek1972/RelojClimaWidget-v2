# RelojClimaWidget — versión rehecha desde cero

Widget de reloj y clima para Android, con el mismo diseño de la captura:
fondo oscuro, borde rojo, hora amarilla grande, fecha y temperatura en cian,
línea divisoria vertical, y los números de la hora que crecen al hacer
el widget más alto, manteniendo siempre los márgenes.

## Qué se arregló respecto a la versión anterior

1. **URL del clima rota**
   Antes la URL se construía concatenando texto y llegaba como
   `...&longitude=...¤t=temperature_2m,weather_code`.
   Ese `¤` venía de `&curren` interpretado como entidad HTML, así que
   Open-Meteo no recibía el parámetro `current` y la temperatura se
   quedaba siempre en `--°`.
   Ahora la URL se construye con `Uri.Builder` en `WeatherWorker.kt`,
   con `current=temperature_2m,weather_code`. No necesita API key.

2. **Ubicación pedida desde el widget, que moría antes de responder**
   Antes `getCurrentLocation` se llamaba de forma asíncrona dentro del
   `AppWidgetProvider` (un `BroadcastReceiver`). Al terminar `onReceive`,
   Android podía matar el proceso antes de que llegara la respuesta.
   Ahora el widget solo encola un `Worker` de WorkManager
   (`WeatherWorker.kt`), que hace la ubicación y la petición de clima
   en segundo plano, con timeout de 10 s.

3. **Sin permiso de ubicación en segundo plano**
   La app solo pedía ubicación en primer plano. El widget necesita
   `ACCESS_BACKGROUND_LOCATION` para actualizarse sin abrir la app.
   Ahora `MainActivity.kt` lo pide aparte, después del permiso normal,
   con explicación, y tiene un botón para ir a Ajustes y elegir
   "Permitir todo el tiempo".

4. **Sin fallback cuando el GPS no responde**
   Si no había última ubicación, ponía directamente "GPS sin señal".
   Ahora el orden es: ubicación actual (10 s) → última ubicación
   del proveedor fusionado → última ubicación del sistema →
   últimas coordenadas guardadas por el propio widget.
   Si todo falla, se guarda la última temperatura buena y solo
   cambia el texto de ciudad a "Error clima" / "GPS sin señal".

5. **Errores en silencio**
   Antes el `catch` estaba vacío. Ahora los errores se registran
   con `Log.e / Log.w` y se pueden ver con `adb logcat`.

## Archivos

- `app/src/main/java/com/luistrek/relojclima/ClockWeatherWidget.kt`
  Widget, dibujo en bitmap con escalado por alto, alarma cada minuto.
- `app/src/main/java/com/luistrek/relojclima/WeatherWorker.kt`
  **Nuevo.** Ubicación + Open-Meteo + Geocoder, en segundo plano.
- `app/src/main/java/com/luistrek/relojclima/MainActivity.kt`
  Configuración: altura de la hora, margen, opacidad, colores,
  y permiso de ubicación en segundo plano.
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/layout/widget_clock_weather.xml`
- `app/src/main/res/xml/clock_weather_widget_info.xml`
- `app/src/main/res/values/themes.xml`
- `.github/workflows/build_apk.yml` — compila el APK Debug en GitHub Actions.

## Cómo usarlo

### Opción A: crear un repo nuevo en GitHub
1. Crea un repo nuevo, por ejemplo `RelojClimaWidget-v2`.
2. Sube el contenido de esta carpeta.
3. Haz un push a `main`: el workflow compila el APK.
4. En Actions > última ejecución > Artifacts, descarga
   `RelojClima-APK`, descomprime el ZIP y dentro está `app-debug.apk`.

### Opción B: abrirlo en Android Studio
1. Abre la carpeta como proyecto.
2. Deja que Gradle sincronice (Gradle 8.4, JDK 17, compileSdk 34).
3. Ejecuta en tu móvil o genera el APK Debug.

## Instalación en el móvil

1. Instala el APK (permite instalar apps desconocidas desde el
   navegador o desde Archivos, solo para esa instalación).
2. Si ya tenías una versión anterior, desinstálala primero para
   evitar el error "Aplicación no instalada" por cambio de firma.
3. Abre la app **Reloj y Clima** una vez:
   - concede ubicación precisa,
   - concede ubicación en segundo plano ("Permitir todo el tiempo").
4. Mantén pulsada la pantalla de inicio > Widgets > Reloj y Clima,
   y colócalo. Puedes estirarlo en alto: los números crecen con él.
5. Toca el widget para abrir la configuración y cambiar colores,
   altura de la hora, margen y opacidad.

## Notas

- El clima usa Open-Meteo, gratis y sin clave.
- La ciudad sale del Geocoder de Android; si no hay, muestra
  las coordenadas.
- El reloj se actualiza cada minuto con AlarmManager; el clima,
  cada vez que se refresca el widget y al abrir la app.
