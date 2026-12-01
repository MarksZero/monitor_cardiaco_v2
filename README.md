# CardioMonitor

Repositorio separado por plataforma:

```text
Android/
  app/                    # Aplicación Android en Kotlin
  functions/              # Firebase Functions
  firebase/               # Información de Firebase
  firebase.demo.json      # Configuración de los emuladores
  firestore.rules
  gradle/
  gradlew
  settings.gradle.kts
  FIREBASE_WIFI.md        # Cómo iniciar Firebase y conectar los teléfonos
Arduino/
  CardioMonitor_HC05/
    CardioMonitor_HC05.ino # Sketch ESP8266 + XD-58D + HC-05
```

## Abrir la aplicación

En Android Studio, abre la carpeta **`Android/`**, no la raíz del repositorio.

Para levantar Firebase y conectar los teléfonos, sigue las [instrucciones de Firebase local](Android/FIREBASE_WIFI.md). Todos los comandos de Gradle y Firebase se ejecutan desde `Android/`.

## Abrir el firmware

En Arduino IDE, abre directamente **`Arduino/CardioMonitor_HC05/CardioMonitor_HC05.ino`** y selecciona la placa **NodeMCU 1.0 (ESP-12E Module)**. El firmware requiere ArduinoJson 7.

**Seguridad:** no publiques claves Wi-Fi ni tokens de autenticación del ESP8266 en el código o en commits. Si alguna credencial ya se publicó, reemplázala.
