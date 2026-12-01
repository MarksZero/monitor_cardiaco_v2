// Arduino IDE: NodeMCU 1.0 (ESP-12E Module) y ArduinoJson 7.
// XD-58D: VCC a 3V3, GND a GND y señal a A0 (verifica el rango de A0 de tu placa).
// =================== AJUSTES QUE PUEDES CAMBIAR ===================
// Bluetooth HC-05: el modo normal ya esta listo para recibir peticiones.
// SOLO la primera vez, cambia MODO_AT=true para configurar automaticamente
// nombre, PIN, rol esclavo y velocidad. Debes iniciar FISICAMENTE el HC-05
// en modo AT (KEY/EN o boton al alimentar el modulo, segun su version).
// Al terminar, devuelve MODO_AT=false y carga este MISMO archivo.
constexpr bool MODO_AT = false;
constexpr unsigned long VELOCIDAD_USB = 115200;
constexpr unsigned long VELOCIDAD_AT = 38400;
constexpr unsigned long VELOCIDAD_DATOS = 9600;
constexpr char BT_NOMBRE[] = "CardioMonitor"; // Nombre a mostrar en Android tras configurar AT.
constexpr char BT_PIN[] = "6382";             // PIN deseado; no cambia sin modo AT real.
// <<< CAMBIAR AQUI si cambia el nombre del hotspot (solo 2.4 GHz).
constexpr char WIFI_SSID[] = "A55 de marks";
// La clave WiFi se configura una vez por USB, no se guarda en GitHub.
// Edita los tokens en CUENTAS y calibra el sensor si es necesario.
// ================================================================
#include <Arduino.h>
#include <ArduinoJson.h>
#include <SoftwareSerial.h>
#include <ESP8266WiFi.h>
#include <ESP8266WebServer.h>
#include <math.h>


constexpr uint32_t REINTENTO_WIFI_MS = 15000;

// Coloca un token hexadecimal distinto de 64 caracteres en cada cuenta que uses.
// Las cuentas con token vacío están deshabilitadas.
struct Cuenta {
  const char* nombre;
  const char* token;
  const char* rol;
};

const Cuenta CUENTAS[] = {
    {"esp_admin", "", "admin"},
    {"esp_usuario", "0d70bf798fd6f147fd14dc8fac4b75fa2b5626ad9411e55362ae614b023562d5", "patient"},
    {"esp_monitor", "", "family"},
};

constexpr uint8_t PIN_PULSO = A0;
constexpr uint32_t MUESTRA_MS = 10;
constexpr uint32_t SIN_PULSO_MS = 2500;
constexpr uint32_t TIEMPO_ALERTA_MS = 60000;
constexpr int AMPLITUD_MINIMA = 10;  // Ajustable según el sensor y el contacto.
constexpr bool INVERTIR_SENAL = false;

constexpr uint8_t PIN_BT_RX = D5;  // GPIO14 recibe del TXD del HC-05.
constexpr uint8_t PIN_BT_TX = D6;  // GPIO12 envía al RXD del HC-05.
SoftwareSerial bluetooth(PIN_BT_RX, PIN_BT_TX);
ESP8266WebServer web(80);
bool respuestaWifi = false, servidorActivo = false, wifiAnunciado = false;
uint32_t ultimoReintento = 0;
String comandoUsb;
JsonDocument solicitud;
char trama[512];
size_t longitudTrama = 0;
bool tramaExcedida = false;
uint32_t solicitudesBtValidas = 0;
uint32_t ultimaSolicitudBt = 0;

uint32_t ultimaMuestra = 0;
uint32_t ultimoPico = 0;
bool filtroIniciado = false;
bool hayPicoAnterior = false;
bool detectorArmado = true;
float nivelBase = 0;
float envolvente = 0;
uint16_t intervalos[4] = {};
uint8_t cantidad = 0;
uint8_t siguiente = 0;
int bpm = 0;
int adcMin = 1023;
int adcMax = 0;
int umbralBajo = 50;
int umbralAlto = 120;
uint8_t fueraDeRango = 0;
bool alertaAutomaticaActiva = false;

