# Conexión del HC-05 con CardioMonitor

El teléfono del **Usuario** consulta el ESP8266 por Bluetooth Classic (SPP). El PC y los dos teléfonos usan el mismo Wi-Fi para intercambiar mediciones y alertas mediante Firebase local. El **Monitor** consulta Firebase desde su teléfono.

| Componente | Pin | Conectar a NodeMCU ESP8266 |
|---|---|---|
| HC-05 | TXD | D5 (GPIO14, recepción) |
| HC-05 | RXD | D6 (GPIO12, transmisión a 3,3 V) |
| HC-05 | GND | GND |
| HC-05 | VCC | Alimentación según la placa del módulo. Usa 5 V únicamente si la placa adaptadora lo admite. |
| XD-58D | Señal | A0, dentro del rango admitido por la placa |
| XD-58D | VCC | 3V3 |
| XD-58D | GND | GND |

Comparte GND entre los tres componentes. Durante el uso normal deja KEY/EN y STATE sin conectar. El firmware usa el HC-05 en modo de datos a 9600 baudios.

## Bluetooth HC-05: conexión sencilla

El único sketch es `firmware/CardioMonitor_HC05/CardioMonitor_HC05.ino`. Conserva Wi-Fi y Bluetooth en paralelo. **La NodeMCU no trae Bluetooth interno:** Android se empareja con el HC-05 físico, no con el ESP8266.

### Opción 1: uso normal sin cambiar el PIN (recomendada)

1. Conecta el HC-05 como indica la tabla, **sin activar KEY/EN**.
2. Deja `MODO_AT = false`, instala **ArduinoJson 7**, selecciona **NodeMCU 1.0 (ESP-12E Module)** y carga el sketch.
3. Desde Ajustes de Android, busca `HC-05` (o el nombre que ya tenga), empareja e introduce el PIN real del módulo si lo pide. Los valores habituales de fábrica son `1234` o `0000`; **no se cambian al cargar el firmware**.
4. En CardioMonitor, con una cuenta administrador, entra a **Configurar acceso al ESP**, pulsa **Elegir HC-05 emparejado** y guarda el usuario `esp_usuario` junto con su token de 64 caracteres, configurado también en `CUENTAS` en el sketch. Regresa a la cuenta Usuario y toca **Conectar / probar ESP**.

**Si el HC-05 ni siquiera aparece en el escaneo de Android**, no es un problema que arregle el sketch: verifica alimentación, modo normal y si puedes detectarlo en otro teléfono. Para emparejarse no necesita Arduino ni código AT.

### Prueba independiente desde una terminal Bluetooth

Puedes comprobar el enlace antes de configurar la app:

1. Empareja el módulo en Android, abre una aplicación de terminal **Bluetooth Classic SPP** y conéctate al HC-05.
2. Envía este mensaje JSON seguido de **Nueva línea (LF)**:

```json
{"path":"/ping"}
```

3. Si está bien comunicado, responde una línea JSON con `code: 200` y `body.ok: true`. Si no responde, comprueba velocidad UART de datos `9600`, cableado y emparejamiento.
4. Para ver el diagnóstico por USB, abre el Monitor Serie de Arduino IDE a `115200`, selecciona **Nueva línea** y escribe `BT INFO`. El ESP informa los pines, la velocidad y las solicitudes SPP válidas recibidas. El firmware **no puede leer la MAC ni el PIN actual del HC-05 en modo datos**.

### Opción 2: cambiar automáticamente nombre y PIN (solo si es necesario)

En el encabezado del sketch aparecen:

```cpp
constexpr bool MODO_AT = false;
constexpr char BT_NOMBRE[] = "CardioMonitor";
constexpr char BT_PIN[] = "6382";
constexpr unsigned long VELOCIDAD_DATOS = 9600;
```

Cambiar las constantes **no reprograma el HC-05** por sí solo: es necesario ingresar físicamente al modo AT. El HC-05 tiene firmware propio.

1. Cambia `MODO_AT = true` y carga el **mismo sketch**.
2. Con el HC-05 **apagado**, activa KEY/EN según su modelo o mantén presionado el botón al alimentarlo; verifica el parpadeo lento habitual de modo AT completo.
3. Abre el Monitor Serie a `115200` con **Ambos NL y CR**. Al reiniciar el ESP, buscará el HC-05 a `38400` y `9600`, y si responde a `AT`, intentará fijar `ROLE=0` (esclavo), el nombre, el PIN y la UART de datos a `9600`.
4. Solo considera confirmada la configuración si indica `HC-05 CONFIGURADO`. Si el módulo no responde o alguna instrucción falla, verás un diagnóstico; no presupongas que el PIN cambió.
5. Apaga el HC-05, desactiva KEY/EN, cambia `MODO_AT = false`, carga nuevamente el sketch y reinicia. Si Android conserva un vínculo anterior, elimínalo y empareja otra vez.

