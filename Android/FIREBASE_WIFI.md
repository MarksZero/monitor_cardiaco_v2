# Firebase local: levantar CardioMonitor y conectar los dos celulares

Esta es la guía para correr **Firebase en el notebook** y usar la app en el teléfono del **Usuario** y en el del **Monitor**. Está pensada para **CachyOS (terminal fish)** y para los problemas de conexión que aparecieron durante las pruebas.

**Ojo:** aquí se usan los *emuladores locales* de Firebase (Authentication, Firestore y Functions), no Firebase publicado en la nube. **El notebook debe permanecer encendido y con los emuladores funcionando.** No hace falta contratar Blaze ni abrir puertos del router.

## 1. Antes de arrancar

- Conecta **el notebook y ambos teléfonos a la misma red Wi-Fi**. Si usas un hotspot de un teléfono, conecta los otros equipos a ese hotspot. Evita redes de invitados o con aislamiento de clientes.
- Para descartar problemas, desactiva temporalmente los datos móviles en los teléfonos durante la prueba.
- Usa **Node.js 20** para las Functions (es la versión declarada en `functions/package.json`). Java debe estar disponible para Firestore.
- El Bluetooth HC-05 comunica el ESP8266 con el teléfono del Usuario; **no sustituye** el Wi-Fi que conecta los teléfonos con Firebase.

Abre una terminal y comprueba las herramientas:

```fish
node -v
npm -v
java -version
```

Si `node -v` muestra `v26` u otra versión distinta de 20, cambia a Node.js 20 con tu gestor de versiones antes de continuar. Así evitas la advertencia `EBADENGINE` que apareció al instalar las dependencias.

## 2. Actualizar el proyecto y entrar en la carpeta correcta

Después de reorganizar el repositorio, **los comandos de Firebase y Gradle se ejecutan dentro de `Android/`**, no desde `Arduino/` ni desde la raíz de GitHub:

```fish
cd ~/AndroidStudioProjects/monitor_cardiaco_v2
git pull --ff-only origin master
cd Android
pwd
```

La ruta mostrada debe terminar en `/monitor_cardiaco_v2/Android`.

Instala las dependencias de las Functions (la primera vez o después de actualizarlas):

```fish
npm --prefix functions install
```

## 3. Revisar la IP del notebook

Ejecuta:

```fish
ip -4 -br addr
```

Busca la IP de la interfaz Wi-Fi (antes aparecía como `wlan0`). Por ejemplo:

```text
wlan0  UP  192.168.115.44/24
```

En ese caso:
- **IP del notebook:** `192.168.115.44`
- **Red local:** `192.168.115.0/24`

Son **ejemplos**: reemplázalos por los valores que te muestre tu equipo. No uses `127.0.0.1` ni `10.0.2.2` en una APK instalada en un teléfono físico. `10.0.2.2` es para el emulador Android.

Si el notebook pasó, por ejemplo, de `192.168.81.44` a `192.168.115.44`, **hay que volver a compilar e instalar la APK**; no alcanza con reiniciar Firebase.

## 4. Antes de iniciar: comprobar que no haya otro Firebase abierto

Uno de los errores que tuvimos fue **`port taken` / `Could not start Emulator UI`** en los puertos `4000`, `8080` o `9099`. Ocurre si ya hay otro proceso ocupándolos.

```fish
sudo ss -ltnp | grep -E ':(4000|4400|5001|8080|9099)\b'
```

Si aparecen procesos, revisa si son los emuladores que dejaste abiertos. **No inicies una segunda instancia** encima de la primera; usa la que ya está funcionando o detén la anterior con **Ctrl+C** en su terminal. No mates procesos desconocidos.

## 5. Levantar Firebase

Todavía dentro de `Android/`, ejecuta el comando correspondiente.

**Primera vez, cuando no existe la carpeta `.firebase-demo-data`:**

```fish
npx --yes firebase-tools@15.37.0 emulators:start --config firebase.demo.json --project demo-cardiomonitor --only auth,firestore,functions --export-on-exit=.firebase-demo-data
```

**Las siguientes veces, para recuperar cuentas y datos anteriores:**

