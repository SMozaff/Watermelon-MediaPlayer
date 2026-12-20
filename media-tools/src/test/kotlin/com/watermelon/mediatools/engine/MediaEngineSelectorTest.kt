package com.watermelon.mediatools.engine

import com.watermelon.mediatools.engine.MediaEngineSelection.Selected
import com.watermelon.mediatools.engine.MediaEngineSelection.Unavailable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Routing matrix for the deterministic Phase 1 selector.
 *
 * These tests define the seam Phase 6 builds on: explicit preferences are honored or explained
 * (never silently substituted), AUTO walks the registry in construction order, UNKNOWN
 * capability still gets an attempt, and UNSUPPORTED is a real rejection with evidence.
 */
class MediaEngineSelectorTest {

    private fun request(
        operation: MediaOperation = MediaOperation.EXTRACT_MP3,
        parameters: MediaOperationParameters = MediaOperationParameters.ExtractMp3(128),
        staging: String = "/tmp/selector.out",
    ) = MediaWorkRequest(
        jobId = "job",
        operation = operation,
        source = MediaWorkSource(uri = "content://watermelon/video/1"),
        parameters = parameters,
        stagingDestination = staging,
    )

    private fun engine(
        id: MediaEngineId,
        capability: EngineCapability = EngineCapability.supported(),
        availability: MediaEngineAvailability = MediaEngineAvailability.AVAILABLE,
    ) = TestMediaEngine(
        id = id,
        declaredCapability = capability,
        declaredAvailability = availability,
        executeBlock = { _, _ -> error("selector tests never execute an engine") },
    )

    private fun selector(vararg engines: MediaEngine) =
        MediaEngineSelector(MediaEngineRegistry(engines.toList()))

    @Test
    fun invalidRequest_isRejectedBeforeAnyEngineIsConsulted() = runBlocking {
        val android = engine(MediaEngineId.ANDROID_SYSTEM)
        val selection = selector(android).select(
            request(parameters = MediaOperationParameters.ExtractMp3(999)),
        )

        assertTrue(selection is Unavailable)
        assertEquals(EngineSelectionReason.REQUEST_INVALID, (selection as Unavailable).reason)
        assertTrue(android.evaluated.isEmpty())
    }

    @Test
    fun auto_prefersTheAndroidSystemEngineByConstructionOrder() = runBlocking {
        val android = engine(MediaEngineId.ANDROID_SYSTEM)
        val rust = engine(MediaEngineId.RUST_NATIVE)

        val selection = selector(android, rust).select(request())

        assertTrue(selection is Selected)
        selection as Selected
        assertEquals(MediaEngineId.ANDROID_SYSTEM, selection.engine.id)
        assertEquals(EngineSelectionReason.AUTO_PREFERRED_STABLE_ANDROID, selection.reason)
        assertTrue(rust.evaluated.isEmpty())
    }

    @Test
    fun autoWithOnlyRustEngine_isGatedByDefaultAndSelectedWhenAuthorized() = runBlocking {
        // Production default: the experimental Rust gate is off, so a lone Rust engine is
        // rejected with evidence instead of being silently selected.
        val gated = selector(engine(MediaEngineId.RUST_NATIVE)).select(request())

        assertTrue(gated is Unavailable)
        gated as Unavailable
        assertEquals(EngineSelectionReason.NO_COMPATIBLE_ENGINE, gated.reason)
        assertEquals("experimental_gate_disabled", gated.rejected.single().reason)

        // Owner-authorized policy: Rust becomes eligible and is selected as the only candidate.
        val authorized = selector(engine(MediaEngineId.RUST_NATIVE)).select(
            request(),
            MediaEnginePreference.AUTO,
            EngineRoutingPolicy(rustExperimentalEnabled = true),
        )

        authorized as Selected
        assertEquals(MediaEngineId.RUST_NATIVE, authorized.engine.id)
        assertEquals(EngineSelectionReason.AUTO_SELECTED_RUST, authorized.reason)
    }

    @Test
    fun unknownCapability_stillAllowsAnAttemptButIsRecorded() = runBlocking {
        val android = engine(
            MediaEngineId.ANDROID_SYSTEM,
            capability = EngineCapability.unknown("metadata unavailable"),
        )

        val selection = selector(android).select(request())

        selection as Selected
        assertEquals(EngineSelectionReason.CAPABILITY_UNKNOWN_ACCEPTED, selection.reason)
        assertTrue(selection.capability.isUnknown)
    }

