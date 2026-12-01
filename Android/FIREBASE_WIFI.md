# CardioMonitor en dos teléfonos por Wi‑Fi

CardioMonitor usa Authentication, Firestore y Functions en el PC. Usa cuentas y datos ficticios en una red privada. Los emuladores funcionan sin Blaze ni facturación.

## Iniciar el servidor

Conecta el PC y los teléfonos a la misma red Wi‑Fi privada. Usa Node.js 20 y Java 21. Desde la carpeta `Android/` (raíz del proyecto Android Studio):

```powershell
npm --prefix functions install
npx --yes firebase-tools@15.37.0 emulators:start --config firebase.demo.json --project demo-cardiomonitor --only auth,firestore,functions --import=.firebase-demo-data --export-on-exit
```

La primera vez se descargan los emuladores. Si aún no existe `.firebase-demo-data`, se inicia sin datos. Deja abierta la terminal durante la demostración. Detén el servidor con **Ctrl+C** para guardar cuentas y eventos locales. El panel queda disponible en el PC en [127.0.0.1:4000](http://127.0.0.1:4000).

En Windows, si aparece el aviso del firewall, permite el acceso en **redes privadas**. Si los teléfonos siguen sin conectar, comprueba que puedan alcanzar la IP del PC en los puertos TCP 9099, 8080 y 5001. Evita redes de invitados o redes que aíslen los equipos. No abras puertos en el router.

## Instalar la APK

Obtén la dirección IPv4 del PC en el adaptador Wi‑Fi con `ipconfig` en Windows o `ip -4 -br addr` en Linux. Sustituye la IP de ejemplo por la de tu PC:

```powershell
.\gradlew.bat :app:assembleDebug "-PfirebaseLocalHost=192.168.1.25"
```

En Linux:

```bash
bash ./gradlew :app:assembleDebug -PfirebaseLocalHost=192.168.1.25
```

Instala Android SDK 37 con Android Studio. El proyecto usa JDK 25 para Gradle. Instala `app/build/outputs/apk/debug/app-debug.apk` en ambos teléfonos. Si cambia la IP del PC, vuelve a generar la APK. En Android 17, acepta el permiso de red local para Firebase local.

## Tolerancia a desconexiones (sin cambio automatico de enlace)

- **SOS**: al pulsar `Enviar SOS`, se guarda primero una copia cifrada local, con identificador unico. Si Firebase no confirma la recepcion, permanece pendiente para reintentarse; el mensaje no afirma que llego al Monitor antes de recibir confirmacion.
- **Mediciones**: las lecturas recibidas se guardan en el historial local y se ponen en una cola cifrada para Firebase. La cola admite hasta 500 eventos, dando prioridad a los SOS y descartando mediciones antiguas si necesita liberar espacio. No puede reconstruir muestras que no llegaron desde el sensor.
- **Sincronizacion**: WorkManager reintenta al recuperar conexion, de forma inmediata cuando es posible y mediante trabajos periodicos (Android decide la hora exacta). Cada evento utiliza el mismo ID en todos los intentos y el cliente comprueba el documento en el servidor antes de escribirlo de nuevo.
- **Sesion**: los pendientes quedan asociados a una cuenta local y a su UID de Firebase. Los creados sin UID solo se vinculan despues de iniciar sesion explicitamente en Firebase con esa cuenta local. Sin cuenta Firebase o clave de vinculacion no se pueden entregar al monitor.
- **Segundo plano**: al tocar **Conectar / probar ESP** desde la pantalla, la aplicacion inicia un servicio Android visible con notificacion permanente. Al salir de la pantalla, el servicio conserva la consulta del equipo; al volver, la pantalla retoma las consultas. Si el ESP deja de responder, se publica un aviso de desconexion (necesita permiso de notificaciones en Android 13+). Para detener el servicio, usa **Desconectar ESP** o cierra sesion.
- **Medio seleccionado**: el equipo usa Wi-Fi o HC-05 segun la direccion configurada. NO se cambia automaticamente al otro enlace.
- **Limites**: Android puede restringir o detener servicios por bateria, el usuario puede forzar el cierre, y Firebase local solo es accesible cuando el PC con sus emuladores esta operativo. El monitor necesita conectividad para recibir el SOS. No hay SMS, llamada telefonica de emergencia automatica ni entrega garantizada en tiempo real.

Las notificaciones de perdida de señal requieren permitir notificaciones; si se deniegan, el monitoreo puede continuar con una notificacion de servicio limitada, pero no hay aviso destacado. WorkManager no garantiza entrega inmediata y no sustituye un sistema medico certificado.

## Verificar el vínculo

1. Abre CardioMonitor en cada teléfono. Si es una instalación nueva, crea el administrador local y luego crea el perfil **Usuario** en uno y **Monitor** en el otro.
2. Entra con el rol correspondiente. En **Cuenta Firebase**, usa dos cuentas Firebase diferentes, una por teléfono. Puedes reutilizar las que ya existen en el mismo emulador.
3. Desde el Usuario, genera el código de vinculación. Cópialo y envíalo al Monitor. En el Monitor, pégalo y guarda el vínculo.
4. Comprueba que el Usuario aparece en la lista del Monitor. Con el sensor conectado al Usuario, genera una medición y comprueba que aparece en el historial.

Para conectar el sensor y el ESP8266 con el teléfono, sigue la [guía del HC-05](../Arduino/CONEXION_HC05.md).