```fish
npx --yes firebase-tools@15.37.0 emulators:start --config firebase.demo.json --project demo-cardiomonitor --only auth,firestore,functions --import=.firebase-demo-data --export-on-exit=.firebase-demo-data
```

Déjalo abierto. Para detenerlo, usa **Ctrl+C** y permite que termine de exportar los datos.

Los servicios del archivo `firebase.demo.json` son:

| Servicio | Puerto | Quién lo usa |
| --- | --- | --- |
| Authentication | `9099` | Inicio de sesión de los teléfonos |
| Firestore | `8080` | Usuarios, vínculos y eventos |
| Functions | `5001` | Crear y canjear códigos de vinculación |
| Emulator UI | `4000` | Panel de pruebas **solo en el notebook** |

En el navegador del notebook abre **http://127.0.0.1:4000**. Comprueba que aparezcan Authentication, Firestore y Functions. Las funciones `crearCodigoVinculacion` y `redimirCodigoVinculacion` deberían cargarse.

**No cambies `--project demo-cardiomonitor` por otro nombre sin revisar el código Android:** la ruta de las Functions actualmente usa ese identificador.

## 6. Dar acceso desde la red local (UFW)

Los emuladores ya están configurados para escuchar en `0.0.0.0` en los puertos `9099`, `8080` y `5001`. El panel `4000` queda solo en `127.0.0.1`. No hay que cambiar el JSON para conectar teléfonos.

Comprueba el firewall:

```fish
sudo ufw status verbose
```

**Si UFW está activo**, autoriza las conexiones que llegan desde tu red Wi-Fi. Ejemplo para `wlan0` y `192.168.115.0/24`:

```fish
for puerto in 9099 8080 5001
    sudo ufw allow in on wlan0 from 192.168.115.0/24 to any port $puerto proto tcp
end
sudo ufw status numbered
```

Cambia `wlan0` y `192.168.115.0/24` por tu interfaz y subred **actuales**. No copies la subred del ejemplo si tu IP cambió.

Si UFW está inactivo, esas reglas no son necesarias; **no actives ni desactives el firewall solo para probar la app**. Si usas otro firewall, los mismos tres puertos TCP deben permitirse únicamente desde tu red privada. **No abras estos puertos a Internet ni los redirijas en el router.**

Comprueba que los emuladores escuchan:

```fish
sudo ss -ltnp | grep -E ':(5001|8080|9099)\b'
```

Para probar desde un teléfono, abre su navegador y visita, por ejemplo, `http://192.168.115.44:9099/` (con la IP real del notebook). Que responda `404` o un mensaje del emulador **no significa que el puerto esté cerrado**; un *timeout* o *no se puede acceder* sí indica un problema de conexión. Repite la comprobación con `:8080` y `:5001` si hace falta. Esta prueba solo revisa el acceso al puerto, no que una Function específica funcione.

Si un teléfono tiene dirección de otra red (por ejemplo `10.x.x.x`) y el notebook está en `192.168.115.x`, comprueba primero que ambos tengan una ruta de red entre sí. Con un hotspot normal, lo más sencillo es que los tres equipos se conecten a él.

## 7. Compilar la APK con la IP correcta

Abre **otra terminal**, sin cerrar la que ejecuta Firebase:

```fish
cd ~/AndroidStudioProjects/monitor_cardiaco_v2/Android
bash ./gradlew :app:assembleDebug -PfirebaseLocalHost=192.168.115.44
```

**Reemplaza `192.168.115.44` por la IP actual del notebook.** El proyecto utiliza el SDK Android 37 y un JDK 25 para Gradle, así que selecciona el JDK correspondiente en Android Studio si Gradle lo solicita.

El archivo generado queda en:

```text
Android/app/build/outputs/apk/debug/app-debug.apk
```

Para instalarlo con USB (con depuración USB activada):