    @Test
    fun unsupportedEngine_isSkippedWithEvidence() = runBlocking {
        val rust = engine(
            MediaEngineId.RUST_NATIVE,
            capability = EngineCapability.unsupported(EngineCapabilityReasonCode.NO_AUDIO_TRACK),
            availability = MediaEngineAvailability.DISABLED,
        )
        val android = engine(MediaEngineId.ANDROID_SYSTEM)

        val selection = selector(rust, android).select(request())

        selection as Selected
        assertEquals(MediaEngineId.ANDROID_SYSTEM, selection.engine.id)
        assertEquals(EngineSelectionReason.AUTO_PREFERRED_STABLE_ANDROID, selection.reason)
        assertEquals(1, selection.rejected.size)
        assertEquals(MediaEngineId.RUST_NATIVE, selection.rejected.single().engineId)
    }

    @Test
    fun unsupportedCapability_isRejectedWithoutEvaluatingTheNextEngine() = runBlocking {
        val rust = engine(
            MediaEngineId.RUST_NATIVE,
            capability = EngineCapability.unsupported(EngineCapabilityReasonCode.SOURCE_CODEC_UNSUPPORTED),
        )
        // Authorized policy so the capability probe runs: the point of this test is that an
        // UNSUPPORTED verdict is recorded as evidence, not silently skipped (the default-off
        // gate itself is covered by autoWithOnlyRustEngine_isGatedByDefaultAndSelectedWhenAuthorized).
        val selection = selector(rust).select(
            request(),
            MediaEnginePreference.AUTO,
            EngineRoutingPolicy(rustExperimentalEnabled = true),
        )

        assertTrue(selection is Unavailable)
        selection as Unavailable
        assertEquals(EngineSelectionReason.NO_COMPATIBLE_ENGINE, selection.reason)
        assertEquals(EngineCapabilityReasonCode.SOURCE_CODEC_UNSUPPORTED, selection.capability?.reasons?.single()?.code)
        assertEquals(1, selection.rejected.size)
    }

    @Test
    fun emptyRegistry_degradesToStructuredUnavailability() = runBlocking {
        val selection = selector().select(request())

        assertTrue(selection is Unavailable)
        selection as Unavailable
        assertEquals(EngineSelectionReason.NO_COMPATIBLE_ENGINE, selection.reason)
    }

    @Test
    fun explicitPreference_consultsOnlyThatEngine() = runBlocking {
        val android = engine(MediaEngineId.ANDROID_SYSTEM)
        val rust = engine(MediaEngineId.RUST_NATIVE)

        // Phase 6 gate: explicit Rust must NOT bypass the experimental gate (defense in depth;
        // production also blocks via EngineAvailabilityProvider returning DISABLED).
        val gated = selector(android, rust).select(
            request(),
            preference = MediaEnginePreference.RUST,
        )
        assertTrue(gated is Unavailable)
        gated as Unavailable
        assertEquals(EngineSelectionReason.EXPERIMENTAL_ENGINE_DISABLED, gated.reason)
        assertTrue("gate must block before probing the engine", rust.evaluated.isEmpty())
        assertTrue("explicit selection must not probe other engines", android.evaluated.isEmpty())

        val authorized = selector(android, rust).select(
            request(),
            preference = MediaEnginePreference.RUST,
            policy = EngineRoutingPolicy(rustExperimentalEnabled = true),
        )
        authorized as Selected
        assertEquals(MediaEngineId.RUST_NATIVE, authorized.engine.id)
        assertEquals(EngineSelectionReason.EXPLICIT_PREFERENCE, authorized.reason)
        assertTrue(android.evaluated.isEmpty())
    }

    @Test
    fun explicitPreferenceWithoutRegistration_neverSilentlyFallsBack() = runBlocking {
        val android = engine(MediaEngineId.ANDROID_SYSTEM)

        val selection = selector(android).select(
            request(),
            preference = MediaEnginePreference.RUST,
        )

        assertTrue(selection is Unavailable)
        selection as Unavailable
        assertEquals(EngineSelectionReason.ENGINE_NOT_REGISTERED, selection.reason)
        assertEquals(
            EngineCapabilityReasonCode.ENGINE_NOT_REGISTERED,
            selection.capability?.reasons?.single()?.code,
        )
        assertTrue("an unregistered explicit engine must not probe another engine", android.evaluated.isEmpty())
    }

    @Test
    fun explicitPreferenceThatIsUnsupported_explainsTheRejection() = runBlocking {
        val rust = engine(
            MediaEngineId.RUST_NATIVE,
            capability = EngineCapability.unsupported(EngineCapabilityReasonCode.INVALID_PARAMETERS),
        )

        // Gate must be authorized for the capability probe to be the deciding factor.
        val selection = selector(rust).select(
            request(),
            preference = MediaEnginePreference.RUST,
            policy = EngineRoutingPolicy(rustExperimentalEnabled = true),
        )

        assertTrue(selection is Unavailable)
        assertEquals(EngineSelectionReason.NO_COMPATIBLE_ENGINE, (selection as Unavailable).reason)
    }