struct Alerta {
  const char* tipo = nullptr;
  uint32_t momento = 0;
  bool ubicacion = false;
  double lat = 0;
  double lon = 0;
  double precision = 0;
} alerta;

void iniciarAlerta(const char* tipo, uint32_t ahora) {
  alerta = Alerta{};
  alerta.tipo = tipo;
  alerta.momento = ahora;
}

void registrarIntervalo(uint32_t intervalo, uint32_t ahora) {
  if (cantidad > 0) {
    const uint8_t anterior = (siguiente + 3) % 4;
    const uint32_t referencia = intervalos[anterior];
    const uint32_t diferencia = intervalo > referencia
        ? intervalo - referencia
        : referencia - intervalo;
    if (diferencia > referencia / 3) {
      cantidad = siguiente = 0;
      bpm = 0;
      fueraDeRango = 0;
    }
  }

  intervalos[siguiente] = intervalo;
  siguiente = (siguiente + 1) % 4;
  if (cantidad < 4) ++cantidad;
  if (cantidad < 3) return;

  uint32_t suma = 0;
  for (uint8_t i = 0; i < cantidad; ++i) suma += intervalos[i];
  bpm = static_cast<int>((60000UL * cantidad + suma / 2) / suma);

  if (bpm >= umbralBajo && bpm <= umbralAlto) {
    fueraDeRango = 0;
    alertaAutomaticaActiva = false;
    return;
  }
  if (fueraDeRango < 3) ++fueraDeRango;
  const bool sosReciente = alerta.tipo && strcmp(alerta.tipo, "manual") == 0 &&
      ahora - alerta.momento < TIEMPO_ALERTA_MS;
  if (fueraDeRango == 3 && !alertaAutomaticaActiva && !sosReciente) {
    iniciarAlerta(bpm < umbralBajo ? "low" : "high", ahora);
    alertaAutomaticaActiva = true;
  }
}

void tomarMuestra(uint32_t ahora) {
  if (ahora - ultimaMuestra < MUESTRA_MS) return;
  ultimaMuestra = ahora;

  if (hayPicoAnterior && ahora - ultimoPico >= SIN_PULSO_MS) {
    cantidad = siguiente = 0;
    hayPicoAnterior = false;
    bpm = 0;
    fueraDeRango = 0;
    alertaAutomaticaActiva = false;
  }

  const float lectura = analogRead(PIN_PULSO);
  adcMin = min(adcMin, (int)lectura);
  adcMax = max(adcMax, (int)lectura);

  if (!filtroIniciado) {
    nivelBase = lectura;
    filtroIniciado = true;
    return;
  }
  nivelBase += (lectura - nivelBase) * 0.02f;
  const float desviacion = INVERTIR_SENAL ? nivelBase - lectura : lectura - nivelBase;
  envolvente = max(fabsf(desviacion), envolvente * 0.995f);
  const float umbral = max(static_cast<float>(AMPLITUD_MINIMA), envolvente * 0.55f);

  if (desviacion <= umbral * 0.35f) detectorArmado = true;
  if (!detectorArmado || desviacion < umbral) return;
  detectorArmado = false;

  const uint32_t intervalo = ahora - ultimoPico;
  if (hayPicoAnterior && intervalo < 260) return;
  if (hayPicoAnterior && intervalo <= 2000) {
    registrarIntervalo(intervalo, ahora);
  } else {
    cantidad = siguiente = 0;
    bpm = 0;
    fueraDeRango = 0;
  }
  ultimoPico = ahora;
  hayPicoAnterior = true;
}

void responder(int codigo, const JsonDocument& doc) {
  JsonDocument respuesta;
  respuesta["code"] = codigo;
  respuesta["body"] = doc.as<JsonVariantConst>();
  String texto;
  if (respuestaWifi) {
    serializeJson(doc, texto);
    web.send(codigo, "application/json; charset=utf-8", texto);
  } else {
    serializeJson(respuesta, texto);
    bluetooth.println(texto);
  }
}

