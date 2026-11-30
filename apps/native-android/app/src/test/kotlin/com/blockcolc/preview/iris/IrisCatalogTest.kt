package com.blockcolc.preview.iris

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class IrisCatalogTest {
    @Test fun resolvesOnlyPublishedVersionAndAbiOnItsOwnReleaseChannel() {
        val version="3.2.0-beta.2"
        val name="Blockcolc-Iris-$version-arm64-v8a.apk"
        val tag="test-iris-rendering-v$version"
        assertEquals(listOf(tag,"v$version"),IrisPack.catalogTags(version))
        assertEquals(listOf("v3.2.0"),IrisPack.catalogTags("3.2.0"))
        val assets=JSONArray()
        val release=JSONObject().put("tag_name",tag).put("draft",false).put("assets",assets)
        assertNull(IrisPack.catalogAsset(tag,name,release))
        val url="https://github.com/Dieight/blockcolc/releases/download/$tag/$name"
        val digest="ab".repeat(32)
        val item=JSONObject().put("name",name).put("state","uploaded").put("size",120_000_000L)
            .put("digest","sha256:$digest").put("browser_download_url",url)
        assets.put(item)
        assertEquals(IrisAsset(url,120_000_000L,digest),IrisPack.catalogAsset(tag,name,release))
        item.put("size",250_000_001L)
        assertThrows(IllegalArgumentException::class.java) { IrisPack.catalogAsset(tag,name,release) }
    }
}
