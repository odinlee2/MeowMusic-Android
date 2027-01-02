package com.lenomusic.engine

import com.lenomusic.engine.sources.SourceConfig
import com.lenomusic.engine.sources.SourceSync
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SourceConfigTest {
    private val defaults = SourceConfig.builtin
    private val manifest = """{"version":"0.3.3","protocol":"1","sources":["qq","kuwo","netease","kugou","yinyueku"]}"""
    private val modules = SourceConfig.files.entries.associate { (key, file) ->
        file to defaults.values.filterKeys { it.startsWith("$key.") }.entries.joinToString("\n") {
            "const ${it.key.substringAfter('.')} = \"${it.value}\" // example"
        }
    }

    @Test fun readsCompatibleDataOnly() {
        assertEquals(defaults, SourceConfig.fromUpstream(manifest, modules))
        val updated = modules + ("qq_core.leno" to modules.getValue("qq_core.leno").replace("13020508", "13020509"))
        assertEquals("13020509", SourceConfig.fromUpstream(manifest, updated)["qq.CV"])
        assertTrue(runCatching { SourceConfig.fromUpstream(manifest, modules - "qq_core.leno") }.isFailure)
        assertTrue(runCatching { SourceConfig.fromUpstream(manifest.replace("\"1\"", "\"2\""), modules) }.isFailure)
    }

    @Test fun invalidUpdateKeepsActiveConfiguration() {
        val before = SourceConfig.current
        for (value in listOf("https://u.y.qq.com.evil.test/path", "http://u.y.qq.com/path",
            "https://u.y.qq.com/../path", "https://u.y.qq.com/path\nHeader: test")) {
            assertTrue(runCatching { SourceConfig.activate(defaults.copy(values = defaults.values + ("qq.API" to value))) }.isFailure)
            assertSame(before, SourceConfig.current)
        }
    }

    @Test fun compareCheckoutWhenProvided() {
        val dir = File(System.getenv("LENO_SOURCE_CHECKOUT") ?: return)
        val config = SourceConfig.fromUpstream(File(dir, "plugins/sources-manifest.json").readText(),
            SourceConfig.files.values.associateWith { File(dir, it).readText() })
        assertEquals(defaults, config)
    }

    @Test fun checkLiveManifestWhenRequested() {
        if (System.getenv("LENO_SYNC_TEST") != "1") return
        runBlocking {
            val sync = SourceSync(OkHttpClient())
            val (sha, config) = requireNotNull(sync.fetch(null))
            assertEquals(defaults, config)
            assertNull(sync.fetch(sha))
        }
    }
}
