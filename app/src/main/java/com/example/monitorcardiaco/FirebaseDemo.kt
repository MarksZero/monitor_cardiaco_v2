package com.example.monitorcardiaco

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.functions.FirebaseFunctions

internal object FirebaseDemo {
    private var configurado = false

    fun configurar() {
        val host = BuildConfig.FIREBASE_DEMO_HOST
        if (host.isEmpty() || configurado) return

        FirebaseAuth.getInstance().useEmulator(host, 9099)

        val firestore = FirebaseFirestore.getInstance()
        firestore.useEmulator(host, 8080)
        firestore.firestoreSettings = FirebaseFirestoreSettings.Builder(firestore.firestoreSettings)
            .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
            .build()

        FirebaseFunctions.getInstance("us-central1").useEmulator(host, 5001)
        configurado = true
    }
}
