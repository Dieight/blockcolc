package com.blockcolc.presentation.errors

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class AppErrorCatalogTest {
    @Test fun everyErrorCodeHasUniqueFormattedTagAndCleanBilingualCopy() {
        val seenTags = HashSet<String>()
        val tagPattern = Regex("^ERR-[A-Z]{2,3}-[A-Z0-9-]+$")
        val cjkPattern = Regex("[\\u4e00-\\u9fff]")
        val leakTokens = listOf("Exception", "Throwable", "java.", "kotlin.", "/data/", "StackTrace")

        for (entry in AppErrorCode.entries) {
            assertTrue("Duplicate tag ${entry.tag}", seenTags.add(entry.tag))
            assertTrue("Tag format mismatch: ${entry.tag}", tagPattern.matches(entry.tag))
            assertTrue(
                "Tag ${entry.tag} must start with ERR-${entry.domain.prefix}-",
                entry.tag.startsWith("ERR-${entry.domain.prefix}-"),
            )
            assertTrue("Blank zhCause on $entry", entry.zhCause.isNotBlank())
            assertTrue("Blank zhAction on $entry", entry.zhAction.isNotBlank())
            assertTrue("Blank enCause on $entry", entry.enCause.isNotBlank())
            assertTrue("Blank enAction on $entry", entry.enAction.isNotBlank())

            val zh = AppError(entry).message("zh-CN")
            val en = AppError(entry).message("en")
            assertTrue("zh message missing tag on $entry", zh.endsWith("[${entry.tag}]"))
            assertTrue("en message missing tag on $entry", en.endsWith("[${entry.tag}]"))
            assertFalse("CJK leaked into English copy on $entry: $en", cjkPattern.containsMatchIn(en))
            for (token in leakTokens) {
                assertFalse("Leak token '$token' in zh on $entry", zh.contains(token))
                assertFalse("Leak token '$token' in en on $entry", en.contains(token))
            }
        }
        assertEquals(AppErrorCode.entries.size, seenTags.size)
    }

    @Test fun mapperDistinguishesWorldBlueprintStorageDomainCloudResourceAudioWeatherAndUpdateFaults() {
        // World failures
        assertEquals(AppErrorCode.WORLD_OOM, AppErrorMapper.fromWorldFailure(IllegalStateException("oom", OutOfMemoryError())).code)
        assertEquals(AppErrorCode.WORLD_GPU_TIMEOUT, AppErrorMapper.fromWorldFailure(gpuFailureCode = "GPU_FENCE_TIMEOUT").code)
        assertEquals(AppErrorCode.WORLD_SCENE_BUDGET, AppErrorMapper.fromWorldFailure(IllegalArgumentException("Native instance budget")).code)
        assertEquals(AppErrorCode.WORLD_STUDY_FAILED, AppErrorMapper.fromWorldFailure(isRoom = true).code)
        assertEquals(AppErrorCode.WORLD_RESOURCE_PACK, AppErrorMapper.fromWorldFailure(IllegalStateException("atlas overflow")).code)

        // Blueprint failures (structured diagnostic classification, no message substring matching)
        assertEquals(AppErrorCode.BP_FILE_TOO_LARGE, AppErrorMapper.fromBlueprint("INPUT_TOO_LARGE").code)
        assertEquals(AppErrorCode.BP_DIMENSIONS_EXCEEDED, AppErrorMapper.fromBlueprint("LIMIT_EXCEEDED", "DIMENSIONS_EXCEEDED").code)
        assertEquals(AppErrorCode.BP_VOXEL_LIMIT, AppErrorMapper.fromBlueprint("LIMIT_EXCEEDED", "VOXEL_LIMIT_EXCEEDED").code)
        assertEquals(AppErrorCode.BP_REGION_LIMIT, AppErrorMapper.fromBlueprint("LIMIT_EXCEEDED", "REGION_LIMIT_EXCEEDED").code)
        assertEquals(AppErrorCode.BP_VOLUME_LIMIT, AppErrorMapper.fromBlueprint("LIMIT_EXCEEDED", "VOLUME_LIMIT_EXCEEDED").code)
        assertEquals(AppErrorCode.BP_PALETTE_LIMIT, AppErrorMapper.fromBlueprint("LIMIT_EXCEEDED", "PALETTE_LIMIT_EXCEEDED").code)
        assertEquals(AppErrorCode.BP_EMPTY, AppErrorMapper.fromBlueprint("INVALID_LITEMATIC", "EMPTY_SCHEMATIC").code)
        assertEquals(AppErrorCode.BP_NBT_LIMIT, AppErrorMapper.fromBlueprint("INVALID_NBT", "NBT_LIMIT_EXCEEDED").code)
        assertEquals(AppErrorCode.BP_INVALID_NBT, AppErrorMapper.fromBlueprint("INVALID_NBT", "INVALID_NBT").code)
        assertEquals(AppErrorCode.BP_INVALID_GZIP, AppErrorMapper.fromBlueprint("INVALID_GZIP", "INVALID_GZIP").code)
        assertEquals(AppErrorCode.BP_NOT_GZIP, AppErrorMapper.fromBlueprint("NOT_GZIP").code)
        assertEquals(AppErrorCode.BP_OOM, AppErrorMapper.fromBlueprint("BLUEPRINT_OOM").code)

        // Storage & throwable chain traversal
        assertEquals(AppErrorCode.STORAGE_DISK_FULL, AppErrorMapper.fromThrowable(IOException("write failed: ENOSPC (No space left on device)")).code)
        assertEquals(AppErrorCode.STORAGE_OOM, AppErrorMapper.fromThrowable(RuntimeException(OutOfMemoryError("heap"))).code)
        assertEquals(AppErrorCode.CLOUD_TLS_FAILED, AppErrorMapper.fromThrowable(SSLHandshakeException("cert expired")).code)
        assertEquals(AppErrorCode.CLOUD_TIMEOUT, AppErrorMapper.fromThrowable(SocketTimeoutException("timed out")).code)
        assertEquals(AppErrorCode.CLOUD_OFFLINE, AppErrorMapper.fromThrowable(UnknownHostException("no dns")).code)

        // Domain & requests
        assertEquals(AppErrorCode.DOMAIN_ACTIVE_FOCUS_BLOCKS_SWITCH, AppErrorMapper.fromDomainOrRequest("ACTIVE_FOCUS_PREVENTS_PROJECT_SWITCH")?.code)
        assertEquals(AppErrorCode.DOMAIN_UNREPORTED_BLOCKS_SWITCH, AppErrorMapper.fromDomainOrRequest("UNREPORTED_FOCUS_PREVENTS_PROJECT_SWITCH")?.code)
        assertEquals(AppErrorCode.DOMAIN_SUBTASK_LOCKED, AppErrorMapper.fromDomainOrRequest("SUBTASK_STRUCTURE_LOCKED")?.code)
        assertEquals(AppErrorCode.DOMAIN_SUBTASK_HAS_HISTORY, AppErrorMapper.fromDomainOrRequest("SUBTASK_HAS_HISTORY")?.code)
        assertEquals(AppErrorCode.DOMAIN_FOCUS_DEADLINE_PASSED, AppErrorMapper.fromDomainOrRequest("FOCUS_DEADLINE_PASSED")?.code)
        assertEquals(AppErrorCode.STORAGE_DISK_FULL, AppErrorMapper.fromDomainOrRequest("STORAGE_FULL")?.code)
        assertNull(AppErrorMapper.fromDomainOrRequest("SAVE_FAILED"))

        // Cloud (preserves '同步暂不可用' prefix on offline/timeout/unknown for UI contract)
        assertEquals(AppErrorCode.CLOUD_RATE_LIMIT, AppErrorMapper.fromCloud("RATE_LIMIT").code)
        assertEquals(AppErrorCode.CLOUD_DEVICE_LIMIT, AppErrorMapper.fromCloud("DEVICE_LIMIT").code)
        assertEquals(AppErrorCode.CLOUD_STORAGE_QUOTA, AppErrorMapper.fromCloud("STORAGE_QUOTA").code)
        assertEquals(AppErrorCode.CLOUD_WORKSPACE_TOO_LARGE, AppErrorMapper.fromCloud("WORKSPACE_TOO_LARGE").code)
        assertEquals(AppErrorCode.CLOUD_INTERNAL_ERROR, AppErrorMapper.fromCloud("INTERNAL_ERROR").code)
        assertEquals(AppErrorCode.CLOUD_TOO_MANY_INTEGRATIONS, AppErrorMapper.fromCloud("TOO_MANY_INTEGRATIONS").code)
        assertEquals(AppErrorCode.CLOUD_SUBMISSION_FULL, AppErrorMapper.fromCloud("SUBMISSION_FULL").code)
        assertTrue(AppErrorMapper.fromCloud("NETWORK_UNAVAILABLE").message("zh-CN").startsWith("同步暂不可用"))
        assertTrue(AppErrorMapper.fromCloud("UNKNOWN_CODE").message("zh-CN").startsWith("同步暂不可用"))

        // Resource pack, audio, weather, update
        assertEquals(AppErrorCode.RESOURCE_MISSING_MCMETA, AppErrorMapper.fromResource("MISSING_PACK_MCMETA").code)
        assertEquals(AppErrorCode.RESOURCE_ATLAS_TOO_LARGE, AppErrorMapper.fromResource("ATLAS_TOO_LARGE", forWorld = true).code)
        assertEquals(AppErrorCode.RESOURCE_OOM, AppErrorMapper.fromResource("RESOURCE_OOM").code)
        assertEquals(AppErrorCode.AUDIO_FOCUS_DENIED, AppErrorMapper.fromAudio("AUDIO_FOCUS_DENIED", playback = true).code)
        assertEquals(AppErrorCode.AUDIO_DECODE_FAILED, AppErrorMapper.fromAudio("AUDIO_DECODE_FAILED", playback = true).code)
        assertEquals(AppErrorCode.WEATHER_TLS_FAILED, AppErrorMapper.fromWeather("tls_unavailable").code)
        assertEquals(AppErrorCode.UPDATE_SIGNATURE, AppErrorMapper.fromUpdate("SIGNATURE").code)
    }
}
