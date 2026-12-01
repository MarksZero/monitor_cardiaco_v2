package com.example.monitorcardiaco

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings

internal object FirebaseLocal {
    private var configurado = false

    @Synchronized
    fun configurar() {
        val host = BuildConfig.FIREBASE_LOCAL_HOST
        if (configurado) return

        FirebaseAuth.getInstance().useEmulator(host, 9099)

        val firestore = FirebaseFirestore.getInstance()
        firestore.useEmulator(host, 8080)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder(firestore.firestoreSettings)
            .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
            .build()

        configurado = true
    }
}
