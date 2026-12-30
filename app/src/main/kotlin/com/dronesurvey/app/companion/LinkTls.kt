package com.dronesurvey.app.companion

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/**
 * TLS for the second phone link (docs/COMPANION.md, "Pairing"). The main phone has one EC key in the Android keystore with a
 * self-signed certificate made with it; the second phone trusts that certificate only by its SHA-256 fingerprint, which comes
 * from the QR, the Bluetooth hand-off or the local network, and is remembered after the first join. No certificate authority.
 */
object LinkTls {
    private const val ALIAS = "dronesurvey-companion-link"

    private fun keystore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun cert(): Pair<PrivateKey, X509Certificate> {
        val ks = keystore()
        if (!ks.containsAlias(ALIAS)) {
            val now = System.currentTimeMillis()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(X500Principal("CN=DroneSurvey main phone"))
                    .setCertificateSerialNumber(java.math.BigInteger.valueOf(now))
                    .setCertificateNotBefore(Date(now - 86_400_000L))
                    .setCertificateNotAfter(Date(now + 20L * 365 * 86_400_000L))
                    .build())
            }.generateKeyPair()
        }
        val entry = ks.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
        return entry.privateKey to entry.certificate as X509Certificate
    }

    fun fingerprint(c: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString("") { "%02x".format(it) }

    /** The main phone's fingerprint, made with its key the first time. */
    fun ownFingerprint(): String = fingerprint(cert().second)

    /** The main phone's listening socket on [port]. */
    fun serverSocket(port: Int): SSLServerSocket {
        val (key, c) = cert()
        val km = object : X509KeyManager {
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
            override fun getCertificateChain(alias: String?) = arrayOf(c)
            override fun getPrivateKey(alias: String?) = key
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(arrayOf(km), null, null) }
        return (ctx.serverSocketFactory.createServerSocket() as SSLServerSocket).apply {
            reuseAddress = true
            bind(java.net.InetSocketAddress(port))
        }
    }

    /**
     * Wraps a connected socket in TLS and checks the main phone's certificate. [expect] is the fingerprint to accept; null
     * (typed address) accepts the first one seen. Returns the socket and the fingerprint it saw; throws on a mismatch.
     */
    fun client(plain: Socket, host: String, port: Int, expect: String?): Pair<SSLSocket, String> {
        var seen: String? = null
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("no client certs")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val f = fingerprint(chain?.firstOrNull() ?: throw CertificateException("no certificate"))
                if (expect != null && f != expect) throw CertificateException(KEY_CHANGED)
                seen = f
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        val s = ctx.socketFactory.createSocket(plain, host, port, true) as SSLSocket
        s.startHandshake()
        return s to seen!!
    }

    const val KEY_CHANGED = "That isn't the main phone it said it was: its security key doesn't match."
}
