package io.github.fenyx.nebula.engine.internal

import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.ComputerDetails.AddressTuple
import com.limelight.nvstream.http.LimelightCryptoProvider
import io.github.fenyx.nebula.engine.AddressCheck
import java.security.cert.X509Certificate
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real HTTP and TLS: an address only counts when the paired PC itself answers there. */
class HostIdentityTest {
    private val servers = mutableListOf<MockWebServer>()
    private val client = HeldCertificate.Builder().commonName("client").build()

    @After fun close() = servers.forEach { it.close() }

    /** A PC: plain and TLS serverinfo, like Nova. Returns its address. */
    private fun pc(uuid: String, cert: HeldCertificate): AddressTuple {
        val https = MockWebServer().apply { useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory()) }
        val http = MockWebServer()
        val body = {
            """<?xml version="1.0"?><root status_code="200"><hostname>$uuid</hostname><appversion>7.1.431.-1</appversion><uniqueid>$uuid</uniqueid>
                <HttpsPort>${https.port}</HttpsPort><ExternalPort>${http.port}</ExternalPort><mac>00:00:00:00:00:00</mac><LocalIP>127.0.0.1</LocalIP>
                <PairStatus>1</PairStatus><currentgame>0</currentgame><state>SUNSHINE_SERVER_FREE</state></root>"""
        }
        listOf(https, http).forEach {
            it.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(body()).build()
            }
            it.start()
            servers += it
        }
        return AddressTuple("127.0.0.1", http.port)
    }

    private val backend = NvHttpHostBackend({ "id" }, { "test" }, object : LimelightCryptoProvider {
        override fun getClientCertificate(): X509Certificate = client.certificate
        override fun getClientPrivateKey() = client.keyPair.private
        override fun getPemEncodedClientCertificate() = client.certificatePem().toByteArray()
        override fun encodeBase64String(data: ByteArray): String = java.util.Base64.getEncoder().encodeToString(data)
    })

    private val mine = HeldCertificate.Builder().commonName("pc").build()
    private val other = HeldCertificate.Builder().commonName("pc").build()

    private fun saved(vararg at: AddressTuple, cert: HeldCertificate? = mine) = ComputerDetails().apply {
        uuid = "desk"
        name = "desk"
        serverCert = cert?.certificate
        userAddresses = at.toList()
    }

    @Test fun `the paired PC is accepted`() {
        val at = pc("desk", mine)
        val fresh = backend.poll(saved(at))
        assertEquals(at, fresh?.activeAddress)
        assertTrue(fresh!!.serverInfoTrustedByCert)
        assertEquals(AddressCheck.ANSWERS, backend.check(saved(at), at))
    }

    @Test fun `the same id with another certificate is refused`() {
        val at = pc("desk", other)
        assertNull(backend.poll(saved(at)))
        assertEquals(AddressCheck.OTHER_HOST, backend.check(saved(at), at))
    }

    @Test fun `another id is refused, paired or not`() {
        val at = pc("laptop", mine)
        assertNull(backend.poll(saved(at)))
        assertNull(backend.poll(saved(at, cert = null)))
        assertEquals(AddressCheck.OTHER_HOST, backend.check(saved(at, cert = null), at))
    }

    @Test fun `of several addresses the real PC's is used`() {
        val fake = pc("desk", other)
        val stranger = pc("laptop", mine)
        val real = pc("desk", mine)
        val dead = AddressTuple("127.0.0.1", 1)
        assertEquals(real, backend.poll(saved(fake, dead, stranger, real))?.activeAddress)
        assertEquals(AddressCheck.NO_ANSWER, backend.check(saved(dead), dead))
    }
}
