// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.v0idspace.jioinstaller.adb

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

sealed interface AdbEndpointState {
    data class Connected(val host: String, val port: Int) : AdbEndpointState
    data class Error(val message: String, val maybeAwaitingRsa: Boolean = false) : AdbEndpointState
}

class LocalAdbManager private constructor(context: Context) : AbsAdbConnectionManager() {

    private val appContext = context.applicationContext
    private val privateKey: PrivateKey
    private val certificate: Certificate
    private val connectMutex = Mutex()

    @Volatile
    var connectedHost: String? = null
        private set

    @Volatile
    var connectedPort: Int = DEFAULT_ADB_PORT
        private set

    init {
        api = Build.VERSION.SDK_INT
        setThrowOnUnauthorised(false)
        setTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        val keyFile = File(appContext.filesDir, KEY_FILE_NAME)
        val certFile = File(appContext.filesDir, CERT_FILE_NAME)

        val loaded = loadKeyPairOrNull(keyFile, certFile)
        if (loaded != null) {
            privateKey = loaded.first
            certificate = loaded.second
        } else {
            val generated = generateAndPersistKeyPair(keyFile, certFile)
            privateKey = generated.first
            certificate = generated.second
        }
    }

    override fun getPrivateKey(): PrivateKey = privateKey

    override fun getCertificate(): Certificate = certificate

    override fun getDeviceName(): String = "JioInstaller"

    suspend fun ensureConnected(forceReconnect: Boolean = false): AdbEndpointState =
        withContext(Dispatchers.IO) {
            connectMutex.withLock {
                if (!forceReconnect && adbConnection?.isConnected == true) {
                    val host = connectedHost ?: LOCALHOST
                    return@withContext AdbEndpointState.Connected(host, connectedPort)
                }

                runCatching { disconnect() }

                val configuredPort = readAdbTcpPort()
                val localAttempt = runCatching {
                    setTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    if (connect(LOCALHOST, configuredPort)) {
                        connectedHost = LOCALHOST
                        connectedPort = configuredPort
                        AdbEndpointState.Connected(LOCALHOST, configuredPort)
                    } else {
                        null
                    }
                }
                val localResult = localAttempt.getOrNull()
                if (localResult != null) {
                    return@withContext localResult
                }

                // Fallback: auto-discover local ADB over TCP or TLS via mDNS
                val mdnsAttempt = runCatching {
                    val discovered = discoverViaMdns(appContext, MDNS_TIMEOUT_MILLIS)
                    if (discovered != null) {
                        val (host, port) = discovered
                        setTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        if (connect(host, port)) {
                            connectedHost = host
                            connectedPort = port
                            AdbEndpointState.Connected(host, port)
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                }
                val mdnsResult = mdnsAttempt.getOrNull()
                if (mdnsResult != null) {
                    return@withContext mdnsResult
                }

                val err = mdnsAttempt.exceptionOrNull() ?: localAttempt.exceptionOrNull()
                val msg = err?.message ?: "Could not reach local ADB on $LOCALHOST:$configuredPort"
                val awaitingRsa = msg.contains("timeout", ignoreCase = true) ||
                    msg.contains("auth", ignoreCase = true) ||
                    msg.contains("unauthor", ignoreCase = true)
                AdbEndpointState.Error(
                    message = if (awaitingRsa) {
                        "ADB authorization timed out. Allow debugging on your TV and retry."
                    } else {
                        "Network ADB unavailable on $LOCALHOST:$configuredPort ($msg)"
                    },
                    maybeAwaitingRsa = awaitingRsa,
                )
            }
        }

    @Throws(IOException::class, InterruptedException::class)
    fun runShellCommand(command: String): String {
        openStream("shell:$command").use { stream ->
            return readStreamFully(stream)
        }
    }

    @Throws(IOException::class, InterruptedException::class)
    fun openDestinationStream(destination: String): AdbStream = openStream(destination)

    /**
     * Copies a file from local storage over the local ADB shell (`exec:cat`),
     * bypassing Android 11+ Scoped Storage restrictions on raw `file://` URIs.
     */
    @Throws(IOException::class, InterruptedException::class)
    suspend fun pullFile(remotePath: String, destination: File) = withContext(Dispatchers.IO) {
        when (val conn = ensureConnected()) {
            is AdbEndpointState.Error -> throw IOException(conn.message)
            is AdbEndpointState.Connected -> Unit
        }
        val quoted = "'" + remotePath.replace("'", "'\"'\"'") + "'"
        val sizeOut = runShellCommand("wc -c < $quoted").trim()
        val expectedSize = sizeOut.toLongOrNull()
            ?: throw IOException("Cannot read $remotePath via ADB: $sizeOut")
        if (expectedSize <= 0L) {
            throw IOException("Empty or missing file at $remotePath")
        }

        openDestinationStream("exec:cat $quoted").use { stream ->
            stream.openInputStream().use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var written = 0L
                    while (written < expectedSize) {
                        val maxChunk = minOf(buffer.size.toLong(), expectedSize - written).toInt()
                        val read = readOrEof(stream, input, buffer, maxChunk)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                    }
                    output.flush()
                }
            }
        }

        if (destination.length() != expectedSize) {
            throw IOException(
                "ADB file copy truncated for $remotePath " +
                    "(${destination.length()} of $expectedSize bytes)",
            )
        }
    }

