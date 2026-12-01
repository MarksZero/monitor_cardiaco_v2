# CardioMonitor

Código organizado por plataforma. **Abre `Android/` como proyecto en Android Studio**; la carpeta `Arduino/` contiene el firmware de la NodeMCU ESP8266.

## Estructura

```text
Android/
  app/                      # Aplicación Android (Kotlin)
  functions/                # Funciones del emulador Firebase
  firebase/                 # Documentación Firebase
  firebase.demo.json
  firebase.json
  firestore.rules
  gradle/                   # Gradle Wrapper y catálogo de dependencias
  gradlew
  gradlew.bat
  settings.gradle.kts
  FIREBASE_WIFI.md
Arduino/
  CardioMonitor_HC05/
    CardioMonitor_HC05.ino   # Firmware XD-58D, ESP8266 y HC-05
  CONEXION_HC05.md
```

## Aplicación Android y Firebase local

Desde la raíz de este repositorio:

```bash
cd Android
npm --prefix functions install
npx --yes firebase-tools@15.37.0 emulators:start --config firebase.demo.json --project demo-cardiomonitor --only auth,firestore,functions --import=.firebase-demo-data --export-on-exit
```

En otra terminal, dentro de `Android/`, compila para teléfonos físicos indicando la **IP actual del notebook** (no la IP del teléfono):

```bash
bash ./gradlew :app:assembleDebug -PfirebaseLocalHost=192.168.115.44
```

El APK resultante estará en `Android/app/build/outputs/apk/debug/app-debug.apk` (ruta desde la raíz del repositorio). Consulta [la guía de Firebase local](Android/FIREBASE_WIFI.md).

## Arduino (NodeMCU ESP8266)

Abre `Arduino/CardioMonitor_HC05/CardioMonitor_HC05.ino` con Arduino IDE y utiliza **NodeMCU 1.0 (ESP-12E Module)**. Consulta [cableado y emparejamiento HC-05](Arduino/CONEXION_HC05.md).

No copies el contenido de `Arduino/` al proyecto Android Studio, ni muevas los archivos de Gradle fuera de `Android/`.

**Seguridad:** el firmware no debe publicarse con tokens reales de acceso al ESP8266. Rota los tokens expuestos anteriormente y evita incluirlos en futuros commits.
