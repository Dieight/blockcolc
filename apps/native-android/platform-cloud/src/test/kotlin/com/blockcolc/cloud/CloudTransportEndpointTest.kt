package com.blockcolc.cloud

import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy

class CloudTransportEndpointTest {
    @Test fun productionDefaultUsesDomainAndPlatformTrustStore() {
        val base = CloudTransport.resolveBase(base = null, proxy = null)
        assertEquals("https://api.dieight.com", base)
        assertFalse(CloudTransport.requiresDeploymentCa(base))
    }

    @Test fun directNoProxyStillUsesDomainAndPlatformTrustStore() {
        val base = CloudTransport.resolveBase(base = null, proxy = Proxy.NO_PROXY)
        assertEquals("https://api.dieight.com", base)
        assertFalse(CloudTransport.requiresDeploymentCa(base))
    }

    @Test fun tunnelProxyDefaultsToLegacyIpWithDeploymentCa() {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 18888))
        val base = CloudTransport.resolveBase(base = null, proxy = proxy)
        assertEquals("https://107.150.98.105:8443", base)
        assertTrue(CloudTransport.requiresDeploymentCa(base))
    }

    @Test fun explicitDomainOverProxyStillUsesPlatformTrustStore() {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 18888))
        val base = CloudTransport.resolveBase(base = "https://api.dieight.com", proxy = proxy)
        assertEquals("https://api.dieight.com", base)
        assertFalse(CloudTransport.requiresDeploymentCa(base))
    }

    @Test fun explicitLegacyIpAndIsolatedRootRequireDeploymentCa() {
        assertTrue(CloudTransport.requiresDeploymentCa("https://107.150.98.105:8443"))
        assertTrue(CloudTransport.requiresDeploymentCa("https://127.0.0.1:8443", hasIsolatedRoot = true))
    }
}