    @Test
    fun explicitRustPreference_blockedByExperimentalGate_whenPolicyDisabled() = runBlocking {
        val rust = engine(MediaEngineId.RUST_NATIVE)

        val selection = selector(rust).select(
            request(),
            preference = MediaEnginePreference.RUST,
            policy = EngineRoutingPolicy.ProductionDefault,
        )

        assertTrue(selection is Unavailable)
        selection as Unavailable
        assertEquals(EngineSelectionReason.EXPERIMENTAL_ENGINE_DISABLED, selection.reason)
        assertTrue("gate must block before probing the engine", rust.evaluated.isEmpty())
    }

    @Test
    fun explicitRustPreference_blockedByAvailabilityProvider_evenWhenPolicyGateOn() = runBlocking {
        val rust = engine(MediaEngineId.RUST_NATIVE)
        val provider = object : EngineAvailabilityProvider {
            override fun availability(engineId: MediaEngineId): EngineAvailabilityInfo = when (engineId) {
                MediaEngineId.RUST_NATIVE -> EngineAvailabilityInfo(
                    engineId = engineId,
                    availability = MediaEngineAvailability.DISABLED,
                    reason = "Rust Native is disabled by the experimental gate.",
                    experimental = true,
                )
                MediaEngineId.ANDROID_SYSTEM -> EngineAvailabilityInfo(
                    engineId = engineId,
                    availability = MediaEngineAvailability.AVAILABLE,
                    reason = "ok",
                )
            }
            override fun all(): List<EngineAvailabilityInfo> = listOf(
                availability(MediaEngineId.ANDROID_SYSTEM),
                availability(MediaEngineId.RUST_NATIVE),
            )
        }
        val selection = MediaEngineSelector(
            registry = MediaEngineRegistry(listOf(rust)),
            availabilityProvider = provider,
        ).select(
            request(),
            preference = MediaEnginePreference.RUST,
            policy = EngineRoutingPolicy(rustExperimentalEnabled = true),
        )

        assertTrue(selection is Unavailable)
        selection as Unavailable
        assertEquals(EngineSelectionReason.EXPERIMENTAL_ENGINE_DISABLED, selection.reason)
        assertTrue(rust.evaluated.isEmpty())
    }

    @Test
    fun unavailableEngine_isReportedAndSkipped() = runBlocking {
        val unavailable = engine(
            MediaEngineId.ANDROID_SYSTEM,
            availability = MediaEngineAvailability.UNAVAILABLE,
        )

        val selection = selector(unavailable).select(request())

        assertTrue(selection is Unavailable)
        assertTrue(unavailable.evaluated.isEmpty())
        assertTrue((selection as Unavailable).rejected.single().reason.contains("UNAVAILABLE"))
    }

    @Test
    fun capabilityProbeThatThrows_isTreatedAsUnknown() = runBlocking {
        val failing = object : MediaEngine {
            override val id = MediaEngineId.ANDROID_SYSTEM
            override suspend fun evaluate(request: MediaWorkRequest): EngineCapability =
                throw IllegalStateException("probe crashed")
            override suspend fun execute(
                request: MediaWorkRequest,
                events: MediaEngineEventSink,
            ): MediaEngineResult = error("not executed")
        }

        val selection = selector(failing).select(request())

        selection as Selected
        assertEquals(EngineSelectionReason.CAPABILITY_UNKNOWN_ACCEPTED, selection.reason)
        assertTrue(selection.capability.isUnknown)
        assertTrue(selection.capability.reasons.single().detail!!.contains("probe crashed"))
    }

    @Test
    fun duplicateEngineIdentities_areRejectedInsteadOfAmbiguous() {
        try {
            MediaEngineRegistry(
                listOf(engine(MediaEngineId.ANDROID_SYSTEM), engine(MediaEngineId.ANDROID_SYSTEM)),
            )
            throw AssertionError("duplicate engine identities must fail registration")
        } catch (expected: DuplicateMediaEngineIdException) {
            assertTrue(expected.message!!.contains("android_system"))
        }
    }

    @Test
    fun registryLookup_isIdentityBased() {
        val android = engine(MediaEngineId.ANDROID_SYSTEM)
        val registry = MediaEngineRegistry(listOf(android))

        assertFalse(registry.isEmpty)
        assertEquals(android, registry.engine(MediaEngineId.ANDROID_SYSTEM))
        assertNull(registry.engine(MediaEngineId.RUST_NATIVE))
        assertFalse(registry.contains(MediaEngineId.RUST_NATIVE))
        assertTrue(MediaEngineRegistry(emptyList()).isEmpty)
    }
}