void errorHttp(int codigo, const char* mensaje) {
  JsonDocument doc;
  doc["error"] = mensaje;
  responder(codigo, doc);
}

const Cuenta* autenticar(const char* rolRequerido) {
  const char* usuario = solicitud["user"] | "";
  const char* token = solicitud["token"] | "";
  if (strlen(token) != 64) {
    errorHttp(401, "credenciales_invalidas");
    return nullptr;
  }

  for (const Cuenta& cuenta : CUENTAS) {
    if (strcmp(usuario, cuenta.nombre) != 0 || strlen(cuenta.token) != 64 ||
        strspn(cuenta.token, "0123456789abcdefABCDEF") != 64) {
      continue;
    }
    uint8_t diferencia = 0;
    for (size_t i = 0; i < 64; ++i) {
      diferencia |= token[i] ^ cuenta.token[i];
    }
    if (diferencia != 0) break;
    if (rolRequerido && strcmp(cuenta.rol, rolRequerido) != 0) {
      errorHttp(403, "rol_sin_permiso");
      return nullptr;
    }
    return &cuenta;
  }
  errorHttp(401, "credenciales_invalidas");
  return nullptr;
}

bool leerJson(JsonDocument& doc) {
  const JsonObjectConst cuerpo = solicitud["body"].as<JsonObjectConst>();
  if (cuerpo.isNull()) {
    errorHttp(400, "json_invalido");
    return false;
  }
  return doc.set(cuerpo);
}

void consultarEstado() {
  const Cuenta* cuenta = autenticar(nullptr);
  if (!cuenta) return;

  const uint32_t ahora = millis();
  JsonDocument doc;
  doc["role"] = cuenta->rol;
  doc["signal"] = bpm > 0;
  doc["bpm"] = bpm;
  doc["uptime"] = ahora;
  if (alerta.tipo && ahora - alerta.momento < TIEMPO_ALERTA_MS) {
    JsonObject datos = doc["alert"].to<JsonObject>();
    datos["kind"] = alerta.tipo;
    datos["uptime"] = alerta.momento;
    if (alerta.ubicacion) {
      datos["lat"] = alerta.lat;
      datos["lon"] = alerta.lon;
      datos["accuracy"] = alerta.precision;
    }
  }
  responder(200, doc);
}

void guardarUmbrales() {
  if (!autenticar("admin")) return;
  JsonDocument doc;
  if (!leerJson(doc)) return;
  const int bajo = doc["low"] | 0;
  const int alto = doc["high"] | 0;
  if (!doc["low"].is<int>() || !doc["high"].is<int>() ||
      bajo < 30 || bajo > 150 || alto < 60 || alto > 220 || bajo >= alto) {
    errorHttp(400, "umbrales_invalidos");
    return;
  }
  umbralBajo = bajo;
  umbralAlto = alto;
  fueraDeRango = 0;
  alertaAutomaticaActiva = false;
  JsonDocument resultado;
  resultado["ok"] = true;
  responder(200, resultado);
}

void recibirSos() {
  if (!autenticar("patient")) return;
  JsonDocument doc;
  if (!leerJson(doc)) return;
  if (strcmp(doc["kind"] | "", "manual") != 0) {
    errorHttp(400, "tipo_de_alerta_invalido");
    return;
  }

  const bool incluyeUbicacion = doc["lat"].is<JsonVariantConst>() || doc["lon"].is<JsonVariantConst>() ||
      doc["accuracy"].is<JsonVariantConst>();
  const double lat = doc["lat"] | static_cast<double>(NAN);
  const double lon = doc["lon"] | static_cast<double>(NAN);
  const double precision = doc["accuracy"] | static_cast<double>(NAN);
  if (incluyeUbicacion &&
      (!isfinite(lat) || lat < -90 || lat > 90 ||
       !isfinite(lon) || lon < -180 || lon > 180 ||
       !isfinite(precision) || precision < 0)) {
    errorHttp(400, "ubicacion_invalida");
    return;
  }

  iniciarAlerta("manual", millis());
  if (incluyeUbicacion) {
    alerta.ubicacion = true;
    alerta.lat = lat;
    alerta.lon = lon;
    alerta.precision = precision;
  }
  JsonDocument resultado;
  resultado["ok"] = true;
  responder(200, resultado);
}

