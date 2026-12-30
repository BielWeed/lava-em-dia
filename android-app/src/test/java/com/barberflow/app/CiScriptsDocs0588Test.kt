package com.barberflow.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes estaticos OS-independentes da Fatia 1 da 0.5.88 (`fix-0588-ci-scripts-docs`):
 * - `gradle.properties` permanece em `-Xmx2g` e apenas o step combinado do job `play` no CI sobe para `-Xmx4g`.
 */
class CiScriptsDocs0588Test {
    private val moduleDir: File =
        listOf(File("."), File("android-app")).first { File(it, "src/main/AndroidManifest.xml").isFile }
    private val repoRoot: File =
        moduleDir.canonicalFile.parentFile ?: error("Nao foi possivel resolver a raiz do repositorio")

    private fun readRepoFile(relativePath: String): String =
        File(repoRoot, relativePath).readText().replace("\r\n", "\n")

    @Test
    fun `gradle properties stays at 2g while ci play step overrides heap to 4g`() {
        val gradleProps = readRepoFile("gradle.properties")
        assertTrue(
            "gradle.properties deve permanecer em -Xmx2g para o ambiente local",
            gradleProps.lines().any { it.trim() == "org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8" },
        )

        val ci = readRepoFile(".github/workflows/ci.yml")
        val playStart = ci.indexOf("\n  play:\n")
        assertTrue("job play: nao encontrado em ci.yml", playStart >= 0)
        val afterPlay = ci.substring(playStart + 1)
        val nextJob = Regex("""\n  [A-Za-z0-9_-]+:\n""").find(afterPlay.substringAfter("\n"))
        val playBlock = if (nextJob == null) afterPlay else afterPlay.substring(0, afterPlay.indexOf('\n') + 1 + nextJob.range.first)

        val buildStepStart = playBlock.indexOf("- name: Play build, distribution tests and lint")
        assertTrue("step Play build, distribution tests and lint nao encontrado", buildStepStart >= 0)
        val buildStep = playBlock.substring(buildStepStart).substringBefore("\n      - name:")

        assertTrue(
            "step combinado do job play deve passar TEST_GRUPO: comum",
            buildStep.contains("TEST_GRUPO: comum"),
        )
        assertTrue(
            "step combinado do job play deve manter -Pdistribuicao=play",
            buildStep.contains("-Pdistribuicao=play"),
        )
        assertTrue(
            "step combinado do job play deve sobrescrever org.gradle.jvmargs para 4g com UTF-8",
            buildStep.contains("-Dorg.gradle.jvmargs=\"-Xmx4g -Dfile.encoding=UTF-8\""),
        )
        assertTrue(
            "step combinado do job play deve rodar testDebugUnitTest, lintDebug e assembleDebug",
            buildStep.contains(":android-app:testDebugUnitTest") &&
                buildStep.contains(":android-app:lintDebug") &&
                buildStep.contains(":android-app:assembleDebug"),
        )
    }

}
