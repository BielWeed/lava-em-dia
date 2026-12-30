package com.barberflow.app.activation

import com.barberflow.app.licensing.LicenseVerifier
import com.barberflow.licensing.DeviceCode
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Só a chave pública de venda do Lava em Dia está no app, e um código assinado por outra chave não libera nada.
 * A prova com um código emitido de verdade fica fora do repositório.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChaveDeVendaLavaEmDiaTest {
    @get:Rule val temporary = TemporaryFolder()

    private val impossivel: UUID = DeviceCode.deviceIdFor(ANDROID_ID, "teste:nenhum-app-instalavel")

    private fun app(device: UUID, store: ActivationStore = MemoryActivationStore()) =
        ActivationController(store, LicenseVerifier(ActivationRuntime.publicKeys())) { device }

    private fun recusa(codigo: String, device: UUID, esperado: ActivationResult) = runBlocking {
        val c = app(device)
        c.initialize()
        assertEquals(esperado, c.activate(codigo))
        assertFalse(c.view().automationAllowed)
    }

    @Test fun `so a chave de venda do Lava em Dia esta no app`() {
        assertEquals(setOf(KID), ActivationRuntime.publicKeys().keys)
        // Impressão da chave conferida com um código emitido de verdade em 30/12/2026: trocar o conteúdo mantendo o nome deixaria
        // todo código vendido sem funcionar.
        val impressao = java.security.MessageDigest.getInstance("SHA-256").digest(ActivationRuntime.publicKeys().getValue(KID).encoded)
        assertEquals("8e989b65e924a69a565563a146b8e1a170c724fa834fb565368fb3798aaa4a9d", impressao.joinToString("") { "%02x".format(it) })
    }

    @Test fun `codigo falso com o mesmo nome de chave e recusado`() {
        // Outra chave privada fingindo ser a nossa: mesmo kid, mesmo aparelho, assinatura de outro par.
        val falsa = TestKeys(temporary.newFolder("falsa"), kid = KID)
        val codigo = falsa.issuer().issue(impossivel)
        assertEquals(
            "o código falso precisa ser bem formado, senão a recusa não prova nada",
            ActivationPlan.LIFETIME,
            runBlocking {
                val c = ActivationController(MemoryActivationStore(), falsa.verifier) { impossivel }
                c.initialize()
                c.activate(codigo)
                c.view().plan
            },
        )
        recusa(codigo, impossivel, ActivationResult.INVALID_CODE)
    }

    private companion object {
        const val ANDROID_ID = "0123456789abcdef"
        const val KID = "led-venda-2026-12"
    }
}