void procesarSolicitud() {
  const char* ruta = solicitud["path"] | "";
  // Prueba del enlace desde una terminal Bluetooth SPP, sin necesitar tokens.
  // Envia {"path":"/ping"} seguido de Nueva linea (LF).
  if (strcmp(ruta, "/ping") == 0 && !respuestaWifi) {
    JsonDocument doc;
    doc["ok"] = true;
    doc["device"] = "CardioMonitor";
    doc["transport"] = "bluetooth";
    responder(200, doc);
  }
  else if (strcmp(ruta, "/status") == 0) consultarEstado();
  else if (strcmp(ruta, "/config") == 0) guardarUmbrales();
  else if (strcmp(ruta, "/alert") == 0) recibirSos();
  else errorHttp(404, "ruta_no_encontrada");
}

void procesarTrama() {
  if (tramaExcedida) {
    errorHttp(413, "solicitud_demasiado_grande");
    return;
  }
  if (deserializeJson(solicitud, trama, longitudTrama) || !solicitud.is<JsonObject>()) {
    errorHttp(400, "json_invalido");
    return;
  }
  solicitudesBtValidas++;
  ultimaSolicitudBt = millis();
  procesarSolicitud();
}

void atenderBluetooth() {
  while (bluetooth.available()) {
    const int octeto = bluetooth.read();
    if (octeto == '\n') {
      if (longitudTrama > 0 || tramaExcedida) procesarTrama();
      longitudTrama = 0;
      tramaExcedida = false;
    } else if (octeto >= 0 && octeto != '\r') {
      if (longitudTrama < sizeof(trama)) trama[longitudTrama++] = static_cast<char>(octeto);
      else tramaExcedida = true;
    }
  }
}

// HTTP local: mismo usuario/token que Bluetooth; respuesta sin envoltura.
void atenderWeb() {
  respuestaWifi = true;
  solicitud.clear();
  const String auth = web.header("Authorization");
  if (!auth.startsWith("Bearer ")) {
    errorHttp(401, "credenciales_invalidas");
    respuestaWifi = false;
    return;
  }
  solicitud["user"] = web.header("X-User");
  solicitud["token"] = auth.substring(7);
  solicitud["path"] = web.uri();
  if (web.method() == HTTP_POST) {
    String raw = web.arg("plain");
    if (raw.length() > 512) {
      errorHttp(413, "solicitud_demasiado_grande");
      respuestaWifi = false;
      return;
    }
    JsonDocument cuerpo;
    if (deserializeJson(cuerpo, raw) || !cuerpo.is<JsonObject>()) {
      errorHttp(400, "json_invalido");
      respuestaWifi = false;
      return;
    }
    solicitud["body"] = cuerpo.as<JsonVariantConst>();
  } else if (web.method() != HTTP_GET) {
    errorHttp(405, "metodo_no_permitido");
    respuestaWifi = false;
    return;
  }
  procesarSolicitud();
  respuestaWifi = false;
}

