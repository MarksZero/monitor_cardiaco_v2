# Compartir datos con Firebase

La app usa Authentication con correo y contraseña para dar una identidad Firebase distinta a cada persona. El acceso local actual sigue existiendo; en la pantalla de usuario se debe iniciar sesión o crear una cuenta Firebase antes de compartir.

## Configuración

1. Crea un proyecto Firebase y registra la app Android con el `applicationId` del proyecto.
2. Descarga `google-services.json` y colócalo en `app/google-services.json` (no lo publiques si tu política del proyecto lo prohíbe).
3. Habilita Email/Password en Firebase Authentication y crea Cloud Firestore.
4. Instala Firebase CLI, ejecuta `firebase login`, y desde la raíz ejecuta `firebase use --add` para asociar el proyecto.
5. Ejecuta `cd functions && npm install`; luego desde la raíz despliega con `firebase deploy --only firestore:rules,functions`.
6. Habilita facturación/plan compatible con Cloud Functions si Firebase lo requiere para el proyecto.

Sin el archivo de configuración, la app compila, pero las operaciones Firebase informan que falta configurarlo.

## Flujo y protección

- El monitoreado crea un código aleatorio de un solo uso, válido por 10 minutos. Firebase solo conserva su SHA-256, junto con la expiración y el estado de consumo; el familiar tiene cinco intentos por minuto.
- La clave de datos aleatoria se cifra localmente con Android Keystore. El código deriva una clave temporal PBKDF2 que envuelve esa clave para entregarla al familiar; ni el código ni la clave de datos se guardan en texto claro en Firestore.
- Mediciones y alertas se cifran con AES-GCM antes de escribirse. Firestore solo recibe el vector de inicialización, el texto cifrado y una marca temporal. Las reglas permiten que el familiar vinculado lea eventos, pero no escribirlos.
- La Cloud Function crea y consume vínculos; las reglas bloquean escrituras directas a invitaciones y vínculos.
- `revocarVinculo` está disponible para dejar de autorizar lecturas futuras. Una copia que alguien ya haya descargado no puede revocarse criptográficamente.

El SOS continúa enviándose al ESP aunque Firebase no esté configurado o no responda. La publicación remota se informa por separado para no presentar un envío local como una alerta recibida por el familiar.
