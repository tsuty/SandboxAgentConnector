package com.tsuty.sandboxagent.acp

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.createFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExecutableLookupTest {
    private val root: Path = Files.createTempDirectory("executable-lookup")
    private val first = root.resolve("first").createDirectory()
    private val second = root.resolve("second").createDirectory()
    private val path = listOf(first, second).joinToString(File.pathSeparator)

    @AfterTest
    fun cleanUp() {
        root.toFile().deleteRecursively()
    }

    private fun executable(dir: Path, name: String) {
        assertTrue(dir.resolve(name).createFile().toFile().setExecutable(true))
    }

    private fun found(name: String, path: String? = this.path, extensions: List<String> = emptyList()): Boolean =
        SandboxProcessManager.isExecutableOnPath(name, path, extensions)

    @Test
    fun `an executable in any directory of the path is found`() {
        executable(second, "sbx")
        assertTrue(found("sbx"))
        assertFalse(found("docker"))
    }

    @Test
    fun `nothing is found without a path`() {
        assertFalse(found("sbx", path = null))
        assertFalse(found("sbx", path = ""))
    }

    @Test
    fun `a directory and a file that cannot be executed do not count`() {
        first.resolve("sbx").createDirectory()
        val plain = second.resolve("sbx").createFile().toFile()
        plain.setExecutable(false, false)
        // Windows has no executable bit: every file can be executed there.
        if (!plain.canExecute()) assertFalse(found("sbx"))
    }

    @Test
    fun `relative and missing directories of the path are skipped`() {
        executable(second, "sbx")
        assertTrue(found("sbx", listOf("bin", root.resolve("missing"), second).joinToString(File.pathSeparator)))
        assertFalse(found("sbx", "bin"))
    }

    @Test
    fun `the executable extensions of Windows are tried`() {
        executable(first, "docker.exe")
        executable(first, "sbx")
        val extensions = listOf(".com", ".exe")
        assertTrue(found("docker", extensions = extensions))
        assertTrue(found("docker.exe", extensions = extensions))
        // A file without such an extension cannot be started on Windows.
        assertFalse(found("sbx", extensions = extensions))
    }
}