// Configuracion USB una sola vez: WIFI CLAVE <clave-del-hotspot>
// Se persiste en la flash de WiFi del ESP8266 (nunca en GitHub).
void atenderUsb() {
  while (Serial.available()) {
    char c = (char)Serial.read();
    if (c == '\n' || c == '\r') {
      if (comandoUsb.length() == 0) continue;
      if (comandoUsb.startsWith("WIFI CLAVE ")) {
        String clave = comandoUsb.substring(11);
        if (clave.length() < 8 || clave.length() > 63) {
          Serial.println(F("Clave WiFi invalida (8 a 63 caracteres)."));
        } else {
          WiFi.persistent(true);
          WiFi.begin(WIFI_SSID, clave.c_str());
          WiFi.persistent(false);
          ultimoReintento = millis();
          Serial.println(F("WiFi guardado. Conectando..."));
        }
      } else if (comandoUsb == "BT INFO") {
        Serial.print(F("Nombre de emparejamiento objetivo: ")); Serial.println(BT_NOMBRE);
        Serial.println(F("PIN objetivo: configurar por AT; no verificable en modo datos."));
        Serial.println(F("HC-05: UART 9600, TXD->D5, RXD->D6, KEY inactivo."));
        Serial.println(F("La direccion MAC pertenece al HC-05, no al ESP8266."));
        Serial.print(F("Solicitudes SPP validas desde arranque: ")); Serial.println(solicitudesBtValidas);
        if (solicitudesBtValidas != 0) {
          Serial.print(F("Ultima solicitud hace (ms): ")); Serial.println(millis() - ultimaSolicitudBt);
        } else {
          Serial.println(F("Aun no se recibieron peticiones; no implica fallo fisico."));
        }
        Serial.println(F("Prueba Bluetooth SPP: envia {path:/ping} como JSON valido con LF."));
      } else if (comandoUsb == "WIFI IP") {
        if (WiFi.status() == WL_CONNECTED) {
          Serial.print(F("SSID: ")); Serial.println(WiFi.SSID());
          Serial.print(F("IP: ")); Serial.println(WiFi.localIP());
        } else {
          Serial.println(F("WiFi sin conexion. Revisa hotspot 2,4 GHz."));
        }
      } else {
        Serial.println(F("Comandos: WIFI CLAVE <clave> / WIFI IP / BT INFO"));
      }
      comandoUsb = "";
    } else if (comandoUsb.length() < 100 && c >= 32 && c <= 126) {
      comandoUsb += c;
    }
  }
}

void atenderWifi() {
  if (WiFi.status() == WL_CONNECTED && WiFi.SSID() == WIFI_SSID) {
    if (!servidorActivo) {
      web.begin();
      servidorActivo = true;
    }
    if (!wifiAnunciado) {
      Serial.print(F("ESP8266 IP: ")); Serial.println(WiFi.localIP());
      wifiAnunciado = true;
    }
    web.handleClient();
  } else {
    if (wifiAnunciado) Serial.println(F("WiFi caido. Reconectando..."));
    wifiAnunciado = false;
    if (millis() - ultimoReintento > REINTENTO_WIFI_MS) {
      ultimoReintento = millis();
      WiFi.reconnect();
    }
  }
}

// Con HC-05 en modo AT, configura automaticamente los valores compatibles
// con el protocolo SPP de Android. Una respuesta "OK" es necesaria por paso.
bool comandoAT(const String& comando, uint32_t limiteMs = 1300) {
  while (bluetooth.available()) bluetooth.read();
  bluetooth.print(comando);
  bluetooth.print("\r\n");
  String respuesta;
  const uint32_t comienzo = millis();
  while (millis() - comienzo < limiteMs) {
    while (bluetooth.available()) {
      const char dato = static_cast<char>(bluetooth.read());
      if (respuesta.length() < 120) respuesta += dato;
    }
    if (respuesta.indexOf("OK") >= 0) {
      Serial.print(F("OK: "));
      Serial.println(comando.substring(0, comando.indexOf('=') < 0 ?
          comando.length() : comando.indexOf('=')));
      return true;
    }
    if (respuesta.indexOf("ERROR") >= 0 || respuesta.indexOf("FAIL") >= 0) break;
    delay(5);
  }
  Serial.print(F("NO confirmado: "));
  Serial.println(comando);
  if (respuesta.length()) {
    Serial.print(F("Respuesta HC-05: "));
    Serial.println(respuesta);
  }
  return false;
}

