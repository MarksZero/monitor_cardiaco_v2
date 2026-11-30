# CardioMonitor en dos teléfonos por Wi‑Fi

La variante `demo` usa Authentication, Firestore y Functions en el PC. La app puede instalarse junto a CardioMonitor con el nombre **CardioMonitor Demo**. Usa cuentas y datos ficticios. La demo funciona en una red privada sin Blaze, tarjeta ni despliegue de funciones.

## Iniciar el servidor

Conecta el PC y los teléfonos a la misma red Wi‑Fi privada. Usa Node.js 20 y Java 21. Desde la raíz del repositorio:

```powershell
npm --prefix functions install
npx --yes firebase-tools@15.37.0 emulators:start --config firebase.demo.json --project demo-cardiomonitor --only auth,firestore,functions --import=.firebase-demo-data --export-on-exit
```

La primera vez se descargan los emuladores. Si aún no existe `.firebase-demo-data`, se inicia sin datos. Deja abierta la terminal durante la demostración. Detén el servidor con **Ctrl+C** para guardar cuentas y eventos locales. El panel queda disponible en el PC en [127.0.0.1:4000](http://127.0.0.1:4000).

En Windows, si aparece el aviso del firewall, permite el acceso en **redes privadas**. Si los teléfonos siguen sin conectar, comprueba que puedan alcanzar la IP del PC en los puertos TCP 9099, 8080 y 5001. Evita redes de invitados o redes que aíslen los equipos. No abras puertos en el router.

## Instalar la APK

Obtén la dirección IPv4 del PC en el adaptador Wi‑Fi con `ipconfig` en Windows o `ip -4 -br addr` en Linux. Sustituye la IP de ejemplo por la de tu PC:

```powershell
.\gradlew.bat :app:assembleDemo "-PfirebaseDemoHost=192.168.1.25"
```

En Linux:

```bash
bash ./gradlew :app:assembleDemo -PfirebaseDemoHost=192.168.1.25
```

Instala Android SDK 37 con Android Studio. El proyecto usa JDK 25 para Gradle. Instala `app/build/outputs/apk/demo/app-demo.apk` en ambos teléfonos. Si cambia la IP del PC, vuelve a generar la APK. En Android 17, acepta el permiso de red local para la demo.

## Verificar el vínculo

1. Abre CardioMonitor Demo en cada teléfono. Si es una instalación nueva, crea el administrador local y luego crea el perfil **Usuario** en uno y **Monitor** en el otro.
2. Entra con el rol correspondiente. En **Cuenta Firebase**, crea dos cuentas de demostración con correos diferentes, una por teléfono.
3. Desde el Usuario, genera el código de vinculación. Cópialo y envíalo al Monitor. En el Monitor, pégalo y guarda el vínculo.
4. Comprueba que el Usuario aparece en la lista del Monitor. Con el sensor conectado al Usuario, genera una medición y comprueba que aparece en el historial.

El emulador cubre el intercambio entre teléfonos. La medición depende del sensor y del firmware. La versión actual de `master` consulta el ESP8266 por HTTP en la red local. Para demostrar BPM reales, el equipo debe responder en `/status` con las credenciales configuradas en la app.
