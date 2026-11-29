"use strict";

const crypto = require("node:crypto");
const { initializeApp } = require("firebase-admin/app");
const { FieldValue, Timestamp, getFirestore } = require("firebase-admin/firestore");
const { HttpsError, onCall } = require("firebase-functions/v2/https");

initializeApp();
const db = getFirestore();
const codigoValido = /^[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{16}$/;

function hashCodigo(codigo) {
  return crypto.createHash("sha256").update(codigo).digest("hex");
}

function uidRequerido(request) {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Inicia sesión en Firebase.");
  }
  return request.auth.uid;
}

function validarEnvoltura(envoltura) {
  return envoltura
    && typeof envoltura.salt === "string"
    && typeof envoltura.iv === "string"
    && typeof envoltura.ciphertext === "string"
    && envoltura.salt.length <= 64
    && envoltura.iv.length <= 64
    && envoltura.ciphertext.length <= 256;
}

exports.crearCodigoVinculacion = onCall({ region: "us-central1" }, async (request) => {
  const uid = uidRequerido(request);
  const codigo = typeof request.data?.code === "string" ? request.data.code.trim().toUpperCase() : "";
  const wrappedKey = request.data?.wrappedKey;
  if (!codigoValido.test(codigo) || !validarEnvoltura(wrappedKey)) {
    throw new HttpsError("invalid-argument", "El código o la clave cifrada no tienen un formato válido.");
  }

  const digest = hashCodigo(codigo);
  const inviteId = crypto.randomUUID();
  const expiresAt = Timestamp.fromMillis(Date.now() + 10 * 60 * 1000);
  const digestRef = db.collection("pairingInvites").doc(digest);
  const inviteRef = db.collection("users").doc(uid).collection("invites").doc(inviteId);

  await db.runTransaction(async (transaction) => {
    const existente = await transaction.get(digestRef);
    if (existente.exists) {
      throw new HttpsError("already-exists", "No se pudo crear el código. Inténtalo otra vez.");
    }
    transaction.create(digestRef, {
      ownerUid: uid,
      inviteId,
      expiresAt,
      createdAt: FieldValue.serverTimestamp(),
      consumedBy: null
    });
    transaction.create(inviteRef, {
      ownerUid: uid,
      wrappedKey,
      expiresAt,
      consumedBy: null
    });
  });

  return { inviteId, expiresAt: expiresAt.toMillis() };
});

async function limitarIntentos(uid) {
  const ref = db.collection("pairingAttempts").doc(uid);
  await db.runTransaction(async (transaction) => {
    const snapshot = await transaction.get(ref);
    const ahora = Date.now();
    const datos = snapshot.data();
    const inicio = datos?.windowStartedAt?.toMillis?.() ?? 0;
    const intentos = ahora - inicio >= 60_000 ? 0 : (datos?.count ?? 0);
    if (intentos >= 5) {
      throw new HttpsError("resource-exhausted", "Demasiados intentos. Espera un minuto.");
    }
    transaction.set(ref, {
      count: intentos + 1,
      windowStartedAt: Timestamp.fromMillis(intentos === 0 ? ahora : inicio)
    });
  });
}

exports.redimirCodigoVinculacion = onCall({ region: "us-central1" }, async (request) => {
  const familyUid = uidRequerido(request);
  const codigo = typeof request.data?.code === "string" ? request.data.code.trim().toUpperCase() : "";
  if (!codigoValido.test(codigo)) {
    throw new HttpsError("invalid-argument", "El código debe tener 16 caracteres.");
  }
  await limitarIntentos(familyUid);

  const digestRef = db.collection("pairingInvites").doc(hashCodigo(codigo));
  const resultado = await db.runTransaction(async (transaction) => {
    const digestSnapshot = await transaction.get(digestRef);
    if (!digestSnapshot.exists) {
      throw new HttpsError("not-found", "El código no existe o ya venció.");
    }

    const invitacion = digestSnapshot.data();
    const ownerUid = invitacion.ownerUid;
    const inviteId = invitacion.inviteId;
    const invitacionRef = db.collection("users").doc(ownerUid).collection("invites").doc(inviteId);
    const vinculoRef = db.collection("users").doc(ownerUid).collection("links").doc(familyUid);
    const [invitacionSnapshot, vinculoSnapshot] = await Promise.all([
      transaction.get(invitacionRef),
      transaction.get(vinculoRef)
    ]);

    if (ownerUid === familyUid) {
      throw new HttpsError("failed-precondition", "No puedes vincular la cuenta consigo misma.");
    }
    if (invitacion.consumedBy || !invitacion.expiresAt || invitacion.expiresAt.toMillis() <= Date.now()
      || !invitacionSnapshot.exists || vinculoSnapshot.exists) {
      throw new HttpsError("failed-precondition", "El código ya se usó, venció o el vínculo ya existe.");
    }

    transaction.update(digestRef, {
      consumedBy: familyUid,
      consumedAt: FieldValue.serverTimestamp()
    });
    transaction.update(invitacionRef, {
      consumedBy: familyUid,
      consumedAt: FieldValue.serverTimestamp()
    });
    transaction.create(vinculoRef, {
      familyUid,
      inviteId,
      createdAt: FieldValue.serverTimestamp()
    });
    return { ownerUid, inviteId };
  });

  return resultado;
});

exports.revocarVinculo = onCall({ region: "us-central1" }, async (request) => {
  const ownerUid = uidRequerido(request);
  const familyUid = typeof request.data?.familyUid === "string" ? request.data.familyUid : "";
  if (!familyUid || familyUid === ownerUid) {
    throw new HttpsError("invalid-argument", "El familiar indicado no es válido.");
  }

  const linkRef = db.collection("users").doc(ownerUid).collection("links").doc(familyUid);
  const link = await linkRef.get();
  if (!link.exists) {
    throw new HttpsError("not-found", "No existe ese vínculo.");
  }
  await linkRef.delete();
  return { ok: true };
});