Los comandos AT varían entre versiones y clones; **no existe un método universal para cambiar el PIN de un HC-05 sin entrar en modo AT**. Si no logras configurarlo, puedes usar el PIN original.

## Wi-Fi del ESP8266 (sin quitar Bluetooth)

El sketch `CardioMonitor_HC05.ino` soporta **Wi-Fi y HC-05 en paralelo** al usar `MODO_AT = false`.
El nombre del hotspot configurado en código es **`A55 de marks`**. El hotspot del teléfono debe emitir en **2,4 GHz**; ESP8266 no admite 5 GHz.

### Configurar la contraseña por USB

La contraseña del hotspot **no está escrita en el repositorio**. Para guardarla una sola vez:

1. Abre `firmware/CardioMonitor_HC05/CardioMonitor_HC05.ino`, deja `MODO_AT = false`, instala ArduinoJson 7 y carga el sketch con Arduino IDE seleccionando **NodeMCU 1.0 (ESP-12E Module)**.
2. Abre Monitor Serie a **115200 baudios** con **Nueva línea** o **Ambos NL y CR**.
3. Escribe `WIFI CLAVE <contraseña-del-hotspot>`, reemplazando la parte entre ángulos por la clave real; no escribas los ángulos.
4. Enciende el hotspot; envía `WIFI IP`. El dispositivo mostrará **su propia IP**, que es la que necesitas introducir en Android.
5. En la aplicación, como administrador local, abre **Configurar acceso al ESP** y asigna a la cuenta Usuario la IP del **ESP8266**, no la del notebook ni la del móvil. Introduce el nombre y token de la cuenta `esp_usuario` configurada en `CUENTAS`. Guarda y entra con el perfil Usuario.
6. Usa **Conectar / probar ESP**. En modo Wi-Fi la app accede a HTTP puerto 80 y espera las rutas `/status`, `/config` y `/alert`. Para Bluetooth selecciona después el dispositivo HC-05 emparejado en lugar de la IP.

El ESP8266 guarda la conexión Wi-Fi en su flash y la reutiliza después de reiniciar. Si cambias de hotspot, ajusta `WIFI_SSID` en el sketch, vuelve a cargarlo y ejecuta `WIFI CLAVE` para la nueva clave.

**Seguridad:** los comandos HTTP del ESP usan autenticación por token pero viajan sin cifrado TLS, por lo que solo deben usarse en una red privada de pruebas de confianza. No abras el puerto 80 del ESP hacia Internet. La conexión de los teléfonos a Firebase es independiente de la conexión Wi-Fi/Bluetooth al ESP.

## Preparar la app y el firmware

1. Abre `CardioMonitor_HC05/CardioMonitor_HC05.ino` con Arduino IDE, selecciona **NodeMCU 1.0 (ESP-12E Module)** e instala **ArduinoJson 7**. Coloca un token hexadecimal propio de 64 caracteres en la cuenta `esp_usuario`. Para cambiar umbrales desde el administrador, configura un token diferente en `esp_admin`. Carga el sketch.
2. Empareja el HC-05 en **Ajustes → Bluetooth** del teléfono que usará el Usuario. Usa el PIN configurado en el módulo si Android lo solicita.
3. Instala la nueva APK siguiendo [la guía de Firebase local](../FIREBASE_WIFI.md). En el teléfono del Usuario, inicia sesión como administrador local. En **Configurar acceso al ESP**, escribe el nombre de la cuenta local del Usuario, elige el HC-05 emparejado e ingresa `esp_usuario` con el mismo token del firmware. Guarda y vuelve a iniciar sesión como Usuario.
4. En **Conexión con el equipo**, toca **Conectar / probar ESP** y acepta el permiso de dispositivos cercanos si aparece. Coloca el dedo sobre el sensor y espera que se estabilice. El monitor serie del ESP8266 a 115200 baudios sirve para revisar la señal.
5. Con Firebase local activo, inicia sesión en **Cuenta Firebase** en ambos teléfonos. Genera el código de vinculación en el Usuario y pégalo en el Monitor. Revisa el historial del Monitor mientras el teléfono del Usuario mantiene abierta la app.
