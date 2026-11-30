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

## Programar el PIN 6382 en Windows

Desde la raíz del repositorio, con Arduino CLI instalado:

~~~powershell
$indice = 'https://arduino.esp8266.com/stable/package_esp8266com_index.json'
arduino-cli core update-index --additional-urls $indice
arduino-cli core install esp8266:esp8266@3.1.2 --additional-urls $indice
arduino-cli lib install 'ArduinoJson@7.4.2'
arduino-cli board list
$puerto = 'COM3' # Cambia esto por el puerto que aparezca en la lista.
$placa = 'esp8266:esp8266:nodemcuv2'
arduino-cli compile --upload --fqbn $placa --port $puerto .\firmware\Configurar_HC05
~~~

1. Desconecta la alimentación del HC-05. Si tiene pulsador de modo AT, mantenlo presionado al energizar el módulo. Si tu placa expone el pin KEY, usa el nivel alto de 3,3 V según su documentación. Mantén KEY alto durante la configuración si el firmware del módulo lo requiere. El parpadeo lento suele indicar modo AT.
2. Abre el Monitor Serie de Arduino IDE en el puerto del NodeMCU. Selecciona **115200 baudios** y **Ambos NL y CR**. El puente usa **38400 baudios** hacia el HC-05.
3. Envía estos comandos de a uno. Debe aparecer `OK` tras los comandos de escritura.

~~~text
AT
AT+PSWD?
AT+PSWD=6382
AT+PSWD?
AT+UART=9600,0,0
AT+UART?
~~~

Si `AT+PSWD?` ya muestra `6382`, puedes saltarte la escritura del PIN. Si el módulo rechaza el formato sin comillas, prueba `AT+PSWD="6382"` y consulta el valor de nuevo. Mantén el modo esclavo (`AT+ROLE?` debe indicar `0`; usa `AT+ROLE=0` si indica otro valor). El PIN solo queda cambiado cuando el módulo devuelve `6382` en la consulta.

4. Apaga el módulo, libera el pulsador o desconecta KEY y vuelve a energizarlo. Cierra el Monitor Serie antes de cargar el firmware definitivo. Si Android tenía un emparejamiento anterior, olvídalo y empareja de nuevo con **6382**.

## Cargar el firmware definitivo

En `firmware/CardioMonitor_HC05/CardioMonitor_HC05.ino`, completa el token de `esp_usuario`. Si necesitas cambiar umbrales desde la app, completa `esp_admin` con un token diferente. Para generar un token de 64 caracteres hexadecimales en PowerShell, ejecuta estas líneas una vez por cuenta:

~~~powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
[BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
~~~

Carga el firmware tras guardar los tokens:

~~~powershell
arduino-cli compile --upload --fqbn $placa --port $puerto .\firmware\CardioMonitor_HC05
~~~

El PIN **6382** corresponde al emparejamiento de Android. En **Configurar acceso al ESP** se usa el token de 64 caracteres. El código de vinculación con el Monitor se genera en el teléfono del Usuario para cada invitación.

## Preparar la app y el firmware

1. Abre `CardioMonitor_HC05/CardioMonitor_HC05.ino` con Arduino IDE, selecciona **NodeMCU 1.0 (ESP-12E Module)** e instala **ArduinoJson 7**. Coloca un token hexadecimal propio de 64 caracteres en la cuenta `esp_usuario`. Para cambiar umbrales desde el administrador, configura un token diferente en `esp_admin`. Carga el sketch.
2. Empareja el HC-05 en **Ajustes → Bluetooth** del teléfono que usará el Usuario. Usa el PIN configurado en el módulo si Android lo solicita.
3. Instala la nueva APK siguiendo [la guía de Firebase local](../FIREBASE_WIFI.md). En el teléfono del Usuario, inicia sesión como administrador local. En **Configurar acceso al ESP**, escribe el nombre de la cuenta local del Usuario, elige el HC-05 emparejado e ingresa `esp_usuario` con el mismo token del firmware. Guarda y vuelve a iniciar sesión como Usuario.
4. En **Conexión con el equipo**, toca **Conectar / probar ESP** y acepta el permiso de dispositivos cercanos si aparece. Coloca el dedo sobre el sensor y espera que se estabilice. El monitor serie del ESP8266 a 115200 baudios sirve para revisar la señal.
5. Con Firebase local activo, inicia sesión en **Cuenta Firebase** en ambos teléfonos. Genera el código de vinculación en el Usuario y pégalo en el Monitor. Revisa el historial del Monitor mientras el teléfono del Usuario mantiene abierta la app.