bool configurarHc05() {
  // Algunas variantes de HC-05 usan AT a 9600 en vez de 38400.
  const unsigned long candidatos[] = {VELOCIDAD_AT, 9600};
  bool detectado = false;
  for (unsigned long velocidad : candidatos) {
    bluetooth.end();
    bluetooth.begin(velocidad);
    delay(250);
    Serial.print(F("Buscando modo AT a "));
    Serial.print(velocidad);
    Serial.println(F(" baudios..."));
    if (comandoAT("AT", 1600)) {
      detectado = true;
      break;
    }
  }

  if (!detectado) {
    Serial.println(F("ERROR: HC-05 sin respuesta AT. No se cambio su configuracion."));
    Serial.println(F("Comprueba RX=D5, TX=D6, GND compartido y modo AT fisico."));
    Serial.println(F("El LED rapido normalmente indica modo de datos, no AT completo."));
    Serial.println(F("Puedes enviar AT manualmente; a continuacion hay un puente serie."));
    return false;
  }

  // UART se configura al final para no perder comunicacion en medio.
  const bool rol = comandoAT("AT+ROLE=0");
  const bool nombre = comandoAT(String("AT+NAME=") + BT_NOMBRE);
  bool pin = comandoAT(String("AT+PSWD=") + BT_PIN);
  if (!pin) pin = comandoAT(String("AT+PSWD=") + char(34) + BT_PIN + char(34));
  const bool velocidad = comandoAT("AT+UART=9600,0,0");
  const bool completo = rol && nombre && pin && velocidad;
  if (completo) {
    Serial.println(F("HC-05 CONFIGURADO. Objetivo: CardioMonitor / PIN 6382 / 9600."));
    Serial.println(F("Apaga HC-05; desactiva KEY, cambia MODO_AT=false y recarga."));
  } else {
    Serial.println(F("Configuracion PARCIAL. Revisa NO confirmado; el firmware AT varia."));
    Serial.println(F("No presupongas que nombre o PIN cambiaron. Puedes enviar comandos manuales."));
  }
  return completo;
}

void setup() {
  Serial.begin(VELOCIDAD_USB);
  bluetooth.begin(MODO_AT ? VELOCIDAD_AT : VELOCIDAD_DATOS);
  if (MODO_AT) {
    Serial.println(F("CONFIGURACION HC-05: necesita modo AT fisico en el modulo."));
    configurarHc05();
    Serial.println(F("Monitor Serie: 115200, Ambos NL y CR. Puente AT manual disponible."));
    return;
  }
  Serial.println(F("CardioMonitor: HC-05 listo por UART a 9600 (modo datos)."));
  Serial.println(F("No necesita comandos AT si ya lo puedes emparejar."));
  Serial.println(F("Por USB escribe BT INFO para ver instrucciones de prueba SPP."));
  WiFi.persistent(false);
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin();
  web.collectHeaders("X-User", "Authorization");  
  web.on("/alert", HTTP_POST, atenderWeb);
  web.onNotFound(atenderWeb);
  Serial.print(F("Hotspot objetivo: ")); Serial.println(WIFI_SSID);
  Serial.println(F("Para guardar la clave, envia WIFI CLAVE <clave> por USB."));
  Serial.println(F("Para saber la IP del ESP8266, envia WIFI IP."));
}

void loop() {
  if (MODO_AT) {
    while (Serial.available()) bluetooth.write((uint8_t) Serial.read());
    while (bluetooth.available()) Serial.write((uint8_t) bluetooth.read());
    yield();
    return;
  }
  static uint32_t ultimoInforme = 0;
  const uint32_t ahora = millis();
  tomarMuestra(ahora);
  atenderBluetooth(); // Se conserva el HC-05.
  atenderUsb();
  atenderWifi();
  if (ahora - ultimoInforme >= 2000) {
    ultimoInforme = ahora;
    Serial.printf(
    "BPM: %d | ADC min: %d | ADC max: %d | variacion: %d | amplitud: %.1f\n",
    bpm, adcMin, adcMax, adcMax - adcMin, envolvente);
    adcMin = 1023;
    adcMax = 0;
  }
  yield();
}