    fun readStreamFully(stream: AdbStream): String {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        stream.openInputStream().use { input ->
            while (true) {
                val read = readOrEof(stream, input, buffer, buffer.size)
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
        }
        return out.toString(StandardCharsets.UTF_8.name()).trim()
    }

    // Work around two libadb-android 3.1.1 AdbStream.read() EOF quirks:
    // 1. AdbStream.read() throws IOException("Stream closed.") on normal remote CLSE.
    // 2. If CLSE arrived while queued packets were unread (mPendingClose=true, mIsClosed=false),
    //    subsequent read() after draining the queue deadlocks forever in mReadQueue.wait().
    private fun readOrEof(
        stream: AdbStream,
        input: java.io.InputStream,
        buffer: ByteArray,
        maxBytes: Int,
    ): Int {
        if (stream.isClosed) return -1
        if (isPendingClose(stream) && runCatching { stream.available() }.getOrDefault(0) == 0) {
            return -1
        }
        return try {
            input.read(buffer, 0, maxBytes)
        } catch (e: IOException) {
            if (e.message?.contains("Stream closed", ignoreCase = true) == true) -1 else throw e
        }
    }

    private fun isPendingClose(stream: AdbStream): Boolean {
        return runCatching {
            pendingCloseField?.getBoolean(stream) == true
        }.getOrDefault(false)
    }

    companion object {
        const val LOCALHOST = "127.0.0.1"
        const val DEFAULT_ADB_PORT = 5555
        private const val CONNECT_TIMEOUT_SECONDS = 20L
        private const val MDNS_TIMEOUT_MILLIS = 4000L
        private const val KEY_FILE_NAME = "adb_private.key"
        private const val CERT_FILE_NAME = "adb_cert.pem"

        private val pendingCloseField: java.lang.reflect.Field? by lazy {
            runCatching {
                AdbStream::class.java.getDeclaredField("mPendingClose").apply {
                    isAccessible = true
                }
            }.getOrNull()
        }

        @Volatile
        private var instance: LocalAdbManager? = null

        fun getInstance(context: Context): LocalAdbManager {
            return instance ?: synchronized(this) {
                instance ?: LocalAdbManager(context).also { instance = it }
            }
        }

        @SuppressLint("PrivateApi")
        fun readAdbTcpPort(): Int {
            return try {
                val sp = Class.forName("android.os.SystemProperties")
                val getInt = sp.getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
                val port = getInt.invoke(null, "service.adb.tcp.port", DEFAULT_ADB_PORT) as Int
                if (port in 1..65535) port else DEFAULT_ADB_PORT
            } catch (_: Throwable) {
                DEFAULT_ADB_PORT
            }
        }

        private fun discoverViaMdns(context: Context, timeoutMillis: Long): Pair<String, Int>? {
            val latch = java.util.concurrent.CountDownLatch(1)
            val result = java.util.concurrent.atomic.AtomicReference<Pair<String, Int>?>(null)
            val tcpMdns = AdbMdns(context, AdbMdns.SERVICE_TYPE_ADB) { addr, port ->
                val host = addr?.hostAddress
                if (!host.isNullOrBlank() && port > 0) {
                    result.compareAndSet(null, host to port)
                }
                latch.countDown()
            }
            val tlsMdns = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                AdbMdns(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT) { addr, port ->
                    val host = addr?.hostAddress
                    if (!host.isNullOrBlank() && port > 0) {
                        result.compareAndSet(null, host to port)
                    }
                    latch.countDown()
                }
            } else {
                null
            }
            return try {
                tcpMdns.start()
                tlsMdns?.start()
                latch.await(timeoutMillis, TimeUnit.MILLISECONDS)
                result.get()
            } finally {
                runCatching { tcpMdns.stop() }
                runCatching { tlsMdns?.stop() }
            }
        }

        private fun loadKeyPairOrNull(
            keyFile: File,
            certFile: File,
        ): Pair<PrivateKey, Certificate>? {
            if (!keyFile.exists() || !certFile.exists()) return null
            return runCatching {
                val keyBytes = keyFile.readBytes()
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(keyBytes))
                val cert = certFile.inputStream().use { input ->
                    CertificateFactory.getInstance("X.509").generateCertificate(input)
                }
                priv to cert
            }.getOrNull()
        }

        private fun generateAndPersistKeyPair(
            keyFile: File,
            certFile: File,
        ): Pair<PrivateKey, Certificate> {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val kp = kpg.generateKeyPair()

            val now = System.currentTimeMillis()
            val notBefore = Date(now - 86_400_000L)
            val notAfter = Date(now + 3650L * 86_400_000L)
            val owner = X500Name("CN=JioInstaller")
            val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)

            val certBuilder = JcaX509v3CertificateBuilder(
                owner,
                serial,
                notBefore,
                notAfter,
                owner,
                kp.public,
            )
            val signer = JcaContentSignerBuilder("SHA256withRSA")
                .setProvider(BouncyCastleProvider())
                .build(kp.private)
            val holder = certBuilder.build(signer)
            val cert = JcaX509CertificateConverter()
                .setProvider(BouncyCastleProvider())
                .getCertificate(holder)

            keyFile.writeBytes(kp.private.encoded)
            certFile.writeBytes(cert.encoded)
            return kp.private to cert
        }
    }
}