```fish
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Si hay dos teléfonos conectados, instala la APK en cada uno indicando su identificador:

```fish
adb -s SERIAL_DEL_USUARIO install -r app/build/outputs/apk/debug/app-debug.apk
adb -s SERIAL_DEL_MONITOR install -r app/build/outputs/apk/debug/app-debug.apk
```

Verifica en la propia app: **Cuenta Firebase** debe mostrar `Firebase local 192.168.115.44` (o tu IP actual). Si muestra `10.0.2.2` o la IP anterior, estás usando una compilación equivocada: vuelve a compilar e instalar.

## 8. Permisos de los teléfonos

Al abrir CardioMonitor, concede los permisos cuando Android los solicite:

- **Red local:** necesario para contactar los emuladores desde el teléfono; especialmente relevante en versiones recientes de Android que solicitan este permiso.
- **Dispositivos cercanos / Bluetooth:** necesario en el teléfono **Usuario** para hablar con el HC-05.
- **Notificaciones:** recomendado para mostrar la conexión de monitoreo y los avisos.
- **Ubicación:** solo para las funciones de SOS con ubicación.

Si rechazaste un permiso, entra a **Ajustes del teléfono → Aplicaciones → CardioMonitor → Permisos** y revísalo. El nombre exacto de los menús cambia según el Android.

## 9. Conectar Usuario y Monitor

1. En ambos teléfonos, abre CardioMonitor, inicia sesión en su cuenta local correspondiente y entra en **Cuenta Firebase**.
2. En cada teléfono usa **Crear cuenta Firebase** o **Iniciar sesión en Firebase**. Utiliza **dos cuentas Firebase diferentes**, una para Usuario y otra para Monitor. La contraseña de Firebase debe tener al menos seis caracteres.
3. En el teléfono **Usuario**, entra a **Vincular con un monitor → Generar código** y cópialo.
4. En el teléfono **Monitor**, abre **Vincular un usuario → Pegar código → Vincular usuario**. El código dura **10 minutos**, se utiliza una sola vez y tiene **16 caracteres**.
5. En el teléfono del Usuario, conecta el ESP desde **Conectar / probar ESP** y verifica las pulsaciones. Las mediciones deberían aparecer después en el Monitor si Firebase está conectado.

**Importante:** conectar el HC-05 y ver BPM en el teléfono Usuario no demuestra por sí solo que Firebase funcione. Son dos enlaces distintos: **ESP → Usuario (Bluetooth)** y **Usuario → Firebase local → Monitor (Wi-Fi)**.

## 10. Errores que aparecieron y cómo revisarlos

| Lo que aparece | Qué revisar |
| --- | --- |
| `Port taken`, `Could not start Emulator UI` | Ya hay un proceso en `4000`, `8080` o `9099`. Usa `ss` y detén solo la instancia anterior. |
| `EBADENGINE` o Functions falla al cargar | Comprueba `node -v`: el proyecto declara Node.js 20. |
| `No se pudo conectar a Functions en IP:5001` | IP compilada en la APK, Wi-Fi, UFW, red local y emuladores activos. |
| `NOT_FOUND` o `HTTP 404` al crear/canjear código | Comprueba que **Functions realmente cargó**, que usaste `--project demo-cardiomonitor` y que la app apunta a la IP correcta. Si la Function responde pero el código no existe o venció, genera otro. |
| El código se genera, pero el Monitor no lo canjea | Dos cuentas Firebase diferentes, mismo notebook/emulador, código de 16 caracteres sin alterar y dentro de los 10 minutos. Revisa el error exacto de la app. |
| La app muestra `10.0.2.2` | La APK se compiló sin `-PfirebaseLocalHost=IP_DEL_NOTEBOOK`. |
| El notebook responde pero los teléfonos no | Comprueba aislamiento Wi-Fi, red distinta, firewall y que el teléfono realmente usa Wi-Fi. |
| Después de reiniciar se perdieron las cuentas | Hay que detener con **Ctrl+C**, exportar datos y arrancar después usando `--import=.firebase-demo-data`. |

Cuando algo falla, revisa **primero la IP, luego los puertos y finalmente los mensajes de la app**. No es necesario reinstalar Firebase por cada error.

## 11. Lo que conviene recordar

- Firebase local no seguirá funcionando si cierras el servidor o apagas el notebook.
- Si cambia la IP del notebook, abre los permisos para la nueva subred **si corresponde** y genera **una nueva APK**.
- Las mediciones y los SOS pueden quedar pendientes para reintento si falla Firebase; esto no garantiza entrega inmediata ni sustituye un sistema médico.
- Esta configuración es para pruebas en **una red privada de confianza**. Los emuladores no deben exponerse públicamente.
