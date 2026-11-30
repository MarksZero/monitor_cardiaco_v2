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

## Un solo sketch para configurar y utilizar el HC-05

Todo se encuentra en `firmware/CardioMonitor_HC05/CardioMonitor_HC05.ino`. No necesitas cargar un segundo programa.

### Valores que puedes modificar al principio

- `MODO_AT`: `true` para configurar el HC-05; `false` para medir BPM.
- `VELOCIDAD_USB`: 115200 para Monitor Serie.
- `VELOCIDAD_AT`: 38400 habitual del modo AT completo.
- `VELOCIDAD_DATOS`: 9600 para uso normal.
- `CUENTAS`: completa localmente las credenciales de las cuentas habilitadas; no publiques credenciales reales.
- `AMPLITUD_MINIMA` e `INVERTIR_SENAL`: ajustes de sensibilidad del XD-58D.
- `PIN_BT_RX` y `PIN_BT_TX`: cambia estos pines solo si cambiaste el cableado.

### Primera configuración Bluetooth

1. Abre el sketch único con Arduino IDE, selecciona NodeMCU 1.0 (ESP-12E Module) e instala ArduinoJson 7.
2. Cambia `MODO_AT = true`, carga el programa y enciende el HC-05 físicamente en modo AT usando KEY/EN según el módulo. El cambio de software no activa por sí solo el modo AT del HC-05.
3. Abre Monitor Serie a 115200, con Ambos NL y CR, y envía `AT`. Debe contestar `OK`.
4. Puedes consultar `AT+PSWD?`, definir `AT+PSWD=6382`, consultar de nuevo y usar `AT+UART=9600,0,0`. Algunos modelos requieren comillas en el comando de PIN.
5. Apaga el HC-05 y sal del modo AT físico. Cambia `MODO_AT = false`; completa las credenciales necesarias en `CUENTAS` y vuelve a cargar EL MISMO sketch.
6. En Android, empareja con el PIN definido y configura el acceso al ESP en CardioMonitor.

Durante el monitoreo, el HC-05 funciona en modo datos a 9600 y el XD-58D se lee desde A0. El Monitor Serie funciona a 115200.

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
