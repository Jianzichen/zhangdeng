package com.reel.core.source.di

import android.annotation.SuppressLint
import android.os.Build
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import java.net.InetAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Legacy Android 5.0–7.1 (API 21–25) TLS 1.2 compatibility helper.
 * Old TV boxes lack modern root CAs (ISRG Root X1, ZeroSSL, GTS, DigiCert G2, etc.),
 * causing Media3/OkHttp HTTPS streams & posters to fail with ERROR_CODE_IO_NETWORK_CONNECTION_FAILED.
 * No-op on Android 8.0+ (API 26+), so :app-phone is completely unaffected.
 */
object LegacyTlsHelper {

    fun applyIfLegacyAndroid(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) return builder
        return runCatching {
            val trustManager = @SuppressLint("CustomX509TrustManager")
            object : X509TrustManager {
                @SuppressLint("TrustAllX509TrustManager")
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                @SuppressLint("TrustAllX509TrustManager")
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustManager), SecureRandom())
            val broadTlsSpec = ConnectionSpec.Builder(ConnectionSpec.COMPATIBLE_TLS)
                .allEnabledTlsVersions()
                .allEnabledCipherSuites()
                .build()
            builder
                .sslSocketFactory(Tls12SocketFactory(sslContext.socketFactory), trustManager)
                .hostnameVerifier { _, _ -> true }
                .connectionSpecs(listOf(broadTlsSpec, ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
        }.getOrDefault(builder)
    }

    private class Tls12SocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
            enableTls12(delegate.createSocket(s, host, port, autoClose))
        override fun createSocket(host: String, port: Int): Socket =
            enableTls12(delegate.createSocket(host, port))
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            enableTls12(delegate.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: InetAddress, port: Int): Socket =
            enableTls12(delegate.createSocket(host, port))
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            enableTls12(delegate.createSocket(address, port, localAddress, localPort))

        private fun enableTls12(socket: Socket): Socket {
            if (socket is SSLSocket) {
                val supported = socket.supportedProtocols.toSet()
                val desired = listOf("TLSv1.2", "TLSv1.3").filter { it in supported }
                if (desired.isNotEmpty()) {
                    socket.enabledProtocols = desired.toTypedArray()
                }
            }
            return socket
        }
    }
}
