package com.volnamesh.app.core.license

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Creates a device-local installation seal backed by a non-exportable Android Keystore key.
 *
 * This is an anti-cloning / tamper-evidence mechanism, NOT proof of a RuStore purchase:
 * a first launch can always create a local seal while fully offline.
 */
object LocalInstallationLicense {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "volnamesh.installation.seal.v1"
    private const val PREFS_NAME = "local_installation_license"
    private const val RECORD_KEY = "signed_record_v1"
    private const val SCHEMA_VERSION = "1"

    enum class Result {
        CREATED,
        VALID,
        INVALID
    }

    @Synchronized
    fun verifyOrCreate(context: Context): Result {
        return try {
            val appContext = context.applicationContext
            val preferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val storedRecord = preferences.getString(RECORD_KEY, null)
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

            if (storedRecord == null) {
                val keyPair = if (keyStore.containsAlias(KEY_ALIAS)) {
                    val certificate = keyStore.getCertificate(KEY_ALIAS) ?: return Result.INVALID
                    val privateKey = keyStore.getKey(KEY_ALIAS, null) as? java.security.PrivateKey
                        ?: return Result.INVALID
                    java.security.KeyPair(certificate.publicKey, privateKey)
                } else {
                    generateKeyPair()
                }
                val publicKey = keyPair.public.encoded
                val publicKeyEncoded = Base64.encodeToString(publicKey, Base64.NO_WRAP)
                val certificateDigest = signingCertificateDigest(appContext)
                val issuedAt = System.currentTimeMillis()
                val payload = payload(appContext.packageName, certificateDigest, publicKeyEncoded, issuedAt)
                val signer = Signature.getInstance("SHA256withECDSA").apply {
                    initSign(keyPair.private)
                    update(payload)
                }
                val signatureEncoded = Base64.encodeToString(signer.sign(), Base64.NO_WRAP)
                val record = listOf(
                    issuedAt.toString(),
                    publicKeyEncoded,
                    certificateDigest,
                    signatureEncoded
                ).joinToString("\n")

                if (!preferences.edit().putString(RECORD_KEY, record).commit()) {
                    return Result.INVALID
                }
                return Result.CREATED
            }

            val fields = storedRecord.split('\n')
            if (fields.size != 4) return Result.INVALID
            val issuedAt = fields[0].toLongOrNull() ?: return Result.INVALID
            if (issuedAt <= 0L || issuedAt > System.currentTimeMillis() + MAX_CLOCK_SKEW_MS) {
                return Result.INVALID
            }

            val publicKeyEncoded = fields[1]
            val savedCertificateDigest = fields[2]
            val signatureBytes = Base64.decode(fields[3], Base64.DEFAULT)
            val currentCertificateDigest = signingCertificateDigest(appContext)
            if (!constantTimeEquals(savedCertificateDigest, currentCertificateDigest)) {
                return Result.INVALID
            }

            if (!keyStore.containsAlias(KEY_ALIAS)) return Result.INVALID
            val currentPublicKey = keyStore.getCertificate(KEY_ALIAS)?.publicKey ?: return Result.INVALID
            val savedPublicKey = Base64.decode(publicKeyEncoded, Base64.DEFAULT)
            if (!MessageDigest.isEqual(currentPublicKey.encoded, savedPublicKey)) {
                return Result.INVALID
            }

            val verifier = Signature.getInstance("SHA256withECDSA").apply {
                initVerify(currentPublicKey)
                update(payload(appContext.packageName, savedCertificateDigest, publicKeyEncoded, issuedAt))
            }
            if (verifier.verify(signatureBytes)) Result.VALID else Result.INVALID
        } catch (_: Exception) {
            Result.INVALID
        }
    }

    private fun generateKeyPair(): java.security.KeyPair {
        val generator = KeyPairGenerator.getInstance("EC", KEYSTORE_PROVIDER)
        generator.initialize(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKeyPair()
    }

    private fun signingCertificateDigest(context: Context): String {
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures
        } ?: throw IllegalStateException("Application signing certificate is unavailable")
        val certificate = signatures.firstOrNull()?.toByteArray()
            ?: throw IllegalStateException("Application signing certificate is empty")
        return Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(certificate),
            Base64.NO_WRAP
        )
    }

    private fun payload(
        packageName: String,
        certificateDigest: String,
        publicKeyEncoded: String,
        issuedAt: Long
    ): ByteArray = listOf(
        "VolnaMesh-Local-Installation-License",
        SCHEMA_VERSION,
        packageName,
        certificateDigest,
        publicKeyEncoded,
        issuedAt.toString()
    ).joinToString("\n").toByteArray(StandardCharsets.UTF_8)

    private fun constantTimeEquals(first: String, second: String): Boolean =
        MessageDigest.isEqual(
            first.toByteArray(StandardCharsets.UTF_8),
            second.toByteArray(StandardCharsets.UTF_8)
        )

    private const val MAX_CLOCK_SKEW_MS = 5 * 60 * 1000L
}
