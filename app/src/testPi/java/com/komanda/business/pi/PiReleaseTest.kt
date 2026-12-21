package com.komanda.business.pi

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PiReleaseTest {
    private val commit = "ab".repeat(20)
    private val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val manifest = "versionCode=1000002\ncommit=$commit\nsha256=$sha\n"
    private val release = PiRelease.parse(manifest.toByteArray(), 1000001)!!

    @Test fun acceptsOnlyNewerBuilds() {
        assertEquals(1000002L, release.code)
        assertNull(PiRelease.parse(manifest.toByteArray(), 1000002))
        assertNull(PiRelease.parse(manifest.toByteArray(), 1000003))
    }

    @Test fun rejectsInvalidMetadata() {
        listOf("", manifest.repeat(20), manifest.replace(sha, "xyz"), manifest.replace(commit, "../"),
            manifest.replace("1000002", "-1")).forEach {
            assertThrows(IllegalArgumentException::class.java) {
                PiRelease.parse(it.toByteArray(), 1)
            }
        }
    }

    @Test fun validatesPackageSignerCommitAndCode() {
        val version = "0.0.4-pi.abababab"
        val pkg = "com.komanda.pos"
        assertTrue(release.matches(pkg, release.code, version, true))
        assertFalse(release.matches(pkg, release.code, version, false))
        assertFalse(release.matches(pkg, release.code, "0.0.4-pi.deadbeef", true))
        assertFalse(release.matches(pkg, 5, version, true))
        assertFalse(release.matches("other", release.code, version, true))
    }

    @Test fun verifiesTheDownloadedBytes() {
        val file = File.createTempFile("pi-test", ".apk")
        try {
            release.copyVerified("abc".byteInputStream(), file)
            assertEquals("abc", file.readText())
            assertThrows(IllegalArgumentException::class.java) {
                release.copyVerified("ab".byteInputStream(), file)
            }
        } finally {
            file.delete()
        }
    }
}
